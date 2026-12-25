package dev.raas.migov

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Blocking screen shown when Government announced a required update and this build is old. */
@Composable
fun UpdateRequiredScreen(ui: UiState, repo: Repository, lang: String) {
    val approved = ui.state?.approvedUpdate ?: return
    val context = LocalContext.current
    val currentCode = remember(approved.versionCode) { UpdateManager.currentVersionCode(context) }
    val status = remember(approved.versionCode, ui.state) { UpdateManager.localStatus(context, approved.versionCode) }
    var hint by remember { mutableStateOf<String?>(null) }
    val target = ApprovedUpdate(approved.versionCode, approved.versionName, approved.apkUrl, approved.sha256, required = true)

    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            BrandMark(size = 64.dp)
            Spacer(Modifier.height(16.dp))
            Text(
                t(lang, "Actualización requerida por Gobierno", "Atualização exigida pelo Governo"),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(8.dp))
            Text(
                t(
                    lang,
                    "MIGOV ${approved.versionName} (código ${approved.versionCode}) es obligatoria. Tu versión instalada (código $currentCode) ya no puede operar hasta actualizar. El teléfono sigue funcionando para lo demás.",
                    "O MIGOV ${approved.versionName} (código ${approved.versionCode}) é obrigatório. Sua versão instalada (código $currentCode) não pode mais operar até atualizar. O aparelho continua funcionando para o resto."
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            if (approved.notes.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(approved.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(16.dp))
            Surface(color = toneContainer(Tone.WARNING), contentColor = toneContent(Tone.WARNING), modifier = Modifier.fillMaxWidth()) {
                Text(
                    when (status.first) {
                        "READY" -> t(lang, "Descarga verificada. Instala para continuar usando MIGOV.", "Download verificado. Instale para continuar usando o MIGOV.")
                        "FAILED" -> t(lang, "La descarga falló (${status.second.ifBlank { "error" }}). No se reintenta sola; toca reintentar.", "O download falhou (${status.second.ifBlank { "erro" }}). Não tenta sozinho; toque em tentar novamente.")
                        else -> t(lang, "Descargando desde GitHub en segundo plano… Se verifica SHA-256 y la firma antes de instalar.", "Baixando do GitHub em segundo plano… Verifica SHA-256 e a assinatura antes de instalar.")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(12.dp)
                )
            }
            if (hint != null) {
                Spacer(Modifier.height(8.dp))
                NoticeTip(t(lang, "Para instalar: activa 'Instalar apps desconocidas' para MIGOV en Ajustes de Android y vuelve a intentar.", "Para instalar: ative 'Instalar apps desconhecidas' para o MIGOV nas configurações do Android e tente novamente."))
            }
            Spacer(Modifier.height(14.dp))
            if (status.first == "READY") {
                PrimaryButton(
                    text = t(lang, "Instalar actualización ${approved.versionName}", "Instalar atualização ${approved.versionName}"),
                    onClick = {
                        val ok = UpdateManager.launchInstall(context, UpdateManager.apkPath(context, approved.versionCode))
                        if (!ok) hint = "unknown_sources"
                    }
                )
            } else {
                SecondaryButton(
                    text = t(lang, "Reintentar descarga", "Tentar download novamente"),
                    onClick = {
                        hint = null
                        UpdateManager.ensureDownloadScheduled(context, target, force = true)
                        repo.refresh()
                    }
                )
            }
            Spacer(Modifier.height(8.dp))
            SecondaryButton(
                text = t(lang, "Comprobar estado", "Verificar estado"),
                onClick = { repo.refresh() }
            )
        }
    }
}
