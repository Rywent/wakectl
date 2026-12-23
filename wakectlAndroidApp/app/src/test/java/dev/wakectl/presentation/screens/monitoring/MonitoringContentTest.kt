package dev.wakectl.presentation.screens.monitoring

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MonitoringContentTest {
    @Test
    fun interfaceKindUsesUnknownForResponsesWithoutClassification() {
        assertEquals(NetworkInterfaceKind.UNKNOWN, NetworkInterfaceKind.fromVirtualFlag(null))
        assertEquals(NetworkInterfaceKind.PHYSICAL, NetworkInterfaceKind.fromVirtualFlag(false))
        assertEquals(NetworkInterfaceKind.VIRTUAL, NetworkInterfaceKind.fromVirtualFlag(true))
    }

    @Test
    fun reportsUtilizationOnlyWhenBothInputsAreValid() {
        assertEquals(75.0, usagePercent(3.0, 4.0))
        assertEquals(0.0, usagePercent(0.0, 4.0))
        assertNull(usagePercent(null, 4.0))
        assertNull(usagePercent(0.0, 0.0))
        assertNull(usagePercent(5.0, 4.0))
    }

    @Test
    fun graphScaleKeepsPercentagesFixedAndRoundsThroughputUp() {
        assertEquals(0.0 to 100.0, chartRange(ChartUnit.PERCENT, listOf(71.0)))
        assertEquals(0.0 to 4096.0, chartRange(ChartUnit.BYTES_PER_SECOND, listOf(3000.0, 1000.0)))
        assertEquals(-10.0 to 70.0, chartRange(ChartUnit.CELSIUS, listOf(64.0, -6.0)))
    }

    @Test
    fun chartTapSelectsNearbySampleAndLeavesGapsUnselected() {
        val samples = listOf(40_000L, 114_000L, 120_000L).map { MonitoringSample(it, emptyMap()) }
        assertEquals(114_000L, findSampleTime(samples, 0.95))
        assertEquals(120_000L, findSampleTime(samples, 1.0))
        assertNull(findSampleTime(samples, 0.5))
    }
}
