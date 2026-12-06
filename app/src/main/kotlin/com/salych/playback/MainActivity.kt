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
        val tr = intent.getIntExtra("debug_transpose", -99)
        if (tr != -99) {
            intent.removeExtra("debug_transpose")
            model.lib.songs.getOrNull(intent.getIntExtra("debug_scene", 0))?.let { model.setWarp(it.id, transpose = tr) }
        }
        val play = intent.getIntExtra("debug_play", -1)
        if (play >= 0) { intent.removeExtra("debug_play"); model.lib.songs.getOrNull(play)?.let { model.launch(it.id) } }
        if (intent.getBooleanExtra("debug_stop", false)) { intent.removeExtra("debug_stop"); model.stop() }
        val bpm = intent.getFloatExtra("debug_bpm", -1f)
        if (bpm > 0) {
            intent.removeExtra("debug_bpm")
            model.lib.songs.getOrNull(intent.getIntExtra("debug_scene", 0))?.let { model.setSceneTempo(it.id, bpm = bpm.toDouble()) }
        }
        if (intent.getBooleanExtra("debug_report", false)) {
            intent.removeExtra("debug_report")
            java.io.File(filesDir, "report.txt").writeText(com.salych.playback.ui.CardReport.build(model, this, "тест"))
        }
        if (intent.getBooleanExtra("debug_status", false)) {
            intent.removeExtra("debug_status")
            java.io.File(filesDir, "status.txt").writeText(model.debugStatus())
        }
        val bench = intent.getIntExtra("debug_warpbench", -1)
        if (bench >= 0) { intent.removeExtra("debug_warpbench"); model.debugWarpBench(bench) }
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
