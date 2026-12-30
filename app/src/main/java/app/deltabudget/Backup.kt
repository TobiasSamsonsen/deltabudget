package app.deltabudget

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Everything the app knows, as written to a backup file. */
@Serializable
data class Backup(val format: Int, val settings: Settings, val payments: List<Tx>) {
    fun encode() = json.encodeToString(this)

    companion object {
        /** 2 added values and words to [NoteRule], without which its rules would be misread. 3 added categories. 4 added keywords to [NoteRule].
         *  5 added recurring payments, which the budget has room for. 6 takes them from the whole budget of the first month.
         *  7 added purchases that are spread, which would otherwise all count at once. */
        const val FORMAT = 7
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        /** Null if [text] is not a backup, or is from a newer version that this one may misread. */
        fun decode(text: String): Backup? =
            runCatching { json.decodeFromString<Backup>(text) }.getOrNull()?.takeIf { it.format in 1..FORMAT }?.let { it.copy(settings = it.settings.repaired()) }
    }
}

private const val REMIND_DAYS = 30

/** Whether it is time to remind the user: a month since the last backup, or since the start, and since they put it away. */
fun Settings.backupDue(ledger: Ledger, now: Long): Boolean {
    val since = if (lastBackup > 0) lastBackup else ledger.txs.minOfOrNull { it.time } ?: return false
    return now - since >= REMIND_DAYS * DAY_MS && now.toDate().toEpochDay() - backupAskedAway >= REMIND_DAYS &&
        ledger.txs.any { it.time > lastBackup }
}

/** A table for Excel or Sheets. Semicolons and decimal commas are what a Norwegian spreadsheet expects. */
fun csv(ledger: Ledger, settings: Settings = Settings(), zone: ZoneId = ZoneId.systemDefault()): String {
    fun kroner(ore: Long) = "%s%d,%02d".format(if (ore < 0) "-" else "", kotlin.math.abs(ore) / 100, kotlin.math.abs(ore) % 100)
    fun text(s: String): String {
        // A cell starting with one of these would be run as a formula.
        val safe = if (s.firstOrNull() in setOf('=', '+', '-', '@')) "'$s" else s
        return "\"${safe.replace("\"", "\"\"").replace('\n', ' ')}\""
    }
    val categorizer = Categorizer(settings, ledger)
    fun name(id: String?) = categorizer[id]?.name ?: "Uncategorised"
    val date = DateTimeFormatter.ofPattern("yyyy-MM-dd;HH:mm")
    val rows = ledger.txs.filter { it.status != Status.IGNORED && !(it.isPlanned && it.status == Status.DUPLICATE) }.sortedBy { it.time }.map { tx ->
        listOf(
            Instant.ofEpochMilli(tx.time).atZone(zone).format(date),
            text(tx.payee),
            kroner(-tx.net()),
            if (ledger.counts(tx)) "yes" else "no",
            if (tx.incoming) "" else kroner(ledger.cost(tx)),
            text(ledger.purchasesOf(tx).joinToString(" + ") { it.payee }),
            text(tx.sourceName),
            text(tx.text),
            text(if (categorizer.isIncome(tx)) "" else name(categorizer.main(tx))),
            text(if (tx.parts.isEmpty()) "" else categorizer.split(tx).joinToString(" + ") { "${name(it.category)} ${kroner(it.amount)}" }),
            if (tx.months > 1) "${tx.months}" else "",
        ).joinToString(";")
    }
    // The byte order mark is how Excel recognises UTF-8.
    return "\uFEFF" + (listOf("Date;Time;Name;Amount;Counted;Cost after shares;Pays back;From;Message;Category;Split;Spread over months") + rows).joinToString("\r\n", postfix = "\r\n")
}
