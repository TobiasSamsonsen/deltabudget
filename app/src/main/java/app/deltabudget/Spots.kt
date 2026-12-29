package app.deltabudget

import kotlinx.serialization.Serializable

/** A word, number or sign in a notification, as the user can point at it. */
data class Word(val text: String, val inTitle: Boolean, val range: IntRange) {
    /** What it says in øre, if it is a number that can be an amount. */
    val amount: Long? get() = if (text.first().isDigit() && text.count(Char::isDigit) <= 12) toOre(text).takeIf { it > 0 } else null
}

/** The words of a notification, the title first. A line break is a word of its own. */
class Words(private val note: Note) : List<Word> by split(note.title, true) + split(note.body, false) {
    /** The text from the first of [picked] to the last, or null if they are not on one line. */
    fun text(picked: IntRange): String? {
        val words = subList(picked.first, picked.last + 1)
        if (words.any { it.inTitle != words[0].inTitle || it.text == "\n" }) return null
        return part(words[0].inTitle).substring(words[0].range.first, words.last().range.last + 1)
    }

    fun find(text: String): IntRange? = indices.firstNotNullOfOrNull { first ->
        (first until size).firstOrNull { text(first..it).equals(text, ignoreCase = true) }?.let { first..it }
    }

    fun part(title: Boolean) = if (title) note.title else note.body
}

private const val SPACE = "\\s\\u00A0\\u202F"
private val word = Regex("\\n|${Parser.NUMBER}|\\p{L}[\\p{L}\\p{M}]*(?:[&'’./-]\\p{L}[\\p{L}\\p{M}]*)*|[^$SPACE](?:\\p{M}|\\u200D[^$SPACE])*")

private fun split(text: String, title: Boolean) = word.findAll(text).map { Word(it.value, title, it.range) }.toList()

// What stands next to a value can differ from one notification to the next, so numbers are all alike here.
private const val START = "^"
private const val END = "\n"
private const val NUMBER = "#"
private const val AMOUNT = "¤"

/**
 * Where in a notification a value is, learned from one the user pointed at: the words right [before] and
 * [after] it. [index] is its place among the numbers there, for when the words do not settle it.
 */
@Serializable
data class Spot(val inTitle: Boolean, val before: List<String>, val after: List<String>, val index: Int = 0) {
    /** The position of the amount among [words], or null if this one does not look like the example. */
    fun amount(words: Words): Int? {
        val signs = signs(words, inTitle, null)
        val numbers = words.indices.filter { words[it].inTitle == inTitle && words[it].amount != null }
        val offset = words.indexOfFirst { it.inTitle == inTitle }
        fun score(i: Int): Int {
            // [signs] has the start in front, so the word itself is at + 1.
            val at = i - offset + 1
            return listOf(signs[at - 1] == before.last(), signs[at + 1] == after.first()).count { it }
        }
        val best = numbers.withIndex()
            .filter { (_, i) -> score(i) == 2 || score(i) == 1 && amountScore(words, i) > 0 }
            .maxWithOrNull(compareBy({ score(it.value) }, { it.index == index }, { -it.index }))
        return best?.value
    }

    /** The name, or null if the words around it are not there. [amount] is where the amount was found. */
    fun name(words: Words, amount: Int?): String? {
        val signs = signs(words, inTitle, amount)
        val offset = words.indexOfFirst { it.inTitle == inTitle }
        for (first in 1 until signs.size) {
            if (first < before.size || signs.subList(first - before.size, first) != before) continue
            for (end in first until signs.size) {
                if (end > first && signs.drop(end).take(after.size) == after) {
                    return words.text(first - 1 + offset..end - 2 + offset)
                }
                if (signs[end] == END) break
            }
        }
        return null
    }

    companion object {
        private const val MOST_WORDS = 4

        fun ofAmount(words: Words, picked: Int): Spot? {
            val word = words[picked]
            if (word.amount == null) return null
            val signs = signs(words, word.inTitle, null)
            val at = picked - words.indexOfFirst { it.inTitle == word.inTitle } + 1
            val index = (0 until picked).count { words[it].inTitle == word.inTitle && words[it].amount != null }
            return Spot(word.inTitle, listOf(signs[at - 1]), listOf(signs[at + 1]), index)
        }

        /** Uses as few words around the name as it takes to find it again, to fit as many others as possible. */
        fun ofName(words: Words, picked: IntRange, amount: Int?): Spot? {
            val name = words.text(picked) ?: return null
            val title = words[picked.first].inTitle
            val signs = signs(words, title, amount)
            val offset = words.indexOfFirst { it.inTitle == title }
            val before = signs.subList(0, picked.first - offset + 1)
            val after = signs.subList(picked.last - offset + 2, signs.size)
            return (2..2 * MOST_WORDS).asSequence()
                .flatMap { total -> (1 until total).map { it to total - it } }
                .filter { (b, a) -> b <= minOf(MOST_WORDS, before.size) && a <= minOf(MOST_WORDS, after.size) }
                .map { (b, a) -> Spot(title, before.takeLast(b), after.take(a)) }
                .firstOrNull { it.name(words, amount) == name }
        }

        private fun signs(words: Words, title: Boolean, amount: Int?): List<String> =
            listOf(START) + words.indices.filter { words[it].inTitle == title }.map { i ->
                val text = words[i].text
                when {
                    i == amount -> AMOUNT
                    text.first().isDigit() -> NUMBER
                    else -> text.lowercase()
                }
            } + END
    }
}

/** Whether [text] has [word] in it as a word of its own: "inn" is not in "innkjøp". */
fun hasWord(text: String, word: String): Boolean {
    val w = word.trim()
    if (w.isEmpty()) return false
    val start = if (w.first().isLetterOrDigit()) "(?<![\\p{L}\\d])" else ""
    val end = if (w.last().isLetterOrDigit()) "(?![\\p{L}\\d])" else ""
    return Regex(start + Regex.escape(w) + end, RegexOption.IGNORE_CASE).containsMatchIn(text)
}

/** What [picked] becomes when the user taps word [i]: one more word, one less, or a new start. */
fun Words.tap(picked: IntRange?, i: Int): IntRange? = when {
    picked == null -> i..i
    picked.first == picked.last && i == picked.first -> null
    i == picked.first -> i + 1..picked.last
    i == picked.last -> picked.first until i
    i in picked -> i..i
    else -> (minOf(i, picked.first)..maxOf(i, picked.last)).takeIf { text(it) != null } ?: (i..i)
}

/** [keywords] after a tap on word [i], which adds or removes it. Words next to each other become one keyword. */
fun Words.tapKeyword(keywords: List<String>, i: Int): List<String> {
    val (here, others) = keywords.partition { find(it) != null }
    val picked = here.flatMap { find(it)!! }.toSet()
    val runs = mutableListOf<IntRange>()
    for (at in (if (i in picked) picked - i else picked + i).sorted()) {
        val joined = runs.lastOrNull()?.takeIf { it.last + 1 == at }?.let { it.first..at }?.takeIf { text(it) != null }
        if (joined != null) runs[runs.lastIndex] = joined else runs += at..at
    }
    return (others + runs.mapNotNull(::text)).distinct()
}

/**
 * A text to recognise similar notifications by: the longest piece that is not one of the values, which
 * differ. Empty if there is nothing telling.
 */
fun Words.suggestedPhrase(values: Set<Int>): String {
    val pieces = mutableListOf<IntRange>()
    var start: Int? = null
    for (i in 0..size) {
        val ends = i == size || i in values || this[i].text == "\n" || this[i].text.first().isDigit() ||
            start != null && this[i].inTitle != this[start].inTitle
        if (ends) start?.let { pieces += it until i }
        if (ends) start = null
        if (i < size && start == null && i !in values && this[i].text.first().isLetter()) start = i
    }
    return pieces.mapNotNull { piece ->
        // Without the punctuation and emoji it ends in.
        val last = piece.lastOrNull { this[it].text.first().isLetter() } ?: return@mapNotNull null
        text(piece.first..last)
    }.filter { it.count(Char::isLetter) >= 4 }.maxByOrNull { it.length }.orEmpty()
}
