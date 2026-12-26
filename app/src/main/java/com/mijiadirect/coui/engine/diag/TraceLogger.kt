package com.mijiadirect.coui.engine.diag

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Process
import android.util.Log
import com.mijiadirect.coui.ipc.ProviderContract
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object TraceLogger {
    const val FILE_CURRENT = "mijia_hook_trace.log"
    const val FILE_PREVIOUS = "mijia_hook_trace.old.log"
    const val MAX_FILE_SIZE = 131_072L // 128 KiB
    const val MAX_SINGLE_MSG_CHARS = 2048

    private val lock = Any()

    @Volatile
    private var cachedContext: Context? = null

    private val dateFmt = ThreadLocal.withInitial {
        SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    }

    fun setContext(context: Context?) {
        if (context != null) {
            cachedContext = context.applicationContext ?: context
        }
    }

    fun formatLine(tag: String, msg: String, processName: String = resolveProcessName()): String {
        val cleanTag = tag.ifBlank { "MijiaDirect" }
        val cleanMsg = if (msg.length > MAX_SINGLE_MSG_CHARS) {
            msg.take(MAX_SINGLE_MSG_CHARS) + "...(truncated)"
        } else {
            msg
        }
        val ts = dateFmt.get()?.format(Date()).orEmpty()
        return "$ts [$processName:${Process.myPid()}] [$cleanTag] $cleanMsg\n"
    }

    fun write(tag: String, msg: String, context: Context? = null) {
        val ctx = context?.applicationContext ?: context ?: cachedContext
        val line = formatLine(tag, msg)
        runCatching { Log.d("MijiaDirect-$tag", msg.take(512)) }
        if (ctx != null && ctx.packageName == ProviderContract.MODULE_PACKAGE) {
            writeRawLineToCache(ctx, line)
            return
        }
        // In hooked host process: forward to provider; fallback to local cache if unavailable
        if (ctx != null) {
            val forwarded = runCatching {
                val bundle = Bundle().apply {
                    putString("tag", tag)
                    putString("msg", msg.take(MAX_SINGLE_MSG_CHARS))
                    putString("line", line)
                }
                ctx.contentResolver.call(Uri.parse(ProviderContract.PROVIDER_URI_STR), ProviderContract.METHOD_LOG, tag, bundle) != null
            }.getOrDefault(false)
            if (forwarded) return
            writeRawLineToCache(ctx, line)
        }
    }

    fun writeRawLineToCache(context: Context, line: String) {
        synchronized(lock) {
            runCatching {
                val dir = context.cacheDir
                val current = File(dir, FILE_CURRENT)
                val previous = File(dir, FILE_PREVIOUS)
                val bytes = line.toByteArray(Charsets.UTF_8)
                if (current.exists() && current.length() + bytes.size > MAX_FILE_SIZE) {
                    if (previous.exists()) previous.delete()
                    if (!current.renameTo(previous)) {
                        current.copyTo(previous, overwrite = true)
                        current.delete()
                    }
                }
                FileOutputStream(current, true).use { it.write(bytes) }
            }
        }
    }

    fun readAllLines(context: Context, maxLines: Int = 500): List<String> {
        synchronized(lock) {
            val dir = context.cacheDir
            val out = mutableListOf<String>()
            listOf(File(dir, FILE_PREVIOUS), File(dir, FILE_CURRENT)).forEach { f ->
                if (f.exists() && f.length() > 0) {
                    runCatching { out.addAll(f.readLines(Charsets.UTF_8)) }
                }
            }
            return if (out.size > maxLines) out.takeLast(maxLines) else out
        }
    }

    fun clearLogs(context: Context) {
        synchronized(lock) {
            val dir = context.cacheDir
            File(dir, FILE_CURRENT).delete()
            File(dir, FILE_PREVIOUS).delete()
        }
    }

    fun writeTracesToZip(context: Context, zos: ZipOutputStream) {
        synchronized(lock) {
            val dir = context.cacheDir
            val prev = File(dir, FILE_PREVIOUS)
            val curr = File(dir, FILE_CURRENT)
            val sb = StringBuilder()
            if (prev.exists() && prev.length() > 0) {
                sb.append("=== Previous Hook Trace ($FILE_PREVIOUS) ===\n")
                sb.append(readTailUtf8(prev, MAX_FILE_SIZE))
                sb.append('\n')
            }
            if (curr.exists() && curr.length() > 0) {
                sb.append("=== Current Hook Trace ($FILE_CURRENT) ===\n")
                sb.append(readTailUtf8(curr, MAX_FILE_SIZE))
                sb.append('\n')
            }
            if (sb.isEmpty()) sb.append("(No hook trace recorded yet)\n")
            zos.putNextEntry(ZipEntry("mijia_hook_trace.txt"))
            zos.write(sb.toString().toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
    }

    private fun readTailUtf8(file: File, maxBytes: Long): String {
        val len = file.length()
        if (len <= maxBytes) return runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("")
        return runCatching {
            file.inputStream().use { ins ->
                ins.skip(len - maxBytes)
                ins.readBytes().toString(Charsets.UTF_8)
            }
        }.getOrDefault("")
    }

    fun pruneDiagZips(dir: File, keep: Int = 2) {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".zip") } ?: return
        if (files.size <= keep) return
        files.sortedBy { it.lastModified() }.take(files.size - keep).forEach { it.delete() }
    }

    private fun resolveProcessName(): String {
        return runCatching {
            val at = Class.forName("android.app.ActivityThread")
            at.getMethod("currentProcessName").invoke(null) as? String
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "pid:${Process.myPid()}"
    }
}
