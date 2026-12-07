package com.example.data.api

import com.example.data.models.AddPlaylistSongRequest
import com.example.data.models.Album
import com.example.data.models.Artist
import com.example.data.models.Collaborator
import com.example.data.models.CreatePlaylistRequest
import com.example.data.models.LoginRequest
import com.example.data.models.LoginResponse
import com.example.data.models.LyricsData
import com.example.data.models.Playlist
import com.example.data.models.SharePlaylistRequest
import com.example.data.models.Song
import com.example.data.models.UpdatePlaylistRequest
import com.example.data.models.UserProfile
import com.example.data.models.UserLookupResponse
import okhttp3.ResponseBody
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

interface YimlyApiService {

    // Auth
    @POST("api/auth/login")
    suspend fun login(@Body request: LoginRequest): LoginResponse

    @GET("api/auth/me")
    suspend fun getProfile(): com.example.data.models.AuthMeResponse

    @POST("api/auth/logout")
    suspend fun logout(): Map<String, Any>

    // Songs
    @GET("api/search/instant")
    suspend fun searchInstant(
        @Query("q") query: String,
        @Query("limit") limit: Int = 8
    ): com.example.data.models.InstantSearchResponse

    @GET("api/songs")
    suspend fun getSongs(
        @Query("query") query: String? = null,
        @Query("sort") sort: String = "title",
        @Query("order") order: String = "asc",
        @Query("limit") limit: Int = 20,
        @Query("cursor") cursor: String? = null,
        @Query("startsWith") startsWith: String? = null,
        @Query("favoritesOnly") favoritesOnly: Boolean? = null,
        @Query("offset") offset: Int? = null
    ): com.example.data.models.SongPageResponse

    @GET("api/songs/{id}")
    suspend fun getSongById(@Path("id") id: String): com.example.data.models.SongResponse

    @POST("api/songs/{id}/stream-ticket")
    suspend fun issueStreamTicket(@Path("id") id: Long): com.example.data.models.StreamTicketResponse

    // Albums
    @GET("api/albums")
    suspend fun getAlbums(
        @Query("limit") limit: Int? = null,
        @Query("cursor") cursor: String? = null
    ): com.example.data.models.AlbumListResponse

    @GET("api/songs")
    suspend fun getAlbumSongs(
        @Query("albumId") albumId: Long,
        @Query("limit") limit: Int = 20,
        @Query("cursor") cursor: String? = null
    ): com.example.data.models.SongPageResponse

    // Artists
    @GET("api/artists")
    suspend fun getArtists(
        @Query("limit") limit: Int? = null,
        @Query("cursor") cursor: String? = null
    ): com.example.data.models.ArtistListResponse

    @GET("api/songs")
    suspend fun getArtistSongs(
        @Query("artistId") artistId: Long,
        @Query("limit") limit: Int = 20,
        @Query("cursor") cursor: String? = null
    ): com.example.data.models.SongPageResponse

    // Playlists
    @GET("api/playlists")
    suspend fun getPlaylists(): com.example.data.models.PlaylistListResponse

    @GET("api/playlists/{id}")
    suspend fun getPlaylistById(@Path("id") id: String): com.example.data.models.PlaylistDetailResponse

    // Playlist song membership is returned by GET /api/playlists/{id}.

    @POST("api/playlists")
    suspend fun createPlaylist(@Body request: CreatePlaylistRequest): com.example.data.models.PlaylistResponse

    @retrofit2.http.PATCH("api/playlists/{id}")
    suspend fun updatePlaylist(@Path("id") id: String, @Body request: UpdatePlaylistRequest): com.example.data.models.PlaylistResponse

    @POST("api/playlists/{id}/cover")
    suspend fun uploadPlaylistCover(
        @Path("id") id: String,
        @Body coverBody: okhttp3.RequestBody
    ): Playlist

    @DELETE("api/playlists/{id}/cover")
    suspend fun deletePlaylistCover(@Path("id") id: String): com.example.data.models.PlaylistResponse

    @DELETE("api/playlists/{id}")
    suspend fun deletePlaylist(@Path("id") id: String): Map<String, Any>

    @POST("api/playlists/{id}/songs")
    suspend fun addSongToPlaylist(@Path("id") id: String, @Body request: AddPlaylistSongRequest): Map<String, Any>

    @DELETE("api/playlists/{id}/songs/{songId}")
    suspend fun removeSongFromPlaylist(@Path("id") playlistId: String, @Path("songId") songId: String): Map<String, Any>

    // Sharing & Collaborators
    @POST("api/playlists/{id}/share")
    suspend fun sharePlaylist(@Path("id") id: String, @Body request: SharePlaylistRequest): Map<String, Any>

    @GET("api/users/lookup")
    suspend fun lookupUser(@Query("username") username: String): UserLookupResponse

    // Favorites
    @GET("api/favorites")
    suspend fun getFavorites(): com.example.data.models.FavoritesResponse

    @POST("api/favorites/{songId}")
    suspend fun addFavorite(@Path("songId") songId: String): Map<String, Any>

    @DELETE("api/favorites/{songId}")
    suspend fun removeFavorite(@Path("songId") songId: String): Map<String, Any>

    // Lyrics
    @GET("api/songs/{songId}/lyrics")
    suspend fun getLyrics(@Path("songId") songId: String): com.example.data.models.LyricsResponse

    @retrofit2.http.PUT("api/songs/{id}/lyrics")
    suspend fun saveLyrics(@Path("id") id: String, @Body request: com.example.data.models.SaveLyricsRequest): Map<String, Any>

    @DELETE("api/songs/{id}/lrc")
    suspend fun deleteLrc(@Path("id") id: String): Map<String, Any>

    @DELETE("api/songs/{id}")
    suspend fun deleteSong(@Path("id") id: String): Map<String, Any>

    @PUT("api/songs/{id}/lyrics/offset")
    suspend fun updateLyricsOffset(@Path("id") id: String, @Body request: com.example.data.models.UpdateLyricsOffsetRequest): Map<String, Any>

    @POST("api/downloader/resolve")
    suspend fun resolveDownloader(@Body request: com.example.data.models.DownloaderResolveRequest): com.example.data.models.DownloaderResolveResponse

    @POST("api/downloader/jobs")
    suspend fun startDownload(@Body request: com.example.data.models.DownloaderStartRequest): com.example.data.models.DownloaderStartResponse

    @GET("api/downloader/jobs")
    suspend fun getDownloadJobs(): com.example.data.models.DownloaderJobsResponse

    @retrofit2.http.DELETE("api/downloader/jobs/{jobId}")
    suspend fun cancelDownloadJob(@Path("jobId") jobId: String): Map<String, Any>

    // Room/session coordination uses Yimzo's room API and Socket.IO, not the obsolete /api/sessions routes.
}