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
        /** 2 added values and words to [NoteRule], without which its rules would be misread. 3 added categories. 4 added keywords to [NoteRule]. */
        const val FORMAT = 4
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        /** Null if [text] is not a backup, or is from a newer version that this one may misread. */
        fun decode(text: String): Backup? =
            runCatching { json.decodeFromString<Backup>(text) }.getOrNull()?.takeIf { it.format in 1..FORMAT }
    }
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
    val rows = ledger.txs.filter { it.status != Status.IGNORED }.sortedBy { it.time }.map { tx ->
        listOf(
            Instant.ofEpochMilli(tx.time).atZone(zone).format(date),
            text(tx.payee),
            kroner(-tx.net()),
            if (ledger.counts(tx)) "yes" else "no",
            if (tx.incoming) "" else kroner(ledger.cost(tx)),
            text(ledger.purchaseOf(tx)?.payee.orEmpty()),
            text(tx.sourceName),
            text(tx.text),
            text(if (categorizer.isIncome(tx)) "" else name(categorizer.main(tx))),
            text(if (tx.parts.isEmpty()) "" else categorizer.split(tx).joinToString(" + ") { "${name(it.category)} ${kroner(it.amount)}" }),
        ).joinToString(";")
    }
    // The byte order mark is how Excel recognises UTF-8.
    return "\uFEFF" + (listOf("Date;Time;Name;Amount;Counted;Cost after shares;Pays back;From;Message;Category;Split") + rows).joinToString("\r\n", postfix = "\r\n")
}
