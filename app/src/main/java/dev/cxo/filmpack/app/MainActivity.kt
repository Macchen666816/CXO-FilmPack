package dev.cxo.filmpack.app

import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.content.res.Configuration
import android.os.Build
import android.provider.DocumentsContract
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.WindowInsets
import dev.cxo.filmpack.app.ui.EditorPalette
import dev.cxo.filmpack.app.ui.CatalogGlassButton
import dev.cxo.filmpack.app.ui.CatalogGlassSlider
import dev.cxo.filmpack.app.ui.CatalogGlassToggle
import dev.cxo.filmpack.app.ui.SliderAxisScrollView
import dev.cxo.filmpack.app.ui.CatalogGlassEnvironment
import dev.cxo.filmpack.app.ui.ZoomablePreviewImageView
import dev.cxo.filmpack.app.ui.catalogWindow
import dev.cxo.filmpack.app.ui.catalogSheet
import dev.cxo.filmpack.app.ui.EditorIcon
import dev.cxo.filmpack.app.ui.FilmCard
import dev.cxo.filmpack.app.ui.LibraryGridAdapter
import dev.cxo.filmpack.app.ui.EditorFilmstripTile
import dev.cxo.filmpack.app.ui.HistogramOverlayView
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.animation.ValueAnimator
import android.view.animation.DecelerateInterpolator
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.*
import dev.cxo.filmpack.core.NativeGrain8Geometry
import dev.cxo.filmpack.app.post.*
import dev.cxo.filmpack.core.PostProcessSettings
import dev.cxo.filmpack.core.ToneCurvePreset
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

/** Dark photo workbench; all photo processing stays on its existing serial worker. */
class MainActivity : ComponentActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val imageGeneration = AtomicInteger()
    private val previewGeneration = AtomicInteger()
    private val previewBarrier = AtomicInteger()
    private val previewBaseCache = PreviewBaseCache() // worker-owned
    private data class PreviewRequest(val generation: Int, val barrier: Int, val key: PreviewBaseCache.PreviewKey,
        val source: Bitmap, val film: FilmChoice, val uri: Uri?, val metadata: PhotoGrainPreview?,
        val post: PostEditingSettings, val interactive: Boolean, val preciseAfter: Boolean = false,
        val queuedAt: Long = SystemClock.elapsedRealtime())
    private val previewScheduleHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val diskPreviews by lazy { DiskPreviewCache(applicationContext) }
    private val previewIO = Executors.newSingleThreadExecutor()
    private var cacheDialog: AlertDialog? = null
    private var pendingSettledPreviewRunnable: Runnable? = null
    private var pendingPreview: PreviewRequest? = null
    private var previewTaskRunning = false
    private var previewInteraction = false
    private var precisePreviewReady = false
    private val exportCancelled = AtomicBoolean()
    @Volatile private var destroyed = false
    private var processor: PhotoProcessor? = null
    private var films: List<FilmChoice> = emptyList()
    private var selectedFilm: FilmChoice? = null
    private var sourceUri: Uri? = null
    private var original: Bitmap? = null
    private var rendered: Bitmap? = null
    private var loading = false
    private var rendering = false
    private var exporting = false
    private var choosingDestination = false
    private var showOriginal = false
    private var pendingExportFilm: FilmChoice? = null
    private var exportSettingsDialog: AlertDialog? = null
    private var pendingExportSettings = ExportSettings()
    private var intensity = 100
    private var pendingExportIntensity = 100
    private var applyingIntensity = false
    private var restoredFilmToken: String? = null
    private var restoredIntensity = 100
    private var filmDialog: AlertDialog? = null
    private var filmInfoDialog: AlertDialog? = null
    private val filmDescriptions by lazy {
        org.json.JSONObject(assets.open("film-descriptions-zh.json").bufferedReader().use { it.readText() })
    }
    private var grainDialog: AlertDialog? = null
    private var grainBeforeDialog: GrainSettings? = null
    private var grainStore: GrainPackStore? = null // Used only on the single worker.
    private var grainIdentifiers: List<String> = emptyList()
    private var grainSettings = GrainSettings()
    private var postSettings = PostEditingSettings()
    private var pendingExportPost = PostEditingSettings()
    private var postDialog: AlertDialog? = null
    private var editorModule = 0
    private var postModuleView: View? = null
    private var postPanel: PostSettingsPanel? = null
    private var filmModuleView: View? = null
    private var grainModuleView: View? = null
    private var grainSummaryLabel: TextView? = null
    private lateinit var filmModuleButton: CatalogGlassButton
    private lateinit var grainModuleButton: CatalogGlassButton
    private lateinit var postModuleButton: CatalogGlassButton
    private var bokehModuleButton: CatalogGlassButton? = null
    private var portraitModuleButton: CatalogGlassButton? = null
    private var compositionModuleButton: CatalogGlassButton? = null
    private var aiModuleButton: CatalogGlassButton? = null
    private var bokehModuleView: View? = null
    private var portraitModuleView: View? = null
    private var compositionModuleView: View? = null
    private var aiModuleView: View? = null
    private var refreshBokehUi: (() -> Unit)? = null
    private var refreshPortraitUi: (() -> Unit)? = null
    private var refreshCompositionUi: (() -> Unit)? = null
    private var refreshAiUi: (() -> Unit)? = null
    private var diagnosticBanner: TextView? = null
    private var canvasOverlayView: View? = null
    private var focusLoupeContainer: FrameLayout? = null
    private var focusLoupeImage: ImageView? = null
    private var hideLoupeRunnable: Runnable? = null
    private var compositionOverlayView: View? = null
    private var compositionSheetHost: FrameLayout? = null
    private var compositionSheetView: View? = null
    private var inCompositionMode = false
    private var compositionPreEdit: PerspectiveConfig? = null
    private var cachedPerspectivePose: PerspectivePose? = null
    private var portraitSection = PortraitSectionTab.BLEMISH
    private var blemishBrushActive = false
    private var blemishBrushSize = BlemishSpotBrushSize.MEDIUM
    private var pendingExportWatermark = WatermarkOptions()
    private var pendingExportContactSheet = ContactSheetOptions()
    private var pendingContactSheetMode = false
    private var editorStatusOverlay: LinearLayout? = null
    private var startupFailure: String? = null
    private var filmstripVisible = false
    private var histogramUserEnabled = false
    private var histogramView: HistogramOverlayView? = null
    private val histogramGeneration = AtomicInteger()
    private var grainPreview: PhotoGrainPreview? = null
    private var pendingExportGrain = GrainSettings()
    private var pendingExportPreview: PhotoGrainPreview? = null
    private var pendingBatchItems = emptyList<BatchPhotoItem>()
    private var pendingExportTargetPhotos = emptyList<LibraryPhoto>()
    private var batchExporting = false
    private var lastBatchPercent = 0
    private var batchResultDialog: AlertDialog? = null
    private var importSourceDialog: AlertDialog? = null
    private var recipeMenuDialog: AlertDialog? = null
    private var copyMaskDialog: AlertDialog? = null
    private var batchProgressDialog: AlertDialog? = null
    private var batchProgressThumb: ImageView? = null
    private var batchProgressTitle: TextView? = null
    private var batchProgressDetail: TextView? = null
    private var batchProgressBar: ProgressBar? = null
    private var batchProgressStats: TextView? = null
    private var batchProgressCancel: CatalogGlassButton? = null
    private var batchProgressFailureScroll: ScrollView? = null
    private var batchProgressFailureText: TextView? = null
    private var batchCancelArmed = false
    private var importingPack = false
    private val packCancelled = AtomicBoolean()
    private val preferences by lazy { getSharedPreferences("photo-settings",MODE_PRIVATE) }

    // Lightroom-style persistent photo library state
    private lateinit var libraryStore: PhotoLibraryStore
    private val libraryPhotos = mutableListOf<LibraryPhoto>()
    private val libraryThumbs = linkedMapOf<String, Bitmap>()
    private val libraryThumbLoading = mutableSetOf<String>()
    private val thumbExecutor = Executors.newSingleThreadExecutor()
    private val histogramExecutor = Executors.newSingleThreadExecutor()
    private var libraryLoadFailure: String? = null
    private var librarySaveFailure: String? = null
    private var libraryRecoveryDialog: AlertDialog? = null
    private var inEditor = false
    private var activePhotoId: String? = null
    private var multiSelectMode = false
    private val selectedPhotoIds = linkedSetOf<String>()
    private var copiedRecipe: PhotoRecipe? = null
    private var copiedMask = CopySettingsMask()
    private var safTreeUri: Uri? = null
    private var safTreeLabel: String = ""
    private var safPickerForSettingsOnly = false
    private var safPickerLabelView: TextView? = null
    private var libraryAdapter: LibraryGridAdapter? = null

    private lateinit var libraryContainer: LinearLayout
    private lateinit var editorContainer: LinearLayout
    private lateinit var librarySubtitle: TextView
    private lateinit var librarySelectButton: CatalogGlassButton
    private lateinit var libraryImportButton: CatalogGlassButton
    private lateinit var librarySelectDoneButton: CatalogGlassButton
    private lateinit var librarySelectAllButton: CatalogGlassButton
    private lateinit var libraryHeaderNormal: LinearLayout
    private lateinit var libraryHeaderSelect: LinearLayout
    private lateinit var librarySelectTitle: TextView
    private lateinit var libraryClipboardBar: LinearLayout
    private lateinit var libraryClipboardLabel: TextView
    private lateinit var libraryGrid: GridView
    private lateinit var libraryEmptyState: LinearLayout
    private lateinit var libraryMultiActionBar: LinearLayout
    private lateinit var libraryPasteButton: CatalogGlassButton
    private lateinit var libraryBatchExportButton: CatalogGlassButton
    private lateinit var libraryRemoveButton: CatalogGlassButton

    private lateinit var editorHeaderTitle: TextView
    private lateinit var editorHeaderSubtitle: TextView
    private lateinit var editorBackButton: CatalogGlassButton
    private lateinit var editorRecipeButton: CatalogGlassButton
    private lateinit var editorFilmstripScroll: HorizontalScrollView
    private lateinit var editorFilmstripRow: LinearLayout

    private var depthDialog: android.app.Dialog? = null
    private var depthButton: View? = null
    private lateinit var photo: ZoomablePreviewImageView
    private lateinit var placeholder: TextView
    private lateinit var importButton: CatalogGlassButton
    private lateinit var exportButton: CatalogGlassButton
    private lateinit var filmButton: CatalogGlassButton
    private lateinit var cancelButton: CatalogGlassButton
    private lateinit var progress: ProgressBar
    private lateinit var status: TextView
    private lateinit var photoInfo: TextView
    private lateinit var intensitySlider: CatalogGlassSlider
    private lateinit var intensityValue: TextView
    private lateinit var resetIntensityButton: CatalogGlassButton
    private lateinit var grainButton: CatalogGlassButton

    private var glassEnvironment = CatalogGlassEnvironment()
    private val filmCards = linkedMapOf<String, FilmCard>()
    private val thumbnailCache = linkedMapOf<String, Bitmap>()
    private lateinit var filmStrip: LinearLayout
    private lateinit var filmScroll: HorizontalScrollView
    private var stripSelectionToken: String? = null
    private var thumbnailTaskRunning = false
    private val thumbnailViewport = AtomicInteger()
    private var thumbnailWantedTokens = emptyList<String>()
    private val thumbnailUnavailable = mutableSetOf<String>()
    private val thumbnailRefresh = Runnable { requestFilmThumbnails() }
    private lateinit var favoriteButton: CatalogGlassButton
    private var stripTokens = emptyList<String>()
    private var editorDrawer: FrameLayout? = null
    private var editorDrawerTitle: TextView? = null
    private var editorDrawerExpanded = false
    private var drawerAnimator: ValueAnimator? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        libraryStore = PhotoLibraryStore(applicationContext)
        libraryPhotos.clear()
        try {
            libraryPhotos.addAll(libraryStore.load())
        } catch (failure: Exception) {
            libraryLoadFailure = failure.message ?: "无法读取图库"
        }
        safTreeUri = preferences.getString("export.safTreeUri", null)?.let(Uri::parse)
        safTreeLabel = preferences.getString("export.safTreeLabel", "") ?: ""
        histogramUserEnabled = preferences.getBoolean("editor.histogramEnabled", false)
        restoredFilmToken = savedInstanceState?.getString("film")
        restoredIntensity = savedInstanceState?.getInt("intensity", 100)?.coerceIn(0, 200) ?: 100
        intensity = restoredIntensity
        grainSettings = GrainSettings.read(preferences)
        postSettings = PostEditingSettings.read(preferences)
        val restoredUri = savedInstanceState?.getString("uri")?.let(Uri::parse)
        inEditor = savedInstanceState?.getBoolean("inEditor", restoredUri != null) ?: (restoredUri != null)
        activePhotoId = savedInstanceState?.getString("activePhotoId")
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    exporting -> return
                    inCompositionMode -> exitCompositionMode(commit = false)
                    inEditor -> showLibrary()
                    multiSelectMode -> exitMultiSelect()
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            }
        })
        buildUi()
        val restoredLibraryWarning = libraryStore.takeLoadWarning()
        window.decorView.post {
            if (!destroyed) {
                if (libraryLoadFailure != null) showLibraryRecovery()
                else restoredLibraryWarning?.let {
                    AlertDialog.Builder(this).setTitle("图库已恢复").setMessage(it)
                        .setPositiveButton("知道了", null).show()
                }
            }
        }
        status.text = "正在准备胶片与内置颗粒…"
        updateControls()
        worker.execute {
            try {
                val engine = PhotoProcessor(applicationContext)
                val available = engine.films
                val store = GrainPackStore(applicationContext)
                grainStore = store
                val grainResult = runCatching { store.openInstalled() }
                val installedGrains = grainResult.getOrDefault(emptyList())
                runOnUiThread {
                    if (!destroyed) {
                        processor = engine
                        films = available
                        grainIdentifiers = installedGrains
                        selectedFilm = films.firstOrNull { it.token == restoredFilmToken }
                            ?: defaultFilm()
                        status.text = if (films.isEmpty()) "没有可用的胶片效果。"
                            else if (grainResult.isFailure) "内置颗粒准备失败：${grainResult.exceptionOrNull()?.message}"
                            else ""
                        startupFailure = status.text.toString().takeIf { it.isNotBlank() }
                        updateControls()
                        refreshLibraryUi()
                        if (restoredUri != null && selectedFilm != null && libraryLoadFailure == null) {
                            val existing = libraryPhotos.firstOrNull { it.id == activePhotoId }
                                ?: libraryPhotos.firstOrNull { it.uriString == restoredUri.toString() }
                            if (existing != null) openLibraryPhoto(existing) else loadPhoto(restoredUri)
                        }
                    }
                }
            } catch (failure: Exception) {
                runOnUiThread { if (!destroyed) {
                    startupFailure = "胶片加载失败：${failure.message ?: "请检查可用存储空间"}"
                    status.text = startupFailure
                    updateControls()
                } }
            }
        }
    }

    private fun defaultFilm(): FilmChoice? =
        films.firstOrNull { it.name.contains("Portra", true) && it.name.contains("400") } ?: films.firstOrNull()

    private fun filmForToken(token: String?): FilmChoice? =
        token?.takeIf { it.isNotBlank() }?.let { t -> films.firstOrNull { it.token == t } } ?: defaultFilm()

    private fun filmShortName(token: String?): String? =
        token?.takeIf { it.isNotBlank() }?.let { t ->
            films.firstOrNull { it.token == t }?.name?.replace("Fujifilm ", "")?.replace("Kodak ", "")
        }

    private fun buildUi() {
        window.statusBarColor = EditorPalette.background
        window.navigationBarColor = EditorPalette.background
        window.decorView.systemUiVisibility = 0
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        glassEnvironment = CatalogGlassEnvironment(); filmCards.clear(); stripTokens = emptyList(); stripSelectionToken = null
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val container = FrameLayout(this).apply {
            clipChildren = false; clipToPadding = false
            setBackgroundColor(EditorPalette.background)
            setOnApplyWindowInsetsListener { view, insets ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                } else {
                    view.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                        insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
                }
                insets
            }
        }

        // ==================== 1. LIBRARY GRID SCREEN (Lightroom Library) ====================
        libraryContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            tag = "library_screen"
            clipChildren = false; clipToPadding = false
            background = EditorPalette.agedSurface()
        }
        val libraryHeader = FrameLayout(this).apply {
            tag = "library_header"; clipChildren = false; clipToPadding = false
        }
        libraryHeaderNormal = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; clipChildren = false; clipToPadding = false
            setPadding(dp(14), 0, dp(14), 0)
            val titleCol = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL
                addView(label("CXO FilmPack", 19f, EditorPalette.text).apply {
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); letterSpacing = .025f
                })
                librarySubtitle = label("THE FILM WORKROOM", 9f, EditorPalette.muted).apply {
                    tag = "library_subtitle"; letterSpacing = .14f; setPadding(0, dp(2), 0, 0)
                }
                addView(librarySubtitle)
            }
            addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f))
            librarySelectButton = button("选择", "library_select") { enterMultiSelect(null) }.apply {
                contentDescription = "多选图库照片"
            }
            addView(librarySelectButton, LinearLayout.LayoutParams(dp(84), dp(58)).apply { marginEnd = dp(4) })
            libraryImportButton = CatalogGlassButton(this@MainActivity, glassEnvironment, true).apply {
                text = "导入"; tag = "library_import"; contentDescription = "导入照片到图库"
                icon(this, "plus", EditorPalette.background)
                setOnClickListener { showImportSourceSheet() }
            }
            addView(libraryImportButton, LinearLayout.LayoutParams(dp(118), dp(58)))
        }
        libraryHeaderSelect = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; clipChildren = false; clipToPadding = false
            setPadding(dp(14), 0, dp(14), 0)
            visibility = View.GONE
            librarySelectDoneButton = button("完成", "library_select_done") { exitMultiSelect() }
            addView(librarySelectDoneButton, LinearLayout.LayoutParams(dp(84), dp(58)))
            librarySelectTitle = label("已选 0 张", 16f, EditorPalette.text).apply {
                tag = "library_select_title"; gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
            addView(librarySelectTitle, LinearLayout.LayoutParams(0, -2, 1f))
            librarySelectAllButton = button("全选", "library_select_all") { toggleSelectAll() }
            addView(librarySelectAllButton, LinearLayout.LayoutParams(dp(96), dp(58)))
        }
        libraryHeader.addView(libraryHeaderNormal, FrameLayout.LayoutParams(-1, -1))
        libraryHeader.addView(libraryHeaderSelect, FrameLayout.LayoutParams(-1, -1))
        libraryContainer.addView(libraryHeader, LinearLayout.LayoutParams(-1, dp(64)))

        libraryClipboardBar = LinearLayout(this).apply {
            tag = "library_clipboard_bar"
            gravity = Gravity.CENTER_VERTICAL
            background = EditorPalette.rounded(0x38352820, dp(12).toFloat(), 0x44D9B780)
            setPadding(dp(12), dp(6), dp(8), dp(6))
            visibility = View.GONE
            libraryClipboardLabel = label("", 11f, EditorPalette.accent).apply {
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            }
            addView(libraryClipboardLabel, LinearLayout.LayoutParams(0, -2, 1f))
            addView(TextView(this@MainActivity).apply {
                text = "清除"; textSize = 11f; setTextColor(EditorPalette.muted)
                setPadding(dp(10), dp(4), dp(10), dp(4))
                setOnClickListener { copiedRecipe = null; refreshLibraryUi() }
            })
        }
        libraryContainer.addView(libraryClipboardBar, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(dp(14), dp(2), dp(14), dp(6))
        })

        val libraryContent = FrameLayout(this).apply { clipChildren = false; clipToPadding = false }
        libraryGrid = GridView(this).apply {
            tag = "library_grid"
            numColumns = if (landscape) 4 else 3
            horizontalSpacing = dp(6)
            verticalSpacing = dp(6)
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            clipToPadding = false
            setPadding(dp(12), dp(6), dp(12), dp(100))
            isVerticalScrollBarEnabled = false
            setOnItemClickListener { _, _, position, _ ->
                val item = libraryPhotos.getOrNull(position) ?: return@setOnItemClickListener
                if (multiSelectMode) {
                    togglePhotoSelection(item.id)
                } else {
                    openLibraryPhoto(item)
                }
            }
            setOnItemLongClickListener { _, _, position, _ ->
                val item = libraryPhotos.getOrNull(position) ?: return@setOnItemLongClickListener false
                if (!multiSelectMode) {
                    enterMultiSelect(item.id)
                    true
                } else {
                    togglePhotoSelection(item.id)
                    true
                }
            }
        }
        libraryAdapter = LibraryGridAdapter(
            context = this,
            photosProvider = { libraryPhotos },
            thumbProvider = { photo -> requestLibraryThumbnail(photo) },
            filmNameProvider = { token -> filmShortName(token) },
            multiSelectProvider = { multiSelectMode },
            selectedIdsProvider = { selectedPhotoIds },
        )
        libraryGrid.adapter = libraryAdapter
        libraryContent.addView(libraryGrid, FrameLayout.LayoutParams(-1, -1))

        libraryEmptyState = LinearLayout(this).apply {
            tag = "library_empty"
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(28), dp(24), dp(28), dp(40))
            addView(label("◎", 34f, EditorPalette.accent).apply { gravity = Gravity.CENTER })
            addView(label("胶片暗房工作台", 20f, EditorPalette.text).apply {
                gravity = Gravity.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(0, dp(12), 0, dp(6))
            })
            addView(label("导入单张或多张照片，独立调色、复制/粘贴设置\n支持 RAW · ProRAW · JPEG · PNG · HEIC", 13f, EditorPalette.muted).apply {
                gravity = Gravity.CENTER; setLineSpacing(dp(5).toFloat(), 1f)
                setPadding(0, 0, 0, dp(24))
            })
            addView(CatalogGlassButton(this@MainActivity, glassEnvironment, true).apply {
                text = "从相册导入照片"; tag = "empty_import_album"
                setOnClickListener { launchImportPhotos(fromFiles = false) }
            }, LinearLayout.LayoutParams(dp(240), dp(64)).apply { bottomMargin = dp(8) })
            addView(button("从文件导入（RAW 等）", "empty_import_files") {
                launchImportPhotos(fromFiles = true)
            }, LinearLayout.LayoutParams(dp(240), dp(60)))
        }
        libraryContent.addView(libraryEmptyState, FrameLayout.LayoutParams(-1, -1))

        libraryMultiActionBar = LinearLayout(this).apply {
            tag = "library_multi_bar"
            gravity = Gravity.CENTER_VERTICAL
            background = EditorPalette.agedSurface()
            elevation = dp(12).toFloat()
            clipChildren = false; clipToPadding = false
            setPadding(dp(12), dp(8), dp(12), dp(10))
            visibility = View.GONE
            libraryPasteButton = button("粘贴设置", "library_paste") { pasteSettingsToSelected() }.apply {
                icon(this, "paste"); maxLines = 1
            }
            addView(libraryPasteButton, LinearLayout.LayoutParams(0, dp(60), 1f).apply { marginEnd = dp(6) })
            libraryBatchExportButton = CatalogGlassButton(this@MainActivity, glassEnvironment, true).apply {
                text = "导出"; tag = "library_export"
                icon(this, "export", EditorPalette.background)
                setOnClickListener { startBatchExportForSelected() }
            }
            addView(libraryBatchExportButton, LinearLayout.LayoutParams(0, dp(60), 1.15f).apply { marginEnd = dp(6) })
            libraryRemoveButton = button("移除", "library_remove") { removeSelectedFromLibrary() }.apply {
                icon(this, "trash"); maxLines = 1
            }
            addView(libraryRemoveButton, LinearLayout.LayoutParams(dp(96), dp(60)))
        }
        libraryContent.addView(libraryMultiActionBar, FrameLayout.LayoutParams(-1, dp(78), Gravity.BOTTOM))
        libraryContainer.addView(libraryContent, LinearLayout.LayoutParams(-1, 0, 1f))

        // ==================== 2. EDITOR SCREEN (Lightroom Loupe View) ====================
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            tag = "editor_screen"
            clipChildren=false;clipToPadding=false
        }
        editorContainer = root
        val header = FrameLayout(this).apply { tag="editor_header";clipChildren=false;clipToPadding=false }
        val headerRow = LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL;clipChildren=false;clipToPadding=false;setPadding(dp(8),0,dp(8),0) }
        editorBackButton = button("", "editor_back_library") { showLibrary() }.apply {
            contentDescription = "返回图库"; icon(this, "back")
        }
        importButton = editorBackButton
        headerRow.addView(editorBackButton, LinearLayout.LayoutParams(dp(70), dp(54)))
        val headerTitleBox = LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER
            isClickable=true; isFocusable=true
            setOnClickListener {
                if (libraryPhotos.size > 1) {
                    filmstripVisible = !filmstripVisible
                    refreshEditorHeaderAndFilmstrip()
                }
            }
            editorHeaderTitle = label("CXO FilmPack",14f,EditorPalette.text).apply {
                typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL);letterSpacing=.015f
                maxLines=1; ellipsize=android.text.TextUtils.TruncateAt.MIDDLE
            }
            addView(editorHeaderTitle)
            editorHeaderSubtitle = label("THE FILM WORKROOM",10f,EditorPalette.muted).apply {
                letterSpacing=.08f; setPadding(0,dp(1),0,0); maxLines=1
            }
            addView(editorHeaderSubtitle)
        }
        headerRow.addView(headerTitleBox,LinearLayout.LayoutParams(0,-2,1f).apply {marginStart=dp(2); marginEnd=dp(2)})
        editorRecipeButton = button("", "editor_recipe_menu") { showRecipeMenuSheet() }.apply {
            contentDescription = "复制、粘贴或同步设置"; icon(this, "more")
        }
        headerRow.addView(editorRecipeButton, LinearLayout.LayoutParams(dp(70), dp(54)))
        exportButton = CatalogGlassButton(this,glassEnvironment,true).apply {
            text="导出";tag="export_photo";contentDescription="保存原尺寸照片"
            setOnClickListener { chooseExportDestination() };icon(this,"export",EditorPalette.background)
        }
        headerRow.addView(exportButton,LinearLayout.LayoutParams(dp(118),dp(54)))
        header.addView(headerRow,FrameLayout.LayoutParams(-1,-1))
        root.addView(header,LinearLayout.LayoutParams(-1,dp(56)))

        val body: ViewGroup=if(landscape) LinearLayout(this).apply {orientation=LinearLayout.HORIZONTAL;clipChildren=false;clipToPadding=false}
            else FrameLayout(this).apply {clipChildren=false;clipToPadding=false}
        root.addView(body,LinearLayout.LayoutParams(-1,0,1f))
        val preview=FrameLayout(this).apply {minimumHeight=dp(120);setBackgroundColor(EditorPalette.photoBackground);tag="photo_canvas"}
        photo=ZoomablePreviewImageView(this).apply {
            contentDescription="照片预览";tag="photo_preview"
            onCompareChanged = { before ->
                if (showOriginal != before) { showOriginal=before;updatePhoto();updateControls() }
            }
            var previousZoom=1f
            onTransformChanged = {
                val changed=kotlin.math.abs(zoomScale-previousZoom)>.001f
                previousZoom=zoomScale
                if(changed && zoomScale>1.01f)setEditorDrawerExpanded(false)
            }
            onSwipePhoto = { delta -> switchAdjacentPhoto(delta) }
        }
        preview.addView(photo,FrameLayout.LayoutParams(-1,-1))
        if (ExperimentalLab.isAvailable) {
            setupExperimentalPreviewOverlays(preview)
        }
        if (DepthLab.enabled) {
            depthButton = label("虚化", 15f, EditorPalette.accent).apply {
                tag = "depth_lab"
                gravity = Gravity.CENTER
                contentDescription = "深度虚化实验"
                isEnabled = false
                background = EditorPalette.rounded(0xDD1B1410.toInt(), dp(22).toFloat(), 0x66D9B780)
                setOnClickListener {
                    val base = original ?: return@setOnClickListener
                    val effect = rendered ?: base
                    if (depthDialog?.isShowing != true && (precisePreviewReady || postSettings.lens != null)) {
                        val film = selectedFilm ?: return@setOnClickListener
                        val engine = processor ?: return@setOnClickListener
                        val uri = sourceUri ?: return@setOnClickListener
                        val settings = grainSettings
                        val metadata = grainPreview
                        val identifiers = grainIdentifiers
                        val input = LensInput(worker, engine, uri, film, intensity, postSettings) {
                            if (!settings.enabled) null else requireNotNull(grainStore).prepare(
                                engine.grainRequest(requireNotNull(metadata), film, settings.resolve(film, identifiers),
                                    settings.format, settings.manualSize, settings.intensity, settings.seed))
                        }
                        depthDialog = DepthLab.show(this@MainActivity, base, effect, input)?.apply {
                            setOnDismissListener { if (depthDialog === this) depthDialog = null }
                        }
                    }
                }
            }
            preview.addView(depthButton, FrameLayout.LayoutParams(dp(78), dp(44), Gravity.TOP or Gravity.END).apply {
                setMargins(0, dp(8), dp(10), 0)
            })
        }
        val hist = HistogramOverlayView(this).apply {
            tag = "editor_histogram"
            visibility = View.GONE
        }
        histogramView = hist
        preview.addView(hist, FrameLayout.LayoutParams(dp(168), dp(58), Gravity.TOP or Gravity.START).apply {
            setMargins(dp(12), dp(8), 0, 0)
        })
        placeholder=label("◎\n\n每一张照片，都有胶片的可能\n\n轻点导入照片\nRAW · JPEG · PNG\nHEIC 视系统支持",15f,EditorPalette.muted).apply {
            gravity=Gravity.CENTER;setLineSpacing(dp(5).toFloat(),1f)
            setOnClickListener { if(editorBackButton.isEnabled) showImportSourceSheet() }
        }
        preview.addView(placeholder,FrameLayout.LayoutParams(-1,-1))

        // Floating filmstrip overlay at bottom of canvas (toggled via header "1 / N ▾")
        editorFilmstripRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        editorFilmstripScroll = HorizontalScrollView(this).apply {
            tag = "editor_filmstrip"
            isHorizontalScrollBarEnabled = false
            background = EditorPalette.rounded(0xCC1B1410.toInt(), dp(12).toFloat(), 0x33D9B780)
            visibility = View.GONE
            addView(editorFilmstripRow, FrameLayout.LayoutParams(-2, -1))
        }
        preview.addView(editorFilmstripScroll, FrameLayout.LayoutParams(-2, dp(50), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            setMargins(dp(12), dp(8), dp(12), dp(10))
        })

        // Keep completion/error feedback visible, below the image and histogram.
        photoInfo = label("", 10f, EditorPalette.muted).apply { maxLines = 1; visibility = View.GONE }
        status = label("", 10f, EditorPalette.text).apply {
            maxLines = 4; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        cancelButton = button("取消", "cancel_processing") { cancelWork() }.apply { textSize = 10f; background = null }
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progressTintList = android.content.res.ColorStateList.valueOf(EditorPalette.accent)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val statusPill = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            tag = "editor_panel_status"
            background = EditorPalette.rounded(0xCC1B1410.toInt(), dp(12).toFloat(), 0x33D9B780)
            setPadding(dp(12), dp(6), dp(8), dp(6))
            visibility = View.GONE
            val row = LinearLayout(this@MainActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(status, LinearLayout.LayoutParams(0, -2, 1f))
                addView(cancelButton, LinearLayout.LayoutParams(dp(64), dp(34)))
            }
            addView(row, LinearLayout.LayoutParams(-1, -2))
            addView(progress, LinearLayout.LayoutParams(-1, dp(3)).apply { topMargin = dp(4) })
        }
        editorStatusOverlay = statusPill
        preview.addView(statusPill, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            setMargins(dp(12), dp(8), dp(12), dp(8))
        })
        statusPill.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val params = editorFilmstripScroll.layoutParams as FrameLayout.LayoutParams
            val margin = if (statusPill.visibility == View.VISIBLE) statusPill.height + dp(16) else dp(10)
            if (params.bottomMargin != margin) {
                params.bottomMargin = margin
                editorFilmstripScroll.layoutParams = params
            }
        }

        if(landscape) body.addView(preview,LinearLayout.LayoutParams(0,-1,1f).apply {marginEnd=dp(12)})
        else body.addView(preview,FrameLayout.LayoutParams(-1,-1))

        // ---- Module 0: Film (compact ~200dp total, aligned to 16dp visual grid) ----
        val filmControls=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL;clipChildren=false;clipToPadding=false
            setPadding(dp(8),dp(2),dp(8),dp(2));tag="editor_tools"
        }
        val filmHeading=LinearLayout(this).apply {gravity=Gravity.CENTER_VERTICAL;clipChildren=false;clipToPadding=false}
        filmButton=button("选择胶片", "choose_film") {showFilmPicker()}.apply {
            textSize=12.5f;maxLines=1;contentDescription="选择胶片，打开搜索列表"
        }
        favoriteButton=button("☆", "favorite_film") {toggleFavorite()}.apply {textSize=18f;contentDescription="收藏当前胶片"}
        filmHeading.addView(filmButton,LinearLayout.LayoutParams(0,dp(54),1f))
        filmHeading.addView(favoriteButton,LinearLayout.LayoutParams(dp(74),dp(54)))
        filmControls.addView(filmHeading)
        filmStrip=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL;setPadding(dp(8),dp(2),dp(8),dp(2));tag="film_strip_items"
            addOnLayoutChangeListener { _,left,top,right,bottom,oldLeft,oldTop,oldRight,oldBottom ->
                if(right-left!=oldRight-oldLeft || bottom-top!=oldBottom-oldTop) {
                    centerSelectedFilm();requestFilmThumbnails()
                }
            }
        }
        filmScroll=HorizontalScrollView(this).apply {
            tag="film_strip";contentDescription="全部胶片缩略图";isHorizontalScrollBarEnabled=false
            clipToPadding=false
            addView(filmStrip,FrameLayout.LayoutParams(-2,-1))
            setOnScrollChangeListener { _,_,_,_,_ ->
                removeCallbacks(thumbnailRefresh);postDelayed(thumbnailRefresh,90)
            }
        }
        filmControls.addView(filmScroll,LinearLayout.LayoutParams(-1,dp(94)).apply {topMargin=dp(2);bottomMargin=dp(2)})
        val intensityRow=LinearLayout(this).apply {
            gravity=Gravity.CENTER_VERTICAL;clipChildren=false;clipToPadding=false
            setPadding(dp(8),0,0,0)
        }
        intensityValue=label("强度 100",11.5f,EditorPalette.muted).apply {
            tag="intensity_value";minWidth=dp(58);gravity=Gravity.CENTER_VERTICAL
        }
        intensitySlider=CatalogGlassSlider(this,glassEnvironment).apply {
            tag="intensity_slider";max=200;keyProgressIncrement=1;progress=intensity
            contentDescription="胶片强度，0 到 200"
            var tracking=false
            setOnSeekBarChangeListener(object:CatalogGlassSlider.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(bar:CatalogGlassSlider?){tracking=true}
                override fun onProgressChanged(bar:CatalogGlassSlider?,value:Int,fromUser:Boolean){
                    intensity=value.coerceIn(0,200);updateIntensityLabel()
                    if(!applyingIntensity && original!=null && !exporting && !choosingDestination)renderPreview(tracking)
                }
                override fun onStopTrackingTouch(bar:CatalogGlassSlider?){
                    tracking=false
                    if(!applyingIntensity) persistActiveRecipe(true)
                    if(original!=null && !exporting && !choosingDestination)renderPreview()
                }
            })
        }
        resetIntensityButton=button("", "reset_intensity") {setIntensity(100,true)}.apply {
            icon(this,"reset");contentDescription="恢复胶片强度100";background=null
        }
        intensityRow.addView(intensityValue,LinearLayout.LayoutParams(dp(58),dp(54)))
        intensityRow.addView(intensitySlider,LinearLayout.LayoutParams(0,dp(54),1f))
        intensityRow.addView(resetIntensityButton,LinearLayout.LayoutParams(dp(74),dp(54)))
        filmControls.addView(intensityRow)
        filmModuleView=filmControls

        // ---- Module 1: Grain (dedicated top-level tool tab) ----
        val grainControls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false
            setPadding(dp(12), dp(6), dp(12), dp(6)); tag = "grain_tools"
            val summary = label("颗粒 · 关闭", 12f, EditorPalette.muted).apply {
                setPadding(dp(6), dp(2), dp(6), dp(8))
            }
            grainSummaryLabel = summary
            addView(summary)
            grainButton = button("颗粒 · 关闭", "grain_settings") { showGrainSettings() }.apply {
                icon(this, "grain"); maxLines = 1
            }
            addView(grainButton, LinearLayout.LayoutParams(-1, dp(54)))
        }
        grainModuleView = grainControls

        // ---- Module 2: Post-processing (Lightroom two-tier horizontal sub-tabs) ----
        val postControls=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL;setPadding(dp(6),dp(2),dp(6),dp(2))
            tag="post_tools";clipChildren=false;clipToPadding=false
            postPanel=createPostSettingsPanel(
                activity = this@MainActivity,
                current = { postSettings },
                environment = glassEnvironment,
                onSectionChanged = {
                    editorDrawer?.post { if (editorDrawerExpanded) setEditorDrawerExpanded(true) }
                },
                onResetAll = {
                    if(!exporting && !choosingDestination && !importingPack) {
                        postSettings = postSettings.copy(development = PostProcessSettings(), edge = EdgeDefectSettings())
                        postSettings.save(preferences)
                        persistActiveRecipe(true);postPanel?.refresh();updateControls()
                        if(original!=null)renderPreview()
                    }
                },
            ) { next, tracking ->
                if(!exporting && !choosingDestination && !importingPack) {
                    postSettings = next.copy(lens = postSettings.lens, experimental = postSettings.experimental)
                    if(!tracking) {
                        postSettings.save(preferences)
                        persistActiveRecipe(true)
                    }
                    if(original!=null)renderPreview(tracking)
                }
            }
            addView(postPanel)
        }
        postModuleView=postControls

        val controls=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL;tag="editor_tools";clipChildren=false;clipToPadding=false
            addView(filmControls);addView(grainControls);addView(postControls)
            if (ExperimentalLab.isAvailable) {
                bokehModuleView = buildBokehModuleView().also { addView(it) }
                portraitModuleView = buildPortraitModuleView().also { addView(it) }
                compositionModuleView = buildCompositionModuleView().also { addView(it) }
                aiModuleView = buildAiModuleView().also { addView(it) }
            }
        }
        val moduleTabBar: View = if (ExperimentalLab.isAvailable) {
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(2), dp(8), dp(4))
                clipChildren = false; clipToPadding = false
            }
            filmModuleButton = button("胶片", "module_film") { onEditorTabClicked(0) }.apply { textSize = 12f }
            grainModuleButton = button("颗粒", "module_grain") { onEditorTabClicked(1) }.apply { textSize = 12f }
            postModuleButton = button("后处理", "module_post") { onEditorTabClicked(2) }.apply { textSize = 12f }
            val bokehBtn = button("虚化", "module_bokeh") { onEditorTabClicked(3) }.apply { textSize = 12f }
            val portraitBtn = button("人像", "module_portrait") { onEditorTabClicked(4) }.apply { textSize = 12f }
            val compBtn = button("构图", "module_composition") { onEditorTabClicked(5) }.apply { textSize = 12f }
            val aiBtn = button("AI", "module_ai") { onEditorTabClicked(6) }.apply { textSize = 12f }
            bokehModuleButton = bokehBtn
            portraitModuleButton = portraitBtn
            compositionModuleButton = compBtn
            aiModuleButton = aiBtn
            listOf(filmModuleButton, grainModuleButton, postModuleButton, bokehBtn, portraitBtn, compBtn, aiBtn).forEach { btn ->
                btn.compactLabel = true
                // Reserve the selected label up front so switching tabs never shifts the row.
                val paint = android.text.TextPaint().apply {
                    textSize = android.util.TypedValue.applyDimension(
                        android.util.TypedValue.COMPLEX_UNIT_SP, btn.textSize, resources.displayMetrics
                    )
                    typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                }
                val labelWidth = kotlin.math.ceil(paint.measureText("● ${btn.text}")).toInt()
                val tabWidth = maxOf(dp(76), ((labelWidth + dp(32)) * 12 + 10) / 11)
                row.addView(btn, LinearLayout.LayoutParams(tabWidth, dp(50)).apply { marginEnd = dp(4) })
            }
            HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                clipChildren = false; clipToPadding = false
                addView(row, FrameLayout.LayoutParams(-2, dp(56)))
            }
        } else {
            LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(2), dp(8), dp(4))
                clipChildren = false; clipToPadding = false
                filmModuleButton = button("胶片", "module_film") { onEditorTabClicked(0) }.apply { textSize = 12.5f }
                grainModuleButton = button("颗粒", "module_grain") { onEditorTabClicked(1) }.apply { textSize = 12.5f }
                postModuleButton = button("后处理", "module_post") { onEditorTabClicked(2) }.apply { textSize = 12.5f }
                addView(filmModuleButton, LinearLayout.LayoutParams(0, dp(50), 1f).apply { marginEnd = dp(4) })
                addView(grainModuleButton, LinearLayout.LayoutParams(0, dp(50), 1f).apply { marginEnd = dp(4) })
                addView(postModuleButton, LinearLayout.LayoutParams(0, dp(50), 1f))
            }
        }
        switchEditorModule(editorModule)
        val dockScroll=SliderAxisScrollView(this).apply {
            isFillViewport=false;isVerticalScrollBarEnabled=false;tag="editor_drawer_scroll"
            addOnLayoutChangeListener { view,_,_,_,_,_,_,_,_ ->
                view.clipBounds=android.graphics.Rect(0,0,view.width,view.height)
            }
            addView(controls,FrameLayout.LayoutParams(-1,-2))
        }
        if(landscape) {
            val sideDock = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false
                background = EditorPalette.agedSurface()
                addView(dockScroll, LinearLayout.LayoutParams(-1, 0, 1f))
                addView(moduleTabBar, LinearLayout.LayoutParams(-1, dp(56)))
            }
            body.addView(sideDock,LinearLayout.LayoutParams(dp(340),-1))
        } else {
            val drawer=FrameLayout(this).apply {
                tag="editor_drawer";clipChildren=false;clipToPadding=false
                background=EditorPalette.agedSurface()
                addOnLayoutChangeListener { view,_,_,_,_,_,_,_,_ ->
                    view.clipBounds=android.graphics.Rect(0,0,view.width,view.height)
                }
                elevation=dp(12).toFloat()
            }
            val drawerContent=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;clipChildren=false;clipToPadding=false}
            val drawerHandle=LinearLayout(this).apply {
                orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER;tag="editor_drawer_handle"
                setPadding(dp(16),dp(8),dp(16),dp(6));isClickable=true;isFocusable=true
            }
            drawerHandle.addView(View(this).apply {setBackground(EditorPalette.rounded(EditorPalette.muted,dp(2).toFloat()))},LinearLayout.LayoutParams(dp(34),dp(4)))
            editorDrawerTitle = null
            drawerContent.addView(drawerHandle,LinearLayout.LayoutParams(-1,dp(20)))
            dockScroll.visibility=View.GONE
            drawerContent.addView(dockScroll,LinearLayout.LayoutParams(-1,0,1f))
            drawerContent.addView(moduleTabBar, LinearLayout.LayoutParams(-1, dp(56)))
            drawer.addView(drawerContent,FrameLayout.LayoutParams(-1,-1))
            val minHeight=dp(76)
            var dragStartY=0f;var dragStartHeight=minHeight;var dragged=false
            fun maxDrawerHeight()=expandedDrawerHeight(drawer)
            fun resize(height:Int) {
                val clamped=height.coerceIn(minHeight,maxDrawerHeight())
                drawer.layoutParams=drawer.layoutParams.apply {this.height=clamped}
                dockScroll.visibility=if(clamped>minHeight+dp(12))View.VISIBLE else View.GONE
                editorDrawerExpanded=clamped>minHeight+dp(12)
            }
            fun settle(expanded:Boolean,animate:Boolean=true) {
                drawerAnimator?.cancel()
                val from=drawer.height.coerceAtLeast(minHeight)
                val target=if(expanded)maxDrawerHeight() else minHeight
                editorDrawerExpanded=expanded
                if(!expanded) dockScroll.visibility=View.GONE else dockScroll.visibility=View.VISIBLE
                if(!animate || from==target) {resize(target);return}
                drawerAnimator=ValueAnimator.ofInt(from,target).apply {
                    duration=220;interpolator=DecelerateInterpolator()
                    addUpdateListener { resize(it.animatedValue as Int) }
                    start()
                }
            }
            fun handleTouch(view:View,event:android.view.MotionEvent):Boolean {
                when(event.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        drawerAnimator?.cancel();dragStartY=event.rawY;dragStartHeight=drawer.height.coerceAtLeast(minHeight);dragged=false;return true
                    }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        val dy=event.rawY-dragStartY
                        if(kotlin.math.abs(dy)>dp(6))dragged=true
                        if(dragged)resize((dragStartHeight-dy).toInt())
                        return true
                    }
                    android.view.MotionEvent.ACTION_UP -> {
                        if(dragged) settle(drawer.height>minHeight+(maxDrawerHeight()-minHeight)/2)
                        else view.performClick()
                        return true
                    }
                    android.view.MotionEvent.ACTION_CANCEL -> {settle(editorDrawerExpanded);return true}
                }
                return true
            }
            drawerHandle.setOnTouchListener(::handleTouch)
            drawerHandle.setOnClickListener { settle(!editorDrawerExpanded) }
            body.addView(drawer,FrameLayout.LayoutParams(-1,minHeight,Gravity.BOTTOM))
            editorDrawer=drawer
            fun syncPreviewViewport() {
                val params=preview.layoutParams as FrameLayout.LayoutParams
                val bottom=drawer.height.coerceAtLeast(minHeight)
                if(params.bottomMargin!=bottom) {
                    params.bottomMargin=bottom
                    preview.layoutParams=params
                }
            }
            drawer.addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ -> syncPreviewViewport() }
            preview.post { syncPreviewViewport() }
        }

        container.addView(libraryContainer, FrameLayout.LayoutParams(-1, -1))
        container.addView(editorContainer, FrameLayout.LayoutParams(-1, -1))
        if (ExperimentalLab.isAvailable) {
            compositionSheetHost = FrameLayout(this).apply {
                visibility = View.GONE
                elevation = dp(18).toFloat()
            }
            container.addView(compositionSheetHost, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        }
        setContentView(catalogWindow(this, glassEnvironment, container))
        container.requestApplyInsets()
        updateScreenVisibility()
        updateIntensityLabel()
        refreshLibraryUi()
    }

    private fun onEditorTabClicked(module: Int) {
        if (editorModule == module && editorDrawer != null) {
            setEditorDrawerExpanded(!editorDrawerExpanded)
        } else {
            switchEditorModule(module)
            setEditorDrawerExpanded(true)
        }
    }

    private fun switchEditorModule(module:Int) {
        editorModule=module
        if (module == 0) filmScroll.post { requestFilmThumbnails() } else thumbnailViewport.incrementAndGet()
        filmModuleView?.visibility=if(module==0)View.VISIBLE else View.GONE
        grainModuleView?.visibility=if(module==1)View.VISIBLE else View.GONE
        postModuleView?.visibility=if(module==2)View.VISIBLE else View.GONE
        bokehModuleView?.visibility=if(module==3)View.VISIBLE else View.GONE
        portraitModuleView?.visibility=if(module==4)View.VISIBLE else View.GONE
        compositionModuleView?.visibility=if(module==5)View.VISIBLE else View.GONE
        aiModuleView?.visibility=if(module==6)View.VISIBLE else View.GONE
        filmModuleButton.text=if(module==0)"● 胶片" else "胶片"
        grainModuleButton.text=if(module==1)"● 颗粒" else "颗粒"
        postModuleButton.text=if(module==2)"● 后处理" else "后处理"
        bokehModuleButton?.text=if(module==3)"● 虚化" else "虚化"
        portraitModuleButton?.text=if(module==4)"● 人像" else "人像"
        compositionModuleButton?.text=if(module==5)"● 构图" else "构图"
        aiModuleButton?.text=if(module==6)"● AI" else "AI"
        if (ExperimentalLab.isAvailable) {
            when (module) {
                3 -> refreshBokehUi?.invoke()
                4 -> refreshPortraitUi?.invoke()
                5 -> refreshCompositionUi?.invoke()
                6 -> refreshAiUi?.invoke()
            }
            syncCanvasOverlayState()
        }
        updateHistogramVisibility()
        editorDrawer?.post {if(editorDrawerExpanded)setEditorDrawerExpanded(true)}
    }

    private fun switchAdjacentPhoto(delta: Int) {
        if (libraryPhotos.size <= 1 || destroyed || exporting || choosingDestination || importingPack || processor == null) return
        val currentIdx = libraryPhotos.indexOfFirst { it.id == activePhotoId }
        if (currentIdx < 0) return
        val targetIdx = currentIdx + delta
        if (targetIdx !in libraryPhotos.indices) {
            Toast.makeText(this, if (delta < 0) "已是第一张照片" else "已是最后一张照片", Toast.LENGTH_SHORT).show()
            return
        }
        persistActiveRecipe(markEdited = false)
        openLibraryPhoto(libraryPhotos[targetIdx])
    }

    private fun updateHistogramVisibility() {
        val view = histogramView ?: return
        val activeBitmap = if (showOriginal || rendered == null) original else rendered
        val shouldShow = (histogramUserEnabled || editorModule == 2) && activeBitmap != null
        view.visibility = if (shouldShow) View.VISIBLE else View.GONE
        if (shouldShow && activeBitmap != null) {
            val gen = histogramGeneration.incrementAndGet()
            histogramExecutor.execute {
                if (destroyed || gen != histogramGeneration.get()) return@execute
                val computed = runCatching { HistogramOverlayView.compute(activeBitmap) }.getOrNull()
                runOnUiThread {
                    if (!destroyed && gen == histogramGeneration.get()) {
                        histogramView?.setData(computed)
                    }
                }
            }
        }
    }

    private fun showPostSettings(section:String) {
        if(exporting || choosingDestination || importingPack)return
        exportSettingsDialog?.dismiss()
        postDialog?.dismiss()
        val environment=CatalogGlassEnvironment().apply {bitmap=glassEnvironment.bitmap}
        val dialog=createPostSettingsDialog(this,postSettings,section,environment) { next ->
            postSettings=next.copy(lens=postSettings.lens);next.save(preferences);persistActiveRecipe(true);updateControls()
            if(original!=null)renderPreview()
        }
        postDialog=dialog
        dialog.setOnDismissListener {postDialog=null}
        attachDialogOwners(dialog);dialog.show();styleSheet(dialog)
    }

    private fun icon(button:CatalogGlassButton,kind:String,color:Int=EditorPalette.text) {
        button.iconKind=kind;button.setTextColor(color)
    }
    private fun label(text:String,size:Float,color:Int)=TextView(this).apply {this.text=text;textSize=size;setTextColor(color)}
    private fun button(text:String,identifier:String,environment:CatalogGlassEnvironment=glassEnvironment,action:()->Unit)=CatalogGlassButton(this,environment).apply {
        this.text=text;tag=identifier;setOnClickListener {action()}
    }
    private fun dp(value:Int)=(value*resources.displayMetrics.density+.5f).toInt()

    /** Fit tools without a weighted empty region; scroll on short screens. */
    private fun expandedDrawerHeight(drawer: FrameLayout): Int {
        val body=drawer.parent as? View ?: return dp(76)
        val inner=drawer.getChildAt(0) as ViewGroup
        val scroll=inner.getChildAt(1) as ViewGroup
        val tools=scroll.getChildAt(0)
        val width=drawer.width.takeIf { it>0 } ?: body.width
        tools.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED))
        val contentHeight=dp(76)+tools.measuredHeight
        return minOf(contentHeight,(body.height*.58f).toInt()).coerceAtLeast(dp(76))
    }

    private fun setEditorDrawerExpanded(expanded:Boolean) {
        val drawer=editorDrawer ?: return
        val inner=drawer.getChildAt(0) as? ViewGroup ?: return
        val scroll=inner.getChildAt(1) ?: return
        val minimum=dp(76)
        val maximum=expandedDrawerHeight(drawer)
        val target=if(expanded)maximum else minimum
        if(editorDrawerExpanded==expanded && (drawer.height==target || drawerAnimator?.isRunning==true))return
        drawerAnimator?.cancel()
        editorDrawerExpanded=expanded
        scroll.visibility=if(expanded)View.VISIBLE else View.GONE
        val start=drawer.height.coerceAtLeast(minimum)
        if(start==target) {
            drawer.layoutParams=drawer.layoutParams.apply {height=target}
            return
        }
        drawerAnimator=ValueAnimator.ofInt(start,target).apply {
            duration=220;interpolator=DecelerateInterpolator()
            addUpdateListener { value ->
                drawer.layoutParams=drawer.layoutParams.apply {height=value.animatedValue as Int}
            }
            start()
        }
    }

    private fun toggleFavorite() {
        val token=selectedFilm?.token ?: return
        val favorites=preferences.getStringSet("film.favorites",emptySet()).orEmpty().toMutableSet()
        if(!favorites.add(token))favorites.remove(token)
        preferences.edit().putStringSet("film.favorites",favorites).apply()
        updateControls()
        requestFilmThumbnails()
    }

    private fun updateFilmStrip() {
        if(!::filmStrip.isInitialized)return
        val favorites=preferences.getStringSet("film.favorites",emptySet()).orEmpty()
        val tokens=films.map {it.token}
        if(tokens!=stripTokens) {
            stripTokens=tokens;filmStrip.removeAllViews();filmCards.clear()
            for((index,film) in films.withIndex()) {
                val token=film.token
                val card=FilmCard(this,token,film.name,listOf(EditorPalette.accent,0xFFB7B08A.toInt(),0xFFC69D85.toInt())[index%3])
                card.tag="film_card_$token"
                card.thumbnail.setImageBitmap(thumbnailCache[token]);card.setOnClickListener {
                    if(filmButton.isEnabled && selectedFilm?.token!=token) {
                        selectedFilm=film
                        persistActiveRecipe(true)
                        if(original!=null)renderPreview() else updateControls()
                    }
                }
                filmCards[token]=card
                filmStrip.addView(card,LinearLayout.LayoutParams(dp(100),-1).apply {marginEnd=dp(8)})
            }
        }
        filmCards.forEach {(token,card)->card.markSelected(token==selectedFilm?.token);card.isEnabled=filmButton.isEnabled;card.alpha=if(filmButton.isEnabled)1f else .4f}
        favoriteButton.text=if(selectedFilm?.token in favorites)"★" else "☆"
        favoriteButton.setTextColor(if(selectedFilm?.token in favorites)EditorPalette.accent else EditorPalette.muted)
        favoriteButton.isEnabled=filmButton.isEnabled
        val selection=selectedFilm?.token
        if(stripSelectionToken!=selection) {
            stripSelectionToken=selection
            filmScroll.post {
                if(!destroyed && stripSelectionToken==selection) {
                    centerSelectedFilm();requestFilmThumbnails()
                }
            }
        }
    }

    private fun centerSelectedFilm() {
        filmCards[selectedFilm?.token]?.let { card ->
            if(card.width>0 && filmScroll.width>0) {
                val target=(card.left-(filmScroll.width-card.width)/2).coerceAtLeast(0)
                filmScroll.smoothScrollTo(target,0)
            }
        }
    }

    private fun warmPreviewIfIdle() {
        val engine = processor ?: return
        val image = imageGeneration.get()
        val ticket = previewGeneration.get()
        if (destroyed || !inEditor || loading || rendering || exporting) return
        worker.execute {
            engine.previewDevelopment.warmUp {
                destroyed || imageGeneration.get() != image || previewGeneration.get() != ticket
            }
        }
    }

    /** All films are browsable, but numerical thumbnails are rendered only near the viewport.
     * One batch on the existing serial worker; newer edits/exports preempt it. No grain. */
    private fun requestFilmThumbnails() {
        if(destroyed || !::filmScroll.isInitialized || editorModule != 0 || !inEditor)return
        val left=filmScroll.scrollX-dp(108)
        val right=filmScroll.scrollX+filmScroll.width+dp(108)
        val wanted=filmCards.filterValues {it.right>left && it.left<right}.keys.toList()
        if(wanted!=thumbnailWantedTokens) {
            thumbnailWantedTokens=wanted;thumbnailViewport.incrementAndGet()
        }
        if(thumbnailTaskRunning || loading || rendering || exporting || choosingDestination || importingPack)return
        val source=original ?: return;val engine=processor ?: return;val uri=sourceUri
        val generation=imageGeneration.get();val preview=previewGeneration.get();val viewport=thumbnailViewport.get()
        val needed=wanted.filter {it !in thumbnailCache && it !in thumbnailUnavailable}.mapNotNull {t->films.firstOrNull {it.token==t}}
        if(needed.isEmpty())return
        thumbnailTaskRunning=true
        worker.execute {
            val cancelled={destroyed || generation!=imageGeneration.get() || preview!=previewGeneration.get() || viewport!=thumbnailViewport.get()}
            var small:Bitmap?=null
            try {
                if(!cancelled()) {
                    val scale=144f/maxOf(source.width,source.height)
                    val input=Bitmap.createScaledBitmap(source,maxOf(1,(source.width*scale).toInt()),maxOf(1,(source.height*scale).toInt()),true)
                    small=input
                    for(film in needed) {
                        if(cancelled())break
                        val result=runCatching {engine.render(input,film,{},cancelled,intensity=100,rawUri=uri)}
                        val bitmap=result.getOrNull()
                        if(bitmap!=null)runOnUiThread {
                            if(!destroyed && generation==imageGeneration.get()) {
                                thumbnailCache[film.token]=bitmap;filmCards[film.token]?.thumbnail?.setImageBitmap(bitmap)
                            } else bitmap.recycle()
                        } else if(!cancelled())runOnUiThread {
                            if(generation==imageGeneration.get())thumbnailUnavailable.add(film.token)
                        }
                    }
                }
            } finally {
                small?.let {if(it!==source)it.recycle()}
                runOnUiThread {
                    thumbnailTaskRunning=false
                    if(!destroyed)requestFilmThumbnails()
                }
            }
        }
    }

    override fun onConfigurationChanged(newConfig:Configuration) {
        super.onConfigurationChanged(newConfig)
        depthDialog?.dismiss()
        val message=status.text
        postDialog?.dismiss();filmInfoDialog?.dismiss();filmDialog?.dismiss();grainDialog?.dismiss()
        batchResultDialog?.dismiss();importSourceDialog?.dismiss();recipeMenuDialog?.dismiss();copyMaskDialog?.dismiss()
        if (!batchExporting) batchProgressDialog?.dismiss()
        buildUi();status.text=message;updatePhoto();updateControls();refreshEditorHeaderAndFilmstrip()
    }

    private fun choosePhoto() {
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                // Several document providers label RW2 as application/octet-stream.
                // Decode validates the actual header; do not hide RAW behind image/*.
                type = "*/*"
                addCategory(Intent.CATEGORY_OPENABLE)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            }, REQUEST_PHOTO)
        } catch (_: Exception) {
            status.text = "无法打开照片选择器，请稍后重试。"
        }
    }

    /** Also accepts an app-owned fixture URI for instrumentation without driving a system picker. */
    fun loadPhoto(uri: Uri) {
        if (libraryLoadFailure != null) { showLibraryRecovery(); return }
        if (destroyed || exporting || choosingDestination || importingPack || processor == null) return
        val existing = libraryPhotos.firstOrNull { it.uriString == uri.toString() }
        val entry = if (existing != null) {
            existing
        } else {
            val created = libraryStore.createEntry(uri, currentRecipe().copy(post=postSettings.copy(lens=null)))
            libraryPhotos.add(0, created)
            saveLibrary()
            refreshLibraryUi()
            created
        }
        activePhotoId = entry.id
        applyRecipeToEditorState(entry.recipe)
        inEditor = true
        updateScreenVisibility()
        refreshEditorHeaderAndFilmstrip()
        loadPhotoInternal(uri)
    }

    private fun openLibraryPhoto(item: LibraryPhoto) {
        if (destroyed || exporting || choosingDestination || importingPack || processor == null) return
        activePhotoId = item.id
        applyRecipeToEditorState(item.recipe)
        inEditor = true
        updateScreenVisibility()
        refreshEditorHeaderAndFilmstrip()
        editorDrawer?.post { if (!destroyed) setEditorDrawerExpanded(true) }
        loadPhotoInternal(item.uri)
    }

    private fun applyRecipeToEditorState(recipe: PhotoRecipe) {
        if (ExperimentalLab.isAvailable && inCompositionMode) {
            exitCompositionMode(commit = false, persist = false)
        }
        selectedFilm = filmForToken(recipe.filmToken)
        applyingIntensity = true
        intensity = recipe.intensity.coerceIn(0, 200)
        updateIntensityLabel()
        applyingIntensity = false
        grainSettings = recipe.grain
        postSettings = recipe.post
        postPanel?.refresh()
        if (ExperimentalLab.isAvailable) {
            cachedPerspectivePose = null
            refreshBokehUi?.invoke()
            refreshPortraitUi?.invoke()
            refreshCompositionUi?.invoke()
            refreshAiUi?.invoke()
            syncCanvasOverlayState()
        }
        updateControls()
    }

    internal fun commitLens(value: LensRecipe?) {
        postSettings = postSettings.copy(lens=value)
        if (ExperimentalLab.isAvailable) {
            refreshBokehUi?.invoke()
            syncCanvasOverlayState()
        }
        persistActiveRecipe()
        renderPreview()
    }

    private fun currentRecipe(): PhotoRecipe = PhotoRecipe(
        filmToken = selectedFilm?.token ?: defaultFilm()?.token ?: "",
        intensity = intensity,
        grain = grainSettings,
        post = postSettings,
    )

    private fun persistActiveRecipe(markEdited: Boolean = true): Boolean {
        val id = activePhotoId ?: return true
        val index = libraryPhotos.indexOfFirst { it.id == id }
        if (index < 0) return true
        val existing = libraryPhotos[index]
        libraryPhotos[index] = existing.copy(
            recipe = currentRecipe().copy(grain = grainBeforeDialog ?: grainSettings),
            edited = existing.edited || markEdited,
        )
        val saved = saveLibrary()
        libraryAdapter?.notifyDataSetChanged()
        refreshEditorFilmstrip()
        return saved
    }

    /** Preserve edits in memory if storage fails and expose a retry from the library header. */
    private fun saveLibrary(): Boolean {
        return try {
            val hadFailure = librarySaveFailure != null
            libraryStore.save(libraryPhotos.toList())
            librarySaveFailure = null
            if (hadFailure) {
                if (::status.isInitialized && status.text.startsWith("图库保存失败：")) status.text = "设置已保存"
                if (::librarySubtitle.isInitialized) refreshLibraryUi()
            }
            true
        } catch (failure: Exception) {
            val reason = failure.message ?: "请检查可用存储空间"
            val firstFailure = librarySaveFailure != reason
            librarySaveFailure = reason
            if (::status.isInitialized) status.text = "图库保存失败：$reason。当前设置仍在内存中，请重试。"
            if (::librarySubtitle.isInitialized) refreshLibraryUi()
            if (firstFailure && !destroyed) Toast.makeText(this, "图库保存失败，设置尚未保存", Toast.LENGTH_LONG).show()
            false
        }
    }

    private fun showLibraryRecovery() {
        if (destroyed || libraryRecoveryDialog?.isShowing == true) return
        val reason = libraryLoadFailure ?: return
        val builder = AlertDialog.Builder(this).setTitle("无法读取图库")
            .setMessage("$reason\n\n原始照片不受影响。可重试读取；恢复前不会覆盖现有图库。")
            .setPositiveButton("重试读取") { _, _ ->
                libraryRecoveryDialog = null
                try {
                    val restored = libraryStore.load()
                    libraryPhotos.clear(); libraryPhotos.addAll(restored)
                    libraryLoadFailure = null; librarySaveFailure = null
                    refreshLibraryUi()
                    libraryStore.takeLoadWarning()?.let {
                        Toast.makeText(this, it, Toast.LENGTH_LONG).show()
                    }
                } catch (failure: Exception) {
                    libraryLoadFailure = failure.message ?: "无法读取图库"
                    showLibraryRecovery()
                }
            }.setNegativeButton("稍后处理", null)
        if (libraryStore.canResetAfterLoadFailure()) {
            builder.setNeutralButton("新建图库") { _, _ ->
                libraryRecoveryDialog = null
                libraryRecoveryDialog = AlertDialog.Builder(this).setTitle("保留备份并新建图库？")
                    .setMessage("损坏索引已独立保留。新图库需要重新导入照片，旧配方暂时无法恢复；原图和已导出照片保留。")
                    .setPositiveButton("新建图库") { _, _ ->
                        try {
                            libraryStore.resetAfterLoadFailure()
                            libraryPhotos.clear(); libraryLoadFailure = null; librarySaveFailure = null
                            refreshLibraryUi()
                        } catch (failure: Exception) {
                            libraryLoadFailure = failure.message ?: "无法新建图库"
                            Toast.makeText(this, libraryLoadFailure, Toast.LENGTH_LONG).show()
                        }
                    }.setNegativeButton("取消", null).create().also { it.show() }
            }
        }
        libraryRecoveryDialog = builder.create().also { it.show() }
    }

    private fun showLibrary() {
        if (exporting) return
        persistActiveRecipe(markEdited = false)
        inEditor = false
        updateScreenVisibility()
        refreshLibraryUi()
    }

    private fun updateScreenVisibility() {
        if (!::libraryContainer.isInitialized || !::editorContainer.isInitialized) return
        libraryContainer.visibility = if (inEditor) View.GONE else View.VISIBLE
        editorContainer.visibility = if (inEditor) View.VISIBLE else View.GONE
    }

    private fun refreshLibraryUi() {
        if (!::libraryContainer.isInitialized) return
        val count = libraryPhotos.size
        librarySubtitle.text = libraryLoadFailure?.let { "图库读取失败 · 点此重试" }
            ?: librarySaveFailure?.let { "设置尚未保存 · 点此重试" }
            ?: startupFailure?.let { "资源准备失败 · 点此查看与重试" }
            ?: if (count == 0) "THE FILM WORKROOM" else "图库 · $count 张照片"
        librarySubtitle.setOnClickListener {
            if (libraryLoadFailure != null) showLibraryRecovery() else if (librarySaveFailure != null) saveLibrary()
            else startupFailure?.let { reason ->
                AlertDialog.Builder(this).setTitle("资源准备失败").setMessage(reason)
                    .setPositiveButton("重新加载") { _, _ -> recreate() }
                    .setNegativeButton("取消", null).show()
            }
        }
        libraryEmptyState.visibility = if (count == 0) View.VISIBLE else View.GONE
        libraryGrid.visibility = if (count == 0) View.GONE else View.VISIBLE
        librarySelectButton.isEnabled = count > 0 && !exporting && !choosingDestination && !importingPack
        libraryImportButton.isEnabled = processor != null && !exporting && !choosingDestination && !importingPack

        if (multiSelectMode && count == 0) {
            multiSelectMode = false
            selectedPhotoIds.clear()
        }
        libraryHeaderNormal.visibility = if (multiSelectMode) View.GONE else View.VISIBLE
        libraryHeaderSelect.visibility = if (multiSelectMode) View.VISIBLE else View.GONE
        libraryMultiActionBar.visibility = if (multiSelectMode) View.VISIBLE else View.GONE

        if (multiSelectMode) {
            val selectedCount = selectedPhotoIds.size
            librarySelectTitle.text = "已选 $selectedCount / $count 张"
            librarySelectAllButton.text = if (selectedCount == count && count > 0) "取消全选" else "全选"
            val locked = exporting || choosingDestination || importingPack
            libraryPasteButton.isEnabled = !locked && selectedCount > 0 && copiedRecipe != null
            libraryBatchExportButton.isEnabled = !locked && selectedCount > 0 && processor != null
            libraryBatchExportButton.text = if (selectedCount > 0) "导出 ($selectedCount)" else "导出"
            libraryRemoveButton.isEnabled = !locked && selectedCount > 0
        }

        val clip = copiedRecipe
        if (clip != null) {
            val name = filmShortName(clip.filmToken) ?: "胶片"
            libraryClipboardLabel.text = "已复制设置 · ${clip.summary(name)}"
            libraryClipboardBar.visibility = View.VISIBLE
        } else {
            libraryClipboardBar.visibility = View.GONE
        }
        libraryAdapter?.notifyDataSetChanged()
    }

    private fun refreshEditorHeaderAndFilmstrip() {
        if (!::editorHeaderTitle.isInitialized) return
        val idx = libraryPhotos.indexOfFirst { it.id == activePhotoId }
        val active = libraryPhotos.getOrNull(idx)
        editorHeaderTitle.text = active?.displayName ?: "CXO FilmPack"
        editorHeaderSubtitle.text = if (active != null && libraryPhotos.size > 1) {
            val arrow = if (filmstripVisible) "▴" else "▾"
            "${idx + 1} / ${libraryPhotos.size}${if (active.isRaw) " · RAW" else ""}  $arrow"
        } else if (active != null && active.isRaw) {
            "RAW · THE FILM WORKROOM"
        } else {
            "THE FILM WORKROOM"
        }
        refreshEditorFilmstrip()
    }

    private fun refreshEditorFilmstrip() {
        if (!::editorFilmstripScroll.isInitialized) return
        if (libraryPhotos.size <= 1 || !filmstripVisible) {
            editorFilmstripScroll.visibility = View.GONE
            return
        }
        editorFilmstripScroll.visibility = View.VISIBLE
        editorFilmstripRow.removeAllViews()
        var activeView: View? = null
        for (item in libraryPhotos) {
            val tile = EditorFilmstripTile(this)
            val isActive = item.id == activePhotoId
            tile.bind(item, requestLibraryThumbnail(item), isActive)
            tile.setOnClickListener {
                if (item.id != activePhotoId && !exporting && !choosingDestination && !importingPack) {
                    openLibraryPhoto(item)
                }
            }
            editorFilmstripRow.addView(tile, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(6) })
            if (isActive) activeView = tile
        }
        activeView?.let { target ->
            editorFilmstripScroll.post {
                val x = (target.left - (editorFilmstripScroll.width - target.width) / 2).coerceAtLeast(0)
                editorFilmstripScroll.smoothScrollTo(x, 0)
            }
        }
    }

    private fun requestLibraryThumbnail(photo: LibraryPhoto): Bitmap? {
        libraryThumbs[photo.id]?.let { return it }
        if (libraryThumbLoading.add(photo.id)) {
            thumbExecutor.execute {
                val bmp = runCatching {
                    libraryStore.loadOrBuildThumbnail(photo) { destroyed || Thread.currentThread().isInterrupted }
                }.getOrNull()
                runOnUiThread {
                    libraryThumbLoading.remove(photo.id)
                    if (!destroyed && bmp != null && libraryPhotos.any { it.id == photo.id }) {
                        libraryThumbs[photo.id] = bmp
                        libraryAdapter?.notifyDataSetChanged()
                        if (inEditor && libraryPhotos.size > 1) refreshEditorFilmstrip()
                    } else bmp?.recycle()
                }
            }
        }
        return null
    }

    private fun enterMultiSelect(initialId: String?) {
        if (libraryPhotos.isEmpty() || exporting || choosingDestination) return
        multiSelectMode = true
        selectedPhotoIds.clear()
        if (initialId != null) selectedPhotoIds.add(initialId)
        refreshLibraryUi()
    }

    private fun exitMultiSelect() {
        multiSelectMode = false
        selectedPhotoIds.clear()
        refreshLibraryUi()
    }

    private fun togglePhotoSelection(id: String) {
        if (!selectedPhotoIds.add(id)) selectedPhotoIds.remove(id)
        refreshLibraryUi()
    }

    private fun toggleSelectAll() {
        if (selectedPhotoIds.size == libraryPhotos.size) {
            selectedPhotoIds.clear()
        } else {
            selectedPhotoIds.clear()
            libraryPhotos.forEach { selectedPhotoIds.add(it.id) }
        }
        refreshLibraryUi()
    }

    private fun pasteSettingsToSelected() {
        val clip = copiedRecipe ?: return
        if (selectedPhotoIds.isEmpty()) return
        var applied = 0
        for (i in libraryPhotos.indices) {
            val item = libraryPhotos[i]
            if (item.id in selectedPhotoIds) {
                libraryPhotos[i] = item.copy(
                    recipe = copiedMask.apply(clip, item.recipe),
                    edited = true,
                )
                applied++
            }
        }
        // The retained editor also saves onPause. Keep it in step with a
        // library paste so it cannot overwrite the newly committed recipe.
        if (activePhotoId in selectedPhotoIds) {
            libraryPhotos.firstOrNull { it.id == activePhotoId }?.let { applyRecipeToEditorState(it.recipe) }
        }
        val saved = saveLibrary()
        exitMultiSelect()
        if (saved) Toast.makeText(this, "已将设置粘贴到 $applied 张照片", Toast.LENGTH_SHORT).show()
    }

    private fun removeSelectedFromLibrary() {
        if (selectedPhotoIds.isEmpty()) return
        val toRemove = selectedPhotoIds.toSet()
        val removed = libraryPhotos.filter { it.id in toRemove }.map { it.uri }
        previewIO.execute { removed.forEach { diskPreviews.remove(it) } }
        libraryPhotos.removeAll { it.id in toRemove }
        for (id in toRemove) {
            libraryThumbs.remove(id)?.recycle()
            libraryStore.deleteThumbnail(id)
            if (activePhotoId == id) {
                activePhotoId = null
                sourceUri = null
                original = null
                rendered = null
            }
        }
        val saved = saveLibrary()
        exitMultiSelect()
        if (saved) Toast.makeText(this, "已从工作台移除 ${toRemove.size} 张照片（原图保留）", Toast.LENGTH_SHORT).show()
    }

    private fun startBatchExportForSelected() {
        val targets = libraryPhotos.filter { it.id in selectedPhotoIds }
        if (targets.isEmpty() || processor == null || exporting || choosingDestination || importingPack) return
        pendingExportTargetPhotos = targets
        val sampleFilm = filmForToken(targets.first().recipe.filmToken) ?: defaultFilm() ?: return
        choosingDestination = true
        updateControls()
        showExportOptions(sampleFilm, batch = true)
    }

    private fun loadPhotoInternal(uri: Uri, prepareGrain: Boolean = false) {
        val engine = processor ?: return
        // Changing the preview grid is not a new library selection. Keep the
        // current (possibly uncommitted) recipe and the already decoded RAW.
        val sameSource = prepareGrain && uri == sourceUri && original != null
        val generation = imageGeneration.incrementAndGet()
        previewGeneration.incrementAndGet()
        previewBarrier.incrementAndGet();pendingPreview=null;previewInteraction=false
        cancelDebouncedPreview()
        if (ExperimentalLab.isAvailable) {
            cachedPerspectivePose = null
            diagnosticBanner?.text = ""
            diagnosticBanner?.visibility = View.GONE
            if (inCompositionMode) exitCompositionMode(commit = false)
        }
        thumbnailCache.clear();thumbnailUnavailable.clear();thumbnailViewport.incrementAndGet();filmCards.values.forEach {it.thumbnail.setImageDrawable(null)}
        photo.resetZoom()
        sourceUri = uri
        original = null
        rendered = null
        grainPreview = null
        val recipe = currentRecipe()
        precisePreviewReady = false
        val useGrain = grainSettings.enabled
        showOriginal = false
        loading = true
        rendering = false
        updatePhoto()
        status.text = "正在读取照片…"
        updateControls()
        worker.execute {
            try {
                val cancelled = { destroyed || generation != imageGeneration.get() }
                previewBaseCache.close()
                if (!sameSource) engine.beginImport()
                if (cancelled()) return@execute
                val cached = diskPreviews.read(uri, recipe)
                if (cached != null) runOnUiThread {
                    if (!cancelled() && recipe == currentRecipe() && !inCompositionMode) {
                        rendered = cached
                        updatePhoto()
                        status.text = "已恢复预览 · 正在读取原片…"
                    } else cached.recycle()
                }
                val metadata = when {
                    !useGrain -> null
                    sameSource -> engine.grainPreviewForCurrentSource(uri, cancelled)
                    else -> engine.decodeGrainPreview(uri, cancelled=cancelled)
                }
                val decoded = metadata?.bitmap ?: engine.decodePreview(uri,cancelled=cancelled)
                runOnUiThread {
                    if (!destroyed && generation == imageGeneration.get()) {
                        original = decoded
                        grainPreview = metadata
                        loading = false
                        updatePhoto()
                        if (ExperimentalLab.isAvailable) {
                            refreshAiUi?.invoke()
                            refreshCompositionUi?.invoke()
                            syncCanvasOverlayState()
                        }
                        if (cached != null && rendered === cached && recipe == currentRecipe() && !inCompositionMode) {
                            precisePreviewReady = true
                            status.text = "已恢复预览"
                            updateControls()
                            warmPreviewIfIdle()
                            requestFilmThumbnails()
                        } else renderPreview()
                    } else decoded.recycle()
                }
            } catch (failure: Exception) {
                runOnUiThread {
                    if (!destroyed && generation == imageGeneration.get()) {
                        loading = false
                        rendered = null
                        updatePhoto()
                        if (!useGrain) sourceUri = null
                        status.text = if (useGrain) "无法生成颗粒预览：${failure.message}。可关闭颗粒后重试。"
                            else "无法读取照片：${failure.message ?: "请检查访问权限或照片格式"}"
                        updateControls()
                    }
                }
            }
        }
    }

    private fun cancelDebouncedPreview() {
        pendingSettledPreviewRunnable?.let { previewScheduleHandler.removeCallbacks(it) }
        pendingSettledPreviewRunnable = null
    }

    private fun renderPreview(interactive: Boolean = false) {
        val source = original ?: return
        val film = selectedFilm ?: return
        if(processor==null || destroyed || exporting || choosingDestination || importingPack)return
        cancelDebouncedPreview()
        // A toggle or Apply may arrive while an ordinary decode is still in flight.
        // Never enqueue either pass without the geometry for its current source.
        if (grainSettings.enabled && grainPreview == null) {
            if (!loading) sourceUri?.let { loadPhotoInternal(it, prepareGrain = true) }
            return
        }
        // Submit immediately. The worker owns one in-flight frame and the UI
        // replaces its single pending request as more slider values arrive.
        if (interactive) {
            val settle = Runnable {
                pendingSettledPreviewRunnable = null
                if (!destroyed && original === source && selectedFilm == film) renderPreview()
            }
            pendingSettledPreviewRunnable = settle
            previewScheduleHandler.postDelayed(settle, 350L)
        }
        enqueuePreviewPass(source, film, interactivePass = interactive)
    }

    private fun enqueuePreviewPass(source: Bitmap, film: FilmChoice, interactivePass: Boolean) {
        val generation=previewGeneration.incrementAndGet()
        // A quick tap/release should still show the latest small frame before
        // full-source statistics finish. Export remains locked until the exact follow-up.
        // Grain can require a 4 MP native grid. Give taps and film switches the
        // same quick feedback as slider release, then restore exact coordinates.
        val preciseAfter = !interactivePass && (previewInteraction ||
            (grainSettings.enabled && maxOf(source.width, source.height) > 640))
        // Let the active quick frame reach the screen on release. An exact
        // request still supersedes a running exact render.
        if (!previewInteraction) previewBarrier.incrementAndGet()
        previewInteraction=interactivePass
        val exp = postSettings.experimental
        val previewPerspective = if (inCompositionMode) {
            exp.perspective.copy(aspect = PerspectiveAspect.FREE, zoom = 1f, panX = 0f, panY = 0f, cropBox = null)
        } else {
            exp.perspective
        }
        val previewPost = if (inCompositionMode) {
            postSettings.copy(experimental = exp.copy(perspective = previewPerspective))
        } else {
            postSettings
        }
        val cacheKey = PreviewBaseCache.PreviewKey(
            image = imageGeneration.get(),
            film = film.id,
            intensity = intensity,
            grain = grainSettings,
            development = postSettings.development,
            lens = postSettings.lens,
            denoise = exp.denoise,
            perspective = previewPerspective,
            portrait = exp.portrait,
            indigoColorMode = exp.indigoColorMode,
        )
        pendingPreview=PreviewRequest(generation,previewBarrier.get(),cacheKey,source,film,sourceUri,grainPreview,previewPost,interactivePass || preciseAfter,preciseAfter)
        val wasRendering=rendering
        rendering=true;showOriginal=false;precisePreviewReady=false
        photo.cancelComparison();photo.comparisonEnabled=false
        status.text=if(interactivePass) "实时预览 · 调整中…" else "正在生成精细预览…"
        startPreviewTask()
        if (!wasRendering) {
            exportButton.isEnabled = false
            depthButton?.isEnabled = false
            updateBusyIndicators(locked = false)
        }
    }

    private fun startPreviewTask() {
        if(previewTaskRunning || destroyed)return
        val request=pendingPreview ?: return
        val engine=processor ?: return
        pendingPreview=null;previewTaskRunning=true
        worker.execute {
            val started=SystemClock.elapsedRealtime()
            val cancelled={destroyed || request.barrier!=previewBarrier.get() || request.key.image!=imageGeneration.get()}
            var result:Bitmap?=null
            var failure:Exception?=null
            try {
                val settings=request.key.grain
                result=previewBaseCache.frame(request.key,request.source,request.interactive,false,cancelled,
                    renderBase={ input ->
                        val layer=if(settings.enabled) {
                            val identifier=settings.resolve(request.film,grainIdentifiers)
                            val grainRequest = engine.grainRequest(requireNotNull(request.metadata) {
                                "请重新读取照片后使用颗粒"
                            },request.film,identifier,settings.format,settings.manualSize,settings.intensity,settings.seed)
                            val store = requireNotNull(grainStore)
                            if (request.interactive) store.interactive(grainRequest, input.width, input.height)
                            else store.prepare(grainRequest)
                        } else null
                        engine.render(input,request.film,{},cancelled,intensity=request.key.intensity,grain=layer,rawUri=request.uri,
                            post=request.post.copy(edge=EdgeDefectSettings()), interactive=request.interactive)
                    },edit={ owned -> applyPostEditing(applicationContext,owned,request.post,cancelled) })
            } catch(error:Exception) {failure=error}
            catch (_: OutOfMemoryError) {
                previewBaseCache.close()
                failure = IllegalStateException("内存不足，请关闭部分效果后重试")
            }
            val completed=result;val error=failure
            val finished=SystemClock.elapsedRealtime()
            val recentDiags = if (ExperimentalLab.isAvailable) ExperimentalLab.facade.takeRecentDiagnostics() else emptyList()
            runOnUiThread {
                previewTaskRunning=false
                if(!cancelled()) {
                    if (ExperimentalLab.isAvailable && recentDiags.isNotEmpty()) {
                        showDiagnosticBanner(recentDiags)
                    }
                    if(completed!=null) {
                        if (request.preciseAfter && pendingPreview == null && request.generation == previewGeneration.get()) {
                            pendingPreview = request.copy(interactive = false, preciseAfter = false, queuedAt = SystemClock.elapsedRealtime())
                        }
                        rendered=completed
                        precisePreviewReady=!request.interactive && pendingPreview==null
                        rendering=request.interactive || pendingPreview!=null
                        status.text=if(request.interactive) "实时预览 · ${SystemClock.elapsedRealtime()-started} 毫秒"
                            else "预览已就绪 · ${formatSeconds(SystemClock.elapsedRealtime()-started)} 秒"
                        updatePhoto()
                        if (precisePreviewReady && !inCompositionMode && recentDiags.isEmpty() &&
                            request.uri != null && request.generation == previewGeneration.get()) {
                            val recipe = PhotoRecipe(request.film.token, request.key.intensity, request.key.grain, request.post)
                            previewIO.execute { diskPreviews.write(request.uri, recipe, completed) }
                        }
                        val previewLogTag = "CXOPreview"
                        if (android.util.Log.isLoggable(previewLogTag, android.util.Log.DEBUG)) {
                            android.util.Log.d(previewLogTag, "interactive=${request.interactive} queueMs=${started-request.queuedAt} " +
                                "workerMs=${finished-started} uiSubmitMs=${SystemClock.elapsedRealtime()-finished}")
                        }
                    } else {
                        if (request.preciseAfter && pendingPreview == null) {
                            pendingPreview = request.copy(interactive = false, preciseAfter = false, queuedAt = SystemClock.elapsedRealtime())
                        }
                        rendering=pendingPreview!=null
                        if(error !is CancellationException) android.util.Log.w("CXOPreview", "interactive=${request.interactive}", error)
                        status.text=if(error is CancellationException) "已取消" else "预览生成失败：${error?.message ?: "请重试"}"
                    }
                    if(!request.interactive || error!=null)updateControls()
                    if (!rendering) {
                        if (precisePreviewReady) warmPreviewIfIdle()
                        requestFilmThumbnails()
                    }
                } else completed?.recycle()
                startPreviewTask()
            }
        }
    }

    private fun showFilmPicker(onlyFavorites:Boolean=false) {
        if (exporting || choosingDestination || importingPack || films.isEmpty()) return
        val dialogEnvironment=CatalogGlassEnvironment().apply {bitmap=glassEnvironment.bitmap}
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren=false;clipToPadding=false
            setPadding(dp(16), dp(4), dp(16), 0)
            background=EditorPalette.rounded(EditorPalette.surface,dp(28).toFloat())
        }
        panel.addView(label("胶片与风格 · ${films.size} 项",20f,EditorPalette.text).apply {
            tag="film_picker_title";setPadding(dp(8),dp(8),dp(8),dp(12))
        },LinearLayout.LayoutParams(-1,dp(54)))
        val search = EditText(this).apply {
            hint = "搜索胶片名称"
            isSingleLine = true
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            contentDescription = "搜索胶片";tag="film_search"
            isFocusableInTouchMode=true
        }
        panel.addView(search,LinearLayout.LayoutParams(-1,dp(52)))
        search.setTextColor(EditorPalette.text)
        search.setHintTextColor(EditorPalette.muted)
        search.setPadding(dp(14),dp(12),dp(14),dp(12))
        search.background=EditorPalette.rounded(EditorPalette.surface,dp(16).toFloat())
        val categories = listOf("全部类别", "★ 收藏") + films.map { it.category }.distinct().sorted()
        val category = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, categories)
            contentDescription = "胶片类别";tag="film_category"
        }
        panel.addView(category,LinearLayout.LayoutParams(-1,dp(48)))
        if(onlyFavorites)category.setSelection(1)
        val results = ListView(this).apply {
            contentDescription = "胶片列表";tag="film_results"
            // Glass interop allows overflow globally. A scrolling list must keep
            // its own hard viewport so rows cannot paint over search/category.
            addOnLayoutChangeListener { view,_,_,_,_,_,_,_,_ ->
                view.clipBounds=android.graphics.Rect(0,0,view.width,view.height)
            }
        }
        panel.addView(results, LinearLayout.LayoutParams(-1,0,1f))
        var shown = films
        fun filter() {
            val query = search.text.toString().trim()
            val selectedCategory = categories[category.selectedItemPosition.coerceAtLeast(0)]
            shown = films.filter {
                (selectedCategory == "全部类别" || it.category == selectedCategory ||
                    (selectedCategory == "★ 收藏" && it.token in preferences.getStringSet("film.favorites",emptySet()).orEmpty())) &&
                    (query.isBlank() || it.name.contains(query, true) || it.category.contains(query, true))
            }
            results.adapter = object:ArrayAdapter<FilmChoice>(this,android.R.layout.simple_list_item_1,shown) {
                override fun getView(position:Int,convertView:View?,parent:ViewGroup):View {
                    val film=getItem(position)!!
                    val chosen=film.token==selectedFilm?.token
                    return LinearLayout(this@MainActivity).apply {
                        orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL
                        descendantFocusability=ViewGroup.FOCUS_BLOCK_DESCENDANTS
                        setPadding(dp(4),dp(4),dp(4),dp(4))
                        background=EditorPalette.rounded(if(chosen)0x18E2C695 else Color.TRANSPARENT,dp(12).toFloat())
                        addView(label("${if(chosen) "●  " else ""}${film.name}\n${film.category}${if(film.experimental) " · 实验效果" else ""}",14f,
                            if(chosen)EditorPalette.accent else EditorPalette.text).apply {
                            tag="film_row_label";setPadding(dp(10),dp(10),dp(8),dp(10));setLineSpacing(dp(6).toFloat(),1f)
                        },LinearLayout.LayoutParams(0,-2,1f))
                        addView(TextView(this@MainActivity).apply {
                            text="ⓘ";textSize=24f;gravity=Gravity.CENTER
                            setTextColor(EditorPalette.accent)
                            tag="film_info_${film.token}";contentDescription="${film.name}的胶片介绍"
                            isFocusable=false;isClickable=true
                            val state=android.util.TypedValue()
                            theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless,state,true)
                            setBackgroundResource(state.resourceId)
                            setOnClickListener { showFilmInfo(film) }
                        },LinearLayout.LayoutParams(dp(48),dp(48)))
                    }
                }
            }
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = filter()
            override fun afterTextChanged(s: Editable?) = Unit
        })
        category.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) = filter()
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        panel.addView(button("关闭", "film_close",dialogEnvironment) {filmDialog?.dismiss()},LinearLayout.LayoutParams(-1,dp(64)))
        val dialog = AlertDialog.Builder(this).setView(catalogSheet(this,dialogEnvironment,panel)).create()
        results.setOnItemClickListener { _, _, position, _ ->
            val choice = shown.getOrNull(position) ?: return@setOnItemClickListener
            if (choice.token != selectedFilm?.token || (original != null && rendered == null && !rendering)) {
                selectedFilm = choice
                persistActiveRecipe(true)
                if (original != null) renderPreview() else updateControls()
            }
            dialog.dismiss()
        }
        filmDialog = dialog
        dialog.setOnDismissListener { filmDialog = null }
        filter()
        // Opening the list should not summon the IME until the search is tapped.
        panel.isFocusableInTouchMode=true
        panel.requestFocus()
        attachDialogOwners(dialog)
        dialog.show()
        styleSheet(dialog)
        dialog.window?.apply {
            // AlertDialog cannot discover an EditText hosted in AndroidView at
            // creation time and otherwise puts this window above the keyboard.
            clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN)
        }
        fun showSearchKeyboard() {
            search.requestFocus()
            search.post {
                if(dialog.isShowing) {
                    val ime=getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                    ime.showSoftInput(search,android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                }
            }
        }
        search.setOnClickListener { showSearchKeyboard() }
        search.setOnFocusChangeListener { _,focused -> if(focused) showSearchKeyboard() }
    }

    /** Read-only details preserve the underlying picker and selection. */
    private fun showFilmInfo(film:FilmChoice) {
        filmInfoDialog?.dismiss()
        val ime=getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
        filmDialog?.window?.decorView?.let { ime.hideSoftInputFromWindow(it.windowToken,0) }
        val detail=filmDescriptions.optJSONObject(film.token)
        val environment=CatalogGlassEnvironment().apply {bitmap=glassEnvironment.bitmap}
        val panel=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(12),dp(20),0)
            setBackgroundColor(EditorPalette.surface)
        }
        panel.addView(label(film.name,22f,EditorPalette.text).apply {
            tag="film_info_title";setPadding(dp(4),dp(4),dp(4),dp(12))
        },LinearLayout.LayoutParams(-1,-2))
        val scroll=ScrollView(this).apply {
            isFillViewport=false;clipChildren=true;clipToPadding=true
            defaultFocusHighlightEnabled=false
            addOnLayoutChangeListener { v,_,_,_,_,_,_,_,_ -> v.clipBounds=android.graphics.Rect(0,0,v.width,v.height) }
        }
        val body=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(4),0,dp(4),dp(16))}
        val metadata=listOf("manufacturer" to "创建者","type" to "类型","introduced" to "首次投产年份","discontinued" to "停产年份")
            .mapNotNull { (key,title) -> detail?.optString(key)?.takeIf {it.isNotBlank()}?.let {"$title：$it"} }
            .joinToString("\n")
        body.addView(label(metadata.ifBlank {"类型：${film.category}"},14f,EditorPalette.muted).apply {
            tag="film_info_metadata";setLineSpacing(dp(5).toFloat(),1f);setPadding(0,0,0,dp(18))
        })
        body.addView(label(detail?.optString("description")?.takeIf {it.isNotBlank()} ?: "此效果暂无可用的原版中文介绍。",16f,EditorPalette.text).apply {
            tag="film_info_description";setLineSpacing(dp(7).toFloat(),1f);setTextIsSelectable(true)
        })
        scroll.addView(body,FrameLayout.LayoutParams(-1,-2))
        panel.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        panel.addView(button("返回胶片列表","film_info_close",environment) {filmInfoDialog?.dismiss()},LinearLayout.LayoutParams(-1,dp(64)))
        val dialog=AlertDialog.Builder(this).setView(catalogSheet(this,environment,panel)).create()
        filmInfoDialog=dialog
        dialog.setOnDismissListener {filmInfoDialog=null}
        attachDialogOwners(dialog);dialog.show();styleSheet(dialog)
    }

    private fun attachDialogOwners(dialog:AlertDialog) {
        dialog.window?.decorView?.apply {
            setViewTreeLifecycleOwner(this@MainActivity)
            setViewTreeSavedStateRegistryOwner(this@MainActivity)
        }
    }

    private fun systemNavigationBottomInset(): Int {
        val rootInsets = window.decorView.rootWindowInsets ?: return 0
        return if (Build.VERSION.SDK_INT >= 30) {
            rootInsets.getInsets(WindowInsets.Type.navigationBars() or WindowInsets.Type.displayCutout()).bottom
        } else {
            @Suppress("DEPRECATION")
            rootInsets.systemWindowInsetBottom
        }
    }

    private fun styleSheet(dialog:AlertDialog) {
        val navBottom = systemNavigationBottomInset()
        val extraBottom = if (navBottom > 0) navBottom + dp(8) else dp(16)
        dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.GradientDrawable().apply {
                setColor(EditorPalette.surface)
                val r = dp(24).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            })
            setGravity(Gravity.BOTTOM)
            setLayout(-1,-2)
            statusBarColor=Color.TRANSPARENT
            navigationBarColor=EditorPalette.surface
            decorView.systemUiVisibility=0
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            attributes=attributes.apply {dimAmount=.55f}
            val content = findViewById<View>(android.R.id.content)
            content?.setPadding(content.paddingLeft, content.paddingTop, content.paddingRight, extraBottom)
            decorView.setOnApplyWindowInsetsListener { v, insets ->
                val bottom = if (Build.VERSION.SDK_INT >= 30) {
                    val bars = insets.getInsets(WindowInsets.Type.navigationBars() or WindowInsets.Type.displayCutout())
                    val ime = insets.getInsets(WindowInsets.Type.ime())
                    maxOf(bars.bottom, ime.bottom)
                } else {
                    @Suppress("DEPRECATION")
                    insets.systemWindowInsetBottom
                }
                val pad = if (bottom > 0) bottom + dp(8) else extraBottom
                content?.setPadding(content.paddingLeft, content.paddingTop, content.paddingRight, pad)
                v.onApplyWindowInsets(insets)
            }
            decorView.requestApplyInsets()
        }
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(EditorPalette.muted)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(EditorPalette.accent)
    }

    private fun chooseExportDestination() {
        val film = selectedFilm ?: return
        if (!precisePreviewReady || sourceUri == null || original == null || rendered == null ||
            exporting || choosingDestination || loading || rendering || importingPack) return
        // Freeze the editing state for both the settings sheet and document picker.
        pendingExportPost = postSettings
        pendingExportFilm = film
        pendingExportIntensity = intensity
        pendingExportGrain = grainSettings
        pendingExportPreview = grainPreview
        choosingDestination = true
        updateControls()
        showExportOptions(film)
    }

    private fun showImportSourceSheet() {
        if (libraryLoadFailure != null) { showLibraryRecovery(); return }
        if (processor == null || destroyed || exporting || choosingDestination || importingPack) return
        importSourceDialog?.dismiss()
        val env = CatalogGlassEnvironment().apply { bitmap = glassEnvironment.bitmap }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(EditorPalette.surface)
            setPadding(dp(18), dp(14), dp(18), dp(10))
            clipChildren = false; clipToPadding = false
        }
        panel.addView(label("导入照片到图库", 20f, EditorPalette.text).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(4), 0, dp(4), dp(4))
        })
        panel.addView(label("支持一次勾选多张，原图不会被修改。", 12f, EditorPalette.muted).apply {
            setPadding(dp(4), 0, dp(4), dp(14))
        })
        val albumBtn = CatalogGlassButton(this, env, true).apply {
            text = "从相册导入照片"; tag = "import_from_album"
            setOnClickListener { importSourceDialog?.dismiss(); launchImportPhotos(fromFiles = false) }
        }
        val filesBtn = button("从文件导入（RAW / ProRAW 等）", "import_from_files", env) {
            importSourceDialog?.dismiss(); launchImportPhotos(fromFiles = true)
        }
        val cancelBtn = button("取消", "import_cancel", env) { importSourceDialog?.dismiss() }
        panel.addView(albumBtn, LinearLayout.LayoutParams(-1, dp(64)).apply { bottomMargin = dp(6) })
        panel.addView(filesBtn, LinearLayout.LayoutParams(-1, dp(62)).apply { bottomMargin = dp(6) })
        panel.addView(cancelBtn, LinearLayout.LayoutParams(-1, dp(56)))
        val dialog = AlertDialog.Builder(this).setView(catalogSheet(this, env, panel)).create()
        importSourceDialog = dialog
        dialog.setOnDismissListener { importSourceDialog = null }
        attachDialogOwners(dialog); dialog.show(); styleSheet(dialog)
    }

    private fun launchImportPhotos(fromFiles: Boolean) {
        if (processor == null || destroyed || exporting || choosingDestination || importingPack) return
        choosingDestination = true
        updateControls()
        try {
            val intent = if (!fromFiles && Build.VERSION.SDK_INT >= 33) {
                Intent(android.provider.MediaStore.ACTION_PICK_IMAGES).apply {
                    type = "image/*"
                    putExtra(android.provider.MediaStore.EXTRA_PICK_IMAGES_MAX,
                        minOf(100, android.provider.MediaStore.getPickImagesMaxLimit()))
                }
            } else Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                type = if (fromFiles) "*/*" else "image/*"
                addCategory(Intent.CATEGORY_OPENABLE)
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            }
            startActivityForResult(intent, REQUEST_IMPORT_PHOTOS)
        } catch (_: Exception) {
            choosingDestination = false
            updateControls()
            Toast.makeText(this, "无法打开照片选择器，请稍后重试。", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showPreviewCacheSettings() {
        val sizes = longArrayOf(0, 256, 512, 1024, 2048, 4096)
        val labels = arrayOf("关闭并清空", "256 MB", "512 MB", "1 GB", "2 GB", "4 GB")
        previewIO.execute {
            val used = diskPreviews.sizeBytes()
            val index = sizes.indexOf(diskPreviews.limitBytes shr 20)
            runOnUiThread {
                if (destroyed || isFinishing) return@runOnUiThread
                cacheDialog?.dismiss()
                cacheDialog = AlertDialog.Builder(this)
                    .setTitle("预览缓存 · 已用 ${used shr 20} MB")
                    .setSingleChoiceItems(labels, index) { dialog, which ->
                        previewIO.execute { diskPreviews.limitBytes = sizes[which] shl 20 }
                        dialog.dismiss()
                    }
                    .setNeutralButton("清空缓存") { _, _ ->
                        previewIO.execute {
                            diskPreviews.clear()
                            runOnUiThread { if (!destroyed) showPreviewCacheSettings() }
                        }
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
        }
    }

    private fun showRecipeMenuSheet() {
        if (destroyed || exporting || choosingDestination || importingPack) return
        recipeMenuDialog?.dismiss()
        val env = CatalogGlassEnvironment().apply { bitmap = glassEnvironment.bitmap }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(EditorPalette.surface)
            setPadding(dp(18), dp(14), dp(18), dp(10))
            clipChildren = false; clipToPadding = false
        }
        val recipe = currentRecipe()
        panel.addView(label("编辑设置与同步", 20f, EditorPalette.text).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(4), 0, dp(4), dp(4))
        })
        panel.addView(label(recipe.summary(selectedFilm?.name), 12f, EditorPalette.muted).apply {
            setPadding(dp(4), 0, dp(4), dp(12))
        })
        val copyBtn = CatalogGlassButton(this, env, true).apply {
            text = "复制设置"; tag = "recipe_copy"; icon(this, "copy", EditorPalette.background)
            setOnClickListener { recipeMenuDialog?.dismiss(); showCopyOrSyncMaskSheet(syncAll = false) }
        }
        val pasteBtn = button(
            if (copiedRecipe != null) "粘贴设置" else "粘贴设置（剪贴板为空）",
            "recipe_paste", env
        ) {
            val clip = copiedRecipe ?: return@button
            recipeMenuDialog?.dismiss()
            val merged = copiedMask.apply(clip, currentRecipe())
            applyRecipeToEditorState(merged)
            val saved = persistActiveRecipe(true)
            if (original != null) renderPreview()
            else if (!loading) sourceUri?.let { loadPhotoInternal(it) }
            if (saved) Toast.makeText(this, "已粘贴设置", Toast.LENGTH_SHORT).show()
        }.apply {
            icon(this, "paste"); isEnabled = copiedRecipe != null
        }
        val syncAllBtn = button("同步设置到全部照片 (${libraryPhotos.size} 张)", "recipe_sync_all", env) {
            recipeMenuDialog?.dismiss(); showCopyOrSyncMaskSheet(syncAll = true)
        }.apply { isEnabled = libraryPhotos.size > 1 }
        val resetBtn = button("重置当前照片设置", "recipe_reset_current", env) {
            recipeMenuDialog?.dismiss()
            val fresh = PhotoRecipe(filmToken = defaultFilm()?.token ?: "", intensity = 100)
            applyRecipeToEditorState(fresh)
            var saved = true
            activePhotoId?.let { id ->
                val i = libraryPhotos.indexOfFirst { it.id == id }
                if (i >= 0) {
                    libraryPhotos[i] = libraryPhotos[i].copy(edited = false, recipe = fresh)
                    saved = saveLibrary()
                    refreshLibraryUi()
                }
            }
            if (original != null) renderPreview()
            if (saved) Toast.makeText(this, "已重置当前照片设置", Toast.LENGTH_SHORT).show()
        }
        val importMoreBtn = button("导入更多照片到图库", "recipe_import_more", env) {
            recipeMenuDialog?.dismiss(); showImportSourceSheet()
        }
        val histToggle = CatalogGlassToggle(this, env).apply {
            text = "显示直方图"
            tag = "recipe_histogram_toggle"
            isChecked = histogramUserEnabled
            onCheckedChange = { checked ->
                histogramUserEnabled = checked
                preferences.edit().putBoolean("editor.histogramEnabled", checked).apply()
                updateHistogramVisibility()
            }
        }
        val closeBtn = button("取消", "recipe_close", env) { recipeMenuDialog?.dismiss() }

        val listBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false; clipToPadding = false
        }
        listBody.addView(copyBtn, LinearLayout.LayoutParams(-1, dp(54)).apply { bottomMargin = dp(4) })
        listBody.addView(pasteBtn, LinearLayout.LayoutParams(-1, dp(52)).apply { bottomMargin = dp(4) })
        listBody.addView(syncAllBtn, LinearLayout.LayoutParams(-1, dp(52)).apply { bottomMargin = dp(4) })
        listBody.addView(button("预览缓存设置", "recipe_preview_cache", env) {
            recipeMenuDialog?.dismiss()
            showPreviewCacheSettings()
        }, LinearLayout.LayoutParams(-1, dp(52)).apply { bottomMargin = dp(4) })
        listBody.addView(histToggle, LinearLayout.LayoutParams(-1, dp(58)).apply { bottomMargin = dp(4) })
        listBody.addView(resetBtn, LinearLayout.LayoutParams(-1, dp(52)).apply { bottomMargin = dp(4) })
        listBody.addView(importMoreBtn, LinearLayout.LayoutParams(-1, dp(52)).apply { bottomMargin = dp(4) })
        listBody.addView(closeBtn, LinearLayout.LayoutParams(-1, dp(50)))
        val menuScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            defaultFocusHighlightEnabled = false
            isFocusable = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            clipChildren = false; clipToPadding = false
            addView(listBody, FrameLayout.LayoutParams(-1, -2))
        }
        panel.addView(menuScroll, LinearLayout.LayoutParams(-1, -2))

        val dialog = AlertDialog.Builder(this).setView(catalogSheet(this, env, panel)).create()
        recipeMenuDialog = dialog
        dialog.setOnDismissListener { recipeMenuDialog = null }
        attachDialogOwners(dialog); dialog.show(); styleSheet(dialog)
    }

    private fun showCopyOrSyncMaskSheet(syncAll: Boolean) {
        copyMaskDialog?.dismiss()
        val source = currentRecipe()
        val env = CatalogGlassEnvironment().apply { bitmap = glassEnvironment.bitmap }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(EditorPalette.surface)
            setPadding(dp(18), dp(14), dp(18), dp(10))
            clipChildren = false; clipToPadding = false
        }
        panel.addView(label(if (syncAll) "同步设置到全部照片" else "选择要复制的设置", 20f, EditorPalette.text).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(4), 0, dp(4), dp(4))
        })
        panel.addView(label(
            if (syncAll) "将把勾选的参数应用到图库中全部 ${libraryPhotos.size} 张照片。"
            else "勾选的参数可在图库多选或单图精修时一键粘贴。",
            12f, EditorPalette.muted
        ).apply { setPadding(dp(4), 0, dp(4), dp(10)) })

        val filmToggle = CatalogGlassToggle(this, env).apply {
            text = "胶片与强度（${selectedFilm?.name ?: "默认"} · ${source.intensity}%）"
            isChecked = copiedMask.includeFilm; tag = "mask_film"
        }
        val grainToggle = CatalogGlassToggle(this, env).apply {
            text = if (source.grain.enabled) "颗粒设置（强度 ${source.grain.intensity}）" else "颗粒设置（关闭）"
            isChecked = copiedMask.includeGrain; tag = "mask_grain"
        }
        val postToggle = CatalogGlassToggle(this, env).apply {
            val group = if (DepthLab.enabled) "调色与边框" else "调色与边框"
            text = group + if (source.post.isIdentity) "（默认）" else "（已调整）"
            isChecked = copiedMask.includePost; tag = "mask_post"
        }
        panel.addView(filmToggle, LinearLayout.LayoutParams(-1, dp(64)))
        panel.addView(grainToggle, LinearLayout.LayoutParams(-1, dp(64)))
        panel.addView(postToggle, LinearLayout.LayoutParams(-1, dp(64)).apply { bottomMargin = dp(4) })

        val bokehToggle = if (ExperimentalLab.isAvailable) CatalogGlassToggle(this, env).apply {
            text = "景深虚化" + if (source.post.lens?.enabled == true) "（ƒ/${source.post.lens.aperture}）" else "（默认）"
            isChecked = copiedMask.includeBokeh; tag = "mask_bokeh"
        } else null
        val portraitToggle = if (ExperimentalLab.isAvailable) CatalogGlassToggle(this, env).apply {
            text = "人像美颜" + if (source.post.experimental.portrait.isActive) "（已调整）" else "（关闭）"
            isChecked = copiedMask.includePortrait; tag = "mask_portrait"
        } else null
        val perspectiveToggle = if (ExperimentalLab.isAvailable) CatalogGlassToggle(this, env).apply {
            text = "构图与透视" + if (source.post.experimental.perspective.isActive) "（已调整）" else "（默认）"
            isChecked = copiedMask.includePerspective; tag = "mask_perspective"
        } else null
        val denoiseToggle = if (ExperimentalLab.isAvailable) CatalogGlassToggle(this, env).apply {
            text = "AI 降噪" + if (source.post.experimental.denoise.enabled) "（${source.post.experimental.denoise.model.displayName}）" else "（关闭）"
            isChecked = copiedMask.includeDenoise; tag = "mask_denoise"
        } else null
        val superResToggle = if (ExperimentalLab.isAvailable) CatalogGlassToggle(this, env).apply {
            text = "AI 超分导出" + if (source.post.experimental.superRes.enabled) "（开启）" else "（关闭）"
            isChecked = copiedMask.includeSuperRes; tag = "mask_superres"
        } else null
        val indigoToggle = if (ExperimentalLab.isAvailable) CatalogGlassToggle(this, env).apply {
            text = "Indigo 色彩模式（${source.post.experimental.indigoColorMode.title}）"
            isChecked = copiedMask.includeIndigoColorMode; tag = "mask_indigo"
        } else null
        val sheetToggle = if (ExperimentalLab.isAvailable) CatalogGlassToggle(this, env).apply {
            text = "联系表裁切与排版"
            isChecked = copiedMask.includeSheetLayout; tag = "mask_sheet"
        } else null

        if (ExperimentalLab.isAvailable) {
            val expList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            listOfNotNull(bokehToggle, portraitToggle, perspectiveToggle, denoiseToggle, superResToggle, indigoToggle, sheetToggle)
                .forEach { expList.addView(it, LinearLayout.LayoutParams(-1, dp(56))) }
            val expScroll = ScrollView(this).apply {
                isVerticalScrollBarEnabled = false
                addView(expList, FrameLayout.LayoutParams(-1, -2))
            }
            panel.addView(expScroll, LinearLayout.LayoutParams(-1, dp(220)).apply { bottomMargin = dp(8) })
        }

        val confirmBtn = CatalogGlassButton(this, env, true).apply {
            text = if (syncAll) "同步到全部 ${libraryPhotos.size} 张照片" else "复制设置"
            tag = if (syncAll) "confirm_sync_all" else "confirm_copy_settings"
            setOnClickListener {
                val postChecked = postToggle.isChecked
                val mask = if (ExperimentalLab.isAvailable) {
                    CopySettingsMask(
                        includeFilm = filmToggle.isChecked,
                        includeGrain = grainToggle.isChecked,
                        includePost = postChecked,
                        includeBokeh = bokehToggle?.isChecked ?: postChecked,
                        includePortrait = portraitToggle?.isChecked ?: postChecked,
                        includePerspective = perspectiveToggle?.isChecked ?: postChecked,
                        includeDenoise = denoiseToggle?.isChecked ?: postChecked,
                        includeSuperRes = superResToggle?.isChecked ?: postChecked,
                        includeIndigoColorMode = indigoToggle?.isChecked ?: postChecked,
                        includeSheetLayout = sheetToggle?.isChecked ?: postChecked,
                    )
                } else {
                    CopySettingsMask(filmToggle.isChecked, grainToggle.isChecked, postChecked)
                }
                if (!mask.anySelected) {
                    Toast.makeText(this@MainActivity, "请至少勾选一项设置", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                copiedMask = mask
                if (syncAll) {
                    persistActiveRecipe(true)
                    for (i in libraryPhotos.indices) {
                        val item = libraryPhotos[i]
                        libraryPhotos[i] = item.copy(
                            recipe = mask.apply(source, item.recipe),
                            edited = true,
                        )
                    }
                    val saved = saveLibrary()
                    refreshLibraryUi()
                    refreshEditorFilmstrip()
                    if (saved) Toast.makeText(this@MainActivity, "已同步设置到全部 ${libraryPhotos.size} 张照片", Toast.LENGTH_SHORT).show()
                } else {
                    copiedRecipe = source
                    refreshLibraryUi()
                    Toast.makeText(this@MainActivity, "已复制设置，可在图库多选后粘贴", Toast.LENGTH_SHORT).show()
                }
                copyMaskDialog?.dismiss()
            }
        }
        val cancelBtn = button("取消", "mask_cancel", env) { copyMaskDialog?.dismiss() }
        panel.addView(confirmBtn, LinearLayout.LayoutParams(-1, dp(64)).apply { bottomMargin = dp(6) })
        panel.addView(cancelBtn, LinearLayout.LayoutParams(-1, dp(54)))

        val dialog = AlertDialog.Builder(this).setView(catalogSheet(this, env, panel)).create()
        copyMaskDialog = dialog
        dialog.setOnDismissListener { copyMaskDialog = null }
        attachDialogOwners(dialog); dialog.show(); styleSheet(dialog)
    }

    private fun finishBatchSelection(message: String) {
        pendingBatchItems = emptyList()
        pendingExportTargetPhotos = emptyList()
        pendingExportFilm = null
        choosingDestination = false
        status.text = message
        updateControls()
    }

    private fun hasValidPersistedSafTree(uri: Uri?): Boolean {
        if (uri == null) return false
        return contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }
    }

    private fun formatSafTreeLabel(uri: Uri): String {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return "已选择文件夹"
        val clean = docId.substringAfter(':', docId).ifBlank { docId }
        return clean.substringAfterLast('/').ifBlank { clean }
    }

    private fun showExportOptions(film: FilmChoice, batch: Boolean = false) {
        val environment = CatalogGlassEnvironment().apply { bitmap = glassEnvironment.bitmap }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(EditorPalette.surface)
            setPadding(dp(16),dp(12),dp(16),dp(8))
            clipChildren = false; clipToPadding = false
        }
        val batchCount = pendingExportTargetPhotos.size
        panel.addView(label(if (batch) "批量导出 · $batchCount 张" else "导出照片",21f,EditorPalette.text).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false
        }
        val scroll = SliderAxisScrollView(this).apply {
            // The buttons stay outside this viewport. Clip overflowing settings
            // here so text cannot show through their translucent glass surfaces.
            isFillViewport = false; clipChildren = true; clipToPadding = true
            setPadding(0, 0, 0, dp(8))
            addView(body,ViewGroup.LayoutParams(-1,-2))
        }
        panel.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        if (batch) {
            val editedCount = pendingExportTargetPhotos.count { it.edited }
            body.addView(label(
                "每张照片将按各自已保存的胶片、颗粒与调色参数独立渲染（已单独调色 $editedCount / $batchCount 张）。",
                12f, EditorPalette.muted
            ).apply { setPadding(0, dp(4), 0, dp(12)) })
        } else {
            body.addView(label(currentRecipe().summary(film.name), 12f, EditorPalette.muted).apply {
                setPadding(0, dp(4), 0, dp(10))
            })
        }

        // Batch destination selector: MediaStore Gallery (default on API 29+) vs remembered SAF folder
        var destSpinner: Spinner? = null
        var safFolderRow: LinearLayout? = null
        if (batch) {
            body.addView(label("保存位置", 13f, EditorPalette.muted))
            val supportsGallery = Build.VERSION.SDK_INT >= 29
            val destOptions = if (supportsGallery) listOf("保存到系统相册（Pictures/CXO FilmPack）", "保存到自定义文件夹（SAF）")
            else listOf("保存到自定义文件夹（SAF）")
            val storedMode = preferences.getInt("export.batchDestMode", 0).coerceIn(0, destOptions.lastIndex)
            val spinner = Spinner(this).apply {
                tag = "export_destination"
                adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, destOptions)
                setSelection(storedMode)
            }
            destSpinner = spinner
            body.addView(spinner, LinearLayout.LayoutParams(-1, dp(52)))

            val folderLabel = label("", 12f, EditorPalette.accent).apply {
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            }
            safPickerLabelView = folderLabel
            fun refreshSafLabel() {
                folderLabel.text = if (hasValidPersistedSafTree(safTreeUri)) {
                    "已记住文件夹：${safTreeLabel.ifBlank { "已授权目录" }}"
                } else {
                    "尚未选择文件夹，点击开始后将弹出选择"
                }
            }
            refreshSafLabel()
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(2), dp(4), dp(8))
                addView(folderLabel, LinearLayout.LayoutParams(0, -2, 1f))
                addView(button("更改", "export_change_folder", environment) {
                    safPickerForSettingsOnly = true
                    launchBatchDestination()
                }, LinearLayout.LayoutParams(dp(84), dp(46)))
            }
            safFolderRow = row
            body.addView(row)
            fun updateDestVisibility() {
                val isSaf = !supportsGallery || spinner.selectedItemPosition == 1
                row.visibility = if (isSaf) View.VISIBLE else View.GONE
                refreshSafLabel()
            }
            updateDestVisibility()
            spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) = updateDestVisibility()
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
        }

        body.addView(label("保存格式",13f,EditorPalette.muted))
        val format = Spinner(this).apply {
            tag = "export_format"
            adapter = ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,
                listOf("JPEG · 体积更小","TIFF · 8位 RGB，无损"))
            setSelection(if(preferences.getString("export.format","JPEG")=="TIFF") 1 else 0)
        }
        body.addView(format,LinearLayout.LayoutParams(-1,dp(52)))
        val qualityLabel = label("JPEG 质量",14f,EditorPalette.text)
        body.addView(qualityLabel)
        val quality = CatalogGlassSlider(this,environment).apply {
            tag = "export_quality"; max = 99
            progress = preferences.getInt("export.quality",98).coerceIn(1,100)-1
            contentDescription = "JPEG保存质量，1到100"
        }
        fun updateQuality() {
            val jpeg = format.selectedItemPosition==0
            quality.isEnabled = jpeg
            qualityLabel.text = if(jpeg) "JPEG 质量 ${quality.progress+1}" else "TIFF 无损保存 · 无需设置质量"
            qualityLabel.alpha = if(jpeg) 1f else .6f
        }
        quality.setOnSeekBarChangeListener(object:CatalogGlassSlider.OnSeekBarChangeListener {
            override fun onProgressChanged(bar:CatalogGlassSlider?,value:Int,fromUser:Boolean) {updateQuality()}
            override fun onStartTrackingTouch(bar:CatalogGlassSlider?) = Unit
            override fun onStopTrackingTouch(bar:CatalogGlassSlider?) = Unit
        })
        body.addView(quality,LinearLayout.LayoutParams(-1,dp(64)))
        body.addView(label("输出分辨率 · 保持比例，只缩小",14f,EditorPalette.text))
        val edges = listOf(0,6000,4000,3000,2000,1600,1080,-1)
        val storedEdge = preferences.getInt("export.longEdge",0).coerceIn(0,65535)
        val resolution = Spinner(this).apply {
            tag = "export_resolution"
            adapter = ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,
                listOf("原始尺寸","最长边 6000 像素","最长边 4000 像素","最长边 3000 像素",
                    "最长边 2000 像素","最长边 1600 像素","最长边 1080 像素","自定义最长边…"))
            setSelection(edges.indexOf(storedEdge).takeIf {it>=0} ?: edges.lastIndex)
        }
        body.addView(resolution,LinearLayout.LayoutParams(-1,dp(52)))
        val customEdge = EditText(this).apply {
            tag = "export_custom_edge"; hint = "最长边像素，1–65535"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setSingleLine(true); setTextColor(EditorPalette.text); setHintTextColor(EditorPalette.muted)
            if(storedEdge>0) setText(storedEdge.toString())
            visibility = if(resolution.selectedItemPosition==edges.lastIndex) View.VISIBLE else View.GONE
        }
        body.addView(customEdge,LinearLayout.LayoutParams(-1,dp(56)))
        body.addView(label("先完成调色、胶片、颗粒与边框，再缩小整张照片。低像素输出会让细颗粒自然融合；想保留明显颗粒，可提高颗粒尺寸后再导出。\n\nTIFF 当前为 8 位 RGB，无损但文件较大；不增加原图的色彩位深。",12f,EditorPalette.muted).apply {
            setPadding(0,dp(8),0,dp(12))
        })
        if (ExperimentalLab.isAvailable) {
            if (!batch) {
                pendingExportWatermark = postSettings.experimental.watermark
                pendingContactSheetMode = false
            } else {
                pendingExportWatermark = postSettings.experimental.watermark
                pendingExportContactSheet = postSettings.experimental.contactSheet
            }
            ExperimentalLab.facade.createWatermarkOptionsView(
                context = this,
                initialWatermark = pendingExportWatermark,
                initialSheet = pendingExportContactSheet,
                initialContactSheetMode = batch && pendingContactSheetMode,
                showContactSheetControls = batch,
                onWatermarkChanged = { wm -> pendingExportWatermark = wm },
                onContactSheetChanged = { sheet, enabled ->
                    pendingExportContactSheet = sheet
                    pendingContactSheetMode = enabled
                },
            )?.let { wmView ->
                body.addView(wmView, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(8) })
            }
        }
        format.onItemSelectedListener = object:AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long) {updateQuality()}
            override fun onNothingSelected(parent:AdapterView<*>?) = Unit
        }
        resolution.onItemSelectedListener = object:AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long) {
                customEdge.visibility = if(position==edges.lastIndex) View.VISIBLE else View.GONE
            }
            override fun onNothingSelected(parent:AdapterView<*>?) = Unit
        }
        fun captureExportSettings(): ExportSettings? {
            val edge = if(resolution.selectedItemPosition==edges.lastIndex) {
                val value = customEdge.text.toString().toIntOrNull()
                if(value==null || value !in 1..65535) {
                    customEdge.error = "请输入1到65535之间的像素数"
                    return null
                }
                value
            } else edges[resolution.selectedItemPosition]
            val captured = ExportSettings(
                format = if(format.selectedItemPosition==0) ExportFormat.JPEG else ExportFormat.TIFF,
                jpegQuality = quality.progress+1,
                maxLongEdge = edge,
                watermark = if (ExperimentalLab.isAvailable) pendingExportWatermark else WatermarkOptions(),
                contactSheet = if (ExperimentalLab.isAvailable) pendingExportContactSheet else ContactSheetOptions(),
                contactSheetMode = ExperimentalLab.isAvailable && batch && pendingContactSheetMode,
            )
            pendingExportSettings = captured
            preferences.edit().putString("export.format",captured.format.name)
                .putInt("export.quality",captured.jpegQuality)
                .putInt("export.longEdge",edge).apply()
            return captured
        }

        var launched = false
        val dialog = AlertDialog.Builder(this)
            .setView(catalogSheet(this, environment, panel, fillAvailableHeight = true)).create()
        exportSettingsDialog = dialog

        if (!batch && Build.VERSION.SDK_INT >= 29) {
            panel.addView(CatalogGlassButton(this, environment, true).apply {
                text = "直接保存到相册"; tag = "export_to_gallery"
                setOnClickListener {
                    val captured = captureExportSettings() ?: return@setOnClickListener
                    val uri = sourceUri ?: return@setOnClickListener
                    val name = libraryPhotos.firstOrNull { it.id == activePhotoId }?.displayName
                    val item = BatchPhotoItem(
                        uri = uri,
                        settings = BatchPhotoSettings(film, pendingExportIntensity, pendingExportGrain, pendingExportPost, captured),
                        displayName = name,
                    )
                    launched = true
                    choosingDestination = false
                    pendingExportFilm = null
                    dialog.dismiss()
                    exportBatchItems(listOf(item), MediaStoreBatchPhotoDestination(applicationContext), "系统相册 (Pictures/CXO FilmPack)")
                }
            }, LinearLayout.LayoutParams(-1, dp(64)).apply { bottomMargin = dp(4) })
        }

        panel.addView(CatalogGlassButton(this, environment, batch || Build.VERSION.SDK_INT < 29).apply {
            text = if (batch) "开始批量导出 · $batchCount 张" else "另存为文件…"
            tag = "export_confirm"
            setOnClickListener {
                val captured = captureExportSettings() ?: return@setOnClickListener
                if (batch) {
                    val supportsGallery = Build.VERSION.SDK_INT >= 29
                    val mode = destSpinner?.selectedItemPosition ?: 0
                    preferences.edit().putInt("export.batchDestMode", mode).apply()
                    val useGallery = supportsGallery && mode == 0
                    val items = pendingExportTargetPhotos.mapNotNull { photo ->
                        val resolvedFilm = filmForToken(photo.recipe.filmToken) ?: film
                        BatchPhotoItem(
                            uri = photo.uri,
                            settings = BatchPhotoSettings(
                                film = resolvedFilm,
                                intensity = photo.recipe.intensity,
                                grain = photo.recipe.grain,
                                post = photo.recipe.post,
                                export = captured,
                            ),
                            displayName = photo.displayName,
                        )
                    }
                    if (items.isEmpty()) return@setOnClickListener
                    launched = true
                    dialog.dismiss()
                    if (useGallery) {
                        choosingDestination = false
                        pendingExportTargetPhotos = emptyList()
                        exitMultiSelect()
                        exportBatchItems(items, MediaStoreBatchPhotoDestination(applicationContext), "系统相册 (Pictures/CXO FilmPack)")
                    } else {
                        val existingTree = safTreeUri
                        if (hasValidPersistedSafTree(existingTree) && existingTree != null) {
                            choosingDestination = false
                            pendingExportTargetPhotos = emptyList()
                            exitMultiSelect()
                            exportBatchItems(items, DocumentBatchPhotoDestination(applicationContext, existingTree), "文件夹 · ${safTreeLabel.ifBlank { "自定义目录" }}")
                        } else {
                            pendingBatchItems = items
                            safPickerForSettingsOnly = false
                            launchBatchDestination()
                        }
                    }
                } else {
                    launched = true
                    dialog.dismiss()
                    launchExportDestination(film)
                }
            }
        }, LinearLayout.LayoutParams(-1, dp(62)))
        panel.addView(button("取消","export_cancel",environment) {dialog.dismiss()},LinearLayout.LayoutParams(-1,dp(54)))
        dialog.setOnDismissListener {
            exportSettingsDialog = null
            safPickerLabelView = null
            if(!launched) {
                choosingDestination = false; pendingExportFilm = null
                if(batch) pendingExportTargetPhotos = emptyList()
                if(!destroyed) updateControls()
            }
        }
        updateQuality()
        attachDialogOwners(dialog); dialog.show(); styleSheet(dialog)
        dialog.window?.apply {
            setLayout(-1,(resources.displayMetrics.heightPixels*.82f).toInt())
            clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
    }

    private fun launchExportDestination(film:FilmChoice) {
        val safeName = film.name.replace(Regex("""[^\p{L}\p{N}._-]+"""), "-").trim('-').take(60)
        val tiff = pendingExportSettings.format==ExportFormat.TIFF
        try {
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                type = if(tiff) "image/tiff" else "image/jpeg"
                addCategory(Intent.CATEGORY_OPENABLE)
                putExtra(Intent.EXTRA_TITLE, "cxo-$safeName.${if(tiff) "tif" else "jpg"}")
            }, REQUEST_EXPORT)
        } catch (_: Exception) {
            choosingDestination = false; pendingExportFilm = null
            status.text = "无法打开保存位置，请稍后重试。"
            updateControls()
        }
    }

    private fun launchBatchDestination() {
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
            }, REQUEST_BATCH_DESTINATION)
        } catch (_: Exception) {
            finishBatchSelection("无法打开保存文件夹，请稍后重试。")
        }
    }

    private fun grainDisplayName(identifier: String): String = films.firstOrNull { it.token == identifier }?.name ?: identifier

    private fun chooseGrainPack() {
        if (exporting || importingPack || choosingDestination) return
        choosingDestination=true; updateControls()
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                type="*/*"; addCategory(Intent.CATEGORY_OPENABLE)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                putExtra(Intent.EXTRA_TITLE,"选择 native-grain8-v1.cxograinpack")
            },REQUEST_GRAIN_PACK)
        } catch (_: Exception) {
            choosingDestination=false;status.text="无法打开资源包选择器";updateControls()
        }
    }

    /** Same bounded content-URI import used by the system picker. */
    fun importGrainPack(uri: Uri) {
        if (destroyed || importingPack || exporting || choosingDestination || processor == null) return
        imageGeneration.incrementAndGet(); loading=false
        previewGeneration.incrementAndGet(); rendering=false
        importingPack=true; packCancelled.set(false)
        progress.progress=0;status.text="正在导入颗粒资源包…";updateControls()
        worker.execute {
            try {
                val identifiers=requireNotNull(grainStore).importPack(uri,{ percent -> runOnUiThread {
                    if (!destroyed && importingPack) progress.progress=percent
                } },{ destroyed || packCancelled.get() })
                runOnUiThread {
                    if (!destroyed) {
                        grainIdentifiers=identifiers;importingPack=false
                        status.text="已安装 ${identifiers.size}种颗粒 · 点击颗粒设置开启"
                        updateControls()
                        if (grainSettings.enabled || rendered == null) sourceUri?.let(::loadPhoto)
                    }
                }
            } catch (failure: Exception) {
                runOnUiThread {
                    if (!destroyed) {
                        importingPack=false
                        status.text=if (failure is CancellationException) "已取消资源包导入，原资源包保留"
                            else "导入失败，原资源包保留：${failure.message}"
                        updateControls()
                    }
                }
            }
        }
    }

    private fun showGrainSettings() {
        if (exporting || importingPack || choosingDestination) return
        if (grainIdentifiers.isEmpty()) {
            AlertDialog.Builder(this).setTitle("内置颗粒尚未就绪")
                .setMessage("请重新打开应用重试，并检查可用存储空间。若仍失败，可重新安装完整安装包。")
                .setPositiveButton("知道了",null)
                .setNeutralButton("关闭颗粒") { _,_ ->
                    grainSettings=grainSettings.copy(enabled=false);grainSettings.save(preferences)
                    persistActiveRecipe(true);updateControls();sourceUri?.let { loadPhotoInternal(it) }
                }
                .setNegativeButton("取消",null).show()
            return
        }
        grainDialog?.dismiss()
        val current=grainSettings
        var committed=false
        var ready=false
        var publishing=false
        var publish:(Boolean)->Boolean={false}
        val dialogEnvironment=CatalogGlassEnvironment().apply {bitmap=glassEnvironment.bitmap}
        val panel=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL;clipChildren=false;clipToPadding=false
            isFocusable=true;isFocusableInTouchMode=true;defaultFocusHighlightEnabled=false
            setPadding(dp(16),dp(8),dp(16),dp(8))
        }
        val enabled=CatalogGlassToggle(this,dialogEnvironment).apply { text="启用颗粒";isChecked=current.enabled;tag="grain_enabled" }
        panel.addView(enabled,LinearLayout.LayoutParams(-1,dp(76)))
        panel.addView(label("颗粒类型",13f,EditorPalette.muted))
        val identifiers=listOf("")+grainIdentifiers.sortedBy { grainDisplayName(it) }
        val source=Spinner(this).apply {
            tag="grain_source"
            adapter=ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,
                identifiers.map { if (it.isEmpty()) "跟随当前胶片" else grainDisplayName(it) })
            setSelection(identifiers.indexOf(current.identifier).coerceAtLeast(0))
        }
        panel.addView(source)
        panel.addView(label("没有跟随映射的风格，请明确选择一种颗粒。",12f,EditorPalette.muted))
        val value=label("颗粒强度 ${current.intensity}",13f,EditorPalette.muted)
        panel.addView(value)
        val strength=CatalogGlassSlider(this,dialogEnvironment).apply {
            tag="grain_intensity";max=200;progress=current.intensity;contentDescription="颗粒强度，0到200"
            var tracking=false
            setOnSeekBarChangeListener(object: CatalogGlassSlider.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: CatalogGlassSlider?,p: Int,user: Boolean) { value.text="颗粒强度 $p";publish(tracking) }
                override fun onStartTrackingTouch(bar: CatalogGlassSlider?) {tracking=true}
                override fun onStopTrackingTouch(bar: CatalogGlassSlider?) {tracking=false;publish(false)}
            })
        }
        panel.addView(strength,LinearLayout.LayoutParams(-1,dp(64)))
        panel.addView(label("颗粒尺寸",13f,EditorPalette.muted))
        val formats=NativeGrain8Geometry.Format.entries
        val format=Spinner(this).apply {
            tag="grain_format"
            adapter=ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,
                listOf("自动 · 24×36","自动 · 中画幅","自动 · 大画幅","手动"))
            setSelection(formats.indexOf(current.format))
        }
        panel.addView(format)
        val manualValue=label("手动尺寸 ${current.manualSize}",13f,EditorPalette.muted)
        panel.addView(manualValue)
        val manual=CatalogGlassSlider(this,dialogEnvironment).apply {
            tag="grain_manual_size";max=9;progress=(current.manualSize*2).toInt()-1
            contentDescription="手动颗粒尺寸，0.5到5"
            var tracking=false
            setOnSeekBarChangeListener(object: CatalogGlassSlider.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: CatalogGlassSlider?,p: Int,user: Boolean) { manualValue.text="手动尺寸 ${(p+1)/2f}";publish(tracking) }
                override fun onStartTrackingTouch(bar: CatalogGlassSlider?) {tracking=true}
                override fun onStopTrackingTouch(bar: CatalogGlassSlider?) {tracking=false;publish(false)}
            })
        }
        panel.addView(manual,LinearLayout.LayoutParams(-1,dp(64)))
        manual.isEnabled=current.format==NativeGrain8Geometry.Format.MANUAL
        manualValue.alpha=if(manual.isEnabled)1f else .45f
        format.onItemSelectedListener=object: AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?,view: View?,position: Int,id: Long) {
                manual.isEnabled=formats[position]==NativeGrain8Geometry.Format.MANUAL
                manualValue.alpha=if (manual.isEnabled) 1f else .45f
                if(ready && formats[position]!=grainSettings.format)publish(false)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        var seed=current.seed
        val shuffle=button("重新随机", "grain_shuffle",dialogEnvironment) { }
        shuffle.setOnClickListener {
            seed=java.security.SecureRandom().nextInt().toLong() and 0xFFFFFFFFL
            shuffle.text="已重新随机";publish(false)
        }
        panel.addView(shuffle,LinearLayout.LayoutParams(-1,dp(64)).apply {topMargin=dp(8)})
        panel.addView(label("保存时会按原图分辨率呈现颗粒细节。",12f,EditorPalette.muted))
        fun updatePreview(tracking:Boolean) {
            if(loading)return
            if (original != null) renderPreview(tracking)
            else sourceUri?.let { loadPhotoInternal(it) }
        }
        var lastPublished=current
        publish=publish@ {tracking ->
            if(!ready || publishing)return@publish false
            val candidate=GrainSettings(enabled.isChecked,identifiers[source.selectedItemPosition.coerceAtLeast(0)],strength.progress,
                formats[format.selectedItemPosition.coerceAtLeast(0)],(manual.progress+1)/2f,seed)
            val failure=if(candidate.enabled)runCatching {candidate.resolve(requireNotNull(selectedFilm),grainIdentifiers)}.exceptionOrNull() else null
            if(failure!=null) {
                Toast.makeText(this,failure.message,Toast.LENGTH_LONG).show()
                publishing=true;enabled.isChecked=grainSettings.enabled;publishing=false
                return@publish false
            }
            if(candidate!=lastPublished || !tracking) {
                grainSettings=candidate;lastPublished=candidate
                updatePreview(tracking);updateControls()
            }
            true
        }
        val footer=LinearLayout(this).apply {gravity=Gravity.END or Gravity.CENTER_VERTICAL;clipChildren=false;clipToPadding=false}
        val cancel=button("取消", "grain_cancel",dialogEnvironment) {grainDialog?.dismiss()}
        val apply=CatalogGlassButton(this,dialogEnvironment,true).apply {text="应用";tag="grain_apply"}
        footer.addView(cancel,LinearLayout.LayoutParams(dp(112),dp(64)))
        footer.addView(apply,LinearLayout.LayoutParams(dp(112),dp(64)))
        footer.setPadding(dp(8),dp(8),dp(8),dp(8))
        val grainScroll=SliderAxisScrollView(this).apply {
            tag="grain_settings_scroll"
            // This viewport must clip its scrolling content above the pinned
            // actions, while each glass control reserves its own optical gutter.
            clipChildren=true;clipToPadding=true;isVerticalScrollBarEnabled=false
            addOnLayoutChangeListener { view,_,_,_,_,_,_,_,_ ->
                view.clipBounds=android.graphics.Rect(0,0,view.width,view.height)
            }
            addView(panel)
        }
        val grainSheet=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL;clipChildren=false;clipToPadding=false
            addView(grainScroll,LinearLayout.LayoutParams(-1,0,1f))
            addView(footer,LinearLayout.LayoutParams(-1,dp(80)))
        }
        panel.requestFocus() // Do not auto-focus a slider and scroll the toggle behind the title.
        val dialog=AlertDialog.Builder(this).setTitle("颗粒设置")
            .setView(catalogSheet(this,dialogEnvironment,grainSheet)).create()
        grainDialog=dialog
        grainBeforeDialog=current
        dialog.setOnDismissListener {
            ready=false;grainDialog=null
            grainBeforeDialog=null
            if(!committed && grainSettings!=current) {
                grainSettings=current
                if(!destroyed) {updateControls();updatePreview(false)}
            }
        }
        dialog.setOnShowListener {
            panel.requestFocus();grainScroll.post {grainScroll.scrollTo(0,0)}
            apply.setOnClickListener {
                if (publish(false)) {
                    committed=true
                    grainBeforeDialog=null
                    grainSettings.save(preferences)
                    persistActiveRecipe(true)
                    dialog.dismiss()
                    updateControls()
                }
            }
            source.onItemSelectedListener=object:AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long) {
                    if(ready && identifiers[position]!=grainSettings.identifier)publish(false)
                }
                override fun onNothingSelected(parent:AdapterView<*>?) = Unit
            }
            enabled.onCheckedChange={if(ready)publish(false)}
            ready=true
        }
        attachDialogOwners(dialog)
        dialog.show()
        styleSheet(dialog)
        dialog.window?.apply {
            setLayout(-1,(resources.displayMetrics.heightPixels*.58f).toInt())
            setGravity(Gravity.BOTTOM);attributes=attributes.apply {dimAmount=0f}
        }
    }

    @Deprecated("Platform Activity result callback remains supported without extra dependencies")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_IMPORT_PHOTOS) {
            choosingDestination = false
            val selected = buildList {
                data?.clipData?.let { clip -> for (i in 0 until clip.itemCount) add(clip.getItemAt(i).uri) }
                data?.data?.let(::add)
            }.distinct()
            if (resultCode != RESULT_OK || selected.isEmpty()) {
                updateControls()
                refreshLibraryUi()
            } else {
                val existingUris = libraryPhotos.map { it.uriString }.toSet()
                val baseRecipe = PhotoRecipe(filmToken = defaultFilm()?.token ?: "", intensity = 100)
                val added = mutableListOf<LibraryPhoto>()
                var temporaryAccess = 0
                val wasEmpty = libraryPhotos.isEmpty()
                for (uri in selected) {
                    if (uri.scheme == "content") {
                        runCatching {
                            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        if (contentResolver.persistedUriPermissions.none { it.uri == uri && it.isReadPermission }) temporaryAccess++
                    }
                    if (uri.toString() !in existingUris) {
                        added += libraryStore.createEntry(uri, baseRecipe)
                    }
                }
                if (added.isNotEmpty()) {
                    libraryPhotos.addAll(0, added)
                    saveLibrary()
                }
                updateControls()
                refreshLibraryUi()
                if (wasEmpty && added.size == 1 && !multiSelectMode) {
                    openLibraryPhoto(added.first())
                } else if (added.isNotEmpty() && librarySaveFailure == null) {
                    Toast.makeText(this, "已导入 ${added.size} 张照片到图库", Toast.LENGTH_SHORT).show()
                } else if (added.isEmpty()) {
                    Toast.makeText(this, "所选照片已在图库中", Toast.LENGTH_SHORT).show()
                }
                if (temporaryAccess > 0) Toast.makeText(this,
                    "$temporaryAccess 张照片未获长期读取授权，重启后可能需要从文件重新选择。原图不会被复制。", Toast.LENGTH_LONG).show()
            }
        } else if (requestCode == REQUEST_BATCH_DESTINATION) {
            val directory = data?.data
            if (resultCode == RESULT_OK && directory != null) {
                runCatching {
                    when (data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)) {
                        Intent.FLAG_GRANT_READ_URI_PERMISSION -> contentResolver.takePersistableUriPermission(directory, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION -> contentResolver.takePersistableUriPermission(directory, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                        (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) ->
                            contentResolver.takePersistableUriPermission(directory, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    }
                }
                val labelText = formatSafTreeLabel(directory)
                val remembered = hasValidPersistedSafTree(directory)
                safTreeUri = directory.takeIf { remembered }
                safTreeLabel = if (remembered) labelText else ""
                preferences.edit()
                    .putString("export.safTreeUri", safTreeUri?.toString())
                    .putString("export.safTreeLabel", safTreeLabel)
                    .apply()
                safPickerLabelView?.text = if (remembered) "已记住文件夹：$labelText" else "本次文件夹：$labelText（下次需重新选择）"
                if (!remembered) Toast.makeText(this, "文件夹未获长期写入授权，下次导出需重新选择。", Toast.LENGTH_LONG).show()
                if (safPickerForSettingsOnly) {
                    safPickerForSettingsOnly = false
                } else {
                    val items = pendingBatchItems.toList()
                    pendingBatchItems = emptyList()
                    pendingExportTargetPhotos = emptyList()
                    choosingDestination = false
                    if (items.isNotEmpty() && processor != null) {
                        exitMultiSelect()
                        exportBatchItems(items, DocumentBatchPhotoDestination(applicationContext, directory), "文件夹 · $labelText")
                    } else finishBatchSelection("编辑状态已重建，请重新导出。")
                }
            } else {
                if (safPickerForSettingsOnly) {
                    safPickerForSettingsOnly = false
                } else {
                    finishBatchSelection(if (resultCode == RESULT_OK) "编辑状态已重建，请重新导出。" else "已取消批量保存")
                }
            }
        } else if (requestCode == REQUEST_GRAIN_PACK) {
            choosingDestination = false
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null) importGrainPack(uri)
            else { status.text="已取消资源包选择"; updateControls() }
        } else if (requestCode == REQUEST_PHOTO && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try {
                if (data.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0) {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            } catch (_: SecurityException) { /* Some image providers grant this session only. */ }
            loadPhoto(uri)
        } else if (requestCode == REQUEST_EXPORT) {
            choosingDestination = false
            val film = pendingExportFilm
            val exportIntensity = pendingExportIntensity
            pendingExportFilm = null
            val destination = data?.data
            if (resultCode == RESULT_OK && destination != null && film != null && processor != null && sourceUri != null) {
                exportPhoto(destination, film, exportIntensity,pendingExportGrain,pendingExportPreview)
            } else {
                if (resultCode == RESULT_OK && destination != null && destination != sourceUri) {
                    // The system may recreate the editor while its external picker is open.
                    // No render snapshot survives that event; remove the newly created empty
                    // document instead of leaving a misleading successful-looking file.
                    worker.execute { PhotoProcessor(applicationContext).use { it.deleteOutput(destination) } }
                    status.text = "编辑状态已重建，本次保存已取消；照片就绪后请重新导出。"
                } else status.text = "已取消保存"
                updateControls()
            }
        }
    }

    private fun exportPhoto(destination: Uri, film: FilmChoice, exportIntensity: Int,
                            settings: GrainSettings, metadata: PhotoGrainPreview?) {
        val uri = sourceUri ?: return
        val engine = processor ?: return
        val postSnapshot = pendingExportPost
        val exportSnapshot = pendingExportSettings
        previewGeneration.incrementAndGet()
        rendering = false
        previewBarrier.incrementAndGet();pendingPreview=null;previewInteraction=false
        exporting = true
        exportCancelled.set(false)
        progress.progress = 0
        status.text = "正在保存照片…请保持应用前台，退出编辑会取消保存。"
        updateControls()
        worker.execute {
            try {
                val lastProgress = AtomicInteger(-1)
                val layer = if (settings.enabled) {
                    val identifier=settings.resolve(film,grainIdentifiers)
                    requireNotNull(grainStore).prepare(engine.grainRequest(requireNotNull(metadata),film,
                        identifier,settings.format,settings.manualSize,settings.intensity,settings.seed,fullResolution=true))
                } else null
                val result = engine.export(uri, film, destination, { value ->
                    val percent = value.coerceIn(0, 100)
                    if (lastProgress.getAndSet(percent) != percent) runOnUiThread {
                        if (!destroyed && exporting) progress.progress = percent
                    }
                }, { destroyed || exportCancelled.get() }, intensity = exportIntensity,grain=layer,post=postSnapshot,settings=exportSnapshot)
                runOnUiThread {
                    if (!destroyed) {
                        exporting = false
                        val diagSummary = if (ExperimentalLab.isAvailable && result.diagnostics.isNotEmpty()) {
                            "\n提示：" + result.diagnostics.joinToString(" · ") { it.userMessage }
                        } else ""
                        if (ExperimentalLab.isAvailable && result.diagnostics.isNotEmpty()) {
                            showDiagnosticBanner(result.diagnostics)
                        }
                        status.text = "已保存 ${exportSnapshot.format.name} · ${result.width} × ${result.height} · ${formatSeconds(result.elapsedMillis)} 秒" +
                            (if (result.resized) "\n已按输出设置或处理尺寸限制缩小。" else "") + diagSummary
                        updateControls()
                    }
                }
            } catch (error: Exception) {
                if (destination != uri) engine.deleteOutput(destination)
                runOnUiThread {
                    if (!destroyed) {
                        exporting = false
                        status.text = if (exportCancelled.get() || error is CancellationException) "已取消保存" else "保存失败：${error.message}"
                        updateControls()
                    }
                }
            }
        }
    }

    private fun showBatchProgressDialog(total: Int, destinationLabel: String) {
        batchProgressDialog?.dismiss()
        batchCancelArmed = false
        val env = CatalogGlassEnvironment().apply { bitmap = glassEnvironment.bitmap }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(EditorPalette.surface)
            setPadding(dp(18), dp(16), dp(18), dp(12))
            clipChildren = false; clipToPadding = false
        }
        val titleView = label(if (total > 1) "正在批量导出 · $total 张" else "正在导出照片", 20f, EditorPalette.text).apply {
            tag = "batch_progress_title"
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        panel.addView(titleView)

        val itemRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, dp(10))
        }
        val thumbView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = EditorPalette.rounded(0xFF1A1410.toInt(), dp(10).toFloat())
            clipToOutline = true
        }
        itemRow.addView(thumbView, LinearLayout.LayoutParams(dp(58), dp(58)).apply { marginEnd = dp(12) })
        val detailCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val detailView = label("准备处理…", 13f, EditorPalette.text).apply {
            tag = "batch_progress_detail"
            maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }
        val statsView = label("目标：$destinationLabel", 11f, EditorPalette.muted).apply {
            tag = "batch_progress_stats"
            setPadding(0, dp(4), 0, 0)
        }
        detailCol.addView(detailView)
        detailCol.addView(statsView)
        itemRow.addView(detailCol, LinearLayout.LayoutParams(0, -2, 1f))
        panel.addView(itemRow)

        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progress = 0
            progressTintList = android.content.res.ColorStateList.valueOf(EditorPalette.accent)
        }
        panel.addView(bar, LinearLayout.LayoutParams(-1, dp(8)).apply { bottomMargin = dp(12) })

        val failureText = label("", 12f, EditorPalette.text).apply {
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val failureScroll = ScrollView(this).apply {
            visibility = View.GONE
            background = EditorPalette.rounded(0x28000000, dp(10).toFloat())
            addView(failureText)
        }
        panel.addView(failureScroll, LinearLayout.LayoutParams(-1, dp(140)).apply { bottomMargin = dp(10) })

        val actionBtn = button("取消导出", "batch_progress_action", env) {
            if (!batchExporting) {
                batchProgressDialog?.dismiss()
            } else if (total > 1 && !batchCancelArmed) {
                batchCancelArmed = true
                batchProgressCancel?.text = "再次点击确认取消"
            } else {
                cancelWork()
                batchProgressCancel?.isEnabled = false
                batchProgressCancel?.text = "正在取消…"
            }
        }
        panel.addView(actionBtn, LinearLayout.LayoutParams(-1, dp(60)))

        batchProgressThumb = thumbView
        batchProgressTitle = titleView
        batchProgressDetail = detailView
        batchProgressStats = statsView
        batchProgressBar = bar
        batchProgressCancel = actionBtn
        batchProgressFailureScroll = failureScroll
        batchProgressFailureText = failureText

        val dialog = AlertDialog.Builder(this).setView(catalogSheet(this, env, panel)).create()
        dialog.setCancelable(false)
        dialog.setCanceledOnTouchOutside(false)
        batchProgressDialog = dialog
        dialog.setOnDismissListener {
            batchProgressDialog = null
            batchProgressThumb = null; batchProgressTitle = null; batchProgressDetail = null
            batchProgressStats = null; batchProgressBar = null; batchProgressCancel = null
            batchProgressFailureScroll = null; batchProgressFailureText = null
        }
        attachDialogOwners(dialog); dialog.show(); styleSheet(dialog)
    }

    private fun exportBatchItems(items: List<BatchPhotoItem>, destination: BatchPhotoDestination, destinationLabel: String) {
        val engine = processor ?: return
        val identifiers = grainIdentifiers.toList()
        previewGeneration.incrementAndGet()
        previewBarrier.incrementAndGet();pendingPreview=null;previewInteraction=false
        rendering = false
        exporting = true; batchExporting = true
        exportCancelled.set(false)
        lastBatchPercent = 0; progress.progress = 0
        status.text = "准备导出 ${items.size} 张照片…"
        updateControls()
        showBatchProgressDialog(items.size, destinationLabel)
        worker.execute {
            try {
                val result = BatchPhotoExporter(applicationContext, engine, requireNotNull(grainStore), identifiers).runItems(
                    items, destination, { state ->
                        runOnUiThread {
                            if (!destroyed && batchExporting) {
                                lastBatchPercent = state.percent
                                progress.progress = state.percent
                                batchProgressBar?.progress = state.percent
                                state.uri?.let { u ->
                                    libraryPhotos.firstOrNull { it.uriString == u.toString() }?.let { lp ->
                                        libraryThumbs[lp.id]?.let { bmp -> batchProgressThumb?.setImageBitmap(bmp) }
                                    }
                                }
                                if (!exportCancelled.get()) {
                                    status.text = "${state.index}/${state.total} · ${state.name} · ${state.itemPercent}%\n" +
                                        "已保存 ${state.succeeded} · 失败 ${state.failed} · ${formatSeconds(state.elapsedMillis)} 秒"
                                    batchProgressDetail?.text = "${state.index} / ${state.total} · ${state.name} · ${state.itemPercent}%"
                                    batchProgressStats?.text = "已保存 ${state.succeeded} · 失败 ${state.failed} · ${formatSeconds(state.elapsedMillis)} 秒"
                                }
                            }
                        }
                    }, { destroyed || exportCancelled.get() })
                runOnUiThread {
                    if (!destroyed) {
                        exporting = false; batchExporting = false
                        val diagSuffix = if (ExperimentalLab.isAvailable && result.diagnostics.isNotEmpty()) {
                            "\n提示：" + result.diagnostics.joinToString(" · ") { it.userMessage }
                        } else ""
                        if (ExperimentalLab.isAvailable && result.diagnostics.isNotEmpty()) {
                            showDiagnosticBanner(result.diagnostics)
                        }
                        val summary = "${if(result.cancelled) "已取消导出" else "导出完成"} · 已保存 ${result.succeeded} · 失败 ${result.failures.size}" +
                            if(result.remaining > 0) " · 未处理 ${result.remaining}" else ""
                        status.text = "$summary\n${formatSeconds(result.elapsedMillis)} 秒$diagSuffix"
                        batchProgressTitle?.text = if (result.cancelled) "已取消导出" else "导出完成"
                        batchProgressBar?.progress = if (result.cancelled) lastBatchPercent else 100
                        batchProgressDetail?.text = "已保存 ${result.succeeded} 张到 $destinationLabel"
                        batchProgressStats?.text = "失败 ${result.failures.size}${if (result.remaining > 0) " · 未处理 ${result.remaining}" else ""} · 用时 ${formatSeconds(result.elapsedMillis)} 秒"
                        val notes = buildList {
                            result.failures.forEach { add("${it.name}\n${it.reason}") }
                            if (ExperimentalLab.isAvailable && result.diagnostics.isNotEmpty()) {
                                add("诊断说明：\n" + result.diagnostics.joinToString("\n") { "• ${it.userMessage}" })
                            }
                        }
                        if (notes.isNotEmpty()) {
                            batchProgressFailureText?.text = notes.joinToString("\n\n")
                            batchProgressFailureScroll?.visibility = View.VISIBLE
                        }
                        batchProgressCancel?.isEnabled = true
                        batchProgressCancel?.text = "完成"
                        batchProgressDialog?.setCancelable(true)
                        batchProgressDialog?.setCanceledOnTouchOutside(true)
                        updateControls()
                    }
                }
            } catch (failure: Exception) {
                runOnUiThread {
                    if (!destroyed) {
                        exporting = false; batchExporting = false
                        val msg = failure.message ?: "请重新选择保存位置"
                        status.text = "批量导出失败：$msg"
                        batchProgressTitle?.text = "导出失败"
                        batchProgressDetail?.text = msg
                        batchProgressCancel?.isEnabled = true
                        batchProgressCancel?.text = "关闭"
                        batchProgressDialog?.setCancelable(true)
                        batchProgressDialog?.setCanceledOnTouchOutside(true)
                        updateControls()
                    }
                }
            }
        }
    }

    private fun showBatchFailures(result: BatchPhotoResult) {
        val details = result.failures.joinToString("\n\n") { "${it.name}\n${it.reason}" }
        val scroll = ScrollView(this).apply {
            addView(label(details, 13f, EditorPalette.text).apply {setPadding(dp(20),dp(12),dp(20),dp(12))})
        }
        val dialog = AlertDialog.Builder(this).setTitle("未能处理的照片 · ${result.failures.size}")
            .setView(scroll).setPositiveButton("完成", null).create()
        batchResultDialog = dialog
        dialog.setOnDismissListener {batchResultDialog = null}
        attachDialogOwners(dialog);dialog.show();styleSheet(dialog)
        dialog.window?.setLayout(-1, minOf(dp(500), (resources.displayMetrics.heightPixels*.7f).toInt()))
    }

    private fun cancelWork() {
        if (importingPack) {
            packCancelled.set(true); cancelButton.isEnabled=false; status.text="正在取消资源包导入…"
            return
        }
        if (exporting) {
            exportCancelled.set(true)
            cancelButton.isEnabled = false
            status.text = if (batchExporting) "正在取消批量处理…已保存的照片会保留。" else "正在取消保存…"
            return
        }
        if (loading) {
            imageGeneration.incrementAndGet()
            sourceUri = null
            loading = false
        }
        previewGeneration.incrementAndGet()
        rendering = false
        status.text = "已取消"
        previewBarrier.incrementAndGet();pendingPreview=null;previewInteraction=false
        updatePhoto()
        updateControls()
    }

    private fun updatePhoto() {
        val bitmap = if (showOriginal || rendered == null) original else rendered
        photo.setImageBitmap(bitmap)
        glassEnvironment.bitmap=bitmap
        photo.comparisonEnabled=rendered!=null && !loading && !rendering
        placeholder.visibility = if (bitmap == null) View.VISIBLE else View.GONE
        photo.contentDescription = if (showOriginal || rendered == null) "原图预览" else "胶片效果预览"
        photoInfo.text = original?.let {
            "预览 ${it.width} × ${it.height} · ${if (showOriginal || rendered == null) "原图" else "胶片效果"}"
        } ?: ""
        updateHistogramVisibility()
        if (inCompositionMode) {
            photo.post { if (!destroyed && inCompositionMode) syncCompositionOverlayGeometry() }
        }
        // Keep normal strong references until no view or worker needs a bitmap. Android's GC
        // reclaims replaced/stale previews; explicit recycle could invalidate an in-flight draw.
    }

    private fun updateControls() {
        val locked = exporting || choosingDestination || importingPack
        importButton.isEnabled = processor != null && !locked
        filmButton.isEnabled = films.isNotEmpty() && !locked
        filmButton.text = selectedFilm?.let {
            "${it.name} · ${it.category}${if (it.experimental) " · 实验" else ""}"
        } ?: "选择胶片"
        filmModuleButton.isEnabled=!locked
        if (::grainModuleButton.isInitialized) grainModuleButton.isEnabled=!locked
        postModuleButton.isEnabled=!locked
        bokehModuleButton?.isEnabled=!locked
        portraitModuleButton?.isEnabled=!locked
        compositionModuleButton?.isEnabled=!locked
        aiModuleButton?.isEnabled=!locked
        postPanel?.isEnabled=!locked
        exportButton.isEnabled = precisePreviewReady && rendered != null && selectedFilm != null && !loading && !rendering && !locked
        (depthButton as? TextView)?.text = if (postSettings.lens == null) "虚化" else "虚化 ✓"
        depthButton?.isEnabled = exportButton.isEnabled || (postSettings.lens != null && original != null && !locked && !rendering && !loading)
        depthButton?.alpha = if (exportButton.isEnabled) 1f else .5f
        depthButton?.visibility = if (original == null || inCompositionMode) View.GONE else View.VISIBLE
        intensitySlider.isEnabled = original != null && !locked
        resetIntensityButton.isEnabled = original != null && !locked && intensity != 100
        grainButton.isEnabled = processor != null && !locked
        if (::editorRecipeButton.isInitialized) editorRecipeButton.isEnabled = processor != null && !locked
        val grainText = if (!grainSettings.enabled) "颗粒 · 关闭" else
            "颗粒 ${grainSettings.intensity} · " + if (grainSettings.identifier.isEmpty()) "跟随胶片" else grainDisplayName(grainSettings.identifier)
        grainButton.text = grainText
        grainSummaryLabel?.text = if (!grainSettings.enabled) "当前未开启胶片颗粒 · 点击下方配置" else "当前：$grainText"
        updateFilmStrip()
        if (!inEditor) refreshLibraryUi()
        updateBusyIndicators(locked)
    }

    private fun updateBusyIndicators(locked: Boolean) {
        val busy = loading || rendering || exporting || importingPack
        if (!busy && librarySaveFailure != null) status.text = "图库保存失败：$librarySaveFailure。当前设置仍在内存中，请从图库重试。"
        editorStatusOverlay?.visibility = if (busy || status.text.isNotBlank()) View.VISIBLE else View.GONE
        if(busy)window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if(!busy && !locked && ::filmScroll.isInitialized) {
            // Resume viewport work after cancellation, failed render or export too.
            filmScroll.removeCallbacks(thumbnailRefresh);filmScroll.postDelayed(thumbnailRefresh,90)
        }
        progress.visibility = if (busy) View.VISIBLE else View.GONE
        progress.isIndeterminate = loading
        if(batchExporting) progress.progress = lastBatchPercent
        cancelButton.visibility = if (busy) View.VISIBLE else View.GONE
        cancelButton.isEnabled = busy && !(exporting && exportCancelled.get()) && !(importingPack && packCancelled.get())
    }

    override fun onSaveInstanceState(outState: Bundle) {
        persistActiveRecipe(markEdited = false)
        super.onSaveInstanceState(outState)
        outState.putString("uri", sourceUri?.toString())
        outState.putString("film", selectedFilm?.token ?: restoredFilmToken)
        outState.putInt("intensity", intensity)
        outState.putBoolean("inEditor", inEditor)
        outState.putString("activePhotoId", activePhotoId)
    }

    override fun onPause() {
        persistActiveRecipe(markEdited = false)
        photo.cancelComparison()
        super.onPause()
    }

    override fun onDestroy() {
        destroyed = true
        depthDialog?.dismiss()
        histogramGeneration.incrementAndGet()
        imageGeneration.incrementAndGet()
        previewGeneration.incrementAndGet()
        exportCancelled.set(true)
        previewBarrier.incrementAndGet();pendingPreview=null
        cancelDebouncedPreview()
        hideLoupeRunnable?.let { previewScheduleHandler.removeCallbacks(it) }
        packCancelled.set(true)
        exportSettingsDialog?.dismiss()
        libraryRecoveryDialog?.dismiss()
        batchResultDialog?.dismiss();importSourceDialog?.dismiss()
        recipeMenuDialog?.dismiss();copyMaskDialog?.dismiss();batchProgressDialog?.dismiss()
        postDialog?.dismiss()
        filmInfoDialog?.dismiss()
        filmDialog?.dismiss()
        grainDialog?.dismiss()
        if(::filmScroll.isInitialized)filmScroll.removeCallbacks(thumbnailRefresh)
        photo.setImageDrawable(null)
        original = null
        rendered = null
        cacheDialog?.dismiss()
        previewIO.shutdown()
        thumbExecutor.shutdownNow()
        histogramExecutor.shutdownNow()
        libraryThumbs.values.forEach { it.recycle() }
        libraryThumbs.clear()
        // Queued work observes destroyed/generation flags, then the same worker
        // closes resources. Do not race a close against an active preparation.
        worker.execute { previewBaseCache.close();grainStore?.close(); grainStore=null; processor?.close(); processor=null }
        worker.shutdown()
        super.onDestroy()
    }

    private fun formatSeconds(millis: Long) = String.format(java.util.Locale.ROOT, "%.1f", millis / 1000.0)

    private fun updateIntensityLabel() {
        if (!::intensityValue.isInitialized) return
        intensityValue.text = "强度 $intensity"
        intensityValue.contentDescription = "胶片强度 $intensity"
        if (::intensitySlider.isInitialized && intensitySlider.progress != intensity) {
            intensitySlider.progress = intensity
        }
        if (::resetIntensityButton.isInitialized) resetIntensityButton.isEnabled = original != null && !exporting && !choosingDestination && intensity != 100
    }

    private fun setIntensity(value: Int, render: Boolean) {
        if (exporting || choosingDestination) return
        intensity = value.coerceIn(0, 200)
        applyingIntensity = true
        updateIntensityLabel()
        if (::intensitySlider.isInitialized && intensitySlider.progress != intensity) intensitySlider.progress = intensity
        applyingIntensity = false
        persistActiveRecipe(true)
        if (render && original != null) renderPreview() else updateControls()
    }

    companion object {
        private const val REQUEST_PHOTO = 101
        private const val REQUEST_EXPORT = 102
        private const val REQUEST_GRAIN_PACK = 103
        private const val REQUEST_IMPORT_PHOTOS = 104
        private const val REQUEST_BATCH_DESTINATION = 105
    }

    // ==================== EXPERIMENTAL 1.2.0 WORKBENCH MODULES ====================

    private fun setupExperimentalPreviewOverlays(preview: FrameLayout) {
        val overlay = object : View(this) {
            private val reticlePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                style = android.graphics.Paint.Style.STROKE
                strokeWidth = dp(2).toFloat()
                color = EditorPalette.accent
            }
            private val spotPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                style = android.graphics.Paint.Style.STROKE
                strokeWidth = dp(1.5f.roundToInt()).toFloat()
                color = 0xCCFFFFFF.toInt()
            }
            override fun onDraw(canvas: android.graphics.Canvas) {
                super.onDraw(canvas)
                val rect = photoDisplayRect() ?: return
                if (editorModule == 3 && postSettings.lens?.enabled == true) {
                    val l = postSettings.lens!!
                    val cx = rect.left + l.x * rect.width()
                    val cy = rect.top + l.y * rect.height()
                    val r = dp(16).toFloat()
                    canvas.drawCircle(cx, cy, r, reticlePaint)
                    canvas.drawCircle(cx, cy, dp(3).toFloat(), reticlePaint)
                }
                if (editorModule == 4 && portraitSection == PortraitSectionTab.BLEMISH) {
                    for (spot in postSettings.experimental.portrait.blemishSpots) {
                        val sx = rect.left + spot.x * rect.width()
                        val sy = rect.top + spot.y * rect.height()
                        canvas.drawCircle(sx, sy, (spot.radius * rect.width()).coerceAtLeast(dp(5).toFloat()), spotPaint)
                    }
                }
            }
            override fun onTouchEvent(event: MotionEvent): Boolean {
                val rect = photoDisplayRect() ?: return false
                if (rect.width() <= 1f || rect.height() <= 1f) return false
                val nx = ((event.x - rect.left) / rect.width()).coerceIn(0f, 1f)
                val ny = ((event.y - rect.top) / rect.height()).coerceIn(0f, 1f)
                if (editorModule == 3 && postSettings.lens?.enabled == true) {
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                            val current = postSettings.lens ?: return false
                            postSettings = postSettings.copy(lens = current.copy(x = nx, y = ny))
                            invalidate()
                            showFocusLoupe(nx, ny, event.x)
                            renderPreview(interactive = true)
                            return true
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            val current = postSettings.lens ?: return false
                            postSettings = postSettings.copy(lens = current.copy(x = nx, y = ny))
                            invalidate()
                            scheduleHideFocusLoupe()
                            persistActiveRecipe(true)
                            renderPreview(interactive = false)
                            return true
                        }
                    }
                } else if (editorModule == 4 && portraitSection == PortraitSectionTab.BLEMISH && blemishBrushActive) {
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) return true
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        val curP = postSettings.experimental.portrait
                        val nextSpots = curP.blemishSpots + BlemishSpot(nx, ny, blemishBrushSize.normalizedRadius)
                        val nextPortrait = curP.copy(enabled = true, blemishSpots = nextSpots).clamped()
                        postSettings = postSettings.copy(
                            experimental = postSettings.experimental.copy(portrait = nextPortrait),
                        )
                        invalidate()
                        refreshPortraitUi?.invoke()
                        persistActiveRecipe(true)
                        renderPreview()
                        return true
                    }
                }
                return false
            }
        }.apply {
            tag = "experimental_canvas_overlay"
            visibility = View.GONE
        }
        canvasOverlayView = overlay
        preview.addView(overlay, FrameLayout.LayoutParams(-1, -1))

        val compOverlay = ExperimentalLab.facade.createCompositionOverlay(this)?.apply {
            visibility = View.GONE
        }
        compositionOverlayView = compOverlay
        if (compOverlay != null) {
            preview.addView(compOverlay, FrameLayout.LayoutParams(-1, -1))
        }
        photo.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (inCompositionMode) syncCompositionOverlayGeometry()
        }

        val loupeImg = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        focusLoupeImage = loupeImg
        val loupeCrosshair = object : View(this) {
            private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = EditorPalette.accent
                strokeWidth = dp(1.5f.roundToInt()).toFloat()
                style = android.graphics.Paint.Style.STROKE
            }
            override fun onDraw(canvas: android.graphics.Canvas) {
                super.onDraw(canvas)
                val cx = width * 0.5f; val cy = height * 0.5f
                canvas.drawCircle(cx, cy, dp(10).toFloat(), p)
                canvas.drawLine(cx - dp(16), cy, cx + dp(16), cy, p)
                canvas.drawLine(cx, cy - dp(16), cx, cy + dp(16), p)
            }
        }
        val loupeBox = FrameLayout(this).apply {
            tag = "focus_loupe"
            visibility = View.GONE
            background = EditorPalette.rounded(0xEE18120E.toInt(), dp(64).toFloat(), EditorPalette.accent)
            setPadding(dp(3), dp(3), dp(3), dp(3))
            clipToOutline = true
            addView(loupeImg, FrameLayout.LayoutParams(-1, -1))
            addView(loupeCrosshair, FrameLayout.LayoutParams(-1, -1))
        }
        focusLoupeContainer = loupeBox
        preview.addView(loupeBox, FrameLayout.LayoutParams(dp(128), dp(128), Gravity.TOP or Gravity.START).apply {
            setMargins(dp(14), dp(14), dp(14), 0)
        })

        val banner = TextView(this).apply {
            tag = "experimental_diagnostic_banner"
            textSize = 11.5f
            setTextColor(EditorPalette.text)
            background = EditorPalette.rounded(0xE6302218.toInt(), dp(12).toFloat(), 0x88E89E54.toInt())
            setPadding(dp(12), dp(8), dp(12), dp(8))
            visibility = View.GONE
            setOnClickListener { visibility = View.GONE }
        }
        diagnosticBanner = banner
        preview.addView(banner, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply {
            setMargins(dp(12), dp(62), dp(12), 0)
        })
    }

    private fun photoDisplayRect(): android.graphics.RectF? {
        val d = photo.drawable ?: return null
        if (d.intrinsicWidth <= 0 || d.intrinsicHeight <= 0) return null
        val rect = android.graphics.RectF(0f, 0f, d.intrinsicWidth.toFloat(), d.intrinsicHeight.toFloat())
        photo.imageMatrix.mapRect(rect)
        return rect
    }

    private fun syncCanvasOverlayState() {
        val overlay = canvasOverlayView ?: return
        val needsBokehPick = editorModule == 3 && postSettings.lens?.enabled == true && !inCompositionMode
        val needsBlemishPick = editorModule == 4 && portraitSection == PortraitSectionTab.BLEMISH && blemishBrushActive && !inCompositionMode
        overlay.visibility = if ((needsBokehPick || needsBlemishPick) && original != null) View.VISIBLE else View.GONE
        overlay.invalidate()
    }

    private fun showDiagnosticBanner(items: List<ExperimentalDiagnosticItem>) {
        val banner = diagnosticBanner ?: return
        if (items.isEmpty()) return
        banner.text = items.distinctBy { it.code }.joinToString(" · ") { it.userMessage }
        banner.visibility = View.VISIBLE
    }

    private fun showFocusLoupe(nx: Float, ny: Float, touchX: Float) {
        val container = focusLoupeContainer ?: return
        val img = focusLoupeImage ?: return
        val bmp = rendered ?: original ?: return
        hideLoupeRunnable?.let { previewScheduleHandler.removeCallbacks(it) }
        val cropEdge = (minOf(bmp.width, bmp.height) / 4).coerceAtLeast(32)
        val cx = (nx * bmp.width).toInt().coerceIn(cropEdge / 2, (bmp.width - cropEdge / 2).coerceAtLeast(cropEdge / 2))
        val cy = (ny * bmp.height).toInt().coerceIn(cropEdge / 2, (bmp.height - cropEdge / 2).coerceAtLeast(cropEdge / 2))
        val left = (cx - cropEdge / 2).coerceIn(0, (bmp.width - cropEdge).coerceAtLeast(0))
        val top = (cy - cropEdge / 2).coerceIn(0, (bmp.height - cropEdge).coerceAtLeast(0))
        val w = cropEdge.coerceAtMost(bmp.width - left)
        val h = cropEdge.coerceAtMost(bmp.height - top)
        if (w > 0 && h > 0) {
            val patch = Bitmap.createBitmap(bmp, left, top, w, h)
            val zoomed = Bitmap.createScaledBitmap(patch, w * 2, h * 2, true)
            if (zoomed !== patch) patch.recycle()
            img.setImageBitmap(zoomed)
        }
        val params = container.layoutParams as FrameLayout.LayoutParams
        val wantEnd = touchX < (photo.width * 0.5f)
        val desiredGravity = Gravity.TOP or if (wantEnd) Gravity.END else Gravity.START
        if (params.gravity != desiredGravity) {
            params.gravity = desiredGravity
            container.layoutParams = params
        }
        container.visibility = View.VISIBLE
    }

    private fun scheduleHideFocusLoupe() {
        val container = focusLoupeContainer ?: return
        hideLoupeRunnable?.let { previewScheduleHandler.removeCallbacks(it) }
        val task = Runnable { container.visibility = View.GONE }
        hideLoupeRunnable = task
        previewScheduleHandler.postDelayed(task, 600L)
    }

    private fun expSliderRow(
        title: String,
        sliderTag: String,
        min: Int,
        max: Int,
        initial: Int,
        format: (Int) -> String = { it.toString() },
        onChanged: (Int, Boolean) -> Unit,
    ): Pair<LinearLayout, (Int) -> Unit> {
        var binding = false
        var tracking = false
        val valueLabel = label(format(initial), 11.5f, EditorPalette.accent).apply {
            gravity = Gravity.END
        }
        val slider = CatalogGlassSlider(this, glassEnvironment).apply {
            tag = sliderTag
            this.max = max - min
            progress = (initial - min).coerceIn(0, max - min)
            contentDescription = title
            setOnSeekBarChangeListener(object : CatalogGlassSlider.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: CatalogGlassSlider?, p: Int, fromUser: Boolean) {
                    val v = p + min
                    valueLabel.text = format(v)
                    if (!binding) onChanged(v, tracking)
                }
                override fun onStartTrackingTouch(bar: CatalogGlassSlider?) { tracking = true }
                override fun onStopTrackingTouch(bar: CatalogGlassSlider?) {
                    tracking = false
                    if (!binding) onChanged(progress + min, false)
                }
            })
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false; clipToPadding = false
            setPadding(dp(8), dp(2), dp(8), dp(2))
            val hdr = LinearLayout(this@MainActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(label(title, 12f, EditorPalette.text), LinearLayout.LayoutParams(0, -2, 1f))
                addView(valueLabel, LinearLayout.LayoutParams(-2, -2))
            }
            addView(hdr)
            addView(slider, LinearLayout.LayoutParams(-1, dp(48)))
        }
        val setter: (Int) -> Unit = { v ->
            binding = true
            slider.progress = (v - min).coerceIn(0, max - min)
            valueLabel.text = format(v.coerceIn(min, max))
            binding = false
        }
        return row to setter
    }

    private fun buildBokehModuleView(): View {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            tag = "bokeh_tools"
            clipChildren = false; clipToPadding = false
            setPadding(dp(8), dp(4), dp(8), dp(4))
            visibility = View.GONE
        }
        val lenses = ExperimentalLab.facade.availableLenses()
        var binding = false
        val enabledSwitch = CatalogGlassToggle(this, glassEnvironment).apply {
            text = "景深虚化（点按预览可对焦并放大 200%）"
            tag = "bokeh_enabled"
        }
        container.addView(enabledSwitch, LinearLayout.LayoutParams(-1, dp(62)))

        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val lensChips = linkedMapOf<String, TextView>()
        val chipScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipRow, FrameLayout.LayoutParams(-2, -2))
        }
        container.addView(chipScroll, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })

        val stops = listOf(0.95f, 1.2f, 1.4f, 1.8f, 2.0f, 2.8f, 4.0f, 5.6f, 8.0f)
        fun updateLensRecipe(fromDrag: Boolean, transform: (LensRecipe) -> LensRecipe) {
            if (binding || exporting || choosingDestination) return
            val base = postSettings.lens ?: LensRecipe(
                profile = lenses.firstOrNull()?.id ?: "SUMMILUX_50",
                aperture = 1.8f,
                x = 0.5f,
                y = 0.5f,
                enabled = true,
            )
            val next = transform(base).clamped()
            postSettings = postSettings.copy(lens = next)
            syncCanvasOverlayState()
            if (!fromDrag) persistActiveRecipe(true)
            if (original != null) renderPreview(fromDrag)
        }

        val (apRow, setAp) = expSliderRow("光圈", "bokeh_aperture", 0, stops.lastIndex, 3, { "ƒ/${stops[it]}" }) { idx, drag ->
            updateLensRecipe(drag) { it.copy(aperture = stops[idx], enabled = true) }
        }
        val (dofRow, setDof) = expSliderRow("景深宽度", "bokeh_dof_width", 2, 45, 14, { String.format(java.util.Locale.US, "%.2f", it / 100f) }) { v, drag ->
            updateLensRecipe(drag) { it.copy(dofWidth = v / 100f) }
        }
        val (catRow, setCat) = expSliderRow("口径蚀", "bokeh_cateye", 0, 100, 42, { "$it%" }) { v, drag ->
            updateLensRecipe(drag) { it.copy(catEye = v / 100f) }
        }
        val (swirlRow, setSwirl) = expSliderRow("旋焦", "bokeh_swirl", 0, 100, 14, { "$it%" }) { v, drag ->
            updateLensRecipe(drag) { it.copy(swirl = v / 100f) }
        }
        val (hiRow, setHi) = expSliderRow("高光光斑", "bokeh_highlight", 0, 100, 45, { "$it%" }) { v, drag ->
            updateLensRecipe(drag) { it.copy(highlightBoost = v / 100f) }
        }
        val (chrRow, setChr) = expSliderRow("色散", "bokeh_chromatic", 0, 100, 22, { "$it%" }) { v, drag ->
            updateLensRecipe(drag) { it.copy(chromatic = v / 100f) }
        }

        for (info in lenses) {
            val chip = label(info.title, 12.5f, EditorPalette.text).apply {
                tag = "bokeh_lens_${info.id}"
                setPadding(dp(12), dp(6), dp(12), dp(6))
                setOnClickListener {
                    updateLensRecipe(false) {
                        it.copy(profile = info.id, enabled = true, catEye = null, swirl = null, highlightBoost = null, chromatic = null)
                    }
                    refreshBokehUi?.invoke()
                }
            }
            lensChips[info.id] = chip
            chipRow.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        }

        enabledSwitch.onCheckedChange = { checked ->
            if (!binding) {
                if (checked) {
                    updateLensRecipe(false) { it.copy(enabled = true) }
                } else {
                    postSettings = postSettings.copy(lens = postSettings.lens?.copy(enabled = false))
                    syncCanvasOverlayState()
                    persistActiveRecipe(true)
                    if (original != null) renderPreview()
                }
                refreshBokehUi?.invoke()
            }
        }

        container.addView(apRow)
        container.addView(dofRow)
        container.addView(catRow)
        container.addView(swirlRow)
        container.addView(hiRow)
        container.addView(chrRow)

        refreshBokehUi = {
            binding = true
            val r = postSettings.lens
            enabledSwitch.isChecked = r?.enabled == true
            val activeId = r?.profile ?: lenses.firstOrNull()?.id ?: ""
            val activeInfo = lenses.firstOrNull { it.id == activeId } ?: lenses.firstOrNull()
            for ((id, chip) in lensChips) {
                val sel = id == activeId && (r?.enabled == true)
                chip.setTextColor(if (sel) EditorPalette.background else EditorPalette.text)
                chip.background = EditorPalette.rounded(if (sel) EditorPalette.accent else EditorPalette.surface, dp(14).toFloat(), 0x33D9B780)
            }
            val apIdx = stops.indices.minByOrNull { kotlin.math.abs(stops[it] - (r?.aperture ?: 1.8f)) } ?: 3
            setAp(apIdx)
            setDof(((r?.dofWidth ?: 0.14f) * 100f).roundToInt())
            setCat((((r?.catEye ?: activeInfo?.defaultCatEye ?: 0.42f)) * 100f).roundToInt())
            setSwirl((((r?.swirl ?: activeInfo?.defaultSwirl ?: 0.14f)) * 100f).roundToInt())
            setHi((((r?.highlightBoost ?: activeInfo?.defaultHighlightBoost ?: 0.45f)) * 100f).roundToInt())
            setChr((((r?.chromatic ?: activeInfo?.defaultChromatic ?: 0.22f)) * 100f).roundToInt())
            binding = false
        }
        refreshBokehUi?.invoke()
        return container
    }

    private fun buildPortraitModuleView(): View {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            tag = "portrait_tools"
            clipChildren = false; clipToPadding = false
            setPadding(dp(8), dp(4), dp(8), dp(4))
            visibility = View.GONE
        }
        var binding = false
        fun updatePortrait(fromDrag: Boolean, transform: (PortraitConfig) -> PortraitConfig) {
            if (binding || exporting || choosingDestination) return
            val nextP = transform(postSettings.experimental.portrait).clamped()
            postSettings = postSettings.copy(experimental = postSettings.experimental.copy(portrait = nextP))
            syncCanvasOverlayState()
            if (!fromDrag) persistActiveRecipe(true)
            if (original != null) renderPreview(fromDrag)
        }

        val topRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val enabledSwitch = CatalogGlassToggle(this, glassEnvironment).apply {
            text = "人像美颜精修"
            tag = "portrait_enabled"
            onCheckedChange = { checked ->
                if (!binding) updatePortrait(false) { it.copy(enabled = checked) }
            }
        }
        val resetSectionBtn = button("重置本组", "portrait_section_reset") {
            updatePortrait(false) { p ->
                when (portraitSection) {
                    PortraitSectionTab.BLEMISH -> p.copy(acne = 0, freckles = 0, deShine = 0, wrinkles = 0, blemishSpots = emptyList(), darkCircles = 0, smileLines = 0)
                    PortraitSectionTab.SKIN -> p.copy(smoothMode = PortraitSmoothMode.NEUTRAL_GRAY, smooth = 0, texture = 65, skinTone = 0, skinEven = 0, skinRosy = 0)
                    PortraitSectionTab.FACE -> p.copy(faceSlim = 0, vFace = 0, cheekboneSlim = 0, eyeEnlarge = 0, eyeBrighten = 0, teethWhiten = 0, lipTint = 0)
                    PortraitSectionTab.BODY -> p.copy(bodySlim = 0, waistSlim = 0, legLengthen = 0, headShrink = 0, limbSlim = 0)
                }
            }
            refreshPortraitUi?.invoke()
        }.apply { textSize = 11.5f }
        topRow.addView(enabledSwitch, LinearLayout.LayoutParams(0, dp(58), 1f))
        topRow.addView(resetSectionBtn, LinearLayout.LayoutParams(dp(92), dp(46)))
        container.addView(topRow)

        val missingModelHint = label("未检测到部分人像模型，点击此处前往模型管理导入 →", 11.5f, EditorPalette.accent).apply {
            tag = "portrait_missing_model_hint"
            setPadding(dp(8), dp(4), dp(8), dp(6))
            setOnClickListener {
                ExperimentalLab.facade.showModelManager(this@MainActivity) { refreshPortraitUi?.invoke() }
            }
        }
        container.addView(missingModelHint)

        val tabRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val sectionChips = linkedMapOf<PortraitSectionTab, TextView>()
        val sectionBodies = linkedMapOf<PortraitSectionTab, LinearLayout>()
        for (tab in PortraitSectionTab.entries) {
            val chip = label(tab.title, 12.5f, EditorPalette.text).apply {
                tag = "portrait_tab_${tab.name}"
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(6), dp(12), dp(6))
                setOnClickListener {
                    portraitSection = tab
                    refreshPortraitUi?.invoke()
                    syncCanvasOverlayState()
                }
            }
            sectionChips[tab] = chip
            tabRow.addView(chip, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(4) })
        }
        container.addView(tabRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })

        val setters = mutableListOf<() -> Unit>()
        fun addSlider(parent: LinearLayout, title: String, key: String, min: Int, max: Int, getter: (PortraitConfig) -> Int, writer: (PortraitConfig, Int) -> PortraitConfig) {
            val (row, set) = expSliderRow(title, "portrait_$key", min, max, getter(postSettings.experimental.portrait)) { v, drag ->
                updatePortrait(drag) { writer(it, v).copy(enabled = true) }
            }
            parent.addView(row)
            setters += { set(getter(postSettings.experimental.portrait)) }
        }

        // Section 1: 祛瑕
        val blemishBody = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        addSlider(blemishBody, "祛痘", "acne", 0, 100, { it.acne }, { p, v -> p.copy(acne = v) })
        addSlider(blemishBody, "祛斑", "freckles", 0, 100, { it.freckles }, { p, v -> p.copy(freckles = v) })
        addSlider(blemishBody, "去油光", "deShine", 0, 100, { it.deShine }, { p, v -> p.copy(deShine = v) })
        addSlider(blemishBody, "淡纹", "wrinkles", 0, 100, { it.wrinkles }, { p, v -> p.copy(wrinkles = v) })
        addSlider(blemishBody, "黑眼圈", "darkCircles", 0, 100, { it.darkCircles }, { p, v -> p.copy(darkCircles = v) })
        addSlider(blemishBody, "法令纹", "smileLines", 0, 100, { it.smileLines }, { p, v -> p.copy(smileLines = v) })
        val brushToggle = CatalogGlassToggle(this, glassEnvironment).apply {
            text = "点消瑕疵笔刷（轻点预览添加）"
            tag = "portrait_blemish_brush"
            onCheckedChange = { checked ->
                blemishBrushActive = checked
                syncCanvasOverlayState()
            }
        }
        blemishBody.addView(brushToggle, LinearLayout.LayoutParams(-1, dp(52)))
        val brushControls = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), 0, dp(6), dp(4)) }
        val brushChips = linkedMapOf<BlemishSpotBrushSize, TextView>()
        for (sz in BlemishSpotBrushSize.entries) {
            val chip = label("笔刷·${sz.title}", 12f, EditorPalette.text).apply {
                tag = "blemish_size_${sz.name}"
                setPadding(dp(10), dp(4), dp(10), dp(4))
                setOnClickListener {
                    blemishBrushSize = sz
                    refreshPortraitUi?.invoke()
                }
            }
            brushChips[sz] = chip
            brushControls.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        }
        val undoSpotBtn = button("撤销", "portrait_blemish_undo") {
            updatePortrait(false) { it.copy(blemishSpots = it.blemishSpots.dropLast(1)) }
            refreshPortraitUi?.invoke()
        }.apply { textSize = 11.5f }
        val clearSpotsBtn = button("清空", "portrait_blemish_clear") {
            updatePortrait(false) { it.copy(blemishSpots = emptyList()) }
            refreshPortraitUi?.invoke()
        }.apply { textSize = 11.5f }
        brushControls.addView(undoSpotBtn, LinearLayout.LayoutParams(dp(68), dp(40)).apply { marginEnd = dp(4) })
        brushControls.addView(clearSpotsBtn, LinearLayout.LayoutParams(dp(68), dp(40)))
        blemishBody.addView(brushControls)
        sectionBodies[PortraitSectionTab.BLEMISH] = blemishBody
        container.addView(blemishBody)

        // Section 2: 磨皮肤色
        val skinBody = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val modeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(8), dp(2), dp(8), dp(4)) }
        val smoothModeChips = linkedMapOf<PortraitSmoothMode, TextView>()
        for (m in PortraitSmoothMode.entries) {
            val chip = label(m.title, 12f, EditorPalette.text).apply {
                tag = "portrait_smooth_mode_${m.name}"
                setPadding(dp(12), dp(6), dp(12), dp(6))
                setOnClickListener {
                    updatePortrait(false) { it.copy(smoothMode = m, enabled = true) }
                    refreshPortraitUi?.invoke()
                }
            }
            smoothModeChips[m] = chip
            modeRow.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
        }
        skinBody.addView(modeRow)
        addSlider(skinBody, "磨皮", "smooth", 0, 100, { it.smooth }, { p, v -> p.copy(smooth = v) })
        addSlider(skinBody, "肤质保留", "texture", 0, 100, { it.texture }, { p, v -> p.copy(texture = v) })
        addSlider(skinBody, "肤色明暗/冷暖", "skinTone", -100, 100, { it.skinTone }, { p, v -> p.copy(skinTone = v) })
        addSlider(skinBody, "匀肤", "skinEven", 0, 100, { it.skinEven }, { p, v -> p.copy(skinEven = v) })
        addSlider(skinBody, "红润气色", "skinRosy", 0, 100, { it.skinRosy }, { p, v -> p.copy(skinRosy = v) })
        sectionBodies[PortraitSectionTab.SKIN] = skinBody
        container.addView(skinBody)

        // Section 3: 面部
        val faceBody = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        addSlider(faceBody, "瘦脸", "faceSlim", 0, 100, { it.faceSlim }, { p, v -> p.copy(faceSlim = v) })
        addSlider(faceBody, "V脸", "vFace", 0, 100, { it.vFace }, { p, v -> p.copy(vFace = v) })
        addSlider(faceBody, "颧骨", "cheekboneSlim", 0, 100, { it.cheekboneSlim }, { p, v -> p.copy(cheekboneSlim = v) })
        addSlider(faceBody, "大眼", "eyeEnlarge", 0, 100, { it.eyeEnlarge }, { p, v -> p.copy(eyeEnlarge = v) })
        addSlider(faceBody, "亮眼", "eyeBrighten", 0, 100, { it.eyeBrighten }, { p, v -> p.copy(eyeBrighten = v) })
        addSlider(faceBody, "白牙", "teethWhiten", 0, 100, { it.teethWhiten }, { p, v -> p.copy(teethWhiten = v) })
        addSlider(faceBody, "唇色", "lipTint", 0, 100, { it.lipTint }, { p, v -> p.copy(lipTint = v) })
        sectionBodies[PortraitSectionTab.FACE] = faceBody
        container.addView(faceBody)

        // Section 4: 瘦身
        val bodyBody = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        addSlider(bodyBody, "一键全身瘦身", "bodySlim", 0, 100, { it.bodySlim }, { p, v -> p.copy(bodySlim = v) })
        addSlider(bodyBody, "瘦腰", "waistSlim", 0, 100, { it.waistSlim }, { p, v -> p.copy(waistSlim = v) })
        addSlider(bodyBody, "长腿", "legLengthen", 0, 100, { it.legLengthen }, { p, v -> p.copy(legLengthen = v) })
        addSlider(bodyBody, "小头", "headShrink", 0, 100, { it.headShrink }, { p, v -> p.copy(headShrink = v) })
        addSlider(bodyBody, "四肢纤细", "limbSlim", 0, 100, { it.limbSlim }, { p, v -> p.copy(limbSlim = v) })
        sectionBodies[PortraitSectionTab.BODY] = bodyBody
        container.addView(bodyBody)

        refreshPortraitUi = {
            binding = true
            val p = postSettings.experimental.portrait
            enabledSwitch.isChecked = p.enabled
            brushToggle.isChecked = blemishBrushActive
            val bodyMissing = portraitSection == PortraitSectionTab.BODY && !ExperimentalLab.facade.isModelInstalled(this, "body_pose")
            val faceMissing = portraitSection != PortraitSectionTab.BODY && !ExperimentalLab.facade.isModelInstalled(this, "face_landmarks")
            missingModelHint.visibility = if (bodyMissing || faceMissing) View.VISIBLE else View.GONE
            missingModelHint.text = if (bodyMissing) "全身美型需导入 body_pose 模型，点击前往模型管理 →" else "人像检测未安装高精度模型，将回退基础检测（点击导入）→"
            for ((tab, chip) in sectionChips) {
                val sel = tab == portraitSection
                chip.setTextColor(if (sel) EditorPalette.background else EditorPalette.text)
                chip.background = EditorPalette.rounded(if (sel) EditorPalette.accent else EditorPalette.surface, dp(12).toFloat(), 0x33D9B780)
                sectionBodies[tab]?.visibility = if (sel) View.VISIBLE else View.GONE
            }
            for ((sz, chip) in brushChips) {
                val sel = sz == blemishBrushSize
                chip.setTextColor(if (sel) EditorPalette.background else EditorPalette.text)
                chip.background = EditorPalette.rounded(if (sel) EditorPalette.accent else EditorPalette.surface, dp(10).toFloat(), 0x33D9B780)
            }
            for ((m, chip) in smoothModeChips) {
                val sel = m == p.smoothMode
                chip.setTextColor(if (sel) EditorPalette.background else EditorPalette.text)
                chip.background = EditorPalette.rounded(if (sel) EditorPalette.accent else EditorPalette.surface, dp(12).toFloat(), 0x33D9B780)
            }
            undoSpotBtn.isEnabled = p.blemishSpots.isNotEmpty()
            clearSpotsBtn.isEnabled = p.blemishSpots.isNotEmpty()
            setters.forEach { it() }
            binding = false
        }
        refreshPortraitUi?.invoke()
        return container
    }

    private fun buildCompositionModuleView(): View {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            tag = "composition_tools"
            clipChildren = false; clipToPadding = false
            setPadding(dp(10), dp(6), dp(10), dp(6))
            visibility = View.GONE
        }
        val summary = label("", 12.5f, EditorPalette.muted).apply {
            setPadding(dp(4), dp(2), dp(4), dp(8))
        }
        val enterBtn = CatalogGlassButton(this, glassEnvironment, true).apply {
            text = "裁切与透视"
            tag = "enter_composition_mode"
            setOnClickListener { enterCompositionMode() }
        }
        val resetBtn = button("重置", "reset_composition") {
            cachedPerspectivePose = null
            postSettings = postSettings.copy(experimental = postSettings.experimental.copy(perspective = PerspectiveConfig()))
            persistActiveRecipe(true)
            refreshCompositionUi?.invoke()
            if (original != null) renderPreview()
        }
        resetBtn.compactLabel = true
        container.addView(summary)
        container.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(enterBtn, LinearLayout.LayoutParams(0, dp(52), 2f))
            addView(resetBtn, LinearLayout.LayoutParams(0, dp(52), 1f))
        }, LinearLayout.LayoutParams(-1, -2))

        val sheetCropHost = FrameLayout(this).apply { visibility = View.GONE }
        val sheetToggle = label("胶片索引图裁切  ▸", 13f, EditorPalette.muted).apply {
            tag = "toggle_sheet_crop"
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), 0)
            isFocusable = true
            setOnClickListener {
                val expand = sheetCropHost.visibility != View.VISIBLE
                sheetCropHost.visibility = if (expand) View.VISIBLE else View.GONE
                text = if (expand) "胶片索引图裁切  ▾" else "胶片索引图裁切  ▸"
                refreshCompositionUi?.invoke()
                editorDrawer?.post { if (editorDrawerExpanded) setEditorDrawerExpanded(true) }
            }
        }
        container.addView(sheetToggle, LinearLayout.LayoutParams(-1, dp(44)))
        container.addView(sheetCropHost, LinearLayout.LayoutParams(-1, -2))
        sheetCropHost.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) {
                editorDrawer?.post { if (editorDrawerExpanded) setEditorDrawerExpanded(true) }
            }
        }

        refreshCompositionUi = refresh@{
            val c = postSettings.experimental.perspective
            summary.text = if (!c.isActive) "原图" else buildList {
                add(if (c.aspect == PerspectiveAspect.FREE && c.cropBox == null) "原比例" else c.aspect.title)
                if (c.normalizedQuarterTurns != 0) add("旋转 ${c.normalizedQuarterTurns * 90}°")
                if (c.straighten != 0f) add("拉直 %.1f°".format(c.straighten))
                if (c.correctsPerspective) add(when (c.mode) {
                    PerspectiveMode.VERTICAL -> "垂直校正"
                    PerspectiveMode.HORIZONTAL -> "水平校正"
                    PerspectiveMode.FULL -> "全向校正"
                    PerspectiveMode.MANUAL -> "手动校正"
                    else -> "自动校正"
                })
            }.joinToString(" · ")
            enterBtn.isEnabled = original != null && !exporting && !choosingDestination
            resetBtn.isEnabled = c.isActive && !exporting && !choosingDestination
            sheetCropHost.removeAllViews()
            if (sheetCropHost.visibility != View.VISIBLE) return@refresh
            ExperimentalLab.facade.createPerPhotoSheetCropView(
                context = this,
                initialCrop = postSettings.experimental.sheetCropFraming,
                initialVertical = postSettings.experimental.sheetVertical,
            ) { crop, vert ->
                postSettings = postSettings.copy(
                    experimental = postSettings.experimental.copy(
                        sheetCrop = crop.mode,
                        sheetCropFraming = crop,
                        sheetVertical = vert,
                    ),
                )
                persistActiveRecipe(true)
            }?.let { sheetCropHost.addView(it, FrameLayout.LayoutParams(-1, -2)) }
        }
        refreshCompositionUi?.invoke()
        return container
    }

    private fun enterCompositionMode() {
        val orig = original ?: return
        val host = compositionSheetHost ?: return
        val overlay = compositionOverlayView ?: return
        val preCfg = postSettings.experimental.perspective
        inCompositionMode = true
        depthButton?.visibility = View.GONE
        compositionPreEdit = preCfg
        setEditorDrawerExpanded(false)
        overlay.visibility = View.VISIBLE
        syncCanvasOverlayState()
        syncCompositionOverlayGeometry()
        if (preCfg.aspect != PerspectiveAspect.FREE || preCfg.zoom != 1f || preCfg.panX != 0f || preCfg.panY != 0f || preCfg.cropBox != null) {
            renderPreview(false)
        }

        host.removeAllViews()
        var analyzing = false
        fun analyzePose() {
            val activeSheet = compositionSheetView ?: return
            if (analyzing) return
            analyzing = true
            worker.execute {
                val poseRes = ExperimentalLab.facade.analyzePerspective(applicationContext, orig)
                runOnUiThread {
                    analyzing = false
                    if (destroyed || !inCompositionMode || original !== orig || compositionSheetView !== activeSheet) {
                        return@runOnUiThread
                    }
                    // A late analysis must never re-enable correction after a reset or mode change.
                    val current = postSettings.experimental.perspective
                    if (current.mode == PerspectiveMode.OFF || current.mode == PerspectiveMode.MANUAL) return@runOnUiThread
                    cachedPerspectivePose = poseRes.value
                    if (poseRes.diagnostics.isNotEmpty()) showDiagnosticBanner(poseRes.diagnostics)
                    ExperimentalLab.facade.updateCompositionControlSheet(activeSheet, current, cachedPerspectivePose)
                    syncCompositionOverlayGeometry()
                }
            }
        }
        val sheet = ExperimentalLab.facade.createCompositionControlSheet(
            context = this,
            config = postSettings.experimental.perspective,
            pose = cachedPerspectivePose,
            onConfigChanged = { cfg, tracking ->
                postSettings = postSettings.copy(experimental = postSettings.experimental.copy(perspective = cfg))
                syncCompositionOverlayGeometry()
                if (!tracking) persistActiveRecipe(true)
                renderPreview(tracking)
            },
            onAutoAnalyze = ::analyzePose,
            onCancel = { exitCompositionMode(commit = false) },
            onDone = { exitCompositionMode(commit = true) },
        )
        compositionSheetView = sheet
        if (sheet != null) {
            host.addView(sheet, FrameLayout.LayoutParams(-1, -2))
            host.visibility = View.VISIBLE
        }
        if (preCfg.needsPoseAnalysis && cachedPerspectivePose == null) analyzePose()
    }

    private fun syncCompositionOverlayGeometry() {
        val overlay = compositionOverlayView ?: return
        val orig = original ?: return
        val cfg = postSettings.experimental.perspective
        val qt = cfg.normalizedQuarterTurns
        val rotW = if (qt % 2 == 1) orig.height else orig.width
        val rotH = if (qt % 2 == 1) orig.width else orig.height
        val ratio = cfg.aspect.resolvedRatio(rotW, rotH)
        val crop = ExperimentalLab.facade.resolveCompositionCropBox(orig.width, orig.height, cfg, cachedPerspectivePose)
        ExperimentalLab.facade.updateCompositionOverlay(
            overlay = overlay,
            sourceWidth = rotW,
            sourceHeight = rotH,
            imageBounds = photoDisplayRect(),
            cropBox = crop,
            aspectRatio = ratio,
        ) { nextCrop, tracking ->
            val updated = postSettings.experimental.perspective.copy(
                cropBox = nextCrop,
                zoom = 1f,
                panX = 0f,
                panY = 0f,
            )
            postSettings = postSettings.copy(experimental = postSettings.experimental.copy(perspective = updated))
            compositionSheetView?.let {
                ExperimentalLab.facade.updateCompositionControlSheet(it, updated, cachedPerspectivePose)
            }
            if (!tracking) persistActiveRecipe(true)
        }
    }

    private fun exitCompositionMode(commit: Boolean, persist: Boolean = true) {
        if (!inCompositionMode) return
        inCompositionMode = false
        if (original != null) depthButton?.visibility = View.VISIBLE
        compositionOverlayView?.visibility = View.GONE
        compositionSheetHost?.visibility = View.GONE
        compositionSheetHost?.removeAllViews()
        compositionSheetView = null
        if (!commit) {
            val restored = compositionPreEdit ?: PerspectiveConfig()
            postSettings = postSettings.copy(experimental = postSettings.experimental.copy(perspective = restored))
            if (persist) persistActiveRecipe(true)
            if (original != null) renderPreview()
        } else {
            if (persist) persistActiveRecipe(true)
            if (original != null) renderPreview()
        }
        compositionPreEdit = null
        refreshCompositionUi?.invoke()
        syncCanvasOverlayState()
    }

    private fun buildAiModuleView(): View {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            tag = "ai_tools"
            clipChildren = false; clipToPadding = false
            setPadding(dp(8), dp(4), dp(8), dp(6))
            visibility = View.GONE
        }
        var binding = false
        fun updateExp(fromDrag: Boolean, transform: (ExperimentalSettings) -> ExperimentalSettings) {
            if (binding || exporting || choosingDestination) return
            postSettings = postSettings.copy(experimental = transform(postSettings.experimental))
            if (!fromDrag) persistActiveRecipe(true)
            if (original != null) renderPreview(fromDrag)
        }

        val denoiseSwitch = CatalogGlassToggle(this, glassEnvironment).apply {
            text = "AI 降噪（仅相机 Bayer RAW · 精细预览与导出）"
            tag = "denoise_enabled"
            onCheckedChange = { checked ->
                if (!binding) updateExp(false) { it.copy(denoise = it.denoise.copy(enabled = checked)) }
                refreshAiUi?.invoke()
            }
        }
        container.addView(denoiseSwitch, LinearLayout.LayoutParams(-1, dp(58)))

        val denoiseModelRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(8), 0, dp(8), dp(4)) }
        val denoiseChips = linkedMapOf<DenoiseModel, TextView>()
        for (m in DenoiseModel.entries) {
            val chip = label(m.displayName, 12f, EditorPalette.text).apply {
                tag = "denoise_model_${m.name}"
                setPadding(dp(10), dp(6), dp(10), dp(6))
                setOnClickListener {
                    updateExp(false) { it.copy(denoise = it.denoise.copy(model = m, enabled = true)) }
                    refreshAiUi?.invoke()
                }
            }
            denoiseChips[m] = chip
            denoiseModelRow.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
        }
        container.addView(denoiseModelRow)

        val (lumaRow, setLuma) = expSliderRow("亮度降噪", "denoise_luma", 0, 100, 35, { "$it%" }) { v, drag ->
            updateExp(drag) { it.copy(denoise = it.denoise.copy(lumaStrength = v / 100f)) }
        }
        val (chromaRow, setChroma) = expSliderRow("色彩降噪", "denoise_chroma", 0, 100, 85, { "$it%" }) { v, drag ->
            updateExp(drag) { it.copy(denoise = it.denoise.copy(chromaStrength = v / 100f)) }
        }
        container.addView(lumaRow)
        container.addView(chromaRow)

        val srSwitch = CatalogGlassToggle(this, glassEnvironment).apply {
            text = "AI 超分辨率（仅导出阶段生效）"
            tag = "superres_enabled"
            onCheckedChange = { checked ->
                if (!binding) updateExp(false) { it.copy(superRes = it.superRes.copy(enabled = checked)) }
                refreshAiUi?.invoke()
            }
        }
        container.addView(srSwitch, LinearLayout.LayoutParams(-1, dp(56)))

        val (srDetailRow, setSrDetail) = expSliderRow("超分细节保留", "superres_detail", 0, 100, 75, { "$it%" }) { v, drag ->
            if (!binding) {
                postSettings = postSettings.copy(experimental = postSettings.experimental.copy(superRes = postSettings.experimental.superRes.copy(detail = v / 100f)))
                if (!drag) persistActiveRecipe(true)
            }
        }
        val srSummaryLabel = label("", 11.5f, EditorPalette.muted).apply {
            tag = "superres_plan_summary"
            setPadding(dp(8), 0, dp(8), dp(6))
        }
        container.addView(srDetailRow)
        container.addView(srSummaryLabel)

        val indigoHeader = label("Project Indigo 线性 DNG 色彩模式", 12f, EditorPalette.text).apply {
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        val indigoRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(8), 0, dp(8), dp(6)) }
        val indigoChips = linkedMapOf<IndigoColorMode, TextView>()
        for (mode in IndigoColorMode.entries) {
            val chip = label(mode.title, 12f, EditorPalette.text).apply {
                tag = "indigo_mode_${mode.name}"
                setPadding(dp(10), dp(6), dp(10), dp(6))
                setOnClickListener {
                    updateExp(false) { it.copy(indigoColorMode = mode) }
                    refreshAiUi?.invoke()
                }
            }
            indigoChips[mode] = chip
            indigoRow.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
        }
        container.addView(indigoHeader)
        container.addView(indigoRow)

        val modelMgrBtn = button("外置 AI 模型管理（导入 / 校验 / 清理）", "open_model_manager") {
            ExperimentalLab.facade.showModelManager(this) { refreshAiUi?.invoke() }
        }
        container.addView(modelMgrBtn, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(4) })

        refreshAiUi = {
            binding = true
            val exp = postSettings.experimental
            denoiseSwitch.isChecked = exp.denoise.enabled
            for ((m, chip) in denoiseChips) {
                val installed = ExperimentalLab.facade.isDenoiseModelAvailable(this, m)
                val sel = m == exp.denoise.model
                chip.text = "${m.displayName}${if (installed) "" else " · 未安装"}"
                chip.setTextColor(if (sel) EditorPalette.background else EditorPalette.text)
                chip.background = EditorPalette.rounded(if (sel) EditorPalette.accent else EditorPalette.surface, dp(12).toFloat(), 0x33D9B780)
            }
            setLuma((exp.denoise.lumaStrength * 100f).roundToInt())
            setChroma((exp.denoise.chromaStrength * 100f).roundToInt())
            srSwitch.isChecked = exp.superRes.enabled
            setSrDetail((exp.superRes.detail * 100f).roundToInt())
            val w = original?.width ?: 4000
            val h = original?.height ?: 3000
            val srReady = ExperimentalLab.facade.isSuperResAvailable(this)
            srSummaryLabel.text = ExperimentalLab.facade.superResSummary(w, h) + if (srReady) " · 模型已就绪" else " · 未安装模型（将提示）"
            val isIndigo = sourceUri?.let { ExperimentalLab.facade.isIndigoLinearDng(this, it) } == true
            indigoHeader.visibility = if (isIndigo) View.VISIBLE else View.GONE
            indigoRow.visibility = if (isIndigo) View.VISIBLE else View.GONE
            for ((mode, chip) in indigoChips) {
                val sel = mode == exp.indigoColorMode
                chip.setTextColor(if (sel) EditorPalette.background else EditorPalette.text)
                chip.background = EditorPalette.rounded(if (sel) EditorPalette.accent else EditorPalette.surface, dp(12).toFloat(), 0x33D9B780)
            }
            binding = false
        }
        refreshAiUi?.invoke()
        return container
    }
}
