package com.myairreceiver

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.View
import android.view.Window
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.myairreceiver.player.VideoSurfaceController
import com.myairreceiver.receiver.DisplayPreset
import com.myairreceiver.receiver.ReceiverPrefs
import com.myairreceiver.receiver.ReceiverService
import com.myairreceiver.receiver.ReceiverSnapshot
import com.myairreceiver.receiver.ReceiverStatus
import com.myairreceiver.receiver.ScalingMode

/**
 * Lightweight, D-pad-friendly Android TV launcher activity.
 * Built purely with Android framework views (no React Native, no AndroidX)
 * for low RAM footprint on Android 4.4.2 (API 19) TV boards.
 */
class MainActivity : Activity() {

    private lateinit var rootFrame: FrameLayout
    private lateinit var homeContainer: LinearLayout
    private lateinit var playerContainer: FrameLayout
    private lateinit var surfaceView: SurfaceView
    private var videoController: VideoSurfaceController? = null

    private lateinit var subtitleText: TextView
    private lateinit var statusBadge: TextView
    private lateinit var statusDetail: TextView
    private lateinit var deviceInfoText: TextView
    private lateinit var hintText: TextView
    private lateinit var playerOverlay: TextView
    private lateinit var toggleButton: Button
    private lateinit var displayButton: Button
    private lateinit var renameButton: Button
    private lateinit var playerButton: Button
    private lateinit var helpButton: Button

    private var showingPlayer = false
    private var lastVideoWidth = 0
    private var lastVideoHeight = 0
    private var isStreamingNow = false
    private val hideOverlayRunnable = Runnable {
        if (showingPlayer && isStreamingNow) {
            playerOverlay.visibility = View.GONE
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        rootFrame = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#0B1120"))
        }

        homeContainer = buildHomeView()
        playerContainer = buildPlayerView().apply {
            visibility = View.GONE
        }

        rootFrame.addView(
            homeContainer,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        rootFrame.addView(
            playerContainer,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        setContentView(rootFrame)
        requestNotificationPermissionIfNeeded()

        ReceiverService.stateListener = { snapshot ->
            renderSnapshot(snapshot)
        }
        ReceiverService.videoListener = object : ReceiverService.VideoListener {
            override fun onVideoConfig(isH265: Boolean, width: Int, height: Int) {
                videoController?.configureStream(isH265, width, height)
                runOnUiThread {
                    lastVideoWidth = width
                    lastVideoHeight = height
                    applySurfaceLayout()
                }
            }

            override fun onVideoFrame(data: ByteArray, length: Int, isH265: Boolean, ptsUs: Long) {
                videoController?.submitSample(data, length, isH265, ptsUs)
            }

            override fun onVideoReset() {
                videoController?.reset()
                runOnUiThread {
                    lastVideoWidth = 0
                    lastVideoHeight = 0
                    applySurfaceLayout()
                }
            }
        }
        val initialDisplay = ReceiverPrefs.resolveDisplayConfig(this)
        renderSnapshot(
            ReceiverService.currentSnapshot.copy(
                deviceName = ReceiverPrefs.getDeviceName(this),
                deviceId = ReceiverPrefs.getOrCreateDeviceId(this),
                ipAddress = ReceiverPrefs.getPrimaryIpv4Address() ?: "Unavailable",
                displayRefreshHz = ReceiverPrefs.getTargetRefreshRateHz(this),
                targetWidth = initialDisplay.width,
                targetHeight = initialDisplay.height,
                targetFps = initialDisplay.fps,
                scalingMode = initialDisplay.scalingMode
            )
        )

        toggleButton.requestFocus()

        if (!ReceiverPrefs.hasSeenOnboarding(this)) {
            rootFrame.post {
                if (!isFinishing) {
                    showHowToConnectDialog(markSeenOnDismiss = true)
                }
            }
        }
    }

    override fun onDestroy() {
        playerOverlay.removeCallbacks(hideOverlayRunnable)
        ReceiverService.stateListener = null
        ReceiverService.videoListener = null
        videoController?.release()
        videoController = null
        super.onDestroy()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (showingPlayer && isStreamingNow &&
            (keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                keyCode == KeyEvent.KEYCODE_ENTER ||
                keyCode == KeyEvent.KEYCODE_DPAD_UP ||
                keyCode == KeyEvent.KEYCODE_DPAD_DOWN ||
                keyCode == KeyEvent.KEYCODE_MENU)
        ) {
            showOverlayTemporarily()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (showingPlayer) {
            setPlayerVisible(false)
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    private fun buildHomeView(): LinearLayout {
        val pad = dp(36)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, dp(28), pad, dp(28))
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val logoView = ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        headerRow.addView(
            logoView,
            LinearLayout.LayoutParams(dp(56), dp(56)).apply {
                rightMargin = dp(16)
            }
        )

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val title = TextView(this).apply {
            text = getString(R.string.app_name)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
            typeface = Typeface.DEFAULT_BOLD
        }
        titleCol.addView(title)

        subtitleText = TextView(this).apply {
            text = "Android TV AirPlay Receiver (API 19+)"
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        }
        titleCol.addView(subtitleText, verticalParams(topDp = 2))

        headerRow.addView(titleCol)
        layout.addView(headerRow, verticalParams(bottomDp = 22))

        // Status card
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(18), dp(22), dp(18))
            background = roundedRect("#111C33", "#1E293B", dp(1), dp(12))
        }

        statusBadge = TextView(this).apply {
            text = "IDLE"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#94A3B8"))
        }
        card.addView(statusBadge)

        statusDetail = TextView(this).apply {
            setTextColor(Color.parseColor("#E2E8F0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        }
        card.addView(statusDetail, verticalParams(topDp = 6))

        val (rawW, rawH) = ReceiverPrefs.getRawDetectedDisplaySize(this)
        deviceInfoText = TextView(this).apply {
            text = "Device: ${Build.MODEL} • Screen: ${rawW}×${rawH} • Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) • ABI: ${ReceiverPrefs.getDeviceAbiSummary()}"
            setTextColor(Color.parseColor("#64748B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        card.addView(deviceInfoText, verticalParams(topDp = 8))

        layout.addView(card, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        // Button row (D-pad focusable)
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.START
        }

        toggleButton = makeTvButton("Start Receiver", primary = true, compact = true).apply {
            setOnClickListener {
                val running = ReceiverService.currentSnapshot.status != ReceiverStatus.IDLE
                if (running) {
                    ReceiverService.stop(this@MainActivity)
                } else {
                    ReceiverService.start(this@MainActivity)
                }
            }
        }
        buttons.addView(toggleButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            rightMargin = dp(10)
        })

        displayButton = makeTvButton("Display", primary = false, compact = true).apply {
            setOnClickListener { showDisplaySettingsDialog() }
        }
        buttons.addView(displayButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            rightMargin = dp(10)
        })

        renameButton = makeTvButton("Rename TV", primary = false, compact = true).apply {
            setOnClickListener { showRenameDialog() }
        }
        buttons.addView(renameButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            rightMargin = dp(10)
        })

        playerButton = makeTvButton("Video Surface", primary = false, compact = true).apply {
            setOnClickListener { setPlayerVisible(true) }
        }
        buttons.addView(playerButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            rightMargin = dp(10)
        })

        helpButton = makeTvButton("How to Connect", primary = false, compact = true).apply {
            setOnClickListener { showHowToConnectDialog(markSeenOnDismiss = false) }
        }
        buttons.addView(helpButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        layout.addView(buttons, verticalParams(topDp = 24))

        hintText = TextView(this).apply {
            text = "Blurry image? Open \"Display\" to match your TV resolution or try 30 fps. Press Back from Video Surface to return."
            setTextColor(Color.parseColor("#64748B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        layout.addView(hintText, verticalParams(topDp = 18))

        return layout
    }

    private fun buildPlayerView(): FrameLayout {
        val frame = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }
        val initialDisplay = ReceiverPrefs.resolveDisplayConfig(this)
        surfaceView = SurfaceView(this)
        videoController = VideoSurfaceController(surfaceView).apply {
            setTargetRefreshRate(ReceiverPrefs.getTargetRefreshRateHz(this@MainActivity))
            setTargetFrameRate(initialDisplay.fps)
        }
        frame.addView(
            surfaceView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
        )
        frame.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                applySurfaceLayout()
            }
        }

        playerOverlay = TextView(this).apply {
            text = "Waiting for AirPlay video stream… Press Back to return"
            setTextColor(Color.parseColor("#CCFFFFFF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = roundedRect("#80000000", "#00000000", 0, dp(8))
        }
        frame.addView(
            playerOverlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                bottomMargin = dp(20)
            }
        )
        return frame
    }

    private fun applySurfaceLayout() {
        val parentW = playerContainer.width
        val parentH = playerContainer.height
        val mode = ReceiverPrefs.getScalingMode(this)
        val lp = surfaceView.layoutParams as? FrameLayout.LayoutParams ?: return
        val newW: Int
        val newH: Int
        if (mode == ScalingMode.FIT && lastVideoWidth > 0 && lastVideoHeight > 0 && parentW > 0 && parentH > 0) {
            val videoAspect = lastVideoWidth.toFloat() / lastVideoHeight.toFloat()
            val parentAspect = parentW.toFloat() / parentH.toFloat()
            if (videoAspect > parentAspect) {
                newW = parentW
                newH = (parentW / videoAspect).toInt().coerceIn(1, parentH)
            } else {
                newH = parentH
                newW = (parentH * videoAspect).toInt().coerceIn(1, parentW)
            }
        } else {
            newW = FrameLayout.LayoutParams.MATCH_PARENT
            newH = FrameLayout.LayoutParams.MATCH_PARENT
        }
        if (lp.width != newW || lp.height != newH || lp.gravity != Gravity.CENTER) {
            lp.width = newW
            lp.height = newH
            lp.gravity = Gravity.CENTER
            surfaceView.layoutParams = lp
        }
    }

    private fun showOverlayTemporarily() {
        playerOverlay.removeCallbacks(hideOverlayRunnable)
        playerOverlay.visibility = View.VISIBLE
        if (isStreamingNow) {
            playerOverlay.postDelayed(hideOverlayRunnable, OVERLAY_AUTO_HIDE_MS)
        }
    }

    private fun setPlayerVisible(visible: Boolean) {
        showingPlayer = visible
        homeContainer.visibility = if (visible) View.GONE else View.VISIBLE
        playerContainer.visibility = if (visible) View.VISIBLE else View.GONE
        applyDisplayRefreshMode(visible)
        if (visible) {
            playerContainer.post { applySurfaceLayout() }
            showOverlayTemporarily()
        } else {
            playerOverlay.removeCallbacks(hideOverlayRunnable)
            playerOverlay.visibility = View.VISIBLE
            playerButton.requestFocus()
        }
    }

    private fun applyDisplayRefreshMode(streaming: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val lp = window.attributes
            lp.preferredDisplayModeId = if (streaming) {
                ReceiverPrefs.getPreferredDisplayModeId(this)
            } else {
                0
            }
            window.attributes = lp
        }
    }

    private fun renderSnapshot(snapshot: ReceiverSnapshot) {
        val isActive = snapshot.status != ReceiverStatus.IDLE
        val wasStreaming = isStreamingNow
        isStreamingNow = snapshot.status == ReceiverStatus.STREAMING
        val displayConfig = ReceiverPrefs.resolveDisplayConfig(this)
        val hz = snapshot.displayRefreshHz.coerceAtLeast(ReceiverSnapshot.MIN_TARGET_HZ)
        val targetW = if (isActive && snapshot.targetWidth > 0) snapshot.targetWidth else displayConfig.width
        val targetH = if (isActive && snapshot.targetHeight > 0) snapshot.targetHeight else displayConfig.height
        val targetFps = if (isActive && snapshot.targetFps > 0) snapshot.targetFps else displayConfig.fps
        val presetTag = if (displayConfig.preset == DisplayPreset.AUTO) "Auto" else displayConfig.shortResLabel
        val modeTag = displayConfig.scalingMode.name

        if (isStreamingNow) {
            if (!showingPlayer) setPlayerVisible(true)
            if (!wasStreaming) showOverlayTemporarily()
            // Skip TextView churn while HUD is auto-hidden so SurfaceFlinger stays pure HW overlay
            if (playerOverlay.visibility == View.VISIBLE) {
                val res = if (snapshot.videoWidth > 0) "${snapshot.videoWidth}×${snapshot.videoHeight}" else "${targetW}×${targetH}"
                playerOverlay.text = "$res  •  ${snapshot.fps} fps  •  ${hz} Hz  •  ${snapshot.kbps} kbps  •  $modeTag"
            }
        } else {
            playerOverlay.removeCallbacks(hideOverlayRunnable)
            playerOverlay.visibility = View.VISIBLE
            playerOverlay.text = "Waiting for AirPlay stream (${targetW}×${targetH} @ ${targetFps}fps, $modeTag)… Press Back to return"
        }

        // Skip updating hidden home views during fullscreen streaming to avoid extra layouts
        if (showingPlayer && isStreamingNow) return

        val badgeColor = when (snapshot.status) {
            ReceiverStatus.ADVERTISING -> "#38BDF8"
            ReceiverStatus.CONNECTED, ReceiverStatus.STREAMING -> "#34D399"
            ReceiverStatus.STARTING -> "#FBBF24"
            ReceiverStatus.ERROR -> "#F87171"
            ReceiverStatus.IDLE -> "#94A3B8"
        }

        statusBadge.text = snapshot.status.name
        statusBadge.setTextColor(Color.parseColor(badgeColor))

        val errorLine = if (!snapshot.error.isNullOrBlank()) "\nError: ${snapshot.error}" else ""
        val clientLine = if (!snapshot.clientName.isNullOrBlank()) "  •  Client: ${snapshot.clientName}" else ""
        subtitleText.text = "Android TV AirPlay Receiver (API 19+ • ${targetW}×${targetH} @ ${targetFps}fps)"

        val statsLine = if (isStreamingNow && snapshot.videoWidth > 0) {
            "\nStream: ${snapshot.videoWidth}×${snapshot.videoHeight}  •  ${snapshot.fps} fps  •  ${hz} Hz  •  ${snapshot.kbps} kbps  •  $modeTag"
        } else {
            ""
        }
        statusDetail.text =
            "Name: ${snapshot.deviceName}  •  ID: ${snapshot.deviceId}$clientLine\n" +
            "LAN IP: ${snapshot.ipAddress}  •  AirPlay/RAOP :${snapshot.airPlayPort}  •  Display: $presetTag (${targetW}×${targetH} @ ${targetFps}fps, $modeTag)" +
            statsLine +
            errorLine

        toggleButton.text = if (isActive) "Stop Receiver" else "Start Receiver"
    }

    companion object {
        private const val OVERLAY_AUTO_HIDE_MS = 4_000L
    }

    private fun showRenameDialog() {
        val input = EditText(this).apply {
            setText(ReceiverPrefs.getDeviceName(this@MainActivity))
            setSelection(text.length)
            setSingleLine(true)
        }
        AlertDialog.Builder(this)
            .setTitle("Receiver Name")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val newName = input.text.toString()
                ReceiverPrefs.setDeviceName(this, newName)
                ReceiverService.reload(this)
                renderSnapshot(
                    ReceiverService.currentSnapshot.copy(
                        deviceName = ReceiverPrefs.getDeviceName(this)
                    )
                )
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showHowToConnectDialog(markSeenOnDismiss: Boolean) {
        val deviceName = ReceiverPrefs.getDeviceName(this)
        val dialog = Dialog(this).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(18), dp(24), dp(16))
            background = roundedRect("#0F172A", "#38BDF8", dp(2), dp(14))
        }

        val heading = TextView(this).apply {
            text = "How to Connect Your Mac or Apple Device"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            typeface = Typeface.DEFAULT_BOLD
        }
        card.addView(heading)

        val sub = TextView(this).apply {
            text = "Quick setup guide for $deviceName"
            setTextColor(Color.parseColor("#38BDF8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        card.addView(sub, verticalParams(topDp = 2, bottomDp = 10))

        val stepsScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = true
        }
        val stepsList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val steps = listOf(
            "1. Same Network" to "Connect this TV/device and your Mac, iPhone, or iPad to the same Wi-Fi or Ethernet network.",
            "2. Start the Receiver" to "Press \"Start Receiver\" on the home screen and wait until status shows ADVERTISING.",
            "3. Mac — Screen Mirroring" to "Open Control Center (menu bar top-right) → Screen Mirroring → select \"$deviceName\".",
            "4. Mac — Audio Only" to "Open Control Center → Sound → choose \"$deviceName\" (or click AirPlay in Music / video apps).",
            "5. iPhone / iPad" to "Swipe down Control Center → Screen Mirroring → select \"$deviceName\".",
            "6. TV Remote Tip" to "Press Back to leave fullscreen video. Reopen this guide anytime via \"How to Connect\"."
        )

        for ((label, detail) in steps) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(6), dp(12), dp(6))
                background = roundedRect("#111C33", "#1E293B", dp(1), dp(8))
            }
            val titleView = TextView(this).apply {
                text = label
                setTextColor(Color.parseColor("#E2E8F0"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.DEFAULT_BOLD
            }
            val bodyView = TextView(this).apply {
                text = detail
                setTextColor(Color.parseColor("#94A3B8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            }
            row.addView(titleView)
            row.addView(bodyView, verticalParams(topDp = 1))
            stepsList.addView(row, verticalParams(bottomDp = 5))
        }
        stepsScroll.addView(stepsList)

        card.addView(
            stepsScroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        val gotItBtn = makeTvButton("Got It", primary = true).apply {
            setOnClickListener {
                ReceiverPrefs.setHasSeenOnboarding(this@MainActivity, true)
                dialog.dismiss()
            }
        }
        actionRow.addView(gotItBtn)
        card.addView(actionRow, verticalParams(topDp = 10))

        val dialogWidth = (resources.displayMetrics.widthPixels * 0.84f)
            .toInt()
            .coerceIn(dp(360), dp(860))
        val maxDialogHeight = (resources.displayMetrics.heightPixels * 0.88f).toInt()
        dialog.setContentView(
            card,
            LinearLayout.LayoutParams(dialogWidth, maxDialogHeight)
        )
        dialog.setCancelable(true)
        dialog.setOnDismissListener {
            if (markSeenOnDismiss) {
                ReceiverPrefs.setHasSeenOnboarding(this, true)
            }
            if (!showingPlayer) {
                toggleButton.requestFocus()
            }
        }
        dialog.show()
        gotItBtn.requestFocus()
    }

    private fun showDisplaySettingsDialog() {
        var selectedPreset = ReceiverPrefs.getDisplayPreset(this)
        var selectedFps = ReceiverPrefs.getTargetFps(this)
        var selectedScaling = ReceiverPrefs.getScalingMode(this)
        val (autoW, autoH) = ReceiverPrefs.getAutoDisplaySize(this)
        val (rawW, rawH) = ReceiverPrefs.getRawDetectedDisplaySize(this)
        val panelHz = ReceiverPrefs.getTargetRefreshRateHz(this)

        val dialog = Dialog(this).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(16), dp(22), dp(14))
            background = roundedRect("#0F172A", "#38BDF8", dp(2), dp(14))
        }

        val heading = TextView(this).apply {
            text = "Display Settings"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            typeface = Typeface.DEFAULT_BOLD
        }
        card.addView(heading)

        val detectedText = if (rawW != autoW || rawH != autoH) {
            "Detected TV screen: ${rawW}×${rawH} (aligned ${autoW}×${autoH}) • ${panelHz}Hz panel"
        } else {
            "Detected TV screen: ${rawW}×${rawH} • ${panelHz}Hz panel"
        }
        val sub = TextView(this).apply {
            text = detectedText
            setTextColor(Color.parseColor("#38BDF8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        card.addView(sub, verticalParams(topDp = 2, bottomDp = 8))

        val presetLabel = TextView(this).apply {
            text = "Resolution (advertised to Mac / iPhone / iPad)"
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
        }
        card.addView(presetLabel, verticalParams(bottomDp = 4))

        val presetScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = true
        }
        val presetList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val presetRows = mutableMapOf<DisplayPreset, LinearLayout>()
        val presetChecks = mutableMapOf<DisplayPreset, TextView>()
        var focusedInitialRow: View? = null

        fun refreshPresetSelection() {
            for (preset in DisplayPreset.values()) {
                val active = preset == selectedPreset
                val row = presetRows[preset] ?: continue
                val check = presetChecks[preset] ?: continue
                val states = StateListDrawable().apply {
                    addState(
                        intArrayOf(android.R.attr.state_focused),
                        roundedRect(if (active) "#0C4A6E" else "#1E293B", "#FFFFFF", dp(2), dp(8))
                    )
                    addState(
                        intArrayOf(android.R.attr.state_pressed),
                        roundedRect(if (active) "#0C4A6E" else "#1E293B", "#FFFFFF", dp(2), dp(8))
                    )
                    addState(
                        intArrayOf(),
                        roundedRect(
                            if (active) "#0C2D48" else "#111C33",
                            if (active) "#38BDF8" else "#1E293B",
                            if (active) dp(2) else dp(1),
                            dp(8)
                        )
                    )
                }
                row.background = states
                check.text = if (active) "●" else "○"
                check.setTextColor(Color.parseColor(if (active) "#38BDF8" else "#475569"))
            }
        }

        for (preset in DisplayPreset.values()) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isFocusable = true
                isFocusableInTouchMode = false
                setPadding(dp(12), dp(6), dp(12), dp(6))
                setOnClickListener {
                    selectedPreset = preset
                    refreshPresetSelection()
                }
            }

            val check = TextView(this).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.DEFAULT_BOLD
            }
            row.addView(
                check,
                LinearLayout.LayoutParams(dp(22), LinearLayout.LayoutParams.WRAP_CONTENT)
            )

            val textCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            val titleText = if (preset == DisplayPreset.AUTO) {
                "${preset.title}  —  ${autoW}×${autoH}"
            } else {
                preset.title
            }
            val titleView = TextView(this).apply {
                text = titleText
                setTextColor(Color.parseColor("#E2E8F0"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.DEFAULT_BOLD
            }
            val descView = TextView(this).apply {
                text = preset.subtitle
                setTextColor(Color.parseColor("#94A3B8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            }
            textCol.addView(titleView)
            textCol.addView(descView)
            row.addView(
                textCol,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )

            presetRows[preset] = row
            presetChecks[preset] = check
            presetList.addView(row, verticalParams(bottomDp = 4))
            if (preset == selectedPreset) focusedInitialRow = row
        }
        refreshPresetSelection()
        presetScroll.addView(presetList)

        card.addView(
            presetScroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        // Frame Rate + Scaling toggles row
        val optionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val fps60Btn = makeTvButton("60 fps", primary = false, compact = true)
        val fps30Btn = makeTvButton("30 fps (Sharper)", primary = false, compact = true)
        val fitBtn = makeTvButton("Fit (Aspect)", primary = false, compact = true)
        val fillBtn = makeTvButton("Fill (Stretch)", primary = false, compact = true)

        fun styleChip(btn: Button, selected: Boolean) {
            val fill = if (selected) "#0C4A6E" else "#1E293B"
            val stroke = if (selected) "#38BDF8" else "#334155"
            val states = StateListDrawable().apply {
                addState(
                    intArrayOf(android.R.attr.state_focused),
                    roundedRect("#38BDF8", "#FFFFFF", dp(2), dp(8))
                )
                addState(
                    intArrayOf(android.R.attr.state_pressed),
                    roundedRect("#38BDF8", "#FFFFFF", dp(2), dp(8))
                )
                addState(
                    intArrayOf(),
                    roundedRect(fill, stroke, if (selected) dp(2) else dp(1), dp(8))
                )
            }
            btn.background = states
            btn.setTextColor(
                ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()),
                    intArrayOf(Color.parseColor("#0B1120"), if (selected) Color.WHITE else Color.parseColor("#CBD5E1"))
                )
            )
        }

        fun refreshOptionChips() {
            styleChip(fps60Btn, selectedFps == ReceiverSnapshot.FPS_60)
            styleChip(fps30Btn, selectedFps == ReceiverSnapshot.FPS_30)
            styleChip(fitBtn, selectedScaling == ScalingMode.FIT)
            styleChip(fillBtn, selectedScaling == ScalingMode.FILL)
        }

        fps60Btn.setOnClickListener { selectedFps = ReceiverSnapshot.FPS_60; refreshOptionChips() }
        fps30Btn.setOnClickListener { selectedFps = ReceiverSnapshot.FPS_30; refreshOptionChips() }
        fitBtn.setOnClickListener { selectedScaling = ScalingMode.FIT; refreshOptionChips() }
        fillBtn.setOnClickListener { selectedScaling = ScalingMode.FILL; refreshOptionChips() }
        refreshOptionChips()

        val fpsLabel = TextView(this).apply {
            text = "FPS:"
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val scaleLabel = TextView(this).apply {
            text = "Scale:"
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
        }

        val chipGap = dp(8)
        optionsRow.addView(fpsLabel, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = chipGap })
        optionsRow.addView(fps60Btn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = chipGap })
        optionsRow.addView(fps30Btn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(18) })
        optionsRow.addView(scaleLabel, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = chipGap })
        optionsRow.addView(fitBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = chipGap })
        optionsRow.addView(fillBtn)
        card.addView(optionsRow, verticalParams(topDp = 10, bottomDp = 4))

        val actionHint = TextView(this).apply {
            text = "If receiver is running, changing resolution/FPS restarts AirPlay. Reconnect from your Mac/iPhone."
            setTextColor(Color.parseColor("#64748B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        }
        card.addView(actionHint, verticalParams(topDp = 4, bottomDp = 8))

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        val cancelBtn = makeTvButton("Cancel", primary = false, compact = true).apply {
            setOnClickListener { dialog.dismiss() }
        }
        val applyBtn = makeTvButton("Apply & Save", primary = true, compact = true).apply {
            setOnClickListener {
                val prevPreset = ReceiverPrefs.getDisplayPreset(this@MainActivity)
                val prevFps = ReceiverPrefs.getTargetFps(this@MainActivity)
                ReceiverPrefs.setDisplayPreset(this@MainActivity, selectedPreset)
                ReceiverPrefs.setTargetFps(this@MainActivity, selectedFps)
                ReceiverPrefs.setScalingMode(this@MainActivity, selectedScaling)

                videoController?.setTargetFrameRate(selectedFps)
                applySurfaceLayout()

                val resolved = ReceiverPrefs.resolveDisplayConfig(this@MainActivity)
                if (prevPreset != selectedPreset || prevFps != selectedFps) {
                    ReceiverService.reload(this@MainActivity)
                }
                renderSnapshot(
                    ReceiverService.currentSnapshot.copy(
                        deviceName = ReceiverPrefs.getDeviceName(this@MainActivity),
                        targetWidth = resolved.width,
                        targetHeight = resolved.height,
                        targetFps = resolved.fps,
                        scalingMode = resolved.scalingMode
                    )
                )
                dialog.dismiss()
            }
        }
        actionRow.addView(cancelBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(10) })
        actionRow.addView(applyBtn)
        card.addView(actionRow)

        val dialogWidth = (resources.displayMetrics.widthPixels * 0.86f)
            .toInt()
            .coerceIn(dp(380), dp(880))
        val dialogHeight = (resources.displayMetrics.heightPixels * 0.90f).toInt()
        dialog.setContentView(card, LinearLayout.LayoutParams(dialogWidth, dialogHeight))
        dialog.setCancelable(true)
        dialog.setOnDismissListener {
            if (!showingPlayer) {
                displayButton.requestFocus()
            }
        }
        dialog.show()
        (focusedInitialRow ?: applyBtn).requestFocus()
    }

    private fun makeTvButton(label: String, primary: Boolean, compact: Boolean = false): Button {
        val normalBg = if (primary) "#0284C7" else "#1E293B"
        val focusedBg = if (primary) "#38BDF8" else "#334155"
        val normalStroke = if (primary) "#0EA5E9" else "#334155"

        val states = StateListDrawable().apply {
            addState(
                intArrayOf(android.R.attr.state_focused),
                roundedRect(focusedBg, "#FFFFFF", dp(2), dp(8))
            )
            addState(
                intArrayOf(android.R.attr.state_pressed),
                roundedRect(focusedBg, "#FFFFFF", dp(2), dp(8))
            )
            addState(
                intArrayOf(),
                roundedRect(normalBg, normalStroke, dp(1), dp(8))
            )
        }

        val textColors = ColorStateList(
            arrayOf(
                intArrayOf(android.R.attr.state_focused),
                intArrayOf()
            ),
            intArrayOf(
                if (primary) Color.parseColor("#0B1120") else Color.WHITE,
                Color.WHITE
            )
        )

        return Button(this).apply {
            text = label
            isAllCaps = false
            isFocusable = true
            isFocusableInTouchMode = false
            background = states
            setTextColor(textColors)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (compact) 13.5f else 15f)
            typeface = Typeface.DEFAULT_BOLD
            if (compact) {
                setPadding(dp(16), dp(10), dp(16), dp(10))
            } else {
                setPadding(dp(22), dp(12), dp(22), dp(12))
            }
        }
    }

    private fun roundedRect(
        fillHex: String,
        strokeHex: String,
        strokePx: Int,
        radiusPx: Int
    ): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx.toFloat()
            setColor(Color.parseColor(fillHex))
            if (strokePx > 0) {
                setStroke(strokePx, Color.parseColor(strokeHex))
            }
        }
    }

    private fun verticalParams(topDp: Int = 0, bottomDp: Int = 0): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(topDp)
            bottomMargin = dp(bottomDp)
        }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 100)
            }
        }
    }
}
