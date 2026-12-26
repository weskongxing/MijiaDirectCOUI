package com.mijiadirect.coui.engine.diag

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import com.mijiadirect.coui.BuildConfig
import com.mijiadirect.coui.MijiaDirectApp
import com.mijiadirect.coui.core.store.MijiaStore
import com.mijiadirect.coui.ipc.ProviderContract
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object DiagExporter {
    const val SHARE_WINDOW_MS = 180_000L

    @Volatile
    private var activeSharedFileName: String = ""

    @Volatile
    private var activeSharedUntilMs: Long = 0L

    fun isActiveSharedDiagFile(fileName: String): Boolean {
        return fileName.isNotBlank() &&
            fileName == activeSharedFileName &&
            SystemClock.elapsedRealtime() <= activeSharedUntilMs
    }

    fun resolveDiagZipFile(context: Context, fileName: String): File? {
        if (fileName.isBlank() || fileName.contains("..") || fileName.contains('/') || !fileName.endsWith(".zip")) {
            return null
        }
        val cacheCandidate = File(File(context.cacheDir, "diag_logs"), fileName)
        if (cacheCandidate.exists() && cacheCandidate.isFile) return cacheCandidate
        val downloadDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "MijiaDirect")
        val dlCandidate = File(downloadDir, fileName)
        if (dlCandidate.exists() && dlCandidate.isFile) return dlCandidate
        return null
    }

    data class ExportResult(
        val fileName: String,
        val cacheFile: File,
        val shareUri: Uri,
    )

    fun exportDiagnosticZip(context: Context): Result<ExportResult> {
        return runCatching {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val fileName = "MijiaDirect_diag_$stamp.zip"
            val diagDir = File(context.cacheDir, "diag_logs").apply { mkdirs() }
            val zipFile = File(diagDir, fileName)

            ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
                // 1. device_and_module_info.txt
                zos.putNextEntry(ZipEntry("device_and_module_info.txt"))
                zos.write(buildDeviceAndModuleInfo(context).toByteArray(Charsets.UTF_8))
                zos.closeEntry()

                // 2. mijia_hook_trace.txt
                TraceLogger.writeTracesToZip(context, zos)

                // 3. logcat_mijiadirect.txt
                val logMain = execShellWithFallback(
                    rootCmd = "logcat -d -v threadtime -t 4000 | grep -iE 'MijiaDirect|mijiadirect|LSPosed|Xposed|OplusQS|speechassist|AndroidRuntime'",
                    nonRootCmd = arrayOf("logcat", "-d", "-v", "threadtime", "-t", "2000"),
                )
                zos.putNextEntry(ZipEntry("logcat_mijiadirect.txt"))
                zos.write(logMain.toByteArray(Charsets.UTF_8))
                zos.closeEntry()

                // 4. logcat_crash.txt
                val logCrash = execShellWithFallback(
                    rootCmd = "logcat -b crash -d -v threadtime -t 1000",
                    nonRootCmd = arrayOf("logcat", "-b", "crash", "-d", "-v", "threadtime", "-t", "500"),
                )
                zos.putNextEntry(ZipEntry("logcat_crash.txt"))
                zos.write(logCrash.toByteArray(Charsets.UTF_8))
                zos.closeEntry()

                // 5. lsposed_modules_log.txt
                val lspLog = execRootOnly("tail -n 1000 /data/adb/lspd/log/modules_*.log /data/adb/lspd/log/all.log 2>/dev/null")
                zos.putNextEntry(ZipEntry("lsposed_modules_log.txt"))
                zos.write(lspLog.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }

            TraceLogger.pruneDiagZips(diagDir, 2)
            runCatching {
                val dlDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "MijiaDirect")
                if (dlDir.exists() || dlDir.mkdirs()) {
                    zipFile.copyTo(File(dlDir, fileName), overwrite = true)
                    TraceLogger.pruneDiagZips(dlDir, 2)
                }
            }

            activeSharedFileName = fileName
            activeSharedUntilMs = SystemClock.elapsedRealtime() + SHARE_WINDOW_MS
            val uri = Uri.parse("${ProviderContract.PROVIDER_URI_STR}/diag_logs/$fileName")
            ExportResult(fileName, zipFile, uri)
        }
    }

    fun buildShareIntent(result: ExportResult): Intent {
        return Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, result.shareUri)
            putExtra(Intent.EXTRA_SUBJECT, "MijiaDirect 诊断日志 ${result.fileName}")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun buildDeviceAndModuleInfo(context: Context): String {
        val sb = StringBuilder()
        val auth = MijiaStore.getAuthState(context)
        val fuse = MijiaStore.getFuseStatus(context)
        val xposed = MijiaDirectApp.xposedStatus.value
        val devices = MijiaStore.getAllRawDevices(context)

        sb.appendLine("=== MijiaDirect COUI 17 Diagnostic Report ===")
        sb.appendLine("Time: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
        sb.appendLine("App: ${BuildConfig.APPLICATION_ID} v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        sb.appendLine("Device: ${Build.MANUFACTURER} ${Build.BRAND} ${Build.MODEL} (${Build.DEVICE})")
        sb.appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) Display=${Build.DISPLAY}")
        sb.appendLine("Fingerprint: ${Build.FINGERPRINT}")
        sb.appendLine()
        sb.appendLine("=== XposedService ===")
        sb.appendLine("bound=${xposed.bound}, framework=${xposed.frameworkName} ${xposed.frameworkVersion} (API ${xposed.apiVersion})")
        sb.appendLine("scope=${xposed.scope}")
        sb.appendLine("runningTargets=${xposed.runningProcesses}")
        sb.appendLine()
        sb.appendLine("=== Sanitized Preferences ===")
        sb.appendLine("has_access_token=${auth.isAuthorized}, region=${auth.cloudServer}, last_error=${auth.lastError}")
        sb.appendLine("master_enabled=${MijiaStore.isMasterEnabled(context)}, qs_mode=${MijiaStore.getQsMode(context)}, card_style=${MijiaStore.getCardStyle(context)}, frosted=${MijiaStore.isQsCardFrosted(context)}")
        sb.appendLine("breeno_direct=${MijiaStore.isBreenoDirectEnabled(context)}, unlock_official=${MijiaStore.isUnlockOfficialMijia(context)}, lan_miot=${MijiaStore.isLanMiotEnabled(context)}")
        sb.appendLine("devicespace: home=${MijiaStore.isDeviceSpaceHomeEnabled(context)}, qs=${MijiaStore.isDeviceSpaceQsEnabled(context)}, prepend=${MijiaStore.isDeviceSpacePrepend(context)}, showAll=${MijiaStore.isDeviceSpaceShowAll(context)}")
        sb.appendLine("fuse: tripped=${fuse.tripped}, count=${fuse.crashCount}/${fuse.threshold}, clearSysUi=${fuse.clearSysUiData}")
        sb.appendLine("favorites_count=${MijiaStore.getFavoriteDids(context).size}")
        sb.appendLine()
        sb.appendLine("=== Cached Devices (${devices.size}) ===")
        devices.forEach { d ->
            sb.appendLine("- did=${d.did} | name=${d.name} | model=${d.model} | online=${d.isOnline} | room=${d.roomName} | urn=${d.specType}")
        }
        return sb.toString()
    }

    private fun execShellWithFallback(rootCmd: String, nonRootCmd: Array<String>): String {
        val rootOut = runCatching {
            val p = ProcessBuilder("su", "-c", rootCmd).redirectErrorStream(true).start()
            val text = p.inputStream.bufferedReader().use { it.readText() }
            if (p.waitFor() == 0 && text.isNotBlank()) text else null
        }.getOrNull()
        if (rootOut != null) return rootOut
        return runCatching {
            val p = ProcessBuilder(*nonRootCmd).redirectErrorStream(true).start()
            p.inputStream.bufferedReader().use { it.readText() }
        }.getOrDefault("(logcat unavailable)")
    }

    private fun execRootOnly(rootCmd: String): String {
        return runCatching {
            val p = ProcessBuilder("su", "-c", rootCmd).redirectErrorStream(true).start()
            val text = p.inputStream.bufferedReader().use { it.readText() }
            if (p.waitFor() == 0 && text.isNotBlank()) text else "(LSPosed logs require root access)"
        }.getOrDefault("(LSPosed logs require root access)")
    }
}
