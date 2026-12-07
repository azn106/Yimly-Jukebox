package com.example.data.repository

import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.example.data.api.YimlyApiService
import com.example.data.models.Album
import com.example.data.models.Artist

class AlbumCataloguePagingSource(
    private val api: YimlyApiService
) : PagingSource<String, Album>() {
    override suspend fun load(params: LoadParams<String>): LoadResult<String, Album> = try {
        val page = api.getAlbums(limit = params.loadSize.coerceIn(1, 100), cursor = params.key)
        LoadResult.Page(page.items, prevKey = null, nextKey = page.nextCursor)
    } catch (error: Exception) {
        if (error is kotlinx.coroutines.CancellationException) throw error
        LoadResult.Error(error)
    }

    override fun getRefreshKey(state: PagingState<String, Album>): String? = null
}

class ArtistCataloguePagingSource(
    private val api: YimlyApiService
) : PagingSource<String, Artist>() {
    override suspend fun load(params: LoadParams<String>): LoadResult<String, Artist> = try {
        val page = api.getArtists(limit = params.loadSize.coerceIn(1, 100), cursor = params.key)
        LoadResult.Page(page.items, prevKey = null, nextKey = page.nextCursor)
    } catch (error: Exception) {
        if (error is kotlinx.coroutines.CancellationException) throw error
        LoadResult.Error(error)
    }

    override fun getRefreshKey(state: PagingState<String, Artist>): String? = null
}
