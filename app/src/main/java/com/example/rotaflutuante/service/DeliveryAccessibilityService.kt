package com.example.rotaflutuante.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.rotaflutuante.config.AppPrefs

class DeliveryAccessibilityService : AccessibilityService() {

    private var lastRouteKey = ""

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!AppPrefs.isServiceEnabled(this)) return

        val pkg = event?.packageName?.toString() ?: rootInActiveWindow?.packageName?.toString()
        val allowedApps = AppPrefs.getSelectedPackages(this)
        if (pkg == null || pkg !in allowedApps) return

        val rootNode = rootInActiveWindow ?: return
        val textosDaTela = mutableListOf<String>()
        coletarTextos(rootNode, textosDaTela)

        val enderecoRegex = Regex("(?i)(rua|r\\.|av\\.|avenida|estrada|travessa|rod\\.|praça)\\s+[\\w\\sÀ-ÿ0-9,-]{4,}")
        val enderecos = textosDaTela.filter { enderecoRegex.containsMatchIn(it) }.distinct()

        if (enderecos.size >= 2) {
            val coleta = enderecos[0]
            val entrega = enderecos[1]
            val routeKey = "$pkg|$coleta|$entrega"

            if (routeKey != lastRouteKey) {
                lastRouteKey = routeKey
                val intent = Intent(this, FloatingMapService::class.java).apply {
                    putExtra("COLETA", coleta)
                    putExtra("ENTREGA", entrega)
                }
                startService(intent)
            }
        }
    }

    private fun coletarTextos(node: AccessibilityNodeInfo?, lista: MutableList<String>) {
        if (node == null) return
        node.text?.toString()?.trim()?.let {
            if (it.isNotEmpty()) lista.add(it)
        }
        for (i in 0 until node.childCount) {
            coletarTextos(node.getChild(i), lista)
        }
    }

    override fun onInterrupt() {}
}
