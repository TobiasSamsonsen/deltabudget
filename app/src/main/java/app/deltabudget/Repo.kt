package app.deltabudget

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import java.time.LocalDate

/**
 * All state: payments in SQLite, settings in preferences. Only used from the main thread, which is where
 * the listener, the receivers and the UI all run. The data is a few payments a day, so it is kept in memory.
 */
class Repo(private val context: Context) {
    private val db = Db(context)
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    private val _ledger = MutableStateFlow(Ledger(db.all()))
    val ledger: StateFlow<Ledger> = _ledger.asStateFlow()
    private val txs get() = ledger.value.txs

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    private fun loadSettings(): Settings =
        prefs.getString("json", null)?.let { json.decodeFromString<Settings>(it) }
            ?: Settings(startDay = LocalDate.now().toEpochDay()).also(::save)

    private fun save(s: Settings) = prefs.edit { putString("json", json.encodeToString(s)) }

    fun update(change: (Settings) -> Settings) {
        _settings.value = change(_settings.value).also(::save)
        Surfaces.refresh(context)
    }

    fun onNotification(note: Note) {
        if (note.pkg !in settings.value.sources) return
        val result = ingest(note, settings.value, txs) ?: return
        result.exclude?.let { db.setStatus(it, Status.EXCLUDED) }
        db.insert(result.tx)
        reload()
    }

    /** [gap] is given when this is the payment that explains it. */
    fun addManual(amount: Long, incoming: Boolean, payee: String, time: Long, gap: Gap? = null) {
        val key = if (gap != null) "$GAP_KEY${gap.id}" else "$MANUAL$time"
        val tx = Tx(0, time, amount, incoming, payee, MANUAL, "Added by you", "", key, Status.COUNTED)
        val excluded = settings.value.rules.any { it.matches(tx) }
        db.insert(if (excluded) tx.copy(status = Status.EXCLUDED) else tx)
        reload()
    }

    /** Says what money received was for; null if it was not for a purchase. */
    fun link(tx: Tx, purchase: Tx?) {
        val counts = when {
            purchase != null -> true
            // A bank transfer that only counted because it paid something back.
            tx.linkedTo != null -> settings.value.countsByItself(tx)
            else -> tx.status == Status.COUNTED
        }
        edit(tx.copy(linkedTo = purchase?.id, askLink = false, status = if (counts) Status.COUNTED else Status.EXCLUDED))
    }

    /** Someone paid their share in a way there was no notification about, such as cash. */
    fun addPayback(purchase: Tx, name: String, amount: Long) {
        val time = System.currentTimeMillis()
        db.insert(Tx(0, time, amount, true, name, MANUAL, "Added by you", "", "$MANUAL$time", Status.COUNTED, linkedTo = purchase.id))
        reload()
    }

    /** Shares a purchase between [people], and links what they may have paid already. */
    fun share(purchase: Tx, people: Int) {
        db.update(purchase.copy(shares = people))
        _ledger.value = Ledger(db.all())
        if (people > 1) {
            txs.filter { it.incoming && it.status == Status.COUNTED && it.linkedTo == null && it.time >= purchase.time }
                .sortedBy { it.time }
                .forEach { tx ->
                    if (match(tx, ledger.value).clear?.id == purchase.id) {
                        db.update(tx.copy(linkedTo = purchase.id, askLink = false))
                        _ledger.value = Ledger(db.all())
                    }
                }
        }
        Surfaces.refresh(context)
    }

    fun backup() = Backup(Backup.FORMAT, settings.value, txs)

    /** Replaces everything. */
    fun restore(backup: Backup) {
        db.replaceAll(backup.payments)
        _ledger.value = Ledger(db.all())
        update { backup.settings }
    }

    fun edit(tx: Tx) {
        db.update(tx)
        reload()
    }

    /** Also excludes what the rule matches among the payments already recorded since [since]. */
    fun addRule(rule: Rule, since: Long) {
        txs.filter { it.status == Status.COUNTED && it.time >= since && rule.matches(it) }
            .forEach { db.setStatus(it.id, Status.EXCLUDED) }
        _ledger.value = Ledger(db.all())
        update { it.copy(rules = (it.rules + rule).distinct()) }
    }

    private fun reload() {
        _ledger.value = Ledger(db.all())
        Surfaces.refresh(context)
    }

    fun snapshot(now: Long = System.currentTimeMillis()) = snapshot(settings.value, ledger.value, now)
}

private class Db(context: Context) : SQLiteOpenHelper(context, "payments.db", null, 2) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE tx (id INTEGER PRIMARY KEY AUTOINCREMENT, time INTEGER NOT NULL, amount INTEGER NOT NULL,
               incoming INTEGER NOT NULL, payee TEXT NOT NULL, source TEXT NOT NULL, sourceName TEXT NOT NULL,
               text TEXT NOT NULL, key TEXT NOT NULL, status TEXT NOT NULL, duplicateOf INTEGER)""",
        )
        onUpgrade(db, 1, 2)
    }

    /** Each version adds to the one before, so that a new database takes the same steps as an old one. */
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE tx ADD COLUMN linkedTo INTEGER")
            db.execSQL("ALTER TABLE tx ADD COLUMN askLink INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE tx ADD COLUMN shares INTEGER NOT NULL DEFAULT 1")
        }
    }

    /** Newest first. */
    fun all(): List<Tx> = readableDatabase.rawQuery("SELECT * FROM tx ORDER BY time DESC, id DESC", null).use { c ->
        fun col(name: String) = c.getColumnIndexOrThrow(name)
        buildList {
            while (c.moveToNext()) add(
                Tx(
                    id = c.getLong(col("id")),
                    time = c.getLong(col("time")),
                    amount = c.getLong(col("amount")),
                    incoming = c.getInt(col("incoming")) == 1,
                    payee = c.getString(col("payee")),
                    source = c.getString(col("source")),
                    sourceName = c.getString(col("sourceName")),
                    text = c.getString(col("text")),
                    key = c.getString(col("key")),
                    status = Status.valueOf(c.getString(col("status"))),
                    duplicateOf = col("duplicateOf").let { if (c.isNull(it)) null else c.getLong(it) },
                    linkedTo = col("linkedTo").let { if (c.isNull(it)) null else c.getLong(it) },
                    askLink = c.getInt(col("askLink")) == 1,
                    shares = c.getInt(col("shares")),
                ),
            )
        }
    }

    private fun values(tx: Tx) = ContentValues().apply {
        put("time", tx.time)
        put("amount", tx.amount)
        put("incoming", tx.incoming)
        put("payee", tx.payee)
        put("source", tx.source)
        put("sourceName", tx.sourceName)
        put("text", tx.text)
        put("key", tx.key)
        put("status", tx.status.name)
        put("duplicateOf", tx.duplicateOf)
        put("linkedTo", tx.linkedTo)
        put("askLink", tx.askLink)
        put("shares", tx.shares)
    }

    fun insert(tx: Tx) = writableDatabase.insertOrThrow("tx", null, values(tx))

    fun update(tx: Tx) = writableDatabase.update("tx", values(tx), "id = ?", arrayOf("${tx.id}"))

    fun replaceAll(txs: List<Tx>) = writableDatabase.run {
        beginTransaction()
        try {
            delete("tx", null, null)
            txs.forEach { insertOrThrow("tx", null, values(it).apply { put("id", it.id) }) }
            setTransactionSuccessful()
        } finally {
            endTransaction()
        }
    }

    fun setStatus(id: Long, status: Status) = writableDatabase.update(
        "tx", ContentValues().apply { put("status", status.name) }, "id = ?", arrayOf("$id"),
    )
}
