/* SPDX-License-Identifier: GPL-3.0-only */
package io.github.thake.soundnest.feature.parental.schedule.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.thake.soundnest.R
import io.github.thake.soundnest.core.ui.immersive.shell.ImmersiveBarAction
import io.github.thake.soundnest.core.ui.look.LookAlertDialog
import io.github.thake.soundnest.core.ui.settings.M3GroupCard
import io.github.thake.soundnest.core.ui.settings.M3SettingsPalette
import io.github.thake.soundnest.core.ui.settings.M3SettingsScaffold
import io.github.thake.soundnest.core.ui.settings.M3SettingsSwitchRow
import io.github.thake.soundnest.core.ui.settings.m3FilledButtonColors
import io.github.thake.soundnest.core.ui.settings.m3FilterChipColors
import io.github.thake.soundnest.core.ui.settings.m3SettingsBlock
import io.github.thake.soundnest.core.ui.settings.rememberM3SettingsPalette
import io.github.thake.soundnest.feature.parental.remote.settings.RemotePolicySession
import io.github.thake.soundnest.feature.parental.schedule.ContentUsageType
import io.github.thake.soundnest.feature.parental.schedule.DailyUsageLimitsPolicy
import io.github.thake.soundnest.feature.parental.schedule.ParentalScheduleController
import io.github.thake.soundnest.feature.parental.schedule.ScheduleParentalPolicy
import io.github.thake.soundnest.feature.parental.settings.ParentalPolicy
import io.github.thake.soundnest.feature.parental.settings.ParentalPolicyStore
import io.github.thake.soundnest.feature.parental.settings.RuleEntityKind
import io.github.thake.soundnest.feature.parental.settings.RuleLabelStore
import java.time.LocalDate

private data class TimePickerTarget(
    val title: String,
    val initialMinutes: Int,
    val onPicked: (Int) -> Unit,
)

private data class CustomLimitTarget(
    val title: String,
    val initialMinutes: Int?,
    val onPicked: (Int) -> Unit,
)

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ParentScheduleSettingsPage(
    context: Context,
    policy: ParentalPolicy,
    listState: LazyListState,
    back: () -> Unit,
    lockAndExit: () -> Unit,
) {
    val palette = rememberM3SettingsPalette()
    val schedule = policy.schedule.clamped()
    val daily = schedule.dailyLimits
    val runtimeState by ParentalScheduleController.state.collectAsState()
    val isRemoteSession = RemotePolicySession.isActive
    val todayEpochDay = remember { LocalDate.now().toEpochDay() }
    val allowedToday = schedule.usageHoursAllowedEpochDay == todayEpochDay
    val extensionActive = runtimeState.temporaryExtensionUntilMs > 0L ||
        schedule.usageHoursExtensionUntilEpochMs > System.currentTimeMillis()
    val activeBonus = daily.bonusGrant.activeFor(todayEpochDay)

    var pickerTarget by remember { mutableStateOf<TimePickerTarget?>(null) }
    var customLimitTarget by remember { mutableStateOf<CustomLimitTarget?>(null) }

    fun updateSchedule(transform: (ScheduleParentalPolicy) -> ScheduleParentalPolicy) {
        ParentalPolicyStore.update(context) { it.copy(schedule = transform(it.schedule).clamped()) }
    }

    fun updateDailyLimits(transform: (DailyUsageLimitsPolicy) -> DailyUsageLimitsPolicy) {
        updateSchedule { it.copy(dailyLimits = transform(it.dailyLimits).clamped()) }
    }

    M3SettingsScaffold(
        title = stringResource(R.string.parent_schedule_section_title),
        onBack = back,
        listState = listState,
        listTestTag = "parent_schedule_list",
        immersiveActions = {
            ImmersiveBarAction(
                icon = Icons.Rounded.Lock,
                contentDescription = stringResource(R.string.parent_pin_lock),
                onClick = lockAndExit,
            )
        },
    ) { scaffoldPalette ->
        // 1. Allowed Listening Hours
        m3SettingsBlock(key = "schedule:hours", palette = scaffoldPalette) {
            Text(
                text = stringResource(R.string.parent_schedule_hours_header),
                color = scaffoldPalette.muted,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
            )
            M3GroupCard(palette = scaffoldPalette) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    M3SettingsSwitchRow(
                        title = stringResource(R.string.parent_schedule_hours_enable_title),
                        detail = stringResource(R.string.parent_schedule_hours_enable_desc),
                        checked = schedule.usageHoursEnabled,
                        palette = scaffoldPalette,
                        onCheckedChange = { enabled ->
                            updateSchedule { it.copy(usageHoursEnabled = enabled) }
                        },
                        modifier = Modifier.testTag("schedule_usage_hours_toggle"),
                    )

                    if (schedule.usageHoursEnabled) {
                        val weekdayLabel = stringResource(R.string.parent_schedule_weekdays)
                        val weekendLabel = stringResource(R.string.parent_schedule_weekends)
                        val startLabel = stringResource(R.string.parent_schedule_start)
                        val endLabel = stringResource(R.string.parent_schedule_end)

                        TimeWindowRow(
                            label = weekdayLabel,
                            startMinutes = schedule.weekdayWindow.startMinutes,
                            endMinutes = schedule.weekdayWindow.endMinutes,
                            palette = scaffoldPalette,
                            onPickStart = {
                                pickerTarget = TimePickerTarget("$weekdayLabel · $startLabel", schedule.weekdayWindow.startMinutes) { m ->
                                    updateSchedule { it.copy(weekdayWindow = it.weekdayWindow.copy(startMinutes = m)) }
                                }
                            },
                            onPickEnd = {
                                pickerTarget = TimePickerTarget("$weekdayLabel · $endLabel", schedule.weekdayWindow.endMinutes) { m ->
                                    updateSchedule { it.copy(weekdayWindow = it.weekdayWindow.copy(endMinutes = m)) }
                                }
                            },
                        )

                        TimeWindowRow(
                            label = weekendLabel,
                            startMinutes = schedule.weekendWindow.startMinutes,
                            endMinutes = schedule.weekendWindow.endMinutes,
                            palette = scaffoldPalette,
                            onPickStart = {
                                pickerTarget = TimePickerTarget("$weekendLabel · $startLabel", schedule.weekendWindow.startMinutes) { m ->
                                    updateSchedule { it.copy(weekendWindow = it.weekendWindow.copy(startMinutes = m)) }
                                }
                            },
                            onPickEnd = {
                                pickerTarget = TimePickerTarget("$weekendLabel · $endLabel", schedule.weekendWindow.endMinutes) { m ->
                                    updateSchedule { it.copy(weekendWindow = it.weekendWindow.copy(endMinutes = m)) }
                                }
                            },
                        )

                        HorizontalDivider(color = scaffoldPalette.divider)

                        // Reversible "Allow for today" toggle (works locally & via Parent Controller)
                        M3SettingsSwitchRow(
                            title = stringResource(R.string.parent_schedule_allow_today_title),
                            detail = stringResource(R.string.parent_schedule_allow_today_desc),
                            checked = allowedToday,
                            palette = scaffoldPalette,
                            onCheckedChange = { allow ->
                                ParentalScheduleController.setAllowUsageHoursForToday(context, allow)
                            },
                            modifier = Modifier.testTag("schedule_allow_today_toggle"),
                        )

                        // Temporary parent override (+30 / +60 min, synced locally & remotely)
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = if (extensionActive) {
                                    stringResource(R.string.parent_schedule_extension_active)
                                } else {
                                    stringResource(R.string.parent_schedule_extension_title)
                                },
                                color = scaffoldPalette.muted,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                FilledTonalButton(
                                    onClick = { ParentalScheduleController.grantTemporaryExtension(context, 30) },
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = scaffoldPalette.accent.copy(alpha = 0.16f),
                                        contentColor = scaffoldPalette.text,
                                    ),
                                    modifier = Modifier.testTag("schedule_extend_30_btn"),
                                ) {
                                    Text(stringResource(R.string.parent_schedule_extension_plus_30))
                                }
                                FilledTonalButton(
                                    onClick = { ParentalScheduleController.grantTemporaryExtension(context, 60) },
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = scaffoldPalette.accent.copy(alpha = 0.16f),
                                        contentColor = scaffoldPalette.text,
                                    ),
                                    modifier = Modifier.testTag("schedule_extend_60_btn"),
                                ) {
                                    Text(stringResource(R.string.parent_schedule_extension_plus_60))
                                }
                                if (extensionActive) {
                                    TextButton(
                                        onClick = { ParentalScheduleController.clearTemporaryExtension(context) },
                                    ) {
                                        Text(stringResource(R.string.parent_schedule_extension_clear), color = scaffoldPalette.muted)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. Daily Usage Time Limits (Overall + Per Content Type + Bonus Time)
        m3SettingsBlock(key = "schedule:daily_limits", palette = scaffoldPalette) {
            Text(
                text = stringResource(R.string.parent_daily_limits_header),
                color = scaffoldPalette.muted,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
            )
            M3GroupCard(palette = scaffoldPalette) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    M3SettingsSwitchRow(
                        title = stringResource(R.string.parent_daily_limits_enable_title),
                        detail = stringResource(R.string.parent_daily_limits_enable_desc),
                        checked = daily.enabled,
                        palette = scaffoldPalette,
                        onCheckedChange = { enabled ->
                            updateDailyLimits { it.copy(enabled = enabled) }
                        },
                        modifier = Modifier.testTag("schedule_daily_limits_toggle"),
                    )

                    if (daily.enabled) {
                        // Today's usage & bonus status
                        if (!isRemoteSession) {
                            val totalUsedMin = (runtimeState.dailyTotalUsedMs / 60_000L).toInt()
                            val totalCapMin = daily.effectiveOverallLimitMinutes(todayEpochDay)
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = stringResource(R.string.parent_daily_limits_used_today),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = scaffoldPalette.muted,
                                    )
                                    TextButton(
                                        onClick = { ParentalScheduleController.resetDailyUsageToday(context) },
                                        modifier = Modifier.testTag("daily_limits_reset_today_btn"),
                                    ) {
                                        Text(
                                            text = stringResource(R.string.parent_daily_limits_reset_today),
                                            color = scaffoldPalette.muted,
                                            fontSize = 12.sp,
                                        )
                                    }
                                }
                                Text(
                                    text = if (totalCapMin != null) {
                                        stringResource(R.string.parent_daily_limits_used_overall_with_cap, totalUsedMin, totalCapMin)
                                    } else {
                                        stringResource(R.string.parent_daily_limits_used_overall_no_cap, totalUsedMin)
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = scaffoldPalette.text,
                                )
                                if (totalCapMin != null && totalCapMin > 0) {
                                    val progress = (runtimeState.dailyTotalUsedMs.toFloat() / (totalCapMin * 60_000f)).coerceIn(0f, 1f)
                                    LinearProgressIndicator(
                                        progress = { progress },
                                        color = scaffoldPalette.accent,
                                        trackColor = scaffoldPalette.divider,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(6.dp),
                                    )
                                }
                            }
                        }

                        // Bonus time controls (Overall — works both locally & from Parent Controller!)
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = stringResource(R.string.parent_daily_limits_bonus_title),
                                color = scaffoldPalette.muted,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            if (activeBonus.overallMinutes > 0) {
                                AssistChip(
                                    onClick = { ParentalScheduleController.clearDailyBonus(context, type = null) },
                                    label = {
                                        Text(
                                            stringResource(R.string.parent_daily_limits_bonus_active, activeBonus.overallMinutes),
                                            color = scaffoldPalette.text,
                                        )
                                    },
                                    trailingIcon = {
                                        Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp), tint = scaffoldPalette.muted)
                                    },
                                    modifier = Modifier.testTag("daily_limits_bonus_active_chip"),
                                )
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                DailyUsageLimitsPolicy.BONUS_PRESETS.forEach { mins ->
                                    val labelRes = when (mins) {
                                        15 -> R.string.parent_daily_limits_bonus_plus_15
                                        30 -> R.string.parent_daily_limits_bonus_plus_30
                                        else -> R.string.parent_daily_limits_bonus_plus_60
                                    }
                                    FilledTonalButton(
                                        onClick = { ParentalScheduleController.grantDailyBonus(context, type = null, minutes = mins) },
                                        colors = ButtonDefaults.filledTonalButtonColors(
                                            containerColor = scaffoldPalette.accent.copy(alpha = 0.16f),
                                            contentColor = scaffoldPalette.text,
                                        ),
                                        modifier = Modifier.testTag("daily_limits_bonus_overall_${mins}m"),
                                    ) {
                                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(stringResource(labelRes))
                                    }
                                }
                                if (activeBonus.hasAnyBonusFor(todayEpochDay)) {
                                    TextButton(
                                        onClick = { ParentalScheduleController.clearDailyBonus(context, type = null) },
                                        modifier = Modifier.testTag("daily_limits_bonus_clear_btn"),
                                    ) {
                                        Text(stringResource(R.string.parent_daily_limits_bonus_clear), color = scaffoldPalette.muted)
                                    }
                                }
                            }
                        }

                        HorizontalDivider(color = scaffoldPalette.divider)

                        // Overall daily limit selector
                        val overallTitle = stringResource(R.string.parent_daily_limits_overall_title)
                        LimitMinutesSelectorRow(
                            title = overallTitle,
                            currentMinutes = daily.overallMaxMinutes,
                            palette = scaffoldPalette,
                            testTagPrefix = "daily_limit_overall",
                            onSelect = { minutes -> updateDailyLimits { it.copy(overallMaxMinutes = minutes) } },
                            onCustomClick = {
                                customLimitTarget = CustomLimitTarget(overallTitle, daily.overallMaxMinutes) { minutes ->
                                    updateDailyLimits { it.copy(overallMaxMinutes = minutes) }
                                }
                            },
                        )

                        HorizontalDivider(color = scaffoldPalette.divider)

                        // Per-type daily limits
                        Text(
                            text = stringResource(R.string.parent_daily_limits_per_type_title),
                            color = scaffoldPalette.muted,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )

                        ContentUsageType.entries.forEachIndexed { idx, type ->
                            if (idx > 0) HorizontalDivider(color = scaffoldPalette.divider)
                            val typeTitle = contentUsageTypeLabel(type)
                            val baseMinutes = daily.typeMaxMinutes[type]
                            val bonusMinutes = activeBonus.typeMinutes[type] ?: 0
                            val usedMs = runtimeState.dailyUsedByTypeMs[type] ?: 0L
                            val effectiveCapMin = daily.effectiveTypeLimitMinutes(type, todayEpochDay)

                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                LimitMinutesSelectorRow(
                                    title = typeTitle,
                                    currentMinutes = baseMinutes,
                                    subtitle = buildString {
                                        if (!isRemoteSession && (usedMs > 0L || effectiveCapMin != null)) {
                                            val usedMin = (usedMs / 60_000L).toInt()
                                            if (effectiveCapMin != null) append("$usedMin / $effectiveCapMin min")
                                            else append("$usedMin min")
                                        }
                                        if (bonusMinutes > 0) {
                                            if (isNotEmpty()) append(" · ")
                                            append("+$bonusMinutes min Bonus")
                                        }
                                    }.ifBlank { null },
                                    palette = scaffoldPalette,
                                    testTagPrefix = "daily_limit_${type.name.lowercase()}",
                                    onSelect = { minutes ->
                                        updateDailyLimits { d ->
                                            val map = d.typeMaxMinutes.toMutableMap()
                                            if (minutes == null) map.remove(type) else map[type] = minutes
                                            d.copy(typeMaxMinutes = map)
                                        }
                                    },
                                    onCustomClick = {
                                        customLimitTarget = CustomLimitTarget(typeTitle, baseMinutes) { minutes ->
                                            updateDailyLimits { d ->
                                                val map = d.typeMaxMinutes.toMutableMap()
                                                map[type] = minutes
                                                d.copy(typeMaxMinutes = map)
                                            }
                                        }
                                    },
                                )

                                if (!isRemoteSession && effectiveCapMin != null && effectiveCapMin > 0) {
                                    val progress = (usedMs.toFloat() / (effectiveCapMin * 60_000f)).coerceIn(0f, 1f)
                                    LinearProgressIndicator(
                                        progress = { progress },
                                        color = scaffoldPalette.accent,
                                        trackColor = scaffoldPalette.divider,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(4.dp),
                                    )
                                }

                                // Per-type bonus buttons when a limit is configured
                                if (baseMinutes != null) {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        listOf(15, 30).forEach { mins ->
                                            OutlinedButton(
                                                onClick = { ParentalScheduleController.grantDailyBonus(context, type = type, minutes = mins) },
                                                modifier = Modifier.testTag("daily_limit_bonus_${type.name.lowercase()}_${mins}m"),
                                            ) {
                                                Text(
                                                    text = stringResource(
                                                        if (mins == 15) R.string.parent_daily_limits_bonus_plus_15
                                                        else R.string.parent_daily_limits_bonus_plus_30,
                                                    ),
                                                    color = scaffoldPalette.text,
                                                    fontSize = 12.sp,
                                                )
                                            }
                                        }
                                        if (bonusMinutes > 0) {
                                            TextButton(
                                                onClick = { ParentalScheduleController.clearDailyBonus(context, type = type) },
                                            ) {
                                                Text(
                                                    text = stringResource(R.string.parent_daily_limits_bonus_clear),
                                                    color = scaffoldPalette.muted,
                                                    fontSize = 12.sp,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        HorizontalDivider(color = scaffoldPalette.divider)

                        // Manual type overrides (Artists & Albums)
                        Text(
                            text = stringResource(R.string.parent_daily_limits_overrides_title),
                            color = scaffoldPalette.muted,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        val artistEntries = daily.artistTypeOverrides.entries.toList()
                        val albumEntries = daily.albumTypeOverrides.entries.toList()
                        if (artistEntries.isEmpty() && albumEntries.isEmpty()) {
                            Text(
                                text = stringResource(R.string.parent_daily_limits_overrides_empty),
                                color = scaffoldPalette.muted,
                                fontSize = 12.sp,
                            )
                        } else {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                val labels = RuleLabelStore.all(context)
                                artistEntries.forEach { (artistId, type) ->
                                    val label = labels[RuleLabelStore.keyOf(RuleEntityKind.ARTIST.wireKey, artistId)]?.title ?: artistId
                                    val typeText = contentUsageTypeLabel(type)
                                    InputChip(
                                        selected = true,
                                        onClick = {
                                            updateDailyLimits { it.copy(artistTypeOverrides = it.artistTypeOverrides - artistId) }
                                        },
                                        label = { Text("$label · $typeText", maxLines = 1) },
                                        trailingIcon = {
                                            Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                                        },
                                    )
                                }
                                albumEntries.forEach { (albumId, type) ->
                                    val label = labels[RuleLabelStore.keyOf(RuleEntityKind.ALBUM.wireKey, albumId)]?.title ?: albumId
                                    val typeText = contentUsageTypeLabel(type)
                                    InputChip(
                                        selected = true,
                                        onClick = {
                                            updateDailyLimits { it.copy(albumTypeOverrides = it.albumTypeOverrides - albumId) }
                                        },
                                        label = { Text("$label · $typeText", maxLines = 1) },
                                        trailingIcon = {
                                            Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3. Bedtime Inactivity Sleep Timer
        m3SettingsBlock(key = "schedule:bedtime", palette = scaffoldPalette) {
            Text(
                text = stringResource(R.string.parent_schedule_bedtime_header),
                color = scaffoldPalette.muted,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
            )
            M3GroupCard(palette = scaffoldPalette) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    M3SettingsSwitchRow(
                        title = stringResource(R.string.parent_schedule_bedtime_enable_title),
                        detail = stringResource(R.string.parent_schedule_bedtime_enable_desc),
                        checked = schedule.bedtimeInactivityEnabled,
                        palette = scaffoldPalette,
                        onCheckedChange = { enabled ->
                            updateSchedule { it.copy(bedtimeInactivityEnabled = enabled) }
                        },
                        modifier = Modifier.testTag("schedule_bedtime_toggle"),
                    )

                    if (schedule.bedtimeInactivityEnabled) {
                        val afterLabel = stringResource(R.string.parent_schedule_bedtime_after)
                        val untilLabel = stringResource(R.string.parent_schedule_bedtime_until)

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    pickerTarget = TimePickerTarget(afterLabel, schedule.bedtimeStartMinutes) { m ->
                                        updateSchedule { it.copy(bedtimeStartMinutes = m) }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    text = "$afterLabel: ${ScheduleParentalPolicy.formatMinutesOfDay(schedule.bedtimeStartMinutes)}",
                                    color = scaffoldPalette.text,
                                    fontSize = 13.sp,
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    pickerTarget = TimePickerTarget(untilLabel, schedule.bedtimeEndMinutes) { m ->
                                        updateSchedule { it.copy(bedtimeEndMinutes = m) }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    text = "$untilLabel: ${ScheduleParentalPolicy.formatMinutesOfDay(schedule.bedtimeEndMinutes)}",
                                    color = scaffoldPalette.text,
                                    fontSize = 13.sp,
                                )
                            }
                        }

                        Text(
                            text = stringResource(R.string.parent_schedule_inactivity_label),
                            color = scaffoldPalette.muted,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            ScheduleParentalPolicy.INACTIVITY_PRESETS.forEach { minutes ->
                                val selected = schedule.inactivityTimeoutMinutes == minutes
                                FilterChip(
                                    selected = selected,
                                    onClick = { updateSchedule { it.copy(inactivityTimeoutMinutes = minutes) } },
                                    label = { Text(stringResource(R.string.parent_schedule_inactivity_min, minutes)) },
                                    leadingIcon = if (selected) {
                                        { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                    } else null,
                                    colors = m3FilterChipColors(scaffoldPalette),
                                    modifier = Modifier.testTag("schedule_inactivity_${minutes}m"),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    pickerTarget?.let { target ->
        val state = rememberTimePickerState(
            initialHour = target.initialMinutes / 60,
            initialMinute = target.initialMinutes % 60,
            is24Hour = true,
        )
        LookAlertDialog(
            onDismissRequest = { pickerTarget = null },
            containerColor = palette.dialogBg,
            title = {
                Text(target.title, color = palette.text, fontWeight = FontWeight.Bold)
            },
            text = {
                TimePicker(state = state)
            },
            confirmButton = {
                Button(
                    onClick = {
                        target.onPicked(state.hour * 60 + state.minute)
                        pickerTarget = null
                    },
                    colors = m3FilledButtonColors(palette),
                ) {
                    Text(stringResource(android.R.string.ok), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pickerTarget = null }) {
                    Text(stringResource(android.R.string.cancel), color = palette.muted)
                }
            },
        )
    }

    customLimitTarget?.let { target ->
        var text by remember(target) { mutableStateOf(target.initialMinutes?.toString().orEmpty()) }
        val parsed = text.trim().toIntOrNull()
        val valid = parsed != null && parsed in DailyUsageLimitsPolicy.MIN_LIMIT_MINUTES..DailyUsageLimitsPolicy.MAX_LIMIT_MINUTES
        LookAlertDialog(
            onDismissRequest = { customLimitTarget = null },
            containerColor = palette.dialogBg,
            title = {
                Text(
                    text = "${target.title} · ${stringResource(R.string.parent_daily_limits_custom_dialog_title)}",
                    color = palette.text,
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { value -> text = value.filter { it.isDigit() }.take(3) },
                    label = { Text(stringResource(R.string.parent_daily_limits_custom_dialog_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    enabled = valid,
                    onClick = {
                        if (parsed != null) target.onPicked(parsed)
                        customLimitTarget = null
                    },
                    colors = m3FilledButtonColors(palette),
                ) {
                    Text(stringResource(android.R.string.ok), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { customLimitTarget = null }) {
                    Text(stringResource(android.R.string.cancel), color = palette.muted)
                }
            },
        )
    }
}

@Composable
private fun contentUsageTypeLabel(type: ContentUsageType): String = when (type) {
    ContentUsageType.MUSIC -> stringResource(R.string.parent_daily_limits_type_music)
    ContentUsageType.AUDIO_DRAMA -> stringResource(R.string.parent_daily_limits_type_audio_drama)
    ContentUsageType.AUDIOBOOK -> stringResource(R.string.parent_daily_limits_type_audiobook)
    ContentUsageType.PODCAST -> stringResource(R.string.parent_daily_limits_type_podcast)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LimitMinutesSelectorRow(
    title: String,
    currentMinutes: Int?,
    palette: M3SettingsPalette,
    testTagPrefix: String,
    subtitle: String? = null,
    onSelect: (Int?) -> Unit,
    onCustomClick: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = title,
                color = palette.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    color = palette.muted,
                    fontSize = 12.sp,
                )
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val isUnlimited = currentMinutes == null
            FilterChip(
                selected = isUnlimited,
                onClick = { onSelect(null) },
                label = { Text(stringResource(R.string.parent_daily_limits_unlimited)) },
                leadingIcon = if (isUnlimited) {
                    { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                } else null,
                colors = m3FilterChipColors(palette),
                modifier = Modifier.testTag("${testTagPrefix}_unlimited"),
            )
            DailyUsageLimitsPolicy.MINUTE_PRESETS.forEach { minutes ->
                val selected = currentMinutes == minutes
                FilterChip(
                    selected = selected,
                    onClick = { onSelect(minutes) },
                    label = { Text(stringResource(R.string.parent_schedule_inactivity_min, minutes)) },
                    leadingIcon = if (selected) {
                        { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    } else null,
                    colors = m3FilterChipColors(palette),
                    modifier = Modifier.testTag("${testTagPrefix}_${minutes}m"),
                )
            }
            val isCustom = currentMinutes != null && currentMinutes !in DailyUsageLimitsPolicy.MINUTE_PRESETS
            FilterChip(
                selected = isCustom,
                onClick = onCustomClick,
                label = {
                    Text(
                        if (isCustom) stringResource(R.string.parent_schedule_inactivity_min, currentMinutes!!)
                        else stringResource(R.string.parent_daily_limits_custom),
                    )
                },
                leadingIcon = if (isCustom) {
                    { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                } else null,
                colors = m3FilterChipColors(palette),
                modifier = Modifier.testTag("${testTagPrefix}_custom"),
            )
        }
    }
}

@Composable
internal fun TimeWindowRow(
    label: String,
    startMinutes: Int,
    endMinutes: Int,
    palette: M3SettingsPalette,
    onPickStart: () -> Unit,
    onPickEnd: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            color = palette.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            OutlinedButton(onClick = onPickStart, modifier = Modifier.weight(1f)) {
                Text(
                    text = "${stringResource(R.string.parent_schedule_start)}: ${ScheduleParentalPolicy.formatMinutesOfDay(startMinutes)}",
                    color = palette.text,
                    fontSize = 13.sp,
                )
            }
            Spacer(Modifier.width(2.dp))
            OutlinedButton(onClick = onPickEnd, modifier = Modifier.weight(1f)) {
                Text(
                    text = "${stringResource(R.string.parent_schedule_end)}: ${ScheduleParentalPolicy.formatMinutesOfDay(endMinutes)}",
                    color = palette.text,
                    fontSize = 13.sp,
                )
            }
        }
    }
}
