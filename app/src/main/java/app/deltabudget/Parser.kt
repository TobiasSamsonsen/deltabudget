package app.deltabudget

import kotlin.math.abs

/** The parts of a notification that matter here. */
data class Note(
    val pkg: String,
    val appName: String,
    val key: String,
    val time: Long,
    val title: String,
    val body: String,
) {
    val text get() = listOf(title, body).filter(String::isNotBlank).joinToString("\n")

    /** Whether this is [other] again: seen anew when the listener reconnects, or reposted by its app. */
    fun repeats(other: Note) = repeats(other.key, other.time, other.text)

    fun repeats(otherKey: String, otherTime: Long, otherText: String) = key == otherKey &&
        (time == otherTime || text == otherText && abs(time - otherTime) < REPOST_WINDOW_MS)

    /** Whether its app has posted something else in its place since [then]. Two alike with that in between are not the same. */
    private fun isAnew(then: Long, sameKey: List<Long>) = then != time && sameKey.any { it > then && it < time }

    /** The one of [known] that was made from this. */
    fun recorded(known: List<Tx>): Tx? {
        val same = known.filter { it.key == key }
        return same.filter { repeats(it.key, it.time, it.text) && !isAnew(it.time, same.map(Tx::time)) }.minByOrNull { abs(it.time - time) }
    }

    fun isIn(notes: List<Note>): Boolean {
        val same = notes.filter { it.key == key }
        return same.any { repeats(it) && !isAnew(it.time, same.map(Note::time)) }
    }
}

/**
 * [incoming] is null when the direction could not be determined. [balance] is what the bank said was left
 * on the account afterwards.
 */
data class Parsed(
    val amount: Long,
    val incoming: Boolean?,
    val payee: String,
    val refund: Boolean = false,
    val balance: Long? = null,
)

/**
 * Finds the payment in a notification. Bulder's purchases have a fixed form; for everything else the
 * wordings are not known, so this looks for general Norwegian and English phrases. What it is unsure about gets no direction
 * and is put before the user instead of being guessed at.
 */
object Parser {
    private const val WS = "[ \\u00A0\\u202F]"
    internal const val NUMBER =
        "(?:\\d{1,3}(?:[ \\u00A0\\u202F.]\\d{3})+(?!\\d)|\\d{1,3}(?:,\\d{3})+(?=\\.\\d{2})|\\d{1,9})(?:[.,]\\d{1,2}(?!\\d))?"
    private const val CURRENCY = "(?:kroner|nok|kr)"
    private val before = Regex("(?<!\\p{L})([-−+]?)$CURRENCY\\.?$WS*([-−+]?)($NUMBER)", RegexOption.IGNORE_CASE)
    private val after =
        Regex("(?<![\\d.,])([-−+]?)($NUMBER)$WS*(?:,-|$CURRENCY(?!\\p{L}))", RegexOption.IGNORE_CASE)
    private val shortDate = Regex("""\d{1,2}\.\d{1,2}""")

    /** Bulder: "124,56 kr (4 321,50 kr igjen)", with the shop as the text. */
    private val bulder =
        Regex("([-−+]?)($NUMBER)$WS*kr$WS*\\([-−]?($NUMBER)$WS*kr igjen\\)", RegexOption.IGNORE_CASE)

    /** What a stored Bulder message said was left on the account. Its title is the first line. */
    fun balance(text: String): Long? =
        bulder.matchEntire(text.substringBefore('\n').trim())?.groupValues?.get(3)?.let(::toOre)

    private fun phrases(vararg p: String) = Regex(p.joinToString("|"), RegexOption.IGNORE_CASE)

    private val balance = phrases("saldo", "balance", "disponib", "tilgjengelig", "available", "beløpsgrense", "limit")

    /** Mentions an amount, but no money has moved. */
    private val notPayment = phrases(
        "forespørsel", "ber (deg )?om", "bedt (deg )?om", "request", "faktura", "invoice", "forfall", "\\bdue\\b",
        "godkjenn", "approve", "bekreft", "confirm", "\\bkode", "\\bcode", "avvist", "avslått", "declined",
        "ikke gjennomført", "mislyk", "mislykke", "failed", "rabatt", "discount", "tilbud", "kampanje", "\\bvinn",
        "påminnelse", "reminder", "venter på", "ikke dekning", "ikke nok", "insufficient",
    )

    /** Someone asks for money, also with a bill. Narrow, since "Kari betalte forespørselen din" is a payment. */
    private val request = phrases(
        "\\b(ber|bedt) ((deg|dere) )?om (å (betale|vippse) )?((kr|nok)\\.?$WS*)?\\d",
        "\\b(ny|en) (betalings)?forespørsel", "\\bforespørsel fra",
        "\\b(new|a) (payment |money )?request", "(?<!your )\\brequest (for|from)\\b",
        "(?<!the )\\brequest(s|ed|ing) ((kr|nok)\\.?$WS*)?\\d",
        // Bulder: "Ny eFaktura fra Utleier"
        "\\b(ny|new) (e-?)?(faktura|invoice)(?![\\s\\S]*\\b(betalt|paid)\\b)",
    )

    /** The shop did not take the money after all, or takes another amount instead. Bulder: "Kiwi har avsluttet reservasjon". */
    private const val RELEASED = "avsluttet reservasjon|reservasjon(en)? (er |ble |har blitt )?(avsluttet|opphevet|slettet|frigitt|kansellert)|" +
        "reservation (is |was |has been )?(released|removed|cancell?ed)|(released|cancell?ed) (the |your )?reservation"
    private val refund = phrases("refu", "tilbakebetal", "kreditert", "\\breturn", RELEASED)
    private val salary = phrases("\\blønn", "\\bsalary", "\\bpayroll", "\\btrygd", "\\bpensjon", "\\bstipend")
    private val incoming = phrases(
        "(sendte|sendt|vippset|vippsa|betalte|betalt|overførte|overført) (til )?deg", "til deg", "mottatt", "mottok",
        "du fikk", "har fått", "innbetal", "innskudd", "satt inn", "inn på", "gått inn", "\\blønn",
        "received", "sent you", "paid you", "deposit", "to you\\b", "incoming", "\\bsalary",
    )
    private val outgoing = phrases(
        "du betalte", "du har betalt", "betalt", "betaling", "kjøp", "trukket", "trekk", "belast", "brukt",
        "du sendte", "du har sendt", "sendt", "overfør", "utbetal", "ut av konto", "uttak", "reserver",
        "purchase", "paid", "payment", "spent", "charged", "you sent", "withdraw", "debited", "transaction",
    )

    private const val NAME_END = "(?= med | for | kl\\.? | den | på konto| fra konto| til konto| with | on | using |[,\\n(]|[.!](?: |\\n|$)|$)"
    private val sender = Regex("(?:^|\\n|[.!:] )([\\p{Lu}][^\\n.!:\\d]{1,40}?) (?:har |has )?(?:sendte|sendt|vippset|betalte|overførte|sent|paid) (?:deg|you)")
    private val releaser = Regex("(?:^|\\n)([^\\n]{2,60}?) (?:har |has )?(?:avsluttet|released|cancell?ed) (?:the |your )?reserva(?:sjon|tion)", RegexOption.IGNORE_CASE)
    private val from = Regex("\\b(?:fra|Fra|from|From) ([\\p{Lu}\\d][^\\n]*?)$NAME_END")
    private val to = Regex("(?:^|[\\s])(?:til|Til|hos|Hos|på|at|At|to|To) ([\\p{Lu}\\d][^\\n]*?)$NAME_END")

    /** Whether number [i] is what is left on an account, going by what stands before it. */
    fun isBalance(words: Words, i: Int): Boolean {
        val from = (0 until i).lastOrNull { words[it].inTitle != words[i].inTitle || words[it].amount != null || words[it].text == "\n" }
        val start = from?.let { if (words[it].inTitle == words[i].inTitle) words[it].range.last + 1 else 0 } ?: 0
        return balance.containsMatchIn(words.part(words[i].inTitle).substring(start, words[i].range.first))
    }

    fun isNotPayment(text: String) = notPayment.containsMatchIn(text)

    /** Whether someone asks for money. What the bank posts in its fixed form has already been paid, whatever the shop is called. */
    fun isRequest(note: Note) = request.containsMatchIn(note.text) && balance(note.text) == null

    fun isSalary(text: String) = salary.containsMatchIn(text)

    fun isRefund(text: String) = refund.containsMatchIn(text)

    fun amount(text: String): Pair<Long, String>? {
        var pos = 0
        while (pos < text.length) {
            val a = after.find(text, pos)
            val b = before.find(text, pos)
            // In "12.12 kr 249,00" the first number is a date, not twelve kroner.
            val aIsDate = a != null && b != null && b.range.first in a.range && shortDate.matches(a.groupValues[2])
            val m = when {
                a == null || aIsDate -> b
                b == null -> a
                else -> if (a.range.first <= b.range.first) a else b
            } ?: return null
            val context = text.substring(pos, m.range.first).substringAfterLast('\n').substringAfterLast(". ")
            if (!balance.containsMatchIn(context)) {
                val g = m.groupValues
                return if (m === a) toOre(g[2]) to g[1] else toOre(g[3]) to (g[1] + g[2])
            }
            pos = m.range.last + 1
        }
        return null
    }

    fun parse(note: Note): Parsed? {
        bulder.matchEntire(note.title.trim())?.let { return bulder(note, it) }
        val text = note.text
        val (amount, sign) = amount(text) ?: return null
        if (amount == 0L) return null
        val direction = direction(note, sign)
        return Parsed(amount, direction, payee(note, direction), refund.containsMatchIn(text))
    }

    /** Which way the money went, going by the words and the [sign] of the amount. Null if unclear. */
    fun direction(note: Note, sign: String): Boolean? {
        val text = note.text
        return when {
            notPayment.containsMatchIn(text) -> null
            refund.containsMatchIn(text) -> true
            sign.contains('-') || sign.contains('−') -> false
            incoming.containsMatchIn(text) -> true
            outgoing.containsMatchIn(text) -> false
            sign.contains('+') -> true
            // Google Wallet only posts the shop, the amount and the card.
            note.pkg == WALLET -> false
            else -> null
        }
    }

    /** The words in [note] that say the money came in or went out, whole. Empty if there are none. */
    fun word(note: Note, isIncoming: Boolean): String {
        val text = note.text
        val m = (if (isIncoming) refund.find(text) ?: incoming.find(text) else outgoing.find(text)) ?: return ""
        val start = text.substring(0, m.range.first).indexOfLast { !it.isLetter() } + 1
        val end = (m.range.last + 1 until text.length).firstOrNull { !text[it].isLetter() } ?: text.length
        return text.substring(start, end).trim()
    }

    fun soundsLikePayment(text: String) = listOf(outgoing, incoming, refund, notPayment, balance).any { it.containsMatchIn(text) }

    /** The text is only a shop or a sender here, so most phrases would just be misread names. */
    private fun bulder(note: Note, m: MatchResult): Parsed? {
        val (sign, amount, balance) = m.destructured
        if (toOre(amount) == 0L) return null
        val isRefund = refund.containsMatchIn(note.body)
        val isIncoming = sign == "+" || isRefund || sign.isEmpty() && incoming.containsMatchIn(note.body)
        val payee = note.body.lineSequence().first().trim().take(60).ifEmpty { note.appName }
        return Parsed(toOre(amount), isIncoming, payee, isRefund, toOre(balance))
    }

    internal fun payee(note: Note, incoming: Boolean?): String {
        val text = note.text
        val name = when (incoming) {
            true -> releaser.find(text) ?: sender.find(text) ?: from.find(text)
            else -> to.find(text)
        }?.groupValues?.get(1)?.trim()
        if (!name.isNullOrBlank()) return name.take(60)
        // Bulder: "🎉 Inntekt har landet på konto!"
        if (note.title.contains("inntekt", ignoreCase = true)) return "Inntekt"
        val title = note.title.dropWhile { !it.isLetterOrDigit() }.trim()
        val generic = title.isBlank() || title.equals(note.appName, true) || amount(title) != null ||
            outgoing.containsMatchIn(title) || this.incoming.containsMatchIn(title) || notPayment.containsMatchIn(title)
        return if (generic) note.appName else title.take(60)
    }
}

/** Money on Vipps can take some days to reach the account. Then the bank tells of it, with the same name or none. */
private fun settled(tx: Tx, known: List<Tx>): Tx? {
    if (!tx.incoming || tx.source == VIPPS || tx.source == MANUAL) return null
    fun words(t: Tx) = Shops.fold(t.payee).split(' ').toSet()
    return known.filter { o ->
        o.source == VIPPS && o.incoming && o.amount == tx.amount && tx.time - o.time in 0..SETTLING_MS &&
            (o.status == Status.COUNTED || o.status == Status.EXCLUDED) &&
            (!Shops.isShop(tx.payee, tx.sourceName) || (words(tx) intersect words(o)).isNotEmpty()) &&
            known.none { it.source == tx.source && it.duplicateOf == o.id }
    }.minByOrNull { it.time }
}

/** What to do with a notification: record [tx], and maybe [exclude] the copy another app reported earlier. */
data class Ingested(val tx: Tx, val exclude: Long? = null)

internal const val DUPLICATE_WINDOW_MS = 10 * 60_000L
private const val REPOST_WINDOW_MS = 60_000L
private const val LATEST_MESSAGES = 3

/**
 * Bulder does not say which way the money went, but the balance does: it has gone up by the amount since
 * the message before, less what the bank may have rounded up and saved in between. Without a match, for instance after a payment that was not notified, nothing changes.
 */
private fun directed(parsed: Parsed, note: Note, known: List<Tx>): Parsed {
    val balance = parsed.balance ?: return parsed
    val before = known.filter { it.source == note.pkg && it.time < note.time && Parser.balance(it.text) != null }.sortedByDescending { it.time }.take(LATEST_MESSAGES)
    val previous = before.firstOrNull()?.let { Parser.balance(it.text) } ?: return parsed
    // What the bank has told of without a balance, such as what a shop had reserved and let go.
    val told = known.filter { it.source == note.pkg && it.incoming && it.time >= before[0].time && it.time < note.time && Parser.balance(it.text) == null }.sumOf { it.amount }
    return if (cameIn(parsed.amount, balance - previous - told, before)) parsed.copy(incoming = true) else parsed
}

val Note.viaVipps get() = pkg == VIPPS || text.contains("vipps", ignoreCase = true)

val Tx.viaVipps get() = source == VIPPS || text.contains("vipps", ignoreCase = true)

/** Whether a payment counts when no rule, link or choice of the user says otherwise. */
fun Settings.countsByItself(tx: Tx) = when {
    !tx.incoming -> true
    tx.viaVipps || tx.source == MANUAL -> countGifts
    else -> countOtherIncome
}

/**
 * Turns a notification into a record, or null if it is not about money or has been seen before.
 * [recent] is other notifications, to compare one of an unknown kind with.
 */
fun ingest(note: Note, settings: Settings, known: List<Tx>, recent: List<Note> = emptyList()): Ingested? {
    if (note.recorded(known) != null) return null
    // The first that can make something of it. One without an amount to read leaves it to the next.
    val rule = settings.noteRules.firstOrNull { it.fits(note) }
    if (rule?.ignore == true) return null
    // The payment itself, if there is one, gets a notification of its own.
    if (rule == null && Parser.isRequest(note)) return null
    if (rule == null && Preset.of(note)?.name in settings.presetsOff) return null
    val byRule = rule?.read(note)
    val read = byRule ?: Parser.parse(note)?.let { directed(it, note, known) }
    val guess = if (rule == null && read?.incoming == null) suggest(note, recent) else null
    // A guess is never counted by itself; it goes to the user, filled in.
    val parsed = read ?: guess?.takeIf { it.sure }?.let { Parsed(it.amount!!, null, it.name) } ?: return null

    val tx = Tx(
        time = note.time,
        amount = parsed.amount,
        incoming = parsed.incoming ?: guess?.incoming ?: false,
        payee = guess?.name ?: parsed.payee,
        source = note.pkg,
        sourceName = note.appName,
        text = note.text,
        key = note.key,
        status = Status.REVIEW,
    )
    if (parsed.incoming == null) return Ingested(tx)

    val ruled = settings.rules.any { it.matches(tx) }
    val counts = !ruled && if (rule != null) rule.count else settings.countsByItself(tx)

    // The bank, Vipps and Wallet can all report one payment. Each app pairs with an earlier record only
    // once, so two equal purchases in a row still count as two.
    val original = known.filter { o ->
        o.source != note.pkg && o.source != MANUAL && o.incoming == tx.incoming && o.amount == tx.amount &&
            abs(o.time - tx.time) <= DUPLICATE_WINDOW_MS &&
            // Income the bank reported without a name must not hide the Vipps message, which says who it is from.
            (o.status == Status.COUNTED || o.status == Status.EXCLUDED && (!tx.incoming || o.viaVipps || o.askLink)) &&
            known.none { it.source == note.pkg && it.duplicateOf == o.id }
    }.minByOrNull { abs(it.time - tx.time) } ?: settled(tx, known)
    // Money from people, however it came. Without a name it is most likely salary, or moved between accounts.
    val isAsked = tx.incoming && !ruled && rule?.count != false &&
        (tx.viaVipps || Parser.isRefund(tx.text) || rule == null && Shops.isShop(tx.payee, tx.sourceName) && !Parser.isSalary(tx.text))

    return when {
        original != null -> Ingested(
            tx.copy(status = Status.DUPLICATE, duplicateOf = original.id),
            exclude = original.id.takeIf { ruled && original.status == Status.COUNTED },
        )
        // Also when the user has shown how to read it, as that does not say what each one is for.
        isAsked -> Ingested(received(tx, Ledger(known), if (rule != null && !tx.viaVipps) true else settings.countsByItself(tx)))
        !counts -> Ingested(tx.copy(status = Status.EXCLUDED))
        else -> Ingested(tx.copy(status = Status.COUNTED))
    }
}
