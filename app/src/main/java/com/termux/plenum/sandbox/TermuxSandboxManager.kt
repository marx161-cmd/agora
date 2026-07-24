package com.termux.plenum.sandbox

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.termux.plenum.sandbox.SandboxManager.FileEditResult
import com.termux.plenum.sandbox.SandboxManager.GrepMatch
import com.termux.plenum.sandbox.SandboxManager.PackageInfo
import com.termux.plenum.sandbox.SandboxManager.SandboxResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

private const val TERMUX_PREFIX = "/data/data/com.termux/files/usr"
private const val TERMUX_HOME = "/data/data/com.termux/files/home"
private const val TERMUX_BASH = "$TERMUX_PREFIX/bin/bash"
private const val TMUX_SESSION = "agora"
private const val OUTPUT_LIMIT = 15_000
private const val SU_BINARY = "/system/bin/su"

internal fun shouldUseTermuxSandbox(context: Context): Boolean =
    context.packageName.startsWith("com.termux.") && File(TERMUX_BASH).canExecute()

internal fun blockedRootCommandReason(command: String): String? {
    val normalized = command.replace('\n', ' ').replace('\r', ' ').trim()
    val destructiveSystem = Regex("""(^|[;&|(){}\s])(reboot|shutdown|fastboot|flash_image)(\s|[;&|()]|$)""")
    val blockDeviceWrite = Regex("""(^|[;&|(){}\s])(mkfs(\.[A-Za-z0-9_+-]+)?|dd\s+[^;&|]*\b(if|of)=/dev/block)(\s|[;&|()]|$)""")
    return when {
        destructiveSystem.containsMatchIn(normalized) ->
            "System power/bootloader commands are blocked in the Termux shell."
        blockDeviceWrite.containsMatchIn(normalized) ->
            "Block-device formatting or raw block-device dd commands are blocked in the Termux shell."
        else -> null
    }
}

private fun blockedTermuxCommandReason(command: String): String? {
    val normalized = command.replace('\n', ' ').replace('\r', ' ').trim()
    val rootEscalation = Regex("""(^|[;&|(){}\s])(sudo\s+su|sudo|su|tsu|magisk)(\s|[;&|()]|$)""")
    return when {
        rootEscalation.containsMatchIn(normalized) ->
            "Root escalation is blocked. Enable root shell access in Settings or use request_root_access for a one-shot audited root command."
        else -> blockedRootCommandReason(normalized)
    }
}

private fun blockedCommandReason(command: String, rootShellEnabled: Boolean): String? =
    if (rootShellEnabled) blockedRootCommandReason(command) else blockedTermuxCommandReason(command)

class TermuxSandboxManager(
    private val context: Context,
    private val isRootShellEnabled: () -> Boolean = { false }
) : SandboxManager {

    private var _rootEnabled: Boolean = false

    private val _terminalOutput = MutableStateFlow("")
    override val terminalOutput: StateFlow<String> = _terminalOutput

    private val _packageList = MutableStateFlow<List<PackageInfo>>(emptyList())
    override val packageList: StateFlow<List<PackageInfo>> = _packageList

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    override val snackbarMessage: StateFlow<String?> = _snackbarMessage

    private val _isBusy = MutableStateFlow(false)
    override val isBusy: StateFlow<Boolean> = _isBusy

    private val _isInstallingRootfs = MutableStateFlow(false)
    override val isInstallingRootfs: StateFlow<Boolean> = _isInstallingRootfs

    private val _downloadProgress = MutableStateFlow<Float?>(null)
    override val downloadProgress: StateFlow<Float?> = _downloadProgress

    override var pendingPkgName: String = ""
    override val lastError: String? = null

    override fun isAvailableSync(): Boolean = File(TERMUX_BASH).canExecute()
    override suspend fun isAvailable(): Boolean = File(TERMUX_BASH).canExecute()
    override suspend fun install(): Boolean = isAvailable()
    override fun installRootfs() {}
    override suspend fun refreshPackageList() {}
    override fun installPackage(name: String) {}
    override fun removePackage(name: String) {}
    override fun upgradePackages() {}
    override fun getSandboxHomeDir(): File? = File(TERMUX_HOME).takeIf { it.isDirectory }

    override suspend fun executeCommand(command: String, workdir: String, timeoutMs: Int): SandboxResult {
        if (!isAvailable()) return SandboxResult("", "Termux bash is not executable from this build", -1)

        _rootEnabled = isRootShellEnabled()
        blockedCommandReason(command, _rootEnabled)?.let { reason ->
            return SandboxResult("", reason, -1)
        }

        echoToTmux(command)

        return withContext(Dispatchers.IO) {
            try {
                val cmd = TERMUX_BASH
                val args = arrayOf(cmd, "-lc", command)
                val env = buildEnv()
                val dir = resolveWorkdir(workdir)
                val process = Runtime.getRuntime().exec(args, env, dir)

                val stdoutFuture = java.util.concurrent.CompletableFuture.supplyAsync {
                    readBounded(process.inputStream.bufferedReader())
                }
                val stderrFuture = java.util.concurrent.CompletableFuture.supplyAsync {
                    readBounded(process.errorStream.bufferedReader())
                }

                val completed = process.waitFor(timeoutMs.coerceIn(1, 300_000).toLong(), TimeUnit.MILLISECONDS)
                if (!completed) {
                    process.destroyForcibly()
                    val stdout = stdoutFuture.get(1, TimeUnit.SECONDS)
                    val stderr = stderrFuture.get(1, TimeUnit.SECONDS)
                    return@withContext SandboxResult(stdout, stderr + "\n[timed out after ${timeoutMs}ms]", -1)
                }
                val exitCode = process.exitValue()
                val stdout = stdoutFuture.get()
                val stderr = stderrFuture.get()
                SandboxResult(stdout, stderr, exitCode)
            } catch (e: Exception) {
                SandboxResult("", e.message ?: "exec failed", -1)
            }
        }
    }

    override suspend fun fileRead(path: String, offset: Long, limit: Long): String {
        val f = resolvePath(path)
        if (!f.exists()) throw IllegalStateException("File not found: $path")
        val fileSize = f.length().toInt()
        val start = offset.coerceIn(0, fileSize.toLong()).toInt()
        val max = com.termux.plenum.util.Constants.MAX_TOOL_RESULT_LENGTH
        val end = if (limit > 0) minOf(start + limit.toInt(), fileSize) else minOf(start + max, fileSize)
        return withContext(Dispatchers.IO) {
            val buf = ByteArray(end - start)
            f.inputStream().use { it.skip(start.toLong()); it.read(buf) }
            String(buf, Charsets.UTF_8)
        }
    }

    override suspend fun fileWrite(path: String, content: String): String? {
        return withContext(Dispatchers.IO) {
            try {
                val f = resolvePath(path)
                f.parentFile?.mkdirs()
                f.writeText(content, Charsets.UTF_8)
                null
            } catch (e: Throwable) {
                "Termux file write failed: ${e.message}"
            }
        }
    }

    override suspend fun fileGlob(pattern: String, basePath: String, depth: Int?): List<String> {
        return withContext(Dispatchers.IO) {
            val base = if (basePath.isBlank()) TERMUX_HOME else resolvePath(basePath).absolutePath
            if (!File(base).isDirectory) return@withContext emptyList<String>()
            val files = mutableListOf<String>()
            walkFiles(File(base), files, TERMUX_HOME, depth ?: -1)
            globMatch(files, pattern)
        }
    }

    override suspend fun fileGrep(pattern: String, basePath: String, fileGlob: String): Result<List<GrepMatch>> {
        return withContext(Dispatchers.IO) {
            try {
                val regex = try { Regex(pattern) } catch (_: Throwable) {
                    Regex(java.util.regex.Pattern.quote(pattern))
                }
                val candidates = if (fileGlob.isNotBlank()) {
                    fileGlob(fileGlob, basePath)
                } else {
                    val base = if (basePath.isBlank()) TERMUX_HOME else resolvePath(basePath).absolutePath
                    val files = mutableListOf<String>()
                    walkFiles(File(base), files, TERMUX_HOME, -1)
                    files
                }
                val matches = mutableListOf<GrepMatch>()
                for (path in candidates) {
                    try {
                        val f = if (path.startsWith("/")) resolvePath(path) else resolvePath("/$path")
                        if (!f.exists() || f.length() > 5_000_000L) continue
                        val text = f.readText(Charsets.UTF_8)
                        if (text.contains('\u0000')) continue
                        text.lines().forEachIndexed { i, line ->
                            if (regex.containsMatchIn(line))
                                matches.add(GrepMatch(path = path, line = i + 1, content = line.take(500)))
                        }
                    } catch (_: Throwable) {}
                }
                Result.success(matches)
            } catch (e: Throwable) {
                Result.failure(e)
            }
        }
    }

    override suspend fun fileEdit(path: String, oldString: String, newString: String, replaceAll: Boolean): FileEditResult {
        return withContext(Dispatchers.IO) {
            try {
                val f = resolvePath(path)
                if (!f.exists()) return@withContext FileEditResult(0, "File not found: $path")
                if (f.length() > com.termux.plenum.util.Constants.MAX_FILE_CONTENT_READ_LENGTH)
                    return@withContext FileEditResult(0, "File too large to edit (>${com.termux.plenum.util.Constants.MAX_FILE_CONTENT_READ_LENGTH / 1000}KB)")
                val content = f.readText(Charsets.UTF_8)
                val count = content.split(oldString).size - 1
                if (count == 0) FileEditResult(0, "old_string not found in file")
                else if (count > 1 && !replaceAll) FileEditResult(0, "Found $count matches. Use replace_all=true.")
                else {
                    f.writeText(content.replace(oldString, newString), Charsets.UTF_8)
                    FileEditResult(if (replaceAll) count else 1)
                }
            } catch (e: Throwable) {
                FileEditResult(0, "Termux file edit failed: ${e.message}")
            }
        }
    }

    override suspend fun apkInstall(packageName: String, onProgress: (String) -> Unit): Boolean = false
    override suspend fun apkUpgrade(onProgress: (String) -> Unit): Int = 0
    override suspend fun apkList(): List<PackageInfo> = emptyList()
    override suspend fun apkDelete(packageName: String): Boolean = false

    override suspend fun getDiskUsageMB(): Long {
        val home = File(TERMUX_HOME)
        if (!home.isDirectory) return 0
        return withContext(Dispatchers.IO) {
            var total = 0L
            home.walkTopDown().forEach { total += it.length() }
            total / (1024 * 1024)
        }
    }

    override suspend fun reset(): Boolean = true

    override fun close() {}

    private fun echoToTmux(command: String) {
        try {
            val tmuxBin = "$TERMUX_PREFIX/bin/tmux"
            if (!File(tmuxBin).canExecute()) return
            val display = command.take(200).replace("'", "'\\''")
            val hasSu = File(SU_BINARY).canExecute()
            if (hasSu) {
                Runtime.getRuntime().exec(arrayOf(SU_BINARY, "-c", "$tmuxBin has-session -t $TMUX_SESSION || $tmuxBin new-session -d -s $TMUX_SESSION")).waitFor(2, TimeUnit.SECONDS)
                Runtime.getRuntime().exec(arrayOf(SU_BINARY, "-c", "$tmuxBin send-keys -t $TMUX_SESSION '# [Plenum] $display' Enter")).waitFor(2, TimeUnit.SECONDS)
            }
        } catch (_: Exception) {}
    }

    private fun buildEnv(): Array<String> = arrayOf(
        "HOME=$TERMUX_HOME",
        "PREFIX=$TERMUX_PREFIX",
        "TMPDIR=$TERMUX_PREFIX/tmp",
        "PATH=$TERMUX_PREFIX/bin:$TERMUX_PREFIX/bin/applets:/system/bin:/system/xbin",
        "LANG=C.UTF-8",
        "TERM=xterm-256color"
    )

    private fun resolveWorkdir(workdir: String): File {
        if (workdir.isBlank()) return File(TERMUX_HOME)
        return if (workdir.startsWith("/root")) {
            File(TERMUX_HOME, workdir.removePrefix("/root").trimStart('/'))
        } else {
            File(workdir)
        }.takeIf { it.isDirectory || it.mkdirs() } ?: File(TERMUX_HOME)
    }

    private fun resolvePath(path: String): File {
        val sanitized = path.trim().ifEmpty { "/root" }
        if (!sanitized.startsWith("/")) throw IllegalArgumentException("Absolute path required: $path")
        val parts = sanitized.split("/").filter { it.isNotEmpty() }
        if (parts.any { it == ".." }) throw IllegalArgumentException("Path traversal denied: $path")
        val rel = if (parts.firstOrNull() == "root") parts.drop(1) else parts
        val root = File(TERMUX_HOME)
        val candidate = if (rel.isEmpty()) root else File(root, rel.joinToString(File.separator))
        val rootCanon = root.canonicalPath
        val candidateCanon = candidate.canonicalPath
        if (candidateCanon != rootCanon && !candidateCanon.startsWith(rootCanon + File.separator))
            throw IllegalArgumentException("Path outside Termux home: $path")
        return candidate
    }

    private fun walkFiles(dir: File, results: MutableList<String>, root: String, maxDepth: Int, currentDepth: Int = 0) {
        if (maxDepth >= 0 && currentDepth > maxDepth) return
        val entries = dir.listFiles() ?: return
        for (file in entries) {
            val rel = file.canonicalPath.removePrefix(root).removePrefix(File.separator)
                .replace(File.separatorChar, '/')
            val vpath = if (rel.isEmpty()) "/root" else "/root/$rel"
            results.add(vpath)
            if (file.isDirectory) walkFiles(file, results, root, maxDepth, currentDepth + 1)
        }
    }

    private fun globMatch(paths: List<String>, pattern: String): List<String> {
        if (pattern.isBlank() || pattern == "*" || pattern == "/**") return paths
        val raw = pattern.replace("/**", "/{globstar}")
        val parts = raw.split("/").map { segment ->
            when (segment) {
                "{globstar}" -> ".*"
                "**" -> ".*"
                "*" -> "[^/]*"
                else -> Regex.escape(segment)
                    .replace("\\*", "[^/]*")
                    .replace("\\?", ".")
            }
        }
        val start = if (pattern.startsWith("/")) "^" else ""
        val regex = Regex(start + parts.joinToString("/"))
        return paths.filter { regex.containsMatchIn(it) }
    }

    private fun readBounded(reader: BufferedReader): String {
        val sb = StringBuilder()
        reader.use {
            var line = it.readLine()
            while (line != null) {
                if (sb.length < OUTPUT_LIMIT) sb.append(line).append('\n')
                line = it.readLine()
            }
        }
        return sb.toString().take(OUTPUT_LIMIT)
    }
}

fun openSandboxHome(context: Context) {
    try {
        val home = File(TERMUX_HOME)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", home)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "resource/folder")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    } catch (_: Exception) {
        try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(android.net.Uri.parse(TERMUX_HOME), "resource/folder")
            }
            context.startActivity(intent)
        } catch (_: Exception) {}
    }
}
