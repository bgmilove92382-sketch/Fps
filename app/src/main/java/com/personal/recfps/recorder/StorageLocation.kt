package com.personal.recfps.recorder

enum class StorageLocation {
    INTERNAL,
    SD_CARD
}

data class RecorderConfig(
    val width: Int = 1920,
    val height: Int = 1080,
    val fps: Int = 60,
    val videoBitrate: Int = 16_000_000,
    val storageLocation: StorageLocation = StorageLocation.SD_CARD,
    val sdTreeUriString: String? = null
)
