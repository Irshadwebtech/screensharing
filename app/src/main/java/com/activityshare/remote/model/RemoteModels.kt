package com.activityshare.remote.model

enum class QualityPreset(
    val label: String,
    val description: String,
    val maxWidth: Int,
    val jpegQuality: Int,
    val minFrameIntervalMs: Long
) {
    SMOOTH(
        label = "Smooth",
        description = "720p · Fast response",
        maxWidth = 720,
        jpegQuality = 62,
        minFrameIntervalMs = 50L
    ),
    BALANCED(
        label = "Balanced",
        description = "640p · Best battery & speed",
        maxWidth = 640,
        jpegQuality = 52,
        minFrameIntervalMs = 66L
    ),
    DATA_SAVER(
        label = "Light",
        description = "480p · Works on weak Wi-Fi",
        maxWidth = 480,
        jpegQuality = 42,
        minFrameIntervalMs = 95L
    )
}

data class DiscoveredDevice(
    val deviceId: String,
    val name: String,
    val hostAddress: String,
    val port: Int,
    val isPaired: Boolean = false
)

data class TrustedDevice(
    val deviceId: String,
    val name: String,
    val pairingSecret: String,
    val lastHost: String,
    val lastPort: Int,
    val supportsInternet: Boolean = false
)

enum class GlobalNavAction(val code: Int) {
    BACK(1),
    HOME(2),
    RECENTS(3);

    companion object {
        fun fromCode(code: Int): GlobalNavAction? = entries.firstOrNull { it.code == code }
    }
}

sealed interface RemoteCommand {
    data class Tap(val xNorm: Float, val yNorm: Float) : RemoteCommand
    data class Swipe(
        val startXNorm: Float,
        val startYNorm: Float,
        val endXNorm: Float,
        val endYNorm: Float,
        val durationMs: Long
    ) : RemoteCommand
    data class GlobalAction(val action: GlobalNavAction) : RemoteCommand
    data object Ping : RemoteCommand
}
