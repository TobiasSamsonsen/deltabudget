package app.deltabudget

/** How the app would read a notification nobody has told it about. */
data class Suggestion(
    /** Where the amount is among the [Words], or null if no number looks like one. */
    val amountAt: Int?,
    val amount: Long?,
    val name: String,
    /** Where [name] is, or null if it is not from the text. */
    val nameAt: IntRange?,
    val incoming: Boolean?,
    val paidWord: String,
    val receivedWord: String,
    /** Whether the app has posted messages of both kinds, so that the words are needed to tell them apart. */
    val bothWays: Boolean,
    /** Clear enough to put before the user without being asked. */
    val sure: Boolean,
)

private fun words(list: String) = list.split(' ').toSet()

private val kroner = words("kr nok kroner ,-")
private val foreign = words("€ $ £ ¥ usd eur gbp sek dkk chf euro euros dollar dollars pund pln thb jpy")
private val notBefore = words("* • # x nr no kode code pin konto account kort card visa mastercard ref kid kl den ordre order bestilling versjon version uke week")
private val notAfter = words(
    "% dager dag days day min minutter minutes timer time hours stk poeng points nye new meldinger messages km gb mb " +
        "jan feb mar apr mai may jun jul aug sep okt oct nov des dec januar januar februar mars april juni juli august " +
        "september oktober november desember january february march june july october december",
)
private val amountBefore = words("beløp beløpet amount sum total totalt pris price betalte betalt betaling brukte paid pay payment spent kjøp purchase mottok mottatt fikk received refund refusjon")
private val placeBefore = words("hos til fra ved at to from")
private val notName = words(
    "du deg din ditt dine you your det den dette de en et ny nytt new hei hi kort kortet card visa mastercard konto kontoen account " +
        "saldo balance beløp amount kr nok kroner sum total totalt betalte brukte mottok sendte paid spent received sent the a with med " +
        "på on for og and i in er is har have has via vipps takk thanks",
)

/** "12.12" and "14.30" can be a date and a time, but "99.00" can only be an amount. */
private fun isDateOrTime(text: String): Boolean {
    val (a, b) = Regex("""(\d{1,2})\.(\d{2})""").matchEntire(text)?.destructured ?: return false
    return a.toInt() in 1..31 && b.toInt() in 1..12 || a.toInt() < 24 && b.toInt() < 60
}

private val decimals = Regex("""\d[.,]\d{2}$""")

private const val MOST_COMPARED = 30
private const val CLEAR_AMOUNT = 3
private const val POSSIBLE_AMOUNT = 2

/** Works for any app. [recent] is other notifications, which show what is the same in all of them and so is not a value. */
fun suggest(note: Note, recent: List<Note> = emptyList()): Suggestion {
    val words = Words(note)
    val others = recent.filter { it.pkg == note.pkg && it.text != note.text }.take(MOST_COMPARED)
    val parsed = Parser.parse(note)

    val scores = words.indices.associateWith { amountScore(words, it) }
    val at = if (parsed != null) words.indices.firstOrNull { words[it].amount == parsed.amount }
    else scores.filterValues { it >= POSSIBLE_AMOUNT }.maxWithOrNull(compareBy({ it.value }, { -it.key }))?.key
    val sign = at?.let { words.getOrNull(it - 1) }?.takeIf { it.inTitle == words[at].inTitle }?.text.orEmpty()
    val incoming = if (parsed != null) parsed.incoming else Parser.direction(note, sign)

    // The parser's name is the best there is, unless it is only the app, stands in every message or runs into the amount.
    val guess = parsed?.payee ?: Parser.payee(note, incoming)
    val constant = others.size >= 2 && others.count { hasWord(it.text, guess) } * 2 > others.size
    val guessAt = words.find(guess)
    val useful = guess != note.appName && !constant && guessAt != null && (at == null || at !in guessAt)
    val nameAt = if (useful) guessAt else likelyName(words, at, others) ?: guessAt
    val name = nameAt?.let(words::text)?.take(60) ?: guess

    val opposite = incoming?.let { way -> others.firstOrNull { Parser.direction(it, "") == !way && Parser.word(it, !way).isNotEmpty() } }
    val word = incoming?.let { Parser.word(note, it) }.orEmpty()
    val otherWord = opposite?.let { Parser.word(it, !incoming) }.orEmpty()
    // Only if the words do tell the two apart.
    val bothWays = opposite != null && word.isNotEmpty() && !hasWord(note.text, otherWord) && !hasWord(opposite.text, word)
    val shownOther = if (bothWays) otherWord else ""
    return Suggestion(
        at, parsed?.amount ?: at?.let { words[it].amount }, name, nameAt, incoming,
        paidWord = if (incoming == false) word else shownOther,
        receivedWord = if (incoming == true) word else shownOther,
        bothWays = bothWays,
        sure = at != null && incoming != null && (parsed != null || scores.getValue(at) >= CLEAR_AMOUNT),
    )
}

/** How much number [i] looks like an amount; 0 if it is something else, such as a time or what is left on an account. */
internal fun amountScore(words: Words, i: Int): Int {
    val word = words[i]
    if (word.amount == null) return 0
    fun near(at: Int) = words.getOrNull(at)?.takeIf { it.inTitle == word.inTitle }?.text?.lowercase().orEmpty()
    val before = near(i - 1)
    val after = near(i + 1)
    fun isNumber(s: String) = s.firstOrNull()?.isDigit() == true
    // Everything is counted in kroner, so another currency would be recorded as the wrong amount.
    if (before in foreign || after in foreign) return 0
    if (before in notBefore || after in notAfter) return 0
    // 12:30, 12/24 and 12-24
    if (before in setOf(":", "/", "-") && isNumber(near(i - 2)) || after in setOf(":", "/", "-") && isNumber(near(i + 2))) return 0
    if (word.text.all(Char::isDigit) && word.text.length >= 7 || Parser.isBalance(words, i)) return 0
    return listOf(
        if (before in kroner || after in kroner) 4 else 0,
        if (decimals.containsMatchIn(word.text)) if (isDateOrTime(word.text)) 1 else 2 else 0,
        if (before in setOf("-", "−", "+")) 2 else 0,
        if (before in amountBefore || before == ":" && near(i - 2) in amountBefore) 2 else 0,
        if (!isDateOrTime(word.text) && words.indices.none { it != i && words[it].amount != null }) 1 else 0,
    ).sum()
}

/** The capitalised words, or those after "hos" and the like, that look most like a shop or a person. */
private fun likelyName(words: Words, amount: Int?, others: List<Note>): IntRange? {
    fun fits(i: Int, first: Boolean) = words.getOrNull(i)?.let { w ->
        i != amount && w.text.lowercase() !in notName &&
            (w.text.first().isUpperCase() || !first && (w.text.first().isDigit() || w.text in setOf("&", "-", "'")))
    } == true

    val runs = mutableListOf<IntRange>()
    var i = 0
    while (i < words.size) {
        val afterPlace = i > 0 && words[i - 1].inTitle == words[i].inTitle && words[i - 1].text.lowercase() in placeBefore
        fun plain(at: Int) = words.getOrNull(at)?.text?.let { it.first().isLetter() && it.lowercase() !in notName + placeBefore } == true
        // A name in lower case goes on until a word that cannot be part of it.
        val lowercase = afterPlace && words[i].text.first().isLowerCase() && plain(i)
        if (!fits(i, true) && !lowercase) {
            i++
            continue
        }
        var last = i
        while ((fits(last + 1, false) || lowercase && plain(last + 1)) && words[last + 1].inTitle == words[i].inTitle) last++
        // A number right before the amount's currency, or a trailing dash, is not part of it.
        while (last > i && !words[last].text.first().isLetterOrDigit()) last--
        runs += i..last
        i = last + 1
    }
    return runs.map { run ->
        val text = words.text(run).orEmpty()
        val before = words.getOrNull(run.first - 1)?.takeIf { it.inTitle == words[run.first].inTitle }?.text?.lowercase()
        val after = words.getOrNull(run.last + 1)?.takeIf { it.inTitle == words[run.first].inTitle }?.text
        val common = others.size >= 2 && others.count { hasWord(it.text, text) } * 2 > others.size
        run to listOf(
            1,
            if (before in placeBefore) 3 else 0,
            if ((before == null || before == "\n") && (after == null || after == "\n")) 2 else 0,
            if (run.last + 1 == amount || run.first - 1 == amount) 1 else 0,
            // "Sted: REMA 1000" has the name after the label, but "Kiwi: 50,00" has it before the amount.
            if (after == ":" && run.last + 2 != amount) -3 else 0,
            if (before == ":") 1 else 0,
            if (common) -4 else 0,
            if (Parser.soundsLikePayment(text)) -4 else 0,
        ).sum()
    }.filter { it.second > 0 }.maxByOrNull { it.second }?.first
}

/** Where the user starts when saying what a notification means: everything filled in as far as it is known. */
data class Draft(
    val ignore: Boolean,
    val incoming: Boolean?,
    val amount: Long?,
    val amountAt: Int?,
    val name: String,
    val nameAt: IntRange?,
    val count: Boolean,
    val always: Boolean,
    val byWord: Boolean,
    val paidWord: String,
    val receivedWord: String,
    /** Null to work it out from the values. */
    val text: String?,
)

/** [tx] is what was recorded for [note], and [rule] the user's rule that reads it, if any. */
fun draft(note: Note, tx: Tx?, rule: NoteRule?, recent: List<Note>): Draft {
    val words = Words(note)
    val s = suggest(note, recent)
    val read = rule?.takeIf { !it.ignore }?.read(note)
    val decided = tx?.takeIf { it.status != Status.IGNORED && it.status != Status.REVIEW }

    val amount = decided?.amount ?: read?.amount ?: s.amount
    val ruleAmountAt = rule?.amountAt?.amount(words)
    val amountAt = when {
        // The rule has an amount of its own, which the text may happen to have too.
        read != null && rule.amount != null && amount == rule.amount -> null
        else -> (listOfNotNull(ruleAmountAt, s.amountAt) + words.indices).firstOrNull { amount != null && words[it].amount == amount }
    }
    val name = decided?.payee ?: read?.payee ?: s.name
    val nameAt = when {
        read != null && rule.nameAt == null && name == rule.name -> null
        s.nameAt != null && words.text(s.nameAt) == name -> s.nameAt
        else -> words.find(name)
    }
    val ruleHasWords = rule != null && (rule.paidWord.isNotBlank() || rule.receivedWord.isNotBlank())
    return Draft(
        ignore = rule?.ignore == true && decided == null,
        incoming = decided?.incoming ?: if (read != null) read.incoming else s.incoming,
        amount = amount,
        amountAt = amountAt,
        name = name,
        nameAt = nameAt,
        // A gift that is left out says nothing about the next one, which can pay back a purchase.
        count = decided?.takeIf { !(it.incoming && it.viaVipps) }?.let { it.status == Status.COUNTED } ?: rule?.count ?: true,
        // What nothing reads yet is worth remembering; the rest already works, and this may be a one-off.
        always = rule == null && s.sure && Parser.parse(note) == null,
        byWord = if (read != null) ruleHasWords else s.bothWays,
        paidWord = if (ruleHasWords) rule.paidWord else s.paidWord,
        receivedWord = if (ruleHasWords) rule.receivedWord else s.receivedWord,
        text = rule?.text?.takeIf { rule.keywords.isEmpty() },
    )
}
