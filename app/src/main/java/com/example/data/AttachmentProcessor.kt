package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import com.example.model.AttachmentKind
import com.example.model.MediaAttachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

private const val MAX_INLINE_BYTES = 18 * 1024 * 1024L // < 20MB Gemini inline cap
private const val MAX_TEXT_CHARS = 120_000

object AttachmentProcessor {

    private val textExtensions = setOf(
        "txt", "md", "markdown", "csv", "json", "xml", "html", "htm",
        "kt", "kts", "java", "py", "js", "jsx", "ts", "tsx", "css",
        "sql", "dart", "yaml", "yml", "gradle", "properties", "sh"
    )

    suspend fun loadAttachment(context: Context, uri: Uri): Result<MediaAttachment> =
        withContext(Dispatchers.IO) {
            runCatching {
                val resolver = context.contentResolver
                val mimeType = resolver.getType(uri) ?: inferMimeFromName(resolveFileName(context, uri))
                val fileName = resolveFileName(context, uri)
                val ext = fileName.substringAfterLast('.', "").lowercase()

                val kind = when {
                    mimeType.startsWith("image/") -> AttachmentKind.IMAGE
                    mimeType.startsWith("video/") -> AttachmentKind.VIDEO
                    mimeType == "application/pdf" || ext == "pdf" -> AttachmentKind.PDF
                    else -> AttachmentKind.CODE_OR_TEXT
                }

                when (kind) {
                    AttachmentKind.CODE_OR_TEXT -> {
                        val rawBytes = resolver.openInputStream(uri)?.use { stream ->
                            val buffer = ByteArrayOutputStream()
                            val chunk = ByteArray(8192)
                            var total = 0L
                            while (true) {
                                val read = stream.read(chunk)
                                if (read <= 0) break
                                total += read
                                if (total > 4 * 1024 * 1024L) {
                                    throw IllegalArgumentException("Fichier texte trop volumineux (max 4 Mo).")
                                }
                                buffer.write(chunk, 0, read)
                            }
                            buffer.toByteArray()
                        } ?: throw IllegalStateException("Impossible de lire le fichier.")
                        val text = rawBytes.toString(Charsets.UTF_8).take(MAX_TEXT_CHARS)
                        MediaAttachment(
                            uriString = uri.toString(),
                            displayName = fileName,
                            mimeType = mimeType.ifBlank { "text/plain" },
                            sizeBytes = rawBytes.size.toLong(),
                            kind = AttachmentKind.CODE_OR_TEXT,
                            extractedText = text,
                            inlineBytes = null
                        )
                    }

                    AttachmentKind.IMAGE -> {
                        val rawBytes = readBoundedBytes(resolver.openInputStream(uri), MAX_INLINE_BYTES)
                        val compressed = compressBitmapIfNeeded(rawBytes)
                        MediaAttachment(
                            uriString = uri.toString(),
                            displayName = fileName,
                            mimeType = "image/jpeg",
                            sizeBytes = compressed.size.toLong(),
                            kind = AttachmentKind.IMAGE,
                            extractedText = null,
                            inlineBytes = compressed
                        )
                    }

                    AttachmentKind.PDF, AttachmentKind.VIDEO -> {
                        val bytes = readBoundedBytes(resolver.openInputStream(uri), MAX_INLINE_BYTES)
                        val normalizedMime = when {
                            kind == AttachmentKind.PDF -> "application/pdf"
                            mimeType.startsWith("video/") -> mimeType
                            else -> "video/mp4"
                        }
                        MediaAttachment(
                            uriString = uri.toString(),
                            displayName = fileName,
                            mimeType = normalizedMime,
                            sizeBytes = bytes.size.toLong(),
                            kind = kind,
                            extractedText = null,
                            inlineBytes = bytes
                        )
                    }
                }
            }
        }

    fun decodeBitmap(attachment: MediaAttachment): Bitmap? {
        val bytes = attachment.inlineBytes ?: return null
        return try {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun readBoundedBytes(stream: java.io.InputStream?, maxBytes: Long): ByteArray {
        val input = stream ?: throw IllegalStateException("Flux fichier indisponible.")
        return input.use {
            val buffer = ByteArrayOutputStream()
            val chunk = ByteArray(16_384)
            var total = 0L
            while (true) {
                val read = it.read(chunk)
                if (read <= 0) break
                total += read
                if (total > maxBytes) {
                    throw IllegalArgumentException("Média trop volumineux (limite 18 Mo pour l'analyse IA).")
                }
                buffer.write(chunk, 0, read)
            }
            buffer.toByteArray()
        }
    }

    private fun compressBitmapIfNeeded(raw: ByteArray): ByteArray {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        try {
            BitmapFactory.decodeByteArray(raw, 0, raw.size, opts)
        } catch (_: OutOfMemoryError) {
            return raw
        }
        val maxDim = maxOf(opts.outWidth, opts.outHeight)
        var sampleSize = 1
        while (maxDim > 0 && maxDim / sampleSize > 1600) {
            sampleSize *= 2
        }
        var decoded: Bitmap? = null
        while (sampleSize <= 16) {
            try {
                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
                decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size, decodeOpts)
                break
            } catch (_: OutOfMemoryError) {
                sampleSize *= 2
            }
        }
        val safeDecoded = decoded ?: return raw
        val upright = applyExifOrientation(raw, safeDecoded)
        val out = ByteArrayOutputStream()
        return try {
            upright.compress(Bitmap.CompressFormat.JPEG, 88, out)
            out.toByteArray()
        } catch (_: OutOfMemoryError) {
            raw
        } finally {
            if (upright !== safeDecoded) {
                safeDecoded.recycle()
            }
            upright.recycle()
        }
    }

    private fun applyExifOrientation(raw: ByteArray, bitmap: Bitmap): Bitmap {
        val orientation = runCatching {
            ExifInterface(ByteArrayInputStream(raw)).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return try {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        } catch (_: OutOfMemoryError) {
            bitmap
        } catch (_: Exception) {
            bitmap
        }
    }

    private fun resolveFileName(context: Context, uri: Uri): String {
        val queried = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) {
                            cursor.getString(idx)?.takeIf { it.isNotBlank() }
                        } else {
                            null
                        }
                    } else {
                        null
                    }
                }
        }.getOrNull()
        return queried ?: uri.lastPathSegment?.substringAfterLast('/') ?: "document"
    }

    private fun inferMimeFromName(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when {
            ext == "pdf" -> "application/pdf"
            ext in textExtensions -> "text/plain"
            ext == "jpg" || ext == "jpeg" -> "image/jpeg"
            ext == "heic" -> "image/heic"
            ext == "heif" -> "image/heif"
            ext in setOf("png", "webp", "gif") -> "image/$ext"
            ext == "mov" -> "video/quicktime"
            ext in setOf("mp4", "webm") -> "video/$ext"
            else -> "application/octet-stream"
        }
    }
}
