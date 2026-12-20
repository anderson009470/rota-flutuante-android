package com.example.rotaflutuante

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import androidx.appcompat.app.AppCompatActivity
import com.example.rotaflutuante.service.FloatingMapService

class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestPermissions(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            101
        )

        val btnOverlay = Button(this).apply {
            text = "1. Ativar Sobreposição de Apps"
            setOnClickListener {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this@MainActivity)) {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                }
            }
        }

        val btnAccessibility = Button(this).apply {
            text = "2. Ativar Acessibilidade (Leitura)"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }

        val btnTest = Button(this).apply {
            text = "3. Testar Mapa (Atual → Coleta → Entrega)"
            setOnClickListener {
                val intent = Intent(this@MainActivity, FloatingMapService::class.java).apply {
                    putExtra("COLETA", "Av. Conde da Boa Vista, Recife")
                    putExtra("ENTREGA", "Praça da Independência, Igarassu")
                }
                startService(intent)
            }
        }

        val layout = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(48, 96, 48, 48)
            addView(btnOverlay)
            addView(btnAccessibility)
            addView(btnTest)
        }
        setContentView(layout)
    }
}
