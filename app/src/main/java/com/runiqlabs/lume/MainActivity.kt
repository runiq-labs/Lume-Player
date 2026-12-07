package com.runiqlabs.lume

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.runiqlabs.lume.data.Http
import com.runiqlabs.lume.data.Library
import com.runiqlabs.lume.data.Prefs
import com.runiqlabs.lume.data.Store
import com.runiqlabs.lume.data.Tmdb
import com.runiqlabs.lume.ui.LumeApp

class LumeApplication : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        Library.init(this)
        Store.init(this)
        Tmdb.init(this)
    }

    // Capas guardadas no aparelho: na segunda vez aparecem na hora
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient(Http.client)
        .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.20).build() }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("img")).maxSizeBytes(400L * 1024 * 1024).build() }
        .respectCacheHeaders(false)
        .build()
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { LumeApp() }
    }
}
