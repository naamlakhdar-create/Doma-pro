package com.domapro.iptv

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.domapro.iptv.model.Channel
import com.domapro.iptv.model.M3uParser
import com.domapro.iptv.model.XtreamCredentials
import com.domapro.iptv.model.XtreamCatalog
import com.domapro.iptv.model.XtreamLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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
                IptvApp(
                    prefs = prefs,
                    loadPlaylist = ::loadPlaylist,
                    loadXtream = ::loadXtream,
                    player = exoPlayer!!
                )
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
}

@Composable
private fun IptvApp(
    prefs: android.content.SharedPreferences,
    loadPlaylist: suspend (String) -> List<Channel>,
    loadXtream: suspend (XtreamCredentials) -> XtreamCatalog,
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
    var showPlaylistDialog by remember { mutableStateOf(false) }
    var showXtreamDialog by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var favorites by remember {
        mutableStateOf(prefs.getStringSet("favorites", emptySet())?.toSet() ?: emptySet())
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
            } catch (t: Throwable) {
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
            } catch (t: Throwable) {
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
                                        "Live" -> "Channels"
                                        "Movies" -> "Movies"
                                        else -> "Series"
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
                    placeholder = { Text("Search channels") },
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
                            label = { Text(group) }
                        )
                    }
                }

                when {
                    isLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = Accent)
                    }
                    error != null -> EmptyState(error!!, onAdd = { showXtreamDialog = true })
                    channels.isEmpty() -> EmptyState("Add Xtream details or an M3U/M3U8 playlist", onAdd = { showXtreamDialog = true })
                    filtered.isEmpty() -> EmptyState("No matching channels", onAdd = null)
                    else -> LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp, bottom = 88.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(filtered, key = { it.id }) { channel ->
                            ChannelRow(
                                channel = channel,
                                favorite = favorites.contains(channel.id),
                                onPlay = { play(channel) },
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
                prefs.edit().putString("playlist_url", url).apply()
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
private fun ChannelRow(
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
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(10.dp)
        ) {
            AsyncImage(
                model = channel.logoUrl,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF252932))
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    channel.name,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(channel.group, color = Color(0xFF9DA4B0), style = MaterialTheme.typography.bodySmall)
            }
            IconButton(onClick = onFavorite) {
                Icon(
                    if (favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    contentDescription = if (favorite) "Remove favorite" else "Add favorite",
                    tint = if (favorite) Accent else Color(0xFF9DA4B0)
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
                TextButton(onClick = onBack) { Text("Back", color = Color.White) }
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
                Button(onClick = onAdd) { Text("Add playlist") }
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
        title = { Text("Playlist URL") },
        text = {
            OutlinedTextField(
                value = url,
                onValueChange = { url = it.trim() },
                label = { Text("http://.../playlist.m3u") },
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
            ) { Text("Load") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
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
        title = { Text("Xtream connection") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it.trim().trimEnd('/') },
                    label = { Text("Server URL") },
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
                    label = { Text("Username") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next)
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done
                    )
                )
                TextButton(onClick = onPlaylist) {
                    Text("Use M3U/M3U8 URL instead")
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid && username.isNotBlank() && password.isNotBlank(),
                onClick = { onSave(url, username, password) }
            ) { Text("Connect") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
