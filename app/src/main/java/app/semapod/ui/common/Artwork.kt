/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.semapod.R
import coil3.compose.SubcomposeAsyncImage

/** Podcast or episode artwork, square with rounded corners; a neutral tile while loading or without an image. */
@Composable
fun Artwork(url: String?, size: Dp, modifier: Modifier = Modifier) {
    ArtworkTile(url, large = size >= LARGE, modifier, sizeModifier = Modifier.size(size))
}

/** [Artwork] as wide as its slot, for grids. */
@Composable
fun ArtworkFill(url: String?, modifier: Modifier = Modifier) {
    ArtworkTile(url, large = true, modifier, sizeModifier = Modifier.fillMaxWidth().aspectRatio(1f))
}

/** [Artwork] as wide as its slot and cropped to [aspectRatio] (width / height): the Journal's lead picture. */
@Composable
fun ArtworkCover(url: String?, aspectRatio: Float, modifier: Modifier = Modifier) {
    ArtworkTile(url, large = true, modifier, sizeModifier = Modifier.fillMaxWidth().aspectRatio(aspectRatio))
}

private val LARGE = 96.dp

@Composable
private fun ArtworkTile(
    url: String?,
    large: Boolean,
    modifier: Modifier = Modifier,
    sizeModifier: Modifier = Modifier,
) {
    val shape = if (large) MaterialTheme.shapes.large else MaterialTheme.shapes.small
    val tile = sizeModifier.clip(shape).background(MaterialTheme.colorScheme.surfaceVariant)
    val placeholder = @Composable {
        Box(tile, contentAlignment = Alignment.Center) {
            Icon( // SemaPod's own mark; its adaptive-icon safe zone is the padding
                painterResource(R.drawable.ic_launcher_foreground),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
    Box(modifier) {
        if (url.isNullOrBlank()) {
            placeholder()
        } else {
            SubcomposeAsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                loading = { placeholder() },
                error = { placeholder() },
                modifier = tile,
            )
        }
    }
}
