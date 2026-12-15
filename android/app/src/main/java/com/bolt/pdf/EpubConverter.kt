package com.bolt.pdf

import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.text.Html
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.OutputStream
import java.io.StringReader
import java.util.zip.ZipFile

/**
 * Pure Kotlin/Android EPUB converter with zero external dependencies.
 * Reads EPUB container.xml -> .opf manifest/spine in reading order, extracts
 * clean UTF-8 text per chapter, and writes either:
 *  - plain UTF-8 text (.txt)
 *  - paginated A4 PDF (.pdf) using Android's PdfDocument + StaticLayout
 *    (which natively shapes Arabic RTL, harakat/tashkeel, and mixed bidi text).
 */
object EpubConverter {

    private const val A4_WIDTH_PT = 595
    private const val A4_HEIGHT_PT = 842
    private const val MARGIN_H_PT = 44f
    private const val MARGIN_V_PT = 48f

    data class ParsedEpub(
        val title: String?,
        val chapters: List<String>,
    )

    fun parseEpub(epubFile: File): ParsedEpub {
        ZipFile(epubFile).use { zip ->
            val opfPath = findOpfPath(zip)
                ?: throw IllegalStateException("Invalid EPUB: missing container.xml or OPF package")
            val opfDir = opfPath.substringBeforeLast('/', missingDelimiterValue = "")
            val opfEntry = zip.getEntry(opfPath)
                ?: throw IllegalStateException("Invalid EPUB: OPF file not found ($opfPath)")
            val opfXml = zip.getInputStream(opfEntry).bufferedReader(Charsets.UTF_8).use { it.readText() }
            val (title, chapterHrefs) = parseOpf(opfXml)

            val chapters = mutableListOf<String>()
            for (href in chapterHrefs) {
                val decodedHref = android.net.Uri.decode(href.substringBefore('#'))
                val entryPath = resolveZipPath(opfDir, decodedHref)
                val entry = zip.getEntry(entryPath) ?: continue
                val html = zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).use { it.readText() }
                val text = htmlToCleanText(html)
                if (text.isNotBlank()) {
                    chapters.add(text)
                }
            }
            return ParsedEpub(title = title, chapters = chapters)
        }
    }

    fun convertEpubToText(epubFile: File, outputStream: OutputStream): Boolean {
        val parsed = parseEpub(epubFile)
        if (parsed.chapters.isEmpty()) return false
        outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
            var wroteAny = false
            parsed.title?.takeIf { it.isNotBlank() }?.let { t ->
                writer.write(t)
                writer.write("\n\n")
                wroteAny = true
            }
            for (chapter in parsed.chapters) {
                if (wroteAny) {
                    writer.write("\n\n")
                }
                writer.write(chapter)
                wroteAny = true
            }
        }
        return true
    }

    fun convertHtmlToPdf(htmlFile: File, outputStream: OutputStream): Boolean {
        val rawHtml = htmlFile.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val title = Regex("<title[^>]*>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE)
            .find(rawHtml)
            ?.groupValues
            ?.getOrNull(1)
            ?.let { Html.fromHtml(it, Html.FROM_HTML_MODE_COMPACT).toString().trim() }
            ?.takeIf { it.isNotEmpty() }
        val text = htmlToCleanText(rawHtml)
        if (text.isBlank()) return false
        return writeChaptersToPdf(title = title, chapters = listOf(text), outputStream = outputStream)
    }

    fun convertEpubToPdf(epubFile: File, outputStream: OutputStream): Boolean {
        val parsed = parseEpub(epubFile)
        if (parsed.chapters.isEmpty()) return false
        return writeChaptersToPdf(title = parsed.title, chapters = parsed.chapters, outputStream = outputStream)
    }

    private fun writeChaptersToPdf(
        title: String?,
        chapters: List<String>,
        outputStream: OutputStream
    ): Boolean {
        if (chapters.isEmpty()) return false

        val contentWidth = (A4_WIDTH_PT - MARGIN_H_PT * 2f).toInt().coerceAtLeast(100)
        val maxY = A4_HEIGHT_PT - MARGIN_V_PT

        val bodyPaint = TextPaint().apply {
            color = Color.BLACK
            textSize = 11.5f
            isAntiAlias = true
        }
        val titlePaint = TextPaint().apply {
            color = Color.BLACK
            textSize = 18f
            isFakeBoldText = true
            isAntiAlias = true
        }

        val pdf = PdfDocument()
        try {
            var pageNumber = 1
            var page = pdf.startPage(PdfDocument.PageInfo.Builder(A4_WIDTH_PT, A4_HEIGHT_PT, pageNumber).create())
            var canvas = page.canvas
            var cursorY = MARGIN_V_PT

            fun newPage() {
                pdf.finishPage(page)
                pageNumber++
                page = pdf.startPage(PdfDocument.PageInfo.Builder(A4_WIDTH_PT, A4_HEIGHT_PT, pageNumber).create())
                canvas = page.canvas
                cursorY = MARGIN_V_PT
            }

            fun drawParagraph(text: String, paint: TextPaint, spacingAfter: Float) {
                val trimmed = text.trim()
                if (trimmed.isEmpty()) return
                val layout = StaticLayout.Builder.obtain(trimmed, 0, trimmed.length, paint, contentWidth)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
                    .setLineSpacing(0f, 1.35f)
                    .setIncludePad(false)
                    .build()

                var lineIdx = 0
                while (lineIdx < layout.lineCount) {
                    val lineTop = layout.getLineTop(lineIdx).toFloat()
                    val lineBottom = layout.getLineBottom(lineIdx).toFloat()
                    val lineHeight = (lineBottom - lineTop).coerceAtLeast(1f)
                    if (cursorY + lineHeight > maxY && cursorY > MARGIN_V_PT) {
                        newPage()
                    }
                    // Draw a single chunk of lines that fit on the current page
                    var endLine = lineIdx
                    var chunkHeight = 0f
                    while (endLine < layout.lineCount) {
                        val h = (layout.getLineBottom(endLine) - layout.getLineTop(endLine)).toFloat()
                        if (endLine > lineIdx && cursorY + chunkHeight + h > maxY) break
                        chunkHeight += h
                        endLine++
                    }
                    canvas.save()
                    canvas.translate(MARGIN_H_PT, cursorY - lineTop)
                    canvas.clipRect(0f, lineTop, contentWidth.toFloat(), layout.getLineBottom(endLine - 1).toFloat())
                    layout.draw(canvas)
                    canvas.restore()
                    cursorY += chunkHeight
                    lineIdx = endLine
                }
                cursorY += spacingAfter
            }

            title?.takeIf { it.isNotBlank() }?.let { t ->
                drawParagraph(t, titlePaint, spacingAfter = 18f)
            }

            chapters.forEachIndexed { chapterIdx, chapterText ->
                if (chapterIdx > 0 && cursorY > MARGIN_V_PT + 20f) {
                    newPage()
                }
                val paragraphs = chapterText.split(Regex("\n{2,}"))
                for (para in paragraphs) {
                    drawParagraph(para, bodyPaint, spacingAfter = 8f)
                }
            }

            pdf.finishPage(page)
            pdf.writeTo(outputStream)
        } finally {
            pdf.close()
        }
        return true
    }

    private fun findOpfPath(zip: ZipFile): String? {
        val container = zip.getEntry("META-INF/container.xml") ?: return null
        val xml = zip.getInputStream(container).bufferedReader(Charsets.UTF_8).use { it.readText() }
        val parser = Xml.newPullParser()
        parser.setInput(StringReader(xml))
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name.equals("rootfile", ignoreCase = true)) {
                val fullPath = parser.getAttributeValue(null, "full-path")
                if (!fullPath.isNullOrBlank()) return fullPath
            }
            event = parser.next()
        }
        return null
    }

    private fun parseOpf(opfXml: String): Pair<String?, List<String>> {
        var title: String? = null
        val manifest = linkedMapOf<String, String>()
        val spineIds = mutableListOf<String>()
        var insideTitle = false

        val parser = Xml.newPullParser()
        parser.setInput(StringReader(opfXml))
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val localName = parser.name.substringAfter(':')
                    when (localName.lowercase()) {
                        "title" -> if (title == null) insideTitle = true
                        "item" -> {
                            val id = parser.getAttributeValue(null, "id")
                            val href = parser.getAttributeValue(null, "href")
                            val mediaType = parser.getAttributeValue(null, "media-type").orEmpty()
                            if (!id.isNullOrBlank() && !href.isNullOrBlank() &&
                                (mediaType.contains("html", ignoreCase = true) ||
                                    href.endsWith(".xhtml", true) ||
                                    href.endsWith(".html", true) ||
                                    href.endsWith(".htm", true))
                            ) {
                                manifest[id] = href
                            }
                        }
                        "itemref" -> {
                            val idRef = parser.getAttributeValue(null, "idref")
                            if (!idRef.isNullOrBlank()) spineIds.add(idRef)
                        }
                    }
                }
                XmlPullParser.TEXT -> {
                    if (insideTitle) {
                        title = parser.text?.trim()?.takeIf { it.isNotEmpty() }
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name.substringAfter(':').equals("title", ignoreCase = true)) {
                        insideTitle = false
                    }
                }
            }
            event = parser.next()
        }

        val orderedHrefs = if (spineIds.isNotEmpty()) {
            spineIds.mapNotNull { manifest[it] }
        } else {
            manifest.values.toList()
        }
        return title to orderedHrefs
    }

    private fun resolveZipPath(baseDir: String, relativeHref: String): String {
        val raw = if (baseDir.isEmpty()) relativeHref else "$baseDir/$relativeHref"
        val segments = mutableListOf<String>()
        for (part in raw.split('/')) {
            when (part) {
                "", "." -> continue
                ".." -> if (segments.isNotEmpty()) segments.removeAt(segments.lastIndex)
                else -> segments.add(part)
            }
        }
        return segments.joinToString("/")
    }

    private fun htmlToCleanText(rawHtml: String): String {
        // Strip <head>, <script>, and <style> blocks so CSS/metadata never leak into the text,
        // and ensure block/table boundaries emit explicit whitespace/newlines so words never glue together.
        val bodyOnly = rawHtml
            .replace(Regex("<head[^>]*>[\\s\\S]*?</head>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("<script[^>]*>[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("<style[^>]*>[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("</(p|div|li|h[1-6]|blockquote|tr|section|article)>", RegexOption.IGNORE_CASE), "</$1>\n\n")
            .replace(Regex("</(td|th)>", RegexOption.IGNORE_CASE), "</$1> ")
        val spanned = Html.fromHtml(bodyOnly, Html.FROM_HTML_MODE_COMPACT)
        return spanned.toString()
            .replace('\u00A0', ' ')
            .replace('\u200B', ' ')
            .replace('\uFEFF', ' ')
            .replace('\uFFFC', ' ') // object replacement char for stripped <img> tags
            .replace(Regex("[ \\t]{2,}"), " ")
            .replace(Regex("[ \\t]+\\n"), "\n")
            .replace(Regex("\\n[ \\t]+"), "\n")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }
}
