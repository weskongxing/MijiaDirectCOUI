package com.mijiadirect.coui

import com.mijiadirect.coui.xposed.PanelText
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.*
import org.junit.Test

class LocalizationTest {
    @Test fun resourceKeysAndArgumentsMatchAcrossLanguages() {
        fun signatures(folder: String): Map<String, List<String>> {
            val xml = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(File("src/main/res/$folder/strings.xml"))
            val strings = xml.getElementsByTagName("string")
            return buildMap {
                repeat(strings.length) { index ->
                    val node = strings.item(index)
                    val name = node.attributes.getNamedItem("name").nodeValue
                    val value = node.textContent.trim('"')
                    assertTrue(name, value.isNotBlank())
                    assertFalse(name, "点按调参" in value)
                    val args = Regex("%[0-9]+[$]s").findAll(value).map { it.value }.sorted().toList()
                    assertNull(name, put(name, args))
                }
            }
        }
        val base = signatures("values")
        assertEquals(base, signatures("values-en"))
        assertEquals(base, signatures("values-b+zh+Hant"))
    }

    @Test fun hostLabelsRespectLanguageAndPreserveUnknownText() {
        assertEquals("全部设备", PanelText(0)("全部设备"))
        assertEquals("All devices", PanelText(1)("全部设备"))
        assertEquals("全部裝置", PanelText(2)("全部设备"))
        for (language in 0..2) {
            assertEquals("User 50% 🎛", PanelText(language)("User 50% 🎛"))
        }
    }
}
