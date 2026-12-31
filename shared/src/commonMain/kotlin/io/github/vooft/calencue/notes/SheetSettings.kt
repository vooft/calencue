package io.github.vooft.calencue.notes

/**
 * The "Settings" tab of the notes spreadsheet: what an account's devices share besides the notes. Each row is a
 * name and a value. The tab is added when the first setting is stored, so a spreadsheet may not have it.
 */
object SheetSettings {
    const val SHEET_TITLE = "Settings"
    val HEADER: List<String> = listOf("Setting", "Value")

    /** The text that a new note starts with. */
    const val NOTE_TEMPLATE = "Note template"

    const val ALL_ROWS_RANGE = "$SHEET_TITLE!A1:B"
    const val NAMES_RANGE = "$SHEET_TITLE!A1:A"
    const val HEADER_RANGE = "$SHEET_TITLE!A1:B1"

    fun rowRange(rowNumber: Int): String = "$SHEET_TITLE!A$rowNumber:B$rowNumber"

    /** The value stored under [name], or an empty text. A later row replaces an earlier one. */
    fun value(rows: List<List<String>>, name: String): String =
        rows.lastOrNull { it.firstOrNull()?.trim().equals(name, ignoreCase = true) }?.getOrNull(1).orEmpty()

    /** The sheet row number that [name] is, or is to be, stored in, given the first column of the tab. */
    fun rowNumber(names: List<List<String>>, name: String): Int {
        val index = names.indexOfLast { it.firstOrNull()?.trim().equals(name, ignoreCase = true) }
        // Row 1 is the header also when the tab is still empty.
        return if (index >= 0) index + 1 else maxOf(names.size, 1) + 1
    }
}
