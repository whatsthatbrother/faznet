package com.faznet.tv.ui

import android.app.Activity
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import com.faznet.tv.R
import com.faznet.tv.data.Parental
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** The parental PIN's dialog, for the settings, the channel groups and the movie and series categories. */
object ParentalPin {
    fun field(a: Activity): EditText = EditText(a).apply {
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        filters = arrayOf<InputFilter>(InputFilter.LengthFilter(4))
        hint = "••••"
    }

    fun padded(a: Activity, view: View): View = FrameLayout(a).apply {
        val pad = (24 * resources.displayMetrics.density).toInt()
        setPadding(pad, pad / 2, pad, 0)
        addView(view)
    }

    /** Asks for the PIN. Whether that opens the locked groups is up to [onOk], see [unlock]. */
    fun ask(a: Activity, onOk: () -> Unit) {
        val et = field(a)
        MaterialAlertDialogBuilder(a)
            .setTitle(R.string.parental_enter_pin)
            .setView(padded(a, et))
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (et.text.toString() == Parental.pin(a)) onOk()
                else Toast.makeText(a, R.string.parental_wrong_pin, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
        et.requestFocus()
    }

    /** With the right PIN the locked groups stay open until the app is closed. */
    fun unlock(a: Activity, onOk: () -> Unit) = ask(a) {
        Parental.unlocked = true
        onOk()
    }
}
