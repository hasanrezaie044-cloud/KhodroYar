# گزارش ممیزی کیفیت و امنیت — نسخهٔ 6.1.0 (کد ۶۱۰)

تاریخ: ۱۴۰۵/۰۹/۱۵ (2026-12-06). شاخهٔ `arena/c66aaad2-khodroyar-v4-1-0-jdk25-phase1`.

ابزارها همه رایگان‌اند و همه «فقط گزارش» هستند: کدی را حذف یا بازنویسی نمی‌کنند و جلوی ساخت APK را نمی‌گیرند (`continue-on-error`).

| ابزار | Workflow | اجرای این گزارش |
|---|---|---|
| Android Lint (`lintDebug`) | `quality-audit.yml` | اجرای 47622610597، کامیت e3f0fdc |
| Gitleaks v8.30.1 (کل تاریخچهٔ git، مقادیر پنهان) | `quality-audit.yml` | همان اجرا |
| بررسی‌های سبک (فاصلهٔ اضافه و …) | `quality-audit.yml` | همان اجرا |
| CodeQL (`java-kotlin` با ساخت واقعی + `actions`)، مجموعهٔ `security-extended` | `codeql.yml` | اجرای 47623188155، کامیت c0fffcc |
| Dependabot (Gradle و Actions، هفتگی) | `.github/dependabot.yml` | فقط وقتی فعال می‌شود که فایل روی شاخهٔ اصلی (`main`) باشد |
| MobSF (اسکن ایستای APK امضاشده) | `mobsf-scan.yml` | هفتگی یا دستی؛ GitHub این دو حالت را فقط روی شاخهٔ اصلی اجرا می‌کند. هنوز اجرا نشده است. |

**راهنمای شدت.** شدت‌ها ارزیابی همین گزارش‌اند، نه امتیاز خودکار ابزار. «مثبت کاذب» یعنی ابزار چیزی را علامت زده که با بررسی کد مشکل نیست.

- **بالا:** نشت دادهٔ واقعی یا دورزدن حفاظت از راه دور.
- **متوسط:** ضعف واقعی که سوءاستفاده از آن به دسترسی به خود گوشی نیاز دارد.
- **کم:** ریسک محدود یا مشکل سازگاری.
- **اطلاعاتی/ظاهری:** بدون اثر امنیتی.

## خلاصه

- **هیچ یافتهٔ «بالا»یی پیدا نشد.** هیچ رمز یا کلید واقعی در مخزن یا تاریخچهٔ آن دیده نشد.
- **۱ یافتهٔ «متوسط»:** قفل اثر انگشت به عملیات رمزنگاری وصل نیست (CodeQL).
- **یافته‌های «کم»:**
  - یک ویژگی پوسته (theme) برای API ۲۷.
  - استفاده از کلاس محدود WorkManager.
  - ۱۰ Action که به تگ ارجاع می‌دهند، نه به هش.
  - نبودِ certificate pinning.
  - چند هشدار سازگاری.
- **۱۱ مورد مثبت کاذب:**
  - Lint: ۸ مورد مربوط به خطوط `tools:node="remove"` در Manifest.
  - CodeQL: ۳ مورد.
- Gitleaks: ۲ مورد که هر دو مقدار آزمایشی یا یک‌بارمصرف‌اند.

این گزارش ادعا نمی‌کند برنامه «کاملاً امن» است. فقط نتیجهٔ همین ابزارها و بررسی دستی همین موارد است.

---

## ۱) CodeQL — کد Kotlin/Java (۵ نتیجه)

| شدت | فایل:خط | قاعده | توضیح | پیشنهاد اصلاح |
|---|---|---|---|---|
| **متوسط** | `android/app/src/main/java/com/khodroyar/app/security/BiometricGate.kt:30` | `java/android/insecure-local-authentication` | `onAuthenticationSucceeded` فقط `onSuccess()` را صدا می‌زند و نتیجه در هیچ عملیات رمزنگاری استفاده نمی‌شود. روی گوشی روت‌شده یا با ابزار hook می‌توان همین تابع را مستقیم صدا زد و از قفل گذشت. دسترسی از راه دور ممکن نیست. قفل PIN جداگانه است و این یافته شامل آن نمی‌شود. | کلیدی در Android Keystore با `setUserAuthenticationRequired(true)` بسازید و آن را به‌شکل `BiometricPrompt.CryptoObject` بدهید. قفل فقط وقتی باز شود که آن کلید بتواند یک توکن را رمزگشایی کند. این کار به `BIOMETRIC_STRONG` نیاز دارد و `BIOMETRIC_WEAK` کافی نیست، پس تغییر رفتار است و باید جداگانه تأیید شود. |
| کم | `.../core/net/NetworkPolicy.kt:250` | `java/android/missing-certificate-pinning` | اتصال‌ها HTTPS هستند و `network_security_config` ترافیک بدون رمز را می‌بندد، ولی گواهی هیچ دامنه‌ای pin نشده است. | برای سرویس‌های شخص ثالث (OpenRouter، FastOCR، نشان) pinning شکننده است، چون با تعویض گواهیِ آن سرویس‌ها برنامه از کار می‌افتد. پیشنهاد فعلی: تغییری ندهید. اگر pinning لازم شد، در `network_security_config` با `<pin-set>` و تاریخ انقضا و دست‌کم دو pin انجام شود. |
| مثبت کاذب | `.../ai/ProviderApiKeyStore.kt:43` | `java/android/cleartext-storage-shared-prefs` | کلید ارائه‌دهنده در `EncryptedSharedPreferences` (کلید AES256-SIV و مقدار AES256-GCM با MasterKey در Keystore) ذخیره می‌شود. CodeQL رمزنگاری را از پشت `by lazy` تشخیص نمی‌دهد. | لازم نیست. |
| مثبت کاذب | `.../ai/AiSettingsStore.kt:77` | همان | مقدار علامت‌خورده `model_account_scope` است، یعنی یک UUID تصادفی برای جداکردن حساب‌ها، به‌علاوهٔ نام مدل. هیچ‌کدام راز نیست. | لازم نیست. |
| مثبت کاذب | `.../ai/AndroidModelEvaluationStore.kt:41` | همان | همان UUID و نتیجهٔ ارزیابی مدل (متن آن قبلاً با `AiTextSafety.redact` پاک شده است). | لازم نیست. |

## ۲) CodeQL — Workflowهای GitHub Actions (۱۰ نتیجه، همه «کم»)

قاعدهٔ `actions/unpinned-tag`: Actionهای شخص ثالث با تگ (`v2`، `v3` یا `v4`) صدا زده می‌شوند، نه با هش کامیت. اگر مخزن آن Action آلوده شود، تگ می‌تواند به کد دیگری اشاره کند.

| فایل:خط | Action |
|---|---|
| `.github/workflows/android-release.yml:137` | `android-actions/setup-android@v3` |
| `.github/workflows/android-release.yml:142` | `gradle/actions/setup-gradle@v4` |
| `.github/workflows/android-release.yml:332` | `reactivecircus/android-emulator-runner@v2` |
| `.github/workflows/android-ui-smoke.yml:32` | `android-actions/setup-android@v3` |
| `.github/workflows/android-ui-smoke.yml:36` | `gradle/actions/setup-gradle@v4` |
| `.github/workflows/android-ui-smoke.yml:62` | `reactivecircus/android-emulator-runner@v2` |
| `.github/workflows/codeql.yml:47` | `android-actions/setup-android@v3` |
| `.github/workflows/codeql.yml:51` | `gradle/actions/setup-gradle@v4` |
| `.github/workflows/quality-audit.yml:37` | `android-actions/setup-android@v3` |
| `.github/workflows/quality-audit.yml:40` | `gradle/actions/setup-gradle@v4` |

**اصلاح پیشنهادی:** به‌جای تگ از هش کامل کامیت استفاده کنید و تگ را برای خوانایی در توضیح بنویسید، مثلاً `uses: owner/action@<sha40> # v3`. Dependabot (بخش `github-actions`) این هش‌ها را به‌روز نگه می‌دارد. طبق دستور، workflow انتشار در این نسخه دست نخورده است.

## ۳) Android Lint (واریانت debug): ۸ خطا، ۹۱ هشدار، ۲۱ نکته

### خطاها (۸)

| شدت | فایل:خط | شناسه | توضیح | پیشنهاد اصلاح |
|---|---|---|---|---|
| کم | `android/app/src/main/res/values/themes.xml:5` | `NewApi` | `android:windowLayoutInDisplayCutoutMode` از API ۲۷ به بعد وجود دارد، ولی minSdk برنامه ۲۴ است. روی Android 7 تا 8.0 این ویژگی نادیده گرفته می‌شود و برنامه کرش نمی‌کند. فقط محتوا زیر بریدگی (ناچ) صفحه کشیده نمی‌شود. | این آیتم را به `res/values-v27/themes.xml` (یک پوستهٔ هم‌نام) منتقل کنید. |
| کم | `.../notifications/AutoServiceWorker.kt:44` | `RestrictedApi` | `is ListenableWorker.Result.Success` از کلاسی استفاده می‌کند که WorkManager آن را «داخلی» علامت زده است. الان درست کار می‌کند، ولی نسخه‌های بعدی WorkManager ممکن است آن را تغییر دهند. | یک متغیر `succeeded` را در همان شاخه‌ای که `Result.success()` برمی‌گرداند مقدار دهید و به‌جای بررسی نوع، همان را بررسی کنید. |
| مثبت کاذب | `android/app/src/main/AndroidManifest.xml:27, 28, 29, 31, 32` | `PermissionImpliesUnsupportedChromeOsHardware` | این خطوط مجوز نمی‌خواهند. با `tools:node="remove"` مجوزهای پیامک، تماس و دوربین را که کتابخانه‌ها اضافه می‌کنند **حذف** می‌کنند (از ۷٫۰٫۸ مجوز دوربین برای اسکنر گزارش‌خوان عمداً اعلام می‌شود). | لازم نیست؛ این خطوط حفاظت حریم خصوصی‌اند. |
| مثبت کاذب | `AndroidManifest.xml:38` | `QueryAllPackagesPermission` | این خط هم `QUERY_ALL_PACKAGES` را حذف می‌کند (`tools:node="remove"`). | لازم نیست. |

### هشدارهای مهم‌تر

| شدت | فایل:خط | شناسه | توضیح و پیشنهاد |
|---|---|---|---|
| مثبت کاذب | `AndroidManifest.xml:34, 35` | `ScopedStorage` | خطوط حذف `READ_EXTERNAL_STORAGE` و `WRITE_EXTERNAL_STORAGE` هستند. |
| کم | `.../data/attachments/Attachments.kt:8, 97` | `ExifInterface` | از `android.media.ExifInterface` استفاده شده است. نسخهٔ androidx باگ‌های قدیمی‌تر را ندارد، ولی یک وابستگی تازه است و طبق دستور اضافه نشد. پاک‌شدن EXIF عکس‌ها در آزمون UI بررسی می‌شود (`exif_removed: true`). |
| کم | `.../ui/screens/MonthBookBrowser.kt:116`، `.../ui/screens/PersonnelBooklet.kt:61` | `ConfigurationScreenWidthHeight` | `screenWidthDp` در حالت چندپنجره‌ای اندازهٔ پنجره نیست. اصلاح: `LocalWindowInfo.current.containerSize`. |
| کم | `.../ui/screens/SettingsScreen.kt:977, 998` | `LocalContextResourcesRead` | خواندن `LocalContext.current.resources` با تغییر پیکربندی (مثلاً زبان) به‌روز نمی‌شود. اصلاح: `LocalResources.current`. |
| اطلاعاتی | `AndroidManifest.xml:68` | `DiscouragedApi`، `LockedOrientationActivity` | قفل عمودی روی صفحه‌های بزرگ (عرض ۶۰۰dp به بالا) در Android 16 نادیده گرفته می‌شود. روی گوشی اثری ندارد. فعلاً تغییری نیاز نیست (طراحی فقط برای گوشی است). |
| اطلاعاتی | `.../ai/ProviderApiKeyStore.kt:28`، `.../core/net/NetworkPolicy.kt:143`، `.../data/prefs/SettingsStore.kt:328` | `ApplySharedPref` | `commit()` عمداً همزمان است تا کلید و سیاست شبکه قطعاً ذخیره شوند (نتیجه با `check(...)` بررسی می‌شود). تغییر به `apply()` پیشنهاد نمی‌شود. |
| اطلاعاتی | `.../notifications/Notifications.kt:252` | `ObsoleteSdkInt` | شرط `SDK_INT` همیشه درست است. شاخهٔ اضافی بی‌اثر است. |
| اطلاعاتی | `res/raw/ai_brand_icons_license.txt` | `UnusedResources` | فایل مجوز آیکون‌هاست و برای رعایت مجوز نگه داشته می‌شود. **حذف نشد** (قاعدهٔ «حذف خودکار ممنوع»). |
| اطلاعاتی | `res/mipmap-anydpi-v26/ic_launcher.xml:2`، `ic_launcher_round.xml:2` | `MonochromeLauncherIcon` | آیکون تک‌رنگ (Themed icon در Android 13 به بعد) ندارد. ظاهری است. |
| ظاهری | پوشه‌های `res/mipmap-*` | `IconLauncherShape` (۱۰)، `IconDuplicates` (۵) | آیکون مربع کامل است و `ic_launcher` با `ic_launcher_round` یکی است. |
| اطلاعاتی | `AndroidManifest.xml:61, 62`؛ `res/xml/shortcuts.xml` (۹ مورد) | `UnusedAttribute` (۱۱) | ویژگی‌هایی که روی APIهای قدیمی‌تر عمداً نادیده گرفته می‌شوند. |
| سبک کد | `.../ui/components/Ui.kt:326, 427, 1093`، `.../ui/screens/CalendarScreen.kt:482`، `.../ui/screens/ChatComponents.kt:47` | `ModifierParameter` (۵) | جای پارامتر `modifier` طبق قرارداد Compose نیست. |
| سبک کد | بیشتر در `SettingsStore.kt` (۸)، `PinStore.kt` (۴)، `ProviderApiKeyStore.kt` (۴) | `UseKtx` (۴۲) | پیشنهاد استفاده از توابع ‎KTX‎ (مثل `edit { }`). |
| نکته | مثلاً `.../ui/screens/FinanceScreen.kt:939, 940` | `AutoboxingStateCreation` (۲۱) | `mutableIntStateOf` به‌جای `mutableStateOf<Int>`. اثر آن بر کارایی اندازه‌گیری نشده است و ادعایی دربارهٔ آن نمی‌شود. |
| اطلاعاتی | `gradle/wrapper/gradle-wrapper.properties:3` | `AndroidGradlePluginVersion` | Gradle 9.9.3 منتشر شده است. Gradle 9.4.1 طبق دستور ثابت می‌ماند. |

## ۴) Gitleaks — کل تاریخچهٔ git (۲ مورد، هر دو مثبت کاذب)

| فایل:خط | کامیت | توضیح | اقدام |
|---|---|---|---|
| `KhodroYar-5.1.9/backend/test/server.test.js:8` | 703c606ab (۱۴۰۵/۰۸/۱۹، «Upload KhodroYar 5.1.9») | ثابت `SECRET` یک مقدار ساختگی آزمون است. آزمون‌ها بررسی می‌کنند همین مقدار در لاگ یا پاسخ نشت نکند. فایل دیگر در نسخهٔ فعلی نیست و فقط در تاریخچه مانده است. | نیازی به اقدام نیست. مقدار واقعی نبوده است، پس چیزی برای باطل‌کردن (rotate) وجود ندارد. |
| `.github/workflows/mobsf-scan.yml:44` | 919eff9 | کلید محلیِ کانتینر یک‌بارمصرف MobSF که با پایان job از بین می‌رود. | در a319134 با مقدار جداگانه برای هر اجرا جایگزین شد. چون Gitleaks کل تاریخچه را می‌بیند، این مورد همچنان گزارش می‌شود. |

## ۵) بررسی‌های سبک

| شدت | فایل:خط | توضیح |
|---|---|---|
| ظاهری | `android/app/src/main/java/com/khodroyar/app/ui/screens/MaintenanceScreen.kt:521` | یک خط خالی اضافه در پایان فایل (از قبل بوده است). خودکار اصلاح نشد. `git diff --check` روی همهٔ کامیت‌های این نسخه تمیز است. |

## ۶) کارهایی که فقط صاحب مخزن می‌تواند انجام دهد

در **Settings → Code security** این موارد را روشن کنید. همه برای مخزن عمومی رایگان‌اند:

- Dependency graph
- Dependabot alerts و Dependabot security updates
- Secret scanning و Push protection

Dependabot و اجرای زمان‌بندی‌شدهٔ MobSF و CodeQL بعد از ادغام این شاخه در `main` فعال می‌شوند. اجرای دستی MobSF هم از همان زمان (Actions → MobSF → Run workflow) در دسترس است.
