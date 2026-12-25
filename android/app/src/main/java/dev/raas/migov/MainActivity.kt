package dev.raas.migov

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class MainActivity : ComponentActivity() {
    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val repoRef: Repository
        get() = (application as MigovApp).repo

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        SyncService.start(this)
        val repo = repoRef
        setContent { MigovRoot(repo) }
    }

    override fun onStart() {
        super.onStart()
        repoRef.setAppForeground(true)
        // Opening the app refreshes immediately (especially useful for the minor account).
        repoRef.refresh()
    }

    override fun onStop() {
        repoRef.setAppForeground(false)
        super.onStop()
    }
}

@Composable
fun MigovRoot(repo: Repository) {
    val ui by repo.ui.collectAsStateWithLifecycle()
    val lang = ui.language
    MigovTheme {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            when {
                !ui.ready -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                ui.locked -> LockScreen(ui, repo, lang)
                ui.identity == null -> OnboardingScreen(ui, repo, lang)
                ui.state == null -> WaitingJoinScreen(ui, repo, lang)
                else -> {
                    val context = LocalContext.current
                    val approved = ui.state?.approvedUpdate
                    val currentCode = remember(approved?.versionCode) { UpdateManager.currentVersionCode(context) }
                    if (approved != null && approved.required && currentCode < approved.versionCode) {
                        UpdateRequiredScreen(ui, repo, lang)
                    } else {
                        MainScreen(ui, repo, lang)
                    }
                }
            }
        }
    }
}
