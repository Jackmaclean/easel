package io.github.xororz.localdream.ui.screens

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import android.util.Size
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

/** A finished video to show in the app (set by the video makers). */
object EaselVideoBus { val show = MutableStateFlow<Uri?>(null) }

private val PInk = Color(0xFF1A1410)
private val PSoft = Color(0xFF4A3F35)
private val PTeal = Color(0xFF145F74)

/** Plays a video in a loop inside Easel, with Share and Open buttons. */
@Composable
fun EaselVideoPlayerDialog(uri: Uri, onClose: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = Color.White,
        title = { Text("Your video", fontWeight = FontWeight.Bold, color = PInk) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AndroidView(
                    factory = { c ->
                        VideoView(c).apply {
                            setVideoURI(uri)
                            setOnPreparedListener { mp -> mp.isLooping = true; start() }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)).background(Color.Black),
                )
                Text("Saved in your phone's Movies/Easel folder. It loops here.", color = PSoft, fontSize = 12.sp)
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = {
                    val i = Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    runCatching { context.startActivity(Intent.createChooser(i, "Share video")) }
                }) { Text("Share", color = PTeal, fontWeight = FontWeight.Bold) }
                TextButton(onClick = {
                    val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    runCatching { context.startActivity(i) }
                }) { Text("Open", color = PTeal) }
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Close", color = PSoft) } },
    )
}

private data class VideoItem(val uri: Uri, val name: String, val thumb: Bitmap?)

private fun listVideos(c: Context): List<VideoItem> {
    val out = mutableListOf<VideoItem>()
    val proj = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.RELATIVE_PATH)
    c.contentResolver.query(
        MediaStore.Video.Media.EXTERNAL_CONTENT_URI, proj,
        "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?", arrayOf("Movies/Easel%"),
        "${MediaStore.Video.Media.DATE_ADDED} DESC",
    )?.use { cur ->
        while (cur.moveToNext() && out.size < 60) {
            val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cur.getLong(0))
            val thumb = runCatching { c.contentResolver.loadThumbnail(uri, Size(240, 240), null) }.getOrNull()
            out.add(VideoItem(uri, cur.getString(1) ?: "video", thumb))
        }
    }
    return out
}

/** Grid of the videos Easel made (Movies/Easel). Tap one to play it. */
@Composable
fun EaselVideosDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    var items by remember { mutableStateOf<List<VideoItem>?>(null) }
    var playing by remember { mutableStateOf<Uri?>(null) }
    LaunchedEffect(Unit) { items = withContext(Dispatchers.IO) { runCatching { listVideos(context) }.getOrDefault(emptyList()) } }
    playing?.let { u -> EaselVideoPlayerDialog(u) { playing = null }; return }
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = Color.White,
        title = { Text("My videos", fontWeight = FontWeight.Bold, color = PInk) },
        text = {
            val list = items
            when {
                list == null -> Text("Loading…", color = PSoft)
                list.isEmpty() -> Text("No videos yet. Make one with Motion video, Living photo or Loop video.", color = PSoft)
                else -> LazyVerticalGrid(columns = GridCells.Fixed(3), modifier = Modifier.heightIn(max = 460.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(list) { v ->
                        Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(10.dp)).background(Color(0xFFF1E8DA)).clickable { playing = v.uri },
                            contentAlignment = Alignment.Center) {
                            if (v.thumb != null) Image(v.thumb.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().aspectRatio(1f))
                            Text("▶", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.background(Color(0x66000000), RoundedCornerShape(20.dp)).padding(horizontal = 10.dp, vertical = 2.dp))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close", color = PSoft) } },
    )
}


/** Full-page grid of Easel videos (Gallery > Videos). Tap to play. */
@Composable
fun EaselVideosGrid() {
    val context = LocalContext.current
    var items by remember { mutableStateOf<List<VideoItem>?>(null) }
    var playing by remember { mutableStateOf<Uri?>(null) }
    LaunchedEffect(Unit) { items = withContext(Dispatchers.IO) { runCatching { listVideos(context) }.getOrDefault(emptyList()) } }
    playing?.let { u -> EaselVideoPlayerDialog(u) { playing = null } }
    val list = items
    when {
        list == null -> Text("Loading…", color = PSoft, modifier = Modifier.padding(20.dp))
        list.isEmpty() -> Text("No videos yet. Make one in the Video tab.", color = PSoft, modifier = Modifier.padding(20.dp))
        else -> LazyVerticalGrid(columns = GridCells.Fixed(3), modifier = Modifier.padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(list) { v ->
                Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(10.dp)).background(Color(0xFFF1E8DA)).clickable { playing = v.uri },
                    contentAlignment = Alignment.Center) {
                    if (v.thumb != null) Image(v.thumb.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().aspectRatio(1f))
                    Text("▶", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.background(Color(0x66000000), RoundedCornerShape(20.dp)).padding(horizontal = 10.dp, vertical = 2.dp))
                }
            }
        }
    }
}
