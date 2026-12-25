package com.bolt.pdf

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.print.PrintAttributes
import android.print.PrintManager
import android.text.Html
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.util.Log
import android.util.Xml
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.io.StringReader
import java.lang.ref.WeakReference
import java.util.zip.ZipFile
import kotlin.coroutines.resume
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Pure Kotlin/Android EPUB converter with zero external dependencies.
 * Reads EPUB container.xml -> .opf manifest/spine in reading order, extracts
 * clean UTF-8 text per chapter, and writes either:
 *  - plain UTF-8 text (.txt)
 *  - paginated A4 PDF (.pdf) using Android's PdfDocument + StaticLayout
 *    (which natively shapes Arabic RTL, harakat/tashkeel, and mixed bidi text).
 */
object EpubConverter {

    private const val TAG = "EpubConverter"
    private const val A4_WIDTH_PT = 595
    private const val A4_HEIGHT_PT = 842
    private const val MARGIN_H_PT = 44f
    private const val MARGIN_V_PT = 48f

    @Volatile
    private var activityRef: WeakReference<Activity>? = null

    @Volatile
    private var activePrintWebView: WebView? = null

    fun setCurrentActivity(activity: Activity) {
        activityRef = WeakReference(activity)
    }

    fun clearCurrentActivity(activity: Activity) {
        if (activityRef?.get() === activity) {
            activityRef = null
        }
    }

    private fun createAttachedWebView(fallbackContext: Context, widthPx: Int, heightPx: Int, enableJs: Boolean): Pair<WebView, ViewGroup?> {
        val act = activityRef?.get()?.takeIf { !it.isFinishing && !it.isDestroyed }
        val hostContext: Context = act ?: fallbackContext.applicationContext
        val rootGroup = act?.window?.decorView as? ViewGroup
        WebView.enableSlowWholeDocumentDraw()
        val webView = WebView(hostContext).apply {
            alpha = 0f
            translationX = -10_000f
            setBackgroundColor(Color.WHITE)
            settings.apply {
                javaScriptEnabled = enableJs
                allowFileAccess = true
                allowContentAccess = true
                allowUniversalAccessFromFileURLs = false
                loadWithOverviewMode = false
                useWideViewPort = false
                defaultTextEncodingName = "UTF-8"
            }
        }
        val params = ViewGroup.LayoutParams(widthPx, heightPx)
        if (rootGroup != null) {
            rootGroup.addView(webView, params)
        } else {
            val wSpec = View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY)
            val hSpec = View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY)
            webView.measure(wSpec, hSpec)
            webView.layout(0, 0, widthPx, heightPx)
        }
        return webView to rootGroup
    }

    private fun detachAndDestroy(webView: WebView, rootGroup: ViewGroup?) {
        runCatching { rootGroup?.removeView(webView) }
        runCatching { webView.clearCache(true) }
        runCatching { webView.destroy() }
    }

    // Pre-compiled regexes avoid repeated compilation per chapter/file during large EPUB exports.
    private val TITLE_REGEX = Regex("<title[^>]*>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE)
    private val HEAD_REGEX = Regex("<head[^>]*>[\\s\\S]*?</head>", RegexOption.IGNORE_CASE)
    private val SCRIPT_REGEX = Regex("<script[^>]*>[\\s\\S]*?</script>", RegexOption.IGNORE_CASE)
    private val STYLE_REGEX = Regex("<style[^>]*>[\\s\\S]*?</style>", RegexOption.IGNORE_CASE)
    private val BR_REGEX = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
    private val BLOCK_END_REGEX = Regex("</(p|div|li|h[1-6]|blockquote|tr|section|article)>", RegexOption.IGNORE_CASE)
    private val CELL_END_REGEX = Regex("</(td|th)>", RegexOption.IGNORE_CASE)
    private val MULTI_SPACE_REGEX = Regex("[ \\t]{2,}")
    private val TRAIL_SPACE_REGEX = Regex("[ \\t]+\\n")
    private val LEAD_SPACE_REGEX = Regex("\\n[ \\t]+")
    private val MULTI_NEWLINE_REGEX = Regex("\\n{3,}")
    private val PARAGRAPH_SPLIT_REGEX = Regex("\\n{2,}")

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

    /**
     * Opens Android's native Chromium Print-to-PDF sheet for an HTML file, preserving
     * 100% of CSS styles, colors, tables, fonts, embedded images, @media print rules,
     * and crisp vector Arabic RTL/harakat text with zero corruption.
     */
    suspend fun printHtmlFileToPdf(
        activity: Activity,
        htmlFile: File,
        jobName: String,
    ): Boolean = withContext(Dispatchers.Main) {
        if (activity.isFinishing || activity.isDestroyed) return@withContext false
        val rawHtml = withContext(Dispatchers.IO) {
            htmlFile.bufferedReader(Charsets.UTF_8).use { it.readText() }
        }
        if (rawHtml.isBlank()) return@withContext false

        val printManager = activity.getSystemService(Context.PRINT_SERVICE) as? PrintManager
            ?: return@withContext false

        // Clean up any previous print WebView before creating a new one
        activePrintWebView?.let { prev ->
            runCatching { (prev.parent as? ViewGroup)?.removeView(prev) }
            runCatching { prev.clearCache(true) }
            runCatching { prev.destroy() }
        }

        // Attach invisibly to the Activity window so Chromium reliably lays out & fires onPageFinished
        val a4WidthPx = 794
        val a4HeightPx = 1123
        val (webView, _) = createAttachedWebView(
            fallbackContext = activity,
            widthPx = a4WidthPx,
            heightPx = a4HeightPx,
            enableJs = false
        )
        activePrintWebView = webView

        withTimeoutOrNull(10_000L) {
            suspendCancellableCoroutine<Boolean> { cont ->
                var resumed = false
                fun finish(ok: Boolean) {
                    if (!resumed && cont.isActive) {
                        resumed = true
                        cont.resume(ok)
                    }
                }
                webView.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        view?.postDelayed({ finish(true) }, 300L)
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: android.webkit.WebResourceRequest?,
                        error: android.webkit.WebResourceError?,
                    ) {
                        if (request?.isForMainFrame == true) finish(false)
                    }

                    override fun onRenderProcessGone(
                        view: WebView?,
                        detail: android.webkit.RenderProcessGoneDetail?,
                    ): Boolean {
                        finish(false)
                        return true
                    }
                }
                val baseUrl = htmlFile.parentFile?.toURI()?.toString()
                webView.loadDataWithBaseURL(baseUrl, rawHtml, "text/html", "UTF-8", null)
            }
        }

        if (activity.isFinishing || activity.isDestroyed) {
            runCatching { (webView.parent as? ViewGroup)?.removeView(webView) }
            runCatching { webView.clearCache(true) }
            runCatching { webView.destroy() }
            if (activePrintWebView === webView) activePrintWebView = null
            return@withContext false
        }

        val adapter = webView.createPrintDocumentAdapter(jobName)
        val attributes = PrintAttributes.Builder()
            .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
            .setColorMode(PrintAttributes.COLOR_MODE_COLOR)
            .setResolution(PrintAttributes.Resolution("pdf", "PDF", 300, 300))
            .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
            .build()
        printManager.print(jobName, adapter, attributes)
        true
    }

    private suspend fun writeVerifiedPdfBytes(
        bytes: ByteArray?,
        outputStream: OutputStream,
    ): Boolean {
        if (bytes == null || bytes.size < 16) return false
        val isPdfHeader = bytes[0] == '%'.code.toByte() &&
            bytes[1] == 'P'.code.toByte() &&
            bytes[2] == 'D'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[4] == '-'.code.toByte()
        if (!isPdfHeader) return false
        withContext(Dispatchers.IO) {
            outputStream.write(bytes)
            outputStream.flush()
        }
        return true
    }

    /**
     * Renders an HTML file into a multi-page A4 PDF preserving full CSS styles, colors,
     * backgrounds, borders, tables, fonts, images, and native Arabic RTL/harakat shaping
     * via Android's built-in Chromium WebView. Buffers in memory so a failed render never
     * leaves partial/corrupted bytes in the output file, and falls back to plain-text layout.
     */
    suspend fun convertHtmlToPdfWithStyles(
        context: Context,
        htmlFile: File,
        outputStream: OutputStream,
    ): Boolean {
        val rawHtml = htmlFile.bufferedReader(Charsets.UTF_8).use { it.readText() }
        if (rawHtml.isBlank()) return false

        val webViewBytes = runCatching {
            withTimeoutOrNull(15_000L) {
                renderHtmlViaWebViewBytes(context, htmlFile, rawHtml)
            }
        }.onFailure { err ->
            Log.e(TAG, "WebView HTML->PDF failed, falling back to plain text", err)
        }.getOrNull()

        if (writeVerifiedPdfBytes(webViewBytes, outputStream)) return true
        return convertHtmlToPdf(htmlFile, outputStream)
    }

    private suspend fun renderHtmlViaWebViewBytes(
        context: Context,
        htmlFile: File,
        rawHtml: String,
    ): ByteArray? = withContext(Dispatchers.Main) {
        val a4CssWidthPx = 794 // Standard A4 width at 96 DPI (matches desktop browsers)
        val a4CssHeightPx = 1123 // Standard A4 height at 96 DPI
        val scale = A4_WIDTH_PT.toFloat() / a4CssWidthPx.toFloat()

        val (webView, rootGroup) = createAttachedWebView(
            fallbackContext = context,
            widthPx = a4CssWidthPx,
            heightPx = a4CssHeightPx,
            enableJs = true
        )
        try {
            val widthSpec = View.MeasureSpec.makeMeasureSpec(a4CssWidthPx, View.MeasureSpec.EXACTLY)

            val loaded = suspendCancellableCoroutine<Boolean> { cont ->
                var resumed = false
                fun finish(ok: Boolean) {
                    if (!resumed && cont.isActive) {
                        resumed = true
                        cont.resume(ok)
                    }
                }
                webView.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        view?.postDelayed({ finish(true) }, 350L)
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: android.webkit.WebResourceRequest?,
                        error: android.webkit.WebResourceError?,
                    ) {
                        if (request?.isForMainFrame == true) finish(false)
                    }

                    override fun onRenderProcessGone(
                        view: WebView?,
                        detail: android.webkit.RenderProcessGoneDetail?,
                    ): Boolean {
                        finish(false)
                        return true
                    }
                }
                val baseUrl = htmlFile.parentFile?.toURI()?.toString()
                webView.loadDataWithBaseURL(baseUrl, rawHtml, "text/html", "UTF-8", null)
            }
            if (!loaded) return@withContext null

            webView.measure(
                widthSpec,
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            val measuredPx = webView.measuredHeight
            @Suppress("DEPRECATION")
            val contentPx = webView.contentHeight
            val fullHeightPx = maxOf(measuredPx, contentPx, a4CssHeightPx).coerceAtMost(a4CssHeightPx * 100)
            val fullHeightSpec = View.MeasureSpec.makeMeasureSpec(fullHeightPx, View.MeasureSpec.EXACTLY)
            webView.measure(widthSpec, fullHeightSpec)
            webView.layout(0, 0, a4CssWidthPx, fullHeightPx)

            val pageCount = ceil(fullHeightPx.toFloat() / a4CssHeightPx.toFloat()).toInt().coerceAtLeast(1)

            val buf = ByteArrayOutputStream(32 * 1024)
            val pdf = PdfDocument()
            try {
                for (pageIdx in 0 until pageCount) {
                    val pageInfo = PdfDocument.PageInfo.Builder(A4_WIDTH_PT, A4_HEIGHT_PT, pageIdx + 1).create()
                    val page = pdf.startPage(pageInfo)
                    val canvas = page.canvas
                    canvas.drawColor(Color.WHITE)
                    canvas.save()
                    canvas.scale(scale, scale)
                    canvas.translate(0f, -(pageIdx * a4CssHeightPx).toFloat())
                    webView.draw(canvas)
                    canvas.restore()
                    pdf.finishPage(page)
                }
                // Write on the same thread that created/drew PdfDocument
                pdf.writeTo(buf)
            } finally {
                pdf.close()
            }
            buf.toByteArray()
        } finally {
            detachAndDestroy(webView, rootGroup)
        }
    }

    fun convertHtmlToPdf(htmlFile: File, outputStream: OutputStream): Boolean {
        val rawHtml = htmlFile.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val title = TITLE_REGEX
            .find(rawHtml)
            ?.groupValues
            ?.getOrNull(1)
            ?.let { Html.fromHtml(it, Html.FROM_HTML_MODE_COMPACT).toString().trim() }
            ?.takeIf { it.isNotEmpty() }
        val text = htmlToCleanText(rawHtml)
        if (text.isBlank()) return false
        return writeChaptersToPdf(title = title, chapters = listOf(text), outputStream = outputStream)
    }

    /**
     * Converts an EPUB book into a multi-page A4 PDF preserving CSS styles, headings,
     * formatting, tables, embedded images, and native Arabic RTL/harakat shaping via
     * Android's built-in Chromium WebView. Falls back to plain-text layout if WebView fails.
     */
    suspend fun convertEpubToPdfWithStyles(
        context: Context,
        epubFile: File,
        outputStream: OutputStream,
    ): Boolean {
        val tempDir = File(context.cacheDir, "epub_render_${System.currentTimeMillis()}")
        return try {
            tempDir.mkdirs()
            val chapterFiles = withContext(Dispatchers.IO) {
                extractEpubChaptersToDir(epubFile, tempDir)
            }
            if (chapterFiles.isEmpty()) return false

            val webViewBytes = runCatching {
                withTimeoutOrNull(60_000L) {
                    renderHtmlFilesViaWebViewBytes(context, chapterFiles)
                }
            }.getOrNull()

            if (writeVerifiedPdfBytes(webViewBytes, outputStream)) true else convertEpubToPdf(epubFile, outputStream)
        } finally {
            runCatching { tempDir.deleteRecursively() }
        }
    }

    private fun extractEpubChaptersToDir(epubFile: File, outDir: File): List<File> {
        val canonicalRoot = outDir.canonicalPath
        ZipFile(epubFile).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                val target = File(outDir, entry.name)
                if (!target.canonicalPath.startsWith(canonicalRoot + File.separator)) continue
                target.parentFile?.mkdirs()
                zip.getInputStream(entry).use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
            }
            val opfPath = findOpfPath(zip) ?: return emptyList()
            val opfDir = opfPath.substringBeforeLast('/', missingDelimiterValue = "")
            val opfEntry = zip.getEntry(opfPath) ?: return emptyList()
            val opfXml = zip.getInputStream(opfEntry).bufferedReader(Charsets.UTF_8).use { it.readText() }
            val (_, chapterHrefs) = parseOpf(opfXml)
            return chapterHrefs.mapNotNull { href ->
                val decodedHref = android.net.Uri.decode(href.substringBefore('#'))
                val entryPath = resolveZipPath(opfDir, decodedHref)
                val f = File(outDir, entryPath)
                if (f.exists() && f.isFile) f else null
            }
        }
    }

    private suspend fun renderHtmlFilesViaWebViewBytes(
        context: Context,
        htmlFiles: List<File>,
    ): ByteArray? = withContext(Dispatchers.Main) {
        val a4CssWidthPx = 794
        val a4CssHeightPx = 1123
        val scale = A4_WIDTH_PT.toFloat() / a4CssWidthPx.toFloat()

        val (webView, rootGroup) = createAttachedWebView(
            fallbackContext = context,
            widthPx = a4CssWidthPx,
            heightPx = a4CssHeightPx,
            enableJs = false
        )
        val buf = ByteArrayOutputStream(64 * 1024)
        val pdf = PdfDocument()
        try {
            val widthSpec = View.MeasureSpec.makeMeasureSpec(a4CssWidthPx, View.MeasureSpec.EXACTLY)

            var pageNumber = 1
            for (htmlFile in htmlFiles) {
                val rawHtml = htmlFile.bufferedReader(Charsets.UTF_8).use { it.readText() }
                if (rawHtml.isBlank()) continue

                webView.measure(widthSpec, View.MeasureSpec.makeMeasureSpec(a4CssHeightPx, View.MeasureSpec.EXACTLY))
                webView.layout(0, 0, a4CssWidthPx, a4CssHeightPx)

                val loaded = withTimeoutOrNull(10_000L) {
                    suspendCancellableCoroutine<Boolean> { cont ->
                        var resumed = false
                        fun finish(ok: Boolean) {
                            if (!resumed && cont.isActive) {
                                resumed = true
                                cont.resume(ok)
                            }
                        }
                        webView.webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, url: String?) {
                                view?.postDelayed({ finish(true) }, 180L)
                            }

                            override fun onReceivedError(
                                view: WebView?,
                                request: android.webkit.WebResourceRequest?,
                                error: android.webkit.WebResourceError?,
                            ) {
                                if (request?.isForMainFrame == true) finish(false)
                            }

                            override fun onRenderProcessGone(
                                view: WebView?,
                                detail: android.webkit.RenderProcessGoneDetail?,
                            ): Boolean {
                                finish(false)
                                return true
                            }
                        }
                        val baseUrl = htmlFile.parentFile?.toURI()?.toString()
                        webView.loadDataWithBaseURL(baseUrl, rawHtml, "text/html", "UTF-8", null)
                    }
                } ?: false
                if (!loaded) continue

                webView.measure(widthSpec, View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                val measuredPx = webView.measuredHeight
                @Suppress("DEPRECATION")
                val contentPx = webView.contentHeight
                val fullHeightPx = maxOf(measuredPx, contentPx, a4CssHeightPx).coerceAtMost(a4CssHeightPx * 100)
                webView.measure(widthSpec, View.MeasureSpec.makeMeasureSpec(fullHeightPx, View.MeasureSpec.EXACTLY))
                webView.layout(0, 0, a4CssWidthPx, fullHeightPx)

                val chapterPages = ceil(fullHeightPx.toFloat() / a4CssHeightPx.toFloat()).toInt().coerceAtLeast(1)
                for (i in 0 until chapterPages) {
                    val pageInfo = PdfDocument.PageInfo.Builder(A4_WIDTH_PT, A4_HEIGHT_PT, pageNumber++).create()
                    val page = pdf.startPage(pageInfo)
                    val canvas = page.canvas
                    canvas.drawColor(Color.WHITE)
                    canvas.save()
                    canvas.scale(scale, scale)
                    canvas.translate(0f, -(i * a4CssHeightPx).toFloat())
                    webView.draw(canvas)
                    canvas.restore()
                    pdf.finishPage(page)
                }
            }
            if (pageNumber == 1) return@withContext null
            pdf.writeTo(buf)
            buf.toByteArray()
        } finally {
            pdf.close()
            detachAndDestroy(webView, rootGroup)
        }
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
                val paragraphs = chapterText.split(PARAGRAPH_SPLIT_REGEX)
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
            .replace(HEAD_REGEX, "")
            .replace(SCRIPT_REGEX, "")
            .replace(STYLE_REGEX, "")
            .replace(BR_REGEX, "\n")
            .replace(BLOCK_END_REGEX, "</$1>\n\n")
            .replace(CELL_END_REGEX, "</$1> ")
        val spanned = Html.fromHtml(bodyOnly, Html.FROM_HTML_MODE_COMPACT)
        return spanned.toString()
            .replace('\u00A0', ' ')
            .replace('\u200B', ' ')
            .replace('\uFEFF', ' ')
            .replace('\uFFFC', ' ') // object replacement char for stripped <img> tags
            .replace(MULTI_SPACE_REGEX, " ")
            .replace(TRAIL_SPACE_REGEX, "\n")
            .replace(LEAD_SPACE_REGEX, "\n")
            .replace(MULTI_NEWLINE_REGEX, "\n\n")
            .trim()
    }
}
