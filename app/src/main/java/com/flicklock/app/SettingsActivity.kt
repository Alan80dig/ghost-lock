package com.flicklock.app

import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.switchmaterial.SwitchMaterial

class SettingsActivity : AppCompatActivity() {

    private lateinit var switchService: SwitchMaterial
    private lateinit var switchBattery: SwitchMaterial
    private lateinit var tvStatus: TextView
    private lateinit var seekFlipSensitivity: SeekBar
    private lateinit var tvFlipSensitivity: TextView
    private lateinit var btnDone: Button

    private val prefs by lazy {
        getSharedPreferences("ghost_prefs", Context.MODE_PRIVATE)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        switchService = findViewById(R.id.switchService)
        switchBattery = findViewById(R.id.switchBattery)
        tvStatus = findViewById(R.id.tvStatus)
        seekFlipSensitivity = findViewById(R.id.seekFlipSensitivity)
        tvFlipSensitivity = findViewById(R.id.tvFlipSensitivity)
        btnDone = findViewById(R.id.btnDone)

        setupUI()
    }

    private fun setupUI() {
        // 1. Переключатель защиты
        val isServiceEnabled = prefs.getBoolean("service_enabled", true)
        switchService.isChecked = isServiceEnabled
        switchService.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean("service_enabled", isChecked).apply()
            if (isChecked) {
                LockService.stoppedByUser = false
                LockService.startIfPermitted(this)
            } else {
                LockService.stoppedByUser = true
                LockService.stop(this)
            }
            updateUI()
        }

        // 2. Переключатель батареи (упрощенный, без рекурсии)
        switchBattery.setOnCheckedChangeListener { _, _ ->
            SafeIntents.openBatterySettings(this)
        }

        // 3. Ползунок чувствительности
        if (!prefs.getBoolean("migrated_twist_v2", false)) {
            prefs.edit()
                .putInt("sensitivity_twist", 50)
                .putBoolean("migrated_twist_v2", true)
                .apply()
        }

        val twistSensitivity = prefs.getInt("sensitivity_twist", 50)
        seekFlipSensitivity.progress = twistSensitivity
        tvFlipSensitivity.text = "Чувствительность: $twistSensitivity"

        seekFlipSensitivity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                tvFlipSensitivity.text = "Чувствительность: $progress"
                prefs.edit().putInt("sensitivity_twist", progress).apply()
                LockService.getInstance()?.updateTwistSensitivity(progress)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        // 4. Кнопка "Готово"
        btnDone.setOnClickListener {
            LockService.stoppedByUser = false
            LockService.startIfPermitted(this)
            finish()
        }

        updateUI()
    }

    private fun isIgnoringBattery(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isIgnoringBatteryOptimizations(packageName) ?: false
        } else true
    }

    private fun updateUI() {
        val batteryOptimized = isIgnoringBattery()
        val serviceEnabled = prefs.getBoolean("service_enabled", true)

        tvStatus.text = buildString {
            append("Фон: ${if (batteryOptimized) "✅" else "⚠️"}\n")
            append("Защита: ${if (serviceEnabled) "🟢 Активна" else "🔴 Отключена"}")
        }

        switchBattery.setOnCheckedChangeListener(null)
        switchBattery.isChecked = batteryOptimized
        switchBattery.setOnCheckedChangeListener { _, _ ->
            SafeIntents.openBatterySettings(this)
        }
    }

    override fun onResume() {
        super.onResume()
        updateUI()
    }
}