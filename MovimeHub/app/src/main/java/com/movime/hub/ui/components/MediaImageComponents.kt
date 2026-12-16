package com.movime.hub.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest

@Composable
fun rememberOptimizedImageRequest(
    url: String,
    maxDecodeSizePx: Int = 420
): ImageRequest {
    val context = LocalContext.current
    return remember(url, maxDecodeSizePx) {
        ImageRequest.Builder(context)
            .data(url.ifBlank { null })
            .size(maxDecodeSizePx)
            .crossfade(180)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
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
    maxDecodeSizePx: Int = 420
) {
    val request = rememberOptimizedImageRequest(
        url = imageUrl,
        maxDecodeSizePx = maxDecodeSizePx
    )
    AsyncImage(
        model = request,
        contentDescription = contentDescription,
        contentScale = contentScale,
        alignment = alignment,
        modifier = modifier
    )
}
