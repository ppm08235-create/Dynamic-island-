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
import android.view.animation.AccelerateInterpolator
import android.view.animation.BounceInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.Interpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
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
    fun style(c: Context) = sp(c).getInt("style", 0)
    fun theme(c: Context) = sp(c).getInt("theme", 0)
    fun pos(c: Context) = sp(c).getInt("pos", 0)
    fun align(c: Context) = sp(c).getInt("align", 1)
    fun radius(c: Context) = sp(c).getInt("radius", 32)
    fun opacity(c: Context) = sp(c).getInt("opacity", 100)
    fun textScale(c: Context) = sp(c).getInt("tscale", 100)
    fun glow(c: Context) = sp(c).getBoolean("glow", true)
    fun bar(c: Context) = sp(c).getBoolean("bar", true)
    fun anim(c: Context) = sp(c).getInt("anim", 0)
    fun speed(c: Context) = sp(c).getInt("speed", 100)
    fun bounce(c: Context) = sp(c).getInt("bounce", 5)
    fun tap(c: Context) = sp(c).getInt("tap", 0)
    fun privacy(c: Context) = sp(c).getBoolean("privacy", false)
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
    val count: Int = 1,
    val sensitive: Boolean = false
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

    private val green = 0xFF30D158.toInt()
    private val blue = 0xFF0A84FF.toInt()

    private lateinit var root: FrameLayout
    private lateinit var bg: GradientDrawable
    private lateinit var column: LinearLayout
    private lateinit var stripe: View
    private lateinit var iconView: ImageView
    private lateinit var headerRow: LinearLayout
    private lateinit var appView: TextView
    private lateinit var counterView: TextView
    private lateinit var titleView: TextView
    private lateinit var bodyView: TextView
    private lateinit var actionsRow: LinearLayout
    private lateinit var detailScroll: HorizontalScrollView
    private lateinit var detailRow: LinearLayout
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
    private var detailMode = false
    private var longFired = false
    private var squareIcon = false
    private var light = false
    private var animator: ValueAnimator? = null
    private var downX = 0f
    private var downY = 0f
    private var lastReplyKey = ""
    private var lastReplyAt = 0L

    private fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).toInt()
    private fun collapsedW() = dp(96)
    private fun collapsedH() = dp(30)
    private fun dur(ms: Long): Long = (ms * 100f / Prefs.speed(ctx).coerceIn(50, 200)).toLong()

    private fun expandedW(): Int {
        val limit = ctx.resources.displayMetrics.widthPixels - dp(16)
        val base = if (detailMode) 560 else when (Prefs.style(ctx)) {
            1 -> 560
            2 -> 340
            3 -> 250
            4 -> 340
            else -> 360
        }
        return minOf((dp(base) * Prefs.width(ctx) / 100f).toInt(), limit)
    }

    private fun radiusFor(h: Int): Float {
        val style = Prefs.style(ctx)
        val r = when {
            detailMode -> dp(26)
            style == 3 -> h / 2
            style == 1 -> minOf(dp(Prefs.radius(ctx)), dp(22))
            else -> dp(Prefs.radius(ctx))
        }
        return minOf(r, h / 2).toFloat()
    }

    private fun gravityFor(): Int {
        val v = if (Prefs.pos(ctx) == 1) Gravity.BOTTOM else Gravity.TOP
        val h = when (Prefs.align(ctx)) {
            0 -> Gravity.START
            2 -> Gravity.END
            else -> Gravity.CENTER_HORIZONTAL
        }
        return v or h
    }

    private fun mix(a: Int, b: Int, t: Float): Int {
        val r = (Color.red(a) * (1f - t) + Color.red(b) * t).toInt()
        val g = (Color.green(a) * (1f - t) + Color.green(b) * t).toInt()
        val bl = (Color.blue(a) * (1f - t) + Color.blue(b) * t).toInt()
        return Color.rgb(r, g, bl)
    }

    private fun contentHeight(): Int {
        root.measure(
            View.MeasureSpec.makeMeasureSpec(expandedW(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        return maxOf(root.measuredHeight, dp(48))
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
        detailMode = false
        if (replyMode) leaveReplyState() else applyFlags()
        val anim = Prefs.anim(ctx)
        if (anim == 0) {
            animateTo(false, collapsedH(), true) { detach() }
        } else {
            playExit(anim) { detach() }
        }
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
            setTextColor(if (primary || !light) Color.WHITE else 0xFF111111.toInt())
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(14), dp(7), dp(14), dp(7))
            background = GradientDrawable().apply {
                setColor(
                    if (primary) blue
                    else if (light) 0xFFE5E5EA.toInt()
                    else 0xFF2C2C2E.toInt()
                )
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
                    val r = if (squareIcon) dp(12).toFloat() else view.height / 2f
                    outline.setRoundRect(0, 0, view.width, view.height, r)
                }
            }
        }
        appView = TextView(ctx).apply {
            textSize = 11f
            maxLines = 1
            letterSpacing = 0.05f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        counterView = TextView(ctx).apply { textSize = 11f }
        headerRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(appView)
            addView(counterView)
        }
        titleView = TextView(ctx).apply {
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        bodyView = TextView(ctx).apply {
            textSize = 13f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        val textCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addView(headerRow)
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

        detailRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        detailScroll = HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            addView(detailRow)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }

        replyEdit = EditText(ctx).apply {
            hint = "Reply..."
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
            addView(detailScroll)
            addView(replyPanel)
        }

        stripe = View(ctx).apply {
            layoutParams = FrameLayout.LayoutParams(
                dp(5), FrameLayout.LayoutParams.MATCH_PARENT, Gravity.START
            )
            visibility = View.GONE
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
            addView(stripe)
            addView(progress)
            setOnTouchListener { _, e -> onTouch(e) }
        }

        lp = WindowManager.LayoutParams(
            collapsedW(), collapsedH(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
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

    // ------------------------------------------------------------ look & content

    private fun applyLook(item: IslandItem) {
        val theme = Prefs.theme(ctx)
        val style = Prefs.style(ctx)
        light = theme == 2
        val base = when (theme) {
            1 -> 0xFF1C1C1E.toInt()
            2 -> 0xFFF2F2F7.toInt()
            3 -> mix(item.accent, Color.BLACK, 0.78f)
            else -> Color.BLACK
        }
        var alpha = Prefs.opacity(ctx) * 255 / 100
        if (style == 2) alpha = alpha * 75 / 100
        bg.setColor(withAlpha(base, alpha.coerceIn(0, 255)))
        val strokeColor =
            if (Prefs.glow(ctx)) withAlpha(item.accent, 0xAA)
            else if (light) 0x22000000
            else 0x33FFFFFF
        bg.setStroke(if (Prefs.glow(ctx)) dp(2) else dp(1), strokeColor)

        val s = Prefs.textScale(ctx) / 100f
        val gray = if (light) 0xFF6C6C70.toInt() else 0xFF8E8E93.toInt()
        titleView.setTextColor(if (light) 0xFF111111.toInt() else Color.WHITE)
        bodyView.setTextColor(if (light) 0xFF3C3C43.toInt() else 0xFFC7C7CC.toInt())
        appView.setTextColor(gray)
        counterView.setTextColor(gray)
        titleView.textSize = (if (detailMode) 18f else 15f) * s
        bodyView.textSize = (if (detailMode) 15f else 13f) * s
        appView.textSize = 11f * s
        counterView.textSize = 11f * s
        bodyView.maxLines = if (detailMode) 12 else 2

        replyEdit.setTextColor(if (light) 0xFF111111.toInt() else Color.WHITE)
        replyEdit.setHintTextColor(gray)
        (replyEdit.background as? GradientDrawable)
            ?.setColor(if (light) 0xFFFFFFFF.toInt() else 0xFF1C1C1E.toInt())

        val compact = style == 3 && !detailMode
        headerRow.visibility = if (compact) View.GONE else View.VISIBLE
        squareIcon = style == 1 || style == 4
        val isz = if (detailMode) 60 else if (compact) 30 else 46
        val ilp = iconView.layoutParams as LinearLayout.LayoutParams
        ilp.width = dp(isz)
        ilp.height = dp(isz)
        iconView.layoutParams = ilp
        iconView.setBackgroundColor(if (light) 0xFFD1D1D6.toInt() else 0xFF1C1C1E.toInt())
        iconView.invalidateOutline()

        stripe.visibility = if (style == 4) View.VISIBLE else View.GONE
        stripe.setBackgroundColor(item.accent)
        column.setPadding(
            dp(if (style == 4) 20 else 14), dp(if (compact) 8 else 12),
            dp(16), dp(if (compact) 8 else 12)
        )
        progress.setBackgroundColor(item.accent)
    }

    private fun bind(item: IslandItem) {
        applyLook(item)
        val compact = Prefs.style(ctx) == 3 && !detailMode
        val extra = if (item.count > 1) "${item.count} new" else "now"
        appView.text = item.app.uppercase() + "  \u00B7  " + extra
        titleView.text = item.title
        titleView.visibility = if (item.title.isBlank()) View.GONE else View.VISIBLE
        val hidden = item.sensitive && Prefs.privacy(ctx) && !detailMode
        val shown = if (hidden) "Content hidden \u00B7 tap to view" else item.body
        bodyView.text = shown
        bodyView.visibility = if (compact || shown.isBlank()) View.GONE else View.VISIBLE
        if (item.icon != null) {
            iconView.setImageDrawable(item.icon)
            iconView.visibility = View.VISIBLE
        } else {
            iconView.visibility = View.GONE
        }
        updateCounter()

        actionsRow.removeAllViews()
        if (item.reply != null) {
            actionsRow.addView(chip("Reply", true) { enterReply() })
        }
        for (a in item.actions.take(3)) {
            actionsRow.addView(chip(a.label, false) { runAction(a) })
        }
        actionsRow.visibility =
            if (actionsRow.childCount == 0 || replyMode || compact) View.GONE else View.VISIBLE

        detailRow.removeAllViews()
        if (detailMode) {
            detailRow.addView(chip("Open app", true) { openSource() })
            detailRow.addView(chip("Dismiss", false) { dismissCurrent() })
            if (item.pkg != null) detailRow.addView(chip("Mute 1h", false) { muteCurrent() })
            if (stack.size > 1) {
                detailRow.addView(chip("Prev", false) { step(-1) })
                detailRow.addView(chip("Next", false) { step(1) })
            }
        }
        detailScroll.visibility = if (detailMode && !replyMode) View.VISIBLE else View.GONE
        replyPanel.visibility = if (replyMode) View.VISIBLE else View.GONE
    }

    private fun updateCounter() {
        counterView.text = if (stack.size > 1) "${index + 1}/${stack.size}" else ""
    }

    private fun applyFlags() {
        var f = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (!replyMode) f = f or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        if (detailMode) {
            f = f or WindowManager.LayoutParams.FLAG_DIM_BEHIND or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
            lp.dimAmount = 0.5f
        } else {
            f = f or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
            if (replyMode) f = f or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
            lp.dimAmount = 0f
        }
        lp.flags = f
        if (attached) {
            try { wm.updateViewLayout(root, lp) } catch (e: Exception) { }
        }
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
        val fresh = !attached
        val anim = Prefs.anim(ctx)
        val endY = dp(Prefs.y(ctx))
        lp.gravity = gravityFor()
        lp.x = if (Prefs.align(ctx) == 1) 0 else dp(8)
        applyFlags()
        val h = contentHeight()

        if (fresh) {
            val slide = anim == 1 || anim == 4
            if (anim == 0) {
                lp.width = collapsedW()
                lp.height = collapsedH()
                bg.cornerRadius = collapsedH() / 2f
                column.alpha = 0f
                root.alpha = 1f
                lp.y = endY
            } else {
                lp.width = expandedW()
                lp.height = h
                bg.cornerRadius = radiusFor(h)
                column.alpha = 1f
                root.alpha = if (slide) 1f else 0f
                lp.y = if (slide) -(h + dp(40)) else endY
            }
            column.translationX = 0f
            root.scaleX = if (anim == 2) 0.85f else 1f
            root.scaleY = if (anim == 2) 0.85f else 1f
            try {
                wm.addView(root, lp)
                attached = true
            } catch (e: Exception) {
                stack.clear()
                return
            }
            buzz()
            if (anim == 0) animateTo(true, h, true, null) else playEnter(anim, endY)
        } else {
            lp.y = endY
            root.scaleX = 1f
            root.scaleY = 1f
            root.alpha = 1f
            column.translationX = dir * dp(28).toFloat()
            column.alpha = 0f
            column.animate().translationX(0f).alpha(1f).setDuration(dur(200L)).start()
            animateTo(true, h, false, null)
        }

        if (detailMode) {
            progress.visibility = View.GONE
        } else {
            startTimer()
        }
    }

    private fun removeKeyNow(key: String) {
        val i = stack.indexOfFirst { it.key == key }
        if (i < 0) return
        if ((replyMode || detailMode) && i == index) return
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
        detailMode = false
        stack.clear()
        index = 0
        if (built) {
            root.scaleX = 1f
            root.scaleY = 1f
            root.alpha = 1f
            applyFlags()
        }
    }

    private fun animateTo(on: Boolean, targetH: Int, fade: Boolean, after: (() -> Unit)?) {
        val w = if (on) expandedW() else collapsedW()
        val h = if (on) targetH else collapsedH()
        val r = if (on) radiusFor(h) else h / 2f
        val w0 = lp.width
        val h0 = lp.height
        val r0 = bg.cornerRadius
        val c0 = column.alpha
        val a0 = root.alpha
        val spring = Prefs.anim(ctx) == 0

        animator?.cancel()
        val va = ValueAnimator.ofFloat(0f, 1f)
        va.duration = if (on) dur(600L) else dur(340L)
        val decay = if (on) 12f - Prefs.bounce(ctx).coerceIn(0, 10) else 10f
        val ip: Interpolator =
            if (spring) SpringInterpolator(decay, if (on) 11f else 7f) else DecelerateInterpolator()
        va.interpolator = ip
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

    private fun playEnter(anim: Int, endY: Int) {
        animator?.cancel()
        val startY = lp.y
        val va = ValueAnimator.ofFloat(0f, 1f)
        va.duration = dur(if (anim == 4) 750L else 420L)
        val ip: Interpolator = when (anim) {
            2 -> OvershootInterpolator(0.6f + Prefs.bounce(ctx) / 5f)
            4 -> BounceInterpolator()
            else -> DecelerateInterpolator()
        }
        va.interpolator = ip
        va.addUpdateListener { v ->
            val t = v.animatedValue as Float
            if (anim == 1 || anim == 4) {
                lp.y = (startY + (endY - startY) * t).toInt()
            } else if (anim == 2) {
                val s = 0.85f + 0.15f * t
                root.scaleX = s
                root.scaleY = s
                root.alpha = (t * 2f).coerceIn(0f, 1f)
            } else {
                root.alpha = t.coerceIn(0f, 1f)
            }
            try { wm.updateViewLayout(root, lp) } catch (e: Exception) { }
        }
        animator = va
        va.start()
    }

    private fun playExit(anim: Int, after: () -> Unit) {
        animator?.cancel()
        val startY = lp.y
        val endY = -(lp.height + dp(40))
        val va = ValueAnimator.ofFloat(0f, 1f)
        va.duration = dur(300L)
        va.interpolator = AccelerateInterpolator()
        va.addUpdateListener { v ->
            val t = v.animatedValue as Float
            if (anim == 1 || anim == 4) {
                lp.y = (startY + (endY - startY) * t).toInt()
            } else if (anim == 2) {
                val s = 1f - 0.15f * t
                root.scaleX = s
                root.scaleY = s
                root.alpha = (1f - t).coerceIn(0f, 1f)
            } else {
                root.alpha = (1f - t).coerceIn(0f, 1f)
            }
            try { wm.updateViewLayout(root, lp) } catch (e: Exception) { }
        }
        va.addListener(object : AnimatorListenerAdapter() {
            private var cancelled = false
            override fun onAnimationCancel(animation: Animator) {
                cancelled = true
            }
            override fun onAnimationEnd(animation: Animator) {
                if (!cancelled) after()
            }
        })
        animator = va
        va.start()
    }

    private fun startTimer() {
        handler.removeCallbacks(hideRunnable)
        if (detailMode || replyMode) return
        val ms = Prefs.seconds(ctx) * 1000L
        handler.postDelayed(hideRunnable, ms)
        progress.animate().cancel()
        if (Prefs.bar(ctx)) {
            progress.visibility = View.VISIBLE
            progress.scaleX = 1f
            progress.animate().scaleX(0f).setDuration(ms).setInterpolator(LinearInterpolator()).start()
        } else {
            progress.visibility = View.GONE
        }
    }

    // ------------------------------------------------------------ gestures

    private fun isOutside(e: MotionEvent): Boolean {
        val loc = IntArray(2)
        root.getLocationOnScreen(loc)
        return e.rawX < loc[0] || e.rawX > loc[0] + root.width ||
            e.rawY < loc[1] || e.rawY > loc[1] + root.height
    }

    private fun onTouch(e: MotionEvent): Boolean {
        if (replyMode || detailMode) {
            val outside = e.actionMasked == MotionEvent.ACTION_OUTSIDE ||
                (e.actionMasked == MotionEvent.ACTION_UP && isOutside(e))
            if (outside) {
                if (replyMode) cancelReply() else hide()
            }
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
                    abs(dx) < dp(12) && abs(dy) < dp(12) -> {
                        if (Prefs.tap(ctx) == 1) openSource() else openDetail()
                    }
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

    private fun openDetail() {
        if (stack.getOrNull(index) == null) return
        detailMode = true
        handler.removeCallbacks(hideRunnable)
        progress.animate().cancel()
        progress.visibility = View.GONE
        applyFlags()
        showCurrent(0)
        buzz()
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

    private fun muteCurrent() {
        val item = stack.getOrNull(index) ?: return
        val pkg = item.pkg ?: return
        snoozed[pkg] = System.currentTimeMillis() + 3600000L
        buzz()
        hide()
    }

    private fun onLongPress() {
        longFired = true
        val item = stack.getOrNull(index) ?: return
        val pkg = item.pkg ?: return
        snoozed[pkg] = System.currentTimeMillis() + 3600000L
        buzz()
        val done = item.copy(
            title = "Muted for 1 hour", body = item.app,
            actions = emptyList(), reply = null, count = 1, sensitive = false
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
        detailScroll.visibility = View.GONE
        quickRow.removeAllViews()
        quickRow.addView(chip("Cancel", false) { cancelReply() })
        for (q in Prefs.quick(ctx)) {
            quickRow.addView(chip(q, false) { sendReply(q) })
        }
        replyPanel.visibility = View.VISIBLE
        applyFlags()
        animateTo(true, contentHeight(), false, null)
        replyEdit.requestFocus()
        handler.postDelayed({ showIme() }, 160L)
        handler.postDelayed({ showIme() }, 500L)
    }

    private fun leaveReplyState() {
        replyMode = false
        replyEdit.setText("")
        hideIme()
        replyPanel.visibility = View.GONE
        applyFlags()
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
            actions = emptyList(), reply = null, count = 1, sensitive = false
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
                sbn.packageName, accentOf(appIcon), acts, replyFn, cnt, true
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
                sendPreview()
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
    private fun choiceRow(parent: LinearLayout, title: String, key: String, options: List<String>, def: Int) {
        val prefs = Prefs.sp(this)
        val chips = ArrayList<TextView>()
        val strip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun paint() {
            val cur = prefs.getInt(key, def)
            for (i in chips.indices) {
                chips[i].background = shape(if (i == cur) accent else 0xFF2A2A31.toInt(), 16)
            }
        }
        for (i in options.indices) {
            val c = label(options[i], 13f, Color.WHITE, true).apply {
                setPadding(dp(14), dp(8), dp(14), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8) }
                setOnClickListener {
                    prefs.edit().putInt(key, i).apply()
                    paint()
                    sendPreview()
                }
            }
            chips.add(c)
            strip.addView(c)
        }
        paint()
        val scroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(strip)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8); bottomMargin = dp(10) }
        }
        divider(parent)
        parent.addView(label(title, 16f, Color.WHITE).apply { setPadding(0, dp(12), 0, 0) })
        parent.addView(scroll)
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
    private fun bigButton(text: String, color: Int, onClick: () -> Unit): TextView =
        label(text, 16f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            background = shape(color, 14)
            setPadding(0, dp(15), 0, dp(15))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
            setOnClickListener { onClick() }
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

        col.addView(bigButton("Preview popup", accent) { sendPreview() })
        col.addView(bigButton("Try 3 test notifications", 0xFF2A2A31.toInt()) { sendTest() })
        col.addView(label("Tap the popup for the wide view. Swipe left or right to browse, down to reply, up to dismiss. Long-press to mute an app for 1 hour.", 12f, grayColor).apply {
            setPadding(0, 0, 0, dp(14))
        })

        val look = card("STYLE")
        choiceRow(look, "Popup style", "style", listOf("Island", "Banner", "Glass", "Compact", "Accent card"), 0)
        choiceRow(look, "Theme", "theme", listOf("Black", "Charcoal", "Light", "Tinted"), 0)
        choiceRow(look, "Position", "pos", listOf("Top", "Bottom"), 0)
        choiceRow(look, "Alignment", "align", listOf("Left", "Center", "Right"), 1)
        sliderRow(look, "Corner radius", "radius", 8, 40, 32, " dp")
        sliderRow(look, "Opacity", "opacity", 50, 100, 100, " %")
        sliderRow(look, "Text size", "tscale", 80, 130, 100, " %")
        sliderRow(look, "Width", "width", 70, 110, 100, " %")
        sliderRow(look, "Distance from edge", "y", 0, 60, 8, " dp")
        switchRow(look, "Accent glow border", "Colour the edge with the app's colour", "glow", true)
        switchRow(look, "Countdown bar", "Thin line showing time left", "bar", true)
        switchRow(look, "Hide message text", "Show only the app and title in the popup", "privacy", false)
        col.addView(look)

        val anim = card("ANIMATION")
        choiceRow(anim, "Entrance", "anim", listOf("Spring", "Slide", "Zoom", "Fade", "Drop"), 0)
        sliderRow(anim, "Speed", "speed", 50, 200, 100, " %")
        sliderRow(anim, "Bounce", "bounce", 0, 10, 5, "")
        col.addView(anim)

        val beh = card("BEHAVIOUR")
        choiceRow(beh, "When you tap it", "tap", listOf("Wide popup", "Open app"), 0)
        switchRow(beh, "Enable island", "Turn the island on or off", "enabled", true)
        switchRow(beh, "Show music", "Pop up with controls when a song starts", "music", true)
        switchRow(beh, "Charging island", "Show battery when you plug in", "charge", true)
        switchRow(beh, "Respect Do Not Disturb", "Stay hidden while DND is on", "dnd", false)
        switchRow(beh, "Haptic feedback", "Small vibration when it appears", "haptic", true)
        sliderRow(beh, "Display time", "seconds", 2, 10, 5, " s")
        quickRepliesRow(beh)
        col.addView(beh)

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
        return IslandItem(key, app, title, body, icon, pi, null, accent, acts, reply, 1, true)
    }
    private fun sendPreview() {
        val c = IslandController.instance
        if (c == null || !Settings.canDrawOverlays(this)) return
        val demo: (String) -> Unit = { t -> toast("Reply sent: $t") }
        c.post(testItem("t_prev", "Messages", "Alex", "Are we still on for tonight? I booked a table for 8 at the new place downtown.", demo))
    }
    private fun sendTest() {
        val c = ready() ?: return
        val demo: (String) -> Unit = { t -> toast("Reply sent: $t") }
        c.post(testItem("t1", "Delivery", "Package arriving", "Your order arrives in 10 minutes.", null))
        c.post(testItem("t2", "Messages", "Mom", "Call me when you're free?", demo))
        c.post(testItem("t3", "Messages", "Alex", "Are we still on for tonight? I booked a table for 8 at the new place downtown.", demo))
    }
}
