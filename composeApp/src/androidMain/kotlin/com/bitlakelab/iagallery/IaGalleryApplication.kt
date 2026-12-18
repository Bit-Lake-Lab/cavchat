package com.bitlakelab.iagallery

import android.app.Application
import com.bitlakelab.iagallery.di.initKoin
import com.bitlakelab.iagallery.platform.androidModule

class IaGalleryApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        initKoin(androidModule(this))
    }
}
