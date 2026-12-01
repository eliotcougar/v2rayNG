package com.v2ray.ang.vm

import android.app.Application
import androidx.lifecycle.viewModelScope
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.handler.AngConfigManager
import com.v2ray.ang.handler.CertificateFingerprintManager
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.ui.mobile.server.ServerUiState
import com.v2ray.ang.util.JsonUtil
import com.v2ray.ang.util.LogUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Loads, validates, saves, and deletes outbound profiles, and fetches CA256 fingerprints.
 */
class ServerViewModel(application: Application) : BaseViewModel(application) {
    internal data class OutboundSaved(val guid: String, val restartService: Boolean) : ViewModelEvent
    internal data class OutboundDeleted(val guid: String) : ViewModelEvent

    fun loadConfig(editGuid: String, serverConfigType: EConfigType): ProfileItem {
        val existingConfig = MmkvManager.decodeServerConfig(editGuid)
        return existingConfig ?: ProfileItem.create(serverConfigType)
    }

    fun validateBasicConfig(state: ServerUiState): Boolean {
        val remarksErr = state.remarks.isBlank()
        val addressErr = state.address.isBlank()
        val portErr = state.configType != EConfigType.HYSTERIA2 && (state.port.toIntOrNull() ?: 0) <= 0

        state.isRemarksError = remarksErr
        state.isAddressError = addressErr
        state.isPortError = portErr

        return !(remarksErr || addressErr || portErr)
    }

    fun validateCommonConfig(state: ServerUiState, config: ProfileItem): Boolean {
        if (config.password.isNullOrBlank()) {
            state.isPasswordError = true
            if (config.configType == EConfigType.VMESS ||
                config.configType == EConfigType.VLESS ||
                config.configType == EConfigType.TROJAN ||
                config.configType == EConfigType.SHADOWSOCKS ||
                config.configType == EConfigType.HYSTERIA2
            ) {
                return false
            }
        }

        if (config.configType == EConfigType.TROJAN && config.security.isNullOrBlank()) {
            toast(R.string.server_lab_stream_security)
            return false
        }
        if (!config.xhttpExtra.isNullOrBlank() && JsonUtil.parseString(config.xhttpExtra) == null) {
            toast(R.string.server_lab_xhttp_extra)
            return false
        }
        if (!config.finalMask.isNullOrBlank() && JsonUtil.parseString(config.finalMask) == null) {
            toast(R.string.server_lab_final_mask)
            return false
        }
        if (!config.xdriveExtra.isNullOrBlank() && JsonUtil.parseString(config.xdriveExtra) == null) {
            toast(R.string.server_lab_xdrive_extra)
            return false
        }
        return true
    }

    fun saveServer(
        editGuid: String,
        isRunning: Boolean,
        subscriptionId: String?,
        state: ServerUiState,
        initialConfig: ProfileItem,
        validateProtocolConfig: (ProfileItem) -> Boolean = { true },
        onSaved: (String, Boolean) -> Unit
    ): Boolean {
        val config = validatedConfig(state, initialConfig, validateProtocolConfig) ?: return false
        val savedGuid = storeProfile(editGuid, subscriptionId, config)
        toastSuccess(R.string.toast_success)
        onSaved(savedGuid, isRunning)
        return true
    }

    fun deleteServer(guid: String, onDeleted: (String) -> Unit): Boolean {
        if (!removeProfile(guid)) {
            toast(R.string.toast_action_not_allowed)
            return false
        }
        onDeleted(guid)
        return true
    }

    internal fun saveOutbound(
        editGuid: String, isRunning: Boolean, subscriptionId: String?, state: ServerUiState, initialConfig: ProfileItem
    ): Boolean {
        if (_isLoading.value) return true
        state.isPasswordError = false
        val config = validatedConfig(state, initialConfig) { profile ->
            val error = normalizeOutboundProtocol(profile)
            if (error != null) toast(error)
            error == null
        } ?: return false
        editOutbound("save", editGuid) {
            val saved = withContext(Dispatchers.IO) { storeProfile(editGuid, subscriptionId, config) }
            toastSuccess(R.string.toast_success)
            _viewModelEvent.send(OutboundSaved(saved, isRunning))
        }
        return true
    }

    internal fun deleteOutbound(guid: String) = editOutbound("delete", guid) {
        if (withContext(Dispatchers.IO) { removeProfile(guid) }) {
            _viewModelEvent.send(OutboundDeleted(guid))
        } else {
            toast(R.string.toast_action_not_allowed)
        }
    }

    private fun editOutbound(operation: String, guid: String, action: suspend () -> Unit) {
        if (_isLoading.value) return
        launchLoading {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LogUtil.e(message = "Outbound editor: $operation failed for profile $guid", throwable = e)
                toastError(R.string.toast_failure)
            }
        }
    }

    private fun validatedConfig(
        state: ServerUiState, initial: ProfileItem, validateProtocol: (ProfileItem) -> Boolean
    ): ProfileItem? {
        if (!validateBasicConfig(state)) return null
        return state.toProfileItem(initial).takeIf { validateCommonConfig(state, it) && validateProtocol(it) }
    }

    private fun storeProfile(guid: String, subscriptionId: String?, config: ProfileItem): String {
        config.description = AngConfigManager.generateDescription(config)
        if (config.subscriptionId.isEmpty() && !subscriptionId.isNullOrEmpty()) config.subscriptionId = subscriptionId
        return MmkvManager.encodeServerConfig(guid, config)
    }

    private fun removeProfile(guid: String): Boolean {
        if (guid.isEmpty() || guid == MmkvManager.getSelectServer()) return false
        MmkvManager.removeServer(guid)
        return true
    }

    fun fetchCertificateFingerprint(temp: ProfileItem, state: ServerUiState) {
        if (state.address.isBlank()) {
            toast(R.string.server_lab_address)
            return
        }
        if (state.configType != EConfigType.HYSTERIA2 && (state.port.toIntOrNull() ?: 0) <= 0) {
            toast(R.string.server_lab_port)
            return
        }

        viewModelScope.launch {
            state.isFetchingCert = true
            try {
                val sha256 = withContext(Dispatchers.IO) {
                    CertificateFingerprintManager.fetchForManualFill(temp)
                }
                if (sha256.isNullOrBlank()) {
                    toast(R.string.toast_fetch_cert_sha256_failed)
                } else {
                    state.pinnedCA256 = sha256
                    toastSuccess(R.string.toast_fetch_cert_sha256_success)
                }
            } finally {
                state.isFetchingCert = false
            }
        }
    }
}

/** Match the protocol rules used by the existing editors without depending on their UI. */
internal fun normalizeOutboundProtocol(profile: ProfileItem): Int? {
    when (profile.configType) {
        EConfigType.HYSTERIA2 -> if (profile.security.isNullOrBlank()) profile.security = AppConfig.TLS
        EConfigType.MASQUE -> {
            val headers = profile.headers
            if (!headers.isNullOrBlank()) {
                val entries = try {
                    JsonUtil.fromJson(headers, JsonObject::class.java)?.entrySet()
                } catch (_: JsonParseException) {
                    null
                }
                if (entries == null || entries.any { !it.value.isJsonPrimitive || !it.value.asJsonPrimitive.isString }) {
                    return R.string.sub_setting_request_headers
                }
            }
            val alpn = profile.alpn.orEmpty().trim().ifEmpty { "h3" }
            if (alpn != "h2" && alpn != "h3") return R.string.server_lab_stream_alpn
            profile.security = AppConfig.TLS
            profile.insecure = false
            profile.alpn = alpn
        }
        else -> Unit
    }
    return null
}
