package com.crazyebooks.admin

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

/** The crash summary: full text, one Copy button, and a way back into the console. */
class CrashActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_crash)

        val text = intent.getStringExtra(EXTRA_TEXT)
            ?: CrashReporter.read(this)
            ?: "No crash text was saved."

        findViewById<TextView>(R.id.tvCrashText).text = text
        findViewById<View>(R.id.btnCrashCopy).setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Crash report", text))
            Toast.makeText(this, "Crash report copied", Toast.LENGTH_SHORT).show()
        }
        findViewById<View>(R.id.btnCrashContinue).setOnClickListener {
            CrashReporter.clear(this)
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
        }
    }

    companion object {
        const val EXTRA_TEXT = "crash_text"
    }
}
