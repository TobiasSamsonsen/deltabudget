package app.deltabudget

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.util.Log
import androidx.core.content.edit
import androidx.core.net.toUri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.YearMonth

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

    private val _notes = MutableStateFlow(db.notes())

    /** Recent notifications from the chosen apps, about money or not. Newest first. */
    val notes: StateFlow<List<Note>> = _notes.asStateFlow()

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    private fun loadSettings(): Settings =
        prefs.getString("json", null)?.let { json.decodeFromString<Settings>(it).repaired() }?.let { old -> brought(old).also { if (it != old) save(it) } }
            ?: Settings(startDay = LocalDate.now().toEpochDay(), billsFirst = true, hasNewCategories = true, hasHealthDivided = true).also(::save)

    /** Settings from an earlier version, up to date. Whatever goes wrong with it, the app must open. */
    private fun brought(s: Settings) = runCatching { s.withBillsFirst(ledger.value, LocalDate.now()) }.getOrElse { s.copy(billsFirst = true) }.withNewCategories()

    /** Does [change], and lets payments count or not as their categories say after it. Those are returned as they were; see [recounted]. */
    private fun following(also: Long? = null, change: () -> Unit): List<Tx> {
        val before = Categorizer(settings.value, ledger.value)
        change()
        val new = recounted(before, Categorizer(settings.value, ledger.value), settings.value.monthStart(LocalDate.now()), also)
        if (new.isEmpty()) return emptyList()
        new.forEach(db::update)
        reload()
        val changed = new.map { it.id }.toSet()
        return before.ledger.txs.filter { it.id in changed }
    }

    /** For what can change which categories payments are in, or whether those count. */
    fun updateCategories(change: (Settings) -> Settings) {
        following { update(change) }
    }

    private fun save(s: Settings) = prefs.edit { putString("json", json.encodeToString(s)) }

    fun update(change: (Settings) -> Settings) {
        _settings.value = change(_settings.value).repaired().also(::save)
        refresh()
    }

    /** Also adds what is due today; see [Plan]. */
    fun refresh() {
        // Whatever goes wrong here must not keep the app from opening, or notifications from being recorded.
        runCatching { catchUp(LocalDate.now()) }.onFailure { Log.e("Repo", "Recurring payments are not up to date", it) }
        Surfaces.refresh(context)
    }

    /** What [catchUp] last left everything as. */
    private var caughtUp: Triple<Settings, Ledger, LocalDate>? = null

    private fun catchUp(today: LocalDate) {
        if (caughtUp?.let { (s, l, day) -> s === settings.value && l === ledger.value && day == today } == true) return
        // What is added can make it clear what another payment is.
        repeat(PLANS) {
            val plan = plan(settings.value, ledger.value, today)
            if (!plan.isEmpty) {
                db.apply(plan)
                _ledger.value = Ledger(db.all())
            }
            if (plan.settings != settings.value) _settings.value = plan.settings.also(::save) else if (plan.isEmpty) {
                caughtUp = Triple(settings.value, ledger.value, today)
                return
            }
        }
    }

    /** Something the user does about recurring payments or the budget, with the chance to regret it. */
    private fun fix(text: String, change: (Settings) -> Settings, onUndo: () -> Unit = {}) {
        val before = settings.value
        update(change)
        changes.tryEmit(
            Change(text, 0, {
                onUndo()
                _ledger.value = Ledger(db.all())
                update {
                    it.copy(
                        recurring = before.recurring, belongs = before.belongs, budgets = before.budgets, notRecurring = before.notRecurring,
                        startDay = before.startDay, carryResets = before.carryResets,
                    )
                }
            }),
        )
    }

    fun setUsualBudget(month: YearMonth, amount: Long) = fix("The budget is changed", { it.withUsualBudget(month, amount) })

    /** See [correcting]. */
    fun correctBudget(month: YearMonth, amount: Long, later: Boolean) = fix("The budget is changed", { it.correcting(month, amount, later) })

    fun carryInto(month: YearMonth, carry: Boolean) =
        fix(if (carry) "What was left before is carried over" else "The month starts from zero", { it.carryingInto(month, carry) })

    /** Payments and budget from before [day] do not count. */
    fun startFrom(day: LocalDate) = fix("The first day is changed", { it.copy(startDay = day.toEpochDay()) })

    /** Adds [r], or changes it. See [editing]. */
    fun editRecurring(r: Recurring, today: LocalDate) = update { it.editing(r, ledger.value, today) }

    /** See [linking]. */
    fun link(r: Recurring, tx: Tx) = fix("${tx.name} is ${r.name}", { it.linking(r, tx, ledger.value) })

    /** See [unlinking]. One the app has added is removed instead. */
    fun unlink(r: Recurring, tx: Tx) =
        if (tx.isPlanned) remove(tx) else fix("${tx.name} is not ${r.name}", { it.unlinking(r, tx, ledger.value) })

    fun decline(r: Recurring, tx: Tx, shop: String) = update { it.declining(r, tx, shop) }

    fun skip(due: Due) = fix("${due.of.name} is skipped once", { it.skipping(due.of, due.next) })

    fun unskip(r: Recurring, day: LocalDate) {
        txs.filter { it.plannedFor == r.id && it.plannedDay == day && it.status == Status.IGNORED }.forEach { db.setStatus(it.id, Status.COUNTED) }
        _ledger.value = Ledger(db.all())
        update { it.unskipping(r, day) }
    }

    /** The next time of [due] is paid, without a notification. */
    fun pay(due: Due, today: LocalDate) {
        val time = if (due.next < today) due.next.startMillis() else System.currentTimeMillis()
        val id = db.insert(settings.value.planned(due, due.next, time, "Added by you"))
        _ledger.value = Ledger(db.all())
        fix("${due.of.name} is paid", { it }) { db.delete(id) }
    }

    /** See [adjusting]. */
    fun adjustBudget(due: Due, today: LocalDate) = fix("The budget is changed", { it.adjusting(due, today) })

    fun onNotification(note: Note) {
        if (note.pkg !in settings.value.sources || note.text.isBlank()) return
        if (!note.isIn(notes.value)) {
            db.insert(note)
            _notes.value = db.notes()
        }
        val result = ingest(note, settings.value, txs, notes.value) ?: return
        following {
            result.exclude?.let { db.setStatus(it, Status.EXCLUDED) }
            db.insert(result.tx)
            reload()
        }
    }

    /** Records what the user says [note] means, in place of what the app made of it. */
    fun record(note: Note, amount: Long, incoming: Boolean, name: String, count: Boolean) {
        val old = note.recorded(txs)
        val status = when {
            count -> Status.COUNTED
            old?.status == Status.DUPLICATE -> Status.DUPLICATE
            else -> Status.EXCLUDED
        }
        val turned = old != null && old.incoming != incoming
        val tx = (old ?: Tx(0, note.time, 0, incoming, "", note.pkg, note.appName, note.text, note.key, status))
            .copy(amount = amount, payee = name, status = status, incoming = incoming)
            .let { if (turned) it.payingBack(emptyList()).copy(askLink = false, shares = 1) else it }.withValidParts()
        // One the user has counted already stays so.
        val asks = incoming && count && tx.viaVipps && (turned || old?.status != Status.COUNTED)
        val new = if (asks) received(tx, ledger.value, settings.value.countsByItself(tx)) else tx
        following(old?.id) {
            if (old != null) db.update(new) else db.insert(new)
            reload()
        }
    }

    /** Removes what was recorded for [note], if anything. */
    fun ignore(note: Note) {
        note.recorded(txs)?.let { edit(it.copy(status = Status.IGNORED)) }
    }

    /** From now on. */
    fun addNoteRule(rule: NoteRule, replacing: NoteRule? = null) = update { it.copy(noteRules = it.noteRules.with(rule, replacing)) }

    /** [gap] is given when this is the payment that explains it. [count] is for money received; see [received]. */
    fun addManual(amount: Long, incoming: Boolean, payee: String, time: Long, gap: Gap? = null, category: String? = null, count: Boolean = true) {
        // Not from [time], which can be the same for several that are added afterwards.
        val key = if (gap != null) "$GAP_KEY${gap.id}" else "$MANUAL${System.currentTimeMillis()}"
        val tx = Tx(0, time, amount, incoming, payee, MANUAL, "Added by you", "", key, Status.COUNTED, category = category)
        val excluded = settings.value.rules.any { it.matches(tx) }
        following {
            db.insert(if (excluded) tx.copy(status = Status.EXCLUDED) else if (incoming && !count) received(tx, ledger.value, false) else tx)
            reload()
        }
    }

    /** Corrects a payment that was added by hand. */
    fun editManual(tx: Tx, amount: Long, payee: String, time: Long) = edit(tx.copy(amount = amount, payee = payee, time = time).withValidParts())

    /** Takes the payment away, with the chance to regret it. */
    fun remove(tx: Tx) {
        edit(tx.copy(status = Status.IGNORED))
        changes.tryEmit(Change("${tx.name} is removed", tx.id, { txs.find { it.id == tx.id }?.let { edit(it.copy(status = tx.status)) } }))
    }

    /** Whether [tx] was paid or received, when the app got it wrong or did not know. */
    fun setDirection(tx: Tx, incoming: Boolean) {
        val new = tx.payingBack(emptyList()).copy(incoming = incoming, askLink = false, shares = 1).withValidParts()
        val asked = tx.status == Status.REVIEW || tx.askLink || tx.status == Status.COUNTED
        edit(if (!asked) new else if (incoming) received(new, ledger.value, settings.value.countsByItself(new)) else new.copy(status = Status.COUNTED))
    }

    /** [tx] was not for a purchase. It is only a gain if the user wants it to [count]. */
    fun gift(tx: Tx, count: Boolean) {
        edit(tx.payingBack(emptyList()).copy(status = if (count) Status.COUNTED else Status.EXCLUDED, askLink = false))
        changes.tryEmit(
            Change("${money(tx.amount, ore = true)} " + if (count) "counts" else "does not count", tx.id, {
                txs.find { it.id == tx.id }?.let { edit(it.payingBack(tx.purchases).copy(status = tx.status, askLink = tx.askLink)) }
            }),
        )
    }

    /** [tx] was paid with savings, so it is not taken from the budget. */
    fun fromSavings(tx: Tx) {
        edit(tx.copy(status = Status.EXCLUDED))
        changes.tryEmit(Change("${tx.name} does not count", tx.id, { txs.find { it.id == tx.id }?.let { edit(it.copy(status = tx.status)) } }))
    }

    /** See [removing]. */
    fun removeRecurring(due: Due, today: LocalDate, lower: Boolean) = fix("${due.of.name} is removed", { it.removing(due, today, lower) })

    /** Does what the user has answered, all at once. */
    fun finish(setup: Setup, today: LocalDate) {
        val before = settings.value
        val isNew = setup.items.map { it.id }.toSet() - before.recurring.map { it.id }.toSet()
        val done = setup.applied(before, ledger.value, today)
        done.counted.forEach { db.setStatus(it.id, Status.COUNTED) }
        _ledger.value = Ledger(db.all())
        update { done.settings }
        val count = setup.items.size
        changes.tryEmit(
            Change(if (count == 1) "${setup.items[0].name} is added" else "$count recurring payments are added", 0, {
                done.counted.forEach { db.setStatus(it.id, Status.EXCLUDED) }
                _ledger.value = Ledger(db.all())
                txs.filter { it.plannedFor in isNew }.forEach { db.delete(it.id) }
                _ledger.value = Ledger(db.all())
                update {
                    it.copy(budgets = before.budgets, rules = before.rules, recurring = before.recurring, belongs = before.belongs, notRecurring = before.notRecurring, recurringAsked = before.recurringAsked)
                }
            }),
        )
    }

    /** Takes [due] into the budget from this month on; see [Settings.including]. */
    fun includeRecurring(due: Due, today: LocalDate) {
        val before = settings.value
        val month = before.monthOf(today)
        // Those that do not come once in every full month need more working out.
        if (due.of.every != Period.MONTH || before.startDay > before.firstDay(month).toEpochDay()) return finish(Setup(listOf(due.of), makeRoom = true), today)
        val paid = due.payments.filter { it.status == Status.EXCLUDED && before.monthOf(it.time.toDate()) >= month }
        paid.forEach { db.setStatus(it.id, Status.COUNTED) }
        _ledger.value = Ledger(db.all())
        update { it.including(due, month) }
        changes.tryEmit(
            Change("${due.of.name} is in the budget", 0, {
                paid.forEach { db.setStatus(it.id, Status.EXCLUDED) }
                _ledger.value = Ledger(db.all())
                update { it.copy(budgets = before.budgets, rules = before.rules, recurring = before.recurring) }
            }),
        )
    }

    /** Says what money received was for; null if it was not for a purchase. See [paying] for when it already has one. */
    fun link(tx: Tx, purchase: Tx?) {
        if (purchase != null) return linkAll(ledger.value.paying(tx, purchase), null)
        // A bank transfer that only counted because it paid something back.
        val counts = if (tx.linkedTo != null) settings.value.countsByItself(tx) else tx.status == Status.COUNTED
        edit(tx.payingBack(emptyList()).copy(askLink = false, status = if (counts) Status.COUNTED else Status.EXCLUDED))
    }

    /** [tx] pays back all of [purchases], or those it already has if that is null. */
    fun linkAll(tx: Tx, purchases: List<Tx>?) =
        edit((if (purchases == null) tx else tx.payingBack(purchases.map { it.id })).copy(askLink = false, status = Status.COUNTED))

    /** [tx] was not for [purchase], but can still be for others. */
    fun unlink(tx: Tx, purchase: Tx) {
        val others = ledger.value.purchasesOf(tx).filter { it.id != purchase.id }
        if (others.isEmpty()) link(tx, null) else edit(tx.payingBack(others.map { it.id }))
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
            txs.filter { it.incoming && (it.status == Status.COUNTED || it.askLink && it.status == Status.EXCLUDED) && it.linkedTo == null && it.time >= purchase.time }
                .sortedBy { it.time }
                .forEach { tx ->
                    if (match(tx, ledger.value).clear?.id == purchase.id) {
                        db.update(tx.payingBack(listOf(purchase.id)).copy(askLink = false, status = Status.COUNTED))
                        _ledger.value = Ledger(db.all())
                    }
                }
        }
        refresh()
    }

    /** Lets [purchase] count over [months] instead of all at once; see [Portion]. */
    fun spread(purchase: Tx, months: Int) = edit(purchase.copy(months = months))

    fun backup() = Backup(Backup.FORMAT, settings.value, txs)

    /** Replaces everything. */
    fun restore(backup: Backup) {
        db.replaceAll(backup.payments)
        _ledger.value = Ledger(db.all())
        // It is in a file, or it could not have been restored.
        update { brought(backup.settings).copy(lastBackup = System.currentTimeMillis()) }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _autoBackup = MutableStateFlow(prefs.getString("autoBackup", null)?.let { runCatching { json.decodeFromString<AutoBackup>(it) }.getOrNull() })

    /** Null when it is off. */
    val autoBackup: StateFlow<AutoBackup?> = _autoBackup.asStateFlow()
    private var isBackingUp = false

    private fun setAutoBackup(value: AutoBackup?) {
        _autoBackup.value = value
        prefs.edit { if (value == null) remove("autoBackup") else putString("autoBackup", json.encodeToString(value)) }
    }

    /** Null if it did not work. */
    private suspend fun saved(auto: AutoBackup, now: Long): AutoBackup? {
        val backup = backup()
        val folder = BackupFolder(context, auto.folder)
        val file = withContext(Dispatchers.IO) { folder.save("delta-budget-weekly-${now.toDate()}.json", backup.encode()) } ?: return null
        update { it.copy(lastBackup = now) }
        val (new, old) = auto.with(file, now)
        withContext(Dispatchers.IO) { old.forEach(folder::remove) }
        return new
    }

    private fun release(folder: String) {
        runCatching { context.contentResolver.releasePersistableUriPermission(folder.toUri(), FOLDER_ACCESS) }
    }

    /**
     * Saves a backup in [folder], and then one every week. Changes nothing if the first one does not work, which [onDone]
     * is told. Not left to the screen, as what asked for it can be gone before it is done.
     */
    fun startAutoBackup(folder: Uri, onDone: (Boolean) -> Unit) {
        scope.launch { onDone(runCatching { started(folder) }.onFailure { Log.e("Repo", "The weekly backup did not start", it) }.getOrDefault(false)) }
    }

    private suspend fun started(folder: Uri): Boolean {
        val old = autoBackup.value
        val isSame = old?.folder == "$folder"
        // Fails if it is only for now, as the next one could not be saved then.
        context.contentResolver.takePersistableUriPermission(folder, FOLDER_ACCESS)
        val name = withContext(Dispatchers.IO) { BackupFolder(context, "$folder").name() }
        val new = name?.let { saved(AutoBackup("$folder", it, files = if (isSame) old!!.files else emptyList()), System.currentTimeMillis()) }
        if (new != null) {
            if (old != null && !isSame) release(old.folder)
            setAutoBackup(new)
        } else if (!isSame) release("$folder")
        return new != null
    }

    /** Those that are saved already stay in the folder. */
    fun stopAutoBackup() {
        autoBackup.value?.let { release(it.folder) }
        setAutoBackup(null)
    }

    /** Saves the weekly backup if it is time for it. [onDone] is always called, and before Android loses patience. */
    fun autoBackUp(onDone: () -> Unit) {
        val auto = autoBackup.value
        val now = System.currentTimeMillis()
        if (auto == null || isBackingUp || !auto.isDue(now) || txs.isEmpty()) return onDone()
        isBackingUp = true
        val job = scope.launch {
            try {
                val new = runCatching { saved(auto, now) }.onFailure { Log.e("Repo", "The weekly backup failed", it) }.getOrNull() ?: auto.copy(tried = now)
                // The user can have turned it off, or chosen another folder, while it was saved.
                if (autoBackup.value == auto) setAutoBackup(new)
            } finally {
                isBackingUp = false
            }
        }
        scope.launch {
            withTimeoutOrNull(PATIENCE_MS) { job.join() }
            onDone()
        }
    }

    /** What was last done to a category, or removed, for the user to undo. */
    val changes = MutableSharedFlow<Change>(extraBufferCapacity = 8)

    /**
     * Puts what is left of [tx] after its parts in [category]. With [everywhere] this is learned for all payments to
     * the shop. If that is not said, it is for a shop that is not known yet; for others it is more likely that this one
     * payment is different.
     */
    fun categorise(tx: Tx, category: String, everywhere: Boolean? = null): Change {
        val categorizer = Categorizer(settings.value, ledger.value)
        val shop = categorizer.shop(tx).takeIf { !tx.incoming }
        val to = categorizer[category]!!.name
        val name = categorizer.name(tx)
        val previous = settings.value.shopRules.find { it.shop == shop }?.category
        val always = shop != null && everywhere ?: (categorizer.main(tx) == null)
        val recounted = following(tx.id) {
            if (always) _settings.value = settings.value.withShopRule(shop!!, category).also(::save)
            put(tx.copy(category = if (always) null else category))
        }
        val text = if (always) "$name is now $to" else if (shop == null) "Now $to" else "Only this one is now $to"
        return Change(text + counting(tx), tx.id, {
            if (shop != null) _settings.value = settings.value.withShopRule(shop, previous).also(::save)
            restoreCategory(tx, recounted)
        })
    }

    /** Said about [old] when its new category has decided whether it counts. */
    private fun counting(old: Tx) = when (txs.find { it.id == old.id }?.status) {
        old.status -> ""
        Status.COUNTED -> ", and counts"
        else -> ", and does not count"
    }

    /** Puts [amount] of [tx] in [category]. Null if it is more than there is. */
    fun split(tx: Tx, category: String, amount: Long): Change? {
        val new = tx.withPart(category, amount) ?: return null
        val recounted = following(tx.id) { put(new) }
        val to = Categorizer(settings.value, ledger.value)[category]!!.name
        return Change("${money(amount, ore = true)} is now $to" + counting(tx).replace("and", "and the payment"), tx.id, { restoreCategory(tx, recounted) })
    }

    private var answer: Answer? = null

    /** What the user did about [tx] in the notification, or the [problem] with it. */
    fun answered(tx: Tx, change: Change?, problem: String? = null) {
        answer = Answer(tx.id, System.currentTimeMillis(), change, problem)
        if (change != null) prefs.edit { putLong("handled", tx.id) }
    }

    fun undoLatest(tx: Tx) {
        answer?.takeIf { it.tx == tx.id }?.change?.undo?.invoke()
        answer = null
        prefs.edit { remove("handled") }
    }

    /** The newest payment, for the notification to ask about. Null once it is dealt with or old. */
    fun latest(now: Long = System.currentTimeMillis()): Latest? {
        if (!settings.value.showLatest) return null
        val tx = txs.firstOrNull { it.status == Status.COUNTED && !it.incoming && it.source != MANUAL }?.takeIf { now - it.time < LATEST_MS } ?: return null
        val categorizer = Categorizer(settings.value, ledger.value)
        val name = categorizer.name(tx)
        val recent = answer?.takeIf { it.tx == tx.id && now - it.time < ANSWER_MS }
        if (recent?.change != null) return Latest(tx, recent.change.text.let { if (it.startsWith(name)) it else "$name: $it" }, done = true, canUndo = true)
        if (prefs.getLong("handled", -1) == tx.id) return null
        val category = categorizer.split(tx).joinToString(" + ") { categorizer[it.category]?.name ?: "what was it?" }
        return Latest(tx, recent?.problem ?: "$name ${money(tx.amount, ore = true)} · $category", done = false, canUndo = false)
    }

    /** Also lets those that were [recounted] with it count as before. */
    private fun restoreCategory(old: Tx, recounted: List<Tx>) {
        recounted.forEach { was -> txs.find { it.id == was.id }?.let { db.update(it.copy(status = was.status, askLink = was.askLink)) } }
        _ledger.value = Ledger(db.all())
        txs.find { it.id == old.id }?.let { put(it.copy(category = old.category, parts = old.parts).withValidParts()) }
    }

    fun edit(tx: Tx) {
        following(tx.id) { put(tx) }
    }

    private fun put(tx: Tx) {
        db.update(tx)
        reload()
    }

    /** Also excludes what the rule matches among the payments already recorded since [since]. */
    fun addRule(rule: Rule, since: Long, replacing: Rule? = null) {
        txs.filter { it.status == Status.COUNTED && it.time >= since && rule.matches(it) }
            .forEach { db.setStatus(it.id, Status.EXCLUDED) }
        _ledger.value = Ledger(db.all())
        update { it.copy(rules = it.rules.with(rule, replacing)) }
    }

    private fun reload() {
        _ledger.value = Ledger(db.all())
        refresh()
    }

    fun snapshot(now: Long = System.currentTimeMillis()) = snapshot(settings.value, ledger.value, now)
}

/** The latest payment as the notification shows it. [done] is when the user has just dealt with it there. */
class Latest(val tx: Tx, val text: String, val done: Boolean, val canUndo: Boolean)

private class Answer(val tx: Long, val time: Long, val change: Change?, val problem: String?)

private const val LATEST_MS = 12 * 3_600_000L
private const val ANSWER_MS = 5 * 60_000L

class Change(val text: String, val tx: Long, val undo: () -> Unit)

private const val PLANS = 4
private const val FOLDER_ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
private const val PATIENCE_MS = 30_000L
private const val NOTES_KEPT = 200
private const val NOTE_DAYS = 45

private class Db(context: Context) : SQLiteOpenHelper(context, "payments.db", null, 6) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE tx (id INTEGER PRIMARY KEY AUTOINCREMENT, time INTEGER NOT NULL, amount INTEGER NOT NULL,
               incoming INTEGER NOT NULL, payee TEXT NOT NULL, source TEXT NOT NULL, sourceName TEXT NOT NULL,
               text TEXT NOT NULL, key TEXT NOT NULL, status TEXT NOT NULL, duplicateOf INTEGER)""",
        )
        onUpgrade(db, 1, 6)
    }

    /** Each version adds to the one before, so that a new database takes the same steps as an old one. */
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE tx ADD COLUMN linkedTo INTEGER")
            db.execSQL("ALTER TABLE tx ADD COLUMN askLink INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE tx ADD COLUMN shares INTEGER NOT NULL DEFAULT 1")
        }
        if (oldVersion < 3) {
            db.execSQL(
                """CREATE TABLE note (id INTEGER PRIMARY KEY AUTOINCREMENT, time INTEGER NOT NULL, source TEXT NOT NULL,
                   sourceName TEXT NOT NULL, key TEXT NOT NULL, title TEXT NOT NULL, body TEXT NOT NULL)""",
            )
            // Start with those that became payments. Their title is the first line of the text.
            db.execSQL(
                """INSERT INTO note (time, source, sourceName, key, title, body)
                   SELECT time, source, sourceName, key, substr(text, 1, instr(text || char(10), char(10)) - 1),
                   substr(text, instr(text || char(10), char(10)) + 1) FROM tx WHERE source != '$MANUAL' AND text != ''""",
            )
        }
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE tx ADD COLUMN category TEXT")
            db.execSQL("ALTER TABLE tx ADD COLUMN parts TEXT NOT NULL DEFAULT ''")
        }
        if (oldVersion < 5) db.execSQL("ALTER TABLE tx ADD COLUMN alsoFor TEXT NOT NULL DEFAULT ''")
        if (oldVersion < 6) db.execSQL("ALTER TABLE tx ADD COLUMN months INTEGER NOT NULL DEFAULT 1")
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
                    alsoFor = c.getString(col("alsoFor")).split(',').mapNotNull(String::toLongOrNull),
                    askLink = c.getInt(col("askLink")) == 1,
                    shares = c.getInt(col("shares")),
                    category = c.getString(col("category")),
                    parts = c.getString(col("parts")).let { if (it.isEmpty()) emptyList() else Json.decodeFromString(it) },
                    months = c.getInt(col("months")),
                ),
            )
        }
    }

    fun notes(): List<Note> = readableDatabase.rawQuery(
        "SELECT source, sourceName, key, time, title, body FROM note ORDER BY time DESC, id DESC", null,
    ).use { c ->
        buildList {
            while (c.moveToNext()) {
                add(Note(c.getString(0), c.getString(1), c.getString(2), c.getLong(3), c.getString(4), c.getString(5)))
            }
        }
    }

    /** Keeps the last [NOTES_KEPT], and none that are older than [NOTE_DAYS] days. */
    fun insert(note: Note) = writableDatabase.run {
        insertOrThrow(
            "note", null,
            ContentValues().apply {
                put("time", note.time)
                put("source", note.pkg)
                put("sourceName", note.appName)
                put("key", note.key)
                put("title", note.title)
                put("body", note.body)
            },
        )
        delete(
            "note", "time < ? OR id NOT IN (SELECT id FROM note ORDER BY time DESC LIMIT $NOTES_KEPT)",
            arrayOf("${System.currentTimeMillis() - NOTE_DAYS * DAY_MS}"),
        )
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
        put("alsoFor", tx.alsoFor.joinToString(","))
        put("askLink", tx.askLink)
        put("shares", tx.shares)
        put("category", tx.category)
        put("parts", if (tx.parts.isEmpty()) "" else Json.encodeToString(tx.parts))
        put("months", tx.months)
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

    fun delete(id: Long) = writableDatabase.delete("tx", "id = ?", arrayOf("$id"))

    /** All or nothing. */
    fun apply(plan: Plan) = writableDatabase.run {
        beginTransaction()
        try {
            plan.removed.forEach { delete(it.id) }
            plan.changed.forEach(::update)
            plan.new.forEach(::insert)
            setTransactionSuccessful()
        } finally {
            endTransaction()
        }
    }

    fun setStatus(id: Long, status: Status) = writableDatabase.update(
        "tx", ContentValues().apply { put("status", status.name) }, "id = ?", arrayOf("$id"),
    )
}
