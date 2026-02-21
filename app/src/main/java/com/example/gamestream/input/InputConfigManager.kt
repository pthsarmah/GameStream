package com.example.gamestream.input

import android.content.Context
import java.io.File

class InputConfigManager(private val context: Context) {

    private val configDir: File
        get() = File(context.filesDir, "input_configs").also { it.mkdirs() }

    private val prefs
        get() = context.getSharedPreferences("gamestream_input", Context.MODE_PRIVATE)

    var activeConfigName: String
        get() = prefs.getString("active_config", "default") ?: "default"
        set(value) { prefs.edit().putString("active_config", value).apply() }

    var hostIp: String
        get() = prefs.getString("host_ip", "192.168.1.100") ?: "192.168.1.100"
        set(value) { prefs.edit().putString("host_ip", value).apply() }

    fun loadActiveConfig(): InputConfig {
        return loadConfig(activeConfigName) ?: InputConfig.createDefault().also { saveConfig(it) }
    }

    fun loadConfig(name: String): InputConfig? {
        val file = File(configDir, "$name.json")
        if (!file.exists()) return null
        return try {
            val json = org.json.JSONObject(file.readText())
            InputConfig.fromJson(json)
        } catch (_: Exception) {
            null
        }
    }

    fun saveConfig(config: InputConfig) {
        val file = File(configDir, "${config.name}.json")
        file.writeText(config.toJson().toString(2))
    }

    fun deleteConfig(name: String): Boolean {
        if (name == "default") return false
        val file = File(configDir, "$name.json")
        val deleted = file.delete()
        if (activeConfigName == name) {
            activeConfigName = "default"
        }
        return deleted
    }

    fun listConfigNames(): List<String> {
        val files = configDir.listFiles { f -> f.extension == "json" } ?: emptyArray()
        val names = files.map { it.nameWithoutExtension }.sorted().toMutableList()
        if ("default" !in names) names.add(0, "default")
        return names
    }
}
