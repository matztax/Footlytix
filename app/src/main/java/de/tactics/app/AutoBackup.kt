package de.tactics.app

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Sicherungen im App-Speicher:
 * - tägliche Sicherung (die letzten 7 bleiben erhalten), optional zusätzlich in einen gewählten Ordner
 * - Sicherheitskopie direkt vor jeder Wiederherstellung (die letzten 3 bleiben erhalten)
 *
 * Interne Dateien liegen unverschlüsselt im privaten App-Speicher (wie die Datenbank selbst).
 * Alles, was das Gerät verlässt (Ordner, Teilen), wird verschlüsselt, sobald ein Backup-Passwort gesetzt ist.
 */
object AutoBackup {
    const val DAILY_PREFIX = "futlytix-"
    const val SAFETY_PREFIX = "vor-wiederherstellung-"
    private const val KEEP_DAILY = 7
    private const val KEEP_SAFETY = 3

    private fun dir(ctx: Context): File = File(ctx.filesDir, "backups").apply { mkdirs() }

    fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.GERMANY).format(Date())

    /** Alle Sicherungen, neueste zuerst. */
    fun list(ctx: Context): List<File> =
        dir(ctx).listFiles { f -> f.name.endsWith(".json") }?.sortedByDescending { it.lastModified() } ?: emptyList()

    fun isSafetyCopy(f: File): Boolean = f.name.startsWith(SAFETY_PREFIX)

    /** Anzeigename für die Liste in den Einstellungen. */
    fun label(f: File): String =
        if (isSafetyCopy(f)) "Vor Wiederherstellung " + f.name.removePrefix(SAFETY_PREFIX).removeSuffix(".json")
        else f.name.removePrefix(DAILY_PREFIX).removeSuffix(".json")

    /** Tägliche Sicherung schreiben und ggf. in den gewählten Ordner kopieren. */
    fun write(ctx: Context, json: String): File {
        val file = File(dir(ctx), DAILY_PREFIX + today() + ".json")
        writeAtomically(file, json)
        prune(ctx)
        copyToFolder(ctx, file.name, json)
        return file
    }

    /** Sicherheitskopie des aktuellen Stands, bevor eine Wiederherstellung alles ersetzt. */
    fun writeSafetyCopy(ctx: Context, json: String): File {
        val stamp = SimpleDateFormat("yyyy-MM-dd-HHmmss", Locale.GERMANY).format(Date())
        val file = File(dir(ctx), "$SAFETY_PREFIX$stamp.json")
        writeAtomically(file, json)
        prune(ctx)
        return file
    }

    /**
     * Datei, die geteilt werden darf: mit Passwort eine verschlüsselte Kopie im Export-Cache,
     * sonst die Sicherung selbst.
     */
    fun shareableCopy(ctx: Context, f: File): File {
        val password = AppPrefs(ctx).backupPassword ?: return f
        val text = f.readText()
        val out = File(File(ctx.cacheDir, "exports").apply { mkdirs() }, f.name)
        out.writeText(if (BackupCrypto.isEncrypted(text)) text else BackupCrypto.encrypt(text, password))
        return out
    }

    private fun prune(ctx: Context) {
        val all = list(ctx)
        all.filter { it.name.startsWith(DAILY_PREFIX) }.drop(KEEP_DAILY).forEach { it.delete() }
        all.filter { isSafetyCopy(it) }.drop(KEEP_SAFETY).forEach { it.delete() }
    }

    /** Erst in eine Temp-Datei schreiben, dann umbenennen: ein Absturz hinterlässt keine halbe Sicherung. */
    private fun writeAtomically(file: File, text: String) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text)
        // renameTo ersetzt eine vorhandene Datei in einem Schritt; sie vorher zu löschen, wäre riskanter
        if (!tmp.renameTo(file)) {
            file.writeText(text)
            tmp.delete()
        }
    }

    // ------------------------------------------------------------ Backup-Ordner
    @Synchronized
    private fun copyToFolder(ctx: Context, name: String, json: String) {
        val prefs = AppPrefs(ctx)
        val folder = prefs.backupFolder ?: run { prefs.lastFolderError = null; return }
        val result = runCatching {
            val password = prefs.backupPassword
            val content = if (password != null) BackupCrypto.encrypt(json, password) else json
            val tree = openFolder(ctx, folder)
            writeToFolder(ctx, tree, filesByName(tree), name, content)
        }
        prefs.lastFolderError = result.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }
    }

    /** Anzahl der täglichen Sicherungen im Backup-Ordner, die noch unverschlüsselt sind. */
    fun countPlainFolderCopies(ctx: Context): Int {
        val folder = AppPrefs(ctx).backupFolder ?: return 0
        return runCatching {
            filesByName(openFolder(ctx, folder)).count { (name, f) -> isDailyCopy(name) && isPlain(ctx, f) }
        }.getOrDefault(0)
    }

    /**
     * Verschlüsselt ältere, noch lesbare Sicherungen im Backup-Ordner nachträglich mit dem Backup-Passwort.
     * Jede Datei wird erst gelöscht, wenn ihre verschlüsselte Fassung vollständig geschrieben ist.
     * @return Anzahl der Dateien, bei denen das nicht geklappt hat
     */
    @Synchronized
    fun encryptFolderCopies(ctx: Context): Int {
        val prefs = AppPrefs(ctx)
        val folder = prefs.backupFolder ?: return 0
        val password = prefs.backupPassword ?: return 0
        val tree = openFolder(ctx, folder)
        val files = filesByName(tree)
        var failed = 0
        files.filter { (name, f) -> isDailyCopy(name) && isPlain(ctx, f) }.forEach { (name, f) ->
            runCatching {
                val stream = ctx.contentResolver.openInputStream(f.uri) ?: error("Datei konnte nicht geöffnet werden")
                val text = stream.bufferedReader().use { it.readText() }
                writeToFolder(ctx, tree, files, name, BackupCrypto.encrypt(text, password))
            }.onFailure { failed++ }
        }
        return failed
    }

    private fun openFolder(ctx: Context, folder: String): DocumentFile {
        val tree = DocumentFile.fromTreeUri(ctx, Uri.parse(folder)) ?: error("Ordner nicht mehr erreichbar")
        if (!tree.canWrite()) error("Keine Schreibrechte im Ordner")
        return tree
    }

    private fun filesByName(tree: DocumentFile): Map<String, DocumentFile> =
        tree.listFiles().mapNotNull { f -> f.name?.let { it to f } }.toMap()

    /** Tägliche Sicherung, auch wenn das Umbenennen aus dem Zwischennamen einmal nicht geklappt hat. */
    internal fun isDailyCopy(name: String): Boolean = DAILY_COPY.matches(name)

    private fun isPlain(ctx: Context, f: DocumentFile): Boolean = runCatching {
        val head = ctx.contentResolver.openInputStream(f.uri)?.bufferedReader()?.use { r ->
            buildString { while (length < 128) { val c = r.read(); if (c < 0) break; append(c.toChar()) } }
        }
        !head.isNullOrBlank() && !BackupCrypto.isEncrypted(head)
    }.getOrDefault(false)

    /**
     * Schreibt eine Datei in den Backup-Ordner. Gibt es [name] schon, entsteht die neue Fassung zuerst unter
     * einem Zwischennamen; die alte wird erst gelöscht, wenn die neue vollständig geschrieben ist.
     * Kann der Anbieter des Ordners nicht umbenennen, bleibt die Sicherung unter dem Zwischennamen nutzbar.
     */
    private fun writeToFolder(
        ctx: Context,
        tree: DocumentFile,
        files: Map<String, DocumentFile>,
        name: String,
        content: String
    ) {
        val old = files[name]
        val leftover = files[TEMP_PREFIX + name]
        if (old != null) leftover?.delete()
        val target = tree.createFile("application/json", if (old == null) name else TEMP_PREFIX + name)
            ?: error("Datei konnte nicht angelegt werden")
        try {
            val stream = ctx.contentResolver.openOutputStream(target.uri) ?: error("Datei konnte nicht geöffnet werden")
            stream.use { it.write(content.toByteArray(Charsets.UTF_8)) }
        } catch (e: Exception) {
            target.delete()
            throw e
        }
        if (old == null) {
            leftover?.delete()
        } else {
            if (!old.delete()) error("Alte Sicherung konnte nicht ersetzt werden")
            target.renameTo(name)
        }
    }

    private const val TEMP_PREFIX = "neu-"
    private val DAILY_COPY = Regex("($TEMP_PREFIX)?$DAILY_PREFIX\\d{4}-\\d{2}-\\d{2}\\.json")
}
