package io.github.xororz.localdream.ui.screens

import android.graphics.BitmapFactory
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Link
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import io.github.xororz.localdream.data.EaselStyles
import io.github.xororz.localdream.data.LoraLibrary
import io.github.xororz.localdream.data.ModelRepository
import io.github.xororz.localdream.navigation.Screen
import io.github.xororz.localdream.service.EaselImport
import io.github.xororz.localdream.service.EaselTools
import io.github.xororz.localdream.service.RelayBridgeService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Easel palette (from the approved mockups).
private val Cream = Color(0xFFF6F8FC)
private val Ink = Color(0xFF121826)
private val InkSoft = Color(0xFF4B5565)
private val Line = Color(0xFFE2E8F0)
private val Teal = Color(0xFF1D3FBF)
private val TealDark = Color(0xFF142E8F)
private val TealTint = Color(0xFFE8EEFF)
private val Card = Color(0xFFFFFFFF)
private val Chip = Color(0xFFEEF2FB)
private val OkTint = Color(0xFFE2F1E8)
private val Ok = Color(0xFF2E7D4F)
private val OkText = Color(0xFF1B5E3A)

/** Easel start screen: Create, Library and Claude tabs; Gallery opens history. */
private const val WHATS_NEW_VERSION = "1.87"
private val WHATS_NEW = listOf(
    "New in 1.87" to "When the home server is busy with other work: Easel now waits at most 2 minutes for the language model and 90 seconds for the vision model. After one such miss it skips the home server for 15 minutes and uses the phone, with a message. Then it tries the home server again.",
    "New in 1.86" to "Stories, two people in one picture: after the scene is painted, each person is painted again on their own with their own looks, with the pose held, so the looks do not mix. This adds about 4 minutes per person. To turn it off: Stories, Settings, \"Paint each person on their own\".",
    "New in 1.85" to "Story pictures now show what you see: the other characters and the place. Your own character is painted only when nobody else is in view. Before, your character went first in almost every picture. To change it: Stories, Settings, \"My own character in pictures\".",
    "New in 1.84" to "Opening Easel or Stories no longer wakes the home server. The server is only used, and its models only held in memory, when a job really needs it (a story turn, an edit).",
    "New in 1.83" to "The home server is now the default for Easel and Stories. The phone's own language model is used only when the home server is not detected, and then a message says so. Opening Easel or Stories wakes the home server, and a keeper on the home computer holds the models in memory for 20 minutes after each use.",
    "New in 1.82" to "From a test on the home server: the picture sent to the vision model is now smaller (640, was 896), which saves about 16 seconds per edit with areas just as good. Two planner fixes: a bikini takes the whole body area, and a bare phrase like \"rainbow sundress\" is read as new clothes.",
    "New in 1.81" to "With the home server on, the language model now decides if an edit is about clothing and which part of the body the new clothing covers. So any clothing word works. The fixed word list is only used when the home server is off.",
    "New in 1.80" to "Edit knows more clothing words (sundress, ballgown, miniskirt, raincoat and others), so the whole garment area is taken. Claude can now run a speed test on the phone: one picture step with different processor and graphics chip settings, to find a faster setup.",
    "New in 1.79" to "A change to another kind of clothing (trousers to a gown) now repaints the whole outfit below the face, strongly, with the pose held. Before, the old shapes were only recolored. The edit note now says what the engine did with the pose.",
    "New in 1.78" to "Pose control: fixed the engine error (\"3\") on an edit with Keep pose on. The pose graph now uses the model's own weights file.",
    "New in 1.77" to "Stories: the progress bar at the top no longer covers the first story, world or lines of text.",
    "New in 1.76" to "Pose control now works with any SDXL model: the engine makes the pose graph from the model itself. \"Give her a gown\" is read as a change of clothes, not as a new object. A picture made in Easel keeps its own model for edits; only a photo opened from the phone gets a model by its look.",
    "New in 1.75" to "Pose control for SDXL edits (first test build). Edit screen: tap \"Keep pose: get it\" (316 MB, one time). Then an edit of a person holds the head, limbs and proportions while the clothes change. Works on square 1024 pictures, with models Easel imported.",
    "New in 1.74" to "Story pictures: tap a picture to see the time each stage took. With two people in view, the place and the objects now go first in the picture words, so they are not dropped.",
    "New in 1.73" to "Stories with the home server: the writer now gets the whole world text (long worlds were cut short before) and the role of each world character (it was never sent). The story AI also makes a short list of facts that must hold, such as a character who cannot speak, and gets it on every turn.",
    "New in 1.72" to "Edit now picks its own model and LoRA. The home server looks at the picture (photo, painting, anime, pixel) and Easel uses the model with that look, plus a LoRA when your words name its subject. The Done line says what was used. To change this: Edit, Repair model.",
    "New in 1.71" to "Edit: pinch with two fingers to zoom in on the picture when you paint or tap an area (also + and − buttons); the brush gets finer as you zoom. Selections are filled in, with no dots or holes. A clothing edit now takes the whole garment, not only straps or a belt.",
    "New in 1.70" to "Edit fixes from tests on 1.69: clothing edits now change the whole garment (before, only straps and small parts changed); after a thing is removed, the spot gets a gentle repaint so no blur is left.",
    "New in 1.69" to "Edit fixes from tests: adding a thing now asks for a spot at the size of the new object; night, sunset, winter, fog and storm shift the colors first and repaint gently, so faces stay the same; removing a thing clears a slightly bigger area, so thin parts go too.",
    "New in 1.68" to "Claude tab: see the job Claude is running now (what, which model, how long), cancel it, see how many jobs wait in line and cancel them, and see the jobs finished since Easel was opened.",
    "New in 1.67" to "Edits with several colors, a pattern or a new material (red and teal, rainbow, leather, chainmail, lace) first take the old color out of the area, so it does not leak into the new look.",
    "New in 1.66" to "Color changes now work: the area is tinted to the new color before the repaint, so a green tunic asked to be red comes out red.",
    "New in 1.65" to "Claude can now run the real edit pipeline through the link (edit_with_words), to test edits end to end before a build reaches you.",
    "New in 1.64" to "Easel\u2019s editor now always uses the home server when it is on: it plans the edit and finds the thing by sight, even when the phone has no language model of its own. The Done line says who planned and who found it.",
    "New in 1.63" to "Edit fixes. A change of clothes (remove her pants, give her shorts) is now one edit of that body area, not an erase plus a repaint of the whole body. Clothing edits keep the body scale. Easel never repaints with an empty prompt; it asks what should be there. On SDXL models the Edit and Create screens now work at 1024, so edits are sharper.",
    "New in 1.62" to "The image editor is back: the Fix tab is now Edit, and Open a photo loads any picture from your phone. Edit with words now sends your instruction to the home server first (make the dress red, change it to pants); it reads it and finds the thing by sight. Stories: the story edits its own pictures. When the story stays in one place, only what changed is repainted, and the Edit with words button is gone from the viewer. Fast finish: a small fast decoder for the last step of each picture (on in Stories, a chip in Easel).",
    "New in 1.61" to "Faster LoRAs: a LoRA set is computed on several CPU cores, and the last 2 sets are saved so they apply in seconds the next time. Edit with words in Stories now repaints small things close up, so they come out sharp. Civitai API key: add it in Stories Settings to download files that need a login. Character pictures you added now change with the story: when a character gets new clothes or a wound, their picture is edited to match, for that story only.",
    "New in 1.60" to "SDXL only. Stories paints with SDXL models and SDXL LoRAs (trigger words included), and Fix faces now works on SDXL: small or far-away faces are repainted. The SD 1.5 settings are gone from Stories. Storage has one button that removes everything made for SD 1.5: models, LoRAs, ControlNets and embeddings.",
    "New in 1.59" to "Edit with words. In Stories, open a picture and tap Edit with words: say what to change (make her coat red, remove the car, add a lantern, make it night). The home server reads the instruction and, with its vision model, finds the thing; the phone erases or repaints only that part. In Easel, Edit with words now asks the home server when it cannot find the thing itself.",
    "New in 1.58" to "Home server now works on home Wi-Fi: Easel asks Android for local network access (Android 17 blocked it). Clearer error text, and the Story AI list is no longer squeezed.",
    "New in 1.57" to "Home server: two addresses (home Wi-Fi and away). Stories uses whichever one answers, so you never retype it. Paste the setup text once and the boxes fill themselves.",
    "New in 1.56" to "Home server: Stories Settings now has a Home server box. Point it at your own computer (llama.cpp or any OpenAI-style server, over home Wi-Fi or Tailscale) and the story writer and the Easel helpers run there, with the phone model as the fallback. Bigger, smarter, free.",
    "New in 1.55" to "No content limits in Easel Stories. The Big (7B) and Smart (3B) story AIs are now unrestricted builds (download them again in Settings; the old standard ones can be deleted in Storage). The writer prompt no longer holds back adult scenes, imported worlds no longer get a general-audience rule, and Add fully clothed is off by default. All of it stays editable. Only two child-safety rules are fixed.",
    "New in 1.54" to "SDXL LoRAs: SDXL, Pony and Illustrious LoRAs now work on SDXL models (Easel mixes them into a working copy; first use of a model takes a minute). Easel Stories comic view (📖 in the story bar): pages of panels with captions, speech bubbles and moving pictures, and a comic PDF.",
    "New in 1.53" to "Storage: one button removes all SD 1.5 models (LoRAs and ControlNets stay).",
    "New in 1.52" to "Character pictures in Stories now stay your exact picture: only a thin band around the outline is repainted to blend it in (Settings > Character pictures > Blend).",
    "New in 1.51" to "Easel Stories image to image: same place keeps the same look (next picture starts from the last one), picture viewer has Touch up, Restyle, Reimagine and Start from my picture. SDXL wide and tall image to image no longer squashes the picture. In Easel, image to image is Edit > pick a picture > Restyle.",
    "New in 1.50" to "Easel Stories: living pictures (people breathe and sway, the camera drifts, snow, rain, embers, mist, fireflies and dust from the scene). Character pictures: add your own picture of a character or creature (character sheet or world editor); Easel cuts it out and puts it into scenes where that character is the focus. Optional SDXL face fix in Stories Settings.",
    "New in 1.47" to "Import SDXL models from Civitai or anywhere: pick the .safetensors file in Import (or the watch folder), or ask Claude. Easel converts it on the phone (about 10 to 20 minutes, needs one ready-made SDXL model installed as a template). Pick fast versions (DMD2, Lightning, Hyper, Turbo).",
    "New in 1.46" to "SDXL runs on the CPU. Stories Auto uses SDXL first (Settings > Auto picture engine). Stories adds \"fully clothed\" to pictures that are not sexual, because some SDXL models paint nudity unasked (Settings > Safety words).",
    "New in 1.44" to "Stories face fix now works like Easel's: sharper crop, face-only prompt, repaints only the face, and finds broken faces by finding the person. SDXL pictures keep the wide or tall shape you ask for.",
    "New in 1.43" to "Stories Settings > Safety words: choose when they are added (sexual pictures only, every picture, or never), edit the words, add your own trigger words, and turn the girl/boy swap on or off.",
    "New in 1.42" to "Storage screen (Models tab, Storage button): see what uses space and delete it. SDXL models: Claude can install ready-made SDXL packages; they run on CPU/GPU at 1024 px (no LoRAs).",
    "New in 1.29" to "Easel Stories looks like a chat app now and has the full Infinite Worlds feature set: success or fail, place and time, secrets, tracked items, events, skills, a character sheet with portraits, story summary, AI world builder, picture options, story copies, PDF and world sharing.",
    "New in 1.28" to "Easel Stories: a new app icon on your home screen. Play any story; the on-phone storyteller writes it and Easel paints every scene by itself (no picture prompts to write). Characters keep their looks.",
    "New in 1.27" to "Guide cut-outs follow the guide line exactly by default (no grey rim).",
    "New in 1.26" to "Claude's game art can be cut out along its own guide drawing: exact shapes, nothing lost, nothing extra.",
    "New in 1.23" to "ControlNet uses much less memory (its 8-bit weights stay 8-bit on the GPU), so Android no longer closes Easel when ControlNet starts.",
    "New in 1.22" to "Claude jobs can no longer hang: if the engine or Easel stops mid-job, the job ends with an error and the reason Android gave.",
    "New in 1.21" to "Fixed a hidden old engine process that could hold the engine port, so new settings (like ControlNet) were ignored or jobs hung.",
    "New in 1.20" to "For Claude's game art: ControlNet installs from the link, drawn line guides keep their exact shape, sprite sheets can cut out and crop each picture, cut-outs lose the white halo, and fake signatures in corners can be removed.",
    "New in 1.19" to "Fixed \"Easel keeps stopping\" when the Claude link ran for many hours in the background. If Easel ever crashes, the Claude tab now shows the reason with a Copy button.",
    "New in 1.18" to "Face fix only describes a face now (no more bodies painted inside faces), sharpens small faces with the upscaler first, and changes the face more gently.",
    "New in 1.17" to "Face fix blends in: only an oval around the face is repainted, its colours are matched to the picture, and it fades out before the edge, so no more pasted-on look or straight seams.",
    "New in 1.16" to "Better faces on full-body people: Auto paints them tall (512×768), and Face fix now repaints the head even when the face came out too broken to recognise.",
    "New in 1.15" to "Auto switches models properly: pictures of people are realistic unless you say painting, anime or 2.5D; the loaded model no longer wins ties; the helper never adds look words like \"painting\".",
    "New in 1.14" to "Auto now gives the look you ask for the most weight: say realistic, photo, anime or painting and it picks a model made for that look.",
    "New in 1.13" to "Easel now does what the phone does best: it makes pictures, and the Fix tab repairs spots on them (Fix or remove, Fix face, Fix hands, Ask Easel for spot changes, Upscale). Video, Restyle, photo editing, Background, Expand, Detail ×2 and Keep layout were removed. Models > Add-ons can delete their downloads to free space.",
    "New in 1.12" to "One prompt box in Create: type, tap Paint. The Auto plan lets you change the model and LoRAs, and Easel learns from your changes and from 👍 / 👎 under each picture. Ask Easel lives in Edit for changes to a picture. Claude installs without asking (Claude tab). Clean-up embeddings. Fixed the false \"GPU failed\" error when the engine was still starting.",
    "New in 1.11" to "Smart helper for Ask Easel (2.4 GB, much better plans; get it from the Ask Easel box). Your own subjects in Auto cards (Card > New subject). Claude can now read and write cards over the link, so new models and LoRAs get set up for you. Auto adds the hands LoRA for pictures of people.",
    "New in 1.10" to "Ask Easel: type what you want in plain English (\"make her shirt a bikini and put her on a beach at sunset\"). Easel shows a plan of steps; check it, change the words, then Go. Works offline. The optional language helper (875 MB) understands harder requests.",
    "New in 1.9" to "Edit with words sits right under the picture, shows the area in red before it paints, and keeps faces the same. Undo and Redo in Edit. Repairs use an inpainting model when you have one. New tools: Fix face, Fix hands, Background. Auto picks the model, LoRAs and settings for you (Create > Advanced). Models no longer show an example picture.",
    "Your own image studio" to "Paint pictures from words with your own models and LoRAs. Everything runs on this phone, offline.",
    "Fix any spot" to "Brush or tap a part of the picture, say what should be there, and Easel repaints only that part. Remove takes things out cleanly.",
    "Edit with words" to "Type \"make her dress red\" or \"remove the man on the right\" under a finished picture.",
    "Make it better" to "Upscale ×4, Detail ×2, More like this, Expand past the edges, and Describe it, all in More tools.",
    "Control" to "Keep the shapes of a picture or sketch and paint a new style over them (install Canny in Control).",
    "Kits and characters" to "UI kits for apps and games, and character sheets with the same person in many poses.",
    "Claude works with you" to "Connect in the Claude tab and Claude can paint and fix pictures here. Your jobs and Claude's jobs wait in line.",
)

@Composable
fun EaselHomeScreen(navController: NavController) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    // ---- What's new (once per version)
    val ctxNews = LocalContext.current
    val homePrefs = remember { ctxNews.getSharedPreferences("easel_home", android.content.Context.MODE_PRIVATE) }
    var showNews by remember { mutableStateOf(homePrefs.getString("seen_news", null) != WHATS_NEW_VERSION) }
    if (showNews) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = {},
            containerColor = Color.White,
            title = { Text("Easel $WHATS_NEW_VERSION", fontWeight = FontWeight.Bold, color = Ink) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    WHATS_NEW.forEach { (head, body) ->
                        Text(head, fontWeight = FontWeight.SemiBold, color = Ink, fontSize = 15.sp)
                        Text(body, color = InkSoft, fontSize = 13.sp)
                    }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    homePrefs.edit().putString("seen_news", WHATS_NEW_VERSION).apply(); showNews = false
                }) { Text("Let's paint", color = Teal, fontWeight = FontWeight.Bold) }
            },
        )
    }
    // Requests from Claude (model installs) also show here, in case notifications are off.
    val claudeAsk by RelayBridgeService.ask.collectAsState()
    claudeAsk?.let { a ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = {},
            title = { Text(a.title) },
            text = { Text(a.text) },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { RelayBridgeService.answer(a.rid, true) }) { Text("Install") } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { RelayBridgeService.answer(a.rid, false) }) { Text("No") } },
        )
    }
    val ctx = LocalContext.current
    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) notifPerm.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }
    Scaffold(
        containerColor = Cream,
        bottomBar = {
            NavigationBar(containerColor = Color(0xFFFFFFFF)) {
                val items = listOf(
                    Triple("Create", Icons.Default.Add, 0),
                ) + (if (io.github.xororz.localdream.data.EaselFlags.editOn) listOf(Triple("Edit", Icons.Default.Edit, 1)) else emptyList()) + listOf(
                    Triple("Gallery", Icons.Default.Image, 3),
                    Triple("Models", Icons.Default.GridView, 4),
                    Triple("Claude", Icons.Default.Link, 5),
                )
                items.forEach { (label, icon, idx) ->
                    NavigationBarItem(
                        selected = tab == idx, onClick = { tab = idx },
                        icon = { Icon(icon, contentDescription = null) },
                        label = { Text(label, fontSize = 11.sp, maxLines = 1, softWrap = false) },
                        alwaysShowLabel = true,
                    )
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize().background(Cream)) {
            // The studio stays alive behind the other tabs, so the picture and the loaded model survive a visit to Library.
            // One shared studio for Create / Edit / Video, kept alive behind the other tabs.
            Box(if (tab <= 1) Modifier.fillMaxSize() else Modifier.size(0.dp)) {
                CreateTab(
                    navController, goLibrary = { tab = 4 }, openClaude = { tab = 5 },
                    // 2.30: editing is a switch again (Models > Add-ons > Picture editing); off = no Edit tab, no Fix button
                    mode = if (tab == 1 && io.github.xororz.localdream.data.EaselFlags.editOn) EaselMode.EDIT else EaselMode.CREATE,
                    onGoTab = { m -> tab = if (m == EaselMode.EDIT && io.github.xororz.localdream.data.EaselFlags.editOn) 1 else 0 },
                )
            }
            when (tab) {
                3 -> GalleryTab(navController)
                4 -> LibraryTab(navController) { tab = 0 }
                5 -> ClaudeTab(navController)
                else -> {}
            }
        }
    }
}

@Composable
private fun Header(title: String, trailing: @Composable () -> Unit = {}) {
    // 1.112 "Bright studio": a banner painted by Easel (navy, coral and gold swirls) behind the title, fading to white
    Box(Modifier.fillMaxWidth().height(92.dp)) {
        Image(
            painter = painterResource(R.drawable.easel_banner), contentDescription = null,
            contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.matchParentSize(),
        )
        Box(Modifier.matchParentSize().background(androidx.compose.ui.graphics.Brush.horizontalGradient(
            0f to Color(0xFFFFFFFF), 0.55f to Color(0xF2FFFFFF), 1f to Color(0x33FFFFFF))))
        Box(Modifier.matchParentSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(
            0.7f to Color(0x00F6F8FC), 1f to Color(0xFFF6F8FC))))
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth().align(Alignment.Center).padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 8.dp),
    ) {
        Image(
            painter = painterResource(R.drawable.ic_launcher_foreground),
            contentDescription = "Easel logo",
            modifier = Modifier.size(44.dp),
        )
        Text(title, fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Ink, modifier = Modifier.weight(1f))
        trailing()
    }
    }
}

/** Small Claude status dot for the top bar (tap = Claude tab). */
@Composable
private fun ClaudeDot(onClick: () -> Unit) {
    val state by RelayBridgeService.state.collectAsState()
    val online = state.startsWith("Online") || state.startsWith("Job")
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        modifier = Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(if (online) Ok else Color(0xFF94A3B8)))
        Text("Claude", fontSize = 12.sp, color = if (online) OkText else InkSoft)
    }
}

@Composable
private fun ClaudePill(onClick: () -> Unit) {
    val state by RelayBridgeService.state.collectAsState()
    val online = state.startsWith("Online") || state.startsWith("Job")
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.clip(RoundedCornerShape(50)).background(if (online) OkTint else Chip)
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(if (online) Ok else InkSoft))
        Text(if (online) "Claude online" else "Claude off", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (online) OkText else InkSoft)
    }
}

@Composable
private fun SectionCard(content: @Composable () -> Unit) {
    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Card).padding(16.dp),
    ) { content() }
}

// ---------------------------------------------------------------- Create

/** The one place to make pictures: the studio for the current model. */
object EaselCurrent {
    private const val P = "easel_home"
    fun get(c: android.content.Context): String? = c.getSharedPreferences(P, android.content.Context.MODE_PRIVATE).getString("model", null)
    fun set(c: android.content.Context, id: String) {
        if (get(c) != id) EaselStudioFlags.switching = get(c) != null
        c.getSharedPreferences(P, android.content.Context.MODE_PRIVATE).edit().putString("model", id).apply()
        _id.value = id
    }
    val _id = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun CreateTab(navController: NavController, goLibrary: () -> Unit, openClaude: () -> Unit, mode: EaselMode = EaselMode.CREATE, onGoTab: (EaselMode) -> Unit = {}) {
    val context = LocalContext.current
    val repo = remember { ModelRepository.getInstance(context) }
    LaunchedEffect(Unit) { repo.ensureLoaded(); if (EaselCurrent._id.value == null) EaselCurrent._id.value = EaselCurrent.get(context) }
    val hiddenIds = remember(repo.models.size) { io.github.xororz.localdream.data.EaselModels.hidden(context) }
    val models = repo.models.filter { it.isDownloaded && it.id !in hiddenIds }
    val savedId by EaselCurrent._id.collectAsState()
    val current = models.firstOrNull { it.id == savedId }
        ?: models.firstOrNull { it.id.startsWith("DreamShaper8") }
        ?: models.firstOrNull { !io.github.xororz.localdream.data.EaselModels.isInpaint(context, it.id) }
        ?: models.firstOrNull()
    var picking by remember { mutableStateOf(false) }

    if (current == null) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Header("Easel") { ClaudeDot(openClaude) }
            Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(20.dp)) {
                ImportPanel(compact = true)
                SectionCard {
                    Text("No models yet", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Ink)
                    Text("Add a model in Models/LoRAs. Then you make pictures here.", color = InkSoft)
                    Button(onClick = goLibrary, colors = ButtonDefaults.buttonColors(containerColor = Teal), modifier = Modifier.fillMaxWidth()) {
                        Text("Open Models/LoRAs")
                    }
                }
            }
        }
        return
    }

    Column(Modifier.fillMaxSize()) {
        ImportPanel(compact = true)
        androidx.compose.runtime.key(current.id) {
            EaselStudioScreen(
                modelId = current.id,
                navController = navController,
                embedded = true,
                onPickModel = { picking = true },
                trailing = { ClaudeDot(openClaude) },
                mode = mode,
                onGoTab = onGoTab,
            )
        }
    }

    if (picking) {
        androidx.compose.material3.ModalBottomSheet(onDismissRequest = { picking = false }, containerColor = Cream) {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()),
            ) {
                Text("Choose a model", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Ink)
                models.forEach { m ->
                    val thumb = remember(m.id) { io.github.xororz.localdream.data.EaselModels.thumb(context, m.id) }
                    LibraryRow(
                        io.github.xororz.localdream.data.EaselCards.model(context, m.id).shown,
                        if (m.runOnCpu) "GPU / CPU" else "NPU",
                        if (m.id == current.id) null else "Use",
                        thumb = thumb,
                        badge = if (m.id == current.id) "In use" else null,
                    ) { picking = false; EaselCurrent.set(context, m.id) }
                }
                OutlinedButton(onClick = { picking = false; goLibrary() }, modifier = Modifier.fillMaxWidth()) { Text("Manage models in Models/LoRAs") }
            }
        }
    }
}

@Composable
private fun RecentStrip() {
    val context = LocalContext.current
    val thumbs by produceThumbs(context)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Recent from AI (Claude, Grok)", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Ink)
        if (thumbs.isEmpty()) {
            Text("Pictures made through the connector show here. They stay in Easel; tap one to save it to your phone.", fontSize = 12.sp, color = InkSoft)
        } else {
            Text("They stay in Easel. Tap one to save it to your phone (Pictures/Easel/Claude).", fontSize = 12.sp, color = InkSoft)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                thumbs.forEach { (f, b) ->
                    Image(
                        bitmap = b.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop,
                        modifier = Modifier.size(96.dp).clip(RoundedCornerShape(12.dp)).background(Chip).clickable {
                            val full = BitmapFactory.decodeFile(f.absolutePath)
                            val where = full?.let { EaselTools.saveToGallery(context, it, f.nameWithoutExtension) }
                            android.widget.Toast.makeText(context, where?.let { "Saved to $it" } ?: "Could not save", android.widget.Toast.LENGTH_SHORT).show()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun produceThumbs(context: android.content.Context) =
    androidx.compose.runtime.produceState(initialValue = emptyList<Pair<java.io.File, android.graphics.Bitmap>>()) {
        // 1.104: looks again every 5 s while the home screen is open (new pictures from Claude or Grok appear without
        // leaving the screen), and also reads the old place (app cache), where pictures made before 1.103 are
        var lastKey = ""
        while (true) {
            val files = withContext(Dispatchers.IO) {
                listOf(EaselTools.cacheDir(context), java.io.File(context.cacheDir, "easel_results"))
                    .flatMap { d -> d.listFiles { f -> f.name.endsWith(".png") }?.toList() ?: emptyList() }
                    .sortedByDescending { it.lastModified() }.take(12)
            }
            val key = files.joinToString("|") { it.name + it.lastModified() }
            if (key != lastKey) {
                lastKey = key
                value = withContext(Dispatchers.IO) {
                    files.mapNotNull { f ->
                        val o = BitmapFactory.Options().apply { inSampleSize = 4 }
                        BitmapFactory.decodeFile(f.absolutePath, o)?.let { f to it }
                    }
                }
            }
            kotlinx.coroutines.delay(5000)
        }
    }

// ---------------------------------------------------------------- Library

@Composable
private fun LibraryTab(navController: NavController, goCreate: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var section by rememberSaveable { mutableIntStateOf(0) }
    val repo = remember { ModelRepository.getInstance(context) }
    LaunchedEffect(Unit) { repo.ensureLoaded() }
    val importCount by EaselImport.imports.collectAsState()
    LaunchedEffect(importCount.size) { repo.refreshAllModels() }
    var loras by remember { mutableStateOf(LoraLibrary.list(context)) }
    var styles by remember { mutableStateOf(EaselStyles.names(context)) }
    var activeStyle by remember { mutableStateOf(EaselStyles.active(context)) }
    var watch by remember { mutableStateOf(EaselImport.watchTree(context)?.lastPathSegment?.substringAfter(':')) }
    var busy by remember { mutableStateOf(false) }
    var showHidden by remember { mutableStateOf(false) }
    var hiddenTick by remember { mutableIntStateOf(0) }
    var deleteTarget by remember { mutableStateOf<io.github.xororz.localdream.data.Model?>(null) }

    deleteTarget?.let { m ->
        val isHidden = m.id in io.github.xororz.localdream.data.EaselModels.hidden(context)
        val sizeMb = remember(m.id) { io.github.xororz.localdream.data.EaselModels.sizeBytes(context, m.id) / 1_000_000 }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Remove ${m.name}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Remove from list: hides it in Easel. Files stay, and you can show it again later.")
                    Text("Delete files: deletes Easel's copy ($sizeMb MB) and the original file in your watch folder, if it is there. This cannot be undone.")
                }
            },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    androidx.compose.material3.TextButton(onClick = {
                        if (isHidden) io.github.xororz.localdream.data.EaselModels.unhide(context, m.id)
                        else io.github.xororz.localdream.data.EaselModels.hide(context, m.id)
                        hiddenTick++
                        deleteTarget = null
                    }) { Text(if (isHidden) "Show in list again" else "Remove from list") }
                    androidx.compose.material3.TextButton(onClick = {
                        deleteTarget = null
                        scope.launch {
                            val r = withContext(Dispatchers.IO) { io.github.xororz.localdream.data.EaselModels.deleteFiles(context, m) }
                            repo.refreshAllModels()
                            hiddenTick++
                            Toast.makeText(context, r, Toast.LENGTH_LONG).show()
                        }
                    }) { Text("Delete files", color = Color(0xFFB3261E)) }
                    androidx.compose.material3.TextButton(onClick = { deleteTarget = null }) { Text("Cancel") }
                }
            },
        )
    }

    var showMix by remember { mutableStateOf(false) }
    var showStorage by remember { mutableStateOf(false) }
    var showManage by remember { mutableStateOf(false) }
    // 2.36: a full phone stops Easel (and Android may ask to remove apps): say it early
    val freeNow = remember(showStorage, showManage) { context.filesDir.usableSpace }
    if (showManage) EaselManageDialog(onStorage = { showManage = false; showStorage = true }, onClose = { showManage = false; styles = EaselStyles.names(context); activeStyle = EaselStyles.active(context); scope.launch { repo.refreshAllModels() }; loras = LoraLibrary.list(context) })
    if (showStorage) EaselStorageDialog(onClose = { showStorage = false; scope.launch { repo.refreshAllModels() }; loras = LoraLibrary.list(context) })
    var cardTarget by remember { mutableStateOf<Triple<String, String, String>?>(null) }
    var cardTick by remember { mutableIntStateOf(0) }
    cardTarget?.let { (k, id, t) -> EaselCardDialog(k, id, t) { cardTarget = null; cardTick++ } }
    val loraPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val msg = withContext(Dispatchers.IO) {
                runCatching { "Added ${LoraLibrary.import(context, uri).nameWithoutExtension}" }.getOrElse { "Could not add: ${it.message}" }
            }
            loras = LoraLibrary.list(context)
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }
    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val msg = withContext(Dispatchers.IO) { EaselImport.importPicked(context, uri) }
            loras = LoraLibrary.list(context)
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        }
    }
    val treePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            EaselImport.setWatchTree(context, uri)
            watch = uri.lastPathSegment?.substringAfter(':')
        }
    }
    fun scan() {
        busy = true
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { EaselImport.scanWatchFolder(context) }.getOrElse { it.message ?: "failed" } }
            busy = false
            loras = LoraLibrary.list(context)
            repo.refreshAllModels()
            Toast.makeText(context, "Watch folder: $r", Toast.LENGTH_LONG).show()
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Header("Models") {
            OutlinedButton(onClick = { showManage = true }) { Text("Manage", color = Teal) }
            Spacer(Modifier.width(6.dp))
            OutlinedButton(onClick = { showStorage = true }) { Text("Storage", color = Teal) }
        }
        if (freeNow < 6_000_000_000L) Text("Only ${io.github.xororz.localdream.data.EaselStorage.mb(freeNow)} free on the phone. Easel needs about 6 GB free to add a model. Tap Storage to clean up.", color = Color(0xFFB3261E), fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp).clickable { showStorage = true })
        Row(
            modifier = Modifier.padding(horizontal = 20.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .background(Color(0xFFEEF2FB)).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            listOf("Models", "LoRAs", "Styles", "Add-ons").forEachIndexed { i, label ->
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(9.dp))
                        .background(if (section == i) Card else Color.Transparent).clickable { section = i },
                ) { Text(label, fontWeight = if (section == i) FontWeight.SemiBold else FontWeight.Normal, color = if (section == i) Ink else InkSoft) }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(20.dp)) {
            when (section) {
                0 -> {
                    ImportPanel()
                    val hidden = remember(hiddenTick) { io.github.xororz.localdream.data.EaselModels.hidden(context) }
                    val currentId by EaselCurrent._id.collectAsState()
                    val visible = repo.models.filter { it.isDownloaded && (showHidden || it.id !in hidden) }
                    val inUse = currentId ?: EaselCurrent.get(context) ?: visible.firstOrNull { it.id !in hidden }?.id
                    if (visible.isNotEmpty()) Text("Tap Use to make pictures with a model in Create.", fontSize = 12.sp, color = InkSoft)
                    visible.forEach { m ->
                        val thumb = remember(m.id, hiddenTick) { io.github.xororz.localdream.data.EaselModels.thumb(context, m.id) }
                        val isHidden = m.id in hidden
                        LibraryRow(
                            remember(m.id, cardTick) { io.github.xororz.localdream.data.EaselCards.model(context, m.id).shown },
                            (if (isHidden) "Hidden · " else "") +
                                (if (io.github.xororz.localdream.data.EaselModels.isInpaint(context, m.id)) "Inpainting · " else "") +
                                (if (m.runOnCpu) "GPU / CPU" else "NPU"),
                            if (m.id == inUse || isHidden) null else "Use",
                            thumb = thumb,
                            badge = if (m.id == inUse && !isHidden) "In use" else null,
                            onDelete = { deleteTarget = m },
                            onCard = if (io.github.xororz.localdream.data.EaselModels.isInpaint(context, m.id)) null else ({ cardTarget = Triple("model", m.id, m.name) }),
                        ) { EaselCurrent.set(context, m.id); goCreate() }
                    }
                    if (hidden.isNotEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Show hidden models (${hidden.size})", color = InkSoft, modifier = Modifier.weight(1f))
                            Switch(checked = showHidden, onCheckedChange = { showHidden = it })
                        }
                    }
                    Button(
                        onClick = { modelPicker.launch(arrayOf("*/*")) },
                        colors = ButtonDefaults.buttonColors(containerColor = Teal),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Add model file") }
                    OutlinedButton(onClick = { showMix = true }, modifier = Modifier.fillMaxWidth()) { Text("Mix models", color = Teal) }
                    Text("Or ask Claude to find and install a model for you.", fontSize = 12.sp, color = InkSoft)
                    if (showMix) EaselMixDialog(onClose = { showMix = false })
                }
                1 -> {
                    if (loras.isEmpty()) Text("No LoRAs yet.", color = InkSoft)
                    loras.forEach { f ->
                        val tags = remember(f) { EaselTools.loraCard(f).optJSONArray("top_tags")?.let { a -> (0 until minOf(3, a.length())).joinToString(", ") { a.getString(it) } } }
                        val lc = remember(f, cardTick) { io.github.xororz.localdream.data.EaselCards.lora(context, f.nameWithoutExtension) }
                        LibraryRow(lc.shown,
                            (if (lc.shown != f.nameWithoutExtension) f.nameWithoutExtension + " · " else "") + (if (lc.cats.isEmpty()) "Auto: no card yet · " else "Auto: " + lc.cats.joinToString(", ") + " · ") + (tags?.ifBlank { null } ?: "${f.length() / 1_000_000} MB"),
                            null, onDelete = {
                            LoraLibrary.delete(context, f.nameWithoutExtension)
                            loras = LoraLibrary.list(context)
                        }, onCard = { cardTarget = Triple("lora", f.nameWithoutExtension, f.nameWithoutExtension) })
                    }
                    OutlinedButton(onClick = { loraPicker.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) { Text("Add LoRA file") }
                }
                3 -> { EditToggleRow(); PaintRulesPanel(); ClothingWordsPanel(); ClearLoraCacheRow(); EaselAddOns() }
                else -> {
                    if (styles.isEmpty()) Text("No styles yet. Save one in Style & LoRAs, or ask Claude.", color = InkSoft)
                    styles.forEach { s ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Card).padding(horizontal = 8.dp)) {
                            RadioButton(selected = activeStyle == s, onClick = {
                                val next = if (activeStyle == s) null else s
                                activeStyle = next
                                EaselStyles.setActive(context, next)
                            })
                            Text(s, modifier = Modifier.weight(1f), color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            IconButton(onClick = { EaselStyles.delete(context, s); styles = EaselStyles.names(context); activeStyle = EaselStyles.active(context) }) {
                                Icon(Icons.Default.Delete, contentDescription = "delete style $s")
                            }
                        }
                    }
                }
            }
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).border(1.dp, Color(0xFFE2E8F0), RoundedCornerShape(14.dp)).padding(14.dp),
            ) {
                Text("Watch folder: ${watch ?: "not set"}", fontWeight = FontWeight.SemiBold, color = Ink)
                Text("Put .safetensors models and LoRAs anywhere in it. Easel tells them apart and imports them by itself.", fontSize = 12.sp, color = InkSoft)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { scan() }, enabled = watch != null && !busy) { Text(if (busy) "Scanning…" else "Scan now") }
                    OutlinedButton(onClick = { treePicker.launch(null) }) { Text(if (watch == null) "Choose folder" else "Change folder") }
                }
            }
        }
    }
}

@Composable
private fun ImportPanel(compact: Boolean = false) {
    val items by EaselImport.imports.collectAsState()
    if (items.isEmpty()) return
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(items) {
        while (true) { kotlinx.coroutines.delay(1000); now = System.currentTimeMillis() }
    }
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFFFFF1EC)).padding(14.dp),
    ) {
        val active = items.count { it.state != "failed" }
        Text(
            if (active > 0) "Importing models ($active)" else "Import problem",
            fontWeight = FontWeight.SemiBold, color = Ink,
        )
        if (!compact) {
            items.forEach { it ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(it.id, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val label = when (it.state) {
                            "importing" -> "${(now - it.startedAt) / 1000 / 60}:${"%02d".format(((now - it.startedAt) / 1000) % 60)}"
                            "queued" -> "Waiting"
                            else -> "Failed"
                        }
                        Text(label, fontSize = 12.sp, color = if (it.state == "failed") Color(0xFFB3261E) else InkSoft)
                    }
                    when (it.state) {
                        "importing" -> androidx.compose.material3.LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Teal)
                        "queued" -> androidx.compose.material3.LinearProgressIndicator(progress = { 0f }, modifier = Modifier.fillMaxWidth(), color = Teal)
                        else -> {}
                    }
                    Text(it.message, fontSize = 12.sp, color = InkSoft, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (items.any { it.state == "failed" }) {
                OutlinedButton(onClick = { EaselImport.dismissFailed() }) { Text("Dismiss failed") }
            }
            Text("Each model takes a few minutes. You can leave this screen; a notification shows progress too.", fontSize = 11.sp, color = InkSoft)
        } else {
            val cur = items.firstOrNull { it.state == "importing" }
            Text(cur?.let { "${it.id}: ${it.message}" } ?: "Waiting…", fontSize = 12.sp, color = InkSoft, maxLines = 1, overflow = TextOverflow.Ellipsis)
            androidx.compose.material3.LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Teal)
        }
    }
}

@Composable
private fun LibraryRow(
    title: String,
    sub: String,
    action: String?,
    thumb: android.graphics.Bitmap? = null,
    badge: String? = null,
    onDelete: (() -> Unit)? = null,
    onCard: (() -> Unit)? = null,
    onAction: () -> Unit = {},
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Card).padding(12.dp),
    ) {
        if (thumb != null) {
            Image(
                bitmap = thumb.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, fontSize = 12.sp, color = InkSoft, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (badge != null) {
            Text(badge, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = TealDark,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(TealTint).padding(horizontal = 10.dp, vertical = 6.dp))
        }
        if (action != null) {
            Button(onClick = onAction, colors = ButtonDefaults.buttonColors(containerColor = TealTint, contentColor = TealDark)) { Text(action) }
        }
        if (onCard != null) {
            androidx.compose.material3.TextButton(onClick = onCard) { Text("Card", color = Teal) }
        }
        if (onDelete != null) {
            IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, contentDescription = "delete $title") }
        }
    }
}

// ---------------------------------------------------------------- Claude

@Composable
private fun ClaudeTab(navController: NavController) {
    val context = LocalContext.current
    val state by RelayBridgeService.state.collectAsState()
    val online = state.startsWith("Online") || state.startsWith("Job")
    val enabled = remember(state) {
        context.getSharedPreferences(RelayBridgeService.PREFS, android.content.Context.MODE_PRIVATE)
            .getString(RelayBridgeService.KEY_TOKEN, "").isNullOrBlank().not()
    }
    val saved = remember(state) { EaselTools.cacheDir(context).listFiles()?.size ?: 0 }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Header("Claude link")
        Text(
            "Easel ${io.github.xororz.localdream.BuildConfig.VERSION_NAME} (build ${io.github.xororz.localdream.BuildConfig.VERSION_CODE})",
            fontSize = 13.sp, color = InkSoft, modifier = Modifier.padding(horizontal = 20.dp),
        )
        // ---- 1.68: jobs Claude is running on this phone (from any chat), with Cancel
        run {
            val cur by RelayBridgeService.current.collectAsState()
            val recent by RelayBridgeService.recent.collectAsState()
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            var waiting by remember { mutableIntStateOf(-2) }
            var msg by remember { mutableStateOf("") }
            var tick by remember { mutableIntStateOf(0) }
            androidx.compose.runtime.LaunchedEffect(cur?.id) { waiting = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { RelayBridgeService.waitingCount(context) } }
            androidx.compose.runtime.LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(1000); tick++ } }
            Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp).fillMaxWidth().background(Color(0xFFFFFFFF), androidx.compose.foundation.shape.RoundedCornerShape(14.dp)).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Jobs from Claude", fontWeight = FontWeight.Bold, color = Ink, fontSize = 16.sp)
                val c = cur
                if (c == null) Text("Nothing is running now.", color = InkSoft, fontSize = 13.sp)
                else {
                    val secs = ((System.currentTimeMillis() - c.started) / 1000).toInt().also { tick }
                    Text("Running now: ${c.kind} · ${secs / 60} min ${secs % 60} s", fontWeight = FontWeight.SemiBold, color = Ink, fontSize = 14.sp)
                    if (c.model.isNotBlank() || c.size.isNotBlank()) Text(listOf(c.model, c.size).filter { it.isNotBlank() }.joinToString(" · "), color = InkSoft, fontSize = 12.sp)
                    if (c.what.isNotBlank()) Text(c.what, color = Ink, fontSize = 13.sp)
                    // 2.19: the negative words too (they were always sent to the engine, only never shown here)
                    if (c.neg.isNotBlank()) Text("Leave out: " + c.neg, color = InkSoft, fontSize = 12.sp)
                    androidx.compose.material3.OutlinedButton(onClick = { RelayBridgeService.cancelCurrent(); msg = "Cancelling the running job…" }) { Text("Cancel this job", color = Color(0xFFB3261E)) }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(when { waiting == -2 -> "Waiting in line: checking…"; waiting < 0 -> "Waiting in line: could not ask the relay"; else -> "Waiting in line: $waiting job${if (waiting == 1) "" else "s"}" },
                        color = Ink, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    androidx.compose.material3.TextButton(onClick = { scope.launch { waiting = -2; waiting = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { RelayBridgeService.waitingCount(context) } } }) { Text("Refresh") }
                }
                if (waiting > 0) androidx.compose.material3.OutlinedButton(onClick = {
                    scope.launch {
                        val n = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { RelayBridgeService.cancelWaiting(context) }
                        msg = if (n >= 0) "Removed $n waiting job${if (n == 1) "" else "s"}." else "Could not reach the relay."
                        waiting = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { RelayBridgeService.waitingCount(context) }
                    }
                }) { Text("Cancel all waiting jobs", color = Color(0xFFB3261E)) }
                if (waiting > 0) Text("What each waiting job is shows when it starts. The relay does not list them to the phone yet.", color = InkSoft, fontSize = 11.sp)
                if (msg.isNotBlank()) Text(msg, color = InkSoft, fontSize = 12.sp)
                if (recent.isNotEmpty()) {
                    Text("Finished since Easel was opened", fontWeight = FontWeight.SemiBold, color = Ink, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
                    recent.forEach { j ->
                        val t = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date(j.finished))
                        Text("$t · ${j.kind} · ${j.outcome}" + (if (j.model.isNotBlank()) " · ${j.model}" else ""), color = InkSoft, fontSize = 12.sp)
                        // 2.19: full prompt and negative, tap to open or close (was cut at 160 characters)
                        var open by remember(j.id) { mutableStateOf(false) }
                        Column(Modifier.clickable { open = !open }) {
                            if (j.what.isNotBlank()) Text(if (open || j.what.length <= 160) j.what else j.what.take(160) + "… (tap for all)", color = Ink, fontSize = 12.sp)
                            if (j.neg.isNotBlank()) Text("Leave out: " + if (open || j.neg.length <= 100) j.neg else j.neg.take(100) + "…", color = InkSoft, fontSize = 11.sp)
                        }
                    }
                }
            }
        }
        // 1.105: the pictures Claude and Grok made (this strip was written in an earlier version but never placed on a screen)
        Text("Pictures from Claude and Grok are in Gallery, folder \"From Claude and Grok\". Tap one there to see it big and zoom. Use the save button there to put it on your phone.",
            fontSize = 12.sp, color = InkSoft, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        run {
            val hp = remember { context.getSharedPreferences("easel_home", android.content.Context.MODE_PRIVATE) }
            var autoInstall by remember { mutableStateOf(hp.getBoolean("claude_install_auto", true)) }
            var learned by remember { mutableIntStateOf(io.github.xororz.localdream.data.EaselLearn.count(context)) }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 20.dp).fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text("Claude installs without asking", fontWeight = FontWeight.SemiBold, color = Ink)
                    Text("Models, LoRAs and embeddings Claude sends are installed straight away.", fontSize = 12.sp, color = InkSoft)
                }
                androidx.compose.material3.Switch(checked = autoInstall, onCheckedChange = { autoInstall = it; hp.edit().putBoolean("claude_install_auto", it).apply() })
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 20.dp).fillMaxWidth()) {
                Text("Easel has learned $learned thing${if (learned == 1) "" else "s"} from your corrections.", fontSize = 12.sp, color = InkSoft, modifier = Modifier.weight(1f))
                if (learned > 0) androidx.compose.material3.TextButton(onClick = { io.github.xororz.localdream.data.EaselLearn.reset(context); learned = 0 }) { Text("Reset", color = Teal) }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.padding(horizontal = 20.dp)) {
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(12.dp).clip(CircleShape).background(if (online) Ok else InkSoft))
                    Column(Modifier.weight(1f)) {
                        Text(if (online) "Online" else "Off", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                        Text(state, fontSize = 12.sp, color = InkSoft, maxLines = 2)
                    }
                    if (online) {
                        OutlinedButton(onClick = { RelayBridgeService.stop(context) }) { Text("Disconnect") }
                    } else {
                        Button(
                            onClick = { RelayBridgeService.start(context) },
                            enabled = enabled,
                            colors = ButtonDefaults.buttonColors(containerColor = Teal),
                        ) { Text("Connect") }
                    }
                }
            }
            run {
                val crashFile = remember { java.io.File(context.filesDir, "easel_crash.txt") }
                var crash by remember { mutableStateOf(if (crashFile.exists()) crashFile.readText() else "") }
                if (crash.isNotBlank()) SectionCard {
                    Text("Last crash", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                    Text(crash.lineSequence().take(6).joinToString("\n"), fontSize = 11.sp, color = InkSoft)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            val cm = context.getSystemService(android.content.ClipboardManager::class.java)
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("Easel crash", crash))
                        }) { Text("Copy for Claude") }
                        androidx.compose.material3.TextButton(onClick = { crashFile.delete(); crash = "" }) { Text("Clear", color = Teal) }
                    }
                }
            }
            Text("Claude may", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Ink)
            PermRow("Make and fix images", "On")
            PermRow("Install models and LoRAs", if (context.getSharedPreferences("easel_home", android.content.Context.MODE_PRIVATE).getBoolean("claude_install_auto", true)) "Without asking" else "Asks you each time")
            PermRow("Copy results to Pictures/Easel/Claude", "Off (they stay in Easel)")
            Text("$saved recent Claude results on this phone", fontSize = 13.sp, color = InkSoft)
            OutlinedButton(onClick = { navController.navigate(Screen.RemoteLink.route) }, modifier = Modifier.fillMaxWidth()) {
                Text("Connection settings")
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun PermRow(label: String, value: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Card).padding(14.dp),
    ) {
        Text(label, fontSize = 14.sp, color = Ink, modifier = Modifier.weight(1f))
        Text(value, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (value == "On") OkText else InkSoft)
    }
}


/** Gallery: pictures and videos, inside the app (the bottom bar stays). */
@Composable
private fun GalleryTab(navController: NavController) {
    // pictures only (video was removed in 1.13)
    Box(Modifier.fillMaxSize()) { HistoryScreen(navController, embedded = true) }
}

/** 2.30: picture editing on/off. Off hides the Edit tab and the Fix button; Claude and Grok can still edit through the relay. */
@Composable
private fun EditToggleRow() {
    val context = LocalContext.current
    val on = io.github.xororz.localdream.data.EaselFlags.editOn
    val ink = Color(0xFF1F2430); val soft = Color(0xFF5B6475)
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFFF5F7FC)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Picture editing", fontWeight = FontWeight.SemiBold, color = ink)
            Text(if (on) "On: Edit tab and Fix button are shown." else "Off: Edit tab and Fix button are hidden.", fontSize = 12.sp, color = soft)
        }
        androidx.compose.material3.Switch(checked = on, onCheckedChange = { io.github.xororz.localdream.data.EaselFlags.setEdit(context, it) })
    }
}

/** 2.33: the painting rules for Create, Edit and the connector. Stories has the same ones in its own settings. */
@Composable
private fun PaintRulesPanel() {
    val c = LocalContext.current
    val F = io.github.xororz.localdream.data.EaselFlags
    val ink = Color(0xFF1F2430); val soft = Color(0xFF5B6475)
    @Composable fun sw(title: String, text: String, on: Boolean, set: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(title, fontWeight = FontWeight.SemiBold, color = ink); Text(text, fontSize = 12.sp, color = soft) }
        androidx.compose.material3.Switch(checked = on, onCheckedChange = set)
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFFF5F7FC)).padding(12.dp)) {
        sw("Groups of people", "Two to four people: a skeleton for each before painting, and one more try when a person is missing. Needs Keep pose (Edit tab, 316 MB) for the skeletons.", F.groups) { F.setGroupHelp(c, it) }
        sw("Check edits", "Looks at an edit when it is done. Nothing changed, or a body broke: one more try, and the better one is shown. Adds a repaint only when needed.", F.checkEdits) { F.setCheck(c, it) }
        sw("Speed LoRA for normal models", "Wai, Juggernaut and Lomo need it to finish a picture in 12 steps or fewer. Edits on these models use it too: about 4 minutes, not 20.", F.speedLora) { F.setSpeed(c, it) }
        Text("Hold the look: first ${F.guideSteps} steps" + if (F.guideSteps == 0) " (off)" else "", fontWeight = FontWeight.SemiBold, color = ink)
        Text("Keeps a drawn picture drawn and a photo a photo. Each step adds about 30 s.", fontSize = 12.sp, color = soft)
        androidx.compose.material3.Slider(value = F.guideSteps.toFloat(), onValueChange = { F.setGuide(c, Math.round(it)) }, valueRange = 0f..6f, steps = 5)
        Text("Detail pass strength: ${(F.detail * 100).toInt()}%", fontWeight = FontWeight.SemiBold, color = ink)
        androidx.compose.material3.Slider(value = F.detail, onValueChange = { F.setDetailStrength(c, it) }, valueRange = 0.15f..0.55f)
    }
}

/** 2.30: deletes the merged model + LoRA copy and the saved LoRA sets. They are made again on the next picture that needs them. */
@Composable
private fun ClearLoraCacheRow() {
    val context = LocalContext.current
    var note by remember { mutableStateOf("") }
    val ink = Color(0xFF1F2430); val soft = Color(0xFF5B6475)
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFFF5F7FC)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Clear LoRA cache", fontWeight = FontWeight.SemiBold, color = ink)
            Text(note.ifBlank { "Use this if a picture with LoRAs fails (Memory not enough, weight data invalid). The next picture builds a new copy: about 75 s per LoRA." }, fontSize = 12.sp, color = soft)
        }
        androidx.compose.material3.TextButton(onClick = {
            val dir = java.io.File(io.github.xororz.localdream.data.ModelStorage.root(context), "lora_work")
            val before = io.github.xororz.localdream.data.EaselStorage.size(dir)
            runCatching { dir.listFiles()?.forEach { it.deleteRecursively() } }
            val left = io.github.xororz.localdream.data.EaselStorage.size(dir)
            note = if (left == 0L) "Cleared ${before / 1_000_000} MB." else "Could not clear all of it: ${left / 1_000_000} MB left. Close the picture engine (Claude tab), then try again."
        }) { Text("Clear") }
    }
}

/** 2.22/2.23: every word list Easel's edits use; Geoffrey adds his own (Claude and Grok can too, with set_card). */
@Composable
private fun ClothingWordsPanel() {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    val ink = Color(0xFF1F2430); val soft = Color(0xFF5B6475)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFFF5F7FC)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { open = !open }) {
            Column(Modifier.weight(1f)) {
                Text("Word lists", fontWeight = FontWeight.SemiBold, color = ink)
                Text("The words edits understand: clothing, body parts, worn things, people. Add your own here.", fontSize = 12.sp, color = soft)
            }
            Text(if (open) "▴" else "▾", color = ink)
        }
        if (open) {
            val groups = listOf(
                "Clothing (which area it covers)" to listOf("upper" to "Top (shirt, jacket)", "lower" to "Bottom (pants, skirt)", "full" to "Whole body (dress, suit)",
                    "two" to "Two pieces (bikini, tracksuit)", "feet" to "Feet (shoes, socks)", "waist" to "Waist (belt, sash)", "hands" to "Hands (gloves)",
                    "head" to "Head (hat, helmet)", "neck" to "Neck (scarf, tie)"),
                "Body" to listOf("body" to "Body parts. To place a new word, write word=part, e.g. funny bone=elbow",
                    "worn" to "Worn on the body (cast, tattoo): removing one paints skin under it"),
                "Accessories you can add (which spot)" to io.github.xororz.localdream.data.EaselIntent.ACC_AREAS.map { "acc-$it" to "On the $it" },
                "Finding things" to listOf("people" to "Words for a person (knight, nurse)", "same" to "Other names: word=thing the finder knows, e.g. puppy=dog",
                    "hair" to "Hair words", "face" to "Face words", "remove" to "Words that mean remove (can be several words)"),
            )
            groups.forEach { (title, lists) ->
                Text(title, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = ink, modifier = Modifier.padding(top = 10.dp))
                lists.forEach { (a, label) ->
                    var text by remember(a) { mutableStateOf(io.github.xororz.localdream.data.EaselCards.wearWords(context, a).joinToString(", ")) }
                    var showBuilt by remember(a) { mutableStateOf(false) }
                    val built = io.github.xororz.localdream.data.EaselWords.BUILT_IN[a].orEmpty()
                    Text(label, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = ink, modifier = Modifier.padding(top = 6.dp))
                    Text((if (showBuilt) built.sorted().joinToString(", ") { it.replace('-', ' ') } else "${built.size} built in · tap to see"), fontSize = 11.sp,
                        color = soft, modifier = Modifier.clickable { showBuilt = !showBuilt })
                    androidx.compose.material3.OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("Your words, comma separated") },
                        modifier = Modifier.fillMaxWidth())
                    androidx.compose.material3.TextButton(onClick = {
                        io.github.xororz.localdream.data.EaselCards.setWear(context, a, text.split(','))
                        android.widget.Toast.makeText(context, "Saved.", android.widget.Toast.LENGTH_SHORT).show()
                    }) { Text("Save") }
                }
            }
        }
    }
}
