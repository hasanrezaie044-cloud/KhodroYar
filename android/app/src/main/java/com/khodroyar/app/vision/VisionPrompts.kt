package com.khodroyar.app.vision

/** Prompts (English instructions work best for the 2B model; the answer keeps the printed Persian text). */
object VisionPrompts {
    const val SYSTEM = "You transcribe printed Persian (Farsi) table cells exactly as printed. You never guess, compute or fill in values. You answer with JSON only."

    fun header(columns: Int?): String = buildString {
        append("The image is the header row of a Persian table (right-to-left). ")
        if (columns != null) append("It has exactly $columns columns. ")
        append("Write the column titles from RIGHT to LEFT as a JSON array of strings, copying the Persian text exactly. ")
        append("Use \"\" for a column without a title. Output only the JSON array.")
    }

    fun rows(rows: Int, columns: Int, titles: List<String>): String = buildString {
        append("The image shows the header row of a Persian table followed by $rows data row(s). ")
        append("The table has $columns columns, read from RIGHT to LEFT")
        if (titles.any { it.isNotBlank() }) append(": ").append(titles.joinToString(" | ") { it.ifBlank { "-" } })
        append(". For each data row below the header, give every cell from RIGHT to LEFT as a JSON array of exactly $columns strings. ")
        // 7.0.2: NO example values here. 7.0.0 showed a sample date and the model copied it into every cell it could
        // not read (all of Sepahan page 143 came back as that date). Instructions describe formats in words only.
        append("Copy digits, Jalali dates (year/month/day), times and words exactly as printed in THAT cell. ")
        append("Never copy a value from another cell, another row, the header or these instructions. ")
        append("Use \"\" for an empty cell and \"?\" for a cell you cannot read. ")
        append("Do not repeat the header. Output only {\"rows\": [[...]]} with exactly $rows inner arrays.")
    }
}

/** Header titles → fields (pure; unit-tested). Each specific field is used once; repeats become OTHER. */
object VisionFieldMapping {
    fun assign(titles: List<String>): List<ReportField> {
        val used = HashSet<ReportField>()
        return titles.map { t ->
            val f = ReportField.fromHeader(t)
            if (f == ReportField.OTHER || used.add(f)) f else ReportField.OTHER
        }
    }
}
