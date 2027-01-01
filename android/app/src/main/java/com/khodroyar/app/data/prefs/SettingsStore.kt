package com.khodroyar.app.data.prefs

import android.content.Context
import android.content.SharedPreferences
import com.khodroyar.app.security.CredentialMigration
import com.khodroyar.app.security.KeystoreSecretSlot
import com.khodroyar.app.security.NeshanApiKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Non-record app settings: appearance, privacy mode, monthly income goal, reminder
 * switches and the expiry dates the reminders are derived from, plus the saved
 * "auto service" preset (route/km/hours/times/tolls) used by the quick-fill button
 * and the optional daily auto-registration worker.
 *
 * These lived in AsyncStorage keys in the legacy app (appearance / goals /
 * reminderPrefs / settings). They are intentionally kept OUT of Room: a handful of
 * scalars, read synchronously at first composition, and no schema migration needed.
 *
 * The PIN is NOT stored here — it stays in EncryptedSharedPreferences
 * (security/PinStore) and is never exported, matching legacy behaviour.
 */
data class AppSettings(
    val themeMode: String = THEME_SYSTEM,
    /** Colour theme key - see AppPalette.fromWire. */
    val themeColor: String = THEME_COLOR_DEFAULT,
    val language: String = LANGUAGE_FA,
    /** Owner first name — collected on first launch; used for personal greetings. */
    val userFirstName: String = "",
    /** Owner last name — collected on first launch. */
    val userLastName: String = "",
    /** 6.0.0: optional vehicle label and plate shown in the home header chips (no schema change). */
    val vehicleName: String = "",
    val vehiclePlate: String = "",
    /** 8.0.0 profile: driver code, company and avatar printed on / shown with the company statement. */
    val driverCode: String = "",
    val companyName: String = "",
    /** 8.0.0: chosen profile picture (1..10 = bundled driver avatars, 0 = initial letter). */
    val avatarId: Int = 0,
    /**
     * Live vehicle odometer (کیلومتر فعلی خودرو).
     * Auto-increments when services with km are registered; also manually editable.
     * Base for all five periodic service remaining calculations:
     * remaining = nextReplacementKm - vehicleCurrentKm
     */
    val vehicleCurrentKm: Double = 0.0,
    val oilCurrentKm: Double = 0.0,
    val oilNextKm: Double = 0.0,
    /** Odometer at last timing-belt replacement / next due odometer. */
    val beltCurrentKm: Double = 0.0,
    val beltNextKm: Double = 0.0,
    val sparkCurrentKm: Double = 0.0,
    val sparkNextKm: Double = 0.0,
    val brakeCurrentKm: Double = 0.0,
    val brakeNextKm: Double = 0.0,
    val filterCurrentKm: Double = 0.0,
    val filterNextKm: Double = 0.0,
    /** When true, rental profile: Daily Salary & Leave rates + related service types. */
    val isRental: Boolean = false,
    val privacyMode: Boolean = false,
    /** Board 26: text size multiplier on top of the system font scale (0.85–1.30, step 0.05). */
    val textScale: Float = 1f,
    /** Board 26: short, spring-free animations. */
    val reduceMotion: Boolean = false,
    /** 6.5.0: the home «روند عملکرد» chart; hidden by default (Settings › App appearance). */
    val showHomeTrend: Boolean = false,
    /** 6.7.0: how «ثبت سرویس» opens a new service (see ServiceEntryModes); «wizard» = the 3-step wizard. */
    val serviceEntryMode: String = "wizard",
    /**
     * 6.8.0: the fuel type pinned by a 5-second hold on its tile (gov/semi/free), "" = none. While set, every
     * new fuel entry (Fuel tab, quick entry, assistant) starts with this type and its rate.
     */
    val defaultFuelType: String = "",
    /** 6.8.0: History opens in the calendar view (pinned by a 5-second hold on the calendar icon). */
    val historyDefaultCalendar: Boolean = false,
    val monthlyIncomeGoal: Double = 0.0,
    // reminder switches — each independently switchable
    val remindDailySummary: Boolean = false,
    val remindWeeklySummary: Boolean = false,
    val remindMonthlySummary: Boolean = false,
    val remindInstallments: Boolean = true,
    val remindOilChange: Boolean = true,
    val remindBodyInsurance: Boolean = true,
    val remindVehicleInsurance: Boolean = true,
    val remindInspection: Boolean = true,
    val remindBackup: Boolean = true,
    // expiry dates driving the 14-day / 3-day reminders, Jalali "YYYY/MM/DD"
    val bodyInsuranceDate: String = "",
    val vehicleInsuranceDate: String = "",
    val inspectionDate: String = "",
    val backupIntervalDays: Int = 14,
    val lastBackupAt: Long = 0L,
    // saved "ثبت خودکار" (auto service) preset — filled in once on ServiceFormScreen,
    // then reused either by the quick-fill button or, if autoServiceEnabled, by
    // AutoServiceWorker every day.
    val autoServicePresetSaved: Boolean = false,
    val autoServiceEnabled: Boolean = false,
    val autoServiceType: String = "",
    val autoServiceCarType: String = "",
    val autoServiceOrigin: String = "",
    val autoServiceDestination: String = "",
    /** Passenger / contact name reused by the quick-fill button and the daily worker. */
    val autoServicePassengers: String = "",
    val autoServiceKm: Double = 0.0,
    val autoServiceHours: Double = 0.0,
    val autoServiceStartTime: String = "",
    val autoServiceEndTime: String = "",
    val autoServiceTollCount: Int = 0,
    // run-state bookkeeping only — deliberately excluded from backup, same as
    // lastBackupAt: it describes this device's worker history, not user configuration.
    val autoServiceLastRunDate: String = "",
    /** Named service presets (JSON list of ServicePreset). Max ~8 kept by UI. */
    val servicePresetsJson: String = "[]",
    // Version of the terms text the user accepted (0 = never). Per-install, like
    // lastBackupAt: deliberately NOT in the backup, so restoring on a new phone asks again.
    val acceptedTermsVersion: Int = 0,
    // Daily automatic backup at 00:00 into Downloads/KhodroYar. The switch is user
    // configuration (kept in backups); the last-run fields are this device's worker
    // history, so — like lastBackupAt — they are deliberately not exported.
    val autoBackupEnabled: Boolean = true,
    val autoBackupLastDate: String = "",
    val autoBackupLastPlace: String = "",
    val neshanApiKey: String = "",
    /** Background traffic alerts when a corridor becomes heavy/moderate. */
    val trafficNotifyEnabled: Boolean = false,
    /** Last known levels JSON: {"shiraz":"SMOOTH",...} for change detection. */
    val trafficLastLevels: String = "",
) {
    companion object {
        const val THEME_SYSTEM = "system"
        const val THEME_LIGHT = "light"
        const val THEME_DARK = "dark"
        const val LANGUAGE_FA = "fa"
        const val LANGUAGE_EN = "en"
        const val THEME_COLOR_DEFAULT = "indigo_paper"
        /** The 5.x default; installs still on it are moved to the 6.0.0 design exactly once. */
        const val THEME_COLOR_LEGACY_DEFAULT = "orbit"
    }

    /** Full display name, trimmed. Empty when profile not set yet. */
    val displayName: String
        get() = listOf(userFirstName, userLastName).filter { it.isNotBlank() }.joinToString(" ").trim()

    val hasProfile: Boolean
        get() = userFirstName.isNotBlank()

    val anyReminderEnabled: Boolean
        get() = remindDailySummary || remindWeeklySummary || remindMonthlySummary ||
            remindInstallments || remindOilChange || remindBodyInsurance ||
            remindVehicleInsurance || remindInspection || remindBackup

    /** User-entered odometer at last replacement for a tracked maintenance type. */
    fun currentKmFor(typeWire: String): Double = when (typeWire) {
        "oil-change" -> oilCurrentKm
        "timing-belt" -> beltCurrentKm
        "spark-plug" -> sparkCurrentKm
        "brake-pad" -> brakeCurrentKm
        "fuel-filter" -> filterCurrentKm
        else -> 0.0
    }

    /** User-entered next-due odometer for a tracked maintenance type. */
    fun nextKmFor(typeWire: String): Double = when (typeWire) {
        "oil-change" -> oilNextKm
        "timing-belt" -> beltNextKm
        "spark-plug" -> sparkNextKm
        "brake-pad" -> brakeNextKm
        "fuel-filter" -> filterNextKm
        else -> 0.0
    }

    fun withTrackedKm(typeWire: String, current: Double, next: Double): AppSettings = when (typeWire) {
        "oil-change" -> copy(oilCurrentKm = current, oilNextKm = next)
        "timing-belt" -> copy(beltCurrentKm = current, beltNextKm = next)
        "spark-plug" -> copy(sparkCurrentKm = current, sparkNextKm = next)
        "brake-pad" -> copy(brakeCurrentKm = current, brakeNextKm = next)
        "fuel-filter" -> copy(filterCurrentKm = current, filterNextKm = next)
        else -> this
    }
}

class SettingsStore private constructor(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("car_manager_settings", Context.MODE_PRIVATE)

    /** 5.9.2: the Neshan key lives only in Keystore-encrypted storage, never in these plaintext prefs. */
    private val neshanSecret = KeystoreSecretSlot(context, NeshanApiKey.FILE)

    init { adoptDesign600Once() }

    private val _state = MutableStateFlow(read())

    /**
     * 6.0.0: the approved "Indigo Paper" design becomes the look of the app. Only installs that still use
     * the old 5.x default palette ("orbit") are moved, once; any other palette the user picked is kept.
     * The user can switch back at any time in Settings, and the flag makes sure we never override that.
     */
    private fun adoptDesign600Once() {
        if (prefs.getBoolean(K_DESIGN_600_ADOPTED, false)) return
        val editor = prefs.edit()
        if (prefs.getString(K_THEME_COLOR, null) == AppSettings.THEME_COLOR_LEGACY_DEFAULT) {
            editor.putString(K_THEME_COLOR, AppSettings.THEME_COLOR_DEFAULT)
        }
        editor.putBoolean(K_DESIGN_600_ADOPTED, true).apply()
    }

    /** Re-reads the persisted preferences, exactly as a process start after an app update does. Tests only. */
    @androidx.annotation.VisibleForTesting
    internal fun reloadFromDisk() { _state.value = read() }
    val state: StateFlow<AppSettings> = _state.asStateFlow()

    val current: AppSettings get() = _state.value

    private fun read(): AppSettings = AppSettings(
        themeMode = prefs.getString(K_THEME, AppSettings.THEME_SYSTEM) ?: AppSettings.THEME_SYSTEM,
        themeColor = prefs.getString(K_THEME_COLOR, AppSettings.THEME_COLOR_DEFAULT) ?: AppSettings.THEME_COLOR_DEFAULT,
        language = prefs.getString(K_LANGUAGE, AppSettings.LANGUAGE_FA) ?: AppSettings.LANGUAGE_FA,
        userFirstName = prefs.getString(K_USER_FIRST, "") ?: "",
        userLastName = prefs.getString(K_USER_LAST, "") ?: "",
        vehicleName = prefs.getString(K_VEHICLE_NAME, "") ?: "",
        vehiclePlate = prefs.getString(K_VEHICLE_PLATE, "") ?: "",
        driverCode = prefs.getString(K_DRIVER_CODE, "") ?: "",
        companyName = prefs.getString(K_COMPANY_NAME, "") ?: "",
        avatarId = prefs.getInt(K_AVATAR_ID, 0),
        vehicleCurrentKm = prefs.getFloat(K_VEHICLE_KM, 0f).toDouble().let { v ->
            // migrate: if vehicle km never set, seed from oil current
            if (v > 0) v else prefs.getFloat(K_OIL_CURRENT, 0f).toDouble()
        },
        oilCurrentKm = prefs.getFloat(K_OIL_CURRENT, 0f).toDouble(),
        oilNextKm = prefs.getFloat(K_OIL_NEXT, 0f).toDouble(),
        beltCurrentKm = prefs.getFloat(K_BELT_CURRENT, 0f).toDouble(),
        beltNextKm = prefs.getFloat(K_BELT_NEXT, 0f).toDouble(),
        sparkCurrentKm = prefs.getFloat(K_SPARK_CURRENT, 0f).toDouble(),
        sparkNextKm = prefs.getFloat(K_SPARK_NEXT, 0f).toDouble(),
        brakeCurrentKm = prefs.getFloat(K_BRAKE_CURRENT, 0f).toDouble(),
        brakeNextKm = prefs.getFloat(K_BRAKE_NEXT, 0f).toDouble(),
        filterCurrentKm = prefs.getFloat(K_FILTER_CURRENT, 0f).toDouble(),
        filterNextKm = prefs.getFloat(K_FILTER_NEXT, 0f).toDouble(),
        isRental = prefs.getBoolean(K_RENTAL, false),
        privacyMode = prefs.getBoolean(K_PRIVACY, false),
        textScale = prefs.getFloat(K_TEXT_SCALE, 1f).let { if (it.isFinite()) it.coerceIn(0.85f, 1.3f) else 1f },
        reduceMotion = prefs.getBoolean(K_REDUCE_MOTION, false),
        showHomeTrend = prefs.getBoolean(K_HOME_TREND, false),
        serviceEntryMode = prefs.getString(K_ENTRY_MODE, "wizard") ?: "wizard",
        defaultFuelType = prefs.getString(K_DEFAULT_FUEL, "") ?: "",
        historyDefaultCalendar = prefs.getBoolean(K_HISTORY_CALENDAR, false),
        monthlyIncomeGoal = prefs.getFloat(K_GOAL, 0f).toDouble(),
        remindDailySummary = prefs.getBoolean(K_R_DAILY, false),
        remindWeeklySummary = prefs.getBoolean(K_R_WEEKLY, false),
        remindMonthlySummary = prefs.getBoolean(K_R_MONTHLY, false),
        remindInstallments = prefs.getBoolean(K_R_INSTALL, true),
        remindOilChange = prefs.getBoolean(K_R_OIL, true),
        remindBodyInsurance = prefs.getBoolean(K_R_BODY, true),
        remindVehicleInsurance = prefs.getBoolean(K_R_VEHICLE, true),
        remindInspection = prefs.getBoolean(K_R_INSPECT, true),
        remindBackup = prefs.getBoolean(K_R_BACKUP, true),
        bodyInsuranceDate = prefs.getString(K_D_BODY, "") ?: "",
        vehicleInsuranceDate = prefs.getString(K_D_VEHICLE, "") ?: "",
        inspectionDate = prefs.getString(K_D_INSPECT, "") ?: "",
        backupIntervalDays = prefs.getInt(K_BACKUP_DAYS, 14),
        lastBackupAt = prefs.getLong(K_BACKUP_AT, 0L),
        autoServicePresetSaved = prefs.getBoolean(K_AUTO_SAVED, false),
        autoServiceEnabled = prefs.getBoolean(K_AUTO_ENABLED, false),
        autoServiceType = prefs.getString(K_AUTO_TYPE, "") ?: "",
        autoServiceCarType = prefs.getString(K_AUTO_CARTYPE, "") ?: "",
        autoServiceOrigin = prefs.getString(K_AUTO_ORIGIN, "") ?: "",
        autoServiceDestination = prefs.getString(K_AUTO_DEST, "") ?: "",
        autoServicePassengers = prefs.getString(K_AUTO_PASSENGERS, "") ?: "",
        autoServiceKm = prefs.getFloat(K_AUTO_KM, 0f).toDouble(),
        autoServiceHours = prefs.getFloat(K_AUTO_HOURS, 0f).toDouble(),
        autoServiceStartTime = prefs.getString(K_AUTO_START, "") ?: "",
        autoServiceEndTime = prefs.getString(K_AUTO_END, "") ?: "",
        autoServiceTollCount = prefs.getInt(K_AUTO_TOLL, 0),
        autoServiceLastRunDate = prefs.getString(K_AUTO_LAST_RUN, "") ?: "",
        servicePresetsJson = prefs.getString(K_PRESETS, "[]") ?: "[]",
        acceptedTermsVersion = prefs.getInt(K_TERMS, 0),
        autoBackupEnabled = prefs.getBoolean(K_AUTO_BACKUP, true),
        autoBackupLastDate = prefs.getString(K_AUTO_BACKUP_DATE, "") ?: "",
        autoBackupLastPlace = prefs.getString(K_AUTO_BACKUP_PLACE, "") ?: "",
        neshanApiKey = CredentialMigration.migrate(prefs.getString(K_NESHAN_API_KEY, null), neshanSecret) {
            prefs.edit().remove(K_NESHAN_API_KEY).commit()
        }.let { stored -> NeshanApiKey.normalize(stored) ?: stored }, // 6.4.1: drop invisible pasted characters
        trafficNotifyEnabled = prefs.getBoolean(K_TRAFFIC_NOTIFY, false),
        trafficLastLevels = prefs.getString(K_TRAFFIC_LAST, "") ?: "",
    )

    private fun write(s: AppSettings) {
        prefs.edit()
            .putString(K_THEME, s.themeMode)
            .putString(K_THEME_COLOR, s.themeColor)
            .putString(K_LANGUAGE, s.language)
            .putString(K_USER_FIRST, s.userFirstName)
            .putString(K_USER_LAST, s.userLastName)
            .putString(K_VEHICLE_NAME, s.vehicleName)
            .putString(K_VEHICLE_PLATE, s.vehiclePlate)
            .putString(K_DRIVER_CODE, s.driverCode)
            .putString(K_COMPANY_NAME, s.companyName)
            .putInt(K_AVATAR_ID, s.avatarId)
            .putFloat(K_VEHICLE_KM, s.vehicleCurrentKm.toFloat())
            .putFloat(K_OIL_CURRENT, s.oilCurrentKm.toFloat())
            .putFloat(K_OIL_NEXT, s.oilNextKm.toFloat())
            .putFloat(K_BELT_CURRENT, s.beltCurrentKm.toFloat())
            .putFloat(K_BELT_NEXT, s.beltNextKm.toFloat())
            .putFloat(K_SPARK_CURRENT, s.sparkCurrentKm.toFloat())
            .putFloat(K_SPARK_NEXT, s.sparkNextKm.toFloat())
            .putFloat(K_BRAKE_CURRENT, s.brakeCurrentKm.toFloat())
            .putFloat(K_BRAKE_NEXT, s.brakeNextKm.toFloat())
            .putFloat(K_FILTER_CURRENT, s.filterCurrentKm.toFloat())
            .putFloat(K_FILTER_NEXT, s.filterNextKm.toFloat())
            .putBoolean(K_RENTAL, s.isRental)
            .putBoolean(K_PRIVACY, s.privacyMode)
            .putFloat(K_TEXT_SCALE, s.textScale)
            .putBoolean(K_REDUCE_MOTION, s.reduceMotion)
            .putBoolean(K_HOME_TREND, s.showHomeTrend)
            .putString(K_ENTRY_MODE, s.serviceEntryMode)
            .putString(K_DEFAULT_FUEL, s.defaultFuelType)
            .putBoolean(K_HISTORY_CALENDAR, s.historyDefaultCalendar)
            .putFloat(K_GOAL, s.monthlyIncomeGoal.toFloat())
            .putBoolean(K_R_DAILY, s.remindDailySummary)
            .putBoolean(K_R_WEEKLY, s.remindWeeklySummary)
            .putBoolean(K_R_MONTHLY, s.remindMonthlySummary)
            .putBoolean(K_R_INSTALL, s.remindInstallments)
            .putBoolean(K_R_OIL, s.remindOilChange)
            .putBoolean(K_R_BODY, s.remindBodyInsurance)
            .putBoolean(K_R_VEHICLE, s.remindVehicleInsurance)
            .putBoolean(K_R_INSPECT, s.remindInspection)
            .putBoolean(K_R_BACKUP, s.remindBackup)
            .putString(K_D_BODY, s.bodyInsuranceDate)
            .putString(K_D_VEHICLE, s.vehicleInsuranceDate)
            .putString(K_D_INSPECT, s.inspectionDate)
            .putInt(K_BACKUP_DAYS, s.backupIntervalDays)
            .putLong(K_BACKUP_AT, s.lastBackupAt)
            .putBoolean(K_AUTO_SAVED, s.autoServicePresetSaved)
            .putBoolean(K_AUTO_ENABLED, s.autoServiceEnabled)
            .putString(K_AUTO_TYPE, s.autoServiceType)
            .putString(K_AUTO_CARTYPE, s.autoServiceCarType)
            .putString(K_AUTO_ORIGIN, s.autoServiceOrigin)
            .putString(K_AUTO_DEST, s.autoServiceDestination)
            .putString(K_AUTO_PASSENGERS, s.autoServicePassengers)
            .putFloat(K_AUTO_KM, s.autoServiceKm.toFloat())
            .putFloat(K_AUTO_HOURS, s.autoServiceHours.toFloat())
            .putString(K_AUTO_START, s.autoServiceStartTime)
            .putString(K_AUTO_END, s.autoServiceEndTime)
            .putInt(K_AUTO_TOLL, s.autoServiceTollCount)
            .putString(K_AUTO_LAST_RUN, s.autoServiceLastRunDate)
            .putString(K_PRESETS, s.servicePresetsJson)
            .putInt(K_TERMS, s.acceptedTermsVersion)
            .putBoolean(K_AUTO_BACKUP, s.autoBackupEnabled)
            .putString(K_AUTO_BACKUP_DATE, s.autoBackupLastDate)
            .putString(K_AUTO_BACKUP_PLACE, s.autoBackupLastPlace)
            .putBoolean(K_TRAFFIC_NOTIFY, s.trafficNotifyEnabled)
            .putString(K_TRAFFIC_LAST, s.trafficLastLevels)
            .apply()
        val next = if (s.neshanApiKey != _state.value.neshanApiKey && !persistNeshanKey(s.neshanApiKey))
            s.copy(neshanApiKey = _state.value.neshanApiKey) else s
        _state.value = next
    }

    /** Encrypted write or secure removal; a failed Keystore write never falls back to plaintext. */
    private fun persistNeshanKey(value: String): Boolean {
        val ok = if (value.isBlank()) neshanSecret.remove() else neshanSecret.put(value.trim())
        // Any leftover legacy plaintext copy is removed once the encrypted state is authoritative.
        if (ok && prefs.contains(K_NESHAN_API_KEY)) prefs.edit().remove(K_NESHAN_API_KEY).commit()
        return ok
    }

    /** For the Traffic screen: normalises, stores encrypted, and reports whether it was really saved. */
    @Synchronized
    fun saveNeshanKey(raw: String): Boolean {
        val normalized = NeshanApiKey.normalize(raw) ?: return false
        if (!persistNeshanKey(normalized)) return false
        _state.value = _state.value.copy(neshanApiKey = normalized)
        return true
    }

    @Synchronized
    fun clearNeshanKey(): Boolean {
        if (!persistNeshanKey("")) return false
        _state.value = _state.value.copy(neshanApiKey = "")
        return true
    }

    @Synchronized
    fun update(transform: (AppSettings) -> AppSettings) = write(transform(_state.value))

    /** A device-local quick-write journal. Never part of the user-exported settings JSON. */
    val pendingQuickMileage: String? get() = prefs.getString("quick_mileage_journal", null)
    private val _quickMileageNotice = MutableStateFlow(prefs.getString("quick_mileage_notice", null))
    val quickMileageNotice: StateFlow<String?> = _quickMileageNotice.asStateFlow()

    @Synchronized
    fun stageQuickMileage(encoded: String, predicate: (AppSettings) -> Boolean) {
        check(pendingQuickMileage.isNullOrBlank()) { "ثبت سریع قبلی هنوز بررسی نشده است." }
        check(predicate(_state.value)) { "کیلومتر هم‌زمان تغییر کرد؛ خلاصه را دوباره بررسی کن." }
        check(prefs.edit().putString("quick_mileage_journal", encoded).commit()) { "ذخیرهٔ امن ثبت سریع ممکن نشد؛ چیزی ثبت نشد." }
    }

    /** Only mileage fields + journal removal are committed together, preserving all other settings. */
    @Synchronized
    fun finishQuickMileage(predicate: (AppSettings) -> Boolean, notice: String? = null, transform: (AppSettings) -> AppSettings): Boolean {
        if (!predicate(_state.value)) return false
        val next = transform(_state.value)
        val editor = prefs.edit().putFloat(K_VEHICLE_KM, next.vehicleCurrentKm.toFloat())
            .putFloat(K_OIL_CURRENT, next.oilCurrentKm.toFloat()).putFloat(K_OIL_NEXT, next.oilNextKm.toFloat())
            .putFloat(K_BELT_CURRENT, next.beltCurrentKm.toFloat()).putFloat(K_BELT_NEXT, next.beltNextKm.toFloat())
            .putFloat(K_SPARK_CURRENT, next.sparkCurrentKm.toFloat()).putFloat(K_SPARK_NEXT, next.sparkNextKm.toFloat())
            .putFloat(K_BRAKE_CURRENT, next.brakeCurrentKm.toFloat()).putFloat(K_BRAKE_NEXT, next.brakeNextKm.toFloat())
            .putFloat(K_FILTER_CURRENT, next.filterCurrentKm.toFloat()).putFloat(K_FILTER_NEXT, next.filterNextKm.toFloat())
            .remove("quick_mileage_journal")
        if (notice != null) editor.putString("quick_mileage_notice", notice)
        check(editor.commit()) { "ثبت را از فهرست بررسی کن؛ ذخیرهٔ کیلومتر کامل نشد." }
        _state.value = next
        if (notice != null) _quickMileageNotice.value = notice
        return true
    }

    @Synchronized
    fun acknowledgeQuickMileageNotice() {
        check(prefs.edit().remove("quick_mileage_notice").commit())
        _quickMileageNotice.value = null
    }

    /** Commit odometer + dedup marker together; safe to replay after Room has committed. */
    @Synchronized
    fun applyScheduledMileageOnce(id: String, km: Double) {
        require(km.isFinite() && km in 0.0..3000.0)
        val key = "agent_mileage_occurrences"
        val applied = (prefs.getString(key, "") ?: "").split(',').filter { it.isNotBlank() }
        if (id in applied) return
        val value = (_state.value.vehicleCurrentKm + km).toFloat()
        check(prefs.edit().putFloat(K_VEHICLE_KM, value)
            .putString(key, (applied.takeLast(2047) + id).joinToString(",")).commit())
        _state.value = _state.value.copy(vehicleCurrentKm = value.toDouble())
    }

    fun markBackupDone() = update { it.copy(lastBackupAt = System.currentTimeMillis()) }

    /**
     * 6.8.0: the versionCode for which the one-time «before this update» backup was handled. Device-only
     * (never exported or restored): it describes this install's history, like [AppSettings.lastBackupAt].
     */
    val preUpgradeBackupVersion: Int get() = prefs.getInt(K_PRE_UPGRADE_BACKUP, 0)

    fun markPreUpgradeBackup(versionCode: Int) { prefs.edit().putInt(K_PRE_UPGRADE_BACKUP, versionCode).apply() }

    /** JSON fragment embedded in the backup file. No PIN, no security material. */
    fun toBackupJson(): String {
        val s = _state.value
        fun b(v: Boolean) = if (v) "true" else "false"
        fun q(v: String): String = buildString(v.length + 2) {
            append('"')
            v.forEach { ch ->
                when (ch) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\b' -> append("\\b")
                    '\u000c' -> append("\\f")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> if (ch.code < 0x20) append("\\u%04x".format(ch.code)) else append(ch)
                }
            }
            append('"')
        }
        return "{" +
            "\"themeMode\":\"" + s.themeMode + "\"," +
            "\"themeColor\":\"" + s.themeColor + "\"," +
            "\"language\":\"" + s.language + "\"," +
            "\"trafficLastLevels\":" + q(s.trafficLastLevels) + "," +
            "\"userFirstName\":" + q(s.userFirstName) + "," +
            "\"userLastName\":" + q(s.userLastName) + "," +
            "\"vehicleName\":" + q(s.vehicleName) + "," +
            "\"vehiclePlate\":" + q(s.vehiclePlate) + "," +
            "\"driverCode\":" + q(s.driverCode) + "," +
            "\"companyName\":" + q(s.companyName) + "," +
            "\"avatarId\":" + s.avatarId + "," +
            "\"vehicleCurrentKm\":" + s.vehicleCurrentKm + "," +
            "\"isRental\":" + b(s.isRental) + "," +
            "\"oilCurrentKm\":" + s.oilCurrentKm + "," +
            "\"oilNextKm\":" + s.oilNextKm + "," +
            "\"beltCurrentKm\":" + s.beltCurrentKm + "," +
            "\"beltNextKm\":" + s.beltNextKm + "," +
            "\"sparkCurrentKm\":" + s.sparkCurrentKm + "," +
            "\"sparkNextKm\":" + s.sparkNextKm + "," +
            "\"brakeCurrentKm\":" + s.brakeCurrentKm + "," +
            "\"brakeNextKm\":" + s.brakeNextKm + "," +
            "\"filterCurrentKm\":" + s.filterCurrentKm + "," +
            "\"filterNextKm\":" + s.filterNextKm + "," +
            "\"privacyMode\":" + b(s.privacyMode) + "," +
            "\"textScale\":" + s.textScale + "," +
            "\"reduceMotion\":" + b(s.reduceMotion) + "," +
            "\"showHomeTrend\":" + b(s.showHomeTrend) + "," +
            "\"serviceEntryMode\":" + q(s.serviceEntryMode) + "," +
            "\"defaultFuelType\":" + q(s.defaultFuelType) + "," +
            "\"historyDefaultCalendar\":" + b(s.historyDefaultCalendar) + "," +
            "\"monthlyIncomeGoal\":" + s.monthlyIncomeGoal + "," +
            "\"remindDailySummary\":" + b(s.remindDailySummary) + "," +
            "\"remindWeeklySummary\":" + b(s.remindWeeklySummary) + "," +
            "\"remindMonthlySummary\":" + b(s.remindMonthlySummary) + "," +
            "\"remindInstallments\":" + b(s.remindInstallments) + "," +
            "\"remindOilChange\":" + b(s.remindOilChange) + "," +
            "\"remindBodyInsurance\":" + b(s.remindBodyInsurance) + "," +
            "\"remindVehicleInsurance\":" + b(s.remindVehicleInsurance) + "," +
            "\"remindInspection\":" + b(s.remindInspection) + "," +
            "\"remindBackup\":" + b(s.remindBackup) + "," +
            "\"bodyInsuranceDate\":\"" + s.bodyInsuranceDate + "\"," +
            "\"vehicleInsuranceDate\":\"" + s.vehicleInsuranceDate + "\"," +
            "\"inspectionDate\":\"" + s.inspectionDate + "\"," +
            "\"backupIntervalDays\":" + s.backupIntervalDays + "," +
            "\"autoServicePresetSaved\":" + b(s.autoServicePresetSaved) + "," +
            "\"autoServiceEnabled\":" + b(s.autoServiceEnabled) + "," +
            "\"autoServiceType\":" + q(s.autoServiceType) + "," +
            "\"autoServiceCarType\":" + q(s.autoServiceCarType) + "," +
            "\"autoServiceOrigin\":" + q(s.autoServiceOrigin) + "," +
            "\"autoServiceDestination\":" + q(s.autoServiceDestination) + "," +
            "\"autoServicePassengers\":" + q(s.autoServicePassengers) + "," +
            "\"autoServiceKm\":" + s.autoServiceKm + "," +
            "\"autoServiceHours\":" + s.autoServiceHours + "," +
            "\"autoServiceStartTime\":" + q(s.autoServiceStartTime) + "," +
            "\"autoServiceEndTime\":" + q(s.autoServiceEndTime) + "," +
            "\"autoServiceTollCount\":" + s.autoServiceTollCount + "," +
            "\"servicePresetsJson\":" + q(s.servicePresetsJson) + "," +
            "\"autoBackupEnabled\":" + b(s.autoBackupEnabled) + "," +
            "\"trafficNotifyEnabled\":" + b(s.trafficNotifyEnabled) +
            "}"
    }

    /** Applies a restored settings block. Missing keys keep their current value. */
    fun applyBackup(
        themeMode: String?, themeColor: String? = null, language: String?,
        userFirstName: String? = null, userLastName: String? = null,
        vehicleName: String? = null, vehiclePlate: String? = null,
        driverCode: String? = null, companyName: String? = null, avatarId: Int? = null,
        oilCurrentKm: Double?, oilNextKm: Double?, privacyMode: Boolean?,
        textScale: Double? = null, reduceMotion: Boolean? = null, showHomeTrend: Boolean? = null,
        serviceEntryMode: String? = null,
        defaultFuelType: String? = null, historyDefaultCalendar: Boolean? = null,
        monthlyIncomeGoal: Double?,
        vehicleCurrentKm: Double? = null, isRental: Boolean? = null,
        beltCurrentKm: Double? = null, beltNextKm: Double? = null,
        sparkCurrentKm: Double? = null, sparkNextKm: Double? = null,
        brakeCurrentKm: Double? = null, brakeNextKm: Double? = null,
        filterCurrentKm: Double? = null, filterNextKm: Double? = null,
        trafficNotifyEnabled: Boolean? = null, trafficLastLevels: String? = null,
        remindDailySummary: Boolean?, remindWeeklySummary: Boolean?, remindMonthlySummary: Boolean?,
        remindInstallments: Boolean?, remindOilChange: Boolean?, remindBodyInsurance: Boolean?,
        remindVehicleInsurance: Boolean?, remindInspection: Boolean?, remindBackup: Boolean?,
        bodyInsuranceDate: String?, vehicleInsuranceDate: String?, inspectionDate: String?,
        backupIntervalDays: Int?,
        autoServicePresetSaved: Boolean? = null, autoServiceEnabled: Boolean? = null,
        autoServiceType: String? = null, autoServiceCarType: String? = null,
        autoServiceOrigin: String? = null, autoServiceDestination: String? = null,
        autoServicePassengers: String? = null,
        autoServiceKm: Double? = null, autoServiceHours: Double? = null,
        autoServiceStartTime: String? = null, autoServiceEndTime: String? = null,
        autoServiceTollCount: Int? = null,
        servicePresetsJson: String? = null,
        autoBackupEnabled: Boolean? = null,
    ) = update { c ->
        c.copy(
            themeMode = themeMode ?: c.themeMode,
            themeColor = themeColor ?: c.themeColor,
            language = language ?: c.language,
            userFirstName = userFirstName ?: c.userFirstName,
            userLastName = userLastName ?: c.userLastName,
            vehicleName = vehicleName ?: c.vehicleName,
            vehiclePlate = vehiclePlate ?: c.vehiclePlate,
            driverCode = driverCode ?: c.driverCode,
            companyName = companyName ?: c.companyName,
            avatarId = avatarId?.coerceIn(0, 10) ?: c.avatarId,
            vehicleCurrentKm = vehicleCurrentKm ?: c.vehicleCurrentKm,
            isRental = isRental ?: c.isRental,
            oilCurrentKm = oilCurrentKm ?: c.oilCurrentKm,
            oilNextKm = oilNextKm ?: c.oilNextKm,
            beltCurrentKm = beltCurrentKm ?: c.beltCurrentKm,
            beltNextKm = beltNextKm ?: c.beltNextKm,
            sparkCurrentKm = sparkCurrentKm ?: c.sparkCurrentKm,
            sparkNextKm = sparkNextKm ?: c.sparkNextKm,
            brakeCurrentKm = brakeCurrentKm ?: c.brakeCurrentKm,
            brakeNextKm = brakeNextKm ?: c.brakeNextKm,
            filterCurrentKm = filterCurrentKm ?: c.filterCurrentKm,
            filterNextKm = filterNextKm ?: c.filterNextKm,
            trafficNotifyEnabled = trafficNotifyEnabled ?: c.trafficNotifyEnabled,
            trafficLastLevels = trafficLastLevels ?: c.trafficLastLevels,
            privacyMode = privacyMode ?: c.privacyMode,
            textScale = textScale?.toFloat()?.takeIf { it.isFinite() }?.coerceIn(0.85f, 1.3f) ?: c.textScale,
            reduceMotion = reduceMotion ?: c.reduceMotion,
            showHomeTrend = showHomeTrend ?: c.showHomeTrend,
            serviceEntryMode = serviceEntryMode?.takeIf { it.length <= 16 } ?: c.serviceEntryMode,
            defaultFuelType = defaultFuelType?.takeIf { it in setOf("", "gov", "semi", "free") } ?: c.defaultFuelType,
            historyDefaultCalendar = historyDefaultCalendar ?: c.historyDefaultCalendar,
            monthlyIncomeGoal = monthlyIncomeGoal ?: c.monthlyIncomeGoal,
            remindDailySummary = remindDailySummary ?: c.remindDailySummary,
            remindWeeklySummary = remindWeeklySummary ?: c.remindWeeklySummary,
            remindMonthlySummary = remindMonthlySummary ?: c.remindMonthlySummary,
            remindInstallments = remindInstallments ?: c.remindInstallments,
            remindOilChange = remindOilChange ?: c.remindOilChange,
            remindBodyInsurance = remindBodyInsurance ?: c.remindBodyInsurance,
            remindVehicleInsurance = remindVehicleInsurance ?: c.remindVehicleInsurance,
            remindInspection = remindInspection ?: c.remindInspection,
            remindBackup = remindBackup ?: c.remindBackup,
            bodyInsuranceDate = bodyInsuranceDate ?: c.bodyInsuranceDate,
            vehicleInsuranceDate = vehicleInsuranceDate ?: c.vehicleInsuranceDate,
            inspectionDate = inspectionDate ?: c.inspectionDate,
            backupIntervalDays = backupIntervalDays ?: c.backupIntervalDays,
            autoServicePresetSaved = autoServicePresetSaved ?: c.autoServicePresetSaved,
            autoServiceEnabled = autoServiceEnabled ?: c.autoServiceEnabled,
            autoServiceType = autoServiceType ?: c.autoServiceType,
            autoServiceCarType = autoServiceCarType ?: c.autoServiceCarType,
            autoServiceOrigin = autoServiceOrigin ?: c.autoServiceOrigin,
            autoServiceDestination = autoServiceDestination ?: c.autoServiceDestination,
            autoServicePassengers = autoServicePassengers ?: c.autoServicePassengers,
            autoServiceKm = autoServiceKm ?: c.autoServiceKm,
            autoServiceHours = autoServiceHours ?: c.autoServiceHours,
            autoServiceStartTime = autoServiceStartTime ?: c.autoServiceStartTime,
            autoServiceEndTime = autoServiceEndTime ?: c.autoServiceEndTime,
            autoServiceTollCount = autoServiceTollCount ?: c.autoServiceTollCount,
            servicePresetsJson = servicePresetsJson ?: c.servicePresetsJson,
            autoBackupEnabled = autoBackupEnabled ?: c.autoBackupEnabled,
        )
    }

    companion object {
        private const val K_THEME = "themeMode"
        private const val K_THEME_COLOR = "themeColor"
        private const val K_DESIGN_600_ADOPTED = "design600Adopted"
        private const val K_LANGUAGE = "language"
        private const val K_USER_FIRST = "userFirstName"
        private const val K_USER_LAST = "userLastName"
        private const val K_VEHICLE_NAME = "vehicleName"
        private const val K_VEHICLE_PLATE = "vehiclePlate"
        private const val K_DRIVER_CODE = "driverCode"
        private const val K_COMPANY_NAME = "companyName"
        private const val K_AVATAR_ID = "avatarId"
        private const val K_VEHICLE_KM = "vehicleCurrentKm"
        private const val K_OIL_CURRENT = "oilCurrentKm"
        private const val K_OIL_NEXT = "oilNextKm"
        private const val K_BELT_CURRENT = "beltCurrentKm"
        private const val K_BELT_NEXT = "beltNextKm"
        private const val K_SPARK_CURRENT = "sparkCurrentKm"
        private const val K_SPARK_NEXT = "sparkNextKm"
        private const val K_BRAKE_CURRENT = "brakeCurrentKm"
        private const val K_BRAKE_NEXT = "brakeNextKm"
        private const val K_FILTER_CURRENT = "filterCurrentKm"
        private const val K_FILTER_NEXT = "filterNextKm"
        private const val K_RENTAL = "isRental"
        private const val K_PRIVACY = "privacyMode"
        private const val K_TEXT_SCALE = "textScale"
        private const val K_REDUCE_MOTION = "reduceMotion"
        private const val K_HOME_TREND = "showHomeTrend"
        private const val K_ENTRY_MODE = "serviceEntryMode"
        private const val K_DEFAULT_FUEL = "defaultFuelType"
        private const val K_HISTORY_CALENDAR = "historyDefaultCalendar"
        private const val K_GOAL = "monthlyIncomeGoal"
        private const val K_R_DAILY = "remindDailySummary"
        private const val K_R_WEEKLY = "remindWeeklySummary"
        private const val K_R_MONTHLY = "remindMonthlySummary"
        private const val K_R_INSTALL = "remindInstallments"
        private const val K_R_OIL = "remindOilChange"
        private const val K_R_BODY = "remindBodyInsurance"
        private const val K_R_VEHICLE = "remindVehicleInsurance"
        private const val K_R_INSPECT = "remindInspection"
        private const val K_R_BACKUP = "remindBackup"
        private const val K_D_BODY = "bodyInsuranceDate"
        private const val K_D_VEHICLE = "vehicleInsuranceDate"
        private const val K_D_INSPECT = "inspectionDate"
        private const val K_BACKUP_DAYS = "backupIntervalDays"
        private const val K_BACKUP_AT = "lastBackupAt"
        private const val K_PRE_UPGRADE_BACKUP = "preUpgradeBackupVersion"
        private const val K_AUTO_SAVED = "autoServicePresetSaved"
        private const val K_AUTO_ENABLED = "autoServiceEnabled"
        private const val K_AUTO_TYPE = "autoServiceType"
        private const val K_AUTO_CARTYPE = "autoServiceCarType"
        private const val K_AUTO_ORIGIN = "autoServiceOrigin"
        private const val K_AUTO_DEST = "autoServiceDestination"
        private const val K_AUTO_PASSENGERS = "autoServicePassengers"
        private const val K_AUTO_KM = "autoServiceKm"
        private const val K_AUTO_HOURS = "autoServiceHours"
        private const val K_AUTO_START = "autoServiceStartTime"
        private const val K_AUTO_END = "autoServiceEndTime"
        private const val K_AUTO_TOLL = "autoServiceTollCount"
        private const val K_AUTO_LAST_RUN = "autoServiceLastRunDate"
        private const val K_PRESETS = "servicePresetsJson"
        private const val K_TERMS = "acceptedTermsVersion"
        private const val K_AUTO_BACKUP = "autoBackupEnabled"
        private const val K_AUTO_BACKUP_DATE = "autoBackupLastDate"
        private const val K_AUTO_BACKUP_PLACE = "autoBackupLastPlace"
        private const val K_NESHAN_API_KEY = "neshanApiKey"
        private const val K_TRAFFIC_NOTIFY = "trafficNotifyEnabled"
        private const val K_TRAFFIC_LAST = "trafficLastLevels"

        @Volatile private var instance: SettingsStore? = null

        fun get(context: Context): SettingsStore = instance ?: synchronized(this) {
            instance ?: SettingsStore(context).also { instance = it }
        }
    }
}
