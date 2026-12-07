package com.hunter.ownplayer

import android.net.Uri

data class PictureFile(
    val id: Long,
    val name: String,
    val size: Long,
    val uri: Uri,
    val folder: String = "Pictures",
    val width: Int = 0,
    val height: Int = 0,
    val mimeType: String = "",
    val dateAdded: Long = 0L
)
