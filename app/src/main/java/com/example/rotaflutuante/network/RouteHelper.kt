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

data class RouteResult(
    val points: List<GeoPoint>,
    val distanceKm: Double,
    val durationMin: Int
)

object RouteHelper {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    // Identificador exigido pela política de uso do Nominatim e endpoints públicos
    private const val USER_AGENT = "RotaFlutuanteApp/1.0 (anderson009470@outlook.com)"
    private const val ACCEPT_LANGUAGE = "pt-BR,pt;q=0.9"

    suspend fun geocode(address: String): GeoPoint? = withContext(Dispatchers.IO) {
        val cleaned = address.trim()
        if (cleaned.isEmpty()) return@withContext null

        val candidates = buildAddressCandidates(cleaned)
        for (candidate in candidates) {
            val point = queryNominatim(candidate)
            if (point != null) return@withContext point
        }
        null
    }

    private fun buildAddressCandidates(address: String): List<String> {
        val normalized = address
            .replace(Regex("\\s+"), " ")
            .trim()
        val withState = if (normalized.contains("pernambuco", ignoreCase = true) ||
            normalized.contains("pe", ignoreCase = true) ||
            normalized.contains("brasil", ignoreCase = true)
        ) {
            normalized
        } else {
            "$normalized, Pernambuco, Brasil"
        }

        val withoutNumber = normalized
            .replace(Regex(",?\\s*n[º°]?\\s*\\d+[a-zA-Z0-9-]*", RegexOption.IGNORE_CASE), "")
            .replace(Regex(",\\s*\\d+\\b"), "")
            .trim()

        return listOf(
            withState,
            "$normalized, Brasil",
            if (withoutNumber.isNotEmpty()) "$withoutNumber, Pernambuco, Brasil" else "",
            normalized
        ).filter { it.isNotBlank() }.distinct()
    }

    private fun queryNominatim(queryText: String): GeoPoint? {
        return try {
            val encoded = URLEncoder.encode(queryText, "UTF-8")
            val url = "https://nominatim.openstreetmap.org/search?q=$encoded&format=json&limit=1&countrycodes=br"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept-Language", ACCEPT_LANGUAGE)
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) return null

                val arr = JSONArray(body)
                if (arr.length() == 0) return null

                val obj = arr.getJSONObject(0)
                val lat = obj.optString("lat").toDoubleOrNull() ?: return null
                val lon = obj.optString("lon").toDoubleOrNull() ?: return null
                GeoPoint(lat, lon)
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun getRoute(origem: GeoPoint, destino: GeoPoint): RouteResult? =
        fetchOsrmRoute(listOf(origem, destino))

    suspend fun getMultiLegRoute(
        atual: GeoPoint,
        coleta: GeoPoint,
        entrega: GeoPoint
    ): RouteResult? = fetchOsrmRoute(listOf(atual, coleta, entrega))

    private suspend fun fetchOsrmRoute(waypoints: List<GeoPoint>): RouteResult? =
        withContext(Dispatchers.IO) {
            if (waypoints.size < 2) return@withContext null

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
                    if (!resp.isSuccessful) return@withContext null
                    val body = resp.body?.string().orEmpty()
                    if (body.isBlank()) return@withContext null

                    val json = JSONObject(body)
                    if (json.optString("code") != "Ok") return@withContext null

                    val routes = json.optJSONArray("routes") ?: return@withContext null
                    if (routes.length() == 0) return@withContext null

                    val route = routes.getJSONObject(0)
                    val distKm = route.optDouble("distance", 0.0) / 1000.0
                    val durMin = (route.optDouble("duration", 0.0) / 60.0).toInt()

                    val geometry = route.optJSONObject("geometry") ?: return@withContext null
                    val coords = geometry.optJSONArray("coordinates") ?: return@withContext null

                    val geoPoints = ArrayList<GeoPoint>(coords.length())
                    for (i in 0 until coords.length()) {
                        val c = coords.optJSONArray(i) ?: continue
                        if (c.length() >= 2) {
                            val lon = c.getDouble(0)
                            val lat = c.getDouble(1)
                            geoPoints.add(GeoPoint(lat, lon))
                        }
                    }

                    if (geoPoints.isEmpty()) return@withContext null
                    RouteResult(geoPoints, distKm, durMin)
                }
            } catch (_: Exception) {
                null
            }
        }
}
