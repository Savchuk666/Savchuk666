package ua.savchuk.marstek

import android.app.Activity
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

class Palette(val dark: Boolean) {
    val bg = c(if (dark) "#0B0F14" else "#F2F4F7")
    val card = c(if (dark) "#151B23" else "#FFFFFF")
    val raised = c(if (dark) "#202834" else "#EDF0F4")
    val line = c(if (dark) "#2A3441" else "#DDE2E8")
    val text = c(if (dark) "#F2F5F8" else "#111820")
    val muted = c(if (dark) "#8B98A9" else "#667385")
    val accent = c(if (dark) "#2EE6A8" else "#00996B")
    val onAccent = c(if (dark) "#06251A" else "#FFFFFF")
    val solar = c(if (dark) "#FFC53D" else "#D98E00")
    val grid = c(if (dark) "#4DA3FF" else "#1A73D9")
    val backup = c(if (dark) "#B58CFF" else "#7A4FD6")
    val danger = c(if (dark) "#FF5D5D" else "#D32F2F")

    private fun c(hex: String) = Color.parseColor(hex)
}

/** Small kit of premium-looking views built in code. */
class Ui(val activity: Activity, val p: Palette) {
    fun dp(value: Int) = (value * activity.resources.displayMetrics.density).toInt()

    fun shape(color: Int, radius: Int = 20, stroke: Int = 0) = GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat()
        setColor(color)
        if (stroke != 0) setStroke(dp(1), stroke)
    }

    fun clickable(background: Drawable, radius: Int = 20) =
        RippleDrawable(ColorStateList.valueOf(0x33888888), background, shape(Color.WHITE, radius))

    fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

    fun row() = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }

    fun text(value: String, size: Float = 14f, color: Int = p.text, bold: Boolean = false) =
        TextView(activity).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }

    fun LinearLayout.add(view: View, top: Int = 0, width: Int = MATCH_PARENT, height: Int = WRAP_CONTENT) {
        addView(view, LinearLayout.LayoutParams(width, height).apply { topMargin = dp(top) })
    }

    fun LinearLayout.weighted(view: View, start: Int = 0, weight: Float = 1f) {
        addView(view, LinearLayout.LayoutParams(0, MATCH_PARENT, weight).apply { marginStart = dp(start) })
    }

    fun LinearLayout.section(title: String) = add(text(title.uppercase(), 12f, p.muted, true).apply {
        letterSpacing = 0.08f
        setPadding(dp(4), 0, 0, 0)
    }, 22)

    fun LinearLayout.card(top: Int = 10, content: LinearLayout.() -> Unit): LinearLayout {
        val card = column()
        card.background = shape(p.card, 20, if (p.dark) 0 else p.line)
        card.setPadding(dp(16), dp(14), dp(16), dp(14))
        card.content()
        add(card, top)
        return card
    }

    /** Two-column grid of value tiles: title, value and an optional accent colour. */
    fun LinearLayout.tiles(items: List<Triple<String, String, Int>>, top: Int = 10) {
        items.chunked(2).forEachIndexed { index, pair ->
            val line = row()
            pair.forEachIndexed { i, (title, value, color) ->
                val tile = column().apply {
                    background = shape(p.card, 18, if (p.dark) 0 else p.line)
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                    add(text(title, 12f, p.muted))
                    add(text(value, 20f, color, true), 4)
                }
                line.weighted(tile, if (i == 0) 0 else 10)
            }
            if (pair.size == 1) line.weighted(View(activity), 10)
            add(line, if (index == 0) top else 10)
        }
    }

    fun LinearLayout.info(title: String, value: String, color: Int = p.text) {
        val line = row().apply { setPadding(0, dp(7), 0, dp(7)) }
        line.addView(text(title, 14f, p.muted), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        line.addView(text(value, 14f, color, true).apply {
            gravity = Gravity.END
            setTextIsSelectable(true)
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        add(line)
    }

    fun button(title: String, primary: Boolean = false, color: Int = p.text, action: () -> Unit) =
        text(title, 15f, if (primary) p.onAccent else color, true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = clickable(shape(if (primary) p.accent else p.raised, 14), 14)
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
        }

    /** A tappable list row with a description, like in system settings. */
    fun LinearLayout.action(title: String, detail: String, color: Int = p.text, action: () -> Unit) {
        val line = row().apply {
            setPadding(0, dp(10), 0, dp(10))
            background = clickable(shape(Color.TRANSPARENT, 8), 8)
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
        }
        val texts = column()
        texts.add(text(title, 16f, color))
        if (detail.isNotEmpty()) texts.add(text(detail, 12f, p.muted), 2)
        line.addView(texts, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        line.addView(text("›", 24f, p.muted))
        add(line)
    }

    fun LinearLayout.toggle(title: String, detail: String, checked: Boolean, change: (Boolean) -> Unit) {
        val line = row().apply { setPadding(0, dp(8), 0, dp(8)) }
        val texts = column()
        texts.add(text(title, 16f))
        if (detail.isNotEmpty()) texts.add(text(detail, 12f, p.muted), 2)
        line.addView(texts, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        line.addView(Switch(activity).apply {
            isChecked = checked
            contentDescription = title
            setOnCheckedChangeListener { _, value -> change(value) }
        })
        add(line)
    }

    /** Segmented selector. */
    fun LinearLayout.chips(options: List<String>, selected: Int, top: Int = 0, pick: (Int) -> Unit) {
        val line = row().apply {
            background = shape(p.raised, 14)
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        options.forEachIndexed { i, title ->
            val on = i == selected
            line.weighted(text(title, 13f, if (on) p.onAccent else p.text, on).apply {
                gravity = Gravity.CENTER
                minHeight = dp(40)
                background = clickable(shape(if (on) p.accent else Color.TRANSPARENT, 12), 12)
                isClickable = true
                isFocusable = true
                isSelected = on
                setOnClickListener { pick(i) }
            })
        }
        add(line, top)
    }

    fun input(initial: String, type: Int = InputType.TYPE_CLASS_TEXT) = EditText(activity).apply {
        inputType = type
        setSingleLine()
        setText(initial)
        setTextColor(p.text)
    }

    fun LinearLayout.field(title: String, initial: String, type: Int = InputType.TYPE_CLASS_TEXT): EditText {
        add(text(title, 12f, p.muted), 8)
        return input(initial, type).also { add(it) }
    }

    /** Slider with a live value label. Returns a getter. */
    fun LinearLayout.slider(title: String, min: Int, max: Int, initial: Int, step: Int, format: (Int) -> String): () -> Int {
        val label = text("", 22f, p.accent, true)
        add(text(title, 12f, p.muted), 10)
        add(label, 2)
        val bar = SeekBar(activity)
        bar.max = (max - min) / step
        bar.progress = (initial.coerceIn(min, max) - min) / step
        bar.contentDescription = title
        bar.progressTintList = ColorStateList.valueOf(p.accent)
        bar.thumbTintList = ColorStateList.valueOf(p.accent)
        val value = { min + bar.progress * step }
        label.text = format(value())
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, progress: Int, user: Boolean) {
                label.text = format(value())
            }

            override fun onStartTrackingTouch(s: SeekBar) = Unit
            override fun onStopTrackingTouch(s: SeekBar) = Unit
        })
        add(bar, 4)
        return value
    }

    private fun builder() = AlertDialog.Builder(
        activity,
        if (p.dark) android.R.style.Theme_DeviceDefault_Dialog_Alert
        else android.R.style.Theme_DeviceDefault_Light_Dialog_Alert,
    )

    fun message(title: String, value: String): AlertDialog =
        builder().setTitle(title).setMessage(value).setPositiveButton("OK", null).show()

    fun confirm(title: String, value: String, ok: String = "Застосувати", action: () -> Unit) {
        builder().setTitle(title).setMessage(value)
            .setNegativeButton("Скасувати", null)
            .setPositiveButton(ok) { _, _ -> action() }
            .show()
    }

    fun choose(title: String, options: List<String>, action: (Int) -> Unit) {
        builder().setTitle(title).setItems(options.toTypedArray()) { _, i -> action(i) }.show()
    }

    /** A form that stays open until submit returns true. */
    fun form(title: String, ok: String = "Далі", build: LinearLayout.() -> (() -> Boolean)) {
        val body = column().apply { setPadding(dp(24), dp(8), dp(24), dp(8)) }
        val submit = body.build()
        val dialog = builder().setTitle(title)
            .setView(ScrollView(activity).apply { addView(body) })
            .setNegativeButton("Скасувати", null)
            .setPositiveButton(ok, null)
            .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (submit()) dialog.dismiss()
        }
    }
}
