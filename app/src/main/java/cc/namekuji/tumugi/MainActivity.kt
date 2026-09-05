package cc.namekuji.tumugi

import android.app.Activity
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import cc.namekuji.tumugi.data.AppSettings
import cc.namekuji.tumugi.data.BookRepository
import cc.namekuji.tumugi.data.ThemeMode
import cc.namekuji.tumugi.ui.bookshelf.BookshelfScreen
import cc.namekuji.tumugi.ui.bookshelf.BookshelfViewModel
import cc.namekuji.tumugi.ui.reader.ReaderScreen
import cc.namekuji.tumugi.ui.reader.ReaderViewModel
import cc.namekuji.tumugi.ui.settings.SettingsScreen
import cc.namekuji.tumugi.ui.settings.SettingsViewModel
import cc.namekuji.tumugi.ui.theme.TumugiAmber
import cc.namekuji.tumugi.ui.theme.TumugiAmberWeak
import cc.namekuji.tumugi.ui.theme.TumugiTheme
import cc.namekuji.tumugi.ui.history.HistoryScreen
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Settings
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import org.koin.android.ext.android.get
import org.koin.androidx.compose.koinViewModel

class MainActivity : ComponentActivity() {

    private val volumeKeyEventFlow = MutableSharedFlow<Int>(extraBufferCapacity = 1)
    private var isReaderActive = false
    private var isVolumeKeyNavEnabled = false
    private var isAutoScrollActive = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val repository: BookRepository = get()
        lifecycleScope.launch {
            repository.appSettings.collect { settings ->
                isVolumeKeyNavEnabled = settings?.enableVolumeKeyNav ?: false
                isAutoScrollActive = settings?.enableAutoScroll ?: false
            }
        }

        setContent {
            val repo: BookRepository = org.koin.compose.koinInject()
            val settingsState = repo.appSettings.collectAsState(initial = null)
            val settings = settingsState.value ?: AppSettings()

            val activity = LocalContext.current as? Activity
            LaunchedEffect(settings.screenRotationLock, settings.readerRefreshRate) {
                activity?.let { act ->
                    // 1. Apply Screen Orientation Lock
                    val targetOrientation = when (settings.screenRotationLock) {
                        1 -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                        2 -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                        else -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    }
                    if (act.requestedOrientation != targetOrientation) {
                        act.requestedOrientation = targetOrientation
                    }

                    // 2. Apply Screen Refresh Rate (preferredDisplayModeId & min/max refresh rate)
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                        val window = act.window
                        val params = window.attributes
                        val modes = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                            act.display?.supportedModes
                        } else {
                            @Suppress("DEPRECATION")
                            window.windowManager.defaultDisplay.supportedModes
                        }
                        val targetMode = if (settings.readerRefreshRate > 0 && modes != null) {
                            modes.firstOrNull { it.refreshRate.toInt() == settings.readerRefreshRate }
                        } else null

                        val newModeId = targetMode?.modeId ?: 0
                        val targetFps = targetMode?.refreshRate ?: 0f

                        var changed = false
                        if (params.preferredDisplayModeId != newModeId) {
                            params.preferredDisplayModeId = newModeId
                            changed = true
                        }
                        if (params.preferredRefreshRate != targetFps) {
                            params.preferredRefreshRate = targetFps
                            changed = true
                        }
                        // Android 11+ (API 30+) / MIUI 144Hz support via LayoutParams min/max refresh rate
                        try {
                            val minField = params.javaClass.getField("preferredMinDisplayRefreshRate")
                            val maxField = params.javaClass.getField("preferredMaxDisplayRefreshRate")
                            minField.setFloat(params, targetFps)
                            maxField.setFloat(params, targetFps)
                            changed = true
                        } catch (_: Exception) {}

                        if (changed) {
                            act.window.attributes = params
                        }
                    }
                }
            }
            val isSystemDark = androidx.compose.foundation.isSystemInDarkTheme()
            val isAppDark = when (settings.themeMode) {
                ThemeMode.LIGHT -> false
                ThemeMode.DARK, ThemeMode.BLACK -> true
                ThemeMode.SYSTEM -> isSystemDark
            }

            // 【設計意図】
            // Activityフィールドの isReaderActive だけでなく、Compose の State として画面状態（リーダー表示中か否か）を
            // 保持することで、リーダー画面への遷移および本棚・設定への復帰時に確実に LaunchedEffect が再実行され、
            // ステータスバーの再表示・アイコン色復元が漏れなく動作するようにします。
            var isReaderActiveState by remember { mutableStateOf(false) }

            /**
             * システムバー（ステータスバー・ナビゲーションバー）の表示および背景色・アイコン文字色の制御。
             * 【設計意図】
             * 本棚・設定・履歴などのメイン画面において、背景色とステータスバー文字が同化して見えなくなる問題を解消します。
             * 端末（Android 14以前、Android 15+、Xiaomi/MIUI、Alldocube等）の仕様差異を吸収するため、
             * isAppearanceLightStatusBars だけでなく window.statusBarColor / window.navigationBarColor も
             * テーマ背景色と完全に同期させます。
             * リーダー画面表示中（isReaderActiveState == true）は ReaderScreen 側で読書背景色（白/黒/セピア）に合わせた
             * 動的制御を行うため、メイン側での上書きはスキップします。
             */
            LaunchedEffect(isReaderActiveState, isAppDark, settings.isOledPureBlack) {
                activity?.let { act ->
                    val window = act.window
                    val controller = WindowCompat.getInsetsController(window, window.decorView)
                    if (!isReaderActiveState) {
                        // メイン画面表示時は常にシステムバーを表示し、テーマに合わせた色・アイコン色を適用
                        controller.show(WindowInsetsCompat.Type.systemBars())
                        controller.isAppearanceLightStatusBars = !isAppDark
                        controller.isAppearanceLightNavigationBars = !isAppDark
                        val barColor = if (isAppDark) {
                            if (settings.isOledPureBlack) android.graphics.Color.BLACK else android.graphics.Color.parseColor("#121212")
                        } else {
                            android.graphics.Color.parseColor("#FBFBFC")
                        }
                        window.statusBarColor = barColor
                        window.navigationBarColor = barColor
                    }
                }
            }

            TumugiTheme(
                themeMode = settings.themeMode,
                accentColorHex = settings.uiAccentColor,
                enableDynamicColor = settings.enableDynamicColor,
                isOledPureBlack = settings.isOledPureBlack
            ) {
                val widgetBookId = remember { intent.getStringExtra("bookId") }
                MainAppContainer(
                    volumeKeyEventFlow = volumeKeyEventFlow,
                    initialBookId = widgetBookId,
                    onReaderStateChanged = { active ->
                        isReaderActive = active // Activityの物理キーイベント判定用
                        isReaderActiveState = active // ComposeのRecomposition/LaunchedEffect再実行用
                    }
                )
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (isReaderActive && (isVolumeKeyNavEnabled || isAutoScrollActive) && (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) {
            volumeKeyEventFlow.tryEmit(keyCode)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainAppContainer(
    volumeKeyEventFlow: MutableSharedFlow<Int>,
    initialBookId: String?,
    onReaderStateChanged: (Boolean) -> Unit
) {
    val repository: BookRepository = org.koin.compose.koinInject()
    val settingsState = repository.appSettings.collectAsState(initial = null)
    val navController = rememberNavController()

    val settings = settingsState.value
    if (settings == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    val dynamicStartDestination = if (settings.startupScreen == "HISTORY") "history" else "bookshelf"

    // 現在のルートを監視
    val currentRoute = navController.currentBackStackEntryAsState().value?.destination?.route ?: ""
    val isReader = currentRoute.startsWith("reader/")

    var hasAutoResumed by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (initialBookId != null) {
            hasAutoResumed = true
            navController.navigate("reader/$initialBookId")
            return@LaunchedEffect
        }
        if (!hasAutoResumed) {
            hasAutoResumed = true
            if (settings.startupScreen == "RESUME_LAST" && settings.lastReadBookId != null) {
                navController.navigate("reader/${settings.lastReadBookId}")
            }
        }
    }

    LaunchedEffect(isReader) {
        onReaderStateChanged(isReader)
    }

    // 【設計意図】
    // リーダー画面表示中（isReader == true）は、外側Scaffoldがステータスバー領域をパディングとして除外してしまうと、
    // ステータスバー領域に外側Scaffoldの黒い背景色が取り残され、白/セピア読書時に黒帯＋黒アイコンで同化・不可視になります。
    // そのため、isReader時は contentWindowInsets をゼロにしてリーダー画面自身に全画面（ステータスバー裏含む）描画を委ねます。
    Scaffold(
        contentWindowInsets = if (isReader) androidx.compose.foundation.layout.WindowInsets(0.dp) else ScaffoldDefaults.contentWindowInsets,
        bottomBar = {
            if (!isReader) {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    tonalElevation = 3.dp,
                    modifier = Modifier.border(BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)))
                ) {
                    val screens: List<Triple<String, String, ImageVector>> = listOf(
                        Triple("bookshelf", "本棚", Icons.Default.Book),
                        Triple("settings", "設定", Icons.Default.Settings)
                    )
                    screens.forEach { (route, label, icon) ->
                        val selected = currentRoute == route
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                if (currentRoute != route) {
                                    navController.navigate(route) {
                                        popUpTo("bookshelf") {
                                            saveState = false
                                        }
                                        launchSingleTop = true
                                    }
                                }
                            },
                            icon = { Icon(imageVector = icon, contentDescription = label) },
                            label = { Text(label, fontSize = 11.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer
                            )
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(if (isReader) androidx.compose.foundation.layout.PaddingValues(0.dp) else innerPadding)
        ) {
            NavHost(navController = navController, startDestination = dynamicStartDestination) {
                composable("bookshelf") {
                    val bookshelfViewModel: BookshelfViewModel = koinViewModel()
                    BookshelfScreen(
                        viewModel = bookshelfViewModel,
                        onMenuClick = { },
                        onBookClick = { bookId ->
                            navController.navigate("reader/$bookId")
                        },
                        onNavigateToHistory = {
                            navController.navigate("history")
                        }
                    )
                }
                composable("history") {
                    val bookshelfViewModel: BookshelfViewModel = koinViewModel()
                    HistoryScreen(
                        viewModel = bookshelfViewModel,
                        onMenuClick = { navController.popBackStack() },
                        onBookClick = { bookId ->
                            navController.navigate("reader/$bookId")
                        }
                    )
                }
                composable("settings") {
                    val settingsViewModel: SettingsViewModel = koinViewModel()
                    SettingsScreen(
                        viewModel = settingsViewModel,
                        onMenuClick = { }
                    )
                }
                composable("reader/{bookId}") { backStackEntry ->
                    val bookId = backStackEntry.arguments?.getString("bookId") ?: ""
                    val readerViewModel: ReaderViewModel = koinViewModel()
                    ReaderScreen(
                        viewModel = readerViewModel,
                        bookId = bookId,
                        volumeKeyEventFlow = volumeKeyEventFlow,
                        onBackClick = { navController.popBackStack() }
                    )
                }
            }
        }
    }
}
