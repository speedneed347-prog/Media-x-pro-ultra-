package com.example.core.runtime

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import com.example.core.extractor.ExtractedMedia
import com.example.core.extractor.MediaFormatOption
import com.example.core.extractor.StreamKind
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

enum class PythonInitState {
    UNINITIALIZED,
    INITIALIZING,
    READY,
    FAILED,
}

data class PackageProbeStatus(
    val moduleName: String,
    val displayName: String,
    val available: Boolean,
    val version: String?,
    val error: String?,
    val solverAssetsOk: Boolean? = null,
)

data class BinaryProbeStatus(
    val key: String,
    val displayName: String,
    val available: Boolean,
    val version: String?,
    val path: String?,
    val error: String?,
    val arch: String? = null,
    val smokeOk: Boolean? = null,
    val smokeDetail: String? = null,
    val evalOk: Boolean? = null,
)

data class EmbeddedRuntimeProbeResult(
    val initialized: Boolean,
    val pythonAvailable: Boolean,
    val pythonVersion: String?,
    val pythonPlatform: String?,
    val packages: List<PackageProbeStatus>,
    val binaries: List<BinaryProbeStatus>,
    val initError: String? = null,
    val probedAtMs: Long = System.currentTimeMillis(),
    val initState: PythonInitState = if (pythonAvailable) PythonInitState.READY else PythonInitState.FAILED,
    val youtubeDlInitOk: Boolean = false,
    val youtubeDlInitError: String? = null,
    val ffmpegInitOk: Boolean = false,
    val ffmpegInitError: String? = null,
) {
    val isYtDlpReady: Boolean
        get() = pythonAvailable && packages.any { it.moduleName == "yt_dlp" && it.available }
    val isYtDlpEjsReady: Boolean
        get() = pythonAvailable && packages.any { it.moduleName == "yt_dlp_ejs" && it.available }
    val isQuickJsReady: Boolean
        get() = binaries.any { it.key == "quickjs" && it.available }
    val isFfmpegReady: Boolean
        get() = binaries.any { it.key == "ffmpeg" && it.available }
    val isFfprobeReady: Boolean
        get() = binaries.any { it.key == "ffprobe" && it.available }
    val isFullEngineReady: Boolean
        get() = isYtDlpReady && isQuickJsReady && isFfmpegReady && isFfprobeReady

    val ytDlpVersion: String?
        get() = packages.firstOrNull { it.moduleName == "yt_dlp" && it.available }?.version
}

sealed interface PythonExtractOutcome {
    data class Ok(val media: ExtractedMedia) : PythonExtractOutcome
    data class HttpError(
        val httpStatus: Int,
        val stage: String,
        val engineVersion: String,
        val errorMessage: String,
    ) : PythonExtractOutcome
    data class Failed(
        val stage: String,
        val extractor: String,
        val engineVersion: String,
        val errorMessage: String,
    ) : PythonExtractOutcome
    data class Unavailable(val reason: String) : PythonExtractOutcome
}

sealed interface PythonDownloadOutcome {
    data class Ok(
        val filePath: String,
        val sizeBytes: Long,
        val engineVersion: String,
        val extractor: String,
        val container: String = "",
    ) : PythonDownloadOutcome
    data class HttpError(
        val httpStatus: Int,
        val stage: String,
        val engineVersion: String,
        val errorMessage: String,
    ) : PythonDownloadOutcome
    data class Cancelled(
        val engineVersion: String,
        val message: String,
    ) : PythonDownloadOutcome
    data class Failed(
        val stage: String,
        val engineVersion: String,
        val errorMessage: String,
    ) : PythonDownloadOutcome
}

data class AuxiliaryAdapterResult(
    val engine: String,
    val ok: Boolean,
    val version: String?,
    val supported: Boolean,
    val detail: String,
)

interface PythonProgressCallback {
    fun onProgress(status: String, downloaded: Long, total: Long, speed: Long, eta: Long)
}

/**
 * Process-wide, thread-safe runtime manager ensuring CPython, YoutubeDL, and FFmpeg
 * are each initialized at most once across Activity recreations, ViewModels, and WorkManager.
 */
object PythonRuntimeManager {
    private val initLock = Any()

    @Volatile
    var initState: PythonInitState = PythonInitState.UNINITIALIZED
        private set

    @Volatile
    var lastInitError: String? = null
        private set

    @Volatile
    var youtubeDlInitOk: Boolean = false
        private set

    @Volatile
    var youtubeDlInitError: String? = null
        private set

    @Volatile
    var ffmpegInitOk: Boolean = false
        private set

    @Volatile
    var ffmpegInitError: String? = null
        private set

    @SuppressLint("StaticFieldLeak") // Stores context.applicationContext only
    @Volatile
    private var singletonBridge: EmbeddedPythonBridge? = null

    fun getBridge(context: Context): EmbeddedPythonBridge {
        val existing = singletonBridge
        if (existing != null) return existing
        return synchronized(initLock) {
            singletonBridge ?: EmbeddedPythonBridge(context.applicationContext).also {
                singletonBridge = it
            }
        }
    }

    fun ensureInitialized(context: Context?): Boolean {
        val appCtx = context?.applicationContext ?: run {
            synchronized(initLock) {
                if (initState != PythonInitState.READY) {
                    initState = PythonInitState.FAILED
                    lastInitError = "Android Context unavailable"
                }
            }
            return initState == PythonInitState.READY
        }

        // Fast path when already initialized and CPython reports started.
        if (initState == PythonInitState.READY && isPythonStartedSafe()) {
            return true
        }

        synchronized(initLock) {
            if (initState == PythonInitState.READY && isPythonStartedSafe()) {
                return true
            }

            initState = PythonInitState.INITIALIZING

            if (!youtubeDlInitOk) {
                try {
                    YoutubeDL.getInstance().init(appCtx)
                    youtubeDlInitOk = true
                    youtubeDlInitError = null
                } catch (t: Throwable) {
                    youtubeDlInitOk = false
                    youtubeDlInitError = "${t.javaClass.simpleName}: ${t.message ?: "YoutubeDL init failed"}"
                }
            }

            if (!ffmpegInitOk) {
                try {
                    FFmpeg.getInstance().init(appCtx)
                    ffmpegInitOk = true
                    ffmpegInitError = null
                } catch (t: Throwable) {
                    ffmpegInitOk = false
                    ffmpegInitError = "${t.javaClass.simpleName}: ${t.message ?: "FFmpeg init failed"}"
                }
            }

            return try {
                val alreadyStarted = Python.isStarted()
                if (!alreadyStarted) {
                    Python.start(AndroidPlatform(appCtx))
                }
                // Register verified external engine paths BEFORE any module import so updated wheels win cleanly.
                registerExternalEnginePathsFromContext(appCtx)
                initState = PythonInitState.READY
                lastInitError = null
                true
            } catch (ise: IllegalStateException) {
                // Handle rare race / process reuse where Chaquopy reports already started
                val msg = ise.message.orEmpty()
                if (msg.contains("already started", ignoreCase = true) || isPythonStartedSafe()) {
                    initState = PythonInitState.READY
                    lastInitError = null
                    true
                } else {
                    initState = PythonInitState.FAILED
                    lastInitError = "IllegalStateException: ${msg.ifBlank { "CPython start failed" }}"
                    false
                }
            } catch (t: Throwable) {
                initState = PythonInitState.FAILED
                lastInitError = "${t.javaClass.simpleName}: ${t.message ?: "Native Python runtime unavailable"}"
                false
            }
        }
    }

    private fun registerExternalEnginePathsFromContext(appCtx: Context) {
        runCatching {
            val enginesDir = File(appCtx.filesDir, "mediax/engines")
            if (!enginesDir.isDirectory) return
            val activePaths = enginesDir.listFiles()?.filter { it.isDirectory }?.mapNotNull { dir ->
                val active = File(dir, "active")
                if (active.isDirectory && active.listFiles()?.isNotEmpty() == true) active.absolutePath else null
            }.orEmpty()
            if (activePaths.isEmpty()) return
            val arr = org.json.JSONArray()
            activePaths.forEach { arr.put(it) }
            Python.getInstance().getModule("mediax_engine")
                .callAttr("register_external_engine_paths", arr.toString())
        }
    }

    private fun isPythonStartedSafe(): Boolean {
        return try {
            Python.isStarted()
        } catch (_: Throwable) {
            false
        }
    }
}

class EmbeddedPythonBridge(private val context: Context?) {
    private val appContext: Context? = context?.applicationContext

    @Volatile
    private var lastProbe: EmbeddedRuntimeProbeResult? = null

    fun cachedProbe(): EmbeddedRuntimeProbeResult? = lastProbe

    fun ensureInitialized(): Boolean = PythonRuntimeManager.ensureInitialized(appContext)

    fun currentInitState(): PythonInitState = PythonRuntimeManager.initState

    fun currentInitError(): String? = PythonRuntimeManager.lastInitError

    private fun module(): PyObject {
        check(ensureInitialized()) { PythonRuntimeManager.lastInitError ?: "Embedded Python runtime is not initialized." }
        return Python.getInstance().getModule("mediax_engine")
    }

    fun requestDownloadCancel() {
        runCatching {
            if (PythonRuntimeManager.initState == PythonInitState.READY) {
                Python.getInstance().getModule("mediax_engine").callAttr("request_cancel")
            }
        }
    }

    fun isDownloadActive(): Boolean {
        if (PythonRuntimeManager.initState != PythonInitState.READY) return false
        return runCatching {
            Python.getInstance().getModule("mediax_engine").callAttr("is_download_active").toBoolean()
        }.getOrDefault(false)
    }

    fun isModuleLoaded(moduleName: String): Boolean {
        if (PythonRuntimeManager.initState != PythonInitState.READY) return false
        return runCatching {
            Python.getInstance().getModule("mediax_engine").callAttr("is_module_loaded", moduleName).toBoolean()
        }.getOrDefault(false)
    }

    internal data class NativeBinaryPaths(
        val ffmpegPath: String?,
        val ffprobePath: String?,
        val quickJsPath: String?,
        val ldLibraryPath: String?,
    )

    internal fun locateNativeBinaries(): NativeBinaryPaths {
        val ctx = appContext ?: return NativeBinaryPaths(null, null, null, null)
        val nativeDir = ctx.applicationInfo.nativeLibraryDir?.let(::File)
        val ytDir = File(ctx.noBackupFilesDir, "youtubedl-android/packages")

        val ffmpegCandidates = listOfNotNull(
            File(ytDir, "ffmpeg/usr/bin/ffmpeg"),
            nativeDir?.let { File(it, "libffmpeg.so") },
        )
        val ffprobeCandidates = listOfNotNull(
            File(ytDir, "ffmpeg/usr/bin/ffprobe"),
            nativeDir?.let { File(it, "libffprobe.so") },
        )
        val quickJsCandidates = listOfNotNull(
            File(ytDir, "quickjs/qjs"),
            nativeDir?.let { File(it, "libqjs.so") },
        )
        val libDirs = listOfNotNull(
            File(ytDir, "ffmpeg/usr/lib").takeIf { it.isDirectory }?.absolutePath,
            // Required so librubberband.so and other FFmpeg deps resolve libc++_shared.so
            File(ytDir, "python/usr/lib").takeIf { it.isDirectory }?.absolutePath,
            nativeDir?.takeIf { it.isDirectory }?.absolutePath,
        )

        return NativeBinaryPaths(
            ffmpegPath = ffmpegCandidates.firstOrNull { it.exists() && it.canExecute() }?.absolutePath
                ?: ffmpegCandidates.firstOrNull { it.exists() }?.absolutePath,
            ffprobePath = ffprobeCandidates.firstOrNull { it.exists() && it.canExecute() }?.absolutePath
                ?: ffprobeCandidates.firstOrNull { it.exists() }?.absolutePath,
            quickJsPath = quickJsCandidates.firstOrNull { it.exists() && it.canExecute() }?.absolutePath
                ?: quickJsCandidates.firstOrNull { it.exists() }?.absolutePath,
            ldLibraryPath = libDirs.takeIf { it.isNotEmpty() }?.joinToString(":"),
        )
    }

    fun probeRuntime(): EmbeddedRuntimeProbeResult {
        if (!ensureInitialized()) {
            val result = EmbeddedRuntimeProbeResult(
                initialized = false,
                pythonAvailable = false,
                pythonVersion = null,
                pythonPlatform = null,
                packages = emptyList(),
                binaries = emptyList(),
                initError = PythonRuntimeManager.lastInitError
                    ?: "Embedded Python runtime not available in this environment.",
                initState = PythonRuntimeManager.initState,
                youtubeDlInitOk = PythonRuntimeManager.youtubeDlInitOk,
                youtubeDlInitError = PythonRuntimeManager.youtubeDlInitError,
                ffmpegInitOk = PythonRuntimeManager.ffmpegInitOk,
                ffmpegInitError = PythonRuntimeManager.ffmpegInitError,
            )
            lastProbe = result
            return result
        }

        val paths = locateNativeBinaries()
        registerInstalledExternalEnginesFromDisk()
        val result = try {
            val rawJson = module().callAttr(
                "probe_runtime",
                paths.ffmpegPath,
                paths.ffprobePath,
                paths.quickJsPath,
                paths.ldLibraryPath,
                true,
            ).toString()
            val probedBinaries = listOf(
                probeFfmpegWithSmoke(paths.ffmpegPath, paths.ldLibraryPath),
                probeBinary("ffprobe", "FFprobe", paths.ffprobePath, listOf("-hide_banner", "-version"), paths.ldLibraryPath),
                probeQuickJs(paths.quickJsPath, paths.ldLibraryPath),
            )
            parseProbeJson(rawJson).copy(
                binaries = probedBinaries,
                initState = PythonRuntimeManager.initState,
                youtubeDlInitOk = PythonRuntimeManager.youtubeDlInitOk,
                youtubeDlInitError = PythonRuntimeManager.youtubeDlInitError,
                ffmpegInitOk = PythonRuntimeManager.ffmpegInitOk,
                ffmpegInitError = PythonRuntimeManager.ffmpegInitError,
            )
        } catch (t: Throwable) {
            EmbeddedRuntimeProbeResult(
                initialized = true,
                pythonAvailable = false,
                pythonVersion = null,
                pythonPlatform = null,
                packages = emptyList(),
                binaries = emptyList(),
                initError = "${t.javaClass.simpleName}: ${t.message}",
                initState = PythonInitState.FAILED,
                youtubeDlInitOk = PythonRuntimeManager.youtubeDlInitOk,
                youtubeDlInitError = PythonRuntimeManager.youtubeDlInitError,
                ffmpegInitOk = PythonRuntimeManager.ffmpegInitOk,
                ffmpegInitError = PythonRuntimeManager.ffmpegInitError,
            )
        }
        lastProbe = result
        return result
    }

    private fun inspectElfArch(path: String): String? {
        return runCatching {
            val hdr = ByteArray(20)
            File(path).inputStream().use { input ->
                var read = 0
                while (read < hdr.size) {
                    val n = input.read(hdr, read, hdr.size - read)
                    if (n <= 0) break
                    read += n
                }
                if (read < 20) return null
            }
            if (hdr[0] != 0x7f.toByte() || hdr[1] != 'E'.code.toByte() || hdr[2] != 'L'.code.toByte() || hdr[3] != 'F'.code.toByte()) {
                return null
            }
            val littleEndian = hdr[5].toInt() == 1
            val b0 = hdr[18].toInt() and 0xff
            val b1 = hdr[19].toInt() and 0xff
            val eMachine = if (littleEndian) (b0 or (b1 shl 8)) else ((b0 shl 8) or b1)
            when (eMachine) {
                3 -> "x86"
                40 -> "armeabi-v7a"
                62 -> "x86_64"
                183 -> "arm64-v8a"
                else -> "elf-machine-$eMachine"
            }
        }.getOrNull()
    }

    private fun readStreamLimited(input: InputStream, maxBytes: Int = 8192): String {
        return runCatching {
            val out = ByteArrayOutputStream()
            val buf = ByteArray(1024)
            while (out.size() < maxBytes) {
                val n = input.read(buf, 0, minOf(buf.size, maxBytes - out.size()))
                if (n <= 0) break
                out.write(buf, 0, n)
            }
            out.toString(Charsets.UTF_8.name()).trim()
        }.getOrDefault("")
    }

    internal fun runNativeCommand(
        binaryPath: String,
        args: List<String>,
        ldLibraryPath: String?,
        timeoutSec: Long = 15L,
    ): Triple<Int?, String, String> = runNativeBinary(binaryPath, args, ldLibraryPath, timeoutSec)

    private fun runNativeBinary(
        binaryPath: String,
        args: List<String>,
        ldLibraryPath: String?,
        timeoutSec: Long = 8L,
    ): Triple<Int?, String, String> {
        val pb = ProcessBuilder(listOf(binaryPath) + args)
        if (!ldLibraryPath.isNullOrBlank()) {
            val env = pb.environment()
            val existing = env["LD_LIBRARY_PATH"].orEmpty()
            val merged = (ldLibraryPath.split(":") + existing.split(":"))
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(":")
            env["LD_LIBRARY_PATH"] = merged
        }
        val proc = pb.start()
        var outStr = ""
        var errStr = ""
        val outReader = thread(isDaemon = true, name = "mediax-probe-out") {
            outStr = readStreamLimited(proc.inputStream)
        }
        val errReader = thread(isDaemon = true, name = "mediax-probe-err") {
            errStr = readStreamLimited(proc.errorStream)
        }
        val finished = waitForProcessWithTimeout(proc, timeoutSec)
        if (!finished) {
            destroyProcessCompat(proc)
            outReader.join(500)
            errReader.join(500)
            return Triple(null, outStr, errStr)
        }
        outReader.join(500)
        errReader.join(500)
        return Triple(proc.exitValue(), outStr, errStr)
    }

    internal fun probeBinary(
        key: String,
        displayName: String,
        binaryPath: String?,
        args: List<String>,
        ldLibraryPath: String?,
        expectedStdout: String? = null,
        timeoutSec: Long = 8L,
    ): BinaryProbeStatus {
        if (binaryPath.isNullOrBlank()) {
            return BinaryProbeStatus(key, displayName, false, null, null, "Binary path not provided")
        }
        val file = File(binaryPath)
        if (!file.exists()) {
            return BinaryProbeStatus(key, displayName, false, null, binaryPath, "File does not exist")
        }
        if (!file.canExecute()) {
            return BinaryProbeStatus(key, displayName, false, null, binaryPath, "File is not executable (+x missing)")
        }
        val arch = inspectElfArch(binaryPath)
        return try {
            val (exitCode, out, err) = runNativeBinary(binaryPath, args, ldLibraryPath, timeoutSec)
            if (exitCode == null) {
                return BinaryProbeStatus(
                    key = key,
                    displayName = displayName,
                    available = false,
                    version = null,
                    path = binaryPath,
                    error = "Execution timed out after ${timeoutSec}s",
                    arch = arch,
                )
            }
            val combined = out.ifBlank { err }.lineSequence().firstOrNull()?.take(160) ?: "exit=$exitCode"
            var ok = exitCode == 0
            var errorMsg: String? = if (ok) null else err.take(240).ifBlank { out.take(240).ifBlank { "exit=$exitCode" } }
            if (ok && expectedStdout != null && out != expectedStdout) {
                ok = false
                errorMsg = "Unexpected output: expected '$expectedStdout', got '${out.take(80)}'"
            }
            BinaryProbeStatus(
                key = key,
                displayName = displayName,
                available = ok,
                version = combined,
                path = binaryPath,
                error = errorMsg,
                arch = arch,
            )
        } catch (t: Throwable) {
            BinaryProbeStatus(
                key = key,
                displayName = displayName,
                available = false,
                version = null,
                path = binaryPath,
                error = "${t.javaClass.simpleName}: ${t.message ?: "Probe failed"}",
                arch = arch,
            )
        }
    }

    private fun probeFfmpegWithSmoke(ffmpegPath: String?, ldLibraryPath: String?): BinaryProbeStatus {
        val ver = probeBinary("ffmpeg", "FFmpeg", ffmpegPath, listOf("-hide_banner", "-version"), ldLibraryPath)
        if (!ver.available) {
            return ver.copy(smokeOk = false, smokeDetail = ver.error ?: "version check failed")
        }
        val smoke = probeBinary(
            key = "ffmpeg",
            displayName = "FFmpeg",
            binaryPath = ffmpegPath,
            args = listOf("-hide_banner", "-loglevel", "error", "-f", "lavfi", "-i", "anullsrc=r=44100:cl=mono", "-t", "0.1", "-f", "null", "-"),
            ldLibraryPath = ldLibraryPath,
            timeoutSec = 10L,
        )
        return if (smoke.available) {
            ver.copy(smokeOk = true, smokeDetail = "Null-mux audio processing test passed")
        } else {
            val detail = "Media smoke test failed: ${smoke.error ?: "unknown error"}"
            ver.copy(available = false, error = detail, smokeOk = false, smokeDetail = detail)
        }
    }

    private fun probeQuickJs(quickJsPath: String?, ldLibraryPath: String?): BinaryProbeStatus {
        if (quickJsPath.isNullOrBlank()) {
            return BinaryProbeStatus("quickjs", "QuickJS", false, null, null, "QuickJS binary path not provided", evalOk = false)
        }
        var res = probeBinary("quickjs", "QuickJS", quickJsPath, listOf("-e", "print(1+1)"), ldLibraryPath, expectedStdout = "2")
        if (!res.available && File(quickJsPath).exists()) {
            val alt = probeBinary("quickjs", "QuickJS", quickJsPath, listOf("--eval", "print(1+1)"), ldLibraryPath, expectedStdout = "2")
            if (alt.available) res = alt
        }
        return if (res.available) {
            res.copy(version = "eval(1+1)=2", evalOk = true)
        } else {
            res.copy(evalOk = false)
        }
    }

    fun getYtDlpVersion(): String? {
        if (!ensureInitialized()) return null
        return runCatching { module().callAttr("get_ytdlp_version").toString() }.getOrNull()
    }

    private fun registerInstalledExternalEnginesFromDisk() {
        val ctx = appContext ?: return
        val enginesDir = File(ctx.filesDir, "mediax/engines")
        if (!enginesDir.isDirectory) return
        val activePaths = enginesDir.listFiles()?.filter { it.isDirectory }?.mapNotNull { dir ->
            val active = File(dir, "active")
            if (active.isDirectory && active.listFiles()?.isNotEmpty() == true) active.absolutePath else null
        }.orEmpty()
        if (activePaths.isNotEmpty()) {
            registerExternalEnginePaths(activePaths)
        }
    }

    fun registerExternalEnginePaths(paths: List<String>): Boolean {
        if (paths.isEmpty() || !ensureInitialized()) return false
        return runCatching {
            val arr = org.json.JSONArray()
            paths.forEach { arr.put(it) }
            val raw = module().callAttr("register_external_engine_paths", arr.toString()).toString()
            JSONObject(raw).optBoolean("ok", false)
        }.getOrDefault(false)
    }

    fun verifyPythonPackage(moduleName: String): PackageProbeStatus {
        if (!ensureInitialized()) {
            return PackageProbeStatus(
                moduleName = moduleName,
                displayName = moduleName,
                available = false,
                version = null,
                error = PythonRuntimeManager.lastInitError ?: "CPython unavailable",
            )
        }
        return try {
            val raw = module().callAttr("verify_python_package", moduleName).toString()
            val obj = JSONObject(raw)
            PackageProbeStatus(
                moduleName = moduleName,
                displayName = obj.optString("name", moduleName),
                available = obj.optBoolean("ok", false),
                version = obj.optString("version").takeIf { it.isNotBlank() && it != "null" },
                error = obj.optString("error").takeIf { it.isNotBlank() && it != "null" },
                solverAssetsOk = if (obj.has("solver_assets_ok")) obj.optBoolean("solver_assets_ok") else null,
            )
        } catch (t: Throwable) {
            PackageProbeStatus(
                moduleName = moduleName,
                displayName = moduleName,
                available = false,
                version = null,
                error = "${t.javaClass.simpleName}: ${t.message ?: "verify failed"}",
            )
        }
    }

    fun probeGalleryDl(url: String): AuxiliaryAdapterResult =
        callAuxiliaryAdapter("probe_gallery_dl", "gallery_dl", url)

    fun probeStreamlink(url: String): AuxiliaryAdapterResult =
        callAuxiliaryAdapter("probe_streamlink", "streamlink", url)

    fun probeYouGet(url: String): AuxiliaryAdapterResult =
        callAuxiliaryAdapter("probe_you_get", "you_get", url)

    private fun callAuxiliaryAdapter(funcName: String, engineId: String, url: String): AuxiliaryAdapterResult {
        if (!ensureInitialized()) {
            return AuxiliaryAdapterResult(
                engine = engineId,
                ok = false,
                version = null,
                supported = false,
                detail = PythonRuntimeManager.lastInitError ?: "Embedded Python runtime unavailable.",
            )
        }
        return try {
            val raw = module().callAttr(funcName, url).toString()
            val obj = JSONObject(raw)
            AuxiliaryAdapterResult(
                engine = obj.optString("engine", engineId),
                ok = obj.optBoolean("ok", false),
                version = obj.optString("version").takeIf { it.isNotBlank() && it != "null" },
                supported = obj.optBoolean("supported", obj.optBoolean("ok", false)),
                detail = obj.optString("error").takeIf { it.isNotBlank() && it != "null" }
                    ?: obj.optString("category").takeIf { it.isNotBlank() }
                    ?: obj.optString("module").takeIf { it.isNotBlank() }
                    ?: "OK",
            )
        } catch (t: Throwable) {
            AuxiliaryAdapterResult(
                engine = engineId,
                ok = false,
                version = null,
                supported = false,
                detail = "${t.javaClass.simpleName}: ${t.message ?: "Adapter call failed"}",
            )
        }
    }

    fun extractMedia(
        url: String,
        cookiesFile: File?,
        playlistAudioEnabled: Boolean = false,
        playlistMaxItems: Int = 0,
    ): PythonExtractOutcome {
        if (!ensureInitialized()) {
            return PythonExtractOutcome.Unavailable(
                PythonRuntimeManager.lastInitError ?: "Embedded Python runtime unavailable.",
            )
        }
        val paths = locateNativeBinaries()
        val ytdlpCacheDir = appContext?.cacheDir?.let {
            File(it, "ytdlp_cache").apply { mkdirs() }.absolutePath
        }
        return try {
            val rawJson = module().callAttr(
                "extract_media",
                url,
                paths.ffmpegPath,
                paths.quickJsPath,
                cookiesFile?.takeIf { it.exists() && it.length() > 0L }?.absolutePath,
                paths.ldLibraryPath,
                ytdlpCacheDir,
                playlistAudioEnabled,
                playlistMaxItems,
            ).toString()
            parseExtractJson(url, rawJson)
        } catch (t: Throwable) {
            PythonExtractOutcome.Failed(
                stage = "Embedded Python Bridge",
                extractor = "yt_dlp",
                engineVersion = lastProbe?.ytDlpVersion ?: "unknown",
                errorMessage = "${t.javaClass.simpleName}: ${t.message ?: "Extraction bridge error"}",
            )
        }
    }

    fun downloadMedia(
        url: String,
        formatSelector: String,
        outputDir: File,
        safeTitle: String,
        cookiesFile: File?,
        audioFormat: String? = null,
        audioQualityKbps: Int = 0,
        embedThumbnail: Boolean = false,
        embedMetadata: Boolean = false,
        onProgress: (status: String, downloaded: Long, total: Long, speed: Long, eta: Long) -> Unit,
    ): PythonDownloadOutcome {
        if (!ensureInitialized()) {
            return PythonDownloadOutcome.Failed(
                stage = "Embedded Python Init",
                engineVersion = "unavailable",
                errorMessage = PythonRuntimeManager.lastInitError ?: "Embedded Python runtime unavailable.",
            )
        }
        val paths = locateNativeBinaries()
        val ytdlpCacheDir = appContext?.cacheDir?.let {
            File(it, "ytdlp_cache").apply { mkdirs() }.absolutePath
        }
        val cb = object : PythonProgressCallback {
            override fun onProgress(status: String, downloaded: Long, total: Long, speed: Long, eta: Long) {
                onProgress(status, downloaded, total, speed, eta)
            }
        }
        return try {
            val rawJson = module().callAttr(
                "download_media",
                url,
                formatSelector,
                outputDir.absolutePath,
                safeTitle,
                paths.ffmpegPath,
                paths.quickJsPath,
                cookiesFile?.takeIf { it.exists() && it.length() > 0L }?.absolutePath,
                cb,
                paths.ldLibraryPath,
                ytdlpCacheDir,
                audioFormat,
                audioQualityKbps,
                embedThumbnail,
                embedMetadata,
            ).toString()
            parseDownloadJson(rawJson)
        } catch (t: Throwable) {
            PythonDownloadOutcome.Failed(
                stage = "Embedded Python Download",
                engineVersion = lastProbe?.ytDlpVersion ?: "unknown",
                errorMessage = "${t.javaClass.simpleName}: ${t.message ?: "Download bridge error"}",
            )
        }
    }

    internal fun parseProbeJson(rawJson: String): EmbeddedRuntimeProbeResult {
        val root = JSONObject(rawJson)
        val pyObj = root.optJSONObject("python")
        val pyOk = pyObj?.optBoolean("ok", false) ?: false
        val pyVer = pyObj?.optString("version")?.takeIf { it.isNotBlank() }
        val pyPlat = pyObj?.optString("platform")?.takeIf { it.isNotBlank() }

        val pkgLabels = listOf(
            "yt_dlp" to "yt-dlp",
            "yt_dlp_ejs" to "yt-dlp-ejs",
            "gallery_dl" to "gallery-dl",
            "streamlink" to "Streamlink",
            "you_get" to "you-get",
            "certifi" to "certifi (TLS CA)",
            "mutagen" to "mutagen",
            "Cryptodome" to "PyCryptodomex",
            "urllib3" to "urllib3",
            "websockets" to "websockets",
        )
        val pkgsJson = root.optJSONObject("packages") ?: JSONObject()
        val packages = pkgLabels.map { (mod, label) ->
            val o = pkgsJson.optJSONObject(mod)
            PackageProbeStatus(
                moduleName = mod,
                displayName = label,
                available = o?.optBoolean("ok", false) ?: false,
                version = o?.optString("version")?.takeIf { it.isNotBlank() && it != "null" },
                error = o?.optString("error")?.takeIf { it.isNotBlank() && it != "null" },
                solverAssetsOk = if (o != null && o.has("solver_assets_ok")) o.optBoolean("solver_assets_ok") else null,
            )
        }

        val binLabels = listOf(
            "ffmpeg" to "FFmpeg",
            "ffprobe" to "FFprobe",
            "quickjs" to "QuickJS",
        )
        val binsJson = root.optJSONObject("binaries") ?: JSONObject()
        val binaries = binLabels.map { (key, label) ->
            val o = binsJson.optJSONObject(key)
            BinaryProbeStatus(
                key = key,
                displayName = label,
                available = o?.optBoolean("ok", false) ?: false,
                version = o?.optString("version")?.takeIf { it.isNotBlank() && it != "null" },
                path = o?.optString("path")?.takeIf { it.isNotBlank() && it != "null" },
                error = o?.optString("error")?.takeIf { it.isNotBlank() && it != "null" },
                arch = o?.optString("arch")?.takeIf { it.isNotBlank() && it != "null" },
                smokeOk = if (o != null && o.has("smoke_ok")) o.optBoolean("smoke_ok") else null,
                smokeDetail = o?.optString("smoke_detail")?.takeIf { it.isNotBlank() && it != "null" },
                evalOk = if (o != null && o.has("eval_ok")) o.optBoolean("eval_ok") else null,
            )
        }

        return EmbeddedRuntimeProbeResult(
            initialized = true,
            pythonAvailable = pyOk,
            pythonVersion = pyVer,
            pythonPlatform = pyPlat,
            packages = packages,
            binaries = binaries,
        )
    }

    internal fun parseExtractJson(sourceUrl: String, rawJson: String): PythonExtractOutcome {
        val root = JSONObject(rawJson)
        val ok = root.optBoolean("ok", false)
        val engineVer = root.optString("engine_version", "unknown")
        if (!ok) {
            val status = root.optInt("http_status", -1).takeIf { it > 0 }
            val stage = root.optString("stage", "Metadata Extraction")
            val err = root.optString("error", "Extraction failed.")
            val extractor = root.optString("extractor", "yt_dlp")
            return if (status == 403 || status == 429) {
                PythonExtractOutcome.HttpError(status, stage, engineVer, err)
            } else {
                PythonExtractOutcome.Failed(stage, extractor, engineVer, err)
            }
        }

        val formatsArr = root.optJSONArray("formats")
        val formats = buildList {
            if (formatsArr != null) {
                for (i in 0 until formatsArr.length()) {
                    val f = formatsArr.getJSONObject(i)
                    val selector = f.optString("id", "best")
                    add(
                        MediaFormatOption(
                            id = selector,
                            label = f.optString("label", selector),
                            resolution = f.optString("resolution", "Auto"),
                            heightPx = f.optInt("height_px", 0),
                            widthPx = f.optInt("width_px", 0),
                            container = f.optString("container", "MP4"),
                            codecs = f.optString("codecs", ""),
                            bitrateBps = if (f.isNull("bitrate_bps")) null else f.optLong("bitrate_bps"),
                            estimatedSizeBytes = if (f.isNull("estimated_size_bytes")) null else f.optLong("estimated_size_bytes"),
                            frameRate = if (f.isNull("frame_rate")) null else f.optDouble("frame_rate"),
                            isAudioOnly = f.optBoolean("is_audio_only", false),
                            kind = StreamKind.YTDLP_ENGINE,
                            downloadUrl = sourceUrl,
                            sourceTag = f.optString("source_tag", "yt-dlp"),
                            formatSelector = selector,
                            needsMerge = f.optBoolean("needs_merge", false),
                        ),
                    )
                }
            }
        }

        val subsArr = root.optJSONArray("subtitles")
        val subs = buildList {
            if (subsArr != null) {
                for (i in 0 until subsArr.length()) {
                    val s = subsArr.optString(i)
                    if (s.isNotBlank()) add(s)
                }
            }
        }

        val playlistArr = root.optJSONArray("playlist_entries")
        val playlistEntries = buildList {
            if (playlistArr != null) {
                for (i in 0 until playlistArr.length()) {
                    val pe = playlistArr.optJSONObject(i) ?: continue
                    val trackUrl = pe.optString("url", "").trim()
                    if (trackUrl.isBlank()) continue
                    add(
                        com.example.core.extractor.PlaylistTrackItem(
                            index = pe.optInt("index", i + 1),
                            id = pe.optString("id", (i + 1).toString()),
                            title = pe.optString("title", "Track ${i + 1}"),
                            url = trackUrl,
                            durationMs = if (pe.isNull("duration_ms")) null else pe.optLong("duration_ms"),
                            uploader = pe.optString("uploader").takeIf { it.isNotBlank() && it != "null" },
                            thumbnailUrl = pe.optString("thumbnail_url").takeIf { it.isNotBlank() && it != "null" },
                        ),
                    )
                }
            }
        }

        return PythonExtractOutcome.Ok(
            ExtractedMedia(
                sourceUrl = root.optString("source_url", sourceUrl),
                title = root.optString("title", "Untitled Media"),
                siteName = root.optString("site_name", "yt-dlp"),
                description = root.optString("description", ""),
                thumbnailUrl = root.optString("thumbnail_url").takeIf { it.isNotBlank() && it != "null" },
                durationMs = if (root.isNull("duration_ms")) null else root.optLong("duration_ms"),
                uploader = root.optString("uploader").takeIf { it.isNotBlank() && it != "null" },
                extractorUsed = "yt-dlp $engineVer (${root.optString("extractor", "generic")})",
                formats = formats,
                isPlaylist = root.optBoolean("is_playlist", false),
                playlistCount = root.optInt("playlist_count", playlistEntries.size),
                playlistTitle = root.optString("playlist_title").takeIf { it.isNotBlank() && it != "null" },
                playlistEntries = playlistEntries,
                hasPlaylistParam = root.optBoolean("has_playlist_param", false),
                subtitles = subs,
                engineVersion = engineVer,
                channelId = root.optString("channel_id").takeIf { it.isNotBlank() && it != "null" },
                channelName = root.optString("channel_name").takeIf { it.isNotBlank() && it != "null" },
                videoId = root.optString("video_id").takeIf { it.isNotBlank() && it != "null" },
            ),
        )
    }

    internal fun parseDownloadJson(rawJson: String): PythonDownloadOutcome {
        val root = JSONObject(rawJson)
        val ok = root.optBoolean("ok", false)
        val engineVer = root.optString("engine_version", "unknown")
        if (!ok) {
            if (root.optBoolean("cancelled", false)) {
                return PythonDownloadOutcome.Cancelled(
                    engineVersion = engineVer,
                    message = root.optString("error", "Download cancelled."),
                )
            }
            val status = root.optInt("http_status", -1).takeIf { it > 0 }
            val stage = root.optString("stage", "Media Download")
            val err = root.optString("error", "Download failed.")
            return if (status == 403 || status == 429) {
                PythonDownloadOutcome.HttpError(status, stage, engineVer, err)
            } else {
                PythonDownloadOutcome.Failed(stage, engineVer, err)
            }
        }
        return PythonDownloadOutcome.Ok(
            filePath = root.optString("file_path"),
            sizeBytes = root.optLong("size_bytes", 0L),
            engineVersion = engineVer,
            extractor = root.optString("extractor", "yt-dlp"),
            container = root.optString("container", ""),
        )
    }

    companion object {
        fun getInstance(context: Context): EmbeddedPythonBridge = PythonRuntimeManager.getBridge(context)

        internal fun waitForProcessWithTimeout(proc: Process, timeoutSec: Long): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                return proc.waitFor(timeoutSec, TimeUnit.SECONDS)
            }
            val deadlineNs = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSec.coerceAtLeast(1L))
            while (true) {
                try {
                    proc.exitValue()
                    return true
                } catch (_: IllegalThreadStateException) {
                    if (System.nanoTime() >= deadlineNs) return false
                    try {
                        Thread.sleep(25L)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        return false
                    }
                }
            }
        }

        internal fun destroyProcessCompat(proc: Process) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                proc.destroyForcibly()
            } else {
                proc.destroy()
            }
        }
    }
}
