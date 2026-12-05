package com.v2ray.ang.ui.mobile.main

import com.v2ray.ang.dto.ConnectionTestResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class MainStatusTest {
    @Test
    fun connectionTargetDoesNotMaskTestStatus() {
        val connected = MainUiState(
            isRunning = true,
            status = MainStatus.Connected,
            connectionTargetText = "Route A",
        )

        assertEquals("Route A", connected.idleConnectionTarget)
        assertNull(connected.copy(status = MainStatus.Testing).idleConnectionTarget)
        assertNull(connected.copy(status = MainStatus.TestProgress("1/2")).idleConnectionTarget)
        assertNull(connected.copy(status = MainStatus.ConnectionTest(ConnectionTestResult(delayMillis = 25))).idleConnectionTarget)
        assertNull(connected.copy(status = MainStatus.Disconnected).idleConnectionTarget)
        assertNull(connected.copy(connectionTargetText = "").idleConnectionTarget)
    }
}
