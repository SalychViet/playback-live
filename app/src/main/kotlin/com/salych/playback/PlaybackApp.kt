package com.salych.playback

import android.app.Application
import com.salych.playback.audio.ClipCache
import com.salych.playback.audio.Engine
import com.salych.playback.data.Store

class PlaybackApp : Application() {
    lateinit var store: Store; private set
    lateinit var clips: ClipCache; private set
    val engine = Engine()

    override fun onCreate() {
        super.onCreate()
        store = Store(this)
        clips = ClipCache(store.audioDir)
    }
}
