
package com.ogneliss.dialer.ui.conversation

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ogneliss.dialer.concurrency.suspendRunCatching
import com.ogneliss.dialer.di.IoDispatcher
import com.ogneliss.dialer.log.Logger
import com.ogneliss.dialer.sms.Message
import com.ogneliss.dialer.sms.MessageNotifications
import com.ogneliss.dialer.sms.MessageStore
import com.ogneliss.dialer.sms.SmsHealth
import com.ogneliss.dialer.sms.SmsRole
import com.ogneliss.dialer.sms.SmsSettings
import com.ogneliss.dialer.data.db.SmsDraftDao
import com.ogneliss.dialer.data.db.StarredSmsDao
import com.ogneliss.dialer.data.db.StarredSmsEntity
import com.ogneliss.dialer.settings.Prefs
import com.ogneliss.dialer.sms.SmsFolder
import com.ogneliss.dialer.sms.SmsFolders
import com.ogneliss.dialer.sms.OtpSweeper
import kotlinx.coroutines.flow.map
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

/**
 * SMS SECTION — CONVERSATION LIST (2.0.0).
 *
 * The bottom navigation contains Journal, SMS, Keypad, and Contacts.
 * This screen displays one row per conversation: latest message,
 * timestamp, and unread count. Tapping a row opens the conversation.
 *
 * 2.1.0: All conversations, not just recent ones.
 *
 * Previously, conversations were collected from the latest [WINDOW]
 * messages in storage, so older conversations disappeared completely.
 * Now, the recent-message window provides accurate latest-message data
 * (text, map, "You:"), while conversations outside that window are
 * added from the thread summary table (MessageStore.threadSummaries:
 * date, latest snippet, and read status). Unread counts are calculated
 * across the entire message store (MessageStore.unreadCounts), not
 * just within the recent window.
 *
 * Without the SMS role, messages cannot be read and the list is empty.
 * The screen offers the option to open the user's current SMS app and
 * optionally use this app for SMS.
 */
@HiltViewModel
class MessagesViewModel @Inject constructor(
    @ApplicationContext private val app: Context,
    @IoDispatcher private val io: CoroutineDispatcher,
    private val prefs: Prefs,
    private val draftsDao: SmsDraftDao,
    private val starredDao: StarredSmsDao,
    private val otpCleanup: OtpSweeper
) : ViewModel() {

    private companion object {
        const val TAG = "Messages"
        const val WINDOW = 3000

        /**
         * Undo fallback delay: used if the undo message is never displayed.
         * Matches DialerViewModel.UNDO_FALLBACK_MS.
         */
        const val UNDO_FALLBACK_MS = 12_000L

        /** How long to wait for the refreshed list after deletion. */
        const val REFRESH_WAIT_MS = 3_000L

        /** Text search delay after the user pauses typing (2.2.0). */
        const val SEARCH_DELAY_MS = 300L

        /**
         * Conversations deleted with Undo (2.1.0): key to the date of the
         * latest message the user saw. This is process-wide, not screen-wide,
         * so conversations do not reappear if the user leaves the section
         * during the undo period.
         */
        val hidden = MutableStateFlow<Map<String, Long>>(emptyMap())

        /**
         * Storage deletion runs outside the screen lifecycle. This prevents
         * a conversation from returning if the user leaves the app
         * immediately after selecting Delete.
         */
        val deletionScope = CoroutineScope(SupervisorJob())
    }

    /** One conversation displayed in the list. */
    @Immutable
    data class Thread(
        val threadId: Long,
        val address: String,
        val last: Message,
        val unread: Int
    ) {
        /** Row key: conversation and address. Older devices may lack a conversation ID. */
        val key: String get() = "thread:$threadId:$address"
    }

    @Immutable
    data class UiState(
        val loading: Boolean = true,
        val isDefaultSms: Boolean = false,
        val threads: List<Thread> = emptyList(),
        /** Without the SMS role, the user's current SMS app (Open button), 2.1.0. */
        val companion: SmsRole.CompanionApp? = null,
        /** Critical incoming-message problem when this app has the SMS role, 2.1.0. */
        val problem: SmsHealth.Problem? = null,
        /** Show the allow-autostart reminder once on firmware that does not check it. */
        val autostartHint: Boolean = false,
        /** Drafts (2.2.0): SMS address key to message body. */
        val drafts: Map<String, String> = emptyMap(),
        /** Starred messages (2.2.0), newest first. */
        val starred: List<StarredSmsEntity> = emptyList(),
        /** Folders (2.2.0): order and visibility. */
        val folders: List<Pair<SmsFolder, Boolean>> = SmsFolders.DEFAULT,
        /** Messages found by text search (2.2.0), newest first. */
        val found: List<Message> = emptyList()
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state

    /** Conversations hidden while deletion can still be undone. */
    val pendingDeletion: StateFlow<Map<String, Long>> = hidden

    init {
        refresh()
        observe()
        viewModelScope.launch {
            draftsDao.all().map { list -> list.associate { it.address to it.body } }
                .collect { d -> _state.update { it.copy(drafts = d) } }
        }
        viewModelScope.launch {
            starredDao.all().collect { list -> _state.update { it.copy(starred = list) } }
        }
        viewModelScope.launch {
            prefs.smsFolders.map(SmsFolders::parse).collect { f -> _state.update { it.copy(folders = f) } }
        }
        // Automatically delete expired codes (2.2.0) when the section opens.
        viewModelScope.launch { suspendRunCatching { otpCleanup.sweep() } }
    }

    private var searchJob: Job? = null

    /**
     * Search all SMS messages by text (2.2.0): runs after the user pauses
     * typing and requires at least two characters. The screen handles
     * conversation name and number searches separately.
     */
    fun search(query: String) {
        searchJob?.cancel()
        if (query.trim().length < 2) {
            _state.update { it.copy(found = emptyList()) }
            return
        }
        searchJob = viewModelScope.launch {
            delay(SEARCH_DELAY_MS)
            val found = withContext(io) { suspendRunCatching { MessageStore.search(app, query) }.getOrDefault(emptyList()) }
            _state.update { it.copy(found = found) }
        }
    }

    /** Set folder order and visibility (2.2.0). */
    fun setFolders(list: List<Pair<SmsFolder, Boolean>>) {
        viewModelScope.launch { prefs.setSmsFolders(SmsFolders.encode(list)) }
    }

    /** Remove a message from favorites (2.2.0). */
    fun unstar(key: String) {
        viewModelScope.launch(io) { suspendRunCatching { starredDao.delete(listOf(key)) } }
    }

    @OptIn(FlowPreview::class)
    private fun observe() = viewModelScope.launch {
        MessageStore.changes(app).debounce(300).collect { refresh() }
    }

    fun refresh() = viewModelScope.launch {
        val isDefault = SmsRole.isDefault(app)
        val loaded = withContext(io) {
            val threads = if (SmsRole.canRead(app)) loadThreads() else emptyList()
            Triple(
                threads,
                if (isDefault) null else SmsRole.companionApp(app),
                if (isDefault) SmsHealth.problem(app) else null
            )
        }
        val (threads, companion, problem) = loaded
        _state.update {
            it.copy(
                loading = false,
                isDefaultSms = isDefault,
                threads = threads,
                companion = companion,
                problem = problem,
                autostartHint = problem == null && SmsHealth.autostartHintNeeded(app)
            )
        }
    }

    /** The recent-message window provides accurate data; older conversations come from the thread table. */
    private fun loadThreads(): List<Thread> {
        val unread = MessageStore.unreadCounts(app)
        val windowed = MessageStore.latest(app, WINDOW)
            // Messages without a conversation ID (rare on older firmware) are grouped by address.
            .groupBy { if (it.threadId > 0) "t:${it.threadId}" else "a:${it.address}" }
            .map { (_, list) ->
                val newest = list.maxBy { it.date }
                Thread(
                    threadId = newest.threadId,
                    address = newest.address,
                    last = newest,
                    unread = unread?.get(newest.threadId) ?: list.count { !it.outgoing && !it.read }
                )
            }
        val known = windowed.mapTo(HashSet()) { it.threadId }
        val older = MessageStore.threadSummaries(app)
            .filter { it.threadId > 0 && it.threadId !in known && it.messageCount != 0 }
            .map { s ->
                Thread(
                    threadId = s.threadId,
                    address = s.address,
                    last = Message(
                        id = -s.threadId,
                        isMms = false,
                        threadId = s.threadId,
                        address = s.address,
                        body = s.snippet,
                        date = s.date,
                        outgoing = false,
                        status = Message.Status.RECEIVED,
                        read = s.read,
                        subId = null,
                        attachments = if (s.hasAttachment) listOf(Message.Attachment("", "image/*", null)) else emptyList()
                    ),
                    unread = unread?.get(s.threadId) ?: if (s.read) 0 else 1
                )
            }
        if (older.isNotEmpty()) Logger.i(TAG, "Conversations outside the recent message window: ${older.size}")
        return (windowed + older).sortedByDescending { it.last.date }
    }

    /** Dismiss the allow-autostart reminder. Once dismissed, it will not appear again. */
    fun dismissAutostartHint() {
        SmsSettings.markAutostartHintDone(app)
        _state.update { it.copy(autostartHint = false) }
    }

    /**
     * DELETE WITH UNDO (2.1.0).
     *
     * Previously: a "Delete conversation?" confirmation dialog immediately
     * deleted the conversation from storage.
     *
     * Now: conversations disappear immediately. A snackbar at the bottom
     * displays "Conversation deleted · Undo" with a countdown ring
     * (matching deletion from the call log). Storage deletion happens only
     * when the undo message expires. Selecting Undo restores the rows.
     *
     * After storage deletion, [onDeleted] receives the list of conversations
     * that were fully deleted. Only those conversations have their pinned
     * status and archive entries removed. This is done after deletion because
     * Undo must restore the conversation with those entries intact.
     *
     * @return Actions to run when the undo message expires or is cancelled.
     */
    fun deleteWithUndo(
        threads: Collection<Thread>,
        onDeleted: (List<Thread>) -> Unit
    ): Pair<() -> Unit, () -> Unit> {
        val batch = threads.filter { it.key !in hidden.value }
        val marks = batch.associate { it.key to it.last.date }
        hidden.update { it + marks }
        val settled = AtomicBoolean(false)
        var fallback: Job? = null
        val commit: () -> Unit = {
            if (settled.compareAndSet(false, true)) {
                fallback?.cancel()
                deletionScope.launch(io) {
                    val deleted = batch.filter { thread ->
                        val ok = thread.threadId > 0 &&
                            suspendRunCatching { MessageStore.deleteThread(app, thread.threadId, upTo = thread.last.date) }
                                .getOrDefault(false)
                        if (ok) MessageNotifications.cancel(app, thread.threadId)
                        ok
                    }
                    Logger.i(TAG, "Conversations deleted with undo: ${deleted.size} of ${batch.size}")
                    withContext(kotlinx.coroutines.Dispatchers.Main) { onDeleted(deleted) }
                    // Remove hidden keys after the list refreshes without these rows, avoiding a brief reappearance.
                    refresh().join()
                    withTimeoutOrNull(REFRESH_WAIT_MS) {
                        state.first { s -> s.threads.none { it.key in marks.keys && it.last.date <= marks.getValue(it.key) } }
                    }
                    hidden.update { it - marks.keys }
                }
            }
        }
        val undo: () -> Unit = {
            if (settled.compareAndSet(false, true)) {
                fallback?.cancel()
                hidden.update { it - marks.keys }
            }
        }
        fallback = deletionScope.launch {
            delay(UNDO_FALLBACK_MS)
            commit()
        }
        return commit to undo
    }
}
