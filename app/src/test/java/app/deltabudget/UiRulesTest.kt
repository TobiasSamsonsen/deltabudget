package app.deltabudget

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The part of docs/ui-rules.md that can be checked without looking. */
class UiRulesTest {
    private val ui = File("src/main/java/app/deltabudget/ui").listFiles()!!.filter { it.extension == "kt" }
    private val screens = ui.filter { it.name != "Parts.kt" }
    private val rules = File("../docs/ui-rules.md").readText()

    private fun File.code() = readLines().filterNot { it.trim().startsWith("//") || it.trim().startsWith("*") || it.trim().startsWith("/*") }

    private fun find(files: List<File>, pattern: String, allowed: Set<String> = emptySet()) = files.filter { it.name !in allowed }
        .flatMap { file -> file.code().filter(Regex(pattern)::containsMatchIn).map { "${file.name}: ${it.trim()}" } }

    private fun none(why: String, found: List<String>) = assertEquals("$why. See docs/ui-rules.md.", emptyList<String>(), found)

    @Test
    fun screensUseTheSharedParts() {
        val own = listOf(
            "AlertDialog", "ModalBottomSheet", "Card", "OutlinedCard", "ElevatedCard", "SegmentedButton", "SingleChoiceSegmentedButtonRow", "Switch",
            "TextField", "LinearProgressIndicator",
        ).joinToString("|")
        // The steps of the setup are the one thing with a progress bar of its own.
        none("Use the shared part", find(screens, "^import androidx\\.compose\\.material3\\.($own)$").filterNot { it == SETUP_PROGRESS })
        // The one for splitting a payment has a plus button.
        none("Use TextBox or MoneyField", find(screens, "import .*\\.OutlinedTextField$", setOf("CategoryUi.kt")))
    }

    @Test
    fun rowsAreInGroups() = screens.forEach { file ->
        val text = file.code().joinToString("\n")
        assertEquals("${file.name}: every ListItem is in a group. See docs/ui-rules.md.", Regex("\\bListItem\\(").findAll(text).count(), Regex("colors = inGroup\\(\\)").findAll(text).count())
    }

    @Test
    fun paymentsAreShownByName() = none("Show Tx.name", find(ui, "\\$\\{\\w+\\.payee\\}|\\b(Text|CheckRow|ChooseRow|GroupRow|SheetTop)\\(\\w+\\.payee\\b"))

    @Test
    fun coloursAndCornersFollowTheTheme() {
        none("Use the theme or colors.xml", find(ui, "Color\\(0x|Color\\.(Red|Green|Blue|Yellow|White|Black|Gray|LightGray|DarkGray)\\b"))
        // Bars are in there.
        none("Use MaterialTheme.shapes", find(ui, "import .*\\.RoundedCornerShape$", setOf("Common.kt")))
    }

    @Test
    fun textsFollowTheRules() {
        val texts = ui.flatMap { file -> file.code().flatMap { line -> Regex("\"((?:[^\"\\\\]|\\\\.)*)\"").findAll(line).map { file.name to it.groupValues[1] } } }
        fun wrong(pattern: String) = texts.filter { Regex(pattern).containsMatchIn(it.second) }.map { "${it.first}: ${it.second}" }
        none("Say what happens", wrong("^(OK|Ok|Yes please|Submit|Edit category)$"))
        none("Say remove", wrong("(?i)\\b(delete|deleted|forget)\\b"))
        none("Use ’ and no contractions", wrong("[a-z]'[a-z]|n’t\\b"))
        none("Write the amount with plainMoney", find(ui, "ore = true\\)\\.removeSuffix", setOf("Common.kt")))
    }

    @Test
    fun theRulesAreFoundAndUpToDate() {
        assertTrue(File("../AGENTS.md").readText().contains("docs/ui-rules.md"))
        val code = ui.joinToString("\n") { it.readText() }
        val named = rules.substringAfter("| For | Use | Not |").substringBefore("\n\n").lines().map { it.split("|") }.filter { it.size > 3 }
            .flatMap { row -> Regex("`(\\w+)`").findAll(row[2]).map { it.groupValues[1] } }
        assertTrue(named.size > 20)
        none("Named in the rules, but not in the code", named.filterNot { Regex("fun (\\w+\\.)?$it\\(").containsMatchIn(code) })
    }
}

private const val SETUP_PROGRESS = "RecurringSetup.kt: import androidx.compose.material3.LinearProgressIndicator"
