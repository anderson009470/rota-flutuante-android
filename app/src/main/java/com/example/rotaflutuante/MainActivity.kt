package com.example.rotaflutuante

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import com.example.rotaflutuante.config.AppPrefs
import com.example.rotaflutuante.service.FloatingBubbleService
import com.example.rotaflutuante.service.FloatingMapService
import com.google.android.material.switchmaterial.SwitchMaterial

class MainActivity : AppCompatActivity() {

    private data class AppItem(val packageName: String, val fallbackLabel: String)

    private val deliveryApps = listOf(
        AppItem(AppPrefs.PKG_IFOOD, "iFood Entregador"),
        AppItem(AppPrefs.PKG_99, "99 Motorista / Food"),
        AppItem(AppPrefs.PKG_UBER, "Uber Driver")
    )

    private val appCheckboxes = mutableMapOf<String, CheckBox>()

    override fun onCreate(savedInstanceState: Bundle?) {
        applySavedTheme()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        requestPermissions(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            101
        )

        val switchApp = findViewById<SwitchMaterial>(R.id.switchAppEnabled)
        val switchBubble = findViewById<SwitchMaterial>(R.id.switchBubbleEnabled)
        val btnActivate = findViewById<Button>(R.id.btnActivateApp)
        val btnDeactivate = findViewById<Button>(R.id.btnDeactivateApp)
        val btnSelectAll = findViewById<Button>(R.id.btnSelectAllApps)
        val containerApps = findViewById<LinearLayout>(R.id.containerAppsList)
        val rgTheme = findViewById<RadioGroup>(R.id.rgTheme)

        switchApp.isChecked = AppPrefs.isServiceEnabled(this)
        switchBubble.isChecked = AppPrefs.isBubbleEnabled(this)

        buildAppRows(containerApps)

        switchApp.setOnCheckedChangeListener { _, isChecked ->
            AppPrefs.setServiceEnabled(this, isChecked)
            syncBubbleService()
        }

        switchBubble.setOnCheckedChangeListener { _, isChecked ->
            AppPrefs.setBubbleEnabled(this, isChecked)
            syncBubbleService()
        }

        btnActivate.setOnClickListener {
            AppPrefs.setServiceEnabled(this, true)
            switchApp.isChecked = true
            syncBubbleService()
        }

        btnDeactivate.setOnClickListener {
            AppPrefs.setServiceEnabled(this, false)
            switchApp.isChecked = false
            stopService(Intent(this, FloatingBubbleService::class.java))
            stopService(Intent(this, FloatingMapService::class.java))
        }

        btnSelectAll.setOnClickListener {
            val allSelected = AppPrefs.DEFAULT_PACKAGES.all { appCheckboxes[it]?.isChecked == true }
            val nextState = !allSelected
            AppPrefs.DEFAULT_PACKAGES.forEach { pkg ->
                appCheckboxes[pkg]?.isChecked = nextState
            }
            saveSelectedApps()
        }

        when (AppPrefs.getThemeMode(this)) {
            "light" -> findViewById<RadioButton>(R.id.rbLight).isChecked = true
            "dark" -> findViewById<RadioButton>(R.id.rbDark).isChecked = true
            else -> findViewById<RadioButton>(R.id.rbAuto).isChecked = true
        }

        rgTheme.setOnCheckedChangeListener { _, checkedId ->
            val mode = when (checkedId) {
                R.id.rbLight -> "light"
                R.id.rbDark -> "dark"
                else -> "auto"
            }
            AppPrefs.setThemeMode(this, mode)
            applySavedTheme()
        }

        findViewById<Button>(R.id.btnOverlay).setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
        }

        findViewById<Button>(R.id.btnAccessibility).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        findViewById<Button>(R.id.btnTest).setOnClickListener {
            val intent = Intent(this, FloatingMapService::class.java).apply {
                putExtra("COLETA", "Av. Conde da Boa Vista, Recife")
                putExtra("ENTREGA", "Praça da Independência, Igarassu")
            }
            startService(intent)
        }

        syncBubbleService()
    }

    private fun buildAppRows(container: LinearLayout) {
        container.removeAllViews()
        val selected = AppPrefs.getSelectedPackages(this)
        val pm = packageManager

        deliveryApps.forEach { item ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 8, 0, 8)
            }

            val iconDrawable: Drawable = try {
                pm.getApplicationIcon(item.packageName)
            } catch (_: PackageManager.NameNotFoundException) {
                ContextCompat.getDrawable(this, android.R.drawable.sym_def_app_icon)!!
            }

            val iconView = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply {
                    marginEnd = dp(10)
                }
                setImageDrawable(iconDrawable)
            }

            val labelView = TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                text = try {
                    pm.getApplicationLabel(pm.getApplicationInfo(item.packageName, 0)).toString()
                } catch (_: PackageManager.NameNotFoundException) {
                    item.fallbackLabel
                }
                textSize = 15f
            }

            val checkBox = CheckBox(this).apply {
                isChecked = item.packageName in selected
                setOnCheckedChangeListener { _, _ -> saveSelectedApps() }
            }

            appCheckboxes[item.packageName] = checkBox
            row.addView(iconView)
            row.addView(labelView)
            row.addView(checkBox)
            container.addView(row)
        }
    }

    private fun saveSelectedApps() {
        val chosen = appCheckboxes.filterValues { it.isChecked }.keys
        AppPrefs.setSelectedPackages(this, chosen)
    }

    private fun syncBubbleService() {
        val canOverlay = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)
        if (AppPrefs.isServiceEnabled(this) && AppPrefs.isBubbleEnabled(this) && canOverlay) {
            startService(Intent(this, FloatingBubbleService::class.java))
        } else {
            stopService(Intent(this, FloatingBubbleService::class.java))
        }
    }

    private fun applySavedTheme() {
        val mode = when (AppPrefs.getThemeMode(this)) {
            "light" -> AppCompatDelegate.MODE_NIGHT_NO
            "dark" -> AppCompatDelegate.MODE_NIGHT_YES
            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
        AppCompatDelegate.setDefaultNightMode(mode)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
