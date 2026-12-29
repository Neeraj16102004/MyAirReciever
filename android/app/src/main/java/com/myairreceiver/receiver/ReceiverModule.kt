package com.myairreceiver.receiver

import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReactContextBaseJavaModule
import com.facebook.react.bridge.ReactMethod
import com.facebook.react.bridge.ReadableMap
import com.facebook.react.bridge.WritableMap
import com.facebook.react.modules.core.DeviceEventManagerModule

class ReceiverModule(
    private val reactContext: ReactApplicationContext
) : ReactContextBaseJavaModule(reactContext) {

    private var currentState: String = "idle"
    private var deviceName: String = "MyAirReceiver"
    private var port: Int = 7000

    override fun getName(): String = "ReceiverModule"

    @ReactMethod
    fun startReceiver(config: ReadableMap, promise: Promise) {
        if (config.hasKey("deviceName")) {
            deviceName = config.getString("deviceName") ?: deviceName
        }
        if (config.hasKey("port")) {
            port = config.getInt("port")
        }

        // TODO(M1/M2): Start ReceiverService (foreground service) and MdnsService advertisement.
        currentState = "advertising"
        val status = buildStatusMap()
        emitEvent("receiverStateChanged", buildStatusMap())
        promise.resolve(status)
    }

    @ReactMethod
    fun stopReceiver(promise: Promise) {
        // TODO(M1/M2): Stop MdnsService advertisement and ReceiverService.
        currentState = "idle"
        val status = buildStatusMap()
        emitEvent("receiverStateChanged", buildStatusMap())
        promise.resolve(status)
    }

    @ReactMethod
    fun getStatus(promise: Promise) {
        promise.resolve(buildStatusMap())
    }

    @ReactMethod
    fun updateConfig(config: ReadableMap, promise: Promise) {
        if (config.hasKey("deviceName")) {
            deviceName = config.getString("deviceName") ?: deviceName
        }
        if (config.hasKey("port")) {
            port = config.getInt("port")
        }
        // TODO: Re-register mDNS advertisement if running and name/port changed.
        val status = buildStatusMap()
        emitEvent("receiverStateChanged", buildStatusMap())
        promise.resolve(status)
    }

    // Required by React Native NativeEventEmitter
    @ReactMethod
    fun addListener(eventName: String) {
        // No-op stub
    }

    @ReactMethod
    fun removeListeners(count: Int) {
        // No-op stub
    }

    private fun buildStatusMap(): WritableMap = Arguments.createMap().apply {
        putString("state", currentState)
        putString("deviceName", deviceName)
    }

    private fun emitEvent(eventName: String, params: WritableMap) {
        reactContext
            .getJSModule(DeviceEventManagerModule.RCTDeviceEventEmitter::class.java)
            .emit(eventName, params)
    }
}
