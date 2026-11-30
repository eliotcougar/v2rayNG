package com.v2ray.ang.vm

import android.app.Application
import com.google.gson.JsonElement
import com.google.gson.JsonParseException
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.fmt.CustomFmt
import com.v2ray.ang.fmt.CustomOutboundFmt
import com.v2ray.ang.handler.AngConfigManager
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.util.JsonUtil
import com.v2ray.ang.util.LogUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

internal data class CustomEditorSource(val type: EConfigType, val remarks: String, val raw: String, val isRunning: Boolean)

internal enum class CustomEditorResult { Saved, Deleted }

internal class CustomEditorViewModel(application: Application) : BaseViewModel(application) {
    private val _source = MutableStateFlow<CustomEditorSource?>(null)
    val source = _source.asStateFlow()

    private val _result = MutableStateFlow<CustomEditorResult?>(null)
    val result = _result.asStateFlow()

    fun load(guid: String, isRunning: Boolean) {
        if (_source.value != null) return
        operate("load", guid) {
            _source.value = withContext(Dispatchers.IO) {
                val profile = MmkvManager.decodeServerConfig(guid) ?: return@withContext null
                if (profile.configType != EConfigType.CUSTOM && profile.configType != EConfigType.CUSTOM_OUTBOUND) return@withContext null
                CustomEditorSource(profile.configType, profile.remarks, MmkvManager.decodeServerRaw(guid).orEmpty(),
                    isRunning && guid == MmkvManager.getSelectServer())
            }
            if (_source.value == null) toastError(R.string.toast_failure)
        }
    }

    fun save(guid: String, remarks: String, content: String) {
        val source = _source.value ?: return
        if (remarks.isBlank()) return
        operate("save", guid) {
            val draft = try {
                withContext(Dispatchers.Default) { parseCustomEditorDraft(source.type, content) }
            } catch (error: JsonParseException) {
                // An exception message can include a JSON path with user data; do not log it.
                LogUtil.e(AppConfig.TAG, "Custom editor: invalid JSON (${error.javaClass.simpleName}, guid=$guid)")
                null
            }
            if (draft == null) {
                toast(R.string.toast_malformed_json)
                return@operate
            }
            val (parsed, raw) = draft
            val saved = withContext(Dispatchers.IO) {
                MmkvManager.updateCustomServer(guid, source.type, raw) { config ->
                    config.remarks = remarks
                    config.server = parsed.server
                    config.serverPort = parsed.serverPort
                    config.description = AngConfigManager.generateDescription(config)
                }
            }
            if (saved) {
                toastSuccess(R.string.toast_success)
                _result.value = CustomEditorResult.Saved
            } else toastError(R.string.toast_failure)
        }
    }

    fun delete(guid: String) {
        operate("delete", guid) {
            val removed = withContext(Dispatchers.IO) {
                if (guid.isBlank() || guid == MmkvManager.getSelectServer()) false
                else {
                    MmkvManager.removeServer(guid)
                    true
                }
            }
            if (removed) _result.value = CustomEditorResult.Deleted else toast(R.string.toast_action_not_allowed)
        }
    }

    private fun operate(operation: String, guid: String, block: suspend () -> Unit) {
        if (isLoading.value || _result.value != null) return
        launchLoading {
            try {
                block()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                LogUtil.e(AppConfig.TAG, "Custom editor: $operation failed (guid=$guid)", error)
                toastError(R.string.toast_failure)
            }
        }
    }
}

internal fun parseCustomEditorDraft(type: EConfigType, content: String): Pair<ProfileItem, String>? {
    if (type != EConfigType.CUSTOM && type != EConfigType.CUSTOM_OUTBOUND) return null
    if (JsonUtil.fromJson(content, JsonElement::class.java)?.isJsonObject != true) return null
    return if (type == EConfigType.CUSTOM_OUTBOUND) CustomOutboundFmt.parse(content) else CustomFmt.parse(content) to content
}
