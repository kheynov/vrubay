package ru.kheynov.vrubay.ui

// The WebView is measured at screen size and scales about its centre.
internal data class PlayerTransform(val scale: Float, val dx: Float, val dy: Float) {
    fun expandedBy(fraction: Float): PlayerTransform {
        val remaining = 1f - fraction.coerceIn(0f, 1f)
        return PlayerTransform(1f - (1f - scale) * remaining, dx * remaining, dy * remaining)
    }

    companion object {
        fun fit(screenWidth: Int, screenHeight: Int, left: Float, top: Float, width: Int, height: Int) =
            PlayerTransform(
                minOf(width.toFloat() / screenWidth, height.toFloat() / screenHeight),
                left + (width - screenWidth) / 2f,
                top + (height - screenHeight) / 2f,
            )
    }
}
