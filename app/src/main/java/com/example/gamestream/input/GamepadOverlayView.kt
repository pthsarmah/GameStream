package com.example.gamestream.input

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.PointF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.atan2
import kotlin.math.hypot

class GamepadOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    interface InputListener {
        fun onButtonDown(button: VirtualButton)
        fun onButtonUp(button: VirtualButton)
        fun onMouseMove(dx: Float, dy: Float)
        fun onMouseDown(btnCode: Int)
        fun onMouseUp(btnCode: Int)
        fun onTap(normX: Float, normY: Float)
        fun onSettingsTap()
        fun onSettingsLongPress()
        fun onLayoutChanged(layout: Map<String, LayoutElement>)
    }

    var inputListener: InputListener? = null

    private val pointerButtons = mutableMapOf<Int, MutableSet<VirtualButton>>()
    private val pressedButtons = mutableSetOf<VirtualButton>()
    private val mousePointers = mutableMapOf<Int, PointF>()

    // Tap / hold detection for non-button touches
    private val handler        = Handler(Looper.getMainLooper())
    private val tapDownTime    = mutableMapOf<Int, Long>()
    private val tapDownPos     = mutableMapOf<Int, PointF>()
    private val holdRunnables  = mutableMapOf<Int, Runnable>()
    private val holdingPointers = mutableSetOf<Int>()
    private val TAP_MAX_MS = 200L
    private val TAP_MAX_PX = 30f

    var layoutConfig: Map<String, LayoutElement> = InputConfig.createDefaultLayout()
        set(value) {
            field = value
            if (w > 0f && h > 0f) { computeLayout(); invalidate() }
        }

    // Customize mode
    var customizeMode: Boolean = false
        set(value) {
            field = value
            if (!value) { activeKey = null; pinchBaseScale = null; pinchBaseSpan = null }
            invalidate()
        }

    private var activeKey: String? = null
    private var mutableLayout = mutableMapOf<String, LayoutElement>()
    private var pinchBaseScale: Float? = null
    private var pinchBaseSpan: Float? = null

    // Gear long-press
    private var gearDownTime: Long = 0L
    private var gearPointerId: Int = -1
    private val longPressThresholdMs = 500L

    @Suppress("DEPRECATION")
    private val vibrator: Vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
    } else {
        context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
    }

    @Suppress("DEPRECATION")
    private fun hapticTick() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createOneShot(15, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            vibrator.vibrate(15)
        }
    }

    // --- Paints ---
    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(100, 255, 255, 255); style = Paint.Style.STROKE; strokeWidth = 3f
    }
    private val pressedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(160, 60, 120, 255); style = Paint.Style.FILL
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 255, 255, 255); textAlign = Paint.Align.CENTER
    }
    private val gearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(80, 255, 255, 255); style = Paint.Style.STROKE; strokeWidth = 2f
    }
    private val customizePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(180, 255, 200, 50); style = Paint.Style.STROKE; strokeWidth = 4f
        pathEffect = DashPathEffect(floatArrayOf(12f, 8f), 0f)
    }
    private val customizeActivePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(200, 100, 255, 100); style = Paint.Style.STROKE; strokeWidth = 5f
    }
    private val customizeLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(200, 255, 200, 50); textAlign = Paint.Align.CENTER
    }
    private val doneBtnPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(200, 60, 180, 60); style = Paint.Style.FILL
    }
    private val doneBtnTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(240, 255, 255, 255); textAlign = Paint.Align.CENTER
    }
    private val resetBtnPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(200, 180, 60, 60); style = Paint.Style.FILL
    }

    // --- Computed layout ---
    private var w = 0f; private var h = 0f
    private var btnRadius = 0f; private var smallBtnRadius = 0f
    private var shoulderW = 0f; private var shoulderH = 0f; private var gearRadius = 0f

    // Per-button computed pixel rects (for individually placed buttons only)
    private data class ButtonRect(val cx: Float, val cy: Float, val radius: Float)
    private val buttonRects = mutableMapOf<VirtualButton, ButtonRect>()

    // D-pad group
    private var dpadCx = 0f; private var dpadCy = 0f
    private var dpadScale = 1f; private var dpadSpacing = 0f

    // Left stick group
    private var lsCx = 0f; private var lsCy = 0f
    private var lsScale = 1f; private var lsRadius = 0f

    // Right stick group
    private var rsCx = 0f; private var rsCy = 0f
    private var rsScale = 1f; private var rsRadius = 0f

    // Gear / Done / Reset
    private var gearCx = 0f; private var gearCy = 0f
    private var doneBtnCx = 0f; private var doneBtnCy = 0f; private var doneBtnR = 0f
    private var resetBtnCx = 0f; private var resetBtnCy = 0f; private var resetBtnR = 0f

    // Tap zone — the video content rectangle (aspect-ratio-preserved sub-rect of the view).
    // Tap coordinates are normalized within this region so they map 1:1 to PC screen position.
    var videoAspect: Float = 16f / 9f
        set(value) { field = value; if (w > 0f && h > 0f) computeLayout() }
    private var tapZoneLeft   = 0f
    private var tapZoneTop    = 0f
    private var tapZoneRight  = 0f
    private var tapZoneBottom = 0f

    // Button sets for group membership
    private val dpadButtons = setOf(
        VirtualButton.DPAD_UP, VirtualButton.DPAD_DOWN,
        VirtualButton.DPAD_LEFT, VirtualButton.DPAD_RIGHT
    )
    private val leftStickButtons = setOf(
        VirtualButton.LEFT_STICK_UP, VirtualButton.LEFT_STICK_DOWN,
        VirtualButton.LEFT_STICK_LEFT, VirtualButton.LEFT_STICK_RIGHT,
        VirtualButton.LEFT_STICK_CLICK
    )
    private val rightStickButtons = setOf(
        VirtualButton.RIGHT_STICK_UP, VirtualButton.RIGHT_STICK_DOWN,
        VirtualButton.RIGHT_STICK_LEFT, VirtualButton.RIGHT_STICK_RIGHT,
        VirtualButton.RIGHT_STICK_CLICK
    )
    private val groupedButtons = dpadButtons + leftStickButtons + rightStickButtons
    private val shoulderButtons = setOf(
        VirtualButton.L1, VirtualButton.L2, VirtualButton.R1, VirtualButton.R2
    )

    override fun onSizeChanged(newW: Int, newH: Int, oldW: Int, oldH: Int) {
        super.onSizeChanged(newW, newH, oldW, oldH)
        w = newW.toFloat(); h = newH.toFloat()
        computeLayout()
    }

    private fun computeLayout() {
        val layout = if (customizeMode) mutableLayout else layoutConfig

        btnRadius = h * 0.07f
        smallBtnRadius = h * 0.045f
        shoulderW = w * 0.07f
        shoulderH = h * 0.075f
        gearRadius = h * 0.03f
        textPaint.textSize = btnRadius * 0.7f
        customizeLabelPaint.textSize = btnRadius * 0.5f
        doneBtnTextPaint.textSize = h * 0.03f

        // --- D-pad group ---
        val dpadElem = layout[InputConfig.DPAD_KEY] ?: LayoutElement(0.13f, 0.38f)
        dpadCx = dpadElem.cx * w; dpadCy = dpadElem.cy * h; dpadScale = dpadElem.scale
        dpadSpacing = btnRadius * 2.0f * dpadScale
        val dpadBtnR = btnRadius * dpadScale
        buttonRects[VirtualButton.DPAD_UP]    = ButtonRect(dpadCx, dpadCy - dpadSpacing, dpadBtnR)
        buttonRects[VirtualButton.DPAD_DOWN]  = ButtonRect(dpadCx, dpadCy + dpadSpacing, dpadBtnR)
        buttonRects[VirtualButton.DPAD_LEFT]  = ButtonRect(dpadCx - dpadSpacing, dpadCy, dpadBtnR)
        buttonRects[VirtualButton.DPAD_RIGHT] = ButtonRect(dpadCx + dpadSpacing, dpadCy, dpadBtnR)

        // --- Left stick group ---
        val lsElem = layout[InputConfig.LEFT_STICK_KEY] ?: LayoutElement(0.13f, 0.78f)
        lsCx = lsElem.cx * w; lsCy = lsElem.cy * h; lsScale = lsElem.scale
        lsRadius = h * 0.12f * lsScale
        val lsSmallR = smallBtnRadius * lsScale
        buttonRects[VirtualButton.LEFT_STICK_UP]    = ButtonRect(lsCx, lsCy - lsRadius * 0.6f, lsRadius * 0.4f)
        buttonRects[VirtualButton.LEFT_STICK_DOWN]  = ButtonRect(lsCx, lsCy + lsRadius * 0.6f, lsRadius * 0.4f)
        buttonRects[VirtualButton.LEFT_STICK_LEFT]  = ButtonRect(lsCx - lsRadius * 0.6f, lsCy, lsRadius * 0.4f)
        buttonRects[VirtualButton.LEFT_STICK_RIGHT] = ButtonRect(lsCx + lsRadius * 0.6f, lsCy, lsRadius * 0.4f)
        buttonRects[VirtualButton.LEFT_STICK_CLICK] = ButtonRect(lsCx, lsCy, lsSmallR)

        // --- Right stick group ---
        val rsElem = layout[InputConfig.RIGHT_STICK_KEY] ?: LayoutElement(0.87f, 0.78f)
        rsCx = rsElem.cx * w; rsCy = rsElem.cy * h; rsScale = rsElem.scale
        rsRadius = h * 0.12f * rsScale
        val rsSmallR = smallBtnRadius * rsScale
        buttonRects[VirtualButton.RIGHT_STICK_UP]    = ButtonRect(rsCx, rsCy - rsRadius * 0.6f, rsRadius * 0.4f)
        buttonRects[VirtualButton.RIGHT_STICK_DOWN]  = ButtonRect(rsCx, rsCy + rsRadius * 0.6f, rsRadius * 0.4f)
        buttonRects[VirtualButton.RIGHT_STICK_LEFT]  = ButtonRect(rsCx - rsRadius * 0.6f, rsCy, rsRadius * 0.4f)
        buttonRects[VirtualButton.RIGHT_STICK_RIGHT] = ButtonRect(rsCx + rsRadius * 0.6f, rsCy, rsRadius * 0.4f)
        buttonRects[VirtualButton.RIGHT_STICK_CLICK] = ButtonRect(rsCx, rsCy, rsSmallR)

        // --- Individual buttons ---
        for (btn in VirtualButton.entries) {
            if (btn in groupedButtons) continue
            val elem = layout[btn.name] ?: continue
            val baseR = when (btn) {
                in shoulderButtons -> shoulderH / 2
                VirtualButton.START, VirtualButton.SELECT -> smallBtnRadius
                else -> btnRadius
            }
            buttonRects[btn] = ButtonRect(elem.cx * w, elem.cy * h, baseR * elem.scale)
        }

        // Gear / Done / Reset
        gearCx = w * 0.50f; gearCy = h * 0.06f
        doneBtnR = h * 0.04f; doneBtnCx = w * 0.50f; doneBtnCy = h * 0.06f
        resetBtnCx = w * 0.50f; resetBtnCy = h * 0.14f; resetBtnR = h * 0.035f

        // Tap zone: the centered sub-rectangle that the video occupies after aspect-ratio scaling.
        // A tap anywhere in this rectangle maps proportionally to the full PC screen.
        val screenAspect = w / h
        val tapW: Float; val tapH: Float
        if (screenAspect > videoAspect) {
            // Screen wider than video → pillarbox: bars on left and right
            tapH = h; tapW = h * videoAspect
        } else {
            // Screen taller than video → letterbox: bars on top and bottom
            tapW = w; tapH = w / videoAspect
        }
        tapZoneLeft   = (w - tapW) / 2f
        tapZoneTop    = (h - tapH) / 2f
        tapZoneRight  = tapZoneLeft + tapW
        tapZoneBottom = tapZoneTop  + tapH
    }

    // --- Drawing ---

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        // D-pad group
        val dpadOuterR = dpadSpacing + btnRadius * dpadScale
        canvas.drawCircle(dpadCx, dpadCy, dpadOuterR,
            if (customizeMode) customizeOutline(InputConfig.DPAD_KEY) else outlinePaint)
        canvas.drawCircle(dpadCx, dpadCy, dpadOuterR * 0.15f, outlinePaint)
        for (btn in dpadButtons) {
            val r = buttonRects[btn] ?: continue
            drawCircleBtn(canvas, r.cx, r.cy, r.radius, buttonLabel(btn), btn)
        }
        val diagR = dpadSpacing * 0.7f; val diagDot = btnRadius * dpadScale * 0.15f
        for (deg in arrayOf(45.0, 135.0, 225.0, 315.0)) {
            val rad = Math.toRadians(deg)
            canvas.drawCircle(dpadCx + (Math.cos(rad) * diagR).toFloat(),
                dpadCy - (Math.sin(rad) * diagR).toFloat(), diagDot, outlinePaint)
        }
        if (customizeMode) canvas.drawText("D-Pad", dpadCx, dpadCy + dpadOuterR + customizeLabelPaint.textSize, customizeLabelPaint)

        // Left stick group
        drawStickGroup(canvas, lsCx, lsCy, lsRadius, InputConfig.LEFT_STICK_KEY, "L Stick",
            VirtualButton.LEFT_STICK_UP, VirtualButton.LEFT_STICK_DOWN,
            VirtualButton.LEFT_STICK_LEFT, VirtualButton.LEFT_STICK_RIGHT,
            VirtualButton.LEFT_STICK_CLICK)

        // Right stick group
        drawStickGroup(canvas, rsCx, rsCy, rsRadius, InputConfig.RIGHT_STICK_KEY, "R Stick",
            VirtualButton.RIGHT_STICK_UP, VirtualButton.RIGHT_STICK_DOWN,
            VirtualButton.RIGHT_STICK_LEFT, VirtualButton.RIGHT_STICK_RIGHT,
            VirtualButton.RIGHT_STICK_CLICK)

        // Individual buttons
        for (btn in VirtualButton.entries) {
            if (btn in groupedButtons) continue
            val r = buttonRects[btn] ?: continue
            if (btn in shoulderButtons) {
                drawShoulderBtn(canvas, r.cx, r.cy, r.radius, buttonLabel(btn), btn)
            } else {
                drawCircleBtn(canvas, r.cx, r.cy, r.radius, buttonLabel(btn), btn)
            }
            if (customizeMode) {
                canvas.drawCircle(r.cx, r.cy, r.radius * 1.4f, customizeOutline(btn.name))
            }
        }

        // Gear / Done / Reset
        if (customizeMode) {
            canvas.drawCircle(doneBtnCx, doneBtnCy, doneBtnR, doneBtnPaint)
            canvas.drawText("Done", doneBtnCx, doneBtnCy + doneBtnTextPaint.textSize * 0.35f, doneBtnTextPaint)
            val savedSize = doneBtnTextPaint.textSize
            doneBtnTextPaint.textSize = h * 0.025f
            canvas.drawCircle(resetBtnCx, resetBtnCy, resetBtnR, resetBtnPaint)
            canvas.drawText("Reset", resetBtnCx, resetBtnCy + doneBtnTextPaint.textSize * 0.35f, doneBtnTextPaint)
            doneBtnTextPaint.textSize = savedSize
        } else {
            drawGear(canvas, gearCx, gearCy)
        }
    }

    private fun drawStickGroup(
        canvas: Canvas, cx: Float, cy: Float, radius: Float,
        layoutKey: String, label: String,
        up: VirtualButton, down: VirtualButton, left: VirtualButton, right: VirtualButton,
        click: VirtualButton
    ) {
        val anyPressed = !customizeMode && (up in pressedButtons || down in pressedButtons ||
                left in pressedButtons || right in pressedButtons)
        if (anyPressed) canvas.drawCircle(cx, cy, radius, pressedPaint)
        canvas.drawCircle(cx, cy, radius,
            if (customizeMode) customizeOutline(layoutKey) else outlinePaint)
        canvas.drawCircle(cx, cy, radius * 0.25f, outlinePaint)
        val clickRect = buttonRects[click]
        if (clickRect != null) drawCircleBtn(canvas, clickRect.cx, clickRect.cy, clickRect.radius, buttonLabel(click), click)
        if (customizeMode) canvas.drawText(label, cx, cy + radius + customizeLabelPaint.textSize, customizeLabelPaint)
    }

    private fun customizeOutline(key: String): Paint =
        if (activeKey == key) customizeActivePaint else customizePaint

    private fun drawCircleBtn(canvas: Canvas, cx: Float, cy: Float, r: Float, label: String, btn: VirtualButton) {
        if (!customizeMode && btn in pressedButtons) canvas.drawCircle(cx, cy, r, pressedPaint)
        canvas.drawCircle(cx, cy, r, outlinePaint)
        canvas.drawText(label, cx, cy + textPaint.textSize * 0.35f, textPaint)
    }

    private fun drawShoulderBtn(canvas: Canvas, cx: Float, cy: Float, r: Float, label: String, btn: VirtualButton) {
        val sw = r * 2.5f; val sh = r * 2f
        val left = cx - sw / 2; val top = cy - sh / 2
        if (!customizeMode && btn in pressedButtons) {
            canvas.drawRoundRect(left, top, left + sw, top + sh, 8f, 8f, pressedPaint)
        }
        canvas.drawRoundRect(left, top, left + sw, top + sh, 8f, 8f, outlinePaint)
        canvas.drawText(label, cx, cy + textPaint.textSize * 0.35f, textPaint)
    }

    private fun drawGear(canvas: Canvas, cx: Float, cy: Float) {
        val r = gearRadius
        canvas.drawCircle(cx, cy, r, gearPaint)
        canvas.drawCircle(cx, cy, r * 0.5f, gearPaint)
        for (i in 0 until 8) {
            val angle = Math.toRadians(i * 45.0)
            val cos = Math.cos(angle).toFloat(); val sin = Math.sin(angle).toFloat()
            canvas.drawLine(cx + cos * r * 0.7f, cy + sin * r * 0.7f,
                cx + cos * r * 1.3f, cy + sin * r * 1.3f, gearPaint)
        }
    }

    private fun buttonLabel(btn: VirtualButton): String = when (btn) {
        VirtualButton.DPAD_UP -> "↑"; VirtualButton.DPAD_DOWN -> "↓"
        VirtualButton.DPAD_LEFT -> "←"; VirtualButton.DPAD_RIGHT -> "→"
        VirtualButton.FACE_A -> "A"; VirtualButton.FACE_B -> "B"
        VirtualButton.FACE_X -> "X"; VirtualButton.FACE_Y -> "Y"
        VirtualButton.L1 -> "L1"; VirtualButton.L2 -> "L2"
        VirtualButton.R1 -> "R1"; VirtualButton.R2 -> "R2"
        VirtualButton.LEFT_STICK_UP -> "↑"; VirtualButton.LEFT_STICK_DOWN -> "↓"
        VirtualButton.LEFT_STICK_LEFT -> "←"; VirtualButton.LEFT_STICK_RIGHT -> "→"
        VirtualButton.LEFT_STICK_CLICK -> "L3"
        VirtualButton.RIGHT_STICK_UP -> "↑"; VirtualButton.RIGHT_STICK_DOWN -> "↓"
        VirtualButton.RIGHT_STICK_LEFT -> "←"; VirtualButton.RIGHT_STICK_RIGHT -> "→"
        VirtualButton.RIGHT_STICK_CLICK -> "R3"
        VirtualButton.START -> "Sta"; VirtualButton.SELECT -> "Sel"
    }

    // --- Mode entry/exit ---

    fun enterCustomizeMode() {
        mutableLayout = layoutConfig.toMutableMap()
        customizeMode = true
        computeLayout(); invalidate()
    }

    fun exitCustomizeMode(save: Boolean) {
        if (save) inputListener?.onLayoutChanged(mutableLayout.toMap())
        customizeMode = false
        computeLayout(); invalidate()
    }

    // --- Touch handling ---

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        return if (customizeMode) handleCustomizeTouch(event) else handleNormalTouch(event)
    }

    private fun handleNormalTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = event.actionIndex
                val pid = event.getPointerId(idx)
                val x = event.getX(idx); val y = event.getY(idx)

                if (hitTestGear(x, y)) {
                    gearDownTime = System.currentTimeMillis(); gearPointerId = pid; return true
                }

                val hits = hitTest(x, y)
                if (hits.isEmpty()) {
                    mousePointers[pid] = PointF(x, y)
                    tapDownTime[pid]   = System.currentTimeMillis()
                    tapDownPos[pid]    = PointF(x, y)
                    val holdRunnable = Runnable {
                        holdingPointers.add(pid)
                        tapDownTime.remove(pid)
                        tapDownPos.remove(pid)
                        inputListener?.onMouseDown(InputSender.BTN_LEFT)
                    }
                    holdRunnables[pid] = holdRunnable
                    handler.postDelayed(holdRunnable, TAP_MAX_MS)
                    return true
                }

                pointerButtons[pid] = hits.toMutableSet()
                var fired = false
                for (btn in hits) {
                    if (btn !in pressedButtons) { pressedButtons.add(btn); inputListener?.onButtonDown(btn); fired = true }
                }
                if (fired) hapticTick()
                invalidate()
            }

            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until event.pointerCount) {
                    val pid = event.getPointerId(i)
                    val x = event.getX(i); val y = event.getY(i)

                    val lastPos = mousePointers[pid]
                    if (lastPos != null) {
                        val dx = x - lastPos.x; val dy = y - lastPos.y
                        if (dx != 0f || dy != 0f) { inputListener?.onMouseMove(dx, dy); lastPos.set(x, y) }
                        // Cancel pending hold if finger drifted too far before timer fired
                        if (pid !in holdingPointers) {
                            val downPos = tapDownPos[pid]
                            if (downPos != null && hypot(x - downPos.x, y - downPos.y) > TAP_MAX_PX) {
                                holdRunnables.remove(pid)?.let { handler.removeCallbacks(it) }
                                tapDownTime.remove(pid)
                                tapDownPos.remove(pid)
                            }
                        }
                        continue
                    }
                    if (pid == gearPointerId) { if (!hitTestGear(x, y)) gearPointerId = -1; continue }

                    val newHits = hitTest(x, y)
                    val oldHits = pointerButtons[pid] ?: mutableSetOf()
                    var fired = false
                    for (btn in newHits) {
                        if (btn !in oldHits) {
                            oldHits.add(btn)
                            if (btn !in pressedButtons) { pressedButtons.add(btn); inputListener?.onButtonDown(btn); fired = true }
                        }
                    }
                    if (fired) hapticTick()
                    val released = oldHits.filter { it !in newHits }
                    for (btn in released) {
                        oldHits.remove(btn)
                        if (pointerButtons.none { (id, btns) -> id != pid && btn in btns }) {
                            pressedButtons.remove(btn); inputListener?.onButtonUp(btn)
                        }
                    }
                    pointerButtons[pid] = oldHits
                }
                invalidate()
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val idx = event.actionIndex; val pid = event.getPointerId(idx)
                if (mousePointers.remove(pid) != null) {
                    holdRunnables.remove(pid)?.let { handler.removeCallbacks(it) }
                    val upX = event.getX(idx); val upY = event.getY(idx)
                    if (holdingPointers.remove(pid)) {
                        // Finger was holding — release the button
                        inputListener?.onMouseUp(InputSender.BTN_LEFT)
                    } else {
                        // Finger lifted before hold timer — check for tap
                        val downTime = tapDownTime.remove(pid)
                        val downPos  = tapDownPos.remove(pid)
                        if (downTime != null && downPos != null) {
                            val elapsed = System.currentTimeMillis() - downTime
                            val dist = hypot(upX - downPos.x, upY - downPos.y)
                            if (elapsed < TAP_MAX_MS && dist < TAP_MAX_PX) {
                                val normX = ((upX - tapZoneLeft) / (tapZoneRight  - tapZoneLeft)).coerceIn(0f, 1f)
                            val normY = ((upY - tapZoneTop)  / (tapZoneBottom - tapZoneTop )).coerceIn(0f, 1f)
                            inputListener?.onTap(normX, normY)
                            }
                        }
                    }
                    return true
                }
                if (pid == gearPointerId) {
                    val elapsed = System.currentTimeMillis() - gearDownTime; gearPointerId = -1
                    if (elapsed >= longPressThresholdMs) inputListener?.onSettingsLongPress()
                    else inputListener?.onSettingsTap()
                    return true
                }
                val btns = pointerButtons.remove(pid) ?: emptySet()
                for (btn in btns) {
                    if (pointerButtons.none { (_, held) -> btn in held }) {
                        pressedButtons.remove(btn); inputListener?.onButtonUp(btn)
                    }
                }
                invalidate()
            }

            MotionEvent.ACTION_CANCEL -> {
                mousePointers.clear(); tapDownTime.clear(); tapDownPos.clear()
                for ((_, r) in holdRunnables) handler.removeCallbacks(r)
                holdRunnables.clear()
                for (pid in holdingPointers) inputListener?.onMouseUp(InputSender.BTN_LEFT)
                holdingPointers.clear()
                gearPointerId = -1
                for ((_, btns) in pointerButtons) {
                    for (btn in btns) { if (btn in pressedButtons) { pressedButtons.remove(btn); inputListener?.onButtonUp(btn) } }
                }
                pointerButtons.clear(); invalidate()
            }
        }
        return true
    }

    // --- Customize mode touch ---

    private fun handleCustomizeTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val x = event.getX(0); val y = event.getY(0)
                if (hypot(x - doneBtnCx, y - doneBtnCy) < doneBtnR * 1.5f) { exitCustomizeMode(true); return true }
                if (hypot(x - resetBtnCx, y - resetBtnCy) < resetBtnR * 1.5f) {
                    mutableLayout = InputConfig.createDefaultLayout(); computeLayout(); invalidate(); return true
                }
                activeKey = findNearestKey(x, y); invalidate()
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.pointerCount == 2 && activeKey != null) {
                    pinchBaseSpan = pointerSpan(event)
                    pinchBaseScale = mutableLayout[activeKey]?.scale ?: 1.0f
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val key = activeKey ?: return true
                if (event.pointerCount >= 2 && pinchBaseSpan != null && pinchBaseScale != null) {
                    val ratio = pointerSpan(event) / (pinchBaseSpan ?: 1f)
                    val newScale = ((pinchBaseScale ?: 1f) * ratio).coerceAtLeast(0.1f)
                    val cur = mutableLayout[key] ?: return true
                    mutableLayout[key] = cur.copy(scale = newScale)
                    computeLayout(); invalidate()
                } else if (event.pointerCount == 1) {
                    val cur = mutableLayout[key] ?: return true
                    mutableLayout[key] = cur.copy(
                        cx = (event.getX(0) / w).coerceIn(0.05f, 0.95f),
                        cy = (event.getY(0) / h).coerceIn(0.05f, 0.95f)
                    )
                    computeLayout(); invalidate()
                }
            }
            MotionEvent.ACTION_POINTER_UP -> { pinchBaseSpan = null; pinchBaseScale = null }
            MotionEvent.ACTION_UP -> { pinchBaseSpan = null; pinchBaseScale = null }
            MotionEvent.ACTION_CANCEL -> { activeKey = null; pinchBaseSpan = null; pinchBaseScale = null; invalidate() }
        }
        return true
    }

    private fun pointerSpan(event: MotionEvent): Float {
        if (event.pointerCount < 2) return 1f
        return hypot(event.getX(1) - event.getX(0), event.getY(1) - event.getY(0)).coerceAtLeast(1f)
    }

    private fun findNearestKey(x: Float, y: Float): String? {
        data class C(val key: String, val dist: Float)
        val cs = mutableListOf<C>()

        // D-pad group
        val dpadOuterR = dpadSpacing + btnRadius * dpadScale
        hypot(x - dpadCx, y - dpadCy).let { if (it < dpadOuterR * 2f) cs.add(C(InputConfig.DPAD_KEY, it)) }

        // Left stick group
        hypot(x - lsCx, y - lsCy).let { if (it < lsRadius * 2f) cs.add(C(InputConfig.LEFT_STICK_KEY, it)) }

        // Right stick group
        hypot(x - rsCx, y - rsCy).let { if (it < rsRadius * 2f) cs.add(C(InputConfig.RIGHT_STICK_KEY, it)) }

        // Individual buttons
        for (btn in VirtualButton.entries) {
            if (btn in groupedButtons) continue
            val r = buttonRects[btn] ?: continue
            val dist = hypot(x - r.cx, y - r.cy)
            if (dist < r.radius * 3f) cs.add(C(btn.name, dist))
        }

        return cs.minByOrNull { it.dist }?.key
    }

    // --- Hit testing (normal mode) ---

    private fun hitTestGear(x: Float, y: Float): Boolean =
        hypot(x - gearCx, y - gearCy) < gearRadius * 2.5f

    private fun hitTest(x: Float, y: Float): Set<VirtualButton> {
        val result = mutableSetOf<VirtualButton>()
        val tolerance = 1.2f

        // D-pad — angle-based
        hitTestDpad(x, y, result)

        // Left stick — angle-based
        hitTestStick(x, y, lsCx, lsCy, lsRadius,
            VirtualButton.LEFT_STICK_UP, VirtualButton.LEFT_STICK_DOWN,
            VirtualButton.LEFT_STICK_LEFT, VirtualButton.LEFT_STICK_RIGHT,
            VirtualButton.LEFT_STICK_CLICK, result)

        // Right stick — angle-based
        hitTestStick(x, y, rsCx, rsCy, rsRadius,
            VirtualButton.RIGHT_STICK_UP, VirtualButton.RIGHT_STICK_DOWN,
            VirtualButton.RIGHT_STICK_LEFT, VirtualButton.RIGHT_STICK_RIGHT,
            VirtualButton.RIGHT_STICK_CLICK, result)

        // Individual buttons
        for (btn in VirtualButton.entries) {
            if (btn in groupedButtons) continue
            val r = buttonRects[btn] ?: continue
            if (btn in shoulderButtons) {
                val sw = r.radius * 2.5f * tolerance; val sh = r.radius * 2f * tolerance
                if (hitRect(x, y, r.cx, r.cy, sw, sh)) result.add(btn)
            } else {
                if (hitCircle(x, y, r.cx, r.cy, r.radius * tolerance)) result.add(btn)
            }
        }
        return result
    }

    private fun hitTestStick(
        x: Float, y: Float, cx: Float, cy: Float, radius: Float,
        up: VirtualButton, down: VirtualButton, left: VirtualButton, right: VirtualButton,
        click: VirtualButton, result: MutableSet<VirtualButton>
    ) {
        val dist = hypot(x - cx, y - cy)
        if (dist > radius * 1.2f) return
        val deadzone = radius * 0.25f
        if (dist < deadzone) { result.add(click); return }
        val angle = Math.toDegrees(atan2((cy - y).toDouble(), (x - cx).toDouble())).let {
            if (it < 0) it + 360 else it
        }
        if (angle in 22.5..157.5) result.add(up)
        if (angle in 202.5..337.5) result.add(down)
        if (angle in 112.5..247.5) result.add(left)
        if (angle <= 67.5 || angle >= 292.5) result.add(right)
    }

    private fun hitTestDpad(x: Float, y: Float, result: MutableSet<VirtualButton>) {
        val outerRadius = dpadSpacing + btnRadius * dpadScale
        val dist = hypot(x - dpadCx, y - dpadCy)
        if (dist > outerRadius * 1.2f) return
        val deadzone = outerRadius * 0.15f
        if (dist < deadzone) return
        val angle = Math.toDegrees(atan2((dpadCy - y).toDouble(), (x - dpadCx).toDouble())).let {
            if (it < 0) it + 360 else it
        }
        if (angle in 22.5..157.5) result.add(VirtualButton.DPAD_UP)
        if (angle in 202.5..337.5) result.add(VirtualButton.DPAD_DOWN)
        if (angle in 112.5..247.5) result.add(VirtualButton.DPAD_LEFT)
        if (angle <= 67.5 || angle >= 292.5) result.add(VirtualButton.DPAD_RIGHT)
    }

    private fun hitCircle(x: Float, y: Float, cx: Float, cy: Float, r: Float) =
        hypot(x - cx, y - cy) <= r

    private fun hitRect(x: Float, y: Float, cx: Float, cy: Float, rw: Float, rh: Float) =
        x >= cx - rw / 2 && x <= cx + rw / 2 && y >= cy - rh / 2 && y <= cy + rh / 2
}
