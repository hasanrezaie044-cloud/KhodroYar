# KhodroYar 5.9.2 — security, privacy and network pre-flight audit

Baseline: branch `arena/c66aaad2-khodroyar-v4-1-0-jdk25-phase1`, HEAD `a91d4bf` (5.9.1, versionCode 84,
targetSdk 36, Room schema 8), clean working tree. Checkpoint tag: `checkpoint/pre-5.9.2` → `a91d4bf`.
Everything below was verified by reading the current source, not earlier reports.

## 1. Existing implementation

### Manifest / platform
| Item | State |
|---|---|
| Permissions | `POST_NOTIFICATIONS`, `USE_BIOMETRIC`, `INTERNET`, `ACCESS_NETWORK_STATE`; location/camera/storage/contacts/SMS/AD_ID explicitly `tools:node="remove"` (7.0.8: `CAMERA` is now declared for the offline report scanner, runtime-asked on first use) |
| Exported | only `MainActivity` (launcher + static shortcuts). Receiver, FileProvider, androidx-startup are `exported=false` |
| Backup | `allowBackup=false`, `fullBackupContent=false`, `dataExtractionRules` present |
| Cleartext | blocked only by the targetSdk default; **no `networkSecurityConfig`** |
| Release build | `minifyEnabled true`, `shrinkResources true`, not debuggable (CI asserts it), release signing from env, CI pins certificate SHA-256 `03bfbc35…caaf0` |
| PendingIntent | single `contentIntent`, explicit component, `FLAG_IMMUTABLE` |
| Intent input | `MainActivity` reads extra `khodroyar.target`; unknown values fall through to HOME (safe), but no length/allow-list validation |
| FileProvider paths | `cache/exports/`, `files/VehicleManager/` (plaintext auto-backup fallback copies), `files/attachments/` |

### Network — every outbound path
| Domain | Service | Client | Trigger |
|---|---|---|---|
| `api.groq.com` | Groq chat + `/models` | `UrlConnectionAiTransport` (`AiHttpTransport.kt`) | user send / test after consent |
| `openrouter.ai` | OpenRouter chat, models, user models, endpoints | `OpenRouterHttp` (endpoint allow-list) | user send / test after consent; **`AIModelCatalogWorker` every 6 h** |
| `api.fastocr.org` + presigned storage host | FastOCR document upload / status / text | `FastOcrClient.UrlConnectionTransport` | explicit consent dialog per upload |
| `api.neshan.org` | Neshan direction (6 fixed corridors, no GPS) | `UrlConnectionAiTransport` (**no host check**) | **auto on Traffic screen open**, manual refresh, opt-in auto-refresh loop, `TrafficCheckWorker`, `AgentAutomationWorker` |
| Bazaar | update check | `bindService` IPC — no HTTP | on resume (5-min debounce) |
| Browser links | neshan.org/maps, platform.neshan.org, cafebazaar.ir, console.groq.com, openrouter.ai | `ACTION_VIEW` | user tap only |

All three clients are `HttpURLConnection`, HTTPS-only, `instanceFollowRedirects=false`, no logging, keys in
headers only (never in URLs). There is **no central policy**: nothing can block all traffic at once,
there is no per-service switch, and there is no record of last success/error.

### Credentials
| Credential | Storage | Verdict |
|---|---|---|
| OpenRouter | ESP `khodroyar_openrouter_credentials` (Keystore AES-256-GCM) | OK |
| Groq | ESP `khodroyar_provider_credentials` | OK |
| FastOCR | ESP `khodroyar_fastocr_credentials` | OK |
| **Neshan** | **plaintext `car_manager_settings.xml` (`neshanApiKey`)**; Traffic screen pre-fills the full key into the text field | **Must fix** |
| PIN | ESP `car_secure_prefs`, PBKDF2-HMAC-SHA256 120k + salt | OK (note: uses `SecretKeyFactory("PBKDF2WithHmacSHA256")`, which Android only provides on API 26+) |
| Retired GapGPT key | `RetiredAiCredentials` wipes it | OK |

No key is in BuildConfig or source. Backups exclude every key (verified in `SettingsStore.toBackupJson`,
`AssistantBackup`). `AiTextSafety.redact` masks `sk-…`, `gsk_…`, `AIza…`, `hf_…` but not FastOCR `fok_…`.

### Backup / restore
* Format: plaintext JSON (`version 3.4.3`) + `BackupAttachmentCodec` manifest
  `com.khodroyar.app.full-backup` v3 (readable 2–3), base64 attachments with SHA-256, limits 512 files /
  25 MB each / 64 MB total. Restore validates first, then one Room transaction (clear + insert);
  settings and assistant data are applied after commit. **No encryption at all.**
* Manual save via SAF (`cache/backup-exports` temp → document), share via `cache/exports` + FileProvider.
* **Auto-backup is ON by default and writes the full plaintext JSON (records, names, amounts,
  attachments) daily to public `Download/KhodroYar` via MediaStore, keeping 14 files.** Any app with
  media/file access can read it. On API < 29 it writes plaintext into `files/VehicleManager`.

### Room / files
* DB `AppDatabase` v8, explicit migrations 1→8, no destructive fallback, WAL, app-private storage.
  Not encrypted (no SQLCipher in the project).
* Chat images and work-report sources live in `noBackupFilesDir`; record attachments in `files/attachments`.
* `data_extraction_rules.xml`: cloud backup excludes root/database/sharedpref, but **device-transfer only
  excludes `root` and 6 named prefs** — the database, `files/`, `car_manager_settings` (Neshan key),
  `car_secure_prefs` and `khodroyar_fastocr_credentials` are transferred. Transferred ESP files cannot be
  decrypted on the new phone (Keystore keys do not move).

### Logging
No `Log.*`, `printStackTrace`, `println` in main source; no Log-stripping ProGuard rule needed today.

### AI / FastOCR / Neshan privacy
* AI: provider-named consent dialog before the first request; consent revoked on provider/key change;
  write tools need per-action confirmation; tool results pass through `AiTextSafety.redact`; no profile
  name is sent. Missing: per-send indication of the receiving provider, confirmation before an image
  leaves the phone, personal-identifier masking (phone/e-mail/card/IBAN) in tool results.
* FastOCR: explicit consent dialog with cancel, uploads neutral names (`page-N.pdf`), text not logged.
  Missing: the user's own file names are not shown in the dialog.
* Neshan: no GPS, no location permission. Problems: auto-fetch when the Traffic screen opens, plaintext key.

## 2. Vulnerabilities / gaps (by severity)
1. **High** — daily plaintext full backup in public Downloads (default on).
2. **High** — manual/shared backups are plaintext.
3. **High** — Neshan API key stored in plaintext prefs and re-displayed in full.
4. **Medium** — no central network policy / Privacy Mode; background workers can reach the network
   with no global off switch; `UrlConnectionAiTransport` has no host allow-list.
5. **Medium** — device-transfer copies credentials and data files (see above).
6. **Medium** — Neshan requests fire without a user action (screen open).
7. **Low** — no explicit `networkSecurityConfig` (relies on platform default).
8. **Low** — launch-target extra not allow-listed; `files/VehicleManager` exposed in FileProvider paths.
9. **Low** — redaction misses `fok_…` keys and personal identifiers; FastOCR dialog does not list files.

## 3. Files to modify / add
* New: `core/net/NetworkPolicy.kt` (central policy, service registry, status history, in-flight cancel),
  `security/BackupCrypto.kt` (AES-256-GCM + PBKDF2), `security/DeviceBackupKey.kt` (Keystore key for
  auto-backup), `ai/NeshanApiKeyStore.kt`, `ui/screens/NetworkPrivacyScreen.kt`,
  `res/xml/network_security_config.xml`, tests.
* Modified: `AiHttpTransport.kt`, `OpenRouterHttp.kt`, `FastOcrClient.kt` (policy gate);
  `AIModelCatalogWorker.kt`, `TrafficCheckWorker.kt`, `AgentAutomationWorker.kt` (background gate);
  `SettingsStore.kt` (Neshan key migration); `TrafficAssistantScreen.kt`; `AutoBackup.kt`,
  `BackupFiles.kt`, `AppRepository.kt` (restore entry), `SettingsScreen.kt` (password + restore UI,
  dashboard entry); `WorkReportScreen.kt`; `AiAssistantScreen.kt`/`PersianToolAgent.kt`;
  `AiTextSafety.kt`; `MainActivity.kt`; `AndroidManifest.xml`; `data_extraction_rules.xml`;
  `file_paths.xml`; `build.gradle` (version only).

## 4. Compatibility risks
* Room: **no schema change** (stays v8) — no migration needed; the CI guard `room == 8` stays valid.
* Neshan key: one-time move from plaintext prefs into ESP on first read; plaintext entry removed only
  after the encrypted write is committed. If the Keystore is unusable the plaintext value is kept, so
  the user never loses the key.
* Backups: the new encrypted container wraps the unchanged v3 JSON, so restore logic is shared.
  5.9.1/legacy plaintext JSON stays restorable and is labelled “unencrypted”. 5.9.1 cannot read 5.9.2
  encrypted files (expected; documented in UI).
* Auto-backup moves from public Downloads to app-private storage encrypted with a non-exportable
  Keystore key (user decision). Those copies are deleted on uninstall and cannot move to another phone;
  the UI says so and points to the password-protected manual backup. Old Download files are not touched
  silently; the user can delete them from the backup section.
* Workers keep their schedules; when blocked by policy they finish with `success` (no retry storm).
* Privacy Mode off by default for upgrades → zero behaviour change until the user enables it.

## 5. Database migrations
None. Full-database encryption (SQLCipher) is **not** introduced: it adds a ~3–4 MB native dependency
(breaking the 5 MB APK budget) and an irreversible in-place DB migration; documented as a limitation.
The DB stays in app-private, non-exported storage, excluded from cloud backup and (after this change)
from device-transfer.

## 6. Implementation order (one commit each)
1. Audit report (this file).
2. `NetworkPolicy` + transport/worker enforcement + Privacy Mode persistence.
3. Neshan key → Keystore ESP with migration; Traffic screen manual-only requests.
4. Encrypted backup container, restore detection, password UI; auto-backup to private encrypted store.
5. «اتصالات اینترنت و حریم خصوصی» dashboard.
6. AI/FastOCR consent and data minimisation.
7. Manifest / network-security-config / data-extraction / FileProvider / intent hardening.
8. Tests (unit + instrumented), then version 5.9.2 / 85.
