package com.v2ray.ang.handler

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SpeedtestManagerTest {
    @Test
    fun parsesAnExitIpAndCountryCode() {
        val result = SpeedtestManager.parseRemoteEndpoint("""{"ip":"2001:db8::8","country_code":"US"}""")
        assertEquals(SpeedtestManager.RemoteEndpointInfo("US", "2001:db8::8"), result)
    }

    @Test
    fun acceptsCountryNameFromAnAlternateEndpoint() {
        val result = SpeedtestManager.parseRemoteEndpoint("""{"query":"203.0.113.8","country_name":"United States"}""")
        assertEquals(SpeedtestManager.RemoteEndpointInfo("United States", "203.0.113.8"), result)
    }

    @Test
    fun treatsMissingDetailsAsAnUnavailableEndpoint() {
        assertNull(SpeedtestManager.parseRemoteEndpoint("""{"country_code":"","message":"unavailable"}"""))
    }
}
