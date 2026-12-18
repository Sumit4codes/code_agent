package com.koda.dev.core.terminal

import android.content.Context
import android.net.Uri
import com.koda.dev.core.files.ProjectFileSystem
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import javax.inject.Inject
import javax.inject.Singleton

class PosixTerminalExecutor(
    private val context: Context? = null,
    val nativeBinaryManager: NativeBinaryManager? = null,
    val alpineBootstrapManager: AlpineBootstrapManager? = null,
    val ubuntuBootstrapManager: UbuntuBootstrapManager? = null
) : TerminalExecutor {

    // Secondary constructors for unit tests or legacy callers without Android Context
    constructor() : this(null, null, null, null)
    constructor(
        context: Context?,
        nativeBinaryManager: NativeBinaryManager?,
        alpineBootstrapManager: AlpineBootstrapManager?
    ) : this(
        context,
        nativeBinaryManager,
        alpineBootstrapManager,
        nativeBinaryManager?.ubuntuBootstrapManager
    )

    var ioDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO

    private var fileSystem: ProjectFileSystem? = null
    private var projectRootUri: Uri? = null
    private var baseProjectDir: File? = null
    var currentWorkingDir: File? = null
        private set
    private var previousWorkingDir: File? = null

    override var isEnabled: Boolean = true

    fun isUbuntuActive(): Boolean {
        return nativeBinaryManager?.isUbuntuReady() == true || ubuntuBootstrapManager?.isInstalled() == true
    }

    fun isAlpineActive(): Boolean {
        return nativeBinaryManager?.isAlpineReady() == true || alpineBootstrapManager?.isInstalled() == true
    }

    override fun bind(fileSystem: ProjectFileSystem, rootUri: Uri?, localWorkDir: File?) {
        this.fileSystem = fileSystem
        this.projectRootUri = rootUri
        val dir = localWorkDir ?: run {
            val path = rootUri?.path ?: rootUri?.toString()?.removePrefix("file://")
            val f = path?.let { File(it) }
            if (f != null && f.exists() && f.isDirectory) f else null
        }
        this.baseProjectDir = dir
        this.currentWorkingDir = dir
        this.previousWorkingDir = dir
    }

    override fun unbind() {
        this.fileSystem = null
        this.projectRootUri = null
        this.baseProjectDir = null
        this.currentWorkingDir = null
        this.previousWorkingDir = null
    }

    override val activeDirectory: File?
        get() = currentWorkingDir ?: baseProjectDir

    fun setWorkingDirectory(dir: File) {
        if (dir.exists() && dir.isDirectory) {
            this.previousWorkingDir = this.currentWorkingDir ?: dir
            this.currentWorkingDir = try { dir.canonicalFile } catch (_: Exception) { dir.absoluteFile }
        }
    }

    private fun buildShellPreamble(): String {
        val nativeDir = try { context?.applicationInfo?.nativeLibraryDir } catch (_: Exception) { null }
        if (nativeDir.isNullOrBlank()) return ""
        val sb = StringBuilder()
        val gitLib = File(nativeDir, "libgit.so")
        if (gitLib.exists()) {
            sb.append("git() { \"${gitLib.absolutePath}\" \"\$@\"; }; export -f git 2>/dev/null || true;\n")
        }
        val busyboxLib = File(nativeDir, "libbusybox.so")
        if (busyboxLib.exists()) {
            sb.append("busybox() { \"${busyboxLib.absolutePath}\" \"\$@\"; }; export -f busybox 2>/dev/null || true;\n")
        }
        return sb.toString().trimEnd()
    }

    private fun resolveShellExecutable(): String {
        return when {
            File("/system/bin/sh").exists() -> "/system/bin/sh"
            File("/bin/sh").exists() -> "/bin/sh"
            else -> "sh"
        }
    }

    /**
     * The host shell is only a test/legacy fallback for instances created without Android
     * context and native binaries. Production instances must never run commands outside Linux.
     */
    private fun allowsHostShellFallback(): Boolean = context == null && nativeBinaryManager == null

    private fun linuxUnavailable(onOutput: ((String) -> Unit)?): TerminalResult {
        val message = "Linux environment is unavailable: PRoot was not found. " +
            "Reinstall Koda Dev or install Ubuntu from the Terminal."
        onOutput?.invoke(message)
        return TerminalResult.Error(message, 127)
    }

    private fun buildPathEnvironment(): String {
        val pathEntries = mutableListOf<String>()
        val nativeDir = try { context?.applicationInfo?.nativeLibraryDir } catch (_: Exception) { null }
        if (!nativeDir.isNullOrBlank()) {
            pathEntries.add(nativeDir)
        }
        val filesBin = try { context?.filesDir?.let { File(it, "bin").absolutePath } } catch (_: Exception) { null }
        if (!filesBin.isNullOrBlank()) {
            pathEntries.add(filesBin)
        }
        val systemPath = System.getenv("PATH") ?: "/system/bin:/system/xbin:/bin:/usr/bin"
        pathEntries.add(systemPath)
        for (stdPath in listOf("/system/bin", "/system/xbin", "/vendor/bin", "/apex/com.android.runtime/bin")) {
            if (!pathEntries.any { it.contains(stdPath) }) {
                pathEntries.add(stdPath)
            }
        }
        return pathEntries.joinToString(":")
    }

    override suspend fun execute(command: String, onOutput: ((String) -> Unit)?): TerminalResult = withContext(ioDispatcher) {
        if (!isEnabled) {
            return@withContext TerminalResult.Disabled
        }
        val trimmed = command.trim()
        if (trimmed.isEmpty()) {
            return@withContext TerminalResult.Success("", 0)
        }

        // Special command to set up or reinstall Linux distributions on device
        if (trimmed == "setup-ubuntu" || trimmed == "install-ubuntu") {
            return@withContext bootstrapUbuntu(onOutput)
        }
        if (trimmed == "setup-alpine" || trimmed == "install-alpine") {
            return@withContext bootstrapAlpine(onOutput)
        }

        val workDir = currentWorkingDir ?: baseProjectDir ?: run {
            val fallback = try {
                context?.filesDir ?: File(System.getProperty("user.dir") ?: ".")
            } catch (_: Exception) {
                File(".")
            }
            currentWorkingDir = fallback
            fallback
        }

        // Handle standalone `cd` command to persist working directory
        if (trimmed == "cd" || trimmed.startsWith("cd ") || trimmed.startsWith("cd\t")) {
            val targetArg = trimmed.removePrefix("cd").trim()
            val changeResult = handleCd(targetArg, workDir)
            if (changeResult != null) {
                if (changeResult is TerminalResult.Error) {
                    onOutput?.invoke(changeResult.message)
                }
                return@withContext changeResult
            }
        }

        if (isUbuntuActive()) {
            executeUbuntuProcess(trimmed, workDir, onOutput)
        } else if (isAlpineActive()) {
            executeAlpineProcess(trimmed, workDir, onOutput)
        } else if (nativeBinaryManager?.isPRootAvailable() == true) {
            onOutput?.invoke("==> Ubuntu 24.04 LTS is the default terminal environment. Initializing userland...")
            val bootResult = bootstrapUbuntu(onOutput)
            if (bootResult is TerminalResult.Success) {
                executeUbuntuProcess(trimmed, workDir, onOutput)
            } else {
                bootResult
            }
        } else if (allowsHostShellFallback()) {
            executeHostProcess(trimmed, workDir, onOutput)
        } else {
            linuxUnavailable(onOutput)
        }
    }

    suspend fun bootstrapUbuntu(onOutput: ((String) -> Unit)?): TerminalResult = withContext(ioDispatcher) {
        val mgr = ubuntuBootstrapManager ?: nativeBinaryManager?.ubuntuBootstrapManager ?: run {
            val msg = "Ubuntu bootstrap manager is not configured in this environment."
            onOutput?.invoke(msg)
            return@withContext TerminalResult.Error(msg, 1)
        }

        onOutput?.invoke("==> Initializing Ubuntu 24.04 LTS (glibc) environment for Koda Dev...")
        val result = mgr.bootstrap { stage, progress ->
            val pct = if (progress >= 0f) " [${(progress * 100).toInt()}%]" else ""
            onOutput?.invoke("$stage$pct")
        }

        if (result.isSuccess) {
            val successMsg = """
                [+] Ubuntu 24.04 LTS initialized successfully!
                • GNU C Library: glibc 2.39 native
                • Package manager available: apt / apt-get
                • Shell: /bin/bash
                • Install tools:
                    apt update
                    apt install -y git openssh-client ca-certificates (Git, SSH & TLS certs)
                    apt install -y build-essential       (GCC, G++, Make, C/C++ compiler)
                    apt install -y python3 python3-pip   (Python 3 + pip)
                    apt install -y openjdk-21-jdk-headless (Java 21 JDK for builds)
                    apt install -y nodejs npm             (Node.js & NPM)
                    apt install -y rustc cargo            (Rust compiler & Cargo)
                    apt install -y golang                 (Go programming language)
                • Type 'help' or 'bins' for more details.
            """.trimIndent()
            onOutput?.invoke(successMsg)
            TerminalResult.Success(successMsg, 0)
        } else {
            val err = "[-] Bootstrap failed: ${result.exceptionOrNull()?.message}"
            onOutput?.invoke(err)
            TerminalResult.Error(err, 1)
        }
    }

    suspend fun bootstrapAlpine(onOutput: ((String) -> Unit)?): TerminalResult = withContext(ioDispatcher) {
        val mgr = alpineBootstrapManager ?: run {
            val msg = "Alpine bootstrap manager is not configured in this environment."
            onOutput?.invoke(msg)
            return@withContext TerminalResult.Error(msg, 1)
        }

        onOutput?.invoke("==> Initializing Alpine Linux environment for Koda Dev...")
        val result = mgr.bootstrap { stage, progress ->
            val pct = if (progress >= 0f) " [${(progress * 100).toInt()}%]" else ""
            onOutput?.invoke("$stage$pct")
        }

        if (result.isSuccess) {
            val successMsg = """
                [+] Alpine Linux initialized successfully!
                • Package manager available: apk
                • Install tools:
                    apk add git            (Git version control)
                    apk add python3 py3-pip (Python 3 + pip)
                    apk add gcc g++ make    (C/C++ compiler and build tools)
                • Type 'help' or 'bins' for more details.
            """.trimIndent()
            onOutput?.invoke(successMsg)
            TerminalResult.Success(successMsg, 0)
        } else {
            val err = "[-] Bootstrap failed: ${result.exceptionOrNull()?.message}"
            onOutput?.invoke(err)
            TerminalResult.Error(err, 1)
        }
    }

    private fun handleCd(targetArg: String, currentDir: File): TerminalResult? {
        val homeDir = baseProjectDir ?: context?.filesDir ?: File(System.getProperty("user.home") ?: ".")
        val targetFile = when {
            targetArg.isEmpty() || targetArg == "~" -> homeDir
            targetArg == "-" -> previousWorkingDir ?: homeDir
            targetArg.startsWith("/") -> File(targetArg)
            else -> File(currentDir, targetArg)
        }

        val canonical = try { targetFile.canonicalFile } catch (_: Exception) { targetFile.absoluteFile }
        if (!canonical.exists()) {
            return TerminalResult.Error("cd: $targetArg: No such file or directory", 1)
        }
        if (!canonical.isDirectory) {
            return TerminalResult.Error("cd: $targetArg: Not a directory", 1)
        }

        // Guard against navigating into directories without read/execute permissions for current app UID
        if (!canonical.canRead() && !canonical.canExecute()) {
            return TerminalResult.Error("cd: $targetArg: Permission denied", 1)
        }

        previousWorkingDir = currentDir
        currentWorkingDir = canonical
        return TerminalResult.Success("", 0)
    }

    fun buildProcessBuilder(command: String, workingDir: File? = null): ProcessBuilder {
        val workDir = workingDir ?: currentWorkingDir ?: baseProjectDir ?: run {
            try { context?.filesDir ?: File(".") } catch (_: Exception) { File(".") }
        }
        val trimmed = command.trim()
        return when {
            isUbuntuActive() -> buildUbuntuProcessBuilder(trimmed, workDir)
            isAlpineActive() -> buildAlpineProcessBuilder(trimmed, workDir)
            allowsHostShellFallback() -> buildHostProcessBuilder(trimmed, workDir)
            else -> throw IllegalStateException(
                "Linux environment is unavailable: PRoot was not found."
            )
        }
    }

    fun buildUbuntuProcessBuilder(command: String, workingDir: File): ProcessBuilder {
        val prootExec = nativeBinaryManager?.resolvePRootExecutable()
            ?: return if (allowsHostShellFallback()) {
                buildHostProcessBuilder(command, workingDir)
            } else {
                throw IllegalStateException(
                    "Linux environment is unavailable: PRoot was not found."
                )
            }

        val mgr = ubuntuBootstrapManager ?: nativeBinaryManager.ubuntuBootstrapManager
        val nativeDir = context?.applicationInfo?.nativeLibraryDir?.let { File(it) }
        val rootDir = mgr.rootDir
        val ubuntuDir = mgr.ubuntuDir
        val tmpDir = mgr.tmpDir
        val publicDir = mgr.publicDir

        val args = mutableListOf<String>()
        args.add(prootExec)
        args.add("--kill-on-exit")
        args.add("-r")
        args.add(ubuntuDir.absolutePath)
        args.add("-0")
        args.add("--link2symlink")
        args.add("--sysvipc")
        args.add("-L")

        mgr.setupSupportingLibraries()
        mgr.ensureGitConfigured()

        val boundSources = mutableListOf<String>()

        fun addBind(src: String, dst: String? = null) {
            val srcFile = File(src)
            if (srcFile.exists()) {
                args.add("-b")
                if (dst != null) {
                    args.add("$src:$dst")
                } else {
                    args.add(src)
                }
                boundSources.add(srcFile.absolutePath)
                try {
                    boundSources.add(srcFile.canonicalPath)
                } catch (_: Exception) {}
            }
        }

        for (m in listOf("/dev", "/proc", "/sys")) {
            addBind(m)
        }
        if (File("/dev/urandom").exists()) {
            args.add("-b")
            args.add("/dev/urandom:/dev/random")
        }

        for (storage in listOf("/sdcard", "/storage", "/mnt/sdcard")) {
            addBind(storage)
        }

        if (nativeDir != null && nativeDir.exists()) {
            addBind(nativeDir.absolutePath)
        }
        addBind(rootDir.absolutePath)

        val rootHome = File(ubuntuDir, "root")
        rootHome.mkdirs()
        args.add("-b")
        args.add("${publicDir.absolutePath}:/home")
        boundSources.add(publicDir.absolutePath)
        try { boundSources.add(publicDir.canonicalPath) } catch (_: Exception) {}

        val shm = File(ubuntuDir, "tmp")
        shm.mkdirs()
        args.add("-b")
        args.add("${shm.absolutePath}:/dev/shm")

        val hostWorkDir = workingDir.absolutePath
        val workCanon = try { workingDir.canonicalPath } catch (_: Exception) { hostWorkDir }

        val isAlreadyBound = boundSources.any { boundPath ->
            hostWorkDir == boundPath || hostWorkDir.startsWith("$boundPath/") ||
                workCanon == boundPath || workCanon.startsWith("$boundPath/")
        }

        if (workingDir.exists()) {
            if (!isAlreadyBound) {
                args.add("-b")
                args.add(hostWorkDir)
            }
            args.add("-w")
            args.add(hostWorkDir)
        } else {
            args.add("-w")
            args.add("/root")
        }

        val bashFile = File(ubuntuDir, "bin/bash")
        val usrBashFile = File(ubuntuDir, "usr/bin/bash")
        val shellPath = when {
            bashFile.exists() -> "/bin/bash"
            usrBashFile.exists() -> "/usr/bin/bash"
            else -> "/bin/sh"
        }

        args.add(shellPath)
        args.add("-c")
        args.add(command)

        val pb = ProcessBuilder(args)
            .directory(if (workingDir.exists()) workingDir else rootDir)
            .redirectErrorStream(true)

        val env = pb.environment()
        env["PROOT_TMP_DIR"] = tmpDir.absolutePath
        if (nativeDir != null) {
            env["PROOT_LOADER"] = File(nativeDir, "libproot.so").absolutePath
            val loader32 = File(nativeDir, "libproot32.so")
            if (loader32.exists()) {
                env["PROOT_LOADER32"] = loader32.absolutePath
            }
            env["LD_LIBRARY_PATH"] = "${rootDir.absolutePath}:${nativeDir.absolutePath}"
        } else {
            env["LD_LIBRARY_PATH"] = rootDir.absolutePath
        }
        env["PATH"] = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
        env["HOME"] = "/root"
        env["USER"] = "root"
        env["SHELL"] = shellPath
        env["TERM"] = "xterm-256color"
        env["LANG"] = "C.UTF-8"
        env["LC_ALL"] = "C.UTF-8"
        env["DEBIAN_FRONTEND"] = "noninteractive"
        env["PYTHONUNBUFFERED"] = "1"
        env["GIT_CONFIG_PARAMETERS"] = "'core.createObject=rename' 'core.filemode=false' 'core.symlinks=false' 'safe.directory=*'"
        env["GIT_OPTIONAL_LOCKS"] = "0"
        applyContainerCaEnv(env, rootfsDir = ubuntuDir, homeDirOnHost = File(ubuntuDir, "root"))

        return pb
    }

    private suspend fun executeUbuntuProcess(
        command: String,
        workingDir: File,
        onOutput: ((String) -> Unit)?,
        timeoutMs: Long = 120_000L
    ): TerminalResult = withContext(ioDispatcher) {
        val effectiveTimeoutMs = if (timeoutMs == 120_000L && (command.contains("apt") || command.contains("gradle") || command.contains("build") || command.contains("make") || command.contains("cmake") || command.contains("cargo") || command.contains("npm"))) {
            600_000L // 10 minutes for package installations and builds
        } else {
            timeoutMs
        }

        if (nativeBinaryManager?.resolvePRootExecutable() == null) {
            return@withContext if (allowsHostShellFallback()) {
                executeHostProcess(command, workingDir, onOutput, effectiveTimeoutMs)
            } else {
                linuxUnavailable(onOutput)
            }
        }

        try {
            val pb = buildUbuntuProcessBuilder(command, workingDir)
            val result = withTimeoutOrNull(effectiveTimeoutMs) {
                val process = pb.start()
                runProcessStream(process, onOutput)
            }

            result ?: run {
                val timeoutMsg = "Command timed out after ${effectiveTimeoutMs / 1000} seconds."
                onOutput?.invoke(timeoutMsg)
                TerminalResult.Error(timeoutMsg, 124)
            }
        } catch (e: Exception) {
            val errMsg = "PRoot Ubuntu execution error: ${e.message}"
            onOutput?.invoke(errMsg)
            TerminalResult.Error(errMsg, 1)
        }
    }

    fun buildAlpineProcessBuilder(command: String, workingDir: File): ProcessBuilder {
        val prootExec = nativeBinaryManager?.resolvePRootExecutable()
            ?: return if (allowsHostShellFallback()) {
                buildHostProcessBuilder(command, workingDir)
            } else {
                throw IllegalStateException(
                    "Linux environment is unavailable: PRoot was not found."
                )
            }

        val nativeDir = context?.applicationInfo?.nativeLibraryDir?.let { File(it) }
        val rootDir = alpineBootstrapManager?.rootDir
            ?: context?.filesDir
            ?: File(".")
        val alpineDir = alpineBootstrapManager?.alpineDir ?: File(rootDir, "alpine")
        val tmpDir = alpineBootstrapManager?.tmpDir ?: File(rootDir, "tmp")
        val publicDir = alpineBootstrapManager?.publicDir ?: File(rootDir, "public")

        val args = mutableListOf<String>()
        args.add(prootExec)
        args.add("--kill-on-exit")
        args.add("-r")
        args.add(alpineDir.absolutePath)
        args.add("-0")
        args.add("--link2symlink")
        args.add("--sysvipc")
        args.add("-L")

        alpineBootstrapManager?.setupSupportingLibraries()
        alpineBootstrapManager?.ensureGitConfigured()

        val boundSources = mutableListOf<String>()

        fun addBind(src: String, dst: String? = null) {
            val srcFile = File(src)
            if (srcFile.exists()) {
                args.add("-b")
                if (dst != null) {
                    args.add("$src:$dst")
                } else {
                    args.add(src)
                }
                boundSources.add(srcFile.absolutePath)
                try {
                    boundSources.add(srcFile.canonicalPath)
                } catch (_: Exception) {}
            }
        }

        for (m in listOf("/dev", "/proc", "/sys")) {
            addBind(m)
        }
        if (File("/dev/urandom").exists()) {
            args.add("-b")
            args.add("/dev/urandom:/dev/random")
        }

        for (storage in listOf("/sdcard", "/storage", "/mnt/sdcard")) {
            addBind(storage)
        }

        if (nativeDir != null && nativeDir.exists()) {
            addBind(nativeDir.absolutePath)
        }
        addBind(rootDir.absolutePath)

        args.add("-b")
        args.add("${publicDir.absolutePath}:/root")
        args.add("-b")
        args.add("${publicDir.absolutePath}:/home")
        boundSources.add(publicDir.absolutePath)
        try { boundSources.add(publicDir.canonicalPath) } catch (_: Exception) {}

        val shm = File(alpineDir, "tmp")
        shm.mkdirs()
        args.add("-b")
        args.add("${shm.absolutePath}:/dev/shm")

        val hostWorkDir = workingDir.absolutePath
        val workCanon = try { workingDir.canonicalPath } catch (_: Exception) { hostWorkDir }

        val isAlreadyBound = boundSources.any { boundPath ->
            hostWorkDir == boundPath || hostWorkDir.startsWith("$boundPath/") ||
                workCanon == boundPath || workCanon.startsWith("$boundPath/")
        }

        if (workingDir.exists()) {
            if (!isAlreadyBound) {
                args.add("-b")
                args.add(hostWorkDir)
            }
            args.add("-w")
            args.add(hostWorkDir)
        } else {
            args.add("-w")
            args.add("/root")
        }

        args.add("/bin/sh")
        args.add("-c")
        args.add(command)

        val pb = ProcessBuilder(args)
            .directory(if (workingDir.exists()) workingDir else rootDir)
            .redirectErrorStream(true)

        val env = pb.environment()
        env["PROOT_TMP_DIR"] = tmpDir.absolutePath
        if (nativeDir != null) {
            env["PROOT_LOADER"] = File(nativeDir, "libproot.so").absolutePath
            val loader32 = File(nativeDir, "libproot32.so")
            if (loader32.exists()) {
                env["PROOT_LOADER32"] = loader32.absolutePath
            }
            env["LD_LIBRARY_PATH"] = "${rootDir.absolutePath}:${nativeDir.absolutePath}"
        } else {
            env["LD_LIBRARY_PATH"] = rootDir.absolutePath
        }
        env["PATH"] = "/usr/local/bin:/usr/bin:/bin:/usr/local/sbin:/usr/sbin:/sbin"
        env["HOME"] = "/root"
        env["USER"] = "root"
        env["SHELL"] = "/bin/sh"
        env["TERM"] = "xterm-256color"
        env["LANG"] = "C.UTF-8"
        env["LC_ALL"] = "C.UTF-8"
        env["PYTHONUNBUFFERED"] = "1"
        env["GIT_CONFIG_PARAMETERS"] = "'core.createObject=rename' 'core.filemode=false' 'core.symlinks=false' 'safe.directory=*'"
        env["GIT_OPTIONAL_LOCKS"] = "0"
        applyContainerCaEnv(env, rootfsDir = alpineDir, homeDirOnHost = publicDir)

        return pb
    }

    fun buildHostProcessBuilder(command: String, workingDir: File): ProcessBuilder {
        val shell = resolveShellExecutable()
        val preamble = buildShellPreamble()
        val finalCommand = if (preamble.isNotEmpty()) "$preamble\n$command" else command
        val pb = ProcessBuilder(shell, "-c", finalCommand)
            .directory(workingDir)
            .redirectErrorStream(true)

        val env = pb.environment()
        env["PATH"] = buildPathEnvironment()
        env["HOME"] = workingDir.absolutePath
        env["PWD"] = workingDir.absolutePath
        env["TMPDIR"] = try { context?.cacheDir?.absolutePath ?: "/data/local/tmp" } catch (_: Exception) { "/tmp" }
        env["TERM"] = "xterm-256color"
        env["PYTHONUNBUFFERED"] = "1"
        env["GIT_TERMINAL_PROMPT"] = "0"
        env["GIT_CONFIG_PARAMETERS"] = "'core.createObject=rename' 'core.filemode=false' 'core.symlinks=false' 'safe.directory=*'"
        env["GIT_OPTIONAL_LOCKS"] = "0"
        env["LC_ALL"] = "C.UTF-8"
        if (context != null) {
            val hostGitHome = File(context.filesDir, "git_home")
            val hostGitCfg = File(hostGitHome, ".gitconfig")
            if (hostGitCfg.exists()) {
                env["GIT_CONFIG_GLOBAL"] = hostGitCfg.absolutePath
            }
            val hostCa = File(hostGitHome, GitEnvironmentManager.CA_BUNDLE_FILENAME)
            if (hostCa.exists()) {
                env["SSL_CERT_FILE"] = hostCa.absolutePath
                env["GIT_SSL_CAINFO"] = hostCa.absolutePath
            }
        }

        return pb
    }

    private fun applyContainerCaEnv(
        env: MutableMap<String, String>,
        rootfsDir: File,
        homeDirOnHost: File
    ) {
        val sysCa = File(rootfsDir, "etc/ssl/certs/ca-certificates.crt")
        val kodaCa = File(homeDirOnHost, GitEnvironmentManager.CA_BUNDLE_FILENAME)
        if ((!sysCa.exists() || sysCa.length() == 0L) && kodaCa.exists()) {
            val containerCa = "/root/${GitEnvironmentManager.CA_BUNDLE_FILENAME}"
            env["SSL_CERT_FILE"] = containerCa
            env["GIT_SSL_CAINFO"] = containerCa
        }
    }

    private suspend fun executeAlpineProcess(
        command: String,
        workingDir: File,
        onOutput: ((String) -> Unit)?,
        timeoutMs: Long = 120_000L
    ): TerminalResult = withContext(ioDispatcher) {
        if (nativeBinaryManager?.resolvePRootExecutable() == null) {
            return@withContext if (allowsHostShellFallback()) {
                executeHostProcess(command, workingDir, onOutput, timeoutMs)
            } else {
                linuxUnavailable(onOutput)
            }
        }

        try {
            val pb = buildAlpineProcessBuilder(command, workingDir)
            val result = withTimeoutOrNull(timeoutMs) {
                val process = pb.start()
                runProcessStream(process, onOutput)
            }

            result ?: run {
                val timeoutMsg = "Command timed out after ${timeoutMs / 1000} seconds."
                onOutput?.invoke(timeoutMsg)
                TerminalResult.Error(timeoutMsg, 124)
            }
        } catch (e: Exception) {
            val errMsg = "PRoot execution error: ${e.message}"
            onOutput?.invoke(errMsg)
            TerminalResult.Error(errMsg, 1)
        }
    }

    private suspend fun executeHostProcess(
        command: String,
        workingDir: File,
        onOutput: ((String) -> Unit)?,
        timeoutMs: Long = 30_000L
    ): TerminalResult = withContext(ioDispatcher) {
        try {
            val pb = buildHostProcessBuilder(command, workingDir)
            val result = withTimeoutOrNull(timeoutMs) {
                val process = pb.start()
                runProcessStream(process, onOutput)
            }

            result ?: run {
                val timeoutMsg = "Command timed out after ${timeoutMs / 1000} seconds."
                onOutput?.invoke(timeoutMsg)
                TerminalResult.Error(timeoutMsg, 124)
            }
        } catch (e: Exception) {
            val errMsg = "Failed to execute command: ${e.message}"
            onOutput?.invoke(errMsg)
            if (e.message?.contains("error=13") == true || e.message?.contains("Permission denied") == true) {
                currentWorkingDir = baseProjectDir ?: context?.filesDir
            }
            TerminalResult.Error(errMsg, 1)
        }
    }

    private fun runProcessStream(
        process: Process,
        onOutput: ((String) -> Unit)?
    ): TerminalResult {
        try {
            val output = StringBuilder()
            val reader = BufferedReader(InputStreamReader(process.inputStream))
            val maxBytes = 65536
            var byteCount = 0
            var truncated = false

            var line = reader.readLine()
            while (line != null) {
                if (byteCount < maxBytes) {
                    output.append(line).append("\n")
                    onOutput?.invoke(line)
                    byteCount += line.length + 1
                } else if (!truncated) {
                    truncated = true
                    val truncMsg = "\n[... Output truncated at 64KB ...]\n"
                    output.append(truncMsg)
                    onOutput?.invoke(truncMsg)
                }
                line = reader.readLine()
            }

            val exitCode = process.waitFor()
            val outStr = output.toString().trimEnd()

            return if (exitCode == 0) {
                TerminalResult.Success(outStr, 0)
            } else {
                TerminalResult.Error(if (outStr.isNotEmpty()) outStr else "Process exited with code $exitCode", exitCode)
            }
        } finally {
            if (process.isAlive) {
                // SIGKILL on the direct child alone would orphan the traced guest
                // processes (bash, dev servers) spawned inside PRoot; kill the whole
                // descendant tree first (see ProcessTreeKiller), then the child.
                ProcessTreeKiller.killProcessTree(process)
                process.destroyForcibly()
            }
        }
    }
}

/**
 * Kills a process and its entire descendant tree.
 *
 * `Process.destroyForcibly()` only SIGKILLs the direct child (the PRoot binary). Guest
 * processes traced inside it — the shell and any servers it spawned — survive as orphans
 * while the tool reports "terminated successfully". This walks the per-thread children
 * files under `/proc/<pid>/task/<tid>/children` breadth-first and kills every
 * descendant deepest-first,
 * so nothing can re-parent or respawn before its parent dies. The caller is then expected
 * to destroy the direct child itself (`destroyForcibly()`).
 *
 * [readChildren] and [killPid] are injectable function parameters (defaults read /proc and
 * call [android.os.Process.killProcess]) so JVM unit tests can exercise the traversal
 * without Android. Missing /proc support (kernels without CONFIG_PROC_CHILDREN) degrades
 * gracefully to a no-op tree walk; the caller's destroyForcibly still kills the child.
 */
internal object ProcessTreeKiller {

    fun killProcessTree(
        process: Process,
        readChildren: (Int) -> List<Int> = ::readProcTaskChildren,
        killPid: (Int) -> Unit = ::killPidAndroid
    ) {
        val rootPid = try {
            process.pid().toInt()
        } catch (_: Throwable) {
            -1
        }
        if (rootPid <= 0) return

        // BFS the descendant tree level by level, guarding against pid cycles.
        val levels = mutableListOf<List<Int>>()
        val visited = mutableSetOf(rootPid)
        var frontier = listOf(rootPid)
        while (frontier.isNotEmpty()) {
            val nextLevel = mutableListOf<Int>()
            for (parent in frontier) {
                val children = try {
                    readChildren(parent)
                } catch (_: Exception) {
                    emptyList()
                }
                for (child in children) {
                    if (child > 0 && visited.add(child)) {
                        nextLevel.add(child)
                    }
                }
            }
            levels.add(nextLevel)
            frontier = nextLevel
        }

        // Kill deepest-first so a killed parent cannot leave live children behind.
        for (level in levels.asReversed()) {
            for (pid in level) {
                try {
                    killPid(pid)
                } catch (_: Exception) {
                }
            }
        }
    }

    /** Reads the direct children of [pid] from the children file of every task (thread) under /proc/<pid>/task. */
    private fun readProcTaskChildren(pid: Int): List<Int> {
        val taskDirs = File("/proc/$pid/task").listFiles() ?: return emptyList()
        val children = linkedSetOf<Int>()
        for (taskDir in taskDirs) {
            val text = try {
                File(taskDir, "children").readText()
            } catch (_: Exception) {
                continue
            }
            for (token in text.split(Regex("\\s+"))) {
                token.toIntOrNull()?.takeIf { it > 0 }?.let { children.add(it) }
            }
        }
        return children.toList()
    }

    private fun killPidAndroid(pid: Int) {
        android.os.Process.killProcess(pid)
    }
}

typealias DefaultTerminalExecutor = PosixTerminalExecutor
