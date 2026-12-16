package com.movime.hub.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import coil.request.ImageRequest

@Composable
fun rememberOptimizedImageRequest(url: String, maxDecodeSizePx: Int = 480): ImageRequest {
    val ctx = LocalContext.current
    return remember(url, maxDecodeSizePx) {
        ImageRequest.Builder(ctx)
            .data(url)
            .size(maxDecodeSizePx)
            .crossfade(true)
            .build()
    }
}

@Composable
fun OptimizedAsyncImage(
    imageUrl: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    alignment: Alignment = Alignment.Center,
    maxDecodeSizePx: Int = 480
) {
    val req = rememberOptimizedImageRequest(imageUrl, maxDecodeSizePx)
    AsyncImage(
        model = req,
        contentDescription = contentDescription,
        contentScale = contentScale,
        alignment = alignment,
        modifier = modifier
    )
}
