package com.example.rotaflutuante.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.rotaflutuante.config.AppPrefs

class DeliveryAccessibilityService : AccessibilityService() {

    private var lastRouteKey = ""
    private var lastDispatchMs = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!AppPrefs.isServiceEnabled(this)) return

        val pkg = event?.packageName?.toString() ?: rootInActiveWindow?.packageName?.toString() ?: return
        val allowedApps = AppPrefs.getSelectedPackages(this)
        val isIfood = pkg.contains("ifood", ignoreCase = true) || pkg == AppPrefs.PKG_IFOOD
        if (pkg !in allowedApps && !isIfood) return

        val rootNode = rootInActiveWindow ?: return
        val textos = mutableListOf<String>()
        coletarTextos(rootNode, textos)

        val now = SystemClock.elapsedRealtime()
        if ((now - lastDispatchMs) < 2_000L) return

        val par = extrairColetaEntrega(textos)
        if (par != null) {
            val (coleta, entrega) = par
            val routeKey = "$pkg|$coleta|$entrega"
            if (routeKey == lastRouteKey && (now - lastDispatchMs) < 12_000L) return

            lastRouteKey = routeKey
            lastDispatchMs = now
            startService(
                Intent(this, FloatingMapService::class.java).apply {
                    putExtra("COLETA", coleta)
                    putExtra("ENTREGA", entrega)
                }
            )
            return
        }

        // Quando toca oferta no iFood sem endereço completo na tela, garante a bolha ativa
        if (isIfood && textos.any { it.contains("aceitar", true) || it.contains("rota", true) || it.contains("coleta", true) }) {
            val pingKey = "$pkg|ping"
            if (pingKey != lastRouteKey || (now - lastDispatchMs) > 20_000L) {
                lastRouteKey = pingKey
                lastDispatchMs = now
                if (AppPrefs.isBubbleEnabled(this)) {
                    startService(Intent(this, FloatingBubbleService::class.java))
                }
            }
        }
    }

    private fun extrairColetaEntrega(textos: List<String>): Pair<String, String>? {
        val clean = textos
            .map { it.replace(Regex("\\s+"), " ").trim() }
            .filter { it.length in 5..140 }
            .filterNot { isRuidoUi(it) }
            .distinct()

        val enderecos = clean.filter { looksLikeAddress(it) }.distinct()
        if (enderecos.size >= 2 && enderecos[0] != enderecos[1]) {
            return enderecos[0] to enderecos[1]
        }
        return null
    }

    private fun isRuidoUi(text: String): Boolean {
        val l = text.lowercase()
        return l.contains("qr code") || l.contains("cheguei no local") ||
            l.contains("abrir gps") || l.contains("sos") || l.contains("aguardar")
    }

    private fun looksLikeAddress(text: String): Boolean {
        val regex = Regex("(?i)\\b(rua|r\\.|av\\.|avenida|estrada|travessa|tv\\.|rod\\.|rodovia|alameda|praça|largo|pe-\\d+|br-\\d+)\\b.+")
        return regex.containsMatchIn(text)
    }

    private fun coletarTextos(node: AccessibilityNodeInfo?, lista: MutableList<String>) {
        if (node == null) return
        node.text?.toString()?.trim()?.let { if (it.isNotEmpty()) lista.add(it) }
        node.contentDescription?.toString()?.trim()?.let { if (it.isNotEmpty()) lista.add(it) }
        for (i in 0 until node.childCount) {
            coletarTextos(node.getChild(i), lista)
        }
    }

    override fun onInterrupt() {}
}
