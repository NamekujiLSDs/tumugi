package cc.namekuji.tumugi

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import cc.namekuji.tumugi.data.AppSettings
import cc.namekuji.tumugi.data.BookRepository
import cc.namekuji.tumugi.sync.ProgressSync
import kotlinx.coroutines.CoroutineScope
import cc.namekuji.tumugi.data.ThemeMode
import cc.namekuji.tumugi.ui.bookshelf.BookshelfScreen
import cc.namekuji.tumugi.ui.bookshelf.BookshelfViewModel
import cc.namekuji.tumugi.ui.history.HistoryScreen
import cc.namekuji.tumugi.ui.reader.ReaderScreen
import cc.namekuji.tumugi.ui.reader.ReaderViewModel
import cc.namekuji.tumugi.ui.settings.SettingsCategory
import cc.namekuji.tumugi.ui.settings.SettingsScreen
import cc.namekuji.tumugi.ui.settings.SettingsViewModel
import cc.namekuji.tumugi.ui.theme.TumugiTheme
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.koin.android.ext.android.get
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {

    private val volumeKeyEventFlow = MutableSharedFlow<Int>(extraBufferCapacity = 1)
    private val pendingWidgetBookId = MutableStateFlow<String?>(null)
    private var isReaderActive = false
    private var isVolumeKeyNavEnabled = false
    private var isAutoScrollActive = false

    /** アプリに戻ってきたとき（プロセスが残っていて onAvailable が来ない場合）にも読書進捗を取りに行く。 */
    override fun onStart() {
        super.onStart()
        val sync: ProgressSync = get()
        get<CoroutineScope>().launch { sync.syncAll() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        intent?.getStringExtra("bookId")?.let { pendingWidgetBookId.value = it }

        val repository: BookRepository = get()
        lifecycleScope.launch {
            repository.appSettings.collect { settings ->
                isVolumeKeyNavEnabled = settings?.enableVolumeKeyNav ?: false
                isAutoScrollActive = settings?.enableAutoScroll ?: false
            }
        }

        setContent {
            val repo: BookRepository = koinInject()
            // 統計更新（10秒周期）による全体再コンポーズを抑止するため、統計カラムを除外して比較する
            val uiSettingsFlow = remember(repo) {
                repo.appSettings.distinctUntilChanged { old, new ->
                    if (old == null || new == null) return@distinctUntilChanged old === new
                    old.copy(
                        statsReadingTimeToday = 0L,
                        statsReadingTimeYesterday = 0L,
                        statsReadingTimeCumulative = 0L,
                        statsLastActiveDay = "",
                        statsReadCharacters = 0L,
                        statsReadingTimeHistoryJson = ""
                    ) == new.copy(
                        statsReadingTimeToday = 0L,
                        statsReadingTimeYesterday = 0L,
                        statsReadingTimeCumulative = 0L,
                        statsLastActiveDay = "",
                        statsReadCharacters = 0L,
                        statsReadingTimeHistoryJson = ""
                    )
                }
            }
            val settings by uiSettingsFlow.collectAsState(initial = null)
            val widgetBookId by pendingWidgetBookId.collectAsState()

            if (settings == null) {
                TumugiTheme {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                return@setContent
            }

            val loadedSettings = settings!!
            val activity = LocalContext.current as? Activity
            LaunchedEffect(loadedSettings.screenRotationLock, loadedSettings.readerRefreshRate) {
                activity?.let { act ->
                    val targetOrientation = when (loadedSettings.screenRotationLock) {
                        1 -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                        2 -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                        else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    }
                    if (act.requestedOrientation != targetOrientation) {
                        act.requestedOrientation = targetOrientation
                    }

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        val window = act.window
                        val params = window.attributes
                        val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            act.display
                        } else {
                            @Suppress("DEPRECATION")
                            window.windowManager.defaultDisplay
                        }
                        val currentMode = display?.mode
                        val modes = display?.supportedModes
                        val targetMode = if (loadedSettings.readerRefreshRate > 0 && modes != null) {
                            modes.firstOrNull { mode ->
                                mode.refreshRate.roundToInt() == loadedSettings.readerRefreshRate &&
                                    (currentMode == null || (mode.physicalWidth == currentMode.physicalWidth && mode.physicalHeight == currentMode.physicalHeight))
                            } ?: modes.firstOrNull { it.refreshRate.roundToInt() == loadedSettings.readerRefreshRate }
                        } else {
                            null
                        }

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
                        try {
                            val minField = params.javaClass.getField("preferredMinDisplayRefreshRate")
                            val maxField = params.javaClass.getField("preferredMaxDisplayRefreshRate")
                            if (minField.getFloat(params) != targetFps) {
                                minField.setFloat(params, targetFps)
                                changed = true
                            }
                            if (maxField.getFloat(params) != targetFps) {
                                maxField.setFloat(params, targetFps)
                                changed = true
                            }
                        } catch (_: Exception) {}

                        if (changed) {
                            act.window.attributes = params
                        }
                    }
                }
            }

            val isSystemDark = isSystemInDarkTheme()
            val isAppDark = when (loadedSettings.themeMode) {
                ThemeMode.LIGHT -> false
                ThemeMode.DARK, ThemeMode.BLACK -> true
                ThemeMode.SYSTEM -> isSystemDark
            }
            val isPureBlack = loadedSettings.themeMode == ThemeMode.BLACK || (isAppDark && loadedSettings.isOledPureBlack)

            var isReaderActiveState by remember { mutableStateOf(false) }

            /**
             * システムバーの表示・背景色・アイコン文字色を現在のテーマと同期する。
             * リーダー画面表示中は ReaderScreen 側で読書背景色に合わせて制御する。
             */
            LaunchedEffect(isReaderActiveState, isAppDark, isPureBlack) {
                activity?.let { act ->
                    val window = act.window
                    val controller = WindowCompat.getInsetsController(window, window.decorView)
                    if (!isReaderActiveState) {
                        controller.show(WindowInsetsCompat.Type.systemBars())
                        controller.isAppearanceLightStatusBars = !isAppDark
                        controller.isAppearanceLightNavigationBars = !isAppDark
                        val barColor = if (isAppDark) {
                            if (isPureBlack) android.graphics.Color.BLACK else android.graphics.Color.parseColor("#121212")
                        } else {
                            android.graphics.Color.parseColor("#FBFBFC")
                        }
                        window.statusBarColor = barColor
                        window.navigationBarColor = barColor
                    }
                }
            }

            TumugiTheme(
                themeMode = loadedSettings.themeMode,
                accentColorHex = loadedSettings.uiAccentColor,
                enableDynamicColor = loadedSettings.enableDynamicColor,
                isOledPureBlack = loadedSettings.isOledPureBlack
            ) {
                MainAppContainer(
                    settings = loadedSettings,
                    volumeKeyEventFlow = volumeKeyEventFlow,
                    pendingBookId = widgetBookId,
                    onConsumePendingBookId = { pendingWidgetBookId.value = null },
                    onReaderStateChanged = { active ->
                        isReaderActive = active
                        isReaderActiveState = active
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra("bookId")?.let { pendingWidgetBookId.value = it }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (isReaderActive && (isVolumeKeyNavEnabled || isAutoScrollActive) &&
            (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
        ) {
            volumeKeyEventFlow.tryEmit(keyCode)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }
}

@Composable
fun MainAppContainer(
    settings: AppSettings,
    volumeKeyEventFlow: MutableSharedFlow<Int>,
    pendingBookId: String?,
    onConsumePendingBookId: () -> Unit,
    onReaderStateChanged: (Boolean) -> Unit
) {
    val navController = rememberNavController()
    val dynamicStartDestination = if (settings.startupScreen == "HISTORY") "history" else "bookshelf"

    val currentRoute = navController.currentBackStackEntryAsState().value?.destination?.route ?: ""
    val isReader = currentRoute.startsWith("reader/")

    var hasAutoResumed by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(pendingBookId) {
        if (pendingBookId != null) {
            hasAutoResumed = true
            onConsumePendingBookId()
            navController.navigate("reader/$pendingBookId") {
                launchSingleTop = true
            }
        } else if (!hasAutoResumed) {
            hasAutoResumed = true
            if (settings.startupScreen == "RESUME_LAST" && settings.lastReadBookId != null) {
                navController.navigate("reader/${settings.lastReadBookId}") {
                    launchSingleTop = true
                }
            }
        }
    }

    LaunchedEffect(isReader) {
        onReaderStateChanged(isReader)
    }

    // リーダー画面表示中は外側 Scaffold の WindowInsets をゼロにし、ステータスバー裏まで描画させる
    Scaffold(
        contentWindowInsets = if (isReader) WindowInsets(0.dp) else ScaffoldDefaults.contentWindowInsets,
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
                        val selected = if (route == "settings") {
                            currentRoute.startsWith("settings")
                        } else {
                            currentRoute == route
                        }
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                if (!selected) {
                                    navController.navigate(route) {
                                        popUpTo(navController.graph.findStartDestination().id) {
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
                .padding(if (isReader) PaddingValues(0.dp) else innerPadding)
        ) {
            NavHost(navController = navController, startDestination = dynamicStartDestination) {
                composable("bookshelf") {
                    val bookshelfViewModel: BookshelfViewModel = koinViewModel()
                    BookshelfScreen(
                        viewModel = bookshelfViewModel,
                        onBookClick = { bookId ->
                            navController.navigate("reader/$bookId")
                        },
                        onNavigateToHistory = {
                            navController.navigate("history")
                        },
                        onNavigateToSync = {
                            navController.navigate("settings?category=SYNC")
                        }
                    )
                }
                composable("history") {
                    val bookshelfViewModel: BookshelfViewModel = koinViewModel()
                    HistoryScreen(
                        viewModel = bookshelfViewModel,
                        onBackClick = {
                            if (!navController.popBackStack()) {
                                navController.navigate("bookshelf") {
                                    popUpTo("history") { inclusive = true }
                                    launchSingleTop = true
                                }
                            }
                        },
                        onBookClick = { bookId ->
                            navController.navigate("reader/$bookId")
                        }
                    )
                }
                composable(
                    route = "settings?category={category}",
                    arguments = listOf(
                        navArgument("category") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        }
                    )
                ) { backStackEntry ->
                    val settingsViewModel: SettingsViewModel = koinViewModel()
                    val catArg = backStackEntry.arguments?.getString("category")
                    val initialCategory = catArg?.let {
                        runCatching { SettingsCategory.valueOf(it) }.getOrNull()
                    }
                    SettingsScreen(
                        viewModel = settingsViewModel,
                        initialCategory = initialCategory,
                        onBackClick = if (initialCategory != null) {
                            { navController.popBackStack() }
                        } else {
                            null
                        }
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
