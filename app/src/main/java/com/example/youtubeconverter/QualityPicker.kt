package com.example.youtubeconverter

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Video quality choices, from best to lowest. */
val VIDEO_QUALITIES = listOf("Best", "2160p", "1440p", "1080p", "720p", "480p", "360p")

/** Turns a chip choice into the value the download engine wants. */
fun qualityToRequest(quality: String): String =
    if (quality.isEmpty() || quality == "Best") "" else quality

/** The two download types: audio or video. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModeChips(selected: JobMode, onSelect: (JobMode) -> Unit) {
    Row {
        ChoiceChip("MP3 audio", selected == JobMode.MP3) { onSelect(JobMode.MP3) }
        Spacer(modifier = Modifier.width(8.dp))
        ChoiceChip("MP4 video", selected == JobMode.MP4) { onSelect(JobMode.MP4) }
    }
}

/** One chip for every video quality. The row scrolls sideways on small screens. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QualityChips(selected: String, onSelect: (String) -> Unit) {
    Row(modifier = Modifier.horizontalScroll(rememberScrollState())) {
        VIDEO_QUALITIES.forEach { quality ->
            FilterChip(
                selected = quality == selected,
                onClick = { onSelect(quality) },
                label = { Text(quality, fontSize = 12.sp) },
                shape = RoundedCornerShape(18.dp),
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                    selectedLabelColor = Color.White
                )
            )
            Spacer(modifier = Modifier.width(6.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChoiceChip(text: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(text) },
        shape = RoundedCornerShape(20.dp),
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primary,
            selectedLabelColor = Color.White
        )
    )
}
