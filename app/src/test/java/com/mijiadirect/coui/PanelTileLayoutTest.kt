package com.mijiadirect.coui

import com.mijiadirect.coui.xposed.systemui.PanelTileLayout
import org.junit.Assert.*
import org.junit.Test

class PanelTileLayoutTest {
    @Test fun panelOrderKeepsNewDevicesAndIgnoresMissingIds() {
        val devices = listOf("c", "b", "a", "d")
        val order = listOf("a", "removed", "b")
        assertEquals(listOf("a", "b", "c", "d"),
            com.mijiadirect.coui.core.store.MijiaStore.inPanelOrder(devices, order) { it })
    }

    @Test fun allDevicesOccupiesOneSlot() {
        for (mode in listOf("auto", "compact", "double")) {
            assertEquals(0, PanelTileLayout.rows(0, mode))
            for (n in 1..256) {
                val rows = PanelTileLayout.rows(n, mode)
                assertEquals(if (mode == "double" || mode == "auto" && n >= 4) 2 else 1, rows)
                val capacity = if (rows == 2 && n >= 4) 8 else 4
                assertEquals(capacity, PanelTileLayout.capacity(n, rows))
                assertEquals((n + 1 + capacity - 1) / capacity, PanelTileLayout.pages(n, rows))
            }
        }
    }

    @Test fun autoExpandsOnlyAfterFourSlots() {
        assertEquals(1, PanelTileLayout.rows(3, "auto"))
        assertEquals(2, PanelTileLayout.rows(4, "auto"))
    }

    @Test fun lastSlotMayBeOnItsOwnPage() {
        assertEquals(2, PanelTileLayout.pages(4, 1))
        assertEquals(2, PanelTileLayout.pages(8, 2))
        assertEquals(3, PanelTileLayout.pages(16, 2))
    }

    @Test fun forcedDoubleUsesDetailedCellsForSmallLists() {
        for (n in 1..3) assertEquals(4, PanelTileLayout.capacity(n, 2))
        assertEquals(8, PanelTileLayout.capacity(4, 2))
    }

    @Test fun compactLabelsKeepUnitsAndFractionalReadings() {
        assertEquals("温湿度计", PanelTileLayout.label("米家智能温湿度计3 mini"))
        assertEquals("卧室传感器", PanelTileLayout.label("卧室传感器"))
        assertEquals("50%·24°C", PanelTileLayout.reading("50% · 24.0°C"))
        assertEquals("50%·24.6°C", PanelTileLayout.reading("50% · 24.6°C"))
    }
}
