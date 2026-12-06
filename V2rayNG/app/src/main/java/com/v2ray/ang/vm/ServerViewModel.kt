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

internal data class OutboundFieldErrors(
    val remarks: Boolean = false,
    val address: Boolean = false,
    val port: Boolean = false,
    val password: Boolean = false
) {
    val any: Boolean get() = remarks || address || port || password
}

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
        val errors = basicOutboundErrors(state.configType, state.remarks, state.address, state.port)
        state.isRemarksError = errors.remarks
        state.isAddressError = errors.address
        state.isPortError = errors.port
        return !errors.any
    }

    fun validateCommonConfig(state: ServerUiState, config: ProfileItem): Boolean {
        if (config.password.isNullOrBlank()) state.isPasswordError = true
        if (missingRequiredPassword(config)) return false
        val error = outboundConfigError(config)
        if (error != null) toast(error)
        return error == null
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
        val savedGuid = storeProfile(editGuid, subscriptionId, config) ?: run {
            toastError(R.string.toast_failure)
            return false
        }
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
        editGuid: String, isRunning: Boolean, subscriptionId: String?, config: ProfileItem
    ): OutboundFieldErrors? {
        if (_isLoading.value) return null
        val errors = basicOutboundErrors(config.configType, config.remarks, config.server.orEmpty(), config.serverPort.orEmpty())
        if (errors.any) return errors
        if (missingRequiredPassword(config)) return errors.copy(password = true)
        val error = outboundConfigError(config) ?: normalizeOutboundProtocol(config)
        if (error != null) {
            toast(error)
            return null
        }
        editOutbound("save", editGuid) {
            val saved = withContext(Dispatchers.IO) { storeProfile(editGuid, subscriptionId, config) }
            if (saved == null) {
                toastError(R.string.toast_failure)
                return@editOutbound
            }
            toastSuccess(R.string.toast_success)
            _viewModelEvent.send(OutboundSaved(saved, isRunning))
        }
        return null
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

    private fun storeProfile(guid: String, subscriptionId: String?, config: ProfileItem): String? {
        config.description = AngConfigManager.generateDescription(config)
        if (config.subscriptionId.isEmpty() && !subscriptionId.isNullOrEmpty()) config.subscriptionId = subscriptionId
        return MmkvManager.encodeServerConfig(guid, config)
    }

    private fun removeProfile(guid: String): Boolean {
        if (guid.isEmpty() || guid == MmkvManager.getSelectServer()) return false
        return MmkvManager.removeServer(guid)
    }

    fun fetchCertificateFingerprint(temp: ProfileItem, state: ServerUiState) {
        fetchFingerprint(temp, state.configType, state.address, state.port, { state.isFetchingCert = it }, { state.pinnedCA256 = it })
    }

    internal fun fetchOutboundFingerprint(config: ProfileItem, onFetching: (Boolean) -> Unit, onFetched: (String) -> Unit) {
        fetchFingerprint(config, config.configType, config.server.orEmpty(), config.serverPort.orEmpty(), onFetching, onFetched)
    }

    private fun fetchFingerprint(
        profile: ProfileItem, type: EConfigType, address: String, port: String, onFetching: (Boolean) -> Unit, onFetched: (String) -> Unit
    ) {
        if (address.isBlank()) {
            toast(R.string.server_lab_address)
            return
        }
        if (invalidOutboundPort(type, port)) {
            toast(R.string.server_lab_port)
            return
        }

        viewModelScope.launch {
            onFetching(true)
            try {
                val sha256 = withContext(Dispatchers.IO) {
                    CertificateFingerprintManager.fetchForManualFill(profile)
                }
                if (sha256.isNullOrBlank()) {
                    toast(R.string.toast_fetch_cert_sha256_failed)
                } else {
                    onFetched(sha256)
                    toastSuccess(R.string.toast_fetch_cert_sha256_success)
                }
            } finally {
                onFetching(false)
            }
        }
    }
}

internal fun basicOutboundErrors(type: EConfigType, remarks: String, address: String, port: String) =
    OutboundFieldErrors(remarks = remarks.isBlank(), address = address.isBlank(), port = invalidOutboundPort(type, port))

private fun invalidOutboundPort(type: EConfigType, port: String) =
    type != EConfigType.HYSTERIA2 && (port.toIntOrNull() ?: 0) <= 0

internal fun missingRequiredPassword(profile: ProfileItem): Boolean = profile.password.isNullOrBlank() && when (profile.configType) {
    EConfigType.VMESS, EConfigType.VLESS, EConfigType.TROJAN, EConfigType.SHADOWSOCKS, EConfigType.HYSTERIA2 -> true
    else -> false
}

internal fun outboundConfigError(profile: ProfileItem): Int? = when {
    profile.configType == EConfigType.TROJAN && profile.security.isNullOrBlank() -> R.string.server_lab_stream_security
    !profile.xhttpExtra.isNullOrBlank() && JsonUtil.parseString(profile.xhttpExtra) == null -> R.string.server_lab_xhttp_extra
    !profile.finalMask.isNullOrBlank() && JsonUtil.parseString(profile.finalMask) == null -> R.string.server_lab_final_mask
    !profile.xdriveExtra.isNullOrBlank() && JsonUtil.parseString(profile.xdriveExtra) == null -> R.string.server_lab_xdrive_extra
    else -> null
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
