package com.khodroyar.app.core.records

import org.junit.Assert.*
import org.junit.Test

/** DB v9 service ↔ personnel links: encoding, the exact-name migration seed, and passengers text edits. */
class PersonnelLinksTest {
    @Test fun encodeDecodeToggle() {
        assertEquals(listOf("a", "b"), PersonnelLinks.decode(" a, b ,,a"))
        assertEquals("a,b", PersonnelLinks.encode(listOf("a", " b", "a", "", "x,y")))
        assertEquals("a,b", PersonnelLinks.toggle("a", "b"))
        assertEquals("b", PersonnelLinks.toggle("a,b", "a"))
        assertTrue(PersonnelLinks.contains("p-1,p-10", "p-10"))
        assertFalse(PersonnelLinks.contains("p-10", "p-1"))
        assertFalse(PersonnelLinks.contains("", ""))
    }

    @Test fun passengerNamesSplitOnPersianAndLatinSeparators() {
        assertEquals(listOf("علی رضایی", "مریم احمدی", "رضا", "سارا"),
            PersonnelLinks.passengerNames("علی رضایی، مریم احمدی و رضا\nسارا"))
        assertEquals("علی رضایی", PersonnelLinks.normalizeName(" علي   رضايي "))
    }

    @Test fun seedLinksOnlyWholeUniqueNames() {
        val personnel = mapOf("p-ali" to "علی رضایی", "p-maryam" to "مریم احمدی", "p-x1" to "رضا", "p-x2" to "رضا")
        val seeded = PersonnelLinks.seed(mapOf(
            "s1" to "علی رضایی، مریم احمدی",
            "s2" to "علي رضايي",
            "s3" to "علی رضایی‌نژاد",
            "s4" to "رضا",            // two people share this exact name: ambiguous, not linked
            "s5" to "",
        ), personnel)
        assertEquals(mapOf("s1" to "p-ali,p-maryam", "s2" to "p-ali"), seeded)
        assertTrue(PersonnelLinks.seed(mapOf("s" to "علی"), emptyMap()).isEmpty())
        assertEquals("p-maryam", PersonnelLinks.idsForText("مریم احمدی", personnel))
    }

    @Test fun nameEditsKeepOtherEntries() {
        assertEquals("علی", PersonnelLinks.withName("", "علی"))
        assertEquals("علی، مریم", PersonnelLinks.withName("علی", "مریم"))
        assertEquals("علی", PersonnelLinks.withName("علی", "علي"))
        assertEquals("مریم، رضا", PersonnelLinks.withoutName("علی، مریم و رضا", "علی"))
        assertEquals("", PersonnelLinks.withoutName("علی", "علی"))
    }
}
