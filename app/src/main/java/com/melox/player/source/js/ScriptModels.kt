package com.melox.player.source.js

/**
 * Metadata reported by an imported LX-style JS source through its `inited` event.
 *
 * @param sourceId Platform identifier reported by the script (e.g. `tx`, `wy`, `kw`).
 * @param displayName Human-readable platform name.
 * @param actions Actions the script implements (e.g. `musicUrl`).
 * @param qualitys Supported quality levels (e.g. `128k`, `320k`, `flac`).
 */
data class ScriptSourceMeta(
    val sourceId: String,
    val displayName: String,
    val actions: List<String>,
    val qualitys: List<String>,
)

/** Outcome of running a script in the JS engine. */
data class ScriptInited(
    val status: Boolean,
    val sources: List<ScriptSourceMeta>,
)

/** Runtime load state for one imported script, surfaced to the UI. */
sealed interface ScriptRuntimeState {
    /** Engine is still preparing the script. */
    data object Pending : ScriptRuntimeState

    /** Script loaded and reported its sources successfully. */
    data class Loaded(val sources: List<ScriptSourceMeta>) : ScriptRuntimeState

    /** Engine failed to load or evaluate the script. */
    data class Failed(val message: String) : ScriptRuntimeState
}

/** Whether a script source exposes a search action (`musicSearch` / `search`). */
fun ScriptSourceMeta.isSearchable(): Boolean =
    actions.contains("musicSearch") || actions.contains("search")

/** UI state for the JS source search panel. */
sealed interface ScriptSearchStatus {
    /** No query issued yet. */
    data object Idle : ScriptSearchStatus

    /** Awaiting the script's search handler. */
    data object Loading : ScriptSearchStatus

    /** Search completed with the visible result list. */
    data object Ready : ScriptSearchStatus

    /** Search failed; [message] is the reported reason. */
    data class Failed(val message: String) : ScriptSearchStatus
}
