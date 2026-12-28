package app.deltabudget

/** The kinds of notification the app knows without being taught. [Parser] reads them; the user's own rules go first. */
enum class Preset(val source: String, val title: String, val meaning: String) {
    BULDER_PURCHASE(BULDER, "Bulder purchases", "Amount from the title, shop from the text"),
    BULDER_INCOME(BULDER, "Bulder income", "Amount from the text, named Inntekt"),
    VIPPS_RECEIVED(VIPPS, "Vipps received", "Amount and sender from the text"),
    WALLET_PURCHASE(WALLET, "Google Wallet purchases", "Amount from the text, shop from the title");

    private fun fits(note: Note) = note.pkg == source && when (this) {
        BULDER_PURCHASE -> Parser.balance(note.text) != null
        BULDER_INCOME -> note.title.contains("inntekt", ignoreCase = true)
        VIPPS_RECEIVED -> Parser.parse(note)?.incoming == true
        WALLET_PURCHASE -> Parser.parse(note)?.incoming == false
    }

    companion object {
        fun of(note: Note) = entries.firstOrNull { it.fits(note) }
    }
}

fun Settings.isOn(preset: Preset) = preset.source in sources && preset.name !in presetsOff

/** Turning one on also starts reading its app. */
fun Settings.with(preset: Preset, on: Boolean) =
    if (on) copy(sources = sources + preset.source, presetsOff = presetsOff - preset.name)
    else copy(presetsOff = presetsOff + preset.name)
