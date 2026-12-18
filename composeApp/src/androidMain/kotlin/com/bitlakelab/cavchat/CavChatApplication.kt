package com.bitlakelab.cavchat

import android.app.Application
import com.bitlakelab.cavchat.di.initKoin
import com.bitlakelab.cavchat.platform.androidModule

class CavChatApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        initKoin(androidModule(this))
    }
}
