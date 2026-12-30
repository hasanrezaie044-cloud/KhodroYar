package com.khodroyar.app.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL("""
            CREATE TABLE IF NOT EXISTS insurance (
                id TEXT PRIMARY KEY NOT NULL,
                type TEXT NOT NULL,
                expiryDate TEXT NOT NULL,
                cost REAL NOT NULL,
                company TEXT NOT NULL,
                policyNumber TEXT NOT NULL,
                reminder INTEGER NOT NULL,
                timestamp TEXT NOT NULL
            )
        """)
        database.execSQL("CREATE INDEX IF NOT EXISTS index_insurance_expiryDate ON insurance(expiryDate)")
    }
}


val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL("ALTER TABLE services ADD COLUMN attachmentPath TEXT NOT NULL DEFAULT ''")
        database.execSQL("ALTER TABLE maintenances ADD COLUMN attachmentPath TEXT NOT NULL DEFAULT ''")
    }
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL("ALTER TABLE rates_by_year ADD COLUMN sparkPlugKmInterval INTEGER NOT NULL DEFAULT 40000")
        database.execSQL("ALTER TABLE rates_by_year ADD COLUMN brakePadKmInterval INTEGER NOT NULL DEFAULT 30000")
        database.execSQL("ALTER TABLE rates_by_year ADD COLUMN fuelFilterKmInterval INTEGER NOT NULL DEFAULT 20000")
    }
}


val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL("ALTER TABLE rates_by_year ADD COLUMN dailySalary REAL NOT NULL DEFAULT 0")
        database.execSQL("ALTER TABLE rates_by_year ADD COLUMN leaveAmount REAL NOT NULL DEFAULT 0")
    }
}

/** Holiday hourly rate; 0 means "not set" (holiday hours fall back to the normal rate). */
val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL("ALTER TABLE rates_by_year ADD COLUMN holidayHour REAL NOT NULL DEFAULT 0")
    }
}

/** Record attachments and editable vehicle/finance details. Existing records keep safe defaults. */
val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL("ALTER TABLE maintenances ADD COLUMN replacementParts TEXT NOT NULL DEFAULT ''")
        database.execSQL("ALTER TABLE maintenances ADD COLUMN notes TEXT NOT NULL DEFAULT ''")
        database.execSQL("ALTER TABLE fuels ADD COLUMN km REAL NOT NULL DEFAULT 0")
        database.execSQL("ALTER TABLE fuels ADD COLUMN station TEXT NOT NULL DEFAULT ''")
        database.execSQL("ALTER TABLE loans ADD COLUMN monthlyInstallment REAL NOT NULL DEFAULT 0")
        database.execSQL("ALTER TABLE loans ADD COLUMN notes TEXT NOT NULL DEFAULT ''")
        database.execSQL("ALTER TABLE personal_expenses ADD COLUMN km REAL NOT NULL DEFAULT 0")
        database.execSQL("ALTER TABLE personal_expenses ADD COLUMN notes TEXT NOT NULL DEFAULT ''")
        database.execSQL("""
            CREATE TABLE IF NOT EXISTS record_attachments (
                id TEXT NOT NULL PRIMARY KEY,
                recordType TEXT NOT NULL,
                recordId TEXT NOT NULL,
                filePath TEXT NOT NULL,
                mimeType TEXT NOT NULL,
                addedAt INTEGER NOT NULL
            )
        """)
        database.execSQL("CREATE INDEX IF NOT EXISTS index_record_attachments_recordType_recordId ON record_attachments(recordType, recordId)")
        database.execSQL("""
            CREATE TABLE IF NOT EXISTS loan_installments (
                id TEXT NOT NULL PRIMARY KEY,
                loanId TEXT NOT NULL,
                number INTEGER NOT NULL,
                amount INTEGER NOT NULL,
                dueDate TEXT NOT NULL,
                paidDate TEXT NOT NULL,
                notes TEXT NOT NULL
            )
        """)
        database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_loan_installments_loanId_number ON loan_installments(loanId, number)")
        database.execSQL("CREATE INDEX IF NOT EXISTS index_loan_installments_dueDate ON loan_installments(dueDate)")
    }
}

/** Per-service delivery status (5.9.1). Every existing service starts as not delivered. */
val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL("ALTER TABLE services ADD COLUMN delivered INTEGER NOT NULL DEFAULT 0")
    }
}

/**
 * Service ↔ personnel links (6.2.0, board 29). Every existing row survives unchanged; the new column is then
 * seeded once, and only where a person's full name is one whole entry of the service's passengers text
 * ([com.khodroyar.app.core.records.PersonnelLinks.seed]). Everything else starts unlinked.
 */
val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL("ALTER TABLE services ADD COLUMN personnelIds TEXT NOT NULL DEFAULT ''")
        val personnel = buildMap {
            database.query("SELECT id, name FROM personnel").use { c -> while (c.moveToNext()) put(c.getString(0), c.getString(1).orEmpty()) }
        }
        if (personnel.isEmpty()) return
        val services = buildMap {
            database.query("SELECT id, passengers FROM services WHERE passengers <> ''").use { c ->
                while (c.moveToNext()) put(c.getString(0), c.getString(1).orEmpty())
            }
        }
        com.khodroyar.app.core.records.PersonnelLinks.seed(services, personnel).forEach { (id, ids) ->
            database.execSQL("UPDATE services SET personnelIds = ? WHERE id = ?", arrayOf<Any?>(ids, id))
        }
    }
}

/**
 * Deletable traffic routes (6.3.0). Creates `traffic_routes` and seeds the six built-in corridors ONCE with the
 * very same ids, titles and coordinates as [com.khodroyar.app.traffic.TrafficRepository.CORRIDORS]. No other
 * table is touched. This and the fresh-install `onCreate` callback are the only places that ever seed.
 */
val MIGRATION_9_10 = object : Migration(9, 10) {
    override fun migrate(database: SupportSQLiteDatabase) {
        TrafficRouteSeed.createTable(database)
        TrafficRouteSeed.seed(database)
    }
}

/** Big round A1: the free-text service description («توضیحات»). Existing rows get an empty description. */
val MIGRATION_10_11 = object : Migration(10, 11) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL("ALTER TABLE services ADD COLUMN description TEXT NOT NULL DEFAULT ''")
    }
}

object TrafficRouteSeed {
    fun createTable(database: SupportSQLiteDatabase) {
        database.execSQL("""
            CREATE TABLE IF NOT EXISTS traffic_routes (
                id TEXT NOT NULL,
                title TEXT NOT NULL,
                coverage TEXT NOT NULL,
                originLat REAL NOT NULL,
                originLng REAL NOT NULL,
                destLat REAL NOT NULL,
                destLng REAL NOT NULL,
                referenceSec REAL NOT NULL,
                builtin INTEGER NOT NULL,
                sortOrder INTEGER NOT NULL,
                createdAt INTEGER NOT NULL,
                PRIMARY KEY(id)
            )
        """)
    }

    /** INSERT OR IGNORE: never overwrites a row that already exists. */
    fun seed(database: SupportSQLiteDatabase, now: Long = System.currentTimeMillis()) {
        com.khodroyar.app.traffic.TrafficRoutes.defaults(now).forEach { r ->
            database.execSQL(
                "INSERT OR IGNORE INTO traffic_routes (id, title, coverage, originLat, originLng, destLat, destLng, referenceSec, builtin, sortOrder, createdAt) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                arrayOf<Any?>(r.id, r.title, r.coverage, r.originLat, r.originLng, r.destLat, r.destLng, r.referenceSec,
                    if (r.builtin) 1 else 0, r.sortOrder, r.createdAt),
            )
        }
    }

    /** Fresh installs only (Room calls onCreate once, when the file is created at the current version). */
    val onCreate = object : androidx.room.RoomDatabase.Callback() {
        override fun onCreate(db: SupportSQLiteDatabase) { seed(db) }
    }
}
