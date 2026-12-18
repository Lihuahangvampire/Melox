package com.melox.player.source.store

import android.content.Context
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.melox.player.source.SourceKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

private val Context.remoteSourceDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "melox_remote_sources",
)

/** A persisted remote (non-MediaStore) playable entry shown in the Online Sources screen. */
data class RemoteSourceEntry(
    val entryId: String,
    val title: String,
    val artist: String?,
    val album: String?,
    val streamUrl: String,
    val artworkUrl: String?,
    val sourceKind: SourceKind,
)

/** Metadata for an imported LX-style JS source script. Raw text lives in [scriptFile]. */
data class ImportedScript(
    val scriptId: String,
    val name: String,
    val author: String?,
    val version: String?,
    val description: String?,
    val importedAt: Long,
) {
    fun scriptFile(context: Context): File =
        File(context.noBackupFilesDir, "remote_sources/$scriptId.js")
}

/**
 * Persists saved direct-URL entries and imported JS source scripts independently from the
 * MediaStore library. Raw script text is stored as a file; metadata lives in DataStore.
 */
class RemoteSourceStore(context: Context) {
    private val appContext = context.applicationContext
    private val dataStore = appContext.remoteSourceDataStore

    val entries: Flow<List<RemoteSourceEntry>> = dataStore.data.map { prefs ->
        prefs[Keys.EntryIds].orEmpty()
            .mapNotNull { id -> decodeEntry(prefs, id) }
            .sortedBy { it.title.lowercase() }
    }

    val scripts: Flow<List<ImportedScript>> = dataStore.data.map { prefs ->
        prefs[Keys.ScriptIds].orEmpty()
            .mapNotNull { id -> decodeScript(prefs, id) }
            .sortedByDescending { it.importedAt }
    }

    suspend fun addEntry(
        title: String,
        artist: String?,
        album: String?,
        streamUrl: String,
        artworkUrl: String?,
        sourceKind: SourceKind = SourceKind.DIRECT_URL,
    ): RemoteSourceEntry = withContext(Dispatchers.IO) {
        val entry = RemoteSourceEntry(
            entryId = UUID.randomUUID().toString(),
            title = title.trim().ifBlank { "Unknown" },
            artist = artist?.trim()?.takeIf(String::isNotBlank),
            album = album?.trim()?.takeIf(String::isNotBlank),
            streamUrl = streamUrl.trim(),
            artworkUrl = artworkUrl?.trim()?.takeIf(String::isNotBlank),
            sourceKind = sourceKind,
        )
        dataStore.edit { prefs ->
            prefs[Keys.EntryIds] = prefs[Keys.EntryIds].orEmpty() + entry.entryId
            putEntry(prefs, entry)
        }
        entry
    }

    suspend fun removeEntry(entryId: String) = withContext(Dispatchers.IO) {
        dataStore.edit { prefs ->
            prefs[Keys.EntryIds] = prefs[Keys.EntryIds].orEmpty() - entryId
            removeEntry(prefs, entryId)
        }
    }

    suspend fun importScript(
        uri: Uri,
        fallbackName: String,
    ): ImportedScript? = withContext(Dispatchers.IO) {
        val raw = runCatching {
            appContext.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
        }.getOrNull() ?: return@withContext null
        if (raw.isBlank()) return@withContext null
        val parsed = parseHeader(raw)
        val script = ImportedScript(
            scriptId = UUID.randomUUID().toString(),
            name = parsed["name"] ?: fallbackName,
            author = parsed["author"],
            version = parsed["version"],
            description = parsed["description"],
            importedAt = System.currentTimeMillis(),
        )
        val target = script.scriptFile(appContext)
        target.parentFile?.mkdirs()
        target.writeText(raw, Charsets.UTF_8)
        dataStore.edit { prefs ->
            prefs[Keys.ScriptIds] = prefs[Keys.ScriptIds].orEmpty() + script.scriptId
            putScript(prefs, script)
        }
        script
    }

    suspend fun removeScript(scriptId: String) = withContext(Dispatchers.IO) {
        dataStore.edit { prefs ->
            prefs[Keys.ScriptIds] = prefs[Keys.ScriptIds].orEmpty() - scriptId
            removeScript(prefs, scriptId)
        }
        ImportedScript(scriptId, "", null, null, null, 0L)
            .scriptFile(appContext)
            .delete()
    }

    fun readScriptRaw(script: ImportedScript): String? =
        runCatching { script.scriptFile(appContext).takeIf(File::isFile)?.readText() }
            .getOrNull()

    private fun decodeEntry(prefs: Preferences, id: String): RemoteSourceEntry? {
        val url = prefs[stringPreferencesKey("entry_url_$id")] ?: return null
        return RemoteSourceEntry(
            entryId = id,
            title = prefs[stringPreferencesKey("entry_title_$id")] ?: "Unknown",
            artist = prefs[stringPreferencesKey("entry_artist_$id")]?.takeIf { it.isNotEmpty() },
            album = prefs[stringPreferencesKey("entry_album_$id")]?.takeIf { it.isNotEmpty() },
            streamUrl = url,
            artworkUrl = prefs[stringPreferencesKey("entry_artwork_$id")]?.takeIf { it.isNotEmpty() },
            sourceKind = runCatching {
                SourceKind.valueOf(prefs[stringPreferencesKey("entry_kind_$id")] ?: SourceKind.DIRECT_URL.name)
            }.getOrDefault(SourceKind.DIRECT_URL),
        )
    }

    private fun decodeScript(prefs: Preferences, id: String): ImportedScript? {
        val name = prefs[stringPreferencesKey("script_name_$id")] ?: return null
        return ImportedScript(
            scriptId = id,
            name = name,
            author = prefs[stringPreferencesKey("script_author_$id")]?.takeIf { it.isNotEmpty() },
            version = prefs[stringPreferencesKey("script_version_$id")]?.takeIf { it.isNotEmpty() },
            description = prefs[stringPreferencesKey("script_desc_$id")]?.takeIf { it.isNotEmpty() },
            importedAt = prefs[stringPreferencesKey("script_time_$id")]?.toLongOrNull() ?: 0L,
        )
    }

    private fun putEntry(prefs: MutablePreferences, entry: RemoteSourceEntry) {
        prefs[stringPreferencesKey("entry_title_${entry.entryId}")] = entry.title
        prefs[stringPreferencesKey("entry_artist_${entry.entryId}")] = entry.artist ?: ""
        prefs[stringPreferencesKey("entry_album_${entry.entryId}")] = entry.album ?: ""
        prefs[stringPreferencesKey("entry_url_${entry.entryId}")] = entry.streamUrl
        prefs[stringPreferencesKey("entry_artwork_${entry.entryId}")] = entry.artworkUrl ?: ""
        prefs[stringPreferencesKey("entry_kind_${entry.entryId}")] = entry.sourceKind.name
    }

    private fun removeEntry(prefs: MutablePreferences, id: String) {
        listOf("title", "artist", "album", "url", "artwork", "kind").forEach { field ->
            prefs.remove(stringPreferencesKey("entry_${field}_$id"))
        }
    }

    private fun putScript(prefs: MutablePreferences, script: ImportedScript) {
        prefs[stringPreferencesKey("script_name_${script.scriptId}")] = script.name
        prefs[stringPreferencesKey("script_author_${script.scriptId}")] = script.author ?: ""
        prefs[stringPreferencesKey("script_version_${script.scriptId}")] = script.version ?: ""
        prefs[stringPreferencesKey("script_desc_${script.scriptId}")] = script.description ?: ""
        prefs[stringPreferencesKey("script_time_${script.scriptId}")] = script.importedAt.toString()
    }

    private fun removeScript(prefs: MutablePreferences, id: String) {
        listOf("name", "author", "version", "desc", "time").forEach { field ->
            prefs.remove(stringPreferencesKey("script_${field}_$id"))
        }
    }

    /** Parses `@name`, `@author`, `@version`, `@description` from the script header comment. */
    private fun parseHeader(raw: String): Map<String, String> {
        val result = mutableMapOf<String, String>()
        raw.lineSequence().take(40).forEach { line ->
            val tag = "@name|@author|@version|@description".toRegex()
            val match = tag.find(line) ?: return@forEach
            val key = match.value.trimStart('@')
            val value = line.substringAfter(match.value).trim().trim('*', '/', ' ', '-')
            if (value.isNotBlank()) result[key] = value
        }
        return result
    }

    private object Keys {
        val EntryIds = stringSetPreferencesKey("remote_entry_ids")
        val ScriptIds = stringSetPreferencesKey("remote_script_ids")
    }
}
