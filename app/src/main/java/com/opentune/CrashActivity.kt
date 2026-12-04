package com.opentune

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Shows the crash that just happened, with Copy and Share, so it can be sent along. Plain views: nothing here can depend on the app starting. */
class CrashActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = intent.getStringExtra(TEXT).orEmpty()
        val pad = (16 * resources.displayMetrics.density).toInt()
        val title = TextView(this).apply {
            this.text = "Mixtape stopped. Copy this and send it so it can be fixed."
            textSize = 16f
            setPadding(pad, pad, pad, pad / 2)
        }
        val body = TextView(this).apply {
            this.text = text
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(pad, 0, pad, pad)
        }
        val copy = Button(this).apply {
            this.text = "Copy"
            setOnClickListener {
                (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Mixtape crash", text))
            }
        }
        val share = Button(this).apply {
            this.text = "Share"
            setOnClickListener {
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
            }
        }
        val buttons = LinearLayout(this).apply { gravity = Gravity.END; setPadding(pad, 0, pad, pad); addView(copy); addView(share) }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, pad * 2, 0, 0)
            addView(title)
            addView(ScrollView(this@CrashActivity).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(buttons)
        })
    }

    companion object { const val TEXT = "crash_text" }
}
