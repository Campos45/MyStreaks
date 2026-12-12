package pt.ipt.mystreaks

import org.junit.Assert.assertEquals
import org.junit.Test
import pt.ipt.mystreaks.utils.AlarmScheduler

class AlarmSchedulerTest {

    @Test
    fun notificationIds_areDisjointAcrossEntitiesWithSameId() {
        val ids = (1..20).flatMap { entityId ->
            listOf(
                AlarmScheduler.streakNotificationId(entityId),
                AlarmScheduler.taskNotificationId(entityId, isWeekReminder = false),
                AlarmScheduler.taskNotificationId(entityId, isWeekReminder = true)
            )
        }
        assertEquals(60, ids.toSet().size)
    }
}
