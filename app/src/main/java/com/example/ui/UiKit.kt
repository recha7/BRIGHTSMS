package com.example.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import com.example.R
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

/**
 * Shared Material XML View builders keeping Bright SMS 1.1 consistent and API-19-safe.
 */
object UiKit {
    fun dp(ctx: Context, value: Int): Int = (value * ctx.resources.displayMetrics.density).toInt()

    fun c(ctx: Context, resId: Int): Int = ContextCompat.getColor(ctx, resId)

    fun screenScroll(ctx: Context): Pair<NestedScrollView, LinearLayout> {
        val scroll = NestedScrollView(ctx).apply {
            setBackgroundColor(c(ctx, R.color.bright_surface))
            isFillViewport = true
        }
        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 16), dp(ctx, 14), dp(ctx, 16), dp(ctx, 28))
        }
        scroll.addView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return scroll to content
    }

    fun card(ctx: Context, paddingDp: Int = 14, strokeColorRes: Int = R.color.bright_card_border): Pair<MaterialCardView, LinearLayout> {
        val card = MaterialCardView(ctx).apply {
            radius = dp(ctx, 16).toFloat()
            cardElevation = dp(ctx, 0).toFloat()
            setCardBackgroundColor(c(ctx, R.color.bright_card))
            strokeWidth = dp(ctx, 1)
            strokeColor = c(ctx, strokeColorRes)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(ctx, 12)
            }
        }
        val inner = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, paddingDp), dp(ctx, paddingDp), dp(ctx, paddingDp), dp(ctx, paddingDp))
        }
        card.addView(inner)
        return card to inner
    }

    fun hRow(ctx: Context, topMarginDp: Int = 0, bottomMarginDp: Int = 0): LinearLayout =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(ctx, topMarginDp)
                bottomMargin = dp(ctx, bottomMarginDp)
            }
        }

    fun heading(ctx: Context, text: String, sizeSp: Float = 17f, colorRes: Int = R.color.bright_text_primary): TextView =
        TextView(ctx).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(c(ctx, colorRes))
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }

    fun body(ctx: Context, text: String, sizeSp: Float = 13f, colorRes: Int = R.color.bright_text_secondary): TextView =
        TextView(ctx).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(c(ctx, colorRes))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(ctx, 3)
            }
        }

    fun mono(ctx: Context, text: String, sizeSp: Float = 12f, colorRes: Int = R.color.bright_text_secondary): TextView =
        TextView(ctx).apply {
            this.text = text
            textSize = sizeSp
            typeface = Typeface.MONOSPACE
            setTextColor(c(ctx, colorRes))
        }

    fun pill(ctx: Context, text: String, bgColor: Int, fgColor: Int): TextView =
        TextView(ctx).apply {
            this.text = text
            textSize = 11f
            setTextColor(fgColor)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(ctx, 10), dp(ctx, 4), dp(ctx, 10), dp(ctx, 4))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(ctx, 999).toFloat()
                setColor(bgColor)
            }
        }

    fun primaryButton(ctx: Context, label: String, onClick: () -> Unit): MaterialButton =
        MaterialButton(ctx).apply {
            text = label
            isAllCaps = false
            minimumHeight = dp(ctx, 48)
            cornerRadius = dp(ctx, 12)
            setBackgroundColor(c(ctx, R.color.bright_green))
            setTextColor(Color.WHITE)
            setOnClickListener { onClick() }
        }

    fun dangerButton(ctx: Context, label: String, onClick: () -> Unit): MaterialButton =
        MaterialButton(ctx).apply {
            text = label
            isAllCaps = false
            minimumHeight = dp(ctx, 48)
            cornerRadius = dp(ctx, 12)
            setBackgroundColor(c(ctx, R.color.bright_red))
            setTextColor(Color.WHITE)
            setOnClickListener { onClick() }
        }

    fun outlinedButton(ctx: Context, label: String, textColorRes: Int = R.color.bright_green, onClick: () -> Unit): MaterialButton =
        MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = label
            isAllCaps = false
            minimumHeight = dp(ctx, 48)
            cornerRadius = dp(ctx, 12)
            setTextColor(c(ctx, textColorRes))
            setOnClickListener { onClick() }
        }

    fun divider(ctx: Context, marginVerticalDp: Int = 8): View =
        View(ctx).apply {
            setBackgroundColor(c(ctx, R.color.bright_divider))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 1)).apply {
                topMargin = dp(ctx, marginVerticalDp)
                bottomMargin = dp(ctx, marginVerticalDp)
            }
        }

    fun space(ctx: Context, heightDp: Int = 8): View =
        View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, heightDp))
        }

    fun hSpace(ctx: Context, widthDp: Int = 8): View =
        View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(dp(ctx, widthDp), 1)
        }

    fun textField(
        ctx: Context,
        hint: String,
        initial: String = "",
        inputType: Int = android.text.InputType.TYPE_CLASS_TEXT,
        minLines: Int = 1
    ): Pair<TextInputLayout, TextInputEditText> {
        val til = TextInputLayout(ctx, null, com.google.android.material.R.attr.textInputOutlinedStyle).apply {
            this.hint = hint
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(ctx, 6)
            }
        }
        val edit = TextInputEditText(til.context).apply {
            setText(initial)
            this.inputType = inputType
            this.minLines = minLines
            gravity = if (minLines > 1) Gravity.TOP or Gravity.START else Gravity.CENTER_VERTICAL
        }
        til.addView(edit)
        return til to edit
    }
}
