package com.example.rotaflutuante.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.osmdroid.util.GeoPoint
import java.net.URLEncoder

data class RouteResult(
    val points: List<GeoPoint>,
    val distanceKm: Double,
    val durationMin: Int
)

object RouteHelper {
    private val client = OkHttpClient()
    private const val USER_AGENT = "RotaFlutuanteApp/1.0"

    suspend fun geocode(address: String): GeoPoint? = withContext(Dispatchers.IO) {
        val query = URLEncoder.encode("$address, Brasil", "UTF-8")
        val url = "https://nominatim.openstreetmap.org/search?q=$query&format=json&limit=1"
        val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()

        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string() ?: return@withContext null
            val arr = JSONArray(body)
            if (arr.length() == 0) return@withContext null
            val obj = arr.getJSONObject(0)
            GeoPoint(obj.getDouble("lat"), obj.getDouble("lon"))
        }
    }

    suspend fun getRoute(origem: GeoPoint, destino: GeoPoint): RouteResult? = withContext(Dispatchers.IO) {
        val url = "https://router.project-osrm.org/route/v1/driving/" +
                "${origem.longitude},${origem.latitude};${destino.longitude},${destino.latitude}" +
                "?overview=full&geometries=geojson"
        val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()

        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string() ?: return@withContext null
            val json = JSONObject(body)
            val routes = json.getJSONArray("routes")
            if (routes.length() == 0) return@withContext null

            val route = routes.getJSONObject(0)
            val distKm = route.getDouble("distance") / 1000.0
            val durMin = (route.getDouble("duration") / 60.0).toInt()

            val coords = route.getJSONObject("geometry").getJSONArray("coordinates")
            val geoPoints = mutableListOf<GeoPoint>()
            for (i in 0 until coords.length()) {
                val c = coords.getJSONArray(i)
                geoPoints.add(GeoPoint(c.getDouble(1), c.getDouble(0)))
            }
            RouteResult(geoPoints, distKm, durMin)
        }
    }

    suspend fun getMultiLegRoute(
        atual: GeoPoint,
        coleta: GeoPoint,
        entrega: GeoPoint
    ): RouteResult? = withContext(Dispatchers.IO) {
        val coordsPath =
            "${atual.longitude},${atual.latitude};" +
            "${coleta.longitude},${coleta.latitude};" +
            "${entrega.longitude},${entrega.latitude}"

        val url = "https://router.project-osrm.org/route/v1/driving/$coordsPath" +
                "?overview=full&geometries=geojson"
        val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()

        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string() ?: return@withContext null
            val json = JSONObject(body)
            val routes = json.getJSONArray("routes")
            if (routes.length() == 0) return@withContext null

            val route = routes.getJSONObject(0)
            val distKm = route.getDouble("distance") / 1000.0
            val durMin = (route.getDouble("duration") / 60.0).toInt()

            val coords = route.getJSONObject("geometry").getJSONArray("coordinates")
            val geoPoints = mutableListOf<GeoPoint>()
            for (i in 0 until coords.length()) {
                val c = coords.getJSONArray(i)
                geoPoints.add(GeoPoint(c.getDouble(1), c.getDouble(0)))
            }
            RouteResult(geoPoints, distKm, durMin)
        }
    }
}
