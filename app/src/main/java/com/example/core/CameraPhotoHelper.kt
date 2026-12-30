package com.example.core

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import java.io.File

private const val TAG = "CameraPhotoHelper"

fun createCameraPhotoUri(context: Context): Uri {
    val photosDir = File(context.cacheDir, "camera_photos").apply {
        if (!exists()) {
            mkdirs()
        }
        runCatching {
            val cutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
            listFiles()?.forEach { f ->
                if (f.isFile && f.lastModified() in 1 until cutoff) {
                    f.delete()
                }
            }
        }
    }
    val photoFile = File(photosDir, "yafatou_cam_${System.currentTimeMillis()}.jpg")
    val authority = "${context.packageName}.fileprovider"
    return FileProvider.getUriForFile(context, authority, photoFile)
}

@Composable
fun rememberCameraPhotoLauncher(
    context: Context,
    onPhotoCaptured: (Uri) -> Unit,
    onError: (String) -> Unit
): () -> Unit {
    val currentOnPhotoCaptured by rememberUpdatedState(onPhotoCaptured)
    val currentOnError by rememberUpdatedState(onError)
    var pendingPhotoUriString by rememberSaveable { mutableStateOf<String?>(null) }

    val takePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val uriString = pendingPhotoUriString
        pendingPhotoUriString = null
        if (success && !uriString.isNullOrBlank()) {
            val capturedUri = uriString.toUri()
            Log.d(TAG, "Camera photo captured successfully: $capturedUri")
            currentOnPhotoCaptured(capturedUri)
        } else {
            Log.d(TAG, "Camera photo capture cancelled or returned false.")
            cleanupTempUriIfPossible(context, uriString)
        }
    }

    fun startCameraCapture() {
        runCatching {
            val photoUri = createCameraPhotoUri(context)
            pendingPhotoUriString = photoUri.toString()
            takePictureLauncher.launch(photoUri)
        }.onFailure { err ->
            Log.e(TAG, "Failed to launch camera capture", err)
            cleanupTempUriIfPossible(context, pendingPhotoUriString)
            pendingPhotoUriString = null
            val message = when (err) {
                is ActivityNotFoundException -> "Aucune application appareil photo détectée sur cet appareil."
                is SecurityException -> "Permission caméra refusée par le système."
                else -> err.localizedMessage ?: "Impossible d'ouvrir la caméra."
            }
            currentOnError(message)
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startCameraCapture()
        } else {
            Log.w(TAG, "CAMERA runtime permission denied by user.")
            currentOnError("Permission caméra requise pour prendre une photo.")
        }
    }

    return {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            startCameraCapture()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }
}

private fun cleanupTempUriIfPossible(context: Context, uriString: String?) {
    if (uriString.isNullOrBlank()) return
    runCatching {
        val uri = uriString.toUri()
        val fileName = uri.lastPathSegment ?: return
        val file = File(File(context.cacheDir, "camera_photos"), fileName)
        if (file.exists() && file.length() == 0L) {
            file.delete()
        }
    }
}
