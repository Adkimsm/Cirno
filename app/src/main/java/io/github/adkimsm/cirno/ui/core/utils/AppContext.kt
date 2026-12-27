package io.github.adkimsm.cirno.ui.core.utils

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import io.github.adkimsm.cirno.ApplicationActivity
import io.github.adkimsm.cirno.entity.AppItem
import io.github.adkimsm.cirno.utils.PKGUtils

@SuppressLint("StaticFieldLeak")
object AppContext {
    private val handler by lazy { Handler(Looper.getMainLooper()) }

    lateinit var context: Context
    private var cryMediaPlayer: MediaPlayer? = null
    private var currentToast: Toast? = null

    fun init(context: Context) {
        currentToast?.cancel()
        currentToast = null
        AppContext.context = context.applicationContext
        cryMediaPlayer = null
    }

    fun showToast(string: String) {
        handler.post {
            currentToast?.cancel()
            currentToast = Toast.makeText(context, string, Toast.LENGTH_LONG)
            currentToast?.show()
        }
    }

    fun playCry() {
        cryMediaPlayer?.start()
    }

    fun showToast(id: Int) {
        showToast(context.resources.getString(id))
    }

    fun enterAppPage(appItem: AppItem) {
        val intent = Intent()
        intent.setClass(context, ApplicationActivity::class.java)

        intent.putExtra("appName", appItem.appName)
        intent.putExtra("userId", appItem.userId.toString())
        intent.putExtra("packageName", appItem.packageName)
        appItem.applicationInfo?.let { intent.putExtra("isSystemApp", PKGUtils.isSystemApp(it)) }

        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
        context.startActivity(intent)
    }
}
