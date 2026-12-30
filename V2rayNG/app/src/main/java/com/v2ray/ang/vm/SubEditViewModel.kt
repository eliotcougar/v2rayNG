package com.v2ray.ang.vm

import android.app.Application
import android.text.TextUtils
import androidx.lifecycle.viewModelScope
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.dto.entities.SubscriptionItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.handler.SettingsChangeManager
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.handler.SubscriptionUpdater
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.util.Utils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class SubscriptionEditError { Url, Interval }

internal fun SubscriptionItem.invalidSettings(): SubscriptionEditError? = when {
    url.isNotEmpty() && (!Utils.isValidUrl(url) || (!allowInsecureUrl && !Utils.isValidSubUrl(url))) -> SubscriptionEditError.Url
    autoUpdate && updateInterval < AppConfig.SUBSCRIPTION_MIN_INTERVAL_MINUTES -> SubscriptionEditError.Interval
    else -> null
}

internal fun SubscriptionItem.withSubscriptionMetadata(current: SubscriptionItem): SubscriptionItem =
    copy(addedTime = current.addedTime, lastUpdated = current.lastUpdated, usageInfo = current.usageInfo)

class SubEditViewModel(application: Application) : BaseViewModel(application) {

    sealed interface SubEditViewModelEvent : ViewModelEvent {
        object SaveSuccess : SubEditViewModelEvent
        object DeleteSuccess : SubEditViewModelEvent
    }

    fun getProfileSuggestions(): List<String> {
        return SettingsManager.getProfileRemarks(
            excludeConfigTypes = setOf(
                EConfigType.CUSTOM,
                EConfigType.CUSTOM_OUTBOUND,
                EConfigType.POLICYGROUP,
                EConfigType.PROXYCHAIN,
            )
        )
    }

    fun loadSubscription(subId: String): SubscriptionItem {
        return MmkvManager.decodeSubscription(subId) ?: SubscriptionItem()
    }

    fun saveSubscription(editSubId: String, subItem: SubscriptionItem, expected: SubscriptionItem? = null) {
        if (TextUtils.isEmpty(subItem.remarks) || subItem.invalidSettings() != null) return
        if (isLoading.value) return
        launchLoading {
            val savedId = withContext(Dispatchers.IO) {
                val original = expected ?: MmkvManager.decodeSubscription(editSubId)
                val id = if (editSubId.isEmpty()) {
                    MmkvManager.encodeSubscription(editSubId, subItem)
                } else if (original != null && MmkvManager.updateSubscription(editSubId, original, subItem)) {
                    editSubId
                } else {
                    null
                }
                id?.also { SubscriptionUpdater.syncOne(subId = it) }
            }
            if (savedId == null) {
                toastError(R.string.toast_failure)
                return@launchLoading
            }
            SettingsChangeManager.makeSetupGroupTab()
            toastSuccess(R.string.toast_success)
            _viewModelEvent.send(SubEditViewModelEvent.SaveSuccess)
        }
    }

    fun deleteSubscription(editSubId: String) {
        if (editSubId.isNotEmpty()) {
            viewModelScope.launch(Dispatchers.IO) {
                val result = SettingsManager.removeSubscriptionWithDefault(editSubId)
                if (result != SettingsManager.SubscriptionRemovalResult.REMOVED) {
                    toastError(R.string.toast_failure)
                }
                if (result == SettingsManager.SubscriptionRemovalResult.FAILED) return@launch
                SettingsChangeManager.makeSetupGroupTab()
                _viewModelEvent.send(SubEditViewModelEvent.DeleteSuccess)
            }
        }
    }

    internal fun saveSubscriptionWithCurrentMetadata(id: String, item: SubscriptionItem) {
        // The atomic update preserves any metadata refreshed while the editor was open.
        saveSubscription(id, item)
    }
}
