package com.example.rotaflutuante.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.example.rotaflutuante.R
import com.example.rotaflutuante.network.RouteHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.modules.SqlTileWriter
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.io.File

class FloatingMapService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var params: WindowManager.LayoutParams
    private var floatingView: View? = null
    private lateinit var mapView: MapView

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var routeJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val safeIntent = intent ?: return START_NOT_STICKY
        val coleta = safeIntent.getStringExtra("COLETA")?.trim().orEmpty()
        val entrega = safeIntent.getStringExtra("ENTREGA")?.trim().orEmpty()

        if (coleta.isEmpty() || entrega.isEmpty()) return START_NOT_STICKY

        if (floatingView == null) criarJanelaFlutuante()
        carregarRotaNoMapa(coleta, entrega)

        return START_NOT_STICKY
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun criarJanelaFlutuante() {
        val osmConfig = Configuration.getInstance()
        val baseDir = File(cacheDir, "osmdroid").apply { mkdirs() }
        val tileDir = File(baseDir, "tiles").apply { mkdirs() }

        osmConfig.userAgentValue = "RotaFlutuanteApp/1.0 (anderson009470@outlook.com)"
        osmConfig.osmdroidBasePath = baseDir
        osmConfig.osmdroidTileCache = tileDir

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val view = LayoutInflater.from(this).inflate(R.layout.layout_floating_map, null)
        floatingView = view

        val layoutFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 120
        }

        var initialY = 0
        var initialTouchY = 0f
        view.findViewById<View>(R.id.dragHeader).setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialY = params.y
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.y = (initialY + (event.rawY - initialTouchY).toInt()).coerceAtLeast(0)
                    windowManager.updateViewLayout(floatingView, params)
                    true
                }
                else -> false
            }
        }

        val cartoDarkTileSource = XYTileSource(
            "CartoVoyager",
            0,
            19,
            256,
            ".png",
            arrayOf(
                "https://a.basemaps.cartocdn.com/rastertiles/voyager/",
                "https://b.basemaps.cartocdn.com/rastertiles/voyager/",
                "https://c.basemaps.cartocdn.com/rastertiles/voyager/"
            )
        )

        mapView = view.findViewById(R.id.floatingMap)
        mapView.setTileSource(cartoDarkTileSource)
        mapView.setMultiTouchControls(true)

        view.findViewById<Button>(R.id.btnCloseMap).setOnClickListener {
            stopSelf()
        }

        windowManager.addView(view, params)
    }

    private fun obterPosicaoAtual(): GeoPoint? {
        val hasFine = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return null

        val lm = getSystemService(LOCATION_SERVICE) as LocationManager
        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        )

        val bestLocation = providers
            .mapNotNull { provider ->
                try {
                    lm.getLastKnownLocation(provider)
                } catch (_: SecurityException) {
                    null
                }
            }
            .maxByOrNull { it.time }

        return bestLocation?.let { GeoPoint(it.latitude, it.longitude) }
    }

    private fun carregarRotaNoMapa(coleta: String, entrega: String) {
        val txtInfo = floatingView?.findViewById<TextView>(R.id.txtRouteInfo)
        txtInfo?.text = "Buscando GPS e traçando rota..."

        routeJob?.cancel()
        routeJob = serviceScope.launch {
            val ptAtual = obterPosicaoAtual()
            val ptColeta = RouteHelper.geocode(coleta)
            val ptEntrega = RouteHelper.geocode(entrega)

            if (ptColeta == null || ptEntrega == null) {
                txtInfo?.text = "Endereço não encontrado no mapa."
                return@launch
            }

            val route = if (ptAtual != null) {
                RouteHelper.getMultiLegRoute(ptAtual, ptColeta, ptEntrega)
            } else {
                RouteHelper.getRoute(ptColeta, ptEntrega)
            }

            if (route == null) {
                txtInfo?.text = "Falha ao calcular rota no OSRM."
                return@launch
            }

            mapView.overlays.clear()

            val linha = Polyline().apply {
                setPoints(route.points)
                outlinePaint.color = Color.parseColor("#F4C430")
                outlinePaint.strokeWidth = 11f
            }
            mapView.overlays.add(linha)

            val pontos = mutableListOf<GeoPoint>()
            ptAtual?.let {
                pontos.add(it)
                Marker(mapView).apply {
                    position = it
                    title = "Você (Atual)"
                }.also { m -> mapView.overlays.add(m) }
            }

            pontos.add(ptColeta)
            Marker(mapView).apply {
                position = ptColeta
                title = "Coleta"
            }.also { m -> mapView.overlays.add(m) }

            pontos.add(ptEntrega)
            Marker(mapView).apply {
                position = ptEntrega
                title = "Entrega"
            }.also { m -> mapView.overlays.add(m) }

            if (pontos.size >= 2) {
                val box = BoundingBox.fromGeoPoints(pontos).increaseByScale(1.35f)
                mapView.post {
                    mapView.zoomToBoundingBox(box, true)
                    mapView.invalidate()
                }
            } else {
                mapView.controller.setZoom(14.0)
                mapView.controller.setCenter(ptColeta)
                mapView.invalidate()
            }

            val prefixo = if (ptAtual != null) "Atual→Coleta→Entrega" else "Coleta→Entrega (sem GPS)"
            txtInfo?.text = String.format("%s • %.1f km • ~%d min", prefixo, route.distanceKm, route.durationMin)
        }
    }

    override fun onDestroy() {
        routeJob?.cancel()
        serviceScope.cancel()
        floatingView?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
        floatingView = null
        if (::mapView.isInitialized) {
            mapView.onDetach()
        }
        try {
            SqlTileWriter().onDetach()
        } catch (_: Exception) {
        }
        super.onDestroy()
    }
}
