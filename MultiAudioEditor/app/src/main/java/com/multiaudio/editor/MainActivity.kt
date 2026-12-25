package com.multiaudio.editor

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import com.multiaudio.editor.ui.AppRoot
import com.multiaudio.editor.ui.MultiAudioEditorTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onStop() {
        super.onStop()
        viewModel.persistNow()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShare(intent)
    }

    /** Audio / video shared from another app (WhatsApp ...): the import dialog opens and asks before importing. */
    private fun handleShare(intent: Intent?) {
        if (intent == null) return
        val uris = ArrayList<Uri>()
        try {
            when (intent.action) {
                Intent.ACTION_SEND -> {
                    val u = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                    else @Suppress("DEPRECATION") intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                    if (u != null) uris += u
                }
                Intent.ACTION_SEND_MULTIPLE -> {
                    val l = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                    else @Suppress("DEPRECATION") intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                    if (l != null) uris += l
                }
                Intent.ACTION_VIEW -> intent.data?.let { uris += it }
            }
            if (uris.isEmpty()) {
                val cd = intent.clipData
                if (cd != null && intent.action in listOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE)) {
                    for (i in 0 until cd.itemCount) cd.getItemAt(i).uri?.let { uris += it }
                }
            }
        } catch (t: Throwable) {
            ErrorLog.log("Share intent", t)
        }
        if (uris.isNotEmpty()) {
            viewModel.offerShared(uris)
            // the intent is consumed, so a rotation does not ask again
            intent.action = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ErrorLog.init(this)
        ErrorLog.enabled = getSharedPreferences(MainViewModel.PREFS, MODE_PRIVATE)
            .getBoolean(MainViewModel.KEY_ERROR_LOG, false)
        ErrorLog.installCrashHandler()
        if (savedInstanceState == null) handleShare(intent)
        setContent {
            MultiAudioEditorTheme {
                AppRoot(viewModel)
            }
        }
    }
}
