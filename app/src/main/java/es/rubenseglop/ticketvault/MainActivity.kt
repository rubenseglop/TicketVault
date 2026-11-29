package es.rubenseglop.ticketvault

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale

data class Ticket(
    val id: String,
    val merchant: String,
    val createdAt: Long,
    val imagePath: String,
    val latitude: Double?,
    val longitude: Double?,
    val place: String
)

class TicketStore(private val context: Context) {
    private val folder = File(context.filesDir, "receipts").apply { mkdirs() }
    private val index = File(context.filesDir, "tickets.json")

    fun imageFile(id: String) = File(folder, "$id.jpg")

    fun all(): List<Ticket> {
        if (!index.exists()) return emptyList()
        return try {
            val array = JSONArray(index.readText())
            (0 until array.length()).map { i ->
                val o = array.getJSONObject(i)
                Ticket(o.getString("id"), o.optString("merchant", ""), o.getLong("createdAt"),
                    o.getString("imagePath"),
                    if (o.isNull("latitude")) null else o.getDouble("latitude"),
                    if (o.isNull("longitude")) null else o.getDouble("longitude"),
                    o.optString("place", ""))
            }.sortedByDescending { it.createdAt }
        } catch (_: Exception) { emptyList() }
    }

    fun save(ticket: Ticket) {
        val updated = (all().filterNot { it.id == ticket.id } + ticket)
        val array = JSONArray()
        updated.forEach { t ->
            array.put(JSONObject().put("id", t.id).put("merchant", t.merchant)
                .put("createdAt", t.createdAt).put("imagePath", t.imagePath)
                .put("latitude", t.latitude ?: JSONObject.NULL)
                .put("longitude", t.longitude ?: JSONObject.NULL).put("place", t.place))
        }
        index.writeText(array.toString())
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { TicketVaultApp() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TicketVaultApp() {
    val context = LocalContext.current
    val store = remember { TicketStore(context) }
    var tickets by remember { mutableStateOf(store.all()) }
    var search by remember { mutableStateOf("") }
    var pendingFile by remember { mutableStateOf<File?>(null) }
    var merchant by remember { mutableStateOf("") }
    var pendingLocation by remember { mutableStateOf<Location?>(null) }
    var showSaveDialog by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }

    fun captureLocation(): Location? {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) return null
        return try {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val providers = lm.getProviders(true)
            providers.mapNotNull { provider ->
                try { lm.getLastKnownLocation(provider) } catch (_: SecurityException) { null }
            }.maxByOrNull { it.time }
        } catch (_: Exception) { null }
    }

    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        if (success && pendingFile?.exists() == true && pendingFile!!.length() > 0) {
            pendingLocation = captureLocation()
            merchant = ""
            showSaveDialog = true
        } else {
            pendingFile?.delete()
            status = "No se ha podido guardar la fotografía."
        }
    }

    fun startCapture() {
        val id = "ticket_${System.currentTimeMillis()}"
        val file = store.imageFile(id)
        pendingFile = file
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        takePicture.launch(uri)
    }

    fun share(ticket: Ticket) {
        val file = File(ticket.imagePath)
        if (!file.exists()) { status = "No se encuentra la imagen."; return }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(android.content.Intent.EXTRA_STREAM, uri)
            putExtra(android.content.Intent.EXTRA_SUBJECT, "Ticket - ${ticket.merchant}")
            putExtra(android.content.Intent.EXTRA_TEXT, "${ticket.merchant}\n${DateFormat.getDateTimeInstance().format(Date(ticket.createdAt))}\n" +
                if (ticket.latitude != null) "Ubicación: ${ticket.latitude}, ${ticket.longitude}" else "Ubicación no disponible")
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(android.content.Intent.createChooser(intent, "Compartir ticket"))
    }

    MaterialTheme(colorScheme = lightColorScheme(primary = androidx.compose.ui.graphics.Color(0xFF245B50), secondary = androidx.compose.ui.graphics.Color(0xFFD49A43))) {
        Scaffold(
            topBar = {
                CenterAlignedTopAppBar(
                    title = { Text("TicketVault", fontWeight = FontWeight.Bold) },
                    navigationIcon = { Icon(Icons.Default.ReceiptLong, contentDescription = null, modifier = Modifier.padding(start = 16.dp)) }
                )
            },
            floatingActionButton = {
                ExtendedFloatingActionButton(onClick = {
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                        locationPermission.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
                    }
                    startCapture()
                }, icon = { Icon(Icons.Default.AddAPhoto, contentDescription = null) }, text = { Text("Fotografiar ticket") })
            }
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
                Text("Tus tickets, guardados en privado", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("Las fotos se almacenan dentro de TicketVault. No aparecen en Galería ni en Google Fotos.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(value = search, onValueChange = { search = it }, modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Buscar por establecimiento…") }, leadingIcon = { Icon(Icons.Default.Search, null) }, singleLine = true)
                Spacer(Modifier.height(12.dp))
                val filtered = tickets.filter { it.merchant.contains(search, true) || it.place.contains(search, true) }
                if (filtered.isEmpty()) {
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Default.ReceiptLong, null, modifier = Modifier.size(52.dp), tint = MaterialTheme.colorScheme.outline)
                            Spacer(Modifier.height(8.dp))
                            Text(if (tickets.isEmpty()) "Todavía no tienes tickets" else "No hay resultados")
                            Text("Pulsa «Fotografiar ticket» para empezar.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                } else {
                    LazyColumn(contentPadding = PaddingValues(bottom = 100.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(filtered, key = { it.id }) { ticket ->
                            Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                                Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(ticket.merchant.ifBlank { "Ticket sin identificar" }, fontWeight = FontWeight.Bold)
                                        Text(DateFormat.getDateTimeInstance().format(Date(ticket.createdAt)), style = MaterialTheme.typography.bodySmall)
                                        Text(if (ticket.latitude != null) "GPS: %.5f, %.5f".format(Locale.US, ticket.latitude, ticket.longitude) else "Sin ubicación GPS",
                                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    IconButton(onClick = { share(ticket) }) { Icon(Icons.Default.Share, contentDescription = "Compartir") }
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
            onDismissRequest = { showSaveDialog = false },
            title = { Text("Guardar ticket") },
            text = {
                Column {
                    OutlinedTextField(value = merchant, onValueChange = { merchant = it }, label = { Text("Establecimiento") }, placeholder = { Text("Ej. Carrefour, Burger King…") }, singleLine = true)
                    Spacer(Modifier.height(8.dp))
                    Text(if (pendingLocation != null) "Ubicación GPS guardada" else "No se ha obtenido ubicación GPS (puedes guardar igualmente).", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val file = pendingFile
                    if (file != null) {
                        val loc = pendingLocation
                        store.save(Ticket(file.nameWithoutExtension, merchant.trim(), System.currentTimeMillis(), file.absolutePath,
                            loc?.latitude, loc?.longitude, ""))
                        tickets = store.all()
                    }
                    showSaveDialog = false
                    pendingFile = null
                }) { Text("Guardar") }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingFile?.delete()
                    pendingFile = null
                    showSaveDialog = false
                }) { Text("Descartar") }
            }
        )
    }
}
