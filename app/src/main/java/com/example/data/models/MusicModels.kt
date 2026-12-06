package com.example.data.models

import com.example.data.datastore.ServerUrlConfig
import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

/**
 * Yimzo catalog DTOs intentionally return artwork routes as root-relative paths.
 * Coil requires an absolute HTTP URL, so resolve API paths against the active server.
 * Already absolute and local content URIs are preserved unchanged.
 */
internal fun resolveArtworkUrl(value: String?): String? {
    val candidate = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (
        candidate.startsWith("https://", ignoreCase = true) ||
        candidate.startsWith("http://", ignoreCase = true) ||
        candidate.startsWith("file://", ignoreCase = true) ||
        candidate.startsWith("content://", ignoreCase = true) ||
        candidate.startsWith("android.resource://", ignoreCase = true)
    ) {
        return candidate
    }
    val baseUrl = ServerUrlConfig.activeServerUrl.trimEnd('/')
    return if (candidate.startsWith("/")) "$baseUrl$candidate" else "$baseUrl/$candidate"
}

@JsonClass(generateAdapter = true)
data class Song(
    @Json(name = "id") val id: String,
    @Json(name = "title") val title: String,
    @Json(name = "artist") val artist: String = "",
    @Json(name = "album") val album: String = "",
    @Json(name = "duration") val durationSeconds: Long = 0L,
    @Json(name = "artworkUrl") val explicitArtworkUrl: String? = null,
    @Json(name = "artwork_url") val legacyArtworkUrl: String? = null,
    @Json(name = "artistArtworkUrl") val artistArtworkUrl: String? = null,
    @Json(name = "albumArtworkUrl") val albumArtworkUrl: String? = null,
    @Json(name = "audio_url") val explicitAudioUrl: String? = null,
    @Json(name = "artworkPath") val artworkPath: String? = null,
    @Json(name = "albumArtworkPath") val albumArtworkPath: String? = null,
    @Json(name = "mainAudioPath") val mainAudioPath: String? = null,
    @Json(name = "main_audio_path") val mainAudioPathSnake: String? = null,
    @Json(name = "instrumentalAudioPath") val instrumentalAudioPath: String? = null,
    @Json(name = "instrumental_audio_path") val instrumentalAudioPathSnake: String? = null,
    @Json(name = "instrumentalPath") val instrumentalPath: String? = null,
    @Json(name = "instrumental_path") val instrumentalPathSnake: String? = null,
    @Json(name = "instrumental_url") val instrumentalUrl: String? = null,
    @Json(name = "instrumentalAudioUrl") val instrumentalAudioUrl: String? = null,
    @Json(name = "hasInstrumental") val hasInstrumental: Boolean = false,
    @Json(name = "has_instrumental") val hasInstrumentalSnake: Boolean? = null,
    @Json(name = "is_instrumental") val isInstrumentalField: Boolean? = null,
    @Json(name = "isInstrumental") val isInstrumental: Boolean = false,
    @Json(name = "version") val version: String? = null,
    @Json(name = "variant") val variant: String? = null,
    @Json(name = "hasOriginal") val hasOriginal: Boolean = true,
    @Json(name = "type") val type: String? = null,
    @Json(name = "trackType") val trackType: String? = null,
    @Json(name = "instrumentalSongId") val instrumentalSongId: String? = null,
    @Json(name = "year") val year: Int? = null,
    @Json(name = "genre") val genre: String? = null,
    @Json(name = "hasLrc") val hasLrc: Boolean = false,
    @Json(name = "hasElrc") val hasElrc: Boolean? = null,
    @Json(name = "has_elrc") val hasElrcSnake: Boolean? = null,
    @Json(name = "lrcPath") val lrcPath: String? = null,
    @Json(name = "lrc_path") val lrcPathSnake: String? = null,
    @Json(name = "elrcPath") val elrcPath: String? = null,
    @Json(name = "elrc_path") val elrcPathSnake: String? = null,
    @Json(name = "hasArtwork") val hasArtwork: Boolean = false,
    @Json(name = "lyrics") val lyricsText: String? = null,
    @Json(name = "is_favorite") val isFavorite: Boolean = false,
    @Json(name = "lrcOffsetMs") val lrcOffsetMs: Long? = null,
    @Json(name = "elrcOffsetMs") val elrcOffsetMs: Long? = null,
    @Json(name = "createdAt") val createdAt: String? = null,
    @Json(name = "lyricOffset") val lyricOffset: Long? = null,
    @Json(name = "added_at") val addedAt: Long = System.currentTimeMillis()
) {
    /**
     * All available artwork sources, in preference order. Keep every candidate so
     * the UI can fall back when a saved song/album image URL is stale or returns 404.
     */
    val rawArtworkCandidates: List<String>
        get() = buildList {
            explicitArtworkUrl?.takeIf { it.isNotBlank() }?.let(::add)
            legacyArtworkUrl?.takeIf { it.isNotBlank() }?.let(::add)
            if (hasArtwork || !artworkPath.isNullOrBlank()) add("/api/songs/$id/artwork")
            albumArtworkUrl?.takeIf { it.isNotBlank() }?.let(::add)
            artistArtworkUrl?.takeIf { it.isNotBlank() }?.let(::add)
        }.distinct()

    val artworkCandidates: List<String>
        get() = rawArtworkCandidates.mapNotNull(::resolveArtworkUrl).distinct()

    val rawArtworkUrl: String?
        get() = rawArtworkCandidates.firstOrNull()

    val artworkUrl: String?
        get() = artworkCandidates.firstOrNull()

    val effectiveMainAudioPath: String?
        get() = mainAudioPath ?: mainAudioPathSnake

    val effectiveInstrumentalAudioPath: String?
        get() = instrumentalAudioPath ?: instrumentalAudioPathSnake ?: instrumentalPath ?: instrumentalPathSnake

    val effectiveLrcPath: String?
        get() = lrcPath ?: lrcPathSnake

    val effectiveElrcPath: String?
        get() = elrcPath ?: elrcPathSnake

    val isElrcAvailable: Boolean
        get() {
            if (hasElrc == true || hasElrcSnake == true) return true
            if (com.example.lyrics.LyricsFormatUtils.isElrcFile(effectiveElrcPath) || com.example.lyrics.LyricsFormatUtils.isElrcFile(effectiveLrcPath)) return true
            return false
        }

    val isLrcAvailable: Boolean
        get() = hasLrc || !effectiveLrcPath.isNullOrBlank() || !lyricsText.isNullOrBlank()

    val hasInstrumentalEffective: Boolean
        get() = hasInstrumental || (hasInstrumentalSnake == true) || !effectiveInstrumentalAudioPath.isNullOrBlank() || !instrumentalAudioUrl.isNullOrBlank() || !instrumentalUrl.isNullOrBlank()

    /** The primary stream represented by this catalogue entry. */
    val primaryAudioVariant: String
        get() = if (isInstrumentalTrack) "instrumental" else "original"

    val audioUrl: String
        get() {
            // A separately indexed instrumental is stored in Yimzo as an
            // instrumental variant on its own song ID. Older Room cache entries
            // may still contain an explicitAudioUrl ending in variant=original,
            // so the variant contract must take precedence for these records.
            val baseUrl = ServerUrlConfig.activeServerUrl.trimEnd('/')
            if (isInstrumentalTrack) {
                return "$baseUrl/api/songs/$id/audio?variant=instrumental"
            }
            if (!explicitAudioUrl.isNullOrBlank()) return explicitAudioUrl
            return effectiveMainAudioPath?.let {
                if (it.startsWith("http")) it else "$baseUrl$it"
            } ?: "$baseUrl/api/songs/$id/audio?variant=original"
        }

    val directInstrumentalAudioUrl: String?
        get() {
            val direct = instrumentalAudioUrl ?: instrumentalUrl
            if (!direct.isNullOrBlank()) return direct
            val path = effectiveInstrumentalAudioPath
            if (!path.isNullOrBlank()) {
                return if (path.startsWith("http")) path else "${ServerUrlConfig.activeServerUrl}$path"
            }
            if (hasInstrumentalEffective) {
                return "${ServerUrlConfig.activeServerUrl}/api/songs/$id/audio?variant=instrumental"
            }
            return null
        }

    val isInstrumentalTrack: Boolean
        get() {
            if (isInstrumental || isInstrumentalField == true) return true
            if (variant?.equals("instrumental", ignoreCase = true) == true) return true
            if (version?.trim()?.equals("instrumental", ignoreCase = true) == true) return true
            if (type?.trim()?.equals("instrumental", ignoreCase = true) == true) return true
            if (trackType?.trim()?.equals("instrumental", ignoreCase = true) == true) return true
            val lowTitle = title.lowercase().trim()
            if (lowTitle.contains("(instrumental)") || lowTitle.contains("[instrumental]") ||
                lowTitle.endsWith(" instrumental") || lowTitle.contains("- instrumental") ||
                lowTitle.contains("(inst)") || lowTitle.contains("[inst]") ||
                lowTitle.contains("(inst.)") || lowTitle.contains("[inst.]") ||
                lowTitle.contains("- inst") || lowTitle.endsWith(" inst") ||
                lowTitle.contains("instrumental version") || lowTitle.contains("version instrumental") ||
                lowTitle.contains("instrumental audio") || lowTitle.contains("instrumental track") ||
                lowTitle.contains("instrumental mix") ||
                lowTitle.contains("(karaoke)") || lowTitle.contains("[karaoke]") ||
                lowTitle.contains("- karaoke") || lowTitle.endsWith(" karaoke") ||
                lowTitle.contains("(backing track)") || lowTitle.contains("[backing track]") ||
                lowTitle.contains("- backing track") || lowTitle.endsWith(" backing track") ||
                lowTitle.contains("(off vocal)") || lowTitle.contains("[off vocal]") ||
                lowTitle.contains("- off vocal") || lowTitle.endsWith(" off vocal") ||
                lowTitle.contains("(vocal off)") || lowTitle.contains("[vocal off]")
            ) {
                return true
            }
            val audioPathLower = (mainAudioPath ?: explicitAudioUrl)?.lowercase() ?: ""
            if (audioPathLower.contains("instrumental") ||
                audioPathLower.contains("_inst") ||
                audioPathLower.contains("-inst") ||
                audioPathLower.contains("[inst]") ||
                audioPathLower.contains("(inst)") ||
                audioPathLower.contains("backing_track") ||
                audioPathLower.contains("off_vocal")
            ) {
                return true
            }
            return false
        }

    val durationMs: Long
        get() = durationSeconds * 1000L

    fun formattedDuration(): String {
        val minutes = durationSeconds / 60
        val seconds = durationSeconds % 60
        return String.format("%d:%02d", minutes, seconds)
    }
}

@JsonClass(generateAdapter = true)
data class Album(
    @Json(name = "id") val id: String,
    @Json(name = "title") val title: String,
    @Json(name = "artistName") val artist: String = "",
    @Json(name = "artworkUrl") val explicitArtworkUrl: String? = null,
    @Json(name = "artwork_url") val legacyArtworkUrl: String? = null,
    @Json(name = "artworkPath") val artworkPath: String? = null,
    @Json(name = "year") val year: Int? = null,
    @Json(name = "genre") val genre: String? = null,
    @Json(name = "song_count") val songCount: Int = 0,
    @Json(name = "description") val description: String? = null
) {
    val rawArtworkUrl: String?
        get() =
            explicitArtworkUrl?.takeIf { it.isNotBlank() }
                ?: legacyArtworkUrl?.takeIf { it.isNotBlank() }
                ?: if (!artworkPath.isNullOrBlank()) "/api/albums/$id/artwork" else null

    val artworkUrl: String?
        get() = resolveArtworkUrl(rawArtworkUrl)
}

@JsonClass(generateAdapter = true)
data class Artist(
    @Json(name = "id") val id: String,
    @Json(name = "name") val name: String,
    @Json(name = "avatar_url") val explicitAvatarUrl: String? = null,
    @Json(name = "artworkUrl") val explicitArtworkUrl: String? = null,
    @Json(name = "artworkPath") val artworkPath: String? = null,
    @Json(name = "bio") val bio: String? = null,
    @Json(name = "monthly_listeners") val monthlyListeners: Long = 0L,
    @Json(name = "song_count") val songCount: Int = 0,
    @Json(name = "genres") val genres: List<String> = emptyList()
) {
    val rawArtworkUrl: String?
        get() =
            explicitAvatarUrl?.takeIf { it.isNotBlank() }
                ?: explicitArtworkUrl?.takeIf { it.isNotBlank() }
                ?: if (!artworkPath.isNullOrBlank()) "/api/artists/$id/artwork" else null

    val avatarUrl: String?
        get() = resolveArtworkUrl(rawArtworkUrl)
}

@JsonClass(generateAdapter = true)
data class Playlist(
    @Json(name = "id") val id: String,
    @Json(name = "name") val name: String,
    @Json(name = "description") val description: String? = null,
    @Json(name = "coverUrl") val rawCoverUrl: String? = null,
    @Json(name = "cover_url") val rawCoverUrlSnake: String? = null,
    @Json(name = "coverImage") val rawCoverImage: String? = null,
    @Json(name = "cover_image") val rawCoverImageSnake: String? = null,
    @Json(name = "coverImageUrl") val rawCoverImageUrl: String? = null,
    @Json(name = "cover_image_url") val rawCoverImageUrlSnake: String? = null,
    @Json(name = "coverPath") val rawCoverPath: String? = null,
    @Json(name = "cover_path") val rawCoverPathSnake: String? = null,
    @Json(name = "cover") val rawCover: String? = null,
    @Json(name = "artwork_url") val rawArtworkUrl: String? = null,
    @Json(name = "songCount") val songCount: Int = 0,
    @Json(name = "createdAt") val createdAt: String? = null,
    @Json(name = "updatedAt") val updatedAt: String? = null,
    @Json(name = "isCustom") val isCustom: Boolean = true,
    @Json(name = "userId") val userId: String? = null,
    @Json(name = "ownerName") val ownerName: String? = null,
    @Json(name = "isOwner") val isOwner: Boolean = true,
    @Json(name = "canEdit") val canEdit: Boolean = true,
    @Json(name = "permission") val permission: String = "owner",
    @Json(name = "isPublic") val isPublic: Boolean = false,
    @Json(name = "songs") val songs: List<Song> = emptyList()
) {
    val coverUrl: String?
        get() {
            val explicit = (rawCoverUrl
                ?: rawCoverUrlSnake
                ?: rawCoverImage
                ?: rawCoverImageSnake
                ?: rawCoverImageUrl
                ?: rawCoverImageUrlSnake
                ?: rawCoverPath
                ?: rawCoverPathSnake
                ?: rawCover
                ?: rawArtworkUrl)
            if (!explicit.isNullOrBlank()) {
                val trimmed = explicit.trim()
                // Yimzo returns an authenticated-catalogue-relative path. Playlist
                // artwork is intentionally public so Coil can fetch it without the
                // Retrofit bearer-token client.
                if (trimmed.startsWith("/api/playlists/") && trimmed.endsWith("/cover")) {
                    return trimmed
                }
                if (trimmed.startsWith("file://", ignoreCase = true) ||
                    trimmed.startsWith("content://", ignoreCase = true) ||
                    trimmed.startsWith("http://", ignoreCase = true) ||
                    trimmed.startsWith("https://", ignoreCase = true)) {
                    if (!trimmed.contains("/api/playlists/") || trimmed.contains("/cover")) {
                        return trimmed
                    }
                }
            }
            // A playlist without a server cover falls back to generated artwork; do not fabricate a URL.
            return null
        }
}

@JsonClass(generateAdapter = true)
data class CreatePlaylistRequest(
    @Json(name = "name") val name: String,
    @Json(name = "description") val description: String? = null,
    @Json(name = "isPublic") val isPublic: Boolean? = false,
    @Json(name = "coverUrl") val coverUrl: String? = null,
    @Json(name = "cover_url") val coverUrlSnake: String? = null,
    @Json(name = "cover") val cover: String? = null
)

@JsonClass(generateAdapter = true)
data class UpdatePlaylistRequest(
    @Json(name = "name") val name: String,
    @Json(name = "description") val description: String? = null,
    @Json(name = "isPublic") val isPublic: Boolean? = null,
    @Json(name = "coverUrl") val coverUrl: String? = null,
    @Json(name = "cover_url") val coverUrlSnake: String? = null,
    @Json(name = "cover") val cover: String? = null
)

@JsonClass(generateAdapter = true)
data class AddPlaylistSongRequest(
    @Json(name = "songIds") val songIds: List<Long>
)

@JsonClass(generateAdapter = true)
data class SharePlaylistRequest(
    @Json(name = "userIds") val userIds: List<Long>
)

@JsonClass(generateAdapter = true)
data class Collaborator(
    @Json(name = "id") val id: String = "",
    @Json(name = "userId") val userId: String = "",
    @Json(name = "username") val username: String = "",
    @Json(name = "permission") val permission: String = "view",
    @Json(name = "addedAt") val addedAt: String? = null
)

@JsonClass(generateAdapter = true)
data class LyricsOffsetResponse(
    @Json(name = "songId") val songId: String,
    @Json(name = "lyricOffset") val lyricOffset: Long
)




// Yimzo catalog response envelopes.
@JsonClass(generateAdapter = true)
data class SongResponse(@Json(name = "song") val song: Song)

@JsonClass(generateAdapter = true)
data class ArtistListResponse(
    @Json(name = "artists") val artists: List<Artist> = emptyList(),
    @Json(name = "items") val items: List<Artist> = emptyList(),
    @Json(name = "total") val total: Int = 0,
    @Json(name = "nextCursor") val nextCursor: String? = null
)

@JsonClass(generateAdapter = true)
data class AlbumListResponse(
    @Json(name = "albums") val albums: List<Album> = emptyList(),
    @Json(name = "items") val items: List<Album> = emptyList(),
    @Json(name = "total") val total: Int = 0,
    @Json(name = "nextCursor") val nextCursor: String? = null
)

@JsonClass(generateAdapter = true)
data class PlaylistListResponse(@Json(name = "playlists") val playlists: List<Playlist>)

@JsonClass(generateAdapter = true)
data class PlaylistResponse(@Json(name = "playlist") val playlist: Playlist)

@JsonClass(generateAdapter = true)
data class PlaylistDetailResponse(
    @Json(name = "playlist") val playlist: Playlist,
    @Json(name = "songIds") val songIds: List<Long> = emptyList(),
    @Json(name = "songs") val songs: List<Song> = emptyList(),
    @Json(name = "sharedUserIds") val sharedUserIds: List<Long> = emptyList(),
    @Json(name = "sharedUsers") val sharedUsers: List<SharedPlaylistUser> = emptyList()
)

@JsonClass(generateAdapter = true)
data class FavoritesResponse(@Json(name = "songIds") val songIds: List<Long>)


@JsonClass(generateAdapter = true)
data class SongPageResponse(
    @Json(name = "items") val items: List<Song>,
    @Json(name = "total") val total: Int,
    @Json(name = "nextCursor") val nextCursor: String? = null
)


@JsonClass(generateAdapter = true)
data class StreamTicketResponse(
    @Json(name = "ticket") val ticket: String,
    @Json(name = "expiresAt") val expiresAt: String,
    @Json(name = "songId") val songId: Long
)


@JsonClass(generateAdapter = true)
data class LyricsResponse(
    @Json(name = "songId") val songId: Long,
    @Json(name = "lrc") val lrc: String? = null,
    @Json(name = "elrc") val elrc: String? = null,
    @Json(name = "lrcOffsetMs") val lrcOffsetMs: Long = 0L,
    @Json(name = "elrcOffsetMs") val elrcOffsetMs: Long = 0L,
    @Json(name = "source") val source: String? = null
)

@JsonClass(generateAdapter = true)
data class UpdateLyricsOffsetRequest(
    @Json(name = "format") val format: String,
    @Json(name = "offsetMs") val offsetMs: Long
)

@JsonClass(generateAdapter = true)
data class SaveLyricsRequest(
    @Json(name = "format") val format: String,
    @Json(name = "content") val content: String
)


@JsonClass(generateAdapter = true)
data class UserLookupResponse(
    @Json(name = "user") val user: SharedPlaylistUser
)

@JsonClass(generateAdapter = true)
data class SharedPlaylistUser(
    @Json(name = "id") val id: Long,
    @Json(name = "username") val username: String
)
