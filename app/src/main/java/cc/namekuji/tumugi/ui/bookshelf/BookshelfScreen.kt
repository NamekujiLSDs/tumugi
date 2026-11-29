package cc.namekuji.tumugi.ui.bookshelf

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cc.namekuji.tumugi.data.AppSettings
import cc.namekuji.tumugi.data.Book
import cc.namekuji.tumugi.data.BookFormat
import cc.namekuji.tumugi.data.Folder
import cc.namekuji.tumugi.data.ReadStatus
import cc.namekuji.tumugi.ui.settings.DropdownSettingRow
import cc.namekuji.tumugi.ui.theme.DynamicBookCover
import coil.compose.AsyncImage
import coil.request.ImageRequest
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val BOOK_DATE_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm", Locale.JAPAN)

private val ENCODING_OPTIONS = listOf(
    "" to "自動検出",
    "UTF-8" to "UTF-8",
    "Shift_JIS" to "Shift_JIS",
    "EUC-JP" to "EUC-JP",
    "UTF-16" to "UTF-16"
)

/**
 * 本棚メイン画面（PocketBook風モダンデザイン）
 *
 * 【設計意図と構成】
 * - 上部ヒーローカード（最後に読んだ本）から直近の読書へ復帰し、「履歴」リンクで読書履歴画面へ遷移します。
 * - お気に入り書籍を上部にピン留めし、フォルダ階層・グリッド/リスト表示の切り替えに対応します。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookshelfScreen(
    viewModel: BookshelfViewModel,
    onBookClick: (String) -> Unit,
    onNavigateToHistory: () -> Unit = {},
    onNavigateToSync: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.bookshelfItems.collectAsState()
    val settings by viewModel.appSettings.collectAsState()
    val currentFolderId by viewModel.currentFolderId.collectAsState()
    val isSyncing by viewModel.isSyncing.collectAsState()

    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var folderNameInput by remember { mutableStateOf("") }
    var showFilterDialog by remember { mutableStateOf(false) }

    var historyDialogBookId by remember { mutableStateOf<String?>(null) }
    var bookToDelete by remember { mutableStateOf<Book?>(null) }

    val currentFolder = remember(currentFolderId, uiState.allFolders) {
        currentFolderId?.let { id -> uiState.allFolders.find { it.id == id } }
    }
    val hasMixedFormats = remember(uiState.allBooks) {
        val hasEpub = uiState.allBooks.any { it.formatType == BookFormat.EPUB }
        val hasCbz = uiState.allBooks.any { it.formatType == BookFormat.CBZ }
        hasEpub && hasCbz
    }

    BackHandler(enabled = currentFolderId != null) {
        viewModel.navigateUp()
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0.dp),
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Text(
                            text = if (currentFolderId == null) "紡" else (currentFolder?.name ?: "フォルダ"),
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    navigationIcon = {
                        if (currentFolderId != null) {
                            IconButton(onClick = { viewModel.navigateUp() }) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "戻る",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    },
                    actions = {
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
                        IconButton(onClick = {
                            viewModel.updateSettings { cur ->
                                val newType = if (cur.bookshelfViewTypeAll == "GRID") "LIST" else "GRID"
                                cur.copy(bookshelfViewTypeAll = newType)
                            }
                        }) {
                            val isGrid = settings.bookshelfViewTypeAll == "GRID"
                            Icon(
                                imageVector = if (isGrid) Icons.AutoMirrored.Filled.List else Icons.Default.GridView,
                                contentDescription = if (isGrid) "リスト表示に切替" else "グリッド表示に切替",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        IconButton(onClick = { showFilterDialog = true }) {
                            Icon(
                                imageVector = Icons.Default.FilterList,
                                contentDescription = "ソート・フィルタ",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        IconButton(onClick = { showCreateFolderDialog = true }) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = "フォルダ作成",
                                tint = MaterialTheme.colorScheme.primary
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
            val isGrid = settings.bookshelfViewTypeAll == "GRID"
            val currentViewType = settings.bookshelfViewTypeAll

            if (uiState.folders.isEmpty() && uiState.books.isEmpty()) {
                if (uiState.isLoading) {
                    BookshelfSkeletonLoader(currentViewType = currentViewType)
                } else {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            when {
                                uiState.allBooks.isEmpty() && uiState.allFolders.isEmpty() -> {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.LibraryBooks,
                                        contentDescription = null,
                                        modifier = Modifier.size(56.dp),
                                        tint = MaterialTheme.colorScheme.outlineVariant
                                    )
                                    Button(onClick = onNavigateToSync) {
                                        Icon(Icons.Default.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("同期フォルダを追加")
                                    }
                                }
                                currentFolderId != null -> {
                                    Icon(
                                        imageVector = Icons.Default.FolderOpen,
                                        contentDescription = null,
                                        modifier = Modifier.size(56.dp),
                                        tint = MaterialTheme.colorScheme.outlineVariant
                                    )
                                    OutlinedButton(onClick = { showCreateFolderDialog = true }) {
                                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("フォルダを作成")
                                    }
                                }
                                else -> {
                                    Icon(
                                        imageVector = Icons.Default.FilterListOff,
                                        contentDescription = null,
                                        modifier = Modifier.size(56.dp),
                                        tint = MaterialTheme.colorScheme.outlineVariant
                                    )
                                    OutlinedButton(onClick = { viewModel.resetFilters() }) {
                                        Text("フィルタを解除")
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                val gridColumns = if (!isGrid) {
                    GridCells.Fixed(1)
                } else if (settings.bookshelfGridColumns in 2..6) {
                    GridCells.Fixed(settings.bookshelfGridColumns)
                } else {
                    GridCells.Adaptive(minSize = settings.bookshelfCardSize.coerceIn(72, 240).dp)
                }

                val lastBook = uiState.lastReadBook

                LazyVerticalGrid(
                    columns = gridColumns,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(if (isGrid) 14.dp else 12.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    if (currentFolderId == null && lastBook != null) {
                        item(key = "hero_last_read", contentType = "hero", span = { GridItemSpan(maxLineSpan) }) {
                            LastOpenedBookHero(
                                book = lastBook,
                                showFormatBadge = hasMixedFormats,
                                onClick = { onBookClick(lastBook.id) },
                                onHistoryClick = onNavigateToHistory
                            )
                        }
                    }

                    if (currentFolderId == null && uiState.favoriteBooks.isNotEmpty()) {
                        item(key = "favorites_section", contentType = "favorites", span = { GridItemSpan(maxLineSpan) }) {
                            FavoriteBooksSection(
                                books = uiState.favoriteBooks,
                                onBookClick = onBookClick,
                                onBookLongClick = { historyDialogBookId = it.id }
                            )
                        }
                    }

                    if (uiState.folders.isNotEmpty()) {
                        item(key = "folders_header", contentType = "section_header", span = { GridItemSpan(maxLineSpan) }) {
                            CollapsibleSectionHeader(
                                title = "フォルダ (${uiState.folders.size})",
                                collapsed = uiState.isFoldersCollapsed,
                                contentDescription = if (uiState.isFoldersCollapsed) "フォルダを展開" else "フォルダを折りたたむ",
                                onClick = { viewModel.toggleFoldersCollapsed() }
                            )
                        }
                        if (!uiState.isFoldersCollapsed) {
                            gridItems(
                                items = uiState.folders,
                                key = { "folder_${it.id}" },
                                contentType = { "folder" },
                                span = { GridItemSpan(maxLineSpan) }
                            ) { folder ->
                                FolderStackItem(
                                    folder = folder,
                                    covers = uiState.folderCovers[folder.id].orEmpty(),
                                    onClick = { viewModel.selectFolder(folder.id) }
                                )
                            }
                        }
                        item(key = "folders_divider", contentType = "divider", span = { GridItemSpan(maxLineSpan) }) {
                            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        }
                    }

                    if (uiState.books.isNotEmpty()) {
                        item(key = "books_header", contentType = "section_header", span = { GridItemSpan(maxLineSpan) }) {
                            CollapsibleSectionHeader(
                                title = "本棚 (${uiState.books.size}冊)",
                                collapsed = uiState.isBooksCollapsed,
                                contentDescription = if (uiState.isBooksCollapsed) "本棚を展開" else "本棚を折りたたむ",
                                onClick = { viewModel.toggleBooksCollapsed() }
                            )
                        }
                        if (!uiState.isBooksCollapsed) {
                            gridItems(
                                items = uiState.books,
                                key = { "book_${it.id}" },
                                contentType = { if (isGrid) "book_grid" else "book_list" }
                            ) { book ->
                                if (isGrid) {
                                    BookCardItem(
                                        book = book,
                                        onClick = { onBookClick(book.id) },
                                        onLongClick = { historyDialogBookId = book.id }
                                    )
                                } else {
                                    BookStackItem(
                                        book = book,
                                        showFormatBadge = hasMixedFormats,
                                        onClick = { onBookClick(book.id) },
                                        onLongClick = { historyDialogBookId = book.id }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showFilterDialog) {
        BookshelfFilterSortDialog(
            settings = settings,
            uiState = uiState,
            viewModel = viewModel,
            onDismiss = { showFilterDialog = false }
        )
    }

    // ─── 書籍詳細・操作ダイアログ（長押しで表示）───
    val activeDialogBook = historyDialogBookId?.let { id -> uiState.allBooks.find { it.id == id } }
    if (activeDialogBook != null) {
        val progressPercent = activeDialogBook.progressPercent
        val lastReadText = remember(activeDialogBook.lastReadAt) {
            if (activeDialogBook.lastReadAt > 0) {
                Instant.ofEpochMilli(activeDialogBook.lastReadAt)
                    .atZone(ZoneId.systemDefault())
                    .format(BOOK_DATE_TIME_FORMATTER)
            } else {
                "未読"
            }
        }

        var tagsInput by remember(activeDialogBook.id) { mutableStateOf(activeDialogBook.tags) }
        var encodingInput by remember(activeDialogBook.id) { mutableStateOf(activeDialogBook.encoding ?: "") }

        val saveAndClose = {
            val nextEncoding = encodingInput.ifBlank { null }
            if (tagsInput != activeDialogBook.tags || nextEncoding != activeDialogBook.encoding) {
                viewModel.updateBook(
                    activeDialogBook.copy(
                        tags = tagsInput,
                        encoding = nextEncoding
                    )
                )
            }
            historyDialogBookId = null
        }

        AlertDialog(
            onDismissRequest = saveAndClose,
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
                        text = activeDialogBook.title,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = saveAndClose, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "閉じる",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top
                    ) {
                        DynamicBookCover(
                            title = activeDialogBook.title,
                            coverImagePath = activeDialogBook.coverImagePath,
                            modifier = Modifier.size(width = 60.dp, height = 86.dp),
                            cornerRadius = 8.dp,
                            fontSize = 18.sp
                        )

                        Spacer(modifier = Modifier.width(12.dp))

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (activeDialogBook.author.isNotBlank() &&
                                !activeDialogBook.author.equals("Unknown", ignoreCase = true) &&
                                !activeDialogBook.author.equals("Unknown Author", ignoreCase = true)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Person,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = activeDialogBook.author,
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = if (activeDialogBook.formatType == BookFormat.CBZ) "コミック" else "小説",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(4.dp))
                                        .border(
                                            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)),
                                            RoundedCornerShape(4.dp)
                                        )
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                            .border(
                                BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
                                RoundedCornerShape(8.dp)
                            )
                            .padding(10.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("進捗率", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            "${progressPercent}%",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        LinearProgressIndicator(
                                            progress = { activeDialogBook.progressFraction },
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
                                    Text(
                                        lastReadText,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                            Row(modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("章", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(modifier = Modifier.height(2.dp))
                                    val chapterLabel = if (activeDialogBook.totalChapters > 0) {
                                        "${(activeDialogBook.currentChapterIndex + 1).coerceAtMost(activeDialogBook.totalChapters)} / ${activeDialogBook.totalChapters}"
                                    } else {
                                        "-"
                                    }
                                    Text(
                                        chapterLabel,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("読書状態", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = when (activeDialogBook.readStatus) {
                                            ReadStatus.UNREAD -> "未読"
                                            ReadStatus.READING -> "読書中"
                                            ReadStatus.COMPLETED -> "読了"
                                        },
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = if (activeDialogBook.readStatus == ReadStatus.READING) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        }
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("お気に入り", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(modifier = Modifier.height(2.dp))
                                    IconButton(
                                        onClick = { viewModel.toggleFavorite(activeDialogBook) },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (activeDialogBook.isFavorite) Icons.Default.Star else Icons.Default.StarBorder,
                                            contentDescription = if (activeDialogBook.isFavorite) "お気に入り解除" else "お気に入り登録",
                                            tint = if (activeDialogBook.isFavorite) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    EncodingDropdown(
                        currentValue = encodingInput,
                        onValueChange = { encodingInput = it }
                    )

                    OutlinedTextField(
                        value = tagsInput,
                        onValueChange = { tagsInput = it },
                        label = { Text("タグ", fontSize = 11.sp) },
                        placeholder = { Text("SF, 長編", fontSize = 12.sp) },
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
                    Button(
                        onClick = {
                            saveAndClose()
                            onBookClick(activeDialogBook.id)
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth().height(38.dp)
                    ) {
                        Icon(imageVector = Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (activeDialogBook.readStatus == ReadStatus.UNREAD) "読み始める" else "読書を再開",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (activeDialogBook.lastReadAt > 0 || activeDialogBook.readStatus != ReadStatus.UNREAD) {
                            OutlinedButton(
                                onClick = {
                                    viewModel.clearReadingHistory(activeDialogBook)
                                    historyDialogBookId = null
                                },
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.weight(1f).height(38.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)
                            ) {
                                Icon(imageVector = Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("履歴を消去", fontSize = 11.sp)
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                bookToDelete = activeDialogBook
                                historyDialogBookId = null
                            },
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.weight(1f).height(38.dp),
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
    bookToDelete?.let { targetBook ->
        AlertDialog(
            onDismissRequest = { bookToDelete = null },
            title = {
                Text(
                    text = "「${targetBook.title}」を削除",
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            },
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
                        Text("本棚の登録と読書データが削除されます", fontSize = 13.sp)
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
                        Text("端末の元ファイルは残ります", fontSize = 13.sp)
                    }
                }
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
                    Text("本を削除")
                }
            },
            dismissButton = {
                TextButton(onClick = { bookToDelete = null }) {
                    Text("キャンセル")
                }
            }
        )
    }

    // ─── フォルダ作成ダイアログ ───
    if (showCreateFolderDialog) {
        AlertDialog(
            onDismissRequest = { showCreateFolderDialog = false; folderNameInput = "" },
            title = { Text("フォルダを作成") },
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
                Button(
                    enabled = folderNameInput.isNotBlank(),
                    onClick = {
                        val trimmed = folderNameInput.trim()
                        if (trimmed.isNotEmpty()) {
                            viewModel.createFolder(trimmed)
                            showCreateFolderDialog = false
                            folderNameInput = ""
                        }
                    }
                ) {
                    Text("フォルダを作成")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateFolderDialog = false; folderNameInput = "" }) {
                    Text("キャンセル")
                }
            }
        )
    }
}

@Composable
private fun CollapsibleSectionHeader(
    title: String,
    collapsed: Boolean,
    contentDescription: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Icon(
            imageVector = if (collapsed) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
            contentDescription = contentDescription,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

// ─────────────────────────────────────
// PocketBook風 最後に読んだ本 ヒーローカード
// ─────────────────────────────────────
@Composable
fun LastOpenedBookHero(
    book: Book,
    showFormatBadge: Boolean,
    onClick: () -> Unit,
    onHistoryClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val progressFraction = book.progressFraction
    val progressPercent = book.progressPercent

    Column(modifier = modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp, horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "最後に読んだ本",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable(onClick = onHistoryClick)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "履歴",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
            }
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
                    modifier = Modifier.size(width = 68.dp, height = 96.dp),
                    cornerRadius = 6.dp,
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
                    if (book.author.isNotBlank() &&
                        !book.author.equals("Unknown", ignoreCase = true) &&
                        !book.author.equals("Unknown Author", ignoreCase = true)
                    ) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = book.author,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (showFormatBadge) {
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                            ) {
                                Text(
                                    text = if (book.formatType == BookFormat.CBZ) "コミック" else "小説",
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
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

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(
                items = books,
                key = { "fav_${it.id}" },
                contentType = { "favorite_book" }
            ) { book ->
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
    val progressPercent = book.progressPercent
    val hasAuthor = book.author.isNotBlank() &&
        !book.author.equals("Unknown", ignoreCase = true) &&
        !book.author.equals("Unknown Author", ignoreCase = true)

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
                    horizontalArrangement = if (hasAuthor) Arrangement.SpaceBetween else Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (hasAuthor) {
                        Text(
                            text = book.author,
                            fontSize = 9.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                    }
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
// フォルダアイテム
// ─────────────────────────────────────
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FolderStackItem(
    folder: Folder,
    covers: List<String>,
    onClick: () -> Unit
) {
    Card(
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .combinedClickable(onClick = onClick),
        shape = MaterialTheme.shapes.medium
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
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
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
    showFormatBadge: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val progressFraction = book.progressFraction
    val progressPercent = book.progressPercent
    val hasAuthor = book.author.isNotBlank() &&
        !book.author.equals("Unknown", ignoreCase = true) &&
        !book.author.equals("Unknown Author", ignoreCase = true)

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
            DynamicBookCover(
                title = book.title,
                coverImagePath = book.coverImagePath,
                modifier = Modifier.size(32.dp, 44.dp),
                cornerRadius = 6.dp,
                fontSize = 13.sp
            )

            Spacer(modifier = Modifier.width(10.dp))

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
                if (hasAuthor || showFormatBadge) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (hasAuthor) {
                            Text(
                                text = book.author,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                        }
                        if (showFormatBadge) {
                            Text(
                                text = if (book.formatType == BookFormat.CBZ) "コミック" else "小説",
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
                    }
                }
                Spacer(modifier = Modifier.height(5.dp))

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
                            text = "${(book.currentChapterIndex + 1).coerceAtMost(book.totalChapters)}/${book.totalChapters}",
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
    val progressFraction = book.progressFraction
    val progressPercent = book.progressPercent
    val hasAuthor = book.author.isNotBlank() &&
        !book.author.equals("Unknown", ignoreCase = true) &&
        !book.author.equals("Unknown Author", ignoreCase = true)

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
                    horizontalArrangement = if (hasAuthor) Arrangement.SpaceBetween else Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (hasAuthor) {
                        Text(
                            text = book.author,
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                    }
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

@Composable
private fun FolderCoverImage(path: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val request = remember(path, context) {
        ImageRequest.Builder(context)
            .data(File(path))
            .crossfade(true)
            .build()
    }
    AsyncImage(
        model = request,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier
    )
}

@Composable
fun FolderCoverPreview(covers: List<String>, modifier: Modifier = Modifier.size(44.dp)) {
    val shape = RoundedCornerShape(8.dp)
    if (covers.isEmpty()) {
        Box(
            modifier = modifier
                .clip(shape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Folder,
                contentDescription = "フォルダ",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp)
            )
        }
    } else {
        Box(
            modifier = modifier
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            when (covers.size.coerceAtMost(4)) {
                1 -> FolderCoverImage(covers[0], Modifier.fillMaxSize())
                2 -> Row(modifier = Modifier.fillMaxSize()) {
                    FolderCoverImage(covers[0], Modifier.weight(1f).fillMaxHeight())
                    Spacer(modifier = Modifier.width(1.dp))
                    FolderCoverImage(covers[1], Modifier.weight(1f).fillMaxHeight())
                }
                else -> Column(modifier = Modifier.fillMaxSize()) {
                    Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        FolderCoverImage(covers[0], Modifier.weight(1f).fillMaxHeight())
                        Spacer(modifier = Modifier.width(1.dp))
                        FolderCoverImage(covers[1], Modifier.weight(1f).fillMaxHeight())
                    }
                    Spacer(modifier = Modifier.height(1.dp))
                    Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        if (covers.size >= 3) {
                            FolderCoverImage(covers[2], Modifier.weight(1f).fillMaxHeight())
                        } else {
                            Box(modifier = Modifier.weight(1f).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceVariant))
                        }
                        Spacer(modifier = Modifier.width(1.dp))
                        if (covers.size >= 4) {
                            FolderCoverImage(covers[3], Modifier.weight(1f).fillMaxHeight())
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
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EncodingDropdown(
    currentValue: String,
    onValueChange: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedLabel = ENCODING_OPTIONS.firstOrNull { it.first == currentValue }?.second ?: currentValue

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = !expanded },
        modifier = Modifier.fillMaxWidth()
    ) {
        OutlinedTextField(
            value = selectedLabel,
            onValueChange = {},
            readOnly = true,
            label = { Text("文字コード", fontSize = 11.sp) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor()
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            ENCODING_OPTIONS.forEach { (valStr, label) ->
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
        shape = RoundedCornerShape(16.dp),
        title = { Text("並べ替え・絞り込み") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                DropdownSettingRow(
                    title = "並べ替え",
                    currentLabel = when (settings.bookshelfSortType) {
                        1 -> "タイトル昇順"
                        2 -> "タイトル降順"
                        3 -> "追加日順"
                        4 -> "ファイルサイズ順"
                        5 -> "進捗率順"
                        6 -> "著者名順"
                        else -> "最近読んだ順"
                    },
                    options = listOf(
                        "最近読んだ順" to { viewModel.updateSettings { it.copy(bookshelfSortType = 0) } },
                        "タイトル昇順" to { viewModel.updateSettings { it.copy(bookshelfSortType = 1) } },
                        "タイトル降順" to { viewModel.updateSettings { it.copy(bookshelfSortType = 2) } },
                        "追加日順" to { viewModel.updateSettings { it.copy(bookshelfSortType = 3) } },
                        "ファイルサイズ順" to { viewModel.updateSettings { it.copy(bookshelfSortType = 4) } },
                        "進捗率順" to { viewModel.updateSettings { it.copy(bookshelfSortType = 5) } },
                        "著者名順" to { viewModel.updateSettings { it.copy(bookshelfSortType = 6) } }
                    )
                )

                HorizontalDivider()

                DropdownSettingRow(
                    title = "読書状態",
                    currentLabel = when (settings.bookshelfStatusFilter) {
                        "UNREAD" -> "未読"
                        "READING" -> "読書中"
                        "COMPLETED" -> "読了"
                        else -> "すべて"
                    },
                    options = listOf(
                        "すべて" to { viewModel.updateSettings { it.copy(bookshelfStatusFilter = "ALL") } },
                        "未読" to { viewModel.updateSettings { it.copy(bookshelfStatusFilter = "UNREAD") } },
                        "読書中" to { viewModel.updateSettings { it.copy(bookshelfStatusFilter = "READING") } },
                        "読了" to { viewModel.updateSettings { it.copy(bookshelfStatusFilter = "COMPLETED") } }
                    )
                )

                HorizontalDivider()

                DropdownSettingRow(
                    title = "タグ",
                    currentLabel = if (settings.bookshelfTagFilter == "ALL") "すべて" else settings.bookshelfTagFilter,
                    options = buildList {
                        add("すべて" to { viewModel.updateSettings { it.copy(bookshelfTagFilter = "ALL") } })
                        allTags.forEach { tag ->
                            add(tag to { viewModel.updateSettings { it.copy(bookshelfTagFilter = tag) } })
                        }
                    }
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("閉じる")
            }
        }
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
            modifier = modifier.fillMaxSize().graphicsLayer { this.alpha = alpha }
        ) {
            items(12, key = { "skel_grid_$it" }, contentType = { "skeleton_grid" }) {
                Box(
                    modifier = Modifier
                        .aspectRatio(0.71f)
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
                )
            }
        }
    } else {
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = modifier.fillMaxSize().graphicsLayer { this.alpha = alpha }
        ) {
            items(8, key = { "skel_list_$it" }, contentType = { "skeleton_list" }) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(72.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
                        .padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.size(48.dp).background(MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(6.dp)))
                    Spacer(modifier = Modifier.width(16.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(modifier = Modifier.width(120.dp).height(12.dp).background(MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(4.dp)))
                        Box(modifier = Modifier.width(80.dp).height(8.dp).background(MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(4.dp)))
                    }
                }
            }
        }
    }
}
