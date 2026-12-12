/* SPDX-License-Identifier: GPL-3.0-only */
package io.github.thake.soundnest.spotify

import io.github.thake.soundnest.spotify.bridge.Bridge
import io.github.thake.soundnest.spotify.bridge.BridgeHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.File

class ConnectDeviceLabelTest {
    private class FakeConnectHost(
        private val connectDevicesJson: String? = null,
        private val fallbackServiceJson: String = "[]",
        private val connectTransferJson: String? = """{"ok":true}""",
    ) : BridgeHost {
        override val messages = MutableSharedFlow<String>(extraBufferCapacity = 64)
        val commands = mutableListOf<String>()
        val calls = mutableListOf<Pair<String, String>>()

        override suspend fun evaluate(script: String) {
            val m = Regex("""Myspoti\.call\((\d+), "([^"]+)", (.*)\)\.catch""", RegexOption.DOT_MATCHES_ALL).find(script) ?: return
            val id = m.groupValues[1]
            val cmd = m.groupValues[2]
            val args = m.groupValues[3]
            commands += cmd
            calls += cmd to args
            when (cmd) {
                "connect.devices" -> {
                    if (connectDevicesJson != null) {
                        messages.emit("""{"type":"result","id":$id,"ok":true,"value":$connectDevicesJson}""")
                    } else {
                        messages.emit("""{"type":"result","id":$id,"ok":false,"error":"unknown command connect.devices"}""")
                    }
                }
                "connect.transfer" -> {
                    if (connectTransferJson != null) {
                        messages.emit("""{"type":"result","id":$id,"ok":true,"value":$connectTransferJson}""")
                    } else {
                        messages.emit("""{"type":"result","id":$id,"ok":false,"error":"unknown command connect.transfer"}""")
                    }
                }
                "service.call" -> {
                    messages.emit("""{"type":"result","id":$id,"ok":true,"value":$fallbackServiceJson}""")
                }
                else -> messages.emit("""{"type":"result","id":$id,"ok":true,"value":null}""")
            }
        }
    }

    private lateinit var scope: CoroutineScope

    @BeforeEach
    fun setUp() {
        scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Unconfined)
    }

    @AfterEach
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun `player-bridge connect_devices reads prototype getters and Alexa aliases lost by Object_keys`() {
        val node = findNodeBinary()
        assumeTrue(node != null, "Node runtime not found; skipping live JS VM check")
        val bridgeJs = checkNotNull(javaClass.getResource("/bridge/player-bridge.js")) { "player-bridge.js missing" }.readText()

        val probeScript = """
            const posted = [];
            globalThis.window = globalThis;
            globalThis.Document = class {};
            globalThis.HTMLMediaElement = class {};
            globalThis.Node = class {};
            globalThis.Window = class {};
            globalThis.MutationObserver = class { observe() {} disconnect() {} };
            globalThis.PerformanceObserver = class { observe() {} };
            globalThis.SoundNestHost = { postMessage: msg => posted.push(JSON.parse(msg)) };

            class ProtoConnectDevice {
              constructor(raw) { Object.defineProperty(this, '_raw', { value: raw, enumerable: false }); this.id = raw.id; }
              get name() { return this._raw.name; }
              get displayName() { return this._raw.displayName; }
              get deviceAliases() { return this._raw.deviceAliases; }
              get brandDisplayName() { return this._raw.brandDisplayName; }
              get modelDisplayName() { return this._raw.modelDisplayName; }
              get type() { return this._raw.type; }
              get isActive() { return this._raw.isActive; }
              get isLocal() { return this._raw.isLocal; }
              get volume() { return this._raw.volume; }
            }

            const fakeMap = new Map([
              [Symbol('ConnectDevicesAPI'), {
                getDevices: async () => [
                  new ProtoConnectDevice({
                    id: 'echo-1',
                    name: '',
                    displayName: '',
                    deviceAliases: { '0': { id: 'amzn1', name: 'Kitchen Alexa' } },
                    brandDisplayName: 'Amazon',
                    modelDisplayName: 'Echo',
                    type: 'SPEAKER',
                    isActive: true,
                    isLocal: false,
                    volume: 0.5,
                  }),
                  new ProtoConnectDevice({
                    id: 'sonos-1',
                    name: 'Playroom Sonos',
                    displayName: 'Playroom Sonos',
                    brandDisplayName: 'Sonos',
                    modelDisplayName: 'One',
                    type: 'SPEAKER',
                    isActive: false,
                    isLocal: false,
                    volume: 0.3,
                  }),
                ]
              }],
              [Symbol('PlayerAPI'), { getEvents: () => ({ addListener() {} }), getState: () => null, getQueue: () => null }],
              [Symbol('PlaybackAPI'), { getVolume: () => 1 }],
              [Symbol('LibraryAPI'), { getEvents: () => ({ addListener() {} }), contains: async () => [] }],
              [Symbol('PlatformAutoplayAPI'), {}],
              [Symbol('TokenProvider'), { getToken: async () => null }],
            ]);
            const mainEl = {
              '__reactContainer${'$'}test': {
                memoizedProps: {
                  value: {
                    getRegistry: () => ({ _map: fakeMap, resolve: k => fakeMap.get(k) }),
                    getGraphQLLoader: () => async () => ({}),
                  }
                }
              },
              querySelectorAll: () => [],
            };
            globalThis.document = {
              addEventListener() {},
              getElementById: id => (id === 'main' ? mainEl : null),
              body: mainEl,
            };
            globalThis.addEventListener = () => {};

            $bridgeJs
            (async () => {
              // Prove service.call (Object.keys) loses prototype getters while connect.devices preserves them
              await window.Myspoti.call(99, 'service.call', { service: 'ConnectDevicesAPI', method: 'getDevices', args: [] });
              const broken = posted.find(p => p.id === 99);
              if (broken && broken.value && broken.value[0] && broken.value[0].name) {
                throw new Error('Expected Object.keys() serialization to miss prototype getter');
              }
              await window.Myspoti.call(1, 'connect.devices', {});
              console.log(JSON.stringify(posted.find(p => p.id === 1)));
              process.exit(0);
            })().catch(e => { console.error(e); process.exit(1); });
        """.trimIndent()

        val proc = ProcessBuilder(node, "-e", probeScript).redirectErrorStream(true).start()
        val out = proc.inputStream.bufferedReader().readText().trim()
        val exit = proc.waitFor()
        assertEquals(0, exit, "Node script failed: $out")
        val line = out.lineSequence().last { it.startsWith("{") }
        val res = Json.parseToJsonElement(line).jsonObject
        assertEquals("true", res["ok"]?.toString(), "Expected connect.devices to succeed, got: $line")
        val arr = res["value"]!!.jsonArray
        assertEquals(2, arr.size)
        assertEquals("\"Kitchen Alexa\"", arr[0].jsonObject["name"]?.toString())
        assertEquals("\"Playroom Sonos\"", arr[1].jsonObject["name"]?.toString())
    }

    @Test
    fun `SpotifyDevices refresh uses connect_devices and resolves Alexa aliases brand model and human fallback`() = runTest {
        val payload = """
            [
              {"id":"d-direct","name":"Living Room Speaker","type":"SPEAKER","isActive":false,"isLocal":false,"volume":0.6},
              {"id":"d-alexa-map","name":"","aliases":{"0":{"id":"amzn1","name":"Emma Echo Dot"}},"type":"SPEAKER","isActive":true,"isLocal":false,"volume":0.4},
              {"id":"d-alexa-arr","name":"   ","device_aliases":[{"name":"Kitchen Echo Show"}],"type":"AVR","isActive":false,"isLocal":false,"volume":0.5},
              {"id":"d-brand","name":"","brandDisplayName":"Amazon","modelDisplayName":"Echo Pop","type":"SPEAKER","isActive":false,"isLocal":false},
              {"id":"d-dedup-brand","name":"","brand":"Sonos","model":"Sonos Roam","type":"SPEAKER","isActive":false,"isLocal":false},
              {"id":"d-anon","name":"","type":"CAST_AUDIO","isActive":false,"isLocal":false}
            ]
        """.trimIndent()
        val host = FakeConnectHost(connectDevicesJson = payload)
        val bridge = Bridge(host, scope)
        val devices = SpotifyDevices(bridge)

        devices.refresh()

        assertTrue("connect.devices" in host.commands, "Expected SpotifyDevices.refresh() to call connect.devices")
        val list = devices.devices.value
        assertEquals(6, list.size)
        assertEquals("Living Room Speaker", list[0].name)
        assertEquals("Emma Echo Dot", list[1].name)
        assertTrue(list[1].active)
        assertEquals("Kitchen Echo Show", list[2].name)
        assertEquals("Amazon Echo Pop", list[3].name)
        assertEquals("Sonos Roam", list[4].name)
        assertEquals("Speaker", list[5].name)
    }

    @Test
    fun `SpotifyDevices refresh falls back to ConnectDevicesAPI getDevices when bridge is older`() = runTest {
        val fallback = """[{"id":"d-1","displayName":"Fallback Alexa","type":"SPEAKER","isActive":false,"isLocal":false}]"""
        val host = FakeConnectHost(connectDevicesJson = null, fallbackServiceJson = fallback)
        val bridge = Bridge(host, scope)
        val devices = SpotifyDevices(bridge)

        devices.refresh()

        assertEquals(listOf("connect.devices", "service.call"), host.commands)
        assertEquals("Fallback Alexa", devices.devices.value.single().name)
    }

    @Test
    fun `SpotifyDevices refresh deduplicates multiple local devices (WebView and NativeEngine)`() = runTest {
        val payload = """
            [
              {"id":"webview-local","name":"Web Player (Chrome)","type":"COMPUTER","isActive":false,"isLocal":true},
              {"id":"native-local","name":"Phone of Sam","type":"SMARTPHONE","isActive":true,"isLocal":false},
              {"id":"remote-speaker","name":"Kitchen Echo","type":"SPEAKER","isActive":false,"isLocal":false}
            ]
        """.trimIndent()
        val host = FakeConnectHost(connectDevicesJson = payload)
        val bridge = Bridge(host, scope)
        val devices = SpotifyDevices(bridge)
        devices.ownDeviceId = { "native-local" }

        devices.refresh()

        val list = devices.devices.value
        assertEquals(2, list.size)
        assertTrue(list[0].local)
        assertTrue(list[0].active, "Deduplicated local device should remain active when NativeEngine is active")
        assertEquals("Web Player (Chrome)", list[0].name)
        assertFalse(list[1].local)
        assertEquals("Kitchen Echo", list[1].name)
    }

    @Test
    fun `SpotifyDevices refresh hides orphaned NativeEngine device ids via ownDeviceIds`() = runTest {
        val payload = """
            [
              {"id":"webview-local","name":"Joris","type":"COMPUTER","isActive":false,"isLocal":true},
              {"id":"orphan-native-1","name":"Web Player (Chrome)","type":"COMPUTER","isActive":true,"isLocal":false},
              {"id":"native-current","name":"Joris","type":"COMPUTER","isActive":false,"isLocal":false},
              {"id":"remote-speaker","name":"Kitchen Echo","type":"SPEAKER","isActive":false,"isLocal":false}
            ]
        """.trimIndent()
        val host = FakeConnectHost(connectDevicesJson = payload)
        val bridge = Bridge(host, scope)
        val devices = SpotifyDevices(bridge)
        devices.ownDeviceId = { "native-current" }
        devices.ownDeviceIds = { setOf("native-current", "orphan-native-1") }

        devices.refresh()

        val list = devices.devices.value
        assertEquals(2, list.size)
        assertTrue(list[0].local)
        assertTrue(list[0].active)
        assertFalse(list[1].local)
        assertEquals("Kitchen Echo", list[1].name)
    }

    @Test
    fun `SpotifyDevices transfer delegates to AccountAudio when holdsPlayback is true`() = runTest {
        val host = FakeConnectHost(connectDevicesJson = "[]")
        val bridge = Bridge(host, scope)
        val devices = SpotifyDevices(bridge)
        val audio = FakeAccountAudio(holdsPlayback = true)
        devices.audio = audio

        devices.transfer("remote-echo-1", play = true, aliasId = "1")

        assertEquals(Triple("remote-echo-1", true, "1"), audio.transferToCalledWith)
        assertFalse("connect.transfer" in host.commands)
        assertFalse("service.call" in host.commands)
    }

    @Test
    fun `SpotifyDevices transfer falls back to connect_transfer when AccountAudio does not hold playback`() = runTest {
        val host = FakeConnectHost(connectDevicesJson = "[]")
        val bridge = Bridge(host, scope)
        val devices = SpotifyDevices(bridge)
        val audio = FakeAccountAudio(holdsPlayback = false)
        devices.audio = audio

        devices.transfer("28fa3b85-4e54-4429-9383-0bad54fa70e8::a_1", play = false)

        assertNull(audio.transferToCalledWith)
        assertTrue("connect.transfer" in host.commands)
    }

    @Test
    fun `SpotifyDevices transfer yields AccountAudio when fallback connect_transfer succeeds`() = runTest {
        val host = FakeConnectHost(connectDevicesJson = "[]", connectTransferJson = """{"ok":true}""")
        val bridge = Bridge(host, scope)
        val devices = SpotifyDevices(bridge)
        val audio = FakeAccountAudio(holdsPlayback = true, transferSucceeds = false)
        devices.audio = audio

        devices.transfer("28fa3b85-4e54-4429-9383-0bad54fa70e8::a_1", play = true)

        assertTrue(audio.yieldPlaybackCalled, "Fallback transfer success must yield NativeAudio to prevent split-brain")
    }

    @Test
    fun `SpotifyDevices transfer throws when connect_transfer reports ok=false`() = runTest {
        val host = FakeConnectHost(connectDevicesJson = "[]", connectTransferJson = """{"ok":false}""")
        val bridge = Bridge(host, scope)
        val devices = SpotifyDevices(bridge)

        val res = runCatching { devices.transfer("28fa3b85-4e54-4429-9383-0bad54fa70e8::a_1", play = true) }
        assertTrue(res.isFailure, "Expected failed connect.transfer ({ok:false}) to fail instead of silently succeeding")
    }

    @Test
    fun `SpotifyDevices setVolume and pause split Harmony composite alias IDs into wire URL and target_alias_id`() = runTest {
        val sent = mutableListOf<Triple<String, String, String?>>()
        val host = FakeConnectHost(connectDevicesJson = """[{"id":"local-dev","name":"Pixel","type":"COMPUTER","isActive":false,"isLocal":true}]""")
        val bridge = Bridge(host, scope)
        val devices = SpotifyDevices(bridge, sender = { method, url, body ->
            sent += Triple(method, url, body)
            200 to "{}"
        })
        devices.ownDeviceId = { "local-dev" }

        assertTrue(devices.setVolume("28fa3b85-4e54-4429-9383-0bad54fa70e8::a_1", 0.5))
        assertTrue(devices.pause("28fa3b85-4e54-4429-9383-0bad54fa70e8::a_1"))

        assertEquals(2, sent.size)
        val vol = sent[0]
        assertEquals("PUT", vol.first)
        assertTrue(vol.second.endsWith("/connect/volume/from/local-dev/to/28fa3b85-4e54-4429-9383-0bad54fa70e8"), "got ${vol.second}")
        val volJson = Json.parseToJsonElement(vol.third!!).jsonObject
        assertEquals("1", volJson["command_options"]!!.jsonObject["target_alias_id"]!!.toString())

        val pause = sent[1]
        assertEquals("POST", pause.first)
        assertTrue(pause.second.endsWith("/player/command/from/local-dev/to/28fa3b85-4e54-4429-9383-0bad54fa70e8"), "got ${pause.second}")
        val pauseJson = Json.parseToJsonElement(pause.third!!).jsonObject
        assertEquals("1", pauseJson["target_alias_id"]!!.toString())
    }

    @Test
    fun `player-bridge connect_transfer calls harmony transfer with composed alias id and paused flag and returns ok`() {
        val node = findNodeBinary()
        assumeTrue(node != null, "Node runtime not found; skipping live JS VM check")
        val bridgeJs = checkNotNull(javaClass.getResource("/bridge/player-bridge.js")) { "player-bridge.js missing" }.readText()

        val probeScript = """
            const posted = [];
            const transferCalls = [];
            globalThis.window = globalThis;
            globalThis.Document = class {};
            globalThis.HTMLMediaElement = class {};
            globalThis.Node = class {};
            globalThis.Window = class {};
            globalThis.MutationObserver = class { observe() {} disconnect() {} };
            globalThis.PerformanceObserver = class { observe() {} };
            globalThis.SoundNestHost = { postMessage: msg => posted.push(JSON.parse(msg)) };

            const fakeMap = new Map([
              [Symbol('ConnectTransferAPI'), {
                harmony: {
                  transfer: async (targetId, opts) => {
                    transferCalls.push({ targetId, opts });
                    return targetId.includes('fail') ? false : true;
                  }
                },
                transferPlayback: async () => { throw new Error('Should prefer harmony.transfer'); }
              }],
              [Symbol('PlayerAPI'), { getEvents: () => ({ addListener() {} }), getState: () => null, getQueue: () => null }],
              [Symbol('PlaybackAPI'), { getVolume: () => 1 }],
              [Symbol('LibraryAPI'), { getEvents: () => ({ addListener() {} }), contains: async () => [] }],
              [Symbol('PlatformAutoplayAPI'), {}],
              [Symbol('TokenProvider'), { getToken: async () => null }],
            ]);
            const mainEl = {
              '__reactContainer${'$'}test': {
                memoizedProps: {
                  value: {
                    getRegistry: () => ({ _map: fakeMap, resolve: k => fakeMap.get(k) }),
                    getGraphQLLoader: () => async () => ({}),
                  }
                }
              },
              querySelectorAll: () => [],
            };
            globalThis.document = { addEventListener() {}, getElementById: id => (id === 'main' ? mainEl : null), body: mainEl };
            globalThis.addEventListener = () => {};

            $bridgeJs
            (async () => {
              await window.Myspoti.call(1, 'connect.transfer', { deviceId: '28fa-uuid', aliasId: '1', play: false });
              await window.Myspoti.call(2, 'connect.transfer', { deviceId: 'fail-uuid::a_1', play: true });
              console.log(JSON.stringify({ calls: transferCalls, r1: posted.find(p => p.id === 1), r2: posted.find(p => p.id === 2) }));
              process.exit(0);
            })().catch(e => { console.error(e); process.exit(1); });
        """.trimIndent()

        val proc = ProcessBuilder(node, "-e", probeScript).redirectErrorStream(true).start()
        val out = proc.inputStream.bufferedReader().readText().trim()
        val exit = proc.waitFor()
        assertEquals(0, exit, "Node script failed: $out")
        val line = out.lineSequence().last { it.startsWith("{") }
        val res = Json.parseToJsonElement(line).jsonObject
        val calls = res["calls"]!!.jsonArray
        assertEquals(2, calls.size)
        assertEquals("\"28fa-uuid::a_1\"", calls[0].jsonObject["targetId"]?.toString())
        assertEquals("true", calls[0].jsonObject["opts"]!!.jsonObject["paused"]?.toString())
        assertEquals("true", res["r1"]!!.jsonObject["value"]!!.jsonObject["ok"]?.toString())
        assertEquals("\"fail-uuid::a_1\"", calls[1].jsonObject["targetId"]?.toString())
        assertEquals("false", calls[1].jsonObject["opts"]!!.jsonObject["paused"]?.toString())
        assertEquals("false", res["r2"]!!.jsonObject["value"]!!.jsonObject["ok"]?.toString())
    }

    @Test
    fun `SpotifyPlayer play routes remotely and never calls NativeAudio when remoteSelected is true`() = runTest {
        val host = FakeConnectHost(connectDevicesJson = "[]")
        val bridge = Bridge(host, scope)
        val player = SpotifyPlayer(bridge, scope)
        val audio = FakeAccountAudio(holdsPlayback = false)
        player.audio = audio
        player.remoteSelected = { true }

        player.play("spotify:album:123", trackUri = "spotify:track:abc", index = 0, positionMs = 0L)

        assertNull(audio.lastContextUri, "NativeAudio.play must NOT be called when remoteSelected is true")
        assertTrue("player.play" in host.commands, "Playback must route to the remote Connect player")
    }

    @Test
    fun `SpotifyDevices refresh treats hobs_ prefixed NativeEngine device as local and merges it`() = runTest {
        val rawNativeId = "6d42532e7205695dab3537b1359ef60a7a06eec2"
        val hobsNativeId = "hobs_${rawNativeId.take(35)}"
        val host = FakeConnectHost(
            connectDevicesJson = """
                [
                  {"id":"0b6792a26eb2db3348114c7750fc33a80247edb8","type":"computer","isActive":false,"isLocal":true,"volume":1,"name":"Pixel 7a"},
                  {"id":"$hobsNativeId","type":"smartphone","isActive":true,"isLocal":false,"volume":1,"name":"Pixel 7a"}
                ]
            """.trimIndent(),
        )
        val bridge = Bridge(host, scope)
        host.messages.emit("""{"type":"ready"}""")
        val devices = SpotifyDevices(bridge)
        devices.ownDeviceId = { rawNativeId }

        devices.refresh()

        assertEquals(1, devices.devices.value.size, "NativeEngine hobs_ device must merge into the single local device")
        val only = devices.devices.value.single()
        assertTrue(only.local, "Merged device must be marked local")
        assertTrue(only.active, "Active state from hobs_ NativeEngine device must propagate to local device")
    }

    private class FakeAccountAudio(
        override val on: Boolean = true,
        override var holdsPlayback: Boolean = true,
        override val deviceId: String? = "native-phone-1",
        private val transferSucceeds: Boolean = true,
    ) : AccountAudio {
        var lastContextUri: String? = null
        var transferToCalledWith: Triple<String, Boolean, String?>? = null
        var pullHereCalled: Boolean = false
        var yieldPlaybackCalled: Boolean = false

        override suspend fun play(contextUri: String, trackUri: String?, index: Int?, positionMs: Long?, order: List<String>?, shuffle: Boolean?) {
            lastContextUri = contextUri
        }
        override suspend fun pause() {}
        override suspend fun resume() {}
        override suspend fun seek(positionMs: Long) {}
        override suspend fun next() {}
        override suspend fun previous() {}
        override suspend fun transferTo(deviceId: String, play: Boolean, aliasId: String?): Boolean {
            transferToCalledWith = Triple(deviceId, play, aliasId)
            return transferSucceeds
        }
        override suspend fun yieldPlayback() {
            yieldPlaybackCalled = true
            holdsPlayback = false
        }
        override suspend fun pullHere(play: Boolean): Boolean {
            pullHereCalled = true
            return true
        }
    }

    private fun findNodeBinary(): String? {
        val candidates = buildList {
            System.getenv("PATH")?.split(File.pathSeparator)?.forEach { dir -> add(File(dir, "node")) }
            add(File(System.getProperty("user.home"), ".local/share/mise/installs/node/lts/bin/node"))
        }
        return candidates.firstOrNull { it.isFile && it.canExecute() }?.absolutePath
    }
}
