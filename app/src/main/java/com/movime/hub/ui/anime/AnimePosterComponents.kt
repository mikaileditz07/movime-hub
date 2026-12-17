package com.movime.hub.ui.anime

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.movime.hub.model.EnrichedAnimeEntry
import com.movime.hub.model.normalizeAnimeAspectRatio
import com.movime.hub.ui.components.OptimizedAsyncImage
import com.movime.hub.ui.components.rememberOptimizedImageRequest
import com.movime.hub.ui.theme.SpecularGlassBorderBrush
import com.movime.hub.ui.theme.liquidGlassTouchFeedback
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

val AnimeBgDark = Color(0xFF000000)
val AnimeSurfaceCard = Color(0x94121216)
val AnimeSurfaceElevated = Color(0xA618181E)
val AnimeBorderSubtle = Color(0x29FFFFFF)
val AnimeEmerald = Color(0xFFFFFFFF)
val AnimeEmeraldDark = Color(0xFF0B0B0E)
val AnimeEmeraldGlow = Color(0x21FFFFFF)
val AnimeGoldStar = Color(0xFFFBBF24)
val AnimeSkyCyan = Color(0xFFE2E8F0)
val AnimeTextPrimary = Color(0xFFFFFFFF)
val AnimeTextSecondary = Color(0xFFB3B8C2)
val AnimeTextMuted = Color(0xFF7A808C)

/**
 * Renders anime artwork inside a strict 2:3 portrait (or admin-configured 16:9) frame
 * with horizontal focus alignment and an automatic blurred darkened backdrop + centered
 * ContentScale.Fit fallback whenever the loaded image's aspect ratio mismatches the card ratio.
 */
@Composable
fun AnimePosterArtwork(
    title: String,
    imageUrl: String,
    modifier: Modifier = Modifier,
    aspectRatio: String = "2:3",
    focusX: Int = 50,
    focusY: Int = 50,
    zoomScale: Float = 1.0f
) {
    val normalizedRatio = normalizeAnimeAspectRatio(aspectRatio, "2:3")
    val isWide = normalizedRatio == "16:9"
    val clampedX = focusX.coerceIn(0, 100)
    val clampedY = focusY.coerceIn(0, 100)
    val horizontalBias = ((clampedX / 50f) - 1f).coerceIn(-1f, 1f)
    val verticalBias = if (clampedY == 50) {
        if (isWide) -0.5f else -0.6f
    } else {
        ((clampedY / 50f) - 1f).coerceIn(-1f, 1f)
    }
    val effectiveZoom = zoomScale.coerceIn(1.0f, 2.5f)
    val cropAlignment = remember(horizontalBias, verticalBias) {
        BiasAlignment(horizontalBias = horizontalBias, verticalBias = verticalBias)
    }

    var isLetterboxMode by remember(imageUrl, isWide) { mutableStateOf(false) }

    Box(
        modifier = modifier
            .aspectRatio(if (isWide) 16f / 9f else 2f / 3f)
            .clipToBounds()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF1A1C24),
                        Color(0xFF0E0F14),
                        Color(0xFF15171E)
                    )
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        if (imageUrl.isNotBlank()) {
            val request = rememberOptimizedImageRequest(
                url = imageUrl,
                maxDecodeSizePx = if (isWide) 480 else 360
            )
            AsyncImage(
                model = request,
                contentDescription = title,
                contentScale = if (isLetterboxMode) ContentScale.Fit else ContentScale.Crop,
                alignment = if (isLetterboxMode) Alignment.Center else cropAlignment,
                onSuccess = { success ->
                    val drawable = success.result.drawable
                    val w = drawable.intrinsicWidth
                    val h = drawable.intrinsicHeight
                    if (w > 0 && h > 0) {
                        val imgRatio = w.toFloat() / h.toFloat()
                        val matchesFrame = if (isWide) {
                            imgRatio in 1.35f..2.2f
                        } else {
                            imgRatio in 0.52f..0.85f
                        }
                        isLetterboxMode = !matchesFrame
                    }
                },
                modifier = if (isLetterboxMode) {
                    Modifier
                        .fillMaxSize()
                        .padding(5.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .graphicsLayer {
                            scaleX = effectiveZoom
                            scaleY = effectiveZoom
                            transformOrigin = TransformOrigin(clampedX / 100f, clampedY / 100f)
                        }
                } else {
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = effectiveZoom
                            scaleY = effectiveZoom
                            transformOrigin = TransformOrigin(clampedX / 100f, clampedY / 100f)
                        }
                }
            )
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.padding(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Movie,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.4f),
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = title,
                    color = AnimeTextSecondary,
                    fontSize = 10.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * MovieBox-style compact anime card (~114.dp wide in carousels) with strict 2:3 portrait ratio
 * (unless explicitly overridden to 16:9 by Admin Gist), compact top-right language badge,
 * and a clean 1-2 line title footer.
 */
@Composable
fun AnimePosterCard(
    entry: EnrichedAnimeEntry,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    cardWidth: Dp? = 114.dp,
    categoryAspectRatio: String = "2:3",
    categoryFocusX: Int = 50,
    categoryFocusY: Int = 50,
    categoryZoom: Float = 1.0f
) {
    val resolvedRatio = normalizeAnimeAspectRatio(
        entry.item.aspectRatio.ifBlank { categoryAspectRatio },
        normalizeAnimeAspectRatio(categoryAspectRatio, "2:3")
    )
    val resolvedFocusX = entry.item.focusX.coerceIn(0, 100)
    val resolvedFocusY = entry.item.focusY.coerceIn(0, 100)
    val resolvedZoom = entry.item.backdropZoom.coerceIn(0.5f, 2.5f)
    val isWide = resolvedRatio == "16:9"
    val effectiveCardWidth = when {
        cardWidth == null -> null
        isWide -> maxOf(cardWidth, 206.dp)
        else -> cardWidth
    }
    val chosenImg = entry.chosenImageForRatio(resolvedRatio)
    val widthMod = if (effectiveCardWidth != null) modifier.width(effectiveCardWidth) else modifier.fillMaxWidth()

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = AnimeSurfaceCard,
        border = BorderStroke(1.dp, SpecularGlassBorderBrush),
        modifier = widthMod
            .clip(RoundedCornerShape(12.dp))
            .liquidGlassTouchFeedback()
            .clickable(onClick = onClick)
            .testTag("anime_card_${entry.item.stableId}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(AnimeSurfaceCard)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clipToBounds()
            ) {
                AnimePosterArtwork(
                    title = entry.displayTitle,
                    imageUrl = chosenImg,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clipToBounds(),
                    aspectRatio = resolvedRatio,
                    focusX = if (entry.item.focusX == 50 && categoryFocusX != 50) categoryFocusX else resolvedFocusX,
                    focusY = if (entry.item.focusY == 50 && categoryFocusY != 50) categoryFocusY else resolvedFocusY,
                    zoomScale = if (entry.item.backdropZoom != 1.0f) resolvedZoom else categoryZoom.coerceIn(0.5f, 2.5f)
                )

                // Compact top-right language badge (MovieBox style: "Hindi", "English", "Multi")
                Surface(
                    shape = RoundedCornerShape(5.dp),
                    color = Color.Black.copy(alpha = 0.72f),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(5.dp)
                ) {
                    Text(
                        text = entry.shortLangTag,
                        color = AnimeTextPrimary,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                    )
                }

                // Subtle top-left Movie / Series indicator when entry is a Movie or Web-Series
                entry.mediaTypeBadge?.let { typeBadge ->
                    Surface(
                        shape = RoundedCornerShape(5.dp),
                        color = if (typeBadge == "Movie") AnimeEmerald.copy(alpha = 0.92f) else Color.Black.copy(alpha = 0.78f),
                        border = if (typeBadge == "Movie") null else BorderStroke(0.75.dp, Color.White.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(5.dp)
                    ) {
                        Text(
                            text = typeBadge,
                            color = if (typeBadge == "Movie") AnimeEmeraldDark else Color.White,
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp)
                        )
                    }
                }
            }

            // Clean 1-2 line title below poster on dark emerald glass footer
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(AnimeSurfaceCard)
                    .padding(horizontal = 7.dp, vertical = 6.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    text = entry.displayTitle,
                    color = AnimeTextPrimary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    lineHeight = 15.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp)
                )
            }
        }
    }
}

/**
 * Sleek MovieBox-style Hero Banner: full-bleed wide hero backdrop with smooth bottom gradient,
 * small 2:3 mini poster thumbnail on the bottom-left beside title & year/genre subtitle,
 * circular green Play button on the right, and subtle page indicator dots below.
 */
@Composable
fun AnimeHeroBannerCarousel(
    slides: List<EnrichedAnimeEntry>,
    onWatchClick: (EnrichedAnimeEntry) -> Unit,
    modifier: Modifier = Modifier
) {
    if (slides.isEmpty()) return

    val pagerState = rememberPagerState(initialPage = 0, pageCount = { slides.size })
    val isDragged by pagerState.interactionSource.collectIsDraggedAsState()
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(slides.size, isDragged, pagerState.currentPage) {
        if (slides.size > 1 && !isDragged) {
            delay(5000L)
            val next = (pagerState.currentPage + 1) % slides.size
            pagerState.animateScrollToPage(next)
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        HorizontalPager(
            state = pagerState,
            contentPadding = PaddingValues(0.dp),
            pageSpacing = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("anime_hero_banner_pager")
        ) { pageIdx ->
            val slide = slides[pageIdx]
            val clampedX = slide.item.focusX.coerceIn(0, 100)
            val clampedY = slide.item.focusY.coerceIn(0, 100)
            val zoomScale = slide.item.backdropZoom.coerceIn(0.5f, 2.5f)
            val horizontalBias = ((clampedX / 50f) - 1f).coerceIn(-1f, 1f)
            val verticalBias = if (clampedY == 50) {
                -0.35f
            } else {
                ((clampedY / 50f) - 1f).coerceIn(-1f, 1f)
            }
            val heroAlignment = remember(horizontalBias, verticalBias) {
                BiasAlignment(horizontalBias = horizontalBias, verticalBias = verticalBias)
            }
            val isPortraitFallback = slide.item.overrideBackdrop.isBlank() ||
                slide.resolvedBackdrop == slide.resolvedPoster
            val isZoomedOut = zoomScale < 0.99f
            val useFitMode = isPortraitFallback || isZoomedOut
            val effectiveScale = if (isZoomedOut) (0.65f + zoomScale * 0.35f) else zoomScale

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(232.dp)
                    .clipToBounds()
                    .background(Color(0xFF0E1016))
                    .clickable { onWatchClick(slide) }
                    .testTag("anime_hero_slide_$pageIdx")
            ) {
                val heroImg = slide.resolvedBackdrop
                if (heroImg.isNotBlank()) {
                    if (useFitMode) {
                        OptimizedAsyncImage(
                            imageUrl = heroImg,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            alignment = heroAlignment,
                            maxDecodeSizePx = 400,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    alpha = 0.28f
                                    scaleX = 1.15f
                                    scaleY = 1.15f
                                }
                        )
                    }
                    OptimizedAsyncImage(
                        imageUrl = heroImg,
                        contentDescription = slide.cleanTitleText,
                        contentScale = if (useFitMode) ContentScale.Fit else ContentScale.Crop,
                        alignment = when {
                            isPortraitFallback -> Alignment.CenterEnd
                            isZoomedOut -> Alignment.Center
                            else -> heroAlignment
                        },
                        maxDecodeSizePx = 720,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = effectiveScale
                                scaleY = effectiveScale
                                transformOrigin = TransformOrigin(clampedX / 100f, clampedY / 100f)
                            }
                    )
                }

                // Bottom cinematic fade into background
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0.0f to Color.Black.copy(alpha = 0.08f),
                                    0.42f to Color.Black.copy(alpha = 0.28f),
                                    0.78f to AnimeBgDark.copy(alpha = 0.88f),
                                    1.0f to AnimeBgDark
                                )
                            )
                        )
                )

                // MovieBox-style floating bottom info strip with 2:3 mini poster + title/meta + circular green Play button
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    // Dark translucent emerald glass card behind title & play button
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = AnimeSurfaceCard,
                        border = BorderStroke(1.dp, SpecularGlassBorderBrush),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(64.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(start = 68.dp, end = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    text = slide.cleanTitleText,
                                    color = AnimeTextPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(3.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        imageVector = if (slide.isMovie) Icons.Default.Movie else Icons.Default.LiveTv,
                                        contentDescription = null,
                                        tint = AnimeTextSecondary,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = slide.primaryGenreSubtitle,
                                        color = AnimeTextSecondary,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(10.dp))

                            // Circular emerald green Play button
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(AnimeEmerald)
                                    .liquidGlassTouchFeedback()
                                    .clickable { onWatchClick(slide) }
                                    .testTag("anime_hero_watch_btn_$pageIdx"),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = "Watch ${slide.cleanTitleText}",
                                    tint = AnimeEmeraldDark,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        }
                    }

                    // Small 2:3 mini poster thumbnail overlapping neatly on bottom-left
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = 10.dp, bottom = 6.dp)
                            .width(48.dp)
                            .shadow(8.dp, RoundedCornerShape(7.dp))
                            .clip(RoundedCornerShape(7.dp))
                            .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(7.dp))
                    ) {
                        AnimePosterArtwork(
                            title = slide.cleanTitleText,
                            imageUrl = slide.resolvedPoster,
                            aspectRatio = "2:3",
                            focusX = 50,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }

        // Subtle page indicator dots
        if (slides.size > 1) {
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                repeat(slides.size) { dotIdx ->
                    val isSelected = pagerState.currentPage == dotIdx
                    val dotWidth by animateDpAsState(
                        targetValue = if (isSelected) 16.dp else 5.dp,
                        label = "hero_dot_w"
                    )
                    Box(
                        modifier = Modifier
                            .height(5.dp)
                            .width(dotWidth)
                            .clip(CircleShape)
                            .background(
                                if (isSelected) AnimeEmerald else Color.White.copy(alpha = 0.26f)
                            )
                            .clickable {
                                coroutineScope.launch {
                                    pagerState.animateScrollToPage(dotIdx)
                                }
                            }
                    )
                }
            }
        }
    }
}
