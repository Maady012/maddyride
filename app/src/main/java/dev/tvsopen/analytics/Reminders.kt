package dev.tvsopen.analytics

enum class ReminderUrgency { UNSET, OK, SOON, DUE }

/** A document (insurance / PUC / RC) with its expiry status. */
data class DocumentReminder(
    val key: String,
    val label: String,
    val expiryEpochDay: Long,
    val daysLeft: Long?,
    val urgency: ReminderUrgency,
)

/**
 * Pure date logic for service and document reminders. No Android types, so it
 * stays fully unit-testable.
 */
object ReminderCalculator {
    const val SOON_DAYS = 30L
    const val SERVICE_SOON_KM = 500
    const val SERVICE_SOON_DAYS = 14

    val documents: List<Pair<String, String>> = listOf(
        "insurance" to "Insurance",
        "puc" to "PUC",
        "rc" to "RC",
    )

    fun document(
        key: String,
        label: String,
        expiryEpochDay: Long,
        todayEpoch: Long,
    ): DocumentReminder {
        if (expiryEpochDay <= 0L) {
            return DocumentReminder(key, label, 0L, null, ReminderUrgency.UNSET)
        }
        val daysLeft = expiryEpochDay - todayEpoch
        val urgency = when {
            daysLeft < 0L -> ReminderUrgency.DUE
            daysLeft <= SOON_DAYS -> ReminderUrgency.SOON
            else -> ReminderUrgency.OK
        }
        return DocumentReminder(key, label, expiryEpochDay, daysLeft, urgency)
    }

    fun serviceUrgency(remainingKm: Int, daysLeft: Int?): ReminderUrgency = when {
        remainingKm <= 0 -> ReminderUrgency.DUE
        remainingKm <= SERVICE_SOON_KM ||
            (daysLeft != null && daysLeft <= SERVICE_SOON_DAYS) -> ReminderUrgency.SOON
        else -> ReminderUrgency.OK
    }

    /**
     * One short line per item that needs the rider's attention (due or soon).
     * Empty when everything is OK or unset, so nothing is notified spuriously.
     */
    fun alertLines(
        serviceRemainingKm: Int,
        serviceDays: Int?,
        documents: List<DocumentReminder>,
    ): List<String> {
        val out = mutableListOf<String>()
        when (serviceUrgency(serviceRemainingKm, serviceDays)) {
            ReminderUrgency.DUE -> out.add("Service due now")
            ReminderUrgency.SOON -> out.add(
                "Service due in $serviceRemainingKm km" +
                    (serviceDays?.let { " (~${it}d)" } ?: "")
            )
            else -> Unit
        }
        for (d in documents) {
            val days = d.daysLeft ?: continue
            when (d.urgency) {
                ReminderUrgency.DUE -> out.add("${d.label} expired ${-days} days ago")
                ReminderUrgency.SOON -> out.add(
                    if (days == 0L) "${d.label} expires today" else "${d.label} expires in $days days"
                )
                else -> Unit
            }
        }
        return out
    }
}
