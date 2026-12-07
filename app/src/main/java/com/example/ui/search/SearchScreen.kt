package com.example.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.text.style.TextOverflow
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.Manifest
import android.os.Build
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import android.content.pm.PackageManager
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.models.Album
import com.example.data.models.Artist
import com.example.data.models.ExternalTrack
import com.example.data.models.Playlist
import com.example.data.models.SearchResult
import com.example.data.models.Song
import com.example.ui.components.ArtistAvatarItem
import com.example.ui.components.MediaCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.SongItemRow
import com.example.ui.components.YimlyCard
import com.example.ui.components.YimlyMicIcon
import com.example.ui.theme.BackgroundDark
import com.example.ui.theme.SurfaceBorderDark
import com.example.ui.theme.SurfaceCardDark
import com.example.ui.theme.SurfaceElevatedDark
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark
import com.example.ui.theme.YimlyPink
import com.example.ui.theme.YimlyPinkGlow

@Composable
fun SearchScreen(
    searchQuery: String,
    onQueryChange: (String) -> Unit,
    searchResult: SearchResult,
    fullSearchQuery: String = "",
    pagedSearchSongs: LazyPagingItems<Song>,
    currentSong: Song?,
    isPlaying: Boolean,
    onSongClick: (Song, List<Song>) -> Unit,
    onAlbumClick: (Album) -> Unit,
    onArtistClick: (Artist) -> Unit,
    onPlaylistClick: (Playlist) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onPlayNext: (Song) -> Unit = {},
    onAddToQueue: (Song) -> Unit = {},
    onAddToNowPlaying: (Song) -> Unit = onAddToQueue,
    onAddToPlaylist: (Song) -> Unit = {},
    onDownloadExternalSong: (ExternalTrack) -> Unit = {},
    onCancelExternalDownload: (ExternalTrack) -> Unit = {},
    onAddExternalSongToPlaylist: (ExternalTrack) -> Unit = {},
    downloadProgressMap: Map<String, Int> = emptyMap(),
    downloadStatusMap: Map<String, String> = emptyMap(),
    onSearchSubmit: (String) -> Unit = {},
    onSearchExternal: (String) -> Unit = {},
    externalSearchLoading: Boolean = false,
    favoriteSongIds: Set<String>? = null,
    modifier: Modifier = Modifier
) {
    var selectedFilter by remember { mutableIntStateOf(0) } // 0 = All, 1 = Songs, 2 = Artists, 3 = Albums, 4 = Playlists
    val filters = listOf("All", "Songs", "Artists", "Albums", "Playlists")
    val fullSearchActive = fullSearchQuery.isNotBlank() && fullSearchQuery == searchQuery.trim()
    val displayedSongs = if (fullSearchActive) pagedSearchSongs.itemSnapshotList.items else searchResult.songs
    val context = LocalContext.current

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        // Handle result if needed
    }

    fun checkAndDownload(track: ExternalTrack) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val hasPermission = ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasPermission) {
                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        onDownloadExternalSong(track)
    }

    fun checkAndAddToPlaylist(track: ExternalTrack) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val hasPermission = ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasPermission) {
                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        onAddExternalSongToPlaylist(track)
    }

    val sampleQueries = listOf(
        "Ariana hate",
        "Belinda Summer",
        "Beyonce",
        "Jay Z",
        "dont stop",
        "Synthwave",
        "Pop"
    )

    val genreCards = listOf(
        Pair("Pop & Hits", Brush.linearGradient(listOf(Color(0xFFE91E63), Color(0xFFFF5722)))),
        Pair("Hip-Hop & Rap", Brush.linearGradient(listOf(Color(0xFF673AB7), Color(0xFF3F51B5)))),
        Pair("Synthwave & Retro", Brush.linearGradient(listOf(Color(0xFF00BCD4), Color(0xFF009688)))),
        Pair("Latin & Dance", Brush.linearGradient(listOf(Color(0xFFFF9800), Color(0xFFFFC107)))),
        Pair("R&B & Soul", Brush.linearGradient(listOf(Color(0xFF9C27B0), Color(0xFFE91E63)))),
        Pair("Indie & Chill", Brush.linearGradient(listOf(Color(0xFF4CAF50), Color(0xFF8BC34A))))
    )

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(BackgroundDark)
            .testTag("search_screen"),
        contentPadding = PaddingValues(start = 0.dp, top = 0.dp, end = 0.dp, bottom = 120.dp)
    ) {
        // 1. Search Header & Search Input
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 8.dp)
            ) {
                Text(
                    text = "Search",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = TextPrimaryDark
                )
                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = onQueryChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("search_input_field"),
                    placeholder = {
                        Text("What do you want to listen to?", color = TextSecondaryDark)
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            tint = YimlyPink
                        )
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { onQueryChange("") },
                                modifier = Modifier.testTag("clear_search_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Clear,
                                    contentDescription = "Clear search",
                                    tint = TextSecondaryDark
                                )
                            }
                        }
                    },
                    shape = RoundedCornerShape(16.dp),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSearchSubmit(searchQuery) }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = SurfaceElevatedDark,
                        unfocusedContainerColor = SurfaceElevatedDark,
                        focusedBorderColor = YimlyPink,
                        unfocusedBorderColor = SurfaceBorderDark,
                        cursorColor = YimlyPink
                    )
                )

                if (searchQuery.trim().length >= 2) {
                    TextButton(
                        onClick = { onSearchExternal(searchQuery) },
                        enabled = !externalSearchLoading,
                        modifier = Modifier.testTag("search_external_sources_btn")
                    ) {
                        if (externalSearchLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = YimlyPink
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Searching download sources…")
                        } else {
                            Text("Search download sources")
                        }
                    }
                }

                // Quick Suggestion Chips
                Spacer(modifier = Modifier.height(10.dp))
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(sampleQueries) { q ->
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .border(1.dp, if (searchQuery == q) YimlyPink else SurfaceBorderDark, RoundedCornerShape(16.dp))
                                .clickable { onQueryChange(q) }
                                .testTag("quick_search_$q"),
                            color = if (searchQuery == q) YimlyPink else SurfaceCardDark
                        ) {
                            Text(
                                text = q,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (searchQuery == q) Color.White else TextPrimaryDark,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                // Filter Tabs (All, Songs, Artists, Albums, Playlists) if search query is present
                if (searchQuery.isNotBlank()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(filters.indices.toList()) { index ->
                            FilterChip(
                                selected = selectedFilter == index,
                                onClick = { selectedFilter = index },
                                label = { Text(filters[index], fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = YimlyPink,
                                    selectedLabelColor = Color.White,
                                    containerColor = SurfaceCardDark,
                                    labelColor = TextSecondaryDark
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = selectedFilter == index,
                                    borderColor = if (selectedFilter == index) YimlyPink else SurfaceBorderDark
                                )
                            )
                        }
                    }
                }
            }
        }

        // 2. If Search Query is Empty -> Show Genre Browse Cards
        if (searchQuery.isBlank()) {
            item {
                SectionHeader(title = "Browse All")
            }

            items(genreCards.chunked(2)) { pair ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    pair.forEach { (genreName, brush) ->
                        Card(
                            modifier = Modifier
                                .weight(1f)
                                .height(90.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .border(1.dp, SurfaceBorderDark, RoundedCornerShape(14.dp))
                                .clickable { onQueryChange(genreName.split(" ").first()) }
                                .testTag("genre_card_$genreName"),
                            colors = CardDefaults.cardColors(containerColor = Color.Transparent)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(brush)
                                    .padding(14.dp)
                            ) {
                                Text(
                                    text = genreName,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                            }
                        }
                    }
                }
            }
        } else {
            // 3. Search Results Display
            val showSongs = selectedFilter == 0 || selectedFilter == 1
            val showArtists = selectedFilter == 0 || selectedFilter == 2
            val showAlbums = selectedFilter == 0 || selectedFilter == 3
            val showPlaylists = selectedFilter == 0 || selectedFilter == 4

            val searchPageLoading = fullSearchActive && pagedSearchSongs.loadState.refresh is LoadState.Loading
            val searchPageFailed = fullSearchActive && pagedSearchSongs.loadState.refresh is LoadState.Error
            val hasResults = displayedSongs.isNotEmpty() || searchPageLoading || searchPageFailed ||
                    searchResult.artists.isNotEmpty() ||
                    searchResult.albums.isNotEmpty() ||
                    searchResult.playlists.isNotEmpty() ||
                    searchResult.externalSongs.isNotEmpty()

            if (!hasResults) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            YimlyMicIcon(
                                tint = TextSecondaryDark,
                                modifier = Modifier.size(48.dp)
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = "No results found for \"$searchQuery\"",
                                style = MaterialTheme.typography.titleMedium,
                                color = TextPrimaryDark
                            )
                            Text(
                                text = "Check your spelling or try search terms like artist or album",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondaryDark
                            )
                        }
                    }
                }
            } else {
                // Top result (if available)
                if (selectedFilter == 0 && displayedSongs.isNotEmpty()) {
                    val topSong = displayedSongs.first()
                    item {
                        SectionHeader(title = "Top Result")
                        YimlyCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp)
                                .testTag("top_search_result"),
                            onClick = { onSongClick(topSong, displayedSongs) }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(72.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(SurfaceElevatedDark),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (!topSong.artworkUrl.isNullOrBlank()) {
                                        AsyncImage(
                                            model = topSong.artworkUrl,
                                            contentDescription = topSong.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        YimlyMicIcon(tint = YimlyPink, modifier = Modifier.size(36.dp))
                                    }
                                }
                                Spacer(modifier = Modifier.width(16.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = topSong.title,
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = YimlyPink
                                    )
                                    Text(
                                        text = "Song • ${topSong.artist}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = TextSecondaryDark
                                    )
                                }
                            }
                        }
                    }
                }

                // Matching Songs
                if (showSongs && (displayedSongs.isNotEmpty() || searchPageLoading || searchPageFailed)) {
                    item {
                        SectionHeader(
                            title = if (fullSearchActive) "Songs" else "Songs (${searchResult.songs.size})"
                        )
                    }
                    if (fullSearchActive) {
                        if (searchPageFailed && pagedSearchSongs.itemCount == 0) {
                            item {
                                Text(
                                    text = "Search failed. Tap to retry.",
                                    color = TextSecondaryDark,
                                    modifier = Modifier.fillMaxWidth().clickable { pagedSearchSongs.retry() }.padding(16.dp)
                                )
                            }
                        }
                        items(count = pagedSearchSongs.itemCount, key = { index ->
                            pagedSearchSongs.peek(index)?.id ?: "search-song-$index"
                        }) { index ->
                            val song = pagedSearchSongs[index]
                            if (song != null) {
                                val displaySong = if (favoriteSongIds != null) song.copy(isFavorite = song.id in favoriteSongIds) else song
                                SongItemRow(
                                    song = displaySong,
                                    isPlaying = isPlaying,
                                    isCurrentSong = currentSong?.id == song.id,
                                    onSongClick = { onSongClick(song, displayedSongs) },
                                    onToggleFavorite = { onToggleFavorite(song.id) },
                                    onPlay = { onSongClick(song, displayedSongs) },
                                    onAddToNowPlaying = { onAddToNowPlaying(song) },
                                    onAddToPlaylist = { onAddToPlaylist(song) },
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                                )
                            }
                        }
                        when (pagedSearchSongs.loadState.append) {
                            is LoadState.Loading -> item {
                                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(color = YimlyPink)
                                }
                            }
                            is LoadState.Error -> item {
                                Text(
                                    text = "Couldn't load more songs. Tap to retry.",
                                    color = TextSecondaryDark,
                                    modifier = Modifier.fillMaxWidth().clickable { pagedSearchSongs.retry() }.padding(16.dp)
                                )
                            }
                            else -> Unit
                        }
                        if (pagedSearchSongs.loadState.refresh is LoadState.Loading && pagedSearchSongs.itemCount == 0) {
                            item {
                                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(color = YimlyPink)
                                }
                            }
                        }
                    } else {
                        items(searchResult.songs) { song ->
                            val displaySong = if (favoriteSongIds != null) song.copy(isFavorite = song.id in favoriteSongIds) else song
                            SongItemRow(
                                song = displaySong,
                                isPlaying = isPlaying,
                                isCurrentSong = currentSong?.id == song.id,
                                onSongClick = { onSongClick(song, searchResult.songs) },
                                onToggleFavorite = { onToggleFavorite(song.id) },
                                onPlay = { onSongClick(song, searchResult.songs) },
                                onAddToNowPlaying = { onAddToNowPlaying(song) },
                                onAddToPlaylist = { onAddToPlaylist(song) },
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                            )
                        }
                    }
                }

                // Matching Artists
                if (showArtists && searchResult.artists.isNotEmpty()) {
                    item {
                        SectionHeader(title = "Artists (${searchResult.artists.size})")
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            items(searchResult.artists) { artist ->
                                ArtistAvatarItem(
                                    artist = artist,
                                    onClick = { onArtistClick(artist) }
                                )
                            }
                        }
                    }
                }

                // Matching Albums
                if (showAlbums && searchResult.albums.isNotEmpty()) {
                    item {
                        SectionHeader(title = "Albums (${searchResult.albums.size})")
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(searchResult.albums) { album ->
                                MediaCard(
                                    title = album.title,
                                    subtitle = "${album.artist} • ${album.year ?: ""}",
                                    imageUrl = album.artworkUrl,
                                    onClick = { onAlbumClick(album) },
                                    onPlayClick = { onAlbumClick(album) }
                                )
                            }
                        }
                    }
                }

                // Matching Playlists
                if (showPlaylists && searchResult.playlists.isNotEmpty()) {
                    item {
                        SectionHeader(title = "Playlists (${searchResult.playlists.size})")
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(searchResult.playlists) { playlist ->
                                MediaCard(
                                    title = playlist.name,
                                    subtitle = playlist.description ?: "${playlist.songCount} songs",
                                    imageUrl = playlist.coverUrl,
                                    onClick = { onPlaylistClick(playlist) },
                                    onPlayClick = { onPlaylistClick(playlist) }
                                )
                            }
                        }
                    }
                }

                // External Search Results (Available for Download)
                if (showSongs && searchResult.externalSongs.isNotEmpty()) {
                    item {
                        SectionHeader(title = "Available for Download (${searchResult.externalSongs.size})")
                    }
                    items(searchResult.externalSongs) { externalTrack ->
                        val trackKey = com.example.data.repository.MusicRepository.externalTrackIdentity(externalTrack)
                        ExternalSongItemRow(
                            track = externalTrack,
                            status = downloadStatusMap[trackKey],
                            progress = downloadProgressMap[trackKey],
                            onDownloadClick = { checkAndDownload(externalTrack) },
                            onCancelClick = { onCancelExternalDownload(externalTrack) },
                            onAddToPlaylistClick = { checkAndAddToPlaylist(externalTrack) },
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 3.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ExternalSongItemRow(
    track: ExternalTrack,
    status: String?,
    progress: Int?,
    onDownloadClick: () -> Unit,
    onCancelClick: () -> Unit = {},
    onAddToPlaylistClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isCompleted = status.equals("Completed", ignoreCase = true)
    val isFailed = status?.startsWith("Failed", ignoreCase = true) == true
    val isCancelled = status.equals("Cancelled", ignoreCase = true)
    val isIndexingPending = status.equals("Downloaded (Indexing pending)", ignoreCase = true)
    val isInProgress = status != null && !isCompleted && !isFailed && !isCancelled && !isIndexingPending

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .border(
                width = 1.dp,
                color = SurfaceBorderDark,
                shape = RoundedCornerShape(14.dp)
            )
            .testTag("external_song_item_${track.title}"),
        color = SurfaceCardDark
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Artwork
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(SurfaceElevatedDark),
                contentAlignment = Alignment.Center
            ) {
                if (!track.artworkUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = track.artworkUrl,
                        contentDescription = track.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    YimlyMicIcon(
                        tint = YimlyPink,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            // Track details: Title, Artist, Album, Duration, Status
            Column(
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimaryDark,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = buildString {
                        append(track.artist)
                        if (track.album.isNotBlank()) {
                            append(" • ")
                            append(track.album)
                        }
                        val dur = track.formattedDuration()
                        if (dur != "0:00") {
                            append(" • ")
                            append(dur)
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondaryDark,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (status != null) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = status,
                        style = MaterialTheme.typography.labelSmall,
                        color = when {
                            isCompleted -> Color(0xFF4CAF50)
                            isIndexingPending -> Color(0xFFFF9800)
                            isFailed || isCancelled -> Color(0xFFFF5252)
                            else -> YimlyPink
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Actions: + (Add to Playlist) & Download
            Row(
                verticalAlignment = Alignment.CenterVertically
            ) {
                // + button: opens Add to Playlist dialog immediately
                if (!isInProgress) {
                    IconButton(
                        onClick = onAddToPlaylistClick,
                        modifier = Modifier.testTag("add_to_playlist_external_${track.title}")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "Add to playlist",
                            tint = YimlyPink
                        )
                    }
                }

                // Download / Status button
                when {
                    isCompleted -> {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Downloaded",
                            tint = Color(0xFF4CAF50),
                            modifier = Modifier
                                .padding(8.dp)
                                .size(24.dp)
                                .testTag("download_completed_${track.title}")
                        )
                    }
                    isIndexingPending -> {
                        IconButton(
                            onClick = onDownloadClick,
                            modifier = Modifier.testTag("retry_index_external_${track.title}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Retry indexing",
                                tint = Color(0xFFFF9800)
                            )
                        }
                    }
                    isInProgress -> {
                        IconButton(
                            onClick = onCancelClick,
                            modifier = Modifier.testTag("cancel_download_external_${track.title}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Cancel download",
                                tint = Color(0xFFFF5252)
                            )
                        }
                    }
                    isFailed || isCancelled -> {
                        IconButton(
                            onClick = onDownloadClick,
                            modifier = Modifier.testTag("retry_download_external_${track.title}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Retry download",
                                tint = Color(0xFFFF5252)
                            )
                        }
                    }
                    else -> {
                        IconButton(
                            onClick = onDownloadClick,
                            modifier = Modifier.testTag("download_external_${track.title}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Download,
                                contentDescription = "Download song",
                                tint = YimlyPink
                            )
                        }
                    }
                }
            }
        }
    }
}