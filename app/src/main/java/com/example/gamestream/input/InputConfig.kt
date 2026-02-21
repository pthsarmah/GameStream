package com.example.gamestream.input

import org.json.JSONObject

data class InputConfig(
    val name: String,
    val mappings: MutableMap<VirtualButton, String>,
    val layout: MutableMap<String, LayoutElement> = createDefaultLayout()
) {
    fun resolveKeyCode(button: VirtualButton): Int? {
        val keyName = mappings[button] ?: return null
        return PcKeyMap.resolve(keyName)
    }

    fun toJson(): JSONObject {
        val obj = JSONObject()
        obj.put("name", name)
        val m = JSONObject()
        for ((btn, key) in mappings) {
            m.put(btn.name, key)
        }
        obj.put("mappings", m)

        val layoutObj = JSONObject()
        for ((id, elem) in layout) {
            val elemObj = JSONObject()
            elemObj.put("cx", elem.cx.toDouble())
            elemObj.put("cy", elem.cy.toDouble())
            elemObj.put("scale", elem.scale.toDouble())
            layoutObj.put(id, elemObj)
        }
        obj.put("layout", layoutObj)

        return obj
    }

    companion object {
        // Groups — stored under these keys (angle-based detection preserved)
        // Individual buttons stored under their VirtualButton.name
        const val DPAD_KEY = "DPAD"
        const val LEFT_STICK_KEY = "LEFT_STICK"
        const val RIGHT_STICK_KEY = "RIGHT_STICK"

        fun fromJson(json: JSONObject): InputConfig {
            val name = json.getString("name")
            val m = json.getJSONObject("mappings")
            val mappings = mutableMapOf<VirtualButton, String>()
            for (key in m.keys()) {
                val btn = try { VirtualButton.valueOf(key) } catch (_: Exception) { continue }
                mappings[btn] = m.getString(key)
            }

            val layout = createDefaultLayout()
            if (json.has("layout")) {
                val layoutObj = json.getJSONObject("layout")
                for (key in layoutObj.keys()) {
                    val elemObj = layoutObj.getJSONObject(key)
                    layout[key] = LayoutElement(
                        cx = elemObj.getDouble("cx").toFloat(),
                        cy = elemObj.getDouble("cy").toFloat(),
                        scale = if (elemObj.has("scale")) elemObj.getDouble("scale").toFloat() else 1.0f
                    )
                }
            }

            return InputConfig(name, mappings, layout)
        }

        fun createDefault(): InputConfig {
            val m = mutableMapOf(
                VirtualButton.DPAD_UP to "W",
                VirtualButton.DPAD_DOWN to "S",
                VirtualButton.DPAD_LEFT to "A",
                VirtualButton.DPAD_RIGHT to "D",
                VirtualButton.FACE_A to "J",
                VirtualButton.FACE_B to "K",
                VirtualButton.FACE_X to "U",
                VirtualButton.FACE_Y to "I",
                VirtualButton.L1 to "Q",
                VirtualButton.L2 to "E",
                VirtualButton.R1 to "O",
                VirtualButton.R2 to "P",
                VirtualButton.LEFT_STICK_UP to "UP",
                VirtualButton.LEFT_STICK_DOWN to "DOWN",
                VirtualButton.LEFT_STICK_LEFT to "LEFT",
                VirtualButton.LEFT_STICK_RIGHT to "RIGHT",
                VirtualButton.RIGHT_STICK_UP to "HOME",
                VirtualButton.RIGHT_STICK_DOWN to "END",
                VirtualButton.RIGHT_STICK_LEFT to "DELETE",
                VirtualButton.RIGHT_STICK_RIGHT to "PAGE_DOWN",
                VirtualButton.LEFT_STICK_CLICK to "F",
                VirtualButton.RIGHT_STICK_CLICK to "H",
                VirtualButton.START to "ENTER",
                VirtualButton.SELECT to "ESC",
            )
            return InputConfig("default", m)
        }

        fun createDefaultLayout(): MutableMap<String, LayoutElement> = mutableMapOf(
            // D-pad as a group
            DPAD_KEY to LayoutElement(0.13f, 0.38f),

            // Face buttons — individual
            VirtualButton.FACE_Y.name to LayoutElement(0.87f, 0.24f),
            VirtualButton.FACE_A.name to LayoutElement(0.87f, 0.52f),
            VirtualButton.FACE_X.name to LayoutElement(0.805f, 0.38f),
            VirtualButton.FACE_B.name to LayoutElement(0.935f, 0.38f),

            // Left stick as a group
            LEFT_STICK_KEY to LayoutElement(0.13f, 0.78f),

            // Right stick as a group
            RIGHT_STICK_KEY to LayoutElement(0.87f, 0.78f),

            // Shoulders — individual
            VirtualButton.L1.name to LayoutElement(0.10f, 0.08f),
            VirtualButton.L2.name to LayoutElement(0.22f, 0.08f),
            VirtualButton.R1.name to LayoutElement(0.90f, 0.08f),
            VirtualButton.R2.name to LayoutElement(0.78f, 0.08f),

            // Start/Select — individual
            VirtualButton.START.name  to LayoutElement(0.57f, 0.92f),
            VirtualButton.SELECT.name to LayoutElement(0.43f, 0.92f),
        )
    }
}
