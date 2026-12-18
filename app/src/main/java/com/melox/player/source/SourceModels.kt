package com.melox.player.source

/**
 * Origin of a playable track.
 *
 * [LOCAL] tracks come from MediaStore / local documents and keep their original file descriptor.
 * [DIRECT_URL] tracks are remote audio resolved from a user-provided playable URL.
 * [JS_SCRIPT] tracks are resolved by an imported LX-style JS source script.
 */
enum class SourceKind {
    LOCAL,
    DIRECT_URL,
    JS_SCRIPT,
}

/** Stable source identifier reserved for the built-in local library. */
const val LOCAL_SOURCE_ID = "local"

/**
 * Immutable projection of a remote (non-MediaStore) playable track.
 *
 * [streamUrl] is a directly playable URL. For JS sources the URL is re-resolved before playback;
 * persisted queue snapshots only keep [sourceId] + [remoteKey] and never cache an expiring link.
 */
data class RemoteTrack(
    val sourceId: String,
    val remoteKey: String,
    val title: String,
    val artist: String?,
    val album: String?,
    val durationMs: Long,
    val streamUrl: String,
    val artworkUrl: String? = null,
    val lyricText: String? = null,
    val sourceKind: SourceKind = SourceKind.DIRECT_URL,
    val headers: Map<String, String> = emptyMap(),
    /** Runtime that owns the JS source that produced this track (null for direct/local entries). */
    val scriptId: String? = null,
    /** Platform identifier reported by the script, e.g. `qsvip`. */
    val jsSourceId: String? = null,
    /** Raw song descriptor handed back to the `musicUrl` action. */
    val jsMusicInfo: Map<String, Any?>? = null,
    /** Requested quality label forwarded to the script. */
    val jsQuality: String? = null,
) {
    val mediaId: String get() = "$sourceId:$remoteKey"
}

/** Abstraction over a local or remote music source. */
interface MusicSource {
    val sourceId: String
    val kind: SourceKind
    val displayName: String

    /** Returns the tracks currently visible from this source. */
    suspend fun tracks(): List<RemoteTrack>
}
