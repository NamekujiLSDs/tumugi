package cc.namekuji.tumugi.ui.reader

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.text.HtmlCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import cc.namekuji.tumugi.data.*
import cc.namekuji.tumugi.model.CbzBookInfo
import cc.namekuji.tumugi.model.CbzParser
import cc.namekuji.tumugi.model.EpubChapter
import cc.namekuji.tumugi.service.TumugiMediaListenerService
import cc.namekuji.tumugi.ui.settings.SettingsScreen
import cc.namekuji.tumugi.ui.settings.SettingsViewModel
import cc.namekuji.tumugi.ui.theme.isColorLight
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.ln

private val DARK_BG_HEXES = setOf("#121212", "#1A2332", "#000000", "#0D0D0D")
private val EPUB_ONLY_TILES = setOf(QuickMenuTile.AUTO_SCROLL, QuickMenuTile.RSVP)
private val SCRIPT_TAG_REGEX = Regex("(?is)<script[^>]*>.*?</script>")
private val STYLE_CLOSE_TAG_REGEX = Regex("</style", RegexOption.IGNORE_CASE)
private val HEAD_OR_STYLE_REGEX = Regex("(?is)<(head|style|rt|rp)[^>]*>.*?</\\1>")
private val HTML_TAG_REGEX = Regex("<[^>]*>")
private val RSVP_SPLIT_REGEX = Regex("[\\s、。，．,.！？!?\n]+")

private fun parseColorOrDefault(hex: String, defaultColor: Color): Color {
    return try {
        Color(android.graphics.Color.parseColor(hex))
    } catch (_: Exception) {
        defaultColor
    }
}

private class TouchDragState {
    var startX: Float = 0f
    var startY: Float = 0f
    var isDragging: Boolean = false
    var startedAtEdgeBack: Boolean = false
    var startedAtEdgeFwd: Boolean = false
}

@Composable
fun ReaderScreen(
    viewModel: ReaderViewModel,
    bookId: String,
    onBackClick: () -> Unit,
    volumeKeyEventFlow: SharedFlow<Int>,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val view = LocalView.current

    val book by viewModel.book.collectAsState()
    val epubInfo by viewModel.epubInfo.collectAsState()
    val cbzInfo by viewModel.cbzInfo.collectAsState()
    val settings by viewModel.appSettings.collectAsState()
    val currentHtmlContent by viewModel.currentChapterContent.collectAsState()
    val currentChapterScrollPos by viewModel.currentChapterScrollPos.collectAsState()
    val showMenu by viewModel.showMenu.collectAsState()
    val isForeground by viewModel.isForeground.collectAsState()
    val remoteJumpCount by viewModel.remoteJumpCount.collectAsState()

    var showRsvpDialog by rememberSaveable { mutableStateOf(false) }
    var showBrightnessDialog by rememberSaveable { mutableStateOf(false) }
    var showTocModal by rememberSaveable { mutableStateOf(false) }
    var showQuickSettingsModal by rememberSaveable { mutableStateOf(false) }

    // 画面常時オン制御（画面離脱時は必ず解除）
    LaunchedEffect(settings.keepScreenOn) {
        view.keepScreenOn = settings.keepScreenOn
    }
    DisposableEffect(Unit) {
        onDispose {
            view.keepScreenOn = false
        }
    }

    // 画面輝度制御 (ReaderScreen 表示中のみ適用し、離脱時にシステム自動へ戻す)
    val activity = context as? Activity
    LaunchedEffect(Unit) {
        if (!settings.restoreBrightness && settings.brightnessValue >= 0f) {
            viewModel.updateSettings { it.copy(brightnessValue = -1f) }
        }
    }
    LaunchedEffect(settings.brightnessValue) {
        activity?.let { act ->
            val window = act.window
            val params = window.attributes
            val target = if (settings.brightnessValue >= 0f) settings.brightnessValue.coerceIn(0.05f, 1f) else -1f
            if (params.screenBrightness != target) {
                params.screenBrightness = target
                window.attributes = params
            }
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> viewModel.resumeReadingTracker()
                Lifecycle.Event.ON_PAUSE,
                Lifecycle.Event.ON_STOP -> viewModel.pauseReadingTracker()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.pauseReadingTracker()
            activity?.let { act ->
                val window = act.window
                val params = window.attributes
                params.screenBrightness = -1f
                window.attributes = params
            }
        }
    }

    val currentBook = book
    val readerBgColor = remember(
        currentBook?.formatType,
        settings.epubBackgroundColor,
        settings.epubEnableNightEyeStrainMode
    ) {
        when {
            currentBook?.formatType == BookFormat.CBZ -> Color.Black
            settings.epubEnableNightEyeStrainMode -> Color.Black
            else -> parseColorOrDefault(settings.epubBackgroundColor, Color.White)
        }
    }

    LaunchedEffect(readerBgColor, settings.enableFullscreen, showMenu) {
        activity?.let { act ->
            val window = act.window
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            if (settings.enableFullscreen && !showMenu) {
                controller.hide(WindowInsetsCompat.Type.systemBars())
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
                val isLight = isColorLight(readerBgColor)
                controller.isAppearanceLightStatusBars = isLight
                controller.isAppearanceLightNavigationBars = isLight
                window.statusBarColor = readerBgColor.toArgb()
                window.navigationBarColor = readerBgColor.toArgb()
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            activity?.let { act ->
                val window = act.window
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    LaunchedEffect(bookId) {
        viewModel.loadBook(bookId)
    }

    BackHandler {
        if (showMenu) {
            viewModel.hideMenu()
        } else {
            onBackClick()
        }
    }

    if (currentBook == null) {
        Box(modifier = Modifier.fillMaxSize().background(readerBgColor), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    val density = LocalDensity.current
    var containerHeightDp by remember { mutableIntStateOf(800) }
    val isFullscreenActive = settings.enableFullscreen && !showMenu

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(readerBgColor)
            .onSizeChanged { size ->
                val dp = with(density) { size.height.toDp().value.toInt() }
                if (dp > 0 && dp != containerHeightDp) {
                    containerHeightDp = dp
                }
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(if (!isFullscreenActive) Modifier.statusBarsPadding() else Modifier)
                .padding(top = settings.readerTopMargin.dp, bottom = settings.readerBottomMargin.dp)
        ) {
            if (currentBook.formatType == BookFormat.CBZ) {
                // ページ表示は initialPage を最初にしか見ないので、ほかの端末の位置へ移ったときは作り直す
                key(remoteJumpCount) {
                    CbzContentView(
                        cbzInfo = cbzInfo,
                        settings = settings,
                        initialPage = currentBook.currentChapterIndex,
                        volumeKeyEventFlow = volumeKeyEventFlow,
                        onPageChanged = { page ->
                            viewModel.recordUserInteraction()
                            viewModel.updateProgress(page, 0f)
                        },
                        onToggleMenu = { viewModel.toggleMenu() }
                    )
                }
            } else {
                EpubContentView(
                    htmlContent = currentHtmlContent,
                    settings = settings,
                    currentIndex = currentBook.currentChapterIndex,
                    chaptersCount = epubInfo?.chapters?.size ?: 0,
                    targetScrollPosition = currentChapterScrollPos,
                    containerHeightDp = containerHeightDp,
                    showMenu = showMenu,
                    isForeground = isForeground,
                    volumeKeyEventFlow = volumeKeyEventFlow,
                    onProgressChanged = { index, scroll ->
                        viewModel.updateProgress(index, scroll)
                    },
                    onToggleMenu = { viewModel.toggleMenu() },
                    onNavigateChapter = { nextIndex, initialScroll ->
                        viewModel.loadEpubChapter(nextIndex, initialScroll)
                    },
                    onUserInteraction = { viewModel.recordUserInteraction() },
                    onSettingsChanged = { transform -> viewModel.updateSettings(transform) }
                )
            }
        }

        val blueLightEnabled = if (currentBook.formatType == BookFormat.CBZ) {
            settings.cbzEnableBlueLightFilter
        } else {
            settings.epubEnableBlueLightFilter
        }
        val blueLightOpacity = if (currentBook.formatType == BookFormat.CBZ) {
            settings.cbzBlueLightFilterOpacity
        } else {
            settings.epubBlueLightFilterOpacity
        }
        if (blueLightEnabled) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF8F6B4A).copy(alpha = blueLightOpacity.coerceIn(0f, 1f)))
            )
        }

        if (showMenu) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { viewModel.hideMenu() }
                    )
            )
        }

        AnimatedVisibility(
            visible = showMenu,
            enter = fadeIn() + slideInVertically(initialOffsetY = { -it }),
            exit = fadeOut() + slideOutVertically(targetOffsetY = { -it }),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            TopQuickMenu(
                title = currentBook.title,
                onBack = onBackClick
            )
        }

        AnimatedVisibility(
            visible = showMenu,
            enter = fadeIn() + slideInVertically(initialOffsetY = { it }),
            exit = fadeOut() + slideOutVertically(targetOffsetY = { it }),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            BottomQuickMenu(
                settings = settings,
                currentBook = currentBook,
                epubChapters = epubInfo?.chapters,
                onSettingsChanged = { transform -> viewModel.updateSettings(transform) },
                onChapterSelected = { chapterIndex, initialScroll ->
                    if (currentBook.formatType == BookFormat.EPUB) {
                        viewModel.loadEpubChapter(chapterIndex, initialScroll)
                    } else {
                        viewModel.updateProgress(chapterIndex, initialScroll ?: 0f)
                    }
                },
                onOpenToc = { showTocModal = true },
                onOpenSettings = { showQuickSettingsModal = true },
                onRsvpClick = { showRsvpDialog = true },
                onBrightnessClick = { showBrightnessDialog = true },
                onAddBookmark = {
                    viewModel.addBookmark()
                    Toast.makeText(context, "しおりを追加しました", Toast.LENGTH_SHORT).show()
                }
            )
        }

        if (showRsvpDialog) {
            RsvpDialog(
                htmlContent = currentHtmlContent,
                settings = settings,
                onUserInteraction = { viewModel.recordUserInteraction() },
                onDismiss = { showRsvpDialog = false },
                onSettingsChanged = { transform -> viewModel.updateSettings(transform) }
            )
        }

        if (showBrightnessDialog) {
            BrightnessDialog(
                settings = settings,
                onSettingsChanged = { transform -> viewModel.updateSettings(transform) },
                onDismiss = { showBrightnessDialog = false }
            )
        }

        if (showTocModal) {
            TocFullScreenModal(
                chapters = epubInfo?.chapters ?: emptyList(),
                currentIndex = currentBook.currentChapterIndex,
                onChapterSelected = {
                    viewModel.loadEpubChapter(it, null)
                    showTocModal = false
                    viewModel.hideMenu()
                },
                onDismiss = { showTocModal = false }
            )
        }

        if (showQuickSettingsModal) {
            Dialog(
                onDismissRequest = { showQuickSettingsModal = false },
                properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = true)
            ) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    val settingsViewModel: SettingsViewModel = org.koin.androidx.compose.koinViewModel()
                    SettingsScreen(
                        viewModel = settingsViewModel,
                        onBackClick = { showQuickSettingsModal = false }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CbzContentView(
    cbzInfo: CbzBookInfo?,
    settings: AppSettings,
    initialPage: Int,
    volumeKeyEventFlow: SharedFlow<Int>,
    onPageChanged: (Int) -> Unit,
    onToggleMenu: () -> Unit
) {
    val pages = cbzInfo?.imagePaths ?: emptyList()
    if (pages.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = Color.White)
        }
        return
    }

    val safeInitial = initialPage.coerceIn(0, pages.lastIndex)
    val pagerState = rememberPagerState(initialPage = safeInitial, pageCount = { pages.size })
    val context = LocalContext.current

    LaunchedEffect(pagerState.currentPage) {
        onPageChanged(pagerState.currentPage)
    }

    val latestEnableVolNav by rememberUpdatedState(settings.enableVolumeKeyNav)
    val latestDebounce by rememberUpdatedState(settings.volumeKeyDebounceMs)
    var lastVolNavTime by remember { mutableLongStateOf(0L) }
    LaunchedEffect(volumeKeyEventFlow) {
        volumeKeyEventFlow.collect { keyCode ->
            if (!latestEnableVolNav) return@collect
            val now = SystemClock.elapsedRealtime()
            if (now - lastVolNavTime < latestDebounce) return@collect
            lastVolNavTime = now

            val nextPage = if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
                (pagerState.currentPage + 1).coerceAtMost(pages.lastIndex)
            } else {
                (pagerState.currentPage - 1).coerceAtLeast(0)
            }
            if (nextPage != pagerState.currentPage) {
                pagerState.animateScrollToPage(nextPage)
            }
        }
    }

    val colorFilter = remember(settings.cbzGrayscale, settings.cbzInvertColor, settings.cbzEnableNightEyeStrainMode) {
        when {
            settings.cbzEnableNightEyeStrainMode -> {
                ColorFilter.colorMatrix(
                    ColorMatrix(
                        floatArrayOf(
                            0.35f, 0.35f, 0.35f, 0f, 0f,
                            0f, 0f, 0f, 0f, 0f,
                            0f, 0f, 0f, 0f, 0f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            }
            settings.cbzInvertColor -> {
                ColorFilter.colorMatrix(
                    ColorMatrix(
                        floatArrayOf(
                            -1f, 0f, 0f, 0f, 255f,
                            0f, -1f, 0f, 0f, 255f,
                            0f, 0f, -1f, 0f, 255f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            }
            settings.cbzGrayscale -> ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
            else -> null
        }
    }

    HorizontalPager(
        state = pagerState,
        reverseLayout = settings.cbzDirection == CbzDirection.RTL,
        key = { pages[it] },
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onToggleMenu
            )
    ) { pageIndex ->
        val virtualPath = pages[pageIndex]
        val pageFile by produceState<File?>(initialValue = null, virtualPath) {
            value = withContext(Dispatchers.IO) {
                CbzParser.getPageFile(context, virtualPath)
            }
        }

        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val file = pageFile
            if (file != null) {
                val request = remember(file.absolutePath, context) {
                    ImageRequest.Builder(context)
                        .data(file)
                        .crossfade(false)
                        .build()
                }
                AsyncImage(
                    model = request,
                    contentDescription = "ページ ${pageIndex + 1}",
                    contentScale = ContentScale.Fit,
                    colorFilter = colorFilter,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                CircularProgressIndicator(color = Color.White)
            }
        }
    }
}

private fun computeScrollStepExpr(
    amountKey: String,
    direction: EpubDirection,
    cssWidth: Int,
    cssHeight: Int,
    fontSize: Int,
    lineSpacing: Float
): String {
    val pageSpan = if (direction == EpubDirection.VERTICAL) cssWidth else cssHeight
    return when (amountKey) {
        "PAGE_05" -> "($pageSpan * 0.5)"
        "PAGE_03" -> "($pageSpan * 0.3)"
        "LINES_3" -> "($fontSize * $lineSpacing * 3)"
        "LINES_5" -> "($fontSize * $lineSpacing * 5)"
        "LINES_10" -> "($fontSize * $lineSpacing * 10)"
        else -> "$pageSpan"
    }
}

private suspend fun copyUriToLocalCache(
    context: Context,
    uriStr: String?,
    prefix: String,
    defaultExt: String
): String? {
    if (uriStr.isNullOrBlank()) return null
    return withContext(Dispatchers.IO) {
        try {
            val hash = uriStr.hashCode().toString()
            val lower = uriStr.lowercase()
            val ext = when {
                lower.endsWith(".otf") -> "otf"
                lower.endsWith(".ttf") -> "ttf"
                lower.endsWith(".png") -> "png"
                lower.endsWith(".webp") -> "webp"
                lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "jpg"
                else -> defaultExt
            }
            val tempFile = File(context.cacheDir, "${prefix}${hash}.$ext")
            if (tempFile.exists() && tempFile.length() > 0) {
                return@withContext "file://${tempFile.absolutePath}"
            }
            context.cacheDir.listFiles()?.forEach { file ->
                if (file.name.startsWith(prefix) && file.name != tempFile.name) {
                    file.delete()
                }
            }
            val uri = Uri.parse(uriStr)
            context.contentResolver.openInputStream(uri)?.use { input ->
                tempFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            if (tempFile.exists() && tempFile.length() > 0) {
                "file://${tempFile.absolutePath}"
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }
}

@Composable
fun EpubContentView(
    htmlContent: String,
    settings: AppSettings,
    currentIndex: Int,
    chaptersCount: Int,
    targetScrollPosition: Float,
    containerHeightDp: Int,
    showMenu: Boolean,
    isForeground: Boolean,
    volumeKeyEventFlow: SharedFlow<Int>,
    onProgressChanged: (Int, Float) -> Unit,
    onToggleMenu: () -> Unit,
    onNavigateChapter: (Int, Float?) -> Unit,
    onUserInteraction: () -> Unit,
    onSettingsChanged: ((AppSettings) -> AppSettings) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var webViewInstance by remember { mutableStateOf<WebView?>(null) }
    var cssWidth by remember { mutableIntStateOf(360) }
    var cssHeight by remember { mutableIntStateOf(640) }

    var pullDirection by remember { mutableIntStateOf(0) }
    var pullProgress by remember { mutableFloatStateOf(0f) }
    val dragState = remember { TouchDragState() }

    val tapStepExpr = remember(
        settings.navTapScrollAmount,
        settings.epubDirection,
        cssWidth,
        cssHeight,
        settings.epubFontSize,
        settings.epubLineSpacing
    ) {
        computeScrollStepExpr(
            settings.navTapScrollAmount,
            settings.epubDirection,
            cssWidth,
            cssHeight,
            settings.epubFontSize,
            settings.epubLineSpacing
        )
    }

    val volumeStepExpr = remember(
        settings.navVolumeScrollAmount,
        settings.epubDirection,
        cssWidth,
        cssHeight,
        settings.epubFontSize,
        settings.epubLineSpacing
    ) {
        computeScrollStepExpr(
            settings.navVolumeScrollAmount,
            settings.epubDirection,
            cssWidth,
            cssHeight,
            settings.epubFontSize,
            settings.epubLineSpacing
        )
    }

    var isPageReady by remember { mutableStateOf(false) }

    // 最新値をリスナーから参照するための rememberUpdatedState
    val latestSettings by rememberUpdatedState(settings)
    val latestCurrentIndex by rememberUpdatedState(currentIndex)
    val latestChaptersCount by rememberUpdatedState(chaptersCount)
    val latestTargetScrollPos by rememberUpdatedState(targetScrollPosition)
    val latestTapStepExpr by rememberUpdatedState(tapStepExpr)
    val latestVolumeStepExpr by rememberUpdatedState(volumeStepExpr)
    val latestOnProgressChanged by rememberUpdatedState(onProgressChanged)
    val latestOnToggleMenu by rememberUpdatedState(onToggleMenu)
    val latestOnNavigateChapter by rememberUpdatedState(onNavigateChapter)
    val latestOnUserInteraction by rememberUpdatedState(onUserInteraction)
    val latestIsPageReady by rememberUpdatedState(isPageReady)

    var autoScrollCountdown by remember { mutableIntStateOf(0) }
    LaunchedEffect(settings.enableAutoScroll) {
        if (settings.enableAutoScroll && settings.countdownSeconds > 0) {
            autoScrollCountdown = settings.countdownSeconds
            while (autoScrollCountdown > 0) {
                delay(1000L)
                autoScrollCountdown--
            }
        } else {
            autoScrollCountdown = 0
        }
    }

    // 自動スクロール（メニュー表示中やバックグラウンド時は一時停止）
    LaunchedEffect(
        webViewInstance,
        settings.enableAutoScroll,
        settings.autoScrollSpeed,
        settings.epubDirection,
        isPageReady,
        autoScrollCountdown,
        showMenu,
        isForeground
    ) {
        val webView = webViewInstance ?: return@LaunchedEffect
        if (settings.enableAutoScroll && isPageReady && autoScrollCountdown == 0 && !showMenu && isForeground) {
            val step = settings.autoScrollSpeed * 0.2f
            val isVertical = settings.epubDirection == EpubDirection.VERTICAL
            while (true) {
                delay(30L)
                latestOnUserInteraction()
                if (isVertical) {
                    webView.evaluateJavascript("window.scrollBy(-$step, 0);", null)
                } else {
                    webView.evaluateJavascript("window.scrollBy(0, $step);", null)
                }
            }
        }
    }

    // 音量ボタン検知（EPUB）
    var lastVolumeKeyTime by remember { mutableLongStateOf(0L) }
    LaunchedEffect(volumeKeyEventFlow) {
        volumeKeyEventFlow.collect { keyCode ->
            val s = latestSettings
            latestOnUserInteraction()
            if (s.enableAutoScroll && keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
                onSettingsChanged { it.copy(enableAutoScroll = false) }
                return@collect
            }
            if (s.enableVolumeKeyNav) {
                val now = SystemClock.elapsedRealtime()
                if (now - lastVolumeKeyTime < s.volumeKeyDebounceMs) return@collect
                lastVolumeKeyTime = now

                val isNext = keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
                val isVertical = s.epubDirection == EpubDirection.VERTICAL
                val webView = webViewInstance ?: return@collect
                val js = getPageNavigationJs(
                    isForward = isNext,
                    isVertical = isVertical,
                    stepExpr = latestVolumeStepExpr
                )
                val idx = latestCurrentIndex
                val total = latestChaptersCount
                webView.evaluateJavascript(js) { res ->
                    if (res?.trim() == "true") {
                        if (isNext && idx < total - 1) {
                            latestOnNavigateChapter(idx + 1, null)
                        } else if (!isNext && idx > 0) {
                            latestOnNavigateChapter(idx - 1, null)
                        }
                    }
                }
            }
        }
    }

    var localFontPath by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(settings.epubCustomFontUri) {
        localFontPath = copyUriToLocalCache(context, settings.epubCustomFontUri, "active_reader_font_", "ttf")
    }

    var localBgImagePath by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(settings.epubBackgroundType, settings.epubBackgroundImageUri) {
        localBgImagePath = if (settings.epubBackgroundType == BackgroundType.IMAGE) {
            copyUriToLocalCache(context, settings.epubBackgroundImageUri, "active_reader_bg_", "jpg")
        } else {
            null
        }
    }

    // HTML / 構造キーを追跡し、CSS変更のみの場合はリロードせず高速差し替えする
    var loadedStructureKey by remember { mutableStateOf<Triple<String, EpubDirection, Int>?>(null) }

    LaunchedEffect(
        webViewInstance,
        htmlContent,
        localFontPath,
        localBgImagePath,
        containerHeightDp,
        settings.epubFontSize,
        settings.epubLineSpacing,
        settings.epubMargin,
        settings.epubDirection,
        settings.epubBackgroundType,
        settings.epubBackgroundColor,
        settings.epubTextColor,
        settings.epubRubySize,
        settings.showRuby,
        settings.epubCustomCss,
        settings.forceCssOverwrite,
        settings.epubEnableNightEyeStrainMode
    ) {
        val webView = webViewInstance ?: return@LaunchedEffect
        if (htmlContent.isEmpty()) return@LaunchedEffect

        val isVertical = settings.epubDirection == EpubDirection.VERTICAL
        val structureKey = Triple(htmlContent, settings.epubDirection, if (isVertical) containerHeightDp else 0)

        val bgColor = settings.epubBackgroundColor
        val textColor = settings.epubTextColor
        val imp = if (settings.forceCssOverwrite) " !important" else ""
        val selector = if (settings.forceCssOverwrite) "body, body *" else "body"

        val defaultFontUrl = "file:///android_asset/fonts/NotoSansJP-Regular.ttf"
        val safeFontPath = localFontPath?.replace("'", "\\'")
        val customFontCss = if (safeFontPath != null) {
            """
            @font-face {
                font-family: 'CustomFont';
                src: url('$safeFontPath');
            }
            $selector { font-family: 'CustomFont', sans-serif$imp; }
            """.trimIndent()
        } else {
            """
            @font-face {
                font-family: 'NotoSansJP';
                src: url('$defaultFontUrl');
            }
            $selector { font-family: 'NotoSansJP', sans-serif$imp; }
            """.trimIndent()
        }

        val safeBgImage = localBgImagePath?.replace("'", "\\'")
        val backgroundCss = if (settings.epubBackgroundType == BackgroundType.IMAGE && safeBgImage != null) {
            """
            body {
                background-image: url('$safeBgImage');
                background-size: cover;
                background-repeat: no-repeat;
                background-attachment: fixed;
            }
            """.trimIndent()
        } else {
            "body { background-color: $bgColor; }"
        }

        val dirSelector = if (settings.forceCssOverwrite) "html, body, div, p, span, section, article" else "html, body"
        val directionCss = if (isVertical) {
            """
            $dirSelector {
                writing-mode: vertical-rl$imp;
                -webkit-writing-mode: vertical-rl$imp;
            }
            html, body {
                height: ${containerHeightDp}px !important;
            }
            body {
                margin: 0;
                padding: ${settings.epubMargin}px;
                box-sizing: border-box;
            }
            img { max-height: 80vh; width: auto; }
            """.trimIndent()
        } else {
            """
            $dirSelector {
                writing-mode: horizontal-tb$imp;
                -webkit-writing-mode: horizontal-tb$imp;
            }
            body {
                margin: 0;
                padding: ${settings.epubMargin}px;
                box-sizing: border-box;
            }
            img { max-width: 100%; height: auto; }
            """.trimIndent()
        }

        val rubyCss = if (!settings.showRuby || settings.epubRubySize == 0.0f) {
            "rt, rp { display: none !important; }"
        } else {
            "rt { font-size: ${settings.epubRubySize}em$imp; display: ruby-text$imp; }"
        }
        val nightModeCss = if (settings.epubEnableNightEyeStrainMode) {
            "body, body * { background-color: #000000 !important; background-image: none !important; color: #FF3B30 !important; }"
        } else {
            ""
        }
        val safeCustomCss = settings.epubCustomCss.replace(STYLE_CLOSE_TAG_REGEX, "")

        val styleBody = """
            * {
                -webkit-user-select: text !important;
                user-select: text !important;
            }
            ::selection { background: rgba(128, 128, 128, 0.3) !important; }
            ::-webkit-selection { background: rgba(128, 128, 128, 0.3) !important; }
            $selector {
                font-size: ${settings.epubFontSize}px$imp;
                line-height: ${settings.epubLineSpacing}$imp;
                color: $textColor$imp;
            }
            $rubyCss
            img { max-width: 100%; height: auto; }
            $backgroundCss
            $customFontCss
            $directionCss
            $nightModeCss
            $safeCustomCss
        """.trimIndent()

        if (loadedStructureKey == structureKey && isPageReady) {
            val quotedCss = JSONObject.quote(styleBody)
            webView.evaluateJavascript(
                "(function(){ var s = document.getElementById('tumugi-style'); if (s) { s.textContent = $quotedCss; } })()",
                null
            )
            return@LaunchedEffect
        }

        loadedStructureKey = structureKey
        isPageReady = false
        if (!isVertical) {
            webView.scrollTo(0, 0)
        }

        val viewportTag = """<meta name="viewport" content="width=device-width, initial-scale=1.0, minimum-scale=1.0, maximum-scale=1.0, user-scalable=no">"""
        val styleTag = """<style id="tumugi-style">$styleBody</style>"""
        val headContent = "$viewportTag\n$styleTag"

        val sanitizedHtml = htmlContent.replace(SCRIPT_TAG_REGEX, "")
        val processedHtml = when {
            sanitizedHtml.contains("</head>", ignoreCase = true) -> {
                val idx = sanitizedHtml.indexOf("</head>", ignoreCase = true)
                sanitizedHtml.substring(0, idx) + headContent + sanitizedHtml.substring(idx)
            }
            sanitizedHtml.contains("<head>", ignoreCase = true) -> {
                val idx = sanitizedHtml.indexOf("<head>", ignoreCase = true) + 6
                sanitizedHtml.substring(0, idx) + headContent + sanitizedHtml.substring(idx)
            }
            else -> "$headContent$sanitizedHtml"
        }

        webView.loadDataWithBaseURL("file:///", processedHtml, "text/html", "UTF-8", null)
    }

    // セーフティフォールバックタイマー
    LaunchedEffect(htmlContent, isPageReady) {
        if (!isPageReady && htmlContent.isNotEmpty()) {
            delay(1200L)
            if (!isPageReady) {
                isPageReady = true
            }
        }
    }

    // ライフサイクル連動 (WebView onPause / onResume)
    DisposableEffect(lifecycleOwner, webViewInstance) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> webViewInstance?.onPause()
                Lifecycle.Event.ON_RESUME -> webViewInstance?.onResume()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val handler = remember { Handler(Looper.getMainLooper()) }
    val isDarkBg = remember(settings.epubBackgroundColor, settings.epubEnableNightEyeStrainMode) {
        settings.epubEnableNightEyeStrainMode ||
            settings.epubBackgroundColor.uppercase() in DARK_BG_HEXES ||
            !isColorLight(parseColorOrDefault(settings.epubBackgroundColor, Color.White))
    }
    val spinnerBgColor = remember(settings.epubBackgroundColor, settings.epubEnableNightEyeStrainMode) {
        if (settings.epubEnableNightEyeStrainMode) Color.Black
        else parseColorOrDefault(settings.epubBackgroundColor, Color.White)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            factory = { ctx ->
                val isDebuggable = (ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
                WebView.setWebContentsDebuggingEnabled(isDebuggable)

                var lastReportedProgress = -1f
                WebView(ctx).apply {
                    webViewInstance = this
                    val webSettings = this.settings
                    @Suppress("SetJavaScriptEnabled")
                    webSettings.javaScriptEnabled = true
                    webSettings.domStorageEnabled = true
                    webSettings.allowFileAccess = true
                    webSettings.allowContentAccess = true
                    isHorizontalScrollBarEnabled = true
                    isVerticalScrollBarEnabled = true
                    setBackgroundColor(android.graphics.Color.TRANSPARENT)
                    isFocusable = true
                    isFocusableInTouchMode = true

                    addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                        val densityVal = resources.displayMetrics.density
                        val w = (width / densityVal).toInt()
                        val h = (height / densityVal).toInt()
                        if (w > 0 && w != cssWidth) cssWidth = w
                        if (h > 0 && h != cssHeight) cssHeight = h
                    }

                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            handler.removeCallbacksAndMessages(null)
                            handler.postDelayed({
                                val s = latestSettings
                                val targetPos = latestTargetScrollPos
                                val isVertical = s.epubDirection == EpubDirection.VERTICAL
                                if (targetPos > 0.001f) {
                                    if (isVertical) {
                                        val js = """
                                            (function(){
                                                var el = document.documentElement;
                                                var range = el.scrollWidth - el.clientWidth;
                                                if (range <= 0) return;
                                                var initialX = window.scrollX || el.scrollLeft;
                                                var targetX = (initialX <= 1) ? -($targetPos * range) : range - ($targetPos * range);
                                                window.scrollTo(targetX, 0);
                                            })()
                                        """.trimIndent()
                                        view?.evaluateJavascript(js) {
                                            handler.postDelayed({ isPageReady = true }, 180)
                                        }
                                    } else {
                                        val js = """
                                            (function(){
                                                var el = document.documentElement;
                                                var range = el.scrollHeight - el.clientHeight;
                                                if (range <= 0) return;
                                                window.scrollTo(0, $targetPos * range);
                                            })()
                                        """.trimIndent()
                                        view?.evaluateJavascript(js) {
                                            handler.postDelayed({ isPageReady = true }, 180)
                                        }
                                    }
                                } else {
                                    if (isVertical) {
                                        val js = """
                                            (function(){
                                                var el = document.documentElement;
                                                var range = el.scrollWidth - el.clientWidth;
                                                if (range <= 0) return;
                                                var initialX = window.scrollX || el.scrollLeft;
                                                window.scrollTo((initialX <= 1) ? 0 : range, 0);
                                            })()
                                        """.trimIndent()
                                        view?.evaluateJavascript(js) {
                                            handler.postDelayed({ isPageReady = true }, 180)
                                        }
                                    } else {
                                        view?.scrollTo(0, 0)
                                        handler.postDelayed({ isPageReady = true }, 180)
                                    }
                                }
                            }, 120)
                        }
                    }

                    setOnScrollChangeListener { _, _, _, _, _ ->
                        if (!latestIsPageReady) return@setOnScrollChangeListener
                        latestOnUserInteraction()
                        val isVertical = latestSettings.epubDirection == EpubDirection.VERTICAL
                        val js = if (isVertical) {
                            """
                            (function(){
                                var el = document.documentElement;
                                var range = el.scrollWidth - el.clientWidth;
                                if (range <= 0) return 0;
                                var scrollLeft = window.scrollX || el.scrollLeft;
                                return (scrollLeft <= 0) ? Math.abs(scrollLeft) / range : (range - scrollLeft) / range;
                            })()
                            """.trimIndent()
                        } else {
                            """
                            (function(){
                                var el = document.documentElement;
                                var range = el.scrollHeight - el.clientHeight;
                                if (range <= 0) return 0;
                                return window.scrollY / range;
                            })()
                            """.trimIndent()
                        }
                        evaluateJavascript(js) { result ->
                            val progress = result?.trim()?.toFloatOrNull()?.coerceIn(0f, 1f) ?: 0f
                            if (abs(progress - lastReportedProgress) >= 0.005f || progress <= 0.01f || progress >= 0.99f) {
                                lastReportedProgress = progress
                                latestOnProgressChanged(latestCurrentIndex, progress)
                            }
                        }
                    }

                    val detector = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
                        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                            latestOnUserInteraction()
                            val viewWidth = width
                            val viewHeight = height
                            val x = e.x
                            val y = e.y

                            val isCenterTap = x > viewWidth * 0.35f && x < viewWidth * 0.65f &&
                                y > viewHeight * 0.30f && y < viewHeight * 0.70f
                            if (isCenterTap) {
                                latestOnToggleMenu()
                                return true
                            }

                            val isLeftTap = x < viewWidth * 0.25f
                            val isRightTap = x > viewWidth * 0.75f
                            if (!isLeftTap && !isRightTap) return false

                            val s = latestSettings
                            val isVertical = s.epubDirection == EpubDirection.VERTICAL
                            // 縦書き: 左=次へ, 右=前へ / 横書き: 左=前へ, 右=次へ
                            val isForward = if (isVertical) isLeftTap else isRightTap
                            val stepExpr = if (s.navAllowedInput == NavAllowedInput.SCROLL_ONLY) "0" else latestTapStepExpr
                            val js = getPageNavigationJs(isForward = isForward, isVertical = isVertical, stepExpr = stepExpr)

                            val idx = latestCurrentIndex
                            val total = latestChaptersCount
                            evaluateJavascript(js) { res ->
                                if (res?.trim() == "true") {
                                    if (isForward && idx < total - 1) {
                                        latestOnNavigateChapter(idx + 1, null)
                                    } else if (!isForward && idx > 0) {
                                        latestOnNavigateChapter(idx - 1, null)
                                    }
                                }
                            }
                            return true
                        }
                    })

                    setOnTouchListener { v, event ->
                        detector.onTouchEvent(event)

                        val s = latestSettings
                        val isVertical = s.epubDirection == EpubDirection.VERTICAL
                        val isTapOnly = s.navAllowedInput == NavAllowedInput.TAP_ONLY
                        val action = event.actionMasked

                        if (isTapOnly) {
                            if (action == MotionEvent.ACTION_UP) latestOnUserInteraction()
                            return@setOnTouchListener action == MotionEvent.ACTION_MOVE && event.pointerCount == 1
                        }

                        when (action) {
                            MotionEvent.ACTION_DOWN -> {
                                latestOnUserInteraction()
                                dragState.startX = event.x
                                dragState.startY = event.y
                                dragState.isDragging = false
                                if (pullDirection != 0) pullDirection = 0
                                if (pullProgress != 0f) pullProgress = 0f
                                dragState.startedAtEdgeBack = if (isVertical) {
                                    !v.canScrollHorizontally(1)
                                } else {
                                    !v.canScrollVertically(-1)
                                }
                                dragState.startedAtEdgeFwd = if (isVertical) {
                                    !v.canScrollHorizontally(-1)
                                } else {
                                    !v.canScrollVertically(1)
                                }
                            }
                            MotionEvent.ACTION_MOVE -> {
                                if (!s.enableEdgeGestures || event.pointerCount > 1) return@setOnTouchListener false
                                val dx = event.x - dragState.startX
                                val dy = event.y - dragState.startY

                                val isCorrectDirection = if (isVertical) {
                                    abs(dx) > abs(dy) && abs(dx) > 15f
                                } else {
                                    abs(dy) > abs(dx) && abs(dy) > 15f
                                }

                                val thresholdPx = (s.overscrollThreshold.coerceIn(40f, 300f) * v.resources.displayMetrics.density).coerceAtLeast(100f)
                                if (isCorrectDirection) {
                                    val draggingBack = if (isVertical) dx < 0 else dy > 0
                                    val draggingFwd = if (isVertical) dx > 0 else dy < 0

                                    if (draggingBack && dragState.startedAtEdgeBack) {
                                        val rawDist = if (isVertical) -dx.coerceAtMost(0f) else dy.coerceAtLeast(0f)
                                        pullDirection = 1
                                        pullProgress = calculatePullProgress(rawDist, thresholdPx)
                                        dragState.isDragging = true
                                    } else if (draggingFwd && dragState.startedAtEdgeFwd) {
                                        val rawDist = if (isVertical) dx.coerceAtLeast(0f) else -dy.coerceAtMost(0f)
                                        pullDirection = 2
                                        pullProgress = calculatePullProgress(rawDist, thresholdPx)
                                        dragState.isDragging = true
                                    } else {
                                        if (pullDirection != 0) pullDirection = 0
                                        if (pullProgress != 0f) pullProgress = 0f
                                        dragState.isDragging = false
                                    }
                                } else {
                                    if (pullDirection != 0) pullDirection = 0
                                    if (pullProgress != 0f) pullProgress = 0f
                                    dragState.isDragging = false
                                }
                            }
                            MotionEvent.ACTION_UP -> {
                                latestOnUserInteraction()
                                if (dragState.isDragging && pullProgress >= 1f) {
                                    val idx = latestCurrentIndex
                                    val total = latestChaptersCount
                                    when (pullDirection) {
                                        1 -> if (idx > 0) latestOnNavigateChapter(idx - 1, null)
                                        2 -> if (idx < total - 1) latestOnNavigateChapter(idx + 1, null)
                                    }
                                }
                                if (pullDirection != 0) pullDirection = 0
                                if (pullProgress != 0f) pullProgress = 0f
                                dragState.isDragging = false
                            }
                            MotionEvent.ACTION_CANCEL -> {
                                if (pullDirection != 0) pullDirection = 0
                                if (pullProgress != 0f) pullProgress = 0f
                                dragState.isDragging = false
                            }
                        }
                        false
                    }
                }
            },
            update = { },
            onRelease = { webView ->
                handler.removeCallbacksAndMessages(null)
                webView.stopLoading()
                webView.onPause()
                webView.webViewClient = WebViewClient()
                webView.setOnTouchListener(null)
                webView.setOnScrollChangeListener(null)
                webView.loadUrl("about:blank")
                webView.removeAllViews()
                webView.destroy()
                webViewInstance = null
            },
            modifier = Modifier
                .fillMaxSize()
                .alpha(if (isPageReady) 1f else 0f)
        )

        if (!isPageReady) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(spinnerBgColor),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    color = if (isDarkBg) Color.White else MaterialTheme.colorScheme.primary
                )
            }
        }

        if (autoScrollCountdown > 0) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.5f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "$autoScrollCountdown",
                    fontSize = 72.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
        }

        if (settings.enableAutoScroll && autoScrollCountdown == 0) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = 96.dp, end = 24.dp),
                contentAlignment = Alignment.BottomEnd
            ) {
                Surface(
                    color = Color.Black.copy(alpha = 0.75f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f))
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        IconButton(
                            onClick = {
                                onUserInteraction()
                                if (settings.autoScrollSpeed > 1) {
                                    onSettingsChanged { it.copy(autoScrollSpeed = it.autoScrollSpeed - 1) }
                                }
                            },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(imageVector = Icons.Default.Remove, contentDescription = "速度を下げる", tint = Color.White)
                        }

                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(horizontal = 8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Speed,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = "${settings.autoScrollSpeed}",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                            }
                            IconButton(
                                onClick = {
                                    onUserInteraction()
                                    onSettingsChanged { it.copy(enableAutoScroll = false) }
                                },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Pause,
                                    contentDescription = "自動スクロール停止",
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }

                        IconButton(
                            onClick = {
                                onUserInteraction()
                                if (settings.autoScrollSpeed < 20) {
                                    onSettingsChanged { it.copy(autoScrollSpeed = it.autoScrollSpeed + 1) }
                                }
                            },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(imageVector = Icons.Default.Add, contentDescription = "速度を上げる", tint = Color.White)
                        }
                    }
                }
            }
        }

        if (pullDirection != 0) {
            val isVertical = settings.epubDirection == EpubDirection.VERTICAL
            val alignment = when {
                isVertical && pullDirection == 1 -> Alignment.CenterEnd
                isVertical && pullDirection == 2 -> Alignment.CenterStart
                !isVertical && pullDirection == 1 -> Alignment.TopCenter
                else -> Alignment.BottomCenter
            }
            val label = if (pullDirection == 1) "前の章" else "次の章"
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = alignment
            ) {
                OverscrollChapterIndicator(
                    progress = pullProgress,
                    label = label,
                    isVertical = isVertical,
                    isForward = pullDirection == 2
                )
            }
        }
    }
}

private fun calculatePullProgress(dragDistance: Float, thresholdPx: Float): Float {
    if (dragDistance <= 0f) return 0f
    val ratio = dragDistance / thresholdPx
    return ln(1.0 + ratio * 1.71828).toFloat().coerceIn(0f, 1f)
}

@Composable
fun OverscrollChapterIndicator(
    progress: Float,
    label: String,
    isVertical: Boolean,
    isForward: Boolean
) {
    val density = LocalDensity.current
    val isComplete = progress >= 1f

    val arrowRotation by animateFloatAsState(
        targetValue = if (isComplete) 180f else 0f,
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "arrowRotation"
    )
    val bgAlpha by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f) * 0.85f,
        animationSpec = tween(80),
        label = "bgAlpha"
    )

    val padding = if (isVertical) {
        if (isForward) PaddingValues(end = 16.dp) else PaddingValues(start = 16.dp)
    } else {
        if (isForward) PaddingValues(bottom = 16.dp) else PaddingValues(top = 16.dp)
    }

    Box(
        modifier = Modifier.padding(padding),
        contentAlignment = Alignment.Center
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(72.dp)
                .clip(CircleShape)
                .graphicsLayer { alpha = bgAlpha }
                .background(Color.Black)
        ) {
            Canvas(modifier = Modifier.size(64.dp)) {
                val strokeWidth = with(density) { 3.dp.toPx() }
                drawArc(
                    color = if (isComplete) Color(0xFFE4E4E7) else Color(0xFF888888),
                    startAngle = -90f,
                    sweepAngle = progress * 360f,
                    useCenter = false,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                )
                drawArc(
                    color = Color.White.copy(alpha = 0.15f),
                    startAngle = -90f,
                    sweepAngle = 360f,
                    useCenter = false,
                    style = Stroke(width = strokeWidth)
                )
            }

            val arrowIcon = if (isVertical) {
                if (isForward) Icons.AutoMirrored.Filled.KeyboardArrowLeft else Icons.AutoMirrored.Filled.KeyboardArrowRight
            } else {
                if (isForward) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp
            }
            Icon(
                imageVector = arrowIcon,
                contentDescription = label,
                tint = if (isComplete) Color(0xFFE4E4E7) else Color(0xFFAAAAAA),
                modifier = Modifier
                    .size(28.dp)
                    .graphicsLayer {
                        rotationZ = arrowRotation
                        alpha = progress.coerceIn(0f, 1f)
                    }
            )
        }

        Text(
            text = label,
            color = Color.White,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .align(
                    if (isVertical) {
                        if (isForward) Alignment.CenterEnd else Alignment.CenterStart
                    } else {
                        if (isForward) Alignment.BottomCenter else Alignment.TopCenter
                    }
                )
                .padding(
                    if (isVertical) {
                        if (isForward) PaddingValues(start = 80.dp) else PaddingValues(end = 80.dp)
                    } else {
                        if (isForward) PaddingValues(top = 80.dp) else PaddingValues(bottom = 80.dp)
                    }
                )
                .graphicsLayer { alpha = bgAlpha }
        )
    }
}

@Composable
fun TopQuickMenu(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(Color(0xFF131315).copy(alpha = 0.95f))
            .border(BorderStroke(1.dp, Color(0xFF27272A)))
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .fillMaxWidth()
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "戻る",
                    tint = Color(0xFFE4E4E7),
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = title,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = Color(0xFFE4E4E7),
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
fun BottomQuickMenu(
    settings: AppSettings,
    currentBook: Book,
    epubChapters: List<EpubChapter>?,
    onSettingsChanged: ((AppSettings) -> AppSettings) -> Unit,
    onChapterSelected: (Int, Float?) -> Unit,
    onOpenToc: () -> Unit,
    onOpenSettings: () -> Unit,
    onRsvpClick: () -> Unit,
    onBrightnessClick: () -> Unit,
    onAddBookmark: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val hasChapters = !epubChapters.isNullOrEmpty()

    val visibleTiles = remember(settings.quickMenuTiles, currentBook.formatType, hasChapters) {
        val parsed = try {
            val json = JSONArray(settings.quickMenuTiles)
            (0 until json.length()).mapNotNull { i ->
                runCatching { QuickMenuTile.valueOf(json.getString(i)) }.getOrNull()
            }
        } catch (_: Exception) {
            listOf(QuickMenuTile.SETTINGS, QuickMenuTile.TOC, QuickMenuTile.AUTO_SCROLL, QuickMenuTile.RSVP)
        }
        parsed.filter { tile ->
            when {
                tile == QuickMenuTile.TOC -> currentBook.formatType == BookFormat.EPUB && hasChapters
                tile in EPUB_ONLY_TILES -> currentBook.formatType == BookFormat.EPUB
                else -> true
            }
        }
    }

    val cols = remember(visibleTiles.size, settings.quickMenuRows) {
        val rows = settings.quickMenuRows.coerceAtLeast(1)
        ceil(visibleTiles.size.toDouble() / rows.toDouble()).toInt().coerceIn(1, 6)
    }
    val tileRows = remember(visibleTiles, cols) {
        visibleTiles.chunked(cols)
    }

    val audioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }
    val mediaSessionManager = remember(context) { context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager }
    val componentName = remember(context) { ComponentName(context, TumugiMediaListenerService::class.java) }

    fun checkNotificationAccess(): Boolean {
        return Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
            ?.contains(context.packageName) == true
    }

    var hasNotificationAccess by remember { mutableStateOf(checkNotificationAccess()) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasNotificationAccess = checkNotificationAccess()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    var trackTitle by remember { mutableStateOf<String?>(null) }
    var trackArtist by remember { mutableStateOf<String?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    var trackDuration by remember { mutableLongStateOf(0L) }
    var trackPosition by remember { mutableLongStateOf(0L) }
    var isShuffleOn by remember { mutableStateOf(false) }
    var isRepeatOn by remember { mutableStateOf(false) }
    var albumArtBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var activeController by remember { mutableStateOf<MediaController?>(null) }

    LaunchedEffect(hasNotificationAccess, settings.enableMusicControls) {
        if (settings.enableMusicControls && hasNotificationAccess && mediaSessionManager != null) {
            while (true) {
                try {
                    val controllers = mediaSessionManager.getActiveSessions(componentName)
                    val controller = controllers.firstOrNull()
                    if (controller != activeController) {
                        activeController = controller
                    }

                    controller?.let { c ->
                        trackTitle = c.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
                        trackArtist = c.metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                        trackDuration = c.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L

                        val state = c.playbackState
                        isPlaying = state?.state == PlaybackState.STATE_PLAYING
                        trackPosition = state?.position ?: 0L

                        isShuffleOn = runCatching {
                            val getShuffle = c::class.java.getMethod("getShuffleMode")
                            (getShuffle.invoke(c) as? Int ?: 0) != 0
                        }.getOrDefault(false)

                        isRepeatOn = runCatching {
                            val getRepeat = c::class.java.getMethod("getRepeatMode")
                            (getRepeat.invoke(c) as? Int ?: 0) != 0
                        }.getOrDefault(false)

                        albumArtBitmap = c.metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                            ?: c.metadata?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                    } ?: run {
                        activeController = null
                        trackTitle = null
                        trackArtist = null
                        isPlaying = false
                        trackDuration = 0L
                        trackPosition = 0L
                        isShuffleOn = false
                        isRepeatOn = false
                        albumArtBitmap = null
                    }
                } catch (_: SecurityException) {
                    hasNotificationAccess = false
                } catch (_: Exception) {
                }
                delay(1000L)
            }
        }
    }

    val albumArtImageBitmap = remember(albumArtBitmap) { albumArtBitmap?.asImageBitmap() }

    fun formatTime(ms: Long): String {
        if (ms <= 0L) return "00:00"
        val seconds = (ms / 1000) % 60
        val minutes = (ms / (1000 * 60)) % 60
        return String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }

    Box(
        modifier = modifier
            .padding(bottom = 16.dp, start = 16.dp, end = 16.dp)
            .widthIn(max = 480.dp)
            .fillMaxWidth()
            .background(Color(0xFF18181B).copy(alpha = 0.92f), shape = RoundedCornerShape(12.dp))
            .border(BorderStroke(1.dp, Color(0xFF27272A)), shape = RoundedCornerShape(12.dp))
            .padding(settings.quickMenuPadding.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val current = currentBook.currentChapterIndex
            val total = currentBook.totalChapters
            val activeChapterName = if (currentBook.formatType == BookFormat.CBZ) {
                "${current + 1} ページ"
            } else {
                epubChapters?.getOrNull(current)?.title ?: "第 ${current + 1} 話"
            }
            Text(
                text = activeChapterName,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                color = Color.White.copy(alpha = 0.75f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
            )

            val progressFraction = if (total > 0) ((current + 1).toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
            LinearProgressIndicator(
                progress = { progressFraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(MaterialTheme.shapes.extraSmall),
                color = MaterialTheme.colorScheme.primary,
                trackColor = Color.White.copy(alpha = 0.15f)
            )

            HorizontalDivider(color = Color(0xFF27272A).copy(alpha = 0.5f), thickness = 1.dp)

            val isReverseDirection = if (currentBook.formatType == BookFormat.CBZ) {
                settings.cbzDirection == CbzDirection.RTL
            } else {
                settings.epubDirection == EpubDirection.VERTICAL
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val leftClick = {
                    if (isReverseDirection) {
                        if (current < total - 1) onChapterSelected(current + 1, null)
                    } else {
                        if (current > 0) onChapterSelected(current - 1, null)
                    }
                }
                val leftEnabled = if (isReverseDirection) current < total - 1 else current > 0
                val leftDesc = if (isReverseDirection) "次話へ" else "前話へ"

                IconButton(
                    onClick = leftClick,
                    enabled = leftEnabled,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                        contentDescription = leftDesc,
                        tint = if (leftEnabled) Color.White else Color.White.copy(alpha = 0.3f),
                        modifier = Modifier.size(20.dp)
                    )
                }

                val unitLabel = if (currentBook.formatType == BookFormat.CBZ) "ページ" else "話"
                Text(
                    text = if (total > 0) "${current + 1} / $total $unitLabel" else "-",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )

                val rightClick = {
                    if (isReverseDirection) {
                        if (current > 0) onChapterSelected(current - 1, null)
                    } else {
                        if (current < total - 1) onChapterSelected(current + 1, null)
                    }
                }
                val rightEnabled = if (isReverseDirection) current > 0 else current < total - 1
                val rightDesc = if (isReverseDirection) "前話へ" else "次話へ"

                IconButton(
                    onClick = rightClick,
                    enabled = rightEnabled,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = rightDesc,
                        tint = if (rightEnabled) Color.White else Color.White.copy(alpha = 0.3f),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            if (tileRows.isNotEmpty()) {
                HorizontalDivider(color = Color(0xFF27272A).copy(alpha = 0.5f), thickness = 1.dp)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    tileRows.forEach { rowTiles ->
                        Row(
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            rowTiles.forEach { tile ->
                                QuickMenuTileView(
                                    tile = tile,
                                    settings = settings,
                                    currentBook = currentBook,
                                    onSettingsChanged = onSettingsChanged,
                                    onOpenSettings = onOpenSettings,
                                    onOpenToc = onOpenToc,
                                    onRsvpClick = onRsvpClick,
                                    onBrightnessClick = onBrightnessClick,
                                    onAddBookmark = onAddBookmark,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            repeat(cols - rowTiles.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }

            if (settings.enableMusicControls) {
                HorizontalDivider(color = Color(0xFF27272A).copy(alpha = 0.5f), thickness = 1.dp)

                if (!hasNotificationAccess) {
                    TextButton(
                        onClick = {
                            runCatching {
                                context.startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Default.NotificationsActive,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("通知アクセスを許可", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (trackTitle != null || trackDuration > 0L) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (albumArtImageBitmap != null) {
                                    Image(
                                        bitmap = albumArtImageBitmap,
                                        contentDescription = null,
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(Color.DarkGray)
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(Color.White.copy(alpha = 0.05f))
                                            .border(BorderStroke(1.dp, Color(0xFF27272A)), RoundedCornerShape(4.dp)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.MusicNote,
                                            contentDescription = null,
                                            tint = Color.White.copy(alpha = 0.4f),
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.width(8.dp))

                                Column(modifier = Modifier.weight(1f)) {
                                    trackTitle?.let { title ->
                                        Text(
                                            text = title,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    trackArtist?.takeIf { it.isNotBlank() }?.let { artist ->
                                        Text(
                                            text = artist,
                                            fontSize = 9.sp,
                                            color = Color.White.copy(alpha = 0.6f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                if (trackDuration > 0L) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "${formatTime(trackPosition)} / ${formatTime(trackDuration)}",
                                        fontSize = 9.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = Color.White.copy(alpha = 0.6f)
                                    )
                                }
                            }

                            if (trackDuration > 0L) {
                                val fraction = (trackPosition.toFloat() / trackDuration.toFloat()).coerceIn(0f, 1f)
                                LinearProgressIndicator(
                                    progress = { fraction },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(2.dp)
                                        .clip(RoundedCornerShape(1.dp)),
                                    color = MaterialTheme.colorScheme.primary,
                                    trackColor = Color.White.copy(alpha = 0.1f)
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            IconButton(
                                onClick = {
                                    activeController?.let { c ->
                                        val target = if (isShuffleOn) 0 else 1
                                        runCatching {
                                            val method = c.transportControls::class.java.getMethod("setShuffleMode", Int::class.javaPrimitiveType)
                                            method.invoke(c.transportControls, target)
                                            isShuffleOn = !isShuffleOn
                                        }
                                    }
                                },
                                enabled = activeController != null,
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Shuffle,
                                    contentDescription = "シャッフル",
                                    tint = if (isShuffleOn) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = if (activeController != null) 0.6f else 0.2f),
                                    modifier = Modifier.size(16.dp)
                                )
                            }

                            IconButton(
                                onClick = {
                                    activeController?.transportControls?.skipToPrevious() ?: run {
                                        audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PREVIOUS))
                                        audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PREVIOUS))
                                    }
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.SkipPrevious,
                                    contentDescription = "前曲",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }

                            IconButton(
                                onClick = {
                                    activeController?.let { c ->
                                        if (isPlaying) c.transportControls.pause() else c.transportControls.play()
                                    } ?: run {
                                        audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
                                        audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
                                    }
                                },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = if (isPlaying) "一時停止" else "再生",
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp)
                                )
                            }

                            IconButton(
                                onClick = {
                                    activeController?.transportControls?.skipToNext() ?: run {
                                        audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_NEXT))
                                        audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_NEXT))
                                    }
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.SkipNext,
                                    contentDescription = "次曲",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }

                            IconButton(
                                onClick = {
                                    activeController?.let { c ->
                                        val target = if (isRepeatOn) 0 else 2
                                        runCatching {
                                            val method = c.transportControls::class.java.getMethod("setRepeatMode", Int::class.javaPrimitiveType)
                                            method.invoke(c.transportControls, target)
                                            isRepeatOn = !isRepeatOn
                                        }
                                    }
                                },
                                enabled = activeController != null,
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Repeat,
                                    contentDescription = "リピート",
                                    tint = if (isRepeatOn) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = if (activeController != null) 0.6f else 0.2f),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

enum class QuickMenuTile {
    SETTINGS,
    TOC,
    AUTO_SCROLL,
    RSVP,
    NIGHT_MODE,
    BOOKMARK,
    THEME_TOGGLE,
    FONT_SIZE_UP,
    FONT_SIZE_DOWN,
    FULLSCREEN,
    ROTATION_LOCK,
    BRIGHTNESS,
    NAV_MODE,
    KEEP_SCREEN_ON,
    VOLUME_KEY_NAV
}

@Composable
fun QuickMenuTileView(
    tile: QuickMenuTile,
    settings: AppSettings,
    currentBook: Book,
    onSettingsChanged: ((AppSettings) -> AppSettings) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenToc: () -> Unit,
    onRsvpClick: () -> Unit,
    onBrightnessClick: () -> Unit,
    onAddBookmark: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isEpub = currentBook.formatType == BookFormat.EPUB
    val isDarkBg = settings.themeMode == ThemeMode.DARK ||
        settings.themeMode == ThemeMode.BLACK ||
        settings.epubBackgroundColor.uppercase() in DARK_BG_HEXES

    val (icon, label, isActive) = when (tile) {
        QuickMenuTile.SETTINGS -> Triple(Icons.Default.Settings, "設定", false)
        QuickMenuTile.TOC -> Triple(Icons.AutoMirrored.Filled.List, "目次", false)
        QuickMenuTile.AUTO_SCROLL -> Triple(
            if (settings.enableAutoScroll) Icons.Default.Pause else Icons.Default.PlayArrow,
            "自動スクロール",
            settings.enableAutoScroll
        )
        QuickMenuTile.RSVP -> Triple(Icons.Default.FastForward, "RSVP速読", false)
        QuickMenuTile.NIGHT_MODE -> {
            val currentNightMode = if (isEpub) settings.epubEnableNightEyeStrainMode else settings.cbzEnableNightEyeStrainMode
            Triple(Icons.Default.Bedtime, "夜間モード", currentNightMode)
        }
        QuickMenuTile.BOOKMARK -> Triple(Icons.Default.BookmarkAdd, "しおり", false)
        QuickMenuTile.THEME_TOGGLE -> Triple(
            if (isDarkBg) Icons.Default.LightMode else Icons.Default.DarkMode,
            if (isDarkBg) "ライト" else "ダーク",
            isDarkBg
        )
        QuickMenuTile.FONT_SIZE_UP -> Triple(Icons.Default.Add, "文字拡大", false)
        QuickMenuTile.FONT_SIZE_DOWN -> Triple(Icons.Default.Remove, "文字縮小", false)
        QuickMenuTile.FULLSCREEN -> Triple(
            if (settings.enableFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
            "全画面",
            settings.enableFullscreen
        )
        QuickMenuTile.ROTATION_LOCK -> Triple(
            Icons.Default.ScreenRotation,
            when (settings.screenRotationLock) {
                1 -> "縦固定"
                2 -> "横固定"
                else -> "回転自動"
            },
            settings.screenRotationLock != 0
        )
        QuickMenuTile.BRIGHTNESS -> Triple(Icons.Default.WbSunny, "明るさ", settings.brightnessValue >= 0f)
        QuickMenuTile.NAV_MODE -> Triple(
            Icons.Default.SwapHoriz,
            when (settings.navAllowedInput) {
                NavAllowedInput.TAP_ONLY -> "タップのみ"
                NavAllowedInput.SCROLL_ONLY -> "スクロール"
                NavAllowedInput.BOTH -> "タップ・スクロール"
            },
            false
        )
        QuickMenuTile.KEEP_SCREEN_ON -> Triple(
            if (settings.keepScreenOn) Icons.Default.Visibility else Icons.Default.VisibilityOff,
            "画面常時点灯",
            settings.keepScreenOn
        )
        QuickMenuTile.VOLUME_KEY_NAV -> Triple(
            Icons.AutoMirrored.Filled.VolumeUp,
            "音量ページ送り",
            settings.enableVolumeKeyNav
        )
    }

    val activeTint = MaterialTheme.colorScheme.primary
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable {
                when (tile) {
                    QuickMenuTile.SETTINGS -> onOpenSettings()
                    QuickMenuTile.TOC -> onOpenToc()
                    QuickMenuTile.AUTO_SCROLL -> onSettingsChanged { it.copy(enableAutoScroll = !it.enableAutoScroll) }
                    QuickMenuTile.RSVP -> onRsvpClick()
                    QuickMenuTile.NIGHT_MODE -> {
                        if (isEpub) {
                            onSettingsChanged { it.copy(epubEnableNightEyeStrainMode = !it.epubEnableNightEyeStrainMode) }
                        } else {
                            onSettingsChanged { it.copy(cbzEnableNightEyeStrainMode = !it.cbzEnableNightEyeStrainMode) }
                        }
                    }
                    QuickMenuTile.BOOKMARK -> onAddBookmark()
                    QuickMenuTile.THEME_TOGGLE -> {
                        val nextDark = !isDarkBg
                        val nextTheme = if (nextDark) ThemeMode.DARK else ThemeMode.LIGHT
                        val nextBg = if (nextDark) "#121212" else "#FFFFFF"
                        val nextTxt = if (nextDark) "#ECEFF1" else "#212121"
                        onSettingsChanged {
                            it.copy(themeMode = nextTheme, epubBackgroundColor = nextBg, epubTextColor = nextTxt)
                        }
                    }
                    QuickMenuTile.FONT_SIZE_UP -> onSettingsChanged { it.copy(epubFontSize = (it.epubFontSize + 2).coerceAtMost(48)) }
                    QuickMenuTile.FONT_SIZE_DOWN -> onSettingsChanged { it.copy(epubFontSize = (it.epubFontSize - 2).coerceAtLeast(8)) }
                    QuickMenuTile.FULLSCREEN -> onSettingsChanged { it.copy(enableFullscreen = !it.enableFullscreen) }
                    QuickMenuTile.ROTATION_LOCK -> onSettingsChanged { it.copy(screenRotationLock = (it.screenRotationLock + 1) % 3) }
                    QuickMenuTile.BRIGHTNESS -> onBrightnessClick()
                    QuickMenuTile.NAV_MODE -> {
                        onSettingsChanged { cur ->
                            val next = when (cur.navAllowedInput) {
                                NavAllowedInput.BOTH -> NavAllowedInput.TAP_ONLY
                                NavAllowedInput.TAP_ONLY -> NavAllowedInput.SCROLL_ONLY
                                NavAllowedInput.SCROLL_ONLY -> NavAllowedInput.BOTH
                            }
                            cur.copy(navAllowedInput = next)
                        }
                    }
                    QuickMenuTile.KEEP_SCREEN_ON -> onSettingsChanged { it.copy(keepScreenOn = !it.keepScreenOn) }
                    QuickMenuTile.VOLUME_KEY_NAV -> onSettingsChanged { it.copy(enableVolumeKeyNav = !it.enableVolumeKeyNav) }
                }
            }
            .padding(vertical = 10.dp, horizontal = 4.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (isActive) activeTint else Color.White,
            modifier = Modifier.size(26.dp)
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = label,
            fontSize = 10.sp,
            color = if (isActive) activeTint else Color.White.copy(alpha = 0.9f),
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

// ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
// 全画面 目次モーダル
// ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TocFullScreenModal(
    chapters: List<EpubChapter>,
    currentIndex: Int,
    onChapterSelected: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val listState = rememberLazyListState()

    LaunchedEffect(Unit) {
        if (currentIndex in chapters.indices) {
            listState.scrollToItem(index = currentIndex)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = true)
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("目次", fontWeight = FontWeight.Bold) },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "閉じる")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surfaceColorAtElevation(3.dp)
                    )
                )
            },
            modifier = Modifier.fillMaxSize()
        ) { padding ->
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(vertical = 8.dp),
                modifier = Modifier.fillMaxSize().padding(padding)
            ) {
                itemsIndexed(
                    items = chapters,
                    key = { index, ch -> "${index}_${ch.href}" },
                    contentType = { _, _ -> "toc_item" }
                ) { index, chapter ->
                    val isCurrentChapter = index == currentIndex
                    ListItem(
                        headlineContent = {
                            Text(
                                text = chapter.title.ifBlank { "第 ${index + 1} 章" },
                                fontWeight = if (isCurrentChapter) FontWeight.ExtraBold else FontWeight.Normal,
                                color = if (isCurrentChapter) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        leadingContent = {
                            Text(
                                text = "${index + 1}",
                                fontSize = 12.sp,
                                color = if (isCurrentChapter) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.width(32.dp)
                            )
                        },
                        trailingContent = {
                            if (isCurrentChapter) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        },
                        modifier = Modifier
                            .clickable { onChapterSelected(index) }
                            .background(
                                if (isCurrentChapter) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
                                else Color.Transparent
                            )
                    )
                    HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                }
            }
        }
    }
}

// ─────────────────────────────────────
// RSVP 速読ダイアログ
// ─────────────────────────────────────
@Composable
fun RsvpDialog(
    htmlContent: String,
    settings: AppSettings,
    onUserInteraction: () -> Unit,
    onDismiss: () -> Unit,
    onSettingsChanged: ((AppSettings) -> AppSettings) -> Unit
) {
    val context = LocalContext.current

    DisposableEffect(settings.rsvpScreenOrientation, settings.screenRotationLock) {
        val activity = context as? Activity
        activity?.let { act ->
            val targetOrientation = when (settings.rsvpScreenOrientation) {
                1 -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                2 -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                else -> when (settings.screenRotationLock) {
                    1 -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    2 -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                }
            }
            if (act.requestedOrientation != targetOrientation) {
                act.requestedOrientation = targetOrientation
            }
        }
        onDispose {
            val act = context as? Activity ?: return@onDispose
            val restoreOrientation = when (settings.screenRotationLock) {
                1 -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                2 -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
            if (act.requestedOrientation != restoreOrientation) {
                act.requestedOrientation = restoreOrientation
            }
        }
    }

    DisposableEffect(Unit) {
        val act = context as? Activity
        if (act != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val window = act.window
            val params = window.attributes
            val originalModeId = params.preferredDisplayModeId
            val modes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                act.display?.supportedModes
            } else {
                @Suppress("DEPRECATION")
                window.windowManager.defaultDisplay.supportedModes
            }
            val highestMode = modes?.maxByOrNull { it.refreshRate }
            if (highestMode != null && highestMode.modeId != originalModeId) {
                params.preferredDisplayModeId = highestMode.modeId
                window.attributes = params
            }
            onDispose {
                val restoreParams = window.attributes
                if (restoreParams.preferredDisplayModeId != originalModeId) {
                    restoreParams.preferredDisplayModeId = originalModeId
                    window.attributes = restoreParams
                }
            }
        } else {
            onDispose {}
        }
    }

    val words = remember(htmlContent) {
        val withoutBlocks = htmlContent
            .replace(HEAD_OR_STYLE_REGEX, " ")
            .replace(HTML_TAG_REGEX, " ")
        val decoded = HtmlCompat.fromHtml(withoutBlocks, HtmlCompat.FROM_HTML_MODE_LEGACY).toString()
        decoded.split(RSVP_SPLIT_REGEX).filter { it.isNotBlank() }
    }

    var currentWordIndex by rememberSaveable { mutableIntStateOf(0) }
    var isPlaying by remember { mutableStateOf(true) }
    var rsvpSpeed by remember(settings.rsvpSpeed) {
        mutableIntStateOf(settings.rsvpSpeed.coerceIn(100, 1000))
    }
    var rsvpCountdown by remember { mutableIntStateOf(if (settings.countdownSeconds > 0) settings.countdownSeconds else 0) }

    val delayMs = remember(rsvpSpeed) {
        (60_000L / rsvpSpeed.toLong()).coerceIn(60L, 2000L)
    }

    LaunchedEffect(isPlaying, currentWordIndex) {
        if (isPlaying && settings.countdownSeconds > 0 && currentWordIndex == 0) {
            rsvpCountdown = settings.countdownSeconds
            while (rsvpCountdown > 0) {
                delay(1000L)
                rsvpCountdown--
            }
        } else {
            rsvpCountdown = 0
        }
    }

    LaunchedEffect(isPlaying, currentWordIndex, rsvpSpeed, rsvpCountdown, words.size) {
        if (isPlaying && rsvpCountdown == 0 && words.isNotEmpty() && currentWordIndex < words.lastIndex) {
            delay(delayMs)
            onUserInteraction()
            currentWordIndex++
        } else if (words.isEmpty() || currentWordIndex >= words.lastIndex) {
            isPlaying = false
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = Color.Black,
            modifier = Modifier.fillMaxSize()
        ) {
            Column(
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    if (rsvpCountdown > 0) {
                        Text(
                            text = "$rsvpCountdown",
                            fontSize = 72.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            textAlign = TextAlign.Center
                        )
                    } else {
                        val word = if (words.isNotEmpty() && currentWordIndex in words.indices) words[currentWordIndex] else "読了"
                        Text(
                            text = word,
                            fontSize = settings.rsvpFontSize.coerceIn(16, 80).sp,
                            fontWeight = FontWeight.Bold,
                            color = if (settings.epubEnableNightEyeStrainMode) Color(0xFFFF3B30) else Color.White,
                            textAlign = TextAlign.Center
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(bottom = 20.dp)
                ) {
                    IconButton(onClick = {
                        onUserInteraction()
                        if (words.isNotEmpty()) {
                            currentWordIndex = (currentWordIndex - 5).coerceAtLeast(0)
                        }
                    }) {
                        Icon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "5語戻る", tint = Color.White)
                    }
                    IconButton(onClick = {
                        onUserInteraction()
                        isPlaying = !isPlaying
                    }) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = if (isPlaying) "一時停止" else "再生",
                            tint = Color.White,
                            modifier = Modifier.size(36.dp)
                        )
                    }
                    IconButton(onClick = {
                        onUserInteraction()
                        if (words.isNotEmpty()) {
                            currentWordIndex = (currentWordIndex + 5).coerceIn(0, words.lastIndex)
                        }
                    }) {
                        Icon(imageVector = Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "5語進む", tint = Color.White)
                    }

                    val orientationLabel = when (settings.rsvpScreenOrientation) {
                        1 -> "縦"
                        2 -> "横"
                        else -> "自動"
                    }
                    TextButton(
                        onClick = {
                            onSettingsChanged { it.copy(rsvpScreenOrientation = (it.rsvpScreenOrientation + 1) % 3) }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Default.ScreenRotation,
                            contentDescription = "画面の向き",
                            tint = if (settings.rsvpScreenOrientation != 0) MaterialTheme.colorScheme.primary else Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = orientationLabel,
                            color = if (settings.rsvpScreenOrientation != 0) MaterialTheme.colorScheme.primary else Color.White,
                            fontSize = 12.sp
                        )
                    }
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxWidth(0.85f).padding(bottom = 24.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Default.Speed, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                            Text("表示速度", color = Color.White, fontSize = 12.sp)
                        }
                        Text("$rsvpSpeed 語/分", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    Slider(
                        value = rsvpSpeed.toFloat(),
                        onValueChange = { rsvpSpeed = it.toInt() },
                        onValueChangeFinished = {
                            onSettingsChanged { it.copy(rsvpSpeed = rsvpSpeed) }
                        },
                        valueRange = 100f..1000f,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                TextButton(onClick = onDismiss) {
                    Text("閉じる", color = Color.White, fontSize = 16.sp)
                }
            }
        }
    }
}

// ─────────────────────────────────────
// 画面輝度調整ダイアログ
// ─────────────────────────────────────
@Composable
fun BrightnessDialog(
    settings: AppSettings,
    onSettingsChanged: ((AppSettings) -> AppSettings) -> Unit,
    onDismiss: () -> Unit
) {
    var brightness by remember(settings.brightnessValue) {
        mutableFloatStateOf(if (settings.brightnessValue >= 0f) settings.brightnessValue.coerceIn(0.05f, 1f) else 0.5f)
    }
    var forceBrightness by remember(settings.brightnessValue) {
        mutableStateOf(settings.brightnessValue >= 0f)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(16.dp),
        title = { Text("画面の明るさ", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("手動で調整", modifier = Modifier.weight(1f))
                    Switch(
                        checked = forceBrightness,
                        onCheckedChange = { force ->
                            forceBrightness = force
                            if (force) {
                                onSettingsChanged { it.copy(brightnessValue = brightness) }
                            } else {
                                onSettingsChanged { it.copy(brightnessValue = -1f) }
                            }
                        }
                    )
                }

                if (forceBrightness) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            horizontalArrangement = Arrangement.End,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("${(brightness * 100).toInt()}%", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.BrightnessLow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Slider(
                                value = brightness,
                                onValueChange = { level -> brightness = level },
                                onValueChangeFinished = {
                                    onSettingsChanged { it.copy(brightnessValue = brightness) }
                                },
                                valueRange = 0.05f..1.0f,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(Icons.Default.BrightnessHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("閉じる")
            }
        }
    )
}

fun getPageNavigationJs(isForward: Boolean, isVertical: Boolean, stepExpr: String): String {
    val axisScrollBy = if (isVertical) {
        val delta = if (isForward) -1 else 1
        val stepDelta = if (isForward) "1 - step" else "step - 1"
        val prop = "window.scrollX || document.documentElement.scrollLeft"
        Triple("window.scrollBy($delta, 0)", prop, "window.scrollBy($stepDelta, 0)")
    } else {
        val delta = if (isForward) 1 else -1
        val stepDelta = if (isForward) "step - 1" else "1 - step"
        val prop = "window.scrollY || document.documentElement.scrollTop"
        Triple("window.scrollBy(0, $delta)", prop, "window.scrollBy(0, $stepDelta)")
    }
    return """
        (function(){
            var oldPos = ${axisScrollBy.second};
            ${axisScrollBy.first};
            var newPos = ${axisScrollBy.second};
            var atEdge = Math.abs(newPos - oldPos) < 0.5;
            if (atEdge) {
                return true;
            } else {
                var step = $stepExpr;
                if (step <= 0) {
                    ${if (isVertical) "window.scrollBy(${if (isForward) 1 else -1}, 0);" else "window.scrollBy(0, ${if (isForward) -1 else 1});"}
                } else {
                    ${axisScrollBy.third};
                }
                return false;
            }
        })()
    """.trimIndent()
}
