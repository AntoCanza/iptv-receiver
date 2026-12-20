package io.github.antocanza.iptvreceiver.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import io.github.antocanza.iptvreceiver.R
import io.github.antocanza.iptvreceiver.ReceiverApplication
import io.github.antocanza.iptvreceiver.model.CatalogItem
import io.github.antocanza.iptvreceiver.model.ContentType
import io.github.antocanza.iptvreceiver.model.artworkUrls

@Composable
internal fun CatalogArtwork(item: CatalogItem, modifier: Modifier = Modifier, visible: Boolean = true) {
    ProviderArtwork(item.artworkUrls, modifier, visible,
        ratio = if (item.type == ContentType.LIVE) 16f / 9 else 2f / 3,
        fit = item.type == ContentType.LIVE, fallbackIcon = item.type.symbol())
}

@Composable
internal fun ProviderArtwork(
    candidates: List<String>,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
    ratio: Float = 16f / 9,
    fit: Boolean = false,
    @DrawableRes fallbackIcon: Int = R.drawable.ic_movie,
) {
    val context = LocalContext.current
    val application = context.applicationContext as ReceiverApplication
    var candidateIndex by remember(candidates) { mutableIntStateOf(0) }
    val current = candidates.getOrNull(candidateIndex)
    val placeholder = painterResource(R.drawable.artwork_placeholder)
    var artworkInViewport by remember(candidates) { mutableStateOf(false) }
    val bounds = modifier.fillMaxWidth().aspectRatio(ratio)
        .onGloballyPositioned { coordinates ->
            val clipped = coordinates.boundsInWindow()
            artworkInViewport = clipped.width > 0f && clipped.height > 0f
        }
    if (current == null) {
        val colors = MaterialTheme.colorScheme
        Box(bounds.background(Brush.linearGradient(listOf(colors.surfaceContainerHighest, colors.surfaceContainerLow))),
            contentAlignment = Alignment.Center) {
            Icon(painterResource(fallbackIcon), null, Modifier.size(if (fit) 28.dp else 36.dp), tint = colors.secondary)
        }
        return
    }
    if (!visible || !artworkInViewport) {
        // Lazy layouts may precompose off-screen cells; do not create a Coil request for those cells.
        Image(placeholder, contentDescription = null, modifier = bounds, contentScale = ContentScale.Crop)
        return
    }
    val request = remember(current, context) { ImageRequest.Builder(context).data(current).crossfade(true).build() }
    AsyncImage(model = request, imageLoader = application.artworkLoader, contentDescription = null,
        placeholder = placeholder, error = placeholder, fallback = placeholder,
        modifier = if (fit) bounds.background(MaterialTheme.colorScheme.surfaceContainerHighest) else bounds,
        contentScale = if (fit) ContentScale.Fit else ContentScale.Crop,
        onError = { if (current == candidates.getOrNull(candidateIndex)) candidateIndex++ })
}
