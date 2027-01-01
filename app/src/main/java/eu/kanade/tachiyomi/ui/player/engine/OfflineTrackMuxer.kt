package eu.kanade.tachiyomi.ui.player.engine

import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer

internal object OfflineTrackMuxer {
    fun merge(video: List<File>, audio: List<File>, output: File, checkActive: () -> Unit) {
        withTrack(video, "video/") { picture, videoFormat ->
            withTrack(audio, "audio/") { sound, audioFormat ->
                val muxer = MediaMuxer(output.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                try {
                    val videoIndex = muxer.addTrack(videoFormat)
                    val audioIndex = muxer.addTrack(audioFormat)
                    muxer.start()
                    val buffer = ByteBuffer.allocateDirect(maxOf(videoFormat.bufferSize(), audioFormat.bufferSize()))
                    val info = MediaCodec.BufferInfo()
                    while (picture.sampleTrackIndex >= 0 || sound.sampleTrackIndex >= 0) {
                        checkActive()
                        val useVideo = sound.sampleTrackIndex < 0 ||
                            (picture.sampleTrackIndex >= 0 && picture.sampleTime <= sound.sampleTime)
                        val input = if (useVideo) picture else sound
                        buffer.clear()
                        val length = input.readSampleData(buffer, 0)
                        if (length <= 0) throw IOException("Unreadable offline media sample")
                        val sync = input.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                        val flags = if (sync) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                        info.set(0, length, input.sampleTime, flags)
                        muxer.writeSampleData(if (useVideo) videoIndex else audioIndex, buffer, info)
                        input.advance()
                    }
                    muxer.stop()
                } finally {
                    muxer.release()
                }
            }
        }
    }

    private fun MediaFormat.bufferSize(): Int {
        val size = if (containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0
        return size.coerceIn(2 * 1024 * 1024, 32 * 1024 * 1024)
    }

    private fun withTrack(files: List<File>, mimePrefix: String, block: (MediaExtractor, MediaFormat) -> Unit) {
        SegmentSource(files).use { source ->
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(source)
                val index = (0 until extractor.trackCount).firstOrNull {
                    extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith(mimePrefix) == true
                } ?: throw IOException("Missing $mimePrefix track")
                extractor.selectTrack(index)
                if (extractor.sampleTrackIndex < 0) throw IOException("Empty $mimePrefix track")
                block(extractor, extractor.getTrackFormat(index))
            } finally {
                extractor.release()
            }
        }
    }

    // Present init + fragments as a seekable track without a second full-size temporary copy.
    private class SegmentSource(private val files: List<File>) : MediaDataSource() {
        private val offsets = LongArray(files.size + 1)
        private var current = -1
        private var input: RandomAccessFile? = null

        init {
            files.forEachIndexed { index, file ->
                val length = file.length()
                if (length == 0L) throw IOException("Missing HLS segment $index")
                offsets[index + 1] = offsets[index] + length
            }
        }

        override fun getSize(): Long = offsets.last()

        @Synchronized
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (size == 0) return 0
            if (position < 0 || position >= getSize()) return -1
            val found = offsets.binarySearch(position)
            val index = if (found >= 0) found else -found - 2
            if (current != index) {
                input?.close()
                input = RandomAccessFile(files[index], "r")
                current = index
            }
            val file = checkNotNull(input)
            file.seek(position - offsets[index])
            val count = minOf(size.toLong(), offsets[index + 1] - position).toInt()
            file.readFully(buffer, offset, count)
            return count
        }

        @Synchronized
        override fun close() {
            input?.close()
            input = null
            current = -1
        }
    }
}
