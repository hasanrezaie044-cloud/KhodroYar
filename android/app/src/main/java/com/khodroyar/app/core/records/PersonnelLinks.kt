package com.khodroyar.app.core.records

/**
 * Service ↔ personnel links (DB v9, board 29). A service stores the ids of the people it carried as a
 * comma-separated list in `services.personnelIds`; ids are UUIDs, so they never contain a comma.
 */
object PersonnelLinks {
    fun decode(raw: String?): List<String> =
        raw.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    fun encode(ids: Collection<String>): String =
        ids.map { it.trim() }.filter { it.isNotEmpty() && ',' !in it }.distinct().joinToString(",")

    fun contains(raw: String?, id: String): Boolean = id.isNotBlank() && id in decode(raw)

    fun toggle(raw: String?, id: String): String {
        val ids = decode(raw)
        return encode(if (id in ids) ids - id else ids + id)
    }

    /** Persian/Arabic letter variants, ZWNJ and repeated spaces folded so «علی رضایی» == «علي  رضايي». */
    fun normalizeName(value: String): String = value
        .replace('ي', 'ی').replace('ى', 'ی').replace('ك', 'ک')
        .replace('\u200C', ' ').replace('\u200F', ' ').replace('\u200E', ' ')
        .trim().replace(Regex("\\s+"), " ")

    private val separators = Regex("\\s*(?:[,،;؛\\n/|+]|\\s+و\\s+)\\s*")

    /** The individual names in a free-text passengers field («علی رضایی، مریم احمدی و رضا»). */
    fun passengerNames(passengers: String): List<String> =
        passengers.split(separators).map(::normalizeName).filter { it.isNotEmpty() }

    /**
     * The one-time seed of the v8→v9 migration: a person is linked to a service only when their full name is
     * one whole entry of that service's passengers text (no partial or fuzzy matches). People who share the
     * exact same name are both skipped for that entry, because the text cannot tell them apart.
     */
    fun seed(services: Map<String, String>, personnel: Map<String, String>): Map<String, String> {
        val byName = personnel.entries
            .map { (id, name) -> normalizeName(name) to id }
            .filter { it.first.isNotEmpty() }
            .groupBy({ it.first }, { it.second })
            .filterValues { it.size == 1 }
            .mapValues { it.value.single() }
        if (byName.isEmpty()) return emptyMap()
        return services.mapNotNull { (serviceId, passengers) ->
            val ids = passengerNames(passengers).mapNotNull { byName[it] }
            if (ids.isEmpty()) null else serviceId to encode(ids)
        }.toMap()
    }

    /** Links for a passengers text that came from somewhere without ids (a preset, the auto-service settings). */
    fun idsForText(passengers: String, personnel: Map<String, String>): String =
        seed(mapOf("" to passengers), personnel)[""].orEmpty()

    /** Adds [name] to the passengers text when it is not already one of its entries. */
    fun withName(passengers: String, name: String): String {
        val clean = name.trim()
        if (clean.isEmpty() || normalizeName(clean) in passengerNames(passengers)) return passengers
        return if (passengers.isBlank()) clean else passengers.trim() + "، " + clean
    }

    /** Removes the entry equal to [name] from the passengers text, keeping the other entries. */
    fun withoutName(passengers: String, name: String): String {
        val target = normalizeName(name)
        val kept = passengers.split(separators).map { it.trim() }.filter { it.isNotEmpty() && normalizeName(it) != target }
        return kept.joinToString("، ")
    }
}
