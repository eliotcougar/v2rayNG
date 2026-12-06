package com.v2ray.ang.vm

import android.app.Application
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.extension.isComplexType
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.util.LogUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

internal data class GroupEditorSource(
    val profile: ProfileItem?,
    val subscriptions: List<Pair<String, String>>,
    val simpleProfileRemarks: List<String>,
    val isRunning: Boolean
)

internal data class PolicyGroupDraft(
    val remarks: String,
    val filter: String,
    val type: Int,
    val subscriptionId: String?,
    val testOutbounds: Boolean,
    val fallback: String
)

internal data class GroupEditorResult(val guid: String, val deleted: Boolean = false)

internal class GroupEditorViewModel(application: Application) : BaseViewModel(application) {
    private val _source = MutableStateFlow<GroupEditorSource?>(null)
    val source = _source.asStateFlow()

    private val _result = MutableStateFlow<GroupEditorResult?>(null)
    val result = _result.asStateFlow()

    fun load(guid: String, type: EConfigType, isRunning: Boolean) {
        if (_source.value != null) return
        runOperation("load", guid) {
            _source.value = withContext(Dispatchers.IO) {
                val subscriptions = if (type == EConfigType.POLICYGROUP) {
                    MmkvManager.decodeSubscriptions().map { it.guid to it.subscription.remarks.ifBlank { it.guid } }
                } else emptyList()
                GroupEditorSource(
                    profile = MmkvManager.decodeServerConfig(guid),
                    subscriptions = subscriptions,
                    simpleProfileRemarks = readSelectableRemarks(),
                    isRunning = isRunning && guid.isNotEmpty() && guid == MmkvManager.getSelectServer()
                )
            }
        }
    }

    fun savePolicyGroup(guid: String, targetGroupId: String?, draft: PolicyGroupDraft) {
        if (draft.remarks.isBlank()) return
        val typeLabel = localizedContext.resources.getStringArray(R.array.policy_group_type).getOrNull(draft.type).orEmpty()
        val groupLabel = _source.value?.subscriptions?.firstOrNull { it.first == draft.subscriptionId }?.second
            ?: getString(R.string.filter_config_all)
        runOperation("save policy group", guid) {
            val savedGuid = withContext(Dispatchers.IO) {
                saveProfile(guid, EConfigType.POLICYGROUP, targetGroupId) {
                    remarks = draft.remarks.trim()
                    policyGroupFilter = draft.filter.trim()
                    policyGroupType = draft.type.toString()
                    policyGroupSubscriptionId = draft.subscriptionId
                    policyGroupTestOutbounds = draft.testOutbounds
                    policyGroupFallbackTag = draft.fallback.trim().ifEmpty { null }
                    description = "$typeLabel - $groupLabel - $policyGroupFilter"
                }
            }
            toastSuccess(R.string.toast_success)
            _result.value = GroupEditorResult(savedGuid)
        }
    }

    fun saveProxyChain(guid: String, targetGroupId: String?, remarks: String, members: List<String>) {
        if (remarks.isBlank()) return
        val chain = members.map(String::trim)
        if (chain.any(String::isEmpty)) {
            toast(R.string.server_proxy_chain_members_unselected)
            return
        }
        if (chain.size < 2) {
            toast(R.string.server_proxy_chain_members_insufficient)
            return
        }

        runOperation("save proxy chain", guid) {
            val invalid = withContext(Dispatchers.IO) {
                val selectable = readSelectableRemarks().toHashSet()
                chain.distinct().filterNot(selectable::contains)
            }
            if (invalid.isNotEmpty()) {
                toast(getString(R.string.server_proxy_chain_members_invalid, invalid.joinToString(", ")))
                return@runOperation
            }

            val savedGuid = withContext(Dispatchers.IO) {
                saveProfile(guid, EConfigType.PROXYCHAIN, targetGroupId) {
                    this.remarks = remarks.trim()
                    proxyChainProfileList = chain
                    description = chain.joinToString(" → ")
                }
            }
            toastSuccess(R.string.toast_success)
            _result.value = GroupEditorResult(savedGuid)
        }
    }

    fun delete(guid: String) {
        runOperation("delete", guid) {
            val deleted = withContext(Dispatchers.IO) {
                if (guid.isBlank() || guid == MmkvManager.getSelectServer()) false
                else {
                    check(MmkvManager.removeServer(guid)) { "Could not remove profile $guid" }
                    true
                }
            }
            if (deleted) _result.value = GroupEditorResult(guid, deleted = true) else toast(R.string.toast_action_not_allowed)
        }
    }

    private fun readSelectableRemarks(): List<String> =
        selectableGroupRemarks(MmkvManager.decodeAllServerList().asSequence().mapNotNull(MmkvManager::decodeServerConfig))

    private fun saveProfile(guid: String, type: EConfigType, targetGroupId: String?, update: ProfileItem.() -> Unit): String {
        val config = MmkvManager.decodeServerConfig(guid) ?: ProfileItem.create(type)
        config.update()
        if (config.subscriptionId.isEmpty() && !targetGroupId.isNullOrEmpty()) config.subscriptionId = targetGroupId
        return checkNotNull(MmkvManager.encodeServerConfig(guid, config)) { "Could not save profile $guid" }
    }

    private fun runOperation(operation: String, guid: String, action: suspend () -> Unit) {
        if (isLoading.value || _result.value != null) return
        launchLoading {
            try {
                action()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                LogUtil.e(AppConfig.TAG, "Group editor: $operation failed (guid=$guid)", error)
                toastError(R.string.toast_failure)
            }
        }
    }
}

internal fun selectableGroupRemarks(profiles: Sequence<ProfileItem>): List<String> {
    // Core resolves the first exact match. A later simple profile must not shadow
    // an earlier complex profile, but the same valid name can occur at several hops.
    return profiles
        .filter { it.remarks.isNotBlank() && it.remarks == it.remarks.trim() }
        .distinctBy { it.remarks }
        .filterNot { it.configType.isComplexType() }
        .map { it.remarks }
        .toList()
}
