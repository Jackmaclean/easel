package io.github.xororz.localdream.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavController
import androidx.paging.compose.collectAsLazyPagingItems
import io.github.xororz.localdream.R
import io.github.xororz.localdream.data.GenerationPreferences
import io.github.xororz.localdream.data.HistoryFilter
import io.github.xororz.localdream.data.HistoryItem
import io.github.xororz.localdream.data.HistoryManager
import io.github.xororz.localdream.navigation.popBackStackIfResumed
import io.github.xororz.localdream.ui.components.GenerationParamsDialog
import io.github.xororz.localdream.ui.components.OverlayIconButton
import io.github.xororz.localdream.ui.components.ShareParamsFlow
import io.github.xororz.localdream.ui.components.ZoomableImageOverlay
import io.github.xororz.localdream.utils.saveImage
import io.github.xororz.localdream.utils.saveImageFromFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Global history browser reachable from the model list. Shares the grid,
// filter bar, and filter sheet with the model run screen but offers only
// model-independent actions (view, params, favorite, save, delete) - the
// generation-coupled flows (img2img, reproduce, upscale, ultrafix) need a
// running model and stay on the run screen.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(navController: NavController, embedded: Boolean = false) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val historyManager = remember { HistoryManager(context) }
    val generationPreferences = remember { GenerationPreferences(context) }
    val shareUseBase64 by remember { generationPreferences.observeShareUseBase64() }
        .collectAsState(initial = false)

    val msgImageSaved = stringResource(R.string.image_saved)
    val msgDeleted = stringResource(R.string.delete_success)
    val msgDeleteFailed = stringResource(R.string.delete_failed)
    val msgSavedCountWithFailed = stringResource(R.string.saved_count_with_failed)
    val msgDeletedCountWithFailed = stringResource(R.string.deleted_count_with_failed)

    var historyFilter by remember { mutableStateOf(HistoryFilter()) }
    val pagedItems = remember(historyFilter) { historyManager.pager(historyFilter) }
        .collectAsLazyPagingItems()
    val totalCount by remember(historyFilter) { historyManager.observeCount(historyFilter) }
        .collectAsState(initial = 0)
    val knownModelIds by remember { historyManager.observeKnownModelIds() }
        .collectAsState(initial = emptyList())
    val knownSchedulers by remember { historyManager.observeKnownSchedulers() }
        .collectAsState(initial = emptyList())
    val knownSizes by remember { historyManager.observeKnownSizes() }
        .collectAsState(initial = emptyList())

    var showFilterSheet by remember { mutableStateOf(false) }

    var isSelectionMode by remember { mutableStateOf(false) }
    val selectedIds = remember { mutableStateListOf<Long>() }
    var showBatchSaveDialog by remember { mutableStateOf(false) }
    var showBatchDeleteDialog by remember { mutableStateOf(false) }
    var isBatchSaving by remember { mutableStateOf(false) }
    var batchSaveCurrent by remember { mutableStateOf(0) }
    var batchSaveTotal by remember { mutableStateOf(0) }
    var batchSaveFailed by remember { mutableStateOf(0) }

    var previewItem by remember { mutableStateOf<HistoryItem?>(null) }
    var showParamsDialog by remember { mutableStateOf(false) }
    var styleFrom by remember { mutableStateOf<HistoryItem?>(null) }
    styleFrom?.let { it0 -> SaveStyleFromPicture(it0) { styleFrom = null } }
    var showShareDialog by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }

    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.history_tab)) },
                navigationIcon = {
                    if (!embedded) IconButton(onClick = { navController.popBackStackIfResumed() }) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            stringResource(R.string.back),
                        )
                    }
                },
                actions = {
                    val advanced = historyFilter.hasAdvancedFilters()
                    IconButton(onClick = { showFilterSheet = true }) {
                        Icon(
                            imageVector = Icons.Default.FilterList,
                            contentDescription = stringResource(R.string.history_view_filter),
                            tint = if (advanced) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                LocalContentColor.current
                            },
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
        ) {
            // 1.106: Gallery folders. "From Claude and Grok" holds the connector pictures.
            androidx.compose.runtime.LaunchedEffect(Unit) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { io.github.xororz.localdream.service.EaselTools.importOldAiPictures(context) }
                }
            }
            val aiId = HistoryManager.AI_FOLDER
            val folder = when (historyFilter.modelIds) {
                null -> 0
                setOf(aiId) -> 2
                else -> if (aiId !in historyFilter.modelIds!! && historyFilter.modelIds!!.toSet() == (knownModelIds.toSet() - aiId)) 1 else -1
            }
            androidx.compose.foundation.layout.Row(
                Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
            ) {
                androidx.compose.material3.FilterChip(selected = folder == 0, onClick = { historyFilter = historyFilter.copy(modelIds = null) },
                    label = { Text("All pictures") })
                androidx.compose.material3.FilterChip(selected = folder == 1, onClick = {
                    val mine = knownModelIds.toSet() - aiId
                    historyFilter = historyFilter.copy(modelIds = mine.ifEmpty { setOf("\u0000none") })
                }, label = { Text("Made by me") })
                androidx.compose.material3.FilterChip(selected = folder == 2, onClick = { historyFilter = historyFilter.copy(modelIds = setOf(aiId)) },
                    label = { Text("From Claude and Grok") })
            }
            ModelRunHistoryPage(
                historyFilter = historyFilter,
                currentModelId = null,
                pagedItems = pagedItems,
                totalCount = totalCount,
                isSelectionMode = isSelectionMode,
                selectedIds = selectedIds.toSet(),
                isBatchSaving = isBatchSaving,
                onFilterChange = { historyFilter = it },
                onShowFilterSheet = { showFilterSheet = true },
                onItemClick = { item ->
                    if (isSelectionMode) {
                        if (item.id in selectedIds) {
                            selectedIds.remove(item.id)
                            if (selectedIds.isEmpty()) {
                                isSelectionMode = false
                            }
                        } else {
                            selectedIds.add(item.id)
                        }
                    } else {
                        previewItem = item
                    }
                },
                onItemLongClick = { item ->
                    if (!isSelectionMode) {
                        isSelectionMode = true
                        selectedIds.clear()
                        selectedIds.add(item.id)
                    }
                },
                onExitSelection = {
                    isSelectionMode = false
                    selectedIds.clear()
                },
                onToggleSelectAll = {
                    // Select-all spans every match, not just loaded pages, so it
                    // queries the full id set rather than reading the grid.
                    if (totalCount > 0 && selectedIds.size >= totalCount) {
                        selectedIds.clear()
                        isSelectionMode = false
                    } else {
                        scope.launch {
                            val allIds = historyManager.queryIds(historyFilter)
                            selectedIds.clear()
                            selectedIds.addAll(allIds)
                        }
                    }
                },
                onBatchSave = { showBatchSaveDialog = true },
                onBatchDelete = { showBatchDeleteDialog = true },
            )
        }
    }

    if (showFilterSheet) {
        HistoryFilterSheet(
            initialFilter = historyFilter,
            knownModelIds = knownModelIds,
            knownSchedulers = knownSchedulers,
            knownSizes = knownSizes,
            onApply = {
                historyFilter = it
                showFilterSheet = false
            },
            onDismiss = { showFilterSheet = false },
        )
    }

    previewItem?.let { item ->
        val imagePath = item.imageFile.absolutePath
        val previewBitmap by produceState<Bitmap?>(null, imagePath) {
            value = withContext(Dispatchers.IO) {
                BitmapFactory.decodeFile(imagePath)
            }
        }
        ZoomableImageOverlay(
            bitmap = previewBitmap,
            onDismiss = { previewItem = null },
            topEndContent = {
                OverlayIconButton(
                    icon = Icons.Default.Info,
                    contentDescription = "View parameters",
                    onClick = { showParamsDialog = true },
                )
                // 2.18: give this picture an ID Claude or Grok can edit
                OverlayIconButton(
                    icon = Icons.Default.Link,
                    contentDescription = "ID for Claude or Grok",
                    onClick = {
                        previewBitmap?.let { b ->
                            val id = io.github.xororz.localdream.service.EaselTools.keepForAi(context, b)
                            (context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                                .setPrimaryClip(android.content.ClipData.newPlainText("Easel picture ID", id))
                            android.widget.Toast.makeText(context, "Picture ID $id copied. Paste it to Claude or Grok with what to change.", android.widget.Toast.LENGTH_LONG).show()
                        }
                    },
                )
                OverlayIconButton(
                    icon = if (item.favorite) {
                        Icons.Default.Favorite
                    } else {
                        Icons.Default.FavoriteBorder
                    },
                    contentDescription = "toggle favorite",
                    onClick = {
                        // Keep the overlay's own copy in sync; the grid
                        // refreshes through the observed flow.
                        previewItem = item.copy(favorite = !item.favorite)
                        scope.launch(Dispatchers.IO) {
                            historyManager.setFavorite(item.id, !item.favorite)
                        }
                    },
                )
                OverlayIconButton(
                    icon = Icons.Default.Save,
                    contentDescription = "Save to gallery",
                    onClick = {
                        val bitmapToSave = previewBitmap
                        if (bitmapToSave != null) {
                            scope.launch {
                                saveImage(
                                    context = context,
                                    bitmap = bitmapToSave,
                                    onSuccess = {
                                        Toast.makeText(
                                            context,
                                            msgImageSaved,
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    },
                                    onError = { errorMsg ->
                                        Toast.makeText(
                                            context,
                                            errorMsg,
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    },
                                )
                            }
                        }
                    },
                )
                OverlayIconButton(
                    icon = Icons.Default.Delete,
                    contentDescription = "Delete image",
                    onClick = { showDeleteDialog = true },
                )
            },
        )

        if (showParamsDialog) {
            GenerationParamsDialog(
                title = stringResource(R.string.generation_params_title),
                params = item.params,
                modelId = item.modelId,
                displayMode = item.mode,
                showImg2imgButton = false,
                showReproduceButton = false,
                onShare = {
                    showParamsDialog = false
                    showShareDialog = true
                },
                onSendToImg2img = {},
                onReproduce = {},
                onDismiss = { showParamsDialog = false },
                onSaveStyle = { showParamsDialog = false; styleFrom = item },
            )
        }

        if (showShareDialog) {
            ShareParamsFlow(
                source = item.params,
                modelId = item.modelId,
                useBase64Initial = shareUseBase64,
                onUseBase64Changed = { value ->
                    scope.launch { generationPreferences.setShareUseBase64(value) }
                },
                onDismiss = { showShareDialog = false },
            )
        }

        if (showDeleteDialog) {
            ModelRunConfirmDialog(
                title = stringResource(R.string.delete_image),
                text = stringResource(R.string.delete_image_confirm),
                confirmText = stringResource(R.string.delete),
                destructiveConfirm = true,
                onConfirm = {
                    scope.launch {
                        val success = historyManager.deleteHistoryItem(item)
                        showDeleteDialog = false
                        if (success) {
                            previewItem = null
                            Toast.makeText(context, msgDeleted, Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(context, msgDeleteFailed, Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                onDismiss = { showDeleteDialog = false },
            )
        }
    }

    if (showBatchSaveDialog && selectedIds.isNotEmpty()) {
        ModelRunConfirmDialog(
            title = stringResource(R.string.batch_save),
            text = pluralStringResource(
                R.plurals.batch_save_confirm,
                selectedIds.size,
                selectedIds.size,
            ),
            confirmText = stringResource(R.string.yes),
            onConfirm = {
                val ids = selectedIds.toList()
                showBatchSaveDialog = false
                if (ids.isNotEmpty()) {
                    batchSaveTotal = ids.size
                    batchSaveCurrent = 0
                    batchSaveFailed = 0
                    isBatchSaving = true
                    scope.launch(Dispatchers.IO) {
                        // Resolve the selection to items; an id missing here
                        // (deleted meanwhile) counts as a failure.
                        val items = historyManager.getItems(ids)
                        val missing = ids.size - items.size
                        if (missing > 0) {
                            withContext(Dispatchers.Main) {
                                batchSaveFailed += missing
                                batchSaveCurrent += missing
                            }
                        }
                        items.forEach { item ->
                            var success = false
                            if (item.imageFile.exists()) {
                                saveImageFromFile(
                                    context = context,
                                    sourceFile = item.imageFile,
                                    onSuccess = { success = true },
                                    onError = { },
                                )
                            }
                            withContext(Dispatchers.Main) {
                                batchSaveCurrent += 1
                                if (!success) batchSaveFailed += 1
                            }
                        }
                        withContext(Dispatchers.Main) {
                            val failed = batchSaveFailed
                            val saved = batchSaveTotal - failed
                            val message = if (failed == 0) {
                                resources.getQuantityString(
                                    R.plurals.saved_count,
                                    saved,
                                    saved,
                                )
                            } else {
                                msgSavedCountWithFailed.format(saved, failed)
                            }
                            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                            isBatchSaving = false
                            selectedIds.clear()
                            isSelectionMode = false
                        }
                    }
                }
            },
            onDismiss = { showBatchSaveDialog = false },
        )
    }

    if (isBatchSaving) {
        BatchSaveProgressDialog(current = batchSaveCurrent, total = batchSaveTotal)
    }

    if (showBatchDeleteDialog && selectedIds.isNotEmpty()) {
        ModelRunConfirmDialog(
            title = stringResource(R.string.batch_delete),
            text = pluralStringResource(
                R.plurals.batch_delete_confirm,
                selectedIds.size,
                selectedIds.size,
            ),
            confirmText = stringResource(R.string.delete),
            destructiveConfirm = true,
            onConfirm = {
                val ids = selectedIds.toList()
                showBatchDeleteDialog = false
                scope.launch {
                    val itemsToDelete = historyManager.getItems(ids)
                    val successCount = historyManager.deleteHistoryItems(itemsToDelete)
                    val failCount = ids.size - successCount
                    selectedIds.clear()
                    isSelectionMode = false

                    val message = if (failCount == 0) {
                        resources.getQuantityString(
                            R.plurals.deleted_count,
                            successCount,
                            successCount,
                        )
                    } else {
                        msgDeletedCountWithFailed.format(successCount, failCount)
                    }
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = { showBatchDeleteDialog = false },
        )
    }
}

/** 2.18: turn a picture's settings (model, LoRAs, steps, CFG, scheduler, negative, chosen prompt words) into an Easel style. */
@androidx.compose.runtime.Composable
private fun SaveStyleFromPicture(item: HistoryItem, onDone: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val meta = androidx.compose.runtime.remember(item) {
        runCatching { org.json.JSONObject(java.io.File(item.imageFile.path + ".meta.json").readText()) }.getOrNull()
    }
    val p = item.params
    // pictures from Claude/Grok carry "[model] prompt"
    val tagModel = Regex("^\\[([^\\]]+)\\]\\s*").find(p.prompt)?.groupValues?.get(1)
    val promptText = p.prompt.replace(Regex("^\\[[^\\]]+\\]\\s*"), "")
    val model = meta?.optString("model")?.takeIf { it.isNotBlank() && it != io.github.xororz.localdream.data.HistoryManager.AI_FOLDER }
        ?: tagModel ?: item.modelId.takeIf { it != io.github.xororz.localdream.data.HistoryManager.AI_FOLDER }.orEmpty()
    val loras = meta?.optString("loras").orEmpty().split(',').mapNotNull { t ->
        val k = t.lastIndexOf(':'); if (k <= 0) null else t.substring(0, k).trim() to (t.substring(k + 1).toFloatOrNull() ?: 0.8f)
    }
    var name by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
    var words by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(promptText) }
    var useModel by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(model.isNotBlank()) }
    var useLoras by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(loras.isNotEmpty()) }
    var useSettings by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(p.steps > 0) }
    var useNeg by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(p.negativePrompt.isNotBlank()) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDone,
        title = { androidx.compose.material3.Text("Save as style") },
        text = {
            androidx.compose.foundation.layout.Column(
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
                modifier = Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()),
            ) {
                androidx.compose.material3.OutlinedTextField(value = name, onValueChange = { name = it.take(40) }, singleLine = true,
                    label = { androidx.compose.material3.Text("Style name") }, modifier = Modifier.fillMaxWidth())
                @androidx.compose.runtime.Composable fun row(on: Boolean, set: (Boolean) -> Unit, label: String, enabled: Boolean = true) =
                    androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        androidx.compose.material3.Checkbox(checked = on && enabled, onCheckedChange = set, enabled = enabled)
                        androidx.compose.material3.Text(label, style = MaterialTheme.typography.bodySmall)
                    }
                row(useModel, { useModel = it }, if (model.isNotBlank()) "Model: " + io.github.xororz.localdream.data.EaselCards.model(context, model).shown else "Model: not recorded", model.isNotBlank())
                row(useLoras, { useLoras = it }, if (loras.isNotEmpty()) "LoRAs: " + loras.joinToString(", ") { "${io.github.xororz.localdream.data.EaselCards.lora(context, it.first).shown} ${"%.2f".format(it.second)}" }
                    else "LoRAs: none recorded (pictures made before 2.18 did not save them)", loras.isNotEmpty())
                row(useSettings, { useSettings = it }, "Steps ${p.steps}, CFG ${"%.1f".format(p.cfg)}, ${p.scheduler}", p.steps > 0)
                row(useNeg, { useNeg = it }, "Leave-out words: " + p.negativePrompt.take(60).ifBlank { "none" }, p.negativePrompt.isNotBlank())
                androidx.compose.material3.Text("Style words: these are added to every prompt. Delete the subject (\"a castle on a cliff\") and keep the look (\"golden hour, painted, detailed\").",
                    style = MaterialTheme.typography.bodySmall)
                androidx.compose.material3.OutlinedTextField(value = words, onValueChange = { words = it }, minLines = 3,
                    label = { androidx.compose.material3.Text("Style words") }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(enabled = name.isNotBlank(), onClick = {
                val st = org.json.JSONObject().put("suffix", words.trim()).put("notes", "Saved from a picture in the Gallery")
                if (useModel && model.isNotBlank()) st.put("model", model)
                if (useLoras && loras.isNotEmpty()) st.put("loras", org.json.JSONArray(loras.map { org.json.JSONObject().put("name", it.first).put("weight", it.second.toDouble()) }))
                if (useSettings && p.steps > 0) st.put("steps", p.steps).put("cfg", p.cfg.toDouble()).put("scheduler", p.scheduler.takeIf { it != "-" } ?: "")
                if (useNeg && p.negativePrompt.isNotBlank()) st.put("negative", p.negativePrompt)
                io.github.xororz.localdream.data.EaselStyles.save(context, name.trim(), st)
                android.widget.Toast.makeText(context, "Style \"${name.trim()}\" saved. Pick it in Create › Style or in Stories.", android.widget.Toast.LENGTH_LONG).show()
                onDone()
            }) { androidx.compose.material3.Text("Save") }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDone) { androidx.compose.material3.Text("Cancel") } },
    )
}
