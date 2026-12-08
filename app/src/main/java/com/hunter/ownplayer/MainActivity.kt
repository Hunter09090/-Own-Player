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
import android.content.pm.ActivityInfo
import androidx.fragment.app.FragmentActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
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

class MainActivity : FragmentActivity() {
    private var songs by mutableStateOf<List<Song>>(emptyList())
    private var videos by mutableStateOf<List<VideoFile>>(emptyList())
    private var pictures by mutableStateOf<List<PictureFile>>(emptyList())
    private var controller by mutableStateOf<MediaController?>(null)
    private var controllerConnecting = false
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
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onBackground = Color.White, onSurface = Color.White)) {
                OwnPlayerScreen(
                    songs, videos, pictures, currentTitle, playing, selectedVideo, controller, favoriteUris, recentUris, playlists,
                    shuffleEnabled, repeatMode, screenLocked, zoomed, trackDialog,
                    { requestMediaPermissions(); scanLibrary() }, { playSong(it) }, { playVideo(it) },
                    { togglePlayback() }, { selectedVideo = null; screenLocked = false; requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED },
                    { toggleFavorite(it) }, { toggleShuffle() }, { cycleRepeat() }, { startSleepTimer(it) },
                    { showEqualizer() }, { openSubtitlePicker() }, { enterPip() },
                    { createPlaylist(it) }, { name, uri -> addSongToPlaylist(name, uri) },
                    { playUri(it) }, { screenLocked = !screenLocked }, { zoomed = !zoomed },
                    { trackDialog = true }, { trackDialog = false }, { group, track -> selectAudioTrack(group, track) }, { applyVideoOrientation(it) }
                )
            }
        }
        // Start permission UI only after the activity content has been installed.
        window.decorView.post { if (!isFinishing && !isDestroyed) requestMediaPermissions() }
    }

    private fun applyVideoOrientation(value: String) {
        // Orientation is a video-player preference; never rotate the library screen.
        if (selectedVideo == null) return
        requestedOrientation = when (value) {
            "Portrait" -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            "Landscape" -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            "Auto rotate" -> ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    private fun refreshLibraryState() {
        favoriteUris = libraryStore.favorites()
        recentUris = libraryStore.recent()
        playlists = libraryStore.playlists()
    }

    private fun requestMediaPermissions() {
        val permissions = if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_IMAGES)
            else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        val missing = permissions.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) permissionLauncher.launch(missing.toTypedArray()) else scanLibrary()
    }

    private fun scanLibrary() {
        // Media providers and permission state can differ between Android builds.
        // A scan failure must not terminate the launcher activity.
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED) loadSongs()
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED) loadVideos()
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED) loadPictures()
            } else if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) {
                loadSongs(); loadVideos(); loadPictures()
            }
        } catch (error: SecurityException) {
            android.util.Log.w("OwnPlayer", "Media scan permission was unavailable", error)
            Toast.makeText(this, "Media access was not granted. You can allow it in app settings.", Toast.LENGTH_LONG).show()
        } catch (error: Exception) {
            android.util.Log.e("OwnPlayer", "Media library scan failed", error)
            Toast.makeText(this, "Could not scan media on this device.", Toast.LENGTH_LONG).show()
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

    private fun loadPictures() {
        val list = mutableListOf<PictureFile>()
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT,
            MediaStore.Images.Media.MIME_TYPE,
            MediaStore.Images.Media.DATE_ADDED
        )
        contentResolver.query(collection, projection, null, null, MediaStore.Images.Media.DATE_ADDED + " DESC")?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(c.getColumnIndexOrThrow(MediaStore.Images.Media._ID))
                val folder = c.getString(c.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_DISPLAY_NAME))
                    ?.takeIf { it.isNotBlank() } ?: "Other"
                list += PictureFile(
                    id,
                    c.getString(c.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)) ?: "Image",
                    c.getLong(c.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)),
                    ContentUris.withAppendedId(collection, id),
                    folder,
                    c.getInt(c.getColumnIndexOrThrow(MediaStore.Images.Media.WIDTH)),
                    c.getInt(c.getColumnIndexOrThrow(MediaStore.Images.Media.HEIGHT)),
                    c.getString(c.getColumnIndexOrThrow(MediaStore.Images.Media.MIME_TYPE)) ?: "",
                    c.getLong(c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED))
                )
            }
        }
        pictures = list
    }

    private fun ensureController(onReady: (MediaController) -> Unit) {
        controller?.let { onReady(it); return }
        if (controllerConnecting) return
        controllerConnecting = true
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        future.addListener({
            controllerConnecting = false
            try {
                val connected = future.get()
                controller = connected
                onReady(connected)
            } catch (error: Exception) {
                android.util.Log.e("OwnPlayer", "Media service connection failed", error)
                Toast.makeText(this, "Player service could not start. Please try again.", Toast.LENGTH_LONG).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun playSong(song: Song) {
        ensureController { c ->
        libraryStore.addRecent(song.uri.toString()); refreshLibraryState()
        c.shuffleModeEnabled = shuffleEnabled; c.repeatMode = repeatMode
        c.setMediaItems(songs.map { MediaItem.fromUri(it.uri) }, songs.indexOf(song), libraryStore.lastPosition(song.uri.toString()))
        c.prepare(); c.play()
        currentTitle = song.title; playing = true; selectedVideo = null
        }
    }

    private fun playVideo(video: VideoFile) {
        ensureController { c ->
        libraryStore.addRecent(video.uri.toString()); refreshLibraryState()
        val prefs = getSharedPreferences("own_player_video_settings", Context.MODE_PRIVATE)
        val resumeEnabled = prefs.getBoolean("resume_playback", true)
        val thresholdMs = prefs.getInt("resume_threshold_seconds", 5) * 1000L
        val saved = libraryStore.lastPosition(video.uri.toString())
        val startAt = if (resumeEnabled && saved >= thresholdMs) saved else 0L
        val autoNext = prefs.getBoolean("auto_play_next", true)
        if (autoNext && videos.isNotEmpty()) {
            val index = videos.indexOf(video).coerceAtLeast(0)
            c.setMediaItems(videos.map { MediaItem.fromUri(it.uri) }, index, startAt)
        } else {
            c.setMediaItem(MediaItem.fromUri(video.uri)); c.seekTo(startAt)
        }
        c.prepare(); c.play()
        currentTitle = video.name; playing = true; selectedVideo = video
        val orientation = prefs.getString("orientation", "Auto by video") ?: "Auto by video"
        requestedOrientation = when (orientation) {
            "Portrait" -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            "Landscape" -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            "Auto rotate" -> ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        screenLocked = false; zoomed = false
        }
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
    private fun addSongToPlaylist(name: String, uri: String) {
        if (uri.isNotBlank()) libraryStore.savePlaylist(name, (playlists[name].orEmpty() + uri).distinct())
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
    songs: List<Song>, videos: List<VideoFile>, pictures: List<PictureFile>, currentTitle: String, playing: Boolean, selectedVideo: VideoFile?, controller: MediaController?,
    favorites: Set<String>, recentUris: List<String>, playlists: Map<String, List<String>>, shuffleEnabled: Boolean, repeatMode: Int,
    screenLocked: Boolean, zoomed: Boolean, trackDialog: Boolean,
    onRefresh: () -> Unit, onPlay: (Song) -> Unit, onPlayVideo: (VideoFile) -> Unit, onToggle: () -> Unit, onCloseVideo: () -> Unit,
    onFavorite: (String) -> Unit, onShuffle: () -> Unit, onRepeat: () -> Unit, onSleep: (Int) -> Unit, onEqualizer: () -> Unit,
    onSubtitle: () -> Unit, onPip: () -> Unit, onCreatePlaylist: (String) -> Unit, onAddToPlaylist: (String, String) -> Unit,
    onPlayUri: (String) -> Unit, onLock: () -> Unit, onZoom: () -> Unit, onShowTracks: () -> Unit, onHideTracks: () -> Unit,
    onSelectTrack: (Int, Int) -> Unit, onOrientation: (String) -> Unit
) {
    val context = LocalContext.current
    var tab by remember { mutableStateOf("Music") }
    var videoGrid by remember { mutableStateOf(false) }
    var videoSort by remember { mutableStateOf("Recent") }
    var section by remember { mutableStateOf("Library") }
    var search by remember { mutableStateOf("") }
    var showTools by remember { mutableStateOf(false) }
    var showCreatePlaylist by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }
    var showPlaylistPicker by remember { mutableStateOf(false) }
    var pendingPlaylistUri by remember { mutableStateOf("") }
    var selectedPlaylist by remember { mutableStateOf<String?>(null) }
    var selectedMusicGroup by remember { mutableStateOf<String?>(null) }
    var selectedPicture by remember { mutableStateOf<PictureFile?>(null) }
    var selectedPictureFolder by remember { mutableStateOf("All photos") }
    var pictureSelectionMode by remember { mutableStateOf(false) }
    var selectedPictureIds by remember { mutableStateOf(setOf<Long>()) }
    val deletePicturesLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            selectedPictureIds = emptySet()
            pictureSelectionMode = false
            onRefresh()
            android.widget.Toast.makeText(context, "Selected photos deleted", android.widget.Toast.LENGTH_SHORT).show()
        } else {
            android.widget.Toast.makeText(context, "Deletion cancelled", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    var pictureSlideshow by remember { mutableStateOf(false) }
    var showPictureInfo by remember { mutableStateOf(false) }
    var showSpeedDialog by remember { mutableStateOf(false) }
    var currentSpeed by remember { mutableFloatStateOf(1f) }
    var lastOpenedFile by remember { mutableStateOf<String?>(null) }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            lastOpenedFile = uri.lastPathSegment ?: uri.toString()
            android.widget.Toast.makeText(context, "File selected", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    var showTracks by remember { mutableStateOf(false) }
    var gestureFeedback by remember { mutableStateOf("") }
    var showSleep by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showVault by remember { mutableStateOf(false) }
    var vaultItems by remember { mutableStateOf(emptyList<SecureVault.Entry>()) }
    var exportVaultId by remember { mutableStateOf<String?>(null) }
    val vault = remember(context) { lazy(LazyThreadSafetyMode.NONE) { SecureVault(context.applicationContext) } }
    var showVaultPinDialog by remember { mutableStateOf(false) }
    var vaultPin by remember { mutableStateOf("") }
    var vaultPinError by remember { mutableStateOf("") }
    var vaultPinSetup by remember { mutableStateOf(false) }
    val lifecycleOwner = context as? LifecycleOwner
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                showVault = false
                showVaultPinDialog = false
                vaultPin = ""
                vaultPinError = ""
            }
        }
        lifecycleOwner?.lifecycle?.addObserver(observer)
        onDispose { lifecycleOwner?.lifecycle?.removeObserver(observer) }
    }
    val importVaultLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { try { vault.value.importFile(context, uri); vaultItems = vault.value.entries() } catch (e: Exception) { android.widget.Toast.makeText(context, "Import failed: ${e.message}", android.widget.Toast.LENGTH_LONG).show() } }
    }
    val exportVaultLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val id = exportVaultId; exportVaultId = null
        if (uri != null && id != null) { try { vault.value.export(context, id, uri); android.widget.Toast.makeText(context, "File exported", android.widget.Toast.LENGTH_SHORT).show() } catch (e: Exception) { android.widget.Toast.makeText(context, "Export failed: ${e.message}", android.widget.Toast.LENGTH_LONG).show() } }
    }
    val settingsPrefs = remember { context.getSharedPreferences("own_player_video_settings", Context.MODE_PRIVATE) }
    var orientation by remember { mutableStateOf(settingsPrefs.getString("orientation", "Auto by video") ?: "Auto by video") }
    var volumeGesture by remember { mutableStateOf(settingsPrefs.getBoolean("volume_gesture", true)) }
    var brightnessGesture by remember { mutableStateOf(settingsPrefs.getBoolean("brightness_gesture", true)) }
    var pinchZoom by remember { mutableStateOf(settingsPrefs.getBoolean("pinch_zoom", true)) }
    var controlsAutoHide by remember { mutableStateOf(settingsPrefs.getBoolean("controls_auto_hide", true)) }
    var controlsHideSeconds by remember { mutableIntStateOf(settingsPrefs.getInt("controls_hide_seconds", 3)) }
    var rememberAspect by remember { mutableStateOf(settingsPrefs.getBoolean("remember_aspect", true)) }
    var keepBrightness by remember { mutableStateOf(settingsPrefs.getBoolean("keep_brightness", false)) }
    var skipInterval by remember { mutableIntStateOf(settingsPrefs.getInt("skip_interval", 10)) }
    var autoPlayNext by remember { mutableStateOf(settingsPrefs.getBoolean("auto_play_next", true)) }
    var resumePlayback by remember { mutableStateOf(settingsPrefs.getBoolean("resume_playback", true)) }
    var resumeThreshold by remember { mutableIntStateOf(settingsPrefs.getInt("resume_threshold_seconds", 5)) }
    fun saveSetting(key: String, value: Any) { settingsPrefs.edit().apply { when (value) { is String -> putString(key, value); is Boolean -> putBoolean(key, value); is Int -> putInt(key, value) } }.apply() }

    Column(Modifier.fillMaxSize().background(Bg).padding(horizontal = 18.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 22.dp, bottom = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(50.dp).background(Panel2, RoundedCornerShape(17.dp)), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.GraphicEq, null, tint = Accent, modifier = Modifier.size(31.dp))
            }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text("OWN PLAYER", color = Accent, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 3.sp)
                Text("Your sound. Your space.", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
            IconButton(onClick = { showSettings = true }) { Icon(Icons.Default.Settings, "Settings", tint = Color.White) }
            IconButton(onClick = { showTools = true }) { Icon(Icons.Default.Tune, "Player tools", tint = Color.White) }
            IconButton(onClick = onRefresh) { Icon(Icons.Default.Refresh, "Scan media", tint = Color.White) }
        }
        Row(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(16.dp)).padding(4.dp)) {
            listOf("Music", "Videos", "Pictures", "Files").forEach { item ->
                Box(Modifier.weight(1f).background(if (tab == item) Accent else Color.Transparent, RoundedCornerShape(12.dp))
                    .clickable { tab = item; section = "Library" }.padding(vertical = 11.dp), contentAlignment = Alignment.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(when (item) { "Music" -> Icons.Default.MusicNote; "Videos" -> Icons.Default.VideoLibrary; "Pictures" -> Icons.Default.PhotoLibrary; else -> Icons.Default.FolderOpen }, null,
                            tint = if (tab == item) Bg else Muted, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(7.dp)); Text(item, color = if (tab == item) Bg else Color.White, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        if (tab == "Music") {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp).horizontalScroll(androidx.compose.foundation.rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                listOf("Library", "Favorites", "Recent", "Playlists", "Albums", "Artists").forEach { item ->
                    FilterChip(selected = section == item, onClick = {
                        section = item
                        selectedPlaylist = null
                        selectedMusicGroup = null
                    }, label = { Text(item, fontSize = 11.sp) })
                }
            }
        }
        OutlinedTextField(value = search, onValueChange = { search = it }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            placeholder = { Text("Search your media", color = Muted) }, leadingIcon = { Icon(Icons.Default.Search, null, tint = Muted) },
            singleLine = true, shape = RoundedCornerShape(15.dp), colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Accent, unfocusedBorderColor = Panel, focusedTextColor = Color.White, unfocusedTextColor = Color.White))
        Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (tab == "Music") (selectedMusicGroup ?: selectedPlaylist ?: section).uppercase() else "VIDEO LIBRARY", color = Muted, fontSize = 10.sp, letterSpacing = 2.sp)
                Text(if (tab == "Music") {
                    when (section) {
                        "Favorites" -> "${favorites.size} favorites"
                        "Recent" -> "${recentUris.size} recently played"
                        "Playlists" -> "${playlists.size} playlists"
                        "Albums" -> "${songs.map { it.album }.distinct().size} albums"
                        "Artists" -> "${songs.map { it.artist }.distinct().size} artists"
                        else -> "${songs.size} tracks"
                    }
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
                selectedMusicGroup != null && section == "Albums" -> songs.filter { it.album == selectedMusicGroup }
                selectedMusicGroup != null && section == "Artists" -> songs.filter { it.artist == selectedMusicGroup }
                section == "Favorites" -> songs.filter { favorites.contains(it.uri.toString()) }
                section == "Recent" -> recentUris.mapNotNull { uri -> songs.firstOrNull { it.uri.toString() == uri } }
                else -> songs
            }
            if (section == "Albums" && selectedMusicGroup == null) {
                val albums = songs.map { it.album }.distinct().filter { it.contains(search, true) }.sorted()
                if (albums.isEmpty()) EmptyLibrary("No albums found", "Album information from your music files will appear here.", Icons.Default.Album)
                else LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 12.dp)) {
                    items(albums, key = { it }) { album ->
                        val count = songs.count { it.album == album }
                        Row(Modifier.fillMaxWidth().clickable { selectedMusicGroup = album }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            MediaTile(Icons.Default.Album)
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Text(album, color = Color.White, fontWeight = FontWeight.SemiBold)
                                Text("$count tracks", color = Muted, fontSize = 12.sp)
                            }
                            Icon(Icons.Default.ChevronRight, null, tint = Muted)
                        }
                    }
                }
            } else if (section == "Artists" && selectedMusicGroup == null) {
                val artists = songs.map { it.artist }.distinct().filter { it.contains(search, true) }.sorted()
                if (artists.isEmpty()) EmptyLibrary("No artists found", "Artist information from your music files will appear here.", Icons.Default.Person)
                else LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 12.dp)) {
                    items(artists, key = { it }) { artist ->
                        val count = songs.count { it.artist == artist }
                        Row(Modifier.fillMaxWidth().clickable { selectedMusicGroup = artist }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            MediaTile(Icons.Default.Person)
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Text(artist, color = Color.White, fontWeight = FontWeight.SemiBold)
                                Text("$count tracks", color = Muted, fontSize = 12.sp)
                            }
                            Icon(Icons.Default.ChevronRight, null, tint = Muted)
                        }
                    }
                }
            } else if (section == "Playlists" && selectedPlaylist == null) {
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
                if (selectedMusicGroup != null) {
                    Row(Modifier.fillMaxWidth().clickable { selectedMusicGroup = null }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.ArrowBack, "Back to ${section.lowercase()}", tint = Accent)
                        Text(" All ${section.lowercase()}", color = Accent, fontSize = 12.sp)
                    }
                }
                val filtered = allSongs.filter { it.title.contains(search, true) || it.artist.contains(search, true) || it.album.contains(search, true) }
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
        } else if (tab == "Videos") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf("Recent", "Name", "Size", "Duration").forEach { mode ->
                    FilterChip(selected = videoSort == mode, onClick = { videoSort = mode }, label = { Text(mode, fontSize = 10.sp) })
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { videoGrid = !videoGrid }) { Icon(if (videoGrid) Icons.Default.ViewList else Icons.Default.GridView, "Toggle layout", tint = Accent) }
            }
            val filtered = videos.filter { it.name.contains(search, true) }.let { list ->
                when (videoSort) {
                    "Name" -> list.sortedBy { it.name.lowercase() }
                    "Size" -> list.sortedByDescending { it.size }
                    "Duration" -> list.sortedByDescending { it.duration }
                    else -> list
                }
            }
            if (filtered.isEmpty()) EmptyLibrary("No videos found", "Videos saved on your phone will appear here.", Icons.Default.VideoLibrary)
            else if (videoGrid) androidx.compose.foundation.lazy.grid.LazyVerticalGrid(columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(2), modifier = Modifier.weight(1f), contentPadding = PaddingValues(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(filtered, key = { it.id }) { video ->
                    Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(14.dp)).clickable { onPlayVideo(video) }.padding(12.dp)) {
                        MediaTile(Icons.Default.PlayArrow)
                        Text(video.name, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                        Text("${formatDuration(video.duration)} • ${formatSize(video.size)}", color = Muted, fontSize = 10.sp)
                    }
                }
            } else LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 12.dp)) {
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
        } else if (tab == "Pictures") {
            val folders = pictures.map { it.folder }.distinct().sorted()
            val filtered = pictures.filter {
                it.name.contains(search, true) &&
                    (selectedPictureFolder == "All photos" || it.folder == selectedPictureFolder)
            }
            Row(
                Modifier.fillMaxWidth().padding(bottom = 8.dp).horizontalScroll(androidx.compose.foundation.rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                FilterChip(
                    selected = selectedPictureFolder == "All photos",
                    onClick = { selectedPictureFolder = "All photos" },
                    label = { Text("All photos (${pictures.size})", fontSize = 11.sp) },
                    leadingIcon = { Icon(Icons.Default.PhotoLibrary, null, modifier = Modifier.size(16.dp)) }
                )
                folders.forEach { folder ->
                    val count = pictures.count { it.folder == folder }
                    FilterChip(
                        selected = selectedPictureFolder == folder,
                        onClick = { selectedPictureFolder = folder },
                        label = { Text("$folder ($count)", fontSize = 11.sp, maxLines = 1) },
                        leadingIcon = { Icon(Icons.Default.Folder, null, modifier = Modifier.size(16.dp)) }
                    )
                }
            }
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (pictureSelectionMode) "${selectedPictureIds.size} SELECTED" else if (selectedPictureFolder == "All photos") "ALL ALBUMS" else selectedPictureFolder.uppercase(),
                        color = Muted, fontSize = 10.sp, letterSpacing = 1.5.sp
                    )
                    Text("${filtered.size} photos", color = Color.White, fontSize = 12.sp)
                }
                if (pictureSelectionMode && selectedPictureIds.isNotEmpty()) {
                    TextButton(onClick = {
                        val chosen = pictures.filter { selectedPictureIds.contains(it.id) }
                        if (chosen.isNotEmpty()) {
                            val sendIntent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                                type = "image/*"
                                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(chosen.map { it.uri }))
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                clipData = android.content.ClipData.newUri(context.contentResolver, chosen.first().name, chosen.first().uri).also { clip ->
                                    chosen.drop(1).forEach { clip.addItem(android.content.ClipData.Item(it.uri)) }
                                }
                            }
                            context.startActivity(Intent.createChooser(sendIntent, "Share photos"))
                        }
                        selectedPictureIds = emptySet()
                        pictureSelectionMode = false
                    }) { Icon(Icons.Default.Share, null); Spacer(Modifier.width(4.dp)); Text("Share") }
                    TextButton(onClick = {
                        val chosen = pictures.filter { selectedPictureIds.contains(it.id) }
                        if (chosen.isNotEmpty()) {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                try {
                                    val request = MediaStore.createDeleteRequest(context.contentResolver, chosen.map { it.uri })
                                    deletePicturesLauncher.launch(
                                        androidx.activity.result.IntentSenderRequest.Builder(request.intentSender).build()
                                    )
                                } catch (e: Exception) {
                                    android.widget.Toast.makeText(context, "Could not request photo deletion: " + e.message, android.widget.Toast.LENGTH_LONG).show()
                                }
                            } else {
                                android.widget.Toast.makeText(context, "Photo deletion requires Android 11 or later. Use your Gallery app on this Android version.", android.widget.Toast.LENGTH_LONG).show()
                            }
                        }
                    }) { Icon(Icons.Default.Delete, null); Spacer(Modifier.width(4.dp)); Text("Delete") }
                }
                TextButton(onClick = {
                    pictureSelectionMode = !pictureSelectionMode
                    selectedPictureIds = emptySet()
                }) { Text(if (pictureSelectionMode) "Cancel" else "Select") }
            }
            if (filtered.isEmpty()) EmptyLibrary(
                "No pictures found",
                "Images in this album will appear here after scanning your gallery.",
                Icons.Default.PhotoLibrary
            )
            else androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(3),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(filtered, key = { it.id }) { picture ->
                    Column(
                        Modifier.fillMaxWidth().background(
                            if (selectedPictureIds.contains(picture.id)) Accent.copy(alpha = 0.22f) else Panel,
                            RoundedCornerShape(12.dp)
                        ).padding(6.dp).clickable {
                            if (pictureSelectionMode) {
                                selectedPictureIds = if (selectedPictureIds.contains(picture.id)) selectedPictureIds - picture.id else selectedPictureIds + picture.id
                            } else selectedPicture = picture
                        }
                    ) {
                        Box {
                            AndroidView(
                            factory = { ctx -> android.widget.ImageView(ctx).apply {
                                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                            } },
                            update = { it.setImageURI(picture.uri) },
                                modifier = Modifier.fillMaxWidth().height(105.dp)
                            )
                            if (selectedPictureIds.contains(picture.id)) {
                                Icon(Icons.Default.CheckCircle, null, tint = Accent, modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(22.dp))
                            }
                        }
                        Text(
                            picture.name, color = Color.White, fontSize = 10.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        } else {
            Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(Icons.Default.FolderOpen, null, tint = Accent, modifier = Modifier.size(54.dp))
                Text("File Browser", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                Text("Browse files and folders with Android document picker.", color = Muted, fontSize = 12.sp)
                Spacer(Modifier.height(14.dp))
                Button(onClick = { filePicker.launch(arrayOf("*/*")) }) { Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Browse device files") }
                if (lastOpenedFile != null) Text("Last selected: $lastOpenedFile", color = Muted, fontSize = 11.sp)
                Text("Access is granted only to files you choose.", color = Muted, fontSize = 11.sp)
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

    if (showSettings) AlertDialog(onDismissRequest = { showSettings = false }, title = { Text("Video player settings") },
        text = { Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("SCREEN ORIENTATION", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            listOf("Auto by video", "Auto rotate", "Portrait", "Landscape").forEach { value ->
                Row(Modifier.fillMaxWidth().clickable { orientation = value; saveSetting("orientation", value); onOrientation(value) }.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = orientation == value, onClick = { orientation = value; saveSetting("orientation", value); onOrientation(value) })
                    Text(value, color = Color.White)
                }
            }
            HorizontalDivider()
            Text("GESTURES", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("Swipe for volume", color = Color.White); Text("Adjust volume on the right side", color = Muted, fontSize = 11.sp) }; Switch(volumeGesture, { volumeGesture = it; saveSetting("volume_gesture", it) }) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("Swipe for brightness", color = Color.White); Text("Adjust brightness on the left side", color = Muted, fontSize = 11.sp) }; Switch(brightnessGesture, { brightnessGesture = it; saveSetting("brightness_gesture", it) }) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("Pinch to zoom", color = Color.White); Text("Zoom in and out with two fingers", color = Muted, fontSize = 11.sp) }; Switch(pinchZoom, { pinchZoom = it; saveSetting("pinch_zoom", it) }) }
            HorizontalDivider()
            Text("CONTROLS & DISPLAY", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("Controls auto-hide", color = Color.White); Text("Hide playback controls automatically", color = Muted, fontSize = 11.sp) }; Switch(controlsAutoHide, { controlsAutoHide = it; saveSetting("controls_auto_hide", it) }) }
            if (controlsAutoHide) {
                Text("Hide after: ${controlsHideSeconds}s", color = Color.White)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf(2, 3, 5, 10).forEach { sec -> FilterChip(selected = controlsHideSeconds == sec, onClick = { controlsHideSeconds = sec; saveSetting("controls_hide_seconds", sec) }, label = { Text("${sec}s") }) } }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("Remember aspect ratio", color = Color.White); Text("Keep the last selected fit / zoom mode", color = Muted, fontSize = 11.sp) }; Switch(rememberAspect, { rememberAspect = it; saveSetting("remember_aspect", it) }) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("Keep brightness level", color = Color.White); Text("Do not reset brightness when video closes", color = Muted, fontSize = 11.sp) }; Switch(keepBrightness, { keepBrightness = it; saveSetting("keep_brightness", it) }) }
            HorizontalDivider()
            Text("PLAYBACK", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Text("Seek interval: ${skipInterval} seconds", color = Color.White)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf(5, 10, 15, 30).forEach { sec -> FilterChip(selected = skipInterval == sec, onClick = { skipInterval = sec; saveSetting("skip_interval", sec) }, label = { Text("${sec}s") }) } }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("Auto play next video", color = Color.White); Text("Continue to the next video in the library", color = Muted, fontSize = 11.sp) }; Switch(autoPlayNext, { autoPlayNext = it; saveSetting("auto_play_next", it) }) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("Resume playback", color = Color.White); Text("Continue from the last saved position", color = Muted, fontSize = 11.sp) }; Switch(resumePlayback, { resumePlayback = it; saveSetting("resume_playback", it) }) }
            if (resumePlayback) {
                Text("Resume threshold: ${resumeThreshold}s", color = Color.White)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf(0, 5, 10, 20, 30).forEach { sec -> FilterChip(selected = resumeThreshold == sec, onClick = { resumeThreshold = sec; saveSetting("resume_threshold_seconds", sec) }, label = { Text(if (sec == 0) "Always" else "${sec}s") }) } }
            }
            OutlinedButton(onClick = { onEqualizer() }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Equalizer, null); Spacer(Modifier.width(8.dp)); Text("Open Equalizer")
            }
        } }, confirmButton = { TextButton(onClick = { showSettings = false }) { Text("Done") } })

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
            OutlinedButton(onClick = { vaultPin = ""; vaultPinError = ""; vaultPinSetup = !vault.value.hasPin(); showVaultPinDialog = true; showTools = false }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Lock, null); Spacer(Modifier.width(8.dp)); Text("Private Vault") }
            Text("Background playback • Resume position • Offline library", color = Muted, fontSize = 12.sp)
        } }, confirmButton = { TextButton(onClick = { onSleep(0); showTools = false }) { Text("Cancel timer") } })

    if (showVaultPinDialog) AlertDialog(
        onDismissRequest = { showVaultPinDialog = false; vaultPin = ""; vaultPinError = "" },
        title = { Text(if (vaultPinSetup) "Set Vault PIN" else "Unlock Private Vault") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (vaultPinSetup) "Create a 6–12 digit PIN. You will need it every time you open the Vault." else "Enter your 6–12 digit PIN to decrypt and manage private files.", color = Muted, fontSize = 12.sp)
                OutlinedTextField(
                    value = vaultPin,
                    onValueChange = { value -> if (value.length <= 12 && value.all { it.isDigit() }) { vaultPin = value; vaultPinError = "" } },
                    label = { Text("Vault PIN") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth()
                )
                if (!vaultPinSetup && BiometricManager.from(context).canAuthenticate(
                        BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
                    ) == BiometricManager.BIOMETRIC_SUCCESS
                ) {
                    OutlinedButton(onClick = {
                        val activity = context as? FragmentActivity
                        if (activity == null) {
                            vaultPinError = "Biometric unlock is unavailable."
                        } else {
                            val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(context),
                                object : BiometricPrompt.AuthenticationCallback() {
                                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                                        super.onAuthenticationSucceeded(result)
                                        vaultItems = vault.value.entries()
                                        showVaultPinDialog = false
                                        showVault = true
                                        vaultPin = ""
                                        vaultPinError = ""
                                    }
                                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                                        super.onAuthenticationError(errorCode, errString)
                                        vaultPinError = errString.toString()
                                    }
                                })
                            val info = BiometricPrompt.PromptInfo.Builder()
                                .setTitle("Unlock Private Vault")
                                .setSubtitle("Use fingerprint, face, or device credential")
                                .setAllowedAuthenticators(
                                    BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
                                ).build()
                            prompt.authenticate(info)
                        }
                    }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Fingerprint, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Unlock with biometrics")
                    }
                }
                if (vaultPinError.isNotBlank()) Text(vaultPinError, color = Color(0xFFFF7777), fontSize = 12.sp)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (vaultPinSetup) {
                    if (vaultPin.length < 6) vaultPinError = "PIN must contain at least 6 digits."
                    else try {
                        vault.value.setPin(vaultPin)
                        vaultItems = vault.value.entries()
                        showVaultPinDialog = false
                        showVault = true
                        vaultPin = ""
                    } catch (e: Exception) { vaultPinError = e.message ?: "Could not save PIN." }
                } else if (vault.value.verifyPin(vaultPin)) {
                    vaultItems = vault.value.entries()
                    showVaultPinDialog = false
                    showVault = true
                    vaultPin = ""
                } else {
                    val lockoutSeconds = vault.value.remainingPinLockoutSeconds()
                    vaultPinError = if (lockoutSeconds > 0L) {
                        "Too many incorrect attempts. Try again in $lockoutSeconds seconds."
                    } else {
                        "Incorrect PIN. Please try again."
                    }
                    vaultPin = ""
                }
            }) { Text(if (vaultPinSetup) "Create PIN" else "Unlock") }
        },
        dismissButton = { TextButton(onClick = { showVaultPinDialog = false; vaultPin = ""; vaultPinError = "" }) { Text("Cancel") } }
    )

    if (showVault) AlertDialog(
        onDismissRequest = { showVault = false },
        title = { Text("Private Vault") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Files are encrypted with AES-256-GCM using a key protected by Android Keystore.", color = Muted, fontSize = 12.sp)
                Button(onClick = { importVaultLauncher.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Import & encrypt file")
                }
                if (vaultItems.isEmpty()) Text("Your vault is empty.", color = Muted)
                vaultItems.forEach { entry ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Lock, null, tint = Accent)
                        Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                            Text("Encrypted file", color = Color.White)
                            Text("${formatSize(entry.bytes)} • ${entry.id.take(8)}", color = Muted, fontSize = 10.sp)
                        }
                        IconButton(onClick = { exportVaultId = entry.id; exportVaultLauncher.launch("vault-file") }) { Icon(Icons.Default.FileDownload, "Decrypt and export", tint = Accent) }
                        IconButton(onClick = { vault.value.delete(entry.id); vaultItems = vault.value.entries() }) { Icon(Icons.Default.Delete, "Delete", tint = Color(0xFFFF7777)) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { showVault = false }) { Text("Done") } }
    )

    if (selectedVideo != null) {
        androidx.compose.ui.window.Dialog(onDismissRequest = onCloseVideo, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
            Column(Modifier.fillMaxSize().background(Color.Black)) {
                Row(Modifier.fillMaxWidth().background(Bg).padding(horizontal = 5.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onCloseVideo) { Icon(Icons.Default.ArrowBack, "Close video", tint = Color.White) }
                    Text(selectedVideo.name, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    IconButton(onClick = { showSpeedDialog = true }) { Icon(Icons.Default.Speed, "Playback speed", tint = Accent) }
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
                            controllerShowTimeoutMs = if (controlsAutoHide) controlsHideSeconds * 1000 else 0
                            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                            var lastTapAt = 0L
                            var longPressTriggered = false
                            var longPressTask: Runnable? = null
                            val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                            var downX = 0f; var downY = 0f; var startPosition = 0L
                            var startVolume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                            var startBrightness = (context as? android.app.Activity)?.window?.attributes?.screenBrightness ?: -1f
                            var scaling = false
                            val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                                override fun onScale(detector: ScaleGestureDetector): Boolean {
                                    if (pinchZoom) {
                                        if (detector.scaleFactor > 1.04f) resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                        else if (detector.scaleFactor < 0.96f) resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                                    }
                                    return true
                                }
                            })
                            videoSurfaceView?.setOnTouchListener { view, event ->
                                if (screenLocked) return@setOnTouchListener true
                                scaleDetector.onTouchEvent(event)
                                when (event.actionMasked) {
                                    MotionEvent.ACTION_DOWN -> {
                                        downX = event.x; downY = event.y; startPosition = controller?.currentPosition ?: 0L
                                        startVolume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                                        startBrightness = (context as? android.app.Activity)?.window?.attributes?.screenBrightness ?: -1f
                                        scaling = scaleDetector.isInProgress
                                        longPressTriggered = false
                                        longPressTask?.let { view.removeCallbacks(it) }
                                        longPressTask = Runnable {
                                            if (!screenLocked && controller?.isPlaying == true) {
                                                longPressTriggered = true
                                                controller?.setPlaybackSpeed(2f)
                                                view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                                                Toast.makeText(context, "2× speed", Toast.LENGTH_SHORT).show()
                                            }
                                        }.also { view.postDelayed(it, 450L) }
                                        true
                                    }
                                    MotionEvent.ACTION_MOVE -> {
                                        if (abs(event.x - downX) > 18f || abs(event.y - downY) > 18f) {
                                            longPressTask?.let { view.removeCallbacks(it) }; longPressTask = null
                                        }
                                        if (scaleDetector.isInProgress || scaling || longPressTriggered) return@setOnTouchListener true
                                        val dx = event.x - downX; val dy = event.y - downY
                                        if (abs(dx) > abs(dy) && abs(dx) > 34f) {
                                            val duration = controller?.duration?.takeIf { it > 0 } ?: 0L
                                            if (duration > 0) controller?.seekTo((startPosition + ((dx / view.width) * duration.toFloat()).toLong()).coerceIn(0L, duration))
                                        } else if (abs(dy) > 34f) {
                                            if (downX < view.width / 2f && brightnessGesture) {
                                                val activity = context as? android.app.Activity
                                                activity?.window?.let { window ->
                                                    val params = window.attributes
                                                    params.screenBrightness = (1f - dy / view.height).coerceIn(0.05f, 1f)
                                                    window.attributes = params
                                                    gestureFeedback = "Brightness ${(params.screenBrightness * 100).toInt()}%"
                                                }
                                            } else if (downX >= view.width / 2f && volumeGesture) {
                                                val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                                audio.setStreamVolume(AudioManager.STREAM_MUSIC, (startVolume - dy / view.height * max).toInt().coerceIn(0, max), 0)
                                                val current = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                                                gestureFeedback = "Volume ${(current * 100 / max.coerceAtLeast(1))}%"
                                            }
                                        }
                                        true
                                    }
                                    MotionEvent.ACTION_UP -> {
                                        gestureFeedback = ""
                                        longPressTask?.let { view.removeCallbacks(it) }; longPressTask = null
                                        if (longPressTriggered) {
                                            controller?.setPlaybackSpeed(1f)
                                            longPressTriggered = false
                                            return@setOnTouchListener true
                                        }
                                        val moved = abs(event.x - downX) > 24f || abs(event.y - downY) > 24f
                                        if (!moved && event.eventTime - event.downTime < 280L) {
                                            val now = event.eventTime
                                            if (now - lastTapAt < 320L) {
                                                val delta = skipInterval * 1000L
                                                val duration = controller?.duration?.takeIf { it > 0 } ?: Long.MAX_VALUE
                                                val target = if (event.x < view.width / 2f) startPosition - delta else startPosition + delta
                                                controller?.seekTo(target.coerceIn(0L, duration))
                                                view.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                                                lastTapAt = 0L
                                                return@setOnTouchListener true
                                            }
                                            lastTapAt = now
                                        }
                                        false
                                    }
                                    MotionEvent.ACTION_CANCEL -> {
                                        gestureFeedback = ""
                                        longPressTask?.let { view.removeCallbacks(it) }; longPressTask = null
                                        if (longPressTriggered) controller?.setPlaybackSpeed(1f)
                                        longPressTriggered = false
                                        false
                                    }
                                    else -> true
                                }
                            }
                        }
                    }, update = { view ->
                        view.player = controller
                        view.controllerShowTimeoutMs = if (controlsAutoHide) controlsHideSeconds * 1000 else 0
                        view.resizeMode = if (zoomed) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
                    }, modifier = Modifier.fillMaxSize())
                    if (gestureFeedback.isNotBlank()) Box(Modifier.align(Alignment.Center).background(Color(0xCC121A29), RoundedCornerShape(18.dp)).padding(horizontal = 24.dp, vertical = 16.dp)) {
                        Text(gestureFeedback, color = Accent, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    }
                    if (screenLocked) Box(Modifier.fillMaxSize().background(Color(0x55000000)).clickable { onLock() }, contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Default.Lock, null, tint = Accent, modifier = Modifier.size(42.dp))
                            Text("Screen locked • Tap to unlock", color = Color.White)
                        }
                    }
                }
            }
        }
    }
    if (selectedPicture != null) {
        val picture = selectedPicture!!
        val pictureIndex = pictures.indexOfFirst { it.id == picture.id }
        LaunchedEffect(pictureSlideshow, picture.id) {
            if (pictureSlideshow) {
                kotlinx.coroutines.delay(3000L)
                if (pictures.isNotEmpty()) selectedPicture = pictures[(pictureIndex + 1).mod(pictures.size)]
            }
        }
        androidx.compose.ui.window.Dialog(onDismissRequest = { pictureSlideshow = false; selectedPicture = null }, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
            Column(Modifier.fillMaxSize().background(Color.Black)) {
                Row(Modifier.fillMaxWidth().background(Bg), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { pictureSlideshow = false; selectedPicture = null }) { Icon(Icons.Default.Close, "Close gallery", tint = Color.White) }
                    Text(picture.name, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text("${pictureIndex + 1}/${pictures.size}", color = Muted, modifier = Modifier.padding(end = 6.dp))
                    IconButton(onClick = { onFavorite(picture.uri.toString()) }) {
                        Icon(if (favorites.contains(picture.uri.toString())) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            "Toggle favorite", tint = if (favorites.contains(picture.uri.toString())) Accent else Color.White)
                    }
                    IconButton(onClick = {
                        try {
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = "image/*"
                                putExtra(Intent.EXTRA_STREAM, picture.uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(share, "Share image"))
                        } catch (_: Exception) {
                            android.widget.Toast.makeText(context, "Unable to share this image", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }) { Icon(Icons.Default.Share, "Share image", tint = Color.White) }
                    IconButton(onClick = { showPictureInfo = true }) {
                        Icon(Icons.Default.Info, "Photo details", tint = Color.White)
                    }
                }
                AndroidView(factory = { ctx ->
                    ZoomableImageView(ctx) { direction ->
                        val target = (pictureIndex + direction).coerceIn(0, pictures.lastIndex)
                        if (target != pictureIndex) selectedPicture = pictures[target]
                    }
                }, update = { view ->
                    if (view.tag != picture.uri.toString()) {
                        view.setImageURI(picture.uri)
                        view.tag = picture.uri.toString()
                        view.post { view.resetZoom() }
                    }
                }, modifier = Modifier.weight(1f).fillMaxWidth())
                Row(Modifier.fillMaxWidth().background(Bg).padding(horizontal = 8.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { if (pictureIndex > 0) selectedPicture = pictures[pictureIndex - 1] }, enabled = pictureIndex > 0) {
                        Icon(Icons.Default.ChevronLeft, null); Text("Previous")
                    }
                    FilledTonalButton(onClick = { pictureSlideshow = !pictureSlideshow }) {
                        Icon(if (pictureSlideshow) Icons.Default.Pause else Icons.Default.PlayArrow, null)
                        Spacer(Modifier.width(5.dp)); Text(if (pictureSlideshow) "Pause" else "Slideshow")
                    }
                    TextButton(onClick = { if (pictureIndex < pictures.lastIndex) selectedPicture = pictures[pictureIndex + 1] }, enabled = pictureIndex < pictures.lastIndex) {
                        Text("Next"); Icon(Icons.Default.ChevronRight, null)
                    }
                }
            }
        }
    }
    if (showPictureInfo && selectedPicture != null) {
        val infoPicture = selectedPicture!!
        val dateText = if (infoPicture.dateAdded > 0L) {
            java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
                .format(java.util.Date(infoPicture.dateAdded * 1000L))
        } else "Not available"
        AlertDialog(
            onDismissRequest = { showPictureInfo = false },
            title = { Text("Photo details") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    @Composable
                    fun DetailRow(label: String, value: String) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(label, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.width(12.dp))
                            Text(value, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    DetailRow("File name", infoPicture.name)
                    DetailRow("Folder", infoPicture.folder)
                    DetailRow("File size", formatSize(infoPicture.size))
                    DetailRow("Resolution", if (infoPicture.width > 0 && infoPicture.height > 0) "${infoPicture.width} × ${infoPicture.height}" else "Not available")
                    DetailRow("Format", infoPicture.mimeType.substringAfter("/", infoPicture.mimeType).uppercase().ifBlank { "Not available" })
                    DetailRow("Date added", dateText)
                }
            },
            confirmButton = { TextButton(onClick = { showPictureInfo = false }) { Text("Close") } }
        )
    }

    if (showSpeedDialog) AlertDialog(onDismissRequest = { showSpeedDialog = false }, title = { Text("Playback speed") },
        text = { Column { listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f).forEach { speed ->
            Row(Modifier.fillMaxWidth().clickable { currentSpeed = speed; controller?.setPlaybackSpeed(speed); showSpeedDialog = false }.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = currentSpeed == speed, onClick = { currentSpeed = speed; controller?.setPlaybackSpeed(speed); showSpeedDialog = false })
                Text(if (speed == 1f) "Normal (1×)" else "${speed}×", color = Color.White)
            }
        } } }, confirmButton = { TextButton(onClick = { showSpeedDialog = false }) { Text("Done") } })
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


/**
 * Full-screen gallery image surface with bounded pinch zoom, panning, and
 * horizontal fling navigation. The image is fitted before zooming.
 */
private class ZoomableImageView(
    context: Context,
    private val onSwipe: (Int) -> Unit
) : android.widget.ImageView(context) {
    private val transform = android.graphics.Matrix()
    private var currentScale = 1f
    private var lastX = 0f
    private var lastY = 0f

    private val scaleDetector = ScaleGestureDetector(context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val next = (currentScale * detector.scaleFactor).coerceIn(1f, 5f)
                val factor = next / currentScale
                transform.postScale(factor, factor, detector.focusX, detector.focusY)
                currentScale = next
                imageMatrix = transform
                return true
            }
        })

    private val gestureDetector = android.view.GestureDetector(context,
        object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true
            override fun onFling(
                e1: MotionEvent?,
                e2: MotionEvent,
                velocityX: Float,
                velocityY: Float
            ): Boolean {
                val start = e1 ?: return false
                val dx = e2.x - start.x
                if (currentScale <= 1.05f && kotlin.math.abs(dx) > 100f &&
                    kotlin.math.abs(velocityX) > 700f &&
                    kotlin.math.abs(dx) > kotlin.math.abs(e2.y - start.y) * 1.2f
                ) {
                    onSwipe(if (dx < 0f) 1 else -1)
                    return true
                }
                return false
            }
        })

    init {
        scaleType = ScaleType.MATRIX
        isClickable = true
        isFocusable = true
        setBackgroundColor(android.graphics.Color.BLACK)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        resetZoom()
    }

    fun resetZoom() {
        val image = drawable ?: return
        if (width <= 0 || height <= 0 || image.intrinsicWidth <= 0 || image.intrinsicHeight <= 0) return
        val fit = minOf(
            width.toFloat() / image.intrinsicWidth.toFloat(),
            height.toFloat() / image.intrinsicHeight.toFloat()
        )
        val dx = (width - image.intrinsicWidth * fit) / 2f
        val dy = (height - image.intrinsicHeight * fit) / 2f
        transform.reset()
        transform.setScale(fit, fit)
        transform.postTranslate(dx, dy)
        currentScale = 1f
        imageMatrix = transform
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.x
                lastY = event.y
            }
            MotionEvent.ACTION_MOVE -> {
                if (currentScale > 1.01f && !scaleDetector.isInProgress) {
                    transform.postTranslate(event.x - lastX, event.y - lastY)
                    imageMatrix = transform
                }
                lastX = event.x
                lastY = event.y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> performClick()
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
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
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(icon, null, tint = Accent, modifier = Modifier.size(42.dp))
            Text(title, color = Color.White, fontWeight = FontWeight.Bold)
            Text(message, color = Muted, fontSize = 13.sp)
        }
    }
}

private fun formatDuration(durationMs: Long): String {
    val totalSeconds = (durationMs / 1000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds)
    else "%d:%02d".format(minutes, seconds)
}

private fun formatSize(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "%.1f KB".format(kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return "%.1f MB".format(mb)
    return "%.2f GB".format(mb / 1024.0)
}
