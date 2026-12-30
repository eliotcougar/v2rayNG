package com.v2ray.ang.vm

import android.app.Application
import android.graphics.Bitmap
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.dto.entities.SubscriptionCache
import com.v2ray.ang.dto.entities.SubscriptionItem
import com.v2ray.ang.extension.moveItem
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.handler.SettingsChangeManager
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.handler.SubscriptionUpdater
import com.v2ray.ang.ui.mobile.compose.ReorderCommand
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.util.QRCodeDecoder
import com.v2ray.ang.util.Utils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal fun subscriptionAutoUpdateChange(
    current: SubscriptionItem?,
    enabled: Boolean,
): SubscriptionItem? = current
    ?.takeIf { it.url.isNotEmpty() && it.autoUpdate != enabled }
    ?.copy(autoUpdate = enabled)

internal fun subscriptionEnabledChange(
    current: SubscriptionItem?,
    enabled: Boolean,
): SubscriptionItem? = current
    ?.takeIf { it.enabled != enabled }
    ?.copy(enabled = enabled)

class SubscriptionsViewModel private constructor(application: Application, loadImmediately: Boolean) : BaseViewModel(application) {
    constructor(application: Application) : this(application, true)

    companion object {
        internal val deferredLoadFactory = viewModelFactory {
            initializer { SubscriptionsViewModel(checkNotNull(this[APPLICATION_KEY]), loadImmediately = false) }
        }
    }

    private val pendingAutoUpdates = mutableSetOf<String>()
    // Ephemeral acknowledgements: completion must not wait for a screen to resume or replay
    // an old result after an edit. Durable subscription state is exposed by subsFlow.
    private val _autoUpdateChanges = MutableSharedFlow<Boolean>()
    internal val autoUpdateChanges = _autoUpdateChanges.asSharedFlow()

    private var qrCodeJob: Job? = null
    private val _qrCode = MutableStateFlow<Bitmap?>(null)
    internal val qrCode = _qrCode.asStateFlow()
    private val subscriptions: MutableList<SubscriptionCache> =
        if (loadImmediately) MmkvManager.decodeSubscriptions().toMutableList() else mutableListOf()

    private val _subsFlow = MutableStateFlow(subscriptions.toList())
    val subsFlow: StateFlow<List<SubscriptionCache>> = _subsFlow.asStateFlow()
    private val storage = Mutex()

    internal fun reloadInBackground() = editStoredList("reload") {
        replaceSubscriptions(withContext(Dispatchers.IO) { MmkvManager.decodeSubscriptions() })
    }

    internal fun setEnabled(subId: String, enabled: Boolean) = editStoredList("set enabled", subId) {
        val updated = withContext(Dispatchers.IO) {
            subscriptionEnabledChange(MmkvManager.decodeSubscription(subId), enabled)?.also {
                MmkvManager.encodeSubscription(subId, it)
            }
        } ?: return@editStoredList
        publishSubscription(subId, updated)
    }

    internal fun moveById(fromId: String, toId: String) = editStoredList("move", fromId) {
        withContext(Dispatchers.IO) {
            moveStored(subscriptions.indexOfFirst { it.guid == fromId }, subscriptions.indexOfFirst { it.guid == toId })
        }
    }

    internal fun removeInBackground(subId: String) = editStoredList("remove", subId) {
        // Deleting the last group can create a replacement Default group.
        if (subscriptions.none { it.guid == subId }) return@editStoredList
        val groups = withContext(Dispatchers.IO) {
            SettingsManager.removeSubscriptionWithDefault(subId)
            SettingsChangeManager.makeSetupGroupTab()
            MmkvManager.decodeSubscriptions()
        }
        replaceSubscriptions(groups)
    }

    private fun editStoredList(operation: String, id: String? = null, edit: suspend () -> Unit) =
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                // An edit queued before an onResume reload must be visible to that reload.
                storage.withLock { edit() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "Subscription list: $operation failed (group=$id)", e)
                toastError(R.string.toast_failure)
            }
        }

    private fun replaceSubscriptions(groups: List<SubscriptionCache>) {
        subscriptions.clear()
        subscriptions.addAll(groups)
        _subsFlow.value = subscriptions.toList()
    }

    private fun publishSubscription(subId: String, item: SubscriptionItem) {
        val index = subscriptions.indexOfFirst { it.guid == subId }
        if (index < 0) return
        subscriptions[index] = SubscriptionCache(subId, item)
        _subsFlow.value = subscriptions.toList()
    }

    internal fun setAutoUpdate(subId: String, enabled: Boolean): Boolean {
        if (!pendingAutoUpdates.add(subId)) return false
        editStoredList("set auto update", subId) {
            val current = withContext(Dispatchers.IO) { MmkvManager.decodeSubscription(subId) }
            val updated = subscriptionAutoUpdateChange(current, enabled) ?: return@editStoredList
            if (enabled && updated.updateInterval < AppConfig.SUBSCRIPTION_MIN_INTERVAL_MINUTES) {
                toastError(R.string.toast_invalid_update_interval)
                return@editStoredList
            }
            withContext(Dispatchers.IO) {
                MmkvManager.encodeSubscription(subId, updated)
                SubscriptionUpdater.syncOne(subId = subId)
            }
            publishSubscription(subId, updated)
            _autoUpdateChanges.emit(enabled)
        }.invokeOnCompletion { pendingAutoUpdates.remove(subId) }
        return true
    }

    internal fun shareQRCode(url: String) {
        dismissQRCode()
        qrCodeJob = viewModelScope.launch {
            val bitmap = withContext(Dispatchers.Default) { QRCodeDecoder.createQRCode(url) }
            if (bitmap == null) toastError(R.string.toast_failure)
            _qrCode.value = bitmap
        }
    }

    fun shareClipboard(url: String) {
        Utils.setClipboard(app, url)
        toastSuccess(R.string.toast_success)
    }

    internal fun dismissQRCode() {
        qrCodeJob?.cancel()
        qrCodeJob = null
        _qrCode.value = null
    }

    fun move(fromPosition: Int, toPosition: Int): Boolean {
        // Drag callbacks need an immediate result. Never save a stale order during a removal.
        if (!storage.tryLock()) return false
        return try {
            moveStored(fromPosition, toPosition)
        } finally {
            storage.unlock()
        }
    }

    private fun moveStored(fromPosition: Int, toPosition: Int): Boolean {
        if (subscriptions.moveItem(fromPosition, toPosition)) {
            MmkvManager.encodeSubsList(subscriptions.mapTo(mutableListOf()) { it.guid })
            SettingsChangeManager.makeSetupGroupTab()
            _subsFlow.value = subscriptions.toList()
            return true
        }
        return false
    }

    internal fun move(subId: String, command: ReorderCommand): Boolean {
        val fromPosition = subscriptions.indexOfFirst { it.guid == subId }
        val toPosition = command.targetIndex(fromPosition, subscriptions.size) ?: return false
        return move(fromPosition, toPosition)
    }

    fun updateSubscriptionsOnly(subId: String? = null) {
        SubscriptionUpdateViewModel(app).updateSubscriptionsOnly(
            subId = subId,
            onLoadingStateChanged = { loading -> setLoading(loading) },
            onUpdated = { reloadInBackground() }
        )
    }
}
