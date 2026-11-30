package com.orgista.openpanel

import org.junit.Assert.*
import org.junit.Test

class NativeConnectivityRulesTest {
    @Test fun touchFiltersUnnamedAndNonPlayDevicesButKeepsPaired() {
        val devices = listOf(
            NativeBtDevice("a", "Headphones", listenOrPlay = true),
            NativeBtDevice("b", "Lamp"),
            NativeBtDevice("c", "Keyboard", paired = true),
            NativeBtDevice("d", "", paired = true),
        )
        assertEquals(listOf("a", "c"), NativeConnectivityRules.bluetooth(devices, true).map { it.address })
        assertEquals(listOf("a", "b", "c"), NativeConnectivityRules.bluetooth(devices, false).map { it.address })
    }

    @Test fun wifiApprovalMatchesTheWebAndNamesTheManager() {
        assertNull(NativeConnectivityRules.approvalNotice("approved", true, "arborxr"))
        assertNull(NativeConnectivityRules.approvalNotice("pending", false, "none"))
        assertEquals(NativeConnectivityRules.ARBORXR_MESSAGE, NativeConnectivityRules.approvalNotice("pending", true, "arborxr"))
        assertEquals(NativeConnectivityRules.KIOSK_MESSAGE, NativeConnectivityRules.approvalNotice("rejected", false, "none"))
        assertNull(NativeConnectivityRules.approvalNotice("unknown", true, "deviceOwner"))
    }

    @Test fun managedLabelOnlyAppliesToConnectedNetworksOwnedElsewhere() {
        assertFalse(NativeConnectivityRules.isManaged(NativeWifiNetwork("Available", 70)))
        assertFalse(NativeConnectivityRules.isManaged(NativeWifiNetwork("Mine", 70, connected = true, canForget = true)))
        assertTrue(NativeConnectivityRules.isManaged(NativeWifiNetwork("School", 70, connected = true)))
    }

    @Test fun wifiSignalBandsMatchTheWeb() {
        assertEquals(listOf(1, 1, 2, 2, 3, 3, 4, 4), listOf(0, 24, 25, 49, 50, 74, 75, 100).map(NativeConnectivityRules::signalBars))
    }
}
