package com.example.gamestream

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import com.example.gamestream.input.GamepadOverlayView
import com.example.gamestream.input.InputConfig
import com.example.gamestream.input.InputConfigManager
import com.example.gamestream.input.InputSender
import com.example.gamestream.input.LayoutElement
import com.example.gamestream.input.VirtualButton

class MainActivity : AppCompatActivity(), SurfaceHolder.Callback {

    private lateinit var surfaceView: SurfaceView
    private lateinit var overlayView: GamepadOverlayView
    private lateinit var configManager: InputConfigManager
    private lateinit var inputSender: InputSender
    private var currentConfig: InputConfig? = null

    @Volatile
    private var streaming = false
    private var surfaceSized = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        surfaceView = findViewById(R.id.surface_view)
        surfaceView.holder.addCallback(this)

        overlayView = findViewById(R.id.gamepad_overlay)
        overlayView.videoAspect = VIDEO_WIDTH.toFloat() / VIDEO_HEIGHT.toFloat()
        configManager = InputConfigManager(this)
        inputSender = InputSender()

        overlayView.inputListener = object : GamepadOverlayView.InputListener {
            override fun onButtonDown(button: VirtualButton) {
                val code = currentConfig?.resolveKeyCode(button) ?: return
                if (code >= 0x100) inputSender.sendMouseDown(code)
                else               inputSender.sendKeyDown(code)
            }

            override fun onButtonUp(button: VirtualButton) {
                val code = currentConfig?.resolveKeyCode(button) ?: return
                if (code >= 0x100) inputSender.sendMouseUp(code)
                else               inputSender.sendKeyUp(code)
            }

            override fun onMouseMove(dx: Float, dy: Float) {
                inputSender.sendMouseMove(dx.toInt(), dy.toInt())
            }

            override fun onMouseDown(btnCode: Int) {
                inputSender.sendMouseDown(btnCode)
            }

            override fun onMouseUp(btnCode: Int) {
                inputSender.sendMouseUp(btnCode)
            }

            override fun onTap(normX: Float, normY: Float) {
                inputSender.sendTap(normX, normY)
            }

            override fun onSettingsTap() {
                startActivity(Intent(this@MainActivity, InputConfigActivity::class.java))
            }

            override fun onSettingsLongPress() {
                overlayView.enterCustomizeMode()
            }

            override fun onLayoutChanged(layout: Map<String, LayoutElement>) {
                val config = currentConfig ?: return
                config.layout.clear()
                config.layout.putAll(layout)
                configManager.saveConfig(config)
            }
        }

        hideSystemUI()
    }

    override fun onResume() {
        super.onResume()
        hideSystemUI()
        reloadConfig()
        // Surface survives pause/resume, so surfaceChanged won't fire again.
        // Restart streaming here if the surface is already sized and valid.
        if (surfaceSized && !streaming) {
            val surface = surfaceView.holder.surface
            if (surface != null && surface.isValid) {
                startStreaming(surface)
            }
        }
    }

    override fun onPause() {
        super.onPause()
        stopStreaming()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopStreaming()
        inputSender.shutdown()
    }

    private fun reloadConfig() {
        currentConfig = configManager.loadActiveConfig()
        val ip = configManager.hostIp
        inputSender.start(ip)
        // Apply layout from config to overlay
        currentConfig?.layout?.let { overlayView.layoutConfig = it }
    }

    // --- SurfaceHolder.Callback ---

    override fun surfaceCreated(holder: SurfaceHolder) {
        // Don't start streaming yet — wait for surfaceChanged to confirm
        // the surface has been sized to the correct aspect ratio.
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        val parent = surfaceView.parent as? ViewGroup ?: return
        val parentW = parent.width
        val parentH = parent.height
        if (parentW == 0 || parentH == 0) return

        val videoAspect = VIDEO_WIDTH.toFloat() / VIDEO_HEIGHT.toFloat()
        val containerAspect = parentW.toFloat() / parentH.toFloat()

        val targetW: Int
        val targetH: Int
        if (containerAspect > videoAspect) {
            targetH = parentH
            targetW = (parentH * videoAspect).toInt()
        } else {
            targetW = parentW
            targetH = (parentW / videoAspect).toInt()
        }

        // Only resize if dimensions actually differ — prevents infinite loop
        if (width != targetW || height != targetH) {
            surfaceSized = false
            val lp = surfaceView.layoutParams as FrameLayout.LayoutParams
            lp.width = targetW
            lp.height = targetH
            lp.gravity = Gravity.CENTER
            surfaceView.layoutParams = lp
            return  // surfaceChanged will fire again with the new size
        }

        // Surface is correctly sized — start streaming if not already
        surfaceSized = true
        val surface = holder.surface
        if (surface == null || !surface.isValid) {
            Log.e(TAG, "surfaceChanged: surface is null or invalid")
            return
        }
        if (!streaming) {
            startStreaming(surface)
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        stopStreaming()
        surfaceSized = false
    }

    // --- Streaming lifecycle ---

    private fun startStreaming(surface: Surface) {
        if (streaming) {
            Log.w(TAG, "startStreaming: already streaming, restarting")
            stopStreaming()
        }
        try {
            nativeStart(surface)
            streaming = true
        } catch (e: UnsatisfiedLinkError) {
            Log.e(TAG, "Native library not loaded", e)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start streaming", e)
        }
    }

    private fun stopStreaming() {
        if (!streaming) return
        try {
            nativeStop()
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping streaming", e)
        } finally {
            streaming = false
        }
    }

    // --- Immersive Mode ---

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

    // --- JNI ---

    private external fun nativeStart(surface: Surface)
    private external fun nativeStop()

    companion object {
        private const val TAG = "GameStream"
        private const val VIDEO_WIDTH = 1920
        private const val VIDEO_HEIGHT = 1080

        init {
            System.loadLibrary("gamestream")
        }
    }
}
