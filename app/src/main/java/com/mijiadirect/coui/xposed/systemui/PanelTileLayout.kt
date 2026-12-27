package com.mijiadirect.coui.xposed.systemui

internal object PanelTileLayout {
    fun rows(count: Int, mode: String) = when {
        count <= 0 -> 0
        mode == "double" -> 2
        mode == "compact" || count + 1 <= 4 -> 1
        else -> 2
    }

    fun capacity(count: Int, rows: Int) = if (rows == 2 && count <= 3) 4 else rows * 4
    fun pages(count: Int, rows: Int) = if (rows == 0) 0 else count / capacity(count, rows) + 1

    fun label(name: String): String {
        val short = name.removePrefix("米家智能").removePrefix("Xiaomi ").removePrefix("除菌").trim()
        return if (short.startsWith("温湿度计") && short.length > 4) "温湿度计" else short.ifEmpty { name }
    }

    fun reading(text: String) = text.replace(".0°C", "°C").replace(" · ", "·")
}
