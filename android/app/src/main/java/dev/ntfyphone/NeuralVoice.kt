package dev.ntfyphone

import android.content.Context
import android.content.res.AssetManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.ArrayDeque
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * The natural voice: a real neural text-to-speech model (Piper VITS, 22050 Hz)
 * running through sherpa-onnx entirely on this phone. No cloud, no network, no
 * formant-synthesis robot.
 *
 * The model ships inside the APK and is copied into app storage once, because the
 * inference engine needs real files rather than compressed assets.
 */
object NeuralVoice {
    /** Shown in Settings. */
    const val LABEL = "Natural — Piper Kristin, on-device neural"

    /** Bump when the bundled model changes so the copy is refreshed. */
    private const val VERSION = 1
    private const val ASSET_ROOT = "tts/kristin"
    private const val MODEL_FILE = "model.onnx"

    fun folder(c: Context): File = File(File(c.filesDir, "tts"), "kristin")

    fun isInstalled(c: Context): Boolean =
        File(folder(c), ".ready-$VERSION").exists() && File(folder(c), MODEL_FILE).exists()

    /** True when the neural voice is the chosen one and its model is on this phone. */
    fun isActive(c: Context): Boolean = Prefs.neuralVoice(c) && isInstalled(c)

    /**
     * Copies the bundled model out of the APK once. Blocking: call it from a
     * worker thread. Returns false when the copy failed (storage full), in which
     * case the caller falls back to the system voice.
     */
    fun install(c: Context): Boolean {
        if (isInstalled(c)) return true
        val dir = folder(c)
        return try {
            if (dir.exists()) dir.deleteRecursively()
            if (!dir.mkdirs() && !dir.isDirectory) return false
            val assets = c.assets
            copyAsset(assets, "$ASSET_ROOT/$MODEL_FILE", File(dir, MODEL_FILE))
            copyAsset(assets, "$ASSET_ROOT/tokens.txt", File(dir, "tokens.txt"))
            copyTree(assets, "$ASSET_ROOT/espeak-ng-data", File(dir, "espeak-ng-data"))
            File(dir, ".ready-$VERSION").writeText(VERSION.toString())
            true
        } catch (_: Exception) {
            runCatching { dir.deleteRecursively() }
            false
        } catch (_: OutOfMemoryError) {
            runCatching { dir.deleteRecursively() }
            false
        }
    }

    private fun copyAsset(assets: AssetManager, name: String, out: File) {
        assets.open(name).use { input ->
            FileOutputStream(out).use { output -> input.copyTo(output, 64 * 1024) }
        }
    }

    private fun copyTree(assets: AssetManager, root: String, outDir: File) {
        val children = assets.list(root).orEmpty()
        if (children.isEmpty()) {
            // A leaf: one espeak data file.
            outDir.parentFile?.mkdirs()
            copyAsset(assets, root, outDir)
            return
        }
        if (!outDir.mkdirs() && !outDir.isDirectory) return
        children.forEach { copyTree(assets, "$root/$it", File(outDir, it)) }
    }

    /** Loads the model. About a second on a modern phone. */
    fun engine(c: Context): OfflineTts? {
        if (!isInstalled(c)) return null
        val dir = folder(c)
        return runCatching {
            val vits = OfflineTtsVitsModelConfig(
                model = File(dir, MODEL_FILE).absolutePath,
                lexicon = "",
                tokens = File(dir, "tokens.txt").absolutePath,
                dataDir = File(dir, "espeak-ng-data").absolutePath,
                dictDir = "",
                noiseScale = 0.667f,
                noiseScaleW = 0.8f,
                lengthScale = 1.0f
            )
            val config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    vits = vits,
                    numThreads = 2,
                    debug = false,
                    provider = "cpu"
                ),
                ruleFsts = "",
                ruleFars = "",
                maxNumSentences = 1,
                silenceScale = 0.2f
            )
            // Null AssetManager: the model and espeak data were copied to real files.
            // Passing assets here makes sherpa refuse the absolute paths and abort.
            OfflineTts(config = config)
        }.getOrNull()
    }
}

/**
 * Queues lines of text through [NeuralVoice] and plays each one as call audio.
 *
 * The model still generates as it plays, but every chunk is also written to a
 * small PCM file for the current line. That file is what makes pause, resume and
 * "back ten seconds" possible without re-synthesising anything: the reader can
 * jump back over audio that has already been produced. When a line ends its file
 * is deleted.
 */
class NeuralPlayer(
    private val context: Context,
    private val usage: Int = AudioAttributes.USAGE_VOICE_COMMUNICATION,
    private val rateOverride: Float? = null
) {
    private class Job(val text: String, val done: (() -> Unit)?)

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val queue = ArrayDeque<Job>()
    private val fileLock = Any()

    @Volatile
    private var engine: OfflineTts? = null

    @Volatile
    private var track: AudioTrack? = null

    @Volatile
    private var generation = 0

    /** Total samples generated so far for the line that is playing. */
    @Volatile
    private var totalSamples = 0L

    /** Where playback currently is, in samples. */
    @Volatile
    private var playPos = 0L

    /** A pending jump, -1 when none. */
    @Volatile
    private var pendingSeek = -1L

    @Volatile
    private var generating = false

    @Volatile
    private var sampleRate = 22_050

    @Volatile
    var paused: Boolean = false
        private set

    @Volatile
    private var busy = false

    @Volatile
    var ready: Boolean = false
        private set

    /** (position, duration) in seconds, a few times a second while a line plays. */
    var onProgress: ((Float, Float) -> Unit)? = null

    /** Loads the model off the main thread. [onReady] runs on the main thread. */
    fun prepare(onReady: (Boolean) -> Unit) {
        worker.execute {
            val installed = runCatching { NeuralVoice.install(context) }.getOrDefault(false)
            val loaded = if (installed) NeuralVoice.engine(context) else null
            engine = loaded
            ready = loaded != null
            main.post { onReady(ready) }
            if (ready) drain()
        }
    }

    /** Queues one line. [done] runs on the main thread after it finishes playing. */
    fun play(text: String, done: (() -> Unit)? = null) {
        if (text.isBlank()) {
            done?.let { main.post(it) }
            return
        }
        synchronized(queue) { queue.addLast(Job(text, done)) }
        worker.execute { drain() }
    }

    /** True while a line is actually being read. */
    fun isPlaying(): Boolean = busy && !paused

    fun isPaused(): Boolean = paused

    fun pause() {
        if (!ready) return
        paused = true
        runCatching { track?.pause() }
    }

    fun resume() {
        if (!ready) return
        paused = false
        runCatching { track?.play() }
    }

    /** Jumps back by [seconds] of already-spoken audio. */
    fun seekBack(seconds: Float = 10f) {
        if (!busy) return
        val delta = (seconds.coerceAtLeast(1f) * sampleRate).toLong()
        pendingSeek = (playPos - delta).coerceAtLeast(0L)
    }

    /** True while the model is still producing the rest of the line. */
    fun isGenerating(): Boolean = generating

    fun positionSeconds(): Float = playPos / sampleRate.toFloat()

    fun durationSeconds(): Float = totalSamples / sampleRate.toFloat()

    /** Cuts the current line and forgets everything queued. */
    fun stop() {
        generation++
        paused = false
        pendingSeek = -1L
        synchronized(queue) { queue.clear() }
        runCatching {
            track?.let {
                it.pause()
                it.flush()
                it.release()
            }
        }
        track = null
    }

    fun release() {
        stop()
        worker.execute {
            runCatching { engine?.release() }
            engine = null
            ready = false
        }
    }

    private fun drain() {
        while (true) {
            val job = synchronized(queue) { queue.pollFirst() } ?: return
            speak(job.text)
            job.done?.let { callback -> main.post(callback) }
        }
    }

    /** Generates one line, streaming it to the reader through a PCM file. */
    private fun speak(text: String) {
        val tts = engine ?: return
        val gen = generation
        val rate = runCatching { tts.sampleRate() }.getOrDefault(22_050).takeIf { it > 0 } ?: 22_050
        sampleRate = rate
        totalSamples = 0L
        playPos = 0L
        pendingSeek = -1L
        paused = false
        busy = true
        generating = true
        val startedAt = System.currentTimeMillis()
        val file = File(context.cacheDir, "line-$gen-${System.currentTimeMillis()}.pcm")
        val out = runCatching { RandomAccessFile(file, "rw") }.getOrNull()
        if (out == null) {
            generating = false
            busy = false
            return
        }
        val written = AtomicLong(0L)
        val reader = Thread({ playback(gen, rate, file) }, "ntfy-playback").apply {
            isDaemon = true
            start()
        }
        try {
            // A real object, not a lambda: sherpa calls this through JNI, and Kotlin
            // 2 compiles lambdas with invokedynamic, which JNI cannot find.
            val callback = object : Function1<FloatArray, Int> {
                override fun invoke(chunk: FloatArray): Int {
                    // 1 = keep generating, 0 = cancelled.
                    if (gen != generation) return 0
                    var offset = 0
                    while (offset < chunk.size) {
                        val n = minOf(2048, chunk.size - offset)
                        val bytes = ByteArray(n * 4)
                        ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder())
                            .asFloatBuffer()
                            .put(chunk, offset, n)
                        synchronized(fileLock) {
                            val at = written.get()
                            out.seek(at * 4)
                            out.write(bytes)
                            written.addAndGet(n.toLong())
                            totalSamples = written.get()
                        }
                        offset += n
                    }
                    return 1
                }
            }
            tts.generateWithCallback(
                text,
                0,
                rateOverride ?: Prefs.speechRate(context),
                callback
            )
        } catch (_: Exception) {
        } finally {
            generating = false
            runCatching { out.close() }
            runCatching { reader.join(30_000L) }
            runCatching { file.delete() }
            busy = false
            if (gen == generation) android.util.Log.i(
                "NtfyPhone",
                "neural pcm ${written.get()} samples @ $rate Hz = " +
                    "${written.get() / rate.toFloat()}s in ${System.currentTimeMillis() - startedAt}ms"
            )
        }
    }

    /** Reads the PCM file and writes it to the audio track, waiting for more. */
    private fun playback(gen: Int, rate: Int, file: File) {
        val out = createTrack(rate) ?: return
        val raf = runCatching { RandomAccessFile(file, "r") }.getOrNull() ?: run {
            runCatching { out.release() }
            return
        }
        track = out
        val buffer = FloatArray(4096)
        var lastReport = 0L
        try {
            runCatching { out.play() }
            while (gen == generation) {
                val seek = pendingSeek
                if (seek >= 0L) {
                    pendingSeek = -1L
                    runCatching {
                        out.pause()
                        out.flush()
                    }
                    playPos = seek.coerceAtMost(totalSamples)
                    runCatching { out.play() }
                }
                if (paused) {
                    Thread.sleep(10L)
                    continue
                }
                val available = totalSamples - playPos
                if (available <= 0L) {
                    if (!generating) break
                    Thread.sleep(5L)
                    continue
                }
                val want = minOf(buffer.size.toLong(), available).toInt()
                val bytes = ByteArray(want * 4)
                val read: Int
                synchronized(fileLock) {
                    raf.seek(playPos * 4)
                    read = raf.read(bytes)
                }
                if (read <= 0) {
                    if (!generating) break
                    Thread.sleep(5L)
                    continue
                }
                val samples = read / 4
                ByteBuffer.wrap(bytes, 0, read).order(ByteOrder.nativeOrder())
                    .asFloatBuffer()
                    .get(buffer, 0, samples)
                var off = 0
                while (off < samples && gen == generation) {
                    val n = out.write(buffer, off, samples - off, AudioTrack.WRITE_BLOCKING)
                    if (n <= 0) break
                    off += n
                }
                playPos += off.toLong()
                val now = System.currentTimeMillis()
                if (now - lastReport >= 200L) {
                    lastReport = now
                    report()
                }
            }
            // Let the last buffer play out instead of clipping the final word.
            if (gen == generation) {
                val deadline = System.currentTimeMillis() + 30_000L
                while (gen == generation &&
                    out.playbackHeadPosition < playPos &&
                    System.currentTimeMillis() < deadline
                ) {
                    Thread.sleep(10L)
                }
            }
        } catch (_: Exception) {
        } finally {
            runCatching {
                out.stop()
                out.release()
            }
            runCatching { raf.close() }
            if (track === out) track = null
            report()
        }
    }

    private fun report() {
        val cb = onProgress ?: return
        val pos = playPos / sampleRate.toFloat()
        val dur = totalSamples / sampleRate.toFloat()
        main.post { cb(pos, dur) }
    }

    private fun createTrack(rate: Int): AudioTrack? {
        val minBuffer = AudioTrack.getMinBufferSize(
            rate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_FLOAT
        )
        val attributes = AudioAttributes.Builder()
            .setUsage(usage)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        return runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minBuffer, 16_384))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull()
    }
}
