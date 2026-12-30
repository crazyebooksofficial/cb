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
        /* If the last run died, show what it said before anything else happens. */
        if (CrashReporter.read(this) != null) {
            startActivity(Intent(this, CrashActivity::class.java))
            finish()
            return
        }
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
                    tvError.text = res.error
                    tvError.visibility = View.VISIBLE
                }
            }
        }
    }
}
