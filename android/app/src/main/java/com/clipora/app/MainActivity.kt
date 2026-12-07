package com.clipora.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import com.clipora.app.ui.CliporaNavHost
import com.clipora.app.ui.theme.CliporaTheme

class MainActivity : ComponentActivity() {
    /** Project to open when launched from a "video ready" notification. */
    private val pendingProject = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        pendingProject.value = intent?.getStringExtra(EXTRA_PROJECT_ID)
        setContent {
            CliporaTheme {
                CliporaNavHost(
                    openProjectId = pendingProject.value,
                    onOpenedProject = { pendingProject.value = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(EXTRA_PROJECT_ID)?.let { pendingProject.value = it }
    }

    companion object { const val EXTRA_PROJECT_ID = "project_id" }
}
