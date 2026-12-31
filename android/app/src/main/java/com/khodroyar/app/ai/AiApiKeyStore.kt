package com.khodroyar.app.ai

import android.content.Context
import androidx.work.WorkManager

/**
 * 7.2.0 one-time cleanup after the removal of the online AI providers and of the online OCR service.
 *
 * Deletes, never reads or migrates: the encrypted key files of OpenRouter, Groq/other providers, FastOCR and the older
 * GapGPT connection; the model-catalogue and usage-ledger preferences; the retired keys in the assistant preferences;
 * the periodic model-catalogue job; and the company-report drafts produced with the online OCR (page copies, text and
 * corrections in the app-private `work-report` folder — the user's original files elsewhere are never touched, and the
 * app's database records are not affected). Runs once (flag in `khodroyar_ai`); every step is best-effort and silent.
 */
object RetiredAiCredentials {
    const val FLAG = "retired_online_ai_purged_v720"
    val CREDENTIAL_FILES = listOf(
        "khodroyar_openrouter_credentials", "khodroyar_provider_credentials", "khodroyar_fastocr_credentials", "khodroyar_gapgpt_credentials",
    )
    val STATE_FILES = listOf("khodroyar_ai_models", "khodroyar_ai_usage")
    const val CATALOG_WORK = "khodroyar_ai_model_metadata"

    fun needed(context: Context): Boolean =
        !context.applicationContext.getSharedPreferences(AiSettingsStore.FILE, Context.MODE_PRIVATE).getBoolean(FLAG, false)

    fun purge(context: Context) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(AiSettingsStore.FILE, Context.MODE_PRIVATE)
        if (prefs.getBoolean(FLAG, false)) return
        (CREDENTIAL_FILES + STATE_FILES).forEach { name ->
            runCatching { app.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit() }
            runCatching { app.deleteSharedPreferences(name) }
        }
        runCatching { WorkManager.getInstance(app).cancelUniqueWork(CATALOG_WORK) }
        runCatching { java.io.File(app.noBackupFilesDir, "work-report").deleteRecursively() }
        val edit = prefs.edit()
        AiSettingsStore.RETIRED_KEYS.forEach { edit.remove(it) }
        // A stored online mode reads back as LOCAL anyway; rewrite it so older exports/backups agree.
        if (prefs.getString("mode", null) in AiMode.RETIRED) edit.putString("mode", AiMode.LOCAL.name)
        edit.putBoolean(FLAG, true).commit()
    }
}
