package com.v2ray.ang.ui.tv.server

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import com.v2ray.ang.AppConfig.DEFAULT_PORT
import com.v2ray.ang.AppConfig.REALITY
import com.v2ray.ang.AppConfig.WIREGUARD_LOCAL_MTU
import com.v2ray.ang.AppConfig.XDRIVE_SERVICE_GOOGLE_DRIVE
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.enums.NetworkType
import com.v2ray.ang.extension.nullIfBlank
import com.v2ray.ang.util.JsonUtil
import com.v2ray.ang.vm.OutboundFieldErrors

/** TV form state; validation and persistence take a profile, not Compose state. */
internal class TvOutboundDraft(initialConfig: ProfileItem) {
    val configType = initialConfig.configType
    var remarks by mutableStateOf(initialConfig.remarks)
    var address by mutableStateOf(initialConfig.server ?: "")
    var port by mutableStateOf(initialConfig.serverPort ?: DEFAULT_PORT.toString())
    var password by mutableStateOf(initialConfig.password ?: "")
    var method by mutableStateOf(initialConfig.method ?: "")
    var flow by mutableStateOf(initialConfig.flow ?: "")
    var encryption by mutableStateOf(initialConfig.method ?: "")
    var username by mutableStateOf(initialConfig.username ?: "")
    var secretKey by mutableStateOf(initialConfig.secretKey ?: "")
    var publicKey by mutableStateOf(initialConfig.publicKey ?: "")
    var preSharedKey by mutableStateOf(initialConfig.preSharedKey ?: "")
    var reserved by mutableStateOf(initialConfig.reserved ?: "0,0,0")
    var localAddress by mutableStateOf(initialConfig.localAddress ?: "")
    var mtu by mutableStateOf(initialConfig.mtu?.toString() ?: WIREGUARD_LOCAL_MTU)
    var remoteDNS by mutableStateOf(initialConfig.remoteDNS ?: "")
    var obfs by mutableStateOf(initialConfig.obfs ?: "")
    var obfsPassword by mutableStateOf(initialConfig.obfsPassword ?: "")
    var minPacketSize by mutableStateOf(initialConfig.minPacketSize ?: "")
    var maxPacketSize by mutableStateOf(initialConfig.maxPacketSize ?: "")
    var portHopping by mutableStateOf(initialConfig.portHopping ?: "")
    var portHoppingInterval by mutableStateOf(initialConfig.portHoppingInterval ?: "")
    var bandwidthDown by mutableStateOf(initialConfig.bandwidthDown ?: "")
    var bandwidthUp by mutableStateOf(initialConfig.bandwidthUp ?: "")
    var network by mutableStateOf(initialConfig.network ?: NetworkType.TCP.type)
    var headerType by mutableStateOf(initialConfig.headerType ?: "none")
    var mode by mutableStateOf(initialConfig.mode ?: "")
    var xhttpMode by mutableStateOf(initialConfig.xhttpMode ?: "")
    var serviceName by mutableStateOf(initialConfig.serviceName ?: "")
    var authority by mutableStateOf(initialConfig.authority ?: "")
    var host by mutableStateOf(initialConfig.host ?: "")
    var path by mutableStateOf(initialConfig.path ?: "")
    var headers by mutableStateOf(initialConfig.headers ?: "")
    var xhttpExtra by mutableStateOf(initialConfig.xhttpExtra ?: "")
    var xdriveService by mutableStateOf(initialConfig.xdriveService ?: "")
    var xdriveSecrets by mutableStateOf(initialConfig.xdriveSecrets ?: "")
    var xdriveExtra by mutableStateOf(initialConfig.xdriveExtra ?: "")
    var finalMask by mutableStateOf(initialConfig.finalMask ?: "")
    var seed by mutableStateOf(initialConfig.seed ?: "")
    var kcpMtu by mutableStateOf(initialConfig.kcpMtu?.toString() ?: "")
    var kcpTti by mutableStateOf(initialConfig.kcpTti?.toString() ?: "")
    var browserDialerMode by mutableStateOf(initialConfig.browserDialerMode ?: "")
    var streamSecurity by mutableStateOf(initialConfig.security ?: "")
    var sni by mutableStateOf(initialConfig.sni ?: "")
    var allowInsecure by mutableStateOf(initialConfig.insecure == true)
    var fingerPrint by mutableStateOf(initialConfig.fingerPrint ?: "")
    var alpn by mutableStateOf(initialConfig.alpn ?: "")
    var publicKeyReality by mutableStateOf(initialConfig.publicKey ?: "")
    var shortId by mutableStateOf(initialConfig.shortId ?: "")
    var spiderX by mutableStateOf(initialConfig.spiderX ?: "")
    var mldsa65Verify by mutableStateOf(initialConfig.mldsa65Verify ?: "")
    var echConfigList by mutableStateOf(initialConfig.echConfigList ?: "")
    var verifyPeerCertByName by mutableStateOf(initialConfig.verifyPeerCertByName ?: "")
    var pinnedCA256 by mutableStateOf(initialConfig.pinnedCA256 ?: "")
    var isFetchingCert by mutableStateOf(false)
    var errors by mutableStateOf(OutboundFieldErrors())

    fun toProfileItem(initialConfig: ProfileItem): ProfileItem {
        val isVmess = configType == EConfigType.VMESS
        val isVless = configType == EConfigType.VLESS
        val isShadowsocks = configType == EConfigType.SHADOWSOCKS
        val isSocksOrHttp = configType == EConfigType.SOCKS || configType == EConfigType.HTTP
        val isWireguard = configType == EConfigType.WIREGUARD
        val isMasque = configType == EConfigType.MASQUE
        val isHysteria2 = configType == EConfigType.HYSTERIA2
        val isXdrive = network == NetworkType.XDRIVE.type

        return initialConfig.copy(
            configType = configType,
            remarks = remarks,
            server = address,
            serverPort = port,
            password = password,
            method = when {
                isVmess || isShadowsocks -> method
                isVless -> encryption
                else -> null
            },
            flow = if (isVless) flow else null,
            username = if (isSocksOrHttp) username else null,
            secretKey = if (isWireguard || isMasque) secretKey else null,
            publicKey = when {
                isWireguard || isMasque -> publicKey
                streamSecurity == REALITY -> publicKeyReality
                else -> null
            },
            preSharedKey = if (isWireguard) preSharedKey else null,
            reserved = if (isWireguard) reserved else null,
            localAddress = if (isWireguard || isMasque) localAddress else null,
            mtu = if (isWireguard) mtu.toIntOrNull() else null,
            remoteDNS = if (isWireguard || isMasque) remoteDNS else null,
            obfs = if (isHysteria2) obfs.nullIfBlank() else null,
            obfsPassword = if (isHysteria2) obfsPassword else null,
            minPacketSize = if (isHysteria2) minPacketSize.nullIfBlank() else null,
            maxPacketSize = if (isHysteria2) maxPacketSize.nullIfBlank() else null,
            portHopping = if (isHysteria2) portHopping else null,
            portHoppingInterval = if (isHysteria2) portHoppingInterval else null,
            bandwidthDown = if (isHysteria2) bandwidthDown else null,
            bandwidthUp = if (isHysteria2) bandwidthUp else null,
            network = network,
            headerType = headerType,
            mode = mode.nullIfBlank(),
            xhttpMode = xhttpMode.nullIfBlank(),
            serviceName = serviceName.nullIfBlank(),
            authority = authority.nullIfBlank(),
            host = host,
            path = path,
            headers = if (isMasque) headers.nullIfBlank() else null,
            xhttpExtra = xhttpExtra.nullIfBlank(),
            xdriveService = if (isXdrive) xdriveService.ifBlank { XDRIVE_SERVICE_GOOGLE_DRIVE } else null,
            xdriveSecrets = if (isXdrive) xdriveSecrets.nullIfBlank() else null,
            xdriveExtra = if (isXdrive) xdriveExtra.nullIfBlank() else null,
            finalMask = finalMask.nullIfBlank(),
            seed = seed.nullIfBlank(),
            kcpMtu = kcpMtu.toIntOrNull(),
            kcpTti = kcpTti.toIntOrNull(),
            browserDialerMode = if (network in listOf(NetworkType.WS.type, NetworkType.XHTTP.type)) {
                browserDialerMode.nullIfBlank()
            } else {
                null
            },
            security = streamSecurity,
            sni = sni,
            insecure = allowInsecure,
            fingerPrint = fingerPrint,
            alpn = alpn,
            shortId = shortId,
            spiderX = spiderX,
            mldsa65Verify = mldsa65Verify,
            echConfigList = echConfigList,
            verifyPeerCertByName = verifyPeerCertByName,
            pinnedCA256 = pinnedCA256
        )
    }

    companion object {
        val Saver: Saver<TvOutboundDraft, String> = Saver(
            save = { JsonUtil.toJson(it.toProfileItem(ProfileItem.create(it.configType))) },
            restore = { saved -> JsonUtil.fromJsonSafe(saved, ProfileItem::class.java)?.let(::TvOutboundDraft) }
        )
    }
}
