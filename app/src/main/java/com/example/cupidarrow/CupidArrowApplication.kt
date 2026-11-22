package com.example.cupidarrow

import android.app.Application

class CupidArrowApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    companion object {
        lateinit var instance: CupidArrowApplication
            private set
    }
}
