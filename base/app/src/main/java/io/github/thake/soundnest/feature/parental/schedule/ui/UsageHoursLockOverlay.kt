/* SPDX-License-Identifier: GPL-3.0-only */
package io.github.thake.soundnest.feature.parental.schedule.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.HourglassEmpty
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.thake.soundnest.R
import io.github.thake.soundnest.core.ui.settings.m3FilledButtonColors
import io.github.thake.soundnest.core.ui.settings.rememberM3SettingsPalette
import io.github.thake.soundnest.feature.parental.schedule.ParentalScheduleController
import io.github.thake.soundnest.feature.parental.security.AppSurface
import io.github.thake.soundnest.feature.parental.security.ParentSecurityManager

/**
 * Calm Material 3 full-screen overlay shown when either:
 * 1. The current clock is outside parent-configured Allowed Listening Hours, OR
 * 2. The overall daily listening time limit has been reached.
 */
@Composable
fun UsageHoursLockOverlay() {
    val context = LocalContext.current
    val state by ParentalScheduleController.state.collectAsState()
    if (!state.isAnyFullLockActive) return

    val palette = rememberM3SettingsPalette()
    val lockedByDailyLimitOnly = !state.isLockedByUsageHours && state.isLockedByDailyOverallLimit

    BackHandler(enabled = true) {}

    Surface(
        color = palette.pageBg.copy(alpha = 0.98f),
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        event.changes.forEach { it.consume() }
                    }
                }
            }
            .testTag("usage_hours_lock_overlay"),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(horizontal = 24.dp),
        ) {
            ElevatedCard(
                shape = RoundedCornerShape(28.dp),
                colors = CardDefaults.elevatedCardColors(
                    containerColor = palette.cardBg,
                    contentColor = palette.text,
                ),
                elevation = CardDefaults.elevatedCardElevation(defaultElevation = 4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 420.dp),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 28.dp, vertical = 32.dp),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = palette.accent.copy(alpha = 0.16f),
                        modifier = Modifier.size(72.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (lockedByDailyLimitOnly) Icons.Rounded.HourglassEmpty else Icons.Rounded.Bedtime,
                                contentDescription = null,
                                tint = palette.accent,
                                modifier = Modifier.size(38.dp),
                            )
                        }
                    }

                    Text(
                        text = stringResource(
                            if (lockedByDailyLimitOnly) R.string.parent_daily_limit_lock_title
                            else R.string.parent_schedule_lock_title,
                        ),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = palette.text,
                        textAlign = TextAlign.Center,
                    )

                    if (lockedByDailyLimitOnly) {
                        val usedMin = (state.dailyTotalUsedMs / 60_000L).toInt()
                        val capMin = ((state.dailyOverallLimitMs ?: 0L) / 60_000L).toInt().coerceAtLeast(1)
                        Text(
                            text = stringResource(R.string.parent_daily_limit_lock_subtitle, usedMin, capMin),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.muted,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.testTag("daily_limit_lock_subtitle"),
                        )
                    } else {
                        state.nextAllowedWindow?.let { next ->
                            val subtitle = if (next.isToday) {
                                stringResource(R.string.parent_schedule_lock_next_today, next.formattedStart)
                            } else {
                                stringResource(R.string.parent_schedule_lock_next_tomorrow, next.formattedStart)
                            }
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.muted,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.testTag("usage_hours_lock_next_time"),
                            )
                        }
                    }

                    Spacer(Modifier.height(8.dp))

                    Button(
                        onClick = {
                            ParentSecurityManager.runProtected(context, AppSurface.PARENT_CONTROLS) {
                                ParentalScheduleController.evaluateNow(context)
                            }
                        },
                        shape = RoundedCornerShape(50),
                        colors = m3FilledButtonColors(palette),
                        modifier = Modifier.testTag("usage_hours_parent_unlock_btn"),
                    ) {
                        Text(
                            text = stringResource(R.string.parent_schedule_lock_parent_unlock),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }
}
