package com.khodroyar.app.data.db

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real SQLite on the emulator: a version-8 database (6.1.0) is opened by the 6.2.0 schema. Every service
 * survives unchanged; links are seeded only where a person's full name is a whole passengers entry, and the
 * per-person query then finds exactly those services, also after a close/reopen.
 */
@RunWith(AndroidJUnit4::class)
class Migration8To9IntegrationTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "migration-8-9-test.db"
    private fun build() = Room.databaseBuilder(context, AppDatabase::class.java, name)
        .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build()

    @After fun cleanup() { context.deleteDatabase(name) }

    @Test fun version8ServicesSurviveAndOnlyExactNamesAreLinked() = runBlocking {
        context.deleteDatabase(name)
        build().apply { openHelper.writableDatabase; close() }
        SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL("ALTER TABLE services DROP COLUMN personnelIds")
            db.execSQL("ALTER TABLE services DROP COLUMN description") // big round (version 11) column
            db.execSQL("INSERT INTO personnel (id, name, personnelCode, costCenter, phone, timestamp) VALUES ('p-ali', 'علی رضایی', '1001', '', '', 't')")
            db.execSQL("INSERT INTO personnel (id, name, personnelCode, costCenter, phone, timestamp) VALUES ('p-maryam', 'مریم احمدی', '1002', '', '', 't')")
            val rows = listOf(
                "s8-a" to "علی رضایی، مریم احمدی",
                "s8-b" to "علي رضايي",          // Arabic letter variants of the same name
                "s8-c" to "علی رضایی‌نژاد",      // a different, longer name: never a partial match
                "s8-d" to "",
            )
            rows.forEach { (id, passengers) ->
                db.execSQL("""INSERT INTO services (id, date, type, carType, km, hours, workHours, startTime, endTime, origin, destination,
                    passengers, requestNumber, tollCount, missionFood, missionToll, missionFine, income, timestamp, attachmentPath, delivered)
                    VALUES (?, '1405/08/10', 'normal', 'soren', 20.0, 1.0, 1.0, '08:00', '09:00', 'مبارکه', 'اصفهان', ?, '', 0, 0, 0, 0, 400000, 't', '', 1)""",
                    arrayOf<Any>(id, passengers))
            }
            db.version = 8
        }

        val migrated = build()
        try {
            assertEquals(APP_DATABASE_SCHEMA_VERSION, migrated.openHelper.readableDatabase.version)
            val byId = migrated.services().allOnce().associateBy { it.id }
            assertEquals(setOf("s8-a", "s8-b", "s8-c", "s8-d"), byId.keys)
            assertTrue(byId.values.all { it.delivered && it.income == 400000L && it.destination == "اصفهان" })
            assertEquals("p-ali,p-maryam", byId.getValue("s8-a").personnelIds)
            assertEquals("p-ali", byId.getValue("s8-b").personnelIds)
            assertEquals("", byId.getValue("s8-c").personnelIds)
            assertEquals("", byId.getValue("s8-d").personnelIds)
            assertEquals(listOf("s8-a", "s8-b"), migrated.services().observeForPersonnel("p-ali").first().map { it.id }.sorted())
            assertEquals(listOf("s8-a"), migrated.services().observeForPersonnel("p-maryam").first().map { it.id })
            // An id that is a prefix of another never matches it.
            assertTrue(migrated.services().observeForPersonnel("p-al").first().isEmpty())
        } finally { migrated.close() }

        val reopened = build()
        try {
            assertEquals("p-ali", reopened.services().byId("s8-b")!!.personnelIds)
        } finally { reopened.close() }
    }
}
