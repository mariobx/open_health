package md.thomas.openoura.cards.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import md.thomas.openoura.homelab.ManziSync
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.obsCard
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

private const val DIRECT_PDF_CONNECT_TIMEOUT_MS = 10_000
private const val DIRECT_PDF_READ_TIMEOUT_MS = 30_000
private const val MAX_DIRECT_PDF_BYTES = 48L * 1024L * 1024L
private const val MAX_HTTPS_REDIRECTS = 4

/**
 * Pure-JVM helpers for PDF cache file naming and direct HTTPS PDF candidate detection.
 */
object PdfPaperCache {

    fun cacheFileFor(cacheDir: File, citationKey: String): File {
        val safeName = ManziSync.sanitizePaperFilename(citationKey) ?: "paper.pdf"
        return File(File(cacheDir, "papers"), safeName)
    }

    fun isCachedPdfValid(file: File): Boolean {
        if (!file.isFile || file.length() < 32L) return false
        val prefix = ManziSync.readPrefixBytes(file, 32)
        return ManziSync.isValidPdfHeader(prefix)
    }

    fun isDirectHttpsPdfCandidate(ref: CitationRef): Boolean {
        if (!ref.url.startsWith("https://")) return false
        if (ref.kind == CitationSourceKind.WIKIPEDIA) return false
        if (ref.kind == CitationSourceKind.PDF || ref.kind == CitationSourceKind.ARXIV) return true
        val lower = ref.url.lowercase(Locale.US)
        return lower.endsWith(".pdf")
    }

    /**
     * Resolves or downloads a PDF for [ref] into `context.cacheDir/papers/<safeName>.pdf`.
     * Returns `null` when [ref] is Wikipedia, `pubmed_abstract_only`, or unavailable as a valid PDF,
     * signaling the caller to open [CitationRef.url] externally via [openExternalHttpsUrl].
     */
    fun resolveOrDownloadPdf(context: Context, ref: CitationRef): File? {
        if (ref.kind == CitationSourceKind.WIKIPEDIA) return null

        val dest = cacheFileFor(context.cacheDir, ref.key)
        if (isCachedPdfValid(dest)) return dest

        // 1. Check Manzi Hub `/api/papers` index (with Basic Auth header + disk/memory cache).
        val hubEntry = ManziSync.lookupCachedPaper(context, ref.key)
        if (hubEntry != null) {
            if (hubEntry.isPubmedAbstractOnly && !isDirectHttpsPdfCandidate(ref)) {
                return null
            }
            if (hubEntry.isOpenPdf) {
                val downloaded = ManziSync.downloadPaperPdf(context, hubEntry, dest).getOrNull()
                if (downloaded != null && isCachedPdfValid(downloaded)) {
                    return downloaded
                }
            }
        }

        // 2. Direct open-access HTTPS PDF (CitationSourceKind.PDF, ARXIV, or .pdf HTTPS URL).
        if (isDirectHttpsPdfCandidate(ref)) {
            val direct = downloadDirectHttpsPdf(ref.url, dest)
            if (direct != null && isCachedPdfValid(direct)) {
                return direct
            }
        }

        return null
    }

    private fun downloadDirectHttpsPdf(initialUrl: String, destFile: File): File? {
        var currentUrl = initialUrl.trim()
        if (!currentUrl.startsWith("https://")) return null

        val parent = destFile.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        val tmp = File(parent ?: destFile.absoluteFile.parentFile, "${destFile.name}.https.tmp")

        var hops = 0
        while (hops <= MAX_HTTPS_REDIRECTS) {
            var conn: HttpURLConnection? = null
            try {
                if (tmp.exists()) tmp.delete()
                conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = false
                    connectTimeout = DIRECT_PDF_CONNECT_TIMEOUT_MS
                    readTimeout = DIRECT_PDF_READ_TIMEOUT_MS
                    useCaches = false
                    setRequestProperty("Accept", "application/pdf,*/*;q=0.8")
                }
                val code = conn.responseCode
                if (code in 301..308) {
                    val location = conn.getHeaderField("Location")?.trim() ?: return null
                    val resolved = URL(URL(currentUrl), location).toString()
                    if (!resolved.startsWith("https://")) return null
                    currentUrl = resolved
                    hops++
                    continue
                }
                if (code !in 200..299) return null

                var total = 0L
                conn.inputStream.use { input ->
                    FileOutputStream(tmp).use { output ->
                        val buf = ByteArray(8 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            total += n
                            if (total > MAX_DIRECT_PDF_BYTES) return null
                            output.write(buf, 0, n)
                        }
                        output.flush()
                    }
                }
                if (!isCachedPdfValid(tmp)) return null
                atomicMove(tmp, destFile)
                return destFile
            } catch (_: Throwable) {
                return null
            } finally {
                conn?.disconnect()
                if (tmp.exists()) runCatching { tmp.delete() }
            }
        }
        return null
    }

    private fun atomicMove(src: File, dst: File) {
        try {
            Files.move(
                src.toPath(),
                dst.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}

private sealed interface ActivePaperModal {
    data class Loading(val ref: CitationRef) : ActivePaperModal
    data class Ready(val ref: CitationRef, val pdfFile: File) : ActivePaperModal
}

/**
 * Root CompositionLocal provider that intercepts [CitationRef] taps across the entire app:
 * - Wikipedia citations open externally immediately via [openExternalHttpsUrl].
 * - Cached PDFs open immediately in [PdfPaperViewerDialog].
 * - Hub `"open_pdf"` entries (via `/api/papers`) and direct HTTPS PDFs download into
 *   `cacheDir/papers/<safeName>.pdf`, verify `%PDF-`, and render in [PdfPaperViewerDialog].
 * - Paywalled (`pubmed_abstract_only`) or offline citations fall back gracefully to [openExternalHttpsUrl].
 */
@Composable
fun CitationPdfHost(
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var modalState by remember { mutableStateOf<ActivePaperModal?>(null) }
    var activeLoadJob by remember { mutableStateOf<Job?>(null) }

    val opener: (Context, CitationRef) -> Unit = remember(scope) {
        { ctx, ref ->
            activeLoadJob?.cancel()
            activeLoadJob = null
            if (ref.kind == CitationSourceKind.WIKIPEDIA) {
                openExternalHttpsUrl(ctx, ref.url)
            } else {
                val cached = PdfPaperCache.cacheFileFor(ctx.cacheDir, ref.key)
                if (PdfPaperCache.isCachedPdfValid(cached)) {
                    modalState = ActivePaperModal.Ready(ref, cached)
                } else {
                    modalState = ActivePaperModal.Loading(ref)
                    val appCtx = ctx.applicationContext
                    activeLoadJob = scope.launch {
                        val resolved = try {
                            withContext(Dispatchers.IO) {
                                PdfPaperCache.resolveOrDownloadPdf(appCtx, ref)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Throwable) {
                            null
                        }
                        if (modalState != ActivePaperModal.Loading(ref)) return@launch
                        if (resolved != null) {
                            modalState = ActivePaperModal.Ready(ref, resolved)
                        } else {
                            modalState = null
                            openExternalHttpsUrl(ctx, ref.url)
                        }
                    }
                }
            }
        }
    }

    CompositionLocalProvider(LocalCitationOpener provides opener) {
        content()

        when (val active = modalState) {
            null -> Unit
            is ActivePaperModal.Loading -> PdfLoadingDialog(
                ref = active.ref,
                onOpenExternal = { ctx ->
                    activeLoadJob?.cancel()
                    activeLoadJob = null
                    modalState = null
                    openExternalHttpsUrl(ctx, active.ref.url)
                },
                onDismiss = {
                    activeLoadJob?.cancel()
                    activeLoadJob = null
                    modalState = null
                },
            )
            is ActivePaperModal.Ready -> PdfPaperViewerDialog(
                ref = active.ref,
                pdfFile = active.pdfFile,
                onDismiss = { modalState = null },
            )
        }
    }
}

@Composable
private fun PdfLoadingDialog(
    ref: CitationRef,
    onOpenExternal: (Context) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = Obs.colors
    val context = LocalContext.current
    val isNightSpec = Obs.isNightSpec
    val btnShape = RoundedCornerShape(if (isNightSpec) 10.dp else 6.dp)

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .obsCard(padding = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = ref.key,
                fontFamily = Obs.mono,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.link,
            )
            Text(
                text = ref.title,
                fontFamily = Obs.prose,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                color = colors.ink,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "Checking hub and loading PDF...",
                fontFamily = Obs.mono,
                fontSize = 11.sp,
                color = colors.muted,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Open external ↗",
                    modifier = Modifier
                        .clip(btnShape)
                        .border(BorderStroke(1.dp, colors.rule), btnShape)
                        .clickable(role = Role.Button) { onOpenExternal(context) }
                        .padding(horizontal = 11.dp, vertical = 6.dp),
                    fontFamily = Obs.mono,
                    fontSize = 11.sp,
                    color = colors.link,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Cancel",
                    modifier = Modifier
                        .clip(btnShape)
                        .border(BorderStroke(1.dp, colors.rule), btnShape)
                        .clickable(role = Role.Button, onClick = onDismiss)
                        .padding(horizontal = 11.dp, vertical = 6.dp),
                    fontFamily = Obs.mono,
                    fontSize = 11.sp,
                    color = colors.ink2,
                )
            }
        }
    }
}

private const val MAX_CACHED_PDF_PAGES = 4

private class SafePdfSession(
    val pfd: ParcelFileDescriptor,
    val renderer: PdfRenderer,
    val pageCount: Int,
    val pageAspects: List<Float>,
) {
    val mutex = Mutex()

    suspend fun renderPageBitmap(pageIndex: Int, targetWidthPx: Int): Bitmap? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                if (pageIndex !in 0 until pageCount) return@withLock null
                renderer.openPage(pageIndex).use { page ->
                    val aspect = max(1, page.height).toFloat() / max(1, page.width).toFloat()
                    val widthPx = targetWidthPx.coerceIn(480, 2800)
                    val heightPx = max(1, (widthPx * aspect).roundToInt()).coerceAtMost(4096)
                    val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(AndroidColor.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bitmap
                }
            }
        }

    suspend fun closeAsync() {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                runCatching { renderer.close() }
                runCatching { pfd.close() }
            }
        }
    }

    companion object {
        suspend fun open(pdfFile: File): SafePdfSession = withContext(Dispatchers.IO) {
            val pfd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
            try {
                val renderer = PdfRenderer(pfd)
                val count = renderer.pageCount
                val aspects = List(count) { idx ->
                    renderer.openPage(idx).use { page ->
                        val w = max(1, page.width)
                        val h = max(1, page.height)
                        w.toFloat() / h.toFloat()
                    }
                }
                SafePdfSession(pfd, renderer, count, aspects)
            } catch (t: Throwable) {
                runCatching { pfd.close() }
                throw t
            }
        }
    }
}

/**
 * Dependency-free native in-app PDF viewer built on [PdfRenderer] and [ParcelFileDescriptor].
 * Supports continuous scrollable pages, Prev/Next page controls, `1x / 1.75x / 2.5x` zoom chips,
 * pinch and double-tap zoom with pan, and an `"Open external ↗"` fallback action.
 */
@Composable
fun PdfPaperViewerDialog(
    ref: CitationRef,
    pdfFile: File,
    onDismiss: () -> Unit,
) {
    val colors = Obs.colors
    val context = LocalContext.current
    val density = LocalDensity.current
    val isNightSpec = Obs.isNightSpec
    val scope = rememberCoroutineScope()

    var session by remember(pdfFile.absolutePath) { mutableStateOf<SafePdfSession?>(null) }
    var loadError by remember(pdfFile.absolutePath) { mutableStateOf<String?>(null) }
    val pageBitmaps = remember(pdfFile.absolutePath) { mutableStateMapOf<Int, Bitmap>() }
    val lruOrder = remember(pdfFile.absolutePath) { ArrayDeque<Int>() }

    fun putLruBitmap(pageIndex: Int, bitmap: Bitmap) {
        val prev = pageBitmaps.put(pageIndex, bitmap)
        if (prev != null && prev !== bitmap && !prev.isRecycled) {
            prev.recycle()
        }
        lruOrder.remove(pageIndex)
        lruOrder.addLast(pageIndex)
        while (lruOrder.size > MAX_CACHED_PDF_PAGES) {
            val evicted = lruOrder.removeFirst()
            pageBitmaps.remove(evicted)?.let { old ->
                if (!old.isRecycled) old.recycle()
            }
        }
    }

    val zoomPresets = remember { listOf(1f, 1.75f, 2.5f) }
    var zoomScale by remember(pdfFile.absolutePath) { mutableFloatStateOf(1f) }
    var panOffset by remember(pdfFile.absolutePath) { mutableStateOf(Offset.Zero) }

    val listState = rememberLazyListState()
    val currentPageIndex by remember {
        derivedStateOf { listState.firstVisibleItemIndex }
    }

    LaunchedEffect(pdfFile.absolutePath) {
        loadError = null
        val opened = runCatching { SafePdfSession.open(pdfFile) }
        opened.onSuccess { s ->
            if (s.pageCount <= 0) {
                s.closeAsync()
                loadError = "PDF contains zero pages."
            } else {
                session = s
            }
        }.onFailure { err ->
            loadError = "Could not open PDF (${err.javaClass.simpleName})."
        }
    }

    DisposableEffect(pdfFile.absolutePath) {
        onDispose {
            val active = session
            session = null
            lruOrder.clear()
            val bitmapsToRecycle = pageBitmaps.values.toList()
            pageBitmaps.clear()
            bitmapsToRecycle.forEach { if (!it.isRecycled) it.recycle() }
            if (active != null) {
                scope.launch(Dispatchers.IO) { active.closeAsync() }
            }
        }
    }

    val targetWidthPx = remember(density, zoomScale) {
        val baseWidthPx = with(density) { 420.dp.roundToPx() }
        val hiResFactor = if (zoomScale > 1.3f) 2.2f else 1.5f
        (baseWidthPx * hiResFactor).roundToInt()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val pillShape = RoundedCornerShape(if (isNightSpec) 10.dp else 6.dp)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.paper)
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            // Header bar: Paper citation key, title, Open external, Close.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (isNightSpec) colors.surface else colors.paper)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = ref.key,
                            fontFamily = Obs.mono,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.link,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = ref.title,
                            fontFamily = Obs.prose,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.ink,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = "Open external ↗",
                        modifier = Modifier
                            .clip(pillShape)
                            .background(if (isNightSpec) colors.surfaceElevated else colors.paper)
                            .border(BorderStroke(1.dp, colors.rule), pillShape)
                            .clickable(role = Role.Button) { openExternalHttpsUrl(context, ref.url) }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.link,
                        maxLines = 1,
                        softWrap = false,
                    )
                    Text(
                        text = "Close",
                        modifier = Modifier
                            .clip(pillShape)
                            .background(if (isNightSpec) colors.surfaceElevated else colors.paper)
                            .border(BorderStroke(1.dp, colors.rule), pillShape)
                            .clickable(role = Role.Button, onClick = onDismiss)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.ink,
                        maxLines = 1,
                        softWrap = false,
                    )
                }

                // Controls bar: Page counter, Prev / Next, and 1x / 1.75x / 2.5x zoom chips.
                val activeSession = session
                if (activeSession != null) {
                    val totalPages = activeSession.pageCount
                    val visiblePage = (currentPageIndex + 1).coerceIn(1, totalPages)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            val canPrev = currentPageIndex > 0
                            val canNext = currentPageIndex < totalPages - 1
                            PdfControlChip(
                                label = "‹ Prev",
                                enabled = canPrev,
                                active = false,
                                onClick = {
                                    if (canPrev) {
                                        scope.launch {
                                            listState.animateScrollToItem((currentPageIndex - 1).coerceAtLeast(0))
                                        }
                                    }
                                },
                            )
                            Text(
                                text = "$visiblePage / $totalPages",
                                fontFamily = Obs.mono,
                                fontSize = 11.sp,
                                color = colors.ink2,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                            PdfControlChip(
                                label = "Next ›",
                                enabled = canNext,
                                active = false,
                                onClick = {
                                    if (canNext) {
                                        scope.launch {
                                            listState.animateScrollToItem((currentPageIndex + 1).coerceAtMost(totalPages - 1))
                                        }
                                    }
                                },
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            for (preset in zoomPresets) {
                                val label = if (preset == 1f) "1x" else "${preset}x"
                                val active = kotlin.math.abs(zoomScale - preset) < 0.12f
                                PdfControlChip(
                                    label = label,
                                    enabled = true,
                                    active = active,
                                    onClick = {
                                        zoomScale = preset
                                        if (preset <= 1.01f) panOffset = Offset.Zero
                                    },
                                )
                            }
                        }
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .background(colors.rule),
            )

            val activeSession = session
            val errorText = loadError
            when {
                errorText != null -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp)
                            .obsCard(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = errorText,
                            fontFamily = Obs.prose,
                            fontSize = 14.sp,
                            color = colors.ink,
                        )
                        Text(
                            text = "Open external source ↗",
                            modifier = Modifier.clickable { openExternalHttpsUrl(context, ref.url) },
                            fontFamily = Obs.mono,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.link,
                        )
                    }
                }

                activeSession == null -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Opening PDF pages...",
                            fontFamily = Obs.mono,
                            fontSize = 12.sp,
                            color = colors.muted,
                        )
                    }
                }

                else -> {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .clipToBounds()
                            .pointerInput(Unit) {
                                detectTapGestures(
                                    onDoubleTap = {
                                        val nextZoom = when {
                                            zoomScale < 1.5f -> 1.75f
                                            zoomScale < 2.2f -> 2.5f
                                            else -> 1f
                                        }
                                        zoomScale = nextZoom
                                        if (nextZoom <= 1.01f) panOffset = Offset.Zero
                                    },
                                )
                            }
                            .then(
                                if (zoomScale > 1.01f) {
                                    Modifier.pointerInput(zoomScale) {
                                        detectTransformGestures { _, pan, zoom, _ ->
                                            val updatedScale = (zoomScale * zoom).coerceIn(1f, 3.2f)
                                            zoomScale = updatedScale
                                            if (updatedScale <= 1.01f) {
                                                panOffset = Offset.Zero
                                            } else {
                                                val maxPanX = size.width * (updatedScale - 1f) * 0.5f
                                                val maxPanY = size.height * (updatedScale - 1f) * 0.5f
                                                panOffset = Offset(
                                                    x = (panOffset.x + pan.x).coerceIn(-maxPanX, maxPanX),
                                                    y = (panOffset.y + pan.y).coerceIn(-maxPanY, maxPanY),
                                                )
                                            }
                                        }
                                    }
                                } else {
                                    Modifier
                                }
                            ),
                    ) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    scaleX = zoomScale
                                    scaleY = zoomScale
                                    translationX = panOffset.x
                                    translationY = panOffset.y
                                },
                            contentPadding = PaddingValues(14.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            items(
                                count = activeSession.pageCount,
                                key = { idx -> "pdf-page-$idx" },
                            ) { pageIndex ->
                                val aspect = activeSession.pageAspects.getOrElse(pageIndex) { 0.77f }
                                val bitmap = pageBitmaps[pageIndex]

                                LaunchedEffect(pageIndex, targetWidthPx) {
                                    val existing = pageBitmaps[pageIndex]?.takeUnless { it.isRecycled }
                                    if (existing == null || existing.width < targetWidthPx - 120) {
                                        val rendered = activeSession.renderPageBitmap(pageIndex, targetWidthPx)
                                        if (rendered != null) {
                                            putLruBitmap(pageIndex, rendered)
                                        }
                                    } else {
                                        lruOrder.remove(pageIndex)
                                        lruOrder.addLast(pageIndex)
                                    }
                                }

                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .aspectRatio(aspect.coerceIn(0.4f, 2.2f))
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(Color.White)
                                            .border(BorderStroke(1.dp, colors.rule), RoundedCornerShape(6.dp)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (bitmap != null) {
                                            Image(
                                                bitmap = bitmap.asImageBitmap(),
                                                contentDescription = "${ref.key} page ${pageIndex + 1}",
                                                contentScale = ContentScale.FillWidth,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        } else {
                                            Text(
                                                text = "Rendering page ${pageIndex + 1}...",
                                                fontFamily = Obs.mono,
                                                fontSize = 11.sp,
                                                color = Color(0xFF555555),
                                            )
                                        }
                                    }
                                    Text(
                                        text = "Page ${pageIndex + 1} of ${activeSession.pageCount}",
                                        fontFamily = Obs.mono,
                                        fontSize = 10.sp,
                                        color = colors.muted,
                                        modifier = Modifier.align(Alignment.End),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfControlChip(
    label: String,
    enabled: Boolean,
    active: Boolean,
    onClick: () -> Unit,
) {
    val colors = Obs.colors
    val isNightSpec = Obs.isNightSpec
    val shape = RoundedCornerShape(if (isNightSpec) 8.dp else 5.dp)
    val bg = when {
        active && isNightSpec -> colors.accentAction
        active -> colors.ink
        isNightSpec -> colors.surfaceElevated
        else -> colors.paper
    }
    val border = when {
        active && isNightSpec -> colors.accentAction
        active -> colors.ink
        else -> colors.rule
    }
    val fg = when {
        active -> colors.paper
        enabled -> colors.ink2
        else -> colors.muted.copy(alpha = 0.45f)
    }

    Text(
        text = label,
        modifier = Modifier
            .clip(shape)
            .background(bg)
            .border(BorderStroke(0.9.dp, border), shape)
            .then(if (enabled) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        fontFamily = Obs.mono,
        fontSize = 10.sp,
        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
        color = fg,
        maxLines = 1,
        softWrap = false,
    )
}
