package com.v2ray.ang.fmt

import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

class CustomOutboundFmtTest {
    @Test
    fun restoresStoredVlessEndpointAndUserWithoutChangingTheTransport() {
        val saved = """
            {
                "tag":"Archived VLESS","protocol":"vless",
                "settings":{"vnext":[{"address":"127.0.0.1","port":443,
                    "users":[{"id":"d21968a1-92ad-455d-8bec-03a4919b135a","encryption":"none","level":2}]}]},
                "streamSettings":{"network":"xhttp","xhttpSettings":{"path":"/legacy"}}
            }
        """.trimIndent()
        val (profile, normalized) = CustomOutboundFmt.parse(saved)
        val outbound = JsonParser.parseString(normalized).asJsonObject
        val settings = outbound.getAsJsonObject("settings")
        assertEquals("Archived VLESS", profile.remarks)
        assertEquals("127.0.0.1", profile.server)
        assertEquals("443", profile.serverPort)
        assertEquals("none", settings["encryption"].asString)
        assertEquals(2, settings["level"].asInt)
        assertEquals("d21968a1-92ad-455d-8bec-03a4919b135a", settings["id"].asString)
        assertFalse(settings.has("vnext"))
        assertEquals("/legacy", outbound.getAsJsonObject("streamSettings").getAsJsonObject("xhttpSettings")["path"].asString)
    }

    @Test
    fun restoresSocksCredentialsAndKeepsAnExplicitModernAddress() {
        val outbound = JsonParser.parseString("""
            {"protocol":"socks","settings":{"servers":[{"address":"old","port":1080,
                "users":[{"user":"example","pass":"example-password"}]}]}}
        """.trimIndent()).asJsonObject
        CustomOutboundFmt.normalizeLegacySettings(outbound)
        val settings = outbound.getAsJsonObject("settings")
        assertEquals("old", settings["address"].asString)
        assertEquals(1080, settings["port"].asInt)
        assertEquals("example", settings["user"].asString)
        assertEquals("example-password", settings["pass"].asString)
        assertFalse(settings.has("servers"))

        settings.addProperty("address", "modern")
        CustomOutboundFmt.normalizeLegacySettings(outbound)
        assertEquals("modern", settings["address"].asString)
    }
}
