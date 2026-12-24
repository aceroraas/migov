package dev.raas.migov

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val repo = (application as MigovApp).repo
        setContent { MigovRoot(repo) }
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
                else -> MainScreen(ui, repo, lang)
            }
        }
    }
}
