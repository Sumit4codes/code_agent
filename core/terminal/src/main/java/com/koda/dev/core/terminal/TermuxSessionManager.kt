package com.koda.dev.core.terminal

import android.content.Context
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TermuxSessionManager @Inject constructor(
    @ApplicationContext private val context: Context? = null,
    val nativeBinaryManager: NativeBinaryManager? = null,
    val alpineBootstrapManager: AlpineBootstrapManager? = null,
    val ubuntuBootstrapManager: UbuntuBootstrapManager? = null
) {
    // Secondary constructors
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

    fun createSession(
        workingDir: File?,
        client: TerminalSessionClient
    ): TerminalSession {
        val rootDir = ubuntuBootstrapManager?.rootDir
            ?: alpineBootstrapManager?.rootDir
            ?: context?.filesDir
            ?: File(".")
        if (!rootDir.exists()) {
            rootDir.mkdirs()
        }

        val effectiveDir = if (workingDir != null && workingDir.exists() && workingDir.isDirectory) {
            workingDir
        } else {
            if (workingDir != null) {
                android.util.Log.w(
                    "TermuxSessionManager",
                    "Working dir unavailable ($workingDir); falling back to $rootDir"
                )
            }
            rootDir
        }
        val isUbuntu = nativeBinaryManager?.isUbuntuReady() == true || ubuntuBootstrapManager?.isInstalled() == true
        val isAlpine = nativeBinaryManager?.isAlpineReady() == true || alpineBootstrapManager?.isInstalled() == true

        if (isUbuntu) {
            try {
                val prootExec = nativeBinaryManager?.resolvePRootExecutable()
                    ?: throw IllegalStateException("PRoot is not available")
                val nativeDir = try { context?.applicationInfo?.nativeLibraryDir?.let { File(it) } } catch (_: Exception) { null }
                val ubuntuDir = ubuntuBootstrapManager?.ubuntuDir ?: File(rootDir, "ubuntu")
                val tmpDir = ubuntuBootstrapManager?.tmpDir ?: File(rootDir, "tmp")
                val publicDir = ubuntuBootstrapManager?.publicDir ?: File(rootDir, "public")

                ubuntuBootstrapManager?.setupSupportingLibraries()
                ubuntuBootstrapManager?.ensureGitConfigured()

                val argList = mutableListOf<String>()
                argList.add(prootExec)
                argList.add("--kill-on-exit")
                argList.add("-r")
                argList.add(ubuntuDir.absolutePath)
                argList.add("-0")
                argList.add("--link2symlink")
                argList.add("--sysvipc")
                argList.add("-L")

                val boundSources = mutableListOf<String>()
                fun addBind(src: String, dst: String? = null) {
                    val f = File(src)
                    if (f.exists()) {
                        argList.add("-b")
                        if (dst != null) argList.add("$src:$dst") else argList.add(src)
                        boundSources.add(f.absolutePath)
                        try { boundSources.add(f.canonicalPath) } catch (_: Exception) {}
                    }
                }

                for (m in listOf("/dev", "/proc", "/sys")) addBind(m)
                if (File("/dev/urandom").exists()) {
                    argList.add("-b")
                    argList.add("/dev/urandom:/dev/random")
                }
                for (st in listOf("/sdcard", "/storage", "/mnt/sdcard")) addBind(st)
                if (nativeDir != null && nativeDir.exists()) addBind(nativeDir.absolutePath)
                addBind(rootDir.absolutePath)
                addBind("${publicDir.absolutePath}:/home")
                boundSources.add(publicDir.absolutePath)

                val shm = File(ubuntuDir, "tmp")
                shm.mkdirs()
                argList.add("-b")
                argList.add("${shm.absolutePath}:/dev/shm")

                val hostWorkDir = effectiveDir.absolutePath
                val workCanon = try { effectiveDir.canonicalPath } catch (_: Exception) { hostWorkDir }
                val isAlreadyBound = boundSources.any { boundPath ->
                    hostWorkDir == boundPath || hostWorkDir.startsWith("$boundPath/") ||
                        workCanon == boundPath || workCanon.startsWith("$boundPath/")
                }

                if (effectiveDir.exists()) {
                    if (!isAlreadyBound) {
                        argList.add("-b")
                        argList.add(hostWorkDir)
                    }
                    argList.add("-w")
                    argList.add(hostWorkDir)
                } else {
                    argList.add("-w")
                    argList.add("/root")
                }

                val bashFile = File(ubuntuDir, "bin/bash")
                val usrBashFile = File(ubuntuDir, "usr/bin/bash")
                val shellExec = when {
                    bashFile.exists() -> "/bin/bash"
                    usrBashFile.exists() -> "/usr/bin/bash"
                    else -> "/bin/sh"
                }

                argList.add(shellExec)
                argList.add("-l")

                val envList = mutableListOf(
                    "TERM=xterm-256color",
                    "COLORTERM=truecolor",
                    "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
                    "HOME=/root",
                    "USER=root",
                    "SHELL=$shellExec",
                    "LANG=C.UTF-8",
                    "LC_ALL=C.UTF-8",
                    "DEBIAN_FRONTEND=noninteractive",
                    "PROOT_TMP_DIR=${tmpDir.absolutePath}",
                    "GIT_CONFIG_PARAMETERS='core.createObject=rename' 'core.filemode=false' 'core.symlinks=false' 'safe.directory=*'",
                    "GIT_OPTIONAL_LOCKS=0"
                )
                appendFallbackCaEnv(envList, rootfsDir = ubuntuDir, homeDirOnHost = File(ubuntuDir, "root"))

                if (nativeDir != null) {
                    envList.add("PROOT_LOADER=${File(nativeDir, "libproot.so").absolutePath}")
                    val loader32 = File(nativeDir, "libproot32.so")
                    if (loader32.exists()) {
                        envList.add("PROOT_LOADER32=${loader32.absolutePath}")
                    }
                    envList.add("LD_LIBRARY_PATH=${rootDir.absolutePath}:${nativeDir.absolutePath}")
                } else {
                    envList.add("LD_LIBRARY_PATH=${rootDir.absolutePath}")
                }

                return TerminalSession(
                    prootExec,
                    effectiveDir.absolutePath,
                    argList.toTypedArray(),
                    envList.toTypedArray(),
                    2000,
                    client
                )
            } catch (e: Throwable) {
                android.util.Log.w("TermuxSessionManager", "Ubuntu PRoot session failed to initialize, falling back", e)
            }
        }

        if (isAlpine) {
            try {
                val prootExec = nativeBinaryManager?.resolvePRootExecutable()
                    ?: throw IllegalStateException("PRoot is not available")
                val nativeDir = try { context?.applicationInfo?.nativeLibraryDir?.let { File(it) } } catch (_: Exception) { null }
                val alpineDir = alpineBootstrapManager?.alpineDir ?: File(rootDir, "alpine")
                val tmpDir = alpineBootstrapManager?.tmpDir ?: File(rootDir, "tmp")
                val publicDir = alpineBootstrapManager?.publicDir ?: File(rootDir, "public")

                alpineBootstrapManager?.setupSupportingLibraries()
                alpineBootstrapManager?.ensureGitConfigured()

                val argList = mutableListOf<String>()
                argList.add(prootExec)
                argList.add("--kill-on-exit")
                argList.add("-r")
                argList.add(alpineDir.absolutePath)
                argList.add("-0")
                argList.add("--link2symlink")
                argList.add("--sysvipc")
                argList.add("-L")

                val boundSources = mutableListOf<String>()
                fun addBind(src: String, dst: String? = null) {
                    val f = File(src)
                    if (f.exists()) {
                        argList.add("-b")
                        if (dst != null) argList.add("$src:$dst") else argList.add(src)
                        boundSources.add(f.absolutePath)
                        try { boundSources.add(f.canonicalPath) } catch (_: Exception) {}
                    }
                }

                for (m in listOf("/dev", "/proc", "/sys")) addBind(m)
                if (File("/dev/urandom").exists()) {
                    argList.add("-b")
                    argList.add("/dev/urandom:/dev/random")
                }
                for (st in listOf("/sdcard", "/storage", "/mnt/sdcard")) addBind(st)
                if (nativeDir != null && nativeDir.exists()) addBind(nativeDir.absolutePath)
                addBind(rootDir.absolutePath)
                argList.add("-b")
                argList.add("${publicDir.absolutePath}:/root")
                argList.add("-b")
                argList.add("${publicDir.absolutePath}:/home")
                boundSources.add(publicDir.absolutePath)

                val shm = File(alpineDir, "tmp")
                shm.mkdirs()
                argList.add("-b")
                argList.add("${shm.absolutePath}:/dev/shm")

                val hostWorkDir = effectiveDir.absolutePath
                val workCanon = try { effectiveDir.canonicalPath } catch (_: Exception) { hostWorkDir }
                val isAlreadyBound = boundSources.any { boundPath ->
                    hostWorkDir == boundPath || hostWorkDir.startsWith("$boundPath/") ||
                        workCanon == boundPath || workCanon.startsWith("$boundPath/")
                }

                if (effectiveDir.exists()) {
                    if (!isAlreadyBound) {
                        argList.add("-b")
                        argList.add(hostWorkDir)
                    }
                    argList.add("-w")
                    argList.add(hostWorkDir)
                } else {
                    argList.add("-w")
                    argList.add("/root")
                }

                // Interactive login shell inside Alpine Linux
                argList.add("/bin/sh")
                argList.add("-l")

                val envList = mutableListOf(
                    "TERM=xterm-256color",
                    "COLORTERM=truecolor",
                    "PATH=/usr/local/bin:/usr/bin:/bin:/usr/local/sbin:/usr/sbin:/sbin",
                    "HOME=/root",
                    "USER=root",
                    "SHELL=/bin/sh",
                    "LANG=C.UTF-8",
                    "LC_ALL=C.UTF-8",
                    "PROOT_TMP_DIR=${tmpDir.absolutePath}",
                    "GIT_CONFIG_PARAMETERS='core.createObject=rename' 'core.filemode=false' 'core.symlinks=false' 'safe.directory=*'",
                    "GIT_OPTIONAL_LOCKS=0"
                )
                appendFallbackCaEnv(envList, rootfsDir = alpineDir, homeDirOnHost = publicDir)

                if (nativeDir != null) {
                    envList.add("PROOT_LOADER=${File(nativeDir, "libproot.so").absolutePath}")
                    val loader32 = File(nativeDir, "libproot32.so")
                    if (loader32.exists()) {
                        envList.add("PROOT_LOADER32=${loader32.absolutePath}")
                    }
                    envList.add("LD_LIBRARY_PATH=${rootDir.absolutePath}:${nativeDir.absolutePath}")
                } else {
                    envList.add("LD_LIBRARY_PATH=${rootDir.absolutePath}")
                }

                return TerminalSession(
                    prootExec,
                    effectiveDir.absolutePath,
                    argList.toTypedArray(),
                    envList.toTypedArray(),
                    2000,
                    client
                )
            } catch (e: Throwable) {
                android.util.Log.w("TermuxSessionManager", "Alpine PRoot session failed to initialize, falling back to native shell", e)
            }
        }

        // Ubuntu pending setup notice — Android Toybox shell is disabled
        val hostRunner = when {
            File("/system/bin/sh").exists() -> "/system/bin/sh"
            File("/bin/sh").exists() -> "/bin/sh"
            else -> "sh"
        }
        val setupScript = """
            clear
            printf '\033[1;38;5;208m%s\033[0m\n' '========================================================'
            printf '\033[1;38;5;208m%s\033[0m\n' '   Koda Dev Terminal Engine: Ubuntu 24.04 LTS (Default)'
            printf '\033[1;38;5;208m%s\033[0m\n' '========================================================'
            printf '\n%s\n' 'Ubuntu 24.04 LTS (glibc) is the default terminal environment.'
            printf '%s\n' 'Android Toybox shell is disabled in Koda Dev.'
            printf '\n\033[1;33m%s\033[0m\n' '[!] Ubuntu userland is not yet installed.'
            printf '%s\n' 'Tap the [Setup Ubuntu] button above to bootstrap the'
            printf '%s\n' 'Ubuntu container with apt, GCC, Python 3, and OpenJDK 21.'
            printf '\n\033[1;38;5;208m%s\033[0m\n' '========================================================'
            trap 'exit 0' INT TERM
            while true; do
                read -r _ || break
            done
        """.trimIndent()
        val args = arrayOf(hostRunner, "-c", setupScript)

        val env = arrayOf(
            "TERM=xterm-256color",
            "COLORTERM=truecolor",
            "HOME=${effectiveDir.absolutePath}",
            "PWD=${effectiveDir.absolutePath}",
            "SHELL=/bin/bash",
            "LANG=C.UTF-8",
            "LC_ALL=C.UTF-8"
        )

        return TerminalSession(
            hostRunner,
            effectiveDir.absolutePath,
            args,
            env,
            2000,
            client
        )
    }

    private fun appendFallbackCaEnv(
        envList: MutableList<String>,
        rootfsDir: File,
        homeDirOnHost: File
    ) {
        val sysCa = File(rootfsDir, "etc/ssl/certs/ca-certificates.crt")
        val kodaCa = File(homeDirOnHost, GitEnvironmentManager.CA_BUNDLE_FILENAME)
        if ((!sysCa.exists() || sysCa.length() == 0L) && kodaCa.exists()) {
            val containerCa = "/root/${GitEnvironmentManager.CA_BUNDLE_FILENAME}"
            envList.add("SSL_CERT_FILE=$containerCa")
            envList.add("GIT_SSL_CAINFO=$containerCa")
        }
    }
}
