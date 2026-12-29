package com.myairreceiver.player

import android.view.SurfaceHolder
import android.view.SurfaceView
import com.facebook.react.uimanager.SimpleViewManager
import com.facebook.react.uimanager.ThemedReactContext
import com.facebook.react.uimanager.annotations.ReactProp

/**
 * React Native ViewManager exposing a native SurfaceView for video playback.
 *
 * TODO(M4):
 * - Pass the created Surface to your MediaCodec (or native NDK) decoder pipeline.
 * - Pause/release decoder surface safely inside surfaceDestroyed().
 */
class VideoSurfaceViewManager : SimpleViewManager<SurfaceView>() {

    override fun getName(): String = "VideoSurfaceView"

    override fun createViewInstance(reactContext: ThemedReactContext): SurfaceView {
        return SurfaceView(reactContext).apply {
            keepScreenOn = true
            holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(holder: SurfaceHolder) {
                    // TODO(M4): Attach holder.surface to video decoder output.
                }

                override fun surfaceChanged(
                    holder: SurfaceHolder,
                    format: Int,
                    width: Int,
                    height: Int
                ) {
                    // TODO(M4): Handle viewport resize / orientation changes.
                }

                override fun surfaceDestroyed(holder: SurfaceHolder) {
                    // TODO(M4): Detach surface from video decoder.
                }
            })
        }
    }

    @ReactProp(name = "keepScreenOn", defaultBoolean = true)
    fun setKeepScreenOn(view: SurfaceView, keepScreenOn: Boolean) {
        view.keepScreenOn = keepScreenOn
    }
}
