package com.khodroyar.app.vision

/**
 * 7.0.5: makes the model's words agree across the text columns of one page (pure; unit-tested).
 *
 * The model reads one cell per group ([TextColumnClusters]), so the same place name is read several times — and on
 * the first phone photo it came back as «اصفهان» for 25 rows but «اصلهان» for 13, «فولاد» for 16 but «لولاد» for 4.
 * A word is replaced by a word that the page uses for MORE rows and that is at most one letter in five away
 * ([MIN_SIMILARITY]); words shorter than [MIN_LENGTH] letters are never touched (one letter is a large change there).
 * The words of all text columns vote together (مبداء and مقصد name the same places). Applied word by word, so
 * «نگین - اصلهان» becomes «نگین - اصفهان».
 */
object TextVocabulary {
    const val MIN_SIMILARITY = 0.8
    const val MIN_LENGTH = 4

    /** Arabic-keyboard letters and spacing normalised (the model mixes ي/ی, ك/ک). */
    fun normalise(s: String): String =
        s.replace('ي', 'ی').replace('ى', 'ی').replace('ك', 'ک').trim().replace(Regex("\\s+"), " ")

    internal fun similarity(a: String, b: String): Double {
        if (a == b) return 1.0
        val n = maxOf(a.length, b.length)
        if (n == 0) return 1.0
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1); cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return 1.0 - prev[b.length].toDouble() / n
    }

    /**
     * [answers]: each distinct answer of the page with the number of rows it fills. Returns answer → corrected
     * answer for the answers that change (others are absent).
     */
    fun merge(answers: Map<String, Int>): Map<String, String> {
        // 7.0.7: answers that differ only in spacing are one answer (Mordad: «کار تکس نیمه اول» in مبداء and
        // «کارتکس نیمه اول» in مقصد of the same row). The variant filling more rows wins; on a tie the one with fewer
        // spaces (a word split by the model is far more common than two words run together).
        val spaced = LinkedHashMap<String, String>()
        answers.keys.groupBy { unspaced(it) }.values.filter { it.size > 1 }.forEach { variants ->
            val best = variants.maxWith(compareBy<String> { answers[it] ?: 0 }.thenByDescending { normalise(it).count { ch -> ch == ' ' || ch == '\u200C' } }.thenBy { it })
            variants.filter { it != best }.forEach { spaced[it] = normalise(best) }
        }
        val merged = HashMap<String, Int>()
        answers.forEach { (a, rows) -> val to = spaced[a] ?: a; merged[to] = (merged[to] ?: 0) + rows }
        val words = mergeWords(merged)
        val out = LinkedHashMap<String, String>()
        for (a in answers.keys) {
            val step = spaced[a] ?: a
            val fixed = words[step] ?: step
            if (fixed != a) out[a] = fixed
        }
        return out
    }

    /** Spacing and zero-width non-joiners removed (after [normalise]). */
    internal fun unspaced(s: String): String = normalise(s).replace(" ", "").replace("\u200C", "")

    private fun mergeWords(answers: Map<String, Int>): Map<String, String> {
        val weight = HashMap<String, Int>()
        answers.forEach { (a, rows) -> normalise(a).split(' ').filter { it.isNotEmpty() }.forEach { w -> weight[w] = (weight[w] ?: 0) + rows } }
        // Heaviest words first; a word that is itself replaced never becomes a target (no chains).
        val canonical = HashMap<String, String>()
        for (w in weight.keys.sortedWith(compareByDescending<String> { weight[it] }.thenBy { it })) {
            if (w.length < MIN_LENGTH) continue
            val target = weight.keys.filter { t -> t != w && t !in canonical && t.length >= MIN_LENGTH && weight[t]!! > weight[w]!! && similarity(w, t) >= MIN_SIMILARITY }
                .maxWithOrNull(compareBy<String> { weight[it] }.thenBy { similarity(w, it) })
            if (target != null) canonical[w] = target
        }
        val out = LinkedHashMap<String, String>()
        for (a in answers.keys) {
            val fixed = normalise(a).split(' ').joinToString(" ") { canonical[it] ?: it }
            if (fixed != a) out[a] = fixed
        }
        return out
    }
}
