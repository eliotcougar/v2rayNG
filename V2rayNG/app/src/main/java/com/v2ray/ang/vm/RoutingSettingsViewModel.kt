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
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.ui.mobile.compose.ReorderCommand
import com.v2ray.ang.util.HttpUtil
import com.v2ray.ang.util.JsonUtil
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.util.Utils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class RoutingSettingsViewModel(application: Application) : BaseViewModel(application) {
    private companion object {
        // A newly opened list must read after edits accepted by the previous Activity.
        val ruleStorage = Mutex()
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

    suspend fun reload() = updateRulesets("load routing rules") {
        MmkvManager.decodeRoutingRulesetsForEditing().orEmpty()
    }

    suspend fun setEnabled(ruleId: String, enabled: Boolean) = changeRulesets(ruleId) {
        val rule = firstOrNull { it.id == ruleId } ?: return@changeRulesets false
        if (rule.enabled == enabled) return@changeRulesets false
        rule.enabled = enabled
        true
    }

    suspend fun move(fromId: String, toId: String): Boolean = changeRulesets(fromId) {
        moveItem(indexOfFirst { it.id == fromId }, indexOfFirst { it.id == toId })
    }

    internal suspend fun move(ruleId: String, command: ReorderCommand): Boolean = changeRulesets(ruleId) {
        val from = indexOfFirst { it.id == ruleId }
        val to = command.targetIndex(from, size) ?: return@changeRulesets false
        moveItem(from, to)
    }

    suspend fun remove(ruleId: String) = updateRulesets("delete routing rule $ruleId") {
        MmkvManager.removeRoutingRuleset(ruleId)
    }

    internal fun reloadInBackground() {
        if (isLoading.value) return
        launchLoading { reload() }
    }

    internal suspend fun awaitRuleEdits() = ruleStorage.withLock { Unit }

    internal fun setRuleEnabled(id: String, enabled: Boolean) = queueRuleEdit {
        setEnabled(id, enabled)
    }

    internal fun removeRule(id: String) = queueRuleEdit { remove(id) }

    internal fun moveRule(id: String, offset: Int) = queueRuleEdit {
        changeRulesets(id) {
            val from = indexOfFirst { it.id == id }
            moveItem(from, from + offset)
        }
    }

    private fun queueRuleEdit(edit: suspend () -> Unit) {
        if (isLoading.value) return
        // Reserve the shared storage lock in key-event order, including when Back closes the list.
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) { edit() }
        }
    }

    fun importPredefined(type: RoutingType) {
        if (isLoading.value) return
        launchLoading {
            try {
                val saved = withContext(Dispatchers.IO) {
                    SettingsManager.resetRoutingRulesetsFromPresets(app, type)
                }
                finishImport(saved)
            } catch (e: CancellationException) {
                throw e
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

    private suspend fun changeRulesets(ruleId: String, change: MutableList<RulesetItem>.() -> Boolean) =
        updateRulesets("edit routing rule $ruleId") { MmkvManager.changeRoutingRulesets(change) }

    private suspend fun updateRulesets(operation: String, load: () -> List<RulesetItem>?): Boolean = ruleStorage.withLock {
        val saved = try {
            withContext(Dispatchers.IO) { load() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to $operation", e)
            toastError(R.string.toast_failure)
            return@withLock false
        } ?: return@withLock false
        _rulesetsFlow.value = saved
        true
    }

    fun importRulesets(content: String?) {
        if (isLoading.value) return
        launchLoading {
            if (content.isNullOrBlank()) {
                toastError(R.string.toast_failure)
                return@launchLoading
            }

            val result = withContext(Dispatchers.IO) {
                var realContent = content.trim()
                if (URLUtil.isNetworkUrl(realContent)) {
                    val fetched = HttpUtil.getUrlContent(UrlContentRequest(url = realContent, timeout = 10000))
                    if (fetched.isNullOrEmpty()) {
                        ensureActive()
                        val proxyUsername = SettingsManager.getSocksUsername()
                        val proxyPassword = SettingsManager.getSocksPassword()
                        val httpPort = SettingsManager.getHttpPort()
                        realContent = HttpUtil.getUrlContent(
                            UrlContentRequest(
                                url = realContent,
                                timeout = 10000,
                                httpPort = httpPort,
                                proxyUsername = proxyUsername,
                                proxyPassword = proxyPassword
                            )
                        ).orEmpty()
                    } else {
                        realContent = fetched
                    }
                }

                // A blocking download can finish after the user leaves Routing Settings.
                ensureActive()
                SettingsManager.resetRoutingRulesets(realContent)
            }

            finishImport(result)
        }
    }

    private fun finishImport(saved: List<RulesetItem>?) {
        if (saved == null) {
            toastError(R.string.toast_failure)
            return
        }
        _rulesetsFlow.value = saved
        toastSuccess(R.string.toast_success)
    }
}

internal fun List<RulesetItem>.editableRulePosition(id: String, loading: Boolean): Int =
    if (loading) -1 else indexOfFirst { it.id == id }
