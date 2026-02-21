package com.example.gamestream

import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.example.gamestream.input.InputConfig
import com.example.gamestream.input.InputConfigManager
import com.example.gamestream.input.PcKeyMap
import com.example.gamestream.input.VirtualButton

class InputConfigActivity : AppCompatActivity() {

    private lateinit var configManager: InputConfigManager
    private lateinit var editHostIp: EditText
    private lateinit var spinnerProfile: Spinner
    private lateinit var mappingContainer: LinearLayout
    private lateinit var btnNewProfile: Button
    private lateinit var btnDeleteProfile: Button
    private lateinit var btnSave: Button
    private lateinit var btnCancel: Button

    private var currentConfig: InputConfig? = null
    private val mappingRows = mutableMapOf<VirtualButton, TextView>()
    private var suppressSpinnerCallback = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_input_config)
        hideSystemUI()

        configManager = InputConfigManager(this)

        editHostIp = findViewById(R.id.edit_host_ip)
        spinnerProfile = findViewById(R.id.spinner_profile)
        mappingContainer = findViewById(R.id.mapping_container)
        btnNewProfile = findViewById(R.id.btn_new_profile)
        btnDeleteProfile = findViewById(R.id.btn_delete_profile)
        btnSave = findViewById(R.id.btn_save)
        btnCancel = findViewById(R.id.btn_cancel)

        editHostIp.setText(configManager.hostIp)

        setupProfileSpinner()
        setupButtons()
    }

    private fun setupProfileSpinner() {
        refreshSpinner()
        spinnerProfile.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                if (suppressSpinnerCallback) {
                    suppressSpinnerCallback = false
                    return
                }
                val name = spinnerProfile.selectedItem as? String ?: return
                loadProfile(name)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    private fun refreshSpinner() {
        val names = configManager.listConfigNames()
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, names)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        suppressSpinnerCallback = true
        spinnerProfile.adapter = adapter

        val activeIdx = names.indexOf(configManager.activeConfigName).coerceAtLeast(0)
        spinnerProfile.setSelection(activeIdx)
        loadProfile(names[activeIdx])
    }

    private fun loadProfile(name: String) {
        val config = configManager.loadConfig(name) ?: InputConfig.createDefault()
        currentConfig = config
        buildMappingRows(config)
    }

    private fun buildMappingRows(config: InputConfig) {
        mappingContainer.removeAllViews()
        mappingRows.clear()

        for (btn in VirtualButton.entries) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 4, 0, 4)
            }

            val label = TextView(this).apply {
                text = btn.label
                setTextColor(0xFFCCCCCC.toInt())
                textSize = 14f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val keyLabel = TextView(this).apply {
                text = config.mappings[btn] ?: "(none)"
                setTextColor(0xFFFFFFFF.toInt())
                textSize = 14f
                setBackgroundColor(0xFF2A2A3E.toInt())
                setPadding(16, 8, 16, 8)
                setOnClickListener { showKeyPicker(btn, this) }
            }

            mappingRows[btn] = keyLabel
            row.addView(label)
            row.addView(keyLabel)
            mappingContainer.addView(row)
        }
    }

    private fun showKeyPicker(button: VirtualButton, display: TextView) {
        val keys = PcKeyMap.keyNames.toTypedArray()
        val currentKey = currentConfig?.mappings?.get(button)
        val checkedIdx = if (currentKey != null) PcKeyMap.keyNames.indexOf(currentKey) else -1

        AlertDialog.Builder(this)
            .setTitle("Key for ${button.label}")
            .setSingleChoiceItems(keys, checkedIdx) { dialog, which ->
                val selected = keys[which]
                currentConfig?.mappings?.set(button, selected)
                display.text = selected
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun setupButtons() {
        btnNewProfile.setOnClickListener {
            val input = EditText(this).apply {
                hint = "Profile name"
                setTextColor(0xFFFFFFFF.toInt())
            }
            AlertDialog.Builder(this)
                .setTitle("New Profile")
                .setView(input)
                .setPositiveButton("Create") { _, _ ->
                    val name = input.text.toString().trim()
                    if (name.isNotEmpty()) {
                        val newConfig = InputConfig.createDefault().copy(name = name)
                        configManager.saveConfig(newConfig)
                        configManager.activeConfigName = name
                        refreshSpinner()
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        btnDeleteProfile.setOnClickListener {
            val name = spinnerProfile.selectedItem as? String ?: return@setOnClickListener
            if (name == "default") return@setOnClickListener
            AlertDialog.Builder(this)
                .setTitle("Delete \"$name\"?")
                .setPositiveButton("Delete") { _, _ ->
                    configManager.deleteConfig(name)
                    refreshSpinner()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        btnSave.setOnClickListener {
            configManager.hostIp = editHostIp.text.toString().trim()
            currentConfig?.let { config ->
                configManager.saveConfig(config)
                configManager.activeConfigName = config.name
            }
            finish()
        }

        btnCancel.setOnClickListener {
            finish()
        }
    }

    private fun hideSystemUI() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            )
        }
    }
}
