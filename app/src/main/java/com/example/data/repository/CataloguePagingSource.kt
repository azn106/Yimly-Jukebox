package com.example.data.repository

import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.example.data.api.YimlyApiService
import com.example.data.models.Song

/** A network-backed catalogue page. PostgreSQL remains the source of truth. */
class CataloguePagingSource(
    private val api: YimlyApiService,
    private val sort: String,
    private val order: String
) : PagingSource<String, Song>() {
    override suspend fun load(params: LoadParams<String>): LoadResult<String, Song> {
        return try {
            val page = api.getSongs(
                sort = sort,
                order = order,
                limit = params.loadSize.coerceIn(1, 100),
                cursor = params.key
            )
            LoadResult.Page(
                data = page.items.filterNot { it.isInstrumentalTrack },
                prevKey = null,
                nextKey = page.nextCursor
            )
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            LoadResult.Error(error)
        }
    }

    override fun getRefreshKey(state: PagingState<String, Song>): String? = null
}

/** Full submitted search results are paged from Yimzo; no fixed result cap. */
class SearchCataloguePagingSource(
    private val api: YimlyApiService,
    private val query: String
) : PagingSource<String, Song>() {
    override suspend fun load(params: LoadParams<String>): LoadResult<String, Song> = try {
        val page = api.getSongs(
            query = query,
            sort = "title",
            order = "asc",
            limit = params.loadSize.coerceIn(1, 100),
            cursor = params.key
        )
        LoadResult.Page(
            data = page.items.filterNot { it.isInstrumentalTrack },
            prevKey = null,
            nextKey = page.nextCursor
        )
    } catch (error: Exception) {
        if (error is kotlinx.coroutines.CancellationException) throw error
        LoadResult.Error(error)
    }

    override fun getRefreshKey(state: PagingState<String, Song>): String? = null
}


/** Album-scoped song pages use the same opaque keyset cursor as the main catalogue. */
class AlbumTracksPagingSource(
    private val api: YimlyApiService,
    private val albumId: Long
) : PagingSource<String, Song>() {
    override suspend fun load(params: LoadParams<String>): LoadResult<String, Song> = try {
        val page = api.getAlbumSongs(
            albumId = albumId,
            limit = params.loadSize.coerceIn(1, 100),
            cursor = params.key
        )
        LoadResult.Page(
            data = page.items.filterNot { it.isInstrumentalTrack },
            prevKey = null,
            nextKey = page.nextCursor
        )
    } catch (error: Exception) {
        if (error is kotlinx.coroutines.CancellationException) throw error
        LoadResult.Error(error)
    }

    override fun getRefreshKey(state: PagingState<String, Song>): String? = null
}

/** Artist-scoped song pages use the same opaque keyset cursor as the main catalogue. */
class ArtistTracksPagingSource(
    private val api: YimlyApiService,
    private val artistId: Long
) : PagingSource<String, Song>() {
    override suspend fun load(params: LoadParams<String>): LoadResult<String, Song> = try {
        val page = api.getArtistSongs(
            artistId = artistId,
            limit = params.loadSize.coerceIn(1, 100),
            cursor = params.key
        )
        LoadResult.Page(
            data = page.items.filterNot { it.isInstrumentalTrack },
            prevKey = null,
            nextKey = page.nextCursor
        )
    } catch (error: Exception) {
        if (error is kotlinx.coroutines.CancellationException) throw error
        LoadResult.Error(error)
    }

    override fun getRefreshKey(state: PagingState<String, Song>): String? = null
}


/** Returns an empty page for malformed IDs without issuing a malformed API request. */
class InvalidCataloguePagingSource : PagingSource<String, Song>() {
    override suspend fun load(params: LoadParams<String>): LoadResult<String, Song> =
        LoadResult.Page(data = emptyList(), prevKey = null, nextKey = null)

    override fun getRefreshKey(state: PagingState<String, Song>): String? = null
}
