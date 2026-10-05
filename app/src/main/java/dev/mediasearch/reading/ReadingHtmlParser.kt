package dev.mediasearch.reading

import dev.mediasearch.core.Platform
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.net.URI

/** Parses platform HTML as inert data. No scripts, styles, or browser code are run. */
object ReadingHtmlParser {
    private const val MAX_BLOCK_CHARS = 1_800

    data class Result(
        val blocks: List<ReadingBlock>,
        val images: List<ReadingImage>,
        val limited: Boolean,
        val notices: List<String>,
    )

    fun parse(html: String): Result {
        if (html.isBlank()) return Result(emptyList(), emptyList(), false, emptyList())
        val document = Jsoup.parseBodyFragment(html)
        document.outputSettings().prettyPrint(false)
        val state = ParseState()
        document.body().childNodes().forEach { state.visit(it, quote = false) }
        return Result(state.blocks.toList(), state.images.toList(), state.limited, state.notices.toList())
    }

    private class ParseState {
        val blocks = mutableListOf<ReadingBlock>()
        val images = mutableListOf<ReadingImage>()
        val notices = linkedSetOf<String>()
        var limited = false

        fun visit(node: Node, quote: Boolean) {
            when (node) {
                is TextNode -> emitText(normalizeInline(node.wholeText), if (quote) "quote" else "paragraph")
                is Element -> visitElement(node, quote)
            }
        }

        private fun visitElement(element: Element, quote: Boolean) {
            val tag = element.normalName()
            if (tag in Constants.IGNORED_TAGS) return
            if (hasLimitedMarker(element)) {
                limited = true
                notices += Constants.LIMITED_NOTICE
                return
            }
            when {
                tag == "p" -> emitInline(element, if (quote) "quote" else "paragraph")
                tag.matches(Constants.HEADING_TAG) -> emitInline(element, "heading", tag.drop(1).toIntOrNull() ?: 1)
                tag == "blockquote" -> element.childNodes().forEach { visit(it, quote = true) }
                tag == "pre" -> emitChunks("code", element.wholeText(), preserveWhitespace = true)
                tag == "img" -> emitImage(element)
                tag == "table" -> emitUnsupported("表格", tableText(element))
                tag in Constants.EMBED_TAGS -> emitUnsupported("嵌入媒体", embedDescription(element))
                isMath(element) -> emitUnsupported("公式", mathText(element))
                tag == "li" -> emitInline(element, if (quote) "quote" else "paragraph", prefix = "• ")
                else -> element.childNodes().forEach { visit(it, quote) }
            }
        }

        private fun emitInline(
            element: Element,
            type: String,
            level: Int = 0,
            prefix: String = "",
            url: String? = null,
        ) {
            val buffer = StringBuilder(prefix)

            fun flush() {
                val value = normalizeInline(buffer.toString())
                if (value.isNotBlank()) emitChunks(type, value, level = level, url = url)
                buffer.setLength(0)
            }

            fun consume(node: Node) {
                when (node) {
                    is TextNode -> buffer.append(node.wholeText)
                    is Element -> when {
                        node.normalName() in Constants.IGNORED_TAGS -> Unit
                        hasLimitedMarker(node) -> {
                            flush()
                            limited = true
                            notices += Constants.LIMITED_NOTICE
                        }
                        node.normalName() == "br" -> buffer.append('\n')
                        node.normalName() == "img" -> {
                            flush()
                            emitImage(node)
                        }
                        node.normalName() == "a" -> {
                            flush()
                            val href = safeLink(node.attr("href"))
                            if (href == null) node.childNodes().forEach(::consume)
                            else emitInline(node, "link", level = level, url = href)
                        }
                        node.normalName() == "table" -> {
                            flush()
                            emitUnsupported("表格", tableText(node))
                        }
                        node.normalName() in Constants.EMBED_TAGS -> {
                            flush()
                            emitUnsupported("嵌入媒体", embedDescription(node))
                        }
                        isMath(node) -> {
                            flush()
                            emitUnsupported("公式", mathText(node))
                        }
                        else -> node.childNodes().forEach(::consume)
                    }
                }
            }

            element.childNodes().forEach(::consume)
            flush()
        }

        private fun emitImage(element: Element) {
            val sources = Constants.IMAGE_ATTRIBUTES.mapNotNull { name -> element.attr(name).takeIf(String::isNotBlank) }
            val allowed = sources.firstNotNullOfOrNull { ReadingPolicy.image(it, Platform.ZHIHU) }
            if (allowed == null) {
                emitUnsupported("图片", element.attr("alt").ifBlank { "图片来源不受支持" })
                notices += "部分图片来源不受支持，已隐藏。"
                return
            }
            val image = ReadingImage(
                url = allowed,
                width = element.attr("width").toPositiveInt(),
                height = element.attr("height").toPositiveInt(),
            )
            images += image
            blocks += ReadingBlock(type = "image", url = image.url)
        }

        private fun emitUnsupported(kind: String, detail: String) {
            val text = detail.trim().ifEmpty { "${kind}内容暂不支持在阅读器内展示。" }
            emitChunks("unsupported", text, preserveWhitespace = false)
            notices += "正文含有暂不支持的$kind，请在知乎官方页面查看该部分。"
        }

        private fun emitText(value: String, type: String) {
            if (value.isNotBlank()) emitChunks(type, value)
        }

        private fun emitChunks(
            type: String,
            value: String,
            level: Int = 0,
            url: String? = null,
            preserveWhitespace: Boolean = false,
        ) {
            val text = if (preserveWhitespace) value.replace("\r\n", "\n").replace('\r', '\n') else value.trim()
            if (text.isEmpty()) return
            var start = 0
            while (start < text.length) {
                var end = minOf(start + MAX_BLOCK_CHARS, text.length)
                if (end < text.length && end > start && Character.isLowSurrogate(text[end]) && Character.isHighSurrogate(text[end - 1])) end--
                if (end < text.length) {
                    val lineBreak = text.lastIndexOf('\n', end - 1)
                    if (lineBreak > start + MAX_BLOCK_CHARS / 3) end = lineBreak + 1
                }
                if (end <= start) end = minOf(start + MAX_BLOCK_CHARS, text.length)
                val chunk = text.substring(start, end)
                if (chunk.isNotBlank()) blocks += ReadingBlock(type = type, text = chunk, url = url, level = level)
                start = end
            }
        }

        private fun tableText(element: Element): String = element.select("tr").joinToString("\n") { row ->
            row.select("th, td").joinToString(" | ") { cell -> cell.text().trim() }
        }.ifBlank { "表格内容暂不支持在阅读器内展示。" }

        private fun embedDescription(element: Element): String {
            val label = sequenceOf(element.attr("title"), element.attr("aria-label"), element.attr("alt"))
                .firstOrNull(String::isNotBlank)
            return label?.trim()?.let { "嵌入内容：$it" } ?: "知乎嵌入视频或互动内容，请在官方页面查看。"
        }

        private fun mathText(element: Element): String {
            val source = sequenceOf(element.attr("data-tex"), element.attr("alt"), element.text())
                .firstOrNull(String::isNotBlank)
            return source?.trim()?.let { "公式：$it" } ?: "知乎公式暂不支持在阅读器内排版。"
        }

        private fun hasLimitedMarker(element: Element): Boolean {
            val classes = element.classNames().map { it.lowercase() }.toSet()
            val paidAttribute = listOf("data-paid", "data-paywall", "data-truncated")
                .any { element.hasAttr(it) && element.attr(it).lowercase() !in setOf("false", "0", "no") }
            return paidAttribute || classes.any { it in Constants.LIMITED_CLASSES }
        }
    }

    private fun normalizeInline(value: String): String = value
        .replace('\u00a0', ' ')
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .replace(Regex("[\\t\\f ]+"), " ")
        .replace(Regex(" *\\n *"), "\n")
        .trim()

    private fun safeLink(raw: String): String? = runCatching {
        val value = raw.trim()
        if (value.isEmpty()) return null
        val parsed = URI(value)
        val uri = when {
            parsed.scheme != null -> parsed
            value.startsWith("//") -> URI("https:$value")
            else -> URI("https://www.zhihu.com/").resolve(parsed)
        }
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme !in setOf("https", "http") || uri.host.isNullOrBlank() || uri.userInfo != null) return null
        if (scheme == "https" && uri.port !in setOf(-1, 443)) return null
        if (scheme == "http" && uri.port !in setOf(-1, 80)) return null
        uri.toASCIIString()
    }.getOrNull()

    private fun isMath(element: Element): Boolean {
        val classes = element.classNames().map { it.lowercase() }
        return element.normalName() == "math" || element.hasAttr("data-tex") ||
            classes.any { it.contains("math") || it in setOf("katex", "mathjax") }
    }

    private fun String.toPositiveInt(): Int? = toIntOrNull()?.takeIf { it > 0 }

    private object Constants {
        val IGNORED_TAGS = setOf("script", "style", "noscript", "template", "svg")
        val EMBED_TAGS = setOf("iframe", "video", "audio", "object", "embed")
        val LIMITED_CLASSES = setOf(
            "ztext-more", "ztext-more-btn", "content-hidden", "hidden-content", "paywall", "paid-content",
        )
        val IMAGE_ATTRIBUTES = listOf("src", "data-original", "data-actualsrc", "data-actual-src", "data-src")
        val HEADING_TAG = Regex("h[1-6]")
        const val LIMITED_NOTICE = "知乎标记了付费或截断内容，当前只显示接口可访问的部分。"
    }
}
