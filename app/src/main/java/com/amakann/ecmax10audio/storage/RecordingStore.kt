package com.amakann.ecmax10audio.storage

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.amakann.ecmax10audio.device.ChannelMode
import com.amakann.ecmax10audio.device.OutputFormat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RecordingStore(private val context: Context) {

    private val cacheDir: File
        get() = File(context.cacheDir, "recordings").also { it.mkdirs() }

    fun createTempFile(mode: ChannelMode, format: OutputFormat): File {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val modeTag = when (mode) {
            ChannelMode.AMBISONIC -> "ambix"
            ChannelMode.BINAURAL -> "binaural"
            ChannelMode.STEREO -> "stereo"
            ChannelMode.MONO -> "mono"
        }
        val name = "AX10_${stamp}_$modeTag.${format.extension}"
        return File(cacheDir, name)
    }

    fun publishToMediaStore(tempFile: File, mimeType: String): Uri? {
        val resolver = context.contentResolver
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }

        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, tempFile.name)
            put(MediaStore.Audio.Media.MIME_TYPE, mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/ECM-AX10")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
        }

        val uri = resolver.insert(collection, values) ?: return null
        resolver.openOutputStream(uri)?.use { out ->
            tempFile.inputStream().use { input -> input.copyTo(out) }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.Audio.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        }
        tempFile.delete()
        return uri
    }

    fun mimeFor(format: OutputFormat): String = when (format) {
        OutputFormat.WAV -> "audio/wav"
        OutputFormat.M4A -> "audio/mp4"
        OutputFormat.OPUS -> "audio/ogg"
    }
}
