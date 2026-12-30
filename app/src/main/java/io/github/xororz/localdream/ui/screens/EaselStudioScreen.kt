package io.github.xororz.localdream.ui.screens

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import io.github.xororz.localdream.R
import io.github.xororz.localdream.data.EaselHandoff
import io.github.xororz.localdream.data.EaselDirector.Tool as DTool
import io.github.xororz.localdream.data.EaselWords.Part as WPart
import io.github.xororz.localdream.data.EaselWords.Action as WAction
import io.github.xororz.localdream.data.EaselModels
import io.github.xororz.localdream.data.EaselStyles
import io.github.xororz.localdream.data.GenerationMode
import io.github.xororz.localdream.data.HistoryManager
import io.github.xororz.localdream.data.LoraLibrary
import kotlinx.coroutines.sync.withLock
import io.github.xororz.localdream.data.ModelRepository
import io.github.xororz.localdream.navigation.Screen
import io.github.xororz.localdream.service.BackendService
import io.github.xororz.localdream.service.BackgroundGenerationService
import io.github.xororz.localdream.service.BackgroundGenerationService.GenerationState
import io.github.xororz.localdream.utils.saveImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.roundToInt

/** Set before a model switch so the studio does not stop the engine. */
/** Which tab the shared studio is showing: words to picture, picture to picture, or video. */
enum class EaselMode { CREATE, EDIT, VIDEO }

object EaselStudioFlags {
    /** 2.34: true while an edit (not a new picture) is painted. */
    @Volatile var repairPass = false
    @Volatile var switching = false
    /** Set by the Stop button; ends the current pass and the rest of a batch. */
    val stopped = kotlinx.coroutines.flow.MutableStateFlow(false)
    fun stop(context: android.content.Context) {
        stopped.value = true
        BackgroundGenerationService.stop(context)
    }
}

/**
 * The picture being worked on, shared by Create / Edit / Video and kept when the model changes,
 * plus the Undo / Redo history (copies only; the original file is never touched).
 */
object EaselShared {
    val result = mutableStateOf<Bitmap?>(null)
    val source = mutableStateOf<Bitmap?>(null)
    /** Model that painted the current picture (null = picked from the phone). */
    val madeBy = mutableStateOf<String?>(null)
    val undo = mutableStateListOf<Bitmap>()
    val redo = mutableStateListOf<Bitmap>()
    val recent = mutableStateListOf<Bitmap>()
    private const val MAX_STEPS = 10
    private const val MAX_BYTES = 160L * 1024 * 1024
    private fun trim(list: MutableList<Bitmap>) {
        while (list.size > MAX_STEPS) list.removeAt(0)
        while (list.size > 1 && (undo.sumOf { it.allocationByteCount.toLong() } + redo.sumOf { it.allocationByteCount.toLong() }) > MAX_BYTES) list.removeAt(0)
    }
    fun pushUndo(b: Bitmap) { undo.add(b); trim(undo) }
    fun undo(): Boolean {
        val cur = result.value ?: return false
        if (undo.isEmpty()) return false
        redo.add(cur); trim(redo)
        result.value = undo.removeAt(undo.lastIndex)
        return true
    }
    fun redo(): Boolean {
        val cur = result.value ?: return false
        if (redo.isEmpty()) return false
        undo.add(cur); trim(undo)
        result.value = redo.removeAt(redo.lastIndex)
        return true
    }
    /** Director steps still to run after a model switch (the new studio picks them up). */
    @Volatile var pendingDirector: List<io.github.xororz.localdream.data.EaselDirector.Step> = emptyList()
    /** A new picture to edit: history starts again. */
    fun startOver(b: Bitmap?, by: String?) { undo.clear(); redo.clear(); result.value = b; madeBy.value = by }
}

/** Which model Edit uses for repairs (Fix, words, remove, background). "auto" = an inpainting model if one is installed. */
object EaselRepair {
    private const val P = "easel_home"
    fun get(c: android.content.Context): String = c.getSharedPreferences(P, android.content.Context.MODE_PRIVATE).getString("repair_model", "auto") ?: "auto"
    fun set(c: android.content.Context, v: String) { c.getSharedPreferences(P, android.content.Context.MODE_PRIVATE).edit().putString("repair_model", v).apply() }
}

private data class WordPlan(
    val img: Bitmap, val edit: io.github.xororz.localdream.data.EaselWords.Edit, val mask: Bitmap, val text: String, val under: String = "",
    val hand: Bitmap? = null,   // 2.14: the hand holding the thing, when one does
)

private val SCream = Color(0xFFF6F8FC)
private val SInk = Color(0xFF121826)
private val SInkSoft = Color(0xFF4B5565)
private val SLine = Color(0xFFE2E8F0)
private val STeal = Color(0xFF1D3FBF)
private val SCard = Color(0xFFFFFFFF)
private val SWood = Color(0xFFEEF2FB)

private data class StudioSize(val label: String, val w: Int, val h: Int)
private val SIZES = listOf(
    StudioSize("Square", 512, 512),
    StudioSize("Portrait", 512, 768),
    StudioSize("Landscape", 768, 512),
    StudioSize("Small", 384, 384),
)
// SDXL models: the same four shapes at SDXL sizes
private val XL_SIZES = listOf(
    StudioSize("Square", 1024, 1024),
    StudioSize("Portrait", 768, 1024),
    StudioSize("Landscape", 1024, 768),
    StudioSize("Small", 768, 768),
)
private val SCHEDULERS = listOf("dpm_karras", "dpm", "euler_a", "euler", "dpm_sde_karras", "lcm")

/** Easel studio: one model, big canvas, big prompt editor. */
/** 2.5: an edit with no words paints what fits the area. It never uses the Create prompt (a battleship arm). */
// 2.34: no "photo" (it turned drawings into photos) and no "seamless" (Auto read it as "a texture" and added the ground-texture LoRA)
private const val EDIT_FILL = "natural continuation of the surrounding area, same light, same style"

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun EaselStudioScreen(
    modelId: String,
    navController: NavController,
    embedded: Boolean = false,
    onPickModel: (() -> Unit)? = null,
    trailing: @Composable () -> Unit = {},
    mode: EaselMode = EaselMode.CREATE,
    onGoTab: (EaselMode) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repo = remember { ModelRepository.getInstance(context) }
    LaunchedEffect(Unit) { repo.ensureLoaded() }
    val model = repo.models.firstOrNull { it.id == modelId }
    val prefs = remember { context.getSharedPreferences("easel_studio_$modelId", android.content.Context.MODE_PRIVATE) }
    // 2.3: a model starts with its card settings (fast models need few steps and CFG 1). Old untouched
    // defaults (22 steps, CFG 7) on a fast model are reset once: they made one picture take 32 min and burnt it.
    remember(modelId) {
        val card = runCatching { io.github.xororz.localdream.data.EaselCards.model(context, modelId) }.getOrNull()
        if (card != null && card.steps > 0 && card.cfg > 0f && !prefs.getBoolean("card_defaults_v1", false)) {
            val untouched = !prefs.contains("steps") || (prefs.getInt("steps", 22) == 22 && prefs.getFloat("cfg", 7f) == 7f)
            val e = prefs.edit().putBoolean("card_defaults_v1", true)
            if (untouched) e.putInt("steps", card.steps).putFloat("cfg", card.cfg).let { if (card.scheduler.isNotBlank()) it.putString("scheduler", card.scheduler) else it }
            e.apply()
        }
        0
    }
    val history = remember { HistoryManager(context) }

    var prompt by remember { mutableStateOf(prefs.getString("prompt", "") ?: "") }
    var negative by remember {
        mutableStateOf(prefs.getString("negative", null) ?: "lowres, blurry, bad anatomy, extra fingers, watermark, text")
    }
    var steps by remember { mutableIntStateOf(prefs.getInt("steps", 22)) }
    var cfg by remember { mutableFloatStateOf(prefs.getFloat("cfg", 7f)) }
    var scheduler by remember { mutableStateOf(prefs.getString("scheduler", "dpm_karras") ?: "dpm_karras") }
    var seedText by remember { mutableStateOf("") }
    var sizeIdx by remember { mutableIntStateOf(prefs.getInt("size", 0)) }
    val isXl = remember(modelId) { runCatching { io.github.xororz.localdream.data.EaselModels.isSdxl(context, modelId) }.getOrDefault(false) }
    fun sizeAt(i: Int) = SIZES[i.coerceIn(0, SIZES.lastIndex)].let { if (isXl) XL_SIZES[i.coerceIn(0, XL_SIZES.lastIndex)] else it }
    val size = sizeAt(sizeIdx)
    var enhance by remember { mutableStateOf(EaselStyles.enhance(context)) }
    var activeStyle by remember { mutableStateOf(EaselStyles.active(context)) }
    var loraCount by remember { mutableIntStateOf(LoraLibrary.selection(context).size) }
    var showLora by remember { mutableStateOf(false) }
    var showTune by remember { mutableStateOf(false) }
    var showStyles by remember { mutableStateOf(false) }
    var source by EaselShared.source
    var strength by remember { mutableFloatStateOf(0.6f) }
    var faceFix by remember { mutableStateOf(prefs.getBoolean("face_fix", false)) }
    var keepFace by remember { mutableStateOf(true) }
    var note by remember { mutableStateOf<String?>(null) }

    var result by EaselShared.result
    var resultSeed by remember { mutableStateOf<Long?>(null) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    var running by remember { mutableStateOf(false) }
    var batchLeft by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var upscaling by remember { mutableStateOf(false) }
    var fast by remember { mutableStateOf(prefs.getBoolean("fast", false)) }
    var fastDecode by remember { mutableStateOf(io.github.xororz.localdream.service.EaselSdxlImport.fastDecode(context)) }
    var fastEncode by remember { mutableStateOf(io.github.xororz.localdream.service.EaselSdxlImport.fastEncode(context)) }
    var removeUnder by remember { mutableStateOf(context.getSharedPreferences("easel_home", android.content.Context.MODE_PRIVATE).getBoolean("remove_under", true)) }
    var uiPiece by remember { mutableStateOf<Pair<io.github.xororz.localdream.data.EaselUiPieces.Piece, io.github.xororz.localdream.data.EaselUiPieces.Swatch>?>(null) }
    var showUiSheet by remember { mutableStateOf(false) }
    var showExpand by remember { mutableStateOf(false) }
    var showRepose by remember { mutableStateOf(false) }
    var showMove by remember { mutableStateOf(false) }
    var straightenDeg by remember { mutableStateOf<Float?>(null) }
    var showTools by remember { mutableStateOf(false) }
    var videoBusy by remember { mutableStateOf(false) }
    var showMotion by remember { mutableStateOf(false) }
    var editTool by remember { mutableStateOf<String?>("words") }   // "words" | "restyle" in Edit
    var showAdvanced by remember { mutableStateOf(false) }
    var showVideos by remember { mutableStateOf(false) }
    val videoToShow by EaselVideoBus.show.collectAsState()
    var showKit by remember { mutableStateOf(false) }
    var wordsText by remember { mutableStateOf("") }
    // ControlNet
    var controlType by remember { mutableStateOf<String?>(null) }
    var controlBmp by remember { mutableStateOf<Bitmap?>(null) }
    var controlScale by remember { mutableFloatStateOf(prefs.getFloat("control_scale", 0.9f)) }
    var showControl by remember { mutableStateOf(false) }
    val controlStatus by EaselAddOnJob.status.collectAsState()
    val controlInstalling by EaselAddOnJob.busy.collectAsState()
    var sketching by remember { mutableStateOf(false) }
    val controlTick by EaselAddOnJob.tick.collectAsState()
    var showHistory by remember { mutableStateOf(false) }
    var showGallery by remember { mutableStateOf(false) }
    var showChar by remember { mutableStateOf(false) }
    var describing by remember { mutableStateOf(false) }
    var galleryTick by remember { mutableIntStateOf(0) }
    val charResults = remember { mutableStateListOf<Pair<String, Bitmap>>() }
    var charStatus by remember { mutableStateOf<String?>(null) }
    var wordsBusy by remember { mutableStateOf(false) }
    // 2.20: every edit runs as one job; Stop cancels all of its steps (a later step no longer starts after Stop)
    val editJobs = remember { mutableListOf<kotlinx.coroutines.Job>() }
    fun editLaunch(block: suspend kotlinx.coroutines.CoroutineScope.() -> Unit): kotlinx.coroutines.Job {
        val j = scope.launch(block = block)
        editJobs.add(j); j.invokeOnCompletion { editJobs.remove(j) }
        return j
    }
    var fixPrefill by remember { mutableStateOf("") }
    var fixMask by remember { mutableStateOf<Bitmap?>(null) }
    var chooser by remember { mutableStateOf<Triple<Bitmap, io.github.xororz.localdream.data.EaselWords.Edit, List<io.github.xororz.localdream.data.EaselWords.Box>>?>(null) }
    val hasLcm = remember(loraCount, showLora) { LoraLibrary.list(context).any { it.nameWithoutExtension.lowercase().contains("lcm") } }
    var viewing by remember { mutableStateOf<Bitmap?>(null) }
    var fixing by remember { mutableStateOf(false) }
    var engineModelId by remember { mutableStateOf(modelId) }
    // The engine may hold the picture model or the repair (inpainting) model.
    val isInpaintModel by remember { androidx.compose.runtime.derivedStateOf { EaselModels.isInpaint(context, engineModelId) } }
    val inpaintModels = repo.models.filter { it.isDownloaded && EaselModels.isInpaint(context, it.id) }
    // 1.75: pose control for SDXL edits (see EaselPose)
    var poseOn by remember { mutableStateOf(io.github.xororz.localdream.data.EaselPose.on(context)) }
    // 1.101: the pose guide in Create (a ready pose the picture must follow; SDXL, square size)
    var posePreset by remember { mutableStateOf(prefs.getString("pose_preset", "") ?: "") }
    var showPoses by remember { mutableStateOf(false) }
    // 1.107: layout guide (Create): a picture whose sketch, lines, outlines or depth the new picture follows
    var layoutKind by remember { mutableStateOf("") }
    var layoutPic by remember { mutableStateOf<Bitmap?>(null) }
    var layoutBusy by remember { mutableStateOf<String?>(null) }
    var showLayouts by remember { mutableStateOf(false) }
    var showSession by remember { mutableStateOf(prefs.getBoolean("show_session", false)) }
    var askReset by remember { mutableStateOf(false) }
    var layoutWant by remember { mutableStateOf("") }
    var poseInstalled by remember { mutableStateOf(io.github.xororz.localdream.data.EaselPose.installed(context)) }
    var poseBusy by remember { mutableStateOf<String?>(null) }
    var posePass by remember { mutableStateOf<io.github.xororz.localdream.data.EaselPose.Control?>(null) }
    // 1.72: on SDXL, "Automatic" picks the model and LoRA for each edit (see chooseForEdit)
    var editPick by remember { mutableStateOf<io.github.xororz.localdream.data.EaselCards.EditPick?>(null) }
    val lookCache = remember { HashMap<Int, String>() }
    var homeSaid by remember { mutableStateOf("") }   // 2.34: what the home server did for this edit, shown with the selection
    // 1.76: a picture made here keeps the model that made it. Only a photo opened from the phone gets a model by its look.
    var pictureForeign by remember { mutableStateOf(false) }
    /** The repair model: the user's pick, else the inpainting model whose name best matches this model. */
    fun repairModelId(): String {
        val pick = EaselRepair.get(context)
        val ok = repo.models.filter { it.isDownloaded }.map { it.id }
        return when {
            isXl && pick == "auto" -> editPick?.modelId?.takeIf { it in ok } ?: modelId
            pick == "same" -> modelId
            pick != "auto" && pick in ok -> pick
            else -> inpaintModels.maxByOrNull { m -> m.id.lowercase().commonPrefixWith(modelId.lowercase()).length }?.id ?: modelId
        }
    }
    var keepMask by remember { mutableStateOf<Bitmap?>(null) }
    var keepEditing by remember { mutableStateOf(false) }
    var matchColors by remember { mutableStateOf(prefs.getBoolean("match_colors", true)) }
    var fixMsg by remember { mutableStateOf<String?>(null) }
    val fixStack = EaselShared.undo
    val redoStack = EaselShared.redo
    var lastFix by remember { mutableStateOf<Triple<Bitmap, Bitmap, Pair<String, Float>>?>(null) }
    val recent = EaselShared.recent
    var wordPlan by remember { mutableStateOf<WordPlan?>(null) }
    var showBg by remember { mutableStateOf(false) }
    var clothesFor by remember { mutableStateOf<io.github.xororz.localdream.data.EaselCloth.Ask?>(null) }
    var showRepairPick by remember { mutableStateOf(false) }
    var showStrength by remember { mutableStateOf(false) }
    var editStrength by remember { mutableFloatStateOf(prefs.getFloat("edit_strength", -1f)) }  // -1 = automatic
    var gpu by remember { mutableStateOf(true) }
    val homePrefs = remember { context.getSharedPreferences("easel_home", android.content.Context.MODE_PRIVATE) }
    var auto by remember { mutableStateOf(homePrefs.getBoolean("auto", true)) }
    var lastPlanSubjects by remember { mutableStateOf<List<String>>(emptyList()) }
    var rated by remember { mutableStateOf<Bitmap?>(null) }
    var autoPlan by remember { mutableStateOf<Pair<io.github.xororz.localdream.data.EaselCards.Plan, Int>?>(null) }
    // director (Ask Easel)
    var askText by remember { mutableStateOf("") }
    var dirPlan by remember { mutableStateOf<io.github.xororz.localdream.data.EaselDirector.Plan?>(null) }
    var dirPlanning by remember { mutableStateOf(false) }
    var dirRunning by remember { mutableStateOf(false) }
    var dirStatus by remember { mutableStateOf<String?>(null) }
    var dirFoundBy by remember { mutableStateOf("") }
    var llmInstalled by remember { mutableStateOf(io.github.xororz.localdream.data.EaselLlm.ready(context)) }
    var llmProgress by remember { mutableStateOf<Int?>(null) }

    fun persist() {
        prefs.edit().putString("prompt", prompt).putString("negative", negative).putInt("steps", steps)
            .putFloat("cfg", cfg).putString("scheduler", scheduler).putInt("size", sizeIdx).apply()
    }

    // ---- engine: keep the backend loaded for this model and size
    val backendState by BackendService.backendState.collectAsState()
    val engineOwner by io.github.xororz.localdream.service.EaselEngine.owner.collectAsState()
    val serving by BackendService.servingModelId.collectAsState()
    val ready = backendState is BackendService.BackendState.Running && serving == engineModelId
    fun startBackend() {
        val m = repo.models.firstOrNull { it.id == engineModelId } ?: model ?: return
        if (io.github.xororz.localdream.service.EaselEngine.claudeBusy) { io.github.xororz.localdream.service.EaselEngine.claudeTouched = true; return }  // reload after Claude's job, in runPass
        context.startForegroundService(
            Intent(context, BackendService::class.java).apply {
                putExtra("modelId", m.id)
                putExtra("backendType", m.backendType)
                putExtra("width", size.w)
                putExtra("height", size.h)
                putExtra("use_opencl", gpu)
            },
        )
    }
    LaunchedEffect(model?.id, engineModelId, sizeIdx) { if (model != null) startBackend() }
    // after a Claude job, load this studio's model again (in line, so it never cuts a job off)
    LaunchedEffect(engineOwner) {
        if (engineOwner == null && io.github.xororz.localdream.service.EaselEngine.claudeTouched && !running && model != null) {
            io.github.xororz.localdream.service.EaselEngine.use(io.github.xororz.localdream.service.EaselEngine.STUDIO) {
                if (io.github.xororz.localdream.service.EaselEngine.claudeTouched) {
                    io.github.xororz.localdream.service.EaselEngine.claudeTouched = false
                    startBackend()
                    kotlinx.coroutines.delay(1500)
                    withTimeoutOrNull(300_000L) {
                        BackendService.backendState.first { it is BackendService.BackendState.Running && BackendService.servingModelId.value == engineModelId }
                    }
                }
            }
        }
    }
    // Leaving the studio frees the model (and the engine port Claude jobs use).
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            persist()
            // switching models in the Create tab: the engine reloads by itself
            if (EaselStudioFlags.switching) { EaselStudioFlags.switching = false; return@onDispose }
            if (BackgroundGenerationService.isServiceRunning.value) BackgroundGenerationService.stop(context)
            // never pull the engine out from under a Claude job
            if (!io.github.xororz.localdream.service.EaselEngine.claudeBusy) context.startForegroundService(
                Intent(context, BackendService::class.java).setAction(BackendService.ACTION_STOP),
            )
            BackgroundGenerationService.clearCompleteState()
        }
    }

    // ---- one engine pass; returns the picture and seed (nothing is recorded)
    suspend fun runPassLocked(src0: Bitmap?, mask0: Bitmap?, str0: Float, text: String, seed: Long?, soft: Boolean, neg: String?, ctrl: Pair<String, Bitmap>?, connRetry: Boolean = true): Pair<Bitmap, Long?>? {
        val cs = sizeAt(sizeIdx)
        // Inpainting model with words only: paint the whole of a blank grey canvas (the proven Fix path)
        val blankInpaint = isInpaintModel && src0 == null
        val src = if (blankInpaint) Bitmap.createBitmap(cs.w, cs.h, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.rgb(128, 128, 128)) } else src0
        val mask = if (blankInpaint) Bitmap.createBitmap(cs.w, cs.h, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.WHITE) } else mask0
        val str = if (blankInpaint) 1.0f else str0
        // ControlNet: an explicit control for this pass, else the active one (normal models only)
        val useCtrl = (ctrl ?: controlType?.let { t -> controlBmp?.let { t to it } })
            ?.takeIf { !isInpaintModel && io.github.xororz.localdream.data.EaselControl.installed(context, it.first) }
        val poseUse = posePass?.takeIf { isXl }   // 2.33: any shape: SDXL always paints a 1024 square, and every guide is drawn on that square
        if (poseUse != null) withContext(Dispatchers.IO) { io.github.xororz.localdream.data.EaselControl.writeControlPng(context, poseUse.image) }
        else if (useCtrl != null) withContext(Dispatchers.IO) {
            io.github.xororz.localdream.data.EaselControl.ensureUnetCn(context, modelId)
            io.github.xororz.localdream.data.EaselControl.writeControlPng(context, Bitmap.createScaledBitmap(useCtrl.second, cs.w, cs.h, true))
        }
        withContext(Dispatchers.IO) {
            fun b64(b: Bitmap): String {
                val out = ByteArrayOutputStream()
                b.compress(Bitmap.CompressFormat.PNG, 100, out)
                return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            }
            if (src != null) File(context.filesDir, "tmp.txt").writeText(b64(src))
            if (mask != null) File(context.filesDir, "mask.txt").writeText(b64(mask))
        }
        BackgroundGenerationService.resetState()
        context.startForegroundService(
            Intent(context, BackgroundGenerationService::class.java).apply {
                putExtra("prompt", text)
                putExtra("negative_prompt", neg ?: negative)
                val useFast = fast && hasLcm
                val ep = editPick?.takeIf { io.github.xororz.localdream.service.EaselEdit.loraOverride != null }
                // 2.34: an edit on a normal model (25 steps, CFG 5 = about 20 minutes) is painted in 8 steps with the speed LoRA (added by EaselTune)
                val eSteps = ep?.steps ?: steps
                val quick = !useFast && isXl && EaselStudioFlags.repairPass && eSteps > 12 && io.github.xororz.localdream.data.EaselFlags.speedLora &&
                    !io.github.xororz.localdream.data.EaselCards.isSpeed(engineModelId) && io.github.xororz.localdream.service.EaselTune.speedLora(context) != null
                putExtra("steps", if (useFast) 6 else if (quick) 8 else eSteps)
                putExtra("cfg", if (useFast) 1.5f else if (quick) 1f else ep?.cfg ?: cfg)
                if (useFast) putExtra("fast", true)
                seed?.let { putExtra("seed", it) }
                putExtra("width", cs.w)
                putExtra("height", cs.h)
                putExtra("effective_width", cs.w)
                putExtra("effective_height", cs.h)
                putExtra("denoise_strength", str)
                putExtra("use_opencl", gpu)
                putExtra("scheduler", if (useFast || quick) "lcm" else ep?.scheduler ?: scheduler)
                putExtra("backend_host", BackgroundGenerationService.LOCAL_BACKEND_HOST)
                putExtra("live_preview", true)
                if (src != null) putExtra("has_image", true)
                if (src != null && mask != null) putExtra("has_mask", true)
                if (soft && mask != null) putExtra("soft_inpaint", true)
                if (poseUse != null) {
                    putExtra("control_dir", poseUse.dir); putExtra("control_scale", poseUse.scale); putExtra("control_end", poseUse.end)
                } else if (useCtrl != null) {
                    putExtra("control_dir", io.github.xororz.localdream.data.EaselControl.dir(context, useCtrl.first).absolutePath)
                    putExtra("control_scale", if (ctrl != null) 1.0f else controlScale)
                }
            },
        )
        // finished, failed, or stopped by the user (Stop sends Idle, so watch the Stop flag too)
        val end = kotlinx.coroutines.flow.merge(
            BackgroundGenerationService.generationState.filter { it is GenerationState.Complete || it is GenerationState.Error },
            EaselStudioFlags.stopped.filter { it }.map { GenerationState.Idle },
        ).first()
        withTimeoutOrNull(5000L) { BackgroundGenerationService.isServiceRunning.first { !it } }
        BackgroundGenerationService.resetState()
        return when (end) {
            is GenerationState.Complete -> end.bitmap to end.seed
            is GenerationState.Error -> {
                val msg = end.message ?: ""
                val engineDown = Regex("connect|refused|reset|timeout|timed out|broken pipe|unexpected end", RegexOption.IGNORE_CASE).containsMatchIn(msg)
                if (engineDown && connRetry && !EaselStudioFlags.stopped.value) {
                    // the engine was still starting (or restarting after a LoRA change): wait for it, then try once more
                    note = "The engine was still starting. Waiting for it, then trying again…"
                    withTimeoutOrNull(120_000L) {
                        BackendService.backendState.first { it is BackendService.BackendState.Running && BackendService.servingModelId.value == engineModelId }
                    }
                    kotlinx.coroutines.delay(2500)
                    val again = runPassLocked(src0, mask0, str0, text, seed, soft, neg, ctrl, connRetry = false)
                    if (again != null) note = null
                    return again
                }
                if (engineDown) { error = "The engine did not answer. Tap Paint again."; return null }
                // 1.108: SDXL runs on the CPU only, so an SDXL error is never a GPU failure: show it, do not retry
                if (isXl) { error = "The picture failed: ${end.message}"; return null }
                if (gpu && !EaselStudioFlags.stopped.value) {
                    // GPU failed: try once more on the CPU and stay on the CPU for this session
                    gpu = false
                    note = "The GPU failed (${end.message}). Trying again on the CPU (slower)…"
                    // 1.98: a GPU failure often restarts the engine; the CPU try waits for it (before, it failed at once
                    // with "The engine did not answer")
                    val again = runPassLocked(src0, mask0, str0, text, seed, soft, neg, ctrl, connRetry = true)
                    if (again != null) note = "Running on the CPU for now: the GPU failed on this job."
                    else gpu = true
                    again
                } else { error = end.message; null }
            }
            else -> { note = "Stopped"; null }
        }
    }

    fun makeLoop() {
        if (videoBusy || recent.size < 2) return
        val pics = recent.toList().take(12).reversed()
        videoBusy = true; error = null
        scope.launch {
            val uri = withContext(Dispatchers.IO) {
                runCatching {
                    io.github.xororz.localdream.service.EaselVideo.loopVideo(context, pics) { msg, p ->
                        scope.launch(Dispatchers.Main) { note = "$msg ${(p * 100).roundToInt()}%" }
                    }
                }
            }
            videoBusy = false; note = null
            uri.onSuccess { u ->
                if (u != null) io.github.xororz.localdream.service.EaselVideo.play(context, u) else error = "Video: could not save"
            }.onFailure { error = "Video: ${it.message}" }
        }
    }

    fun makeLivingPhoto(b: Bitmap) {
        if (videoBusy) return
        videoBusy = true; error = null
        scope.launch {
            val uri = io.github.xororz.localdream.service.EaselEngine.use(io.github.xororz.localdream.service.EaselEngine.STUDIO) { withContext(Dispatchers.IO) {
                runCatching {
                    io.github.xororz.localdream.service.EaselVideo.livingPhoto(context, "http://" + BackgroundGenerationService.LOCAL_BACKEND_HOST, b) { msg, p ->
                        scope.launch(Dispatchers.Main) { note = "$msg ${(p * 100).roundToInt()}%" }
                    }
                }
            } }
            videoBusy = false; note = null
            uri.onSuccess { u ->
                if (u != null) { Toast.makeText(context, "Saved to Movies/Easel", Toast.LENGTH_SHORT).show(); io.github.xororz.localdream.service.EaselVideo.play(context, u) }
                else error = "Video: could not save"
            }.onFailure { error = "Video: ${it.message}" }
        }
    }

    /** Loads [id] into the engine (picture model or repair model) and waits until it is ready. */
    suspend fun useEngine(id: String) {
        if (engineModelId == id && BackendService.backendState.value is BackendService.BackendState.Running && BackendService.servingModelId.value == id) return
        if (engineModelId != id) {
            val name = repo.models.firstOrNull { it.id == id }?.name ?: id
            note = "Loading ${if (id == modelId) "picture" else "repair"} model $name…"
            engineModelId = id
        }
        kotlinx.coroutines.delay(800)
        withTimeoutOrNull(300_000L) {
            BackendService.backendState.first { it is BackendService.BackendState.Running && BackendService.servingModelId.value == id }
        }
    }
    suspend fun prepareEngine(repair: Boolean) = useEngine(if (repair) repairModelId() else modelId)
    /** Picks the model and LoRA for one edit: the model that fits the look of the picture, the LoRA that fits the words. */
    suspend fun chooseForEdit(img: Bitmap, text: String) {
        editPick = null; io.github.xororz.localdream.service.EaselEdit.loraOverride = null
        if (!isXl || EaselRepair.get(context) != "auto") return
        val key = System.identityHashCode(img)
        if (pictureForeign && lookCache[key] == null && io.github.xororz.localdream.data.EaselHome.enabled(context)) {
            note = "Home server is looking at the picture style…"
            withContext(Dispatchers.IO) { io.github.xororz.localdream.data.EaselHome.look(context, img) }?.let { lookCache[key] = it }
        }
        val models = repo.models.filter { it.isDownloaded && it.runOnCpu && !EaselModels.isInpaint(context, it.id) && it.id !in EaselModels.hidden(context) &&
            runCatching { EaselModels.isSdxl(context, it.id) }.getOrDefault(false) }.map { it.id to it.name }
        val loras = LoraLibrary.list(context).filter { runCatching { LoraLibrary.isSdxl(context, it) }.getOrDefault(false) }.map { it.nameWithoutExtension }
        val pl = io.github.xororz.localdream.data.EaselCards.planEdit(context, text, if (pictureForeign) lookCache[key] else null, models, modelId, loras, steps, cfg, scheduler) ?: return
        editPick = pl
        io.github.xororz.localdream.service.EaselEdit.loraOverride = pl.loras
        note = pl.why
    }

    suspend fun runPass(src: Bitmap?, mask: Bitmap?, str: Float, text: String, seed: Long? = seedText.toLongOrNull(), soft: Boolean = false, neg: String? = null, ctrl: Pair<String, Bitmap>? = null, repair: Boolean = false): Pair<Bitmap, Long?>? {
        EaselStudioFlags.stopped.value = false
        if (io.github.xororz.localdream.service.EaselEngine.owner.value == io.github.xororz.localdream.service.EaselEngine.CLAUDE) note = "Waiting for Claude's job to finish. Yours is next."
        return io.github.xororz.localdream.service.EaselEngine.use(io.github.xororz.localdream.service.EaselEngine.STUDIO) {
            if (io.github.xororz.localdream.service.EaselEngine.claudeTouched) {
                // Claude may have loaded another model or size: load ours again first
                io.github.xororz.localdream.service.EaselEngine.claudeTouched = false
                note = "Loading your model again…"
                startBackend()
                kotlinx.coroutines.delay(1500)
                withTimeoutOrNull(300_000L) {
                    BackendService.backendState.first { it is BackendService.BackendState.Running && BackendService.servingModelId.value == engineModelId }
                }
                note = null
            }
            prepareEngine(repair)
            // 2.33: an edit is painted in the look of the picture (drawn stays drawn), whatever words the tool uses
            val words = if (repair && src != null) io.github.xororz.localdream.service.EaselTune.editWords(text, if (pictureForeign) "" else prompt, if (pictureForeign) (result ?: source)?.let { lookCache[System.identityHashCode(it)] } else null) else text
            EaselStudioFlags.repairPass = repair && src != null
            io.github.xororz.localdream.service.EaselTune.partPass = src != null && (soft || repair)
            try { runPassLocked(src, mask, str, words, seed, soft, neg, ctrl) } finally { EaselStudioFlags.repairPass = false; io.github.xororz.localdream.service.EaselTune.partPass = false }
        }
    }

    // ---- face fix: repaint small faces at full resolution and blend them back
    /**
     * Face fix must only describe a face. Using the whole prompt ("full body, dress, legs…") makes the
     * model paint a body inside the face. Keep only the words about who it is and how the face looks.
     */
    fun facePrompt(): Pair<String, String> {
        // 2.31: whole phrases (not cut-out words), the picture's own look words, and no forced "photo" / "skin texture"
        val E = io.github.xororz.localdream.service.EaselStoryEngine
        // 2.33: an opened photo has no prompt of its own: words left from another picture would paint another person
        val own = if (pictureForeign) (when ((result ?: source)?.let { lookCache[System.identityHashCode(it)] }) { "painting" -> "digital painting"; "anime" -> "anime illustration"; "photo" -> "photo"; else -> "" }) else prompt
        val text = (E.lookPhrases(own) + listOf("head and shoulders portrait") + E.facePhrases(own) + listOf("detailed face", "sharp eyes", "sharp focus")).distinct().joinToString(", ")
        val neg = listOf(negative.trim().trimEnd(','), "body, torso, hands, fingers, breasts, extra face, two faces, deformed, blurry").filter { it.isNotBlank() }.joinToString(", ")
        return text to neg
    }
    /** A small face crop is sharpened with the upscaler before repainting, so the model starts from detail, not blur. */
    suspend fun sharpCrop(c0: Bitmap): Bitmap {
        if (maxOf(c0.width, c0.height) >= size.w * 0.6f) return Bitmap.createScaledBitmap(c0, size.w, size.h, true)
        val up = withContext(Dispatchers.IO) {
            runCatching { io.github.xororz.localdream.service.EaselTools.upscale(context, "http://" + BackgroundGenerationService.LOCAL_BACKEND_HOST, c0) }.getOrNull()
        }
        return Bitmap.createScaledBitmap(up ?: c0, size.w, size.h, true)
    }

    /**
     * 2.32: finds faces with the pose finder, cuts out the WHOLE head, repaints an oval over the face and uses the result only
     * when it is still the same face in the same place. A person seen from behind is left alone (before, a face could be
     * painted on the back of a head).
     */
    suspend fun faceFixPass(img: Bitmap, skipFaces: Boolean): Bitmap {
        if (skipFaces) return img
        val T = io.github.xororz.localdream.service.EaselTools
        val url = "http://" + BackgroundGenerationService.LOCAL_BACKEND_HOST
        val faces = withContext(Dispatchers.IO) { T.faceSpots(context, url, img) }
        if (faces.isEmpty()) { note = "Face fix: no face found"; return img }
        var out = img
        var fixed = 0; var kept = 0
        for (f in faces.filter { it.eyes >= 7f }.sortedByDescending { it.eyes }) {
            if (fixed + kept >= 4) break
            if (f.eyes > img.width * (if (isXl) 0.075f else 0.12f)) continue   // a near face is painted well already
            val box = T.faceBoxAspect(f, img.width, img.height, size.h / size.w.toFloat())
            val crop = sharpCrop(Bitmap.createBitmap(out, box.left, box.top, box.width(), box.height()))
            val oval = T.ovalMask(size.w, size.h, T.FACE_SOLID, T.FACE_EDGE)
            val (ft, fn) = facePrompt()
            val r = runPass(crop, oval, 0.4f, ft, neg = fn, soft = true) ?: continue
            if (EaselStudioFlags.stopped.value) break
            val held = withContext(Dispatchers.IO) { T.faceHeld(T.faceSpots(context, url, crop).firstOrNull(), T.faceSpots(context, url, r.first).firstOrNull()) }
            val before = T.facesKept
            if (held) out = T.pasteFace(out, r.first, box)
            if (held && T.facesKept == before) fixed++ else kept++
        }
        note = when {
            fixed > 0 -> "Face fix: repainted $fixed face(s)" + if (kept > 0) ", kept $kept as painted" else ""
            kept > 0 -> "Face fix: the repaint changed the face, so the painted one was kept"
            else -> "Face fix: face already large. Tap Upscale for sharper detail."
        }
        return out
    }

    fun record(bmp: Bitmap, seed: Long?, img2img: Boolean) {
        // edits go on the Undo list; a new picture from words starts a new history
        if (img2img) { result?.takeIf { it !== bmp }?.let { EaselShared.pushUndo(it) }; redoStack.clear() }
        else { EaselShared.startOver(null, modelId); pictureForeign = false }
        // the look the home server saw goes on with the edited picture (before, it was asked again for every edit)
        if (img2img) (result ?: source)?.let { o -> lookCache[System.identityHashCode(o)]?.let { lookCache[System.identityHashCode(bmp)] = it } }
        result = bmp
        resultSeed = seed
        recent.add(0, bmp)
        if (recent.size > 12) recent.removeAt(recent.lastIndex)
        val mode = if (img2img) GenerationMode.IMG2IMG else GenerationMode.TXT2IMG
        scope.launch(Dispatchers.IO) {
            history.saveGeneratedImage(
                modelId = modelId,
                bitmap = bmp,
                params = GenerationParameters(
                    steps = steps, cfg = cfg, seed = seed, prompt = prompt, negativePrompt = negative,
                    generationTime = null, width = bmp.width, height = bmp.height,
                    runOnCpu = model?.runOnCpu ?: true, denoiseStrength = strength, useOpenCL = true,
                    scheduler = scheduler, mode = mode,
                    loras = LoraLibrary.selection(context).entries.joinToString(",") { "${it.key}:${it.value}" }, modelUsed = modelId,
                ),
                mode = mode,
            )
        }
    }

    // ---- one full picture: optional keep-face mask, generation, optional face fix
    fun curSizeFor() = sizeAt(sizeIdx)
    suspend fun runOne(): Boolean {
        val T = io.github.xororz.localdream.service.EaselTools
        // Create is words-to-picture only; Edit restyles the working picture
        val source0 = source
        val source = if (mode == EaselMode.CREATE) null else source0
        // centre-crop the picture to the engine's shape (no squashing), same crop for the Keep mask
        val cropRect = source?.let { T.cropRectToAspect(it.width, it.height, size.w / size.h.toFloat()) }
        val src = source?.let { Bitmap.createScaledBitmap(T.crop(it, cropRect!!), size.w, size.h, true) }
        // keepSoft: white = keep exactly (faces + Keep brush)
        var keepSoft: Bitmap? = null
        if (src != null) withContext(Dispatchers.Default) {
            val notes = ArrayList<String>()
            if (keepFace) {
                val faces = T.findFaces(src)
                if (faces.isNotEmpty()) keepSoft = T.invertMask(T.keepFaceMask(size.w, size.h, faces))
                notes.add(if (faces.isEmpty()) "no face found" else "${faces.size} face(s) kept")
            }
            keepMask?.let { km ->
                val k = Bitmap.createScaledBitmap(T.crop(km, cropRect!!), size.w, size.h, true)
                val soft = T.featherMask(k, 6)
                keepSoft = keepSoft?.let { T.maxMask(it, soft) } ?: soft
                notes.add("painted parts kept")
            }
            note = if (notes.isEmpty()) null else "Keep: " + notes.joinToString(", ")
        }
        val mask = keepSoft?.let { T.repaintMaskFromKeep(it) }
        // 1.101: pose guide (Create only)
        val layout = if (mode == EaselMode.CREATE && isXl && layoutKind.isNotEmpty() && layoutPic != null && size.w == 1024 && size.h == 1024)
            withContext(Dispatchers.IO) {
                io.github.xororz.localdream.data.EaselAdapters.control(context, "http://" + BackgroundGenerationService.LOCAL_BACKEND_HOST, layoutKind,
                    io.github.xororz.localdream.service.EaselTools.crop(layoutPic!!, io.github.xororz.localdream.service.EaselTools.cropRectToAspect(layoutPic!!.width, layoutPic!!.height, 1f)))
            }.also { if (it == null) note = "Layout guide not used: " + io.github.xororz.localdream.data.EaselAdapters.why }
            else null
        // the engine holds one adapter at a time: a layout guide comes before a pose guide
        val guide = layout ?: if (mode == EaselMode.CREATE && isXl && posePreset.isNotEmpty() && size.w == 1024 && size.h == 1024)
            io.github.xororz.localdream.data.EaselPose.presetControl(context, posePreset) else null
        // 2.33: a group: a skeleton per person, then a count; one more paint when a person is missing
        val P = io.github.xororz.localdream.service.EaselPeople
        val want = if (mode == EaselMode.CREATE && isXl && uiPiece == null && io.github.xororz.localdream.data.EaselFlags.groups) P.count(prompt) else 0
        val group = want in 2..P.MAX && guide == null
        val gsize = curSizeFor()
        val guide2 = guide ?: if (group) P.guide(context, want, gsize.w, gsize.h, prompt) else null
        if (guide2 != null) posePass = guide2
        var r = try { runPass(src, mask, strength, prompt) } finally { if (guide2 != null) posePass = null } ?: return false
        if (group && !EaselStudioFlags.stopped.value) {
            val url = "http://" + BackgroundGenerationService.LOCAL_BACKEND_HOST
            val got = withContext(Dispatchers.IO) { P.seen(context, url, r.first) }
            if (got != null && got < want) {
                note = "Only $got of $want people came out. Painting once more…"
                posePass = P.guide(context, want, gsize.w, gsize.h, prompt, firm = true)
                val r2 = try { runPass(src, mask, strength, prompt, seed = kotlin.random.Random.nextLong(1, Int.MAX_VALUE.toLong())) } finally { posePass = null }
                if (r2 != null) {
                    val got2 = withContext(Dispatchers.IO) { P.seen(context, url, r2.first) } ?: 0
                    if (P.better(want, got, got2)) r = r2
                    note = "People: $got of $want, second try $got2. The better picture is shown."
                }
            }
        }
        var img = r.first
        if (src != null) img = withContext(Dispatchers.Default) {
            var out = img
            if (matchColors) out = T.colorMatch(out, src, 0.8f)
            // put kept parts back exactly as they were (the engine softens them slightly)
            keepSoft?.let { out = T.pasteMasked(out, src, android.graphics.Rect(0, 0, size.w, size.h), it) }
            out
        }
        if (faceFix && uiPiece == null) img = faceFixPass(img, skipFaces = src != null && keepFace)
        if (uiPiece != null) img = withContext(Dispatchers.IO) {
            // UI piece: clear the white background and trim to the piece
            runCatching {
                T.trim(T.removeBackground(context, "http://" + BackgroundGenerationService.LOCAL_BACKEND_HOST, img))
            }.getOrDefault(img)
        }
        record(img, r.second, src != null)
        return true
    }

    fun generate(count: Int) {
        if (running || prompt.isBlank()) return
        EaselStudioFlags.stopped.value = false
        persist()
        io.github.xororz.localdream.data.EaselPromptHistory.add(context, prompt, negative, modelId)
        running = true
        error = null
        note = null
        scope.launch {
            withTimeoutOrNull(180_000L) {
                BackendService.backendState.first { it is BackendService.BackendState.Running }
            }
            for (i in 0 until count) {
                batchLeft = count - i
                if (EaselStudioFlags.stopped.value || !runOne()) break
                if (count > 1 && seedText.isNotBlank()) seedText = ((seedText.toLongOrNull() ?: 0L) + 1).toString()
            }
            batchLeft = 0
            running = false
            preview = null
            progress = 0f
        }
    }

    // ---- Auto: plan the model, LoRAs and settings from the prompt, show the plan, then paint
    fun paintAuto(count: Int) {
        if (running || prompt.isBlank()) return
        if (!auto || mode != EaselMode.CREATE || uiPiece != null) { generate(count); return }
        // 1.109: a style with saved settings (model, steps…) is used exactly as saved: Auto does not change it
        if (EaselStyles.active(context)?.let { EaselStyles.get(context, it) }?.has("steps") == true) { generate(count); return }
        val models = repo.models.filter { it.isDownloaded && it.runOnCpu && !EaselModels.isInpaint(context, it.id) && it.id !in EaselModels.hidden(context) }
            .map { it.id to it.name }
        // 2.3: LoRAs you ticked yourself stay in the plan (Auto's own earlier picks do not carry over to a new prompt)
        val ticked = if (homePrefs.getBoolean("loras_by_user", false)) LoraLibrary.selection(context) else emptyMap()
        val plan = io.github.xororz.localdream.data.EaselCards.plan(context, prompt, models, modelId, LoraLibrary.names(context), steps, cfg, scheduler, ticked)
        if (plan == null) { generate(count); return }
        autoPlan = plan to count
    }
    fun applyPlan(plan: io.github.xororz.localdream.data.EaselCards.Plan, count: Int) {
        LoraLibrary.saveSelection(context, plan.loras.toMap())
        homePrefs.edit().putBoolean("loras_by_user", false).apply()
        loraCount = plan.loras.size
        if (plan.modelId == modelId) {
            steps = plan.steps; cfg = plan.cfg; scheduler = plan.scheduler; faceFix = plan.faceFix
            if (plan.tall && sizeIdx == 0) sizeIdx = 1
            prefs.edit().putBoolean("face_fix", faceFix).apply(); persist()
            generate(count)
        } else {
            if (plan.tall && sizeIdx == 0) sizeIdx = 1
            persist()
            context.getSharedPreferences("easel_studio_${plan.modelId}", android.content.Context.MODE_PRIVATE).edit()
                .putString("prompt", prompt).putString("negative", negative).putInt("steps", plan.steps).putFloat("cfg", plan.cfg)
                .putString("scheduler", plan.scheduler).putBoolean("face_fix", plan.faceFix).putInt("size", sizeIdx).apply()
            homePrefs.edit().putInt("handoff_count", count).apply()
            EaselHandoff.set(plan.modelId, prompt)
            EaselCurrent.set(context, plan.modelId)
        }
    }

    // ---- Fix a spot: repaint the marked area at full resolution and blend it back.
    // Runs on the repair model (an inpainting model when one is installed). [protect]: white areas
    // (faces) are put back exactly afterwards. [done]: message when finished.
    /** 2.20: Stop for every edit: the paint step, the finding before it, and the steps after it. */
    fun stopEdits() {
        EaselStudioFlags.stop(context)
        editJobs.toList().forEach { it.cancel() }
        running = false; wordsBusy = false; preview = null; progress = 0f; wordPlan = null
        note = "Stopped. The picture is as it was before this step."
    }
    fun curSize() = sizeAt(sizeIdx)
    suspend fun ensureSize(idx: Int) {
        if (sizeIdx == idx) return
        sizeIdx = idx; persist()
        kotlinx.coroutines.delay(1200)
        withTimeoutOrNull(180_000L) { BackendService.backendState.first { it is BackendService.BackendState.Running } }
    }
    fun doFix(base0: Bitmap, mask: Bitmap, text: String, str: Float, protect: Bitmap? = null, tight: Boolean = false, done: String? = null,
              poseFor: ((android.graphics.Rect, Int, Int) -> Bitmap?)? = null,
              person: Bitmap? = null, after: (suspend (Bitmap) -> Unit)? = null) {
        if (running) return
        val T = io.github.xororz.localdream.service.EaselTools
        // a color change starts from the area tinted to the new color, or the old color survives the repaint
        val base = io.github.xororz.localdream.service.EaselEdit.prepColor(base0, mask, text)
        running = true; error = null; fixMsg = null; progress = 0f; preview = null
        note = "Painting \"${text.ifBlank { "the area" }.take(60)}\"…"
        editLaunch launch@{
            // 2.34: marked, but no words: the home server says what is there, so the same thing is painted again, better. Before, only filler
            // words went to the painter, and it painted anything.
            var seenWords = ""
            if (text.isBlank() && io.github.xororz.localdream.data.EaselHome.enabled(context)) {
                note = "No words given. The home server is looking at the marked area…"
                seenWords = withContext(Dispatchers.IO) { runCatching {
                    val mb = T.maskBounds(mask) ?: return@runCatching ""
                    val m1 = if (mask.width == base0.width) mb else android.graphics.Rect(mb.left * base0.width / mask.width, mb.top * base0.height / mask.height, mb.right * base0.width / mask.width, mb.bottom * base0.height / mask.height)
                    val r0 = T.fixRegion(base0.width, base0.height, m1, 1f)
                    io.github.xororz.localdream.data.EaselHome.describeArea(context, Bitmap.createBitmap(base0, r0.left, r0.top, r0.width(), r0.height())).orEmpty()
                }.getOrDefault("") }
                io.github.xororz.localdream.service.EaselTools.EditLog.add("marked area without words: " + seenWords.ifBlank { "home server gave none (${io.github.xororz.localdream.data.EaselHome.lastVision})" })
            }
            val said = text.ifBlank { seenWords }
            chooseForEdit(base0, said)
            val pickWhy = editPick?.why
            prepareEngine(repair = true)
            withTimeoutOrNull(180_000L) { BackendService.backendState.first { it is BackendService.BackendState.Running } }
            val inpaint = isInpaintModel
            val strength = if (inpaint) maxOf(str, 0.9f).coerceAtMost(1f) else str
            // 2.10: a skin repaint on a body needs the skeleton, and the skeleton needs the square size
            val skinFix = text.contains("natural skin")
            if ((skinFix || poseFor != null) && isXl && poseInstalled && !inpaint && sizeIdx != 0) { note = "Switching to the square size for pose control…"; ensureSize(0) }
            val size = sizeAt(sizeIdx)     // fresh: the size may have just changed
            // the person's skeleton from the WHOLE picture (a close crop of one arm shows no person to the pose finder)
            val bodyKp: Array<FloatArray>? = if ((skinFix || (poseFor == null && poseOn)) && isXl && poseInstalled && !inpaint) {
                note = "Finding the pose…"
                withContext(Dispatchers.IO) {
                    val mb0 = T.maskBounds(mask)
                    runCatching { io.github.xororz.localdream.data.EaselPose.find(context, "http://" + BackgroundGenerationService.LOCAL_BACKEND_HOST, base0) }.getOrNull()
                        ?.filter { mb0 == null || (it.box[0] < mb0.right && it.box[2] > mb0.left && it.box[1] < mb0.bottom && it.box[3] > mb0.top) }
                        ?.maxByOrNull { (it.box[2] - it.box[0]) * (it.box[3] - it.box[1]) }?.kp
                }
            } else null
            // the body part by name, so the model paints a forearm and not a lump of skin
            val part = if (skinFix && bodyKp != null) T.maskBounds(mask)?.let { io.github.xororz.localdream.data.EaselPose.limbAt(bodyKp, it.exactCenterX(), it.exactCenterY()) }.orEmpty() else ""
            @Suppress("NAME_SHADOWING") val text = if (part.isNotEmpty() && !said.contains(part.substringBefore(" "))) "bare $part, slim natural human $part, realistic anatomy, $said, photo" else said
            val job = withContext(Dispatchers.Default) {
                val b0 = T.maskBounds(mask) ?: return@withContext null
                // skin on a limb: a wider view (the joints at both ends), so the model sees what the limb joins
                val b = if (skinFix) android.graphics.Rect(b0).apply { val g = maxOf(width(), height()) / 2; inset(-g, -g); intersect(0, 0, base.width, base.height) } else b0
                val rect = T.fixRegion(base.width, base.height, b, size.w / size.h.toFloat())
                val markCrop = Bitmap.createBitmap(mask, rect.left, rect.top, rect.width(), rect.height())
                // normal models: soft edge, repainted gently (soft inpaint); inpainting models: tight edge
                var soft = T.featherMask(markCrop, maxOf(2, rect.width() / (if (inpaint) 48 else if (tight) 32 else 20)))
                // 2.11: outside the person (the bark, the sky) the blend edge stays narrow: no blurred halo
                if (person != null) {
                    val pc = Bitmap.createBitmap(if (person.width == base.width) person else Bitmap.createScaledBitmap(person, base.width, base.height, true), rect.left, rect.top, rect.width(), rect.height())
                    val n = rect.width() * rect.height()
                    val pp = IntArray(n); pc.getPixels(pp, 0, rect.width(), 0, 0, rect.width(), rect.height())
                    val sp = IntArray(n); soft.getPixels(sp, 0, rect.width(), 0, 0, rect.width(), rect.height())
                    val small = T.featherMask(markCrop, 2); val sm = IntArray(n); small.getPixels(sm, 0, rect.width(), 0, 0, rect.width(), rect.height())
                    val capped = io.github.xororz.localdream.data.EaselMaskOps.capOutside(sp, sm, BooleanArray(n) { (pp[it] shr 16 and 255) > 127 })
                    soft = Bitmap.createBitmap(capped, rect.width(), rect.height(), Bitmap.Config.ARGB_8888)
                }
                val crop = Bitmap.createScaledBitmap(Bitmap.createBitmap(base, rect.left, rect.top, rect.width(), rect.height()), size.w, size.h, true)
                val engineMask = if (inpaint) T.hardMask(Bitmap.createScaledBitmap(soft, size.w, size.h, true))
                    else Bitmap.createScaledBitmap(soft, size.w, size.h, true)
                Triple(rect, soft, crop to engineMask)
            }
            if (job == null) { fixMsg = "Nothing marked. Rub over the spot first."; note = fixMsg; running = false; return@launch }
            val (rect, soft, pair) = job
            val trig = editPick?.triggers.orEmpty().joinToString(", ")
            // pose control: hold the skeleton of the person in the area that is repainted
            var poseWhy: String? = null
            if (poseFor != null && isXl && poseInstalled && !inpaint) {
                // 2.9: the caller gives the skeleton (a new pose), in the repaint's own coordinates
                posePass = poseFor(rect, size.w, size.h)?.let { io.github.xororz.localdream.data.EaselPose.Control(it, io.github.xororz.localdream.data.EaselPose.dir(context).absolutePath, io.github.xororz.localdream.data.EaselPose.scale(context)) }
                poseWhy = if (posePass != null) "new pose skeleton sent" else "new pose skeleton could not be drawn"
            } else if (isXl && poseInstalled && (poseOn || skinFix) && !inpaint) {
                val P = io.github.xororz.localdream.data.EaselPose
                if (bodyKp != null && size.w == 1024 && size.h == 1024) {
                    val mk = Array(17) { k -> val q = bodyKp[k]; floatArrayOf((q[0] - rect.left) * size.w / rect.width(), (q[1] - rect.top) * size.h / rect.height(), q[2]) }
                    posePass = P.draw(listOf(io.github.xororz.localdream.data.EaselPose.Person(floatArrayOf(0f, 0f, size.w.toFloat(), size.h.toFloat()), 1f, mk)), size.w, size.h, 0.3f)?.let { io.github.xororz.localdream.data.EaselPose.Control(it, P.dir(context).absolutePath, P.scale(context)) }
                    poseWhy = if (posePass != null) "skeleton from the whole picture sent" else "no clear skeleton"
                }
                if (posePass == null) {
                    posePass = withContext(Dispatchers.IO) { P.control(context, "http://" + BackgroundGenerationService.LOCAL_BACKEND_HOST, repairModelId(), pair.first) }
                    poseWhy = P.why
                }
            }
            note = "Painting \"${text.take(60)}\"…"
            // 2.6: bare skin where a cast was: say what must not come back
            val skinNeg = if (text.contains("natural skin")) listOf(negative.trim().trimEnd(','), "cast, bandage, wrap, brace, sleeve, glove, cloth, fabric, black fabric, armor, gauntlet").filter { it.isNotBlank() }.joinToString(", ") else null
            val words = text.ifBlank { EDIT_FILL } + (if (trig.isNotBlank()) ", $trig" else "")
            var checkNote: String? = null
            val r = try {
                var got = runPass(pair.first, pair.second, strength, words, seed = null, soft = !inpaint, neg = skinNeg, repair = true)
                // 2.33: look at the result. Almost no change: once more, stronger. A body that broke: once more, softer. The better one is kept.
                if (got != null && io.github.xororz.localdream.data.EaselFlags.checkEdits && !EaselStudioFlags.stopped.value) {
                    val url = "http://" + BackgroundGenerationService.LOCAL_BACKEND_HOST
                    val first = got!!
                    val plain = withContext(Dispatchers.Default) { Bitmap.createScaledBitmap(Bitmap.createBitmap(base0, rect.left, rect.top, rect.width(), rect.height()), size.w, size.h, true) }
                    val moved = withContext(Dispatchers.Default) { T.changeIn(plain, first.first, pair.second) }
                    suspend fun bodyIn(b: Bitmap) = withContext(Dispatchers.IO) { runCatching { io.github.xororz.localdream.data.EaselPose.find(context, url, b).maxByOrNull { (it.box[2] - it.box[0]) * (it.box[3] - it.box[1]) }?.kp }.getOrNull() }
                    val body0 = if (poseFor == null && isXl) bodyIn(plain) else null
                    val drift0 = body0?.let { T.bodyDrift(it, bodyIn(first.first)) } ?: 0f
                    val again = when { moved < 6.0 -> (strength + 0.2f).coerceAtMost(1f); drift0 > 0.34f -> (strength - 0.2f).coerceAtLeast(0.35f); else -> null }
                    if (again != null) {
                        note = if (moved < 6.0) "Almost nothing changed. Trying once more, stronger…" else "The body changed. Trying once more, softer…"; fixMsg = note
                        val two = runPass(pair.first, pair.second, again, words, seed = kotlin.random.Random.nextLong(1, Int.MAX_VALUE.toLong()), soft = !inpaint, neg = skinNeg, repair = true)
                        if (two != null) {
                            val drift1 = body0?.let { T.bodyDrift(it, bodyIn(two.first)) } ?: 0f
                            if (moved < 6.0 && drift1 <= maxOf(drift0, 0.34f) || moved >= 6.0 && drift1 < drift0) { got = two; checkNote = "The second try is shown" } else checkNote = "The first try was better, so it is shown"
                        } else if (!EaselStudioFlags.stopped.value) error = null
                    }
                }
                got
            }
                finally { io.github.xororz.localdream.service.EaselEdit.loraOverride = null; posePass = null }   // Create keeps the user's own LoRA picks
            if (r != null) {
                val out = withContext(Dispatchers.Default) {
                    var o = T.pasteClean(base, r.first, rect, soft)
                    protect?.let { pm -> o = T.pasteMasked(o, base, android.graphics.Rect(0, 0, base.width, base.height), pm) }
                    o
                }
                lastFix = Triple(base, mask, text to str)
                record(out, r.second, img2img = true)
                fixMsg = (done ?: "Fixed. Mark another spot, try again for a different version, or close.") + (pickWhy?.let { "\n$it." } ?: "") + (poseWhy?.let { "\nPose: $it." } ?: "") + (checkNote?.let { "\n$it." } ?: "")
                note = (done ?: "Fixed. Tap Undo if you don't like it.") + (pickWhy?.let { " $it." } ?: "") + (poseWhy?.let { " Pose: $it." } ?: "")
                if (after != null) { running = false; preview = null; progress = 0f; after(out); return@launch }
            } else { fixMsg = "Repaint failed: ${error ?: "stopped"}"; note = fixMsg }
            running = false; preview = null; progress = 0f
        }
    }

    // ---- Remove: LaMa fills the area, then a light SD pass adds texture back
    fun doErase(base: Bitmap, mask0: Bitmap, under: String? = null, plainErase: Boolean = false, withShadow: Boolean = true) {
        var mask = mask0
        if (running) return
        val T = io.github.xororz.localdream.service.EaselTools
        running = true; error = null; fixMsg = "Removing…"; progress = 0f; preview = null
        editLaunch launch@{
            prepareEngine(repair = true)
            withTimeoutOrNull(180_000L) { BackendService.backendState.first { it is BackendService.BackendState.Running } }
            // 2.7: a thing on a person (cast, watch, glasses, a logo on a shirt) is not erased to the background: what is
            // under it is painted (skin or the clothing around it). Things that stand on their own are erased as before.
            if (!plainErase && removeUnder) {
                note = "Checking what is under it…"; fixMsg = note
                val fill = withContext(Dispatchers.IO) { runCatching { io.github.xororz.localdream.service.EaselEdit.underFill(context, "http://" + BackgroundGenerationService.LOCAL_BACKEND_HOST, base, mask, under) }.getOrNull() }
                if (fill != null) {
                    val onFace = T.findFaces(base).any { f ->
                        val mb = T.maskBounds(if (mask.width == base.width) mask else Bitmap.createScaledBitmap(mask, base.width, base.height, true))
                        mb != null && f.cx + f.eyes * 1.8f > mb.left && f.cx - f.eyes * 1.8f < mb.right && f.cy + f.eyes * 2.3f > mb.top && f.cy - f.eyes * 1.9f < mb.bottom
                    }
                    val doneMsg = "Done: painted what was under it (\"$fill\"). Tap Undo if you don't like it. To erase to the background instead, turn on Advanced › Remove: always erase."
                    val str = if (editStrength > 0f) editStrength else 0.92f
                    val face = if (onFace) null else T.faceLock(base)
                    val person = io.github.xororz.localdream.service.EaselEdit.lastPerson
                    // 2.11: grow over the thing's thin ends, keep the skin around it exactly, check for leftovers after
                    val prep = if (person == null) null else withContext(Dispatchers.Default) { runCatching {
                        val M = io.github.xororz.localdream.data.EaselMaskOps
                        val w = base.width; val h = base.height
                        fun bools(b: Bitmap): BooleanArray { val bb = if (b.width == w && b.height == h) b else Bitmap.createScaledBitmap(b, w, h, true); val a = IntArray(w * h); bb.getPixels(a, 0, w, 0, 0, w, h); return BooleanArray(w * h) { (a[it] shr 16 and 255) > 127 } }
                        fun bmp(m: BooleanArray) = Bitmap.createBitmap(IntArray(w * h) { if (m[it]) android.graphics.Color.WHITE else android.graphics.Color.BLACK }, w, h, Bitmap.Config.ARGB_8888)
                        val px = IntArray(w * h); base.getPixels(px, 0, w, 0, 0, w, h)
                        val mk = bools(mask); val pm = bools(person)
                        val t = M.thingColor(px, mk) ?: return@runCatching null
                        val grown = M.growLike(px, w, h, mk, pm, t)
                        val keep = M.keepSkin(px, w, h, grown, pm)
                        val fl = face?.let { bools(it) }
                        val protect = bmp(BooleanArray(w * h) { keep[it] || (fl?.get(it) == true) })
                        Triple(bmp(grown), protect, { out: Bitmap -> val o = IntArray(w * h); out.getPixels(o, 0, w, 0, 0, w, h); M.leftover(px, o, w, h, grown, pm, t)?.let { bmp(it) } })
                    }.getOrNull() }
                    running = false
                    if (prep == null) {
                        doFix(base, mask, fill, str, protect = face, tight = true, done = doneMsg)
                    } else {
                        val (grownBmp, protect, check) = prep
                        doFix(base, grownBmp, fill, str, protect = protect, tight = true, done = doneMsg, person = person, after = { out ->
                            val left = withContext(Dispatchers.Default) { runCatching { check(out) }.getOrNull() }
                            if (left != null) {
                                note = "A piece of it is still there. Painting that piece once more…"
                                doFix(out, left, fill, str, protect = protect, tight = true, person = person,
                                    done = "Done: painted what was under it, and cleaned a leftover piece. Tap Undo if you don't like it.")
                            }
                        })
                    }
                    return@launch
                }
            }
            // 2.14: the thing's shadow on the ground goes with it
            if (withShadow) withContext(Dispatchers.Default) { runCatching {
                val w = base.width; val h = base.height
                val mm = if (mask.width == w && mask.height == h) mask else Bitmap.createScaledBitmap(mask, w, h, true)
                val px = IntArray(w * h); base.getPixels(px, 0, w, 0, 0, w, h)
                val ma = IntArray(w * h); mm.getPixels(ma, 0, w, 0, 0, w, h)
                val mb = BooleanArray(w * h) { (ma[it] shr 16 and 255) > 127 }
                val sh = io.github.xororz.localdream.data.EaselMaskOps.shadow(px, w, h, mb)
                if (sh.any { it }) {
                    mask = Bitmap.createBitmap(IntArray(w * h) { if (mb[it] || sh[it]) android.graphics.Color.WHITE else android.graphics.Color.BLACK }, w, h, Bitmap.Config.ARGB_8888)
                    fixMsg = "Removing it and its shadow…"
                }
            } }
            val prep = withContext(Dispatchers.Default) {
                val b = T.maskBounds(mask) ?: return@withContext null
                val rect = T.fixRegion(base.width, base.height, b, size.w / size.h.toFloat())
                val markCrop = Bitmap.createBitmap(mask, rect.left, rect.top, rect.width(), rect.height())
                val grown = T.hardMask(T.featherMask(markCrop, maxOf(2, rect.width() / 64)))
                val soft = T.featherMask(grown, maxOf(2, rect.width() / 80))
                Triple(rect, grown, soft)
            }
            if (prep == null) { fixMsg = "Nothing marked."; running = false; return@launch }
            val (rect, grown, soft) = prep
            val crop = Bitmap.createBitmap(base, rect.left, rect.top, rect.width(), rect.height())
            val filled = withContext(Dispatchers.IO) {
                runCatching { T.erase(context, "http://" + BackgroundGenerationService.LOCAL_BACKEND_HOST, crop, grown) }
                    .onFailure { error = "Remove: ${it.message}" }.getOrNull()
            }
            if (filled == null) { fixMsg = "Remove failed: ${error ?: ""}"; running = false; return@launch }
            // polish: a gentle SD pass over the filled area so it isn't smeared
            fixMsg = "Polishing…"
            val polished = runPass(
                Bitmap.createScaledBitmap(filled, size.w, size.h, true),
                Bitmap.createScaledBitmap(soft, size.w, size.h, true),
                if (isInpaintModel) 0.5f else 0.35f,
                "clean natural background, seamless texture, consistent lighting",
                seed = null, soft = !isInpaintModel, repair = true,
            )?.first ?: filled
            val out = withContext(Dispatchers.Default) { T.pasteClean(base, polished, rect, soft) }
            lastFix = null
            record(out, null, img2img = true)
            fixMsg = "Removed. Tap Undo if you don't like it, or mark more."
            note = fixMsg
            running = false; preview = null; progress = 0f
        }
    }

    // ---- helpers for multi-pass tools
    fun scaledTo(b: Bitmap, w: Int, h: Int) = if (b.width == w && b.height == h) b else Bitmap.createScaledBitmap(b, w, h, true)
    val backendUrl = "http://" + BackgroundGenerationService.LOCAL_BACKEND_HOST

    // ======== 2.9: more edits — pose, move, sky, light, background people, expression, straighten ========
    suspend fun waitIdle() {
        kotlinx.coroutines.delay(400)
        androidx.compose.runtime.snapshotFlow { running || wordsBusy }.first { !it }
        kotlinx.coroutines.delay(200)
        androidx.compose.runtime.snapshotFlow { running || wordsBusy }.first { !it }
    }
    suspend fun engineReady() {
        prepareEngine(repair = true)
        withTimeoutOrNull(180_000L) { BackendService.backendState.first { it is BackendService.BackendState.Running } }
    }
    fun blankMask(w: Int, h: Int) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.BLACK) }

    /** Change the pose of the main person: limbs in [group] take the ready pose [presetId]; face and torso stay. */
    fun reposeTool(img: Bitmap, presetId: String, group: String) {
        if (running || wordsBusy) return
        val P = io.github.xororz.localdream.data.EaselPose
        if (!poseInstalled) { note = "Changing a pose needs Keep pose (316 MB). Get it in Edit › Keep pose first."; return }
        wordsBusy = true; error = null
        editLaunch launch@{
            try {
                note = "Getting ready…"; engineReady()
                if (sizeIdx != 0) { note = "Switching to the square size (the pose guide needs 1024×1024)…"; ensureSize(0) }
                note = "Finding the person and the pose…"
                val people = withContext(Dispatchers.IO) { runCatching { P.find(context, backendUrl, img) }.getOrElse { error = "Pose finder: ${it.message}"; emptyList() } }
                val p = people.maxByOrNull { (it.box[2] - it.box[0]) * (it.box[3] - it.box[1]) }
                if (p == null) { note = "I couldn't find a person clearly enough to change the pose."; return@launch }
                val nk = P.retarget(p.kp, presetId, group)
                if (nk == null) { note = "Her shoulders (or hips) aren't clear enough in this photo to move the limbs."; return@launch }
                // the area: old and new limbs, thick, with the hand or foot
                val w = img.width; val h = img.height
                fun limbMask(kp: Array<FloatArray>, into: Bitmap) {
                    val cv = android.graphics.Canvas(into)
                    val pt = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; strokeCap = android.graphics.Paint.Cap.ROUND; style = android.graphics.Paint.Style.STROKE }
                    val fill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }
                    for (name in P.chainsOf(group)) {
                        val ch = P.CHAINS[name] ?: continue
                        var last = 0f
                        for (k in 1..2) {
                            val a = kp[ch[k - 1]]; val b = kp[ch[k]]
                            if (a[2] < 0.3f || b[2] < 0.3f) continue
                            val len = Math.hypot((a[0] - b[0]).toDouble(), (a[1] - b[1]).toDouble()).toFloat(); last = len
                            pt.strokeWidth = maxOf(14f, len * 0.5f)
                            cv.drawLine(a[0], a[1], b[0], b[1], pt)
                        }
                        val end = kp[ch[2]]
                        if (end[2] >= 0.3f && last > 0f) cv.drawCircle(end[0], end[1], last * 0.45f, fill)
                    }
                }
                val oldM = blankMask(w, h).also { limbMask(p.kp, it) }
                val newM = blankMask(w, h).also { limbMask(nk, it) }
                val union = blankMask(w, h).also { u -> android.graphics.Canvas(u).apply { drawBitmap(oldM, 0f, 0f, null); drawBitmap(newM, 0f, 0f, android.graphics.Paint().apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.LIGHTEN) }) } }
                val oldOnly = withContext(Dispatchers.Default) {
                    val o = IntArray(w * h); val n = IntArray(w * h); oldM.getPixels(o, 0, w, 0, 0, w, h); newM.getPixels(n, 0, w, 0, 0, w, h)
                    for (i in o.indices) if ((n[i] shr 16 and 255) > 60) o[i] = android.graphics.Color.BLACK
                    Bitmap.createBitmap(o, w, h, Bitmap.Config.ARGB_8888)
                }
                wordsBusy = false
                // 1) take the old limbs out where the new ones will not be (no ghost arm)
                if (io.github.xororz.localdream.service.EaselTools.maskBounds(oldOnly) != null) { doErase(img, oldOnly, plainErase = true, withShadow = false); waitIdle() }
                val base = result ?: img
                // 2) paint the new limbs with the new skeleton; the face stays as it was
                val label = P.presets.firstOrNull { it.id == presetId }?.label ?: presetId
                doFix(base, union, "same person, same clothes, natural arms and hands, detailed hands, five fingers, same lighting", if (editStrength > 0f) editStrength else 0.95f,
                    protect = io.github.xororz.localdream.service.EaselTools.faceLock(base), tight = true,
                    done = "New pose: $label. Tap Undo if you don't like it, or Try again for another version.",
                    poseFor = { rect, sw, sh ->
                        val mk = Array(17) { k -> val q = nk[k]; floatArrayOf((q[0] - rect.left) * sw / rect.width(), (q[1] - rect.top) * sh / rect.height(), q[2]) }
                        P.draw(listOf(io.github.xororz.localdream.data.EaselPose.Person(floatArrayOf(0f, 0f, sw.toFloat(), sh.toFloat()), 1f, mk)), sw, sh, 0.3f)
                    })
            } finally { wordsBusy = false }
        }
    }

    /** Move and resize a selected thing: erase it where it was, paste it at the new place, blend the edge. [dx], [dy] in picture pixels. */
    fun moveTool(img: Bitmap, mask: Bitmap, dx: Float, dy: Float, scale: Float) {
        if (running || wordsBusy) return
        val T = io.github.xororz.localdream.service.EaselTools
        val mb = T.maskBounds(mask) ?: run { note = "Nothing selected."; return }
        editLaunch launch@{
            // 1) the hole where it was
            doErase(img, mask, plainErase = true); waitIdle()
            val erased = result ?: return@launch
            note = "Placing it…"
            val w = img.width; val h = img.height
            val (placed, newMask) = withContext(Dispatchers.Default) {
                // the cut-out with a soft edge
                val soft = T.featherMask(mask, maxOf(2, maxOf(mb.width(), mb.height()) / 120))
                val cut = Bitmap.createBitmap(mb.width(), mb.height(), Bitmap.Config.ARGB_8888)
                val ip = IntArray(mb.width() * mb.height()); img.getPixels(ip, 0, mb.width(), mb.left, mb.top, mb.width(), mb.height())
                val mp = IntArray(mb.width() * mb.height()); mask.getPixels(mp, 0, mb.width(), mb.left, mb.top, mb.width(), mb.height())
                for (i in ip.indices) ip[i] = ((mp[i] shr 16 and 255) shl 24) or (ip[i] and 0x00FFFFFF)
                cut.setPixels(ip, 0, mb.width(), 0, 0, mb.width(), mb.height())
                val cx = mb.exactCenterX() + dx; val cy = mb.exactCenterY() + dy
                val nw = mb.width() * scale; val nh = mb.height() * scale
                val dst = android.graphics.RectF(cx - nw / 2, cy - nh / 2, cx + nw / 2, cy + nh / 2)
                val out = erased.copy(Bitmap.Config.ARGB_8888, true)
                android.graphics.Canvas(out).drawBitmap(cut, null, dst, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG or android.graphics.Paint.ANTI_ALIAS_FLAG))
                val nm = blankMask(w, h)
                val mcut = Bitmap.createBitmap(soft, mb.left, mb.top, mb.width(), mb.height())
                android.graphics.Canvas(nm).drawBitmap(mcut, null, dst, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
                out to nm
            }
            // 2) a soft ring along the new edge, repainted lightly so it sits in the scene (edge, shadow, light)
            val ring = withContext(Dispatchers.Default) {
                val r = maxOf(4, (minOf(w, h) * 0.012f).toInt())
                val grown = T.featherMask(newMask, r * 2); val px = IntArray(w * h); grown.getPixels(px, 0, w, 0, 0, w, h)
                val inner = IntArray(w * h); newMask.getPixels(inner, 0, w, 0, 0, w, h)
                for (i in px.indices) { val g = px[i] shr 16 and 255; val n = inner[i] shr 16 and 255; px[i] = if (g > 40 && n < 230) android.graphics.Color.WHITE else android.graphics.Color.BLACK }
                Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
            }
            record(placed, null, img2img = true)
            if (T.maskBounds(ring) != null) doFix(placed, ring, "seamless, natural edge, natural shadow on the ground, same lighting", 0.45f, protect = T.faceLock(placed),
                done = "Moved. Tap Undo if you don't like it.")
            else note = "Moved."
        }
    }

    /** Repaint the sky only. */
    fun skyTool(img: Bitmap, words: String) {
        if (running || wordsBusy) return
        editLaunch launch@{
            val m = withContext(Dispatchers.Default) { io.github.xororz.localdream.service.EaselEdit.skyMask(img) }
            if (m == null) { note = "I couldn't find a clear sky in this picture. Use Fix or remove and brush the sky, then Repaint."; fixPrefill = words; fixing = true; return@launch }
            doFix(img, m, "$words, same scene, same horizon", if (editStrength > 0f) editStrength else 0.9f, protect = io.github.xororz.localdream.service.EaselTools.faceLock(img),
                done = "New sky: \"$words\". Tap Undo if you don't like it.")
        }
    }

    /** New light for the whole picture, light touch so people and layout stay. */
    fun relightTool(img: Bitmap, words: String) {
        if (running || wordsBusy) return
        running = true; error = null; note = "Relighting: $words…"
        editLaunch launch@{
            val T = io.github.xororz.localdream.service.EaselTools
            engineReady()
            val cs = curSize()
            val crop = T.cropRectToAspect(img.width, img.height, cs.w / cs.h.toFloat())
            val src = Bitmap.createScaledBitmap(T.crop(img, crop), cs.w, cs.h, true)
            val r = runPass(src, null, if (editStrength > 0f) editStrength else 0.42f, "$words, same scene, same people, same composition", seed = null, repair = true)
            if (r != null) { record(r.first, r.second, true); note = "Relit: \"$words\". Tap Undo if you don't like it." } else note = "Relight failed: ${error ?: "stopped"}"
            running = false; preview = null; progress = 0f
        }
    }

    /** Remove every person except the main one (the biggest). */
    fun crowdTool(img: Bitmap) {
        if (running || wordsBusy) return
        val T = io.github.xororz.localdream.service.EaselTools
        wordsBusy = true; error = null; note = "Finding the people…"
        editLaunch launch@{
            try {
                engineReady()
                val people = withContext(Dispatchers.IO) { runCatching { T.detect(context, backendUrl, img).filter { it.cls == 0 } }.getOrElse { emptyList() } }
                val main = people.maxByOrNull { it.area }
                val others = people.filter { it !== main && it.area < (main?.area ?: 0f) * 0.7f }
                if (main == null || others.isEmpty()) { note = "I found no other people to remove."; return@launch }
                note = "Selecting ${others.size} ${if (others.size == 1) "person" else "people"}…"
                val w = img.width; val h = img.height
                val union = withContext(Dispatchers.IO) {
                    val acc = IntArray(w * h)
                    for (o in others) runCatching {
                        val m = T.segmentPerson(context, backendUrl, img, o); val px = IntArray(w * h); m.getPixels(px, 0, w, 0, 0, w, h)
                        for (i in px.indices) if ((px[i] shr 16 and 255) > 127) acc[i] = 1
                    }
                    // never touch the main person
                    runCatching { val m = T.segmentPerson(context, backendUrl, img, main); val px = IntArray(w * h); m.getPixels(px, 0, w, 0, 0, w, h); for (i in px.indices) if ((px[i] shr 16 and 255) > 127) acc[i] = 0 }
                    Bitmap.createBitmap(IntArray(w * h) { if (acc[it] == 1) android.graphics.Color.WHITE else android.graphics.Color.BLACK }, w, h, Bitmap.Config.ARGB_8888)
                }
                if (T.maskBounds(union) == null) { note = "I couldn't outline the other people."; return@launch }
                wordsBusy = false
                doErase(img, union, plainErase = true)
            } finally { wordsBusy = false }
        }
    }

    /** A new facial expression: the face only, light touch so it stays the same person. */
    fun expressionTool(img: Bitmap, words: String) {
        if (running || wordsBusy) return
        val T = io.github.xororz.localdream.service.EaselTools
        val faces = T.findFaces(img)
        val f = faces.maxByOrNull { it.eyes } ?: run { note = "I couldn't find a face in this picture."; return }
        val m = blankMask(img.width, img.height)
        android.graphics.Canvas(m).drawOval(android.graphics.RectF(f.cx - f.eyes * 1.6f, f.cy - f.eyes * 1.5f, f.cx + f.eyes * 1.6f, f.cy + f.eyes * 2.3f),
            android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE })
        doFix(img, m, "$words, same person, same face, same hair", if (editStrength > 0f) editStrength else 0.5f, protect = null, tight = true,
            done = "New expression: \"$words\". Tap Undo if you don't like it, or Try again.")
    }

    /** Rotate by [deg] (clockwise) and crop to the biggest straight rectangle of the same shape. */
    fun straightenTool(img: Bitmap, deg: Float) {
        if (kotlin.math.abs(deg) < 0.05f) { note = "Already straight."; return }
        val w = img.width; val h = img.height
        val th = Math.toRadians(kotlin.math.abs(deg).toDouble())
        val c = Math.cos(th); val sn = Math.sin(th)
        val k = minOf(w / (w * c + h * sn), h / (w * sn + h * c)).toFloat()
        val out = Bitmap.createBitmap((w * k).toInt(), (h * k).toInt(), Bitmap.Config.ARGB_8888)
        val cv = android.graphics.Canvas(out)
        cv.translate(out.width / 2f, out.height / 2f); cv.rotate(deg); cv.translate(-w / 2f, -h / 2f)
        cv.drawBitmap(img, 0f, 0f, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG or android.graphics.Paint.ANTI_ALIAS_FLAG))
        record(out, null, img2img = true)
        note = "Straightened by ${"%.1f".format(deg)}°. Tap Undo if you don't like it."
    }
    fun estimateTilt(img: Bitmap): Float? {
        val sc = 512f / maxOf(img.width, img.height)
        val sm = Bitmap.createScaledBitmap(img, maxOf(8, (img.width * sc).toInt()), maxOf(8, (img.height * sc).toInt()), true)
        val px = IntArray(sm.width * sm.height); sm.getPixels(px, 0, sm.width, 0, 0, sm.width, sm.height)
        val g = IntArray(px.size) { val p = px[it]; ((p shr 16 and 255) * 299 + (p shr 8 and 255) * 587 + (p and 255) * 114) / 1000 }
        return io.github.xororz.localdream.data.EaselIntent.tilt(g, sm.width, sm.height)
    }

    /** 2.15: body shape by warping her own pixels below the neck (no repaint: face, clothes and pattern stay hers). */
    fun bodyTool(img: Bitmap, k: Float, raw: String) {
        if (running || wordsBusy) return
        val T = io.github.xororz.localdream.service.EaselTools
        wordsBusy = true; error = null; note = "Finding the person…"
        editLaunch launch@{
            try {
                engineReady()
                val people = withContext(Dispatchers.IO) { runCatching { T.detect(context, backendUrl, img).filter { it.cls == 0 } }.getOrElse { emptyList() } }
                var p = people.maxByOrNull { it.area }
                // with several people, the words pick ("her", "the man on the left"), else ask
                if (people.size > 1) {
                    val e = io.github.xororz.localdream.data.EaselWords.parse(raw)
                    val (b, _) = io.github.xororz.localdream.data.EaselWords.pick(e.copy(classes = setOf(0)), people)
                    val kind = io.github.xororz.localdream.data.EaselWords.personKind(raw)
                    p = b ?: if (kind != null && io.github.xororz.localdream.data.EaselHome.enabled(context)) {
                        withContext(Dispatchers.IO) { io.github.xororz.localdream.data.EaselHome.locate(context, img, raw, "the $kind") }?.let { v ->
                            val vx = (v[0] + v[2]) / 2 * img.width; val vy = (v[1] + v[3]) / 2 * img.height
                            people.minByOrNull { kotlin.math.abs(it.cx - vx) + kotlin.math.abs(it.cy - vy) } }
                    } else null
                    if (p == null) { note = "There are ${people.size} people. Say which one (\"the woman on the left\")."; return@launch }
                }
                if (p == null) { note = "I couldn't find a person."; return@launch }
                note = "Outlining the person…"
                val pm = withContext(Dispatchers.IO) { runCatching { T.segmentPerson(context, backendUrl, img, p) }.getOrNull() }
                if (pm == null) { note = "I couldn't outline the person."; return@launch }
                // start below the chin of the face inside this person
                val face = T.findFaces(img).filter { it.cx in p.x1..p.x2 && it.cy in p.y1..p.y2 }.maxByOrNull { it.eyes }
                val yStart = (face?.let { it.cy + it.eyes * 2.4f } ?: (p.y1 + (p.y2 - p.y1) * 0.18f)).toInt()
                note = "Reshaping…"
                val out = withContext(Dispatchers.Default) {
                    val w = img.width; val h = img.height
                    val px = IntArray(w * h); img.getPixels(px, 0, w, 0, 0, w, h)
                    val pp = IntArray(w * h); (if (pm.width == w) pm else Bitmap.createScaledBitmap(pm, w, h, true)).getPixels(pp, 0, w, 0, 0, w, h)
                    val res = io.github.xororz.localdream.data.EaselMaskOps.liquify(px, w, h, BooleanArray(w * h) { (pp[it] shr 16 and 255) > 127 }, k, yStart)
                    Bitmap.createBitmap(res, w, h, Bitmap.Config.ARGB_8888)
                }
                record(out, null, img2img = true)
                note = (if (k < 1f) "Slimmer" else "Wider") + " by ${kotlin.math.abs(Math.round((k - 1f) * 100))}%. Her own pixels were moved, nothing repainted. Tap Undo, or ask again (\"a bit\", \"much\") to change it more or less."
            } finally { wordsBusy = false }
        }
    }

    /** 2.14: put on a worn thing (glasses, hat, earrings, necklace, beard, watch): the body area is found, not the thing. */
    fun wearTool(img: Bitmap, item: String, area: String) {
        if (running || wordsBusy) return
        val T = io.github.xororz.localdream.service.EaselTools
        val P = io.github.xororz.localdream.data.EaselPose
        wordsBusy = true; error = null; note = "Finding where the $item goes…"
        editLaunch launch@{
            try {
                val w = img.width; val h = img.height
                val m = blankMask(w, h); val cv = android.graphics.Canvas(m)
                val white = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }
                if (area == "wrist" || area == "hands") {
                    engineReady()
                    val pp = withContext(Dispatchers.IO) { runCatching { P.find(context, backendUrl, img) }.getOrNull() }?.maxByOrNull { (it.box[2] - it.box[0]) * (it.box[3] - it.box[1]) }
                    if (pp == null) { note = "I couldn't find the hands. Use Fix: brush the wrist, then Repaint with \"$item\"."; fixPrefill = item; fixing = true; return@launch }
                    var drawn = 0
                    for ((el, wr) in listOf(7 to 9, 8 to 10)) {
                        val a = pp.kp[el]; val b = pp.kp[wr]
                        if (a[2] < 0.3f || b[2] < 0.3f) continue
                        val len = Math.hypot((a[0] - b[0]).toDouble(), (a[1] - b[1]).toDouble()).toFloat()
                        val k = if (area == "hands") 0.45f else 0.05f      // the hand is past the wrist; a watch sits on it
                        cv.drawCircle(b[0] + (b[0] - a[0]) * k, b[1] + (b[1] - a[1]) * k, len * (if (area == "hands") 0.5f else 0.28f), white)
                        drawn++
                        if (area == "wrist") break      // one watch, on the first clear wrist
                    }
                    if (drawn == 0) { note = "The wrists aren't clear. Use Fix: brush where it goes, then Repaint with \"$item\"."; fixPrefill = item; fixing = true; return@launch }
                } else {
                    val f = T.findFaces(img).maxByOrNull { it.eyes }
                    if (f == null) { note = "I couldn't find a face. Use Fix: brush where it goes, then Repaint with \"$item\"."; fixPrefill = item; fixing = true; return@launch }
                    val e = f.eyes; val cx = f.cx; val cy = f.cy
                    when (area) {
                        "eyes" -> cv.drawOval(android.graphics.RectF(cx - e * 1.45f, cy - e * 0.65f, cx + e * 1.45f, cy + e * 0.6f), white)
                        "face" -> cv.drawOval(android.graphics.RectF(cx - e * 1.5f, cy - e * 0.9f, cx + e * 1.5f, cy + e * 2.2f), white)
                        "head" -> cv.drawOval(android.graphics.RectF(cx - e * 2.1f, cy - e * 3.8f, cx + e * 2.1f, cy - e * 0.35f), white)
                        "ears" -> { cv.drawOval(android.graphics.RectF(cx - e * 2.0f, cy + e * 0.1f, cx - e * 1.2f, cy + e * 1.9f), white); cv.drawOval(android.graphics.RectF(cx + e * 1.2f, cy + e * 0.1f, cx + e * 2.0f, cy + e * 1.9f), white) }
                        "neck" -> cv.drawOval(android.graphics.RectF(cx - e * 1.6f, cy + e * 2.0f, cx + e * 1.6f, cy + e * 3.9f), white)
                        "chin" -> cv.drawOval(android.graphics.RectF(cx - e * 1.35f, cy + e * 0.95f, cx + e * 1.35f, cy + e * 2.7f), white)
                    }
                }
                wordsBusy = false
                val onFace = area in setOf("eyes", "face", "chin")
                doFix(img, m, "$item, worn naturally, same person, same face, realistic", if (editStrength > 0f) editStrength else if (onFace) 0.8f else 0.88f,
                    protect = if (onFace) null else T.faceLock(img), tight = true,
                    done = "Put on: \"$item\". Tap Undo if you don't like it, or Try again.")
            } finally { wordsBusy = false }
        }
    }

    /** 2.9: words that are not a one-thing edit (pose, sky, light, background people, expression). True when handled. */
    fun doIntent(img: Bitmap, raw: String): Boolean {
        val i = io.github.xororz.localdream.data.EaselIntent.read(raw) ?: return false
        when (i.kind) {
            io.github.xororz.localdream.data.EaselIntent.Kind.POSE -> reposeTool(img, i.pose, i.group)
            io.github.xororz.localdream.data.EaselIntent.Kind.SKY -> skyTool(img, i.text)
            io.github.xororz.localdream.data.EaselIntent.Kind.RELIGHT -> relightTool(img, i.text)
            io.github.xororz.localdream.data.EaselIntent.Kind.CROWD -> crowdTool(img)
            io.github.xororz.localdream.data.EaselIntent.Kind.EXPRESSION -> expressionTool(img, i.text)
            io.github.xororz.localdream.data.EaselIntent.Kind.WEAR -> wearTool(img, i.text, i.group)
            io.github.xororz.localdream.data.EaselIntent.Kind.BODY -> bodyTool(img, i.text.toFloat(), raw)
        }
        return true
    }

    // ---- More like this: close variations of the current picture
    fun variations(base: Bitmap) {
        if (running) return
        val T = io.github.xororz.localdream.service.EaselTools
        running = true; error = null; note = null
        editLaunch launch@{
            withTimeoutOrNull(180_000L) { BackendService.backendState.first { it is BackendService.BackendState.Running } }
            for (i in 0 until 4) {
                batchLeft = 4 - i
                val cs = curSize()
                val src = scaledTo(base, cs.w, cs.h)
                val r = runPass(src, null, 0.45f, prompt, seed = null) ?: break
                record(withContext(Dispatchers.Default) { T.colorMatch(r.first, src, 0.5f) }, r.second, true)
            }
            batchLeft = 0; running = false; preview = null; progress = 0f
            note = "4 variations in This session"
        }
    }

    // ---- Expand: grow the canvas and fill the new area
    fun expand(base: Bitmap, mode: String) {
        if (running) return
        val T = io.github.xororz.localdream.service.EaselTools
        running = true; error = null; note = "Expanding…"
        editLaunch launch@{
            ensureSize(when (mode) { "wider" -> 2; "taller" -> 1; else -> sizeIdx })
            withTimeoutOrNull(180_000L) { BackendService.backendState.first { it is BackendService.BackendState.Running } }
            val cs = curSize()
            val (dw, dh) = when (mode) {
                "wider" -> (base.width * cs.h / base.height.toFloat()).roundToInt().coerceAtMost(cs.w) to cs.h
                "taller" -> cs.w to (base.height * cs.w / base.width.toFloat()).roundToInt().coerceAtMost(cs.h)
                else -> (cs.w * 0.72f).roundToInt() to (cs.h * 0.72f).roundToInt()
            }
            val (canvas, mask) = withContext(Dispatchers.Default) { T.expandCanvas(base, cs.w, cs.h, (cs.w - dw) / 2, (cs.h - dh) / 2, dw, dh) }
            val soft = withContext(Dispatchers.Default) { T.featherMask(mask, 8) }
            // fill with LaMa first, so SD starts from a believable scene instead of grey
            val pre = withContext(Dispatchers.IO) { runCatching { T.erase(context, backendUrl, canvas, T.hardMask(soft)) }.getOrNull() } ?: canvas
            val prefilled = withContext(Dispatchers.Default) { T.pasteMasked(canvas, pre, android.graphics.Rect(0, 0, cs.w, cs.h), soft) }
            prepareEngine(repair = true)
            val r = runPass(prefilled, if (isInpaintModel) T.hardMask(soft) else soft, if (isInpaintModel) 1f else 0.85f, prompt, seed = null, soft = !isInpaintModel, repair = true)
            if (r != null) {
                val out = withContext(Dispatchers.Default) { T.pasteMasked(prefilled, r.first, android.graphics.Rect(0, 0, cs.w, cs.h), soft) }
                record(out, r.second, true)
                note = "Expanded to ${cs.w}×${cs.h}"
            } else note = "Expand failed: ${error ?: ""}"
            running = false; preview = null; progress = 0f
        }
    }

    // ---- Detail x2: upscale, then repaint in overlapping tiles at low strength
    fun detail2x(base: Bitmap) {
        if (running) return
        val T = io.github.xororz.localdream.service.EaselTools
        running = true; error = null; note = "Detail ×2: upscaling…"
        editLaunch launch@{
            withTimeoutOrNull(180_000L) { BackendService.backendState.first { it is BackendService.BackendState.Running } }
            val cs = curSize()
            var w2 = base.width * 2; var h2 = base.height * 2
            val cap = if (isXl) 1920 else 1536
            if (maxOf(w2, h2) > cap) { val k = cap / maxOf(w2, h2).toFloat(); w2 = (w2 * k).roundToInt(); h2 = (h2 * k).roundToInt() }
            w2 = maxOf(w2, cs.w); h2 = maxOf(h2, cs.h)
            val big = withContext(Dispatchers.IO) {
                runCatching { scaledTo(T.upscale(context, backendUrl, base), w2, h2) }.getOrElse { scaledTo(base, w2, h2) }
            }
            val ov = 128
            val xs = T.tileStarts(w2, cs.w, ov); val ys = T.tileStarts(h2, cs.h, ov)
            val seed = kotlin.random.Random.nextLong(1, Int.MAX_VALUE.toLong())
            val tiles = ArrayList<Triple<Bitmap, Int, Int>>()
            // 2.33: a tile hears how to paint, not what: with the whole prompt each tile tried to paint the whole scene again (small extra people)
            val E = io.github.xororz.localdream.service.EaselStoryEngine
            val tileWords = if (isXl) (E.lookPhrases(if (pictureForeign) "" else prompt) + E.DETAIL_WORDS).joinToString(", ") else prompt
            var n = 0; val total = xs.size * ys.size
            for (y in ys) for (x in xs) {
                n++; note = "Detail ×2: tile $n of $total"
                val tile = Bitmap.createBitmap(big, x, y, cs.w, cs.h)
                val tileCn = !isInpaintModel && io.github.xororz.localdream.data.EaselControl.installed(context, "tile")
                // with the Tile ControlNet the picture holds its shape, so a stronger pass can add real detail
                val r = runPass(tile, null, if (tileCn) 0.5f else io.github.xororz.localdream.data.EaselFlags.detail, tileWords, seed = seed, ctrl = if (tileCn) "tile" to tile else null)
                val done = r?.first?.let { withContext(Dispatchers.Default) { T.colorMatch(it, tile, 0.6f) } } ?: tile
                tiles.add(Triple(done, x, y))
                if (r == null && error != null) break
            }
            val out = withContext(Dispatchers.Default) { T.blendTiles(w2, h2, tiles, ov) }
            record(out, null, true)
            note = "Detail ×2 done: ${w2}×${h2}"
            running = false; preview = null; progress = 0f
        }
    }

    // ---- Edit with words: find the thing, select only the part asked about, show it, then paint
    /** 1.59: ask the home server's vision model where the thing is (null when there is no vision model or no answer). */
    suspend fun visionBox(img: Bitmap, raw: String, target: String = ""): io.github.xororz.localdream.data.EaselWords.Box? = withContext(Dispatchers.IO) {
        io.github.xororz.localdream.data.EaselHome.locate(context, img, raw, target)?.let {
            io.github.xororz.localdream.data.EaselWords.Box(it[0] * img.width, it[1] * img.height, it[2] * img.width, it[3] * img.height, 1f, -1)
        }
    }
    /** 2.35: the found box as a selection. */
    fun boxMask(img: Bitmap, b: io.github.xororz.localdream.data.EaselWords.Box): Bitmap = Bitmap.createBitmap(img.width, img.height, Bitmap.Config.ARGB_8888).also { m ->
        val r = minOf(b.x2 - b.x1, b.y2 - b.y1) * 0.18f
        android.graphics.Canvas(m).apply { drawColor(android.graphics.Color.BLACK)
            drawRoundRect(android.graphics.RectF(b.x1, b.y1, b.x2, b.y2), r, r, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }) }
    }
    suspend fun selectFor(img: Bitmap, e: io.github.xororz.localdream.data.EaselWords.Edit, box: io.github.xororz.localdream.data.EaselWords.Box): Bitmap? {
        val T = io.github.xororz.localdream.service.EaselTools
        return withContext(Dispatchers.IO) {
            runCatching {
                // 2.20: a person is outlined with their skeleton points too (clothes were left out before)
                // 2.23: a body part (elbow, eyelash, belly button) is placed from the skeleton, not from the finder's box
                val bodyWord = e.bodyWord.takeIf { it.isNotEmpty() && io.github.xororz.localdream.data.EaselWords.placeOf(it) != null }
                val isPerson = 0 in e.classes || e.part != io.github.xororz.localdream.data.EaselWords.Part.WHOLE || bodyWord != null
                val whole = if (isPerson) T.segmentPerson(context, backendUrl, img, box) else T.segmentBox(context, backendUrl, img, box)
                if (bodyWord != null) T.bodyPartMask(context, backendUrl, img, whole, box, bodyWord, "${e.bodySide} ${e.targetWord}")?.let { return@runCatching it }
                when (e.part) {
                    io.github.xororz.localdream.data.EaselWords.Part.CLOTHES -> T.garmentMask(context, backendUrl, img, whole, box, e.garment)
                    io.github.xororz.localdream.data.EaselWords.Part.WHOLE -> whole
                    else -> T.partMask(whole, img, box, e.part)
                }
            }.onFailure { error = "Select: ${it.message}" }.getOrNull()
        }?.takeIf { T.maskBounds(it) != null }
    }
    suspend fun applyWordEdit(img: Bitmap, e: io.github.xororz.localdream.data.EaselWords.Edit, box: io.github.xororz.localdream.data.EaselWords.Box, under: String = "") {
        val T = io.github.xororz.localdream.service.EaselTools
        val W = io.github.xororz.localdream.data.EaselWords
        note = "Selecting the ${e.label}…"
        val mask = withContext(Dispatchers.IO) {
            runCatching {
                // 2.20: a person is outlined with their skeleton points too (clothes were left out before)
                // 2.23: a body part (elbow, eyelash, belly button) is placed from the skeleton, not from the finder's box
                val bodyWord = e.bodyWord.takeIf { it.isNotEmpty() && io.github.xororz.localdream.data.EaselWords.placeOf(it) != null }
                val isPerson = 0 in e.classes || e.part != io.github.xororz.localdream.data.EaselWords.Part.WHOLE || bodyWord != null
                val whole = if (isPerson) T.segmentPerson(context, backendUrl, img, box) else T.segmentBox(context, backendUrl, img, box)
                if (bodyWord != null) T.bodyPartMask(context, backendUrl, img, whole, box, bodyWord, "${e.bodySide} ${e.targetWord}")?.let { return@runCatching it }
                when (e.part) {
                    io.github.xororz.localdream.data.EaselWords.Part.CLOTHES -> T.garmentMask(context, backendUrl, img, whole, box, e.garment)
                    io.github.xororz.localdream.data.EaselWords.Part.WHOLE -> whole
                    else -> T.partMask(whole, img, box, e.part)
                }
            }.onFailure { error = "Select: ${it.message}" }.getOrNull()
        }
        wordsBusy = false
        if (mask == null || T.maskBounds(mask) == null) {
            io.github.xororz.localdream.service.EaselTools.EditLog.add("outline of the ${e.label} came out empty: brush screen opened with the found box")
            fixMask = boxMask(img, box); fixPrefill = e.newText
            fixMsg = "I found the ${e.label} but could not outline it well. A box around it is selected (red). Change it if needed, then Repaint or Remove."; note = fixMsg; fixing = true
            return
        }
        val M = io.github.xororz.localdream.data.EaselMaskOps
        val w = img.width; val h = img.height
        fun bools(b: Bitmap): BooleanArray { val bb = if (b.width == w && b.height == h) b else Bitmap.createScaledBitmap(b, w, h, true); val a = IntArray(w * h); bb.getPixels(a, 0, w, 0, 0, w, h); return BooleanArray(w * h) { (a[it] shr 16 and 255) > 127 } }
        fun bmp(m: BooleanArray) = Bitmap.createBitmap(IntArray(w * h) { if (m[it]) android.graphics.Color.WHITE else android.graphics.Color.BLACK }, w, h, Bitmap.Config.ARGB_8888)
        var finalMask: Bitmap = mask
        // 2.14: "longer" / "bigger": the new thing reaches past the old outline, so the area does too
        val words = (e.newText + " " + e.partWord).lowercase()
        val longer = Regex("\\b(longer|long|floor.length|ankle.length|knee.length|flowing|to (her|his|their) (waist|knees|feet))\\b").containsMatchIn(words) && e.action == io.github.xororz.localdream.data.EaselWords.Action.REPAINT
        val bigger = Regex("\\b(bigger|larger|wider|fuller|thicker|huge|giant|taller)\\b").containsMatchIn(words) && e.action == io.github.xororz.localdream.data.EaselWords.Action.REPAINT
        if (longer || bigger) withContext(Dispatchers.Default) {
            val mb = T.maskBounds(mask)!!
            val down = if (longer) (mb.height() * 0.8f).toInt() else 0
            val side = if (bigger) (maxOf(mb.width(), mb.height()) * 0.2f).toInt() else (mb.width() * 0.06f).toInt()
            finalMask = bmp(M.extend(bools(mask), w, h, down, side))
        }
        // 2.14: a thing held in a hand: the hand is repainted with it, so the grip fits the new thing (or lets go)
        var hand: Bitmap? = null
        val person = 0 in e.classes || e.targetWord in setOf("person", "her", "him", "them", "man", "woman", "boy", "girl")
        if (e.part == io.github.xororz.localdream.data.EaselWords.Part.WHOLE && !person) withContext(Dispatchers.IO) { runCatching {
            val pp = io.github.xororz.localdream.data.EaselPose.find(context, backendUrl, img)
            val pad = maxOf(box.x2 - box.x1, box.y2 - box.y1) * 0.08f
            val hm = BooleanArray(w * h); var any = false
            for (p in pp) for ((el, wr) in listOf(7 to 9, 8 to 10)) {
                val a = p.kp[el]; val b = p.kp[wr]
                if (a[2] < 0.3f || b[2] < 0.3f) continue
                if (b[0] < box.x1 - pad || b[0] > box.x2 + pad || b[1] < box.y1 - pad || b[1] > box.y2 + pad) continue
                val len = Math.hypot((a[0] - b[0]).toDouble(), (a[1] - b[1]).toDouble()).toFloat()
                val d = M.disc(w, h, b[0] + (b[0] - a[0]) * 0.35f, b[1] + (b[1] - a[1]) * 0.35f, len * 0.42f)
                for (i in d.indices) if (d[i]) hm[i] = true
                any = true
            }
            if (any) hand = bmp(hm)
        } }
        note = "Selected the ${e.label} (red)" + (if (longer || bigger) ", grown for the new size" else "") + (if (hand != null) ", with the hand holding it" else "") + ". Check it, then paint." + (if (homeSaid.isNotEmpty()) "\n$homeSaid." else "")
        wordPlan = WordPlan(img, e, finalMask, e.newText, under, hand)
    }
    /** Paints a confirmed word edit. */
    fun runWordPlan(pl: WordPlan, text: String) {
        val T = io.github.xororz.localdream.service.EaselTools
        val W = io.github.xororz.localdream.data.EaselWords
        val e = pl.edit
        if (e.action == io.github.xororz.localdream.data.EaselWords.Action.REMOVE && e.part == io.github.xororz.localdream.data.EaselWords.Part.WHOLE) {
            note = "Removing the ${e.label}…"
            if (pl.hand == null) { doErase(pl.img, pl.mask, pl.under.ifBlank { null }); return }
            // 2.14: the hand that held it lets go
            editLaunch launch@{
                doErase(pl.img, pl.mask, pl.under.ifBlank { null }); waitIdle()
                val r = result ?: return@launch
                doFix(r, pl.hand, "relaxed empty hand, natural fingers, same skin, same sleeve", if (editStrength > 0f) editStrength else 0.75f,
                    protect = T.faceLock(r), tight = true, done = "Removed the ${e.label}; the hand now holds nothing. Tap Undo if you don't like it.")
            }
            return
        }
        // 2.11: a thing taken off a body (a cast, glasses) goes through Remove, which grows over its ends, keeps the skin
        // around it and checks for leftovers. The words still say what is under it.
        if (e.classes.isEmpty() && e.part == io.github.xororz.localdream.data.EaselWords.Part.WHOLE && text.endsWith("same pose") && e.newText.endsWith("same pose")) {
            note = "Removing the ${e.label}…"
            doErase(pl.img, pl.mask, text.removeSuffix(", same pose")); return
        }
        val auto = if (text.contains("natural skin")) 0.92f else if (e.part == io.github.xororz.localdream.data.EaselWords.Part.WHOLE) 0.85f else 0.75f
        val str = if (editStrength > 0f) editStrength else auto
        // faces stay exactly as they were, unless the face is what is being changed
        val protect = if (e.part == io.github.xororz.localdream.data.EaselWords.Part.FACE) null else T.faceLock(pl.img)
        note = "Painting \"$text\" on the ${e.label}…"
        val withHand = pl.hand?.let { hd ->
            val w = pl.img.width; val h = pl.img.height
            val a = IntArray(w * h); val b = IntArray(w * h)
            (if (pl.mask.width == w) pl.mask else Bitmap.createScaledBitmap(pl.mask, w, h, true)).getPixels(a, 0, w, 0, 0, w, h); hd.getPixels(b, 0, w, 0, 0, w, h)
            Bitmap.createBitmap(IntArray(w * h) { if ((a[it] shr 16 and 255) > 127 || (b[it] shr 16 and 255) > 127) android.graphics.Color.WHITE else android.graphics.Color.BLACK }, w, h, Bitmap.Config.ARGB_8888)
        }
        // 2.21: a clothing swap keeps the body: the model must not invent new proportions or cut the legs off
        @Suppress("NAME_SHADOWING") val text = (if (withHand != null) "$text, held in a hand, fingers gripping it naturally" else text) +
            (if (e.part == io.github.xororz.localdream.data.EaselWords.Part.CLOTHES) ", same body, same proportions, same pose, natural legs and arms" else "") +
            // 2.25: a bottom swap keeps the old waist height and torso length (a lower waist shows more skin = a longer torso)
            (if (e.part == io.github.xororz.localdream.data.EaselWords.Part.CLOTHES && e.garment == io.github.xororz.localdream.data.EaselWords.Garment.LOWER &&
                !Regex("\\b(low|hipster|midrise|mid-rise)").containsMatchIn(text.lowercase())) ", waistband at the same height as the old one, same torso length" else "")
        doFix(pl.img, withHand ?: pl.mask, text, str, protect = protect, tight = true,
            done = "Done: \"$text\" painted on the ${e.label}. Tap Undo if you don't like it.")
    }
    fun doWords(img: Bitmap, raw: String, paint: String? = null, askHome: Boolean = true, tryColour: Boolean = true) {
        if (running || wordsBusy) return
        if (askHome) homeSaid = ""
        // 2.38: only a colour change ("make the shirt green"): the cloth is recoloured, nothing is painted. Seconds, not minutes.
        val recolour = if (tryColour && paint.isNullOrBlank() && askHome) io.github.xororz.localdream.data.EaselRecolor.ask(raw, io.github.xororz.localdream.service.EaselEdit.COLORS) else null
        if (recolour != null) {
            wordsBusy = true; error = null; note = "Changing the color of the ${recolour.word}…"
            scope.launch {
                val r = withContext(Dispatchers.IO) { runCatching { io.github.xororz.localdream.service.EaselTools.recolorClothes(context, backendUrl, img, recolour) }
                    .onFailure { io.github.xororz.localdream.service.EaselTools.EditLog.add("colour change failed: ${it.message}") }.getOrNull() }
                wordsBusy = false
                if (r != null) { record(r, null, true); note = "The ${recolour.word} is now ${recolour.colour}. Nothing else changed." + (if (recolour.noPrint) "" else " To take out a print too, say \"make the ${recolour.word} plain ${recolour.colour}\".") }
                else doWords(img, raw, tryColour = false)
            }
            return
        }
        // 2.39: a pattern, a material or an own picture on the same garment
        val look = if (tryColour && paint.isNullOrBlank() && askHome) io.github.xororz.localdream.data.EaselCloth.ask(raw, io.github.xororz.localdream.service.EaselEdit.COLORS) else null
        if (look != null && look.picture) { clothesFor = look; note = "Pick your picture, then move it to the right place."; return }
        if (look != null) {
            wordsBusy = true; error = null; note = "Changing the look of the ${look.word}…"
            scope.launch {
                val r = withContext(Dispatchers.IO) { runCatching { io.github.xororz.localdream.service.EaselTools.clothLook(context, backendUrl, img, look) }
                    .onFailure { io.github.xororz.localdream.service.EaselTools.EditLog.add("new look failed: ${it.message}") }.getOrNull() }
                wordsBusy = false
                if (r != null) { record(r, null, true); note = "The ${look.word} is now ${look.name}. Same garment, nothing else changed. For size and colors, open Clothes look." }
                else doWords(img, raw, tryColour = false)
            }
            return
        }
        if (paint.isNullOrBlank() && askHome && doIntent(img, raw)) { io.github.xororz.localdream.service.EaselTools.EditLog.add("\"${raw.take(80)}\" -> a ready tool on the phone did this; the home server was not needed"); return }
        val W = io.github.xororz.localdream.data.EaselWords
        val T = io.github.xororz.localdream.service.EaselTools
        val e = W.parse(raw).let { if (!paint.isNullOrBlank()) it.copy(newText = paint) else it }
        // 1.62: with a home server, it reads the instruction and finds the thing by sight first ("make the dress red",
        // "change it to pants"); the phone's own finder is the fallback.
        if (askHome && io.github.xororz.localdream.data.EaselHome.enabled(context)) {
            wordsBusy = true; error = null; note = "The home server is reading your instruction…"
            editLaunch launch@{
                // 2.4: "remove the cast on her arm": a thing taken off a body part. The server is told to find that thing
                // only (not the person), and the skin under it is painted.
                val offBody = e.action == io.github.xororz.localdream.data.EaselWords.Action.REPAINT && e.classes.isEmpty() && e.newText.startsWith("bare ") && paint.isNullOrBlank()
                if (offBody) {
                    note = "The home server is looking for the ${e.targetWord}…"
                    val vb = visionBox(img, raw, "the ${e.targetWord}")
                    if (vb != null) { applyWordEdit(img, e, vb); return@launch }
                    wordsBusy = false; doWords(img, raw, paint, askHome = false); return@launch
                }
                val plan = withContext(Dispatchers.IO) { runCatching { io.github.xororz.localdream.service.EaselEdit.plan(context, raw) }.getOrNull() }
                    // the user said remove: the model may not change that into an edit (it gave "edit", paint "arm her")
                    .also { p -> homeSaid = if (p?.byModel == true) "The home server read it" else "Read by the phone (home server: ${io.github.xororz.localdream.data.EaselLlm.lastBy})" }
                    ?.let { if (Regex("^\\s*(please\\s+)?(remove|erase|delete|get rid of|take out|take away)\\b", RegexOption.IGNORE_CASE).containsMatchIn(raw) && it.op != "remove") it.copy(op = "remove", paint = "") else it }
                val vb = if (plan == null || plan.op == "style") null else { note = "The home server is looking for ${plan.target.ifBlank { "it" }}…"; visionBox(img, raw, plan.target) }
                if (plan != null && plan.op != "style") homeSaid += if (vb != null) " and found ${plan.target.ifBlank { "it" }}" else ". It did not find it (${io.github.xororz.localdream.data.EaselHome.lastVision}), so the phone looks for it"
                io.github.xororz.localdream.service.EaselTools.EditLog.add("\"${raw.take(80)}\" -> ${plan?.op} | find: ${plan?.target} | paint: ${plan?.paint} | wear: ${plan?.wear} | $homeSaid | picture helper: ${io.github.xororz.localdream.data.EaselHome.lastVision}")
                if (vb != null && plan != null) {
                    val act = if (plan.op == "remove") io.github.xororz.localdream.data.EaselWords.Action.REMOVE else io.github.xororz.localdream.data.EaselWords.Action.REPAINT
                    // 1.81: the language model says if this is worn clothing and which part of the body the new clothing covers.
                    // Then the area is that part of the person (not just the old piece), so any clothing word works, known or not.
                    val wearG = if (plan.op == "edit") plan.garment() else null
                    val pbox = if (wearG != null) withContext(Dispatchers.IO) { io.github.xororz.localdream.service.EaselEdit.personBox(context, backendUrl, img, vb) } else null
                    applyWordEdit(img, e.copy(part = if (wearG != null) io.github.xororz.localdream.data.EaselWords.Part.CLOTHES else io.github.xororz.localdream.data.EaselWords.Part.WHOLE,
                        garment = wearG, action = act,
                        newText = (if (!paint.isNullOrBlank()) paint else plan.paint.ifBlank { e.newText }.ifBlank { if (plan.op == "remove") "" else raw.trim() }), targetWord = plan.target.ifBlank { e.targetWord }), pbox ?: vb, plan.under)
                } else { wordsBusy = false; doWords(img, raw, paint, askHome = false) }
            }
            return
        }
        if (e.classes.isEmpty() && io.github.xororz.localdream.data.EaselHome.enabled(context)) {
            wordsBusy = true; error = null; note = "Asking the home server to find it…"
            editLaunch launch@{
                val vb = visionBox(img, raw)
                if (vb != null) applyWordEdit(img, e.copy(part = io.github.xororz.localdream.data.EaselWords.Part.WHOLE), vb)
                else {
                    wordsBusy = false; fixPrefill = e.newText
                    fixMsg = "I can't find that by myself. Tap it (or brush over it), then Repaint or Remove."
                    note = fixMsg; fixing = true
                }
            }
            return
        }
        if (e.classes.isEmpty()) {
            fixPrefill = e.newText
            fixMsg = "I can't find \"${e.label}\" by myself. Tap it (or brush over it), then Repaint or Remove."
            note = fixMsg
            fixing = true; return
        }
        wordsBusy = true; error = null; note = "Looking for the ${if (e.part == io.github.xororz.localdream.data.EaselWords.Part.WHOLE) e.label else e.targetWord.let { if (it in setOf("her", "his", "him", "she", "he", "them", "their")) "person" else it }}…"
        editLaunch launch@{
            val dets = withContext(Dispatchers.IO) { runCatching { T.detect(context, backendUrl, img) }.getOrElse { error = "Find: ${it.message}"; emptyList() } }
            var (box, cands) = W.pick(e, dets)
            // 2.14: "the woman on the left", "his shirt": the phone's finder only knows "person". With a mix of people,
            // the home server's vision model picks the one the words mean; Easel snaps that to the nearest person found.
            val kind = if (0 in e.classes && cands.size > 1) W.personKind(raw) else null
            if (kind != null && io.github.xororz.localdream.data.EaselHome.enabled(context)) {
                note = "Asking the home server which one is the $kind…"
                val vb = visionBox(img, raw, "the $kind")
                if (vb != null) {
                    fun iou(a: io.github.xororz.localdream.data.EaselWords.Box, b: io.github.xororz.localdream.data.EaselWords.Box): Float {
                        val ix = maxOf(0f, minOf(a.x2, b.x2) - maxOf(a.x1, b.x1)); val iy = maxOf(0f, minOf(a.y2, b.y2) - maxOf(a.y1, b.y1))
                        val i = ix * iy; return i / ((a.x2 - a.x1) * (a.y2 - a.y1) + (b.x2 - b.x1) * (b.y2 - b.y1) - i).coerceAtLeast(1f)
                    }
                    cands.maxByOrNull { iou(it, vb) }?.takeIf { iou(it, vb) > 0.3f }?.let { box = it }
                }
            } else if (kind != null && box != null && e.position != null) {
                note = "Note: I can't tell men and women apart without the home server; I used the position only."
            }
            when {
                box != null -> applyWordEdit(img, e, box!!)
                cands.size > 1 -> { chooser = Triple(img, e, cands); wordsBusy = false; note = "Which one? Tap a number." }
                else -> {
                    val vb = if (io.github.xororz.localdream.data.EaselHome.enabled(context)) { note = "Asking the home server to find it…"; visionBox(img, raw) } else null
                    if (vb != null) { applyWordEdit(img, e.copy(part = io.github.xororz.localdream.data.EaselWords.Part.WHOLE), vb); return@launch }
                    wordsBusy = false
                    fixPrefill = if (e.action == io.github.xororz.localdream.data.EaselWords.Action.REPAINT || e.asksFill) e.newText else ""
                    fixMsg = "I couldn't find the ${e.label}. Tap it yourself, then ${if (e.action == io.github.xororz.localdream.data.EaselWords.Action.REMOVE && !e.asksFill) "Remove" else "Repaint"}."
                    note = fixMsg
                    fixing = true
                }
            }
        }
    }

    // ---- Fix face as a tool
    fun fixFaceTool(base: Bitmap) {
        if (running) return
        running = true; error = null; note = "Fixing faces…"
        editLaunch launch@{
            withTimeoutOrNull(180_000L) { BackendService.backendState.first { it is BackendService.BackendState.Running } }
            val out = faceFixPass(base, skipFaces = false)
            if (out !== base) record(out, null, true)
            running = false; preview = null; progress = 0f
        }
    }

    // ---- Background: cut the subject out, then transparent, a colour, or a new scene from words
    fun background(base: Bitmap, kind: String, color: Int, words: String) {
        if (running) return
        val T = io.github.xororz.localdream.service.EaselTools
        running = true; error = null; note = "Finding the subject…"
        editLaunch launch@{
            val cut = withContext(Dispatchers.IO) {
                io.github.xororz.localdream.service.EaselEngine.use(io.github.xororz.localdream.service.EaselEngine.STUDIO) {
                    runCatching { T.removeBackground(context, backendUrl, base) }.onFailure { error = "Background: ${it.message}" }.getOrNull()
                }
            }
            if (cut == null) { running = false; note = null; return@launch }
            val cutSized = if (cut.width == base.width && cut.height == base.height) cut else Bitmap.createScaledBitmap(cut, base.width, base.height, true)
            when (kind) {
                "clear" -> { record(cutSized, null, true); note = "Background removed (see-through). Save keeps it as PNG." }
                "color" -> { record(T.onColor(cutSized, color), null, true); note = "Background changed." }
                else -> {
                    // white = background (repaint), the subject (alpha) is put back exactly afterwards
                    val (bgMask, keep) = withContext(Dispatchers.Default) {
                        val w = cutSized.width; val h = cutSized.height
                        val px = IntArray(w * h); cutSized.getPixels(px, 0, w, 0, 0, w, h)
                        val m = IntArray(w * h); val k = IntArray(w * h)
                        for (i in px.indices) { val a = px[i] ushr 24; m[i] = if (a < 128) android.graphics.Color.WHITE else android.graphics.Color.BLACK; k[i] = android.graphics.Color.rgb(a, a, a) }
                        Bitmap.createBitmap(m, w, h, Bitmap.Config.ARGB_8888) to Bitmap.createBitmap(k, w, h, Bitmap.Config.ARGB_8888)
                    }
                    running = false
                    doFix(base, bgMask, words, if (editStrength > 0f) maxOf(editStrength, 0.85f) else 0.95f, protect = keep,
                        done = "New background: \"$words\". Tap Undo if you don't like it.")
                    return@launch
                }
            }
            running = false; preview = null; progress = 0f
        }
    }

    // ---- Director: run a plan step by step with the specialists
    suspend fun awaitIdle() {
        kotlinx.coroutines.delay(400)
        androidx.compose.runtime.snapshotFlow { running || wordsBusy }.first { !it }
        kotlinx.coroutines.delay(200)
        androidx.compose.runtime.snapshotFlow { running || wordsBusy }.first { !it }
    }
    fun applySettings(plan: io.github.xororz.localdream.data.EaselCards.Plan) {
        LoraLibrary.saveSelection(context, plan.loras.toMap()); loraCount = plan.loras.size
        steps = plan.steps; cfg = plan.cfg; scheduler = plan.scheduler; faceFix = plan.faceFix
        prefs.edit().putBoolean("face_fix", faceFix).apply(); persist()
    }
    /** Edit or remove one thing found by words, with no "is the area right?" stop (used inside a plan). */
    var dirOffBody = false
    suspend fun directEdit(img: Bitmap, st: io.github.xororz.localdream.data.EaselDirector.Step): Boolean {
        val W = io.github.xororz.localdream.data.EaselWords
        val T = io.github.xororz.localdream.service.EaselTools
        val e0 = W.parse(st.clause)
        val e1 = if (st.tool == io.github.xororz.localdream.data.EaselDirector.Tool.EDIT && st.text.isNotBlank()) e0.copy(newText = st.text) else e0
        var e = e1
        wordsBusy = true; note = "Looking for the ${e.label}…"
        var b: io.github.xororz.localdream.data.EaselWords.Box? = null
        var foundBy = "phone"
        // 1.64: with a home server its vision model looks first; the phone's own finder is the fallback
        if (io.github.xororz.localdream.data.EaselHome.enabled(context)) {
            note = "The home server is looking for the ${e.label}…"
            val offBody = e0.action == WAction.REPAINT && e0.classes.isEmpty() && e0.newText.endsWith("same pose") && e0.targetWord.isNotBlank()
            b = visionBox(img, st.clause.ifBlank { st.text }, if (offBody) "the ${e0.targetWord}" else "")
            // 2.5: a thing taken off the body (a cast) is repainted as the body under it, never erased to the background
            if (offBody && b != null) { foundBy = "home server"; e = e0; dirOffBody = true }
            else {
            // clothing is never erased (that wipes the body under it): it is repainted, and Easel asks with what if it was not said
            val erase = st.tool == io.github.xororz.localdream.data.EaselDirector.Tool.REMOVE && e.garment == null && e.part == WPart.WHOLE
            if (b != null) {
                foundBy = "home server"
                // 2.35: clothes stay clothes: the area is the garment on that person (from the skeleton). Before, the server's box turned
                // "her jacket" into the whole outline of the person.
                val worn = e.garment != null && e.part == WPart.CLOTHES
                if (worn) withContext(Dispatchers.IO) { runCatching { io.github.xororz.localdream.service.EaselEdit.personBox(context, backendUrl, img, b!!) }.getOrNull() }?.let { b = it }
                e = e.copy(part = if (worn) WPart.CLOTHES else WPart.WHOLE, action = if (erase) WAction.REMOVE else WAction.REPAINT)
            }
            }
        }
        if (b == null && e.classes.isNotEmpty()) {
            val dets = withContext(Dispatchers.IO) { runCatching { T.detect(context, backendUrl, img) }.getOrElse { emptyList() } }
            val (box, cands) = W.pick(e, dets)
            b = box ?: cands.maxByOrNull { it.area }
        }
        if (b == null && e0.action == WAction.REPAINT && e0.classes.isEmpty() && e0.newText.endsWith("same pose")) {
            wordsBusy = false; fixPrefill = e0.newText; fixMsg = "I can't find the ${e0.targetWord} by myself. Brush over it, then Repaint."; note = fixMsg; fixing = true
            dirOffBody = true; return true
        }
        val said = if (foundBy == "home server") "The home server found the ${e.label}" else if (b != null) "The phone found the ${e.label}" + (if (io.github.xororz.localdream.data.EaselHome.enabled(context)) " (home server: ${io.github.xororz.localdream.data.EaselHome.lastVision})" else "") else "Not found"
        io.github.xororz.localdream.service.EaselTools.EditLog.add("\"${st.clause.take(80)}\" -> ${st.tool} | paint: ${e.newText.ifBlank { st.text }.ifBlank { "(no words)" }} | area: ${e.part}${e.garment?.let { " $it" } ?: ""} | $said")
        if (b == null) {
            // 2.35: open the brush screen with your words in it, not only a message
            wordsBusy = false; fixPrefill = e.newText.ifBlank { st.text }; fixMask = null
            fixMsg = "I could not find the ${e.label}" + (if (io.github.xororz.localdream.data.EaselHome.enabled(context)) " (home server: ${io.github.xororz.localdream.data.EaselHome.lastVision})" else "") + ". Tap it or brush over it, then Repaint or Remove."
            note = fixMsg; fixing = true; return true
        }
        dirFoundBy = foundBy
        note = "Selecting the ${e.label}…"
        // 2.35: what was found is never thrown away: when the outline fails, the found box itself is the area
        val mask = selectFor(img, e, b!!) ?: boxMask(img, b!!).also { io.github.xororz.localdream.service.EaselTools.EditLog.add("outline of the ${e.label} came out empty: using the found box") }
        wordsBusy = false
        // what to paint: for clothing, add the body area so the model keeps the scale ("shorts" alone can come out giant)
        val paintText = e.newText.ifBlank { st.text }.let { t ->
            if (t.isBlank()) t else when (e.garment) {
                io.github.xororz.localdream.data.EaselWords.Garment.LOWER -> "$t, hips and legs, same pose"
                io.github.xororz.localdream.data.EaselWords.Garment.UPPER -> "$t, upper body, same pose"
                io.github.xororz.localdream.data.EaselWords.Garment.FULL -> "$t, full body, same pose"
                else -> t
            }
        }
        if (!(e.action == WAction.REMOVE && e.part == WPart.WHOLE) && paintText.isBlank()) {
            // nothing to paint in its place: do not repaint with an empty prompt; ask
            // 2.35: ... with the found area already selected. Before, the brush screen opened empty and the message said "I could not find it".
            wordsBusy = false; fixPrefill = ""; fixMask = mask
            fixMsg = "$said; it is selected (red). What should be there instead? Type it, then Repaint. You can also change the selection."; note = fixMsg; fixing = true
            return true
        }
        if (e.action == WAction.REMOVE && e.part == WPart.WHOLE) doErase(img, mask)
        else if (e.classes.isEmpty() && e.part == WPart.WHOLE && paintText.endsWith("same pose") && e.newText.endsWith("same pose")) doErase(img, mask, paintText.removeSuffix(", same pose"))
        else doFix(img, mask, paintText, if (editStrength > 0f) editStrength else if (paintText.contains("natural skin")) 0.92f else if (e.part == WPart.WHOLE) 0.85f else 0.75f,
            protect = if (e.part == WPart.FACE) null else T.faceLock(img), tight = true)
        return true
    }
    suspend fun restylePass(img: Bitmap, text: String, str: Float) {
        val T = io.github.xororz.localdream.service.EaselTools
        running = true; error = null
        val cs = curSize()
        val crop = T.cropRectToAspect(img.width, img.height, cs.w / cs.h.toFloat())
        val src = Bitmap.createScaledBitmap(T.crop(img, crop), cs.w, cs.h, true)
        val r = runPass(src, null, str, text, seed = null)
        if (r != null) record(r.first, r.second, true)
        running = false; preview = null; progress = 0f
    }
    suspend fun runDirector(list: List<io.github.xororz.localdream.data.EaselDirector.Step>) {
        dirRunning = true; error = null
        var skipNext = false
        for ((i, st) in list.withIndex()) {
            if (skipNext && st.tool != DTool.EDIT && st.tool != DTool.REMOVE && st.tool != DTool.RESTYLE) skipNext = false
            if (skipNext && st.tool == DTool.RESTYLE) { skipNext = false; continue }
            if (EaselStudioFlags.stopped.value && i > 0) break
            dirStatus = "Step ${i + 1} of ${list.size}: ${st.tool.label}…"
            val img = result
            if (st.tool != DTool.CREATE && img == null) { dirStatus = "Step ${i + 1} needs a picture. Paint or pick one first."; break }
            when (st.tool) {
                DTool.CREATE -> {
                    prompt = st.text; persist()
                    if (auto) {
                        val models = repo.models.filter { it.isDownloaded && it.runOnCpu && !EaselModels.isInpaint(context, it.id) && it.id !in EaselModels.hidden(context) }.map { it.id to it.name }
                        val pl = io.github.xororz.localdream.data.EaselCards.plan(context, st.text, models, modelId, LoraLibrary.names(context), steps, cfg, scheduler)
                        if (pl != null && pl.modelId != modelId) {
                            // the studio reloads with the new model and carries on with the rest
                            EaselShared.pendingDirector = list.drop(i + 1)
                            dirRunning = false; dirStatus = "Switching to ${pl.modelName}…"
                            applyPlan(pl, 1); return
                        }
                        if (pl != null) applySettings(pl)
                    }
                    generate(1); awaitIdle()
                }
                DTool.EDIT, DTool.REMOVE -> {
                    // 2.30: editing is a switch (Models > Add-ons > Picture editing)
                    if (!io.github.xororz.localdream.data.EaselFlags.editOn) { note = "Picture editing is switched off (Models > Add-ons > Picture editing)."; continue }
                    if (mode == EaselMode.CREATE) onGoTab(EaselMode.EDIT)
                    if (skipNext) { skipNext = false; continue }
                    if (doIntent(img!!, st.clause.ifBlank { st.text })) { awaitIdle(); continue }
                    dirOffBody = false
                    if (!directEdit(img!!, st)) { dirStatus = "I could not find what \"${st.clause}\" is about. Use Fix or remove and tap it."; break }
                    // "remove her cast, show her normal arm": the second part is already done by the first
                    if (dirOffBody) list.getOrNull(i + 1)?.let { nx -> if (nx.clause.lowercase().split(Regex("[^a-z]+")).any { it in io.github.xororz.localdream.data.EaselWords.BODY }) skipNext = true }
                    if (fixing) { dirStatus = fixMsg; break }
                    awaitIdle()
                }
                DTool.BACKGROUND -> { background(img!!, "new", 0, st.text); awaitIdle() }
                DTool.RESTYLE -> if (doIntent(img!!, st.clause.ifBlank { st.text })) awaitIdle() else restylePass(img, st.text, 0.55f)
                DTool.FIX_FACE -> { fixFaceTool(img!!); awaitIdle() }
                DTool.DETAIL -> { detail2x(img!!); awaitIdle() }
                DTool.UPSCALE -> {
                    running = true
                    val up = io.github.xororz.localdream.service.EaselEngine.use(io.github.xororz.localdream.service.EaselEngine.STUDIO) {
                        withContext(Dispatchers.IO) { runCatching { io.github.xororz.localdream.service.EaselTools.upscale(context, backendUrl, img!!) }.getOrNull() }
                    }
                    running = false
                    up?.let { record(it, resultSeed, true) }
                }
            }
            if (error != null) { dirStatus = "Stopped at step ${i + 1}: $error"; break }
            if (i == list.lastIndex) dirStatus = "Done: ${list.size} step${if (list.size == 1) "" else "s"}. Tap Undo to step back." +
                (dirPlan?.note?.takeIf { it.isNotBlank() }?.let { " $it" } ?: "") + (if (dirFoundBy.isNotBlank()) " Found by the $dirFoundBy." else "")
        }
        dirRunning = false
    }
    fun askPlan() {
        val req = askText.trim()
        if (req.isBlank() || dirPlanning || running) return
        val hasPic = mode != EaselMode.CREATE && result != null
        dirPlanning = true; dirStatus = if (llmInstalled) "Thinking… (about 20–60 s)" else null
        scope.launch {
            val p0 = withContext(Dispatchers.IO) { io.github.xororz.localdream.data.EaselDirector.plan(context, req, hasPic) }
            dirPlanning = false; dirStatus = null
            // Easel only makes spot changes now: whole-picture steps are left out and named
            val drop = setOf(DTool.RESTYLE, DTool.BACKGROUND, DTool.DETAIL, DTool.CREATE)
            val gone = p0.steps.filter { it.tool in drop }
            val keep = p0.steps.filter { it.tool !in drop }
            if (keep.isEmpty()) { dirStatus = "Easel only changes spots now (a part, a face, removing something). Whole-picture changes like a new look or background were removed. For something new, paint it in Create."; return@launch }
            dirPlan = p0.copy(steps = keep, note = (p0.note + if (gone.isNotEmpty()) " Left out (whole-picture changes are no longer done): " + gone.joinToString(", ") { it.tool.label.lowercase() } + "." else "").trim())
        }
    }

    // ---- Describe a picture into the prompt box
    fun describePicture(img: Bitmap) {
        if (describing || running) return
        describing = true; error = null
        scope.launch {
            val d = withContext(Dispatchers.IO) {
                runCatching { io.github.xororz.localdream.data.EaselDescribe.describe(context, backendUrl, img) }.onFailure { error = "Describe: ${it.message}" }.getOrNull()
            }
            if (d != null) { prompt = d; persist(); note = "Prompt written from the picture. Edit it as you like." }
            describing = false
        }
    }

    // ---- Style gallery previews (painted with this model, one sample prompt)
    fun makePreviews(missing: List<io.github.xororz.localdream.data.EaselStylePresets.Preset>) {
        if (running || missing.isEmpty()) return
        val SP = io.github.xororz.localdream.data.EaselStylePresets
        running = true; error = null
        val keepActive = EaselStyles.active(context)
        EaselStyles.setActive(context, null)  // previews must not get the active style on top
        scope.launch {
            withTimeoutOrNull(180_000L) { BackendService.backendState.first { it is BackendService.BackendState.Running } }
            for ((i, p) in missing.withIndex()) {
                note = "Painting preview ${i + 1} of ${missing.size}: ${p.name}"
                val r = runPass(null, null, 1f, "${p.prefix}, ${SP.SAMPLE}, ${p.suffix}", seed = 1234L, neg = p.negative) ?: break
                withContext(Dispatchers.IO) { SP.savePreview(context, modelId, p.name, r.first) }
                galleryTick++
            }
            EaselStyles.setActive(context, keepActive)
            note = "Previews done"; running = false; preview = null; progress = 0f
        }
    }

    // ---- Character sheet: one character in several poses
    fun makeCharacter(desc: String, poses: List<String>) {
        if (running || desc.isBlank() || poses.isEmpty()) return
        val T = io.github.xororz.localdream.service.EaselTools
        running = true; error = null; charResults.clear()
        val folder = "Easel/Characters/" + desc.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').take(28).ifBlank { "character" }
        scope.launch {
            ensureSize(1)  // tall frame for full-body poses
            val seed = kotlin.random.Random.nextLong(1, Int.MAX_VALUE.toLong())
            var first: Bitmap? = null
            for ((i, pose) in poses.withIndex()) {
                charStatus = "Painting $pose (${i + 1} of ${poses.size})…"
                val text = "character design sheet, $desc, $pose, full body, same outfit, plain white background, consistent character"
                // later poses start from the first one, so colours and outfit carry over
                val r = runPass(first?.let { scaledTo(it, curSize().w, curSize().h) }, null, if (first == null) 1f else 0.8f, text, seed = seed) ?: break
                if (first == null) first = r.first
                charResults.add(pose to r.first)
                record(r.first, r.second, first != null && i > 0)
                withContext(Dispatchers.IO) { T.saveToGallery(context, r.first, pose.replace(' ', '_'), folder) }
            }
            if (charResults.isNotEmpty()) withContext(Dispatchers.IO) {
                T.saveToGallery(context, T.contactSheet(charResults.map { it.second }, charResults.map { it.first }), "sheet", folder)
            }
            charStatus = "Done: ${charResults.size} poses in Pictures/$folder"
            running = false; preview = null; progress = 0f
        }
    }

    // ---- ControlNet setup
    // installs run in the background job, so they keep going and show progress everywhere
    fun installControl(t: io.github.xororz.localdream.data.EaselControl.Type) {
        EaselAddOnJob.installControl(context, t)
        Toast.makeText(context, "Installing ${t.name}. You can leave this screen; it keeps going.", Toast.LENGTH_LONG).show()
    }
    fun setControlFrom(type: String, pic: Bitmap) {
        scope.launch {
            controlBmp = withContext(Dispatchers.Default) { io.github.xororz.localdream.data.EaselControl.controlFrom(type, pic) }
            controlType = type
        }
    }

    // ---- UI kit maker: a matching set of pieces from one theme
    val kitResults = remember { mutableStateListOf<Pair<String, Bitmap>>() }
    var kitStatus by remember { mutableStateOf<String?>(null) }
    fun makeKit(theme: String, sw: io.github.xororz.localdream.data.EaselUiPieces.Swatch, pieces: List<io.github.xororz.localdream.data.EaselUiPieces.Piece>, icons: List<String>) {
        if (running) return
        val T = io.github.xororz.localdream.service.EaselTools
        val U = io.github.xororz.localdream.data.EaselUiPieces
        running = true; error = null; kitResults.clear()
        val slug = theme.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').take(32).ifBlank { "kit" } + "_" + (System.currentTimeMillis() / 1000 % 100000)
        val folder = "Easel/Kits/$slug"
        scope.launch {
            val seed = kotlin.random.Random.nextLong(1, Int.MAX_VALUE.toLong())
            suspend fun finish(name: String, img: Bitmap) {
                val clean = withContext(Dispatchers.IO) { runCatching { T.trim(T.removeBackground(context, backendUrl, img)) }.getOrDefault(img) }
                kitResults.add(name to clean)
                withContext(Dispatchers.IO) {
                    T.saveToGallery(context, clean, name.lowercase().replace(' ', '_'), folder)
                    // stretchable Android .9.png for pieces that resize: the middle stretches, ends and corners stay
                    val f = when (name) { "Button", "Bar" -> 0.32f to 0.3f; "Banner" -> 0.26f to 0.3f; "Panel" -> 0.28f to 0.28f; else -> null }
                    f?.let { (fx, fy) ->
                        val l = (clean.width * fx).roundToInt(); val t = (clean.height * fy).roundToInt()
                        T.saveToGallery(context, T.ninePatch(clean, l, t, l, t), name.lowercase().replace(' ', '_') + ".9", folder)
                    }
                }
            }
            val ordered = pieces.sortedBy { if (it.wide) 0 else 1 }
            var i = 0; val total = pieces.size + icons.size
            for (p in ordered) {
                i++; kitStatus = "Painting ${p.name} ($i of $total)…"
                ensureSize(if (p.wide) 2 else 0)
                val cs = curSize()
                val src = T.renderSvg(U.svg(p, sw, cs.w, cs.h), cs.w, cs.h)
                val text = "${p.words}, $theme, ${sw.name.lowercase()} color, front view, single object, plain white background, flat vector, clean, high quality"
                val r = runPass(src, null, 0.5f, text, seed = seed, neg = U.NEGATIVE) ?: break
                finish(p.name, r.first)
            }
            if (icons.isNotEmpty()) ensureSize(0)
            for ((k, ic) in icons.withIndex()) {
                i++; kitStatus = "Painting $ic icon ($i of $total)…"
                val text = "game ui icon, flat vector style, bold dark outline, $ic, $theme, ${sw.name.lowercase()} accents, centered, single object, plain white background, high quality"
                val r = runPass(null, null, 1f, text, seed = seed + k, neg = U.NEGATIVE) ?: break
                finish(ic, r.first)
            }
            if (kitResults.isNotEmpty()) withContext(Dispatchers.IO) {
                T.saveToGallery(context, T.contactSheet(kitResults.map { it.second }, kitResults.map { it.first }), "contact_sheet", folder)
            }
            kitStatus = if (kitResults.size == total) "Done: ${kitResults.size} pieces saved in Pictures/$folder" else "Stopped after ${kitResults.size} of $total. ${error ?: ""}"
            running = false; preview = null; progress = 0f
        }
    }

    // live progress
    val genState by BackgroundGenerationService.generationState.collectAsState()
    LaunchedEffect(genState) {
        (genState as? GenerationState.Progress)?.let { p ->
            progress = p.progress
            p.intermediateImage?.let { preview = it }
        }
    }

    // prompt handed over from the Create tab: fill it and start
    LaunchedEffect(ready) {
        if (ready) EaselHandoff.take(modelId)?.let {
            prompt = it
            val n = homePrefs.getInt("handoff_count", 1); homePrefs.edit().remove("handoff_count").apply()
            steps = prefs.getInt("steps", steps); cfg = prefs.getFloat("cfg", cfg); scheduler = prefs.getString("scheduler", scheduler) ?: scheduler
            faceFix = prefs.getBoolean("face_fix", faceFix); loraCount = LoraLibrary.selection(context).size
            if (n > 0) generate(n)   // 2.34: 0 = only the style (and its model) was changed: nothing is painted until you press the button
            val pend = EaselShared.pendingDirector
            if (pend.isNotEmpty()) {
                EaselShared.pendingDirector = emptyList()
                editLaunch launch@{ awaitIdle(); runDirector(pend) }
            }
        }
    }

    val layoutPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && layoutWant.isNotEmpty()) scope.launch {
            val b = withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }?.let { b ->
                    val m = maxOf(b.width, b.height)
                    if (m > 2048) Bitmap.createScaledBitmap(b, b.width * 2048 / m, b.height * 2048 / m, true) else b
                }
            }
            if (b != null) {
                layoutPic = b; layoutKind = layoutWant
                if (size.w != 1024 || size.h != 1024) { sizeIdx = 0; persist() }
                note = "Layout guide: " + (io.github.xororz.localdream.data.EaselAdapters.kind(layoutKind)?.label ?: layoutKind) +
                    ". The middle square of the picture is used. " + (if (posePreset.isNotEmpty()) "The pose guide is not used while a layout guide is on." else "")
            }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            source = withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }?.let { b ->
                    val m = maxOf(b.width, b.height)
                    if (m > 2048) Bitmap.createScaledBitmap(b, b.width * 2048 / m, b.height * 2048 / m, true) else b
                }
            }
pictureForeign = true
                        keepFace = true
            if (mode != EaselMode.CREATE && source != null) { EaselShared.startOver(source, null); resultSeed = null; editTool = "words" }
            keepMask = null
            source?.let { b ->
                // match the picture's shape so it is never squashed
                val r = b.width / b.height.toFloat()
                val want = when { r > 1.2f -> 2; r < 0.83f -> 1; else -> 0 }
                if (want != sizeIdx) { sizeIdx = want; persist() }
            }
        }
    }

    val outer = if (embedded) Modifier.fillMaxSize().background(SCream).imePadding()
    else Modifier.fillMaxSize().background(SCream).statusBarsPadding().navigationBarsPadding().imePadding()
    viewing?.let { EaselImageViewer(it) { viewing = null } }
    if (sketching) {
        val cs = curSize()
        val blank = remember(cs) { Bitmap.createBitmap(cs.w, cs.h, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.rgb(40, 40, 40)) } }
        EaselFixDialog(
            image = blank, busy = false, progress = 0f, preview = null, canUndo = false, canRetry = false,
            message = "Draw your scribble. White lines are what the picture will follow.",
            onRepaint = { m, _, _ -> controlBmp = m; controlType = "scribble"; sketching = false },
            onUndo = {}, onRetry = {}, onStop = {}, onClose = { sketching = false }, keepMode = true,
        )
    }
    if (showControl) {
        val C = io.github.xororz.localdream.data.EaselControl
        var pick by remember { mutableStateOf(controlType ?: "canny") }
        val inst = remember(controlTick, pick) { C.installed(context, pick) }
        androidx.compose.material3.ModalBottomSheet(onDismissRequest = { if (!controlInstalling) showControl = false }, containerColor = SCream) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState())) {
                Text("Keep layout (ControlNet)", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = SInk)
                Text("Keeps the layout of a picture while your prompt changes the look. Each type is a one-time download (~720 MB) that your phone converts to ~400 MB.", fontSize = 13.sp, color = SInkSoft)
                if (isInpaintModel) Text("Inpainting models can't use Control. Pick a normal model.", color = Color(0xFFB3261E), fontSize = 13.sp)
                C.types.forEach { t ->
                    val ok = remember(controlTick, t.id) { C.installed(context, t.id) }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(if (pick == t.id) STeal.copy(alpha = 0.15f) else SCard).clickable { pick = t.id }.padding(12.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(t.name + if (ok) "  ✓" else "", fontWeight = FontWeight.SemiBold, color = SInk)
                            Text(t.what, fontSize = 12.sp, color = SInkSoft)
                            val now = controlInstalling && controlStatus?.contains(t.name) == true
                            if (!ok) Text(if (now) "Installing…" else "Needs download (~720 MB)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (now) STeal else Color(0xFFC2410C))
                            if (now) {
                                val f = easelInstallFraction(controlStatus)
                                if (f != null) LinearProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth(), color = STeal)
                                else LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = STeal)
                            }
                        }
                        if (!ok && !(controlInstalling && controlStatus?.contains(t.name) == true)) TextButton(onClick = { pick = t.id; installControl(t) }, enabled = !controlInstalling) { Text(if (controlInstalling) "Wait" else "Install") }
                    }
                }
                controlStatus?.let { Text(it, fontSize = 13.sp, color = STeal) }
                if (inst && pick != "tile") {
                    Text("Make the control picture from:", fontWeight = FontWeight.SemiBold, color = SInk)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        OutlinedButton(onClick = { source?.let { setControlFrom(pick, it) } }, enabled = source != null) { Text("Start picture") }
                        OutlinedButton(onClick = { result?.let { setControlFrom(pick, it) } }, enabled = result != null) { Text("Current picture") }
                        if (pick == "scribble") OutlinedButton(onClick = { sketching = true }) { Text("Draw a sketch") }
                    }
                }
                if (pick == "tile" && inst) Text("Tile is used automatically by Detail ×2.", fontSize = 13.sp, color = SInkSoft)
                controlBmp?.takeIf { controlType == pick }?.let { cb ->
                    Image(cb.asImageBitmap(), "Control picture", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(12.dp)).background(Color.Black))
                    Text("Strength ${(controlScale * 100).roundToInt()}%", color = SInk, fontSize = 14.sp)
                    Slider(value = controlScale, onValueChange = { controlScale = it; prefs.edit().putFloat("control_scale", it).apply() }, valueRange = 0.3f..1.5f)
                    Text("Now type a prompt and Paint. It works with plain painting and with a starting picture.", fontSize = 12.sp, color = SInkSoft)
                }
                if (controlType != null) TextButton(onClick = { controlType = null; controlBmp = null }) { Text("Turn Control off") }
            }
        }
    }
    if (showHistory) {
        val H = io.github.xororz.localdream.data.EaselPromptHistory
        var tick by remember { mutableIntStateOf(0) }
        val items = remember(tick) { H.list(context) }
        androidx.compose.material3.ModalBottomSheet(onDismissRequest = { showHistory = false }, containerColor = SCream) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState())) {
                Text("Prompt history", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = SInk)
                if (items.isEmpty()) Text("Prompts you paint show here.", color = SInkSoft)
                items.forEach { it2 ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(SCard)
                        .clickable { prompt = it2.prompt; if (it2.negative.isNotBlank()) negative = it2.negative; persist(); showHistory = false }.padding(start = 12.dp)) {
                        Text(it2.prompt, color = SInk, fontSize = 14.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(vertical = 10.dp))
                        TextButton(onClick = { H.toggleFav(context, it2.prompt); tick++ }) { Text(if (it2.fav) "★" else "☆", fontSize = 20.sp, color = STeal) }
                        TextButton(onClick = { H.remove(context, it2.prompt); tick++ }) { Text("✕", color = SInkSoft) }
                    }
                }
            }
        }
    }
    if (showGallery) {
        val SP = io.github.xororz.localdream.data.EaselStylePresets
        val missing = remember(galleryTick, modelId) { SP.presets.filter { SP.preview(context, modelId, it.name) == null } }
        androidx.compose.material3.ModalBottomSheet(onDismissRequest = { showGallery = false }, containerColor = SCream) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState())) {
                Text("Style gallery", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = SInk)
                Text("Tap a look to use it. Previews are painted on your phone with ${model?.name ?: "this model"}, so they show what it really does.", fontSize = 13.sp, color = SInkSoft)
                if (missing.isNotEmpty()) OutlinedButton(onClick = { makePreviews(missing) }, enabled = !running && ready) {
                    Text(if (running) (note ?: "Painting…") else "Paint ${missing.size} previews (${if (fast && hasLcm) "about ${missing.size / 2 + 1} min" else "about ${missing.size * 2} min"})")
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SP.presets.forEach { p ->
                        val thumb = remember(galleryTick, modelId, p.name) { SP.preview(context, modelId, p.name) }
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.width(104.dp).clip(RoundedCornerShape(12.dp))
                                .background(if (activeStyle == p.name) STeal.copy(alpha = 0.18f) else SCard)
                                .clickable { SP.apply(context, p); activeStyle = p.name; showGallery = false }.padding(6.dp),
                        ) {
                            if (thumb != null) Image(thumb.asImageBitmap(), p.name, contentScale = ContentScale.Crop, modifier = Modifier.size(92.dp).clip(RoundedCornerShape(8.dp)))
                            else Box(Modifier.size(92.dp).clip(RoundedCornerShape(8.dp)).background(SWood), contentAlignment = Alignment.Center) { Text("No preview", fontSize = 11.sp, color = SInkSoft) }
                            Text(p.name, fontSize = 12.sp, color = SInk, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                if (activeStyle != null) TextButton(onClick = { EaselStyles.setActive(context, null); activeStyle = null }) { Text("No style") }
            }
        }
    }
    if (showChar) {
        var desc by remember { mutableStateOf(prefs.getString("char_desc", "") ?: "") }
        val allPoses = listOf("front view, standing", "side view, standing", "back view", "walking", "sitting", "action pose", "waving", "close-up portrait")
        val poses = remember { mutableStateListOf("front view, standing", "side view, standing", "back view", "action pose") }
        androidx.compose.material3.ModalBottomSheet(onDismissRequest = { if (!running) showChar = false }, containerColor = SCream) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState())) {
                Text("Character sheet", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = SInk)
                Text("One character in several poses. Same seed, and each pose starts from the first, so the outfit and colours carry over. SD 1.5 won't be perfectly consistent; pick the best and Fix the rest.", fontSize = 13.sp, color = SInkSoft)
                OutlinedTextField(value = desc, onValueChange = { desc = it }, minLines = 3, label = { Text("The character") },
                    placeholder = { Text("young elf ranger, green hooded cloak, brown leather armor, long silver hair, bow on back") }, modifier = Modifier.fillMaxWidth())
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    allPoses.forEach { ps -> FilterChip(selected = ps in poses, onClick = { if (ps in poses) poses.remove(ps) else poses.add(ps) }, label = { Text(ps) }) }
                }
                Button(
                    onClick = { prefs.edit().putString("char_desc", desc).apply(); makeCharacter(desc.trim(), allPoses.filter { it in poses }) },
                    enabled = !running && desc.isNotBlank() && poses.isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(containerColor = STeal), modifier = Modifier.fillMaxWidth().height(50.dp),
                ) { Text(if (running) "Painting…" else "Make sheet (${poses.size} poses)", fontWeight = FontWeight.Bold) }
                charStatus?.let { Text(it, fontSize = 13.sp, color = STeal) }
                if (running) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = STeal)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    charResults.forEach { (ps, b) ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Image(b.asImageBitmap(), ps, contentScale = ContentScale.Crop, modifier = Modifier.size(96.dp, 144.dp).clip(RoundedCornerShape(10.dp)).clickable { viewing = b })
                            Text(ps.substringBefore(','), fontSize = 11.sp, color = SInkSoft)
                        }
                    }
                }
            }
        }
    }
    chooser?.let { (img, e, cands) ->
        val marked = remember(img, cands) {
            val b = img.copy(Bitmap.Config.ARGB_8888, true); val c = android.graphics.Canvas(b)
            val stroke = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.YELLOW; style = android.graphics.Paint.Style.STROKE; strokeWidth = maxOf(3f, img.width / 160f) }
            val tag = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.BLACK }
            val txt = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.YELLOW; textSize = img.width / 14f; isFakeBoldText = true }
            cands.forEachIndexed { i, bx ->
                c.drawRect(bx.x1, bx.y1, bx.x2, bx.y2, stroke)
                c.drawRect(bx.x1, bx.y1, bx.x1 + txt.textSize * 1.1f, bx.y1 + txt.textSize * 1.15f, tag)
                c.drawText("${i + 1}", bx.x1 + txt.textSize * 0.25f, bx.y1 + txt.textSize, txt)
            }
            b.asImageBitmap()
        }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { chooser = null },
            title = { Text("Which ${e.targetWord}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Image(marked, null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        cands.forEachIndexed { i, bx ->
                            Button(onClick = { chooser = null; wordsBusy = true; editLaunch { applyWordEdit(img, e, bx) } }, colors = ButtonDefaults.buttonColors(containerColor = STeal)) { Text("${i + 1}") }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { chooser = null }) { Text("Cancel") } },
        )
    }
    if (showExpand) {
        androidx.compose.material3.ModalBottomSheet(onDismissRequest = { showExpand = false }, containerColor = SCream) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
                Text("Expand the picture", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = SInk)
                Text("Easel grows the canvas and paints the new area to match. Your prompt guides what appears there.", fontSize = 13.sp, color = SInkSoft)
                listOf(Triple("wider", "Wider (landscape 768×512)", "More on the left and right"), Triple("taller", "Taller (portrait 512×768)", "More above and below, good for wallpapers"), Triple("zoom", "Zoom out", "More on every side, same size")).forEach { (k, t, d) ->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(SCard).clickable { showExpand = false; result?.let { expand(it, k) } }.padding(14.dp)) {
                        Text(t, fontWeight = FontWeight.SemiBold, color = SInk); Text(d, fontSize = 12.sp, color = SInkSoft)
                    }
                }
            }
        }
    }
    if (showKit) {
        val U = io.github.xororz.localdream.data.EaselUiPieces
        var theme by remember { mutableStateOf(prefs.getString("kit_theme", "vintage circus, red and gold, ornate") ?: "") }
        var sw by remember { mutableStateOf(U.swatches[0]) }
        val picked = remember { mutableStateListOf<io.github.xororz.localdream.data.EaselUiPieces.Piece>().apply { addAll(U.pieces) } }
        var icons by remember { mutableStateOf(prefs.getString("kit_icons", "trophy, gear, heart, coin") ?: "") }
        var label by remember { mutableStateOf("Play") }
        androidx.compose.material3.ModalBottomSheet(onDismissRequest = { if (!running) showKit = false }, containerColor = SCream) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState())) {
                Text("UI kit maker", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = SInk)
                Text("One theme, a whole matching set. Shapes are sketch-guided, backgrounds removed, saved to Pictures/Easel/Kits.", fontSize = 13.sp, color = SInkSoft)
                OutlinedTextField(value = theme, onValueChange = { theme = it }, label = { Text("Theme") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    U.swatches.forEach { s2 ->
                        Box(Modifier.size(36.dp).clip(CircleShape).background(Color(android.graphics.Color.parseColor(s2.main)))
                            .border(if (sw == s2) 3.dp else 1.dp, if (sw == s2) SInk else SLine, CircleShape).clickable { sw = s2 })
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    U.pieces.forEach { p -> FilterChip(selected = p in picked, onClick = { if (p in picked) picked.remove(p) else picked.add(p) }, label = { Text(p.name) }) }
                }
                OutlinedTextField(value = icons, onValueChange = { icons = it }, label = { Text("Icons (comma separated)") }, modifier = Modifier.fillMaxWidth())
                val iconList = icons.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                Text("${picked.size + iconList.size} pieces · about ${(picked.size + iconList.size) * 2} min", fontSize = 12.sp, color = SInkSoft)
                Button(
                    onClick = {
                        prefs.edit().putString("kit_theme", theme).putString("kit_icons", icons).apply()
                        makeKit(theme.trim(), sw, U.pieces.filter { it in picked }, iconList)
                    },
                    enabled = !running && theme.isNotBlank() && (picked.isNotEmpty() || iconList.isNotEmpty()),
                    colors = ButtonDefaults.buttonColors(containerColor = STeal), modifier = Modifier.fillMaxWidth().height(50.dp),
                ) { Text(if (running) "Painting…" else "Make kit", fontWeight = FontWeight.Bold) }
                kitStatus?.let { Text(it, fontSize = 13.sp, color = STeal) }
                if (running) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = STeal)
                if (kitResults.isNotEmpty()) {
                    OutlinedTextField(value = label, onValueChange = { label = it }, label = { Text("Preview text on buttons and banners") }, modifier = Modifier.fillMaxWidth())
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        kitResults.forEach { (name, bmp) ->
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.size(if (name in setOf("Button", "Banner", "Bar")) 150.dp else 96.dp, 96.dp)
                                    .clip(RoundedCornerShape(10.dp)).background(Color(0xFFEEF2FB)).clickable { viewing = bmp }) {
                                    Image(bmp.asImageBitmap(), name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(4.dp))
                                    if (name == "Button" || name == "Banner") Text(label, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                                        style = androidx.compose.ui.text.TextStyle(shadow = androidx.compose.ui.graphics.Shadow(Color.Black, androidx.compose.ui.geometry.Offset(0f, 2f), 4f)))
                                }
                                Text(name, fontSize = 11.sp, color = SInkSoft)
                            }
                        }
                    }
                }
            }
        }
    }
    if (showUiSheet) {
        val U = io.github.xororz.localdream.data.EaselUiPieces
        var pick by remember { mutableStateOf(uiPiece?.first ?: U.pieces[0]) }
        var sw by remember { mutableStateOf(uiPiece?.second ?: U.swatches[0]) }
        androidx.compose.material3.ModalBottomSheet(onDismissRequest = { showUiSheet = false }, containerColor = SCream) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
                Text("UI piece", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = SInk)
                Text("Easel draws the rough shape, then paints over it, so buttons and bars come out as clean shapes. Describe the look in the prompt (or leave it empty).", fontSize = 13.sp, color = SInkSoft)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    U.pieces.forEach { p -> FilterChip(selected = pick == p, onClick = { pick = p }, label = { Text(p.name) }) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    U.swatches.forEach { s ->
                        Box(
                            Modifier.size(40.dp).clip(CircleShape).background(Color(android.graphics.Color.parseColor(s.main)))
                                .border(if (sw == s) 3.dp else 1.dp, if (sw == s) SInk else SLine, CircleShape)
                                .clickable { sw = s },
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (uiPiece != null) OutlinedButton(onClick = { uiPiece = null; source = null; showUiSheet = false }) { Text("Turn off") }
                    Button(
                        onClick = {
                            val want = if (pick.wide) 2 else 0
                            if (want != sizeIdx) { sizeIdx = want; persist() }
                            val sz = SIZES[want]
                            source = io.github.xororz.localdream.service.EaselTools.renderSvg(U.svg(pick, sw, sz.w, sz.h), sz.w, sz.h)
                            uiPiece = pick to sw
                            strength = 0.5f; keepFace = false; keepMask = null; matchColors = false
                            if (prompt.isBlank() || uiPiece != null && prompt.startsWith("game ui") || prompt.contains("plain white background, flat vector, clean")) prompt = U.prompt(pick, sw)
                            if (!negative.contains("emblem")) negative = if (negative.isBlank()) U.NEGATIVE else "$negative, ${U.NEGATIVE}"
                            showUiSheet = false
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = STeal),
                        modifier = Modifier.weight(1f),
                    ) { Text("Use this shape") }
                }
            }
        }
    }
    if (keepEditing) source?.let { srcImg ->
        EaselFixDialog(
            image = srcImg, busy = false, progress = 0f, preview = null,
            canUndo = false, canRetry = false, message = null,
            onRepaint = { m, _, _ ->
                keepMask = if (io.github.xororz.localdream.service.EaselTools.maskBounds(m) == null) null else m
                keepEditing = false
            },
            onUndo = {}, onRetry = {}, onStop = {},
            onClose = { keepEditing = false },
            keepMode = true, initialMask = keepMask,
            onTapSelect = { pts ->
                withContext(Dispatchers.IO) {
                    io.github.xororz.localdream.service.EaselTools.tidyMask(io.github.xororz.localdream.service.EaselTools.segment(context, "http://" + BackgroundGenerationService.LOCAL_BACKEND_HOST, srcImg, pts), 2)
                }
            },
        )
    }
    videoToShow?.let { u -> EaselVideoPlayerDialog(u) { EaselVideoBus.show.value = null } }
    if (showVideos) EaselVideosDialog { showVideos = false }
    if (showMotion) EaselMotionDialog(modelId = modelId, prompt0 = prompt, negative = negative, picture = result ?: source, onClose = { showMotion = false })
    if (fixing) result?.let { img ->
        EaselFixDialog(
            image = img, busy = running, progress = progress, preview = preview,
            canUndo = fixStack.isNotEmpty(), canRetry = lastFix != null,
            canRedo = redoStack.isNotEmpty(), onRedo = { if (EaselShared.redo()) fixMsg = "Redone." },
            original = fixStack.firstOrNull(),
            message = fixMsg ?: if (inpaintModels.isNotEmpty() && EaselRepair.get(context) != "same") "Repairs use ${repo.models.firstOrNull { it.id == repairModelId() }?.name ?: "the inpainting model"}, so they blend with the picture. Rub over the bad part."
                else if (isXl) "Mark the part to change: tap it, or brush over it. Pinch to zoom in for small parts."
                else "Tip: an inpainting model (for example \"Realistic Vision Inpainting\") blends repairs much better. Rub over the bad part.",
            defaultStrength = if (editStrength > 0f) editStrength else if (inpaintModels.isNotEmpty()) 1f else 0.75f,
            initialMask = fixMask,
            onTapSelect = { pts ->
                withContext(Dispatchers.IO) {
                    io.github.xororz.localdream.service.EaselTools.tidyMask(io.github.xororz.localdream.service.EaselTools.segment(context, "http://" + BackgroundGenerationService.LOCAL_BACKEND_HOST, img, pts), 2)
                }
            },
            onRemove = { m -> fixMask = null; doErase(img, m) },
            initialText = fixPrefill,
            onRepaint = { m, t, st -> fixMask = null; doFix(img, m, t, st) },
            onUndo = { if (EaselShared.undo()) { lastFix = null; fixMsg = "Undone." } },
            onRetry = {
                lastFix?.let { (base, m, ts) ->
                    if (fixStack.isNotEmpty()) fixStack.removeAt(fixStack.lastIndex)
                    result = base
                    doFix(base, m, ts.first, ts.second)
                }
            },
            onStop = { EaselStudioFlags.stop(context) },
            onClose = { fixing = false; fixPrefill = ""; fixMask = null },
        )
    }
    // ---- Ask Easel: plain English in, a plan of steps out
    val askBox: @Composable () -> Unit = {
        val hasPic = mode != EaselMode.CREATE && result != null
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(SCard).border(1.dp, SLine, RoundedCornerShape(16.dp)).padding(12.dp)) {
            Text(if (hasPic) "Ask Easel to change this picture" else "Ask Easel", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = SInk)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = askText, onValueChange = { askText = it }, maxLines = 4,
                    placeholder = { Text(if (hasPic) "\"make her shirt a bikini and put her on a beach at sunset\"" else "\"a knight on a cliff at sunset, oil painting\"") },
                    shape = RoundedCornerShape(14.dp), colors = easelFieldColors(), modifier = Modifier.weight(1f),
                )
                Button(onClick = { askPlan() }, enabled = askText.isNotBlank() && !dirPlanning && !dirRunning && !running && (ready || !hasPic),
                    colors = ButtonDefaults.buttonColors(containerColor = STeal), modifier = Modifier.height(56.dp)) {
                    if (dirPlanning) CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp) else Text("Plan")
                }
            }
            (dirStatus ?: note?.takeIf { hasPic && (running || wordsBusy) })?.let { Text(it, color = STeal, fontSize = 13.sp) }
            if (hasPic) error?.let { Text("Problem: $it", color = Color(0xFFB3261E), fontSize = 13.sp) }
            val L = io.github.xororz.localdream.data.EaselLlm
            val smart = remember(llmInstalled, llmProgress) { L.smartInstalled(context) }
            if (!smart) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(llmProgress?.let { "Downloading the smart helper… $it%. You can keep working." }
                    ?: if (llmInstalled) "Using the fast helper. The smart helper (${L.SMART_MB / 1000.0} GB) plans harder requests much better."
                    else "Works offline with the rule reader. A language helper understands harder requests.",
                    fontSize = 12.sp, color = SInkSoft)
                if (llmProgress == null) Row {
                    TextButton(onClick = {
                        llmProgress = 0
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) { runCatching { L.downloadSmart(context) { p -> scope.launch(Dispatchers.Main) { llmProgress = p } } }.isSuccess }
                            llmProgress = null; llmInstalled = L.installed(context)
                            if (ok && L.fastInstalled(context)) L.delete(context)  // the smart one replaces it
                            Toast.makeText(context, if (ok) "Smart helper ready" else "Download failed. Try again on Wi-Fi.", Toast.LENGTH_LONG).show()
                        }
                    }) { Text("Get smart helper (${L.SMART_MB / 1000.0} GB)", color = STeal) }
                    if (!llmInstalled) TextButton(onClick = {
                        llmProgress = 0
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) { runCatching { L.download(context) { p -> scope.launch(Dispatchers.Main) { llmProgress = p } } }.isSuccess }
                            llmProgress = null; llmInstalled = L.installed(context)
                            if (!ok) Toast.makeText(context, "Download failed. Try again on Wi-Fi.", Toast.LENGTH_LONG).show()
                        }
                    }) { Text("Fast (${L.SIZE_MB} MB)", color = SInkSoft) }
                }
            }
        }
    }
    // ---- 2.9: change pose
    if (showRepose) {
        val P = io.github.xororz.localdream.data.EaselPose
        var pick by remember { mutableStateOf("wave") }
        var grp by remember { mutableStateOf("arms") }
        AlertDialog(
            onDismissRequest = { showRepose = false }, containerColor = SCream,
            title = { Text("Change pose", color = SInk, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text("Pick a pose. Easel moves her limbs to it and repaints only them; the face stays the same. Or type it in Ask Easel (\"make her wave\").", fontSize = 12.sp, color = SInkSoft)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        P.presets.filter { it.id !in setOf("back", "side", "portrait") }.forEach { pr ->
                            FilterChip(selected = pick == pr.id, onClick = {
                                pick = pr.id
                                grp = if (pr.id in setOf("sit", "kneel", "walk", "run", "jump", "squat", "cross_legs")) "all" else "arms"
                            }, label = { Text(pr.label) })
                        }
                    }
                    Text("Which limbs", fontWeight = FontWeight.SemiBold, color = SInk, fontSize = 14.sp)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("arms" to "Both arms", "larm" to "Her left arm", "rarm" to "Her right arm", "legs" to "Legs", "all" to "Whole body").forEach { (k, l) ->
                            FilterChip(selected = grp == k, onClick = { grp = k }, label = { Text(l) })
                        }
                    }
                    Text("Left and right are hers: her left arm is on the right of the picture when she faces you. Needs Keep pose (316 MB) and the square size.", fontSize = 12.sp, color = SInkSoft)
                }
            },
            confirmButton = { Button(onClick = { showRepose = false; result?.let { reposeTool(it, pick, grp) } }, colors = ButtonDefaults.buttonColors(containerColor = STeal)) { Text("Paint it") } },
            dismissButton = { TextButton(onClick = { showRepose = false }) { Text("Cancel", color = SInkSoft) } },
        )
    }
    // ---- 2.9: move or resize
    if (showMove) result?.let { pic ->
        EaselMoveScreen(
            img = pic,
            select = { x, y ->
                withContext(Dispatchers.IO) {
                    runCatching {
                        engineReady()
                        io.github.xororz.localdream.service.EaselTools.segment(context, backendUrl, pic, listOf(Triple(x, y, 1)))
                    }.getOrNull()
                }
            },
            onPlace = { m, dx, dy, sc -> showMove = false; moveTool(pic, m, dx, dy, sc) },
            onCancel = { showMove = false },
        )
    }
    // ---- 2.9: straighten
    straightenDeg?.let { d0 ->
        var deg by remember(d0) { mutableFloatStateOf(d0) }
        AlertDialog(
            onDismissRequest = { straightenDeg = null }, containerColor = SCream,
            title = { Text("Straighten", color = SInk, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (kotlin.math.abs(d0) < 0.05f) "It looks straight already. Turn it by hand if you like." else "Easel measured ${"%.1f".format(d0)}°. Adjust if needed.", fontSize = 12.sp, color = SInkSoft)
                    result?.let { pic ->
                        val th = Math.toRadians(kotlin.math.abs(deg).toDouble())
                        val k = minOf(pic.width / (pic.width * Math.cos(th) + pic.height * Math.sin(th)), pic.height / (pic.width * Math.sin(th) + pic.height * Math.cos(th))).toFloat()
                        Box(Modifier.fillMaxWidth().aspectRatio(pic.width / pic.height.toFloat()).clip(RoundedCornerShape(10.dp))) {
                            Image(pic.asImageBitmap(), null, contentScale = ContentScale.FillBounds,
                                modifier = Modifier.fillMaxSize().graphicsLayer { rotationZ = deg; scaleX = 1f / k; scaleY = 1f / k })
                        }
                    }
                    Text("${"%.1f".format(deg)}°", color = SInk, fontWeight = FontWeight.SemiBold)
                    Slider(value = deg, onValueChange = { deg = (it * 10).roundToInt() / 10f }, valueRange = -12f..12f)
                }
            },
            confirmButton = { Button(onClick = { straightenDeg = null; result?.let { straightenTool(it, deg) } }, colors = ButtonDefaults.buttonColors(containerColor = STeal)) { Text("Straighten") } },
            dismissButton = { TextButton(onClick = { straightenDeg = null }) { Text("Cancel", color = SInkSoft) } },
        )
    }
    dirPlan?.let { plan ->
        val edits = remember(plan) { mutableStateListOf<io.github.xororz.localdream.data.EaselDirector.Step>().apply { addAll(plan.steps) } }
        AlertDialog(
            onDismissRequest = { dirPlan = null }, containerColor = SCream,
            title = { Text("Easel's plan", color = SInk, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(if (plan.byModel) "Planned by the language helper. Check the words; you can change them." else "Planned by the rule reader.", fontSize = 12.sp, color = SInkSoft)
                    if (plan.note.isNotBlank()) Text(plan.note, fontSize = 12.sp, color = Color(0xFFC2410C))
                    edits.forEachIndexed { i, st ->
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.White).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("${i + 1}. ${st.tool.label}", fontWeight = FontWeight.SemiBold, color = SInk, modifier = Modifier.weight(1f))
                                if (edits.size > 1) TextButton(onClick = { edits.removeAt(i) }) { Text("✕", color = SInkSoft) }
                            }
                            if (st.clause.isNotBlank() && st.tool != DTool.CREATE) Text("\"${st.clause}\"", fontSize = 12.sp, color = SInkSoft)
                            // 2.9 read-back for each step
                            if (st.tool == DTool.EDIT || st.tool == DTool.REMOVE || st.tool == DTool.RESTYLE) {
                                val intent = io.github.xororz.localdream.data.EaselIntent.read(st.clause.ifBlank { st.text })
                                val pe = io.github.xororz.localdream.data.EaselWords.parse(st.clause)
                                val rb = when (intent?.kind) {
                                    io.github.xororz.localdream.data.EaselIntent.Kind.POSE -> "New pose: " + (io.github.xororz.localdream.data.EaselPose.presets.firstOrNull { it.id == intent.pose }?.label ?: intent.pose) + " (" + intent.group + ")"
                                    io.github.xororz.localdream.data.EaselIntent.Kind.SKY -> "New sky only · paint: ${intent.text}"
                                    io.github.xororz.localdream.data.EaselIntent.Kind.RELIGHT -> "New light, same picture · ${intent.text}"
                                    io.github.xororz.localdream.data.EaselIntent.Kind.CROWD -> "Remove the people behind the main person"
                                    io.github.xororz.localdream.data.EaselIntent.Kind.EXPRESSION -> "Face only · ${intent.text}"
                                    io.github.xororz.localdream.data.EaselIntent.Kind.BODY -> "Body shape: " + intent.group + " by " + kotlin.math.abs(Math.round((intent.text.toFloat() - 1f) * 100)) + "% (warp, her own pixels; face unchanged)"
                                    io.github.xororz.localdream.data.EaselIntent.Kind.WEAR -> "Put on: ${intent.text} · area: ${intent.group} (not searched for)"
                                    null -> if (st.tool == DTool.RESTYLE) null else io.github.xororz.localdream.data.EaselIntent.readBack(
                                        if (st.tool == DTool.REMOVE && pe.action == io.github.xororz.localdream.data.EaselWords.Action.REMOVE) "Remove" else "Change", pe.label,
                                        if (st.tool == DTool.REMOVE && pe.action == io.github.xororz.localdream.data.EaselWords.Action.REMOVE) "what is under it, or the background" else st.text.ifBlank { pe.newText })
                                }
                                if (rb != null) Text("Easel understood: $rb", fontSize = 12.sp, color = SInk, fontWeight = FontWeight.SemiBold)
                            }
                            if (st.tool in setOf(DTool.CREATE, DTool.EDIT, DTool.BACKGROUND, DTool.RESTYLE)) OutlinedTextField(
                                value = st.text, onValueChange = { v -> edits[i] = st.copy(text = v) }, maxLines = 4,
                                label = { Text(when (st.tool) { DTool.CREATE -> "Prompt"; DTool.EDIT -> "Paint this"; DTool.BACKGROUND -> "New background"; else -> "New look" }) },
                                colors = easelFieldColors(), modifier = Modifier.fillMaxWidth(),
                            )
                            if (st.tool == DTool.CREATE && st.text.trim() != askText.trim()) TextButton(onClick = { edits[i] = st.copy(text = askText.trim()) }) { Text("Use my words exactly", color = STeal) }
                        }
                    }
                    if (edits.any { it.tool == DTool.CREATE } && auto) Text("Auto picks the model and LoRAs for the new picture.", fontSize = 12.sp, color = SInkSoft)
                    if (edits.size == 1 && edits[0].tool in setOf(DTool.EDIT, DTool.REMOVE)) Text("Easel will show you the area in red before it paints.", fontSize = 12.sp, color = SInkSoft)
                }
            },
            confirmButton = {
                Button(onClick = {
                    val list = edits.toList(); dirPlan = null
                    // a corrected plan becomes an example for the helper next time
                    if (list != plan.steps) io.github.xororz.localdream.data.EaselLearn.addExample(context, askText.trim(), mode != EaselMode.CREATE && result != null, list)
                    EaselStudioFlags.stopped.value = false
                    if (list.size == 1 && list[0].tool in setOf(DTool.EDIT, DTool.REMOVE) && result != null) {
                        // one edit: same as Edit with words, with the red-area check
                        doWords(result!!, list[0].clause, list[0].text.takeIf { list[0].tool == DTool.EDIT })
                    } else editLaunch launch@{ runDirector(list) }
                }, enabled = edits.isNotEmpty() && edits.none { it.tool in setOf(DTool.CREATE, DTool.BACKGROUND, DTool.RESTYLE) && it.text.isBlank() },
                    colors = ButtonDefaults.buttonColors(containerColor = STeal)) { Text("Go") }
            },
            dismissButton = { TextButton(onClick = { dirPlan = null }) { Text("Cancel", color = SInkSoft) } },
        )
    }
    autoPlan?.let { (pl, n) ->
        val L = io.github.xororz.localdream.data.EaselLearn
        val embs = remember { (io.github.xororz.localdream.data.ModelStorage.embeddingsDir(context).listFiles() ?: emptyArray()).filter { it.extension.equals("safetensors", true) }.map { it.nameWithoutExtension } }
        EaselAutoPlanDialog(
            plan = pl,
            prompt = prompt,
            models = repo.models.filter { it.isDownloaded && it.runOnCpu && !EaselModels.isInpaint(context, it.id) && it.id !in EaselModels.hidden(context) }.map { it.id to it.name },
            allLoras = LoraLibrary.names(context).filter { !it.contains("lcm", true) }.sorted(),
            embeddings = embs,
            helperReady = io.github.xororz.localdream.data.EaselLlm.ready(context),
            onPaint = { changed, useEmb, newPrompt ->
                autoPlan = null
                // learn from the changes: the chosen model and LoRAs go up for this kind of prompt, dropped ones go down
                if (changed.modelId != pl.modelId) { L.boost(context, "model", pl.subjects, changed.modelId, 1f); L.boost(context, "model", pl.subjects, pl.modelId, -0.5f) }
                pl.loras.filter { o -> changed.loras.none { it.first == o.first } }.forEach { L.boost(context, "lora", pl.subjects, it.first, -0.7f) }
                changed.loras.filter { o -> pl.loras.none { it.first == o.first } }.forEach { L.boost(context, "lora", pl.subjects, it.first, 1f) }
                newPrompt?.let { prompt = it }
                if (useEmb && embs.isNotEmpty()) {
                    val missing = embs.filter { e -> !negative.contains(e, ignoreCase = true) }
                    if (missing.isNotEmpty()) negative = (listOf(negative.trim().trimEnd(',')) + missing).filter { it.isNotBlank() }.joinToString(", ")
                }
                persist()
                lastPlanSubjects = pl.subjects
                applyPlan(changed, n)
            },
            onPaintMyWay = { autoPlan = null; generate(n) },
            mine = "$steps steps, CFG " + String.format(java.util.Locale.US, "%.1f", cfg),
            onAddWords = { w -> prompt = prompt.trimEnd().trimEnd(',') + ", " + w; persist(); autoPlan = null; paintAuto(n) },
            onTurnOff = { auto = false; homePrefs.edit().putBoolean("auto", false).apply(); autoPlan = null },
            onClose = { autoPlan = null },
        )
    }
    wordPlan?.let { pl ->
        val W = io.github.xororz.localdream.data.EaselWords
        val e = pl.edit
        val erase = e.action == io.github.xororz.localdream.data.EaselWords.Action.REMOVE && e.part == io.github.xororz.localdream.data.EaselWords.Part.WHOLE
        var text by remember(pl) { mutableStateOf(pl.text) }
        val shown = remember(pl) {
            val b = pl.img.copy(Bitmap.Config.ARGB_8888, true)
            val m = if (pl.mask.width == b.width && pl.mask.height == b.height) pl.mask else Bitmap.createScaledBitmap(pl.mask, b.width, b.height, true)
            val w = b.width; val h = b.height
            val bp = IntArray(w * h); b.getPixels(bp, 0, w, 0, 0, w, h)
            val mp = IntArray(w * h); m.getPixels(mp, 0, w, 0, 0, w, h)
            for (i in bp.indices) if ((mp[i] shr 16 and 0xFF) > 127) {
                val c = bp[i]
                bp[i] = android.graphics.Color.rgb(((c shr 16 and 0xFF) * 0.45f + 230 * 0.55f).toInt(), ((c shr 8 and 0xFF) * 0.45f + 30 * 0.55f).toInt(), ((c and 0xFF) * 0.45f + 30 * 0.55f).toInt())
            }
            b.setPixels(bp, 0, w, 0, 0, w, h); b.asImageBitmap()
        }
        AlertDialog(
            onDismissRequest = { wordPlan = null; note = null },
            containerColor = SCream,
            title = { Text("Is the red area right?", color = SInk, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                    // 2.9 read-back: what Easel understood, before anything is painted
                    Text("Easel understood: " + io.github.xororz.localdream.data.EaselIntent.readBack(
                        if (erase) "Remove" else "Change", e.label, if (erase) (pl.under.ifBlank { "what is under it, or the background" }) else text),
                        fontSize = 13.sp, color = SInk, fontWeight = FontWeight.SemiBold)
                    Image(shown, "Selected area in red", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)))
                    Text(if (erase) "Easel will take out the ${e.label} and fill in what is behind it." else "Easel will repaint only the red area. Faces outside it stay exactly the same.", fontSize = 13.sp, color = SInkSoft)
                    if (!erase) OutlinedTextField(
                        value = text, onValueChange = { text = it }, minLines = 1, maxLines = 3,
                        label = { Text(if (e.asksFill) "What should be there instead?" else "Paint this") },
                        placeholder = { Text(if (e.asksFill) "plain t-shirt, bare shoulders, short hair…" else "red dress") },
                        colors = easelFieldColors(), modifier = Modifier.fillMaxWidth(),
                    )
                    if (inpaintModels.isEmpty() && !isXl) Text("No inpainting model installed, so the edges may change a little. Import one (for example Realistic Vision Inpainting) for cleaner edits.", fontSize = 12.sp, color = Color(0xFFC2410C))
                }
            },
            confirmButton = {
                Button(onClick = { val t = text.trim(); wordPlan = null; runWordPlan(pl, t) }, enabled = erase || text.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = STeal)) { Text(if (erase) "Remove it" else "Paint it") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { fixMask = pl.mask; fixPrefill = if (erase) "" else text; fixMsg = "Adjust the selection: tap or brush to add, then Repaint or Remove."; wordPlan = null; fixing = true }) { Text("Change area", color = STeal) }
                    TextButton(onClick = { wordPlan = null; note = null }) { Text("Cancel", color = SInkSoft) }
                }
            },
        )
    }
    if (showBg) result?.let { img ->
        var words by remember { mutableStateOf(prefs.getString("bg_words", "") ?: "") }
        ModalBottomSheet(onDismissRequest = { showBg = false }, containerColor = SCream) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
                Text("Background", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = SInk)
                Text("Easel finds the main subject and keeps it exactly as it is.", fontSize = 13.sp, color = SInkSoft)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    OutlinedButton(onClick = { showBg = false; background(img, "clear", 0, "") }) { Text("See-through", color = SInk) }
                    listOf("White" to android.graphics.Color.WHITE, "Black" to android.graphics.Color.BLACK, "Grey" to android.graphics.Color.rgb(128, 128, 128), "Green" to android.graphics.Color.rgb(0, 177, 64)).forEach { (n, c) ->
                        OutlinedButton(onClick = { showBg = false; background(img, "color", c, "") }) { Text(n, color = SInk) }
                    }
                }
                Text("New background from words", fontWeight = FontWeight.SemiBold, color = SInk)
                OutlinedTextField(value = words, onValueChange = { words = it }, minLines = 2, placeholder = { Text("sunny beach, palm trees, blue sky") }, colors = easelFieldColors(), modifier = Modifier.fillMaxWidth())
                Button(onClick = { prefs.edit().putString("bg_words", words).apply(); showBg = false; background(img, "new", 0, words.trim()) },
                    enabled = words.isNotBlank() && ready && !running, colors = ButtonDefaults.buttonColors(containerColor = STeal), modifier = Modifier.fillMaxWidth().height(50.dp)) {
                    Text("Paint new background", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    clothesFor?.let { a -> (result ?: source)?.let { pic ->
        EaselClothesLook(pic, backendUrl, a, onClose = { clothesFor = null }) { bmp, what -> clothesFor = null; record(bmp, null, true); note = "$what Same garment, nothing else changed." }
    } }
    if (showRepairPick) {
        val cur = EaselRepair.get(context)
        ModalBottomSheet(onDismissRequest = { showRepairPick = false }, containerColor = SCream) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState())) {
                Text("Repair model", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = SInk)
                Text("Used for Fix, Edit with words, Remove, Expand and new backgrounds. An inpainting model keeps the edges clean. Restyle, Detail and More like this always use the picture model.", fontSize = 13.sp, color = SInkSoft)
                @Composable fun opt(id: String, title: String, sub: String) {
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (cur == id) STeal.copy(alpha = 0.15f) else SCard)
                        .clickable { EaselRepair.set(context, id); showRepairPick = false }.padding(12.dp)) {
                        Text(title + if (cur == id) "  ✓" else "", fontWeight = FontWeight.SemiBold, color = SInk); Text(sub, fontSize = 12.sp, color = SInkSoft)
                    }
                }
                opt("auto", "Automatic", if (isXl) "For each edit: the model that fits the look of the picture (the home server looks at it) and the LoRA that fits your words" else if (inpaintModels.isEmpty()) "No inpainting model installed: uses the picture model" else "Best matching inpainting model")
                opt("same", "Same as picture model", if (isXl) "No model switch. Your own LoRA picks are used" else "No model switch, but edges can change")
                if (isXl) repo.models.filter { it.isDownloaded && it.id != modelId && !EaselModels.isInpaint(context, it.id) && runCatching { EaselModels.isSdxl(context, it.id) }.getOrDefault(false) }
                    .forEach { m -> opt(m.id, m.name, "Always use this model for edits") }
                inpaintModels.forEach { m -> opt(m.id, m.name, "Inpainting model") }
                if (inpaintModels.isEmpty() && !isXl) Text("Import an inpainting model in Models (for example Realistic Vision V6 Inpainting).", fontSize = 12.sp, color = Color(0xFFC2410C))
            }
        }
    }
    if (showStrength) {
        var v by remember { mutableFloatStateOf(if (editStrength > 0f) editStrength else 0.75f) }
        AlertDialog(
            onDismissRequest = { showStrength = false }, containerColor = SCream,
            title = { Text("How much repairs change", color = SInk) },
            text = {
                Column {
                    Text(if (editStrength < 0f) "Now: automatic" else "Now: ${(editStrength * 100).roundToInt()}%", color = SInkSoft, fontSize = 13.sp)
                    Text("${(v * 100).roundToInt()}% · " + when { v < 0.6f -> "a little"; v < 0.85f -> "medium"; else -> "redraw" }, color = SInk)
                    Slider(value = v, onValueChange = { v = it }, valueRange = 0.4f..1f)
                    Text("Inpainting models always repaint fully inside the area.", fontSize = 12.sp, color = SInkSoft)
                }
            },
            confirmButton = { TextButton(onClick = { editStrength = v; prefs.edit().putFloat("edit_strength", v).apply(); showStrength = false }) { Text("Use", color = STeal) } },
            dismissButton = { TextButton(onClick = { editStrength = -1f; prefs.edit().putFloat("edit_strength", -1f).apply(); showStrength = false }) { Text("Automatic", color = SInkSoft) } },
        )
    }
    Column(outer) {
        // ---- top bar
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
        ) {
            if (!embedded) {
                IconButton(onClick = { persist(); navController.popBackStack() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            } else Spacer(Modifier.width(8.dp))
            Image(painterResource(R.drawable.ic_launcher_foreground), null, modifier = Modifier.size(36.dp))
            Spacer(Modifier.width(10.dp))
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                    .then(if (onPickModel != null) Modifier.clickable { persist(); onPickModel() } else Modifier)
                    .padding(vertical = 2.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(remember(modelId) { io.github.xororz.localdream.data.EaselCards.model(context, modelId).shown }, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = SInk, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (onPickModel != null) Text("  Change ▾", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = STeal)
                }
                val status = when {
                    running -> if (batchLeft > 1) "Painting · $batchLeft left" else "Painting…"
                    ready && engineModelId != modelId -> "Repair model loaded · ${repo.models.firstOrNull { it.id == engineModelId }?.name ?: ""}"
                    ready -> "Ready · ${size.w}×${size.h}"
                    backendState is BackendService.BackendState.Error -> "Model failed to load"
                    else -> "Loading model…"
                }
                Text(status, fontSize = 12.sp, color = if (ready || running) STeal else SInkSoft)
            }
            if (embedded) trailing() else TextButton(onClick = { navController.navigate(Screen.History.route) }) { Text("Gallery") }
        }

        Column(
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
            // ---- canvas
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.fillMaxWidth().easelFrame(14.dp).aspectRatio(size.w / size.h.toFloat())
                    .background(Color(0xFFEEF2FB)),
            ) {
                val shown = if (running) (preview ?: result) else (result ?: if (mode != EaselMode.CREATE) source else null)
                if (shown != null) {
                    Image(
                        shown.asImageBitmap(), "Result, tap to view full screen", contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize().clickable(enabled = !running) { viewing = shown },
                    )
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Image(painterResource(R.drawable.ic_launcher_foreground), null, modifier = Modifier.size(96.dp))
                        Text(when (mode) {
                            EaselMode.CREATE -> "Your picture appears here"
                            EaselMode.EDIT -> "Open a photo from your phone, or paint a picture in Create.\nThen tell Easel what to change."
                            EaselMode.VIDEO -> ""
                        }, color = SInkSoft, fontSize = 14.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        if (mode == EaselMode.EDIT) EaselGoldButton("Open a photo", true, { picker.launch("image/*") }, Modifier.width(200.dp))
                        if (mode == EaselMode.EDIT) OutlinedButton(onClick = { onGoTab(EaselMode.CREATE) }, modifier = Modifier.width(200.dp)) { Text("Go to Create", color = SInk) }
                    }
                }
                if (wordsBusy && !running) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xCC1F1B16)).padding(12.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                        Text(note ?: "Working…", color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        TextButton(onClick = { stopEdits() }) { Text("Stop", color = Color.White) }
                    }
                }
                if (running) {
                    Column(
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xCC1F1B16)).padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                (if (progress > 0f) "${(progress * 100).roundToInt()}%" else if (engineOwner == io.github.xororz.localdream.service.EaselEngine.CLAUDE) "Waiting for Claude's job…" else "Starting…") +
                                    (note?.takeIf { mode == EaselMode.EDIT }?.let { " · $it" } ?: ""),
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                                color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { stopEdits() }) { Text("Stop", color = Color.White) }
                        }
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = Color(0xFF8FCDE3))
                    }
                }
            }
            if (result != null && !running) {
                val big = (result?.width ?: 0) > 1024
                fun doUpscale() {
                    val b = result ?: return
                    upscaling = true; error = null
                    scope.launch {
                        val up = io.github.xororz.localdream.service.EaselEngine.use(io.github.xororz.localdream.service.EaselEngine.STUDIO) { withContext(Dispatchers.IO) {
                            runCatching {
                                io.github.xororz.localdream.service.EaselTools.upscale(context, "http://" + BackgroundGenerationService.LOCAL_BACKEND_HOST, b)
                            }
                        } }
                        upscaling = false
                        up.onSuccess { record(it, resultSeed, img2img = true); note = "Upscaled to ${it.width}×${it.height}" }
                            .onFailure { error = "Upscale: ${it.message}" }
                    }
                }
                fun doSave() {
                    val b = result ?: return
                    scope.launch {
                        saveImage(context, b, onSuccess = {
                            scope.launch(Dispatchers.Main) { Toast.makeText(context, "Saved to your photos", Toast.LENGTH_SHORT).show() }
                        }, onError = { e ->
                            scope.launch(Dispatchers.Main) { Toast.makeText(context, "Save failed: $e", Toast.LENGTH_SHORT).show() }
                        })
                    }
                }
                if (mode == EaselMode.CREATE && result != null && rated !== result) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    Text("How did Auto do?", fontSize = 13.sp, color = SInkSoft, modifier = Modifier.weight(1f))
                    fun rate(d: Float) {
                        val L = io.github.xororz.localdream.data.EaselLearn
                        val subs = lastPlanSubjects.ifEmpty { io.github.xororz.localdream.data.EaselCards.read(prompt).keys.toList() }
                        L.boost(context, "model", subs, modelId, d)
                        LoraLibrary.selection(context).keys.forEach { L.boost(context, "lora", subs, it, d * 0.6f) }
                        rated = result
                        note = if (d > 0) "Thanks. Auto will lean toward this model and these LoRAs for prompts like this." else "Noted. Auto will try something else next time for prompts like this. Tap Change to pick a model yourself."
                    }
                    OutlinedButton(onClick = { rate(0.4f) }) { Text("👍", fontSize = 16.sp) }
                    OutlinedButton(onClick = { rate(-0.6f) }) { Text("👎", fontSize = 16.sp) }
                }
                when (mode) {
                    EaselMode.CREATE -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        if (io.github.xororz.localdream.data.EaselFlags.editOn) EaselGoldButton("Fix ▸", true, { source = result; editTool = "words"; onGoTab(EaselMode.EDIT) }, Modifier.weight(1f))
                        EaselWoodButton("Save", true, { doSave() }, Modifier.weight(if (io.github.xororz.localdream.data.EaselFlags.editOn) 0.8f else 1f))
                    }
                    EaselMode.EDIT -> {
                        val ok = ready && !upscaling
                        // ---- Undo / Redo (copies only; the original is never changed)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(onClick = { if (EaselShared.undo()) note = "Undone." }, enabled = fixStack.isNotEmpty()) { Text("↶ Undo", color = if (fixStack.isNotEmpty()) SInk else SInkSoft.copy(alpha = 0.5f)) }
                            OutlinedButton(onClick = { if (EaselShared.redo()) note = "Redone." }, enabled = redoStack.isNotEmpty()) { Text("↷ Redo", color = if (redoStack.isNotEmpty()) SInk else SInkSoft.copy(alpha = 0.5f)) }
                            Spacer(Modifier.weight(1f))
                            if (fixStack.isNotEmpty()) Text("${fixStack.size} step${if (fixStack.size == 1) "" else "s"} back", fontSize = 12.sp, color = SInkSoft)
                        }
                        // ---- Ask Easel: the main tool, right under the picture
                        if (editTool == "words") askBox()
                        if (isXl) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (poseInstalled) FilterChip(selected = poseOn, onClick = { poseOn = !poseOn; io.github.xororz.localdream.data.EaselPose.setOn(context, poseOn) }, label = { Text(if (poseOn) "Keep pose on" else "Keep pose off") })
                            else FilterChip(selected = false, enabled = poseBusy == null && !running, onClick = {
                                poseBusy = "Starting…"
                                scope.launch {
                                    val r = withContext(Dispatchers.IO) { runCatching { io.github.xororz.localdream.service.EaselImport.heavy.withLock { io.github.xororz.localdream.data.EaselPose.install(context) { m -> poseBusy = m } } } }
                                    poseInstalled = io.github.xororz.localdream.data.EaselPose.installed(context); poseBusy = null
                                    note = if (poseInstalled) "Pose control is ready. Edits of people now keep the body." else "Pose control did not install: ${r.exceptionOrNull()?.message}"
                                }
                            }, label = { Text(poseBusy ?: "Keep pose: get it (316 MB)") })
                            Text(if (poseInstalled) "Holds the body when clothes change (square 1024 size)" else "Holds the body when clothes change", fontSize = 12.sp, color = SInkSoft, modifier = Modifier.weight(1f))
                        }
                        Text("Edit tools", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = SInk)
                        EaselToolGrid(listOf(
                            EaselTool("Edit with words", "\"make her dress red\", \"change it to pants\", \"remove the man\"", ok, editTool == "words") { editTool = if (editTool == "words") null else "words" },
                            EaselTool("Restyle", "Repaint the whole picture in one of your styles", ok, editTool == "restyle") {
                                editTool = "restyle"; source = result ?: source
                                // an opened photo has no words of its own: the home server describes it, you can change the words
                                val pic = result ?: source
                                if (pictureForeign && pic != null && io.github.xororz.localdream.data.EaselHome.enabled(context)) {
                                    note = "The home server is describing the picture…"
                                    scope.launch {
                                        val d = withContext(Dispatchers.IO) { runCatching { io.github.xororz.localdream.data.EaselHome.describeScene(context, pic) }.getOrNull() }
                                        if (d != null) { prompt = d; note = "Described by the home server. Change the words if needed, pick a style, then press Restyle." }
                                        else note = "Describe the picture in your own words (home server: ${io.github.xororz.localdream.data.EaselHome.lastVision}), pick a style, then press Restyle."
                                    }
                                } else note = "Pick a style, then press Restyle."
                            },
                            EaselTool("Clothes look", "Color, pattern, material or your own logo on the same clothes", ok) { clothesFor = io.github.xororz.localdream.data.EaselCloth.Ask("", emptyList(), io.github.xororz.localdream.data.EaselCloth.Look(), "", "", false) },
                            EaselTool("Open a photo", "Edit a picture from your phone", !running) { picker.launch("image/*") },
                            EaselTool("Fix or remove", "Brush or tap a part, then repaint or remove it", ok) { fixMsg = null; fixPrefill = ""; fixing = true },
                            EaselTool("Fix face", "Repaint faces sharper, same person", ok) { result?.let { fixFaceTool(it) } },
                            EaselTool("Fix hands", "Brush over a bad hand, Easel redraws it", ok) {
                                fixPrefill = "natural hand, five fingers, detailed fingers"
                                fixMsg = "Rub over each bad hand (or tap it), then Repaint. Tip: tick a hands LoRA in LoRA for better hands. Hands are hit and miss; try again for another version."
                                fixing = true
                            },
                            EaselTool("Change pose", "Wave, arms up, hands on hips, sit… face stays the same", ok) { showRepose = true },
                            EaselTool("Move or resize", "Drag a person or thing to a new spot, pinch to resize", ok) { showMove = true },
                            EaselTool("Clear background people", "Removes everyone except the main person", ok) { result?.let { crowdTool(it) } },
                            EaselTool("Straighten", "Level a crooked photo and crop the edges", ok) { result?.let { straightenDeg = estimateTilt(it) ?: 0f } },
                            EaselTool(if (upscaling) "Upscaling…" else "Upscale ×4", if (big) "Already upscaled" else "Bigger and sharper", ok && !big) { doUpscale() },
                            EaselTool("Save", "Save to your photos", true) { doSave() },
                        ))
                        // ---- settings shared by every edit tool
                        Text("Fix settings", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = SInk)
                        val repairName = repo.models.firstOrNull { it.id == repairModelId() }?.name ?: "picture model"
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            FilterChip(selected = false, onClick = { onPickModel?.invoke() }, label = { Text("Picture model: ${model?.name ?: modelId} ▾", maxLines = 1, overflow = TextOverflow.Ellipsis) })
                            FilterChip(selected = repairModelId() != modelId, onClick = { showRepairPick = true }, label = { Text("Repair model: $repairName ▾", maxLines = 1, overflow = TextOverflow.Ellipsis) })
                            FilterChip(selected = loraCount > 0, onClick = { showLora = true }, label = { Text(if (loraCount > 0) "LoRA ($loraCount)" else "LoRA") })
                            FilterChip(selected = editStrength > 0f, onClick = { showStrength = true }, label = { Text(if (editStrength > 0f) "Repair strength ${(editStrength * 100).roundToInt()}%" else "Repair strength: auto") })
                            FilterChip(selected = false, onClick = { showTune = true }, label = { Text("Steps $steps · CFG ${"%.1f".format(cfg)}") })
                        }
                        val maker = EaselShared.madeBy.value
                        if (maker != null && maker != modelId && repo.models.any { it.id == maker && it.isDownloaded }) {
                            val mk = repo.models.first { it.id == maker }
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(SCard).padding(horizontal = 12.dp, vertical = 4.dp)) {
                                Text("This picture was made with ${mk.name}.", fontSize = 13.sp, color = SInk, modifier = Modifier.weight(1f))
                                TextButton(onClick = { io.github.xororz.localdream.ui.screens.EaselCurrent.set(context, maker) }) { Text("Use it", color = STeal) }
                            }
                        }
                        if (inpaintModels.isEmpty() && !isXl) Text("No inpainting model installed. Repairs work, but the area around them can change. Import one (for example Realistic Vision V6 Inpainting) in Models for clean edits.",
                            fontSize = 12.sp, color = Color(0xFFC2410C))
                    }
                    EaselMode.VIDEO -> {}
                }
            }
            if (mode == EaselMode.VIDEO && !running) {
                val pic = result ?: source
                Text("Make a video", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = SInk)
                EaselToolGrid(listOf(
                    EaselTool("Motion video (AI)", "2 s clip with real motion, from words or this picture", !videoBusy) { showMotion = true },
                    EaselTool("Living photo", "3D camera move through this picture", pic != null && ready && !videoBusy) { pic?.let { makeLivingPhoto(it) } },
                    EaselTool("Loop video", "Blend your last ${recent.size.coerceAtMost(12)} pictures into a loop", recent.size >= 2 && !videoBusy) { makeLoop() },
                    EaselTool("My videos", "Watch and share your videos", true) { showVideos = true },
                    EaselTool(if (pic == null) "Pick a picture" else "Other picture", "Animate a photo from your phone", true) { picker.launch("image/*") },
                ))
                if (videoBusy) Text(note ?: "Making video…", color = STeal, fontSize = 13.sp)
            }
            if (!(mode == EaselMode.EDIT && editTool == "words" && result != null && !running)) {
                error?.let { Text("Problem: $it", color = Color(0xFFB3261E), fontSize = 13.sp) }
                note?.let { Text(it, color = SInkSoft, fontSize = 12.sp) }
            }

            // ---- source image (img2img)
            val src = source
            if (src != null && mode == EaselMode.EDIT && editTool == "restyle") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(SCard).padding(12.dp),
                ) {
                    Image(src.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.size(64.dp).clip(RoundedCornerShape(10.dp)))
                    Column(Modifier.weight(1f)) {
                        Text(uiPiece?.let { "UI piece: ${it.first.name} (${it.second.name})" } ?: "Restyle settings", fontWeight = FontWeight.SemiBold, color = SInk)
                        Text("Repaints the whole picture. To change one part, use Fix or remove.", fontSize = 12.sp, color = SInkSoft)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                            listOf(Triple("Touch up", 0.3f, true), Triple("Restyle", 0.5f, true), Triple("Reimagine", 0.75f, false)).forEach { (label, v, mc) ->
                                FilterChip(
                                    selected = kotlin.math.abs(strength - v) < 0.03f,
                                    onClick = { strength = v; matchColors = mc; prefs.edit().putBoolean("match_colors", mc).apply() },
                                    label = { Text(label) },
                                )
                            }
                        }
                        Text(
                            when {
                                strength < 0.4f -> "Touch up: same picture, cleaner detail"
                                strength < 0.62f -> "Restyle: same people and layout, new look"
                                else -> "Reimagine: loose remake, things will move"
                            } + " · ${(strength * 100).roundToInt()}%",
                            fontSize = 12.sp, color = SInkSoft,
                        )
                        Slider(value = strength, onValueChange = { strength = it }, valueRange = 0.15f..0.95f)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Keep original colours", fontWeight = FontWeight.SemiBold, color = SInk, fontSize = 14.sp)
                                Text(if (matchColors) "Result keeps the photo's colours" else "Off: colours may change", fontSize = 12.sp, color = SInkSoft)
                            }
                            Switch(checked = matchColors, onCheckedChange = { matchColors = it; prefs.edit().putBoolean("match_colors", it).apply() })
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Keep parts", fontWeight = FontWeight.SemiBold, color = SInk, fontSize = 14.sp)
                                Text(if (keepMask != null) "Painted parts stay exactly the same" else "Paint what must not change", fontSize = 12.sp, color = SInkSoft)
                            }
                            TextButton(onClick = { keepEditing = true }) { Text(if (keepMask != null) "Edit" else "Paint") }
                            if (keepMask != null) TextButton(onClick = { keepMask = null }) { Text("Clear") }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Keep same face", fontWeight = FontWeight.SemiBold, color = SInk, fontSize = 14.sp)
                                Text(if (keepFace) "The face is protected; everything else changes" else "Off: the face may change too", fontSize = 12.sp, color = SInkSoft)
                            }
                            Switch(checked = keepFace, onCheckedChange = { keepFace = it })
                        }
                    }
                    IconButton(onClick = { source = null; uiPiece = null }) { Icon(Icons.Default.Close, contentDescription = "Remove picture") }
                }
            }

            if (mode == EaselMode.CREATE || (mode == EaselMode.EDIT && editTool == "restyle")) {
            // ---- prompt editor
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Describe it", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = SInk, modifier = Modifier.weight(1f))
                TextButton(onClick = { showHistory = true }) { Text("History") }
            }
            OutlinedTextField(
                value = prompt,
                onValueChange = { prompt = it },
                minLines = 3,
                maxLines = 10,
                placeholder = {
                    Text(
                        if (source != null) "Describe the WHOLE picture as you want it, e.g. \"four friends at a party, balloons, house wall, oil painting\". Not an instruction like \"make her dress red\"."
                        else "What should Easel paint? Main subject first, then style, light, details.",
                    )
                },
                shape = RoundedCornerShape(16.dp),
                colors = easelFieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )
            if (showAdvanced) Text("Leave out", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = SInk)
            if (showAdvanced) OutlinedTextField(
                value = negative,
                onValueChange = { negative = it },
                minLines = 3,
                maxLines = 8,
                shape = RoundedCornerShape(16.dp),
                colors = easelFieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )

            if (enhance && prompt.isNotBlank()) {
                val adds = remember(prompt, negative) { EaselStyles.guardAdds(prompt, negative) }
                if (adds.isNotEmpty()) {
                    Text(
                        "Enhance will also leave out: " + adds.joinToString(", "),
                        fontSize = 12.sp, color = SInkSoft,
                    )
                }
            }
            }

            // ---- options (Create: four main choices, the rest under Advanced; Edit > Restyle: what affects a restyle)
            if (mode == EaselMode.CREATE || (mode == EaselMode.EDIT && editTool == "restyle")) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (mode == EaselMode.CREATE) FilterChip(selected = auto, onClick = { auto = !auto; homePrefs.edit().putBoolean("auto", auto).apply() },
                        label = { Text(if (auto) "Auto: on" else "Auto: off") })
                    FilterChip(selected = activeStyle != null, onClick = { showStyles = true }, label = { Text(activeStyle?.let { "Style: $it" } ?: "Style") })
                    FilterChip(selected = false, enabled = !running, onClick = { askReset = true }, label = { Text("Reset page") })
                    if (mode == EaselMode.CREATE) FilterChip(selected = loraCount > 0, onClick = { showLora = true }, label = { Text(if (loraCount > 0) "LoRA ($loraCount)" else "LoRA") })
                    if (mode == EaselMode.CREATE) FilterChip(selected = false, onClick = { sizeIdx = (sizeIdx + 1) % SIZES.size; persist() }, label = { Text("${size.label} ${size.w}×${size.h}") })
                    if (mode == EaselMode.CREATE && isXl) Box {
                        val pl = io.github.xororz.localdream.data.EaselPose.presets.firstOrNull { it.id == posePreset }?.label
                        FilterChip(selected = pl != null, enabled = poseBusy == null && !running, onClick = {
                            if (poseInstalled) showPoses = true
                            else {
                                poseBusy = "Getting pose control…"
                                scope.launch {
                                    val r = withContext(Dispatchers.IO) { runCatching { io.github.xororz.localdream.service.EaselImport.heavy.withLock { io.github.xororz.localdream.data.EaselPose.install(context) { m -> poseBusy = m } } } }
                                    poseInstalled = io.github.xororz.localdream.data.EaselPose.installed(context); poseBusy = null
                                    if (poseInstalled) showPoses = true else note = "Pose control did not install: ${r.exceptionOrNull()?.message}"
                                }
                            }
                        }, label = { Text(poseBusy ?: if (!poseInstalled) "Pose guide: get it (316 MB)" else if (pl != null) "Pose: $pl" else "Pose guide") })
                        DropdownMenu(expanded = showPoses, onDismissRequest = { showPoses = false }) {
                            DropdownMenuItem(text = { Text("No pose guide") }, onClick = { posePreset = ""; prefs.edit().putString("pose_preset", "").apply(); showPoses = false })
                            io.github.xororz.localdream.data.EaselPose.presets.forEach { pr ->
                                DropdownMenuItem(text = { Text(pr.label) }, onClick = {
                                    posePreset = pr.id; prefs.edit().putString("pose_preset", pr.id).apply(); showPoses = false
                                    if (size.w != 1024 || size.h != 1024) { sizeIdx = 0; persist(); note = "Pose guide: switched to the square size (the guide needs 1024×1024)." }
                                })
                            }
                        }
                    }
                    if (mode == EaselMode.CREATE && isXl) Box {
                        val A = io.github.xororz.localdream.data.EaselAdapters
                        val ll = A.kind(layoutKind)?.label?.takeIf { layoutPic != null }
                        FilterChip(selected = ll != null, enabled = layoutBusy == null && !running, onClick = { showLayouts = true },
                            label = { Text(layoutBusy ?: if (ll != null) "Layout: $ll" else "Layout guide") })
                        DropdownMenu(expanded = showLayouts, onDismissRequest = { showLayouts = false }) {
                            DropdownMenuItem(text = { Text("No layout guide") }, onClick = { layoutKind = ""; layoutPic = null; showLayouts = false })
                            A.kinds.forEach { k ->
                                val inst = A.installed(context, k.id)
                                DropdownMenuItem(
                                    text = { Column { Text(k.label + (if (inst) "" else " (get it: 316 MB)")); Text(k.what, fontSize = 12.sp, color = SInkSoft) } },
                                    onClick = {
                                        showLayouts = false; layoutWant = k.id
                                        if (inst) layoutPicker.launch("image/*")
                                        else {
                                            layoutBusy = "Getting ${k.label.lowercase()} control…"
                                            scope.launch {
                                                val r = withContext(Dispatchers.IO) { runCatching { io.github.xororz.localdream.service.EaselImport.heavy.withLock { A.install(context, k.id) { m -> layoutBusy = m } } } }
                                                layoutBusy = null
                                                if (A.installed(context, k.id)) { note = "${k.label} control is ready. Now pick the picture to follow."; layoutPicker.launch("image/*") }
                                                else note = "${k.label} control did not install: ${r.exceptionOrNull()?.message}"
                                            }
                                        }
                                    })
                            }
                        }
                    }
                    FilterChip(selected = showAdvanced, onClick = { showAdvanced = !showAdvanced }, label = { Text(if (showAdvanced) "Advanced ▴" else "Advanced ▾") })
                }
                if (showAdvanced) {
                    Text("Advanced", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = SInkSoft)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilterChip(selected = false, onClick = { showTune = true }, label = { Text("Steps, CFG, seed · $steps steps") })
                        FilterChip(selected = enhance, onClick = { enhance = !enhance; EaselStyles.setEnhance(context, enhance) }, label = { Text(if (enhance) "Enhance on" else "Enhance off") })
                        FilterChip(selected = faceFix, onClick = { faceFix = !faceFix; prefs.edit().putBoolean("face_fix", faceFix).apply() }, label = { Text(if (faceFix) "Face fix on" else "Face fix") })
                        FilterChip(selected = fastDecode, onClick = { fastDecode = !fastDecode; io.github.xororz.localdream.service.EaselSdxlImport.setFastDecode(context, fastDecode) }, label = { Text(if (fastDecode) "Fast finish on" else "Fast finish") })
                        FilterChip(selected = fastEncode, onClick = { fastEncode = !fastEncode; io.github.xororz.localdream.service.EaselSdxlImport.setFastEncode(context, fastEncode) }, label = { Text(if (fastEncode) "Fast start on" else "Fast start") })
                        FilterChip(selected = removeUnder, onClick = { removeUnder = !removeUnder; context.getSharedPreferences("easel_home", android.content.Context.MODE_PRIVATE).edit().putBoolean("remove_under", removeUnder).apply() },
                            label = { Text(if (removeUnder) "Remove: paint what's under" else "Remove: always erase") })
                FilterChip(
                        selected = fast && hasLcm,
                        onClick = {
                            if (!hasLcm) Toast.makeText(context, "Fast needs the LCM LoRA. Ask Claude to install it, or add a LoRA with \"lcm\" in its name.", Toast.LENGTH_LONG).show()
                            else { fast = !fast; prefs.edit().putBoolean("fast", fast).apply() }
                        },
                        label = { Text(if (fast && hasLcm) "Fast (6 steps)" else "Fast") },
                    )
                        if (mode == EaselMode.CREATE) FilterChip(selected = false, onClick = { showGallery = true }, label = { Text("Style gallery") })
                    }
                    if (mode == EaselMode.CREATE) {
                        Text("Game and app art", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = SInkSoft)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            FilterChip(selected = uiPiece != null, onClick = { showUiSheet = true }, label = { Text(uiPiece?.let { "UI: ${it.first.name}" } ?: "UI piece") })
                            FilterChip(selected = showKit, onClick = { showKit = true }, label = { Text("UI kit") })
                            FilterChip(selected = false, onClick = { showChar = true }, label = { Text("Character sheet") })
                        }
                    }
                }
            }

            // 1.110: the session row is hidden unless the user opens it (all pictures are in the Gallery)
            if (recent.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("This session (${recent.size})", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = SInk, modifier = Modifier.weight(1f))
                    TextButton(onClick = { showSession = !showSession; prefs.edit().putBoolean("show_session", showSession).apply() }) { Text(if (showSession) "Hide" else "Show") }
                }
                if (showSession) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    recent.forEach { b ->
                        Image(
                            b.asImageBitmap(), null, contentScale = ContentScale.Crop,
                            modifier = Modifier.size(84.dp).clip(RoundedCornerShape(12.dp)).clickable { result = b },
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        // ---- fixed action bar: Paint in Create, Restyle in Edit > Restyle, none elsewhere
        if (mode == EaselMode.CREATE || (mode == EaselMode.EDIT && editTool == "restyle")) Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth().background(Color(0xFFFFFFFF)).border(1.dp, SLine).padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            val canPaint = !running && prompt.isNotBlank() && model != null
            if (mode == EaselMode.CREATE) {
                EaselGoldButton(if (running) "Painting…" else if (auto && uiPiece == null) "Paint (Auto)" else "Paint", canPaint, { paintAuto(1) }, Modifier.weight(1f).height(54.dp))
                EaselWoodButton("Paint 4", canPaint, { paintAuto(4) }, Modifier.width(118.dp).height(54.dp))
            } else {
                EaselGoldButton(if (running) "Restyling…" else "Restyle", canPaint && (result ?: source) != null,
                    { source = result ?: source; generate(1) }, Modifier.weight(1f).height(54.dp))
            }
        }
    }

    if (showLora) {
        LoraDialog(onDismiss = {
            showLora = false
            loraCount = LoraLibrary.selection(context).size
            enhance = EaselStyles.enhance(context)
            activeStyle = EaselStyles.active(context)
        }, modelId = modelId, isSdxl = isXl)
    }
    if (askReset) AlertDialog(
        onDismissRequest = { askReset = false },
        title = { Text("Reset page?") },
        text = { Text("Clears the picture, the prompt, the session row, undo, the layout and pose guides, and the notes. Your model, settings, styles and Gallery stay as they are.") },
        confirmButton = { TextButton(onClick = {
            askReset = false
            result = null; source = null; EaselShared.madeBy.value = null
            EaselShared.undo.clear(); EaselShared.redo.clear(); recent.clear()
            prompt = ""; note = null; error = null; uiPiece = null; autoPlan = null; wordPlan = null
            layoutKind = ""; layoutPic = null; posePreset = ""; prefs.edit().putString("pose_preset", "").apply()
            persist()
        }) { Text("Reset") } },
        dismissButton = { TextButton(onClick = { askReset = false }) { Text("Cancel") } },
    )
    if (showStyles) {
        val names = remember { EaselStyles.names(context) }
        AlertDialog(
            onDismissRequest = { showStyles = false },
            title = { Text("Style") },
            text = {
                Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {   // 2.34: long lists were cut off
                    (listOf<String?>(null) + names).forEach { n ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable {
                                activeStyle = n; EaselStyles.setActive(context, n); showStyles = false
                                // 1.109: a style with saved settings also loads its model, LoRAs, steps, CFG, scheduler and size
                                val st = n?.let { EaselStyles.get(context, it) }
                                if (st != null && st.has("steps")) {
                                    st.optJSONArray("loras")?.let { a ->
                                        val m = LinkedHashMap<String, Float>()
                                        for (i in 0 until a.length()) a.optJSONObject(i)?.let { o -> m[o.optString("name")] = o.optDouble("weight", 0.8).toFloat() }
                                        LoraLibrary.saveSelection(context, m); loraCount = m.size
                                        homePrefs.edit().putBoolean("loras_by_user", true).apply()
                                    }
                                    val target = st.optString("model").takeIf { id -> id.isNotBlank() && repo.models.any { it.id == id && it.isDownloaded } } ?: modelId
                                    val w = st.optInt("width", 0); val h = st.optInt("height", 0)
                                    val si = XL_SIZES.indexOfFirst { it.w == w && it.h == h }.takeIf { it >= 0 } ?: SIZES.indexOfFirst { it.w == w && it.h == h }.takeIf { it >= 0 } ?: sizeIdx
                                    if (target == modelId) {
                                        steps = st.optInt("steps", steps); cfg = st.optDouble("cfg", cfg.toDouble()).toFloat()
                                        scheduler = st.optString("scheduler").ifBlank { scheduler }; sizeIdx = si
                                        st.optString("negative_base").takeIf { it.isNotBlank() }?.let { negative = it }
                                        persist()
                                    } else {
                                        context.getSharedPreferences("easel_studio_$target", android.content.Context.MODE_PRIVATE).edit()
                                            .putString("prompt", prompt).putInt("steps", st.optInt("steps", steps)).putFloat("cfg", st.optDouble("cfg", cfg.toDouble()).toFloat())
                                            .putString("scheduler", st.optString("scheduler").ifBlank { scheduler }).putInt("size", si)
                                            .apply { st.optString("negative_base").takeIf { it.isNotBlank() }?.let { putString("negative", it) } }.apply()
                                        homePrefs.edit().putInt("handoff_count", 0).apply()
                                        EaselHandoff.set(target, prompt)
                                        EaselCurrent.set(context, target)
                                    }
                                }
                            }.padding(vertical = 12.dp),
                        ) {
                            Text(n ?: "No style", modifier = Modifier.weight(1f), fontWeight = if (activeStyle == n) FontWeight.Bold else FontWeight.Normal)
                        }
                    }
                    if (names.isEmpty()) Text("No styles yet. Save your settings below, or ask Claude.", fontSize = 13.sp, color = SInkSoft)
                    // 1.109: save what is set now as a style
                    androidx.compose.material3.HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Text("Save these settings as a style", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    val selNow = remember { LoraLibrary.selection(context) }
                    Text("Saves: model ${model?.name ?: modelId}, ${selNow.size} LoRA(s)${if (selNow.isNotEmpty()) " (" + selNow.entries.joinToString { "${it.key} ${"%.2f".format(it.value)}" } + ")" else ""}, " +
                        "$steps steps, CFG ${"%.1f".format(cfg)}, $scheduler, ${size.w}×${size.h}, your negative words.", fontSize = 12.sp, color = SInkSoft)
                    var newName by remember { mutableStateOf("") }
                    var words by remember { mutableStateOf("") }
                    OutlinedTextField(value = newName, onValueChange = { newName = it }, label = { Text("Style name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = words, onValueChange = { words = it }, label = { Text("Style words added to every prompt (optional)") }, modifier = Modifier.fillMaxWidth())
                    val clash = newName.isNotBlank() && names.any { it.equals(newName.trim(), true) }
                    if (clash) Text("A style with this name exists. Save replaces it.", fontSize = 12.sp, color = SInkSoft)
                    TextButton(enabled = newName.isNotBlank(), onClick = {
                        val loras = org.json.JSONArray()
                        selNow.forEach { (n, w) -> loras.put(org.json.JSONObject().put("name", n).put("weight", w.toDouble())) }
                        val nm = names.firstOrNull { it.equals(newName.trim(), true) } ?: newName.trim()
                        EaselStyles.save(context, nm, org.json.JSONObject().put("model", modelId).put("loras", loras)
                            .put("steps", steps).put("cfg", cfg.toDouble()).put("scheduler", scheduler).put("width", size.w).put("height", size.h)
                            .put("negative_base", negative).put("suffix", words.trim())
                            .put("notes", "Saved in Easel from Create settings"))
                        activeStyle = nm; EaselStyles.setActive(context, nm); showStyles = false
                        note = "Style \"$nm\" saved and turned on."
                    }) { Text(if (clash) "Replace style" else "Save style") }
                }
            },
            confirmButton = { TextButton(onClick = { showStyles = false }) { Text("Close") } },
        )
    }
    if (showTune) {
        ModalBottomSheet(onDismissRequest = { showTune = false; persist() }, containerColor = SCream) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Tune", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = SInk)
                Text("Steps: $steps (more = finer, slower)", color = SInk)
                Slider(value = steps.toFloat(), onValueChange = { steps = it.roundToInt() }, valueRange = 4f..50f)
                Text("Prompt strength (CFG): ${"%.1f".format(cfg)}", color = SInk)
                Slider(value = cfg, onValueChange = { cfg = (it * 2).roundToInt() / 2f }, valueRange = 1f..15f)
                Text("Sampler", color = SInk)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SCHEDULERS.forEach { s -> FilterChip(selected = scheduler == s, onClick = { scheduler = s }, label = { Text(s) }) }
                }
                OutlinedTextField(
                    value = seedText,
                    onValueChange = { v -> seedText = v.filter { it.isDigit() } },
                    label = { Text("Seed (empty = random)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}


@Composable
internal fun easelFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedContainerColor = SCard, unfocusedContainerColor = SCard, disabledContainerColor = SCard,
    focusedTextColor = SInk, unfocusedTextColor = SInk, disabledTextColor = SInkSoft,
    focusedPlaceholderColor = SInkSoft, unfocusedPlaceholderColor = SInkSoft,
    focusedLabelColor = STeal, unfocusedLabelColor = SInkSoft,
    focusedBorderColor = STeal, unfocusedBorderColor = Color(0xFF94A3B8),
    cursorColor = STeal,
)


/** One tool tile in the Edit and Video tabs. */
data class EaselTool(val name: String, val desc: String, val enabled: Boolean, val selected: Boolean = false, val onClick: () -> Unit)

@Composable
fun EaselToolGrid(tools: List<EaselTool>) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        tools.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                row.forEach { t ->
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                            .background(if (t.selected) Color(0xFFE8EEFF) else Color.White)
                            .border(if (t.selected) 2.dp else 1.dp, if (t.selected) Color(0xFF1D3FBF) else Color(0xFFE2E8F0), RoundedCornerShape(14.dp))
                            .clickable(enabled = t.enabled) { t.onClick() }.padding(12.dp),
                    ) {
                        Text(t.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = if (t.enabled) Color(0xFF121826) else Color(0x661A1410))
                        Text(t.desc, fontSize = 12.sp, lineHeight = 15.sp, color = if (t.enabled) Color(0xFF4B5565) else Color(0x554A3F35))
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}
