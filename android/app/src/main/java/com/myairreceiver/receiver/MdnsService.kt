package com.myairreceiver.receiver

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo

/**
 * Clean-room stub for local-network service discovery using Android NsdManager.
 *
 * TODO(M1):
 * - Acquire WifiManager.MulticastLock while advertising (release on stop).
 * - Register the chosen service type (e.g., "_airplay._tcp." or a custom test type).
 * - Populate TXT records appropriate for the protocol you are implementing.
 */
class MdnsService(context: Context) {

    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private var registrationListener: NsdManager.RegistrationListener? = null

    fun startAdvertising(
        serviceName: String,
        serviceType: String,
        port: Int,
        onRegistered: (String) -> Unit = {},
        onError: (Int) -> Unit = {}
    ) {
        stopAdvertising()

        val serviceInfo = NsdServiceInfo().apply {
            this.serviceName = serviceName
            this.serviceType = serviceType
            this.port = port
        }

        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
                onRegistered(info.serviceName)
            }

            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                onError(errorCode)
            }

            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit

            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                onError(errorCode)
            }
        }

        registrationListener = listener
        nsdManager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
    }

    fun stopAdvertising() {
        registrationListener?.let { listener ->
            runCatching { nsdManager.unregisterService(listener) }
        }
        registrationListener = null
    }
}
