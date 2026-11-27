package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.model.AppLanguage
import com.example.model.ImageSearchItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

private val metadataHttpClient = OkHttpClient.Builder()
    .followRedirects(true)
    .followSslRedirects(true)
    .connectTimeout(8, TimeUnit.SECONDS)
    .readTimeout(8, TimeUnit.SECONDS)
    .build()

data class InspectedImageDetails(
    val width: Int = 0,
    val height: Int = 0,
    val contentLengthBytes: Long? = null,
    val serverMimeType: String? = null
) {
    val resolutionText: String?
        get() = if (width > 0 && height > 0) "${width} × ${height} px" else null

    val aspectRatioText: String?
        get() {
            if (width <= 0 || height <= 0) return null
            val g = gcd(width, height)
            val rw = width / g
            val rh = height / g
            return if (rw <= 32 && rh <= 32) {
                "$rw:$rh"
            } else {
                String.format(Locale.US, "%.2f:1", width.toFloat() / height.toFloat())
            }
        }

    val megapixelsText: String?
        get() {
            if (width <= 0 || height <= 0) return null
            val mp = (width.toLong() * height.toLong()) / 1_000_000.0
            return if (mp >= 0.1) String.format(Locale.US, "%.1f MP", mp) else null
        }

    val fileSizeText: String?
        get() {
            val bytes = contentLengthBytes ?: return null
            if (bytes <= 0) return null
            return when {
                bytes >= 1024 * 1024 -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
                bytes >= 1024 -> String.format(Locale.US, "%d KB", (bytes / 1024.0).roundToInt())
                else -> "$bytes B"
            }
        }

    private fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
}

@Composable
fun FullScreenImagePreviewer(
    items: List<ImageSearchItem>,
    initialIndex: Int,
    imageLoader: ImageLoader,
    downloadingIds: Set<String>,
    language: AppLanguage,
    strings: AppStrings,
    onDismiss: () -> Unit,
    onDownload: (ImageSearchItem) -> Unit,
    onSetWallpaper: ((ImageSearchItem) -> Unit)? = null,
    onCopyLink: (ImageSearchItem) -> Unit,
    onShare: (ImageSearchItem) -> Unit,
    onOpenInBrowser: ((ImageSearchItem) -> Unit)? = null,
    onSearchSimilar: ((ImageSearchItem) -> Unit)? = null
) {
    if (items.isEmpty()) return

    var currentIndex by remember(initialIndex, items.size) {
        mutableIntStateOf(initialIndex.coerceIn(0, items.lastIndex))
    }
    val item = items[currentIndex.coerceIn(0, items.lastIndex)]
    val isDownloading = downloadingIds.contains(item.id)
    val isBengali = language == AppLanguage.BENGALI

    var scale by remember(item.id) { mutableFloatStateOf(1f) }
    var offsetX by remember(item.id) { mutableFloatStateOf(0f) }
    var offsetY by remember(item.id) { mutableFloatStateOf(0f) }
    var showDetailsCard by remember { mutableStateOf(true) }
    var showControlsOverlay by remember { mutableStateOf(true) }
    var isImageLoading by remember(item.id) { mutableStateOf(true) }

    var inspectedDetails by remember(item.id) {
        mutableStateOf(
            InspectedImageDetails(
                width = item.width,
                height = item.height
            )
        )
    }

    // Fetch file size & server MIME type asynchronously via HTTP HEAD request
    LaunchedEffect(item.imageUrl) {
        val remoteMeta = withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url(item.imageUrl)
                    .head()
                    .header(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36"
                    )
                    .build()
                metadataHttpClient.newCall(req).execute().use { resp ->
                    val len = resp.header("Content-Length")?.toLongOrNull()
                    val type = resp.header("Content-Type")?.substringBefore(";")?.trim()
                    len to type
                }
            }.getOrNull()
        }
        if (remoteMeta != null) {
            inspectedDetails = inspectedDetails.copy(
                contentLengthBytes = remoteMeta.first ?: inspectedDetails.contentLengthBytes,
                serverMimeType = remoteMeta.second ?: inspectedDetails.serverMimeType
            )
        }
    }

    fun applyZoom(newScale: Float) {
        val clamped = newScale.coerceIn(1f, 5f)
        scale = clamped
        if (clamped <= 1.02f) {
            offsetX = 0f
            offsetY = 0f
        }
    }

    val context = LocalContext.current

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Surface(
            color = Color(0xF80B0E11),
            modifier = Modifier
                .fillMaxSize()
                .testTag("fullscreen_image_previewer")
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // Interactive Pinch-to-Zoom + Double-Tap-to-Zoom Image Canvas
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(item.id) {
                            detectTapGestures(
                                onDoubleTap = {
                                    when {
                                        scale < 1.8f -> applyZoom(2.5f)
                                        scale < 3.4f -> applyZoom(4f)
                                        else -> applyZoom(1f)
                                    }
                                },
                                onTap = {
                                    showControlsOverlay = !showControlsOverlay
                                }
                            )
                        }
                        .pointerInput(item.id) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val updated = (scale * zoom).coerceIn(1f, 5f)
                                scale = updated
                                if (updated > 1.02f) {
                                    offsetX += pan.x
                                    offsetY += pan.y
                                } else {
                                    offsetX = 0f
                                    offsetY = 0f
                                }
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(item.imageUrl)
                            .crossfade(true)
                            .build(),
                        imageLoader = imageLoader,
                        contentDescription = item.title,
                        contentScale = ContentScale.Fit,
                        onSuccess = { success ->
                            isImageLoading = false
                            val drawable = success.result.drawable
                            val dw = drawable.intrinsicWidth
                            val dh = drawable.intrinsicHeight
                            if (dw > 0 && dh > 0 && (inspectedDetails.width <= 0 || inspectedDetails.height <= 0)) {
                                inspectedDetails = inspectedDetails.copy(width = dw, height = dh)
                            }
                        },
                        onError = {
                            isImageLoading = false
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(
                                scaleX = scale,
                                scaleY = scale,
                                translationX = offsetX,
                                translationY = offsetY
                            )
                            .testTag("preview_zoomable_image")
                    )

                    if (isImageLoading) {
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(42.dp)
                        )
                    }
                }

                // Top Bar Overlay: Title, Counter, Info toggle, Close button
                AnimatedVisibility(
                    visible = showControlsOverlay,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.align(Alignment.TopCenter)
                ) {
                    Surface(
                        color = Color(0xCC0E1217),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = MaterialTheme.colorScheme.secondary
                                    ) {
                                        Text(
                                            text = item.formatLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                    if (items.size > 1) {
                                        Text(
                                            text = "${currentIndex + 1} / ${items.size}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = Color(0xFFD0D7DE)
                                        )
                                    }
                                    inspectedDetails.resolutionText?.let { res ->
                                        Text(
                                            text = "• $res",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color(0xFFB0BAC5)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { showDetailsCard = !showDetailsCard },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("toggle_image_details_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Info,
                                        contentDescription = "Image details",
                                        tint = if (showDetailsCard) {
                                            MaterialTheme.colorScheme.secondary
                                        } else {
                                            Color.White
                                        }
                                    )
                                }

                                IconButton(
                                    onClick = onDismiss,
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("close_image_preview_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = "Close",
                                        tint = Color.White
                                    )
                                }
                            }
                        }
                    }
                }

                // Previous / Next image navigation arrows when browsing a list
                AnimatedVisibility(
                    visible = showControlsOverlay && items.size > 1,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (currentIndex > 0) {
                            Surface(
                                onClick = { currentIndex -= 1 },
                                shape = CircleShape,
                                color = Color(0xAA161B22),
                                border = BorderStroke(1.dp, Color(0xFF30363D)),
                                modifier = Modifier
                                    .size(44.dp)
                                    .testTag("prev_image_button")
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                        contentDescription = "Previous image",
                                        tint = Color.White
                                    )
                                }
                            }
                        } else {
                            Spacer(modifier = Modifier.size(44.dp))
                        }

                        if (currentIndex < items.lastIndex) {
                            Surface(
                                onClick = { currentIndex += 1 },
                                shape = CircleShape,
                                color = Color(0xAA161B22),
                                border = BorderStroke(1.dp, Color(0xFF30363D)),
                                modifier = Modifier
                                    .size(44.dp)
                                    .testTag("next_image_button")
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                        contentDescription = "Next image",
                                        tint = Color.White
                                    )
                                }
                            }
                        }
                    }
                }

                // Bottom Overlay: Zoom Controls Pill + Image Details Inspector Card + Action Panel
                AnimatedVisibility(
                    visible = showControlsOverlay,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // Interactive Zoom Control Bar (- | 100% | + | Reset)
                        Surface(
                            shape = CircleShape,
                            color = Color(0xDD161B22),
                            border = BorderStroke(1.dp, Color(0xFF30363D))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                IconButton(
                                    onClick = { applyZoom(scale - 0.5f) },
                                    enabled = scale > 1.01f,
                                    modifier = Modifier
                                        .size(36.dp)
                                        .testTag("zoom_out_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Remove,
                                        contentDescription = "Zoom Out",
                                        tint = if (scale > 1.01f) Color.White else Color(0xFF6E7681),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }

                                Surface(
                                    onClick = {
                                        if (scale < 2f) applyZoom(2f) else applyZoom(1f)
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    color = Color(0xFF21262D),
                                    modifier = Modifier.testTag("zoom_percentage_badge")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.ZoomIn,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.secondary,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Text(
                                            text = "${(scale * 100).roundToInt()}%",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White
                                        )
                                    }
                                }

                                IconButton(
                                    onClick = { applyZoom(scale + 0.5f) },
                                    enabled = scale < 5f,
                                    modifier = Modifier
                                        .size(36.dp)
                                        .testTag("zoom_in_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Add,
                                        contentDescription = "Zoom In",
                                        tint = if (scale < 5f) Color.White else Color(0xFF6E7681),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }

                                if (scale > 1.05f) {
                                    IconButton(
                                        onClick = { applyZoom(1f) },
                                        modifier = Modifier
                                            .size(36.dp)
                                            .testTag("zoom_reset_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.RestartAlt,
                                            contentDescription = "Reset Zoom",
                                            tint = MaterialTheme.colorScheme.secondary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }

                        // Pre-Download Image Details Inspector Panel
                        AnimatedVisibility(visible = showDetailsCard) {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = Color(0xEE161B22),
                                border = BorderStroke(1.dp, Color(0xFF30363D)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("image_details_inspector_card")
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = if (isBengali) "ডাউনলোডের আগে ছবির বিস্তারিত তথ্য" else "Image Details Before Download",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.secondary
                                        )
                                        Text(
                                            text = if (isBengali) "ডাবল-ট্যাপ বা পিঞ্চ করে জুম করুন" else "Pinch or double-tap to zoom",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color(0xFF8B949E)
                                        )
                                    }

                                    HorizontalDivider(color = Color(0xFF282E36), thickness = 1.dp)

                                    // Key Specs Row: Format, Resolution, Aspect Ratio / MP, File Size
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        DetailSpecChip(
                                            label = if (isBengali) "ফরম্যাট" else "Format",
                                            value = inspectedDetails.serverMimeType?.uppercase()
                                                ?: if (item.isGif) "IMAGE/GIF" else "IMAGE/${item.formatLabel}",
                                            modifier = Modifier.weight(1f)
                                        )
                                        DetailSpecChip(
                                            label = if (isBengali) "রেজোলিউশন" else "Dimensions",
                                            value = inspectedDetails.resolutionText
                                                ?: if (isBengali) "লোড হচ্ছে..." else "Inspecting...",
                                            modifier = Modifier.weight(1f)
                                        )
                                        DetailSpecChip(
                                            label = if (isBengali) "সাইজ ও অনুপাত" else "Size & Ratio",
                                            value = listOfNotNull(
                                                inspectedDetails.fileSizeText,
                                                inspectedDetails.aspectRatioText,
                                                inspectedDetails.megapixelsText
                                            ).joinToString(" • ").ifBlank { item.formatLabel },
                                            modifier = Modifier.weight(1.1f)
                                        )
                                    }

                                    // Source Website & Direct File URL
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "${if (isBengali) "সোর্স ওয়েবসাইট" else "Source"}: ${item.sourceDomain}",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = Color(0xFFE6EDF3),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = item.imageUrl,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = Color(0xFF8B949E),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Primary Download & Action Buttons Card
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = Color(0xF21A1F26),
                            border = BorderStroke(1.dp, Color(0xFF30363D)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Button(
                                    onClick = { onDownload(item) },
                                    enabled = !isDownloading,
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.secondary,
                                        contentColor = Color.White
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(50.dp)
                                        .testTag("modal_download_gallery_button")
                                ) {
                                    if (isDownloading) {
                                        CircularProgressIndicator(
                                            color = Color.White,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(strings.downloadingLabel)
                                    } else {
                                        Icon(
                                            imageVector = Icons.Filled.Download,
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        val sizeSuffix = inspectedDetails.fileSizeText?.let { " • $it" }.orEmpty()
                                        Text(
                                            text = "${strings.downloadToGallery} (${item.formatLabel}$sizeSuffix)",
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (!item.isGif && onSetWallpaper != null) {
                                        OutlinedButton(
                                            onClick = { onSetWallpaper(item) },
                                            shape = RoundedCornerShape(12.dp),
                                            border = BorderStroke(1.dp, Color(0xFF3A4450)),
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(44.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Wallpaper,
                                                contentDescription = null,
                                                tint = Color.White,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = strings.setWallpaperLabel,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = Color.White,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }

                                    if (onSearchSimilar != null) {
                                        OutlinedButton(
                                            onClick = { onSearchSimilar(item) },
                                            shape = RoundedCornerShape(12.dp),
                                            border = BorderStroke(1.dp, Color(0xFF3A4450)),
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(44.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Search,
                                                contentDescription = null,
                                                tint = Color.White,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = strings.searchSimilarLabel,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = Color.White,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceEvenly
                                ) {
                                    IconButton(
                                        onClick = { onCopyLink(item) },
                                        modifier = Modifier.minimumInteractiveComponentSize()
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.ContentCopy,
                                            contentDescription = strings.copyImageLink,
                                            tint = Color.White
                                        )
                                    }
                                    IconButton(
                                        onClick = { onShare(item) },
                                        modifier = Modifier.minimumInteractiveComponentSize()
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Share,
                                            contentDescription = strings.shareText,
                                            tint = Color.White
                                        )
                                    }
                                    if (onOpenInBrowser != null) {
                                        IconButton(
                                            onClick = { onOpenInBrowser(item) },
                                            modifier = Modifier.minimumInteractiveComponentSize()
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.OpenInBrowser,
                                                contentDescription = strings.openSourceInBrowser,
                                                tint = Color.White
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailSpecChip(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = Color(0xFF21262D),
        border = BorderStroke(1.dp, Color(0xFF30363D)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFF8B949E),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
