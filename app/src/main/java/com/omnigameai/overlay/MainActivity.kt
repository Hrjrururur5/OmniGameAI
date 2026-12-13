package com.omnigameai.overlay

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var overlayStatusTv: TextView
    private lateinit var accessStatusTv: TextView
    private lateinit var serviceStatusTv: TextView
    private lateinit var providerSpinner: Spinner
    private lateinit var apiKeyEt: EditText
    private lateinit var modelEt: EditText
    private lateinit var customUrlEt: EditText
    private lateinit var missionEt: EditText
    private lateinit var intervalEt: EditText
    private lateinit var autoPopupCb: CheckBox
    private lateinit var autoTapCb: CheckBox
    private lateinit var watchedSummaryTv: TextView

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK && res.data != null) {
            saveFields()
            val svc = Intent(this, OverlayService::class.java).apply {
                action = OverlayService.ACTION_START
                putExtra(OverlayService.EXTRA_RESULT_CODE, res.resultCode)
                putExtra(OverlayService.EXTRA_RESULT_DATA, res.data)
            }
            ContextCompat.startForegroundService(this, svc)
            Toast.makeText(this, "OmniGame AI started! Open any watched game.", Toast.LENGTH_LONG).show()
            refreshStatuses()
        } else {
            Toast.makeText(this, "Screen capture permission denied.", Toast.LENGTH_SHORT).show()
        }
    }

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        setContentView(buildUi())
        loadFields()
    }

    override fun onResume() {
        super.onResume()
        refreshStatuses()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#131C31"))
            cornerRadius = dp(16).toFloat()
            setStroke(dp(1), Color.parseColor("#1E293B"))
        }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(14) }
    }

    private fun label(text: String, sizeSp: Float = 13f, hex: String = "#94A3B8"): TextView =
        TextView(this).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(Color.parseColor(hex))
            setPadding(0, dp(6), 0, dp(2))
        }

    private fun input(hintText: String, password: Boolean = false): EditText =
        EditText(this).apply {
            hint = hintText
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0B1120"))
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), Color.parseColor("#334155"))
            }
            if (password) {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4); bottomMargin = dp(6) }
        }

    private fun button(text: String, bgHex: String, onClick: () -> Unit): Button =
        Button(this).apply {
            this.text = text
            isAllCaps = false
            textSize = 14f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = dp(12).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(46)
            ).apply { topMargin = dp(8) }
            setOnClickListener { onClick() }
        }

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(28))
            setBackgroundColor(Color.parseColor("#0B1120"))
        }

        // Header
        root.addView(label("OmniGame AI Overlay", 24f, "#38BDF8"))
        root.addView(label("No-ADB floating AI menu that auto-pops up when you open your games. Supports Gemini, OpenRouter, OpenAI, Groq, Claude & Custom APIs.", 13f, "#CBD5E1"))

        // Card 1: Permissions & Launch
        val permCard = card()
        permCard.addView(label("1. Permissions & Start (Zero ADB)", 16f, "#F8FAFC"))
        overlayStatusTv = label("Overlay permission: checking...")
        accessStatusTv = label("Accessibility service: checking...")
        serviceStatusTv = label("Floating service: stopped")
        permCard.addView(overlayStatusTv)
        permCard.addView(accessStatusTv)
        permCard.addView(serviceStatusTv)

        permCard.addView(button("Grant Display Over Other Apps", "#1E293B") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })
        permCard.addView(button("Enable Accessibility (Auto-Popup + Taps)", "#1E293B") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        permCard.addView(button("🚀 Start Floating AI Overlay", "#0284C7") {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Grant 'Display over other apps' first!", Toast.LENGTH_SHORT).show()
                return@button
            }
            saveFields()
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projectionLauncher.launch(mpm.createScreenCaptureIntent())
        })
        permCard.addView(button("⏹ Stop Floating AI Overlay", "#7F1D1D") {
            startService(Intent(this, OverlayService::class.java).apply { action = OverlayService.ACTION_STOP })
            refreshStatuses()
        })
        root.addView(permCard)

        // Card 2: Universal API Provider
        val apiCard = card()
        apiCard.addView(label("2. Universal AI API Provider", 16f, "#F8FAFC"))
        apiCard.addView(label("Provider"))

        providerSpinner = Spinner(this).apply {
            val names = AiProvider.entries.map { it.displayName }
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, names)
            setBackgroundColor(Color.parseColor("#1E293B"))
        }
        providerSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                val p = AiProvider.entries[pos]
                customUrlEt.visibility = if (p == AiProvider.CUSTOM) View.VISIBLE else View.GONE
                if (Prefs.getProvider(this@MainActivity) != p) {
                    Prefs.setProvider(this@MainActivity, p)
                    modelEt.setText(p.defaultModel)
                    customUrlEt.setText(p.defaultUrl)
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        apiCard.addView(providerSpinner)

        apiCard.addView(label("API Key"))
        apiKeyEt = input("Paste API key (Gemini / OpenRouter / OpenAI / Groq / Claude)", password = true)
        apiCard.addView(apiKeyEt)

        apiCard.addView(label("Vision Model ID"))
        modelEt = input("e.g. gemini-2.5-flash or google/gemini-2.5-flash")
        apiCard.addView(modelEt)

        customUrlEt = input("Custom OpenAI-compatible URL (e.g. http://127.0.0.1:11434/v1/chat/completions)")
        apiCard.addView(customUrlEt)
        root.addView(apiCard)

        // Card 3: Watched Games & Behavior
        val gameCard = card()
        gameCard.addView(label("3. Auto-Popup Games & AI Behavior", 16f, "#F8FAFC"))

        autoPopupCb = CheckBox(this).apply {
            text = "Auto-popup menu only when a watched game opens"
            setTextColor(Color.WHITE)
        }
        autoTapCb = CheckBox(this).apply {
            text = "Enable Auto-Tap control (uncheck for Advise-Only HUD)"
            setTextColor(Color.WHITE)
        }
        gameCard.addView(autoPopupCb)
        gameCard.addView(autoTapCb)

        watchedSummaryTv = label("Watched games: ...")
        gameCard.addView(watchedSummaryTv)
        gameCard.addView(button("🎮 Pick Watched Games (Chess, SFS, WorldBox, TABS...)", "#4F46E5") {
            showGamePickerDialog()
        })

        gameCard.addView(label("Universal Game Goal / Mission Prompt"))
        missionEt = input("e.g. Beat the TABS level on minimum gold / Fly SFS rocket to orbit")
        gameCard.addView(missionEt)

        gameCard.addView(label("Auto-Loop Turn Interval (ms)"))
        intervalEt = input("2500").apply { inputType = InputType.TYPE_CLASS_NUMBER }
        gameCard.addView(intervalEt)

        gameCard.addView(button("💾 Save Settings", "#0F766E") {
            saveFields()
            Toast.makeText(this, "Settings saved!", Toast.LENGTH_SHORT).show()
        })
        root.addView(gameCard)

        return ScrollView(this).apply { addView(root) }
    }

    private fun loadFields() {
        val prov = Prefs.getProvider(this)
        providerSpinner.setSelection(AiProvider.entries.indexOf(prov))
        apiKeyEt.setText(Prefs.getApiKey(this))
        modelEt.setText(Prefs.getModel(this))
        customUrlEt.setText(Prefs.getCustomUrl(this))
        customUrlEt.visibility = if (prov == AiProvider.CUSTOM) View.VISIBLE else View.GONE
        autoPopupCb.isChecked = Prefs.isAutoPopupEnabled(this)
        autoTapCb.isChecked = Prefs.isAutoTap(this)
        missionEt.setText(Prefs.getMissionPrompt(this))
        intervalEt.setText(Prefs.getIntervalMs(this).toString())
        refreshWatchedSummary()
    }

    private fun saveFields() {
        val prov = AiProvider.entries[providerSpinner.selectedItemPosition]
        Prefs.setProvider(this, prov)
        Prefs.setApiKey(this, apiKeyEt.text.toString())
        Prefs.setModel(this, modelEt.text.toString())
        Prefs.setCustomUrl(this, customUrlEt.text.toString())
        Prefs.setAutoPopupEnabled(this, autoPopupCb.isChecked)
        Prefs.setAutoTap(this, autoTapCb.isChecked)
        Prefs.setMissionPrompt(this, missionEt.text.toString())
        Prefs.setIntervalMs(this, intervalEt.text.toString().toLongOrNull() ?: 2500L)
    }

    private fun refreshStatuses() {
        val hasOverlay = Settings.canDrawOverlays(this)
        val hasAccess = GameAccessibilityService.isConnected()
        val running = OverlayService.isRunning()

        overlayStatusTv.text = if (hasOverlay) "✅ Display over other apps: GRANTED" else "❌ Display over other apps: NOT GRANTED"
        overlayStatusTv.setTextColor(Color.parseColor(if (hasOverlay) "#4ADE80" else "#F87171"))

        accessStatusTv.text = if (hasAccess) "✅ Accessibility service: ACTIVE" else "⚠️ Accessibility service: OFF (needed for auto-popup & auto-tap)"
        accessStatusTv.setTextColor(Color.parseColor(if (hasAccess) "#4ADE80" else "#FBBF24"))

        serviceStatusTv.text = if (running) "🟢 Floating AI Service: RUNNING" else "⚪ Floating AI Service: STOPPED"
        serviceStatusTv.setTextColor(Color.parseColor(if (running) "#38BDF8" else "#94A3B8"))
        refreshWatchedSummary()
    }

    private fun refreshWatchedSummary() {
        val pkgs = Prefs.getWatchedGames(this)
        watchedSummaryTv.text = "Watched games (${pkgs.size}): ${pkgs.take(4).joinToString(", ")}${if (pkgs.size > 4) "…" else ""}"
    }

    private fun showGamePickerDialog() {
        val mainIntent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(mainIntent, 0)
            .map { Pair(it.loadLabel(packageManager).toString(), it.activityInfo.packageName) }
            .distinctBy { it.second }
            .filter { it.second != packageName }
            .sortedBy { it.first.lowercase() }

        val current = Prefs.getWatchedGames(this).toMutableSet()
        val labels = apps.map { "${it.first} (${it.second})" }.toTypedArray()
        val checked = BooleanArray(apps.size) { i -> apps[i].second in current }

        AlertDialog.Builder(this)
            .setTitle("Select Games for Auto-Popup Menu")
            .setMultiChoiceItems(labels, checked) { _, idx, isChecked ->
                val pkg = apps[idx].second
                if (isChecked) current.add(pkg) else current.remove(pkg)
            }
            .setPositiveButton("Save") { _, _ ->
                Prefs.setWatchedGames(this, current)
                refreshWatchedSummary()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
