package com.jtexpress.bevest

import android.app.Application
import android.content.Context
import dagger.hilt.android.HiltAndroidApp
import org.osmdroid.config.Configuration
import java.io.File

@HiltAndroidApp
class BeVestApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        runCatching {
            val osmDir = File(cacheDir, "osmdroid").apply { mkdirs() }
            val tileDir = File(osmDir, "tiles").apply { mkdirs() }
            val cfg = Configuration.getInstance()
            cfg.load(applicationContext, getSharedPreferences("osmdroid", Context.MODE_PRIVATE))
            cfg.userAgentValue = packageName.ifBlank { "com.jtexpress.bevest" }
            cfg.osmdroidBasePath = osmDir
            cfg.osmdroidTileCache = tileDir
        }
    }
}
