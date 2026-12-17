package app.fakegeo.location

import android.app.Application
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URI
import java.security.DigestOutputStream
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

private const val ReleaseApi = "https://api.github.com/repositories/1501032073/releases/latest"
private const val CheckInterval = 12 * 60 * 60 * 1_000L
private const val MaxApkBytes = 100L * 1024 * 1024
private val ReleaseHosts = setOf("api.github.com", "github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")
private val DigestPattern = Regex("sha256:[0-9a-f]{64}")
private val VersionPattern = Regex("(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)")

internal data class ReleaseVersion(val major: Int, val minor: Int, val patch: Int) : Comparable<ReleaseVersion> {
    override fun compareTo(other: ReleaseVersion): Int =
        compareValuesBy(this, other, ReleaseVersion::major, ReleaseVersion::minor, ReleaseVersion::patch)

    override fun toString() = "$major.$minor.$patch"

    companion object {
        fun parse(text: String): ReleaseVersion? {
            val components = VersionPattern.matchEntire(text)?.groupValues ?: return null
            return ReleaseVersion(components[1].toIntOrNull() ?: return null,
                components[2].toIntOrNull() ?: return null, components[3].toIntOrNull() ?: return null)
        }
    }
}

internal data class AppRelease(val version: ReleaseVersion, val url: URI, val size: Long, val sha256: String) {
    val fileName get() = "FakeGeo-$version.apk"
}

internal sealed interface AppUpdate {
    data object Idle : AppUpdate
    data object Checking : AppUpdate
    data object Current : AppUpdate
    data object CheckFailed : AppUpdate
    data class Available(val release: AppRelease) : AppUpdate
    data class Downloading(val release: AppRelease, val percent: Int) : AppUpdate
    data class Ready(val release: AppRelease, val apk: File) : AppUpdate
    data class DownloadFailed(val release: AppRelease, val verification: Boolean) : AppUpdate
}

internal val AppUpdate.availableVersion: String?
    get() = when (this) {
        is AppUpdate.Available -> release.version.toString()
        is AppUpdate.Downloading -> release.version.toString()
        is AppUpdate.Ready -> release.version.toString()
        is AppUpdate.DownloadFailed -> release.version.toString()
        else -> null
    }

internal class AppUpdates(application: Application) : AndroidViewModel(application) {
    private val preferences = application.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val installed = installedPackage(application)
    private val _state = MutableStateFlow<AppUpdate>(AppUpdate.Idle)
    private var lastCheckInProcess = 0L
    val state = _state.asStateFlow()
    val installedVersion = installed.versionName.orEmpty()

    fun check(manual: Boolean = false) {
        if (_state.value is AppUpdate.Checking || _state.value is AppUpdate.Downloading) return
        val now = System.currentTimeMillis()
        val lastCheck = maxOf(lastCheckInProcess, preferences.getLong("last_current_check", 0L))
        if (!manual && (_state.value is AppUpdate.Ready || now - lastCheck in 0 until CheckInterval)) return
        lastCheckInProcess = now
        _state.value = AppUpdate.Checking
        viewModelScope.launch {
            try {
                val release = withContext(Dispatchers.IO) { latestRelease(installedVersion) }
                if (release == null) preferences.edit { putLong("last_current_check", now) }
                _state.value = if (release == null) AppUpdate.Current else AppUpdate.Available(release)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                _state.value = AppUpdate.CheckFailed
            }
        }
    }

    fun download(release: AppRelease) {
        if (_state.value is AppUpdate.Checking || _state.value is AppUpdate.Downloading) return
        _state.value = AppUpdate.Downloading(release, 0)
        viewModelScope.launch {
            try {
                val apk = withContext(Dispatchers.IO) {
                    downloadApk(getApplication(), installed, release) { percent ->
                        _state.value = AppUpdate.Downloading(release, percent)
                    }
                }
                _state.value = AppUpdate.Ready(release, apk)
            } catch (error: CancellationException) {
                throw error
            } catch (_: VerificationFailed) {
                _state.value = AppUpdate.DownloadFailed(release, verification = true)
            } catch (_: Exception) {
                _state.value = AppUpdate.DownloadFailed(release, verification = false)
            }
        }
    }
}

private suspend fun latestRelease(installedVersion: String): AppRelease? {
    val installed = ReleaseVersion.parse(installedVersion) ?: throw IOException("Invalid installed version")
    val response = readHttps(URI(ReleaseApi), "application/vnd.github+json") { input ->
        val data = ByteArrayOutputStream()
        input.copyBounded(data, 256 * 1024L)
        JSONObject(data.toString(Charsets.UTF_8.name()))
    }
    require(!response.getBoolean("draft") && !response.getBoolean("prerelease"))
    val tag = response.getString("tag_name")
    val version = tag.takeIf { it.startsWith("v") }?.drop(1)?.let(ReleaseVersion::parse)
        ?: throw IOException("Unrecognized release tag")
    if (version <= installed) return null

    val assets = response.getJSONArray("assets")
    for (index in 0 until assets.length()) {
        val asset = assets.getJSONObject(index)
        if (asset.optString("name") == "FakeGeo-$version.apk" && asset.optString("state") == "uploaded") {
            val url = URI(asset.getString("browser_download_url"))
            val digest = asset.getString("digest")
            val size = asset.getLong("size")
            require(url.host == "github.com" && url.path.endsWith("/releases/download/$tag/FakeGeo-$version.apk"))
            require(DigestPattern.matches(digest) && size in 1..MaxApkBytes)
            return AppRelease(version, url, size, digest.removePrefix("sha256:"))
        }
    }
    throw IOException("No installable APK in this release")
}

private class VerificationFailed : IOException()

private suspend fun downloadApk(
    context: Context,
    installed: PackageInfo,
    release: AppRelease,
    onProgress: (Int) -> Unit,
): File {
    val directory = File(context.cacheDir, "updates")
    if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Update cache unavailable")
    val destination = File(directory, release.fileName)
    val partial = File.createTempFile("partial-", ".apk", directory)
    try {
        val digest = MessageDigest.getInstance("SHA-256")
        var lastPercent = 0
        val bytes = readHttps(release.url, "application/octet-stream") { input ->
            DigestOutputStream(partial.outputStream().buffered(), digest).use { output ->
                input.copyBounded(output, release.size) { downloaded ->
                    val percent = (100 * downloaded / release.size).toInt().coerceAtMost(99)
                    if (percent != lastPercent) {
                        lastPercent = percent
                        onProgress(percent)
                    }
                }
            }
        }
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        if (bytes != release.size || hash != release.sha256) throw VerificationFailed()
        if (!isSignedUpgrade(context.packageManager, partial, installed, release.version)) throw VerificationFailed()
        if (!partial.renameTo(destination)) throw IOException("Could not finish saving the APK")
        directory.listFiles()?.filter { it != destination }?.forEach { it.delete() }
        return destination
    } finally {
        partial.delete()
    }
}

@Suppress("DEPRECATION")
private fun installedPackage(context: Context): PackageInfo =
    context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)

@Suppress("DEPRECATION")
private fun isSignedUpgrade(manager: PackageManager, apk: File, installed: PackageInfo, version: ReleaseVersion): Boolean {
    val candidate = manager.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNING_CERTIFICATES) ?: return false
    val currentSigners = installed.signingInfo?.apkContentsSigners?.toSet().orEmpty()
    val candidateSigners = candidate.signingInfo?.apkContentsSigners?.toSet().orEmpty()
    return candidate.packageName == installed.packageName && candidate.versionName == version.toString() &&
        candidate.longVersionCode > installed.longVersionCode && currentSigners.isNotEmpty() && candidateSigners == currentSigners
}

private suspend fun <T> readHttps(start: URI, accept: String, read: suspend (InputStream) -> T): T {
    var url = start
    repeat(5) {
        currentCoroutineContext().ensureActive()
        require(url.scheme == "https" && url.host in ReleaseHosts && url.userInfo == null && url.port in listOf(-1, 443))
        val connection = url.toURL().openConnection() as HttpsURLConnection
        connection.connectTimeout = 12_000
        connection.readTimeout = 20_000
        connection.instanceFollowRedirects = false
        connection.setRequestProperty("Accept", accept)
        connection.setRequestProperty("User-Agent", "FakeGeo-Android")
        if (url.host == "api.github.com") connection.setRequestProperty("X-GitHub-Api-Version", "2026-03-10")
        try {
            when (val status = connection.responseCode) {
                200 -> return connection.inputStream.use { read(it) }
                301, 302, 303, 307, 308 -> {
                    url = url.resolve(connection.getHeaderField("Location") ?: throw IOException("Redirect without location"))
                }
                else -> throw IOException("GitHub HTTP $status")
            }
        } finally {
            connection.disconnect()
        }
    }
    throw IOException("Too many redirects")
}

private suspend fun InputStream.copyBounded(output: OutputStream, limit: Long, progress: (Long) -> Unit = {}): Long {
    val buffer = ByteArray(32 * 1024)
    var total = 0L
    while (true) {
        currentCoroutineContext().ensureActive()
        val count = read(buffer)
        if (count < 0) return total
        total += count
        if (total > limit) throw IOException("Download exceeds expected size")
        output.write(buffer, 0, count)
        progress(total)
    }
}
