package com.cliphub.service

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/**
 * Publica el archivo descargado en el almacenamiento público del teléfono para
 * que aparezca en la galería y en el reproductor de música, igual que hace
 * ClipHub. En Android 10+ se usa MediaStore; en versiones anteriores se copia
 * a la carpeta pública y se notifica al escáner de medios.
 */
object MediaStoreSaver {

    private const val FOLDER = "ClipHub"

    fun publish(context: Context, sourceFile: File, displayName: String, isAudio: Boolean): String {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                publishViaMediaStore(context, sourceFile, displayName, isAudio)
            } else {
                publishLegacy(context, sourceFile, displayName, isAudio)
            }
        } catch (e: Exception) {
            e.printStackTrace()
            sourceFile.absolutePath
        }
    }

    private fun publishViaMediaStore(
        context: Context,
        sourceFile: File,
        displayName: String,
        isAudio: Boolean
    ): String {
        val collection = if (isAudio)
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        else
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

        val relativePath = if (isAudio)
            "${Environment.DIRECTORY_MUSIC}/$FOLDER"
        else
            "${Environment.DIRECTORY_MOVIES}/$FOLDER"

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeTypeFor(displayName, isAudio))
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val resolver = context.contentResolver
        val uri = resolver.insert(collection, values) ?: return sourceFile.absolutePath

        resolver.openOutputStream(uri)?.use { output ->
            sourceFile.inputStream().use { input -> input.copyTo(output, 64 * 1024) }
        }

        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        resolver.update(uri, values, null, null)

        sourceFile.delete()
        return uri.toString()
    }

    private fun publishLegacy(
        context: Context,
        sourceFile: File,
        displayName: String,
        isAudio: Boolean
    ): String {
        val baseDir = Environment.getExternalStoragePublicDirectory(
            if (isAudio) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES
        )
        val targetDir = File(baseDir, FOLDER).apply { mkdirs() }
        val target = File(targetDir, displayName)

        sourceFile.inputStream().use { input ->
            target.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
        }
        sourceFile.delete()

        MediaScannerConnection.scanFile(
            context, arrayOf(target.absolutePath), arrayOf(mimeTypeFor(displayName, isAudio)), null
        )
        return target.absolutePath
    }

    private fun mimeTypeFor(fileName: String, isAudio: Boolean): String {
        return when (fileName.substringAfterLast('.', "").lowercase()) {
            "mp3"  -> "audio/mpeg"
            "m4a"  -> "audio/mp4"
            "aac"  -> "audio/aac"
            "opus", "ogg" -> "audio/ogg"
            "webm" -> if (isAudio) "audio/webm" else "video/webm"
            "mkv"  -> "video/x-matroska"
            "jpg", "jpeg" -> "image/jpeg"
            else   -> if (isAudio) "audio/mp4" else "video/mp4"
        }
    }
}
