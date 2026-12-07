package com.hunter.ownplayer

import android.net.Uri

data class PictureFile(
    val id: Long,
    val name: String,
    val size: Long,
    val uri: Uri,
    val folder: String = "Pictures"
)
