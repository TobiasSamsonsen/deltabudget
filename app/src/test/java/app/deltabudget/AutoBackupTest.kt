package app.deltabudget

import org.junit.Assert.assertEquals
import org.junit.Test

class AutoBackupTest {
    private val now = 100 * DAY_MS
    private fun auto(last: Int, tried: Int = last) = AutoBackup("folder", "Backups", last * DAY_MS, tried * DAY_MS)

    @Test fun everyWeekAndTheNextDayIfItDidNotWork() {
        assertEquals(listOf(false, true, false, true), listOf(auto(94), auto(93), auto(80, 100), auto(80, 99)).map { it.isDue(now) })
        // From when the clock was wrong
        assertEquals(listOf(true, true), listOf(auto(200), auto(80, 200)).map { it.isDue(now) })
    }

    @Test fun tellsWhenItHasStopped() {
        // Not after the first time it does not work, which can be by chance
        assertEquals(listOf(false, false, true), listOf(auto(80), auto(93, 100), auto(92, 100)).map { it.hasStopped(now) })
    }

    @Test fun keepsTheLastOnes() {
        var a = auto(1, 3)
        val removed = (1..8).flatMap { i -> a.with("$i", now + i).let { (new, old) -> a = new; old } }
        assertEquals(listOf("1", "2", "3"), removed)
        assertEquals(listOf("4", "5", "6", "7", "8"), a.files)
        assertEquals(listOf(now + 8, now + 8), listOf(a.last, a.tried))
        // Written to the same file again
        assertEquals(a.files to emptyList<String>(), a.with("8", now).let { (new, old) -> new.files to old })
    }
}
