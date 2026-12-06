package com.hunter.ownplayer

import android.Manifest
import android.app.PictureInPictureParams
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Toast
import android.util.Rational
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlin.math.abs

private val Bg = Color(0xFF070A12)
private val Panel = Color(0xFF121A29)
private val Panel2 = Color(0xFF1B2638)
private val Accent = Color(0xFFB8F36B)
private val Muted = Color(0xFF91A0B5)

class MainActivity : ComponentActivity() {
    private var songs by mutableStateOf<List<Song>>(emptyList())
    private var videos by mutableStateOf<List<VideoFile>>(emptyList())
    private var controller by mutableStateOf<MediaController?>(null)
    private var currentTitle by mutableStateOf("Choose a song")
    private var playing by mutableStateOf(false)
    private var selectedVideo by mutableStateOf<VideoFile?>(null)
    private lateinit var libraryStore: PlayerLibraryStore
    private var favoriteUris by mutableStateOf<Set<String>>(emptySet())
    private var recentUris by mutableStateOf<List<String>>(emptyList())
    private var playlists by mutableStateOf<Map<String, List<String>>>(emptyMap())
    private var shuffleEnabled by mutableStateOf(false)
    private var repeatMode by mutableIntStateOf(0)
    private var selectedSubtitle: Uri? = null
    private var playerView: PlayerView? = null
    private var screenLocked by mutableStateOf(false)
    private var zoomed by mutableStateOf(false)
    private var trackDialog by mutableStateOf(false)
    private val timerHandler = Handler(Looper.getMainLooper())
    private var sleepTimerRunnable: Runnable? = null
    private val subtitlePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            selectedSubtitle = uri
            attachSubtitle()
        }
    }
    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { scanLibrary() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        libraryStore = PlayerLibraryStore(this)
        refreshLibraryState()
        requestMediaPermissions()
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        future.addListener({ controller = future.get() }, ContextCompat.getMainExecutor(this))
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onBackground = Color.White, onSurface = Color.White)) {
                OwnPlayerScreen(
                    songs, videos, currentTitle, playing, selectedVideo, controller, favoriteUris, recentUris, playlists,
                    shuffleEnabled, repeatMode, screenLocked, zoomed, trackDialog,
                    { requestMediaPermissions(); scanLibrary() }, { playSong(it) }, { playVideo(it) },
                    { togglePlayback() }, { selectedVideo = null; screenLocked = false },
                    { toggleFavorite(it) }, { toggleShuffle() }, { cycleRepeat() }, { startSleepTimer(it) },
                    { showEqualizer() }, { openSubtitlePicker() }, { enterPip() },
                    { createPlaylist(it) }, { name, uri -> addSongToPlaylist(name, uri) },
                    { playUri(it) }, { screenLocked = !screenLocked }, { zoomed = !zoomed; applyZoom() },
                    { trackDialog = true }, { trackDialog = false }, { group, track -> selectAudioTrack(group, track) }
                )
            }
        }
    }

    private fun refreshLibraryState() {
        favoriteUris = libraryStore.favorites()
        recentUris = libraryStore.recent()
        playlists = libraryStore.playlists()
    }

    private fun requestMediaPermissions() {
        val permissions = if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.READ_MEDIA_VIDEO)
            else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        val missing = permissions.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) permissionLauncher.launch(missing.toTypedArray()) else scanLibrary()
    }

    private fun scanLibrary() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED) loadSongs()
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED) loadVideos()
        } else if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) {
            loadSongs(); loadVideos()
        }
    }

    private fun loadSongs() {
        val list = mutableListOf<Song>()
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.DURATION)
        contentResolver.query(collection, projection, MediaStore.Audio.Media.IS_MUSIC + " != 0", null, MediaStore.Audio.Media.TITLE + " ASC")?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID))
                list += Song(id, c.getString(c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)) ?: "Unknown title",
                    c.getString(c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST))?.takeUnless { it == "<unknown>" } ?: "Unknown artist",
                    c.getString(c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)) ?: "Unknown album",
                    c.getLong(c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)), ContentUris.withAppendedId(collection, id))
            }
        }
        songs = list
    }

    private fun loadVideos() {
        val list = mutableListOf<VideoFile>()
        val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.DURATION, MediaStore.Video.Media.SIZE)
        contentResolver.query(collection, projection, null, null, MediaStore.Video.Media.DATE_ADDED + " DESC")?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(c.getColumnIndexOrThrow(MediaStore.Video.Media._ID))
                list += VideoFile(id, c.getString(c.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)) ?: "Video",
                    c.getLong(c.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)), c.getLong(c.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)),
                    ContentUris.withAppendedId(collection, id))
            }
        }
        videos = list
    }

    private fun playSong(song: Song) {
        val c = controller ?: return
        libraryStore.addRecent(song.uri.toString()); refreshLibraryState()
        c.shuffleModeEnabled = shuffleEnabled; c.repeatMode = repeatMode
        c.setMediaItems(songs.map { MediaItem.fromUri(it.uri) }, songs.indexOf(song), libraryStore.lastPosition(song.uri.toString()))
        c.prepare(); c.play()
        currentTitle = song.title; playing = true; selectedVideo = null
    }

    private fun playVideo(video: VideoFile) {
        val c = controller ?: return
        libraryStore.addRecent(video.uri.toString()); refreshLibraryState()
        val startAt = libraryStore.lastPosition(video.uri.toString())
        c.setMediaItem(MediaItem.fromUri(video.uri)); c.prepare(); if (startAt > 0) c.seekTo(startAt); c.play()
        currentTitle = video.name; playing = true; selectedVideo = video
        screenLocked = false; zoomed = false
    }

    private fun playUri(uri: String) {
        val song = songs.firstOrNull { it.uri.toString() == uri }
        if (song != null) playSong(song) else videos.firstOrNull { it.uri.toString() == uri }?.let { playVideo(it) }
    }

    private fun toggleFavorite(uri: String) { libraryStore.toggleFavorite(uri); refreshLibraryState() }
    private fun createPlaylist(name: String) {
        val clean = name.trim()
        if (clean.isBlank()) return
        if (!playlists.containsKey(clean)) libraryStore.savePlaylist(clean, emptyList())
        refreshLibraryState()
    }
    private fun addSongToPlaylist(name: String, selectedVideo: VideoFile?) {
        val uri = controller?.currentMediaItem?.localConfiguration?.uri?.toString()
        if (uri != null) libraryStore.savePlaylist(name, (playlists[name].orEmpty() + uri).distinct())
        refreshLibraryState()
    }
    private fun toggleShuffle() { shuffleEnabled = !shuffleEnabled; controller?.shuffleModeEnabled = shuffleEnabled }
    private fun cycleRepeat() { repeatMode = (repeatMode + 1) % 3; controller?.repeatMode = repeatMode }
    private fun startSleepTimer(minutes: Int) {
        sleepTimerRunnable?.let(timerHandler::removeCallbacks)
        if (minutes > 0) {
            sleepTimerRunnable = Runnable { controller?.pause(); playing = false }
            timerHandler.postDelayed(sleepTimerRunnable!!, minutes * 60_000L)
        }
    }
    private fun showEqualizer() {
        val intent = Intent(android.media.audiofx.AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL)
        intent.putExtra(android.media.audiofx.AudioEffect.EXTRA_PACKAGE_NAME, packageName)
        intent.putExtra(android.media.audiofx.AudioEffect.EXTRA_AUDIO_SESSION, PlaybackService.instance?.audioSessionId() ?: 0)
        try { startActivityForResult(intent, 71) } catch (_: Exception) {
            Toast.makeText(this, "Equalizer is not available on this device", Toast.LENGTH_SHORT).show()
        }
    }
    private fun openSubtitlePicker() { subtitlePicker.launch(arrayOf("text/*", "application/x-subrip", "application/octet-stream")) }
    private fun attachSubtitle() {
        val v = selectedVideo ?: return
        val uri = selectedSubtitle ?: return
        val mime = if (uri.toString().endsWith(".vtt", true)) "text/vtt" else "application/x-subrip"
        val item = MediaItem.Builder().setUri(v.uri).setSubtitleConfigurations(listOf(
            MediaItem.SubtitleConfiguration.Builder(uri).setMimeType(mime).setLanguage("und").setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build()
        )).build()
        controller?.setMediaItem(item); controller?.prepare(); controller?.play()
    }
    private fun enterPip() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && selectedVideo != null) {
            try { enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build()) } catch (_: Exception) {}
        }
    }
    private fun togglePlayback() {
        controller?.let { if (it.isPlaying) it.pause() else it.play(); playing = it.isPlaying }
    }
    private fun applyZoom() {
        playerView?.resizeMode = if (zoomed) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
    }

    private fun selectAudioTrack(groupIndex: Int, trackIndex: Int) {
        val tracks = controller?.currentTracks ?: return
        val audioGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        val group = audioGroups.getOrNull(groupIndex) ?: return
        try {
            controller?.trackSelectionParameters = controller!!.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                .addOverride(TrackSelectionOverride(group.mediaTrackGroup, trackIndex))
                .build()
        } catch (_: Exception) { Toast.makeText(this, "Could not switch audio track", Toast.LENGTH_SHORT).show() }
    }

    override fun onPause() {
        super.onPause()
        val uri = controller?.currentMediaItem?.localConfiguration?.uri?.toString()
        if (!uri.isNullOrBlank()) libraryStore.savePosition(uri, controller?.currentPosition ?: 0L)
    }
    override fun onDestroy() {
        sleepTimerRunnable?.let(timerHandler::removeCallbacks)
        controller?.release()
        super.onDestroy()
    }
}

@Composable
private fun OwnPlayerScreen(
    songs: List<Song>, videos: List<VideoFile>, currentTitle: String, playing: Boolean, selectedVideo: VideoFile?, controller: MediaController?,
    favorites: Set<String>, recentUris: List<String>, playlists: Map<String, List<String>>, shuffleEnabled: Boolean, repeatMode: Int,
    screenLocked: Boolean, zoomed: Boolean, trackDialog: Boolean,
    onRefresh: () -> Unit, onPlay: (Song) -> Unit, onPlayVideo: (VideoFile) -> Unit, onToggle: () -> Unit, onCloseVideo: () -> Unit,
    onFavorite: (String) -> Unit, onShuffle: () -> Unit, onRepeat: () -> Unit, onSleep: (Int) -> Unit, onEqualizer: () -> Unit,
    onSubtitle: () -> Unit, onPip: () -> Unit, onCreatePlaylist: (String) -> Unit, onAddToPlaylist: (String, String) -> Unit,
    onPlayUri: (String) -> Unit, onLock: () -> Unit, onZoom: () -> Unit, onShowTracks: () -> Unit, onHideTracks: () -> Unit,
    onSelectTrack: (Int, Int) -> Unit
) {
    var tab by remember { mutableStateOf("Music") }
    var section by remember { mutableStateOf("Library") }
    var search by remember { mutableStateOf("") }
    var showTools by remember { mutableStateOf(false) }
    var showCreatePlaylist by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }
    var showPlaylistPicker by remember { mutableStateOf(false) }\n    var pendingPlaylistUri by remember { mutableStateOf("") }
    var selectedPlaylist by remember { mutableStateOf<String?>(null) }
    var showTracks by remember { mutableStateOf(false) }
    var showSleep by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(Bg).padding(horizontal = 18.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 22.dp, bottom = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(50.dp).background(Panel2, RoundedCornerShape(17.dp)), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.GraphicEq, null, tint = Accent, modifier = Modifier.size(31.dp))
            }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text("OWN PLAYER", color = Accent, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 3.sp)
                Text("Your sound. Your space.", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
            IconButton(onClick = { showTools = true }) { Icon(Icons.Default.Tune, "Player tools", tint = Color.White) }
            IconButton(onClick = onRefresh) { Icon(Icons.Default.Refresh, "Scan media", tint = Color.White) }
        }
        Row(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(16.dp)).padding(4.dp)) {
            listOf("Music", "Videos").forEach { item ->
                Box(Modifier.weight(1f).background(if (tab == item) Accent else Color.Transparent, RoundedCornerShape(12.dp))
                    .clickable { tab = item; section = "Library" }.padding(vertical = 11.dp), contentAlignment = Alignment.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (item == "Music") Icons.Default.MusicNote else Icons.Default.VideoLibrary, null,
                            tint = if (tab == item) Bg else Muted, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(7.dp)); Text(item, color = if (tab == item) Bg else Color.White, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        if (tab == "Music") {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                listOf("Library", "Favorites", "Recent", "Playlists").forEach { item ->
                    FilterChip(selected = section == item, onClick = { section = item; selectedPlaylist = null }, label = { Text(item, fontSize = 11.sp) })
                }
            }
        }
        OutlinedTextField(value = search, onValueChange = { search = it }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            placeholder = { Text("Search your media", color = Muted) }, leadingIcon = { Icon(Icons.Default.Search, null, tint = Muted) },
            singleLine = true, shape = RoundedCornerShape(15.dp), colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Accent, unfocusedBorderColor = Panel, focusedTextColor = Color.White, unfocusedTextColor = Color.White))
        Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (tab == "Music") (selectedPlaylist ?: section).uppercase() else "VIDEO LIBRARY", color = Muted, fontSize = 10.sp, letterSpacing = 2.sp)
                Text(if (tab == "Music") {
                    when (section) { "Favorites" -> "${favorites.size} favorites"; "Recent" -> "${recentUris.size} recently played"; "Playlists" -> "${playlists.size} playlists"; else -> "${songs.size} tracks" }
                } else "${videos.size} videos", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
            }
            if (tab == "Music" && section == "Playlists" && selectedPlaylist == null) {
                FilledTonalButton(onClick = { showCreatePlaylist = true }) { Icon(Icons.Default.Add, null); Text("New") }
            }
        }

        if (tab == "Music") {
            if (section == "Library") Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = shuffleEnabled, onClick = onShuffle, label = { Text("Shuffle") }, leadingIcon = { Icon(Icons.Default.Shuffle, null) })
                FilterChip(selected = repeatMode != 0, onClick = onRepeat, label = { Text(when (repeatMode) { 1 -> "Repeat all"; 2 -> "Repeat one"; else -> "Repeat off" }) }, leadingIcon = { Icon(Icons.Default.Repeat, null) })
            }
            val allSongs = when {
                selectedPlaylist != null -> (playlists[selectedPlaylist] ?: emptyList()).mapNotNull { uri -> songs.firstOrNull { it.uri.toString() == uri } }
                section == "Favorites" -> songs.filter { favorites.contains(it.uri.toString()) }
                section == "Recent" -> recentUris.mapNotNull { uri -> songs.firstOrNull { it.uri.toString() == uri } }
                else -> songs
            }
            if (section == "Playlists" && selectedPlaylist == null) {
                if (playlists.isEmpty()) EmptyLibrary("No playlists yet", "Create a playlist to organize your music.", Icons.Default.QueueMusic)
                else LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 12.dp)) {
                    items(playlists.keys.toList(), key = { it }) { name ->
                        Row(Modifier.fillMaxWidth().clickable { selectedPlaylist = name }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            MediaTile(Icons.Default.QueueMusic); Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Text(name, color = Color.White, fontWeight = FontWeight.SemiBold)
                                Text("${playlists[name]?.size ?: 0} tracks", color = Muted, fontSize = 12.sp)
                            }; Icon(Icons.Default.ChevronRight, null, tint = Muted)
                        }
                    }
                }
            } else {
                val filtered = allSongs.filter { it.title.contains(search, true) || it.artist.contains(search, true) }
                if (filtered.isEmpty()) EmptyLibrary("Nothing here yet", "Your music will appear here after scanning.", Icons.Default.MusicNote)
                else LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 12.dp)) {
                    items(filtered, key = { it.id }) { song ->
                        Row(Modifier.fillMaxWidth().clickable { onPlay(song) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            MediaTile(Icons.Default.MusicNote)
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Text(song.title, color = Color.White, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(song.artist, color = Muted, fontSize = 12.sp, maxLines = 1)
                            }
                            IconButton(onClick = { onFavorite(song.uri.toString()) }) { Icon(if (favorites.contains(song.uri.toString())) Icons.Default.Favorite else Icons.Default.FavoriteBorder, null, tint = if (favorites.contains(song.uri.toString())) Accent else Muted) }
                            if (section == "Library" || section == "Favorites" || section == "Recent" || section == "Playlists") IconButton(onClick = { pendingPlaylistUri = song.uri.toString(); showPlaylistPicker = true }) { Icon(Icons.Default.PlaylistAdd, "Add to playlist", tint = Accent) }
                            Text(formatDuration(song.duration), color = Muted, fontSize = 11.sp)
                        }
                    }
                }
            }
        } else {
            val filtered = videos.filter { it.name.contains(search, true) }
            if (filtered.isEmpty()) EmptyLibrary("No videos found", "Videos saved on your phone will appear here.", Icons.Default.VideoLibrary)
            else LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 12.dp)) {
                items(filtered, key = { it.id }) { video ->
                    Row(Modifier.fillMaxWidth().clickable { onPlayVideo(video) }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        MediaTile(Icons.Default.PlayArrow)
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(video.name, color = Color.White, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${formatDuration(video.duration)} • ${formatSize(video.size)}", color = Muted, fontSize = 12.sp)
                        }
                        Icon(Icons.Default.ChevronRight, null, tint = Muted)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 14.dp).background(Panel, RoundedCornerShape(18.dp))
            .clickable { onToggle() }.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
            MediaTile(Icons.Default.GraphicEq)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(currentTitle, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("NOW PLAYING", color = Muted, fontSize = 9.sp, letterSpacing = 1.5.sp)
            }
            Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, null, tint = Accent)
        }
    }

    if (showCreatePlaylist) AlertDialog(onDismissRequest = { showCreatePlaylist = false }, title = { Text("Create playlist") },
        text = { OutlinedTextField(value = newPlaylistName, onValueChange = { newPlaylistName = it }, label = { Text("Playlist name") }, singleLine = true) },
        confirmButton = { TextButton(onClick = { onCreatePlaylist(newPlaylistName); newPlaylistName = ""; showCreatePlaylist = false }) { Text("Create") } },
        dismissButton = { TextButton(onClick = { showCreatePlaylist = false }) { Text("Cancel") } })
    if (showPlaylistPicker) AlertDialog(onDismissRequest = { showPlaylistPicker = false }, title = { Text("Add current track to playlist") },
        text = { Column { playlists.keys.forEach { name -> TextButton(onClick = { onAddToPlaylist(name, pendingPlaylistUri); showPlaylistPicker = false }) { Text(name) } } } },
        confirmButton = { TextButton(onClick = { showPlaylistPicker = false }) { Text("Close") } })
    if (showTools) AlertDialog(onDismissRequest = { showTools = false }, title = { Text("Premium tools") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Sleep timer", color = Accent)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) { listOf(15, 30, 45, 60).forEach { m -> OutlinedButton(onClick = { onSleep(m); showTools = false }) { Text("${m}m") } } }
            OutlinedButton(onClick = { onEqualizer(); showTools = false }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Equalizer, null); Spacer(Modifier.width(8.dp)); Text("System Equalizer") }
            Text("Background playback • Resume position • Offline library", color = Muted, fontSize = 12.sp)
        } }, confirmButton = { TextButton(onClick = { onSleep(0); showTools = false }) { Text("Cancel timer") } })

    if (selectedVideo != null) {
        androidx.compose.ui.window.Dialog(onDismissRequest = onCloseVideo, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
            Column(Modifier.fillMaxSize().background(Color.Black)) {
                Row(Modifier.fillMaxWidth().background(Bg).padding(horizontal = 5.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onCloseVideo) { Icon(Icons.Default.ArrowBack, "Close video", tint = Color.White) }
                    Text(selectedVideo.name, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    IconButton(onClick = onSubtitle) { Icon(Icons.Default.Subtitles, "Load subtitle", tint = Accent) }
                    IconButton(onClick = onShowTracks) { Icon(Icons.Default.Audiotrack, "Audio tracks", tint = Accent) }
                    IconButton(onClick = onZoom) { Icon(Icons.Default.AspectRatio, if (zoomed) "Fit video" else "Zoom video", tint = Accent) }
                    IconButton(onClick = onLock) { Icon(if (screenLocked) Icons.Default.Lock else Icons.Default.LockOpen, "Screen lock", tint = Accent) }
                    IconButton(onClick = onPip) { Icon(Icons.Default.PictureInPictureAlt, "Picture in picture", tint = Accent) }
                }
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    AndroidView(factory = { context ->
                        PlayerView(context).apply {
                            player = controller
                            useController = true
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                            playerView = this
                            val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                            var downX = 0f; var downY = 0f; var startPosition = 0L
                            var startVolume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                            var startBrightness = (context as? android.app.Activity)?.window?.attributes?.screenBrightness ?: -1f
                            var scaling = false
                            val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                                override fun onScale(detector: ScaleGestureDetector): Boolean {
                                    if (detector.scaleFactor > 1.04f) resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                    else if (detector.scaleFactor < 0.96f) resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                                    return true
                                }
                            })
                            setOnTouchListener { view, event ->
                                if (screenLocked) return@setOnTouchListener true
                                scaleDetector.onTouchEvent(event)
                                when (event.actionMasked) {
                                    MotionEvent.ACTION_DOWN -> {
                                        downX = event.x; downY = event.y; startPosition = controller?.currentPosition ?: 0L
                                        startVolume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                                        startBrightness = (context as? android.app.Activity)?.window?.attributes?.screenBrightness ?: -1f
                                        scaling = scaleDetector.isInProgress
                                        true
                                    }
                                    MotionEvent.ACTION_MOVE -> {
                                        if (scaleDetector.isInProgress || scaling) return@setOnTouchListener true
                                        val dx = event.x - downX; val dy = event.y - downY
                                        if (abs(dx) > abs(dy) && abs(dx) > 34f) {
                                            val duration = controller?.duration?.takeIf { it > 0 } ?: 0L
                                            if (duration > 0) controller?.seekTo((startPosition + ((dx / view.width) * duration.toFloat()).toLong()).coerceIn(0L, duration))
                                        } else if (abs(dy) > 34f) {
                                            if (downX < view.width / 2f) {
                                                val activity = context as? android.app.Activity
                                                activity?.window?.let { window ->
                                                    val params = window.attributes
                                                    params.screenBrightness = (1f - dy / view.height).coerceIn(0.05f, 1f)
                                                    window.attributes = params
                                                }
                                            } else {
                                                val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                                audio.setStreamVolume(AudioManager.STREAM_MUSIC, (startVolume - dy / view.height * max).toInt().coerceIn(0, max), 0)
                                            }
                                        }
                                        true
                                    }
                                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> false
                                    else -> true
                                }
                            }
                        }
                    }, update = { it.player = controller }, modifier = Modifier.fillMaxSize())
                    if (screenLocked) Box(Modifier.fillMaxSize().background(Color(0x55000000)).clickable { onLock() }, contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Default.Lock, null, tint = Accent, modifier = Modifier.size(42.dp))
                            Text("Screen locked • Tap to unlock", color = Color.White)
                        }
                    }
                }
                Text("Swipe ← → to seek  •  Left side: brightness  •  Right side: volume  •  Pinch: zoom", color = Muted, fontSize = 10.sp,
                    modifier = Modifier.fillMaxWidth().background(Bg).padding(8.dp))
            }
        }
    }
    if (trackDialog) {
        val audioGroups = controller?.currentTracks?.groups?.filter { it.type == C.TRACK_TYPE_AUDIO }.orEmpty()
        AlertDialog(onDismissRequest = onHideTracks, title = { Text("Audio tracks") },
            text = { if (audioGroups.isEmpty()) Text("No alternate audio tracks are available in this video.") else Column {
                audioGroups.forEachIndexed { groupIndex, group ->
                    repeat(group.length) { trackIndex ->
                        val format = group.getTrackFormat(trackIndex)
                        val label = format.label ?: format.language ?: "Audio ${trackIndex + 1}"
                        TextButton(onClick = { onSelectTrack(groupIndex, trackIndex); onHideTracks() }) {
                            Text("${if (group.isTrackSelected(trackIndex)) "✓ " else ""}$label")
                        }
                    }
                }
            } }, confirmButton = { TextButton(onClick = onHideTracks) { Text("Done") } })
    }
}

@Composable
private fun MediaTile(icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Box(Modifier.size(48.dp).background(Panel2, RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = Accent, modifier = Modifier.size(23.dp))
    }
}
@Composable
private fun EmptyLibrary(title: String, message: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Box(Modifier.fillMaxWidth().height(260.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, tint = Accent, modifier = Modifier.size(52.dp))
            Spacer(Modifier.height(12.dp)); Text(title, color = Color.White, fontWeight = FontWeight.SemiBold)
            Text(message, color = Muted, fontSize = 12.sp)
        }
    }
}
private fun formatDuration(ms: Long): String { val s = ms / 1000; return "%d:%02d".format(s / 60, s % 60) }
private fun formatSize(bytes: Long): String = if (bytes < 1024L * 1024L) "${bytes / 1024} KB" else "%.1f MB".format(bytes / (1024.0 * 1024.0))
