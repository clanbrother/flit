package com.flit.share

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.ByteMatrix
import com.google.zxing.qrcode.encoder.Encoder
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

private val Tangerine = Color(0xFFFF5314)
private val Cobalt = Color(0xFF2433D9)
private val Sun = Color(0xFFFFD23F)
private val Ink = Color(0xFF16120F)
private val Mist = Color(0xFFF1EEEB)

private val Display = FontFamily(Font(R.font.bricolage_extrabold, FontWeight.ExtraBold))
private val Body = FontFamily(Font(R.font.dmsans_medium, FontWeight.Normal), Font(R.font.dmsans_bold, FontWeight.Bold))

private val FlitType = Typography().let { t ->
    t.copy(
        bodyLarge = t.bodyLarge.copy(fontFamily = Body),
        bodyMedium = t.bodyMedium.copy(fontFamily = Body),
        labelLarge = t.labelLarge.copy(fontFamily = Body),
        titleSmall = t.titleSmall.copy(fontFamily = Body),
        headlineSmall = t.headlineSmall.copy(fontFamily = Display),
    )
}

private const val SWIFT =
    "M50 10C56 15 58 24 56 34C72 35 87 48 93 71C81 58 69 52 56 52C55 62 58 71 65 87L50 75L35 87C42 71 45 62 44 52C31 52 19 58 7 71C13 48 28 35 44 34C42 24 44 15 50 10Z"

class MainActivity : ComponentActivity() {
    private val model: FlitModel by viewModels()

    override fun onResume() {
        super.onResume()
        model.checkUpdate()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent { MaterialTheme(typography = FlitType) { Root(model) } }
    }
}

private fun radioPermissions(): Array<String> = buildList {
    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.NEARBY_WIFI_DEVICES)
    else { add(Manifest.permission.ACCESS_FINE_LOCATION); add(Manifest.permission.ACCESS_COARSE_LOCATION) }
    if (Build.VERSION.SDK_INT >= 31) {
        add(Manifest.permission.BLUETOOTH_SCAN)
        add(Manifest.permission.BLUETOOTH_ADVERTISE)
        add(Manifest.permission.BLUETOOTH_CONNECT)
    }
}.toTypedArray()

private fun allPermissions(): Array<String> =
    radioPermissions() + Manifest.permission.CAMERA + mediaPermissions()

/** First run asks for a name and permissions. Later runs ask again only for what is missing. */
@Composable
private fun Root(m: FlitModel) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var editing by remember { mutableStateOf(false) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { m.loadGallery() }
    LaunchedEffect(Unit) {
        m.loadGallery()
        val missing = (radioPermissions() + Manifest.permission.CAMERA).any {
            context.checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED
        } || !canSeeMedia(context)
        if (m.deviceName.isNotEmpty() && missing) permissions.launch(allPermissions())
    }
    if (m.deviceName.isEmpty() || editing) {
        NameScreen(if (m.deviceName.isEmpty()) m.suggestedName else m.deviceName) { name ->
            m.saveName(name)
            editing = false
            permissions.launch(allPermissions())
        }
    } else {
        App(m) { editing = true }
    }
}

@Composable
private fun NameScreen(initial: String, onSave: (String) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var name by remember { mutableStateOf(initial.take(24)) }
    Box(Modifier.fillMaxSize().background(Tangerine).safeDrawingPadding()) {
        Column(
            Modifier.fillMaxSize().padding(22.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Swift(72.dp, Ink)
            Title("Name this phone")
            Text("Other people see this name when you send them something.", color = Ink)
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(24) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = Color.White, unfocusedContainerColor = Color.White,
                    focusedTextColor = Ink, unfocusedTextColor = Ink,
                ),
            )
            Text("Flit then asks for nearby devices, Bluetooth, camera, photos and videos.", color = Ink)
            Pill("Continue", Ink, Color.White, enabled = name.isNotBlank()) { onSave(name) }
            if (!context.packageManager.canRequestPackageInstalls()) {
                TextButton({
                    context.startActivity(
                        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:${context.packageName}"))
                    )
                }) { Text("Also allow installing received apps (optional)", color = Ink, fontWeight = FontWeight.Bold) }
            }
        }
    }
}

/** Asks for permissions, then for Wi-Fi and Bluetooth to be turned on, then continues. */
@Composable
private fun withRadios(): (() -> Unit) -> Unit {
    val context = androidx.compose.ui.platform.LocalContext.current
    var next by remember { mutableStateOf<(() -> Unit)?>(null) }
    val bluetooth = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        next?.invoke()
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if (!wifi.isWifiEnabled) {
            // Apps cannot switch Wi-Fi on themselves. The user turns it on and taps again.
            context.startActivity(Intent(Settings.Panel.ACTION_WIFI))
        } else if (adapter != null && !adapter.isEnabled) {
            // Bluetooth is only needed for code entry, so carry on even if refused.
            runCatching { bluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
                .onFailure { next?.invoke() }
        } else {
            next?.invoke()
        }
    }
    return { action ->
        next = action
        permissions.launch(radioPermissions())
    }
}

@Composable
private fun App(m: FlitModel, onRename: () -> Unit) {
    BackHandler(enabled = m.screen != Screen.HOME) { m.home() }
    val background = when (m.screen) {
        Screen.PICK -> Color.White
        Screen.CONNECT -> Cobalt
        Screen.TRANSFER -> Ink
        Screen.DONE -> Sun
        else -> Tangerine
    }
    Box(Modifier.fillMaxSize().background(background).safeDrawingPadding()) {
        when (m.screen) {
            Screen.HOME -> Home(m, onRename)
            Screen.PICK -> PickScreen(m)
            Screen.CONNECT -> Connect(m)
            Screen.RECEIVE -> Receive(m)
            Screen.TRANSFER -> Transfer(m)
            Screen.DONE -> Done(m)
        }
    }
    m.viewing?.let { item -> Viewer(item) { m.viewing = null } }
    m.request?.let { r ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Accept from ${r.sender}?") },
            text = { Text(r.summary) },
            confirmButton = { TextButton({ m.answer(true) }) { Text("Accept") } },
            dismissButton = { TextButton({ m.answer(false) }) { Text("Decline") } },
        )
    }
}

@Composable
private fun Swift(size: Dp, color: Color, modifier: Modifier = Modifier) {
    val path = remember { PathParser().parsePathString(SWIFT).toPath() }
    Canvas(modifier.size(size)) {
        val k = this.size.width / 100f
        scale(k, k, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            rotate(45f, pivot = androidx.compose.ui.geometry.Offset(50f, 50f)) { drawPath(path, color) }
        }
    }
}

@Composable
private fun Title(text: String, color: Color = Ink) =
    Text(text, color = color, fontSize = 40.sp, lineHeight = 44.sp, fontFamily = Display, fontWeight = FontWeight.ExtraBold)

@Composable
private fun Pill(text: String, fill: Color, ink: Color, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().height(60.dp),
        colors = ButtonDefaults.buttonColors(containerColor = fill, contentColor = ink),
    ) { Text(text, fontSize = 18.sp, fontFamily = Display, fontWeight = FontWeight.ExtraBold) }
}

@Composable
private fun Home(m: FlitModel, onRename: () -> Unit) {
    val radios = withRadios()
    Column(
        Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Swift(40.dp, Ink)
            Text("flit", color = Ink, fontSize = 34.sp, fontFamily = Display, fontWeight = FontWeight.ExtraBold)
            Spacer(Modifier.weight(1f))
            TextButton(onRename, Modifier.weight(1f, fill = false)) {
                Text(m.deviceName, color = Ink, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (m.update != null) UpdateButton(m.updateProgress) { m.installUpdate() }
        }
        m.update?.let {
            Text(
                if (m.updateProgress == null) "Version ${it.version} is ready. Tap the arrow to update."
                else "Downloading ${it.version}",
                color = Ink, fontWeight = FontWeight.Bold, fontSize = 13.sp,
            )
        }
        Box(
            Modifier.fillMaxWidth().height(250.dp).clip(RoundedCornerShape(32.dp, 32.dp, 32.dp, 6.dp))
                .background(Ink).clickable { m.openPick() }.padding(22.dp)
        ) {
            Swift(150.dp, Tangerine, Modifier.align(Alignment.TopEnd))
            Column(Modifier.align(Alignment.BottomStart)) {
                Text("Send", color = Color.White, fontSize = 72.sp, fontFamily = Display, fontWeight = FontWeight.ExtraBold)
                Text("Files, photos, apps and games", color = Color.White)
            }
        }
        Box(
            Modifier.fillMaxWidth().height(132.dp).clip(RoundedCornerShape(6.dp, 32.dp, 32.dp, 32.dp))
                .background(Cobalt).clickable { radios { m.startReceiving() } }.padding(22.dp),
            contentAlignment = Alignment.CenterStart,
        ) { Text("Receive", color = Color.White, fontSize = 48.sp, fontFamily = Display, fontWeight = FontWeight.ExtraBold) }
        m.error?.let { Text(it, color = Ink, fontWeight = FontWeight.Bold) }
        if (m.received.isNotEmpty()) {
            Text("Received", color = Ink, fontSize = 22.sp, fontFamily = Display, fontWeight = FontWeight.ExtraBold)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(m.received.take(30), key = { it.id }) { item ->
                    MediaTile(item, false, Modifier.size(96.dp)) { m.viewing = item }
                }
            }
        }
        Recent(m.recent)
    }
}

@Composable
private fun Recent(records: List<Record>) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(Color.White).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Just flown", color = Ink, fontSize = 22.sp, fontFamily = Display, fontWeight = FontWeight.ExtraBold)
        if (records.isEmpty()) Text("Nothing yet. Your transfers show up here.", color = Ink)
        records.forEach { r ->
            Column {
                Text(r.title, color = Ink, fontWeight = FontWeight.Bold, maxLines = 1)
                val whenText = android.text.format.DateUtils.getRelativeTimeSpanString(r.time).toString()
                Text("${if (r.sent) "Sent to" else "From"} ${r.peer}, $whenText", color = Ink, fontSize = 13.sp)
            }
        }
    }
}

/** Shown at the top right only when a newer build exists. */
@Composable
private fun UpdateButton(progress: Float?, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).semantics { contentDescription = "Update Flit" }) {
        Box(
            Modifier.align(Alignment.Center).size(44.dp).clip(RoundedCornerShape(16.dp)).background(Ink)
                .clickable(enabled = progress == null, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            if (progress == null) Text("\u2193", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            else CircularProgressIndicator(progress = { progress }, modifier = Modifier.size(24.dp), color = Sun, strokeWidth = 3.dp)
        }
        if (progress == null) {
            Box(
                Modifier.align(Alignment.TopEnd).size(14.dp).clip(RoundedCornerShape(7.dp)).background(Sun)
                    .border(2.dp, Ink, RoundedCornerShape(7.dp)),
            )
        }
    }
}

@Composable
private fun PickScreen(m: FlitModel) {
    var tab by remember { mutableStateOf(0) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { m.addFiles(it) }
    val access = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { m.loadGallery() }
    val radios = withRadios()
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        BackButton(Ink, Color.White) { m.home() }
        Title("What's flying?")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Apps", "Photos", "Videos", "Files").forEachIndexed { i, name ->
                Box(
                    Modifier.weight(1f).height(46.dp).clip(RoundedCornerShape(23.dp))
                        .border(2.dp, Ink, RoundedCornerShape(23.dp))
                        .background(if (tab == i) Ink else Color.White)
                        .selectable(selected = tab == i) { tab = i },
                    contentAlignment = Alignment.Center,
                ) { Text(name, color = if (tab == i) Color.White else Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
            }
        }
        val needsAccess = (tab == 1 || tab == 2) && !canSeeMedia(context)
        when {
            needsAccess -> Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Allow access to see your photos and videos here.", color = Ink)
                Pill("Allow access", Cobalt, Color.White) { access.launch(mediaPermissions()) }
                TextButton({
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${context.packageName}"))
                    )
                }) { Text("Nothing happens? Open settings", color = Cobalt) }
            }
            tab == 0 -> LazyVerticalGrid(
                GridCells.Fixed(3), Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                gridItems(m.apps, key = { it.id }) { app -> AppTile(app, app.id in m.selected) { m.toggle(app.id) } }
            }
            tab == 1 || tab == 2 -> {
                val list = if (tab == 1) m.photos else m.videos
                if (list.isEmpty()) {
                    Box(Modifier.weight(1f)) { Text(if (tab == 1) "No photos to show." else "No videos to show.", color = Ink) }
                } else {
                    LazyVerticalGrid(
                        GridCells.Fixed(3), Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        gridItems(list, key = { it.id }) { item ->
                            MediaTile(item, item.id in m.selected, Modifier.fillMaxWidth().aspectRatio(1f)) { m.toggle(item.id) }
                        }
                    }
                }
            }
            else -> Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("Browse files", Ink, Color.White) { chooser.launch(arrayOf("*/*")) }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(m.files, key = { it.id }) { pick ->
                        val on = pick.id in m.selected
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(if (on) Sun else Mist)
                                .clickable { m.toggle(pick.id) }.padding(18.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(pick.title, color = Ink, fontWeight = FontWeight.Bold)
                                Text(sizeText(pick.size), color = Ink, fontSize = 12.sp)
                            }
                            if (on) Check()
                        }
                    }
                }
            }
        }
        val chosen = m.chosen()
        Pill(
            if (chosen.isEmpty()) "Choose something"
            else "Send ${chosen.size} ${if (chosen.size == 1) "item" else "items"}, ${sizeText(chosen.sumOf { it.size })}",
            Tangerine, Ink, enabled = chosen.isNotEmpty(),
        ) { radios { m.openConnect() } }
    }
}

@Composable
private fun BackButton(fill: Color, ink: Color, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp).clip(RoundedCornerShape(16.dp)).background(fill)
            .clickable(onClickLabel = "Back", onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text("\u2190", color = ink, fontSize = 26.sp, fontWeight = FontWeight.Bold) }
}

@Composable
private fun Check() {
    Box(Modifier.size(26.dp).clip(RoundedCornerShape(13.dp)).background(Ink), contentAlignment = Alignment.Center) {
        Text("\u2713", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun AppTile(app: Pick, on: Boolean, onClick: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val icon by produceState<Bitmap?>(null, app.id) {
        value = withContext(Dispatchers.IO) { appIcon(context, app.id.removePrefix("app:")) }
    }
    val shape = RoundedCornerShape(22.dp)
    Box(
        Modifier.clip(shape).background(if (on) Sun else Mist).border(3.dp, if (on) Ink else Mist, shape)
            .selectable(selected = on, onClick = onClick).padding(10.dp),
    ) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(56.dp)) { icon?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize()) } }
            Text(app.title, color = Ink, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sizeText(app.size), color = Ink, fontSize = 11.sp)
        }
        if (on) Box(Modifier.align(Alignment.TopEnd)) { Check() }
    }
}

@Composable
private fun MediaTile(item: Media, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val image by produceState<Bitmap?>(null, item.id) {
        value = withContext(Dispatchers.IO) { thumbnail(context, item.uri, 320) }
    }
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier.clip(shape).background(Mist).border(if (on) 4.dp else 0.dp, if (on) Tangerine else Color.Transparent, shape)
            .clickable(onClickLabel = item.name, onClick = onClick),
    ) {
        image?.let { Image(it.asImageBitmap(), item.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        if (item.video) {
            Text(
                "\u25B6 ${sizeText(item.size)}", color = Color.White, fontSize = 11.sp,
                modifier = Modifier.align(Alignment.BottomStart).padding(6.dp)
                    .clip(RoundedCornerShape(8.dp)).background(Ink).padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        if (on) Box(Modifier.align(Alignment.TopEnd).padding(6.dp)) { Check() }
    }
}

/** Full-screen photo or video inside Flit. */
@Composable
private fun Viewer(item: Media, onClose: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    BackHandler(onBack = onClose)
    Box(Modifier.fillMaxSize().background(Ink).safeDrawingPadding()) {
        if (item.video) {
            AndroidView(
                factory = {
                    VideoView(it).apply {
                        val controls = MediaController(it)
                        controls.setAnchorView(this)
                        setMediaController(controls)
                        setVideoURI(item.uri)
                        setOnPreparedListener { start() }
                    }
                },
                modifier = Modifier.align(Alignment.Center),
            )
        } else {
            val image by produceState<Bitmap?>(null, item.id) {
                value = withContext(Dispatchers.IO) { thumbnail(context, item.uri, 2048) }
            }
            image?.let { Image(it.asImageBitmap(), item.name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
        }
        Box(Modifier.padding(16.dp)) { BackButton(Color.White, Ink, onClose) }
    }
}

@Composable
private fun Connect(m: FlitModel) {
    var typing by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result -> result.contents?.let(m::connectByQr) }
    Column(
        Modifier.fillMaxSize().padding(18.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        BackButton(Color.White, Ink) { m.openPick() }
        Title("Find the other phone", Color.White)
        if (!typing) {
            Pill("Scan QR", Tangerine, Ink) {
                scanner.launch(
                    ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                        .setPrompt("Point at the receiver's QR").setBeepEnabled(false)
                        .setCaptureActivity(ScanActivity::class.java).setOrientationLocked(true)
                )
            }
            Pill("Can't scan? Enter code", Sun, Ink) { typing = true }
        } else {
            Text("Type the 4 digits on the receiver's screen.", color = Color.White)
            Digits(typed.padEnd(4), Color.White, Ink)
            listOf("123", "456", "789", "C0<").forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { key ->
                        Pill(
                            when (key) { 'C' -> "Clear"; '<' -> "Del"; else -> key.toString() },
                            Ink, Color.White, Modifier.weight(1f),
                        ) {
                            typed = when (key) {
                                'C' -> ""
                                '<' -> typed.dropLast(1)
                                else -> (typed + key).take(4)
                            }
                        }
                    }
                }
            }
            Pill("Connect", Tangerine, Ink, enabled = typed.length == 4) { m.connectByCode(typed) }
            TextButton({ typing = false }) { Text("Scan instead", color = Color.White) }
        }
        if (m.status.isNotEmpty()) Text(m.status, color = Color.White, fontWeight = FontWeight.Bold)
        m.error?.let { Text(it, color = Sun, fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun Digits(value: String, fill: Color, ink: Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        value.forEach { d ->
            Box(
                Modifier.weight(1f).height(76.dp).clip(RoundedCornerShape(20.dp)).background(fill),
                contentAlignment = Alignment.Center,
            ) { Text(d.toString(), color = ink, fontSize = 40.sp, fontFamily = Display, fontWeight = FontWeight.ExtraBold) }
        }
    }
}

private fun qrMatrix(text: String): ByteMatrix = Encoder.encode(
    text, ErrorCorrectionLevel.Q, mapOf(EncodeHintType.CHARACTER_SET to "UTF-8"),
).matrix

/** A QR with dot modules, soft cobalt corners and the swift in the middle. */
@Composable
private fun CuteQr(text: String, modifier: Modifier = Modifier) {
    val matrix = remember(text) { qrMatrix(text) }
    Box(modifier.semantics { contentDescription = "Pairing QR code" }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val n = matrix.width
            val m = size.width / n
            fun eye(x: Int, y: Int) = (x < 7 && y < 7) || (x >= n - 7 && y < 7) || (x < 7 && y >= n - 7)
            for (y in 0 until n) for (x in 0 until n) {
                if (matrix.get(x, y).toInt() == 1 && !eye(x, y)) {
                    drawCircle(Ink, m * 0.5f, Offset((x + 0.5f) * m, (y + 0.5f) * m))
                }
            }
            for ((ex, ey) in listOf(0 to 0, n - 7 to 0, 0 to n - 7)) {
                fun square(inset: Int, side: Int, radius: Float, color: Color) = drawRoundRect(
                    color, Offset((ex + inset) * m, (ey + inset) * m),
                    androidx.compose.ui.geometry.Size(side * m, side * m), CornerRadius(radius * m, radius * m),
                )
                square(0, 7, 2.2f, Cobalt)
                square(1, 5, 1.4f, Color.White)
                square(2, 3, 1f, Cobalt)
            }
        }
        // The badge covers about a fifth of the width, well within level Q error correction.
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val badge = maxWidth * 0.22f
            Box(
                Modifier.size(badge).clip(RoundedCornerShape(badge * 0.3f)).background(Color.White),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(badge * 0.8f).clip(RoundedCornerShape(badge)).background(Tangerine),
                    contentAlignment = Alignment.Center,
                ) { Swift(badge * 0.6f, Color.White) }
            }
        }
    }
}

@Composable
private fun Receive(m: FlitModel) {
    Column(
        Modifier.fillMaxSize().padding(18.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.align(Alignment.Start)) { BackButton(Ink, Color.White) { m.home() } }
        Title("Land it here")
        val ticket = m.ticket
        if (ticket == null) {
            Text(m.status, color = Ink, fontWeight = FontWeight.Bold)
            CircularProgressIndicator(color = Ink)
        } else {
            val encoded = remember(ticket) { ticket.encode() }
            Box(Modifier.clip(RoundedCornerShape(32.dp)).background(Color.White).padding(24.dp)) {
                CuteQr(encoded, Modifier.size(246.dp))
            }
            if (m.bluetoothReady) {
                Text("Sender scans this, or types the code", color = Ink, fontWeight = FontWeight.Bold)
                Digits(m.code, Ink, Color.White)
            } else {
                Text("Sender scans this. Code entry needs Bluetooth on this phone.", color = Ink, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun Transfer(m: FlitModel) {
    val fraction = if (m.total > 0) m.done.toFloat() / m.total else 0f
    Column(Modifier.fillMaxSize().padding(22.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Title(m.status, Color.White)
        Swift(120.dp, Color.White, Modifier.align(Alignment.CenterHorizontally))
        Text("%.1f".format(m.speed), color = Sun, fontSize = 96.sp, fontFamily = Display, fontWeight = FontWeight.ExtraBold)
        Text("MB per second", color = Color.White)
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier.fillMaxWidth().height(20.dp).clip(RoundedCornerShape(10.dp)),
            color = Tangerine,
        )
        Text("${sizeText(m.done)} of ${sizeText(m.total)}", color = Color.White)
        Spacer(Modifier.weight(1f))
        Pill("Cancel transfer", Cobalt, Color.White) { m.home() }
    }
}

@Composable
private fun Done(m: FlitModel) {
    val context = androidx.compose.ui.platform.LocalContext.current
    Column(
        Modifier.fillMaxSize().padding(22.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Title(if (m.sending) "Sent!" else "Landed!")
        if (!m.sending) {
            val arrived = m.received.filter { it.name in m.justReceived }
            arrived.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { item -> MediaTile(item, false, Modifier.weight(1f).aspectRatio(1f)) { m.viewing = item } }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            Text("Saved in Download/Flit.", color = Ink)
        }
        m.receivedApps.forEach { (name, apks) ->
            Pill("Install $name", Ink, Color.White) {
                runCatching { install(context, apks) }.onFailure {
                    android.widget.Toast.makeText(context, "Not installed: ${it.message}", android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
        Pill("Done", Cobalt, Color.White) { m.home() }
    }
}
