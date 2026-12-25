package com.bolt.pdf.ui

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.view.OrientationEventListener
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.BorderColor
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FindInPage
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bolt.pdf.OrientationMode
import com.bolt.pdf.PageLayoutMode
import com.bolt.pdf.PdfViewModel
import com.bolt.pdf.ReaderUiState
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import uniffi.pdf_core.HighlightRecord
import uniffi.pdf_core.NormalizedRect
import uniffi.pdf_core.PageDimension
import uniffi.pdf_core.PageTextContent
import uniffi.pdf_core.SearchMatch
import java.text.Normalizer
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt


internal data class VisualChar(
    val text: String,
    val rect: NormalizedRect,
    val charIndex: Int,
    val origListIdx: Int,
    val lineIdx: Int,
    val lineIsRtl: Boolean,
    val isDropCap: Boolean = false
)

internal class VisualPageText(
    val chars: List<VisualChar>
)

private val visualPageCache = WeakHashMap<PageTextContent, VisualPageText>()

internal fun getVisualPageText(content: PageTextContent): VisualPageText {
    visualPageCache[content]?.let { return it }

    data class RawItem(
        val text: String,
        val rect: NormalizedRect,
        val charIndex: Int,
        val origIdx: Int,
        val midY: Float,
        val midX: Float,
        val height: Float
    )

    val validItems = content.chars.mapIndexedNotNull { idx, ch ->
        val r = ch.rect
        if (r.right > r.left && r.bottom > r.top) {
            val cleanText = Normalizer.normalize(ch.text, Normalizer.Form.NFKC)
            RawItem(
                text = cleanText,
                rect = r,
                charIndex = ch.charIndex.toInt(),
                origIdx = idx,
                midY = (r.top + r.bottom) * 0.5f,
                midX = (r.left + r.right) * 0.5f,
                height = (r.bottom - r.top).coerceAtLeast(0.005f)
            )
        } else null
    }

    if (validItems.isEmpty()) {
        return VisualPageText(emptyList()).also { visualPageCache[content] = it }
    }

    val sortedHeights = validItems.map { it.height }.sorted()
    val medianH = sortedHeights[sortedHeights.size / 2].coerceAtLeast(0.005f)
    val dropCapThreshold = medianH * 1.65f

    // Cluster normal-height NON-MARK base characters into lines first so tall
    // diacritics/tanween (e.g. "اً") never spawn phantom lines above their base word.
    val baseNormalItems = validItems
        .filter { !isCombiningMark(it.text) && it.height <= dropCapThreshold }
        .sortedBy { it.midY }
    val markItems = validItems.filter { isCombiningMark(it.text) }
    val dropCapItems = validItems.filter { !isCombiningMark(it.text) && it.height > dropCapThreshold }

    val lines = mutableListOf<MutableList<RawItem>>()
    for (item in baseNormalItems) {
        val targetLine = lines.lastOrNull()?.takeIf { line ->
            val lineMidY = line.map { it.midY }.average().toFloat()
            abs(item.midY - lineMidY) < medianH * 0.58f
        }
        if (targetLine != null) {
            targetLine.add(item)
        } else {
            lines.add(mutableListOf(item))
        }
    }

    // Attach combining marks (harakat / tanween) to the closest base line
    for (m in markItems) {
        if (lines.isEmpty()) {
            lines.add(mutableListOf(m))
        } else {
            val bestLine = lines.minByOrNull { line ->
                val lineMidY = line.map { it.midY }.average().toFloat()
                abs(m.midY - lineMidY)
            }
            bestLine?.add(m)
        }
    }

    // Attach any tall drop-caps to the line whose top edge is closest to the drop-cap's top edge
    for (dc in dropCapItems) {
        if (lines.isEmpty()) {
            lines.add(mutableListOf(dc))
        } else {
            val bestLine = lines.minByOrNull { line ->
                val lineTop = line.minOf { it.rect.top }
                abs(dc.rect.top - lineTop)
            }
            bestLine?.add(dc)
        }
    }

    val visualChars = ArrayList<VisualChar>(validItems.size)
    lines.forEachIndexed { lineIdx, rawLineItems ->
        val lineIsRtl = isPredominantlyRtl(rawLineItems.map { it.text })
        val ordered = if (lineIsRtl) {
            rawLineItems.sortedByDescending { it.midX }
        } else {
            rawLineItems.sortedBy { it.midX }
        }
        // Deduplicate faux-bold / double-drawn glyphs & duplicate combining marks
        // (text is already NFKC-normalized so different Arabic Presentation Forms match).
        // Use a tight fraction of the glyph's OWN width so legitimate adjacent identical
        // letters (e.g. "ll" in "Skill", "ff" in "Offline", "لل" in "اللغة", "//" in URLs)
        // are NEVER falsely deleted.
        val deduped = ArrayList<RawItem>(ordered.size)
        val yTol = medianH * 0.25f
        for (item in ordered) {
            val itemW = (item.rect.right - item.rect.left).coerceAtLeast(0.001f)
            val isMark = isCombiningMark(item.text)
            val xTol = if (isMark) medianH * 0.45f else itemW * 0.35f
            val isDuplicate = deduped.any { prev ->
                prev.text == item.text &&
                    abs(prev.midX - item.midX) < xTol &&
                    abs(prev.midY - item.midY) < yTol
            }
            if (!isDuplicate) {
                deduped.add(item)
            }
        }
        // Ensure combining diacritics (tashkeel) always follow their base letter, never precede it
        val normalizedOrder = ArrayList<RawItem>(deduped.size)
        val pendingMarks = mutableListOf<RawItem>()
        var lastBaseItem: RawItem? = null
        for (item in deduped) {
            val isMark = isCombiningMark(item.text)
            if (isMark) {
                val base = lastBaseItem
                if (base != null && abs(base.midX - item.midX) < medianH * 1.1f) {
                    normalizedOrder.add(item)
                } else {
                    pendingMarks.add(item)
                }
            } else {
                normalizedOrder.add(item)
                lastBaseItem = item
                if (pendingMarks.isNotEmpty()) {
                    normalizedOrder.addAll(pendingMarks)
                    pendingMarks.clear()
                }
            }
        }
        if (pendingMarks.isNotEmpty()) {
            normalizedOrder.addAll(pendingMarks)
        }
        for (item in normalizedOrder) {
            visualChars.add(
                VisualChar(
                    text = item.text,
                    rect = item.rect,
                    charIndex = item.charIndex,
                    origListIdx = item.origIdx,
                    lineIdx = lineIdx,
                    lineIsRtl = lineIsRtl,
                    isDropCap = item.height > dropCapThreshold
                )
            )
        }
    }

    return VisualPageText(visualChars).also { visualPageCache[content] = it }
}

internal fun findNearestCharIndex(content: PageTextContent, normX: Float, normY: Float): Int {
    val vChars = getVisualPageText(content).chars
    if (vChars.isEmpty()) return -1
    // Exact containment hit check first so character selection never skips to a neighbor
    for (i in vChars.indices) {
        val r = vChars[i].rect
        if (normX in r.left..r.right && normY in r.top..r.bottom) {
            return i
        }
    }
    var bestIdx = -1
    var bestDist = Float.MAX_VALUE
    for (i in vChars.indices) {
        val r = vChars[i].rect
        val cx = (r.left + r.right) / 2f
        val cy = (r.top + r.bottom) / 2f
        val dy = abs(cy - normY)
        val dx = abs(cx - normX)
        val dist = dy * 4f + dx
        if (dist < bestDist) {
            bestDist = dist
            bestIdx = i
        }
    }
    return if (bestIdx >= 0) bestIdx else 0
}

private fun isCombiningMark(text: String): Boolean {
    return text.isNotEmpty() && text.all { ch ->
        val t = Character.getType(ch)
        t == Character.NON_SPACING_MARK.toInt() ||
            t == Character.COMBINING_SPACING_MARK.toInt() ||
            t == Character.ENCLOSING_MARK.toInt()
    }
}

private fun isWordSeparatorChar(text: String): Boolean {
    if (text.isEmpty()) return true
    return text.all { ch ->
        ch.isWhitespace() ||
            ch == '\u00A0' || ch == '\u200B' || ch == '\uFEFF' ||
            ch in ".,،؛؟;:!?()[]{}«»\"'—–-/•…·*+|\\<>="
    }
}

private fun computeLineSpaceThreshold(lineChars: List<VisualChar>): Float {
    val widths = lineChars
        .filter { !isCombiningMark(it.text) }
        .map { it.rect.right - it.rect.left }
        .filter { it > 0.001f }
        .sorted()
    val medianWidth = if (widths.isNotEmpty()) widths[widths.size / 2] else 0.01f
    // Non-joining Arabic letters (ا د ذ ر ز و ة) have a natural internal kerning gap
    // around 0.18-0.26x of median glyph width. Use 0.34x so words are never split mid-word
    // while genuine inter-word spaces are still detected.
    return (medianWidth * 0.34f).coerceAtLeast(0.003f)
}

private fun hasWordGapBetween(
    prev: VisualChar,
    cur: VisualChar,
    isRtl: Boolean,
    spaceThreshold: Float
): Boolean {
    if (isCombiningMark(prev.text) || isCombiningMark(cur.text)) return false
    val gap = if (isRtl) {
        prev.rect.left - cur.rect.right
    } else {
        cur.rect.left - prev.rect.right
    }
    return gap > spaceThreshold
}

internal fun expandToWord(content: PageTextContent, index: Int): Pair<Int, Int> {
    val vChars = getVisualPageText(content).chars
    if (vChars.isEmpty()) return 0 to 0
    val safeIndex = index.coerceIn(0, vChars.lastIndex)
    val anchor = vChars[safeIndex]
    val lineIdx = anchor.lineIdx
    val isRtl = anchor.lineIsRtl

    // If user long-pressed directly on whitespace or punctuation, select only that single item
    if (isWordSeparatorChar(anchor.text)) {
        return safeIndex to safeIndex
    }

    val lineChars = vChars.filter { it.lineIdx == lineIdx }
    val spaceThreshold = computeLineSpaceThreshold(lineChars)

    var start = safeIndex
    var end = safeIndex
    while (start > 0) {
        val prev = vChars[start - 1]
        val cur = vChars[start]
        if (prev.lineIdx != lineIdx) break
        if (isWordSeparatorChar(prev.text)) break
        if (hasWordGapBetween(prev, cur, isRtl, spaceThreshold)) break
        start--
    }
    while (end < vChars.lastIndex) {
        val cur = vChars[end]
        val next = vChars[end + 1]
        if (next.lineIdx != lineIdx) break
        if (isWordSeparatorChar(next.text)) break
        if (hasWordGapBetween(cur, next, isRtl, spaceThreshold)) break
        end++
    }
    return start to end
}

internal fun buildSelection(
    content: PageTextContent,
    pageIndex: Int,
    startListIdx: Int,
    endListIdx: Int
): ActiveTextSelection {
    val vChars = getVisualPageText(content).chars
    if (vChars.isEmpty()) {
        return ActiveTextSelection(
            pageIndex = pageIndex,
            startListIdx = 0,
            endListIdx = 0,
            startCharIndex = 0,
            endCharIndex = 0,
            rects = emptyList(),
            handles = SelectionHandleBounds(0f, 0f, 0f, 0f, 0f, 0f),
            selectedText = ""
        )
    }

    val lo = min(startListIdx, endListIdx).coerceIn(0, vChars.lastIndex)
    val hi = max(startListIdx, endListIdx).coerceIn(0, vChars.lastIndex)
    val selected = vChars.subList(lo, hi + 1)

    val byLine = selected.groupBy { it.lineIdx }
    val mergedRects = byLine.values.map { lineChars ->
        val normalOnLine = lineChars.filter { !it.isDropCap }.ifEmpty { lineChars }
        var left = Float.MAX_VALUE
        var right = -Float.MAX_VALUE
        for (ch in lineChars) {
            left = min(left, ch.rect.left)
            right = max(right, ch.rect.right)
        }
        var top = Float.MAX_VALUE
        var bottom = -Float.MAX_VALUE
        for (ch in normalOnLine) {
            top = min(top, ch.rect.top)
            bottom = max(bottom, ch.rect.bottom)
        }
        NormalizedRect(left = left, top = top, right = right, bottom = bottom)
    }

    val text = byLine.values.joinToString("\n") { lineChars ->
        buildLogicalLineText(lineChars)
    }

    val firstChar = selected.first()
    val lastChar = selected.last()
    val firstLineRect = mergedRects.firstOrNull()
    val lastLineRect = mergedRects.lastOrNull()

    val handles = if (firstLineRect != null && lastLineRect != null) {
        SelectionHandleBounds(
            startX = if (firstChar.lineIsRtl) firstLineRect.right else firstLineRect.left,
            startTop = firstLineRect.top,
            startBottom = firstLineRect.bottom,
            endX = if (lastChar.lineIsRtl) lastLineRect.left else lastLineRect.right,
            endTop = lastLineRect.top,
            endBottom = lastLineRect.bottom,
            startOnLeftEdge = !firstChar.lineIsRtl,
            endOnLeftEdge = lastChar.lineIsRtl
        )
    } else {
        SelectionHandleBounds(0f, 0f, 0f, 0f, 0f, 0f)
    }

    val minOrigCharIdx = selected.minOf { it.charIndex }
    val maxOrigCharIdx = selected.maxOf { it.charIndex }

    return ActiveTextSelection(
        pageIndex = pageIndex,
        startListIdx = lo,
        endListIdx = hi,
        startCharIndex = minOrigCharIdx,
        endCharIndex = maxOrigCharIdx,
        rects = mergedRects,
        handles = handles,
        selectedText = text
    )
}

internal fun isStrongLtrChar(text: String): Boolean {
    for (ch in text) {
        val dir = Character.getDirectionality(ch)
        if (dir == Character.DIRECTIONALITY_LEFT_TO_RIGHT ||
            dir == Character.DIRECTIONALITY_EUROPEAN_NUMBER ||
            dir == Character.DIRECTIONALITY_ARABIC_NUMBER
        ) {
            return true
        }
    }
    return false
}

private val DOUBLED_ARABIC_MARK_PAIR_REGEX = Regex("([\\u0621-\\u064A])([\\u064B-\\u065F\\u0670]+)\\1\\2")

private fun sanitizeCopiedText(raw: String): String {
    if (raw.isEmpty()) return raw
    // Convert Arabic Presentation Forms (A/B) and ligatures (e.g., Lam-Alef, fi, fl) into
    // standard logical Unicode characters so copied Arabic words stay properly connected.
    val normalized = Normalizer.normalize(raw, Normalizer.Form.NFKC)
    val sb = StringBuilder(normalized.length)
    var lastMark: Char? = null
    for (ch in normalized) {
        when (ch) {
            '\u200B', '\u200E', '\u200F', '\uFEFF', '\u00AD' -> continue
            else -> {
                val t = Character.getType(ch)
                val isMark = t == Character.NON_SPACING_MARK.toInt() ||
                    t == Character.COMBINING_SPACING_MARK.toInt() ||
                    t == Character.ENCLOSING_MARK.toInt()
                if (isMark) {
                    // Drop accidental spaces immediately before a combining diacritic (haraka)
                    if (sb.isNotEmpty() && sb[sb.length - 1] == ' ') {
                        sb.deleteCharAt(sb.length - 1)
                    }
                    // Drop duplicate consecutive identical marks (e.g. doubled shadda/fatha)
                    if (ch == lastMark) continue
                    lastMark = ch
                } else {
                    lastMark = null
                }
                sb.append(ch)
            }
        }
    }
    // Collapse faux-bold / double-drawn Arabic letter+haraka pairs (e.g., "كلّلّ" -> "كلّ")
    // where PDFium emits the base letter and its diacritic twice at slightly shifted coordinates.
    var cleaned = sb.toString()
    var prev: String
    do {
        prev = cleaned
        cleaned = DOUBLED_ARABIC_MARK_PAIR_REGEX.replace(cleaned, "$1$2")
    } while (cleaned != prev)
    return cleaned
}

internal fun extractPageLogicalText(content: PageTextContent): String {
    // Use geometric line extraction for pages containing Arabic/RTL characters, because
    // PDFium's raw `fullText` often emits Arabic glyphs in visual LTR order (e.g. "ةيقيقحلا"
    // instead of "الحقيقية", "نم" instead of "من"). For pure LTR/ASCII pages, prefer PDFium's
    // own logical `fullText` stream for exact spacing and line breaks.
    val hasRtl = content.fullText.any { ch ->
        when (Character.getDirectionality(ch)) {
            Character.DIRECTIONALITY_RIGHT_TO_LEFT,
            Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> true
            else -> false
        }
    }

    if (!hasRtl) {
        val direct = sanitizeCopiedText(
            content.fullText
                .replace("\r\n", "\n")
                .replace('\r', '\n')
        )
            .lines()
            .joinToString("\n") { it.trimEnd() }
            .trim()
        if (direct.isNotBlank()) {
            return direct
        }
    }

    val vChars = getVisualPageText(content).chars
    if (vChars.isEmpty()) {
        return sanitizeCopiedText(
            content.fullText
                .replace("\r\n", "\n")
                .replace('\r', '\n')
        )
            .lines()
            .joinToString("\n") { it.trimEnd() }
            .trim()
    }
    return vChars
        .groupBy { it.lineIdx }
        .values
        .joinToString("\n") { lineChars -> buildLogicalLineText(lineChars) }
        .trim()
}

internal fun buildLogicalLineText(lineChars: List<VisualChar>): String {
    if (lineChars.isEmpty()) return ""
    val isRtl = lineChars.first().lineIsRtl
    val spaceThreshold = computeLineSpaceThreshold(lineChars)

    // Reconstruct tokens in visual reading order, inserting spaces ONLY between
    // non-combining base glyphs (never splitting words around Arabic harakat/tashkeel),
    // and keeping embedded LTR runs (Latin/numbers) left-to-right on RTL lines.
    val rawTokens = ArrayList<Pair<String, Boolean>>(lineChars.size * 2)
    var lastBase: VisualChar? = null
    for (cur in lineChars) {
        val curIsMark = isCombiningMark(cur.text)
        val prevBase = lastBase
        if (!curIsMark && prevBase != null) {
            val gap = if (isRtl) {
                prevBase.rect.left - cur.rect.right
            } else {
                cur.rect.left - prevBase.rect.right
            }
            val hasSpace = prevBase.text.any { it.isWhitespace() } || cur.text.any { it.isWhitespace() }
            val alreadySpaced = rawTokens.lastOrNull()?.first == " "
            if (!hasSpace && !alreadySpaced && gap > spaceThreshold) {
                rawTokens.add(" " to false)
            }
        }
        val strongLtr = if (curIsMark) {
            rawTokens.lastOrNull()?.second == true
        } else {
            isStrongLtrChar(cur.text)
        }
        rawTokens.add(cur.text to strongLtr)
        if (!curIsMark) {
            lastBase = cur
        }
    }

    val joined = if (!isRtl) {
        // On LTR-dominant lines (e.g. "Flutter Cross Platform • الأنظمة التعليمية"),
        // reverse contiguous strong-RTL Arabic runs back to logical reading order.
        val isStrongRtl: (String) -> Boolean = { s ->
            s.any { ch ->
                val d = Character.getDirectionality(ch)
                d == Character.DIRECTIONALITY_RIGHT_TO_LEFT ||
                    d == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC
            }
        }
        // Group each base token with its trailing combining marks so reversing an RTL
        // run on an LTR-dominant line never puts harakat BEFORE their base letter.
        val result = StringBuilder(rawTokens.size)
        var idx = 0
        while (idx < rawTokens.size) {
            if (isStrongRtl(rawTokens[idx].first)) {
                val runStart = idx
                var runEnd = idx
                var j = idx + 1
                while (j < rawTokens.size) {
                    val tok = rawTokens[j].first
                    if (isStrongRtl(tok) || isCombiningMark(tok)) {
                        runEnd = j
                        j++
                    } else if (tok == " " && j + 1 < rawTokens.size && isStrongRtl(rawTokens[j + 1].first)) {
                        j++
                    } else {
                        break
                    }
                }
                val clusters = mutableListOf<String>()
                var p = runStart
                while (p <= runEnd) {
                    val cb = StringBuilder(rawTokens[p].first)
                    p++
                    while (p <= runEnd && isCombiningMark(rawTokens[p].first)) {
                        cb.append(rawTokens[p].first)
                        p++
                    }
                    clusters.add(cb.toString())
                }
                for (k in clusters.lastIndex downTo 0) {
                    result.append(clusters[k])
                }
                idx = runEnd + 1
            } else {
                result.append(rawTokens[idx].first)
                idx++
            }
        }
        result.toString()
    } else {
        // On RTL lines, reverse contiguous strong-LTR runs (allowing internal spaces/punctuation between LTR words)
        val result = StringBuilder(rawTokens.size)
        var idx = 0
        while (idx < rawTokens.size) {
            if (rawTokens[idx].second) {
                val runStart = idx
                var runEnd = idx
                var j = idx + 1
                while (j < rawTokens.size) {
                    if (rawTokens[j].second) {
                        runEnd = j
                        j++
                    } else if (rawTokens[j].first == " " || rawTokens[j].first in listOf(".", ",", "-", "_", "/", ":")) {
                        // Include separator only if followed by another LTR token
                        if (j + 1 < rawTokens.size && rawTokens[j + 1].second) {
                            j++
                        } else {
                            break
                        }
                    } else {
                        break
                    }
                }
                for (k in runEnd downTo runStart) {
                    result.append(rawTokens[k].first)
                }
                idx = runEnd + 1
            } else {
                result.append(rawTokens[idx].first)
                idx++
            }
        }
        result.toString()
    }
    return sanitizeCopiedText(joined)
}

internal fun mergeLineRects(rects: List<NormalizedRect>): List<NormalizedRect> {
    if (rects.isEmpty()) return emptyList()
    val merged = mutableListOf<NormalizedRect>()
    var cur = rects[0]
    for (i in 1 until rects.size) {
        val next = rects[i]
        val curMidY = (cur.top + cur.bottom) / 2f
        val nextMidY = (next.top + next.bottom) / 2f
        val lineHeight = (cur.bottom - cur.top).coerceAtLeast(0.005f)
        if (abs(curMidY - nextMidY) < lineHeight * 0.6f) {
            cur = NormalizedRect(
                left = min(cur.left, next.left),
                top = min(cur.top, next.top),
                right = max(cur.right, next.right),
                bottom = max(cur.bottom, next.bottom)
            )
        } else {
            merged.add(cur)
            cur = next
        }
    }
    merged.add(cur)
    return merged
}

internal fun hasStrongDirection(text: String): Boolean {
    for (ch in text) {
        when (Character.getDirectionality(ch)) {
            Character.DIRECTIONALITY_LEFT_TO_RIGHT,
            Character.DIRECTIONALITY_RIGHT_TO_LEFT,
            Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC,
            Character.DIRECTIONALITY_LEFT_TO_RIGHT_EMBEDDING,
            Character.DIRECTIONALITY_LEFT_TO_RIGHT_OVERRIDE,
            Character.DIRECTIONALITY_RIGHT_TO_LEFT_EMBEDDING,
            Character.DIRECTIONALITY_RIGHT_TO_LEFT_OVERRIDE -> return true
        }
    }
    return false
}

internal fun isPredominantlyRtl(texts: List<String>): Boolean {
    var rtl = 0
    var ltr = 0
    for (text in texts) {
        for (ch in text) {
            when (Character.getDirectionality(ch)) {
                Character.DIRECTIONALITY_RIGHT_TO_LEFT,
                Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC,
                Character.DIRECTIONALITY_RIGHT_TO_LEFT_EMBEDDING,
                Character.DIRECTIONALITY_RIGHT_TO_LEFT_OVERRIDE -> rtl++
                Character.DIRECTIONALITY_LEFT_TO_RIGHT,
                Character.DIRECTIONALITY_LEFT_TO_RIGHT_EMBEDDING,
                Character.DIRECTIONALITY_LEFT_TO_RIGHT_OVERRIDE -> ltr++
            }
        }
    }
    return rtl > ltr
}
