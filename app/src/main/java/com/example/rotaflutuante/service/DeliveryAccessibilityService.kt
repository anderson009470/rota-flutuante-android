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

        val pkg = event?.packageName?.toString() ?: rootInActiveWindow?.packageName?.toString()
        val allowedApps = AppPrefs.getSelectedPackages(this)
        if (pkg == null || pkg !in allowedApps) return

        val rootNode = rootInActiveWindow ?: return
        val textos = mutableListOf<String>()
        coletarTextos(rootNode, textos)

        val (coleta, entrega) = extrairColetaEntrega(textos) ?: return
        val routeKey = "$pkg|$coleta|$entrega"
        val now = SystemClock.elapsedRealtime()

        // Evita disparo repetido a cada atualização de tela e ANR
        if (routeKey == lastRouteKey && (now - lastDispatchMs) < 15_000L) return
        if ((now - lastDispatchMs) < 2_500L) return

        lastRouteKey = routeKey
        lastDispatchMs = now

        val intent = Intent(this, FloatingMapService::class.java).apply {
            putExtra("COLETA", coleta)
            putExtra("ENTREGA", entrega)
        }
        startService(intent)
    }

    private fun extrairColetaEntrega(textos: List<String>): Pair<String, String>? {
        val clean = textos
            .map { it.replace(Regex("\\s+"), " ").trim() }
            .filter { it.length in 6..140 }
            .filterNot { isRuidoUi(it) }
            .distinct()

        var coleta: String? = null
        var entrega: String? = null

        for (i in clean.indices) {
            val line = clean[i]
            val lower = line.lowercase()
            if (coleta == null && (lower.contains("coleta") || lower.contains("retirada") || lower.contains("origem"))) {
                coleta = extrairEnderecoDaLinha(line) ?: clean.getOrNull(i + 1)?.takeIf { looksLikeAddress(it) }
            }
            if (entrega == null && (lower.contains("entrega") || lower.contains("destino"))) {
                entrega = extrairEnderecoDaLinha(line) ?: clean.getOrNull(i + 1)?.takeIf { looksLikeAddress(it) }
            }
        }

        if (coleta != null && entrega != null && coleta != entrega) {
            return coleta to entrega
        }

        val enderecos = clean.filter { looksLikeAddress(it) }.distinct()
        if (enderecos.size >= 2 && enderecos[0] != enderecos[1]) {
            return enderecos[0] to enderecos[1]
        }
        return null
    }

    private fun isRuidoUi(text: String): Boolean {
        val l = text.lowercase()
        return l.contains("qr code") ||
            l.contains("cheguei no local") ||
            l.contains("abrir gps") ||
            l.contains("em deslocamento") ||
            l.contains("sos") ||
            l.contains("aguardar") ||
            l.contains("fechar") ||
            l.matches(Regex("^(coleta|entrega)\\s*\\d*$"))
    }

    private fun extrairEnderecoDaLinha(line: String): String? {
        val idx = line.indexOf(':')
        if (idx in 1 until line.length - 4) {
            val after = line.substring(idx + 1).trim()
            if (looksLikeAddress(after)) return after
        }
        return if (looksLikeAddress(line)) line else null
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
