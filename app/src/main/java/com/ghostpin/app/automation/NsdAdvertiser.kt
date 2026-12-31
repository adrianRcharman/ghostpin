package com.ghostpin.app.automation

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo

/**
 * Advertises GhostPin's Local API Server on the LAN via mDNS/DNS-SD (`_ghostpin._tcp`)
 * so desktop clients and scripts can discover the device without typing changing IPs.
 */
class NsdAdvertiser(context: Context) {

    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private var listener: NsdManager.RegistrationListener? = null
    @Volatile
    var isAdvertising: Boolean = false
        private set

    fun start(port: Int, tlsEnabled: Boolean, serviceName: String = "GhostPin Remote") {
        stop()
        val mgr = nsdManager ?: return
        val info = NsdServiceInfo().apply {
            this.serviceName = serviceName
            serviceType = SERVICE_TYPE
            this.port = port
            runCatching {
                setAttribute("tls", if (tlsEnabled) "1" else "0")
                setAttribute("api", "v1")
            }
        }

        val regListener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                isAdvertising = true
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                isAdvertising = false
            }

            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
                isAdvertising = false
            }

            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                isAdvertising = false
            }
        }

        listener = regListener
        runCatching {
            mgr.registerService(info, NsdManager.PROTOCOL_DNS_SD, regListener)
        }.onFailure {
            listener = null
            isAdvertising = false
        }
    }

    fun stop() {
        val mgr = nsdManager
        val active = listener
        listener = null
        isAdvertising = false
        if (mgr != null && active != null) {
            runCatching { mgr.unregisterService(active) }
        }
    }

    companion object {
        const val SERVICE_TYPE = "_ghostpin._tcp."
    }
}
