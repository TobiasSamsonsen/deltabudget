package app.deltabudget.ui

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.clickable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.deltabudget.Backup
import app.deltabudget.Status
import app.deltabudget.csv
import app.deltabudget.repo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Opens the dialog for where to save a backup. */
@Composable
fun rememberBackUp(): () -> Unit {
    val context = LocalContext.current
    val repo = context.repo
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            val time = System.currentTimeMillis()
            val saved = write(context, uri, repo.backup().encode())
            if (saved) repo.update { it.copy(lastBackup = time) }
            toast(context, if (saved) "Saved" else "Could not save the file")
        }
    }
    return { launcher.launch("delta-budget-${LocalDate.now()}.json") }
}

/** Backup, restore and export, each to a file the user picks. */
@Composable
fun DataRows(lastBackup: Long) {
    val context = LocalContext.current
    val repo = context.repo
    val scope = rememberCoroutineScope()
    var restoring by remember { mutableStateOf<Backup?>(null) }

    fun save(uri: Uri?, content: String) {
        if (uri == null) return
        scope.launch { toast(context, if (write(context, uri, content)) "Saved" else "Could not save the file") }
    }
    val backUp = rememberBackUp()
    val export = rememberLauncherForActivityResult(CreateDocument("text/csv")) { save(it, csv(repo.ledger.value, repo.settings.value)) }
    val open = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            restoring = read(context, uri)?.let(Backup::decode)
            if (restoring == null) toast(context, "This is not a Delta Budget backup")
        }
    }

    val last = if (lastBackup == 0L) "Never done." else "Last done ${lastBackup.date().inSentence()}."
    Row("Back up", "$last Saves everything to a file. It holds all your payments, so keep it somewhere private.", backUp)
    Row("Restore", "Replace everything with a backup") { open.launch(arrayOf("*/*")) }
    Row("Export to a spreadsheet", "All payments as a CSV file") { export.launch("delta-budget-${LocalDate.now()}.csv") }

    restoring?.let { backup ->
        val count = backup.payments.count { it.status != Status.IGNORED }
        AlertDialog(
            onDismissRequest = { restoring = null },
            title = { Text("Replace everything?") },
            text = { Text("The backup holds $count payments. All payments and settings in the app now will be deleted.") },
            confirmButton = {
                TextButton({
                    val ok = runCatching { repo.restore(backup) }.isSuccess
                    restoring = null
                    toast(context, if (ok) "Restored" else "Could not restore the backup")
                }) { Text("Replace") }
            },
            dismissButton = { TextButton({ restoring = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Row(title: String, text: String, onClick: () -> Unit) =
    ListItem({ Text(title) }, Modifier.clickable(onClick = onClick), supportingContent = { Text(text) })

private fun toast(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

/** Finishes even if the screen is left, so that no half file remains. */
private suspend fun write(context: Context, uri: Uri, content: String) = withContext(Dispatchers.IO + NonCancellable) {
    runCatching { context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(content.toByteArray()) } }.isSuccess
}

private suspend fun read(context: Context, uri: Uri) = withContext(Dispatchers.IO) {
    runCatching { context.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() } }.getOrNull()
}
