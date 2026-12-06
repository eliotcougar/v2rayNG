package com.v2ray.ang.vm

import android.app.Application
import android.webkit.URLUtil
import androidx.lifecycle.viewModelScope
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.dto.UrlContentRequest
import com.v2ray.ang.dto.entities.RulesetItem
import com.v2ray.ang.enums.RoutingType
import com.v2ray.ang.extension.moveItem
import com.v2ray.ang.handler.CoreDownloadManager
import com.v2ray.ang.handler.CoreFetchResult
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.ui.mobile.compose.ReorderCommand
import com.v2ray.ang.util.HttpUtil
import com.v2ray.ang.util.JsonUtil
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.util.Utils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class RoutingSettingsViewModel(application: Application) : BaseViewModel(application) {
    private companion object {
        val changes = Mutex()
    }

    internal fun reloadInBackground() {
        if (!isLoading.value) launchLoading { reload() }
    }

    internal suspend fun awaitRuleEdits() = changes.withLock { Unit }

    internal fun setRuleEnabled(id: String, enabled: Boolean) = enqueueEdit { setEnabled(id, enabled) }

    internal fun removeRule(id: String) = enqueueEdit { remove(id) }

    internal fun moveRule(id: String, offset: Int) = enqueueEdit {
        changeRulesets {
            val from = indexOfFirst { it.id == id }
            moveItem(from, from + offset)
        }
    }

    private fun enqueueEdit(edit: suspend () -> Unit) {
        if (isLoading.value) return
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) { edit() }
        }
    }

    private val _rulesetsFlow = MutableStateFlow<List<RulesetItem>>(emptyList())
    val rulesetsFlow: StateFlow<List<RulesetItem>> = _rulesetsFlow.asStateFlow()

    private val _domainStrategy = MutableStateFlow(loadDomainStrategy())
    val domainStrategy: StateFlow<String> = _domainStrategy.asStateFlow()

    private fun loadDomainStrategy(): String =
        MmkvManager.decodeSettingsString(AppConfig.PREF_ROUTING_DOMAIN_STRATEGY)
            ?: localizedContext.resources.getStringArray(R.array.routing_domain_strategy).first()

    fun setDomainStrategy(value: String) {
        MmkvManager.encodeSettings(AppConfig.PREF_ROUTING_DOMAIN_STRATEGY, value)
        _domainStrategy.value = value
    }

    fun getAll(): List<RulesetItem> = _rulesetsFlow.value

    suspend fun reload() = changes.withLock {
        _rulesetsFlow.value = withContext(Dispatchers.IO) {
            MmkvManager.decodeRoutingRulesetsForEditing().orEmpty()
        }
    }

    suspend fun setEnabled(ruleId: String, enabled: Boolean) = changeRulesets {
        val rule = firstOrNull { it.id == ruleId } ?: return@changeRulesets false
        if (rule.enabled == enabled) return@changeRulesets false
        rule.enabled = enabled
        true
    }

    suspend fun move(fromId: String, toId: String): Boolean = changeRulesets {
        moveItem(indexOfFirst { it.id == fromId }, indexOfFirst { it.id == toId })
    }

    internal suspend fun move(ruleId: String, command: ReorderCommand): Boolean = changeRulesets {
        val from = indexOfFirst { it.id == ruleId }
        val to = command.targetIndex(from, size) ?: return@changeRulesets false
        moveItem(from, to)
    }

    suspend fun remove(ruleId: String) = changes.withLock {
        _rulesetsFlow.value = withContext(Dispatchers.IO) {
            MmkvManager.removeRoutingRuleset(ruleId)
        }
    }

    fun importPredefined(type: RoutingType) {
        launchLoading {
            try {
                val restored = withContext(Dispatchers.IO) {
                    SettingsManager.resetRoutingRulesetsFromPresets(app, type)
                }
                if (restored) {
                    reload()
                    toastSuccess(R.string.toast_success)
                } else {
                    toastError(R.string.toast_failure)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "Failed to import predefined ruleset", e)
                toastError(R.string.toast_failure)
            }
        }
    }

    fun importFromClipboard() {
        val clipboard = try {
            Utils.getClipboard(app)
        } catch (e: Exception) {
            toastError(R.string.toast_failure)
            return
        }
        importRulesets(clipboard)
    }

    fun exportToClipboard() {
        val rulesetList = MmkvManager.decodeRoutingRulesets()
        if (rulesetList.isNullOrEmpty()) {
            toastError(R.string.toast_failure)
        } else {
            Utils.setClipboard(app, JsonUtil.toJson(rulesetList))
            toastSuccess(R.string.toast_success)
        }
    }

    private suspend fun changeRulesets(change: MutableList<RulesetItem>.() -> Boolean): Boolean = changes.withLock {
        val saved = withContext(Dispatchers.IO) { MmkvManager.changeRoutingRulesets(change) }
            ?: return@withLock false
        _rulesetsFlow.value = saved
        true
    }

    fun importRulesets(content: String?) {
        launchLoading {
            if (content.isNullOrBlank()) {
                toastError(R.string.toast_failure)
                return@launchLoading
            }

            val result = withContext(Dispatchers.IO) {
                val rulesetContent = resolveRulesetImportContent(content, coreFetch = { request ->
                    CoreDownloadManager.fetchText(app, request, includeDefaultUserAgent = false)
                })
                ensureActive()
                SettingsManager.resetRoutingRulesets(rulesetContent)
            }

            if (result) {
                reload()
                toastSuccess(R.string.toast_success)
            } else {
                toastError(R.string.toast_failure)
            }
        }
    }
}

internal fun resolveRulesetImportContent(
    content: String,
    coreFetch: (UrlContentRequest) -> CoreFetchResult<String>,
    isNetworkUrl: (String) -> Boolean = URLUtil::isNetworkUrl,
    directFetch: (UrlContentRequest) -> String? = HttpUtil::getUrlContent,
    proxyFetch: (UrlContentRequest) -> String? = { request ->
        HttpUtil.getUrlContent(
            request.copy(
                httpPort = SettingsManager.getHttpPort(),
                proxyUsername = SettingsManager.getSocksUsername(),
                proxyPassword = SettingsManager.getSocksPassword(),
            )
        )
    },
): String? {
    val trimmedContent = content.trim()
    if (!isNetworkUrl(trimmedContent)) return trimmedContent

    val request = UrlContentRequest(url = trimmedContent, timeout = 10_000)
    return when (val result = coreFetch(request)) {
        is CoreFetchResult.Success -> result.value
        CoreFetchResult.NotApplicable -> directFetch(request).takeUnless { it.isNullOrEmpty() }
            ?: proxyFetch(request)
        // Like subscription imports, keep eligible user-provided URLs on the core path.
        CoreFetchResult.Unavailable, CoreFetchResult.Failed -> null
    }
}
internal fun List<RulesetItem>.editableRulePosition(id: String, loading: Boolean): Int =
    if (loading) -1 else indexOfFirst { it.id == id }
