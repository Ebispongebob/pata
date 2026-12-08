package com.pata.android.feature.search

import com.pata.android.core.model.Activity
import com.pata.android.core.model.StatusEventAction
import com.pata.android.core.model.TimelineItem
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.OffsetDateTime

class TagViewNavigationTest {

    @Test
    fun taskOwnedTimelineItemsOpenTaskInspectorExactlyOnce() {
        val items = listOf(
            TimelineItem.TaskActivityItem(
                id = "activity-1",
                taskId = "task-1",
                taskTitle = "任务一",
                activity = activity(id = "activity-1"),
                effectiveTags = listOf("pata")
            ),
            TimelineItem.TaskCreated(
                id = "created-1",
                taskId = "task-1",
                taskTitle = "任务一",
                at = NOW
            ),
            TimelineItem.TaskStatusChanged(
                id = "status-1",
                taskId = "task-1",
                taskTitle = "任务一",
                action = StatusEventAction.COMPLETED,
                at = NOW
            )
        )

        items.forEach { item ->
            val events = mutableListOf<String>()

            openTagTimelineItem(
                item = item,
                onOpenTaskInspector = { events.add("task:$it") },
                onOpenDay = { events.add("day:$it") }
            )

            assertEquals(listOf("task:task-1"), events)
        }
    }

    @Test
    fun dayActivityTimelineItemOpenDayExactlyOnce() {
        val date = LocalDate.of(2026, 1, 2)
        val item = TimelineItem.DayActivityItem(
            id = "activity-day-1",
            date = date,
            activity = activity(id = "activity-day-1")
        )
        val events = mutableListOf<String>()

        openTagTimelineItem(
            item = item,
            onOpenTaskInspector = { events.add("task:$it") },
            onOpenDay = { events.add("day:$it") }
        )

        assertEquals(listOf("day:2026-01-02"), events)
    }

    private fun activity(id: String): Activity {
        return Activity(
            id = id,
            at = NOW,
            tags = listOf("pata"),
            body = "记录内容"
        )
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-01-02T10:30:00+08:00")
    }
}
