package com.example.rotaflutuante.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.osmdroid.util.GeoPoint
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.math.abs

data class RouteResult(
    val points: List<GeoPoint>,
    val distanceKm: Double,
    val durationMin: Int
)

sealed class GeocodeOutcome {
    data class Success(val point: GeoPoint) : GeocodeOutcome()
    data class Failure(val reason: String) : GeocodeOutcome()
}

sealed class RouteOutcome {
    data class Success(val route: RouteResult) : RouteOutcome()
    data class Failure(val reason: String) : RouteOutcome()
}

object RouteHelper {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private const val USER_AGENT = "RotaFlutuanteApp/1.0 (anderson009470@outlook.com)"
    private const val ACCEPT_LANGUAGE = "pt-BR,pt;q=0.9"

    // Bounding box aproximado de Pernambuco (lon_min, lat_max, lon_max, lat_min)
    private const val PE_VIEWBOX = "-41.35,-7.30,-34.80,-9.50"

    suspend fun geocodeWithStatus(
        address: String,
        label: String,
        anchor: GeoPoint? = null
    ): GeocodeOutcome = withContext(Dispatchers.IO) {
        val cleaned = address.trim()
        if (cleaned.isEmpty()) {
            return@withContext GeocodeOutcome.Failure("$label vazio")
        }

        val candidates = buildAddressCandidates(cleaned)
        var lastError = "$label sem correspondência"

        for (candidate in candidates) {
            when (val nom = queryNominatim(candidate, anchor, boundedToPe = true)) {
                is GeocodeOutcome.Success -> return@withContext nom
                is GeocodeOutcome.Failure -> lastError = nom.reason
            }
        }

        for (candidate in candidates) {
            when (val photon = queryPhoton(candidate, anchor)) {
                is GeocodeOutcome.Success -> return@withContext photon
                is GeocodeOutcome.Failure -> lastError = photon.reason
            }
        }

        for (candidate in candidates) {
            when (val nomFallback = queryNominatim(candidate, anchor, boundedToPe = false)) {
                is GeocodeOutcome.Success -> return@withContext nomFallback
                is GeocodeOutcome.Failure -> lastError = nomFallback.reason
            }
        }

        GeocodeOutcome.Failure("$label: $lastError")
    }

    private fun buildAddressCandidates(address: String): List<String> {
        val normalized = address
            .replace(Regex("[º°]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()

        val hasRegion = normalized.contains("pernambuco", ignoreCase = true) ||
            normalized.contains("igarassu", ignoreCase = true) ||
            normalized.contains("itapissuma", ignoreCase = true) ||
            normalized.contains("recife", ignoreCase = true) ||
            normalized.contains("brasil", ignoreCase = true)

        val withRegion = if (hasRegion) normalized else "$normalized, Pernambuco, Brasil"
        val withoutNumber = normalized
            .replace(Regex(",?\\s*n?\\s*\\d+[a-zA-Z0-9-]*", RegexOption.IGNORE_CASE), "")
            .replace(Regex(",\\s*\\d+\\b"), "")
            .trim()

        return listOf(
            withRegion,
            "$normalized, Brasil",
            if (withoutNumber.isNotEmpty()) "$withoutNumber, Pernambuco, Brasil" else "",
            normalized
        ).filter { it.length >= 3 }.distinct()
    }

    private fun isInsidePernambuco(point: GeoPoint): Boolean {
        return point.latitude in -9.60..-7.20 && point.longitude in -41.50..-34.70
    }

    private fun queryNominatim(
        queryText: String,
        anchor: GeoPoint?,
        boundedToPe: Boolean
    ): GeocodeOutcome {
        return try {
            val encoded = URLEncoder.encode(queryText, "UTF-8")
            val boundedParam = if (boundedToPe) "&viewbox=$PE_VIEWBOX&bounded=1" else "&viewbox=$PE_VIEWBOX"
            val url = "https://nominatim.openstreetmap.org/search?q=$encoded&format=json&limit=5&countrycodes=br$boundedParam"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept-Language", ACCEPT_LANGUAGE)
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return GeocodeOutcome.Failure("Nominatim HTTP ${resp.code}")
                }
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) {
                    return GeocodeOutcome.Failure("Nominatim vazio")
                }

                val arr = JSONArray(body)
                if (arr.length() == 0) {
                    return GeocodeOutcome.Failure("sem correspondência")
                }

                val points = mutableListOf<GeoPoint>()
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val lat = obj.optString("lat").toDoubleOrNull() ?: continue
                    val lon = obj.optString("lon").toDoubleOrNull() ?: continue
                    points.add(GeoPoint(lat, lon))
                }
                if (points.isEmpty()) {
                    return GeocodeOutcome.Failure("coordenadas inválidas")
                }

                val best = pickBestPoint(points, anchor, strictPe = boundedToPe)
                GeocodeOutcome.Success(best)
            }
        } catch (e: Exception) {
            GeocodeOutcome.Failure("Nominatim ${e.javaClass.simpleName}")
        }
    }

    private fun queryPhoton(queryText: String, anchor: GeoPoint?): GeocodeOutcome {
        return try {
            val sanitized = queryText
                .replace(Regex("[º°]"), "")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (sanitized.length < 3) {
                return GeocodeOutcome.Failure("consulta curta")
            }

            val encoded = URLEncoder.encode(sanitized, "UTF-8")
            val bias = anchor?.let { "&lat=${it.latitude}&lon=${it.longitude}" } ?: "&lat=-7.83&lon=-34.90"
            val url = "https://photon.komoot.io/api/?q=$encoded&limit=5$bias"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return GeocodeOutcome.Failure("Photon HTTP ${resp.code}")
                }
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) {
                    return GeocodeOutcome.Failure("Photon vazio")
                }

                val json = JSONObject(body)
                val features = json.optJSONArray("features")
                if (features == null || features.length() == 0) {
                    return GeocodeOutcome.Failure("sem correspondência")
                }

                val points = mutableListOf<GeoPoint>()
                for (i in 0 until features.length()) {
                    val coords = features.getJSONObject(i)
                        .optJSONObject("geometry")
                        ?.optJSONArray("coordinates") ?: continue
                    if (coords.length() < 2) continue
                    val lon = coords.optDouble(0, Double.NaN)
                    val lat = coords.optDouble(1, Double.NaN)
                    if (!lat.isNaN() && !lon.isNaN()) {
                        points.add(GeoPoint(lat, lon))
                    }
                }
                if (points.isEmpty()) {
                    return GeocodeOutcome.Failure("coordenadas inválidas")
                }

                val best = pickBestPoint(points, anchor, strictPe = true)
                GeocodeOutcome.Success(best)
            }
        } catch (e: Exception) {
            GeocodeOutcome.Failure("Photon ${e.javaClass.simpleName}")
        }
    }

    private fun pickBestPoint(
        points: List<GeoPoint>,
        anchor: GeoPoint?,
        strictPe: Boolean
    ): GeoPoint {
        val pePoints = points.filter(::isInsidePernambuco)
        val pool = when {
            pePoints.isNotEmpty() -> pePoints
            strictPe -> points
            else -> points
        }

        if (anchor == null) return pool.first()
        return pool.minByOrNull { pt ->
            abs(pt.latitude - anchor.latitude) + abs(pt.longitude - anchor.longitude)
        } ?: pool.first()
    }

    suspend fun getRouteWithStatus(origem: GeoPoint, destino: GeoPoint): RouteOutcome =
        fetchOsrmRoute(listOf(origem, destino))

    suspend fun getMultiLegRouteWithStatus(
        atual: GeoPoint,
        coleta: GeoPoint,
        entrega: GeoPoint
    ): RouteOutcome = fetchOsrmRoute(listOf(atual, coleta, entrega))

    private suspend fun fetchOsrmRoute(waypoints: List<GeoPoint>): RouteOutcome =
        withContext(Dispatchers.IO) {
            if (waypoints.size < 2) {
                return@withContext RouteOutcome.Failure("pontos insuficientes")
            }

            return@withContext try {
                val coordsPath = waypoints.joinToString(";") { pt ->
                    "${pt.longitude},${pt.latitude}"
                }
                val url = "https://router.project-osrm.org/route/v1/driving/$coordsPath" +
                    "?overview=full&geometries=geojson"

                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", USER_AGENT)
                    .header("Accept-Language", ACCEPT_LANGUAGE)
                    .build()

                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        return@withContext RouteOutcome.Failure("OSRM HTTP ${resp.code}")
                    }
                    val body = resp.body?.string().orEmpty()
                    if (body.isBlank()) {
                        return@withContext RouteOutcome.Failure("OSRM vazio")
                    }

                    val json = JSONObject(body)
                    val code = json.optString("code")
                    if (code != "Ok") {
                        return@withContext RouteOutcome.Failure("OSRM: $code")
                    }

                    val routes = json.optJSONArray("routes")
                    if (routes == null || routes.length() == 0) {
                        return@withContext RouteOutcome.Failure("sem rota")
                    }

                    val route = routes.getJSONObject(0)
                    val distKm = route.optDouble("distance", 0.0) / 1000.0
                    val durMin = (route.optDouble("duration", 0.0) / 60.0).toInt()

                    val coords = route.optJSONObject("geometry")?.optJSONArray("coordinates")
                        ?: return@withContext RouteOutcome.Failure("geometria ausente")

                    val geoPoints = ArrayList<GeoPoint>(coords.length())
                    for (i in 0 until coords.length()) {
                        val c = coords.optJSONArray(i) ?: continue
                        if (c.length() >= 2) {
                            geoPoints.add(GeoPoint(c.getDouble(1), c.getDouble(0)))
                        }
                    }

                    if (geoPoints.isEmpty()) {
                        return@withContext RouteOutcome.Failure("rota vazia")
                    }

                    RouteOutcome.Success(RouteResult(geoPoints, distKm, durMin))
                }
            } catch (e: Exception) {
                RouteOutcome.Failure("OSRM ${e.javaClass.simpleName}")
            }
        }
}
