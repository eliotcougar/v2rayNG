package com.v2ray.ang.vm

import android.app.Application
import androidx.lifecycle.viewModelScope
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.dto.entities.RulesetItem
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.util.LogUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

class RoutingEditViewModel(application: Application) : BaseViewModel(application) {

    private val _ruleEditor = MutableStateFlow(RoutingRuleEditorState())
    internal val ruleEditor = _ruleEditor.asStateFlow()
    private var loadedRule = false

    sealed interface RoutingEditViewModelEvent : ViewModelEvent {
        object SaveSuccess : RoutingEditViewModelEvent
        object DeleteSuccess : RoutingEditViewModelEvent
    }

    fun getRoutingRuleset(position: Int): RulesetItem? {
        return SettingsManager.getRoutingRuleset(position)
    }

    fun getOutboundSuggestions(): List<String> {
        return SettingsManager.getProfileRemarks()
    }

    fun canUseProcessRouting(): Boolean {
        return SettingsManager.canUseProcessRouting()
    }

    internal fun loadRule(id: String?) {
        if (loadedRule) return
        loadedRule = true
        editRule("load", id) {
            val initial = id?.let { wanted ->
                checkNotNull(MmkvManager.decodeRoutingRulesets()?.singleOrNull { it.id == wanted })
            }
            val tags = (AppConfig.BUILTIN_OUTBOUND_TAGS + getOutboundSuggestions()).distinct()
            copy(form = RoutingRuleForm(initial, canUseProcessRouting(), tags))
        }
    }

    internal fun saveRule(input: RoutingRuleInput) {
        val state = _ruleEditor.value
        val form = state.form ?: return
        if (state.busy || state.finished) return
        if (input.remarks.isBlank()) {
            _ruleEditor.value = state.copy(remarksError = true)
            return
        }
        val id = form.initial?.id
        editRule("save", id) {
            val rules = MmkvManager.decodeRoutingRulesets() ?: mutableListOf()
            val index = id?.let { rules.positionOfRule(it) }
            val current = index?.let(rules::get)
            val draft = input.toRule(current, form.canUseProcess)
            if (index == null) rules.add(0, draft.copy(id = UUID.randomUUID().toString()))
            else rules[index] = draft
            MmkvManager.encodeRoutingRulesets(rules)
            copy(finished = true)
        }
    }

    internal fun removeRule() {
        val id = _ruleEditor.value.form?.initial?.id ?: return
        editRule("delete", id) {
            val rules = checkNotNull(MmkvManager.decodeRoutingRulesets())
            rules.removeAt(rules.positionOfRule(id))
            MmkvManager.encodeRoutingRulesets(rules)
            copy(finished = true)
        }
    }

    private fun editRule(operation: String, id: String?, action: RoutingRuleEditorState.() -> RoutingRuleEditorState) {
        val state = _ruleEditor.value
        if (state.busy || state.finished) return
        val ready = state.copy(remarksError = false, failed = false)
        _ruleEditor.value = ready.copy(busy = true)
        viewModelScope.launch {
            _ruleEditor.value = try {
                withContext(Dispatchers.IO) { ready.action() }.also {
                    if (it.finished) toastSuccess(R.string.toast_success)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "Routing rule editor $operation failed (ruleId=$id)", e)
                toastError(R.string.toast_failure)
                ready.copy(failed = true)
            }
        }
    }

    fun saveRuleset(position: Int, rulesetItem: RulesetItem) {
        if (rulesetItem.remarks.isNullOrEmpty()) {
            return
        }
        if (position < 0 && rulesetItem.id.isEmpty()) {
            rulesetItem.id = UUID.randomUUID().toString()
        }
        SettingsManager.saveRoutingRuleset(position, rulesetItem)
        toastSuccess(R.string.toast_success)
        viewModelScope.launch {
            _viewModelEvent.send(RoutingEditViewModelEvent.SaveSuccess)
        }
    }

    fun deleteRuleset(position: Int) {
        if (position >= 0) {
            viewModelScope.launch(Dispatchers.IO) {
                SettingsManager.removeRoutingRuleset(position)
                _viewModelEvent.send(RoutingEditViewModelEvent.DeleteSuccess)
            }
        }
    }
}

internal data class RoutingRuleForm(val initial: RulesetItem?, val canUseProcess: Boolean, val outboundChoices: List<String>)

internal data class RoutingRuleEditorState(
    val form: RoutingRuleForm? = null,
    val busy: Boolean = false,
    val remarksError: Boolean = false,
    val failed: Boolean = false,
    val finished: Boolean = false
)

internal data class RoutingRuleInput(
    val remarks: String,
    val locked: Boolean,
    val domain: String,
    val ip: String,
    val process: String,
    val port: String,
    val protocol: String,
    val network: String,
    val outboundTag: String
) {
    fun toRule(current: RulesetItem?, canUseProcess: Boolean): RulesetItem =
        (current ?: RulesetItem()).copy(
            remarks = remarks,
            locked = locked,
            domain = domain.parseRoutingEntries().takeIf { it.isNotEmpty() },
            ip = ip.parseRoutingEntries().takeIf { it.isNotEmpty() },
            process = if (canUseProcess) process.parseRoutingEntries().takeIf { it.isNotEmpty() } else current?.process,
            port = port.takeUnless { it.isBlank() },
            protocol = protocol.parseRoutingEntries().takeIf { it.isNotEmpty() },
            network = network.takeUnless { it.isBlank() },
            outboundTag = outboundTag.trim().ifEmpty { AppConfig.TAG_PROXY }
        )
}

internal fun String.parseRoutingEntries(): List<String> = split(',').map(String::trim).filter(String::isNotEmpty)

internal fun List<RulesetItem>.positionOfRule(id: String): Int =
    indices.single { this[it].id == id }
