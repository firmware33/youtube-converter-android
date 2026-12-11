package com.example.youtubeconverter

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chaquo.python.PyObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueScreen(
    pythonFile: PyObject,
    onNavigateBack: () -> Unit,
    context: Context = LocalContext.current
) {
    val jobs by DownloadQueue.jobs.collectAsState()
    val scope = rememberCoroutineScope()

    var linkInput by rememberSaveable { mutableStateOf("") }
    var songInput by rememberSaveable { mutableStateOf("") }
    var mode by rememberSaveable { mutableStateOf(JobMode.MP3) }
    var adding by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "Downloads",
                        fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            Icons.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize()
                .padding(horizontal = 20.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilterChip(
                    selected = mode == JobMode.MP3,
                    onClick = { mode = JobMode.MP3 },
                    label = { Text("MP3 audio") },
                    shape = RoundedCornerShape(20.dp),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = Color.White
                    )
                )
                Spacer(modifier = Modifier.width(8.dp))
                FilterChip(
                    selected = mode == JobMode.MP4,
                    onClick = { mode = JobMode.MP4 },
                    label = { Text("MP4 video") },
                    shape = RoundedCornerShape(20.dp),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = Color.White
                    )
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            OutlinedTextField(
                value = linkInput,
                onValueChange = { linkInput = it },
                label = { Text("Links, one per line") },
                placeholder = { Text("https://youtube.com/watch?v=...") },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(80.dp)
            )

            Spacer(modifier = Modifier.height(8.dp))

            Button(
                onClick = {
                    if (adding) return@Button
                    adding = true
                    val text = linkInput
                    val selectedMode = mode
                    scope.launch(Dispatchers.IO) {
                        val expanded = expandPlaylists(text, pythonFile)
                        DownloadQueue.add(expanded, selectedMode)
                        withContext(Dispatchers.Main) {
                            linkInput = ""
                            adding = false
                            startQueue(context)
                        }
                    }
                },
                enabled = !adding && linkInput.isNotBlank(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    disabledContentColor = MaterialTheme.colorScheme.outline
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (adding) "Adding..." else "Add links", fontSize = 14.sp)
            }

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedTextField(
                value = songInput,
                onValueChange = { songInput = it },
                label = { Text("Song names, one per line") },
                placeholder = { Text("bohemian rhapsody") },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(80.dp)
            )

            Spacer(modifier = Modifier.height(8.dp))

            Button(
                onClick = {
                    val names = songInput.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
                    if (names.isEmpty()) return@Button
                    DownloadQueue.addQueries(names, mode)
                    songInput = ""
                    startQueue(context)
                },
                enabled = songInput.isNotBlank(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = Color.White
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Search and download", fontSize = 14.sp)
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { DownloadQueue.clearFinished() }) {
                    Text("Clear finished", fontSize = 13.sp, color = MaterialTheme.colorScheme.secondary)
                }
                TextButton(
                    onClick = {
                        DownloadQueue.resetFailed()
                        startQueue(context)
                    }
                ) {
                    Text("Retry failed", fontSize = 13.sp, color = MaterialTheme.colorScheme.secondary)
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Spacer(modifier = Modifier.height(10.dp))

            if (jobs.isEmpty()) {
                Text(
                    "Nothing in the queue yet.",
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.secondary
                )
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(jobs, key = { it.id }) { job -> QueueRow(job) }
                }
            }
        }
    }
}

/** Turns playlist links into single video links. Other links stay as they are. */
private fun expandPlaylists(text: String, pythonFile: PyObject): List<String> {
    val links = text.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
    val expanded = ArrayList<String>()
    for (link in links) {
        if (link.contains("list=")) {
            val items = runCatching {
                pythonFile.callAttr("get_playlist_items", link).asList()
            }.getOrDefault(emptyList())
            if (items.isNotEmpty()) {
                items.forEach { item ->
                    expanded.add(item.toString().lineSequence().first().trim())
                }
            } else {
                expanded.add(link)
            }
        } else {
            expanded.add(link)
        }
    }
    return expanded
}

private fun startQueue(context: Context) {
    context.startForegroundService(
        Intent(context, QueueService::class.java).setAction(QueueService.ACTION_START)
    )
}

@Composable
private fun QueueRow(job: QueueJob) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(
                text = when {
                    job.title.isNotEmpty() -> job.title
                    job.query.isNotEmpty() -> job.query
                    else -> job.url
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = job.progress,
                color = MaterialTheme.colorScheme.primary,
                trackColor = Color(0x14000000),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = statusText(job),
                fontSize = 12.sp,
                color = if (job.state == JobState.FAILED) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.secondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun statusText(job: QueueJob): String = when (job.state) {
    JobState.QUEUED -> "Waiting"
    JobState.DONE -> "Saved in Download/Converted Files"
    JobState.FAILED -> "Failed: ${job.note}"
    else -> "${job.note} (${(job.progress * 100).toInt()}%)"
}
