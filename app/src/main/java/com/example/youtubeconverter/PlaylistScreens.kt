package com.example.youtubeconverter

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chaquo.python.PyObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Playlist download. The playlist is read with yt-dlp, then every video goes into
 * the download queue, so the user gets the same quality choice and cancel button.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistQueueScreen(
    pythonFile: PyObject,
    onNavigateBack: () -> Unit,
    context: Context = LocalContext.current
) {
    var link by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf(JobMode.MP3) }
    var quality by remember { mutableStateOf("1080p") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun addPlaylist() {
        if (busy) return
        val url = link.trim()
        if (url.isEmpty()) {
            ToastUtil.showToast(context, "Please enter a playlist link.")
            return
        }
        busy = true
        val selectedMode = mode
        val resolution = if (selectedMode == JobMode.MP4) qualityToRequest(quality) else ""
        scope.launch(Dispatchers.IO) {
            val items = runCatching {
                pythonFile.callAttr("get_playlist_items", url).asList()
                    .map { it.toString().lineSequence().first().trim() }
                    .filter { it.isNotEmpty() }
            }.getOrDefault(emptyList())
            withContext(Dispatchers.Main) {
                busy = false
                if (items.isEmpty()) {
                    ToastUtil.showToast(context, "Could not read the playlist.")
                } else {
                    DownloadQueue.add(items, selectedMode, resolution)
                    startQueueService(context)
                    ToastUtil.showToast(context, "${items.size} item(s) added to Downloads")
                    link = ""
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Playlist") },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { innerPadding ->
        Surface(modifier = Modifier.padding(innerPadding)) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                horizontalAlignment = Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Enter the YouTube playlist link", fontSize = 17.sp)
                OutlinedTextField(
                    value = link,
                    onValueChange = { link = it },
                    label = { Text("Playlist link") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text("Download as", fontSize = 13.sp, color = MaterialTheme.colorScheme.secondary)
                ModeChips(selected = mode, onSelect = { mode = it })

                if (mode == JobMode.MP4) {
                    Text(
                        "Video quality",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.secondary
                    )
                    QualityChips(selected = quality, onSelect = { quality = it })
                }

                Spacer(modifier = Modifier.height(4.dp))

                Button(
                    onClick = { addPlaylist() },
                    enabled = !busy,
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = Color.White
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (busy) "Reading playlist..." else "Add playlist to Downloads", fontSize = 15.sp)
                }

                Text(
                    "All items are added to Downloads. You can cancel any item there.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.secondary
                )
            }
        }
    }
}

/** One YouTube link as MP4, with a quality choice. The work goes to the queue. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Mp4QueueScreen(
    pythonFile: PyObject,
    onNavigateBack: () -> Unit,
    context: Context = LocalContext.current
) {
    var link by remember { mutableStateOf("") }
    var quality by remember { mutableStateOf("1080p") }

    fun addVideo() {
        val url = link.trim()
        if (url.isEmpty()) {
            ToastUtil.showToast(context, "Please enter a YouTube link.")
            return
        }
        DownloadQueue.add(listOf(url), JobMode.MP4, qualityToRequest(quality))
        startQueueService(context)
        ToastUtil.showToast(context, "Added to Downloads")
        link = ""
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("YouTube to MP4") },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { innerPadding ->
        Surface(modifier = Modifier.padding(innerPadding)) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Insert the YouTube link", fontSize = 17.sp)
                OutlinedTextField(
                    value = link,
                    onValueChange = { link = it },
                    label = { Text("YouTube link") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text("Video quality", fontSize = 13.sp, color = MaterialTheme.colorScheme.secondary)
                QualityChips(selected = quality, onSelect = { quality = it })

                Spacer(modifier = Modifier.height(4.dp))

                Button(
                    onClick = { addVideo() },
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = Color.White
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Download MP4", fontSize = 15.sp)
                }

                Text(
                    "The video goes to Downloads, with audio and video merged.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.secondary
                )
            }
        }
    }
}
