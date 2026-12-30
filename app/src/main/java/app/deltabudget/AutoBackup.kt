package app.deltabudget

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.core.net.toUri
import kotlinx.serialization.Serializable

private const val WEEK_MS = 7 * DAY_MS

/**
 * A backup that is saved every week in a folder the user has chosen. Not part of [Settings], as those are in the backup
 * and can be restored on another phone, where there is no such folder.
 */
@Serializable
data class AutoBackup(
    /** What gives access to the folder. */
    val folder: String,
    val name: String,
    /** When it last worked. */
    val last: Long = 0,
    /** When it was last tried, whether it worked or not. */
    val tried: Long = 0,
    /** Those it has saved, the oldest first. Nothing else in the folder is ever removed, such as those from another phone. */
    val files: List<String> = emptyList(),
) {
    val hasFailed get() = tried > last

    /** One that did not work is tried again the next day. A time ahead of [now] is from when the clock was wrong. */
    fun isDue(now: Long) = (last > now || now - last >= WEEK_MS) && (tried > now || now - tried >= DAY_MS)

    /** It has not worked the next day either, so the user has to do something. */
    fun hasStopped(now: Long) = hasFailed && now - last >= WEEK_MS + DAY_MS

    /** After [file] is saved, and those that are now too old to keep. */
    fun with(file: String, now: Long): Pair<AutoBackup, List<String>> {
        val all = files - file + file
        return copy(last = now, tried = now, files = all.takeLast(KEPT)) to all.dropLast(KEPT)
    }

    companion object {
        const val KEPT = 5
    }
}

/** Reads and writes in the folder of an [AutoBackup]. Slow, so not for the main thread. */
class BackupFolder(context: Context, folder: String) {
    private val resolver = context.contentResolver
    private val root: Uri? = runCatching { folder.toUri().let { DocumentsContract.buildDocumentUriUsingTree(it, DocumentsContract.getTreeDocumentId(it)) } }.getOrNull()

    /** What to call it, or null if it cannot be reached. */
    fun name(): String? = runCatching {
        resolver.query(root!!, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)!!.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()

    /** Saves [content] as a new file. Null if it is not there in full afterwards. */
    fun save(name: String, content: String): String? {
        val file = runCatching { DocumentsContract.createDocument(resolver, root!!, "application/json", name) }.getOrNull() ?: return null
        val bytes = content.toByteArray()
        val isWhole = runCatching {
            resolver.openOutputStream(file, "wt")!!.use { it.write(bytes) }
            resolver.openInputStream(file)!!.use { it.readBytes() }.contentEquals(bytes)
        }.getOrDefault(false)
        if (!isWhole) remove("$file")
        return if (isWhole) "$file" else null
    }

    /** The user can have removed it already. */
    fun remove(file: String) {
        runCatching { DocumentsContract.deleteDocument(resolver, file.toUri()) }
    }
}
