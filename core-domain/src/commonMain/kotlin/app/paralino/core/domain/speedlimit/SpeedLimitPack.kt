package app.paralino.core.domain.speedlimit

import app.paralino.core.db.AppPrefs
import app.paralino.core.models.AppBuildConfig
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlin.math.floor

/**
 * Compact, self-hosted/offline speed-limit pack generated from OSM maxspeed
 * data (see tools/speedlimit_pack.py).
 *
 * Format (plain text, sampled on a coarse lat/lng grid):
 *   #whereabouts-speedlimits v1 cell=0.0005
 *   <latCell>,<lngCell>,<maxspeedKmh>
 *
 * The whole region is downloaded once and looked up on-device; no coordinates
 * are ever sent to a server for speed-limit lookup.
 */
class SpeedLimitIndex(
    val cellSize: Double,
    private val cells: Map<Long, Int>,
) {
    val cellCount: Int get() = cells.size

    fun limitAt(lat: Double, lng: Double): Int? {
        if (lat.isNaN() || lng.isNaN() || cellSize <= 0.0) return null
        val latCell = floor(lat / cellSize).toLong()
        val lngCell = floor(lng / cellSize).toLong()
        var best: Int? = null
        var bestDist = Long.MAX_VALUE
        for (dLat in -2..2) {
            for (dLng in -2..2) {
                val value = cells[cellKey(latCell + dLat, lngCell + dLng)] ?: continue
                val dist = (dLat * dLat + dLng * dLng).toLong()
                if (dist < bestDist) {
                    bestDist = dist
                    best = value
                }
            }
        }
        return best
    }

    companion object {
        const val MAX_CELLS = 2_000_000

        fun parse(text: String): SpeedLimitIndex? {
            var cellSize = 0.0005
            var sawHeader = false
            val cells = HashMap<Long, Int>()
            for (raw in text.lineSequence()) {
                val line = raw.trim()
                if (line.isEmpty()) continue
                if (line.startsWith("#")) {
                    sawHeader = true
                    Regex("cell=([0-9.]+)").find(line)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.let {
                        if (it > 0.0) cellSize = it
                    }
                    continue
                }
                if (!sawHeader && cells.isEmpty()) {
                    // tolerate packs without a header
                    sawHeader = true
                }
                val parts = line.split(',')
                if (parts.size < 3) continue
                val latCell = parts[0].trim().toLongOrNull() ?: continue
                val lngCell = parts[1].trim().toLongOrNull() ?: continue
                val limit = parts[2].trim().toIntOrNull() ?: continue
                if (limit !in 1..300) continue
                if (cells.size >= MAX_CELLS) return null
                cells[cellKey(latCell, lngCell)] = limit
            }
            if (cells.isEmpty()) return null
            return SpeedLimitIndex(cellSize, cells)
        }

        private fun cellKey(latCell: Long, lngCell: Long): Long =
            latCell * 4_000_003L + lngCell
    }
}

object SpeedLimitStore {
    private var index: SpeedLimitIndex? = null
    private var attemptedLoad = false

    val isLoaded: Boolean get() = index != null
    val cellCount: Int get() = index?.cellCount ?: 0

    fun ensureLoaded(prefs: AppPrefs? = runCatching { AppPrefs.instance }.getOrNull()) {
        if (attemptedLoad) return
        attemptedLoad = true
        val text = prefs?.speedLimitPackData.orEmpty()
        if (text.isNotBlank()) {
            index = SpeedLimitIndex.parse(text)
        }
    }

    /** Parses, caches in memory and persists the pack locally. */
    fun loadFromText(text: String): Boolean {
        val parsed = SpeedLimitIndex.parse(text) ?: return false
        index = parsed
        attemptedLoad = true
        runCatching { AppPrefs.instance.speedLimitPackData = text }
        return true
    }

    fun clear() {
        index = null
        attemptedLoad = true
        runCatching { AppPrefs.instance.speedLimitPackData = "" }
    }

    fun limitAt(lat: Double, lng: Double): Int? {
        val prefs = runCatching { AppPrefs.instance }.getOrNull()
        if (prefs != null && !prefs.speedLimitEnabled) return null
        ensureLoaded(prefs)
        return index?.limitAt(lat, lng)
    }

    fun defaultPackUrl(): String {
        val prefs = runCatching { AppPrefs.instance }.getOrNull()
        val custom = prefs?.speedLimitPackUrl?.trim().orEmpty()
        if (custom.isNotBlank()) return custom
        val base = runCatching {
            AppBuildConfig.instance.apiServerConfig.publicServerUrl
        }.getOrNull().orEmpty().trimEnd('/').removeSuffix("/v1").trimEnd('/')
        return if (base.isBlank()) "" else "$base/speed-limits/pack"
    }
}

object SpeedLimitPackDownloader {
    // Quick-lazy storage choice: packs live in app prefs (fine for a city/
    // region pack); move to a file if multi-MB packs become common.
    private const val MAX_PACK_CHARS = 4 * 1024 * 1024

    suspend fun downloadAndLoad(url: String): Result<Int> {
        if (url.isBlank() || (!url.startsWith("https://") && !url.startsWith("http://"))) {
            return Result.failure(IllegalArgumentException("Enter an http(s) pack URL"))
        }
        return try {
            val client = HttpClient()
            try {
                val response = client.get(url)
                if (!response.status.isSuccess()) {
                    return Result.failure(IllegalStateException("HTTP ${response.status.value}"))
                }
                val text = response.bodyAsText()
                if (text.length > MAX_PACK_CHARS) {
                    return Result.failure(IllegalStateException("Speed-limit pack is too large"))
                }
                if (!SpeedLimitStore.loadFromText(text)) {
                    return Result.failure(IllegalStateException("Not a valid speed-limit pack"))
                }
                Result.success(SpeedLimitStore.cellCount)
            } finally {
                client.close()
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
