package com.example.rotaflutuante.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.BitmapDrawable
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.example.rotaflutuante.R
import com.example.rotaflutuante.network.GeocodeOutcome
import com.example.rotaflutuante.network.RouteHelper
import com.example.rotaflutuante.network.RouteOutcome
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
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.io.File

class FloatingMapService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var params: WindowManager.LayoutParams
    private var floatingView: View? = null
    private lateinit var mapView: MapView
    private var isCompact = false

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var routeJob: Job? = null

    private var lastStartedKey = ""
    private var lastStartedAtMs = 0L

    private var iconAtual: BitmapDrawable? = null
    private var iconColeta: BitmapDrawable? = null
    private var iconEntrega: BitmapDrawable? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val safeIntent = intent ?: return START_NOT_STICKY
        val coleta = safeIntent.getStringExtra("COLETA")?.trim().orEmpty()
        val entrega = safeIntent.getStringExtra("ENTREGA")?.trim().orEmpty()

        if (floatingView == null) criarJanelaFlutuante()

        if (coleta.isEmpty() || entrega.isEmpty()) {
            setStatusText("Erro: coleta ou entrega vazia")
            return START_NOT_STICKY
        }

        val key = "$coleta|$entrega"
        val now = SystemClock.elapsedRealtime()
        if (key == lastStartedKey && (now - lastStartedAtMs) < 4_000L && routeJob?.isActive == true) {
            return START_NOT_STICKY
        }
        lastStartedKey = key
        lastStartedAtMs = now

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
        osmConfig.tileDownloadThreads = 2
        osmConfig.tileFileSystemCacheMaxBytes = 150L * 1024L * 1024L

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

        val tileSource = object : XYTileSource(
            "ArcGisWorldStreet",
            0,
            19,
            256,
            "",
            arrayOf("https://server.arcgisonline.com/ArcGIS/rest/services/World_Street_Map/MapServer/tile")
        ) {
            override fun getTileURLString(pMapTileIndex: Long): String {
                val z = MapTileIndex.getZoom(pMapTileIndex)
                val y = MapTileIndex.getY(pMapTileIndex)
                val x = MapTileIndex.getX(pMapTileIndex)
                return "$baseUrl/$z/$y/$x"
            }
        }

        mapView = view.findViewById(R.id.floatingMap)
        mapView.setTileSource(tileSource)
        mapView.setMultiTouchControls(true)

        iconAtual = iconAtual ?: buildMarkerIcon("V", Color.parseColor("#1E88E5"))
        iconColeta = iconColeta ?: buildMarkerIcon("C", Color.parseColor("#FF6B00"))
        iconEntrega = iconEntrega ?: buildMarkerIcon("E", Color.parseColor("#2E7D32"))

        val btnToggleSize = view.findViewById<Button>(R.id.btnToggleSize)
        btnToggleSize.setOnClickListener {
            isCompact = !isCompact
            val lp = mapView.layoutParams
            lp.height = if (isCompact) dpToPx(88) else dpToPx(220)
            mapView.layoutParams = lp
            btnToggleSize.text = if (isCompact) "Abrir" else "Mini"
            windowManager.updateViewLayout(floatingView, params)
        }

        view.findViewById<Button>(R.id.btnCloseMap).setOnClickListener {
            stopSelf()
        }

        windowManager.addView(view, params)
    }

    private fun dpToPx(dp: Int): Int = (dp * resources.displayMetrics.density).toInt()

    private fun setStatusText(message: String) {
        floatingView?.findViewById<TextView>(R.id.txtRouteInfo)?.text = message
    }

    private fun buildMarkerIcon(letra: String, corFundo: Int): BitmapDrawable {
        val size = dpToPx(34)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = corFundo
            style = Paint.Style.FILL
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = dpToPx(2).toFloat()
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = dpToPx(14).toFloat()
            isFakeBoldText = true
            textAlign = Paint.Align.CENTER
        }

        val radius = size / 2f - dpToPx(2)
        canvas.drawCircle(size / 2f, size / 2f, radius, circlePaint)
        canvas.drawCircle(size / 2f, size / 2f, radius, borderPaint)

        val textY = size / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(letra, size / 2f, textY, textPaint)

        return BitmapDrawable(resources, bitmap)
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

        return providers
            .mapNotNull { provider ->
                try {
                    lm.getLastKnownLocation(provider)
                } catch (_: SecurityException) {
                    null
                }
            }
            .maxByOrNull { it.time }
            ?.let { GeoPoint(it.latitude, it.longitude) }
    }

    private fun carregarRotaNoMapa(coleta: String, entrega: String) {
        setStatusText("Buscando GPS e endereços...")

        routeJob?.cancel()
        routeJob = serviceScope.launch {
            val ptAtual = obterPosicaoAtual()

            val coletaRes = RouteHelper.geocodeWithStatus(coleta, "Coleta", ptAtual)
            if (coletaRes is GeocodeOutcome.Failure) {
                setStatusText("Erro ${coletaRes.reason}")
                return@launch
            }

            val ptColeta = (coletaRes as GeocodeOutcome.Success).point
            val anchorEntrega = ptAtual ?: ptColeta

            val entregaRes = RouteHelper.geocodeWithStatus(entrega, "Entrega", anchorEntrega)
            if (entregaRes is GeocodeOutcome.Failure) {
                setStatusText("Erro ${entregaRes.reason}")
                return@launch
            }

            val ptEntrega = (entregaRes as GeocodeOutcome.Success).point

            setStatusText("Calculando rota...")
            val routeRes = if (ptAtual != null) {
                RouteHelper.getMultiLegRouteWithStatus(ptAtual, ptColeta, ptEntrega)
            } else {
                RouteHelper.getRouteWithStatus(ptColeta, ptEntrega)
            }

            val route = when (routeRes) {
                is RouteOutcome.Success -> routeRes.route
                is RouteOutcome.Failure -> {
                    setStatusText("Erro ${routeRes.reason}")
                    return@launch
                }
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
                mapView.overlays.add(
                    Marker(mapView).apply {
                        position = it
                        title = "Você (Atual)"
                        icon = iconAtual
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    }
                )
            }

            pontos.add(ptColeta)
            mapView.overlays.add(
                Marker(mapView).apply {
                    position = ptColeta
                    title = "Coleta"
                    icon = iconColeta
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                }
            )

            pontos.add(ptEntrega)
            mapView.overlays.add(
                Marker(mapView).apply {
                    position = ptEntrega
                    title = "Entrega"
                    icon = iconEntrega
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                }
            )

            if (pontos.size >= 2) {
                val box = BoundingBox.fromGeoPoints(pontos).increaseByScale(1.35f)
                mapView.post {
                    mapView.zoomToBoundingBox(box, false)
                    mapView.invalidate()
                }
            } else {
                mapView.controller.setZoom(14.0)
                mapView.controller.setCenter(ptColeta)
                mapView.invalidate()
            }

            val prefixo = if (ptAtual != null) "V→C→E" else "C→E (sem GPS)"
            setStatusText(String.format("%s • %.1f km • ~%d min", prefixo, route.distanceKm, route.durationMin))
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
