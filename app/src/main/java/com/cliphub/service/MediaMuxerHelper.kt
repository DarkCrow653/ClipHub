package com.cliphub.service

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/**
 * Une una pista de vídeo y una pista de audio descargadas por separado en un
 * único MP4, sin recodificar (copia directa de muestras).
 *
 * Es lo que permite ofrecer 1080p, 1440p y 4K en YouTube: a partir de 1080p
 * YouTube ya no sirve streams con vídeo y audio mezclados.
 */
object MediaMuxerHelper {

    private const val MAX_SAMPLE_SIZE = 2 * 1024 * 1024

    /**
     * @return true si el MP4 combinado se generó correctamente.
     * @throws IllegalStateException con un mensaje legible si no se puede combinar.
     */
    fun mux(videoFile: File, audioFile: File, outputFile: File): Boolean {
        var videoExtractor: MediaExtractor? = null
        var audioExtractor: MediaExtractor? = null
        var muxer: MediaMuxer? = null

        try {
            videoExtractor = MediaExtractor().apply { setDataSource(videoFile.absolutePath) }
            audioExtractor = MediaExtractor().apply { setDataSource(audioFile.absolutePath) }

            val videoTrack = selectTrack(videoExtractor, "video/")
                ?: throw IllegalStateException("El archivo descargado no contiene pista de vídeo")
            val audioTrack = selectTrack(audioExtractor, "audio/")
                ?: throw IllegalStateException("El archivo descargado no contiene pista de audio")

            videoExtractor.selectTrack(videoTrack)
            audioExtractor.selectTrack(audioTrack)

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val outVideoTrack = muxer.addTrack(videoExtractor.getTrackFormat(videoTrack))
            val outAudioTrack = muxer.addTrack(audioExtractor.getTrackFormat(audioTrack))
            muxer.start()

            copyTrack(videoExtractor, muxer, outVideoTrack)
            copyTrack(audioExtractor, muxer, outAudioTrack)

            muxer.stop()
            return true
        } finally {
            runCatching { muxer?.release() }
            runCatching { videoExtractor?.release() }
            runCatching { audioExtractor?.release() }
        }
    }

    private fun selectTrack(extractor: MediaExtractor, prefix: String): Int? {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith(prefix)) return i
        }
        return null
    }

    private fun copyTrack(extractor: MediaExtractor, muxer: MediaMuxer, outTrackIndex: Int) {
        val buffer = ByteBuffer.allocate(MAX_SAMPLE_SIZE)
        val bufferInfo = MediaCodec.BufferInfo()

        while (true) {
            val sampleSize = extractor.readSampleData(buffer, 0)
            if (sampleSize < 0) break

            bufferInfo.offset = 0
            bufferInfo.size = sampleSize
            bufferInfo.presentationTimeUs = extractor.sampleTime
            bufferInfo.flags = extractor.sampleFlags

            muxer.writeSampleData(outTrackIndex, buffer, bufferInfo)
            extractor.advance()
        }
    }
}
