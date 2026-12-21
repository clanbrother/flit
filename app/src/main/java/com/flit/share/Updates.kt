package com.flit.share

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** A newer build published on GitHub. */
data class Update(val build: Long, val version: String, val url: String, val size: Long)

private const val LATEST = "https://api.github.com/repos/clanbrother/flit/releases/latest"

private fun open(address: String) = (URL(address).openConnection() as HttpURLConnection).apply {
    connectTimeout = 10_000
    readTimeout = 20_000
    setRequestProperty("User-Agent", "Flit")
    if (responseCode != 200) error("Server answered $responseCode")
}

fun installedBuild(context: Context): Long =
    context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode

/** The latest release if it is newer than this install, else null. Release tags look like v0.1.7. */
fun findUpdate(context: Context): Update? {
    val release = JSONObject(open(LATEST).inputStream.bufferedReader().use { it.readText() })
    val version = release.getString("tag_name").removePrefix("v")
    val build = version.substringAfterLast('.').toLongOrNull() ?: return null
    if (build <= installedBuild(context)) return null
    val assets = release.getJSONArray("assets")
    for (i in 0 until assets.length()) {
        val asset = assets.getJSONObject(i)
        if (asset.getString("name") == "flit.apk") {
            return Update(build, version, asset.getString("browser_download_url"), asset.getLong("size"))
        }
    }
    return null
}

fun download(context: Context, update: Update, onProgress: (Float) -> Unit): File {
    val file = File(context.cacheDir, "update.apk")
    open(update.url).inputStream.use { input ->
        file.outputStream().use { out ->
            val buffer = ByteArray(64 * 1024)
            var done = 0L
            var shown = 0
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                done += n
                val percent = (done * 100 / update.size.coerceAtLeast(1)).toInt()
                if (percent != shown) {
                    shown = percent
                    onProgress(percent / 100f)
                }
            }
        }
    }
    check(file.length() == update.size) { "Download was cut short" }
    return file
}
