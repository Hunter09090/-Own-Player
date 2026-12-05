package com.hunter.ownplayer

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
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
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import java.util.concurrent.CompletableFuture

private val Bg = Color(0xFF090B10)
private val Panel = Color(0xFF151923)
private val Accent = Color(0xFFB7F36B)
private val Muted = Color(0xFF8D95A5)

class MainActivity : ComponentActivity() {
    private var songs by mutableStateOf<List<Song>>(emptyList())
    private var controller: MediaController? = null
    private var currentTitle by mutableStateOf("Choose a song")
    private var playing by mutableStateOf(false)

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) loadSongs()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
        if (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) loadSongs()
        else permissionLauncher.launch(permission)

        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        future.addListener({ controller = future.get() }, ContextCompat.getMainExecutor(this))

        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onBackground = Color.White, onSurface = Color.White)) {
                OwnPlayerScreen(songs, currentTitle, playing, { loadSongs() }, { playSong(it) }, { togglePlayback() })
            }
        }
    }

    private fun loadSongs() {
        val list = mutableListOf<Song>()
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.DURATION)
        val selection = MediaStore.Audio.Media.IS_MUSIC + " != 0"
        contentResolver.query(collection, projection, selection, null, MediaStore.Audio.Media.TITLE + " ASC")?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                list += Song(id, cursor.getString(titleCol) ?: "Unknown title",
                    cursor.getString(artistCol)?.takeUnless { it == "<unknown>" } ?: "Unknown artist",
                    cursor.getString(albumCol) ?: "Unknown album", cursor.getLong(durationCol),
                    android.content.ContentUris.withAppendedId(collection, id))
            }
        }
        songs = list
    }

    private fun playSong(song: Song) {
        val c = controller ?: return
        c.setMediaItems(songs.map { MediaItem.fromUri(it.uri) }, songs.indexOf(song), 0L)
        c.prepare()
        c.play()
        currentTitle = song.title
        playing = true
    }

    private fun togglePlayback() {
        controller?.let { if (it.isPlaying) it.pause() else it.play(); playing = it.isPlaying }
    }

    override fun onDestroy() {
        controller?.release()
        super.onDestroy()
    }
}

@Composable
private fun OwnPlayerScreen(songs: List<Song>, currentTitle: String, playing: Boolean, onRefresh: () -> Unit, onPlay: (Song) -> Unit, onToggle: () -> Unit) {
    var tab by remember { mutableStateOf("Songs") }
    Column(Modifier.fillMaxSize().background(Bg).padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 26.dp, bottom = 22.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("OWN PLAYER", color = Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                Text("Your music. Your mood.", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
            }
            IconButton(onClick = onRefresh) { Icon(Icons.Default.Refresh, "Refresh library", tint = Color.White) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf("Songs", "Albums", "Artists").forEach { FilterChip(selected = tab == it, onClick = { tab = it }, label = { Text(it) }) }
        }
        Row(Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (tab == "Songs") "YOUR LIBRARY" else "COMING NEXT", color = Muted, fontSize = 11.sp, letterSpacing = 2.sp)
                Text(if (tab == "Songs") songs.size.toString() + " tracks" else tab + " view", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        if (tab == "Songs") {
            if (songs.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.LibraryMusic, null, tint = Accent, modifier = Modifier.size(54.dp))
                        Spacer(Modifier.height(12.dp))
                        Text("No music found yet", color = Color.White, fontWeight = FontWeight.SemiBold)
                        Text("Add audio files to your phone, then refresh.", color = Muted, fontSize = 13.sp)
                    }
                }
            } else {
                LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 12.dp)) {
                    items(songs, key = { it.id }) { song ->
                        Row(Modifier.fillMaxWidth().clickable { onPlay(song) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(48.dp).background(Panel, RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) { Icon(Icons.Default.MusicNote, null, tint = Accent) }
                            Column(Modifier.weight(1f).padding(start = 13.dp)) {
                                Text(song.title, color = Color.White, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(song.artist, color = Muted, fontSize = 12.sp, maxLines = 1)
                            }
                            Text(formatDuration(song.duration), color = Muted, fontSize = 11.sp)
                        }
                    }
                }
            }
        } else {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { Text("This library section is coming in the next update.", color = Muted) }
        }
        Row(Modifier.fillMaxWidth().padding(bottom = 18.dp).background(Panel, RoundedCornerShape(18.dp)).clickable { onToggle() }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(42.dp).background(Color(0xFF252D3B), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) { Icon(Icons.Default.GraphicEq, null, tint = Accent) }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(currentTitle, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("NOW PLAYING", color = Muted, fontSize = 9.sp, letterSpacing = 1.5.sp)
            }
            Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, null, tint = Accent)
        }
    }
}
private fun formatDuration(ms: Long): String {
    val total = ms / 1000
    return "%d:%02d".format(total / 60, total % 60)
}
