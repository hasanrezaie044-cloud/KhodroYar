package com.khodroyar.app.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.khodroyar.app.BuildConfig
import com.khodroyar.app.R
import com.khodroyar.app.core.holidays.IranHolidays
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.data.backup.AutoBackup
import com.khodroyar.app.data.backup.AssistantBackup
import com.khodroyar.app.data.backup.BackupFiles
import com.khodroyar.app.data.backup.EncryptedBackups
import com.khodroyar.app.security.BackupCrypto
import com.khodroyar.app.data.legacy.LegacyBackup
import com.khodroyar.app.data.prefs.AppSettings
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.notifications.AutoBackupScheduler
import com.khodroyar.app.notifications.AutoServiceScheduler
import com.khodroyar.app.notifications.Notifications
import com.khodroyar.app.notifications.ReminderScheduler
import com.khodroyar.app.security.PinStore
import com.khodroyar.app.ui.components.*
import com.khodroyar.app.ui.theme.AppDimens
import com.khodroyar.app.ui.theme.AppPalette
import com.khodroyar.app.ui.theme.heroBrush
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Settings — and settings only.
 *
 * The tab this replaces ("بیشتر") was a launcher for the fuel / finance / maintenance /
 * rates screens as well as a settings page. Those tools moved to the right-edge panel,
 * and privacy mode moved back to the dashboard where it is one tap away. What is left
 * here is genuinely configuration: appearance, income goal, backup & restore, the
 * reminder set with a real health check, holidays, personnel and PIN security, plus an
 * About section.
 */
@Composable
fun SettingsScreen(
    repository: AppRepository,
    settings: AppSettings,
    onToggleTheme: () -> Unit,
    /** Board 25: null = the settings index; otherwise the key of the open sub-page. */
    page: String? = null,
    onPage: (String?) -> Unit = {},
    onOpenTool: (com.khodroyar.app.ui.nav.ToolDestination) -> Unit = {},
    /** Opens the assistant with a sheet: "settings" (AI provider and models) or "tasks" (automations). */
    onOpenAssistant: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val toast = LocalToast.current
    var profileFirst by remember(settings.userFirstName) { mutableStateOf(settings.userFirstName) }
    var profileLast by remember(settings.userLastName) { mutableStateOf(settings.userLastName) }
    val pinStore = remember { PinStore(context) }

    var pendingBackupPath by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingBackupOmittedCount by rememberSaveable { mutableStateOf(0) }
    var restoreJson by remember { mutableStateOf<String?>(null) }
    var restorePreview by remember { mutableStateOf<LegacyBackup.Preview?>(null) }
    // 5.9.2 encrypted backups: "save" | "share" | "open"; the password itself never enters saved state.
    var passwordPurpose by remember { mutableStateOf<String?>(null) }
    var passwordError by remember { mutableStateOf<String?>(null) }
    var pickedBytes by remember { mutableStateOf<ByteArray?>(null) }
    var busyText by remember { mutableStateOf<String?>(null) }
    var restoreKind by remember { mutableStateOf<String?>(null) } // "encrypted" | "device" | "legacy"
    var showAutoPicker by remember { mutableStateOf(false) }
    var showLegacyMigration by remember { mutableStateOf(false) }
    var legacyDownloads by remember { mutableStateOf(0) }
    var confirmDeleteLegacy by remember { mutableStateOf(false) }
    var goalText by remember { mutableStateOf(settings.monthlyIncomeGoal.trimNumber().digitsOnly()) }
    var showPinDialog by remember { mutableStateOf(false) }
    var lockEnabled by remember { mutableStateOf(pinStore.lockEnabled) }

    // Bumped whenever something might have changed the notification state, so the health
    // card re-reads it instead of showing a stale answer.
    var healthToken by remember { mutableStateOf(0) }
    val notificationStatus = remember(healthToken) { Notifications.status(context) }
    val scheduled = remember(healthToken, settings.anyReminderEnabled) { ReminderScheduler.isScheduled(context) }

    /* --- real device file storage: pick a folder/name, then actually write the file --- */
    val saveBackup = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(EncryptedBackups.MIME)
    ) { uri ->
        val source = pendingBackupPath?.let { File(it) }
        if (uri == null || source == null) {
            source?.delete()
            pendingBackupPath = null
            pendingBackupOmittedCount = 0
            toast.show(if (uri == null) "ذخیره پشتیبان لغو شد" else "فایل موقت پشتیبان پیدا نشد؛ دوباره تلاش کنید")
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            try {
                val ok = withContext(Dispatchers.IO) { BackupFiles.writeToUri(context, uri, source) }
                if (ok) {
                    repository.markBackupDone()
                    val omitted = pendingBackupOmittedCount
                    toast.show(
                        if (omitted == 0) "فایل پشتیبان رمزدار با موفقیت ذخیره شد"
                        else "فایل پشتیبان رمزدار ذخیره شد؛ $omitted پیوست یا تصویر گفتگو که پیدا نشد یا از سقف حجم بیشتر بود در آن نیست. آن موارد را جداگانه نگه دارید."
                    )
                } else {
                    toast.show("ذخیره در این مکان انجام نشد؛ فضای خالی یا دسترسی پوشه را بررسی و مکان دیگری انتخاب کنید")
                }
            } finally {
                source.delete()
                if (pendingBackupPath == source.absolutePath) {
                    pendingBackupPath = null
                    pendingBackupOmittedCount = 0
                }
            }
        }
    }

    /** Validates the whole backup (attachments, assistant part) off the main thread, then asks. */
    suspend fun showOpened(json: String, kind: String) {
        val preview = withContext(Dispatchers.Default) { repository.previewBackup(json) }
        restoreJson = json
        restoreKind = kind
        restorePreview = preview
    }

    fun createEncrypted(password: CharArray, share: Boolean) {
        scope.launch {
            busyText = "در حال ساخت و رمزنگاری پشتیبان…"
            var file: File? = null
            try {
                val created = EncryptedBackups.createWithPassword(context, repository, password)
                file = created.file
                if (share) {
                    withContext(Dispatchers.IO) { BackupFiles.shareBackupFile(context, created.file, "اشتراک فایل پشتیبان رمزدار") }
                    created.file.delete()
                    toast.show("فایل پشتیبان رمزدار آماده اشتراک شد؛ رمز را جداگانه و امن نگه دارید.")
                } else {
                    pendingBackupPath = created.file.absolutePath
                    pendingBackupOmittedCount = created.omitted
                    saveBackup.launch(created.file.name)
                }
            } catch (e: CancellationException) {
                file?.delete(); pendingBackupPath = null; pendingBackupOmittedCount = 0
                throw e
            } catch (e: Exception) {
                file?.delete(); pendingBackupPath = null; pendingBackupOmittedCount = 0
                toast.show(e.message ?: "ساخت پشتیبان رمزدار انجام نشد؛ فضای خالی دستگاه را بررسی کنید")
            } finally {
                password.fill('\u0000')
                busyText = null
            }
        }
    }

    val pickBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busyText = "در حال خواندن و بررسی فایل…"
            try {
                val picked = EncryptedBackups.read(context, uri)
                when (picked.kind) {
                    BackupCrypto.Kind.ENCRYPTED_PASSWORD -> { pickedBytes = picked.bytes; passwordError = null; passwordPurpose = "open" }
                    BackupCrypto.Kind.ENCRYPTED_DEVICE -> showOpened(EncryptedBackups.openWithDeviceKey(picked.bytes).json, "device")
                    BackupCrypto.Kind.LEGACY_PLAINTEXT -> showOpened(EncryptedBackups.legacyText(picked.bytes), "legacy")
                    BackupCrypto.Kind.UNKNOWN -> toast.show("قالب این فایل شناخته نشد؛ فایل پشتیبان خودرویار (.kyb یا .json قدیمی) را انتخاب کنید.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast.show(e.message ?: "خواندن فایل انجام نشد")
            } finally {
                busyText = null
            }
        }
    }

    val requestNotifications = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        healthToken++
        toast.show(if (granted) "اجازه اعلان داده شد" else "اجازه اعلان داده نشد")
        if (granted) {
            ReminderScheduler.sync(context)
            ReminderScheduler.runNow(context)
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(
            start = AppDimens.screenPadding,
            end = AppDimens.screenPadding,
            top = AppDimens.gutter,
            bottom = 32.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(AppDimens.gutter),
    ) {
        /* ------------------------------------------------- board 25: the index */
        if (page == null) settingsIndex(repository, settings, lockEnabled, notificationStatus.healthy, onPage, onOpenAssistant)
        if (page == "vehicle") item { VehicleSettingsCard(repository, settings) }

        /* ------------------------------------------------------------- profile */
        if (page == "profile") {
            item {
                SurfaceCard {
                    Text(
                        if (settings.language == AppSettings.LANGUAGE_EN) "Your name" else "نام شما",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(Modifier.height(10.dp))
                    TextFieldR(
                        if (settings.language == AppSettings.LANGUAGE_EN) "First name" else "نام",
                        profileFirst,
                        { profileFirst = it },
                    )
                    Spacer(Modifier.height(8.dp))
                    TextFieldR(
                        if (settings.language == AppSettings.LANGUAGE_EN) "Last name" else "نام خانوادگی",
                        profileLast,
                        { profileLast = it },
                    )
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = {
                            val f = profileFirst.trim()
                            val l = profileLast.trim()
                            if (f.isEmpty()) {
                                toast.show(if (settings.language == AppSettings.LANGUAGE_EN) "Enter first name" else "نام را وارد کنید")
                                return@Button
                            }
                            if (l.isEmpty()) {
                                toast.show(if (settings.language == AppSettings.LANGUAGE_EN) "Enter last name" else "نام خانوادگی را وارد کنید")
                                return@Button
                            }
                            repository.updateSettings { it.copy(userFirstName = f, userLastName = l) }
                            toast.show(if (settings.language == AppSettings.LANGUAGE_EN) "Profile saved" else "پروفایل ذخیره شد")
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.buttonHeight),
                        shape = FieldShape,
                    ) { Text(if (settings.language == AppSettings.LANGUAGE_EN) "Save" else "ذخیره") }
                    if (settings.displayName.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            if (settings.language == AppSettings.LANGUAGE_EN)
                                "Current: ${settings.displayName}"
                            else
                                "فعلی: ${settings.displayName}",
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }

        /* ------------------------------------------------------------- rental */
        if (page == "rental") {
            item {
                SurfaceCard {
                    SwitchRow(
                        "اجاره",
                        "",
                        settings.isRental,
                    ) { v -> repository.updateSettings { it.copy(isRental = v) } }
                }
            }
        }

        /* ------------------------------------------------------------- language */
        if (page == "language") {
            item {
                SurfaceCard {
                    Text(
                        if (settings.language == AppSettings.LANGUAGE_EN) "Choose app language" else "زبان برنامه را انتخاب کنید",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(Modifier.height(10.dp))
                    SegmentedSelector(
                        options = listOf(AppSettings.LANGUAGE_FA, AppSettings.LANGUAGE_EN),
                        selected = settings.language,
                        label = { if (it == AppSettings.LANGUAGE_EN) "English" else "فارسی" },
                        onSelect = { language -> repository.updateSettings { it.copy(language = language) } },
                    )
                }
            }
        }

        /* ---------------------------------------------------------- appearance */
        if (page == "appearance") {
        item {
            SurfaceCard {
                Text("حالت نمایش", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(10.dp))
                SegmentedSelector(
                    options = listOf(AppSettings.THEME_SYSTEM, AppSettings.THEME_LIGHT, AppSettings.THEME_DARK),
                    selected = settings.themeMode,
                    label = {
                        when (it) {
                            AppSettings.THEME_LIGHT -> "روشن"
                            AppSettings.THEME_DARK -> "تاریک"
                            else -> "سیستم"
                        }
                    },
                    onSelect = { mode -> repository.updateSettings { it.copy(themeMode = mode) } },
                )
            }
        }
        /* -------------------------------------------------- theme colour picker */
        item {
            SurfaceCard {
                Text("رنگ پوسته", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(12.dp))
                ThemeColorPicker(
                    selected = settings.themeColor,
                    onSelect = { wire -> repository.updateSettings { it.copy(themeColor = wire) } },
                )
            }
        }
        item {
            SwitchRow(tr("حریم خصوصی", "Privacy"), "", settings.privacyMode) { value ->
                repository.updateSettings { it.copy(privacyMode = value) }
            }
        }

        /* --------------------------------------------------------------- goal */
                }

        if (page == "income_goal") {
        item {
            SurfaceCard {
                MoneyField("هدف ماهانه", goalText, { goalText = it }, imeAction = ImeAction.Done)
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        repository.updateSettings { it.copy(monthlyIncomeGoal = goalText.asDouble()) }
                        toast.show("هدف درآمد ماهانه ذخیره شد")
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.buttonHeight),
                    shape = FieldShape,
                ) { Text("ذخیره هدف") }
            }
        }

        /* ------------------------------------------------------ notifications */
                }

        if (page == "reminders") {
        item { BackgroundExecutionCard() }
        item {
            NotificationHealthCard(
                status = notificationStatus,
                scheduled = scheduled,
                anyReminderEnabled = settings.anyReminderEnabled,
                onGrant = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        Notifications.openSystemSettings(context)
                    }
                },
                onOpenSystemSettings = { Notifications.openSystemSettings(context) },
                onRecheck = {
                    ReminderScheduler.sync(context)
                    healthToken++
                    toast.show("وضعیت اعلان‌ها بازبینی شد")
                },
                onSendTest = {
                    val sent = Notifications.sendTest(context)
                    healthToken++
                    toast.show(if (sent) "اعلان آزمایشی ارسال شد" else "اجازه ارسال اعلان وجود ندارد")
                },
            )
        }
        item {
            SwitchRow("خلاصه روزانه", "پایان هر روز", settings.remindDailySummary) { v ->
                repository.updateSettings { it.copy(remindDailySummary = v) }
                ReminderScheduler.sync(context)
                if (v) ReminderScheduler.runNow(context)
                healthToken++
            }
        }
        item {
            SwitchRow("خلاصه هفتگی", "جمعه‌ها", settings.remindWeeklySummary) { v ->
                repository.updateSettings { it.copy(remindWeeklySummary = v) }
                ReminderScheduler.sync(context)
                healthToken++
            }
        }
        item {
            SwitchRow("خلاصه ماهانه", "اول هر ماه", settings.remindMonthlySummary) { v ->
                repository.updateSettings { it.copy(remindMonthlySummary = v) }
                ReminderScheduler.sync(context)
                healthToken++
            }
        }
        item {
            SwitchRow("یادآور اقساط", "۳ روز قبل و پس از سررسید", settings.remindInstallments) { v ->
                repository.updateSettings { it.copy(remindInstallments = v) }
                ReminderScheduler.sync(context)
                if (v) ReminderScheduler.runNow(context)
                healthToken++
            }
        }
        item {
            SwitchRow("یادآور تعویض روغن", "بر مبنای کیلومتر", settings.remindOilChange) { v ->
                repository.updateSettings { it.copy(remindOilChange = v) }
                ReminderScheduler.sync(context)
                if (v) ReminderScheduler.runNow(context)
                healthToken++
            }
        }
        }
        if (page == "expiry") {
        item {
            SurfaceCard {
                Text(tr("تاریخ‌های انقضا", "Expiry Dates"), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(AppDimens.gutter))
                JalaliDateField("انقضای بیمه بدنه", settings.bodyInsuranceDate.ifBlank { Jalali.todayString() }, { d ->
                    repository.updateSettings { it.copy(bodyInsuranceDate = d) }
                })
                Spacer(Modifier.height(8.dp))
                SwitchRow("یادآور بیمه بدنه", "", settings.remindBodyInsurance) { v ->
                    repository.updateSettings { it.copy(remindBodyInsurance = v) }
                    ReminderScheduler.sync(context)
                    healthToken++
                }
                Spacer(Modifier.height(AppDimens.gutter))
                JalaliDateField("انقضای بیمه شخص ثالث", settings.vehicleInsuranceDate.ifBlank { Jalali.todayString() }, { d ->
                    repository.updateSettings { it.copy(vehicleInsuranceDate = d) }
                })
                Spacer(Modifier.height(8.dp))
                SwitchRow("یادآور بیمه شخص ثالث", "", settings.remindVehicleInsurance) { v ->
                    repository.updateSettings { it.copy(remindVehicleInsurance = v) }
                    ReminderScheduler.sync(context)
                    healthToken++
                }
                Spacer(Modifier.height(AppDimens.gutter))
                JalaliDateField("انقضای معاینه فنی", settings.inspectionDate.ifBlank { Jalali.todayString() }, { d ->
                    repository.updateSettings { it.copy(inspectionDate = d) }
                })
                Spacer(Modifier.height(8.dp))
                SwitchRow("یادآور معاینه فنی", "", settings.remindInspection) { v ->
                    repository.updateSettings { it.copy(remindInspection = v) }
                    ReminderScheduler.sync(context)
                    healthToken++
                }
            }
        }
        item {
            ActionRow(tr("بیمه‌نامه‌ها و مدارک خودرو", "Insurance and documents"), tr("ثبت بیمه‌نامه، مبلغ و پیوست", "Policies, amounts and attachments"),
                Icons.Outlined.Shield) { onOpenTool(com.khodroyar.app.ui.nav.ToolDestination.INSURANCE) }
        }
        }
        if (page == "reminders") {
        item {
            SwitchRow(
                "یادآور پشتیبان‌گیری دوره‌ای",
                "هر ${settings.backupIntervalDays} روز",
                settings.remindBackup,
            ) { v ->
                repository.updateSettings { it.copy(remindBackup = v) }
                ReminderScheduler.sync(context)
                healthToken++
            }
        }

        /* ------------------------------------------- internet connections & privacy */
                }

        if (page == "network") {
        networkPrivacyItems(settings)

        /* ------------------------------------------------------------- backup */
                }

        if (page == "backup") {
        item {
            SwitchRow(
                "پشتیبان‌گیری خودکار روزانه",
                "رمزنگاری‌شده با کلید امن همین گوشی، در فضای خصوصی برنامه (۱۴ روز آخر). با حذف برنامه پاک می‌شود و به گوشی دیگر منتقل نمی‌شود؛ برای انتقال، پشتیبان رمزدار بسازید.",
                settings.autoBackupEnabled,
            ) { v ->
                repository.updateSettings { it.copy(autoBackupEnabled = v) }
                if (v) {
                    AutoBackupScheduler.sync(context)
                    AutoBackupScheduler.runNow(context)
                    toast.show("پشتیبان‌گیری خودکار فعال شد؛ اولین نسخه همین الان ساخته می‌شود")
                } else {
                    AutoBackupScheduler.cancel(context)
                }
            }
        }
        if (settings.autoBackupEnabled) {
            item {
                Text(
                    if (settings.autoBackupLastDate.isNotBlank())
                        "آخرین پشتیبان خودکار: ${settings.autoBackupLastDate} · ${settings.autoBackupLastPlace}"
                    else "هنوز پشتیبان خودکاری ساخته نشده است.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            item {
                ActionRow(
                    "پشتیبان خودکار همین حالا",
                    "",
                    Icons.Outlined.Backup,
                ) {
                    scope.launch {
                        busyText = "در حال ساخت پشتیبان خودکار رمزنگاری‌شده…"
                        val ok = try { AutoBackup.run(context, force = true) } finally { busyText = null }
                        toast.show(if (ok) "پشتیبان خودکار رمزنگاری‌شده ساخته شد" else "ساخت پشتیبان انجام نشد")
                    }
                }
            }
        }
        item {
            ActionRow("بازگردانی از پشتیبان خودکار", "نسخه‌های رمزنگاری‌شدهٔ روزانهٔ همین گوشی", Icons.Outlined.History) {
                showAutoPicker = true
            }
        }
        item {
            ActionRow(
                "ذخیرهٔ پشتیبان رمزدار روی دستگاه",
                "AES-256-GCM با رمز شما؛ انتخاب مسیر و ساخت فایل .kyb",
                Icons.Outlined.SaveAlt,
            ) { passwordError = null; passwordPurpose = "save" }
        }
        item {
            ActionRow("اشتراک‌گذاری پشتیبان رمزدار", "ارسال فایل رمزنگاری‌شده با پیام‌رسان یا ایمیل", Icons.Outlined.Share) {
                passwordError = null; passwordPurpose = "share"
            }
        }
        item {
            ActionRow("بازگردانی از فایل", "پشتیبان رمزدار یا فایل قدیمی؛ پیش‌نمایش و تأیید قبل از جایگزینی", Icons.Outlined.Restore) {
                pickBackup.launch(arrayOf(EncryptedBackups.MIME, BackupFiles.MIME_JSON, "text/plain", "*/*"))
            }
        }
        item {
            LaunchedEffect(healthToken) { legacyDownloads = withContext(Dispatchers.IO) { AutoBackup.legacyDownloadCount(context) } }
            if (legacyDownloads > 0) SurfaceCard(Modifier.testTag("legacy-plaintext-downloads")) {
                Text("پشتیبان‌های قدیمی رمزنگاری‌نشده", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
                Text("$legacyDownloads فایل پشتیبان خودکار نسخه‌های قبلی به‌صورت رمزنگاری‌نشده در پوشهٔ Download/${AutoBackup.FOLDER} است و برنامه‌های دیگر با دسترسی فایل می‌توانند آن‌ها را بخوانند. اگر به آن‌ها نیاز ندارید حذفشان کنید (پشتیبان‌های جدید رمزنگاری‌شده‌اند).",
                    style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { confirmDeleteLegacy = true }, modifier = Modifier.testTag("legacy-plaintext-delete")) {
                    Text("حذف فایل‌های رمزنگاری‌نشدهٔ قدیمی", color = MaterialTheme.colorScheme.error)
                }
            }
        }
        item {
            Text(
                if (settings.lastBackupAt > 0)
                    "آخرین پشتیبان‌گیری: ${daysAgoLabel(settings.lastBackupAt)}"
                else "تا کنون پشتیبانی ذخیره نشده است",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        /* ----------------------------------------------------------- holidays */
                }

        if (page == "holidays") {
        item { ManualHolidaysCard(repository) }

        /* ---------------------------------------------------------- personnel */
                }

        if (page == "personnel") {
        item { PersonnelCard(repository) }

        /* ------------------------------------------------------------ security */
                }

        if (page == "security") {
        item {
            SwitchRow(
                "قفل ورود با PIN",
                if (pinStore.isPinSet) "PIN تنظیم شده است" else "PIN تنظیم نشده است",
                lockEnabled,
            ) { value ->
                if (value && !pinStore.isPinSet) {
                    showPinDialog = true
                } else {
                    pinStore.lockEnabled = value
                    lockEnabled = value
                    toast.show(if (value) "قفل ورود فعال شد" else "قفل ورود غیرفعال شد")
                }
            }
        }
        item {
            ActionRow("تغییر PIN", "PBKDF2 با نمک اختصاصی دستگاه", Icons.Outlined.Password) { showPinDialog = true }
        }

        /* --------------------------------------------------------------- about */
                }

        if (page == "about") {
        item { AboutCard() }
        item { com.khodroyar.app.update.BazaarUpdateSettings() }
        item { TermsLinkCard() }
        item { FontLicenseLink() }
        item { BazaarLicenseLink() }
    }

        }
    /* ------------------------------------------------------- restore preview */
    val preview = restorePreview
    if (preview != null) {
        AlertDialog(
            onDismissRequest = { restorePreview = null; restoreJson = null; restoreKind = null },
            title = { Text(if (preview.valid) "تأیید بازگردانی" else "فایل نامعتبر") },
            shape = MaterialTheme.shapes.extraLarge,
            text = {
                if (!preview.valid) {
                    Text(preview.error ?: "ساختار فایل پشتیبان قابل خواندن نیست.")
                } else {
                    Column {
                        when (restoreKind) {
                            "encrypted" -> InfoRow("نوع فایل", "رمزدار · AES-256-GCM ✓", valueColor = MaterialTheme.colorScheme.primary)
                            "device" -> InfoRow("نوع فایل", "پشتیبان خودکار رمزنگاری‌شده ✓", valueColor = MaterialTheme.colorScheme.primary)
                            else -> {
                                InfoRow("نوع فایل", "رمزنگاری‌نشده (قدیمی)", valueColor = MaterialTheme.colorScheme.error)
                                Text("این فایل با نسخهٔ قدیمی و بدون رمزنگاری ساخته شده است. بازگردانی کامل انجام می‌شود؛ پس از آن ساخت پشتیبان رمزدار پیشنهاد می‌شود.",
                                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.testTag("restore-legacy-warning"))
                                Spacer(Modifier.height(6.dp))
                            }
                        }
                        InfoRow("نسخه فایل", preview.version ?: "نامشخص")
                        InfoRow("تاریخ پشتیبان", preview.exportDate ?: "نامشخص")
                        InfoRow("سرویس‌ها", preview.counts.services.toString())
                        InfoRow("سوخت", preview.counts.fuels.toString())
                        InfoRow("تعمیرات", preview.counts.maintenances.toString())
                        InfoRow("وام‌ها", preview.counts.loans.toString())
                        InfoRow("خریدهای شخصی", preview.counts.personalExpenses.toString())
                        InfoRow("درآمد شخصی", preview.counts.personalIncomes.toString())
                        InfoRow("پرسنل", preview.counts.personnel.toString())
                        InfoRow("تعطیلات دستی", preview.counts.holidays.toString())
                        InfoRow("بیمه‌نامه‌ها", preview.counts.insurance.toString())
                        InfoRow("سال‌های نرخ", preview.counts.rateYears.toString())
                        InfoRow("اقساط وام", preview.counts.loanInstallments.toString())
                        InfoRow("پیوست‌های رکورد", preview.counts.recordAttachments.toString())
                        InfoRow("گفتگوهای دستیار", preview.counts.conversations.toString())
                        InfoRow("تصاویر گفتگو", preview.counts.chatImages.toString())
                        InfoRow("حافظهٔ دستیار", preview.counts.memoryFacts.toString())
                        InfoRow("کارهای دستیار", preview.counts.agentTasks.toString())
                        InfoRow("قوانین خودکار", preview.counts.automations.toString())
                        preview.versionWarning?.let {
                            Spacer(Modifier.height(8.dp))
                            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "داده‌های فعلی با محتوای این فایل جایگزین می‌شوند. این عملیات بازگشت‌پذیر نیست. کلیدهای API در پشتیبان نیستند و قوانین خودکار متوقف بازگردانده می‌شوند.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = preview.valid,
                    onClick = {
                        val json = restoreJson
                        val kind = restoreKind
                        restorePreview = null
                        if (json != null) {
                            scope.launch {
                                busyText = "در حال بازگردانی… برنامه را نبندید."
                                val result = try { repository.restoreBackup(json) } finally { busyText = null }
                                // Restored settings can change which reminders are on,
                                // so the schedule is rebuilt rather than left stale.
                                ReminderScheduler.reschedule(context)
                                AutoServiceScheduler.sync(context)
                                AutoBackupScheduler.sync(context)
                                healthToken++
                                val restored = result.getOrNull()
                                toast.show(
                                    when {
                                        restored == null -> "بازگردانی انجام نشد؛ داده‌های فعلی دست‌نخورده است" +
                                            (result.exceptionOrNull()?.message?.let { " ($it)" } ?: "")
                                        restored.skipped.isNotEmpty() -> "سوابق بازگردانی شد، اما این بخش‌ها بازگردانی نشدند: " +
                                            restored.skipped.joinToString("، ") + ". " + AssistantBackup.keyStatusMessage(context)
                                        else -> "بازگردانی با موفقیت انجام شد. " + AssistantBackup.keyStatusMessage(context)
                                    }
                                )
                                restoreJson = null
                                restoreKind = null
                                if (restored != null && kind == "legacy") showLegacyMigration = true
                            }
                        }
                    },
                ) { Text(tr("بازگردانی", "Restore")) }
            },
            dismissButton = {
                TextButton(onClick = { restorePreview = null; restoreJson = null; restoreKind = null }) { Text(tr("انصراف", "Cancel")) }
            },
        )
    }

    val purpose = passwordPurpose
    if (purpose != null && busyText == null) {
        BackupPasswordDialog(
            creating = purpose != "open",
            error = passwordError,
            onDismiss = { passwordPurpose = null; passwordError = null; pickedBytes = null },
            onConfirm = { chars ->
                when (purpose) {
                    "save", "share" -> { passwordPurpose = null; createEncrypted(chars, share = purpose == "share") }
                    else -> {
                        val bytes = pickedBytes
                        if (bytes == null) { chars.fill('\u0000'); passwordPurpose = null } else scope.launch {
                            busyText = "در حال بررسی رمز و رمزگشایی…"
                            try {
                                val opened = EncryptedBackups.openWithPassword(bytes, chars)
                                passwordPurpose = null; pickedBytes = null; passwordError = null
                                showOpened(opened.json, "encrypted")
                            } catch (e: BackupCrypto.OpenError.WrongPassword) {
                                passwordError = e.message
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                passwordPurpose = null; pickedBytes = null
                                toast.show(e.message ?: "بازکردن پشتیبان انجام نشد؛ هیچ داده‌ای تغییر نکرد.")
                            } finally {
                                chars.fill('\u0000')
                                busyText = null
                            }
                        }
                    }
                }
            },
        )
    }
    if (showAutoPicker) {
        val entries = remember { AutoBackup.list(context) }
        AutoBackupPickerDialog(entries, onDismiss = { showAutoPicker = false }, onPick = { entry ->
            showAutoPicker = false
            scope.launch {
                busyText = "در حال رمزگشایی پشتیبان خودکار…"
                try {
                    val bytes = withContext(Dispatchers.IO) { entry.file.inputStream().use { BackupCrypto.readBounded(it) } }
                    showOpened(EncryptedBackups.openWithDeviceKey(bytes).json, "device")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    toast.show(e.message ?: "بازکردن پشتیبان خودکار انجام نشد")
                } finally {
                    busyText = null
                }
            }
        })
    }
    if (showLegacyMigration) {
        LegacyMigrationDialog(
            onCreateEncrypted = { showLegacyMigration = false; passwordError = null; passwordPurpose = "save" },
            onDismiss = { showLegacyMigration = false },
        )
    }
    if (confirmDeleteLegacy) {
        AlertDialog(
            onDismissRequest = { confirmDeleteLegacy = false },
            title = { Text("حذف پشتیبان‌های رمزنگاری‌نشده؟") },
            text = { Text("فقط فایل‌های khodroyar-auto-*.json که خودِ برنامه در Download/${AutoBackup.FOLDER} ساخته بود حذف می‌شوند. اطلاعات برنامه و پشتیبان‌های رمزنگاری‌شده دست نمی‌خورند. این کار بازگشت‌پذیر نیست.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDeleteLegacy = false
                    scope.launch {
                        val removed = withContext(Dispatchers.IO) { AutoBackup.deleteLegacyDownloads(context) }
                        healthToken++
                        toast.show("$removed فایل رمزنگاری‌نشدهٔ قدیمی حذف شد")
                    }
                }, modifier = Modifier.testTag("legacy-plaintext-delete-confirm")) { Text("حذف", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDeleteLegacy = false }) { Text("انصراف") } },
        )
    }
    busyText?.let { BackupBusyDialog(it) }

    if (showPinDialog) {
        PinDialog(
            onDismiss = { showPinDialog = false },
            onConfirm = { pin ->
                pinStore.setPin(pin)
                pinStore.lockEnabled = true
                lockEnabled = true
                showPinDialog = false
                toast.show("PIN ذخیره شد")
            },
        )
    }
}

/* --------------------------------------------------------- notification health */

/**
 * The health card. This is the "clear setting/status" the notification system was
 * missing: it names exactly which of the three gates is closed — the runtime
 * permission, the app-level system switch, or the reminder channel — and offers the
 * one action that fixes it.
 */
@Composable
private fun NotificationHealthCard(
    status: Notifications.Status,
    scheduled: Boolean,
    anyReminderEnabled: Boolean,
    onGrant: () -> Unit,
    onOpenSystemSettings: () -> Unit,
    onRecheck: () -> Unit,
    onSendTest: () -> Unit,
) {
    val healthy = status.healthy && (scheduled || !anyReminderEnabled)
    SurfaceCard(
        color = if (healthy) MaterialTheme.colorScheme.surfaceContainerLowest
        else MaterialTheme.colorScheme.errorContainer,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (healthy) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
                null,
                tint = if (healthy) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(
                    if (healthy) "اعلان‌ها فعال است" else "اعلان‌ها ارسال نمی‌شود",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    if (healthy) ReminderScheduler.runTimeLabel() else "",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        HealthLine("اجازه ارسال اعلان (اندروید ۱۳ به بالا)", status.permissionGranted)
        HealthLine("اعلان‌های برنامه در تنظیمات اندروید", status.systemEnabled)
        HealthLine("کانال «یادآورها»", status.reminderChannelEnabled)
        HealthLine("کانال «خلاصه عملکرد»", status.summaryChannelEnabled)
        HealthLine(
            if (anyReminderEnabled) "زمان‌بندی روزانه ثبت شده" else "هیچ یادآوری روشن نیست",
            if (anyReminderEnabled) scheduled else true,
        )
        Spacer(Modifier.height(AppDimens.gutter))
        if (!status.permissionGranted) {
            Button(
                onClick = onGrant,
                modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.buttonHeight),
                shape = FieldShape,
            ) {
                Icon(Icons.Outlined.NotificationsActive, null)
                Spacer(Modifier.width(8.dp))
                Text(tr("اجازه ارسال اعلان را بده", "Allow notifications"))
            }
            Spacer(Modifier.height(8.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = onSendTest,
                modifier = Modifier.weight(1f).heightIn(min = AppDimens.buttonHeight),
                shape = FieldShape,
            ) { Text(tr("اعلان آزمایشی", "Test notification")) }
            OutlinedButton(
                onClick = onRecheck,
                modifier = Modifier.weight(1f).heightIn(min = AppDimens.buttonHeight),
                shape = FieldShape,
            ) { Text(tr("بررسی مجدد", "Check again")) }
        }
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onOpenSystemSettings, modifier = Modifier.fillMaxWidth()) {
            Text(tr("باز کردن تنظیمات اعلان اندروید", "Open Android notification settings"))
        }
    }
}

@Composable
private fun HealthLine(label: String, ok: Boolean) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(
            if (ok) Icons.Outlined.Check else Icons.Outlined.Close,
            null,
            tint = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            label,
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            if (ok) "درست" else "مشکل",
            color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

/* ---------------------------------------------------------------------- about */

@Composable
private fun AboutCard() {
    GradientCard(brush = heroBrush(), contentPadding = 20.dp) {
        Column(
            Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(shape = MaterialTheme.shapes.medium, color = Color.White.copy(alpha = 0.18f)) {
                Icon(
                    Icons.Outlined.DirectionsCar, null,
                    tint = Color.White,
                    modifier = Modifier.padding(12.dp).size(26.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
            Text(tr("مدیریت خودرو", "KhodroYar"), color = Color.White, style = MaterialTheme.typography.titleLarge)
            Text(
                "${BuildConfig.VERSION_NAME} · Orbit",
                color = Color.White.copy(alpha = 0.82f),
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(16.dp))
            HorizontalDivider(color = Color.White.copy(alpha = 0.28f))
            Spacer(Modifier.height(16.dp))
            Text(
                "طراحی و توسعه توسط حسن رضائی خولنجانی",
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Referenced from the APK so resource shrinking also retains the full OFL copyright notice. */
@Composable
private fun FontLicenseLink() {
    var show by remember { mutableStateOf(false) }
    val context = LocalContext.current
    OutlinedButton(onClick = { show = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = FieldShape) {
        Text(tr("مجوز فونت وزیرمتن", "Vazirmatn font licence"))
    }
    if (show) {
        val licence = remember(context) { context.resources.openRawResource(R.raw.vazirmatn_license).bufferedReader().use { it.readText() } }
        AlertDialog(onDismissRequest = { show = false }, title = { Text("Vazirmatn · OFL 1.1") },
            text = { Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                // OFL 1.1 §2/§5: the bundled «KhodroYar Digits» is a Modified Version and says so.
                Text(tr("«KhodroYar Digits» نسخهٔ تغییریافتهٔ وزیرمتن است: فقط شکل ارقام لاتین به ارقام فارسی نگاشت شده و با همین مجوز OFL 1.1 منتشر می‌شود.",
                    "«KhodroYar Digits» is a Modified Version of Vazirmatn: only the Latin digit glyphs are mapped to Persian digits; it is released under the same OFL 1.1."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(bottom = 10.dp))
                Text(licence, style = MaterialTheme.typography.bodySmall.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Ltr))
            } }, confirmButton = { TextButton(onClick = { show = false }) { Text(tr("بستن", "Close")) } })
    }
}

/** Licence for the small, source-pinned official Bazaar IPC contract. */
@Composable
private fun BazaarLicenseLink() {
    var show by remember { mutableStateOf(false) }
    val context = LocalContext.current
    TextButton(onClick = { show = true }, modifier = Modifier.fillMaxWidth()) {
        Text(tr("مجوز رابط به‌روزرسانی بازار", "Bazaar update interface licence"))
    }
    if (show) {
        val licence = remember(context) { context.resources.openRawResource(R.raw.bazaar_updater_license).bufferedReader().use { it.readText() } }
        AlertDialog(onDismissRequest = { show = false }, title = { Text("BazaarUpdater · Apache-2.0") },
            text = { Text(licence, modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                style = MaterialTheme.typography.bodySmall.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Ltr)) },
            confirmButton = { TextButton(onClick = { show = false }) { Text(tr("بستن", "Close")) } })
    }
}

/* ------------------------------------------------------------------- pin */

@Composable
private fun PinDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("تنظیم PIN", "Set PIN")) },
        shape = MaterialTheme.shapes.extraLarge,
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    first, { if (it.length <= 5) first = it.toLatinDigits() },
                    label = { Text(tr("PIN جدید", "New PIN")) },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    singleLine = true, shape = FieldShape,
                )
                OutlinedTextField(
                    second, { if (it.length <= 5) second = it.toLatinDigits() },
                    label = { Text(tr("تکرار PIN", "Repeat PIN")) },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    singleLine = true, shape = FieldShape,
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when {
                    first.length != 5 -> error = "PIN باید ۵ رقم باشد"
                    first != second -> error = "دو مقدار یکسان نیستند"
                    else -> onConfirm(first)
                }
            }) { Text(tr("ذخیره", "Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("انصراف", "Cancel")) } },
    )
}

/* ------------------------------------------------------------------ holidays */

@Composable
private fun ManualHolidaysCard(repository: AppRepository) {
    val scope = rememberCoroutineScope()
    val toast = LocalToast.current
    val manual by repository.manualHolidays.collectAsState(initial = emptyList())
    var date by remember { mutableStateOf(Jalali.todayString()) }
    var title by remember { mutableStateOf("") }
    val currentYear = remember { Jalali.currentYear() }
    val officialCount = remember(currentYear) { IranHolidays.forYear(currentYear).size }

    SurfaceCard {
        Text(tr("تعطیلات رسمی $currentYear: $officialCount", "Official holidays $currentYear: $officialCount"), style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(AppDimens.gutter))
        JalaliDateField("تاریخ تعطیل دستی", date, { date = it })
        Spacer(Modifier.height(8.dp))
        TextFieldR("عنوان (اختیاری)", title, { title = it }, imeAction = ImeAction.Done)
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = {
                scope.launch {
                    repository.addHoliday(date, title.trim())
                    title = ""
                    toast.show("تعطیل دستی افزوده شد")
                }
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.buttonHeight),
            shape = FieldShape,
        ) { Text(tr("افزودن تعطیل", "Add holiday")) }

        if (manual.isNotEmpty()) {
            Spacer(Modifier.height(AppDimens.gutter))
            manual.groupBy { it.date.substringBefore('/') }.toSortedMap().forEach { (year, list) ->
                Text("سال $year", style = MaterialTheme.typography.titleSmall)
                list.sortedBy { it.date }.forEach { holiday ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(holiday.date, style = MaterialTheme.typography.bodyMedium)
                            if (holiday.title.isNotBlank()) {
                                Text(
                                    holiday.title,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        IconButton(onClick = {
                            scope.launch {
                                repository.removeHoliday(holiday.id)
                                toast.show("تعطیل حذف شد")
                            }
                        }) { Icon(Icons.Outlined.Delete, "حذف", tint = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }
    }
}

/* ----------------------------------------------------------------- personnel */

@Composable
private fun PersonnelCard(repository: AppRepository) {
    val scope = rememberCoroutineScope()
    val toast = LocalToast.current
    val people by repository.personnel().collectAsState(initial = emptyList())
    var name by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var costCenter by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }

    SurfaceCard {
        Text("${people.size} نفر ثبت شده", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(AppDimens.gutter))
        TextFieldR("نام", name, { name = it })
        Spacer(Modifier.height(8.dp))
        TextFieldR("کد پرسنلی", code, { code = it })
        Spacer(Modifier.height(8.dp))
        DigitsField("مرکز هزینه", costCenter, { costCenter = it }, maxLength = 12, showCounter = false)
        Spacer(Modifier.height(8.dp))
        DigitsField("تلفن", phone, { phone = it }, maxLength = 11, showCounter = false, imeAction = ImeAction.Done)
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = {
                if (name.isBlank()) { toast.show("نام را وارد کنید"); return@Button }
                scope.launch {
                    repository.addPersonnel(name.trim(), code.trim(), costCenter.trim(), phone.trim())
                    name = ""; code = ""; costCenter = ""; phone = ""
                    toast.show("پرسنل افزوده شد")
                }
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.buttonHeight),
            shape = FieldShape,
        ) { Text(tr("افزودن پرسنل", "Add personnel")) }

        people.forEach { person ->
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(person.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOf(person.personnelCode, person.costCenter, person.phone)
                            .filter { it.isNotBlank() }.joinToString(" · "),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = {
                    scope.launch {
                        repository.deletePersonnel(person.id)
                        toast.show("پرسنل حذف شد")
                    }
                }) { Icon(Icons.Outlined.Delete, "حذف", tint = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

private fun daysAgoLabel(timestamp: Long): String {
    val days = ((System.currentTimeMillis() - timestamp) / 86_400_000L).toInt()
    return when {
        days <= 0 -> "امروز"
        days == 1 -> "دیروز"
        else -> "$days روز پیش"
    }
}

/**
 * Theme colour swatches. Two rows of tappable colour chips; the active one gets a ring
 * and a tick, which is the only affordance this needs.
 */
@Composable
private fun ThemeColorPicker(selected: String, onSelect: (String) -> Unit) {
    val palettes = AppPalette.all
    Column(verticalArrangement = Arrangement.spacedBy(AppDimens.gap)) {
        palettes.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(AppDimens.gap)) {
                row.forEach { palette ->
                    val isSelected = palette.wire == selected
                    Surface(
                        onClick = { onSelect(palette.wire) },
                        modifier = Modifier.weight(1f),
                        shape = FieldShape,
                        color = if (isSelected) MaterialTheme.colorScheme.surfaceContainerHigh
                        else MaterialTheme.colorScheme.surfaceContainerLowest,
                        border = androidx.compose.foundation.BorderStroke(
                            if (isSelected) 2.dp else 1.dp,
                            if (isSelected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.outlineVariant,
                        ),
                    ) {
                        Column(
                            Modifier.padding(vertical = 12.dp, horizontal = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                modifier = Modifier.size(30.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Surface(
                                    shape = androidx.compose.foundation.shape.CircleShape,
                                    color = palette.swatch,
                                    modifier = Modifier.size(30.dp),
                                ) {}
                                if (isSelected) {
                                    Icon(
                                        Icons.Outlined.Check, null,
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                if (LocalLanguage.current == "en") palette.englishLabel else palette.label,
                                style = MaterialTheme.typography.labelSmall,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                repeat(2 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/* ======================================================================= board 25 */

/** Sub-page titles for the shell header (null = the index, titled «تنظیمات»). */
internal fun settingsPageTitle(page: String?, english: Boolean): String? = when (page) {
    "profile" -> if (english) "Profile" else "پروفایل"
    "vehicle" -> if (english) "Vehicle" else "مدیریت خودرو"
    "personnel" -> if (english) "Personnel" else "پرسنل"
    "rental" -> if (english) "Work mode" else "نوع همکاری"
    "appearance" -> if (english) "Appearance" else "ظاهر برنامه"
    "income_goal" -> if (english) "Monthly income goal" else "هدف درآمد ماهانه"
    "language" -> "زبان / Language"
    "reminders" -> if (english) "Reminders & notifications" else "یادآورها و اعلان‌ها"
    "expiry" -> if (english) "Expiry dates" else "تاریخ‌های انقضا"
    "holidays" -> if (english) "Holidays" else "تعطیلات"
    "backup" -> if (english) "Backup & restore" else "پشتیبان‌گیری و بازگردانی"
    "network" -> if (english) "Internet & privacy" else "اتصالات اینترنت و حریم خصوصی"
    "security" -> if (english) "Security" else "امنیت"
    "about" -> if (english) "About" else "درباره برنامه"
    else -> null
}

private data class SettingsEntry(
    val key: String,
    val title: String,
    val summary: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val tone: Tone,
    val shape: androidx.compose.ui.graphics.Shape,
    val badge: String? = null,
    val tag: String? = null,
)

/** Board 25 index: search, profile card and the five grouped lists. Every row opens its own page. */
private fun androidx.compose.foundation.lazy.LazyListScope.settingsIndex(
    repository: AppRepository,
    settings: AppSettings,
    lockEnabled: Boolean,
    notificationsHealthy: Boolean,
    onPage: (String?) -> Unit,
    onOpenAssistant: (String) -> Unit,
) {
    item(key = "settings-index") {
        val en = settings.language == AppSettings.LANGUAGE_EN
        var query by rememberSaveable { mutableStateOf("") }
        val people by repository.personnel().collectAsState(initial = emptyList())
        val manual by repository.manualHolidays.collectAsState(initial = emptyList())
        val year = remember { Jalali.currentYear() }
        val holidayDays = remember(manual, year) {
            (IranHolidays.datesFor(year) + manual.map { it.date }.filter { it.startsWith("$year/") }).size
        }
        val reminders = listOf(settings.remindDailySummary, settings.remindWeeklySummary, settings.remindMonthlySummary,
            settings.remindInstallments, settings.remindOilChange, settings.remindBodyInsurance, settings.remindVehicleInsurance,
            settings.remindInspection, settings.remindBackup).count { it }
        val palette = AppPalette.all.firstOrNull { it.wire == settings.themeColor }
        val themeLabel = when (settings.themeMode) {
            AppSettings.THEME_LIGHT -> "روشن"; AppSettings.THEME_DARK -> "تاریک"; else -> "خودکار"
        }
        val sep = "  |  "
        val groups: List<Pair<String, List<SettingsEntry>>> = listOf(
            "خودرو و افراد" to listOf(
                SettingsEntry("vehicle", "مدیریت خودرو",
                    listOf(settings.vehicleName.ifBlank { "خودروی من" }, settings.vehiclePlate.takeIf { it.isNotBlank() },
                        settings.vehicleCurrentKm.takeIf { it > 0 }?.let { "${money(it)} کیلومتر" }).filterNotNull().joinToString(sep),
                    Icons.Outlined.DirectionsCar, Tone.PRIMARY, ExpressiveShapes.Cookie9),
                SettingsEntry("personnel", "پرسنل",
                    if (people.isEmpty()) "هنوز کسی ثبت نشده" else "${money(people.size)} نفر$sep" + people.take(3).joinToString("، ") { it.name },
                    Icons.Outlined.Group, Tone.POSITIVE, ExpressiveShapes.Cookie6),
                SettingsEntry("rental", "نوع همکاری", if (settings.isRental) "اجاره" else "پیمانکار شرکت",
                    Icons.Outlined.Work, Tone.WARNING, ExpressiveShapes.Cookie4),
            ),
            "ظاهر و هدف" to listOf(
                SettingsEntry("appearance", "ظاهر برنامه", "$themeLabel: ${palette?.label ?: "نیلی کاغذی / شب نفتی"}",
                    Icons.Outlined.Palette, Tone.SECONDARY, ExpressiveShapes.Sunny),
                SettingsEntry("income_goal", "هدف درآمد ماهانه",
                    if (settings.monthlyIncomeGoal > 0) "${money(settings.monthlyIncomeGoal)} تومان" else "تعیین نشده",
                    Icons.Outlined.Flag, Tone.POSITIVE, ExpressiveShapes.Cookie6),
                SettingsEntry("language", "زبان / Language", if (en) "English" else "فارسی",
                    Icons.Outlined.Language, Tone.NEUTRAL, ExpressiveShapes.Cookie9),
            ),
            "یادآوری و تقویم" to listOf(
                SettingsEntry("reminders", "یادآورها و اعلان‌ها",
                    "${money(reminders)} یادآور فعال$sep" + if (notificationsHealthy) "اجازهٔ اعلان: داده شده" else "اجازهٔ اعلان: نیاز به بررسی",
                    Icons.Outlined.NotificationsActive, Tone.WARNING, ExpressiveShapes.Sunny),
                SettingsEntry("expiry", "تاریخ‌های انقضا", "بیمه بدنه، شخص ثالث، معاینه فنی",
                    Icons.Outlined.EventAvailable, Tone.ERROR, ExpressiveShapes.Cookie4),
                SettingsEntry("holidays", "تعطیلات", "${money(holidayDays)} روز در ${year}",
                    Icons.Outlined.EventBusy, Tone.SECONDARY, ExpressiveShapes.Cookie9),
            ),
            "امنیت، داده و اتصال" to listOf(
                SettingsEntry("backup", "پشتیبان‌گیری و بازگردانی",
                    "رمزنگاری‌شده$sep" + when {
                        settings.autoBackupLastDate.isNotBlank() -> "آخرین: ${settings.autoBackupLastDate}"
                        settings.lastBackupAt > 0 -> "آخرین: ${daysAgoLabel(settings.lastBackupAt)}"
                        else -> "هنوز پشتیبانی ساخته نشده"
                    },
                    Icons.Outlined.CloudDone, Tone.PRIMARY, ExpressiveShapes.Cookie9),
                SettingsEntry("network", "اتصالات اینترنت و حریم خصوصی",
                    if (settings.privacyMode) "حالت حریم خصوصی: بدون اینترنت" else "فقط سرویس‌های مجاز",
                    Icons.Outlined.Shield, Tone.POSITIVE, ExpressiveShapes.Cookie6, badge = "ایمن", tag = "settings-network-privacy"),
                SettingsEntry("security", "امنیت", if (lockEnabled) "قفل با PIN و اثر انگشت" else "قفل ورود خاموش",
                    Icons.Outlined.Lock, Tone.ERROR, ExpressiveShapes.Cookie4),
                SettingsEntry("ai", "هوش مصنوعی", "Groq / OpenRouter${sep}مدل و کلید",
                    Icons.Outlined.AutoAwesome, Tone.PRIMARY, ExpressiveShapes.Clover),
                SettingsEntry("tasks", "کارهای خودکار",
                    listOfNotNull("ثبت روزانه".takeIf { settings.autoServiceEnabled }, "پشتیبان".takeIf { settings.autoBackupEnabled }, "اعلان ترافیک")
                        .joinToString("، "),
                    Icons.Outlined.Bolt, Tone.WARNING, ExpressiveShapes.Sunny),
            ),
            "" to listOf(
                SettingsEntry("about", "درباره برنامه", "نسخهٔ ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})${sep}مجوزها",
                    Icons.Outlined.Info, Tone.NEUTRAL, ExpressiveShapes.Circle),
            ),
        )
        val open: (SettingsEntry) -> Unit = { e ->
            when (e.key) { "ai" -> onOpenAssistant("settings"); "tasks" -> onOpenAssistant("tasks"); else -> onPage(e.key) }
        }
        val q = query.trim()
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextField(
                value = query, onValueChange = { query = it }, singleLine = true,
                placeholder = { Text(tr("جستجو در تنظیمات…", "Search settings…")) },
                leadingIcon = { Icon(Icons.Outlined.Search, null) },
                trailingIcon = if (query.isNotEmpty()) { { IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Close, tr("پاک کردن", "Clear")) } } } else null,
                shape = androidx.compose.foundation.shape.RoundedCornerShape(50),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh, unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
                modifier = Modifier.fillMaxWidth().testTag("settings-search"),
            )
            if (q.isEmpty()) ProfileCard(settings) { onPage("profile") }
            var shown = 0
            groups.forEach { (group, entries) ->
                val visible = entries.filter { q.isEmpty() || it.title.contains(q, true) || it.summary.contains(q, true) || group.contains(q) }
                if (visible.isEmpty()) return@forEach
                shown += visible.size
                if (group.isNotBlank()) Text(group, Modifier.padding(start = 6.dp, top = 10.dp), style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                else Spacer(Modifier.height(6.dp))
                visible.forEach { SettingsRow(it) { open(it) } }
            }
            if (shown == 0) Text(tr("موردی پیدا نشد", "Nothing found"), Modifier.fillMaxWidth().padding(24.dp),
                textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ProfileCard(settings: AppSettings, onEdit: () -> Unit) {
    val name = settings.displayName.ifBlank { tr("کاربر خودرویار", "KhodroYar user") }
    PaperCard(contentPadding = PaddingValues(0.dp), onClick = onEdit) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(48.dp).clip(androidx.compose.foundation.shape.CircleShape).background(MaterialTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center) {
                Text(settings.userFirstName.trim().take(1).ifBlank { "؟" }, style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSecondaryContainer, fontWeight = FontWeight.Bold)
            }
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text((if (settings.isRental) "اجاره" else "پیمانکار شرکت") + "  |  نسخهٔ ${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            TonePill(tr("ویرایش", "Edit"))
        }
    }
}

@Composable
private fun SettingsRow(entry: SettingsEntry, onClick: () -> Unit) {
    PaperCard(modifier = entry.tag?.let { Modifier.testTag(it) } ?: Modifier, contentPadding = PaddingValues(0.dp), onClick = onClick) {
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ShapeIcon(entry.icon, tone = entry.tone, shape = entry.shape, size = 38.dp)
            Column(Modifier.weight(1f)) {
                Text(entry.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (entry.summary.isNotBlank()) Text(entry.summary, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (entry.badge != null) TonePill(entry.badge, tone = Tone.POSITIVE)
            else Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** «مدیریت خودرو»: name, plate and odometer (the odometer also drives maintenance reminders). */
@Composable
private fun VehicleSettingsCard(repository: AppRepository, settings: AppSettings) {
    val toast = LocalToast.current
    var name by rememberSaveable { mutableStateOf(settings.vehicleName) }
    var plate by rememberSaveable { mutableStateOf(settings.vehiclePlate) }
    var km by rememberSaveable { mutableStateOf(settings.vehicleCurrentKm.takeIf { it > 0 }?.trimNumber().orEmpty()) }
    SurfaceCard {
        TextFieldR(tr("نام خودرو", "Vehicle name"), name, { name = it })
        Spacer(Modifier.height(8.dp))
        TextFieldR(tr("پلاک (مثلاً ۲۴ ص ۳۵۸ ۱۱)", "Plate (e.g. 24 ص 358 11)"), plate, { plate = it })
        parsePlate(plate.toLatinDigits())?.let { parts ->
            Spacer(Modifier.height(8.dp))
            IranPlate(parts[0], parts[1], parts[2], parts[3])
        }
        Spacer(Modifier.height(8.dp))
        NumberField(tr("کیلومتر فعلی خودرو", "Current odometer"), km, { km = it }, suffix = tr("کیلومتر", "km"), imeAction = ImeAction.Done)
        Spacer(Modifier.height(12.dp))
        val savedMessage = tr("مشخصات خودرو ذخیره شد", "Vehicle saved")
        Button(
            onClick = {
                val odometer = km.asDouble()
                repository.updateSettings {
                    it.copy(vehicleName = name.trim(), vehiclePlate = plate.trim(),
                        vehicleCurrentKm = if (km.isBlank()) it.vehicleCurrentKm else odometer)
                }
                toast.show(savedMessage)
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.buttonHeight), shape = FieldShape,
        ) { Text(tr("ذخیره", "Save")) }
    }
}
