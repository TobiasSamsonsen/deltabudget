package app.deltabudget

import java.time.LocalDate

/**
 * What the categories say about whether [tx] counts, or null when they leave it to everything else. What pays back a
 * purchase follows the purchase. One that is split is left out only if none of it is to count.
 */
fun Categorizer.counts(tx: Tx): Boolean? = when {
    tx.incoming -> if (ledger.purchasesOf(tx).isEmpty()) this[main(tx)]?.countReceived else null
    else -> split(tx).let { all -> if (all.isNotEmpty() && all.all { this[it.category]?.countPaid == false }) false else null }
}

/**
 * The payments that are to count, or no longer to, because what the categories say about them is not the same [after] a
 * change as [before] it. Only those from [since] on, new ones, and [also], so that earlier months stay as they were.
 * One the user has decided about is left alone until then, and exclusions go before the categories.
 */
fun recounted(before: Categorizer, after: Categorizer, since: Long, also: Long? = null): List<Tx> {
    val old = before.ledger.txs.associateBy { it.id }
    val settings = after.settings
    return after.ledger.txs.filter { it.status == Status.COUNTED || it.status == Status.EXCLUDED }.mapNotNull { tx ->
        // Until it was known what it was, nothing was said about it.
        val was = old[tx.id]?.takeIf { it.status != Status.REVIEW }
        if (was != null && tx.time < since && tx.id != also) return@mapNotNull null
        val counts = after.counts(tx)
        if (counts == was?.let(before::counts) || after.ledger.purchasesOf(tx).isNotEmpty()) return@mapNotNull null
        val isIn = (counts ?: settings.countsByItself(tx)) && settings.rules.none { it.matches(tx) }
        tx.copy(status = if (isIn) Status.COUNTED else Status.EXCLUDED, askLink = false).takeIf { it != tx }
    }
}

/** These payments as they will be when the settings go from [old] to [new]. */
fun Ledger.recounted(old: Settings, new: Settings, today: LocalDate): Ledger {
    val changed = recounted(Categorizer(old, this), Categorizer(new, this), new.monthStart(today)).associateBy { it.id }
    return if (changed.isEmpty()) this else Ledger(txs.map { changed[it.id] ?: it })
}

/** When the month that [today] is in started. */
fun Settings.monthStart(today: LocalDate): Long = firstDay(monthOf(today)).startMillis()
