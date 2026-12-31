package com.biskyt.mytvplayer.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore.Downloads
import androidx.annotation.RequiresApi
import com.biskyt.mytvplayer.BuildConfig
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.coroutines.cancellation.CancellationException

/**
 * Settings › Misc › Debug logs (the owner, 2026-12-31): freezes of the screen, the steps of an update with their times,
 * failures and the screens opened, in a text file for the user to send.
 *
 * It is off by default. While it is off, there is no [session], thread, file or listener, and each place that can log
 * only reads that one value: the text of a line is made only for a session. It runs only while the app is on the screen.
 *
 * A line never has an address, a login, a title or a name from a playlist: for a failure, only the exceptions' class
 * names and Android's error code. Keep it so when you add one.
 */
object DebugLog {
    const val NAME = "MyTVPlayer-log.txt"

    @Volatile
    @PublishedApi
    internal var session: DebugSession? = null

    /** The steps that run now. Not in the session: an update goes on while the user leaves the app and comes back. */
    private val open = ConcurrentHashMap.newKeySet<Step>()

    class Step(val name: String, val startedAt: Long)

    inline fun add(line: () -> String) {
        session?.add(line())
    }

    /** Runs [block], and logs how long it took as [name], and whether it failed (a [Result] says so too) or was stopped. */
    @Suppress("TooGenericExceptionCaught") // thrown on, whatever it is
    inline fun <T> step(name: () -> String, block: () -> T): T {
        if (session == null) return block()
        val step = begin(name())
        try {
            return block().also { end(step, (it as? Result<*>)?.exceptionOrNull()) }
        } catch (e: Throwable) {
            end(step, e)
            throw e
        }
    }

    @PublishedApi
    internal fun begin(name: String): Step = Step(name, SystemClock.elapsedRealtime()).also {
        open += it
        add { "> $name" }
    }

    @PublishedApi
    internal fun end(step: Step, failure: Throwable?) {
        open -= step
        add {
            val end = when (failure) {
                null -> ""
                is CancellationException -> ", STOPPED"
                else -> ", FAILED: ${causes(failure)}"
            }
            "< ${step.name}: ${SystemClock.elapsedRealtime() - step.startedAt} ms$end"
        }
    }

    internal fun running(): List<String> = open.map { it.name }

    /** The class names of [e] and its causes, in full, for a release's mapping.txt. Not their messages, which can hold a provider's address. */
    fun causes(e: Throwable): String = generateSequence(e) { it.cause }.take(6).joinToString(" < ") { it.javaClass.name }

    @Synchronized
    fun start(context: Context) {
        if (session == null) session = DebugSession(context.applicationContext)
    }

    /** Ends the log, and puts the file where a file manager finds it. */
    @Synchronized
    fun stop() {
        session?.close()
        session = null
    }

    /** Where the user finds the file. */
    fun path(context: Context): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) BackupFile.FOLDER + NAME else beforeAndroid10(context).path

    /** The app's own folder on the shared storage, which needs no permission. */
    internal fun beforeAndroid10(context: Context) = File(context.getExternalFilesDir(null), NAME)
}

/** One run of the log: from the app's screen shown (or the setting turned on) until it is left (or turned off). */
class DebugSession internal constructor(private val context: Context) {
    private val lines = LinkedBlockingQueue<String>()
    private val file = File(context.filesDir, "debug-log.txt")
    private val clock = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private val main = Handler(Looper.getMainLooper())

    @Volatile private var closed = false

    private val watch = thread(name = "debug-watch", isDaemon = true) { watchMain() }

    init {
        val rt = Runtime.getRuntime()
        add(
            "==== MyTVPlayer ${BuildConfig.VERSION_NAME}, ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, " +
                "${rt.availableProcessors()} cores, ${rt.maxMemory() / MB} MB for the app, ${Date()}"
        )
        // A thread of its own for the file: the caller never waits for the storage, and nor does the watch.
        thread(name = "debug-log", isDaemon = true) { write() }
    }

    fun add(line: String) {
        lines += "${synchronized(clock) { clock.format(Date()) }}  $line\n"
    }

    internal fun close() {
        add("==== END, still running: ${DebugLog.running()}")
        closed = true
        watch.interrupt()
        lines += "" // wakes the writer
    }

    private fun write() {
        // A crash, or Android, ended the run before: its lines are not in Download yet.
        synchronized(FILE) { runCatching { if (file.lastModified() > COPIED) copyOut() } }
        while (true) {
            val text = StringBuilder(lines.take())
            // Lines come in groups: one write for each group.
            if (!closed) Thread.sleep(GROUP_MS)
            while (true) text.append(lines.poll() ?: break)
            synchronized(FILE) {
                runCatching {
                    shorten()
                    file.appendText(text.toString())
                }
            }
            if (closed && lines.isEmpty()) break
        }
        synchronized(FILE) { runCatching { copyOut() } }
    }

    /** Only the newest part of a long log is kept. */
    private fun shorten() {
        if (file.length() > MOST_BYTES) file.writeText(file.readText().takeLast(MOST_BYTES / 2).substringAfter('\n'))
    }

    private fun copyOut() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            copyToDownloads()
        } else {
            file.copyTo(DebugLog.beforeAndroid10(context), overwrite = true)
        }
        file.setLastModified(COPIED)
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun copyToDownloads() {
        val resolver = context.contentResolver
        val old = resolver.query(
            Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(Downloads._ID),
            // After a reinstall, Android saves it as "MyTVPlayer-log (1).txt" (see BackupFile.write).
            "${Downloads.RELATIVE_PATH} = ? AND ${Downloads.DISPLAY_NAME} LIKE 'MyTVPlayer-log%'",
            arrayOf(BackupFile.FOLDER),
            "${Downloads.DATE_MODIFIED} DESC"
        )?.use { if (it.moveToFirst()) ContentUris.withAppendedId(Downloads.EXTERNAL_CONTENT_URI, it.getLong(0)) else null }
        val uri = old ?: resolver.insert(
            Downloads.EXTERNAL_CONTENT_URI,
            ContentValues().apply {
                put(Downloads.DISPLAY_NAME, DebugLog.NAME)
                put(Downloads.MIME_TYPE, "text/plain")
                put(Downloads.RELATIVE_PATH, BackupFile.FOLDER)
            }
        ) ?: throw IOException("No file in Download")
        resolver.openOutputStream(uri, "wt")!!.use { out -> file.inputStream().use { it.copyTo(out) } }
    }

    /** Asks the main thread for an answer all the time: a late one is a freeze, logged with what it did then. */
    private fun watchMain() {
        try {
            while (true) {
                val answered = CountDownLatch(1)
                val asked = SystemClock.elapsedRealtime()
                main.post { answered.countDown() }
                if (!answered.await(FREEZE_MS, TimeUnit.MILLISECONDS)) {
                    // Written at once: the user can close a frozen app before it answers.
                    val stack = main.looper.thread.stackTrace.take(STACK)
                    add("FREEZE, during ${DebugLog.running()}" + stack.joinToString("") { "\n      at $it" })
                    answered.await()
                    add("FREEZE ended after ${SystemClock.elapsedRealtime() - asked} ms")
                }
                Thread.sleep(WATCH_MS)
            }
        } catch (_: InterruptedException) {
            // The log ended.
        }
    }

    private companion object {
        /** One run can still save its end when the next one starts. */
        val FILE = Any()

        const val MB = 1024 * 1024
        const val MOST_BYTES = 2_000_000
        const val GROUP_MS = 500L
        const val FREEZE_MS = 250L
        const val WATCH_MS = 100L
        const val STACK = 25

        /** The file's date once it is copied: a later write gives it the time again. */
        const val COPIED = 0L
    }
}
