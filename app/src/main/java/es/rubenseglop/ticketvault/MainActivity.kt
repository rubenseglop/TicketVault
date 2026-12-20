package es.rubenseglop.ticketvault

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.location.Location
import android.location.LocationManager
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.provider.Settings
import android.provider.MediaStore
import androidx.activity.result.IntentSenderRequest
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.io.FileOutputStream
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private const val GITHUB_RELEASES_API = "https://api.github.com/repos/rubenseglop/TicketVault/releases/latest"
private val CURRENT_VERSION get() = BuildConfig.VERSION_NAME

data class Ticket(
    val id: String,
    val merchant: String,
    val createdAt: Long,
    val imagePath: String,
    val latitude: Double?,
    val longitude: Double?,
    val place: String,
    val amount: String = "",
    val notes: String = ""
)

// ---------------------------------------------------------------------------
// Lectura de tickets (OCR)
// ---------------------------------------------------------------------------

private data class OcrLine(val text: String, val box: Rect?)
private data class ReceiptData(val amount: String?, val merchant: String?)

// Comercios conocidos: nombre que se guarda y textos con los que aparece en el ticket.
// Añade aquí los de tu zona. El orden importa: pon antes los nombres más específicos
// ("Carrefour Express" antes que "Carrefour"). No hace falta escribir tildes ni signos.
private val knownMerchants: List<Pair<String, List<String>>> = listOf(
    "Mercadona" to listOf("MERCADONA"),
    "Carrefour Express" to listOf("CARREFOUR EXPRESS"),
    "Carrefour" to listOf("CARREFOUR", "CENTROS COMERCIALES CARREFOUR"),
    "Lidl" to listOf("LIDL"),
    "Aldi" to listOf("ALDI"),
    "Dia" to listOf("DIA", "DIA RETAIL", "DISTRIBUIDORA INTERNACIONAL DE ALIMENTACION"),
    "Alcampo" to listOf("ALCAMPO"),
    "Hipercor" to listOf("HIPERCOR"),
    "El Corte Inglés" to listOf("EL CORTE INGLES"),
    "Supersol" to listOf("SUPERSOL"),
    "Covirán" to listOf("COVIRAN"),
    "Eroski" to listOf("EROSKI"),
    "Consum" to listOf("CONSUM"),
    "Family Cash" to listOf("FAMILY CASH"),
    "Ahorramás" to listOf("AHORRAMAS"),
    "Makro" to listOf("MAKRO"),
    "Burger King" to listOf("BURGER KING"),
    "McDonald's" to listOf("MCDONALDS", "MCDONALD S"),
    "Telepizza" to listOf("TELEPIZZA"),
    "Domino's Pizza" to listOf("DOMINOS", "DOMINO S"),
    "Repsol" to listOf("REPSOL"),
    "Cepsa" to listOf("CEPSA", "MOEVE"),
    "BP" to listOf("BP"),
    "Shell" to listOf("SHELL"),
    "Galp" to listOf("GALP"),
    "Leroy Merlin" to listOf("LEROY MERLIN"),
    "Decathlon" to listOf("DECATHLON"),
    "IKEA" to listOf("IKEA"),
    "MediaMarkt" to listOf("MEDIA MARKT", "MEDIAMARKT")
)

private val receiptAmountPattern = Regex("(?<!\\d)(\\d{1,3}(?:[.\\s]\\d{3})*[,.]\\d{2}|\\d+[,.]\\d{2})(?!\\d)")

private fun receiptNormalized(value: String) = java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFD)
    .replace(Regex("\\p{Mn}+"), "").uppercase(Locale.ROOT).replace(Regex("[^A-Z0-9% ]"), " ")
    .replace(Regex("\\s+"), " ").trim()

// Los importes de estas líneas pertenecen a desgloses, nunca al total de compra.
private val receiptTaxWords = listOf(
    "IVA", "CUOTA", "IMPUESTO", "IMPUESTOS", "BASE IMPONIBLE", "BASE", "SUBTOTAL",
    "RECARGO", "RETENCION", "IRPF", "DESGLOSE", "DESCUENTO", "AHORRO", "CAMBIO",
    "DEVOLUCION"
)

private fun receiptIsTaxLine(line: String): Boolean {
    val n = receiptNormalized(line)
    return receiptTaxWords.any { n == it || n.startsWith("$it ") || n.contains(" $it ") } ||
        Regex("(^| )\\d{1,2} ?%($| )").containsMatchIn(n)
}

private fun formatReceiptAmount(candidate: String): String {
    var value = candidate.replace(" ", "")
    if (value.contains(',') && value.contains('.')) value = value.replace(".", "")
    value = value.replace('.', ',')
    return "$value €"
}

private val receiptStrongLabels = listOf(
    "TOTAL A PAGAR", "TOTAL A ABONAR", "IMPORTE TOTAL", "TOTAL FACTURA",
    "TOTAL TICKET", "IMPORTE A PAGAR", "IMPORTE A ABONAR", "A PAGAR", "A ABONAR"
)

// Líneas de pago con tarjeta: repiten el total y sirven para confirmarlo.
private val receiptCardLabels = listOf("TARJETA BANCARIA", "TARJETA", "TARJ BANCARIA", "IMPORTE")

// Importes que están en la misma fila que la etiqueta, aunque el OCR los haya
// devuelto como una línea aparte (típico en columnas: "TOTAL (€)" ... "20,22").
private fun receiptRowAmounts(label: OcrLine, lines: List<OcrLine>): List<String> {
    val found = mutableListOf<String>()
    receiptAmountPattern.findAll(label.text).forEach { found += it.value }
    val box = label.box ?: return found
    for (other in lines) {
        if (other === label) continue
        val ob = other.box ?: continue
        val overlap = minOf(box.bottom, ob.bottom) - maxOf(box.top, ob.top)
        val minHeight = minOf(box.height(), ob.height())
        if (minHeight <= 0 || overlap * 2 < minHeight) continue
        if (ob.centerX() < box.centerX()) continue
        receiptAmountPattern.findAll(other.text).forEach { found += it.value }
    }
    return found
}

private fun extractReceiptAmount(lines: List<OcrLine>): String? {
    // Cada importe suma puntos según la etiqueta que lo acompaña; gana el que más suma.
    val scores = linkedMapOf<String, Int>()
    fun vote(raw: String, weight: Int) {
        val key = formatReceiptAmount(raw)
        scores[key] = (scores[key] ?: 0) + weight
    }

    for ((index, line) in lines.withIndex()) {
        if (receiptIsTaxLine(line.text)) continue
        val n = receiptNormalized(line.text)
        val strong = receiptStrongLabels.any { n.contains(it) }
        val total = Regex("(^| )TOTAL($| )").containsMatchIn(n)
        val card = receiptCardLabels.any { n == it || n.startsWith("$it ") || n.contains(" $it ") }
        if (!strong && !total && !card) continue

        var amounts = receiptRowAmounts(line, lines)
        if (amounts.isEmpty()) {
            // Sin posición fiable: se admite el importe de la línea siguiente si es solo un número.
            val next = lines.getOrNull(index + 1)
            if (next != null && !receiptIsTaxLine(next.text) &&
                receiptNormalized(next.text).matches(Regex("[0-9 ]+"))
            ) {
                amounts = receiptAmountPattern.findAll(next.text).map { it.value }.toList()
            }
        }
        if (amounts.isEmpty()) continue

        val distinct = amounts.map { formatReceiptAmount(it) }.distinct()
        when {
            // "TOTAL A PAGAR" etc.: el último importe de la fila.
            strong -> vote(amounts.last(), 4)
            // "TOTAL" a secas: una fila con varios importes es la tabla de IVA
            // ("TOTAL  18,49  1,73"), así que solo vale si hay un único importe.
            total && distinct.size == 1 -> vote(amounts.last(), 3)
            card && distinct.size == 1 -> vote(amounts.last(), 1)
        }
    }
    return scores.entries.maxWithOrNull(compareBy { it.value })?.key
}

private fun guessMerchantName(top: List<OcrLine>): String? {
    val avoid = listOf(
        "FACTURA", "TICKET", "CALLE", "AVDA", "AVENIDA", "PLAZA", "CARRETERA", "CIF", "NIF",
        "TEL", "TELEFONO", "WWW", "HTTP", "FECHA", "SIMPLIFICADA", "DUPLICADO", "GRACIAS", "CM DE"
    )
    for (line in top) {
        val n = receiptNormalized(line.text)
        if (n.count { it in 'A'..'Z' } < 4 || n.any { it.isDigit() }) continue
        if (avoid.any { " $n ".contains(" $it ") }) continue
        val cleaned = line.text.trim()
            .replace(Regex("[,\\s]+S\\.?\\s?[AL]\\.?\\s*$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+"), " ")
            .trim(' ', ',', '.', '-')
        if (cleaned.length < 3) continue
        return cleaned.split(" ").joinToString(" ") { word ->
            word.lowercase(Locale.ROOT).replaceFirstChar { it.uppercase() }
        }
    }
    return null
}

private fun detectMerchant(ordered: List<OcrLine>): String? {
    val normalizedLines = ordered.map { " ${receiptNormalized(it.text)} " }
    for (pass in 0..1) {
        // Primero la cabecera del ticket; después, todo el texto (solo nombres largos).
        val scope = if (pass == 0) normalizedLines.take(14) else normalizedLines
        for ((name, aliases) in knownMerchants) {
            for (alias in aliases) {
                val a = receiptNormalized(alias)
                if (pass == 1 && a.length < 5) continue
                if (scope.any { it.contains(" $a ") }) return name
            }
        }
    }
    return guessMerchantName(ordered.take(6))
}

private fun readReceipt(result: com.google.mlkit.vision.text.Text): ReceiptData {
    val lines = result.textBlocks.flatMap { it.lines }
        .map { OcrLine(it.text.trim(), it.boundingBox) }
        .filter { it.text.isNotBlank() }
        .ifEmpty { result.text.lines().map { OcrLine(it.trim(), null) }.filter { it.text.isNotBlank() } }
    val ordered = lines.sortedBy { it.box?.top ?: Int.MAX_VALUE }
    return ReceiptData(amount = extractReceiptAmount(lines), merchant = detectMerchant(ordered))
}

private fun receiptStatus(receipt: ReceiptData): String = when {
    receipt.amount != null && receipt.merchant != null ->
        "Comercio e importe detectados automáticamente. Comprueba que sean correctos."
    receipt.amount != null -> "Importe detectado automáticamente. Comprueba que sea correcto."
    receipt.merchant != null ->
        "Comercio detectado. No he encontrado un TOTAL claro: puedes introducir el importe manualmente."
    else -> "No he podido leer el comercio ni el total. Puedes introducirlos manualmente."
}

// Las fotos de tickets no necesitan la resolución completa del sensor: con el lado
// largo a 1600 px el texto sigue siendo legible para el OCR y cada foto ocupa unos
// cientos de KB en lugar de varios MB.
private const val MAX_RECEIPT_SIDE = 1600
private const val RECEIPT_JPEG_QUALITY = 75

private fun decodeReceiptBitmap(open: () -> java.io.InputStream?): android.graphics.Bitmap {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    open()?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IllegalStateException("No se pudo leer la imagen")

    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_RECEIPT_SIDE) sample *= 2
    val decoded = open()?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    } ?: throw IllegalStateException("No se pudo leer la imagen")

    val orientation = try {
        open()?.use {
            android.media.ExifInterface(it).getAttributeInt(
                android.media.ExifInterface.TAG_ORIENTATION,
                android.media.ExifInterface.ORIENTATION_NORMAL
            )
        } ?: android.media.ExifInterface.ORIENTATION_NORMAL
    } catch (_: Exception) {
        android.media.ExifInterface.ORIENTATION_NORMAL
    }

    val matrix = android.graphics.Matrix()
    when (orientation) {
        android.media.ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
        android.media.ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
        android.media.ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
        android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
        android.media.ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.postRotate(90f); matrix.postScale(-1f, 1f) }
        android.media.ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.postRotate(270f); matrix.postScale(-1f, 1f) }
    }
    val longest = maxOf(decoded.width, decoded.height)
    if (longest > MAX_RECEIPT_SIDE) {
        val scale = MAX_RECEIPT_SIDE.toFloat() / longest
        matrix.postScale(scale, scale)
    }
    if (matrix.isIdentity) return decoded
    val result = android.graphics.Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
    if (result !== decoded) decoded.recycle()
    return result
}

// Decodifica la imagen, corrige la orientación, la reduce y la guarda como JPEG en
// `destination` (puede ser el mismo fichero de origen). Si algo falla, no toca el destino.
private fun saveShrunkReceipt(destination: File, open: () -> java.io.InputStream?) {
    val bitmap = decodeReceiptBitmap(open)
    val temp = File(destination.parentFile, destination.name + ".tmp")
    try {
        FileOutputStream(temp).use { output ->
            if (!bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, RECEIPT_JPEG_QUALITY, output)) {
                throw IllegalStateException("No se pudo convertir la imagen")
            }
        }
        if (!temp.renameTo(destination)) {
            temp.copyTo(destination, overwrite = true)
        }
    } finally {
        bitmap.recycle()
        temp.delete()
    }
}

class TicketStore(private val context: Context) {
    private val folder = File(context.filesDir, "receipts").apply { mkdirs() }
    private val index = File(context.filesDir, "tickets.json")

    fun imageFile(id: String) = File(folder, "$id.jpg")

    fun all(): List<Ticket> {
        if (!index.exists()) return emptyList()
        return try {
            val array = JSONArray(index.readText())
            (0 until array.length()).mapNotNull { i ->
                val o = array.getJSONObject(i)
                Ticket(
                    o.getString("id"), o.optString("merchant", ""), o.getLong("createdAt"),
                    o.optString("imagePath", imageFile(o.getString("id")).absolutePath),
                    if (o.isNull("latitude")) null else o.optDouble("latitude"),
                    if (o.isNull("longitude")) null else o.optDouble("longitude"),
                    o.optString("place", ""), o.optString("amount", ""), o.optString("notes", "")
                )
            }.filter { File(it.imagePath).exists() }.sortedByDescending { it.createdAt }
        } catch (_: Exception) { emptyList() }
    }

    fun save(ticket: Ticket) {
        val updated = (all().filterNot { it.id == ticket.id } + ticket).sortedByDescending { it.createdAt }
        val array = JSONArray()
        updated.forEach { t ->
            array.put(JSONObject().put("id", t.id).put("merchant", t.merchant)
                .put("createdAt", t.createdAt).put("imagePath", t.imagePath)
                .put("latitude", t.latitude ?: JSONObject.NULL)
                .put("longitude", t.longitude ?: JSONObject.NULL).put("place", t.place)
                .put("amount", t.amount).put("notes", t.notes))
        }
        index.writeText(array.toString())
    }

    fun delete(ticket: Ticket) {
        File(ticket.imagePath).delete()
        val array = JSONArray()
        all().filterNot { it.id == ticket.id }.forEach { t ->
            array.put(JSONObject().put("id", t.id).put("merchant", t.merchant)
                .put("createdAt", t.createdAt).put("imagePath", t.imagePath)
                .put("latitude", t.latitude ?: JSONObject.NULL)
                .put("longitude", t.longitude ?: JSONObject.NULL).put("place", t.place)
                .put("amount", t.amount).put("notes", t.notes))
        }
        index.writeText(array.toString())
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            TicketVaultApp(
                onCheckUpdates = { callback -> checkLatestRelease(callback) },
                onInstallUpdate = { url, callback, progress -> downloadAndInstall(url, callback, progress) }
            )
        }
    }

    private fun downloadAndInstall(apkUrl: String, callback: (String) -> Unit, onProgress: (Long, Long) -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            callback("Android necesita que autorices a TicketVault a instalar actualizaciones. Activa «Permitir desde esta fuente» y vuelve a pulsar Actualizar.")
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + packageName)))
            return
        }
        lifecycleScope.launch {
            callback("Descargando actualización…")
            val apk = withContext(Dispatchers.IO) {
                try {
                    val folder = File(cacheDir, "updates").apply { mkdirs() }
                    val file = File(folder, "TicketVault-update.apk")
                    val connection = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 15000
                        readTimeout = 30000
                        instanceFollowRedirects = true
                        setRequestProperty("User-Agent", "TicketVault-Android")
                    }
                    connection.inputStream.use { input ->
                        FileOutputStream(file).use { output ->
                            val total = connection.contentLengthLong
                            var downloaded = 0L
                            var lastReported = 0L
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                output.write(buffer, 0, count)
                                downloaded += count
                                if (downloaded - lastReported >= 256 * 1024L || (total > 0 && downloaded >= total)) {
                                    lastReported = downloaded
                                    runOnUiThread { onProgress(downloaded, total) }
                                }
                            }
                            output.flush()
                        }
                    }
                    connection.disconnect()
                    if (file.length() < 100_000) throw IllegalStateException("El APK descargado parece incompleto")
                    file
                } catch (_: Exception) { null }
            }
            if (apk == null) {
                callback("No se pudo descargar la actualización. Comprueba tu conexión e inténtalo de nuevo.")
            } else {
                try {
                    val uri = FileProvider.getUriForFile(this@MainActivity, packageName + ".fileprovider", apk)
                    val install = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(install)
                    callback("Descarga terminada. Confirma la instalación en Android.")
                } catch (_: Exception) {
                    callback("No se pudo abrir el instalador de Android.")
                }
            }
        }
    }

    private fun checkLatestRelease(callback: (String?, String?) -> Unit) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val connection = (URL(GITHUB_RELEASES_API).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 10000
                        readTimeout = 10000
                        setRequestProperty("Accept", "application/vnd.github+json")
                        setRequestProperty("User-Agent", "TicketVault-Android")
                    }
                    val body = connection.inputStream.bufferedReader().use { it.readText() }
                    connection.disconnect()
                    val json = JSONObject(body)
                    val tag = json.optString("tag_name")
                    val assets = json.optJSONArray("assets") ?: JSONArray()
                    var apkUrl: String? = null
                    for (i in 0 until assets.length()) {
                        val asset = assets.getJSONObject(i)
                        if (asset.optString("name").endsWith(".apk", true)) {
                            apkUrl = asset.optString("browser_download_url")
                            break
                        }
                    }
                    Pair(tag, apkUrl)
                } catch (_: Exception) { null }
            }
            if (result == null) callback(null, null)
            else callback(result.first, result.second)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TicketVaultApp(
    onCheckUpdates: ((String?, String?) -> Unit) -> Unit,
    onInstallUpdate: (String, (String) -> Unit, (Long, Long) -> Unit) -> Unit
) {
    val context = LocalContext.current
    val importScope = rememberCoroutineScope()
    val store = remember { TicketStore(context) }
    var tickets by remember { mutableStateOf(store.all()) }
    var search by remember { mutableStateOf("") }
    var pendingFile by remember { mutableStateOf<File?>(null) }
    var captureTime by remember { mutableLongStateOf(0L) }
    var merchant by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var amountEdited by remember { mutableStateOf(false) }
    var ocrStatus by remember { mutableStateOf("") }
    var pendingLocation by remember { mutableStateOf<Location?>(null) }
    var showSaveDialog by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Ticket?>(null) }
    var imageToView by remember { mutableStateOf<Ticket?>(null) }
    var deleteTarget by remember { mutableStateOf<Ticket?>(null) }
    var editing by remember { mutableStateOf<Ticket?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var updateInfo by remember { mutableStateOf<String?>(null) }
    var updateUrl by remember { mutableStateOf<String?>(null) }
    var checkingUpdate by remember { mutableStateOf(false) }
    var downloadingUpdate by remember { mutableStateOf(false) }
    var updateProgress by remember { mutableFloatStateOf(0f) }
    var updateDownloaded by remember { mutableLongStateOf(0L) }
    var updateTotal by remember { mutableLongStateOf(-1L) }
    LaunchedEffect(Unit) {
        onCheckUpdates { tag, url ->
            if (!tag.isNullOrBlank() && !url.isNullOrBlank()) {
                val latest = tag.removePrefix("v").removePrefix("V")
                val newer = latest.split(".").mapNotNull { it.toIntOrNull() }
                val current = CURRENT_VERSION.split(".").mapNotNull { it.toIntOrNull() }
                val isNewer = (0 until maxOf(newer.size, current.size)).asSequence()
                    .map { i -> newer.getOrElse(i) { 0 }.compareTo(current.getOrElse(i) { 0 }) }
                    .firstOrNull { it != 0 }?.let { it > 0 } ?: false
                if (isNewer) {
                    updateInfo = "Nueva versión disponible: $tag"
                    updateUrl = url
                }
            }
        }
    }

    var galleryQueue by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var pendingSourceUri by remember { mutableStateOf<Uri?>(null) }
    var showOriginalDeleteDialog by remember { mutableStateOf(false) }
    var deleteOriginalUri by remember { mutableStateOf<Uri?>(null) }

    fun captureLocation(): Location? {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) return null
        return try {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            lm.getProviders(true).mapNotNull { provider ->
                try { lm.getLastKnownLocation(provider) } catch (_: SecurityException) { null }
            }.maxByOrNull { it.time }
        } catch (_: Exception) { null }
    }

    val exportBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.openOutputStream(uri)?.use { output ->
                    ZipOutputStream(output).use { zip ->
                        val csv = buildString {
                            appendLine("id,establecimiento,fecha,importe,latitud,longitud,notas,imagen")
                            tickets.forEach { t ->
                                fun q(value: String) = "\"" + value.replace("\"", "\"\"") + "\""
                                appendLine(listOf(t.id, q(t.merchant), q(DateFormat.getDateTimeInstance().format(Date(t.createdAt))),
                                    q(t.amount), q(t.latitude?.toString() ?: ""), q(t.longitude?.toString() ?: ""),
                                    q(t.notes), q(t.id + ".jpg")).joinToString(","))
                            }
                        }
                        zip.putNextEntry(ZipEntry("tickets.csv"))
                        zip.write(csv.toByteArray(Charsets.UTF_8))
                        zip.closeEntry()
                        tickets.forEach { t ->
                            val photo = File(t.imagePath)
                            if (photo.exists()) {
                                zip.putNextEntry(ZipEntry("fotos/" + t.id + ".jpg"))
                                photo.inputStream().use { it.copyTo(zip) }
                                zip.closeEntry()
                            }
                        }
                    }
                }
                status = "Copia exportada: ${tickets.size} tickets y sus fotografías."
            } catch (_: Exception) { status = "No se pudo crear la copia de seguridad." }
        }
    }
    fun importGalleryImage(source: Uri) {
        captureTime = System.currentTimeMillis()
        val id = "ticket_${captureTime}_${System.nanoTime()}"
        val destination = store.imageFile(id)
        importScope.launch {
            val imported = withContext(Dispatchers.IO) {
                try {
                    saveShrunkReceipt(destination) { context.contentResolver.openInputStream(source) }
                    true
                } catch (_: Exception) {
                    destination.delete()
                    false
                }
            }

            if (!imported) {
                status = "No se ha podido importar una de las fotografías."
                val next = galleryQueue.firstOrNull()
                if (next != null) { galleryQueue = galleryQueue.drop(1); importGalleryImage(next) }
                return@launch
            }

            pendingFile = destination
            pendingSourceUri = source
            pendingLocation = null
            merchant = ""
            amount = ""
            amountEdited = false
            notes = ""
            ocrStatus = "Leyendo la fotografía con OCR en el móvil…"
            showSaveDialog = true
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            recognizer.process(InputImage.fromFilePath(context, Uri.fromFile(destination)))
                .addOnSuccessListener { result ->
                    val receipt = readReceipt(result)
                    val detectedMerchant = receipt.merchant
                    if (merchant.isBlank() && detectedMerchant != null) merchant = detectedMerchant
                    if (!amountEdited) {
                        val detectedAmount = receipt.amount
                        if (detectedAmount != null) amount = detectedAmount
                        ocrStatus = receiptStatus(receipt)
                    }
                }
                .addOnFailureListener {
                    if (!amountEdited) ocrStatus = "No se ha podido leer la imagen. Puedes introducir el importe manualmente."
                }
                .addOnCompleteListener { recognizer.close() }
        }
    }


    val deleteOriginalLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) status = "Fotografía original eliminada de la galería."
        else status = "Se ha conservado la fotografía original."
        deleteOriginalUri = null
        val next = galleryQueue.firstOrNull()
        if (next != null) { galleryQueue = galleryQueue.drop(1); importGalleryImage(next) }
    }
    val galleryPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNotEmpty()) {
            galleryQueue = uris.drop(1)
            importGalleryImage(uris.first())
        }
    }

    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        if (success && pendingFile?.exists() == true && pendingFile!!.length() > 0) {
            val captured = pendingFile!!
            importScope.launch {
                // Reduce la foto de la cámara antes del OCR; si falla se conserva la original.
                withContext(Dispatchers.IO) {
                    try { saveShrunkReceipt(captured) { captured.inputStream() } } catch (_: Exception) { }
                }
            pendingLocation = captureLocation()
            merchant = ""
            amount = ""
            amountEdited = false
            notes = ""
            ocrStatus = "Leyendo el ticket con OCR en el móvil…"
            showSaveDialog = true
            try {
                val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                val image = InputImage.fromFilePath(context, Uri.fromFile(pendingFile!!))
                recognizer.process(image)
                    .addOnSuccessListener { result ->
                        val receipt = readReceipt(result)
                        val detectedMerchant = receipt.merchant
                        if (merchant.isBlank() && detectedMerchant != null) merchant = detectedMerchant
                        if (!amountEdited) {
                            val detectedAmount = receipt.amount
                            if (detectedAmount != null) amount = detectedAmount
                            ocrStatus = receiptStatus(receipt)
                        }
                    }
                    .addOnFailureListener {
                        if (!amountEdited) ocrStatus = "No se ha podido leer el ticket. Puedes introducir el importe manualmente."
                    }
                    .addOnCompleteListener { recognizer.close() }
            } catch (_: Exception) {
                ocrStatus = "No se ha podido procesar la imagen. Puedes introducir el importe manualmente."
            }
            }
        } else {
            pendingFile?.delete()
            status = "No se ha podido guardar la fotografía."
        }
    }


    fun startCapture() {
        captureTime = System.currentTimeMillis()
        val id = "ticket_${captureTime}"
        val file = store.imageFile(id)
        pendingFile = file
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        takePicture.launch(uri)
    }

    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { startCapture() }

    fun share(ticket: Ticket) {
        val file = File(ticket.imagePath)
        if (!file.exists()) { status = "No se encuentra la imagen."; return }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val details = buildString {
            append(ticket.merchant.ifBlank { "Ticket" })
            append("\n").append(DateFormat.getDateTimeInstance().format(Date(ticket.createdAt)))
            if (ticket.amount.isNotBlank()) append("\nImporte: ").append(ticket.amount)
            if (ticket.notes.isNotBlank()) append("\nNotas: ").append(ticket.notes)
            if (ticket.latitude != null) append("\nGPS: ").append(ticket.latitude).append(", ").append(ticket.longitude)
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Ticket - ${ticket.merchant}")
            putExtra(Intent.EXTRA_TEXT, details)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Compartir ticket"))
    }

    fun openInstaller(url: String) {
        try {
            val uri = Uri.parse(url)
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) { status = "No se ha podido abrir el instalador." }
    }

    MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF245B50), secondary = Color(0xFFD49A43))) {
        Scaffold(
            topBar = {
                CenterAlignedTopAppBar(
                    title = { Text("TicketVault", fontWeight = FontWeight.Bold) },
                    navigationIcon = { Icon(Icons.Default.ReceiptLong, contentDescription = null, modifier = Modifier.padding(start = 16.dp)) },
                    actions = {
                        AppSharingButton("TicketVault")
                        TextButton(onClick = { exportBackup.launch("TicketVault-copia.zip") }, enabled = tickets.isNotEmpty()) { Text("Exportar") }
                        TextButton(onClick = {
                            checkingUpdate = true
                            onCheckUpdates { tag, url ->
                                checkingUpdate = false
                                if (tag == null) updateInfo = "No se ha podido consultar GitHub. Comprueba tu conexión."
                                else {
                                    val latest = tag.removePrefix("v")
                                    val newer = latest.split(".").mapNotNull { it.toIntOrNull() }
                                    val current = CURRENT_VERSION.split(".").mapNotNull { it.toIntOrNull() }
                                    val isNewer = (0 until maxOf(newer.size, current.size)).asSequence()
                                        .map { i -> newer.getOrElse(i) { 0 }.compareTo(current.getOrElse(i) { 0 }) }
                                        .firstOrNull { it != 0 }?.let { it > 0 } ?: false
                                    if (isNewer) {
                                        if (!url.isNullOrBlank()) {
                                            updateInfo = "Nueva versión disponible: $tag"
                                            updateUrl = url
                                        } else {
                                            updateInfo = "GitHub publica $tag, pero todavía no hay ningún APK adjunto. Inténtalo más tarde."
                                            updateUrl = null
                                        }
                                    } else updateInfo = "Tienes la versión $CURRENT_VERSION. No hay actualizaciones."
                                }
                            }
                        }, enabled = !checkingUpdate) { Text(if (checkingUpdate) "…" else "Actualizar") }
                    }
                )
            },
            floatingActionButton = {
                ExtendedFloatingActionButton(onClick = {
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                        locationPermission.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
                    } else startCapture()
                }, icon = { Icon(Icons.Default.AddAPhoto, contentDescription = null) }, text = { Text("Fotografiar ticket") })
            }
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
                Text("Tus tickets, guardados en privado", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("Las fotos se guardan dentro de TicketVault, no aparecen en Galería ni en Google Fotos.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Exportar crea un ZIP con tus tickets y fotografías para conservar una copia de seguridad fuera del móvil.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = { galleryPicker.launch("image/*") }, modifier = Modifier.fillMaxWidth()) {
                    Text("Importar fotos desde galería")
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(value = search, onValueChange = { search = it }, modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Buscar comercio, importe o notas…") }, leadingIcon = { Icon(Icons.Default.Search, null) }, singleLine = true)
                Spacer(Modifier.height(10.dp))
                val filtered = tickets.filter {
                    it.merchant.contains(search, true) || it.place.contains(search, true) ||
                        it.amount.contains(search, true) || it.notes.contains(search, true) ||
                        DateFormat.getDateInstance().format(Date(it.createdAt)).contains(search, true)
                }
                if (filtered.isEmpty()) {
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Default.ReceiptLong, null, modifier = Modifier.size(52.dp), tint = MaterialTheme.colorScheme.outline)
                            Spacer(Modifier.height(8.dp))
                            Text(if (tickets.isEmpty()) "Todavía no tienes tickets" else "No hay resultados")
                            Text("Fotografía o importa un ticket desde la galería para crear tu archivo privado.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                } else {
                    LazyColumn(contentPadding = PaddingValues(bottom = 100.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        items(filtered, key = { it.id }) { ticket ->
                            Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().clickable { selected = ticket }) {
                                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    AsyncImage(
                                        model = ticket.imagePath,
                                        contentDescription = null,
                                        modifier = Modifier.size(64.dp).clip(RoundedCornerShape(8.dp)),
                                        contentScale = ContentScale.Crop
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(ticket.merchant.ifBlank { "Ticket sin identificar" }, fontWeight = FontWeight.Bold)
                                        Text(DateFormat.getDateTimeInstance().format(Date(ticket.createdAt)), style = MaterialTheme.typography.bodySmall)
                                        if (ticket.amount.isNotBlank()) Text(ticket.amount, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                                        Text(if (ticket.latitude != null) "Ubicación GPS guardada" else "Sin ubicación GPS",
                                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    IconButton(onClick = { share(ticket) }) { Icon(Icons.Default.Share, contentDescription = "Compartir") }
                                    IconButton(onClick = { deleteTarget = ticket }) { Icon(Icons.Default.Delete, contentDescription = "Eliminar") }
                                }
                            }
                        }
                    }
                }
                status?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(bottom = 8.dp)) }
            }
        }
    }

    if (showSaveDialog) {
        AlertDialog(
            onDismissRequest = { },
            title = { Text("Guardar ticket") },
            text = {
                Column {
                    OutlinedTextField(value = merchant, onValueChange = { merchant = it }, label = { Text("Establecimiento") }, placeholder = { Text("Ej. Carrefour, Burger King…") }, singleLine = true)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(value = amount, onValueChange = { amount = it; amountEdited = true }, label = { Text("Importe (opcional)") }, placeholder = { Text("Ej. 23,50 €") }, singleLine = true)
                    if (ocrStatus.isNotBlank()) { Text(ocrStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary); Spacer(Modifier.height(6.dp)) }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notas (opcional)") }, minLines = 2)
                    Spacer(Modifier.height(8.dp))
                    Text("Fecha y hora de captura: ${DateFormat.getDateTimeInstance().format(Date(captureTime))}", style = MaterialTheme.typography.bodySmall)
                    Text(if (pendingLocation != null) "Coordenadas GPS guardadas" else "Ubicación GPS no disponible. Puedes guardar igualmente.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val file = pendingFile
                    if (file != null) {
                        val loc = pendingLocation
                        store.save(Ticket(file.nameWithoutExtension, merchant.trim(), captureTime, file.absolutePath,
                            loc?.latitude, loc?.longitude, "", amount.trim(), notes.trim()))
                        tickets = store.all()
                    }
                    showSaveDialog = false
                    pendingFile = null
                    if (pendingSourceUri != null) showOriginalDeleteDialog = true
                    else {
                        val next = galleryQueue.firstOrNull()
                        if (next != null) { galleryQueue = galleryQueue.drop(1); importGalleryImage(next) }
                    }
                }) { Text("Guardar") }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingFile?.delete()
                    pendingFile = null
                    showSaveDialog = false
                    pendingSourceUri = null
                    val next = galleryQueue.firstOrNull()
                    if (next != null) { galleryQueue = galleryQueue.drop(1); importGalleryImage(next) }
                }) { Text("Descartar foto") }
            }
        )
    }

    if (showOriginalDeleteDialog) {
        AlertDialog(
            onDismissRequest = {
                showOriginalDeleteDialog = false
                pendingSourceUri = null
                val next = galleryQueue.firstOrNull()
                if (next != null) { galleryQueue = galleryQueue.drop(1); importGalleryImage(next) }
            },
            title = { Text("¿Eliminar la foto original?") },
            text = { Text("El ticket ya está guardado en TicketVault. Si eliminas la fotografía original, Android te pedirá confirmar el borrado en la galería. Si prefieres conservarla, no se tocará.") },
            confirmButton = {
                TextButton(onClick = {
                    val source = pendingSourceUri
                    showOriginalDeleteDialog = false
                    pendingSourceUri = null
                    if (source != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        try {
                            val request = MediaStore.createDeleteRequest(context.contentResolver, listOf(source))
                            deleteOriginalUri = source
                            deleteOriginalLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                        } catch (_: Exception) { status = "Android no ha permitido solicitar el borrado; la foto original se conserva." }
                    } else status = "En esta versión de Android no se puede solicitar el borrado desde TicketVault; la foto original se conserva."
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                        val next = galleryQueue.firstOrNull()
                        if (next != null) { galleryQueue = galleryQueue.drop(1); importGalleryImage(next) }
                    }
                }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Eliminar original") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showOriginalDeleteDialog = false
                    pendingSourceUri = null
                    status = "Foto importada; original conservado en la galería."
                    val next = galleryQueue.firstOrNull()
                    if (next != null) { galleryQueue = galleryQueue.drop(1); importGalleryImage(next) }
                }) { Text("Conservar original") }
            }
        )
    }

    selected?.let { ticket ->
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(ticket.merchant.ifBlank { "Detalle del ticket" }) },
            text = {
                Column(Modifier.fillMaxWidth()) {
                    AsyncImage(
                        model = ticket.imagePath,
                        contentDescription = "Vista previa del ticket",
                        modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp).clip(RoundedCornerShape(10.dp)).clickable { imageToView = ticket },
                        contentScale = ContentScale.Fit
                    )
                    Text("Toca la imagen para ampliarla", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(8.dp))
                    Text(DateFormat.getDateTimeInstance().format(Date(ticket.createdAt)))
                    if (ticket.amount.isNotBlank()) Text("Importe: ${ticket.amount}")
                    if (ticket.notes.isNotBlank()) Text("Notas: ${ticket.notes}")
                    if (ticket.latitude != null) Text("GPS: %.6f, %.6f".format(Locale.US, ticket.latitude, ticket.longitude))
                }
            },
            confirmButton = { TextButton(onClick = { imageToView = ticket }) { Text("Ver y ampliar") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { editing = ticket; selected = null }) { Icon(Icons.Default.Edit, null); Text("Editar") }
                    TextButton(onClick = { share(ticket) }) { Text("Compartir") }
                    TextButton(onClick = { selected = null }) { Text("Cerrar") }
                }
            }
        )
    }

    editing?.let { ticket ->
        var editMerchant by remember(ticket.id) { mutableStateOf(ticket.merchant) }
        var editAmount by remember(ticket.id) { mutableStateOf(ticket.amount) }
        var editNotes by remember(ticket.id) { mutableStateOf(ticket.notes) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Editar ticket") },
            text = {
                Column {
                    OutlinedTextField(editMerchant, { editMerchant = it }, label = { Text("Establecimiento") }, singleLine = true)
                    OutlinedTextField(editAmount, { editAmount = it }, label = { Text("Importe") }, singleLine = true)
                    OutlinedTextField(editNotes, { editNotes = it }, label = { Text("Notas") }, minLines = 2)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    store.save(ticket.copy(merchant = editMerchant.trim(), amount = editAmount.trim(), notes = editNotes.trim()))
                    tickets = store.all()
                    editing = null
                }) { Text("Guardar cambios") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancelar") } }
        )
    }

    deleteTarget?.let { ticket ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Eliminar ticket") },
            text = { Text("Se eliminarán definitivamente la fotografía y sus datos. Esta acción no se puede deshacer.") },
            confirmButton = {
                TextButton(onClick = {
                    store.delete(ticket)
                    tickets = store.all()
                    if (selected?.id == ticket.id) selected = null
                    deleteTarget = null
                }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Eliminar definitivamente") }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Cancelar") } }
        )
    }

    imageToView?.let { ticket ->
        val fullImageRequest = remember(ticket.imagePath) {
            ImageRequest.Builder(context).data(ticket.imagePath).size(Size.ORIGINAL).build()
        }
        var scale by remember(ticket.id) { mutableFloatStateOf(1f) }
        var offsetX by remember(ticket.id) { mutableFloatStateOf(0f) }
        var offsetY by remember(ticket.id) { mutableFloatStateOf(0f) }
        Dialog(onDismissRequest = { imageToView = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().padding(8.dp), contentAlignment = Alignment.Center) {
                AsyncImage(
                    model = fullImageRequest,
                    contentDescription = "Fotografía ampliable del ticket",
                    modifier = Modifier.fillMaxSize().pointerInput(ticket.id) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            scale = (scale * zoom).coerceIn(1f, 6f)
                            offsetX += pan.x
                            offsetY += pan.y
                        }
                    }.graphicsLayer(scaleX = scale, scaleY = scale, translationX = offsetX, translationY = offsetY),
                    contentScale = ContentScale.Fit
                )
                TextButton(onClick = { imageToView = null }, modifier = Modifier.align(Alignment.TopEnd)) { Text("Cerrar", color = Color.White) }
                Text("Pellizca para ampliar · arrastra para moverte", modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp), color = Color.White)
            }
        }
    }

    updateInfo?.let { message ->
        AlertDialog(
            onDismissRequest = { if (!downloadingUpdate) { updateInfo = null; updateUrl = null } },
            title = { Text("Actualizaciones") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(message)
                    if (downloadingUpdate) {
                        if (updateTotal > 0) {
                            LinearProgressIndicator(progress = updateProgress / 100f, modifier = Modifier.fillMaxWidth())
                            Text("${updateProgress.toInt()} % · ${"%.1f".format(updateDownloaded / 1048576f)} / ${"%.1f".format(updateTotal / 1048576f)} MB", style = MaterialTheme.typography.bodySmall)
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Text("Descargando APK…", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton = {
                if (updateUrl != null) TextButton(onClick = {
                    downloadingUpdate = true
                    updateProgress = 0f
                    updateDownloaded = 0L
                    updateTotal = -1L
                    onInstallUpdate(updateUrl!!, { result ->
                        downloadingUpdate = false
                        status = result
                        updateInfo = null
                        updateUrl = null
                    }, { downloaded, total ->
                        updateDownloaded = downloaded
                        updateTotal = total
                        if (total > 0) updateProgress = downloaded.toFloat() / total * 100f
                    })
                }, enabled = !downloadingUpdate) { Text(if (downloadingUpdate) "Descargando…" else "Actualizar") }
                else TextButton(onClick = { updateInfo = null }) { Text("Aceptar") }
            },
            dismissButton = {
                if (updateUrl != null) TextButton(enabled = !downloadingUpdate, onClick = { updateInfo = null; updateUrl = null }) {
                    Text("Más tarde")
                }
            }
        )
    }
}
