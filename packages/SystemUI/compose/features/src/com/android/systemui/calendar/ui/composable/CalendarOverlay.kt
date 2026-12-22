/*
 * Copyright (C) 2026 The ArfoxOS Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.systemui.calendar.ui.composable

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.provider.CalendarContract
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.android.compose.animation.scene.Back
import com.android.compose.animation.scene.ContentScope
import com.android.compose.animation.scene.ElementKey
import com.android.compose.animation.scene.LowestZIndexContentPicker
import com.android.compose.animation.scene.Swipe
import com.android.compose.animation.scene.UserAction
import com.android.compose.animation.scene.UserActionResult
import com.android.internal.policy.SystemBarUtils
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.plugins.ActivityStarter
import com.android.systemui.scene.domain.interactor.SceneInteractor
import com.android.systemui.scene.shared.model.Overlays
import com.android.systemui.scene.ui.composable.Overlay
import com.android.systemui.shade.domain.interactor.ShadeInteractor
import com.android.systemui.shade.ui.composable.OverlayShade
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext

object CalendarOverlayDefaults {
    object Elements {
        val Panel = ElementKey("CalendarOverlayPanel", contentPicker = LowestZIndexContentPicker)
    }
}

private data class CalendarEventItem(
    val id: Long,
    val title: String,
    val beginMillis: Long,
    val endMillis: Long,
    val allDay: Boolean,
    val color: Int,
)

/** Desktop status bar clock popup displaying an interactive month calendar and events. */
@SysUISingleton
class CalendarOverlay
@Inject
constructor(
    private val sceneInteractor: SceneInteractor,
    private val shadeInteractor: ShadeInteractor,
    private val activityStarter: ActivityStarter,
) : Overlay {

    override val key = Overlays.Calendar
    override val alwaysCompose: Boolean = false

    override val userActions: Flow<Map<UserAction, UserActionResult>> =
        flowOf(
            mapOf(
                Swipe.Up to UserActionResult.HideOverlay(Overlays.Calendar),
                Back to UserActionResult.HideOverlay(Overlays.Calendar),
            )
        )

    override suspend fun activate(): Nothing {
        awaitCancellation()
    }

    @Composable
    override fun ContentScope.Content(modifier: Modifier) {
        val context = LocalContext.current
        val statusBarHeightPx = remember(context) { SystemBarUtils.getStatusBarHeight(context) }

        DisposableEffect(Unit) {
            onDispose { shadeInteractor.setShadeOverlayBounds(null) }
        }

        OverlayShade(
            panelElement = CalendarOverlayDefaults.Elements.Panel,
            alignmentOnWideScreens = Alignment.Start,
            statusBarHeightPx = statusBarHeightPx,
            enableTransparency = false,
            modifier = modifier,
            onScrimClicked = { sceneInteractor.hideOverlay(Overlays.Calendar, "Calendar scrim") },
            onBackgroundPlaced = { bounds, _, _ ->
                shadeInteractor.setShadeOverlayBounds(
                    Rect(
                        bounds.left.roundToInt(),
                        bounds.top.roundToInt(),
                        bounds.right.roundToInt(),
                        bounds.bottom.roundToInt(),
                    )
                )
            },
            header = {},
            content = {
                CalendarCardContent(
                    onOpenCalendarApp = {
                        sceneInteractor.hideOverlay(Overlays.Calendar, "Open calendar app")
                        val calendarIntent =
                            Intent.makeMainSelectorActivity(
                                Intent.ACTION_MAIN,
                                Intent.CATEGORY_APP_CALENDAR,
                            )
                        calendarIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        activityStarter.postStartActivityDismissingKeyguard(calendarIntent, 0)
                    }
                )
            },
        )
    }
}

@Composable
private fun CalendarCardContent(onOpenCalendarApp: () -> Unit) {
    val context = LocalContext.current
    val locale = Locale.getDefault()
    val zoneId = remember { ZoneId.systemDefault() }
    val today = remember { LocalDate.now(zoneId) }
    val displayedMonth = remember(today) { YearMonth.from(today) }
    var selectedDate by remember(today) { mutableStateOf(today) }

    val fullDateFormatter = remember(locale) { DateTimeFormatter.ofPattern("EEEE, MMM d", locale) }
    val monthYearFormatter = remember(locale) { DateTimeFormatter.ofPattern("MMMM yyyy", locale) }
    val timeFormatter = remember(locale) { DateTimeFormatter.ofPattern("HH:mm", locale) }
    val firstDayOfWeek = remember(locale) { WeekFields.of(locale).firstDayOfWeek }

    val daysOfWeek =
        remember(firstDayOfWeek) {
            List(7) { offset -> DayOfWeek.of(((firstDayOfWeek.value - 1 + offset) % 7) + 1) }
        }

    val gridDates =
        remember(displayedMonth, firstDayOfWeek) {
            val firstOfMonth = displayedMonth.atDay(1)
            val leadingDays = (firstOfMonth.dayOfWeek.value - firstDayOfWeek.value + 7) % 7
            val startDate = firstOfMonth.minusDays(leadingDays.toLong())
            List(42) { index -> startDate.plusDays(index.toLong()) }
        }

    var eventsByDate by remember { mutableStateOf<Map<LocalDate, List<CalendarEventItem>>>(emptyMap()) }
    var hasCalendarPermission by remember { mutableStateOf(true) }

    LaunchedEffect(gridDates) {
        val result =
            withContext(Dispatchers.IO) {
                loadEventsForRange(
                    context = context,
                    startDate = gridDates.first(),
                    endDate = gridDates.last(),
                    zoneId = zoneId,
                )
            }
        hasCalendarPermission = result.first
        eventsByDate = result.second
    }

    val selectedEvents = eventsByDate[selectedDate].orEmpty()

    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp)) {
        Text(
            text = today.format(fullDateFormatter),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = displayedMonth.format(monthYearFormatter),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(modifier = Modifier.height(12.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            daysOfWeek.forEach { day ->
                Text(
                    text = day.getDisplayName(TextStyle.NARROW, locale),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        for (week in 0 until 6) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                for (dayIndex in 0 until 7) {
                    val date = gridDates[week * 7 + dayIndex]
                    val inCurrentMonth = YearMonth.from(date) == displayedMonth
                    val isToday = date == today
                    val isSelected = date == selectedDate
                    val hasEvents = !eventsByDate[date].isNullOrEmpty()

                    val containerColor =
                        when {
                            isToday -> MaterialTheme.colorScheme.primary
                            isSelected -> MaterialTheme.colorScheme.secondaryContainer
                            else -> MaterialTheme.colorScheme.surface.copy(alpha = 0f)
                        }
                    val contentColor =
                        when {
                            isToday -> MaterialTheme.colorScheme.onPrimary
                            isSelected -> MaterialTheme.colorScheme.onSecondaryContainer
                            inCurrentMonth -> MaterialTheme.colorScheme.onSurface
                            else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                        }
                    val dotColor =
                        if (isToday) MaterialTheme.colorScheme.onPrimary
                        else MaterialTheme.colorScheme.primary

                    Box(
                        contentAlignment = Alignment.Center,
                        modifier =
                            Modifier.weight(1f)
                                .aspectRatio(1f)
                                .padding(2.dp)
                                .clip(CircleShape)
                                .background(containerColor)
                                .clickable { selectedDate = date },
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = date.dayOfMonth.toString(),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight =
                                    if (isToday || isSelected) FontWeight.SemiBold
                                    else FontWeight.Normal,
                                color = contentColor,
                                textAlign = TextAlign.Center,
                            )
                            if (hasEvents) {
                                Box(
                                    modifier =
                                        Modifier.size(4.dp).clip(CircleShape).background(dotColor)
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(modifier = Modifier.height(10.dp))

        if (!hasCalendarPermission) {
            Text(
                text = "Calendar permission not granted",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else if (selectedEvents.isEmpty()) {
            Text(
                text = "No events on ${selectedDate.format(fullDateFormatter)}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth().heightIn(max = 140.dp),
            ) {
                items(selectedEvents, key = { "${it.id}_${it.beginMillis}" }) { event ->
                    val timeLabel =
                        if (event.allDay) {
                            "All day"
                        } else {
                            val start =
                                Instant.ofEpochMilli(event.beginMillis)
                                    .atZone(zoneId)
                                    .toLocalTime()
                                    .format(timeFormatter)
                            val end =
                                Instant.ofEpochMilli(event.endMillis)
                                    .atZone(zoneId)
                                    .toLocalTime()
                                    .format(timeFormatter)
                            "$start – $end"
                        }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier =
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    MaterialTheme.colorScheme.surfaceContainerHighest.copy(
                                        alpha = 0.6f
                                    )
                                )
                                .clickable(onClick = onOpenCalendarApp)
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        Box(
                            modifier =
                                Modifier.size(8.dp)
                                    .clip(CircleShape)
                                    .background(Color(event.color))
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = event.title.ifBlank { "(No title)" },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = timeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            FilledTonalButton(onClick = onOpenCalendarApp) {
                Text(text = "Open Calendar")
            }
        }
    }
}

private fun loadEventsForRange(
    context: Context,
    startDate: LocalDate,
    endDate: LocalDate,
    zoneId: ZoneId,
): Pair<Boolean, Map<LocalDate, List<CalendarEventItem>>> {
    if (
        context.checkSelfPermission(Manifest.permission.READ_CALENDAR) !=
            PackageManager.PERMISSION_GRANTED
    ) {
        return false to emptyMap()
    }

    val startMillis = startDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
    val endMillis = endDate.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
    val projection =
        arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.DISPLAY_COLOR,
        )

    val byDate = linkedMapOf<LocalDate, MutableList<CalendarEventItem>>()
    try {
        CalendarContract.Instances.query(
                context.contentResolver,
                projection,
                startMillis,
                endMillis,
            )
            ?.use { cursor ->
                val idCol = cursor.getColumnIndex(CalendarContract.Instances.EVENT_ID)
                val titleCol = cursor.getColumnIndex(CalendarContract.Instances.TITLE)
                val beginCol = cursor.getColumnIndex(CalendarContract.Instances.BEGIN)
                val endCol = cursor.getColumnIndex(CalendarContract.Instances.END)
                val allDayCol = cursor.getColumnIndex(CalendarContract.Instances.ALL_DAY)
                val colorCol = cursor.getColumnIndex(CalendarContract.Instances.DISPLAY_COLOR)

                while (cursor.moveToNext()) {
                    val begin = cursor.getLong(beginCol)
                    val end = cursor.getLong(endCol)
                    val allDay = cursor.getInt(allDayCol) != 0
                    val item =
                        CalendarEventItem(
                            id = cursor.getLong(idCol),
                            title = cursor.getString(titleCol).orEmpty(),
                            beginMillis = begin,
                            endMillis = end,
                            allDay = allDay,
                            color = cursor.getInt(colorCol),
                        )
                    val eventDate =
                        Instant.ofEpochMilli(begin)
                            .atZone(if (allDay) ZoneId.of("UTC") else zoneId)
                            .toLocalDate()
                    byDate.getOrPut(eventDate) { mutableListOf() }.add(item)
                }
            }
    } catch (_: SecurityException) {
        return false to emptyMap()
    } catch (_: Exception) {
        return true to emptyMap()
    }

    return true to byDate
}
