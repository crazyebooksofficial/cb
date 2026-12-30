package com.crazyebooks.admin

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class LoginActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = SessionStore(this)
        if (store.isLoggedIn()) {
            startActivity(Intent(this, MainActivity::class.java))
            finish()
            return
        }
        setContentView(R.layout.activity_login)

        val etEmail = findViewById<EditText>(R.id.etEmail)
        val etPassword = findViewById<EditText>(R.id.etPassword)
        val btnLogin = findViewById<Button>(R.id.btnLogin)
        val tvError = findViewById<TextView>(R.id.tvLoginError)
        val progress = findViewById<ProgressBar>(R.id.loginProgress)

        etEmail.setText(SupabaseApi.ADMIN_EMAIL)

        /* The login screen never blocks itself. A saved crash or login report is one tap away
           here, and only opens when asked. */
        findViewById<View>(R.id.btnLoginDiag)?.setOnClickListener {
            val text = CrashReporter.read(this) ?: "No diagnostics saved yet."
            startActivity(Intent(this, CrashActivity::class.java).putExtra(CrashActivity.EXTRA_TEXT, text))
        }

        btnLogin.setOnClickListener {
            val email = etEmail.text.toString().trim()
            val password = etPassword.text.toString()
            if (email.isBlank() || password.isBlank()) {
                tvError.text = "Enter your owner email and Supabase Auth password."
                tvError.visibility = View.VISIBLE
                return@setOnClickListener
            }
            tvError.visibility = View.GONE
            progress.visibility = View.VISIBLE
            btnLogin.isEnabled = false

            lifecycleScope.launch {
                val res = SupabaseApi.signInAdmin(email, password)
                progress.visibility = View.GONE
                btnLogin.isEnabled = true
                if (res.ok) {
                    store.saveAuth(res.accessToken, res.refreshToken, res.email, res.expiresIn)
                    startActivity(Intent(this@LoginActivity, MainActivity::class.java))
                    finish()
                } else {
                    val detail = res.error.ifBlank { "Sign-in failed." }
                    tvError.text = detail
                    tvError.visibility = View.VISIBLE
                    CrashReporter.save(this@LoginActivity, buildString {
                        append("CRAZY E-BOOKS ADMIN - login failed\n")
                        append("time: ").append(java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date())).append('\n')
                        append("email typed: ").append(email).append('\n')
                        append("android: ").append(android.os.Build.VERSION.RELEASE)
                            .append(" (API ").append(android.os.Build.VERSION.SDK_INT).append(")\n")
                        append("device: ").append(android.os.Build.MANUFACTURER).append(' ')
                            .append(android.os.Build.MODEL).append("\n\n")
                        append(detail).append('\n')
                    })
                }
            }
        }
    }
}
