package cc.namekuji.tumugi.ui.bookshelf

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontFamily
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.GridView
import cc.namekuji.tumugi.data.AppSettings
import cc.namekuji.tumugi.ui.settings.DropdownSettingRow
import androidx.compose.animation.core.*
import androidx.compose.ui.draw.alpha
import androidx.compose.material3.*
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cc.namekuji.tumugi.data.Book
import cc.namekuji.tumugi.data.BookFormat
import cc.namekuji.tumugi.data.Folder
import cc.namekuji.tumugi.data.ReadStatus
import cc.namekuji.tumugi.ui.theme.DynamicBookCover
import cc.namekuji.tumugi.ui.theme.TumugiAmber
import cc.namekuji.tumugi.ui.theme.TumugiAmberWeak
import cc.namekuji.tumugi.ui.theme.TumugiDanger
import coil.compose.AsyncImage
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 本棚メイン画面（PocketBook風モダンデザイン）
 *
 * 【設計意図と構成】
 * 1. 上部ヒーローカード（最後に読んだ本）:
 *    - 読書再開を最もスムーズに行えるよう、直近の閲覧書籍を大きく表示。
 *    - 右上の「履歴 ⟩」リンクから全読書履歴画面へ直接遷移可能。
 * 2. 本棚セクション:
 *    - お気に入り書籍が上部に優先ピン留めされるスマートソート。
 *    - フォルダによる階層管理、グリッド表示 / リスト表示のシームレス切り替えに対応。
 * 3. クリーンなアプリバー:
 *    - 不要なハンバーガーメニューを排し、同期ボタン・表示切替・フィルタ・フォルダ追加の操作を集約。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun BookshelfScreen(
    viewModel: BookshelfViewModel,
    onMenuClick: () -> Unit,
    onBookClick: (String) -> Unit,
    onNavigateToHistory: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.bookshelfItems.collectAsState()
    val settings by viewModel.appSettings.collectAsState(initial = AppSettings())
    val currentFolderId by viewModel.currentFolderId.collectAsState()
    val isSyncing by viewModel.isSyncing.collectAsState()

    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var folderNameInput by remember { mutableStateOf("") }
    var showFilterDialog by remember { mutableStateOf(false) }

    // 読書履歴ダイアログ用（長押しで表示）
    var historyDialogBook by remember { mutableStateOf<Book?>(null) }
    var bookToDelete by remember { mutableStateOf<Book?>(null) }

    LaunchedEffect(Unit) {
        viewModel.syncLibrary()
    }

    BackHandler(enabled = currentFolderId != null) {
        viewModel.selectFolder(null)
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0.dp),
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Text(
                            text = if (currentFolderId == null) "紡" else "フォルダ内",
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleLarge
                        )
                    },
                    navigationIcon = {
                        if (currentFolderId != null) {
                            IconButton(onClick = { viewModel.selectFolder(null) }) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "戻る",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    },
                    actions = {
                        // フォルダ同期ボタン
                        IconButton(
                            onClick = { viewModel.syncLibrary() },
                            enabled = !isSyncing
                        ) {
                            if (isSyncing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Sync,
                                    contentDescription = "フォルダ同期",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        // 表示切り替えボタン (GRID / LIST)
                        IconButton(onClick = {
                            val currentType = settings.bookshelfViewTypeAll
                            val newType = if (currentType == "GRID") "LIST" else "GRID"
                            viewModel.updateSettings(settings.copy(bookshelfViewTypeAll = newType))
                        }) {
                            val currentType = settings.bookshelfViewTypeAll
                            Icon(
                                imageVector = if (currentType == "GRID") Icons.AutoMirrored.Filled.List else Icons.Default.GridView,
                                contentDescription = "表示切り替え",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        IconButton(onClick = { showFilterDialog = true }) {
                            Icon(imageVector = Icons.Default.FilterList, contentDescription = "ソート・フィルタ", tint = MaterialTheme.colorScheme.primary)
                        }
                        IconButton(onClick = { showCreateFolderDialog = true }) {
                            Icon(imageVector = Icons.Default.Add, contentDescription = "フォルダ作成", tint = MaterialTheme.colorScheme.primary)
                        }

                        if (showFilterDialog) {
                            BookshelfFilterSortDialog(
                                settings = settings,
                                uiState = uiState,
                                viewModel = viewModel,
                                onDismiss = { showFilterDialog = false }
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        titleContentColor = MaterialTheme.colorScheme.onSurface,
                        navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                        actionIconContentColor = MaterialTheme.colorScheme.primary
                    )
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f), thickness = 1.dp)
            }
        },
        modifier = modifier
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val currentViewType = settings.bookshelfViewTypeAll
            val sortLabel = when (settings.bookshelfSortType) {
                0 -> "最近読んだ順"
                1 -> "タイトル順"
                2 -> "追加日時順"
                3 -> "ファイルサイズ順"
                4 -> "進捗率順"
                5 -> "著者名順"
                6 -> "読書日時が古い順"
                else -> "最近読んだ順"
            }

            if (uiState.folders.isEmpty() && uiState.books.isEmpty()) {
                if (uiState.isLoading) {
                    BookshelfSkeletonLoader(currentViewType = currentViewType)
                } else {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.Default.Home,
                                contentDescription = null,
                                modifier = Modifier.size(64.dp),
                                tint = MaterialTheme.colorScheme.outlineVariant
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            Text("書籍がありません", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                "設定 > ライブラリ同期 からフォルダを追加して\n書籍を同期してください",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.outlineVariant
                            )
                        }
                    }
                }
            } else {
                if (currentViewType == "GRID") {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = settings.bookshelfCardSize.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        // 1. Last Read Hero Section (PocketBook style)
                        if (currentFolderId == null && uiState.searchQuery.isBlank() && uiState.lastReadBook != null) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                LastOpenedBookHero(
                                    book = uiState.lastReadBook!!,
                                    onClick = { onBookClick(uiState.lastReadBook!!.id) },
                                    onHistoryClick = onNavigateToHistory
                                )
                            }
                        }

                        // 2. Favorites Pinned Section (Horizontal Scroll)
                        if (currentFolderId == null && uiState.searchQuery.isBlank() && uiState.favoriteBooks.isNotEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                FavoriteBooksSection(
                                    books = uiState.favoriteBooks,
                                    onBookClick = onBookClick,
                                    onBookLongClick = { historyDialogBook = it }
                                )
                            }
                        }

                        // 3. Folders Section
                        if (uiState.folders.isNotEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(MaterialTheme.shapes.small)
                                        .clickable { viewModel.toggleFoldersCollapsed() }
                                        .padding(vertical = 6.dp, horizontal = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "フォルダ (${uiState.folders.size})",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Icon(
                                        imageVector = if (uiState.isFoldersCollapsed) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                                        contentDescription = "フォルダ折りたたみ切替",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            if (!uiState.isFoldersCollapsed) {
                                gridItems(uiState.folders, key = { "folder_${it.id}" }, span = { GridItemSpan(maxLineSpan) }) { folder ->
                                    FolderStackItem(
                                        folder = folder,
                                        allBooks = uiState.allBooks,
                                        allFolders = uiState.allFolders,
                                        onClick = { viewModel.selectFolder(folder.id) }
                                    )
                                }
                            }
                            item(span = { GridItemSpan(maxLineSpan) }) { HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp)) }
                        }

                        // 4. Main Books Section
                        if (uiState.books.isNotEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(MaterialTheme.shapes.small)
                                        .clickable { viewModel.toggleBooksCollapsed() }
                                        .padding(vertical = 6.dp, horizontal = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "本棚 (${uiState.books.size}冊)",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Icon(
                                        imageVector = if (uiState.isBooksCollapsed) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                                        contentDescription = "書籍折りたたみ切替",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            if (!uiState.isBooksCollapsed) {
                                gridItems(uiState.books, key = { "book_${it.id}" }) { book ->
                                    BookCardItem(
                                        book = book,
                                        onClick = { onBookClick(book.id) },
                                        onLongClick = { historyDialogBook = book }
                                    )
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        // 1. Last Read Hero Section
                        if (currentFolderId == null && uiState.searchQuery.isBlank() && uiState.lastReadBook != null) {
                            item {
                                LastOpenedBookHero(
                                    book = uiState.lastReadBook!!,
                                    onClick = { onBookClick(uiState.lastReadBook!!.id) },
                                    onHistoryClick = onNavigateToHistory
                                )
                            }
                        }

                        // 2. Favorites Pinned Section
                        if (currentFolderId == null && uiState.searchQuery.isBlank() && uiState.favoriteBooks.isNotEmpty()) {
                            item {
                                FavoriteBooksSection(
                                    books = uiState.favoriteBooks,
                                    onBookClick = onBookClick,
                                    onBookLongClick = { historyDialogBook = it }
                                )
                            }
                        }

                        // 3. Folders Section
                        if (uiState.folders.isNotEmpty()) {
                            item {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(MaterialTheme.shapes.small)
                                        .clickable { viewModel.toggleFoldersCollapsed() }
                                        .padding(vertical = 6.dp, horizontal = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "フォルダ (${uiState.folders.size})",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Icon(
                                        imageVector = if (uiState.isFoldersCollapsed) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                                        contentDescription = "フォルダ折りたたみ切替",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            if (!uiState.isFoldersCollapsed) {
                                items(uiState.folders, key = { "folder_${it.id}" }) { folder ->
                                    FolderStackItem(
                                        folder = folder,
                                        allBooks = uiState.allBooks,
                                        allFolders = uiState.allFolders,
                                        onClick = { viewModel.selectFolder(folder.id) }
                                    )
                                }
                            }
                            item { HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp)) }
                        }

                        // 4. Main Books Section
                        if (uiState.books.isNotEmpty()) {
                            item {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(MaterialTheme.shapes.small)
                                        .clickable { viewModel.toggleBooksCollapsed() }
                                        .padding(vertical = 6.dp, horizontal = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "本棚 (${uiState.books.size}冊)",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Icon(
                                        imageVector = if (uiState.isBooksCollapsed) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                                        contentDescription = "書籍折りたたみ切替",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            if (!uiState.isBooksCollapsed) {
                                items(uiState.books, key = { "book_${it.id}" }) { book ->
                                    BookStackItem(
                                        book = book,
                                        onClick = { onBookClick(book.id) },
                                        onLongClick = { historyDialogBook = book }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // ─── 読書履歴ダイアログ（長押しで表示）───
    historyDialogBook?.let { book ->
        val progressPercent = if (book.totalChapters > 0)
            (book.currentChapterIndex.toFloat() / book.totalChapters.toFloat() * 100).toInt()
        else 0

        val lastReadText = if (book.lastReadAt > 0) {
            SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.JAPAN).format(Date(book.lastReadAt))
        } else "未読"

        val finishedText = book.finishedAt?.let {
            SimpleDateFormat("yyyy/MM/dd", Locale.JAPAN).format(Date(it))
        }

        var tagsInput by remember(book.id) { mutableStateOf(book.tags) }
        var encodingInput by remember(book.id) { mutableStateOf(book.encoding ?: "") }
        val onDismiss = {
            viewModel.updateBook(book.copy(
                tags = tagsInput,
                encoding = encodingInput.ifBlank { null }
            ))
            historyDialogBook = null
        }

        AlertDialog(
            onDismissRequest = onDismiss,
            shape = MaterialTheme.shapes.large,
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            tonalElevation = 0.dp,
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "書籍の詳細",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(24.dp)) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "閉じる",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    // Cover & Core Info Row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top
                    ) {
                        // Cover preview
                        Box(
                            modifier = Modifier
                                .width(60.dp)
                                .height(86.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)), RoundedCornerShape(8.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            DynamicBookCover(
                                title = book.title,
                                coverImagePath = book.coverImagePath,
                                modifier = Modifier.fillMaxSize(),
                                cornerRadius = 8.dp,
                                fontSize = 18.sp
                            )
                        }

                        Spacer(modifier = Modifier.width(12.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = book.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                lineHeight = 18.sp,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = if (book.author.isNotBlank()) "著者: ${book.author}" else "著者: 不明",
                                fontSize = 11.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            // Format chip
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "小説 (EPUB)",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(4.dp))
                                        .border(BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)), RoundedCornerShape(4.dp))
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }

                    // Bento Grid Metadata Table
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                            .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)), RoundedCornerShape(8.dp))
                            .padding(10.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("進捗率", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("${progressPercent}%", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                        Spacer(modifier = Modifier.width(6.dp))
                                        LinearProgressIndicator(
                                            progress = { if (book.totalChapters > 0) book.currentChapterIndex.toFloat() / book.totalChapters.toFloat() else 0f },
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(4.dp)
                                                .clip(RoundedCornerShape(2.dp)),
                                            color = MaterialTheme.colorScheme.primary,
                                            trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("最終閲覧", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(lastReadText, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                                }
                            }
                            Row(modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("総章数", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text("${book.currentChapterIndex + 1} / ${book.totalChapters} 話", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("読書状態", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = when (book.readStatus) {
                                            ReadStatus.UNREAD -> "未読"
                                            ReadStatus.READING -> "読書中"
                                            ReadStatus.COMPLETED -> "読了"
                                        },
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = if (book.readStatus == ReadStatus.READING) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("お気に入り", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(modifier = Modifier.height(2.dp))
                                    var isFav by remember(book.id) { mutableStateOf(book.isFavorite) }
                                    Icon(
                                        imageVector = if (isFav) Icons.Default.Star else Icons.Default.StarBorder,
                                        contentDescription = null,
                                        tint = if (isFav) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier
                                            .size(18.dp)
                                            .clickable {
                                                viewModel.toggleFavorite(book)
                                                isFav = !isFav
                                            }
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(2.dp))

                    // Encoding settings
                    EncodingDropdown(
                        currentValue = encodingInput,
                        onValueChange = { encodingInput = it }
                    )

                    // Tag editor
                    OutlinedTextField(
                        value = tagsInput,
                        onValueChange = { tagsInput = it },
                        label = { Text("カスタムタグ (カンマ区切り)", fontSize = 11.sp) },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outline
                        )
                    )
                }
            },
            confirmButton = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Play / Continue button (Filled, White background, black text)
                    Button(
                        onClick = {
                            onDismiss()
                            onBookClick(book.id)
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth().height(36.dp)
                    ) {
                        Icon(imageVector = Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("読書を再開", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Clear history button
                        if (book.lastReadAt > 0 || book.readStatus != ReadStatus.UNREAD) {
                            OutlinedButton(
                                onClick = {
                                    viewModel.clearReadingHistory(book)
                                    onDismiss()
                                },
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.weight(1f).height(36.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)
                            ) {
                                Icon(imageVector = Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("履歴消去", fontSize = 11.sp)
                            }
                        }

                        // Delete button
                        OutlinedButton(
                            onClick = {
                                bookToDelete = book
                                onDismiss()
                            },
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.weight(1f).height(36.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                        ) {
                            Icon(imageVector = Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("本棚から削除", fontSize = 11.sp)
                        }
                    }
                }
            },
            dismissButton = null
        )
    }

    // ─── 削除確認ダイアログ ───
    if (bookToDelete != null) {
        val targetBook = bookToDelete!!
        AlertDialog(
            onDismissRequest = { bookToDelete = null },
            title = { Text("本棚から削除", fontWeight = FontWeight.Bold) },
            text = {
                Text("「${targetBook.title}」を本棚から削除しますか？\n\n※端末内のファイルおよび読書履歴・しおりも削除されます。")
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteBook(targetBook)
                        bookToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    )
                ) {
                    Text("削除")
                }
            },
            dismissButton = {
                TextButton(onClick = { bookToDelete = null }) {
                    Text("キャンセル")
                }
            }
        )
    }

    // フォルダ作成ダイアログ
    if (showCreateFolderDialog) {
        AlertDialog(
            onDismissRequest = { showCreateFolderDialog = false; folderNameInput = "" },
            title = { Text("新規フォルダ作成") },
            text = {
                TextField(
                    value = folderNameInput,
                    onValueChange = { folderNameInput = it },
                    label = { Text("フォルダ名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    if (folderNameInput.isNotBlank()) {
                        viewModel.createFolder(folderNameInput)
                        showCreateFolderDialog = false
                        folderNameInput = ""
                    }
                }) { Text("作成") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateFolderDialog = false; folderNameInput = "" }) { Text("キャンセル") }
            }
        )
    }
}

// ─────────────────────────────────────
// PocketBook風 最後に読んだ本 ヒーローカード
// ─────────────────────────────────────
@Composable
fun LastOpenedBookHero(
    book: Book,
    onClick: () -> Unit,
    onHistoryClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val progressFraction = if (book.totalChapters > 0)
        book.currentChapterIndex.toFloat() / book.totalChapters.toFloat() else 0f
    val progressPercent = (progressFraction * 100).toInt()

    Column(modifier = modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp, horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "最後に読んだ本",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "履歴 ⟩",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable(onClick = onHistoryClick)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onClick),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant
            ),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
            shape = RoundedCornerShape(12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                DynamicBookCover(
                    title = book.title,
                    coverImagePath = book.coverImagePath,
                    modifier = Modifier
                        .size(width = 68.dp, height = 96.dp)
                        .clip(RoundedCornerShape(6.dp)),
                    fontSize = 20.sp
                )

                Spacer(modifier = Modifier.width(14.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = book.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        lineHeight = 18.sp,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (book.author.isNotBlank()) book.author else "作者不明",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                        ) {
                            Text(
                                text = "小説",
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }

                        LinearProgressIndicator(
                            progress = { progressFraction },
                            modifier = Modifier
                                .weight(1f)
                                .height(5.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surface
                        )

                        Text(
                            text = "$progressPercent%",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    }
}

// ─────────────────────────────────────
// お気に入りセクション（横スクロール）
// ─────────────────────────────────────
@Composable
fun FavoriteBooksSection(
    books: List<Book>,
    onBookClick: (String) -> Unit,
    onBookLongClick: (Book) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp, horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "お気に入り (${books.size}冊)",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        androidx.compose.foundation.lazy.LazyRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(books, key = { "fav_${it.id}" }) { book ->
                FavoriteBookCard(
                    book = book,
                    onClick = { onBookClick(book.id) },
                    onLongClick = { onBookLongClick(book) }
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FavoriteBookCard(
    book: Book,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val progressFraction = if (book.totalChapters > 0)
        book.currentChapterIndex.toFloat() / book.totalChapters.toFloat() else 0f
    val progressPercent = (progressFraction * 100).toInt()

    Card(
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = modifier
            .width(96.dp)
            .clip(RoundedCornerShape(10.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            ),
        shape = RoundedCornerShape(10.dp)
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(132.dp)
            ) {
                DynamicBookCover(
                    title = book.title,
                    coverImagePath = book.coverImagePath,
                    modifier = Modifier.fillMaxSize(),
                    cornerRadius = 0.dp,
                    fontSize = 22.sp
                )
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp),
                    shape = RoundedCornerShape(4.dp),
                    color = Color.Black.copy(alpha = 0.6f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Star,
                        contentDescription = "お気に入り",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .size(16.dp)
                            .padding(2.dp)
                    )
                }
            }

            Column(modifier = Modifier.padding(6.dp)) {
                Text(
                    text = book.title,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 14.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(2.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (book.author.isNotBlank()) book.author else "作者不明",
                        fontSize = 9.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Text(
                        text = "$progressPercent%",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

// ─────────────────────────────────────
// 読書履歴ダイアログ用 情報行
// ─────────────────────────────────────
@Composable
private fun HistoryInfoRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "$label：",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(72.dp)
        )
        Text(text = value, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

// ─────────────────────────────────────
// フォルダアイテム
// ─────────────────────────────────────
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FolderStackItem(
    folder: Folder,
    allBooks: List<Book> = emptyList(),
    allFolders: List<Folder> = emptyList(),
    onClick: () -> Unit
) {
    val covers = remember(folder.id, allBooks, allFolders) {
        getFolderCovers(folder.id, allBooks, allFolders)
    }

    Card(
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .combinedClickable(onClick = onClick),
        shape = MaterialTheme.shapes.small
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            FolderCoverPreview(covers = covers)
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = folder.name,
                fontWeight = FontWeight.Medium,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Icon(
                imageVector = Icons.Default.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

// ─────────────────────────────────────
// 書籍アイテム（リスト型）
// ─────────────────────────────────────
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BookStackItem(
    book: Book,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val progressFraction = if (book.totalChapters > 0)
        book.currentChapterIndex.toFloat() / book.totalChapters.toFloat() else 0f
    val progressPercent = (progressFraction * 100).toInt()

    Card(
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Generated / Loaded Cover
            DynamicBookCover(
                title = book.title,
                coverImagePath = book.coverImagePath,
                modifier = Modifier.size(32.dp, 44.dp),
                cornerRadius = 6.dp,
                fontSize = 13.sp
            )

            Spacer(modifier = Modifier.width(10.dp))

            // Details
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 1.dp)
            ) {
                Text(
                    text = book.title,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = if (book.author.isNotBlank()) book.author else "作者不明",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Text(
                        text = "小説",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .background(
                                MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                                RoundedCornerShape(4.dp)
                            )
                            .border(
                                BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)),
                                RoundedCornerShape(4.dp)
                            )
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
                Spacer(modifier = Modifier.height(5.dp))

                // Progress Info Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LinearProgressIndicator(
                        progress = { progressFraction },
                        modifier = Modifier
                            .weight(1f)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp)),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surface
                    )
                    Text(
                        text = "${progressPercent}%",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (book.totalChapters > 0) {
                        Text(
                            text = "${book.currentChapterIndex + 1}/${book.totalChapters}",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

// ─────────────────────────────────────
// 書籍アイテム（グリッド型・画像メイン）
// ─────────────────────────────────────
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BookCardItem(
    book: Book,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val progressFraction = if (book.totalChapters > 0)
        book.currentChapterIndex.toFloat() / book.totalChapters.toFloat() else 0f
    val progressPercent = (progressFraction * 100).toInt()

    Card(
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.72f)
            ) {
                DynamicBookCover(
                    title = book.title,
                    coverImagePath = book.coverImagePath,
                    modifier = Modifier.fillMaxSize(),
                    cornerRadius = 0.dp,
                    fontSize = 28.sp
                )

                if (book.isFavorite) {
                    Icon(
                        imageVector = Icons.Default.Star,
                        contentDescription = "お気に入り",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .size(18.dp)
                            .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                            .padding(2.dp)
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(8.dp)
            ) {
                Text(
                    text = book.title,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 12.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (book.author.isNotBlank()) book.author else "作者不明",
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Text(
                        text = "${progressPercent}%",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                LinearProgressIndicator(
                    progress = { progressFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp)),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surface
                )
            }
        }
    }
}

/**
 * フォルダ内の書籍（および子フォルダ内の書籍）からプレビュー用の表紙画像パスを最大4件収集する。
 * 【設計意図】
 * 循環参照（フォルダAの子がフォルダBで、フォルダBの子がフォルダAなど）が存在した場合の
 * StackOverflowErrorによるアプリ起動時クラッシュを完全に防止するため、visitedFolderIds による訪問追跡を行います。
 */
private fun getFolderCovers(
    folderId: String,
    allBooks: List<Book>,
    allFolders: List<Folder>,
    visitedFolderIds: MutableSet<String> = mutableSetOf()
): List<String> {
    if (!visitedFolderIds.add(folderId)) return emptyList()
    val covers = mutableListOf<String>()
    allBooks.filter { it.folderId == folderId && !it.coverImagePath.isNullOrBlank() }
        .mapNotNull { it.coverImagePath }
        .forEach { path ->
            val exists = try { File(path).exists() } catch (_: Exception) { false }
            if (exists && covers.size < 4 && !covers.contains(path)) covers.add(path)
        }
    
    if (covers.size < 4) {
        val subfolders = allFolders.filter { it.parentFolderId == folderId }
        for (sub in subfolders) {
            val subCovers = getFolderCovers(sub.id, allBooks, allFolders, visitedFolderIds)
            for (c in subCovers) {
                if (covers.size < 4 && !covers.contains(c)) covers.add(c)
            }
        }
    }
    return covers
}

@Composable
fun FolderCoverPreview(covers: List<String>, modifier: Modifier = Modifier.size(44.dp)) {
    if (covers.isEmpty()) {
        Box(
            modifier = modifier
                .clip(RectangleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Home,
                contentDescription = "フォルダ",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(26.dp)
            )
        }
    } else {
        Box(
            modifier = modifier
                .clip(RectangleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            val count = covers.size.coerceAtMost(4)
            if (count == 1) {
                AsyncImage(
                    model = File(covers[0]),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else if (count == 2) {
                Row(modifier = Modifier.fillMaxSize()) {
                    AsyncImage(
                        model = File(covers[0]),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.weight(1f).fillMaxHeight()
                    )
                    Spacer(modifier = Modifier.width(1.dp))
                    AsyncImage(
                        model = File(covers[1]),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.weight(1f).fillMaxHeight()
                    )
                }
            } else {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        AsyncImage(
                            model = File(covers[0]),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        )
                        Spacer(modifier = Modifier.width(1.dp))
                        AsyncImage(
                            model = File(covers[1]),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        )
                    }
                    Spacer(modifier = Modifier.height(1.dp))
                    Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        if (count >= 3) {
                            AsyncImage(
                                model = File(covers[2]),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.weight(1f).fillMaxHeight()
                            )
                        } else {
                            Box(modifier = Modifier.weight(1f).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceVariant))
                        }
                        Spacer(modifier = Modifier.width(1.dp))
                        if (count >= 4) {
                            AsyncImage(
                                model = File(covers[3]),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.weight(1f).fillMaxHeight()
                            )
                        } else {
                            Box(modifier = Modifier.weight(1f).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceVariant))
                        }
                    }
                }
            }
        }
    }
}

// ─────────────────────────────────────
// 文字エンコード選択ドロップダウン
// ─────────────────────────────────────
@Composable
fun EncodingDropdown(
    currentValue: String,
    onValueChange: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val options = listOf(
        "" to "自動検出 (デフォルト)",
        "UTF-8" to "UTF-8",
        "Shift_JIS" to "Shift_JIS",
        "EUC-JP" to "EUC-JP",
        "UTF-16" to "UTF-16"
    )
    Box(modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = options.firstOrNull { it.first == currentValue }?.second ?: currentValue,
            onValueChange = {},
            readOnly = true,
            label = { Text("文字エンコード設定", fontSize = 11.sp) },
            trailingIcon = {
                IconButton(onClick = { expanded = true }) {
                    Icon(imageVector = Icons.Default.KeyboardArrowDown, contentDescription = null)
                }
            },
            modifier = Modifier.fillMaxWidth().clickable { expanded = true }
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (valStr, label) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {
                        onValueChange(valStr)
                        expanded = false
                    }
                )
            }
        }
    }
}

// ─────────────────────────────────────
// 本棚ソート＆フィルタ用ダイアログ
// ─────────────────────────────────────
@Composable
fun BookshelfFilterSortDialog(
    settings: AppSettings,
    uiState: BookshelfUiState,
    viewModel: BookshelfViewModel,
    onDismiss: () -> Unit
) {
    val allTags = remember(uiState.allBooks) {
        uiState.allBooks
            .flatMap { it.tags.split(",") }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("本棚のソート・フィルタ") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // ソート設定
                Text("表示順序", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                DropdownSettingRow(
                    title = "並べ替え",
                    currentLabel = when (settings.bookshelfSortType) {
                        1 -> "タイトル順"
                        2 -> "新着順 (取り込み順)"
                        else -> "読書履歴順 (最後に読んだ順)"
                    },
                    options = listOf(
                        "読書履歴順 (最後に読んだ順)" to { viewModel.updateSettings(settings.copy(bookshelfSortType = 0)) },
                        "タイトル順" to { viewModel.updateSettings(settings.copy(bookshelfSortType = 1)) },
                        "新着順 (取り込み順)" to { viewModel.updateSettings(settings.copy(bookshelfSortType = 2)) }
                    )
                )

                HorizontalDivider()

                // 進捗・状態フィルタ
                Text("読書状態フィルタ", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                DropdownSettingRow(
                    title = "ステータス",
                    currentLabel = when (settings.bookshelfStatusFilter) {
                        "UNREAD" -> "未読"
                        "READING" -> "読書中"
                        "COMPLETED" -> "読了"
                        else -> "すべて"
                    },
                    options = listOf(
                        "すべて" to { viewModel.updateSettings(settings.copy(bookshelfStatusFilter = "ALL")) },
                        "未読" to { viewModel.updateSettings(settings.copy(bookshelfStatusFilter = "UNREAD")) },
                        "読書中" to { viewModel.updateSettings(settings.copy(bookshelfStatusFilter = "READING")) },
                        "読了" to { viewModel.updateSettings(settings.copy(bookshelfStatusFilter = "COMPLETED")) }
                    )
                )

                HorizontalDivider()

                // タグフィルタ
                Text("タグフィルタ", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                DropdownSettingRow(
                    title = "カスタムタグ",
                    currentLabel = if (settings.bookshelfTagFilter == "ALL") "すべて" else settings.bookshelfTagFilter,
                    options = buildList {
                        add("すべて" to { viewModel.updateSettings(settings.copy(bookshelfTagFilter = "ALL")) })
                        allTags.forEach { tag ->
                            add(tag to { viewModel.updateSettings(settings.copy(bookshelfTagFilter = tag)) })
                        }
                    }
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("閉じる")
            }
        },
        shape = RectangleShape
    )
}

// ─────────────────────────────────────
// 本棚スケルトンローダー UI
// ─────────────────────────────────────
@Composable
fun BookshelfSkeletonLoader(currentViewType: String, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "shimmer")
    val alpha by transition.animateFloat(
        initialValue = 0.3f,
        targetValue = 0.7f,
        animationSpec = infiniteRepeatable(
            animation = keyframes {
                durationMillis = 1000
                0.3f at 0
                0.7f at 500
                0.3f at 1000
            },
            repeatMode = RepeatMode.Reverse
        ),
        label = "alpha"
    )

    if (currentViewType == "GRID") {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 105.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = modifier.fillMaxSize().alpha(alpha)
        ) {
            items(12) {
                Box(
                    modifier = Modifier
                        .aspectRatio(0.71f)
                        .background(MaterialTheme.colorScheme.surfaceVariant, RectangleShape)
                )
            }
        }
    } else {
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = modifier.fillMaxSize().alpha(alpha)
        ) {
            items(8) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(72.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant, RectangleShape)
                        .padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.size(48.dp).background(MaterialTheme.colorScheme.outlineVariant))
                    Spacer(modifier = Modifier.width(16.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(modifier = Modifier.width(120.dp).height(12.dp).background(MaterialTheme.colorScheme.outlineVariant))
                        Box(modifier = Modifier.width(80.dp).height(8.dp).background(MaterialTheme.colorScheme.outlineVariant))
                    }
                }
            }
        }
    }
}
