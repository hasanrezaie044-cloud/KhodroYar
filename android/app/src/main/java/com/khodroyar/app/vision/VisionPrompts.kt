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

    // ------------------------------------------------------------------ 7.0.3: one column / one cell per image
    // The 7.0.2 header prompt (whole header row, "from RIGHT to LEFT") came back left-to-right on the real page, so
    // titles and values were mapped to the wrong columns. A single cell or a single column has no left/right order.

    /** One header cell. */
    fun headerCell(): String =
        "The image shows ONE header cell of a printed Persian (Farsi) table. Write its title exactly as printed; " +
            "if it is printed on two lines, join them with a space. Use \"\" if the cell is blank. " +
            "Output only a JSON array with one string."

    /** [count] cells of one column, stacked top to bottom. No example values (7.0.1: examples were copied). */
    fun column(count: Int, title: String): String = buildString {
        append("The image shows $count cell(s) of ONE column of a printed Persian (Farsi) table, stacked from top to bottom ")
        append("and separated by horizontal lines.")
        if (title.isNotBlank()) append(" The column title is \"").append(title.trim()).append("\".")
        append(" Write the content of each cell from TOP to BOTTOM as a JSON array of exactly $count strings, one string per cell. ")
        append("Copy Persian digits, Jalali dates (year/month/day) and words exactly as printed in that cell; ")
        append("a single small dot alone in a cell is the Persian digit zero. ")
        append("Use \"\" for an empty cell and \"?\" for a cell you cannot read. Read every cell on its own; never invent a value. ")
        append("Output only the JSON array.")
    }

    /** One data cell read on its own (after a column answer had the wrong number of cells). */
    fun cell(title: String): String = buildString {
        append("The image shows ONE cell of a printed Persian (Farsi) table")
        if (title.isNotBlank()) append(" from the column \"").append(title.trim()).append("\"")
        append(". Write its content exactly as printed (digits, a Jalali date year/month/day, or words); ")
        append("a single small dot alone is the Persian digit zero. ")
        append("Use \"\" if the cell is empty and \"?\" if you cannot read it. Output only a JSON array with one string.")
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
