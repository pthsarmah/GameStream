package com.example.gamestream.input

/**
 * Maps key name strings to Linux evdev keycodes (input-event-codes.h).
 * Used by InputConfig to resolve virtual button mappings to keycodes sent over UDP.
 */
object PcKeyMap {

    private val map = linkedMapOf(
        // Row 1 — number keys
        "ESC" to 1,
        "1" to 2,
        "2" to 3,
        "3" to 4,
        "4" to 5,
        "5" to 6,
        "6" to 7,
        "7" to 8,
        "8" to 9,
        "9" to 10,
        "0" to 11,
        "MINUS" to 12,
        "EQUAL" to 13,
        "BACKSPACE" to 14,

        // Row 2
        "TAB" to 15,
        "Q" to 16,
        "W" to 17,
        "E" to 18,
        "R" to 19,
        "T" to 20,
        "Y" to 21,
        "U" to 22,
        "I" to 23,
        "O" to 24,
        "P" to 25,

        // Row 3
        "A" to 30,
        "S" to 31,
        "D" to 32,
        "F" to 33,
        "G" to 34,
        "H" to 35,
        "J" to 36,
        "K" to 37,
        "L" to 38,
        "SEMICOLON" to 39,

        // Row 4
        "LEFT_SHIFT" to 42,
        "Z" to 44,
        "X" to 45,
        "C" to 46,
        "V" to 47,
        "B" to 48,
        "N" to 49,
        "M" to 50,
        "COMMA" to 51,
        "DOT" to 52,
        "SLASH" to 53,
        "RIGHT_SHIFT" to 54,

        // Bottom row
        "LEFT_CTRL" to 29,
        "LEFT_ALT" to 56,
        "SPACE" to 57,
        "RIGHT_ALT" to 100,
        "RIGHT_CTRL" to 97,

        // Arrow keys
        "UP" to 103,
        "DOWN" to 108,
        "LEFT" to 105,
        "RIGHT" to 106,

        // Function keys
        "F1" to 59,
        "F2" to 60,
        "F3" to 61,
        "F4" to 62,
        "F5" to 63,
        "F6" to 64,
        "F7" to 65,
        "F8" to 66,
        "F9" to 67,
        "F10" to 68,
        "F11" to 87,
        "F12" to 88,

        // Misc
        "ENTER" to 28,
        "DELETE" to 111,
        "HOME" to 102,
        "END" to 107,
        "PAGE_UP" to 104,
        "PAGE_DOWN" to 109,
        "INSERT" to 110,

        // Mouse buttons (evdev BTN_* codes — routed as mouse events, not key events)
        "MOUSE_LEFT"   to 0x110,
        "MOUSE_RIGHT"  to 0x111,
        "MOUSE_MIDDLE" to 0x112,
    )

    /** All available key names, sorted for display in picker dialogs. */
    val keyNames: List<String> = map.keys.toList()

    /** Resolve a key name to its Linux evdev keycode, or null if unknown. */
    fun resolve(keyName: String): Int? = map[keyName]
}
