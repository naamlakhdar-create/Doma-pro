package com.domapro.iptv

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.domapro.iptv.model.Channel
import com.domapro.iptv.model.M3uParser
import com.domapro.iptv.model.MediaType
import com.domapro.iptv.model.XtreamCredentials
import com.domapro.iptv.model.XtreamCatalog
import com.domapro.iptv.model.XtreamEpisode
import com.domapro.iptv.model.XtreamLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

private val DarkBackground = Color(0xFF101216)
private val Surface = Color(0xFF1A1D23)
private val Accent = Color(0xFFE53935)

class MainActivity : ComponentActivity() {
    private val prefs by lazy { getSharedPreferences("doma_iptv", Context.MODE_PRIVATE) }
    private var exoPlayer: ExoPlayer? = null
    private val httpClient = OkHttpClient()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        exoPlayer = ExoPlayer.Builder(this).build()
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Accent,
                    background = DarkBackground,
                    surface = Surface
                )
            ) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    IptvApp(
                        prefs = prefs,
                        loadPlaylist = ::loadPlaylist,
                        loadXtream = ::loadXtream,
                        loadSeriesEpisodes = ::loadSeriesEpisodes,
                        player = exoPlayer!!
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        exoPlayer?.release()
        exoPlayer = null
        super.onDestroy()
    }

    private suspend fun loadPlaylist(url: String): List<Channel> = withContext(Dispatchers.IO) {
        val response = httpClient.newCall(
            Request.Builder()
                .url(url)
                .header("User-Agent", "Doma-IPTV/1.0")
                .build()
        ).execute()
        response.use {
            if (!it.isSuccessful) throw IllegalStateException("HTTP ${it.code}")
            M3uParser.parse(it.body?.string().orEmpty())
        }
    }

    private suspend fun loadXtream(credentials: XtreamCredentials): XtreamCatalog =
        withContext(Dispatchers.IO) {
            XtreamLoader.loadCatalog(httpClient, credentials)
        }

    private suspend fun loadSeriesEpisodes(
        credentials: XtreamCredentials,
        seriesId: String
    ): List<XtreamEpisode> = withContext(Dispatchers.IO) {
        XtreamLoader.loadSeriesEpisodes(httpClient, credentials, seriesId)
    }
}

@Composable
private fun IptvApp(
    prefs: android.content.SharedPreferences,
    loadPlaylist: suspend (String) -> List<Channel>,
    loadXtream: suspend (XtreamCredentials) -> XtreamCatalog,
    loadSeriesEpisodes: suspend (XtreamCredentials, String) -> List<XtreamEpisode>,
    player: ExoPlayer
) {
    var playlistUrl by remember { mutableStateOf(prefs.getString("playlist_url", "") ?: "") }
    var xtreamUrl by remember { mutableStateOf(prefs.getString("xtream_url", "") ?: "") }
    var xtreamUsername by remember { mutableStateOf(prefs.getString("xtream_username", "") ?: "") }
    var xtreamPassword by remember { mutableStateOf(prefs.getString("xtream_password", "") ?: "") }
    var channels by remember { mutableStateOf(emptyList<Channel>()) }
    var liveChannels by remember { mutableStateOf(emptyList<Channel>()) }
    var movieChannels by remember { mutableStateOf(emptyList<Channel>()) }
    var seriesChannels by remember { mutableStateOf(emptyList<Channel>()) }
    var selectedMedia by remember { mutableStateOf("Live") }
    var search by remember { mutableStateOf("") }
    var selectedGroup by remember { mutableStateOf("All") }
    var selectedChannel by remember { mutableStateOf<Channel?>(null) }
    var selectedSeries by remember { mutableStateOf<Channel?>(null) }
    var seriesEpisodes by remember { mutableStateOf(emptyList<XtreamEpisode>()) }
    var isLoadingEpisodes by remember { mutableStateOf(false) }
    var episodesError by remember { mutableStateOf<String?>(null) }
    var showPlaylistDialog by remember { mutableStateOf(false) }
    var showXtreamDialog by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var favorites by remember {
        mutableStateOf(prefs.getStringSet("favorites", emptySet())?.toSet() ?: emptySet())
    }

    BackHandler(enabled = selectedChannel != null || selectedSeries != null) {
        if (selectedChannel != null) {
            player.stop()
            selectedChannel = null
        } else {
            selectedSeries = null
        }
    }

    LaunchedEffect(playlistUrl) {
        if (playlistUrl.isNotBlank()) {
            isLoading = true
            error = null
            try {
                liveChannels = loadPlaylist(playlistUrl)
                channels = liveChannels
                selectedMedia = "Live"
                if (liveChannels.isEmpty()) error = "No channels found"
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (t: Exception) {
                error = t.message ?: "Unable to load playlist"
            } finally {
                isLoading = false
            }
        }
    }

    LaunchedEffect(xtreamUrl, xtreamUsername, xtreamPassword) {
        if (xtreamUrl.isNotBlank() && xtreamUsername.isNotBlank() && xtreamPassword.isNotBlank()) {
            isLoading = true
            error = null
            try {
                val catalog = loadXtream(
                    XtreamCredentials(xtreamUrl, xtreamUsername, xtreamPassword)
                )
                liveChannels = catalog.live
                movieChannels = catalog.movies
                seriesChannels = catalog.series
                channels = when (selectedMedia) {
                    "Movies" -> catalog.movies
                    "Series" -> catalog.series
                    else -> catalog.live
                }
                if (catalog.live.isEmpty() && catalog.movies.isEmpty() && catalog.series.isEmpty()) {
                    error = "No Xtream content found"
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (t: Exception) {
                error = t.message ?: "Unable to connect to Xtream"
            } finally {
                isLoading = false
            }
        }
    }

    LaunchedEffect(selectedMedia) {
        channels = when (selectedMedia) {
            "Movies" -> movieChannels
            "Series" -> seriesChannels
            else -> liveChannels
        }
        selectedGroup = "All"
    }

    LaunchedEffect(selectedSeries?.seriesId, xtreamUrl, xtreamUsername, xtreamPassword) {
        val seriesId = selectedSeries?.seriesId ?: return@LaunchedEffect
        isLoadingEpisodes = true
        episodesError = null
        try {
            seriesEpisodes = loadSeriesEpisodes(
                XtreamCredentials(xtreamUrl, xtreamUsername, xtreamPassword),
                seriesId
            )
            if (seriesEpisodes.isEmpty()) {
                episodesError = "No episodes found for this series"
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (t: Exception) {
            episodesError = t.message ?: "Unable to load episodes"
        } finally {
            isLoadingEpisodes = false
        }
    }

    fun toggleFavorite(channel: Channel) {
        favorites = if (favorites.contains(channel.id)) {
            favorites - channel.id
        } else {
            favorites + channel.id
        }
        prefs.edit().putStringSet("favorites", favorites).apply()
    }

    fun play(channel: Channel) {
        selectedChannel = channel
        player.setMediaItem(MediaItem.fromUri(channel.url))
        player.prepare()
        player.playWhenReady = true
    }

    val groups = remember(channels) {
        listOf("All", "Favorites") + channels.map { it.group }.distinct().sorted()
    }
    val filtered = remember(channels, search, selectedGroup, favorites) {
        channels.filter { channel ->
            val matchesSearch = search.isBlank() ||
                channel.name.contains(search, ignoreCase = true) ||
                channel.group.contains(search, ignoreCase = true)
            val matchesGroup = when (selectedGroup) {
                "All" -> true
                "Favorites" -> favorites.contains(channel.id)
                else -> channel.group == selectedGroup
            }
            matchesSearch && matchesGroup
        }
    }

    if (selectedChannel != null) {
        PlayerScreen(
            channel = selectedChannel!!,
            player = player,
            isFavorite = favorites.contains(selectedChannel!!.id),
            onFavorite = { toggleFavorite(selectedChannel!!) },
            onBack = {
                player.stop()
                selectedChannel = null
            }
        )
    } else if (selectedSeries != null) {
        SeriesDetailScreen(
            series = selectedSeries!!,
            episodes = seriesEpisodes,
            isLoading = isLoadingEpisodes,
            error = episodesError,
            onBack = { selectedSeries = null },
            onPlayEpisode = { episode ->
                selectedChannel = Channel(
                    name = "${episode.episodeNumber}. ${episode.title}",
                    url = episode.url,
                    logoUrl = episode.imageUrl ?: selectedSeries?.logoUrl,
                    group = "Season ${episode.season}",
                    mediaType = MediaType.SERIES
                )
            }
        )
    } else {
        Scaffold(
            containerColor = DarkBackground,
            floatingActionButton = {
                FloatingActionButton(onClick = { showXtreamDialog = true }) {
                    Text("+", style = MaterialTheme.typography.headlineSmall)
                }
            }
        ) { padding ->
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                Text(
                    "Doma Pro",
                    color = Color.White,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 12.dp)
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(listOf("Live", "Movies", "Series")) { media ->
                        FilterChip(
                            selected = selectedMedia == media,
                            onClick = { selectedMedia = media },
                            label = {
                                Text(
                                    when (media) {
                                        "Live" -> "القنوات"
                                        "Movies" -> "أفلام"
                                        else -> "مسلسلات"
                                    }
                                )
                            }
                        )
                    }
                }
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    leadingIcon = { Icon(Icons.Default.Search, null, tint = Color.Gray) },
                    placeholder = { Text("ابحث عن قناة أو فيلم أو مسلسل") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(groups) { group ->
                        FilterChip(
                            selected = selectedGroup == group,
                            onClick = { selectedGroup = group },
                            label = {
                                Text(
                                    when (group) {
                                        "All" -> "الكل"
                                        "Favorites" -> "المفضلة"
                                        else -> group
                                    }
                                )
                            }
                        )
                    }
                }

                when {
                    isLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = Accent)
                    }
                    error != null -> EmptyState(error!!, onAdd = { showXtreamDialog = true })
                    channels.isEmpty() -> EmptyState("أضف بيانات Xtream أو رابط قائمة M3U", onAdd = { showXtreamDialog = true })
                    filtered.isEmpty() -> EmptyState("لا توجد نتائج مطابقة", onAdd = null)
                    else -> LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp, bottom = 88.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(filtered, key = { it.id }) { channel ->
                            ChannelCard(
                                channel = channel,
                                favorite = favorites.contains(channel.id),
                                onPlay = {
                                    if (channel.mediaType == MediaType.SERIES) {
                                        selectedSeries = channel
                                        seriesEpisodes = emptyList()
                                    } else {
                                        play(channel)
                                    }
                                },
                                onFavorite = { toggleFavorite(channel) }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showPlaylistDialog) {
        PlaylistDialog(
            initialUrl = playlistUrl,
            onDismiss = { showPlaylistDialog = false },
            onSave = { url ->
                playlistUrl = url
                selectedMedia = "Live"
                prefs.edit()
                    .putString("playlist_url", url)
                    .remove("xtream_url")
                    .remove("xtream_username")
                    .remove("xtream_password")
                    .apply()
                xtreamUrl = ""
                xtreamUsername = ""
                xtreamPassword = ""
                movieChannels = emptyList()
                seriesChannels = emptyList()
                showPlaylistDialog = false
            }
        )
    }

    if (showXtreamDialog) {
        XtreamDialog(
            initialUrl = xtreamUrl,
            initialUsername = xtreamUsername,
            initialPassword = xtreamPassword,
            onPlaylist = {
                showXtreamDialog = false
                showPlaylistDialog = true
            },
            onDismiss = { showXtreamDialog = false },
            onSave = { url, username, password ->
                xtreamUrl = url
                xtreamUsername = username
                xtreamPassword = password
                prefs.edit()
                    .putString("xtream_url", url)
                    .putString("xtream_username", username)
                    .putString("xtream_password", password)
                    .remove("playlist_url")
                    .apply()
                playlistUrl = ""
                showXtreamDialog = false
            }
        )
    }
}

@Composable
private fun SeriesDetailScreen(
    series: Channel,
    episodes: List<XtreamEpisode>,
    isLoading: Boolean,
    error: String?,
    onBack: () -> Unit,
    onPlayEpisode: (XtreamEpisode) -> Unit
) {
    var selectedSeason by remember(series.seriesId) { mutableStateOf("All") }
    val seasons = remember(episodes) {
        listOf("All") + episodes.map { it.season }.distinct()
            .sortedBy { it.toIntOrNull() ?: Int.MAX_VALUE }
    }
    val visibleEpisodes = remember(episodes, selectedSeason) {
        if (selectedSeason == "All") episodes else episodes.filter { it.season == selectedSeason }
    }

    Scaffold(containerColor = DarkBackground) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                TextButton(onClick = onBack) { Text("رجوع", color = Color.White) }
                Text(
                    series.name,
                    color = Color.White,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (seasons.size > 1) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(seasons) { season ->
                        FilterChip(
                            selected = selectedSeason == season,
                            onClick = { selectedSeason = season },
                            label = { Text(if (season == "All") "كل المواسم" else "الموسم $season") }
                        )
                    }
                }
            }
            when {
                isLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Accent)
                }
                error != null -> EmptyState(error, onAdd = null)
                else -> LazyColumn(
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(visibleEpisodes, key = { "${it.season}-${it.episodeNumber}-${it.url}" }) { episode ->
                        Surface(
                            color = Surface,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPlayEpisode(episode) }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(10.dp)
                            ) {
                                AsyncImage(
                                    model = episode.imageUrl ?: series.logoUrl,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(width = 112.dp, height = 68.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color(0xFF252932))
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        episode.title,
                                        color = Color.White,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        "S${episode.season} · E${episode.episodeNumber}",
                                        color = Color(0xFF9DA4B0),
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                Text("▶", color = Accent, modifier = Modifier.padding(horizontal = 8.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChannelCard(
    channel: Channel,
    favorite: Boolean,
    onPlay: () -> Unit,
    onFavorite: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Surface,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onPlay)
    ) {
        Column(Modifier.padding(8.dp)) {
            Box {
                AsyncImage(
                    model = channel.logoUrl,
                    contentDescription = null,
                    contentScale = if (channel.mediaType == MediaType.LIVE) {
                        ContentScale.Fit
                    } else {
                        ContentScale.Crop
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(132.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF252932))
                )
                IconButton(
                    onClick = onFavorite,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(2.dp)
                        .background(Color(0x99000000), RoundedCornerShape(50))
                ) {
                    Icon(
                        if (favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        contentDescription = if (favorite) "إزالة من المفضلة" else "إضافة إلى المفضلة",
                        tint = if (favorite) Accent else Color.White
                    )
                }
            }
            Column(Modifier.padding(horizontal = 4.dp, vertical = 8.dp)) {
                Text(
                    channel.name,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    channel.group,
                    color = Color(0xFF9DA4B0),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun PlayerScreen(
    channel: Channel,
    player: ExoPlayer,
    isFavorite: Boolean,
    onFavorite: () -> Unit,
    onBack: () -> Unit
) {
    Scaffold(containerColor = Color.Black) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            AndroidView(
                factory = { context ->
                    PlayerView(context).apply {
                        this.player = player
                        useController = true
                        keepScreenOn = true
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                TextButton(onClick = onBack) { Text("رجوع", color = Color.White) }
                Spacer(Modifier.weight(1f))
                Text(
                    channel.name,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(2f)
                )
                IconButton(onClick = onFavorite) {
                    Icon(
                        if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        contentDescription = null,
                        tint = if (isFavorite) Accent else Color.White
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyState(message: String, onAdd: (() -> Unit)?) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(message, color = Color(0xFFB5BAC4))
            if (onAdd != null) {
                Spacer(Modifier.height(12.dp))
                Button(onClick = onAdd) { Text("إضافة قائمة") }
            }
        }
    }
}

@Composable
private fun PlaylistDialog(
    initialUrl: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var url by remember { mutableStateOf(initialUrl) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("رابط قائمة التشغيل") },
        text = {
            OutlinedTextField(
                value = url,
                onValueChange = { url = it.trim() },
                label = { Text("رابط M3U أو M3U8") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Done
                )
            )
        },
        confirmButton = {
            TextButton(
                enabled = url.startsWith("http://") || url.startsWith("https://"),
                onClick = { onSave(url) }
            ) { Text("تحميل") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}

@Composable
private fun XtreamDialog(
    initialUrl: String,
    initialUsername: String,
    initialPassword: String,
    onPlaylist: () -> Unit,
    onDismiss: () -> Unit,
    onSave: (String, String, String) -> Unit
) {
    var url by remember { mutableStateOf(initialUrl) }
    var username by remember { mutableStateOf(initialUsername) }
    var password by remember { mutableStateOf(initialPassword) }
    val valid = url.startsWith("http://") || url.startsWith("https://")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("إعداد Xtream") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it.trim().trimEnd('/') },
                    label = { Text("رابط الخادم") },
                    placeholder = { Text("http://server:8080") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Next
                    )
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it.trim() },
                    label = { Text("اسم المستخدم") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next)
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("كلمة المرور") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done
                    )
                )
                TextButton(onClick = onPlaylist) {
                    Text("استخدام رابط M3U/M3U8 بدلاً من ذلك")
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid && username.isNotBlank() && password.isNotBlank(),
                onClick = { onSave(url, username, password) }
            ) { Text("اتصال") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}
