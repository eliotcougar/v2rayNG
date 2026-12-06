package com.v2ray.ang.fmt

import com.google.gson.JsonObject
import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.V2rayConfig
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.util.JsonUtil

object CustomOutboundFmt : FmtBase() {
    fun parse(str: String): Pair<ProfileItem, String> {
        val config = ProfileItem.create(EConfigType.CUSTOM_OUTBOUND)

        val json = JsonUtil.parseString(str)
        json?.let(::normalizeLegacySettings)
        val outbound = json?.let { JsonUtil.fromJsonSafe(it.toString(), V2rayConfig.OutboundBean::class.java) }

        config.remarks = outbound?.tag ?: System.currentTimeMillis().toString()
        config.server = outbound?.getServerAddress()
        config.serverPort = outbound?.getServerPort()?.toString()

        val rawOutbound = json?.takeIf { outbound != null }?.apply { addProperty("tag", AppConfig.TAG_PROXY) }
            ?.let(JsonUtil::toJsonPretty).orEmpty()
        return Pair(config, rawOutbound)
    }

    /** Adapt saved single-endpoint outbounds to the settings format used by the bundled core. */
    internal fun normalizeLegacySettings(outbound: JsonObject) {
        val protocol = outbound.get("protocol")?.takeIf { it.isJsonPrimitive }?.asString
        val settings = outbound.get("settings")?.takeIf { it.isJsonObject }?.asJsonObject ?: return
        if (settings.get("address")?.isJsonNull == false) return

        val endpointKey = when (protocol) {
            "vless", "vmess" -> "vnext"
            "socks", "http", "trojan", "shadowsocks" -> "servers"
            else -> return
        }
        val endpoint = settings.get(endpointKey)?.takeIf { it.isJsonArray }?.asJsonArray
            ?.singleOrNull()?.takeIf { it.isJsonObject }?.asJsonObject ?: return
        if (endpoint.get("address")?.isJsonNull != false) return

        val accountFields = when (protocol) {
            "vless" -> listOf("id", "level", "email", "flow", "encryption", "reverse", "testpre", "testseed")
            "vmess" -> listOf("id", "level", "email", "security", "experiments")
            "socks", "http" -> listOf("user", "pass", "level", "email")
            else -> emptyList()
        }
        if (accountFields.isNotEmpty()) {
            val users = endpoint.get("users")?.takeUnless { it.isJsonNull }
            if (users != null && (!users.isJsonArray || users.asJsonArray.size() > 1)) return
            val user = users?.asJsonArray?.singleOrNull()
            if ((user == null && endpointKey == "vnext") || (user != null && !user.isJsonObject)) return
            user?.asJsonObject?.let { account ->
                accountFields.forEach { field -> account.get(field)?.let { settings.add(field, it) } }
            }
        }

        val endpointFields = if (protocol == "trojan" || protocol == "shadowsocks") {
            listOf("address", "port", "password", "method", "level", "email", "flow")
        } else {
            listOf("address", "port")
        }
        endpointFields.forEach { field ->
            endpoint.get(field)?.let { settings.add(field, it) }
        }
        settings.remove(endpointKey)
    }
}
