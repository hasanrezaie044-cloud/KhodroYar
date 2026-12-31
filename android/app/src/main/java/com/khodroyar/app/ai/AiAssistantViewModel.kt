package com.khodroyar.app.ai

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.ai.local.AgentNative
import com.khodroyar.app.ai.local.HostQwenRuntime
import com.khodroyar.app.ai.local.LocalModelHost
import com.khodroyar.app.ai.local.LocalQwenProvider
import com.khodroyar.app.ai.local.QwenRuntime
import com.khodroyar.app.automation.AutomationRule
import com.khodroyar.app.automation.AutomationStore
import com.khodroyar.app.notifications.AgentAutomationScheduler
import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import kotlin.coroutines.coroutineContext

enum class ConnectionState { LOCAL, READY, UNKNOWN, CHECKING, ONLINE, OFFLINE, NOT_CONFIGURED, NEEDS_CONSENT, DISABLED, ERROR }

/** 7.2.0: availability of the offline Qwen intelligence (the reader's model file, the native engine, the reader's priority). */
enum class QwenAvailability { READY, NOT_DOWNLOADED, UNSUPPORTED, READER_BUSY }

/**
 * 7.2.0 — two on-device assistants, chosen by the owner:
 *  - [AiMode.QWEN]: [PersianToolAgent] + [LocalQwenProvider] (Qwen3-VL-2B text model, shared with the smart offline
 *    reader through [LocalModelHost]); every write still needs the confirmation card and is read back by the tool;
 *  - [AiMode.LOCAL]: the internal rule-based assistant ([LocalAssistant]); no model, always available.
 * Nothing in this view model opens a network connection; the online providers, keys, consent and model catalogue
 * of 4.x–7.1.x were removed.
 */
class AiAssistantViewModel @JvmOverloads constructor(
    app: Application, toolRunner: AgentToolRunner? = null, qwenRuntime: QwenRuntime? = null,
) : AndroidViewModel(app) {
    private val settingsStore = AiSettingsStore(app)
    private val conversations = ConversationRepository(app)
    private val automationStore = AutomationStore.get(app)
    private val tools = toolRunner ?: AppAgentTools(app, AppRepository(app))
    private val qwen = LocalQwenProvider(qwenRuntime ?: HostQwenRuntime(app), toolsEnabled = { settingsStore.load().usage.toolsEnabled })
    private val memory = AssistantAgentTools.memoryFor(app)
    private val taskStore = AssistantAgentTools.tasksFor(app)
    private val agent = PersianToolAgent(qwen, tools, { settingsStore.load().effectiveUsage() }, { memory.count() },
        taskStore, { conversationId }, autoContinueBatches = 4)
    private val local = LocalAssistant(tools, dialogue = LocalDialogueEngine(rules = { automationStore.rules.value },
        // 6.8.0: a fuel type pinned on the fuel form (hold 5 s) is the assistant's default too.
        defaultFuelType = { com.khodroyar.app.data.prefs.SettingsStore.get(app).current.defaultFuelType }))

    var localContext by mutableStateOf(LocalDialogueContext())
        private set
    var automations by mutableStateOf<List<AutomationRule>>(automationStore.rules.value)
        private set
    val automationStorageError: Boolean get() = automationStore.storageError
    var navigation by mutableStateOf<AgentSection?>(null)
        private set
    fun consumeNavigation() { navigation = null }

    var settings by mutableStateOf(settingsStore.load())
        private set
    val messages = mutableStateListOf<ChatEntry>()
    var busy by mutableStateOf(false)
        private set
    var executingAction by mutableStateOf(false)
        private set
    var pending by mutableStateOf<PendingAction?>(null)
        private set
    var failure by mutableStateOf<AiResult.Failure?>(null)
        private set
    var connection by mutableStateOf(ConnectionState.UNKNOWN)
        private set
    var history by mutableStateOf<List<Conversation>>(emptyList())
        private set
    var savingSettings by mutableStateOf(false)
        private set
    /** Offline Qwen state shown in the chat header / status line (refreshed on open, mode change and after errors). */
    var qwenAvailability by mutableStateOf(QwenAvailability.NOT_DOWNLOADED)
        private set
    var qwenUnsupportedReason by mutableStateOf("")
        private set
    /** IDLE / LOADING / READY / WORKING of the shared engine (loading the 1.1 GB model takes a few seconds). */
    var modelPhase by mutableStateOf(LocalModelHost.Phase.IDLE)
        private set

    val networkBusy: Boolean get() = busy || imageLoading || savingSettings
    var draftText by mutableStateOf("")
        private set
    fun editDraft(value: String) { draftText = value }
    var canContinue by mutableStateOf(false)
        private set
    fun dismissFailure() { failure = null }
    fun continueTurn() {
        if (!canContinue || networkBusy || pending != null || !settings.enabled) return
        canContinue = false; runAgent(retrying = true)
    }
    var streamingText by mutableStateOf("")
        private set

    private var conversationId = UUID.randomUUID().toString()
    private var createdAt = System.currentTimeMillis()
    private var contextStart = 0
    /** Serializes image creation/ownership, saves and pruning: no newly imported image can be pruned in flight. */
    private val storageLock = Mutex()
    private var job: Job? = null
    private var historySave: Job? = null
    private var historySaveConversationId: String? = null
    private var generation = 0
    private fun safeText(value: String): String = AiTextSafety.redact(value)
    private var pendingFromAgent = false

    val activeModel: String get() = if (settings.mode == AiMode.LOCAL) "دستیار داخلی · بدون مدل" else "هوش آفلاین Qwen · روی همین گوشی"

    /** Both assistants read text only; old chat images stay viewable in history. */
    val acceptsImages: Boolean get() = false
    val imageStore = ChatImageStore(app)
    var draftImage by mutableStateOf<ChatImageRef?>(null)
        private set
    var imageLoading by mutableStateOf(false)
        private set
    fun attachImage(uri: android.net.Uri, fromCamera: Boolean = false) {
        // No assistant mode accepts images any more; never keep a copy of a newly taken photo.
        if (fromCamera) imageStore.discardCamera(uri)
        failure = AiResult.Failure(AiErrorKind.MODEL_INVALID, "دستیار آفلاین فقط متن می‌خواند؛ برای خواندن عکس یا گزارش از «گزارش‌خوان هوشمند آفلاین» در ابزارها استفاده کنید.")
    }
    fun removeDraftImage() { draftImage = null; pruneImages() }
    fun reuseImage(ref: ChatImageRef) { if (imageStore.file(ref).isFile) attachImage(android.net.Uri.EMPTY) }
    private fun pruneImages() {
        viewModelScope.launch {
            storageLock.withLock {
                val saved = conversations.load().flatMap { it.messages }.mapNotNull { it.image }
                val retained = (saved + messages.mapNotNull { it.image } + listOfNotNull(draftImage)).toSet()
                withContext(Dispatchers.IO) { imageStore.prune(retained) }
            }
        }
    }

    init {
        viewModelScope.launch { automationStore.rules.collect { automations = it } }
        viewModelScope.launch { LocalModelHost.phase.collect { modelPhase = it } }
        viewModelScope.launch {
            val last = conversations.load().filter { it.mode == settings.mode && it.accountScope.isEmpty() }.maxByOrNull { it.updatedAt }
            if (settings.usage.saveHistory && last != null && messages.isEmpty() && !busy) openConversation(last)
            refreshStatus()
        }
    }

    /** Local checks only (file present, native engine, reader busy); never a network probe and never a model load. */
    fun refreshStatus() {
        val app = getApplication<Application>()
        when (val support = AgentNative.support()) {
            is AgentNative.Support.Unsupported -> { qwenAvailability = QwenAvailability.UNSUPPORTED; qwenUnsupportedReason = support.reason }
            AgentNative.Support.Ready -> qwenAvailability = when {
                !LocalModelHost.modelReady(app) -> QwenAvailability.NOT_DOWNLOADED
                LocalModelHost.readerBusy -> QwenAvailability.READER_BUSY
                else -> QwenAvailability.READY
            }
        }
        connection = when {
            !settings.enabled -> ConnectionState.DISABLED
            settings.mode == AiMode.LOCAL -> ConnectionState.LOCAL
            qwenAvailability == QwenAvailability.READY -> ConnectionState.READY
            else -> ConnectionState.NOT_CONFIGURED
        }
    }

    fun saveSettings(new: AiSettings) {
        if (executingAction) return
        val modeChanged = new.mode != settings.mode
        if (!new.usage.saveHistory) historySave?.cancel()
        if (modeChanged || new.usage != settings.usage || !new.enabled) { stop(); pending = null; local.dialogue.reset(); localContext = local.dialogue.context }
        // Keep the visible transcript; the other assistant does not silently receive the earlier turns.
        if (modeChanged) contextStart = messages.size
        settingsStore.save(new)
        settings = settingsStore.load()
        if (modeChanged) { persist(); if (settings.mode == AiMode.LOCAL) viewModelScope.launch { LocalModelHost.release() } }
        failure = null
        refreshStatus()
    }

    /** Switches between the offline Qwen intelligence and the internal assistant (both on the device). */
    fun selectMode(mode: AiMode) { if (!busy && pending == null && mode != settings.mode) saveSettings(settings.copy(mode = mode)) }

    /** Explicit user choice after an error: the failed request is answered by the internal assistant instead. */
    fun useLocalMode() {
        if (busy) return
        val text = if (failure != null) messages.lastOrNull()?.takeIf { it.role == ChatRole.USER }?.text else null
        saveSettings(settings.copy(mode = AiMode.LOCAL))
        if (text != null) send(text)
    }

    fun send(raw: String) { submit(raw) }
    /**
     * The draft is cleared BEFORE submitting. A local failure (e.g. a missing image file) may complete
     * synchronously on Main.immediate when its IO block finishes before the caller suspends; restoring
     * the draft inside applyStep must then see a blank composer, not be overwritten afterwards.
     */
    fun sendDraft() {
        val text = draftText
        draftText = ""
        if (!submit(text) && draftText.isEmpty()) draftText = text
    }
    private fun submit(raw: String): Boolean {
        val text = raw.trim()
        if ((text.isEmpty() && draftImage == null) || networkBusy || !settings.enabled) return false
        if (draftImage != null) { draftImage = null; attachImage(android.net.Uri.EMPTY); return false }
        if (AiTextSafety.containsCredential(text)) {
            failure = AiResult.Failure(AiErrorKind.BAD_REQUEST, "این متن شبیه رمز یا کلید است؛ برای امنیت در تاریخچه ذخیره نشد.")
            return false
        }
        if (pending != null) {
            if (settings.mode != AiMode.LOCAL) return false
            messages.add(ChatEntry(UUID.randomUUID().toString(), ChatRole.USER, text, System.currentTimeMillis()))
            persist()
            val grouped = pending!!.call.spec.name.startsWith("bulk_")
            val baseDecision = LocalApprovalInput.classify(text, false)
            val decision = if (grouped || pending!!.destructive) {
                if (baseDecision == LocalApprovalInput.Decision.CONFIRM) LocalApprovalInput.Decision.REQUIRE_BUTTON else baseDecision
            } else LocalApprovalInput.classify(text, pending!!.destructive)
            when (decision) {
                LocalApprovalInput.Decision.CONFIRM -> { confirmPending(); return true }
                LocalApprovalInput.Decision.CANCEL -> { cancelPending(); return true }
                LocalApprovalInput.Decision.REQUIRE_BUTTON -> {
                    add(ChatRole.ASSISTANT, "عملیات گروهی یا حذف فقط با دکمهٔ تأیید همین خلاصه انجام می‌شود؛ برای انصراف «لغو» بگو.")
                    return false
                }
                LocalApprovalInput.Decision.REVISE -> Unit
            }
            // A correction invalidates the old approval card BEFORE it is parsed.
            pending = null
            runAgent()
            return true
        }
        failure = null
        messages.add(ChatEntry(UUID.randomUUID().toString(), ChatRole.USER, text, System.currentTimeMillis(), draftImage))
        draftImage = null
        persist()
        runAgent()
        return true
    }

    fun retry() {
        if (networkBusy || pending != null || !settings.enabled || failure?.kind in ProviderFailurePolicy.NEVER_RETRY) return
        if (settings.mode == AiMode.LOCAL && messages.lastOrNull()?.role != ChatRole.USER) return
        failure = null
        runAgent(retrying = settings.mode != AiMode.LOCAL && agent.canResume)
    }
    /** Kept for the composer: no assistant mode accepts images. */
    val imageWouldBeRejected: Boolean get() = draftImage != null
    private fun textCallback(run: Int): (String) -> Unit = { text ->
        viewModelScope.launch { if (run == generation && busy) streamingText = safeText(text) }
    }
    private suspend fun toolResult(name: String, out: ToolOutcome) {
        streamingText = ""
        add(ChatRole.RESULT, "ابزار $name · ${if (out.ok) "تأیید شد" else "ناموفق"}" +
            (out.operationId?.let { " · عملیات ${it.take(8)}" } ?: "") + "\n${out.text}")
        if (out.ok && out.section != null) navigation = out.section
    }
    private fun applyStep(step: AgentStep) {
        streamingText = ""; canContinue = false
        when (step) {
            AgentStep.Continue -> canContinue = true
            is AgentStep.Reply -> add(ChatRole.ASSISTANT, step.text)
            is AgentStep.Result -> { add(ChatRole.RESULT, (if (step.outcome.ok) "" else "⚠️ ") + step.outcome.text); if (step.outcome.ok) navigation = step.outcome.section }
            is AgentStep.Confirm -> { pendingFromAgent = settings.mode != AiMode.LOCAL; if (step.pending.lead.isNotBlank()) add(ChatRole.ASSISTANT, step.pending.lead); pending = step.pending }
            is AgentStep.Failure -> {
                failure = step.error
                // A failed provider send is still visible in chat; keep its editable draft as well.
                messages.lastOrNull { it.role == ChatRole.USER }?.let { last ->
                    if (draftText.isBlank()) draftText = last.text
                }
                refreshStatus()
            }
        }
    }
    private fun runAgent(retrying: Boolean = false) {
        busy = true; streamingText = ""; canContinue = false
        val run = ++generation; val mode = settings.mode; val snapshot = messages.drop(contextStart.coerceIn(0, messages.size))
        job = viewModelScope.launch {
            try {
                val step = if (mode == AiMode.LOCAL) local.run(snapshot.last().text)
                    else if (retrying) agent.retry(textCallback(run), ::toolResult)
                    else agent.start(snapshot, textCallback(run), ::toolResult)
                coroutineContext.ensureActive()
                if (run != generation) return@launch
                if (mode == AiMode.LOCAL) localContext = local.dialogue.context
                applyStep(step)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { if (run == generation) applyStep(AgentStep.Failure(AiResult.Failure(AiErrorKind.UNKNOWN, "دریافت پاسخ کامل نشد؛ عملیات تأییدنشده اجرا نمی‌شود."))) }
            finally { if (run == generation) { busy = false; streamingText = "" } }
        }
    }
    fun confirmPending() {
        val p = pending ?: return
        if (busy || savingSettings || (!settings.enabled && p.call.spec.name !in setOf("set_automation_enabled", "remove_automation_rule"))) return
        pending = null; busy = true; executingAction = true
        val run = ++generation
        job = viewModelScope.launch {
            try {
                if (settings.mode != AiMode.LOCAL && pendingFromAgent) {
                    val step = agent.confirm(p, textCallback(run)) { name, out ->
                        toolResult(name, out); executingAction = false // The verified DB phase is finished; streaming can now be stopped.
                    }
                    if (run == generation) applyStep(step)
                } else {
                    val out = tools.execute(p.call)
                    add(ChatRole.RESULT, (if (out.ok) "✅ " else "⚠️ ") + out.text)
                    local.dialogue.completed(p.call, out.ok); localContext = local.dialogue.context
                    if (out.ok) navigation = out.section else pending = p
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                add(ChatRole.ERROR, "نتیجهٔ عملیات تأیید نشد؛ سوابق را بررسی کنید. برای جلوگیری از ثبت تکراری، خودکار دوباره اجرا نمی‌شود.")
            } finally { if (run == generation) { busy = false; executingAction = false; streamingText = "" } }
        }
    }

    fun cancelPending() {
        if (pending == null) return
        pending = null
        agent.reset()
        local.dialogue.discardDraft()
        localContext = local.dialogue.context
        add(ChatRole.RESULT, "این پیش‌نمایش و مراحلِ تأییدنشده لغو شد. نتایجِ قبلاً تأییدشده تغییری نمی‌کنند.")
    }

    fun stop() {
        // Once a database operation is approved, let its write + verification finish together.
        if (executingAction) return
        generation++
        job?.cancel()
        agent.reset()
        streamingText = ""; canContinue = false
        busy = false
    }

    private fun add(role: ChatRole, text: String) {
        messages.add(ChatEntry(UUID.randomUUID().toString(), role, safeText(text), System.currentTimeMillis()))
        persist()
    }

    private fun persist() {
        if (messages.isEmpty() || !settings.usage.saveHistory) return
        val title = messages.firstOrNull { it.role == ChatRole.USER }?.text?.take(40)?.ifBlank { "تصویر" } ?: "گفتگو"
        val convo = Conversation(conversationId, title, createdAt, System.currentTimeMillis(), messages.toList(), settings.mode, "", contextStart)
        historySaveConversationId = convo.id
        historySave = viewModelScope.launch { storageLock.withLock { if (settings.usage.saveHistory) conversations.save(convo) } }
    }

    fun newChat() {
        if (executingAction) return
        stop()
        local.dialogue.reset()
        localContext = local.dialogue.context
        navigation = null
        pending = null
        failure = null
        messages.clear(); contextStart = 0
        agent.clearPlan()
        conversationId = UUID.randomUUID().toString()
        createdAt = System.currentTimeMillis()
        pruneImages()
    }

    /** Device-local management UI: no model/network round-trip, still uses the approval gate. */
    fun setAutomation(id: String, enabled: Boolean) = prepareAutomation("set_automation_enabled", JSONObject().put("id", id).put("state", if (enabled) "on" else "off"))
    fun removeAutomation(id: String) = prepareAutomation("remove_automation_rule", JSONObject().put("id", id))

    private fun prepareAutomation(name: String, args: JSONObject) {
        if (busy || savingSettings || pending != null) return
        busy = true
        val run = ++generation
        job = viewModelScope.launch {
            try {
                val validation = AgentActionValidator.validate(name, args)
                if (validation is ValidationResult.Ok) {
                    val step = AgentApprovalGate(tools).prepare(validation.call)
                    if (run == generation) when (step) {
                        is AgentStep.Confirm -> { pendingFromAgent = false; pending = step.pending }
                        is AgentStep.Reply -> add(ChatRole.ASSISTANT, step.text)
                        else -> Unit
                    }
                }
            } finally { if (run == generation) busy = false }
        }
    }

    fun editAutomation(id: String) {
        if (busy || pending != null) return
        if (settings.mode != AiMode.LOCAL) useLocalMode()
        send("مبلغ قانون ${id.take(8)} را تغییر بده")
    }

    fun loadHistory() {
        viewModelScope.launch { history = conversations.load().sortedByDescending { it.updatedAt } }
    }

    fun openConversation(c: Conversation) {
        if (executingAction) return
        newChat()
        messages.addAll(c.messages.map { it.copy(text = safeText(it.text)) })
        conversationId = c.id; createdAt = c.createdAt
        contextStart = c.contextStart.coerceIn(0, messages.size)
        if (c.mode != settings.mode || c.accountScope.isNotEmpty()) {
            // History of the other assistant or of a removed online provider stays visible but is never sent to the model.
            contextStart = messages.size
        }
    }

    fun deleteConversation(c: Conversation) {
        if (executingAction) return
        if (c.id == conversationId) newChat()
        viewModelScope.launch {
            storageLock.withLock {
                conversations.delete(c.id)
                history = conversations.load().sortedByDescending { it.updatedAt }
            }
            pruneImages()
        }
    }

    // ---------------------------------------------------------------- memory & agent tasks (owner-inspectable)

    var memoryFacts by mutableStateOf<List<MemoryFact>>(emptyList())
        private set
    var agentTasks by mutableStateOf<List<AgentTask>>(emptyList())
        private set
    var memoryMessage by mutableStateOf<String?>(null)
        private set

    fun loadMemory() {
        viewModelScope.launch {
            val (facts, tasks) = withContext(Dispatchers.IO) { memory.all().sortedByDescending { it.updatedAt } to taskStore.all().sortedByDescending { it.updatedAt } }
            memoryFacts = facts; agentTasks = tasks
        }
    }

    /** Owner edits never go through the model; the store refuses secrets and reads the fact back. */
    fun saveMemory(id: String?, text: String, category: String) {
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) {
                if (id == null) memory.remember(text, category, MemoryFact.SOURCE_MANUAL) else memory.update(id, text, category)
            }
            memoryMessage = if (saved != null) "در حافظه ذخیره و بازخوانی شد." else "ذخیره نشد: متن خالی، تکراری یا شبیه رمز/کارت/کلید است."
            loadMemory()
        }
    }

    fun deleteMemory(id: String) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { memory.forget(id) }
            memoryMessage = if (ok) "نکته حذف شد." else "حذف تأیید نشد."
            loadMemory()
        }
    }

    /** Cancels a persisted task. The open in-memory plan is cancelled too when it is the same task. */
    fun cancelTask(id: String) {
        if (executingAction) return
        viewModelScope.launch {
            if (agent.scratchpad.taskId == id) { stop(); agent.cancelTask() }
            else withContext(Dispatchers.IO) {
                taskStore.all().firstOrNull { it.id == id && it.status.open }?.let { taskStore.upsert(it.copy(status = AgentTaskStatus.CANCELLED, updatedAt = System.currentTimeMillis())) }
            }
            val task = withContext(Dispatchers.IO) { taskStore.all().firstOrNull { it.id == id } }
            memoryMessage = task?.let { "کار «${it.goal}» لغو شد؛ ${it.operations.count { o -> o.ok }} عملیات تأییدشدهٔ قبلی باقی می‌ماند و خودکار برگردانده نمی‌شود." }
            loadMemory()
        }
    }

    fun deleteTask(id: String) {
        if (executingAction) return
        viewModelScope.launch {
            if (agent.scratchpad.taskId == id) agent.clearPlan()
            withContext(Dispatchers.IO) { taskStore.delete(id) }
            loadMemory()
        }
    }
    fun dismissMemoryMessage() { memoryMessage = null }

    /** Wipes chat history only; never financial/vehicle records. */
    fun clearAllHistory() {
        if (executingAction) return
        newChat()
        viewModelScope.launch {
            storageLock.withLock { conversations.clearAll(); history = emptyList() }
            withContext(Dispatchers.IO) { memory.clear(); taskStore.clear() } // Assistant memory and task log are chat data too, never financial records.
            pruneImages()
        }
    }
}
