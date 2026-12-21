package com.example.dynamicisland

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.animation.Interpolator
import android.view.animation.LinearInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp

object Prefs {
    const val DEFAULT_QUICK = "On my way|Thanks!|Okay|Call you later|\uD83D\uDC4D"
    fun sp(c: Context): SharedPreferences =
        c.getSharedPreferences("island", Context.MODE_PRIVATE)
    fun enabled(c: Context) = sp(c).getBoolean("enabled", true)
    fun music(c: Context) = sp(c).getBoolean("music", true)
    fun haptic(c: Context) = sp(c).getBoolean("haptic", true)
    fun charge(c: Context) = sp(c).getBoolean("charge", true)
    fun dnd(c: Context) = sp(c).getBoolean("dnd", false)
    fun y(c: Context) = sp(c).getInt("y", 8)
    fun width(c: Context) = sp(c).getInt("width", 100)
    fun seconds(c: Context) = sp(c).getInt("seconds", 5)
    fun quick(c: Context): List<String> =
        (sp(c).getString("quick", DEFAULT_QUICK) ?: "").split("|")
            .map { it.trim() }.filter { it.isNotEmpty() }.take(6)
    fun muted(c: Context): MutableSet<String> =
        HashSet<String>(sp(c).getStringSet("muted", null) ?: emptySet<String>())
    fun setMuted(c: Context, s: Set<String>) {
        sp(c).edit().putStringSet("muted", HashSet<String>(s)).apply()
    }
}

fun withAlpha(c: Int, a: Int): Int = (c and 0x00FFFFFF) or (a shl 24)

fun fireIntent(ctx: Context, pi: PendingIntent, fill: Intent?): Boolean {
    return try {
        if (Build.VERSION.SDK_INT >= 34) {
            val o = ActivityOptions.makeBasic()
            o.setPendingIntentBackgroundActivityStartMode(1)
            pi.send(ctx, 0, fill, null, null, null, o.toBundle())
        } else {
            pi.send(ctx, 0, fill)
        }
        true
    } catch (e: Exception) {
        false
    }
}

fun fireReply(ctx: Context, pi: PendingIntent, inputs: Array<RemoteInput>, text: String) {
    val intent = Intent()
    val b = Bundle()
    b.putCharSequence(inputs[0].resultKey, text)
    RemoteInput.addResultsToIntent(inputs, intent, b)
    if (Build.VERSION.SDK_INT >= 28) {
        try {
            RemoteInput.setResultsSource(intent, RemoteInput.SOURCE_FREE_FORM_INPUT)
        } catch (e: Exception) { }
    }
    fireIntent(ctx, pi, intent)
}

fun accentOf(d: Drawable?): Int {
    val fallback = 0xFF8E8E93.toInt()
    if (d == null) return fallback
    return try {
        val old = Rect(d.bounds)
        val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, 16, 16)
        d.draw(Canvas(bmp))
        d.setBounds(old.left, old.top, old.right, old.bottom)
        var r = 0L
        var g = 0L
        var b = 0L
        var n = 0L
        val hsv = FloatArray(3)
        for (x in 0 until 16) {
            for (y in 0 until 16) {
                val p = bmp.getPixel(x, y)
                if (Color.alpha(p) < 200) continue
                Color.colorToHSV(p, hsv)
                if (hsv[1] < 0.35f || hsv[2] < 0.35f) continue
                r += Color.red(p)
                g += Color.green(p)
                b += Color.blue(p)
                n++
            }
        }
        if (n == 0L) fallback else Color.rgb((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
    } catch (e: Exception) {
        fallback
    }
}

class IslandAction(val label: String, val keepOpen: Boolean = false, val run: () -> Unit)

data class IslandItem(
    val key: String,
    val app: String,
    val title: String,
    val body: String,
    val icon: Drawable?,
    val pi: PendingIntent?,
    val pkg: String?,
    val accent: Int = 0x66FFFFFF,
    val actions: List<IslandAction> = emptyList(),
    val reply: ((String) -> Unit)? = null,
    val count: Int = 1
)

class SpringInterpolator(private val decay: Float, private val freq: Float) : Interpolator {
    override fun getInterpolation(input: Float): Float =
        (1.0 - exp((-decay * input).toDouble()) * cos((freq * input).toDouble())).toFloat()
}

class IslandController(private val ctx: Context) {

    companion object {
        @Volatile var instance: IslandController? = null
    }

    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private val hideRunnable = Runnable { hide() }
    private val longPress = Runnable { onLongPress() }

    private val baseFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
    private val typingFlags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
        WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH

    private val green = 0xFF30D158.toInt()
    private val bodyColor = 0xFFC7C7CC.toInt()
    private val grayText = 0xFF8E8E93.toInt()
    private val blue = 0xFF0A84FF.toInt()

    private lateinit var root: FrameLayout
    private lateinit var bg: GradientDrawable
    private lateinit var column: LinearLayout
    private lateinit var iconView: ImageView
    private lateinit var appView: TextView
    private lateinit var counterView: TextView
    private lateinit var titleView: TextView
    private lateinit var bodyView: TextView
    private lateinit var actionsRow: LinearLayout
    private lateinit var replyPanel: LinearLayout
    private lateinit var replyEdit: EditText
    private lateinit var quickRow: LinearLayout
    private lateinit var progress: View
    private lateinit var lp: WindowManager.LayoutParams

    private val stack = ArrayList<IslandItem>()
    private val snoozed = HashMap<String, Long>()
    private var index = 0
    private var built = false
    private var attached = false
    private var replyMode = false
    private var longFired = false
    private var animator: ValueAnimator? = null
    private var downX = 0f
    private var downY = 0f
    private var lastReplyKey = ""
    private var lastReplyAt = 0L

    private fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).toInt()
    private fun collapsedW() = dp(96)
    private fun collapsedH() = dp(30)

    private fun expandedW(): Int {
        val limit = ctx.resources.displayMetrics.widthPixels - dp(20)
        return minOf((dp(360) * Prefs.width(ctx) / 100f).toInt(), limit)
    }

    private fun contentHeight(): Int {
        root.measure(
            View.MeasureSpec.makeMeasureSpec(expandedW(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        return maxOf(root.measuredHeight, dp(62))
    }

    // ------------------------------------------------------------ public API

    fun post(item: IslandItem) {
        handler.post { present(item) }
    }

    fun removeKey(key: String) {
        handler.post { removeKeyNow(key) }
    }

    fun isSnoozed(pkg: String): Boolean = (snoozed[pkg] ?: 0L) > System.currentTimeMillis()

    fun hide() {
        handler.removeCallbacks(hideRunnable)
        handler.removeCallbacks(longPress)
        stack.clear()
        if (!attached) return
        progress.animate().cancel()
        if (replyMode) leaveReplyState()
        animateTo(false, collapsedH(), true) { detach() }
    }

    fun destroy() {
        handler.removeCallbacksAndMessages(null)
        animator?.cancel()
        detach()
        if (instance === this) instance = null
    }

    // ------------------------------------------------------------ view building

    private fun chip(label: String, primary: Boolean, onClick: () -> Unit): TextView =
        TextView(ctx).apply {
            this.text = label
            setTextColor(Color.WHITE)
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(14), dp(7), dp(14), dp(7))
            background = GradientDrawable().apply {
                setColor(if (primary) blue else 0xFF2C2C2E.toInt())
                cornerRadius = dp(16).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }
            setOnClickListener { onClick() }
        }

    private fun build() {
        if (built) return
        built = true

        bg = GradientDrawable().apply {
            setColor(Color.BLACK)
            setStroke(dp(1), 0x33FFFFFF)
            cornerRadius = collapsedH() / 2f
        }

        iconView = ImageView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginEnd = dp(12) }
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(0xFF1C1C1E.toInt())
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, view.height / 2f)
                }
            }
        }
        appView = TextView(ctx).apply {
            setTextColor(grayText)
            textSize = 11f
            maxLines = 1
            letterSpacing = 0.05f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        counterView = TextView(ctx).apply {
            setTextColor(grayText)
            textSize = 11f
        }
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(appView)
            addView(counterView)
        }
        titleView = TextView(ctx).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        bodyView = TextView(ctx).apply {
            setTextColor(bodyColor)
            textSize = 13f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        val textCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addView(header)
            addView(titleView)
            addView(bodyView)
        }
        val top = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(iconView)
            addView(textCol)
        }

        actionsRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }

        replyEdit = EditText(ctx).apply {
            hint = "Reply..."
            setHintTextColor(grayText)
            setTextColor(Color.WHITE)
            textSize = 14f
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_SEND
            background = GradientDrawable().apply {
                setColor(0xFF1C1C1E.toInt())
                cornerRadius = dp(18).toFloat()
            }
            setPadding(dp(14), dp(8), dp(14), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    sendReply(text.toString())
                    true
                } else {
                    false
                }
            }
            setOnKeyListener { _, keyCode, ev ->
                if (keyCode == KeyEvent.KEYCODE_BACK && ev.action == KeyEvent.ACTION_UP) {
                    cancelReply()
                    true
                } else {
                    false
                }
            }
        }
        val sendBtn = TextView(ctx).apply {
            this.text = "Send"
            setTextColor(Color.WHITE)
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(9), dp(14), dp(9))
            background = GradientDrawable().apply {
                setColor(blue)
                cornerRadius = dp(18).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) }
            setOnClickListener { sendReply(replyEdit.text.toString()) }
        }
        val editRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(replyEdit)
            addView(sendBtn)
        }
        quickRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val quickScroll = HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            addView(quickRow)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        replyPanel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
            addView(editRow)
            addView(quickScroll)
        }

        column = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(16), dp(12))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
            addView(top)
            addView(actionsRow)
            addView(replyPanel)
        }

        progress = View(ctx).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, dp(2), Gravity.BOTTOM
            )
            pivotX = 0f
        }

        root = FrameLayout(ctx).apply {
            background = bg
            clipToOutline = true
            addView(column)
            addView(progress)
            setOnTouchListener { _, e -> onTouch(e) }
        }

        lp = WindowManager.LayoutParams(
            collapsedW(), collapsedH(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            baseFlags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            if (Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    private fun bind(item: IslandItem) {
        val extra = if (item.count > 1) "${item.count} new" else "now"
        appView.text = item.app.uppercase() + "  \u00B7  " + extra
        titleView.text = item.title
        titleView.visibility = if (item.title.isBlank()) View.GONE else View.VISIBLE
        bodyView.text = item.body
        bodyView.setTextColor(bodyColor)
        bodyView.visibility = if (item.body.isBlank()) View.GONE else View.VISIBLE
        if (item.icon != null) {
            iconView.setImageDrawable(item.icon)
            iconView.visibility = View.VISIBLE
        } else {
            iconView.visibility = View.GONE
        }
        bg.setStroke(dp(1), withAlpha(item.accent, 0xAA))
        progress.setBackgroundColor(item.accent)
        updateCounter()

        actionsRow.removeAllViews()
        if (item.reply != null) {
            actionsRow.addView(chip("Reply", true) { enterReply() })
        }
        for (a in item.actions.take(3)) {
            actionsRow.addView(chip(a.label, false) { runAction(a) })
        }
        actionsRow.visibility =
            if (actionsRow.childCount == 0 || replyMode) View.GONE else View.VISIBLE
        replyPanel.visibility = if (replyMode) View.VISIBLE else View.GONE
    }

    private fun updateCounter() {
        counterView.text = if (stack.size > 1) "${index + 1}/${stack.size}" else ""
    }

    // ------------------------------------------------------------ showing / hiding

    private fun present(item: IslandItem) {
        if (!Prefs.enabled(ctx)) return
        if (!Settings.canDrawOverlays(ctx)) return
        val pkg = item.pkg
        if (pkg != null && isSnoozed(pkg)) return
        if (item.key == lastReplyKey && System.currentTimeMillis() - lastReplyAt < 4000L) return
        build()
        val i = stack.indexOfFirst { it.key == item.key }
        if (i >= 0) {
            stack[i] = item
        } else {
            stack.add(item)
            if (stack.size > 8) stack.removeAt(0)
        }
        if (replyMode) {
            updateCounter()
            return
        }
        index = stack.indexOfFirst { it.key == item.key }
        showCurrent(1)
    }

    private fun showCurrent(dir: Int) {
        val item = stack.getOrNull(index) ?: return
        bind(item)
        lp.y = dp(Prefs.y(ctx))
        val fresh = !attached
        if (fresh) {
            lp.width = collapsedW()
            lp.height = collapsedH()
            bg.cornerRadius = collapsedH() / 2f
            root.alpha = 1f
            column.alpha = 0f
            column.translationX = 0f
            try {
                wm.addView(root, lp)
                attached = true
            } catch (e: Exception) {
                stack.clear()
                return
            }
            buzz()
        } else {
            column.translationX = dir * dp(28).toFloat()
            column.alpha = 0f
            column.animate().translationX(0f).alpha(1f).setDuration(200L).start()
        }
        animateTo(true, contentHeight(), fresh, null)
        startTimer()
    }

    private fun removeKeyNow(key: String) {
        val i = stack.indexOfFirst { it.key == key }
        if (i < 0) return
        if (replyMode && i == index) return
        val wasCurrent = i == index
        stack.removeAt(i)
        if (stack.isEmpty()) {
            hide()
            return
        }
        if (i < index) index -= 1
        index = index.coerceIn(0, stack.size - 1)
        if (wasCurrent) showCurrent(1) else updateCounter()
    }

    private fun detach() {
        if (attached) {
            try { wm.removeView(root) } catch (e: Exception) { }
        }
        attached = false
        replyMode = false
        stack.clear()
        index = 0
        if (built) lp.flags = baseFlags
    }

    private fun animateTo(on: Boolean, targetH: Int, fade: Boolean, after: (() -> Unit)?) {
        val w = if (on) expandedW() else collapsedW()
        val h = if (on) targetH else collapsedH()
        val r = if (on) minOf(dp(32), h / 2).toFloat() else h / 2f
        val w0 = lp.width
        val h0 = lp.height
        val r0 = bg.cornerRadius
        val c0 = column.alpha
        val a0 = root.alpha

        animator?.cancel()
        val va = ValueAnimator.ofFloat(0f, 1f)
        va.duration = if (on) 600L else 340L
        va.interpolator = if (on) SpringInterpolator(7f, 11f) else SpringInterpolator(10f, 7f)
        va.addUpdateListener { v ->
            val t = v.animatedValue as Float
            lp.width = (w0 + (w - w0) * t).toInt().coerceAtLeast(dp(20))
            lp.height = (h0 + (h - h0) * t).toInt().coerceAtLeast(dp(20))
            bg.cornerRadius = (r0 + (r - r0) * t).coerceAtLeast(0f)
            if (on) {
                root.alpha = 1f
                if (fade) column.alpha = maxOf(c0, ((t - 0.15f) / 0.5f).coerceIn(0f, 1f))
            } else {
                column.alpha = (c0 * (1f - t * 3f)).coerceIn(0f, 1f)
                root.alpha = (a0 * (1f - t)).coerceIn(0f, 1f)
            }
            try { wm.updateViewLayout(root, lp) } catch (e: Exception) { }
        }
        va.addListener(object : AnimatorListenerAdapter() {
            private var cancelled = false
            override fun onAnimationCancel(animation: Animator) {
                cancelled = true
            }
            override fun onAnimationEnd(animation: Animator) {
                if (!cancelled) after?.invoke()
            }
        })
        animator = va
        va.start()
    }

    private fun startTimer() {
        handler.removeCallbacks(hideRunnable)
        val ms = Prefs.seconds(ctx) * 1000L
        handler.postDelayed(hideRunnable, ms)
        progress.visibility = View.VISIBLE
        progress.animate().cancel()
        progress.scaleX = 1f
        progress.animate().scaleX(0f).setDuration(ms).setInterpolator(LinearInterpolator()).start()
    }

    // ------------------------------------------------------------ gestures

    private fun onTouch(e: MotionEvent): Boolean {
        if (replyMode) {
            if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) cancelReply()
            return true
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.rawX
                downY = e.rawY
                longFired = false
                handler.removeCallbacks(hideRunnable)
                progress.animate().cancel()
                handler.postDelayed(longPress, 650L)
            }
            MotionEvent.ACTION_MOVE -> {
                if (abs(e.rawX - downX) > dp(10) || abs(e.rawY - downY) > dp(10)) {
                    handler.removeCallbacks(longPress)
                }
            }
            MotionEvent.ACTION_UP -> {
                handler.removeCallbacks(longPress)
                if (longFired) return true
                val dx = e.rawX - downX
                val dy = e.rawY - downY
                when {
                    abs(dx) > abs(dy) && dx < -dp(40) -> step(1)
                    abs(dx) > abs(dy) && dx > dp(40) -> step(-1)
                    dy < -dp(24) -> dismissCurrent()
                    dy > dp(24) -> {
                        val cur = stack.getOrNull(index)
                        if (cur?.reply != null) enterReply() else startTimer()
                    }
                    abs(dx) < dp(12) && abs(dy) < dp(12) -> openSource()
                    else -> startTimer()
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longPress)
                startTimer()
            }
        }
        return true
    }

    private fun step(d: Int) {
        if (stack.size < 2) {
            startTimer()
            return
        }
        index = (index + d + stack.size) % stack.size
        showCurrent(d)
    }

    private fun dismissCurrent() {
        if (stack.isNotEmpty()) stack.removeAt(index.coerceIn(0, stack.size - 1))
        if (stack.isEmpty()) {
            hide()
            return
        }
        index = index.coerceIn(0, stack.size - 1)
        showCurrent(1)
    }

    private fun runAction(a: IslandAction) {
        try { a.run() } catch (e: Exception) { }
        if (a.keepOpen) startTimer() else dismissCurrent()
    }

    private fun onLongPress() {
        longFired = true
        val item = stack.getOrNull(index) ?: return
        val pkg = item.pkg ?: return
        snoozed[pkg] = System.currentTimeMillis() + 3600000L
        buzz()
        val done = item.copy(
            title = "Muted for 1 hour", body = item.app,
            actions = emptyList(), reply = null, count = 1
        )
        stack.clear()
        stack.add(done)
        index = 0
        showCurrent(0)
        progress.animate().cancel()
        progress.visibility = View.GONE
        handler.removeCallbacks(hideRunnable)
        handler.postDelayed(hideRunnable, 1500L)
    }

    private fun openSource() {
        val item = stack.getOrNull(index)
        hide()
        if (item == null) return
        var opened = false
        val pi = item.pi
        if (pi != null) opened = fireIntent(ctx, pi, null)
        val pkg = item.pkg
        if (!opened && pkg != null) {
            val launch = ctx.packageManager.getLaunchIntentForPackage(pkg)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try { ctx.startActivity(launch) } catch (e: Exception) { }
            }
        }
    }

    // ------------------------------------------------------------ inline reply

    private fun setTyping(on: Boolean) {
        lp.flags = if (on) typingFlags else baseFlags
        try { wm.updateViewLayout(root, lp) } catch (e: Exception) { }
    }

    private fun showIme() {
        if (!replyMode) return
        try {
            val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(replyEdit, InputMethodManager.SHOW_IMPLICIT)
        } catch (e: Exception) { }
    }

    private fun hideIme() {
        try {
            val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(replyEdit.windowToken, 0)
        } catch (e: Exception) { }
    }

    private fun enterReply() {
        val item = stack.getOrNull(index) ?: return
        if (item.reply == null) return
        replyMode = true
        handler.removeCallbacks(hideRunnable)
        progress.animate().cancel()
        progress.visibility = View.GONE
        actionsRow.visibility = View.GONE
        quickRow.removeAllViews()
        quickRow.addView(chip("Cancel", false) { cancelReply() })
        for (q in Prefs.quick(ctx)) {
            quickRow.addView(chip(q, false) { sendReply(q) })
        }
        replyPanel.visibility = View.VISIBLE
        setTyping(true)
        animateTo(true, contentHeight(), false, null)
        replyEdit.requestFocus()
        handler.postDelayed({ showIme() }, 160L)
        handler.postDelayed({ showIme() }, 500L)
    }

    private fun leaveReplyState() {
        replyMode = false
        replyEdit.setText("")
        hideIme()
        setTyping(false)
        replyPanel.visibility = View.GONE
    }

    private fun cancelReply() {
        if (!replyMode) return
        leaveReplyState()
        val item = stack.getOrNull(index)
        if (item != null) bind(item)
        animateTo(true, contentHeight(), false, null)
        startTimer()
    }

    private fun sendReply(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        val item = stack.getOrNull(index) ?: return
        try { item.reply?.invoke(t) } catch (e: Exception) { }
        lastReplyKey = item.key
        lastReplyAt = System.currentTimeMillis()
        val done = item.copy(
            title = "\u2713 Reply sent", body = t,
            actions = emptyList(), reply = null, count = 1
        )
        stack[index] = done
        leaveReplyState()
        bind(done)
        bodyView.setTextColor(green)
        progress.visibility = View.GONE
        animateTo(true, contentHeight(), false, null)
        buzz()
        handler.removeCallbacks(hideRunnable)
        handler.postDelayed(hideRunnable, 1600L)
    }

    private fun buzz() {
        if (!Prefs.haptic(ctx)) return
        try {
            val vib = ctx.getSystemService(Vibrator::class.java)
            vib?.vibrate(VibrationEffect.createOneShot(18, 120))
        } catch (e: Exception) { }
    }
}

class IslandListener : NotificationListenerService() {

    private var island: IslandController? = null
    private var msm: MediaSessionManager? = null
    private val hooked = mutableListOf<Pair<MediaController, MediaController.Callback>>()
    private var lastTrack = ""
    private val seen = HashMap<String, Int>()
    private val counts = HashMap<String, Int>()
    private var powerRegistered = false

    private val sessionsListener =
        MediaSessionManager.OnActiveSessionsChangedListener { list -> hook(list) }

    private val power = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (!Prefs.charge(this@IslandListener)) return
            val ui = island ?: return
            val bi = this@IslandListener.registerReceiver(
                null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            )
            val level = bi?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = bi?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val pct = if (level >= 0 && scale > 0) level * 100 / scale else -1
            val label = if (pct >= 0) "$pct%" else ""
            val green = 0xFF30D158.toInt()
            val red = 0xFFFF453A.toInt()
            val gray = 0xFF8E8E93.toInt()
            when (i.action) {
                Intent.ACTION_POWER_CONNECTED ->
                    ui.post(IslandItem("battery", "Battery", "Charging", label, dotOf(green), null, null, green))
                Intent.ACTION_POWER_DISCONNECTED ->
                    ui.post(IslandItem("battery", "Battery", "Unplugged", label, dotOf(gray), null, null, gray))
                Intent.ACTION_BATTERY_LOW ->
                    ui.post(IslandItem("battery", "Battery", "Battery low", label, dotOf(red), null, null, red))
            }
        }
    }

    private fun dotOf(color: Int): Drawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    }

    override fun onListenerConnected() {
        island?.destroy()
        val c = IslandController(this)
        island = c
        IslandController.instance = c

        msm = getSystemService(MediaSessionManager::class.java)
        val cn = ComponentName(this, IslandListener::class.java)
        try {
            msm?.addOnActiveSessionsChangedListener(sessionsListener, cn)
            hook(msm?.getActiveSessions(cn))
        } catch (e: SecurityException) { }

        try {
            val f = IntentFilter()
            f.addAction(Intent.ACTION_POWER_CONNECTED)
            f.addAction(Intent.ACTION_POWER_DISCONNECTED)
            f.addAction(Intent.ACTION_BATTERY_LOW)
            registerReceiver(power, f)
            powerRegistered = true
        } catch (e: Exception) { }
    }

    override fun onListenerDisconnected() {
        shutdown()
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }

    private fun shutdown() {
        unhook()
        try { msm?.removeOnActiveSessionsChangedListener(sessionsListener) } catch (e: Exception) { }
        if (powerRegistered) {
            try { unregisterReceiver(power) } catch (e: Exception) { }
            powerRegistered = false
        }
        island?.destroy()
        island = null
    }

    private fun labelOf(pkg: String): String {
        return try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) {
            pkg
        }
    }

    // ------------------------------------------------------------ notifications

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        seen.remove(sbn.key)
        counts.remove(sbn.key)
        island?.removeKey(sbn.key)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val ui = island ?: return
        if (sbn.packageName == packageName) return
        if (Prefs.muted(this).contains(sbn.packageName)) return
        if (ui.isSnoozed(sbn.packageName)) return

        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (n.category == Notification.CATEGORY_TRANSPORT) return
        if (n.category == Notification.CATEGORY_PROGRESS) return
        if (n.flags and Notification.FLAG_ONGOING_EVENT != 0 &&
            n.category != Notification.CATEGORY_CALL
        ) return

        if (Prefs.dnd(this)) {
            val f = currentInterruptionFilter
            if (f != 0 && f != NotificationListenerService.INTERRUPTION_FILTER_ALL) return
        }

        try {
            val rm = NotificationListenerService.Ranking()
            if (currentRanking.getRanking(sbn.key, rm) &&
                rm.importance < NotificationManager.IMPORTANCE_DEFAULT
            ) return
        } catch (e: Exception) { }

        val ex = n.extras
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val text = (ex.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: ex.getCharSequence(Notification.EXTRA_TEXT))?.toString() ?: ""
        if (title.isBlank() && text.isBlank()) return

        val hash = (title + "|" + text).hashCode()
        if (seen[sbn.key] == hash) return
        seen[sbn.key] = hash
        if (seen.size > 200) seen.clear()
        val cnt = (counts[sbn.key] ?: 0) + 1
        counts[sbn.key] = cnt

        var appIcon: Drawable? = null
        try {
            appIcon = packageManager.getApplicationIcon(sbn.packageName)
        } catch (e: Exception) { }
        var icon: Drawable? = null
        try {
            icon = n.getLargeIcon()?.loadDrawable(this)
        } catch (e: Exception) { }
        if (icon == null) icon = appIcon

        val acts = ArrayList<IslandAction>()
        var replyFn: ((String) -> Unit)? = null
        val list = n.actions
        if (list != null) {
            for (a in list) {
                val act = a.actionIntent ?: continue
                val ris = a.remoteInputs
                if (ris != null && ris.isNotEmpty()) {
                    if (replyFn == null && ris[0].allowFreeFormInput) {
                        replyFn = { text2 -> fireReply(this, act, ris, text2) }
                    }
                } else if (acts.size < 3) {
                    val label = a.title?.toString() ?: "Action"
                    acts.add(IslandAction(label) { fireIntent(this, act, null) })
                }
            }
        }

        val app = labelOf(sbn.packageName)
        ui.post(
            IslandItem(
                sbn.key, app, title.ifBlank { app }, text, icon, n.contentIntent,
                sbn.packageName, accentOf(appIcon), acts, replyFn, cnt
            )
        )
    }

    // ------------------------------------------------------------ now playing

    private fun unhook() {
        hooked.forEach { (c, cb) -> try { c.unregisterCallback(cb) } catch (e: Exception) { } }
        hooked.clear()
    }

    private fun hook(list: List<MediaController>?) {
        unhook()
        list?.forEach { controller ->
            val cb = object : MediaController.Callback() {
                override fun onMetadataChanged(metadata: MediaMetadata?) {
                    showTrack(controller, metadata)
                }
                override fun onPlaybackStateChanged(state: PlaybackState?) {
                    showTrack(controller, controller.metadata)
                }
            }
            controller.registerCallback(cb)
            hooked.add(controller to cb)
        }
    }

    private fun showTrack(controller: MediaController, md: MediaMetadata?) {
        val ui = island ?: return
        md ?: return
        if (!Prefs.music(this)) return
        if (controller.playbackState?.state != PlaybackState.STATE_PLAYING) return
        if (Prefs.muted(this).contains(controller.packageName)) return

        val title = md.getString(MediaMetadata.METADATA_KEY_TITLE) ?: return
        val artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""
        val key = "${controller.packageName}|$title|$artist"
        if (key == lastTrack) return
        lastTrack = key

        val art = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: md.getBitmap(MediaMetadata.METADATA_KEY_ART)
        val appIcon: Drawable? = try {
            packageManager.getApplicationIcon(controller.packageName)
        } catch (e: Exception) {
            null
        }
        val cover: Drawable? = art?.let { BitmapDrawable(resources, it) } ?: appIcon

        val tc = controller.transportControls
        val acts = listOf(
            IslandAction("Prev", true) { tc.skipToPrevious() },
            IslandAction("Play / Pause", true) {
                if (controller.playbackState?.state == PlaybackState.STATE_PLAYING) tc.pause() else tc.play()
            },
            IslandAction("Next", true) { tc.skipToNext() }
        )
        ui.post(
            IslandItem(
                "music", labelOf(controller.packageName), title, artist, cover,
                controller.sessionActivity, controller.packageName, accentOf(cover), acts
            )
        )
    }
}

class AppsActivity : Activity() {
    private class Row(val pkg: String, val name: String, val icon: Drawable)
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bgColor = 0xFF0B0B0F.toInt()
        window.statusBarColor = bgColor
        window.navigationBarColor = bgColor
        val pm = packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val rows = pm.queryIntentActivities(launcher, 0)
            .map { Row(it.activityInfo.packageName, it.loadLabel(pm).toString(), it.loadIcon(pm)) }
            .filter { it.pkg != packageName }
            .distinctBy { it.pkg }
            .sortedBy { it.name.lowercase() }
        val muted = Prefs.muted(this)
        val listAdapter = object : BaseAdapter() {
            override fun getCount() = rows.size
            override fun getItem(position: Int): Any = rows[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val r = rows[position]
                val line = LinearLayout(this@AppsActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(18), dp(10), dp(18), dp(10))
                }
                val img = ImageView(this@AppsActivity).apply {
                    setImageDrawable(r.icon)
                    layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(14) }
                }
                val name = TextView(this@AppsActivity).apply {
                    text = r.name
                    setTextColor(Color.WHITE)
                    textSize = 16f
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                val sw = Switch(this@AppsActivity).apply {
                    isChecked = !muted.contains(r.pkg)
                    setOnCheckedChangeListener { _, on ->
                        if (on) muted.remove(r.pkg) else muted.add(r.pkg)
                        Prefs.setMuted(this@AppsActivity, muted)
                    }
                }
                line.addView(img)
                line.addView(name)
                line.addView(sw)
                return line
            }
        }
        val list = ListView(this).apply {
            divider = null
            adapter = listAdapter
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgColor)
        }
        col.addView(TextView(this).apply {
            text = "Choose apps"
            textSize = 26f
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(18), dp(44), dp(18), dp(2))
        })
        col.addView(TextView(this).apply {
            text = "Turn off apps you don't want in the island."
            textSize = 14f
            setTextColor(0xFF8E8E99.toInt())
            setPadding(dp(18), 0, dp(18), dp(10))
        })
        col.addView(list, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        setContentView(col)
    }
}

class MainActivity : Activity() {
    private val bgColor = 0xFF0B0B0F.toInt()
    private val cardColor = 0xFF17171C.toInt()
    private val lineColor = 0xFF2A2A31.toInt()
    private val grayColor = 0xFF8E8E99.toInt()
    private val accent = 0xFF0A84FF.toInt()
    private val green = 0xFF30D158.toInt()
    private val amber = 0xFFFFB340.toInt()
    private lateinit var overlayState: TextView
    private lateinit var accessState: TextView
    private lateinit var banner: TextView
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    private fun shape(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }
    private fun label(s: String, size: Float, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            text = s
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }
    private fun card(title: String): LinearLayout {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = shape(cardColor, 18)
            setPadding(dp(16), dp(14), dp(16), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        c.addView(label(title, 12f, grayColor, true))
        return c
    }
    private fun divider(parent: LinearLayout) {
        parent.addView(View(this).apply {
            setBackgroundColor(lineColor)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1)
            ).apply { topMargin = dp(10) }
        })
    }
    private fun row(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(12), 0, dp(12))
    }
    private fun twoLine(title: String, sub: String): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        addView(label(title, 16f, Color.WHITE))
        addView(label(sub, 12f, grayColor))
    }
    private fun statusRow(parent: LinearLayout, title: String, sub: String, onClick: () -> Unit): TextView {
        val r = row()
        r.setOnClickListener { onClick() }
        val state = label("", 13f, grayColor, true)
        r.addView(twoLine(title, sub))
        r.addView(state)
        divider(parent)
        parent.addView(r)
        return state
    }
    private fun linkRow(parent: LinearLayout, title: String, sub: String, onClick: () -> Unit) {
        val r = row()
        r.setOnClickListener { onClick() }
        r.addView(twoLine(title, sub))
        r.addView(label("\u203A", 22f, grayColor))
        divider(parent)
        parent.addView(r)
    }
    private fun switchRow(parent: LinearLayout, title: String, sub: String, key: String, def: Boolean) {
        val r = row()
        val sw = Switch(this).apply {
            isChecked = Prefs.sp(this@MainActivity).getBoolean(key, def)
            setOnCheckedChangeListener { _, on ->
                Prefs.sp(this@MainActivity).edit().putBoolean(key, on).apply()
            }
        }
        r.addView(twoLine(title, sub))
        r.addView(sw)
        divider(parent)
        parent.addView(r)
    }
    private fun sliderRow(parent: LinearLayout, title: String, key: String, lo: Int, hi: Int, def: Int, unit: String) {
        val prefs = Prefs.sp(this)
        val value = label("${prefs.getInt(key, def)}$unit", 13f, grayColor)
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, 0)
        }
        head.addView(twoLine(title, ""))
        head.addView(value)
        val sb = SeekBar(this)
        sb.max = hi - lo
        sb.progress = prefs.getInt(key, def) - lo
        sb.progressTintList = ColorStateList.valueOf(accent)
        sb.thumbTintList = ColorStateList.valueOf(accent)
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                prefs.edit().putInt(key, p + lo).apply()
                value.text = "${p + lo}$unit"
            }
            override fun onStartTrackingTouch(s: SeekBar?) { }
            override fun onStopTrackingTouch(s: SeekBar?) { sendPreview() }
        })
        divider(parent)
        parent.addView(head)
        parent.addView(sb)
    }
    private fun quickRepliesRow(parent: LinearLayout) {
        val edit = EditText(this).apply {
            setText(Prefs.sp(this@MainActivity).getString("quick", Prefs.DEFAULT_QUICK))
            setTextColor(Color.WHITE)
            textSize = 14f
            setSingleLine(true)
            background = shape(0xFF1F1F26.toInt(), 12)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8); bottomMargin = dp(10) }
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    Prefs.sp(this@MainActivity).edit().putString("quick", s?.toString() ?: "").apply()
                }
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) { }
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) { }
            })
        }
        divider(parent)
        parent.addView(twoLine("Quick replies", "Separate with | (up to 6)").apply {
            setPadding(0, dp(12), 0, 0)
        })
        parent.addView(edit)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bgColor
        window.navigationBarColor = bgColor
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(44), dp(18), dp(28))
        }
        col.addView(label("Dynamic Island", 30f, Color.WHITE, true))
        col.addView(label("Notifications pop up at the top of your screen, just like on iPhone.", 14f, grayColor).apply {
            setPadding(0, dp(4), 0, dp(14))
        })
        banner = label("", 14f, amber, true)
        banner.setPadding(0, 0, 0, dp(14))
        col.addView(banner)
        val setup = card("SETUP")
        overlayState = statusRow(setup, "Display over other apps", "Lets the island appear on top") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        accessState = statusRow(setup, "Notification access", "Lets it read incoming notifications") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        col.addView(setup)
        val test = label("Try it: send 3 test notifications", 16f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            background = shape(accent, 14)
            setPadding(0, dp(16), 0, dp(16))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
            setOnClickListener { sendTest() }
        }
        col.addView(test)
        col.addView(label("Swipe left or right to browse. Swipe down to reply. Swipe up to dismiss. Long-press to mute an app for 1 hour.", 12f, grayColor).apply {
            setPadding(0, 0, 0, dp(14))
        })
        val look = card("BEHAVIOUR")
        switchRow(look, "Enable island", "Turn the island on or off", "enabled", true)
        switchRow(look, "Show music", "Pop up with controls when a song starts", "music", true)
        switchRow(look, "Charging island", "Show battery when you plug in", "charge", true)
        switchRow(look, "Respect Do Not Disturb", "Stay hidden while DND is on", "dnd", false)
        switchRow(look, "Haptic feedback", "Small vibration when it appears", "haptic", true)
        sliderRow(look, "Display time", "seconds", 2, 10, 5, " s")
        sliderRow(look, "Position", "y", 0, 60, 8, " dp")
        sliderRow(look, "Width", "width", 70, 110, 100, " %")
        quickRepliesRow(look)
        col.addView(look)
        val more = card("MORE")
        linkRow(more, "Choose apps", "Pick which apps can use the island") {
            startActivity(Intent(this, AppsActivity::class.java))
        }
        linkRow(more, "Keep running in background", "Set Dynamic Island to Unrestricted battery") {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
        col.addView(more)
        setContentView(ScrollView(this).apply {
            setBackgroundColor(bgColor)
            addView(col)
        })
    }
    override fun onResume() {
        super.onResume()
        refresh()
    }
    private fun listenerOn(): Boolean {
        val s = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
        return s != null && s.contains(packageName)
    }
    private fun setState(tv: TextView, ok: Boolean) {
        tv.text = if (ok) "\u2713 Allowed" else "Allow \u203A"
        tv.setTextColor(if (ok) green else accent)
    }
    private fun refresh() {
        val ov = Settings.canDrawOverlays(this)
        val ac = listenerOn()
        setState(overlayState, ov)
        setState(accessState, ac)
        val ready = ov && ac
        banner.text = if (ready) "Ready. The island appears when a notification arrives."
        else "Finish the two setup steps below to turn it on."
        banner.setTextColor(if (ready) green else amber)
    }
    private fun ready(): IslandController? {
        if (!Settings.canDrawOverlays(this)) {
            toast("Allow display over other apps first")
            return null
        }
        val c = IslandController.instance
        if (c == null) toast("Turn on notification access first")
        return c
    }
    private fun testItem(key: String, app: String, title: String, body: String, reply: ((String) -> Unit)?): IslandItem {
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val icon = try {
            packageManager.getApplicationIcon(packageName)
        } catch (e: Exception) {
            null
        }
        val acts = listOf(IslandAction("Mark as read") { toast("Marked as read") })
        return IslandItem(key, app, title, body, icon, pi, null, accent, acts, reply, 1)
    }
    private fun sendPreview() {
        val c = ready() ?: return
        val demo: (String) -> Unit = { t -> toast("Reply sent: $t") }
        c.post(testItem("t_prev", "Dynamic Island", "Hello!", "Tap to open. Swipe down to reply.", demo))
    }
    private fun sendTest() {
        val c = ready() ?: return
        val demo: (String) -> Unit = { t -> toast("Reply sent: $t") }
        c.post(testItem("t1", "Delivery", "Package arriving", "Your order arrives in 10 minutes.", null))
        c.post(testItem("t2", "Messages", "Mom", "Call me when you're free?", demo))
        c.post(testItem("t3", "Messages", "Alex", "Are we still on for tonight?", demo))
    }
}
