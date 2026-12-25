package dev.raas.migov

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max

private fun decodePaymentPhoto(b64: String): ImageBitmap? = try {
    val bytes = Base64.decode(b64, Base64.DEFAULT)
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
} catch (_: Exception) {
    null
}

/** Creates a cache file + content URI for taking a payment QR/photo with the phone camera. */
fun createPaymentPhotoUri(context: Context): Uri? = try {
    val dir = File(context.cacheDir, "payment_photos").apply { mkdirs() }
    val file = File.createTempFile("pix_", ".jpg", dir)
    FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
} catch (_: Exception) {
    null
}

/** Enlarges payment proof/QR photos enough to be useful, keeping state payloads bounded. */
fun loadPaymentPhotoBase64(context: Context, uri: Uri): String? = try {
    val src = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
    if (src == null) null else {
        var maxSide = 480
        var quality = 65
        var encoded = ""
        var attempts = 0
        while (attempts < 4) {
            val scale = minOf(1f, maxSide.toFloat() / max(src.width, src.height).toFloat())
            val w = max(1, (src.width * scale).toInt())
            val h = max(1, (src.height * scale).toInt())
            val scaled = Bitmap.createScaledBitmap(src, w, h, true)
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
            encoded = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            if (encoded.length <= 39_000) break
            maxSide = (maxSide * 0.75f).toInt()
            quality = maxOf(30, quality - 10)
            attempts++
        }
        encoded.takeIf { it.length <= 40_000 }
    }
} catch (_: Exception) {
    null
}

/**
 * Renders a payment's configured form fields. Photo fields are only shown to Bank, and only
 * while the request is still pending (the reducer removes the photo when it is resolved).
 */
@Composable
fun PaymentFieldsView(req: PaymentRequest, viewerRole: String, lang: String) {
    val defs = req.fieldDefs.ifEmpty {
        req.fields.keys.map { PaymentField(it, it, PaymentFieldType.TEXT) }
    }
    val visible = defs.filter { req.fields[it.key]?.isNotBlank() == true }
    if (visible.isEmpty()) {
        if (req.details.isNotBlank()) {
            Text(req.details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val clipboard = LocalClipboardManager.current
    var zoomPhoto by remember { mutableStateOf<Pair<String, String>?>(null) }
    Column(Modifier.fillMaxWidth()) {
        visible.forEach { def ->
            val value = req.fields[def.key].orEmpty()
            if (def.type == PaymentFieldType.PHOTO) {
                if (viewerRole == Roles.BANK) {
                    Text(
                        def.label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val bmp = remember(value) { decodePaymentPhoto(value) }
                    if (bmp != null) {
                        Spacer(Modifier.height(4.dp))
                        Image(
                            bitmap = bmp,
                            contentDescription = def.label,
                            modifier = Modifier
                                .size(150.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { zoomPhoto = def.label to value }
                        )
                        Text(
                            t(lang, "Toca la foto para ampliarla (temporal, se borra al resolver el pago).", "Toque na foto para ampliar (temporária, apaga ao resolver o pagamento)."),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Text(
                            t(lang, "No se pudo mostrar la foto; pide al menor que la reenvíe.", "Não foi possível mostrar a foto; peça ao menor que reenvie."),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                } else {
                    InfoRow(def.label, t(lang, "Foto adjunta (visible solo para el Banco)", "Foto anexada (visível só para o Banco)"))
                }
            } else {
                Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Text(
                        def.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(value, style = MaterialTheme.typography.bodyMedium)
                    if (def.type == PaymentFieldType.TEXT && value.length >= 16) {
                        TextButton(onClick = { clipboard.setText(AnnotatedString(value)) }, modifier = Modifier.padding(top = 0.dp)) {
                            Text(t(lang, "Copiar", "Copiar"), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(2.dp))
    }
    zoomPhoto?.let { (label, value) ->
        var show by remember { mutableStateOf(true) }
        if (show) {
            AppDialog(title = label, lang = lang, onDismiss = { show = false; zoomPhoto = null }) {
                val bmp = remember(value) { decodePaymentPhoto(value) }
                if (bmp != null) {
                    Surface(shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                        Image(
                            bitmap = bmp,
                            contentDescription = label,
                            modifier = Modifier.fillMaxWidth().padding(8.dp)
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                SecondaryButton(t(lang, "Cerrar", "Fechar"), onClick = { show = false; zoomPhoto = null })
            }
        }
    }
}
