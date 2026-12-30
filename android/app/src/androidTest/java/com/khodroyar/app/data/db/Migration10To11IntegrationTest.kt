package com.khodroyar.app.data.db

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Big round A1, real SQLite on the emulator: a version-10 database (6.9.2) is opened by the version-11 schema.
 * Every service survives unchanged with an empty «توضیحات», and a description written afterwards persists
 * across a close/reopen.
 */
@RunWith(AndroidJUnit4::class)
class Migration10To11IntegrationTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "migration-10-11-test.db"
    private fun build() = Room.databaseBuilder(context, AppDatabase::class.java, name)
        .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11)
        .addCallback(TrafficRouteSeed.onCreate)
        .build()

    @After fun cleanup() { context.deleteDatabase(name) }

    @Test fun version10ServicesSurviveWithAnEmptyDescriptionAndANewOnePersists() = runBlocking {
        context.deleteDatabase(name)
        build().apply { openHelper.writableDatabase; close() }
        SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL("ALTER TABLE services DROP COLUMN description")
            db.execSQL("""INSERT INTO services (id, date, type, carType, km, hours, workHours, startTime, endTime, origin, destination,
                passengers, requestNumber, tollCount, missionFood, missionToll, missionFine, income, timestamp, attachmentPath, delivered, personnelIds)
                VALUES ('s10-a', '1405/09/01', 'normal', 'soren', 33.0, 2.0, 2.0, '08:00', '10:00', 'مبارکه', 'اصفهان', 'علی', 'R-10', 1, 0, 0, 0, 910000, 't', '', 1, 'p-ali')""")
            db.version = 10
        }

        val migrated = build()
        try {
            assertEquals(APP_DATABASE_SCHEMA_VERSION, migrated.openHelper.readableDatabase.version)
            val row = requireNotNull(migrated.services().byId("s10-a"))
            assertEquals(910000L, row.income); assertEquals(33.0, row.km, 0.0); assertEquals("R-10", row.requestNumber)
            assertEquals("p-ali", row.personnelIds); assertTrue(row.delivered)
            assertEquals("", row.description)
            migrated.services().insert(row.copy(description = "بار اضافه، برگشت با تأخیر"))
        } finally { migrated.close() }

        val reopened = build()
        try {
            assertEquals("بار اضافه، برگشت با تأخیر", requireNotNull(reopened.services().byId("s10-a")).description)
        } finally { reopened.close() }
    }
}
