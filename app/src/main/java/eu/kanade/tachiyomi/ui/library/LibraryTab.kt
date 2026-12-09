package eu.kanade.tachiyomi.ui.library

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.ReportDrawnWhen
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.graphics.res.animatedVectorResource
import androidx.compose.animation.graphics.res.rememberAnimatedVectorPainter
import androidx.compose.animation.graphics.vector.AnimatedImageVector
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.util.fastAll
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.Navigator
import cafe.adriel.voyager.navigator.currentOrThrow
import cafe.adriel.voyager.navigator.tab.LocalTabNavigator
import cafe.adriel.voyager.navigator.tab.TabOptions
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.domain.ui.model.LibraryBackground
import eu.kanade.presentation.category.components.ChangeCategoryDialog
import eu.kanade.presentation.components.LocalBookOpener
import eu.kanade.presentation.components.openReader
import eu.kanade.presentation.library.AddToFolderDialog
import eu.kanade.presentation.library.DeleteFolderDialog
import eu.kanade.presentation.library.DeleteLibraryMangaDialog
import eu.kanade.presentation.library.FolderCoverDialog
import eu.kanade.presentation.library.FolderNameDialog
import eu.kanade.presentation.library.FolderOptionsDialog
import eu.kanade.presentation.library.LibraryReorderDialog
import eu.kanade.presentation.library.LibrarySettingsDialog
import eu.kanade.presentation.library.SetContentTypeDialog
import eu.kanade.presentation.library.components.LibraryBackgroundLayer
import eu.kanade.presentation.library.components.LibraryContent
import eu.kanade.presentation.library.components.LibraryContentTypeBar
import eu.kanade.presentation.library.components.LibraryStyle
import eu.kanade.presentation.library.components.LibraryToolbar
import eu.kanade.presentation.library.components.LibraryToolbarTitle
import eu.kanade.presentation.library.components.LocalLibraryCoverColors
import eu.kanade.presentation.library.components.LocalLibraryStyle
import eu.kanade.presentation.library.components.parseGradientColors
import eu.kanade.presentation.manga.components.LibraryBottomActionMenu
import eu.kanade.presentation.more.onboarding.GETTING_STARTED_URL
import eu.kanade.presentation.util.Tab
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.library.LibraryUpdateWorker
import eu.kanade.tachiyomi.ui.browse.source.globalsearch.GlobalSearchScreen
import eu.kanade.tachiyomi.ui.category.CategoryScreen
import eu.kanade.tachiyomi.ui.home.HomeScreen
import eu.kanade.tachiyomi.ui.library.folder.FolderCover
import eu.kanade.tachiyomi.ui.library.folder.LibraryFolder
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.manga.MangaScreen
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.util.system.workManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.app.di.appGraph
import mihon.feature.migration.config.MigrationConfigScreen
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.Help
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.glass.GlassSnackbarHost
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.EmptyScreenAction
import tachiyomi.presentation.core.screens.LoadingScreen
import tachiyomi.presentation.core.util.collectAsState
import tachiyomi.source.local.isLocal
import java.io.File

data object LibraryTab : Tab {

    override val options: TabOptions
        @Composable
        get() {
            val isSelected = LocalTabNavigator.current.current.key == key
            val image = AnimatedImageVector.animatedVectorResource(R.drawable.animated_library)
            return TabOptions(
                index = 0u,
                title = stringResource(MR.strings.label_library),
                icon = rememberAnimatedVectorPainter(image, isSelected),
            )
        }

    override suspend fun onReselect(navigator: Navigator) {
        requestOpenSettingsSheet()
    }

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val context = LocalContext.current
        val bookOpener = LocalBookOpener.current
        val scope = rememberCoroutineScope()
        val haptic = LocalHapticFeedback.current

        val viewModel = metroViewModel<LibraryViewModel>()
        val settingsViewModel = metroViewModel<LibrarySettingsViewModel>()
        val state by viewModel.state.collectAsStateWithLifecycle()

        val snackbarHostState = remember { SnackbarHostState() }

        // Import an EPUB or PDF picked from the phone: it's added to the library and its page opened
        val importBook = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            scope.launch {
                snackbarHostState.showSnackbar(context.stringResource(MR.strings.importing_book))
            }
            scope.launch {
                try {
                    val mangaId = context.appGraph.bookImporter.import(uri, null)
                    snackbarHostState.currentSnackbarData?.dismiss()
                    navigator.push(MangaScreen(mangaId))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(e.message ?: "Couldn't import this book.")
                }
            }
        }

        val onClickRefresh: suspend (Category?) -> Boolean = { category ->
            val started = LibraryUpdateWorker.startNow(context.workManager, category)
            scope.launch {
                val msgRes = when {
                    !started -> MR.strings.update_already_running
                    category != null -> MR.strings.updating_category
                    else -> MR.strings.updating_library
                }
                snackbarHostState.showSnackbar(context.stringResource(msgRes))
            }
            started
        }

        val uiPreferences = remember { context.appGraph.uiPreferences }
        val libraryBackground by uiPreferences.libraryBackground.collectAsState()
        val libraryBackgroundImage by uiPreferences.libraryBackgroundImage.collectAsState()
        val libraryAnimations by uiPreferences.libraryAnimations.collectAsState()
        val libraryBackgroundAnimated by uiPreferences.libraryBackgroundAnimated.collectAsState()
        val libraryGradientColors by uiPreferences.libraryGradientColors.collectAsState()
        val libraryBackgroundBlur by uiPreferences.libraryBackgroundBlur.collectAsState()
        val libraryBackgroundDim by uiPreferences.libraryBackgroundDim.collectAsState()
        val adaptiveBackground by uiPreferences.libraryCoverFlowAdaptiveBackground.collectAsState()
        val coverColors = remember { mutableStateOf<List<Color>?>(null) }
        val activeCoverColors = coverColors.value.takeIf { adaptiveBackground }
        val libraryStyle = LibraryStyle(
            hasBackground = libraryBackground != LibraryBackground.NONE || activeCoverColors != null,
            animations = libraryAnimations,
        )

        Box(modifier = Modifier.fillMaxSize()) {
            LibraryBackgroundLayer(
                background = libraryBackground,
                imagePath = libraryBackgroundImage,
                gradientColors = remember(libraryGradientColors) { parseGradientColors(libraryGradientColors) },
                animate = libraryBackgroundAnimated,
                blur = libraryBackgroundBlur,
                coverColors = activeCoverColors,
                imageDim = libraryBackgroundDim / 100f,
            )
            CompositionLocalProvider(
                LocalLibraryStyle provides libraryStyle,
                LocalLibraryCoverColors provides coverColors.takeIf { adaptiveBackground },
            ) {
                Scaffold(
                    containerColor = if (libraryStyle.hasBackground) {
                        Color.Transparent
                    } else {
                        MaterialTheme.colorScheme.background
                    },
                    topBar = { scrollBehavior ->
                        val openFolder = state.openFolder
                        val title = if (openFolder != null) {
                            LibraryToolbarTitle(
                                text = openFolder.name,
                                numberOfManga = state.activeCategory
                                    ?.let { state.getEntriesForCategory(it).size }
                                    ?.takeIf { state.showMangaCount },
                            )
                        } else {
                            state.getToolbarTitle(
                                defaultTitle = stringResource(MR.strings.label_library),
                                defaultCategoryTitle = stringResource(MR.strings.label_default),
                                page = state.coercedActiveCategoryIndex,
                            )
                        }
                        LibraryToolbar(
                            hasActiveFilters = state.hasActiveFilters,
                            selectedCount = state.selection.size,
                            title = title,
                            onClickUnselectAll = viewModel::clearSelection,
                            onClickSelectAll = viewModel::selectAll,
                            onClickInvertSelection = viewModel::invertSelection,
                            onClickSetContentType = viewModel::openSetContentTypeDialog,
                            onClickFilter = viewModel::showSettingsDialog,
                            onClickRefresh = { scope.launch { onClickRefresh(state.activeCategory) } },
                            onClickGlobalUpdate = { scope.launch { onClickRefresh(null) } },
                            onClickOpenRandomManga = {
                                scope.launch {
                                    val randomItem = viewModel.getRandomLibraryItemForCurrentCategory()
                                    if (randomItem != null) {
                                        navigator.push(MangaScreen(randomItem.libraryManga.manga.id))
                                    } else {
                                        snackbarHostState.showSnackbar(
                                            context.stringResource(MR.strings.information_no_entries_found),
                                        )
                                    }
                                }
                            },
                            onClickReorder = { viewModel.openReorderDialog() },
                            onClickImportBook = { importBook.launch(BOOK_PICKER_TYPES) },
                            searchQuery = state.searchQuery,
                            onSearchQueryChange = viewModel::search,
                            // For scroll overlay when no tab
                            scrollBehavior = scrollBehavior.takeIf { !state.showCategoryTabs },
                            navigateUp = viewModel::closeFolder.takeIf { openFolder != null },
                        )
                    },
                    bottomBar = {
                        LibraryBottomActionMenu(
                            visible = state.selectionMode,
                            onChangeCategoryClicked = viewModel::openChangeCategoryDialog,
                            onMarkAsReadClicked = { viewModel.markReadSelection(true) },
                            onMarkAsUnreadClicked = { viewModel.markReadSelection(false) },
                            onDownloadClicked = viewModel::performDownloadAction
                                .takeIf { state.selectedManga.fastAll { !it.isLocal() } },
                            onDeleteClicked = viewModel::openDeleteMangaDialog,
                            onMigrateClicked = {
                                val selection = state.selection
                                viewModel.clearSelection()
                                navigator.push(MigrationConfigScreen(selection))
                            },
                            onFolderClicked = viewModel::openAddToFolderDialog,
                            onSetContentTypeClicked = viewModel::openSetContentTypeDialog,
                        )
                    },
                    snackbarHost = { GlassSnackbarHost(hostState = snackbarHostState) },
                ) { contentPadding ->
                    when {
                        state.isLoading -> {
                            LoadingScreen(Modifier.padding(contentPadding))
                        }
                        state.searchQuery.isNullOrEmpty() && !state.hasActiveFilters && state.isLibraryEmpty -> {
                            val handler = LocalUriHandler.current
                            EmptyScreen(
                                stringRes = MR.strings.information_empty_library,
                                modifier = Modifier.padding(contentPadding),
                                actions = listOf(
                                    EmptyScreenAction(
                                        stringRes = MR.strings.getting_started_guide,
                                        icon = MaterialSymbols.AutoMirroredRounded.Help,
                                        onClick = { handler.openUri(GETTING_STARTED_URL) },
                                    ),
                                ),
                            )
                        }
                        else -> {
                            LibraryContent(
                                categories = state.displayedCategories,
                                searchQuery = state.searchQuery,
                                selection = state.selection,
                                contentPadding = contentPadding,
                                currentPage = state.coercedActiveCategoryIndex,
                                // A section can leave a category empty; show "no matches" instead of "empty"
                                hasActiveFilters = true,
                                showPageTabs = state.showCategoryTabs || !state.searchQuery.isNullOrEmpty(),
                                onChangeCurrentPage = viewModel::updateActiveCategoryIndex,
                                onClickManga = { navigator.push(MangaScreen(it)) },
                                onContinueReadingClicked = { it: LibraryManga ->
                                    scope.launch {
                                        val chapter = viewModel.getNextUnreadChapter(it.manga)
                                        if (chapter != null) {
                                            context.openReader(
                                                opener = bookOpener,
                                                cover = it.manga,
                                                title = chapter.name,
                                                intent = ReaderActivity.newIntent(context, chapter.mangaId, chapter.id),
                                            )
                                        } else {
                                            snackbarHostState.showSnackbar(
                                                context.stringResource(MR.strings.no_next_chapter),
                                            )
                                        }
                                    }
                                    Unit
                                }.takeIf { state.showMangaContinueButton },
                                onToggleSelection = viewModel::toggleSelection,
                                onToggleRangeSelection = { category, manga ->
                                    viewModel.toggleRangeSelection(category, manga)
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                },
                                onRefresh = { onClickRefresh(state.activeCategory) },
                                onGlobalSearchClicked = {
                                    navigator.push(GlobalSearchScreen(viewModel.state.value.searchQuery ?: ""))
                                },
                                getItemCountForCategory = { state.getItemCountForCategory(it) },
                                getDisplayMode = { viewModel.getDisplayMode() },
                                getColumnsForOrientation = { viewModel.getColumnsForOrientation(it) },
                                getEntriesForCategory = { state.getEntriesForCategory(it) },
                                onClickFolder = { viewModel.openFolder(it.folder.id) },
                                onLongClickFolder = { viewModel.openFolderOptions(it.folder.id) },
                                contentTypeBar = {
                                    if (!state.selectionMode) {
                                        LibraryContentTypeBar(
                                            selected = state.libraryData.contentType,
                                            counts = state.libraryData.contentTypeCounts,
                                            onSelect = viewModel::setContentTypeFilter,
                                        )
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }

        val onDismissRequest = viewModel::closeDialog
        // The folder an image is being picked for, kept while the picker is open
        var pickingCoverForFolder by rememberSaveable { mutableStateOf<Long?>(null) }
        val pickFolderImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            val folderId = pickingCoverForFolder ?: return@rememberLauncherForActivityResult
            pickingCoverForFolder = null
            if (uri == null) return@rememberLauncherForActivityResult
            scope.launch {
                val path = withContext(Dispatchers.IO) { context.copyFolderCoverImage(folderId, uri) }
                    ?: return@launch
                viewModel.setFolderCover(folderId, FolderCover.Image(path))
            }
        }
        val findFolder: (Long) -> LibraryFolder? = { id -> state.folders.find { it.id == id } }
        when (val dialog = state.dialog) {
            is LibraryViewModel.Dialog.AddToFolder -> {
                AddToFolderDialog(
                    folders = state.folders,
                    canRemove = dialog.canRemove,
                    onDismissRequest = onDismissRequest,
                    onCreate = { viewModel.createFolder(it, dialog.mangaIds) },
                    onAdd = { viewModel.addToFolder(it.id, dialog.mangaIds) },
                    onRemove = { viewModel.removeFromFolder(dialog.mangaIds) },
                )
            }
            is LibraryViewModel.Dialog.FolderOptions -> run {
                // Gone if it was deleted meanwhile
                val folder = findFolder(dialog.folderId) ?: return@run
                FolderOptionsDialog(
                    folder = folder,
                    onDismissRequest = onDismissRequest,
                    onRename = { viewModel.openRenameFolderDialog(folder.id) },
                    onChangeCover = { viewModel.openFolderCoverDialog(folder.id) },
                    onReorder = { viewModel.openReorderDialog(folder.id) },
                    onDelete = { viewModel.openDeleteFolderDialog(folder.id) },
                )
            }
            is LibraryViewModel.Dialog.RenameFolder -> run {
                // Gone if it was deleted meanwhile
                val folder = findFolder(dialog.folderId) ?: return@run
                FolderNameDialog(
                    title = stringResource(MR.strings.library_folder_rename),
                    initialName = folder.name,
                    confirmText = stringResource(MR.strings.action_save),
                    onDismissRequest = onDismissRequest,
                    onConfirm = {
                        viewModel.renameFolder(folder.id, it)
                        onDismissRequest()
                    },
                )
            }
            is LibraryViewModel.Dialog.FolderCover -> run {
                // Gone if it was deleted meanwhile
                val folder = findFolder(dialog.folderId) ?: return@run
                val itemsById = state.libraryData.favoritesById
                FolderCoverDialog(
                    folder = folder,
                    items = folder.mangaIds.mapNotNull { itemsById[it] },
                    onDismissRequest = onDismissRequest,
                    onSelect = { viewModel.setFolderCover(folder.id, it) },
                    onPickImage = {
                        pickingCoverForFolder = folder.id
                        pickFolderImage.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        )
                    },
                )
            }
            is LibraryViewModel.Dialog.DeleteFolder -> run {
                // Gone if it was deleted meanwhile
                val folder = findFolder(dialog.folderId) ?: return@run
                DeleteFolderDialog(
                    folder = folder,
                    onDismissRequest = onDismissRequest,
                    onConfirm = { viewModel.deleteFolder(folder.id) },
                )
            }
            is LibraryViewModel.Dialog.Reorder -> {
                val folder = dialog.folderId?.let(findFolder)
                LibraryReorderDialog(
                    title = folder?.name ?: stringResource(MR.strings.action_reorder),
                    hint = stringResource(
                        if (folder != null) MR.strings.library_reorder_folder_hint else MR.strings.library_reorder_hint,
                    ),
                    entries = dialog.entries,
                    onDismissRequest = onDismissRequest,
                    onSave = { viewModel.saveOrder(dialog.category, dialog.folderId, it) },
                )
            }
            is LibraryViewModel.Dialog.SettingsSheet -> run {
                LibrarySettingsDialog(
                    onDismissRequest = onDismissRequest,
                    viewModel = settingsViewModel,
                    category = state.activeCategory,
                )
            }
            is LibraryViewModel.Dialog.ChangeCategory -> {
                ChangeCategoryDialog(
                    initialSelection = dialog.initialSelection,
                    onDismissRequest = onDismissRequest,
                    onEditCategories = {
                        viewModel.clearSelection()
                        navigator.push(CategoryScreen())
                    },
                    onConfirm = { include, exclude ->
                        viewModel.clearSelection()
                        viewModel.setMangaCategories(dialog.manga, include, exclude)
                    },
                )
            }
            is LibraryViewModel.Dialog.DeleteManga -> {
                DeleteLibraryMangaDialog(
                    containsLocalManga = dialog.manga.any(Manga::isLocal),
                    onDismissRequest = onDismissRequest,
                    onConfirm = { deleteManga, deleteChapter ->
                        viewModel.removeMangas(dialog.manga, deleteManga, deleteChapter)
                        viewModel.clearSelection()
                    },
                )
            }
            is LibraryViewModel.Dialog.SetContentType -> {
                SetContentTypeDialog(
                    initial = dialog.current,
                    onDismissRequest = onDismissRequest,
                    onConfirm = { type ->
                        viewModel.setContentType(dialog.manga, type)
                        viewModel.clearSelection()
                    },
                )
            }
            null -> {}
        }

        BackHandler(enabled = state.selectionMode || state.searchQuery != null || state.openFolder != null) {
            when {
                state.selectionMode -> viewModel.clearSelection()
                state.searchQuery != null -> viewModel.search(null)
                else -> viewModel.closeFolder()
            }
        }

        LaunchedEffect(state.selectionMode, state.dialog) {
            HomeScreen.showBottomNav(!state.selectionMode)
        }

        LaunchedEffect(state.isLoading) {
            if (!state.isLoading) {
                (context as? MainActivity)?.ready = true
            }
        }
        // Lets startup be measured up to the library, not just its loading screen
        ReportDrawnWhen { !state.isLoading }

        LaunchedEffect(Unit) {
            launch { queryEvent.receiveAsFlow().collect(viewModel::search) }
            launch { requestSettingsSheetEvent.receiveAsFlow().collectLatest { viewModel.showSettingsDialog() } }
        }
    }

    // For invoking search from other screen
    private val queryEvent = Channel<String>()
    suspend fun search(query: String) = queryEvent.send(query)

    // For opening settings sheet in LibraryController
    private val requestSettingsSheetEvent = Channel<Unit>()
    private suspend fun requestOpenSettingsSheet() = requestSettingsSheetEvent.send(Unit)
}

/**
 * Copies a picked folder cover into app storage so it survives the picker's temporary permission.
 */
private fun Context.copyFolderCoverImage(folderId: Long, uri: Uri): String? {
    return try {
        val dir = File(filesDir, "library_folder_covers").apply { mkdirs() }
        // Unique name so cached decodes of a previous image are never reused
        val file = File(dir, "folder_${folderId}_${System.currentTimeMillis()}")
        val copied = contentResolver.openInputStream(uri)?.use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
        if (copied == null) null else file.absolutePath
    } catch (e: Exception) {
        logcat(LogPriority.ERROR, e) { "Failed to copy folder cover" }
        null
    }
}

/** What the book importer's picker offers. Some phones label EPUBs as plain zip or binary files. */
private val BOOK_PICKER_TYPES = arrayOf(
    "application/epub+zip",
    "application/pdf",
    "application/zip",
    "application/octet-stream",
)
