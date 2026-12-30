package com.crazyebooks.admin

import android.app.Application

class CebApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashReporter.install(this)
    }
}
