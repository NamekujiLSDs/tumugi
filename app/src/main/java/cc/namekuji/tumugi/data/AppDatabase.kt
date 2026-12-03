package cc.namekuji.tumugi.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [Folder::class, Book::class, AppSettings::class, Bookmark::class],
    version = 22,
    exportSchema = false
)
@TypeConverters(Converters::class, SettingsConverters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun folderDao(): FolderDao
    abstract fun bookDao(): BookDao
    abstract fun appSettingsDao(): AppSettingsDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE app_settings ADD COLUMN epubFontFolderUri TEXT")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN epubBackgroundType TEXT NOT NULL DEFAULT 'COLOR'")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE app_settings ADD COLUMN bookSourceFolderUris TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE books ADD COLUMN sourceUri TEXT")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE app_settings ADD COLUMN isFoldersCollapsed INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN isBooksCollapsed INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE app_settings ADD COLUMN forceCssOverwrite INTEGER NOT NULL DEFAULT 1")
                database.execSQL("ALTER TABLE books ADD COLUMN coverImagePath TEXT")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE app_settings ADD COLUMN epubTextColor TEXT NOT NULL DEFAULT '#212121'")
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE app_settings ADD COLUMN epubRubySize REAL NOT NULL DEFAULT 0.5")
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE app_settings ADD COLUMN epubCustomCss TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(database: SupportSQLiteDatabase) {
                // Add new columns to app_settings
                database.execSQL("ALTER TABLE app_settings ADD COLUMN enableBlueLightFilter INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN blueLightFilterOpacity REAL NOT NULL DEFAULT 0.15")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN enablePaperTexture INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN brightnessValue REAL NOT NULL DEFAULT -1.0")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN restoreBrightness INTEGER NOT NULL DEFAULT 1")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN tapZoneMapping INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN enableEdgeProtect INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN screenRotationLock INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN showFullscreenStatus INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN fullscreenStatusPosition INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN isFoldersCollapsedEpub INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN isBooksCollapsedEpub INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN isFoldersCollapsedCbz INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN isBooksCollapsedCbz INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN isFoldersCollapsedAll INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN isBooksCollapsedAll INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN enableResumeOnStart INTEGER NOT NULL DEFAULT 1")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN lastReadBookId TEXT")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN enableAutoScroll INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN autoScrollSpeed INTEGER NOT NULL DEFAULT 3")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN enableRsvp INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN rsvpSpeed INTEGER NOT NULL DEFAULT 250")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN enableNightEyeStrainMode INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN showRuby INTEGER NOT NULL DEFAULT 1")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN cbzScaleAlgorithm INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN cbzInvertColor INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN cbzGrayscale INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN cbzTwoPageSpread INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN cbzAutoCrop INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN cbzSkipCorrupted INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN bookshelfSortType INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN bookshelfStatusFilter TEXT NOT NULL DEFAULT 'ALL'")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN bookshelfTagFilter TEXT NOT NULL DEFAULT 'ALL'")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN bookshelfViewTypeEpub TEXT NOT NULL DEFAULT 'LIST'")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN bookshelfViewTypeCbz TEXT NOT NULL DEFAULT 'GRID'")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN bookshelfViewTypeAll TEXT NOT NULL DEFAULT 'LIST'")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN bookshelfTextSizeEpub INTEGER NOT NULL DEFAULT 14")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN bookshelfTextSizeCbz INTEGER NOT NULL DEFAULT 11")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN bookshelfTextSizeAll INTEGER NOT NULL DEFAULT 14")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN bookshelfCardSize INTEGER NOT NULL DEFAULT 105")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN uiAccentColor TEXT NOT NULL DEFAULT '#000000'")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN readerRefreshRate INTEGER NOT NULL DEFAULT -1")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN volumeKeyDebounceMs INTEGER NOT NULL DEFAULT 200")
                database.execSQL("ALTER TABLE app_settings ADD COLUMN overscrollThreshold REAL NOT NULL DEFAULT 100.0")

                // Add new columns to books
                database.execSQL("ALTER TABLE books ADD COLUMN encoding TEXT")
                database.execSQL("ALTER TABLE books ADD COLUMN directionOverride TEXT")
                database.execSQL("ALTER TABLE books ADD COLUMN tags TEXT NOT NULL DEFAULT ''")

                // Create bookmarks table
                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS bookmarks (
                        id TEXT NOT NULL PRIMARY KEY,
                        bookId TEXT NOT NULL,
                        chapterIndex INTEGER NOT NULL,
                        scrollPosition REAL NOT NULL,
                        selectedText TEXT NOT NULL,
                        note TEXT NOT NULL,
                        createdAt INTEGER NOT NULL
                    )
                """.trimIndent())
            }
        }

        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN statsReadingTimeToday INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN statsReadingTimeYesterday INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN statsReadingTimeCumulative INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN statsLastActiveDay TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN statsReadCharacters INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN rsvpFontSize INTEGER NOT NULL DEFAULT 40")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN quickMenuTiles TEXT NOT NULL DEFAULT '[\"SETTINGS\",\"TOC\",\"AUTO_SCROLL\",\"RSVP\",\"NIGHT_MODE\",\"BOOKMARK\"]'")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN quickMenuColumns INTEGER NOT NULL DEFAULT 4")
            }
        }

        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN rsvpScreenOrientation INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN countdownSeconds INTEGER NOT NULL DEFAULT 3")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN enableMusicControls INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN startupScreen TEXT NOT NULL DEFAULT 'BOOKSHELF_ALL'")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN widgetSortType INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN statsReadingTimeHistoryJson TEXT NOT NULL DEFAULT '{}'")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN quickMenuRows INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN widgetPinFavorites INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN bookshelfPinFavorites INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE books ADD COLUMN isFavorite INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN navTapScrollAmount TEXT NOT NULL DEFAULT 'PAGE_1'")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN navVolumeScrollAmount TEXT NOT NULL DEFAULT 'PAGE_1'")
            }
        }

        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN quickMenuPadding INTEGER NOT NULL DEFAULT 12")
            }
        }

        val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN readerTopMargin INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN readerBottomMargin INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN epubEnableBlueLightFilter INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN epubBlueLightFilterOpacity REAL NOT NULL DEFAULT 0.15")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN epubEnablePaperTexture INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN epubEnableNightEyeStrainMode INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN cbzEnableBlueLightFilter INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN cbzBlueLightFilterOpacity REAL NOT NULL DEFAULT 0.15")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN cbzEnablePaperTexture INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN cbzEnableNightEyeStrainMode INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * v17以前で追加されていた紙テクスチャ関連の廃止カラムをテーブル再構築により除去する。
         * 【設計意図】
         * minSdk = 26 環境の SQLite は ALTER TABLE DROP COLUMN に未対応のため、
         * 一時テーブルを作成して現存カラムのみをコピーし置換することで Room のスキーマ検証を通過させます。
         */
        val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val cols = listOf(
                    "id INTEGER NOT NULL",
                    "themeMode TEXT NOT NULL",
                    "epubFontSize INTEGER NOT NULL",
                    "epubLineSpacing REAL NOT NULL",
                    "epubMargin INTEGER NOT NULL",
                    "epubDirection TEXT NOT NULL",
                    "epubCustomFontUri TEXT",
                    "epubFontFolderUri TEXT",
                    "epubBackgroundType TEXT NOT NULL",
                    "epubBackgroundColor TEXT NOT NULL",
                    "epubTextColor TEXT NOT NULL",
                    "epubBackgroundImageUri TEXT",
                    "cbzDirection TEXT NOT NULL",
                    "navAllowedInput TEXT NOT NULL",
                    "navMode TEXT NOT NULL",
                    "enableAnimation INTEGER NOT NULL",
                    "animationType TEXT NOT NULL",
                    "enableVolumeKeyNav INTEGER NOT NULL",
                    "enableFullscreen INTEGER NOT NULL",
                    "keepScreenOn INTEGER NOT NULL",
                    "bookSourceFolderUris TEXT NOT NULL",
                    "isFoldersCollapsed INTEGER NOT NULL",
                    "isBooksCollapsed INTEGER NOT NULL",
                    "forceCssOverwrite INTEGER NOT NULL",
                    "epubRubySize REAL NOT NULL",
                    "epubCustomCss TEXT NOT NULL",
                    "enableBlueLightFilter INTEGER NOT NULL",
                    "blueLightFilterOpacity REAL NOT NULL",
                    "brightnessValue REAL NOT NULL",
                    "restoreBrightness INTEGER NOT NULL",
                    "tapZoneMapping INTEGER NOT NULL",
                    "enableEdgeProtect INTEGER NOT NULL",
                    "screenRotationLock INTEGER NOT NULL",
                    "showFullscreenStatus INTEGER NOT NULL",
                    "fullscreenStatusPosition INTEGER NOT NULL",
                    "isFoldersCollapsedEpub INTEGER NOT NULL",
                    "isBooksCollapsedEpub INTEGER NOT NULL",
                    "isFoldersCollapsedCbz INTEGER NOT NULL",
                    "isBooksCollapsedCbz INTEGER NOT NULL",
                    "isFoldersCollapsedAll INTEGER NOT NULL",
                    "isBooksCollapsedAll INTEGER NOT NULL",
                    "enableResumeOnStart INTEGER NOT NULL",
                    "lastReadBookId TEXT",
                    "enableAutoScroll INTEGER NOT NULL",
                    "autoScrollSpeed INTEGER NOT NULL",
                    "enableRsvp INTEGER NOT NULL",
                    "rsvpSpeed INTEGER NOT NULL",
                    "enableNightEyeStrainMode INTEGER NOT NULL",
                    "showRuby INTEGER NOT NULL",
                    "cbzScaleAlgorithm INTEGER NOT NULL",
                    "cbzInvertColor INTEGER NOT NULL",
                    "cbzGrayscale INTEGER NOT NULL",
                    "cbzTwoPageSpread INTEGER NOT NULL",
                    "cbzAutoCrop INTEGER NOT NULL",
                    "cbzSkipCorrupted INTEGER NOT NULL",
                    "bookshelfSortType INTEGER NOT NULL",
                    "bookshelfStatusFilter TEXT NOT NULL",
                    "bookshelfTagFilter TEXT NOT NULL",
                    "bookshelfViewTypeEpub TEXT NOT NULL",
                    "bookshelfViewTypeCbz TEXT NOT NULL",
                    "bookshelfViewTypeAll TEXT NOT NULL",
                    "bookshelfTextSizeEpub INTEGER NOT NULL",
                    "bookshelfTextSizeCbz INTEGER NOT NULL",
                    "bookshelfTextSizeAll INTEGER NOT NULL",
                    "bookshelfCardSize INTEGER NOT NULL",
                    "uiAccentColor TEXT NOT NULL",
                    "readerRefreshRate INTEGER NOT NULL",
                    "volumeKeyDebounceMs INTEGER NOT NULL",
                    "overscrollThreshold REAL NOT NULL",
                    "statsReadingTimeToday INTEGER NOT NULL",
                    "statsReadingTimeYesterday INTEGER NOT NULL",
                    "statsReadingTimeCumulative INTEGER NOT NULL",
                    "statsLastActiveDay TEXT NOT NULL",
                    "statsReadCharacters INTEGER NOT NULL",
                    "rsvpFontSize INTEGER NOT NULL",
                    "quickMenuTiles TEXT NOT NULL",
                    "quickMenuColumns INTEGER NOT NULL",
                    "rsvpScreenOrientation INTEGER NOT NULL",
                    "countdownSeconds INTEGER NOT NULL",
                    "enableMusicControls INTEGER NOT NULL",
                    "startupScreen TEXT NOT NULL",
                    "widgetSortType INTEGER NOT NULL",
                    "statsReadingTimeHistoryJson TEXT NOT NULL",
                    "quickMenuRows INTEGER NOT NULL",
                    "widgetPinFavorites INTEGER NOT NULL",
                    "bookshelfPinFavorites INTEGER NOT NULL",
                    "navTapScrollAmount TEXT NOT NULL",
                    "navVolumeScrollAmount TEXT NOT NULL",
                    "quickMenuPadding INTEGER NOT NULL",
                    "readerTopMargin INTEGER NOT NULL",
                    "readerBottomMargin INTEGER NOT NULL",
                    "epubEnableBlueLightFilter INTEGER NOT NULL",
                    "epubBlueLightFilterOpacity REAL NOT NULL",
                    "epubEnableNightEyeStrainMode INTEGER NOT NULL",
                    "cbzEnableBlueLightFilter INTEGER NOT NULL",
                    "cbzBlueLightFilterOpacity REAL NOT NULL",
                    "cbzEnableNightEyeStrainMode INTEGER NOT NULL"
                )
                val colNames = cols.joinToString(", ") { "`${it.substringBefore(' ')}`" }
                val colDefs = cols.joinToString(", ") {
                    val name = it.substringBefore(' ')
                    val rest = it.substringAfter(' ')
                    "`$name` $rest"
                }
                db.execSQL("CREATE TABLE IF NOT EXISTS `app_settings_new` ($colDefs, PRIMARY KEY(`id`))")
                db.execSQL("INSERT INTO `app_settings_new` ($colNames) SELECT $colNames FROM `app_settings`")
                db.execSQL("DROP TABLE `app_settings`")
                db.execSQL("ALTER TABLE `app_settings_new` RENAME TO `app_settings`")
            }
        }

        val MIGRATION_18_19 = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE books ADD COLUMN chapterProgressJson TEXT NOT NULL DEFAULT '{}'")
            }
        }

        val MIGRATION_19_20 = object : Migration(19, 20) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE books ADD COLUMN seriesTitle TEXT")
                db.execSQL("ALTER TABLE books ADD COLUMN seriesNumber REAL")
                db.execSQL("ALTER TABLE books ADD COLUMN publisher TEXT")
                db.execSQL("ALTER TABLE books ADD COLUMN description TEXT")
                db.execSQL("ALTER TABLE books ADD COLUMN fileSize INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE books ADD COLUMN addedAt INTEGER NOT NULL DEFAULT 0")

                db.execSQL("ALTER TABLE bookmarks ADD COLUMN colorHex TEXT NOT NULL DEFAULT '#FFEB3B'")
                db.execSQL("ALTER TABLE bookmarks ADD COLUMN isHighlight INTEGER NOT NULL DEFAULT 0")

                db.execSQL("ALTER TABLE app_settings ADD COLUMN enableDynamicColor INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN isOledPureBlack INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN bookshelfGridColumns INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN ttsSpeed REAL NOT NULL DEFAULT 1.0")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN ttsPitch REAL NOT NULL DEFAULT 1.0")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN enableEdgeGestures INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN epubSpreadMode INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** 検索・フォルダ階層・履歴クエリの高速化のためインデックスを追加する。 */
        val MIGRATION_20_21 = object : Migration(20, 21) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_books_folderId` ON `books` (`folderId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_books_sourceUri` ON `books` (`sourceUri`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_books_lastReadAt` ON `books` (`lastReadAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bookmarks_bookId` ON `bookmarks` (`bookId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_folders_parentFolderId` ON `folders` (`parentFolderId`)")
            }
        }

        /** 読書進捗の端末間同期用キー（Book.syncKey）を追加する。 */
        val MIGRATION_21_22 = object : Migration(21, 22) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE books ADD COLUMN syncKey TEXT")
            }
        }

        private fun insertDefaultSettingsSync(db: SupportSQLiteDatabase) {
            val d = AppSettings()
            val sc = SettingsConverters()
            val cv = ContentValues().apply {
                put("id", d.id)
                put("themeMode", sc.fromThemeMode(d.themeMode))
                put("epubFontSize", d.epubFontSize)
                put("epubLineSpacing", d.epubLineSpacing)
                put("epubMargin", d.epubMargin)
                put("epubDirection", sc.fromEpubDirection(d.epubDirection))
                putNull("epubCustomFontUri")
                putNull("epubFontFolderUri")
                put("epubBackgroundType", sc.fromBackgroundType(d.epubBackgroundType))
                put("epubBackgroundColor", d.epubBackgroundColor)
                put("epubTextColor", d.epubTextColor)
                putNull("epubBackgroundImageUri")
                put("cbzDirection", sc.fromCbzDirection(d.cbzDirection))
                put("navAllowedInput", sc.fromNavAllowedInput(d.navAllowedInput))
                put("navMode", sc.fromNavMode(d.navMode))
                put("enableAnimation", if (d.enableAnimation) 1 else 0)
                put("animationType", sc.fromAnimationType(d.animationType))
                put("enableVolumeKeyNav", if (d.enableVolumeKeyNav) 1 else 0)
                put("enableFullscreen", if (d.enableFullscreen) 1 else 0)
                put("keepScreenOn", if (d.keepScreenOn) 1 else 0)
                put("bookSourceFolderUris", sc.fromList(d.bookSourceFolderUris))
                put("isFoldersCollapsed", if (d.isFoldersCollapsed) 1 else 0)
                put("isBooksCollapsed", if (d.isBooksCollapsed) 1 else 0)
                put("forceCssOverwrite", if (d.forceCssOverwrite) 1 else 0)
                put("epubRubySize", d.epubRubySize)
                put("epubCustomCss", d.epubCustomCss)
                put("enableBlueLightFilter", if (d.enableBlueLightFilter) 1 else 0)
                put("blueLightFilterOpacity", d.blueLightFilterOpacity)
                put("brightnessValue", d.brightnessValue)
                put("restoreBrightness", if (d.restoreBrightness) 1 else 0)
                put("tapZoneMapping", d.tapZoneMapping)
                put("enableEdgeProtect", if (d.enableEdgeProtect) 1 else 0)
                put("screenRotationLock", d.screenRotationLock)
                put("showFullscreenStatus", if (d.showFullscreenStatus) 1 else 0)
                put("fullscreenStatusPosition", d.fullscreenStatusPosition)
                put("isFoldersCollapsedEpub", if (d.isFoldersCollapsedEpub) 1 else 0)
                put("isBooksCollapsedEpub", if (d.isBooksCollapsedEpub) 1 else 0)
                put("isFoldersCollapsedCbz", if (d.isFoldersCollapsedCbz) 1 else 0)
                put("isBooksCollapsedCbz", if (d.isBooksCollapsedCbz) 1 else 0)
                put("isFoldersCollapsedAll", if (d.isFoldersCollapsedAll) 1 else 0)
                put("isBooksCollapsedAll", if (d.isBooksCollapsedAll) 1 else 0)
                put("enableResumeOnStart", if (d.enableResumeOnStart) 1 else 0)
                putNull("lastReadBookId")
                put("enableAutoScroll", if (d.enableAutoScroll) 1 else 0)
                put("autoScrollSpeed", d.autoScrollSpeed)
                put("enableRsvp", if (d.enableRsvp) 1 else 0)
                put("rsvpSpeed", d.rsvpSpeed)
                put("enableNightEyeStrainMode", if (d.enableNightEyeStrainMode) 1 else 0)
                put("showRuby", if (d.showRuby) 1 else 0)
                put("cbzScaleAlgorithm", d.cbzScaleAlgorithm)
                put("cbzInvertColor", if (d.cbzInvertColor) 1 else 0)
                put("cbzGrayscale", if (d.cbzGrayscale) 1 else 0)
                put("cbzTwoPageSpread", if (d.cbzTwoPageSpread) 1 else 0)
                put("cbzAutoCrop", if (d.cbzAutoCrop) 1 else 0)
                put("cbzSkipCorrupted", if (d.cbzSkipCorrupted) 1 else 0)
                put("bookshelfSortType", d.bookshelfSortType)
                put("bookshelfStatusFilter", d.bookshelfStatusFilter)
                put("bookshelfTagFilter", d.bookshelfTagFilter)
                put("bookshelfViewTypeEpub", d.bookshelfViewTypeEpub)
                put("bookshelfViewTypeCbz", d.bookshelfViewTypeCbz)
                put("bookshelfViewTypeAll", d.bookshelfViewTypeAll)
                put("bookshelfTextSizeEpub", d.bookshelfTextSizeEpub)
                put("bookshelfTextSizeCbz", d.bookshelfTextSizeCbz)
                put("bookshelfTextSizeAll", d.bookshelfTextSizeAll)
                put("bookshelfCardSize", d.bookshelfCardSize)
                put("uiAccentColor", d.uiAccentColor)
                put("readerRefreshRate", d.readerRefreshRate)
                put("volumeKeyDebounceMs", d.volumeKeyDebounceMs)
                put("overscrollThreshold", d.overscrollThreshold)
                put("statsReadingTimeToday", d.statsReadingTimeToday)
                put("statsReadingTimeYesterday", d.statsReadingTimeYesterday)
                put("statsReadingTimeCumulative", d.statsReadingTimeCumulative)
                put("statsLastActiveDay", d.statsLastActiveDay)
                put("statsReadCharacters", d.statsReadCharacters)
                put("rsvpFontSize", d.rsvpFontSize)
                put("quickMenuTiles", d.quickMenuTiles)
                put("quickMenuColumns", d.quickMenuColumns)
                put("rsvpScreenOrientation", d.rsvpScreenOrientation)
                put("countdownSeconds", d.countdownSeconds)
                put("enableMusicControls", if (d.enableMusicControls) 1 else 0)
                put("startupScreen", d.startupScreen)
                put("widgetSortType", d.widgetSortType)
                put("statsReadingTimeHistoryJson", d.statsReadingTimeHistoryJson)
                put("quickMenuRows", d.quickMenuRows)
                put("widgetPinFavorites", if (d.widgetPinFavorites) 1 else 0)
                put("bookshelfPinFavorites", if (d.bookshelfPinFavorites) 1 else 0)
                put("navTapScrollAmount", d.navTapScrollAmount)
                put("navVolumeScrollAmount", d.navVolumeScrollAmount)
                put("quickMenuPadding", d.quickMenuPadding)
                put("readerTopMargin", d.readerTopMargin)
                put("readerBottomMargin", d.readerBottomMargin)
                put("epubEnableBlueLightFilter", if (d.epubEnableBlueLightFilter) 1 else 0)
                put("epubBlueLightFilterOpacity", d.epubBlueLightFilterOpacity)
                put("epubEnableNightEyeStrainMode", if (d.epubEnableNightEyeStrainMode) 1 else 0)
                put("cbzEnableBlueLightFilter", if (d.cbzEnableBlueLightFilter) 1 else 0)
                put("cbzBlueLightFilterOpacity", d.cbzBlueLightFilterOpacity)
                put("cbzEnableNightEyeStrainMode", if (d.cbzEnableNightEyeStrainMode) 1 else 0)
                put("enableDynamicColor", if (d.enableDynamicColor) 1 else 0)
                put("isOledPureBlack", if (d.isOledPureBlack) 1 else 0)
                put("bookshelfGridColumns", d.bookshelfGridColumns)
                put("ttsSpeed", d.ttsSpeed)
                put("ttsPitch", d.ttsPitch)
                put("enableEdgeGestures", if (d.enableEdgeGestures) 1 else 0)
                put("epubSpreadMode", d.epubSpreadMode)
            }
            db.insert("app_settings", SQLiteDatabase.CONFLICT_IGNORE, cv)
        }

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "tumugi_database"
                )
                .addMigrations(
                    MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4,
                    MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7,
                    MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10,
                    MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13,
                    MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18,
                    MIGRATION_18_19, MIGRATION_19_20, MIGRATION_20_21, MIGRATION_21_22
                )
                .addCallback(object : RoomDatabase.Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        super.onCreate(db)
                        insertDefaultSettingsSync(db)
                    }
                })
                .build()
                .also { INSTANCE = it }
            }
        }
    }
}
