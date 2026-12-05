package es.rubenseglop.ticketvault

import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

@Composable
fun AppSharingButton(appName: String) {
    val context = LocalContext.current
    val downloadUrl = "https://github.com/rubenseglop/TicketVault/releases/latest/download/TicketVault-latest.apk"
    var showDialog by remember { mutableStateOf(false) }
    val qrBitmap = remember(downloadUrl) {
        val hints = mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 1)
        val matrix = MultiFormatWriter().encode(downloadUrl, BarcodeFormat.QR_CODE, 720, 720, hints)
        Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.ARGB_8888).apply {
            val pixels = IntArray(matrix.width * matrix.height) { index ->
                if (matrix.get(index % matrix.width, index / matrix.width)) android.graphics.Color.BLACK else android.graphics.Color.WHITE
            }
            setPixels(pixels, 0, matrix.width, 0, 0, matrix.width, matrix.height)
        }.asImageBitmap()
    }
    IconButton(onClick = { showDialog = true }) {
        Icon(Icons.Default.QrCode2, contentDescription = "Compartir aplicación")
    }
    if (showDialog) {
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text("Compartir $appName") },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Image(qrBitmap, contentDescription = "Código QR para descargar $appName", modifier = Modifier.size(230.dp))
                    Text("Escanea el código QR para descargar la última versión estable.")
                }
            },
            confirmButton = {
                Row {
                    TextButton(onClick = {
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, downloadUrl)
                        }
                        context.startActivity(Intent.createChooser(intent, "Compartir $appName"))
                    }) { Text("Compartir enlace") }
                    TextButton(onClick = { showDialog = false }) { Text("Cerrar") }
                }
            }
        )
    }
}
