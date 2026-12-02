package com.salych.playback

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import com.salych.playback.audio.PlaybackService
import com.salych.playback.ui.AppModel
import com.salych.playback.ui.MainScreen

class MainActivity : ComponentActivity() {
    private val model: AppModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        PlaybackService.start(this)
        setContent {
            val keep = model.settings.keepScreenOn
            LaunchedEffect(keep) {
                if (keep) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            MainScreen(model)
        }
        handleDebug(intent)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        handleDebug(intent)
    }

    /** Проверка через adb: am start ... --ei debug_launch N — запустить сцену N и записать уровни в files/debug.txt. */
    private fun handleDebug(intent: android.content.Intent?) {
        intent ?: return
        val mode = intent.getIntExtra("debug_mode", -1)
        if (mode >= 0) { intent.removeExtra("debug_mode"); model.updateSettings { it.copy(channelMode = mode) } }
        if (intent.getBooleanExtra("debug_mixer", false)) {
            intent.removeExtra("debug_mixer")
            Thread {
                val f = java.io.File(filesDir, "mixer.txt")
                f.writeText("")
                repeat(100) { i ->
                    f.appendText("${i * 200}ms ${com.salych.playback.audio.UsbAudio.readMixer()}\n")
                    Thread.sleep(200)
                }
            }.start()
        }
        val test = intent.getIntExtra("debug_test", -1)
        if (test >= 0) { intent.removeExtra("debug_test"); model.testOutput(test) }
        val n = intent.getIntExtra("debug_launch", -1)
        if (n < 0) return
        intent.removeExtra("debug_launch")
        model.debugLaunch(n)
    }

    override fun onDestroy() {
        if (isFinishing) {
            model.stop()
            PlaybackService.stop(this)
        }
        super.onDestroy()
    }
}
