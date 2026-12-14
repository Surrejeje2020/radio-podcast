package com.rossradio.app.ui.player

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage

// Ubuntu orange, aubergine and teal pairs, as in the mock.
private val gradients = listOf(
    Color(0xFFE95420) to Color(0xFF772953),
    Color(0xFF0E7C86) to Color(0xFF2C001E),
    Color(0xFF772953) to Color(0xFFE95420),
    Color(0xFF5E2750) to Color(0xFF2C001E),
    Color(0xFFF99B11) to Color(0xFFC7400F),
)

/**
 * Cover art. Under the picture (and in its place when there is none or it
 * fails) sits a gradient with a radio or podcast icon, picked from [key] so the
 * same station always gets the same colours.
 */
@Composable
fun Artwork(
    uri: Uri?,
    isLive: Boolean,
    modifier: Modifier = Modifier,
    corner: Dp = 10.dp,
    key: String = uri?.toString().orEmpty(),
) {
    val (from, to) = gradients[(key.hashCode() and Int.MAX_VALUE) % gradients.size]
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(corner))
            .background(Brush.linearGradient(listOf(from, to))),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (isLive) Icons.Filled.Radio else Icons.Filled.Podcasts,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.fillMaxWidth(0.45f),
        )
        if (uri != null) {
            AsyncImage(
                model = uri.toString(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
