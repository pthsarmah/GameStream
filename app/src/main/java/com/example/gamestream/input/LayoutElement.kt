package com.example.gamestream.input

data class LayoutElement(
    val cx: Float,   // center X as fraction of screen width (0.0-1.0)
    val cy: Float,   // center Y as fraction of screen height (0.0-1.0)
    val scale: Float = 1.0f  // size multiplier
)
