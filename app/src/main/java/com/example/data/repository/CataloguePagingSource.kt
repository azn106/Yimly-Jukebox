package com.example.data.repository

import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.example.data.api.YimlyApiService
import com.example.data.models.Song

private const val MAX_EMPTY_FILTERED_PAGES = 10

private suspend fun loadFilteredSongPage(
    initialCursor: String?,
    fetchPage: suspend (String?) -> com.example.data.models.SongPageResponse
): PagingSource.LoadResult<String, Song> {
    try {
        val seenCursors = mutableSetOf<String>()
        var cursor = initialCursor
        var hops = 0
        while (true) {
            val page = fetchPage(cursor)
            val filtered = page.items.filterNot { it.isInstrumentalTrack }
            val next = page.nextCursor
            if (next != null && !seenCursors.add(next)) {
                return PagingSource.LoadResult.Page(
                    data = filtered,
                    prevKey = null,
                    nextKey = null
                )
            }
            if (filtered.isNotEmpty() || next == null || hops >= MAX_EMPTY_FILTERED_PAGES) {
                return PagingSource.LoadResult.Page(
                    data = filtered,
                    prevKey = null,
                    nextKey = next
                )
            }
            cursor = next
            hops++
        }
    } catch (error: Exception) {
        if (error is kotlinx.coroutines.CancellationException) throw error
        return PagingSource.LoadResult.Error(error)
    }
}

/** A network-backed catalogue page. PostgreSQL remains the source of truth. */
class CataloguePagingSource(
    private val api: YimlyApiService,
    private val sort: String,
    private val order: String
) : PagingSource<String, Song>() {
    override suspend fun load(params: LoadParams<String>): LoadResult<String, Song> =
        loadFilteredSongPage(params.key) { cursor ->
            api.getSongs(
                sort = sort,
                order = order,
                limit = params.loadSize.coerceIn(1, 100),
                cursor = cursor
            )
        }

    override fun getRefreshKey(state: PagingState<String, Song>): String? = null
}

/** Full submitted search results are paged from Yimzo; no fixed result cap. */
class SearchCataloguePagingSource(
    private val api: YimlyApiService,
    private val query: String
) : PagingSource<String, Song>() {
    override suspend fun load(params: LoadParams<String>): LoadResult<String, Song> =
        loadFilteredSongPage(params.key) { cursor ->
            api.getSongs(
                query = query,
                sort = "title",
                order = "asc",
                limit = params.loadSize.coerceIn(1, 100),
                cursor = cursor
            )
        }

    override fun getRefreshKey(state: PagingState<String, Song>): String? = null
}


/** Album-scoped song pages use the same opaque keyset cursor as the main catalogue. */
class AlbumTracksPagingSource(
    private val api: YimlyApiService,
    private val albumId: Long
) : PagingSource<String, Song>() {
    override suspend fun load(params: LoadParams<String>): LoadResult<String, Song> =
        loadFilteredSongPage(params.key) { cursor ->
            api.getAlbumSongs(
                albumId = albumId,
                limit = params.loadSize.coerceIn(1, 100),
                cursor = cursor
            )
        }

    override fun getRefreshKey(state: PagingState<String, Song>): String? = null
}

/** Artist-scoped song pages use the same opaque keyset cursor as the main catalogue. */
class ArtistTracksPagingSource(
    private val api: YimlyApiService,
    private val artistId: Long
) : PagingSource<String, Song>() {
    override suspend fun load(params: LoadParams<String>): LoadResult<String, Song> =
        loadFilteredSongPage(params.key) { cursor ->
            api.getArtistSongs(
                artistId = artistId,
                limit = params.loadSize.coerceIn(1, 100),
                cursor = cursor
            )
        }

    override fun getRefreshKey(state: PagingState<String, Song>): String? = null
}


/** Returns an empty page for malformed IDs without issuing a malformed API request. */
class InvalidCataloguePagingSource : PagingSource<String, Song>() {
    override suspend fun load(params: LoadParams<String>): LoadResult<String, Song> =
        LoadResult.Page(data = emptyList(), prevKey = null, nextKey = null)

    override fun getRefreshKey(state: PagingState<String, Song>): String? = null
}
