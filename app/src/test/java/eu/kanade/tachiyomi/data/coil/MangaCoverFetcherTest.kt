package eu.kanade.tachiyomi.data.coil

import android.content.Context
import coil3.Extras
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.disk.DiskCache
import coil3.fetch.SourceFetchResult
import coil3.request.CachePolicy
import coil3.request.Options
import eu.kanade.tachiyomi.data.coil.MangaCoverFetcher.Companion.USE_CUSTOM_COVER_KEY
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.longs.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.FileSystem
import okio.ForwardingSink
import okio.Path.Companion.toOkioPath
import okio.Sink
import okio.Source
import okio.Timeout
import okio.buffer
import okio.sink
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import java.nio.file.Path
import java.util.UUID

class MangaCoverFetcherTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `library cover streams response to cover cache and closes body`() {
        val payload = payload()
        val coverFile = File(tempDir.toFile(), "cover")
        val body = RecordingResponseBody(payload, coverFile)
        val fetcher = fetcher(
            isLibraryManga = true,
            coverFile = coverFile,
            body = body,
        )

        val result = runBlocking { fetcher.fetch() } as SourceFetchResult

        result.dataSource shouldBe DataSource.DISK
        result.source.file() shouldBe coverFile.toOkioPath()
        result.readAndClose() shouldBeContent payload
        coverFile.readBytes() shouldBeContent payload
        body.maxFileLengthDuringRead shouldBeGreaterThan 0L
        body.bytesRead shouldBe payload.size.toLong()
        body.closed.shouldBeTrue()
    }

    @Test
    fun `library cover cache hit skips network`() {
        val payload = payload()
        val coverFile = File(tempDir.toFile(), "cover")
        coverFile.writeBytes(payload)
        val callFactory = mockk<Call.Factory>()
        val fetcher = fetcher(
            isLibraryManga = true,
            coverFile = coverFile,
            callFactory = callFactory,
        )

        val result = runBlocking { fetcher.fetch() } as SourceFetchResult

        result.dataSource shouldBe DataSource.DISK
        result.source.file() shouldBe coverFile.toOkioPath()
        result.readAndClose() shouldBeContent payload
        verify(exactly = 0) { callFactory.newCall(any()) }
    }

    @Test
    fun `non-library cover writes disk cache and closes body`() {
        val payload = payload()
        val diskCache = diskCache()
        try {
            val diskCacheKey = "cover-${UUID.randomUUID()}"
            val body = RecordingResponseBody(payload, cacheFile = null)
            val fetcher = fetcher(
                isLibraryManga = false,
                body = body,
                imageLoader = imageLoader(diskCache),
                diskCacheKey = diskCacheKey,
            )

            val result = runBlocking { fetcher.fetch() } as SourceFetchResult

            result.dataSource shouldBe DataSource.NETWORK
            result.readAndClose() shouldBeContent payload
            body.bytesRead shouldBe payload.size.toLong()
            body.closed.shouldBeTrue()

            val snapshot = diskCache.openSnapshot(diskCacheKey)
            checkNotNull(snapshot) { "Expected disk cache snapshot" }
            try {
                FileSystem.SYSTEM.read(snapshot.data) { readByteArray() } shouldBeContent payload
            } finally {
                snapshot.close()
            }
        } finally {
            diskCache.shutdown()
        }
    }

    @Test
    fun `non-library cover without disk cache returns network source`() {
        val payload = payload()
        val body = RecordingResponseBody(payload, cacheFile = null)
        val fetcher = fetcher(
            isLibraryManga = false,
            body = body,
            imageLoader = imageLoader(diskCache = null),
        )

        val result = runBlocking { fetcher.fetch() } as SourceFetchResult

        result.dataSource shouldBe DataSource.NETWORK
        body.closed.shouldBeFalse()
        result.source.source().readByteArray() shouldBeContent payload
        body.bytesRead shouldBe payload.size.toLong()
        body.closed.shouldBeFalse()
        result.source.close()
        body.closed.shouldBeTrue()
    }

    @Test
    fun `library cover falls back to disk cache when cover cache writes are disabled`() {
        val payload = payload()
        val coverFile = File(tempDir.toFile(), "cover")
        val diskCache = diskCache()
        try {
            val diskCacheKey = "cover-${UUID.randomUUID()}"
            val body = RecordingResponseBody(payload, cacheFile = null)
            val fetcher = fetcher(
                isLibraryManga = true,
                coverFile = coverFile,
                body = body,
                imageLoader = imageLoader(diskCache),
                diskCacheKey = diskCacheKey,
                options = options(diskCachePolicy = CachePolicy.READ_ONLY),
            )

            val result = runBlocking { fetcher.fetch() } as SourceFetchResult

            result.dataSource shouldBe DataSource.NETWORK
            result.readAndClose() shouldBeContent payload
            coverFile.exists().shouldBeFalse()
            body.bytesRead shouldBe payload.size.toLong()
            body.closed.shouldBeTrue()
        } finally {
            diskCache.shutdown()
        }
    }

    @Test
    fun `library cover falls back to network source when cover cache cannot be opened`() {
        val payload = payload()
        val coverFile = File(tempDir.toFile(), "cover")
        coverFile.mkdirs()
        File(coverFile, "keep").writeText("not empty")
        val body = RecordingResponseBody(payload, cacheFile = null)
        val fetcher = fetcher(
            isLibraryManga = true,
            coverFile = coverFile,
            body = body,
            options = options(diskCachePolicy = CachePolicy.WRITE_ONLY),
        )

        val result = runBlocking { fetcher.fetch() } as SourceFetchResult

        result.dataSource shouldBe DataSource.NETWORK
        body.closed.shouldBeFalse()
        result.source.source().readByteArray() shouldBeContent payload
        result.source.close()
        body.closed.shouldBeTrue()
    }

    @Test
    fun `error while streaming cover cache deletes partial file and closes body`() {
        val payload = payload()
        val failAfter = 32L * 1024
        val coverFile = File(tempDir.toFile(), "cover")
        val body = RecordingResponseBody(payload, coverFile, failAfter = failAfter)
        val fetcher = fetcher(
            isLibraryManga = true,
            coverFile = coverFile,
            body = body,
        )

        assertThrows<IOException> {
            runBlocking { fetcher.fetch() }
        }

        coverFile.exists().shouldBeFalse()
        body.maxFileLengthDuringRead shouldBeGreaterThan 0L
        body.bytesRead shouldBe failAfter
        body.closed.shouldBeTrue()
    }

    @Test
    fun `disk full after partial write retries once without caching and returns complete cover`() {
        val bytes = payload()
        val file = File(tempDir.toFile(), "cover")
        val first = RecordingResponseBody(bytes, file)
        val retry = RecordingResponseBody(bytes, null)
        val bodies = ArrayDeque(listOf(first, retry))
        val factory = Call.Factory { request ->
            networkCallFactory(request.url.toString(), bodies.removeFirst()).newCall(request)
        }
        val fetcher = fetcher(
            isLibraryManga = true,
            coverFile = file,
            callFactory = factory,
            openCoverSink = { target ->
                object : ForwardingSink(target.sink()) {
                    override fun write(source: Buffer, byteCount: Long) {
                        super.write(source, byteCount)
                        throw IOException("No space left on device")
                    }
                }
            },
        )

        val result = runBlocking { fetcher.fetch() } as SourceFetchResult

        first.closed.shouldBeTrue()
        file.exists().shouldBeFalse()
        bodies.isEmpty().shouldBeTrue()
        result.readAndClose() shouldBeContent bytes
        retry.closed.shouldBeTrue()
    }

    private fun payload(): ByteArray = ByteArray(64 * 1024) { ((it * 31 + 7) and 0xFF).toByte() }

    private fun options(diskCachePolicy: CachePolicy = CachePolicy.ENABLED): Options {
        return Options(
            context = mockk<Context>(relaxed = true),
            diskCachePolicy = diskCachePolicy,
            networkCachePolicy = CachePolicy.ENABLED,
            extras = Extras.Builder().set(USE_CUSTOM_COVER_KEY, true).build(),
        )
    }

    private fun imageLoader(diskCache: DiskCache?): ImageLoader {
        return mockk<ImageLoader>().also { loader ->
            every { loader.diskCache } returns diskCache
        }
    }

    private fun diskCache(): DiskCache {
        return DiskCache.Builder()
            .directory(tempDir.resolve("disk-cache").toOkioPath())
            .fileSystem(FileSystem.SYSTEM)
            .maxSizeBytes(4L * 1024 * 1024)
            .build()
    }

    private fun fetcher(
        isLibraryManga: Boolean,
        coverFile: File? = null,
        body: ResponseBody? = null,
        callFactory: Call.Factory? = null,
        imageLoader: ImageLoader = imageLoader(diskCache = null),
        diskCacheKey: String = "cover-${UUID.randomUUID()}",
        options: Options = options(),
        openCoverSink: (File) -> Sink = { it.sink() },
    ): MangaCoverFetcher {
        val url = "https://example.test/$diskCacheKey.jpg"
        val resolvedCallFactory = callFactory ?: networkCallFactory(url, checkNotNull(body))

        return MangaCoverFetcher(
            url = url,
            isLibraryManga = isLibraryManga,
            options = options,
            coverFileLazy = lazyOf(coverFile),
            customCoverFileLazy = lazyOf(File(tempDir.toFile(), "custom-$diskCacheKey")),
            diskCacheKeyLazy = lazyOf(diskCacheKey),
            getSource = { null },
            callFactoryLazy = lazyOf(resolvedCallFactory),
            imageLoader = imageLoader,
            openCoverSink = openCoverSink,
        )
    }

    private fun networkCallFactory(url: String, body: ResponseBody): Call.Factory {
        val request = Request.Builder().url(url).build()
        val response = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(body)
            .build()
        val call = mockk<Call>()
        every { call.enqueue(any()) } answers {
            firstArg<Callback>().onResponse(call, response)
        }
        return mockk<Call.Factory>().also { factory ->
            every { factory.newCall(any()) } returns call
        }
    }

    private fun SourceFetchResult.readAndClose(): ByteArray {
        val bytes = source.source().readByteArray()
        source.close()
        return bytes
    }

    private infix fun ByteArray.shouldBeContent(expected: ByteArray) {
        contentEquals(expected).shouldBeTrue()
    }
}

private class RecordingResponseBody(
    private val payload: ByteArray,
    private val cacheFile: File?,
    private val failAfter: Long? = null,
    private val chunkSize: Int = 8 * 1024,
) : ResponseBody() {
    var closed = false
    var bytesRead = 0L
    var maxFileLengthDuringRead = 0L
    private var bufferedSource: BufferedSource? = null

    override fun contentType(): MediaType = "image/jpeg".toMediaType()

    override fun contentLength(): Long = payload.size.toLong()

    override fun source(): BufferedSource {
        bufferedSource?.let { return it }
        val upstream = object : Source {
            private var offset = 0

            override fun read(sink: Buffer, byteCount: Long): Long {
                cacheFile?.let { maxFileLengthDuringRead = maxOf(maxFileLengthDuringRead, it.length()) }
                if (failAfter != null && offset >= failAfter) {
                    throw IOException("Failed to read response")
                }
                if (offset >= payload.size) return -1L

                var count = minOf(byteCount, chunkSize.toLong(), (payload.size - offset).toLong())
                if (failAfter != null) {
                    count = minOf(count, failAfter - offset)
                }
                sink.write(payload, offset, count.toInt())
                offset += count.toInt()
                bytesRead += count
                return count
            }

            override fun timeout(): Timeout = Timeout.NONE

            override fun close() {
                closed = true
            }
        }
        return upstream.buffer().also { bufferedSource = it }
    }

    override fun close() {
        closed = true
        bufferedSource?.close()
    }
}
