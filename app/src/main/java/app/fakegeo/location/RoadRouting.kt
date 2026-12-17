package app.fakegeo.location

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

internal sealed interface RoadRoute {
    data object Unbuilt : RoadRoute
    data object Building : RoadRoute
    data class Ready(val line: List<GeoPoint>) : RoadRoute
    data class Failed(val message: Int) : RoadRoute
}

internal class RoadRouting : ViewModel() {
    var state by mutableStateOf<RoadRoute>(RoadRoute.Unbuilt)
        private set
    private var waypoints = emptyList<GeoPoint>()
    private var request: Job? = null

    fun update(points: List<GeoPoint>, activeLine: List<GeoPoint>? = null) {
        if (waypoints == points) return
        request?.cancel()
        waypoints = points
        when {
            activeLine != null -> state = RoadRoute.Ready(activeLine)
            points.size < 2 -> state = RoadRoute.Unbuilt
            else -> build(points, waitMillis = 1_000L)
        }
    }

    fun retry() {
        if (state is RoadRoute.Failed) build(waypoints, waitMillis = 0L)
    }

    private fun build(points: List<GeoPoint>, waitMillis: Long) {
        state = RoadRoute.Building
        request = viewModelScope.launch {
            delay(waitMillis)
            state = RoadService.route(points)
        }
    }
}

private object RoadService {
    private val requestLock = Mutex()
    private var nextRequest = 0L
    private const val MaxBodyChars = 8 * 1024 * 1024
    private const val MaxLinePoints = 100_000

    suspend fun route(points: List<GeoPoint>): RoadRoute = withContext(Dispatchers.IO) {
        requestLock.withLock {
            delay((nextRequest - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
            currentCoroutineContext().ensureActive()
            nextRequest = SystemClock.elapsedRealtime() + 1_000L
            try {
                fetch(points)
            } catch (_: IOException) {
                RoadRoute.Failed(R.string.route_service_unavailable)
            } catch (_: JSONException) {
                RoadRoute.Failed(R.string.route_service_unavailable)
            }
        }
    }

    private fun fetch(points: List<GeoPoint>): RoadRoute {
        val coordinates = points.joinToString(";") { "${formatCoordinate(it.longitude)},${formatCoordinate(it.latitude)}" }
        val radiuses = points.joinToString(";") { "100" }
        val url = URI("https://routing.openstreetmap.de/routed-car/route/v1/driving/$coordinates" +
            "?overview=full&geometries=geojson&generate_hints=false&radiuses=$radiuses").toURL()
        val connection = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 12_000
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", "FakeGeo-Android")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val response = connection.responseCode
            val stream = when (response) {
                HttpURLConnection.HTTP_OK -> connection.inputStream
                HttpURLConnection.HTTP_BAD_REQUEST -> connection.errorStream
                else -> null
            } ?: return RoadRoute.Failed(R.string.route_service_unavailable)
            val body = stream.bufferedReader(Charsets.UTF_8).use { reader ->
                val output = StringBuilder()
                val buffer = CharArray(8_192)
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    if (output.length + count > MaxBodyChars) return RoadRoute.Failed(R.string.route_too_long)
                    output.append(buffer, 0, count)
                }
                JSONObject(output.toString())
            }
            return when (body.optString("code")) {
                "Ok" -> readLine(body)
                "NoSegment", "NoRoute" -> RoadRoute.Failed(R.string.route_no_roads)
                "TooBig" -> RoadRoute.Failed(R.string.route_too_long)
                else -> RoadRoute.Failed(R.string.route_service_unavailable)
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun readLine(body: JSONObject): RoadRoute {
        val coordinates = body.getJSONArray("routes").getJSONObject(0).getJSONObject("geometry").getJSONArray("coordinates")
        if (coordinates.length() > MaxLinePoints) return RoadRoute.Failed(R.string.route_too_long)
        val points = ArrayList<GeoPoint>(coordinates.length())
        for (index in 0 until coordinates.length()) {
            val position = coordinates.getJSONArray(index)
            val point = GeoPoint.checked(position.getDouble(1), position.getDouble(0))
                ?: return RoadRoute.Failed(R.string.route_service_unavailable)
            points.add(point)
        }
        return if (routeMeters(points) > .25) RoadRoute.Ready(points) else RoadRoute.Failed(R.string.route_no_roads)
    }
}
