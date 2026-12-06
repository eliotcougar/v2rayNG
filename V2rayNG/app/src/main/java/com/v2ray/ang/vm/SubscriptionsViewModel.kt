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
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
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

class SubscriptionsViewModel private constructor(
    application: Application,
    private val ioDispatcher: CoroutineDispatcher,
    loadImmediately: Boolean,
) : BaseViewModel(application) {
    @JvmOverloads
    constructor(application: Application, ioDispatcher: CoroutineDispatcher = Dispatchers.IO) :
        this(application, ioDispatcher, true)

    companion object {
        internal val deferredLoadFactory = viewModelFactory {
            initializer { SubscriptionsViewModel(checkNotNull(this[APPLICATION_KEY]), Dispatchers.IO, false) }
        }
    }

    internal fun reloadInBackground() = reload()

    internal fun setEnabled(subId: String, enabled: Boolean) {
        val current = _subsFlow.value.firstOrNull { it.guid == subId }?.subscription ?: return
        update(subId, current.copy(enabled = enabled))
    }

    internal fun moveById(fromId: String, toId: String) {
        val current = _subsFlow.value
        move(current.indexOfFirst { it.guid == fromId }, current.indexOfFirst { it.guid == toId })
    }

    internal fun removeInBackground(subId: String) = remove(subId)

    private val pendingAutoUpdates = mutableSetOf<String>()
    private val _autoUpdateChanges = MutableSharedFlow<Boolean>()
    internal val autoUpdateChanges = _autoUpdateChanges.asSharedFlow()

    private var qrCodeJob: Job? = null
    private val _qrCode = MutableStateFlow<Bitmap?>(null)
    internal val qrCode = _qrCode.asStateFlow()
    private val _subsFlow = MutableStateFlow<List<SubscriptionCache>>(emptyList())
    val subsFlow: StateFlow<List<SubscriptionCache>> = _subsFlow.asStateFlow()
    private var orderPersistenceJob: Job? = null
    private var reloadJob: Job? = null

    init {
        if (loadImmediately) reload()
    }

    fun reload(): Job {
        reloadJob?.cancel()
        reloadJob = viewModelScope.launch {
            orderPersistenceJob?.join()
            val observedOrderJob = orderPersistenceJob
            val persisted = withContext(ioDispatcher) { MmkvManager.decodeSubscriptions() }
            if (orderPersistenceJob === observedOrderJob) _subsFlow.value = persisted
        }
        return checkNotNull(reloadJob)
    }

    fun remove(subId: String) = launchLoading {
            val result = withContext(ioDispatcher) {
                SettingsManager.removeSubscriptionWithDefault(subId)
            }
            if (result == SettingsManager.SubscriptionRemovalResult.FAILED) {
                toastError(R.string.toast_failure)
                return@launchLoading
            }

            reload()
            SettingsChangeManager.makeSetupGroupTab()
            if (result == SettingsManager.SubscriptionRemovalResult.REMOVED_WITHOUT_DEFAULT) {
                toastError(R.string.toast_failure)
            }
        }

    fun update(subId: String, item: SubscriptionItem) {
        val expected = _subsFlow.value
            .firstOrNull { it.guid == subId }
            ?.subscription
            ?.copy()
            ?: return
        launchLoading {
            val saved = withContext(ioDispatcher) {
                MmkvManager.updateSubscription(subId, expected, item)
            }
            if (!saved) toastError(R.string.toast_failure)
            reload()
        }
    }

    internal fun setAutoUpdate(subId: String, enabled: Boolean): Boolean {
        if (!pendingAutoUpdates.add(subId)) return false
        viewModelScope.launch {
            try {
                val current = withContext(Dispatchers.IO) {
                    MmkvManager.decodeSubscription(subId)
                }
                val updated = subscriptionAutoUpdateChange(current, enabled) ?: return@launch
                if (enabled && updated.updateInterval < AppConfig.SUBSCRIPTION_MIN_INTERVAL_MINUTES) {
                    toastError(R.string.toast_invalid_update_interval)
                    return@launch
                }
                val saved = withContext(ioDispatcher) {
                    MmkvManager.updateSubscription(subId, checkNotNull(current), updated).also {
                        if (it) SubscriptionUpdater.syncOne(subId = subId)
                    }
                }
                reload()
                if (!saved) {
                    toastError(R.string.toast_failure)
                    return@launch
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "Subscription periodic update change failed: $subId", e)
                toastError(R.string.toast_failure)
                return@launch
            } finally {
                pendingAutoUpdates.remove(subId)
            }
            _autoUpdateChanges.emit(enabled)
        }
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

    fun move(fromPosition: Int, toPosition: Int, onSaved: () -> Unit = {}): Boolean {
        val subscriptions = _subsFlow.value.toMutableList()
        if (!subscriptions.moveItem(fromPosition, toPosition)) return false

        _subsFlow.value = subscriptions
        val previous = orderPersistenceJob
        orderPersistenceJob = viewModelScope.launch {
            previous?.join()
            val saved = withContext(ioDispatcher) {
                MmkvManager.reorderSubscriptions(subscriptions.map { it.guid })
            }
            if (saved) {
                SettingsChangeManager.makeSetupGroupTab()
                onSaved()
            } else {
                toastError(R.string.toast_failure)
            }
            val thisJob = currentCoroutineContext()[Job]
            if (orderPersistenceJob === thisJob) {
                orderPersistenceJob = null
                reload()
            }
        }
        return false
    }

    internal fun move(subId: String, command: ReorderCommand, onSaved: () -> Unit): Boolean {
        val subscriptions = _subsFlow.value
        val fromPosition = subscriptions.indexOfFirst { it.guid == subId }
        val toPosition = command.targetIndex(fromPosition, subscriptions.size) ?: return false
        return move(fromPosition, toPosition, onSaved)
    }

    fun updateSubscriptionsOnly(subId: String? = null) {
        SubscriptionUpdateViewModel(app).updateSubscriptionsOnly(
            subId = subId,
            onLoadingStateChanged = { loading -> setLoading(loading) },
            onUpdated = { reload() }
        )
    }
}
