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
import kotlinx.coroutines.launch
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline

class FloatingMapService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var params: WindowManager.LayoutParams
    private var floatingView: View? = null
    private lateinit var mapView: MapView

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val coleta = intent?.getStringExtra("COLETA") ?: return START_NOT_STICKY
        val entrega = intent?.getStringExtra("ENTREGA") ?: return START_NOT_STICKY

        if (floatingView == null) criarJanelaFlutuante()
        carregarRotaNoMapa(coleta, entrega)

        return START_NOT_STICKY
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun criarJanelaFlutuante() {
        Configuration.getInstance().userAgentValue = packageName
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        floatingView = LayoutInflater.from(this).inflate(R.layout.layout_floating_map, null)

        val layoutFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            WindowManager.LayoutParams.TYPE_PHONE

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
        floatingView!!.findViewById<View>(R.id.dragHeader).setOnTouchListener { _, event ->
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

        mapView = floatingView!!.findViewById(R.id.floatingMap)
        mapView.setTileSource(TileSourceFactory.MAPNIK)
        mapView.setMultiTouchControls(true)

        floatingView!!.findViewById<Button>(R.id.btnCloseMap).setOnClickListener {
            stopSelf()
        }

        windowManager.addView(floatingView, params)
    }

    private fun obterPosicaoAtual(): GeoPoint? {
        val temPermissao = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!temPermissao) return null

        val lm = getSystemService(LOCATION_SERVICE) as LocationManager
        val loc = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        return loc?.let { GeoPoint(it.latitude, it.longitude) }
    }

    private fun carregarRotaNoMapa(coleta: String, entrega: String) {
        val txtInfo = floatingView?.findViewById<TextView>(R.id.txtRouteInfo)
        txtInfo?.text = "Buscando GPS e traçando rota..."

        CoroutineScope(Dispatchers.Main).launch {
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
            } ?: return@launch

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
                Marker(mapView).apply { position = it; title = "Você (Atual)" }.also { m -> mapView.overlays.add(m) }
            }
            pontos.add(ptColeta)
            Marker(mapView).apply { position = ptColeta; title = "Coleta" }.also { mapView.overlays.add(it) }

            pontos.add(ptEntrega)
            Marker(mapView).apply { position = ptEntrega; title = "Entrega" }.also { mapView.overlays.add(it) }

            val box = BoundingBox.fromGeoPoints(pontos).increaseByScale(1.35f)
            mapView.post {
                mapView.zoomToBoundingBox(box, true)
                mapView.invalidate()
            }

            val prefixo = if (ptAtual != null) "Atual→Coleta→Entrega" else "Coleta→Entrega (sem GPS)"
            txtInfo?.text = String.format("%s • %.1f km • ~%d min", prefixo, route.distanceKm, route.durationMin)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        floatingView?.let { windowManager.removeView(it) }
    }
}
