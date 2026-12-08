package com.fam.app.core.util

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors
import timber.log.Timber

/**
 * Rolling debug log (ARCHITECTURE §12): one file per UTC day, 7 days kept, exportable from Settings.
 * Callers must never log coordinates or tokens; this tree writes exactly what it's given.
 */
class FileLogTree(context: Context) : Timber.Tree() {
    private val dir = File(context.filesDir, "logs").apply { mkdirs() }
    private val writer = Executors.newSingleThreadExecutor()
    private val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
    private val time = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }

    init {
        writer.execute { prune() }
    }

    override fun isLoggable(tag: String?, priority: Int) = priority >= Log.INFO

    override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
        val now = Date()
        val line = "${time.format(now)} ${LEVELS.getOrElse(priority) { '?' }} ${tag ?: "-"}: $message" +
            (t?.let { " | ${it.javaClass.simpleName}" } ?: "") + "\n"
        writer.execute { runCatching { File(dir, "fam-${day.format(now)}.log").appendText(line) } }
    }

    private fun prune() {
        val cutoff = System.currentTimeMillis() - KEEP_MS
        dir.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
    }

    companion object {
        private const val KEEP_MS = 7L * 24 * 60 * 60 * 1000
        private val LEVELS = mapOf(Log.VERBOSE to 'V', Log.DEBUG to 'D', Log.INFO to 'I', Log.WARN to 'W', Log.ERROR to 'E', Log.ASSERT to 'A')

        /** Concatenates the kept logs into one file in the cache dir, for sharing. */
        fun export(context: Context): File {
            val out = File(context.cacheDir, "exports").apply { mkdirs() }.let { File(it, "fam-logs.txt") }
            val files = File(context.filesDir, "logs").listFiles()?.sortedBy { it.name }.orEmpty()
            out.writeText(files.joinToString("") { "=== ${it.name}\n" + it.readText() })
            return out
        }
    }
}
