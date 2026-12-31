# مدیریت خودرو — Native Android

## Current source: 7.2.0 (versionCode 720), targetSdk/compileSdk 36, minSdk 24, Room 11

Same `com.khodroyar.app` package and original signing identity; JDK 25, AGP 9.2, Kotlin 2.3.
Only a signed Release APK is produced (no Debug APK, no AAB) and CI enforces an APK size budget.

- **6.8.0**: Home km chip always shown and opens a full odometer page; a real back stack (back
  returns to the previous screen with its state); a 5-second hold pins the default fuel type and the
  default history view (calendar/list) everywhere, including the assistant, until unpinned; the
  request number accepts any character; reports: custom range as a dialog from the range row, a new
  «به ترتیب تاریخ» export (services and missions per day with a daily subtotal) and records open their
  details page first; assistant: more expense categories (tobacco → cigarette, home, fun, education,
  clothing) and on-topic follow-ups update the current draft; loans: presets (qard-al-hasaneh,
  murabaha, marriage, childbearing) and bank-style custom schedules (first due date and amount,
  monthly amount, a larger amount every N-th instalment); an encrypted backup is taken automatically
  before the first launch of an updated version.
- **6.7.0**: «روش ثبت» on the service page — the existing step-by-step wizard (still the default)
  and one-page form plus seven new methods: compact form, my templates (incl. «مثل آخرین سرویس»),
  live start/end with a silent ongoing notification, big in-app keypad, sentence form, several
  calendar days at once (one service per day, warns about days that already have one) and
  on-device parsing of a pasted SMS/note with a review screen. The choice is remembered (and
  backed up); editing and «ثبت مشابه» keep the wizard; «ساعت کارکرد» stays manual everywhere.
- **6.6.0**: the approved round 11 design for its 16 pages (maintenance and fuel forms, loan /
  purchase / income forms, income list, fuel monthly book, history calendar, reminders status and
  switches, expiry dates, holidays, income goal, personnel, about) on the existing theme; the
  «شماره درخواست» field is back for every service type; the wizard's route step no longer shows
  saved-route cards; Home has no «ثبت جدید» block — its options open from the «ثبت سریع» tile.
- **6.5.1**: the service duration («ساعت کارکرد») is entered manually only — nothing is derived
  or displayed from the start/end times; the bottom «ثبت» button opens the service form directly
  again (other registration types stay in Home's quick section); row chevrons point forward in RTL.
- **6.5.0**: all quick-registration options live on Home; dial time picker for service start/end
  (no ＋/− steppers) and previously-entered values for hours, origin and destination; fixed month
  arrows, icon tabs and a 5-second hold to settle a loan (one transaction); a working report
  filter; every search hit opens the details of that exact record (incl. loans, installments and
  insurance); traffic uses Neshan only (OSM/MapLibre map removed); a year → month → day date
  picker app-wide; the Home trend chart is off by default (Settings › Appearance).
- **6.2.0–6.4.1**: round 7–10 redesign, personnel links (Room 9), route management and Neshan
  traffic key fixes.

- **7.2.0 — offline AI only**: OpenRouter, Groq and FastOCR are removed completely (clients,
  HTTP/SSE, settings, key storage, model catalog worker, tests and guides); stored keys and old
  company-report drafts are purged once on upgrade. The assistant has two on-device modes:
  «هوش آفلاین Qwen» (llama.cpp running the **same** Qwen3-VL-2B Q4_K_M file the smart offline reader
  downloads — no second download) and the unchanged rule-based internal assistant. Qwen uses the
  existing `PersianToolAgent`/`AgentToolRegistry` (validated tool arguments, approval before every
  write/edit/delete, memory, multi-step tasks), a Persian domain router (≤ 6 tools per turn) and a
  GBNF grammar built from the tool schemas. `LocalModelHost` is the single shared model manager:
  the reader always has priority, the assistant model is freed after 120 s idle or under memory
  pressure, and two copies are never loaded. New read-only tools: maintenance prediction and
  anomaly detection. The smart offline reader (UI, OCR, image processing, tables, models, native
  code) is unchanged and stays in Tools. «مقایسهٔ کارکرد شرکت» is hidden, not deleted: five quick
  taps on the faint version line at the bottom of Tools toggle it (stored on this device only);
  its page text is entered offline. Privacy policy v9. Guide: [offline AI](docs/AI-MODEL-MANAGEMENT.fa.md).

See [CHANGELOG.md](CHANGELOG.md) for the full Persian release notes.

### Earlier: 5.9.2 (versionCode 85), Room 8

5.9.2 is a security and privacy release: encrypted backups (device-Keystore auto-backups in
app-private storage, password-encrypted manual backups as `.kyb`), a Privacy Mode and per-service
network switches with a connection dashboard, one HTTPS-only network gate, the Neshan key in
Android Keystore, outbound-data minimisation for the AI assistant and FastOCR, and Android
platform hardening. No database migration. See [CHANGELOG.md](CHANGELOG.md) and
[docs/SECURITY-AUDIT-5.9.2.md](docs/SECURITY-AUDIT-5.9.2.md).

### Earlier: 5.9.1 (versionCode 84)

5.9.1 adds a per-service delivery status (Room 7→8, default "not delivered", included in
backups), green notebook styling for the fuel/maintenance/purchase books, insurance cards and
the calendar's square service grid, a collapsible periodic-maintenance section, the purchases
header scroll fix and two loan-installment edit fixes.

### Earlier: 5.6.2 (versionCode 78), incrementally upgraded from 5.6.1 / 5.5.8

Same `com.khodroyar.app`, Room 6, financial formulas and original signing identity:

- **Predictable, user-selected AI**: ordinary chat never evaluates models. A cold greeting
  makes one normal inference POST, with a short prompt, no old history/tool schemas and
  no automatic fallback. Connection checks are metadata-only. Optional manual evaluation
  requires a separate request/token warning and confirmation (one model, at most four
  synthetic requests). No live account/credits are used in development or tests.
  Durable install-wide request/input/output/token budgets, bounded agent/tool turns,
  staged native schemas, shorter history and key-free usage/latency diagnostics guard
  dispatch. Auth/billing/quota/region failures are never retried or routed around.
- **Explicit providers, truthful free conditions**: OpenRouter retains fresh all-zero
  pricing, key guardrails, endpoints and zero-price routing caps. Groq has a fixed
  official adapter with conditional free-account, model and region gates. The app has
  exactly three AI systems — the lightweight offline assistant, OpenRouter and Groq;
  GapGPT/custom backend, Gemini, Claude, Fireworks, GPT and Cloudflare were removed in
  5.8.0 and stored retired modes fall back to the offline assistant. No provider changes
  automatically. (Removed in 7.2.0; see the [offline AI guide](docs/AI-MODEL-MANAGEMENT.fa.md).) Mock compatibility is
  not live account, Persian quality, billing-plan or Iran-access verification.
- **Existing native-tool agent**: all previous typed app tools, approvals, snapshots,
  transactions, readback and quick-mileage journal remain integrated. A model can only
  propose a change; the app owns every explicit approval and verified result. Individual/
  bulk services, genuine stored rates/Jalali calendars, financial comparisons, read-only
  company-report analysis, insurance/maintenance and offline/manual work are unchanged.
  No backend is required. Metadata caches are at most 60 seconds; six-hour OpenRouter
  background work is metadata-only, never an inference/evaluation. (Online providers removed in 7.2.0.)
- **Count-first company reports**: Reports → Company service counts shows a compact
  date/company/app/difference table. Difference is **app − company**: company 2 and
  app 3 on `1405/07/05` gives **+1**, even when all km/hours cells are blank. No
  mandatory metric entry or review checkbox in this flow; row/metric review and source
  pages remain optional dialogs. The report is deliberately absent from Tools.
- **Extraction and verification**: preserve genuine dated rows across month boundaries,
  repeated dates, missing metrics, wrapped/HTML cells and three-digit ordinals. Never
  infer missing company rows from application totals. Explicit daily corrections are
  marked `*`, reversible and stored separately in private draft version 5 (loads 1–5).
  They never create, edit or delete application services. Equal counts do not prove
  OCR coverage or service identity. Source warnings remain available without blocking counts.
- **Online-only image OCR**: no native/offline OCR engine, models or runtime model
  download. FastOCR uses the user's encrypted personal key and explicit consent for
  **each** send. Saved text can be reparsed locally without another upload/charge;
  ordinary records, calculations and the local agent still work offline.
- **Traffic compatibility restored**: all six roads use the working 5.5.6 Neshan
  request (`type=car`, origin, destination) and the exact old leg duration/distance
  parser. The 5.5.7 waypoint parameters and mandatory polyline/geometry checks are
  removed. Original routes and the sourced endpoints/directions of Keshvari, Meysami
  and Habibollahi stay. Neshan chooses the actual route between those endpoints;
  this is an estimated travel time, not point-by-point highway congestion. A native
  mocked-transport test covers all six visible statuses and manual refresh using
  the old reply shape without geometry. No personal key or live Neshan call is used.
- **Privacy & disclaimer v5**: shared in-app and Bazaar-ready Persian text covers
  responsibility for inputs, incomplete/wrong OCR, unofficial outputs, optional third-party
  services and decisions based on results. Previous acceptance must be renewed explicitly; each provider/key needs renewed provider/data consent; keys stay Keystore-encrypted and history is provider/account-scoped.
- **Cafe Bazaar updates preserved**: asynchronous entry notice and user-triggered Bazaar
  action, Settings → About manual check; no APK self-installer or developer-account access.
  Existing guarded record commands, approvals, charts, exports and IME/navigation safety remain.
- **Full-screen assistant**: no app bottom tabs, oversized status card or workspace bars on
  chat. New chat/history/clear/automation/sections and integrated AI/model settings live
  behind the gear. Back and all other app navigation remain available.

Guides: [offline AI (7.2.0)](docs/AI-MODEL-MANAGEMENT.fa.md),
[route sources and limitations](docs/TRAFFIC-ROUTES.md),
[Bazaar-ready privacy policy](docs/PRIVACY-POLICY.fa.md),
[Bazaar publishing/update contract](docs/BAZAAR-UPDATES.md), [changes](CHANGELOG.md),
[third-party notices](THIRD_PARTY_NOTICES.md).

Verification is commit-specific: JVM contracts, native integration with a **mock FastOCR
transport**, narrow/large-font RTL UI, and the exact signed/R8 APK driven through real form
submissions, SAF, consent/cancel and **synthetic text**. The signed test verifies the exact
2/3/+1 example, reversible corrections and blank optional metrics. A CI-only simulated
store tests actual Binder/deep-link routing; this is not live Bazaar publishing or a live
OCR/traffic quality test. No private report/API key enters CI. Release publication waits
for both runtime jobs and original-signature/size/audit/readback checks. The delivered
APK alone must stay **below 30,000,000 bytes**; test/store APKs are never delivered.

## Preserved 5.4.0 baseline (versionCode 60)

Five practical upgrades, on the same native app and Room 6 data:
- **Quick add**: actual-history drafts, frequent recorded amounts, separate review/confirmation,
  reprice repeated trips for their new date, and guarded recent-entry correction/confirmed undo.
- **Local agent**: repeat yesterday's identified expense after fresh approval, compare equal-length
  month/week periods, and inspect persisted automation results. No AI API/model download needed.
- **Reports**: equal-period cash comparison, vehicle-only net/km and net/hour, and the largest
  recorded cost increases with optional details; the existing PDF/XLSX maths stay intact.
- **Maintenance**: remaining mileage, evidence-gated approximate dates, and typed entry actions
  from status cards and reminders. Insufficient history does not produce an invented date.
- **Android polish**: refreshed native surfaces/charts/floating navigation, enlarged-font quick
  forms, bounded SQL reads, a recoverable quick-mileage handoff and point-in-time background
  diagnostics. WorkManager timing is inexact; a late task is not automatically a failed one.

Home's timeline still advances **left to right** in Persian. Annual statistics and the latest
five services stay **only in Reports**. Consent, units, approval/destructive confirmations and
real errors remain; redundant tutorial copy does not return. See the [5.4.0 changes](CHANGES_5.4.0.md)
and the [earlier 5.3.1 layout changes](CHANGES_5.3.1.md).

Build/test evidence is commit-specific. API 36 emulator coverage includes a 12,000-record fixture,
not a physical S23 FE/weak-phone, battery, Doze or memory benchmark. A saved 5.3.1 checkpoint is
retained before these edits. Install a signed update **over** the existing app; do not uninstall.


**Orbit / مدار: a complete native UI refresh**, with bundled Persian Vazirmatn typography,
calm light/dark palettes, redesigned navigation, dashboard, forms, conversation and authentication.
All charts now share a native interactive system: zero-based axes, RTL-aware selection,
full-value readouts, expense/income partitions, honest empty states and privacy masking.
No chart library, downloaded model or continuous login animation was added.

Read the [5.3.0 changes](CHANGES_5.3.0.md), [design and test contract](docs/ORBIT-DESIGN.md)
and [font licence notices](THIRD_PARTY_NOTICES.md). The 5.2.0 agent functionality below is preserved.

**Device-local conversational agent and daily automations**, no AI API key or downloaded LLM.
Short Persian slot-filling conversations, recurring expenses/trips, explicit traffic tools and
allow-listed tab navigation share the real app repositories and approval gate. A task manager
shows pause/resume, amount edits, deletion of rules (not records), schedule and last result.
The signed **whole APK must stay below 30,000,000 bytes** in CI.

Read the [local agent guide](docs/LOCAL-AGENT.md) and [5.2.0 changes](CHANGES_5.2.0.md).
Daily work uses inexact WorkManager windows, not an always-running model. No fabricated missed-day
backfill; stable occurrence IDs + INSERT IGNORE/readback protect retries. Traffic remains an
explicit online Neshan data request requiring its own configured key, not an AI provider call.

The current assistant has two **explicit** choices:

- **OpenRouter — verified free only** (initial choice for new/legacy-online settings):
  enter your own key only in the Keystore-encrypted settings. No request before fresh consent;
  the explicit connection test uses a synthetic native tool probe, not financial records.
  Only freshly verified `openrouter/free` / `:free` tool-capable models are selectable/requested.
  No credit purchase, subscription, automatic model substitution or paid fallback exists.
  Availability, provider data policies and daily limits remain under OpenRouter's control.
- **Local — no AI API**: preserved bounded Persian commands and approved automations; no
  AI key/server/model download. Explicitly selected local mode remains local on upgrade.
  Expense/service processing is offline; explicitly requested Neshan traffic is online.
  This mode is **not** a general-purpose language model. Try `راهنما`.

The retired GapGPT/backend protocol classes and the `backend/` proxy were removed in 5.8.0;
historical chats are kept and reopen with the offline assistant.
Read [offline AI (7.2.0)](docs/AI-MODEL-MANAGEMENT.fa.md) and
[API-free local commands](docs/LOCAL-AGENT.md). Room is at schema version 8 (migration 6→7 adds record attachments and loan installments; 7→8 adds the per-service delivery status).
Each create/edit/delete requires a fresh exact preview and approval; a recurring rule receives
scoped permission once, then runs until paused/deleted/expired.
Turning off chat or deleting history does not revoke approved rules; use the task manager.

Native Kotlin rewrite of the Expo/React Native vehicle-management app, now with the full Compose UI shell.
Built entirely in the cloud — no Android Studio required.

```
android/          native Gradle project (Kotlin, Room, Compose)
  app/src/main/java/com/khodroyar/app/
    core/         calendar, holidays, rate brackets, income, loans, analytics
    data/         Room entities/DAOs, repository, legacy backup importer
    export/       dependency-free XLSX writer, native PDF writer
    security/     PBKDF2 PIN store, BiometricPrompt
    ui/           premium RTL Compose UI, navigation, forms, reports, auth
  app/src/test/   golden-vector parity suite vs. the old JS implementation
.github/workflows/android-release.yml
tools/check-permissions.sh
MIGRATION.md      bugs found, parity evidence, build setup, honest status
```

Start with **MIGRATION.md** — it covers two real bugs found in the current app, how
parity is proven, and exactly what is and is not done.

## Build

```bash
cd android && gradle testDebugUnitTest   # logic parity gate
cd android && gradle assembleRelease     # release APK
```

EAS uses the checked-in `android/` Gradle project directly. It does not use Expo
prebuild or a custom Expo workflow:

```bash
eas build --platform android --profile production
eas build --platform android --profile preview
```

Or push to `main` and let GitHub Actions do it.
