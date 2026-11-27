package com.example.network

import android.app.WallpaperManager
import android.content.ContentValues
import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

data class SavedMediaResult(
    val uri: Uri,
    val fileName: String,
    val mimeType: String,
    val isGif: Boolean
)

class MediaGalleryDownloader(
    private val context: Context,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
) {

    suspend fun downloadToGallery(
        imageUrl: String,
        title: String,
        refererUrl: String? = null,
        forceGif: Boolean = false
    ): Result<SavedMediaResult> = withContext(Dispatchers.IO) {
        try {
            val requestBuilder = Request.Builder()
                .url(imageUrl)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36"
                )
                .header("Accept", "image/avif,image/webp,image/apng,image/gif,image/*,*/*;q=0.8")

            if (!refererUrl.isNullOrBlank() && refererUrl.startsWith("http")) {
                requestBuilder.header("Referer", refererUrl)
            }

            client.newCall(requestBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(IOException("HTTP_${response.code}"))
                }

                val bytes = response.body?.bytes()
                    ?: return@withContext Result.failure(IOException("EMPTY_IMAGE"))
                if (bytes.isEmpty()) {
                    return@withContext Result.failure(IOException("EMPTY_IMAGE"))
                }

                val headerContentType = response.header("Content-Type").orEmpty().lowercase()
                val detectedMime = detectMimeType(
                    bytes = bytes,
                    headerContentType = headerContentType,
                    url = imageUrl,
                    forceGif = forceGif
                )
                val extension = extensionForMime(detectedMime)
                val isGif = detectedMime == "image/gif"
                val sanitizedTitle = title
                    .replace(Regex("[^a-zA-Z0-9\\u0980-\\u09FF_-]"), "_")
                    .trim('_')
                    .take(36)
                    .ifBlank { if (isGif) "anim_gif" else "image" }

                val fileName = "CleanRead_${sanitizedTitle}_${System.currentTimeMillis()}.$extension"
                val savedUri = saveBytesToMediaStore(bytes, fileName, detectedMime)

                Result.success(
                    SavedMediaResult(
                        uri = savedUri,
                        fileName = fileName,
                        mimeType = detectedMime,
                        isGif = isGif
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun setAsWallpaper(imageUrl: String, refererUrl: String? = null): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val requestBuilder = Request.Builder()
                    .url(imageUrl)
                    .header(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36"
                    )
                if (!refererUrl.isNullOrBlank() && refererUrl.startsWith("http")) {
                    requestBuilder.header("Referer", refererUrl)
                }

                client.newCall(requestBuilder.build()).execute().use { response ->
                    if (!response.isSuccessful) {
                        return@withContext Result.failure(IOException("HTTP_${response.code}"))
                    }
                    val bytes = response.body?.bytes()
                        ?: return@withContext Result.failure(IOException("EMPTY_IMAGE"))
                    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        ?: return@withContext Result.failure(IOException("DECODE_FAILED"))
                    WallpaperManager.getInstance(context).setBitmap(bitmap)
                    Result.success(Unit)
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    private fun saveBytesToMediaStore(bytes: ByteArray, fileName: String, mimeType: String): Uri {
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_PICTURES}/CleanRead"
                )
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }

            val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val itemUri = resolver.insert(collection, values)
                ?: throw IOException("MEDIASTORE_INSERT_FAILED")

            resolver.openOutputStream(itemUri)?.use { out ->
                out.write(bytes)
                out.flush()
            } ?: throw IOException("MEDIASTORE_STREAM_FAILED")

            val completedValues = ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING, 0)
            }
            resolver.update(itemUri, completedValues, null, null)
            return itemUri
        } else {
            @Suppress("DEPRECATION")
            val picturesDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                "CleanRead"
            )
            if (!picturesDir.exists()) {
                picturesDir.mkdirs()
            }
            val targetFile = File(picturesDir, fileName)
            FileOutputStream(targetFile).use { out ->
                out.write(bytes)
                out.flush()
            }
            MediaScannerConnection.scanFile(
                context,
                arrayOf(targetFile.absolutePath),
                arrayOf(mimeType),
                null
            )
            return Uri.fromFile(targetFile)
        }
    }

    internal fun detectMimeType(
        bytes: ByteArray,
        headerContentType: String,
        url: String,
        forceGif: Boolean
    ): String {
        // Check magic bytes first for accurate GIF / PNG / WEBP / JPEG detection
        if (bytes.size >= 6) {
            val h0 = bytes[0].toInt() and 0xFF
            val h1 = bytes[1].toInt() and 0xFF
            val h2 = bytes[2].toInt() and 0xFF
            val h3 = bytes[3].toInt() and 0xFF

            // GIF87a or GIF89a
            if (h0 == 0x47 && h1 == 0x49 && h2 == 0x46 && h3 == 0x38) {
                return "image/gif"
            }
            // PNG
            if (h0 == 0x89 && h1 == 0x50 && h2 == 0x4E && h3 == 0x47) {
                return "image/png"
            }
            // JPEG
            if (h0 == 0xFF && h1 == 0xD8 && h2 == 0xFF) {
                return "image/jpeg"
            }
            // RIFF....WEBP
            if (bytes.size >= 12 && h0 == 0x52 && h1 == 0x49 && h2 == 0x46 && h3 == 0x46) {
                val w0 = bytes[8].toInt() and 0xFF
                val w1 = bytes[9].toInt() and 0xFF
                val w2 = bytes[10].toInt() and 0xFF
                val w3 = bytes[11].toInt() and 0xFF
                if (w0 == 0x57 && w1 == 0x45 && w2 == 0x42 && w3 == 0x50) {
                    return "image/webp"
                }
            }
        }

        val lowerUrl = url.substringBefore("?").lowercase()
        return when {
            forceGif || headerContentType.contains("gif") || lowerUrl.endsWith(".gif") -> "image/gif"
            headerContentType.contains("png") || lowerUrl.endsWith(".png") -> "image/png"
            headerContentType.contains("webp") || lowerUrl.endsWith(".webp") -> "image/webp"
            else -> "image/jpeg"
        }
    }

    private fun extensionForMime(mimeType: String): String = when (mimeType) {
        "image/gif" -> "gif"
        "image/png" -> "png"
        "image/webp" -> "webp"
        else -> "jpg"
    }
}
