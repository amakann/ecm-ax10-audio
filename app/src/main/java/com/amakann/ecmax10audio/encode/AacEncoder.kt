package com.amakann.ecmax10audio.encode

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/**
 * AAC-LC → M4A via MediaCodec + MediaMuxer (2ch/mono only).
 */
class AacEncoder(
    private val file: File,
    private val sampleRateHz: Int,
    private val channelCount: Int,
) : AudioEncoder {

    private val codec: MediaCodec
    private val muxer: MediaMuxer
    private var trackIndex = -1
    private var muxerStarted = false
    private var presentationUs = 0L
    private val bufferInfo = MediaCodec.BufferInfo()

    init {
        require(channelCount in 1..2) { "AAC encoder supports mono/stereo only" }
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRateHz, channelCount)
        format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        format.setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, channelCount * 4096 * 2)

        codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    }

    override fun writeFrames(floatInterleaved: FloatArray, frameCount: Int) {
        val samples = frameCount * channelCount
        val pcm = ByteBuffer.allocate(samples * 2)
        for (i in 0 until samples) {
            val v = (floatInterleaved[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
            pcm.putShort(v)
        }
        pcm.flip()
        feedInput(pcm, frameCount)
        drain(endOfStream = false)
    }

    override fun finish(): File {
        feedEos()
        drain(endOfStream = true)
        runCatching { codec.stop() }
        runCatching { codec.release() }
        if (muxerStarted) runCatching { muxer.stop() }
        runCatching { muxer.release() }
        return file
    }

    override fun cancel() {
        runCatching { codec.stop() }
        runCatching { codec.release() }
        runCatching { muxer.release() }
        file.delete()
    }

    private fun feedInput(pcm: ByteBuffer, frameCount: Int) {
        val inIndex = codec.dequeueInputBuffer(10_000)
        if (inIndex < 0) return
        val inBuf = codec.getInputBuffer(inIndex) ?: return
        inBuf.clear()
        inBuf.put(pcm)
        val bytes = pcm.limit()
        codec.queueInputBuffer(inIndex, 0, bytes, presentationUs, 0)
        presentationUs += frameCount * 1_000_000L / sampleRateHz
    }

    private fun feedEos() {
        val inIndex = codec.dequeueInputBuffer(10_000)
        if (inIndex >= 0) {
            codec.queueInputBuffer(inIndex, 0, 0, presentationUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        }
    }

    private fun drain(endOfStream: Boolean) {
        while (true) {
            val outIndex = codec.dequeueOutputBuffer(bufferInfo, if (endOfStream) 10_000 else 0)
            when {
                outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!endOfStream) return else continue
                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    trackIndex = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                    muxerStarted = true
                }
                outIndex >= 0 -> {
                    val outBuf = codec.getOutputBuffer(outIndex)
                    if (outBuf != null && bufferInfo.size > 0 && muxerStarted) {
                        outBuf.position(bufferInfo.offset)
                        outBuf.limit(bufferInfo.offset + bufferInfo.size)
                        muxer.writeSampleData(trackIndex, outBuf, bufferInfo)
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                    if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
                else -> return
            }
            if (!endOfStream && outIndex == MediaCodec.INFO_TRY_AGAIN_LATER) return
        }
    }

    companion object {
        fun isSupported(): Boolean = try {
            val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            c.release()
            true
        } catch (_: Exception) {
            false
        }
    }
}
