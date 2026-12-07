package fr.poignet.app.data

import android.content.Context
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Journal technique exportable. Règle de confidentialité : on n'y écrit JAMAIS le contenu des
 * messages, numéros ou noms — seulement des événements techniques (types, tailles, transports, erreurs).
 */
object Journal {
    enum class Level { DEBUG, INFO, WARN, ERROR }
    data class Entry(val time: Long, val level: Level, val tag: String, val text: String)

    private const val MAX_MEMORY = 600
    private const val MAX_FILE = 512 * 1024L
    private val buffer = ArrayDeque<Entry>()
    private val _entries = MutableStateFlow<List<Entry>>(emptyList())
    val entries: StateFlow<List<Entry>> = _entries
    private var file: File? = null
    private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.FRANCE)

    fun init(ctx: Context) {
        file = File(ctx.filesDir, "journal.log")
    }

    fun d(tag: String, text: String) = add(Level.DEBUG, tag, text)
    fun i(tag: String, text: String) = add(Level.INFO, tag, text)
    fun w(tag: String, text: String) = add(Level.WARN, tag, text)
    fun e(tag: String, text: String, t: Throwable? = null) =
        add(Level.ERROR, tag, if (t != null) "$text : ${t.javaClass.simpleName} ${t.message ?: ""}" else text)

    @Synchronized
    private fun add(level: Level, tag: String, text: String) {
        val e = Entry(System.currentTimeMillis(), level, tag, text)
        buffer.addLast(e)
        while (buffer.size > MAX_MEMORY) buffer.removeFirst()
        _entries.value = buffer.toList()
        android.util.Log.println(
            when (level) { Level.DEBUG -> android.util.Log.DEBUG; Level.INFO -> android.util.Log.INFO; Level.WARN -> android.util.Log.WARN; Level.ERROR -> android.util.Log.ERROR },
            "Poignet/$tag", text,
        )
        if (level != Level.DEBUG) runCatching {
            val f = file ?: return@runCatching
            if (f.length() > MAX_FILE) f.renameTo(File(f.parentFile, "journal.1.log"))
            f.appendText(format(e) + "\n")
        }
    }

    fun format(e: Entry) = "${fmt.format(Date(e.time))} ${e.level.name.first()} [${e.tag}] ${e.text}"

    /** Crée un fichier d'export (journal + contexte appareil) partageable. */
    fun export(ctx: Context, diagnostics: String): File {
        val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }
        val out = File(dir, "poignet-journal-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.FRANCE).format(Date())}.txt")
        out.bufferedWriter().use { w ->
            w.write("Poignet — journal technique\n")
            w.write("Appareil : ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}), Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT}\n")
            w.write("Version : ${fr.poignet.app.BuildConfig.VERSION_NAME}\n\n=== Diagnostic ===\n$diagnostics\n\n=== Journal ===\n")
            File(ctx.filesDir, "journal.1.log").takeIf { it.exists() }?.let { w.write(it.readText()) }
            file?.takeIf { it.exists() }?.let { w.write(it.readText()) }
        }
        return out
    }

    @Synchronized
    fun clear(ctx: Context) {
        buffer.clear()
        _entries.value = emptyList()
        File(ctx.filesDir, "journal.log").delete()
        File(ctx.filesDir, "journal.1.log").delete()
    }
}
