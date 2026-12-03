package cc.namekuji.tumugi.ui.settings

import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.Display
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import cc.namekuji.tumugi.data.*
import cc.namekuji.tumugi.ui.sync.FolderSyncViewModel
import cc.namekuji.tumugi.ui.sync.SyncStatusUi
import cc.namekuji.tumugi.ui.theme.isColorLight
import cc.namekuji.tumugi.widget.TumugiWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import cc.namekuji.tumugi.sync.ProgressSync
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

enum class SettingsCategory {
    GENERAL, SYNC, READER, EPUB, WIDGET, SYSTEM
}

private val ACCENT_COLOR_PRESETS = listOf(
    "#3B82F6" to "ブルー",
    "#6366F1" to "インディゴ",
    "#10B981" to "エメラルド",
    "#F43F5E" to "ローズ",
    "#F59E0B" to "アンバー",
    "#8B5CF6" to "パープル",
    "#06B6D4" to "シアン",
    "#64748B" to "スレート"
)

private val HEX_COLOR_6_REGEX = Regex("^#?[0-9a-fA-F]{6}$")
private val HEX_COLOR_8_REGEX = Regex("^#?[0-9a-fA-F]{8}$")
private val YEAR_MONTH_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM", Locale.US)

private data class TileDef(val name: String, val label: String, val iconDefault: ImageVector)

private val ALL_QUICK_MENU_TILES = listOf(
    TileDef("SETTINGS", "設定", Icons.Default.Settings),
    TileDef("TOC", "目次", Icons.AutoMirrored.Filled.List),
    TileDef("AUTO_SCROLL", "自動スクロール", Icons.Default.PlayArrow),
    TileDef("RSVP", "RSVP速読", Icons.Default.FastForward),
    TileDef("NIGHT_MODE", "夜間モード", Icons.Default.Bedtime),
    TileDef("BOOKMARK", "しおり", Icons.Default.Bookmark),
    TileDef("THEME_TOGGLE", "テーマ切替", Icons.Default.LightMode),
    TileDef("FONT_SIZE_UP", "文字拡大", Icons.Default.Add),
    TileDef("FONT_SIZE_DOWN", "文字縮小", Icons.Default.Remove),
    TileDef("FULLSCREEN", "全画面", Icons.Default.Fullscreen),
    TileDef("ROTATION_LOCK", "回転ロック", Icons.Default.ScreenRotation),
    TileDef("BRIGHTNESS", "明るさ", Icons.Default.WbSunny),
    TileDef("NAV_MODE", "操作方法", Icons.Default.SwapHoriz),
    TileDef("KEEP_SCREEN_ON", "画面常時点灯", Icons.Default.Visibility),
    TileDef("VOLUME_KEY_NAV", "音量ページ送り", Icons.AutoMirrored.Filled.VolumeUp)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    modifier: Modifier = Modifier,
    initialCategory: SettingsCategory? = null,
    onBackClick: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val settings by viewModel.appSettings.collectAsState()
    val isBusy by viewModel.isBusy.collectAsState()
    val scrollState = rememberScrollState()

    var activeCategory by rememberSaveable(initialCategory) { mutableStateOf(initialCategory) }

    val handleBack = {
        if (activeCategory != null && activeCategory != initialCategory) {
            activeCategory = null
        } else {
            onBackClick?.invoke() ?: run { activeCategory = null }
        }
    }

    BackHandler(enabled = activeCategory != null || onBackClick != null) {
        handleBack()
    }

    LaunchedEffect(activeCategory) {
        scrollState.scrollTo(0)
        if (activeCategory == SettingsCategory.SYSTEM) {
            viewModel.calculateCacheSize(context)
        }
    }

    val backupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
        onResult = { uri ->
            if (uri != null) {
                viewModel.exportBackup(context, uri) { success ->
                    val msg = if (success) "バックアップを保存しました" else "バックアップに失敗しました"
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }
            }
        }
    )

    val restoreLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri ->
            if (uri != null) {
                viewModel.importBackup(context, uri) { success ->
                    val msg = if (success) "バックアップを復元しました" else "復元に失敗しました"
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }
            }
        }
    )

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Text(
                            text = when (activeCategory) {
                                null -> "設定"
                                SettingsCategory.GENERAL -> "全般・表示"
                                SettingsCategory.SYNC -> "ライブラリ同期"
                                SettingsCategory.READER -> "読書操作"
                                SettingsCategory.EPUB -> "EPUB"
                                SettingsCategory.WIDGET -> "ウィジェット"
                                SettingsCategory.SYSTEM -> "統計・データ"
                            },
                            fontWeight = FontWeight.Bold,
                            style = if (activeCategory == null) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium
                        )
                    },
                    navigationIcon = {
                        if (activeCategory != null || onBackClick != null) {
                            IconButton(onClick = handleBack) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "戻る",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        titleContentColor = MaterialTheme.colorScheme.onSurface,
                        navigationIconContentColor = MaterialTheme.colorScheme.onSurface
                    )
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f), thickness = 1.dp)
            }
        },
        contentWindowInsets = WindowInsets(0.dp),
        modifier = modifier
    ) { innerPadding ->
        val currentSettings = settings
        if (currentSettings == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
                .verticalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Spacer(modifier = Modifier.height(2.dp))

            when (activeCategory) {
                null -> {
                    CategoryCard("全般・表示", Icons.Default.Tune) { activeCategory = SettingsCategory.GENERAL }
                    CategoryCard("ライブラリ同期", Icons.Default.Sync) { activeCategory = SettingsCategory.SYNC }
                    CategoryCard("読書操作", Icons.Default.TouchApp) { activeCategory = SettingsCategory.READER }
                    CategoryCard("EPUB", Icons.AutoMirrored.Filled.MenuBook) { activeCategory = SettingsCategory.EPUB }
                    CategoryCard("ウィジェット", Icons.Default.Widgets) { activeCategory = SettingsCategory.WIDGET }
                    CategoryCard("統計・データ", Icons.Default.Analytics) { activeCategory = SettingsCategory.SYSTEM }
                }
                SettingsCategory.GENERAL -> GeneralSettingsSection(
                    currentSettings = currentSettings,
                    onUpdate = viewModel::updateSettings
                )
                SettingsCategory.SYNC -> SyncSettingsSection()
                SettingsCategory.READER -> ReaderSettingsSection(
                    currentSettings = currentSettings,
                    onUpdate = viewModel::updateSettings
                )
                SettingsCategory.EPUB -> EpubSettingsSection(
                    currentSettings = currentSettings,
                    onUpdate = viewModel::updateSettings
                )
                SettingsCategory.WIDGET -> WidgetSettingsSection(
                    currentSettings = currentSettings,
                    onUpdate = viewModel::updateSettings
                )
                SettingsCategory.SYSTEM -> SystemSettingsSection(
                    currentSettings = currentSettings,
                    viewModel = viewModel,
                    isBusy = isBusy,
                    onBackup = { backupLauncher.launch("tumugi_backup.json") },
                    onRestore = {
                        restoreLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                    }
                )
            }

            Spacer(modifier = Modifier.height(40.dp))
        }
    }
}

@Composable
private fun GeneralSettingsSection(
    currentSettings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit
) {
    val context = LocalContext.current

    SectionHeader(title = "起動")
    DropdownSettingRow(
        title = "初期画面",
        currentLabel = when (currentSettings.startupScreen) {
            "BOOKSHELF_ALL" -> "本棚（すべて）"
            "BOOKSHELF_EPUB" -> "本棚（小説）"
            "BOOKSHELF_CBZ" -> "本棚（コミック）"
            "HISTORY" -> "読書履歴"
            "RESUME_LAST" -> "最後に読んでいた本"
            else -> "本棚（すべて）"
        },
        options = listOf(
            "本棚（すべて）" to { onUpdate { it.copy(startupScreen = "BOOKSHELF_ALL") } },
            "本棚（小説）" to { onUpdate { it.copy(startupScreen = "BOOKSHELF_EPUB") } },
            "本棚（コミック）" to { onUpdate { it.copy(startupScreen = "BOOKSHELF_CBZ") } },
            "読書履歴" to { onUpdate { it.copy(startupScreen = "HISTORY") } },
            "最後に読んでいた本" to { onUpdate { it.copy(startupScreen = "RESUME_LAST") } }
        )
    )

    HorizontalDivider()
    SectionHeader(title = "本棚")
    SettingSwitchRow(
        title = "お気に入りを最上部に固定",
        checked = currentSettings.bookshelfPinFavorites,
        onCheckedChange = { checked -> onUpdate { it.copy(bookshelfPinFavorites = checked) } }
    )

    HorizontalDivider()
    SectionHeader(title = "外観・画面")

    DropdownSettingRow(
        title = "テーマ",
        currentLabel = when (currentSettings.themeMode) {
            ThemeMode.LIGHT -> "ライト"
            ThemeMode.DARK -> "ダーク"
            ThemeMode.SYSTEM -> "システム追従"
            ThemeMode.BLACK -> "ブラック (AMOLED)"
        },
        options = listOf(
            "ライト" to { onUpdate { it.copy(themeMode = ThemeMode.LIGHT) } },
            "ダーク" to { onUpdate { it.copy(themeMode = ThemeMode.DARK) } },
            "システム追従" to { onUpdate { it.copy(themeMode = ThemeMode.SYSTEM) } },
            "ブラック (AMOLED)" to { onUpdate { it.copy(themeMode = ThemeMode.BLACK) } }
        )
    )

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        SettingSwitchRow(
            title = "ダイナミックカラー",
            checked = currentSettings.enableDynamicColor,
            onCheckedChange = { checked -> onUpdate { it.copy(enableDynamicColor = checked) } }
        )
    }

    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(
            text = "アクセントカラー",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            ACCENT_COLOR_PRESETS.forEach { (hex, name) ->
                val parsedColor = remember(hex) {
                    runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(Color.Gray)
                }
                val isSelected = !currentSettings.enableDynamicColor &&
                    currentSettings.uiAccentColor.equals(hex, ignoreCase = true)
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(parsedColor)
                        .border(
                            BorderStroke(
                                if (isSelected) 2.5.dp else 1.dp,
                                if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
                            ),
                            CircleShape
                        )
                        .clickable {
                            onUpdate { it.copy(uiAccentColor = hex, enableDynamicColor = false) }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = name,
                            tint = if (isColorLight(parsedColor)) Color.Black else Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        HexColorPicker(
            title = "カスタムカラー",
            initialColorHex = currentSettings.uiAccentColor,
            onColorSelected = { hex ->
                onUpdate { it.copy(uiAccentColor = hex, enableDynamicColor = false) }
            }
        )
    }

    HorizontalDivider()

    SettingSwitchRow(
        title = "フルスクリーン表示",
        checked = currentSettings.enableFullscreen,
        onCheckedChange = { checked -> onUpdate { it.copy(enableFullscreen = checked) } }
    )

    SettingSwitchRow(
        title = "画面を常時オン",
        checked = currentSettings.keepScreenOn,
        onCheckedChange = { checked -> onUpdate { it.copy(keepScreenOn = checked) } }
    )

    SettingSwitchRow(
        title = "明るさを記憶",
        checked = currentSettings.restoreBrightness,
        onCheckedChange = { checked -> onUpdate { it.copy(restoreBrightness = checked) } }
    )

    DropdownSettingRow(
        title = "画面の向き",
        currentLabel = when (currentSettings.screenRotationLock) {
            1 -> "縦固定"
            2 -> "横固定"
            else -> "自動"
        },
        options = listOf(
            "自動" to { onUpdate { it.copy(screenRotationLock = 0) } },
            "縦固定" to { onUpdate { it.copy(screenRotationLock = 1) } },
            "横固定" to { onUpdate { it.copy(screenRotationLock = 2) } }
        )
    )

    SettingSliderRow(
        label = "上部余白",
        valueText = { v -> "${v.roundToInt()} dp" },
        initialValue = currentSettings.readerTopMargin.toFloat(),
        valueRange = 0f..120f,
        steps = 23,
        onValueCommit = { v -> onUpdate { it.copy(readerTopMargin = v.roundToInt()) } }
    )

    SettingSliderRow(
        label = "下部余白",
        valueText = { v -> "${v.roundToInt()} dp" },
        initialValue = currentSettings.readerBottomMargin.toFloat(),
        valueRange = 0f..120f,
        steps = 23,
        onValueCommit = { v -> onUpdate { it.copy(readerBottomMargin = v.roundToInt()) } }
    )

    val supportedRefreshRates = remember(context) {
        val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            (context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)
                ?.getDisplay(Display.DEFAULT_DISPLAY)
        } else {
            @Suppress("DEPRECATION")
            (context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)?.defaultDisplay
        }
        display?.supportedModes
            ?.map { it.refreshRate.roundToInt() }
            ?.distinct()
            ?.sorted()
            ?: listOf(60, 120)
    }

    DropdownSettingRow(
        title = "リフレッシュレート",
        currentLabel = if (currentSettings.readerRefreshRate <= 0) "自動" else "${currentSettings.readerRefreshRate} Hz",
        options = buildList {
            add("自動" to { onUpdate { it.copy(readerRefreshRate = -1) } })
            supportedRefreshRates.forEach { hz ->
                add("$hz Hz" to { onUpdate { it.copy(readerRefreshRate = hz) } })
            }
        }
    )
}

@Composable
private fun SyncSettingsSection() {
    val context = LocalContext.current
    val syncViewModel: FolderSyncViewModel = koinViewModel()
    val syncSettings by syncViewModel.appSettings.collectAsState()
    val isScanning by syncViewModel.isScanning.collectAsState()
    val syncStatus by syncViewModel.syncStatus.collectAsState()
    val scanProgress by syncViewModel.scanProgress.collectAsState()

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
        onResult = { uri ->
            if (uri != null) {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                try {
                    context.contentResolver.takePersistableUriPermission(uri, flags)
                } catch (_: Exception) {
                    runCatching {
                        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                }
                syncViewModel.addSourceFolder(uri)
            }
        }
    )

    val folderNamesMap by produceState<Map<String, String>>(
        initialValue = emptyMap(),
        syncSettings.bookSourceFolderUris
    ) {
        value = withContext(Dispatchers.IO) {
            syncSettings.bookSourceFolderUris.associateWith { uriStr ->
                runCatching {
                    DocumentFile.fromTreeUri(context, Uri.parse(uriStr))?.name
                }.getOrNull() ?: "アクセスできないフォルダ"
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column {
            Text(
                text = "同期フォルダ",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            if (syncSettings.bookSourceFolderUris.isNotEmpty()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${syncSettings.bookSourceFolderUris.size}件",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Button(
            onClick = { folderPickerLauncher.launch(null) },
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            shape = RoundedCornerShape(8.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            ),
            modifier = Modifier.height(38.dp)
        ) {
            Icon(imageVector = Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text("フォルダを追加", fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
    }

    Spacer(modifier = Modifier.height(4.dp))

    if (syncSettings.bookSourceFolderUris.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            syncSettings.bookSourceFolderUris.forEach { uriStr ->
                key(uriStr) {
                    val folderName = folderNamesMap[uriStr] ?: "読み込み中"
                    var showDetails by remember { mutableStateOf(false) }

                    Card(
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Folder,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = folderName,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (isScanning) {
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(10.dp),
                                                strokeWidth = 1.5.dp,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                            Text(
                                                text = "スキャン中",
                                                fontSize = 11.sp,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                }

                                IconButton(
                                    onClick = { syncViewModel.removeSourceFolder(uriStr) },
                                    modifier = Modifier.size(40.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "フォルダ登録解除",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .clickable { showDetails = !showDetails }
                                    .padding(vertical = 4.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "パス",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Icon(
                                    imageVector = if (showDetails) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(14.dp)
                                )
                            }

                            if (showDetails) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = uriStr,
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    lineHeight = 14.sp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(6.dp))
                                        .padding(8.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (isScanning || syncStatus !is SyncStatusUi.Idle || scanProgress != null) {
        Card(
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                when (val status = syncStatus) {
                    is SyncStatusUi.Running -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        val msg = scanProgress ?: if (status.isRescan) "再スキャン中" else "スキャン中"
                        Text(text = msg, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
                    }
                    is SyncStatusUi.Completed -> {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = Color(0xFF10B981),
                            modifier = Modifier.size(16.dp)
                        )
                        val msg = when {
                            status.isRescan -> "${status.count}冊を登録"
                            status.count == 0 -> "変更はありません"
                            else -> "${status.count}冊を更新"
                        }
                        Text(text = msg, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
                    }
                    is SyncStatusUi.Error -> {
                        Icon(
                            imageVector = Icons.Default.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp)
                        )
                        Column {
                            Text(
                                text = if (status.isRescan) "再スキャンに失敗しました" else "スキャンに失敗しました",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.error
                            )
                            status.detail?.takeIf { it.isNotBlank() }?.let { detail ->
                                Text(text = detail, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    SyncStatusUi.Idle -> {
                        if (isScanning) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = scanProgress ?: "スキャン中",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    }

    Button(
        onClick = { syncViewModel.startScan() },
        enabled = !isScanning && syncSettings.bookSourceFolderUris.isNotEmpty(),
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary
        ),
        shape = RoundedCornerShape(10.dp)
    ) {
        if (isScanning) {
            CircularProgressIndicator(
                color = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text("スキャン中", fontSize = 13.sp, fontWeight = FontWeight.Bold)
        } else {
            Icon(imageVector = Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("ライブラリをスキャン", fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
    }

    Spacer(modifier = Modifier.height(4.dp))

    ProgressSyncSettings()

    Spacer(modifier = Modifier.height(4.dp))

    Card(
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f)),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "本棚の初期化",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.error
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.DeleteForever,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = "読書進捗と履歴が消去されます",
                    fontSize = 11.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.height(10.dp))

            var showReScanConfirm by remember { mutableStateOf(false) }
            Button(
                onClick = { showReScanConfirm = true },
                enabled = !isScanning && syncSettings.bookSourceFolderUris.isNotEmpty(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp),
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                )
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("初期化して再スキャン", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
            }

            if (showReScanConfirm) {
                AlertDialog(
                    onDismissRequest = { showReScanConfirm = false },
                    shape = RoundedCornerShape(16.dp),
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    title = {
                        Text(
                            "本棚を初期化しますか",
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleSmall
                        )
                    },
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                            Text("読書進捗・履歴・フォルダ構成がすべて削除されます", fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                showReScanConfirm = false
                                syncViewModel.startReScanFromScratch()
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer
                            )
                        ) {
                            Text("初期化して再スキャン")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showReScanConfirm = false }) {
                            Text("キャンセル")
                        }
                    }
                )
            }
        }
    }
}

/**
 * 読書位置を端末間で共有する WebDAV（Nextcloud など）の接続先。
 * 保存と接続確認は sync/ProgressSync.kt の config / testConnection。
 */
@Composable
private fun ProgressSyncSettings() {
    val sync: ProgressSync = koinInject()
    val scope = rememberCoroutineScope()
    val saved = remember { sync.config }
    var url by remember { mutableStateOf(saved?.url.orEmpty()) }
    var user by remember { mutableStateOf(saved?.user.orEmpty()) }
    var password by remember { mutableStateOf(saved?.password.orEmpty()) }
    var isConnected by remember { mutableStateOf(saved != null) }
    var isTesting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    SectionHeader(title = "読書位置の同期")

    OutlinedTextField(
        value = url,
        onValueChange = { url = it },
        label = { Text("WebDAV URL", fontSize = 11.sp) },
        placeholder = { Text("https://example.com/remote.php/dav/files/ユーザー名", fontSize = 12.sp) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        modifier = Modifier.fillMaxWidth()
    )
    OutlinedTextField(
        value = user,
        onValueChange = { user = it },
        label = { Text("ユーザー名", fontSize = 11.sp) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    OutlinedTextField(
        value = password,
        onValueChange = { password = it },
        label = { Text("アプリパスワード", fontSize = 11.sp) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth()
    )

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(
            onClick = {
                val config = ProgressSync.Config(url, user, password)
                isTesting = true
                error = null
                scope.launch {
                    val result = sync.testConnection(config)
                    isTesting = false
                    error = result
                    if (result == null) {
                        sync.config = config
                        isConnected = true
                        sync.syncAll()
                    }
                }
            },
            enabled = !isTesting && url.isNotBlank(),
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.height(40.dp)
        ) {
            if (isTesting) {
                CircularProgressIndicator(
                    color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp
                )
            } else {
                Icon(imageVector = Icons.Default.CloudSync, contentDescription = null, modifier = Modifier.size(16.dp))
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text("接続", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
        }
        if (isConnected) {
            TextButton(onClick = {
                sync.config = null
                isConnected = false
                error = null
            }) {
                Text("接続を解除", fontSize = 12.sp)
            }
        }
    }

    val status = error
    if (status != null || isConnected) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(
                imageVector = if (status != null) Icons.Default.ErrorOutline else Icons.Default.CheckCircle,
                contentDescription = null,
                tint = if (status != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = if (status != null) "接続できません（$status）" else "接続済み",
                fontSize = 11.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ReaderSettingsSection(
    currentSettings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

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
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    SectionHeader(title = "ページ操作")

    DropdownSettingRow(
        title = "操作方法",
        currentLabel = when (currentSettings.navAllowedInput) {
            NavAllowedInput.SCROLL_ONLY -> "スクロールのみ"
            NavAllowedInput.TAP_ONLY -> "タップのみ"
            NavAllowedInput.BOTH -> "スクロール＋タップ"
        },
        options = listOf(
            "スクロール＋タップ" to { onUpdate { it.copy(navAllowedInput = NavAllowedInput.BOTH) } },
            "スクロールのみ" to { onUpdate { it.copy(navAllowedInput = NavAllowedInput.SCROLL_ONLY) } },
            "タップのみ" to { onUpdate { it.copy(navAllowedInput = NavAllowedInput.TAP_ONLY) } }
        )
    )

    DropdownSettingRow(
        title = "タップ移動量",
        currentLabel = when (currentSettings.navTapScrollAmount) {
            "PAGE_05" -> "1/2ページ"
            "PAGE_03" -> "1/3ページ"
            "LINES_3" -> "3行"
            "LINES_5" -> "5行"
            "LINES_10" -> "10行"
            else -> "1ページ"
        },
        options = listOf(
            "1ページ" to { onUpdate { it.copy(navTapScrollAmount = "PAGE_1") } },
            "1/2ページ" to { onUpdate { it.copy(navTapScrollAmount = "PAGE_05") } },
            "1/3ページ" to { onUpdate { it.copy(navTapScrollAmount = "PAGE_03") } },
            "3行" to { onUpdate { it.copy(navTapScrollAmount = "LINES_3") } },
            "5行" to { onUpdate { it.copy(navTapScrollAmount = "LINES_5") } },
            "10行" to { onUpdate { it.copy(navTapScrollAmount = "LINES_10") } }
        )
    )

    SettingSliderRow(
        label = "オーバースクロール感度",
        valueText = { v -> "${v.roundToInt()} dp" },
        initialValue = currentSettings.overscrollThreshold,
        valueRange = 20f..300f,
        steps = 13,
        onValueCommit = { v -> onUpdate { it.copy(overscrollThreshold = v) } }
    )

    SettingSwitchRow(
        title = "音量ボタンでページ移動",
        checked = currentSettings.enableVolumeKeyNav,
        onCheckedChange = { checked -> onUpdate { it.copy(enableVolumeKeyNav = checked) } }
    )

    if (currentSettings.enableVolumeKeyNav) {
        DropdownSettingRow(
            title = "音量ボタンの移動量",
            currentLabel = when (currentSettings.navVolumeScrollAmount) {
                "PAGE_05" -> "1/2ページ"
                "PAGE_03" -> "1/3ページ"
                "LINES_3" -> "3行"
                "LINES_5" -> "5行"
                "LINES_10" -> "10行"
                else -> "1ページ"
            },
            options = listOf(
                "1ページ" to { onUpdate { it.copy(navVolumeScrollAmount = "PAGE_1") } },
                "1/2ページ" to { onUpdate { it.copy(navVolumeScrollAmount = "PAGE_05") } },
                "1/3ページ" to { onUpdate { it.copy(navVolumeScrollAmount = "PAGE_03") } },
                "3行" to { onUpdate { it.copy(navVolumeScrollAmount = "LINES_3") } },
                "5行" to { onUpdate { it.copy(navVolumeScrollAmount = "LINES_5") } },
                "10行" to { onUpdate { it.copy(navVolumeScrollAmount = "LINES_10") } }
            )
        )

        SettingSliderRow(
            label = "連続入力の間隔",
            valueText = { v -> "${v.roundToInt()} ms" },
            initialValue = currentSettings.volumeKeyDebounceMs.toFloat(),
            valueRange = 0f..1000f,
            steps = 19,
            onValueCommit = { v -> onUpdate { it.copy(volumeKeyDebounceMs = v.roundToInt()) } }
        )
    }

    HorizontalDivider()
    SectionHeader(title = "クイックメニュー")

    SettingSliderRow(
        label = "行数",
        valueText = { v -> "${v.roundToInt()}行" },
        initialValue = currentSettings.quickMenuRows.toFloat(),
        valueRange = 1f..3f,
        steps = 1,
        onValueCommit = { v -> onUpdate { it.copy(quickMenuRows = v.roundToInt()) } }
    )

    SettingSwitchRow(
        title = "音楽コントロール",
        checked = currentSettings.enableMusicControls,
        onCheckedChange = { checked -> onUpdate { it.copy(enableMusicControls = checked) } }
    )

    if (currentSettings.enableMusicControls && !hasNotificationAccess) {
        OutlinedButton(
            onClick = {
                runCatching {
                    context.startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
                }
            },
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.NotificationsActive, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("通知アクセスを許可", fontSize = 12.sp)
        }
    }

    SettingSliderRow(
        label = "余白",
        valueText = { v -> "${v.roundToInt()} dp" },
        initialValue = currentSettings.quickMenuPadding.toFloat(),
        valueRange = 0f..32f,
        steps = 31,
        onValueCommit = { v -> onUpdate { it.copy(quickMenuPadding = v.roundToInt()) } }
    )

    Text(
        text = "表示タイル",
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 4.dp)
    )
    QuickMenuTileEditor(
        currentTilesJson = currentSettings.quickMenuTiles,
        onTilesChanged = { newJson -> onUpdate { it.copy(quickMenuTiles = newJson) } }
    )
}

@Composable
private fun EpubSettingsSection(
    currentSettings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit
) {
    val context = LocalContext.current

    val fontFiles by produceState<List<Pair<String, String>>>(
        initialValue = emptyList(),
        currentSettings.epubFontFolderUri
    ) {
        val uriStr = currentSettings.epubFontFolderUri
        value = if (uriStr == null) {
            emptyList()
        } else {
            withContext(Dispatchers.IO) {
                val list = mutableListOf<Pair<String, String>>()
                runCatching {
                    val folder = DocumentFile.fromTreeUri(context, Uri.parse(uriStr))
                    folder?.listFiles()?.forEach { file ->
                        val name = file.name
                        if (file.isFile && name != null &&
                            (name.endsWith(".ttf", true) || name.endsWith(".otf", true))
                        ) {
                            list.add(name to file.uri.toString())
                        }
                    }
                }
                list
            }
        }
    }

    val fontFolderName by produceState<String?>(
        initialValue = null,
        currentSettings.epubFontFolderUri
    ) {
        val uriStr = currentSettings.epubFontFolderUri
        value = if (uriStr == null) {
            null
        } else {
            withContext(Dispatchers.IO) {
                runCatching { DocumentFile.fromTreeUri(context, Uri.parse(uriStr))?.name }.getOrNull()
            }
        }
    }

    val fontFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
        onResult = { uri ->
            if (uri != null) {
                try {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                    onUpdate { it.copy(epubFontFolderUri = uri.toString(), epubCustomFontUri = null) }
                } catch (_: Exception) {
                    Toast.makeText(context, "フォントフォルダの登録に失敗しました", Toast.LENGTH_SHORT).show()
                }
            }
        }
    )

    val backgroundImageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri ->
            if (uri != null) {
                try {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                    onUpdate { it.copy(epubBackgroundImageUri = uri.toString()) }
                } catch (_: Exception) {
                    Toast.makeText(context, "背景画像の登録に失敗しました", Toast.LENGTH_SHORT).show()
                }
            }
        }
    )

    SectionHeader(title = "レイアウト")

    DropdownSettingRow(
        title = "表示方向",
        currentLabel = when (currentSettings.epubDirection) {
            EpubDirection.VERTICAL -> "縦書き"
            EpubDirection.HORIZONTAL -> "横書き"
        },
        options = listOf(
            "縦書き" to { onUpdate { it.copy(epubDirection = EpubDirection.VERTICAL) } },
            "横書き" to { onUpdate { it.copy(epubDirection = EpubDirection.HORIZONTAL) } }
        )
    )

    SettingSwitchRow(
        title = "書籍のレイアウトを上書き",
        checked = currentSettings.forceCssOverwrite,
        onCheckedChange = { checked -> onUpdate { it.copy(forceCssOverwrite = checked) } }
    )

    SettingSliderRow(
        label = "フォントサイズ",
        valueText = { v -> "${v.roundToInt()} sp" },
        initialValue = currentSettings.epubFontSize.toFloat(),
        valueRange = 10f..40f,
        steps = 29,
        onValueCommit = { v -> onUpdate { it.copy(epubFontSize = v.roundToInt()) } }
    )

    SettingSliderRow(
        label = "行間",
        valueText = { v -> String.format(Locale.US, "%.1f", v) },
        initialValue = currentSettings.epubLineSpacing,
        valueRange = 1.0f..3.0f,
        steps = 19,
        onValueCommit = { v -> onUpdate { it.copy(epubLineSpacing = (v * 10f).roundToInt() / 10f) } }
    )

    SettingSliderRow(
        label = "余白",
        valueText = { v -> "${v.roundToInt()} dp" },
        initialValue = currentSettings.epubMargin.toFloat(),
        valueRange = 0f..48f,
        steps = 11,
        onValueCommit = { v -> onUpdate { it.copy(epubMargin = v.roundToInt()) } }
    )

    SettingSwitchRow(
        title = "自動スクロール",
        checked = currentSettings.enableAutoScroll,
        onCheckedChange = { checked -> onUpdate { it.copy(enableAutoScroll = checked) } }
    )

    if (currentSettings.enableAutoScroll) {
        SettingSliderRow(
            label = "スクロール速度",
            valueText = { v -> "${v.roundToInt()}" },
            initialValue = currentSettings.autoScrollSpeed.toFloat(),
            valueRange = 1f..20f,
            steps = 18,
            onValueCommit = { v -> onUpdate { it.copy(autoScrollSpeed = v.roundToInt()) } }
        )
    }

    DropdownSettingRow(
        title = "開始カウントダウン",
        currentLabel = if (currentSettings.countdownSeconds == 0) "なし" else "${currentSettings.countdownSeconds}秒",
        options = listOf(
            "なし" to { onUpdate { it.copy(countdownSeconds = 0) } },
            "3秒" to { onUpdate { it.copy(countdownSeconds = 3) } },
            "5秒" to { onUpdate { it.copy(countdownSeconds = 5) } }
        )
    )

    HorizontalDivider()
    SectionHeader(title = "ルビ")

    SettingSwitchRow(
        title = "ルビを表示",
        checked = currentSettings.showRuby,
        onCheckedChange = { checked -> onUpdate { it.copy(showRuby = checked) } }
    )

    if (currentSettings.showRuby) {
        SettingSliderRow(
            label = "ルビサイズ",
            valueText = { v -> "${v.roundToInt()}%" },
            initialValue = currentSettings.epubRubySize * 100f,
            valueRange = 30f..100f,
            steps = 13,
            onValueCommit = { v -> onUpdate { it.copy(epubRubySize = v.roundToInt() / 100f) } }
        )
    }

    HorizontalDivider()
    SectionHeader(title = "フォント")

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = "フォントフォルダ")
            if (currentSettings.epubFontFolderUri != null) {
                val summary = if (fontFolderName != null) {
                    "${fontFolderName}・${fontFiles.size}件"
                } else {
                    "${fontFiles.size}件のフォント"
                }
                Text(
                    text = summary,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.secondary
                )
            }
        }
        Button(
            onClick = { fontFolderLauncher.launch(null) },
            shape = RoundedCornerShape(8.dp)
        ) {
            Text("フォルダを選択")
        }
    }

    if (fontFiles.isNotEmpty()) {
        DropdownSettingRow(
            title = "使用フォント",
            currentLabel = fontFiles.find { it.second == currentSettings.epubCustomFontUri }?.first ?: "デフォルト",
            options = buildList {
                add("デフォルト" to { onUpdate { it.copy(epubCustomFontUri = null) } })
                fontFiles.forEach { (name, uri) ->
                    add(name to { onUpdate { it.copy(epubCustomFontUri = uri) } })
                }
            }
        )
    }

    HorizontalDivider()
    SectionHeader(title = "背景")

    DropdownSettingRow(
        title = "種類",
        currentLabel = when (currentSettings.epubBackgroundType) {
            BackgroundType.COLOR -> "単色"
            BackgroundType.IMAGE -> "画像"
        },
        options = listOf(
            "単色" to { onUpdate { it.copy(epubBackgroundType = BackgroundType.COLOR) } },
            "画像" to { onUpdate { it.copy(epubBackgroundType = BackgroundType.IMAGE) } }
        )
    )

    if (currentSettings.epubBackgroundType == BackgroundType.COLOR) {
        HexColorPicker(
            title = "背景色",
            initialColorHex = currentSettings.epubBackgroundColor,
            onColorSelected = { hex -> onUpdate { it.copy(epubBackgroundColor = hex) } }
        )
        HexColorPicker(
            title = "文字色",
            initialColorHex = currentSettings.epubTextColor,
            onColorSelected = { hex -> onUpdate { it.copy(epubTextColor = hex) } }
        )
    } else {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(text = "背景画像", modifier = Modifier.weight(1f))
            if (currentSettings.epubBackgroundImageUri != null) {
                OutlinedButton(
                    onClick = { onUpdate { it.copy(epubBackgroundImageUri = null) } },
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text("クリア")
                }
            }
            Button(
                onClick = { backgroundImageLauncher.launch(arrayOf("image/*")) },
                shape = RoundedCornerShape(8.dp)
            ) {
                Text("画像を選択")
            }
        }
    }

    HorizontalDivider()
    SectionHeader(title = "カスタムCSS")

    var localCss by remember(currentSettings.epubCustomCss) { mutableStateOf(currentSettings.epubCustomCss) }
    LaunchedEffect(localCss) {
        if (localCss != currentSettings.epubCustomCss) {
            delay(400L)
            onUpdate { it.copy(epubCustomCss = localCss) }
        }
    }
    OutlinedTextField(
        value = localCss,
        onValueChange = { localCss = it },
        label = { Text("CSS", fontSize = 11.sp) },
        placeholder = { Text("p { text-indent: 1em; }", fontSize = 12.sp) },
        modifier = Modifier
            .fillMaxWidth()
            .height(120.dp),
        textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp)
    )

    HorizontalDivider()
    SectionHeader(title = "RSVP")

    SettingSliderRow(
        label = "速度",
        valueText = { v -> "${v.roundToInt()} WPM" },
        initialValue = currentSettings.rsvpSpeed.toFloat(),
        valueRange = 100f..1000f,
        steps = 17,
        onValueCommit = { v -> onUpdate { it.copy(rsvpSpeed = v.roundToInt()) } }
    )

    SettingSliderRow(
        label = "文字サイズ",
        valueText = { v -> "${v.roundToInt()} sp" },
        initialValue = currentSettings.rsvpFontSize.toFloat(),
        valueRange = 16f..80f,
        steps = 15,
        onValueCommit = { v -> onUpdate { it.copy(rsvpFontSize = v.roundToInt()) } }
    )

    DropdownSettingRow(
        title = "画面の向き",
        currentLabel = when (currentSettings.rsvpScreenOrientation) {
            1 -> "縦画面固定"
            2 -> "横画面固定"
            else -> "自動"
        },
        options = listOf(
            "自動" to { onUpdate { it.copy(rsvpScreenOrientation = 0) } },
            "縦画面固定" to { onUpdate { it.copy(rsvpScreenOrientation = 1) } },
            "横画面固定" to { onUpdate { it.copy(rsvpScreenOrientation = 2) } }
        )
    )

    HorizontalDivider()
    SectionHeader(title = "画面フィルター")

    SettingSwitchRow(
        title = "ブルーライトフィルター",
        checked = currentSettings.epubEnableBlueLightFilter,
        onCheckedChange = { checked -> onUpdate { it.copy(epubEnableBlueLightFilter = checked) } }
    )

    if (currentSettings.epubEnableBlueLightFilter) {
        SettingSliderRow(
            label = "強度",
            valueText = { v -> "${(v * 100).roundToInt()}%" },
            initialValue = currentSettings.epubBlueLightFilterOpacity,
            valueRange = 0.05f..0.5f,
            steps = 8,
            onValueCommit = { v -> onUpdate { it.copy(epubBlueLightFilterOpacity = v) } }
        )
    }

    SettingSwitchRow(
        title = "夜間モード",
        checked = currentSettings.epubEnableNightEyeStrainMode,
        onCheckedChange = { checked -> onUpdate { it.copy(epubEnableNightEyeStrainMode = checked) } }
    )
}

@Composable
private fun WidgetSettingsSection(
    currentSettings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit
) {
    val context = LocalContext.current

    DropdownSettingRow(
        title = "表示順",
        currentLabel = when (currentSettings.widgetSortType) {
            1 -> "タイトル順"
            2 -> "進捗率順"
            else -> "最近読んだ順"
        },
        options = listOf(
            "最近読んだ順" to {
                onUpdate { it.copy(widgetSortType = 0) }
                TumugiWidgetProvider.triggerUpdate(context)
            },
            "タイトル順" to {
                onUpdate { it.copy(widgetSortType = 1) }
                TumugiWidgetProvider.triggerUpdate(context)
            },
            "進捗率順" to {
                onUpdate { it.copy(widgetSortType = 2) }
                TumugiWidgetProvider.triggerUpdate(context)
            }
        )
    )

    SettingSwitchRow(
        title = "お気に入りを最上部に固定",
        checked = currentSettings.widgetPinFavorites,
        onCheckedChange = { checked ->
            onUpdate { it.copy(widgetPinFavorites = checked) }
            TumugiWidgetProvider.triggerUpdate(context)
        }
    )
}

@Composable
private fun SystemSettingsSection(
    currentSettings: AppSettings,
    viewModel: SettingsViewModel,
    isBusy: Boolean,
    onBackup: () -> Unit,
    onRestore: () -> Unit
) {
    val context = LocalContext.current

    SectionHeader(title = "読書統計")

    var selectedStatsPeriod by remember { mutableStateOf("TODAY") }
    val statsTime = remember(
        selectedStatsPeriod,
        currentSettings.statsReadingTimeHistoryJson,
        currentSettings.statsReadingTimeToday,
        currentSettings.statsReadingTimeYesterday,
        currentSettings.statsReadingTimeCumulative,
        currentSettings.statsLastActiveDay
    ) {
        computeReadingTimeForPeriod(selectedStatsPeriod, currentSettings)
    }

    DropdownSettingRow(
        title = "期間",
        currentLabel = when (selectedStatsPeriod) {
            "TODAY" -> "今日"
            "YESTERDAY" -> "昨日"
            "LAST_7" -> "過去7日間"
            "LAST_30" -> "過去30日間"
            "THIS_MONTH" -> "今月"
            "LAST_MONTH" -> "先月"
            else -> "累計"
        },
        options = listOf(
            "今日" to { selectedStatsPeriod = "TODAY" },
            "昨日" to { selectedStatsPeriod = "YESTERDAY" },
            "過去7日間" to { selectedStatsPeriod = "LAST_7" },
            "過去30日間" to { selectedStatsPeriod = "LAST_30" },
            "今月" to { selectedStatsPeriod = "THIS_MONTH" },
            "先月" to { selectedStatsPeriod = "LAST_MONTH" },
            "累計" to { selectedStatsPeriod = "CUMULATIVE" }
        )
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("読書時間", fontWeight = FontWeight.Bold, fontSize = 12.sp)
        Text(
            text = formatStatsDuration(statsTime),
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold
        )
    }

    Spacer(modifier = Modifier.height(4.dp))
    SectionHeader(title = "データ管理")

    val cacheSize by viewModel.cacheSize.collectAsState()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = "キャッシュ")
            Text(
                text = cacheSize,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.secondary
            )
        }
        Button(
            onClick = { viewModel.clearCache(context) },
            enabled = !isBusy,
            shape = RoundedCornerShape(8.dp)
        ) {
            Text("キャッシュを削除")
        }
    }

    var cleanupResultMsg by remember { mutableStateOf<String?>(null) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = "重複・不要書籍の整理")
            cleanupResultMsg?.let { msg ->
                Text(
                    text = msg,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.secondary
                )
            }
        }
        Button(
            onClick = {
                viewModel.cleanupDuplicatesAndMissing { merged, cleaned ->
                    cleanupResultMsg = "重複${merged}冊を統合・不要${cleaned}冊を削除"
                }
            },
            enabled = !isBusy,
            shape = RoundedCornerShape(8.dp)
        ) {
            Text("ライブラリを整理")
        }
    }

    var showResetStatsConfirm by remember { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(text = "読書統計", modifier = Modifier.weight(1f))
        Button(
            onClick = { showResetStatsConfirm = true },
            enabled = !isBusy,
            shape = RoundedCornerShape(8.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer
            )
        ) {
            Text("統計をリセット")
        }
    }

    if (showResetStatsConfirm) {
        AlertDialog(
            onDismissRequest = { showResetStatsConfirm = false },
            shape = RoundedCornerShape(16.dp),
            title = { Text("読書統計をリセット") },
            text = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                    Text("すべての読書時間と文字数の記録が削除されます")
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.resetReadingStats(context)
                        showResetStatsConfirm = false
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    )
                ) {
                    Text("統計をリセット")
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetStatsConfirm = false }) {
                    Text("キャンセル")
                }
            }
        )
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(text = "バックアップ", modifier = Modifier.weight(1f))
        Button(onClick = onBackup, shape = RoundedCornerShape(8.dp)) {
            Text("ファイルに書き出す")
        }
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(text = "復元", modifier = Modifier.weight(1f))
        Button(onClick = onRestore, shape = RoundedCornerShape(8.dp)) {
            Text("ファイルから読み込む")
        }
    }

    var showResetConfirm by remember { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(text = "アプリ設定", modifier = Modifier.weight(1f))
        Button(
            onClick = { showResetConfirm = true },
            enabled = !isBusy,
            shape = RoundedCornerShape(8.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer
            )
        ) {
            Text("設定を初期化")
        }
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            shape = RoundedCornerShape(16.dp),
            title = { Text("アプリ設定を初期化") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                        Text("設定・同期フォルダ登録・読書統計がすべて初期化されます")
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                        Text("書籍ファイルは残ります")
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.factoryReset(context)
                        showResetConfirm = false
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    )
                ) {
                    Text("設定を初期化")
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) {
                    Text("キャンセル")
                }
            }
        )
    }

    HorizontalDivider()
    SectionHeader(title = "アプリ情報")

    val versionName = remember(context) {
        runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "1.1.0"
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
    ) {
        Text(text = "バージョン", modifier = Modifier.weight(1f))
        Text(
            text = "$versionName (紡 - tumugi)",
            color = MaterialTheme.colorScheme.secondary,
            fontWeight = FontWeight.Bold
        )
    }
}

private fun formatStatsDuration(seconds: Long): String {
    val hrs = seconds / 3600L
    val mins = (seconds % 3600L) / 60L
    return if (hrs > 0) "${hrs}時間${mins}分" else "${mins}分"
}

private fun computeReadingTimeForPeriod(period: String, settings: AppSettings): Long {
    val historyMap = try {
        val json = JSONObject(settings.statsReadingTimeHistoryJson)
        val map = mutableMapOf<String, Long>()
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            map[key] = json.optLong(key, 0L).coerceIn(0L, 86400L)
        }
        map
    } catch (_: Exception) {
        emptyMap()
    }

    val today = LocalDate.now()
    val todayStr = today.toString()
    val yesterdayStr = today.minusDays(1).toString()

    return when (period) {
        "TODAY" -> {
            val fallback = if (settings.statsLastActiveDay == todayStr) settings.statsReadingTimeToday else 0L
            (historyMap[todayStr] ?: fallback).coerceIn(0L, 86400L)
        }
        "YESTERDAY" -> {
            val fallback = when (settings.statsLastActiveDay) {
                todayStr -> settings.statsReadingTimeYesterday
                yesterdayStr -> settings.statsReadingTimeToday
                else -> 0L
            }
            (historyMap[yesterdayStr] ?: fallback).coerceIn(0L, 86400L)
        }
        "LAST_7" -> (0..6).sumOf { historyMap[today.minusDays(it.toLong()).toString()] ?: 0L }
        "LAST_30" -> (0..29).sumOf { historyMap[today.minusDays(it.toLong()).toString()] ?: 0L }
        "THIS_MONTH" -> {
            val ym = today.format(YEAR_MONTH_FORMATTER)
            historyMap.filterKeys { it.startsWith(ym) }.values.sum()
        }
        "LAST_MONTH" -> {
            val ym = today.minusMonths(1).format(YEAR_MONTH_FORMATTER)
            historyMap.filterKeys { it.startsWith(ym) }.values.sum()
        }
        else -> settings.statsReadingTimeCumulative
    }
}

@Composable
private fun SettingSliderRow(
    label: String,
    valueText: (Float) -> String,
    initialValue: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueCommit: (Float) -> Unit
) {
    var localValue by remember(initialValue) {
        mutableFloatStateOf(initialValue.coerceIn(valueRange.start, valueRange.endInclusive))
    }
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = label, fontSize = 13.sp)
            Text(
                text = valueText(localValue),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Slider(
            value = localValue,
            onValueChange = { localValue = it },
            onValueChangeFinished = { onValueCommit(localValue) },
            valueRange = valueRange,
            steps = steps.coerceAtLeast(0)
        )
    }
}

@Composable
fun CategoryCard(
    title: String,
    icon: ImageVector,
    onClick: () -> Unit
) {
    Card(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp)),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
            }

            Spacer(modifier = Modifier.width(14.dp))

            Text(
                text = title,
                fontWeight = FontWeight.Bold,
                fontSize = 14.5.sp,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )

            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
fun DropdownSettingRow(
    title: String,
    currentLabel: String,
    options: List<Pair<String, () -> Unit>>
) {
    var expanded by remember { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        Text(text = title, modifier = Modifier.weight(1f))
        Box {
            Text(
                text = currentLabel,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { expanded = true }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold
            )
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { (label, action) ->
                    DropdownMenuItem(
                        text = { Text(label) },
                        onClick = {
                            action()
                            expanded = false
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun SectionHeader(title: String) {
    Text(
        text = title,
        fontSize = 14.sp,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(vertical = 4.dp)
    )
}

@Composable
fun SettingSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        Text(text = title, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
fun HexColorPicker(
    title: String,
    initialColorHex: String,
    onColorSelected: (String) -> Unit
) {
    var hexInput by remember(initialColorHex) { mutableStateOf(initialColorHex) }

    val parsedColor = remember(hexInput) {
        val cleanHex = if (hexInput.startsWith("#")) hexInput.substring(1) else hexInput
        if (!HEX_COLOR_6_REGEX.matches(cleanHex) && !HEX_COLOR_8_REGEX.matches(cleanHex)) {
            null
        } else {
            runCatching { Color(android.graphics.Color.parseColor("#$cleanHex")) }.getOrNull()
        }
    }

    val validColor = parsedColor ?: Color.White

    var r by remember(initialColorHex) { mutableFloatStateOf(validColor.red * 255f) }
    var g by remember(initialColorHex) { mutableFloatStateOf(validColor.green * 255f) }
    var b by remember(initialColorHex) { mutableFloatStateOf(validColor.blue * 255f) }

    fun currentHex(red: Float, green: Float, blue: Float): String {
        val ir = red.roundToInt().coerceIn(0, 255)
        val ig = green.roundToInt().coerceIn(0, 255)
        val ib = blue.roundToInt().coerceIn(0, 255)
        return String.format(Locale.US, "#%02X%02X%02X", ir, ig, ib)
    }

    val previewColor = remember(r, g, b, validColor) {
        if (parsedColor != null) validColor else Color(r.roundToInt(), g.roundToInt(), b.roundToInt())
    }

    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(
            text = title,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(6.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(previewColor)
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
            )
            Spacer(modifier = Modifier.width(16.dp))

            OutlinedTextField(
                value = hexInput,
                onValueChange = { newVal ->
                    if (newVal.length <= 9) {
                        hexInput = newVal
                        if (HEX_COLOR_6_REGEX.matches(newVal) || HEX_COLOR_8_REGEX.matches(newVal)) {
                            val formatted = if (newVal.startsWith("#")) newVal else "#$newVal"
                            runCatching { android.graphics.Color.parseColor(formatted) }.onSuccess { colorInt ->
                                val c = Color(colorInt)
                                r = c.red * 255f
                                g = c.green * 255f
                                b = c.blue * 255f
                                onColorSelected(formatted)
                            }
                        }
                    }
                },
                label = { Text("Hex", fontSize = 11.sp) },
                singleLine = true,
                modifier = Modifier.width(120.dp),
                textStyle = LocalTextStyle.current.copy(textAlign = TextAlign.Center, fontSize = 13.sp)
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        val redColor = Color(0xFFE57373)
        val greenColor = Color(0xFF81C784)
        val blueColor = Color(0xFF64B5F6)

        RgbChannelSlider("R", r, redColor, onChange = { r = it; hexInput = currentHex(r, g, b) }) {
            onColorSelected(currentHex(r, g, b))
        }
        RgbChannelSlider("G", g, greenColor, onChange = { g = it; hexInput = currentHex(r, g, b) }) {
            onColorSelected(currentHex(r, g, b))
        }
        RgbChannelSlider("B", b, blueColor, onChange = { b = it; hexInput = currentHex(r, g, b) }) {
            onColorSelected(currentHex(r, g, b))
        }
    }
}

@Composable
private fun RgbChannelSlider(
    channel: String,
    value: Float,
    tint: Color,
    onChange: (Float) -> Unit,
    onCommit: () -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text = "$channel ${value.roundToInt()}", modifier = Modifier.width(46.dp), fontSize = 11.sp)
        Slider(
            value = value,
            onValueChange = onChange,
            onValueChangeFinished = onCommit,
            valueRange = 0f..255f,
            modifier = Modifier.weight(1f),
            colors = SliderDefaults.colors(thumbColor = tint, activeTrackColor = tint)
        )
    }
}

// ─────────────────────────────────────
// クイックメニュータイル編集コンポーネント
// ─────────────────────────────────────
@Composable
fun QuickMenuTileEditor(
    currentTilesJson: String,
    onTilesChanged: (String) -> Unit
) {
    val validTileNames = remember { ALL_QUICK_MENU_TILES.map { it.name }.toSet() }
    val selectedTiles = remember(currentTilesJson) {
        try {
            val arr = JSONArray(currentTilesJson)
            val list = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val name = arr.optString(i)
                if (name in validTileNames && name !in list) list.add(name)
            }
            if (list.isEmpty()) list.add("SETTINGS")
            list.toMutableStateList()
        } catch (_: Exception) {
            mutableStateListOf("SETTINGS", "TOC", "AUTO_SCROLL", "RSVP", "NIGHT_MODE", "BOOKMARK")
        }
    }

    fun emitTiles() {
        val jsonArray = JSONArray()
        selectedTiles.forEach { jsonArray.put(it) }
        onTilesChanged(jsonArray.toString())
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)), RoundedCornerShape(12.dp))
            .padding(12.dp)
    ) {
        Text(
            text = "表示中",
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(bottom = 6.dp)
        )

        selectedTiles.forEachIndexed { index, tileName ->
            val tile = ALL_QUICK_MENU_TILES.find { it.name == tileName } ?: return@forEachIndexed
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp)
            ) {
                Icon(imageVector = tile.iconDefault, contentDescription = tile.label, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(12.dp))
                Text(text = tile.label, modifier = Modifier.weight(1f), fontSize = 13.sp)

                IconButton(
                    onClick = {
                        if (index > 0) {
                            val temp = selectedTiles[index]
                            selectedTiles[index] = selectedTiles[index - 1]
                            selectedTiles[index - 1] = temp
                            emitTiles()
                        }
                    },
                    enabled = index > 0,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(imageVector = Icons.Default.KeyboardArrowUp, contentDescription = "上へ", modifier = Modifier.size(18.dp))
                }
                IconButton(
                    onClick = {
                        if (index < selectedTiles.size - 1) {
                            val temp = selectedTiles[index]
                            selectedTiles[index] = selectedTiles[index + 1]
                            selectedTiles[index + 1] = temp
                            emitTiles()
                        }
                    },
                    enabled = index < selectedTiles.size - 1,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(imageVector = Icons.Default.KeyboardArrowDown, contentDescription = "下へ", modifier = Modifier.size(18.dp))
                }

                IconButton(
                    onClick = {
                        if (selectedTiles.size > 1) {
                            selectedTiles.removeAt(index)
                            emitTiles()
                        }
                    },
                    enabled = selectedTiles.size > 1,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "非表示",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        val hiddenTiles = ALL_QUICK_MENU_TILES.filter { it.name !in selectedTiles }
        if (hiddenTiles.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            Text(
                text = "非表示",
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 6.dp)
            )

            hiddenTiles.forEach { tile ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp)
                ) {
                    Icon(
                        imageVector = tile.iconDefault,
                        contentDescription = tile.label,
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(text = tile.label, modifier = Modifier.weight(1f), fontSize = 13.sp)
                    Switch(
                        checked = false,
                        onCheckedChange = { checked ->
                            if (checked) {
                                selectedTiles.add(tile.name)
                                emitTiles()
                            }
                        }
                    )
                }
            }
        }
    }
}
