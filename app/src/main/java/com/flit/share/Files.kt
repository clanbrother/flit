package com.flit.share

import android.app.PendingIntent
import android.content.*
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import android.widget.Toast
import java.io.File
import java.io.OutputStream

/** Something the user can pick: an installed app (all its APK parts) or a file. */
class Pick(val id: String, val title: String, val size: Long, val parts: () -> List<Outgoing>)

fun installedApps(context: Context): List<Pick> {
    val pm = context.packageManager
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(launcher, 0)
        .map { it.activityInfo.applicationInfo }
        .distinctBy { it.packageName }
        .filter { it.packageName != context.packageName }
        .map { app ->
            val label = pm.getApplicationLabel(app).toString().replace("|", " ")
            val apks = (listOf(app.sourceDir) + (app.splitSourceDirs ?: emptyArray())).map(::File)
            val group = "$label|${app.packageName}"
            Pick("app:${app.packageName}", label, apks.sumOf { it.length() }) {
                apks.map { f -> Outgoing(Header(f.name, f.length(), group)) { f.inputStream() } }
            }
        }
        .sortedBy { it.title.lowercase() }
}

fun filePick(context: Context, uri: Uri): Pick? {
    val resolver = context.contentResolver
    var name = "file"
    var size = -1L
    resolver.query(uri, null, null, null, null)?.use { c ->
        if (c.moveToFirst()) {
            c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { name = c.getString(it) ?: name }
            c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !c.isNull(it) }?.let { size = c.getLong(it) }
        }
    }
    if (size < 0) size = resolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L
    if (size < 0) return null
    val header = Header(name, size, "")
    return Pick("file:$uri", name, size) {
        listOf(Outgoing(header) { resolver.openInputStream(uri) ?: error("Cannot open $name") })
    }
}

/** Plain files go to Download/Flit. App parts are held in the cache until installed. */
class Inbox(private val context: Context) {
    private val pending = mutableListOf<Uri>()
    private val apps = linkedMapOf<String, MutableList<File>>()
    private val root = File(context.cacheDir, "incoming")

    init {
        root.deleteRecursively()
    }

    fun open(index: Int, header: Header): OutputStream {
        if (header.group.isNotEmpty()) {
            val folder = File(root, apps.keys.indexOf(header.group).let { if (it < 0) apps.size else it }.toString())
            folder.mkdirs()
            val file = File(folder, "$index-${header.name}")
            apps.getOrPut(header.group) { mutableListOf() }.add(file)
            return file.outputStream()
        }
        val extension = header.name.substringAfterLast('.', "").lowercase()
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, header.name)
            put(MediaStore.Downloads.MIME_TYPE, MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Flit")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Cannot save ${header.name}")
        pending.add(uri)
        return context.contentResolver.openOutputStream(uri) ?: error("Cannot save ${header.name}")
    }

    fun finish(): List<Pair<String, List<File>>> {
        val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
        pending.forEach { context.contentResolver.update(it, done, null, null) }
        pending.clear()
        return apps.map { it.key.substringBefore('|') to it.value.toList() }
    }

    fun discard() {
        pending.forEach { context.contentResolver.delete(it, null, null) }
        pending.clear()
        root.deleteRecursively()
    }
}

fun install(context: Context, apks: List<File>) {
    if (!context.packageManager.canRequestPackageInstalls()) {
        Toast.makeText(context, "Allow installs from Flit, then tap Install again", Toast.LENGTH_LONG).show()
        context.startActivity(
            Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        return
    }
    val installer = context.packageManager.packageInstaller
    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
    val id = installer.createSession(params)
    installer.openSession(id).use { session ->
        apks.forEach { apk ->
            session.openWrite(apk.name, 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out, 1 shl 20) }
                session.fsync(out)
            }
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        val result = PendingIntent.getBroadcast(context, id, Intent(context, InstallReceiver::class.java), flags)
        session.commit(result.intentSender)
    }
}

class InstallReceiver : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION ->
                intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                    ?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            PackageInstaller.STATUS_SUCCESS -> Toast.makeText(context, "Installed", Toast.LENGTH_SHORT).show()
            else -> Toast.makeText(
                context,
                "Not installed: " + intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE),
                Toast.LENGTH_LONG,
            ).show()
        }
    }
}
