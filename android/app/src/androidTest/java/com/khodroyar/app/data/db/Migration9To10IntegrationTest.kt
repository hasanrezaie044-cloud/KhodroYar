package com.khodroyar.app.data.db

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.khodroyar.app.traffic.TrafficRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real SQLite on the emulator: a version-9 database (6.2.0) is opened by the 6.3.0 schema. Every service
 * survives, `traffic_routes` gets exactly the six built-in corridors once, and a deleted route stays deleted
 * after a close/reopen (nothing re-seeds an existing database).
 */
@RunWith(AndroidJUnit4::class)
class Migration9To10IntegrationTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "migration-9-10-test.db"
    private fun build() = Room.databaseBuilder(context, AppDatabase::class.java, name)
        .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11)
        .addCallback(TrafficRouteSeed.onCreate)
        .build()

    @After fun cleanup() { context.deleteDatabase(name) }

    @Test fun version9DataSurvivesAndTheSixRoutesAreSeededOnceAndStayDeleted() = runBlocking {
        context.deleteDatabase(name)
        build().apply { openHelper.writableDatabase; close() }
        SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL("DROP TABLE traffic_routes")
            db.execSQL("ALTER TABLE services DROP COLUMN description") // big round (version 11) column
            db.execSQL("""INSERT INTO services (id, date, type, carType, km, hours, workHours, startTime, endTime, origin, destination,
                passengers, requestNumber, tollCount, missionFood, missionToll, missionFine, income, timestamp, attachmentPath, delivered, personnelIds)
                VALUES ('s9-a', '1405/08/20', 'normal', 'soren', 20.0, 1.0, 1.0, '08:00', '09:00', 'مبارکه', 'اصفهان', '', '', 0, 0, 0, 0, 400000, 't', '', 1, '')""")
            db.version = 9
        }

        val migrated = build()
        try {
            assertEquals(APP_DATABASE_SCHEMA_VERSION, migrated.openHelper.readableDatabase.version)
            assertEquals(400000L, migrated.services().byId("s9-a")!!.income)
            val routes = migrated.trafficRoutes().allOnce()
            assertEquals(TrafficRepository.CORRIDORS.map { it.id }, routes.map { it.id })
            assertTrue(routes.all { it.builtin })
            TrafficRepository.CORRIDORS.zip(routes).forEach { (c, r) ->
                assertEquals(c.title, r.title)
                assertEquals(c.originLat, r.originLat, 0.0)
                assertEquals(c.destLng, r.destLng, 0.0)
                assertEquals(c.referenceSec, r.referenceSec, 0.0)
            }
            migrated.trafficRoutes().delete("zobahan")
            assertEquals(5, migrated.trafficRoutes().observeAll().first().size)
        } finally { migrated.close() }

        val reopened = build()
        try {
            val ids = reopened.trafficRoutes().allOnce().map { it.id }
            assertEquals(5, ids.size)
            assertFalse("a deleted route is never re-seeded", "zobahan" in ids)
        } finally { reopened.close() }
    }

    @Test fun freshInstallSeedsTheSixRoutes() = runBlocking {
        context.deleteDatabase(name)
        val fresh = build()
        try {
            assertEquals(6, fresh.trafficRoutes().count())
        } finally { fresh.close() }
    }
}
