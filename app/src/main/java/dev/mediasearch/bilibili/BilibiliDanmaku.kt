package dev.mediasearch.bilibili

import dev.mediasearch.core.*
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource

data class BilibiliDanmaku(val timeMs: Long, val mode: Int, val color: Int, val text: String)

object BilibiliDanmakuParser {
    fun parse(xml: String): List<BilibiliDanmaku> {
        if (xml.length > 2_000_000 || xml.contains("<!DOCTYPE", true) || xml.contains("<!ENTITY", true)) {
            throw PlatformException(FailureKind.PARSE, "弹幕数据格式不受支持")
        }
        try {
            val factory = DocumentBuilderFactory.newInstance()
            factory.isExpandEntityReferences = false
            val builder = factory.newDocumentBuilder()
            builder.setEntityResolver { _, _ -> InputSource(StringReader("")) }
            val root = builder.parse(InputSource(StringReader(xml))).documentElement
            if (root.tagName != "i") throw PlatformException(FailureKind.PARSE, "弹幕数据格式不受支持")
            val nodes = root.getElementsByTagName("d")
            return buildList {
                for (i in 0 until minOf(nodes.length, 4000)) {
                    val node = nodes.item(i) as? org.w3c.dom.Element ?: continue
                    val fields = node.getAttribute("p").split(',')
                    if (fields.size < 8) continue
                    val seconds = fields.getOrNull(0)?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 && it < 604800 } ?: continue
                    val mode = fields.getOrNull(1)?.toIntOrNull()?.takeIf { it in setOf(1, 4, 5) } ?: continue
                    val color = fields.getOrNull(3)?.toIntOrNull()?.takeIf { it in 0..0xffffff } ?: continue
                    val text = node.textContent.trim().replace(Regex("[\\r\\n\\t]+"), " ").take(160)
                    if (text.isNotEmpty()) add(BilibiliDanmaku((seconds * 1000).toLong(), mode, color, text))
                }
            }.sortedBy { it.timeMs }
        } catch (known: PlatformException) { throw known }
        catch (_: Exception) { throw PlatformException(FailureKind.PARSE, "弹幕暂时无法读取") }
    }
}
