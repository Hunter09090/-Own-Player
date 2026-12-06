package com.hunter.ownplayer

import android.Manifest
import android.content.ComponentName
import android.content.ContentUris
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.app.PictureInPictureParams
import android.util.Rational
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.media3.common.MediaItem
import androidx.media3.common.C
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import android.view.ViewGroup

private val Bg = Color(0xFF090B10)
private val Panel = Color(0xFF151923)
private val Accent = Color(0xFFB7F36B)
private val Muted = Color(0xFF8D95A5)

class MainActivity : ComponentActivity() {
    private var songs by mutableStateOf<List<Song>>(emptyList())
    private var videos by mutableStateOf<List<VideoFile>>(emptyList())
    private var controller by mutableStateOf<MediaController?>(null)
    private var currentTitle by mutableStateOf("Choose a song")
    private var playing by mutableStateOf(false)
    private var selectedVideo by mutableStateOf<VideoFile?>(null)
    private lateinit var libraryStore: PlayerLibraryStore
    private var favoriteUris by mutableStateOf<Set<String>>(emptySet())
    private var shuffleEnabled by mutableStateOf(false)
    private var repeatMode by mutableIntStateOf(0)
    private val timerHandler = Handler(Looper.getMainLooper())
    private var sleepTimerRunnable: Runnable? = null
    private var sleepTimerMinutes by mutableIntStateOf(0)
    private var subtitleUri: Uri? = null
    private val subtitlePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }; subtitleUri = uri; playSelectedVideoWithSubtitle() }
    }

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        scanLibrary()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        libraryStore = PlayerLibraryStore(this)
        favoriteUris = libraryStore.favorites()
        requestMediaPermissions()
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        future.addListener({ controller = future.get() }, ContextCompat.getMainExecutor(this))
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onBackground = Color.White, onSurface = Color.White)) {
                OwnPlayerScreen(songs, videos, currentTitle, playing, selectedVideo, controller, favoriteUris, shuffleEnabled, repeatMode,
                    { requestMediaPermissions(); scanLibrary() }, { playSong(it) }, { playVideo(it) },
                    { togglePlayback() }, { selectedVideo = null }, { toggleFavorite(it) }, { toggleShuffle() }, { cycleRepeat() },
                    { startSleepTimer(it) }, { showEqualizer() }, { openSubtitlePicker() }, { enterPip() })
            }
        }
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
                    c.getLong(c.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)),
                    c.getLong(c.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)), ContentUris.withAppendedId(collection, id))
            }
        }
        videos = list
    }

    private fun playSong(song: Song) {
        val c = controller ?: return
        libraryStore.addRecent(song.uri.toString())
        c.shuffleModeEnabled = shuffleEnabled
        c.repeatMode = repeatMode
        c.setMediaItems(songs.map { MediaItem.fromUri(it.uri) }, songs.indexOf(song), libraryStore.lastPosition(song.uri.toString()))
        c.prepare(); c.play()
        currentTitle = song.title; playing = true
    }

    private fun playVideo(video: VideoFile) {
        val c = controller ?: return
        libraryStore.addRecent(video.uri.toString())
        val startAt = libraryStore.lastPosition(video.uri.toString())
        c.setMediaItem(MediaItem.fromUri(video.uri)); c.prepare(); if (startAt > 0) c.seekTo(startAt); c.play()
        currentTitle = video.name; playing = true; selectedVideo = video
    }

    private fun toggleFavorite(uri: String) { favoriteUris = if (libraryStore.toggleFavorite(uri)) libraryStore.favorites() else libraryStore.favorites() }
    private fun toggleShuffle() { shuffleEnabled = !shuffleEnabled; controller?.shuffleModeEnabled = shuffleEnabled }
    private fun cycleRepeat() { repeatMode = (repeatMode + 1) % 3; controller?.repeatMode = repeatMode }
    private fun startSleepTimer(minutes: Int) {
        sleepTimerRunnable?.let(timerHandler::removeCallbacks)
        sleepTimerMinutes = minutes
        if (minutes > 0) {
            val task = Runnable { controller?.pause(); playing = false; sleepTimerMinutes = 0 }
            sleepTimerRunnable = task
            timerHandler.postDelayed(task, minutes * 60_000L)
        }
    }
    private fun showEqualizer() { equalizerVisible = true }
    private var equalizerVisible by mutableStateOf(false)
    private fun openSubtitlePicker() { subtitlePicker.launch(arrayOf("text/*", "application/x-subrip", "application/octet-stream")) }
    private fun playSelectedVideoWithSubtitle() {
        val v = selectedVideo ?: return
        val uri = subtitleUri ?: return
        val mime = if (uri.toString().endsWith(".vtt", true)) "text/vtt" else "application/subrip"
        val item = MediaItem.Builder().setUri(v.uri).setSubtitleConfigurations(listOf(
            MediaItem.SubtitleConfiguration.Builder(uri).setMimeType(mime).setLanguage("und").setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build()
        )).build()
        controller?.setMediaItem(item); controller?.prepare(); controller?.play()
    }
    private fun enterPip() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && selectedVideo != null) {
            try { enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build()) } catch (_: Exception) { }
        }
    }
    private fun togglePlayback() {
        controller?.let { if (it.isPlaying) it.pause() else it.play(); playing = it.isPlaying }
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
    favorites: Set<String>, shuffleEnabled: Boolean, repeatMode: Int,
    onRefresh: () -> Unit, onPlay: (Song) -> Unit, onPlayVideo: (VideoFile) -> Unit, onToggle: () -> Unit, onCloseVideo: () -> Unit,
    onFavorite: (String) -> Unit, onShuffle: () -> Unit, onRepeat: () -> Unit, onSleepTimer: (Int) -> Unit,
    onEqualizer: () -> Unit, onSubtitle: () -> Unit, onPip: () -> Unit
) {
    var tab by remember { mutableStateOf("Music") }
    var search by remember { mutableStateOf("") }
    var showTools by remember { mutableStateOf(false) }
    var showSleep by remember { mutableStateOf(false) }
    var showEqualizerDialog by remember { mutableStateOf(false) }
    var bass by remember { mutableFloatStateOf(0.35f) }
    var eqEnabled by remember { mutableStateOf(true) }
    Column(Modifier.fillMaxSize().background(Bg).padding(horizontal = 18.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 25.dp, bottom = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(46.dp).background(Accent, RoundedCornerShape(15.dp)), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.PlayCircle, null, tint = Bg, modifier = Modifier.size(30.dp))
            }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text("OWN PLAYER", color = Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                Text("Music • Video • Offline", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            }
            IconButton(onClick = { showTools = true }) { Icon(Icons.Default.Tune, "Player tools", tint = Color.White) }
            IconButton(onClick = onRefresh) { Icon(Icons.Default.Refresh, "Scan media", tint = Color.White) }
        }
        Row(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(16.dp)).padding(4.dp)) {
            listOf("Music", "Videos").forEach { item ->
                Box(Modifier.weight(1f).background(if (tab == item) Accent else Color.Transparent, RoundedCornerShape(12.dp))
                    .clickable { tab = item }.padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (item == "Music") Icons.Default.MusicNote else Icons.Default.VideoLibrary, null,
                            tint = if (tab == item) Bg else Muted, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(7.dp))
                        Text(item, color = if (tab == item) Bg else Color.White, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        OutlinedTextField(value = search, onValueChange = { search = it }, modifier = Modifier.fillMaxWidth().padding(top = 15.dp),
            placeholder = { Text(if (tab == "Music") "Search songs or artists" else "Search videos", color = Muted) },
            leadingIcon = { Icon(Icons.Default.Search, null, tint = Muted) }, singleLine = true,
            shape = RoundedCornerShape(15.dp), colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Accent, unfocusedBorderColor = Panel, focusedTextColor = Color.White, unfocusedTextColor = Color.White))
        Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (tab == "Music") "YOUR MUSIC LIBRARY" else "YOUR VIDEO LIBRARY", color = Muted, fontSize = 10.sp, letterSpacing = 2.sp)
                Text(if (tab == "Music") "${songs.size} tracks" else "${videos.size} videos", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
            }
        }
        if (tab == "Music") {
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = shuffleEnabled, onClick = onShuffle, label = { Text("Shuffle") }, leadingIcon = { Icon(Icons.Default.Shuffle, null) })
                FilterChip(selected = repeatMode != 0, onClick = onRepeat, label = { Text(when (repeatMode) { 1 -> "Repeat all"; 2 -> "Repeat one"; else -> "Repeat off" }) }, leadingIcon = { Icon(Icons.Default.Repeat, null) })
            }
            val filtered = songs.filter { it.title.contains(search, true) || it.artist.contains(search, true) }
            if (filtered.isEmpty()) EmptyLibrary("No music found", "Add audio files to your phone and scan again.", Icons.Default.MusicNote)
            else LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 12.dp)) {
                items(filtered, key = { it.id }) { song ->
                    Row(Modifier.fillMaxWidth().clickable { onPlay(song) }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        MediaTile(Icons.Default.MusicNote)
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(song.title, color = Color.White, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(song.artist, color = Muted, fontSize = 12.sp, maxLines = 1)
                        }
                        IconButton(onClick = { onFavorite(song.uri.toString()) }) { Icon(if (favorites.contains(song.uri.toString())) Icons.Default.Favorite else Icons.Default.FavoriteBorder, null, tint = if (favorites.contains(song.uri.toString())) Accent else Muted) }
                        Text(formatDuration(song.duration), color = Muted, fontSize = 11.sp)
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
                        Icon(Icons.Default.MoreVert, null, tint = Muted)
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
    if (showTools) AlertDialog(onDismissRequest = { showTools = false }, title = { Text("Premium player tools") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Sleep timer", color = Accent); Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf(15, 30, 45, 60).forEach { m -> OutlinedButton(onClick = { onSleepTimer(m); showTools = false }) { Text("${m}m") } } }
            OutlinedButton(onClick = { showEqualizerDialog = true; showTools = false }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Equalizer, null); Spacer(Modifier.width(8.dp)); Text("Equalizer & Bass Boost") }
            Text("Background playback is handled by the media session service.", color = Muted, fontSize = 12.sp)
        } }, confirmButton = { TextButton(onClick = { onSleepTimer(0); showTools = false }) { Text("Cancel timer") } })
    if (showEqualizerDialog) AlertDialog(onDismissRequest = { showEqualizerDialog = false }, title = { Text("Equalizer & Bass Boost") },
        text = { Column {
            Row(verticalAlignment = Alignment.CenterVertically) { Text("Equalizer", modifier = Modifier.weight(1f)); Switch(eqEnabled, { eqEnabled = it; PlaybackService.instance?.setEqualizerEnabled(it) }) }
            Text("Bass boost", color = Accent); Slider(value = bass, onValueChange = { bass = it; PlaybackService.instance?.setBassStrength((it * 1000).toInt()) })
            Text("Adjustments apply to supported audio output devices.", color = Muted, fontSize = 11.sp)
        } }, confirmButton = { TextButton(onClick = { showEqualizerDialog = false }) { Text("Done") } })
    if (selectedVideo != null) {
        androidx.compose.ui.window.Dialog(onDismissRequest = onCloseVideo, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
            Column(Modifier.fillMaxSize().background(Color.Black)) {
                Row(Modifier.fillMaxWidth().background(Bg).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onCloseVideo) { Icon(Icons.Default.ArrowBack, "Close video", tint = Color.White) }
                    Text(selectedVideo.name, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    IconButton(onClick = onSubtitle) { Icon(Icons.Default.Subtitles, "Load subtitle", tint = Accent) }
                    IconButton(onClick = onPip) { Icon(Icons.Default.PictureInPictureAlt, "Picture in picture", tint = Accent) }
                }
                AndroidView(factory = { context ->
                    PlayerView(context).apply {
                        player = controller
                        useController = true
                        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    }
                }, modifier = Modifier.fillMaxWidth().weight(1f))
            }
        }
    }
}

@Composable
private fun MediaTile(icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Box(Modifier.size(48.dp).background(Color(0xFF222A37), RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = Accent, modifier = Modifier.size(23.dp))
    }
}
@Composable
private fun EmptyLibrary(title: String, message: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Box(Modifier.fillMaxWidth().height(300.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, tint = Accent, modifier = Modifier.size(52.dp))
            Spacer(Modifier.height(12.dp))
            Text(title, color = Color.White, fontWeight = FontWeight.SemiBold)
            Text(message, color = Muted, fontSize = 12.sp)
        }
    }
}
private fun formatDuration(ms: Long): String { val s = ms / 1000; return "%d:%02d".format(s / 60, s % 60) }
private fun formatSize(bytes: Long): String = if (bytes < 1024L * 1024L) "${bytes / 1024} KB" else "%.1f MB".format(bytes / (1024.0 * 1024.0))
