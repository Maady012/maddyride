package dev.tvsopen.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderCalculatorTest {

    @Test
    fun documentUrgencyCoversUnsetOkSoonAndDue() {
        val today = 20_000L
        val unset = ReminderCalculator.document("insurance", "Insurance", 0L, today)
        assertEquals(ReminderUrgency.UNSET, unset.urgency)
        assertEquals(null, unset.daysLeft)

        val ok = ReminderCalculator.document("insurance", "Insurance", today + 45L, today)
        assertEquals(ReminderUrgency.OK, ok.urgency)
        assertEquals(45L, ok.daysLeft)

        val soon = ReminderCalculator.document("puc", "PUC", today + 30L, today)
        assertEquals(ReminderUrgency.SOON, soon.urgency)

        val todayDoc = ReminderCalculator.document("rc", "RC", today, today)
        assertEquals(ReminderUrgency.SOON, todayDoc.urgency)
        assertEquals(0L, todayDoc.daysLeft)

        val due = ReminderCalculator.document("puc", "PUC", today - 3L, today)
        assertEquals(ReminderUrgency.DUE, due.urgency)
        assertEquals(-3L, due.daysLeft)
    }

    @Test
    fun serviceUrgencyUsesKmAndDays() {
        assertEquals(ReminderUrgency.OK, ReminderCalculator.serviceUrgency(4000, 100))
        assertEquals(ReminderUrgency.SOON, ReminderCalculator.serviceUrgency(450, null))
        assertEquals(ReminderUrgency.SOON, ReminderCalculator.serviceUrgency(4000, 10))
        assertEquals(ReminderUrgency.DUE, ReminderCalculator.serviceUrgency(0, 40))
    }

    @Test
    fun alertLinesOnlyIncludeItemsNeedingAttention() {
        val today = 20_000L
        val docs = listOf(
            ReminderCalculator.document("insurance", "Insurance", today + 200L, today),
            ReminderCalculator.document("puc", "PUC", today + 5L, today),
            ReminderCalculator.document("rc", "RC", today - 2L, today),
        )
        val lines = ReminderCalculator.alertLines(450, 12, docs)
        assertTrue(lines.any { it.contains("Service due in 450 km") })
        assertTrue(lines.any { it.contains("PUC expires in 5 days") })
        assertTrue(lines.any { it.contains("RC expired 2 days ago") })
        assertEquals(3, lines.size)

        // Nothing due or soon -> no notification at all.
        val quietDocs = listOf(
            ReminderCalculator.document("insurance", "Insurance", today + 200L, today),
            ReminderCalculator.document("puc", "PUC", 0L, today),
        )
        assertTrue(ReminderCalculator.alertLines(3000, 90, quietDocs).isEmpty())
    }
}
