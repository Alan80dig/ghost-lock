package com.flicklock.app

import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.viewpager2.widget.ViewPager2

class OnboardingActivity : AppCompatActivity() {

    private lateinit var viewPager: ViewPager2
    private lateinit var btnNext: Button
    private lateinit var btnCancel: Button
    private lateinit var btnBattery: Button
    private lateinit var btnAccessibility: Button
    private lateinit var tvAndroid13Hint: TextView

    private lateinit var adapter: OnboardingAdapter

    private val onboardingPrefs by lazy {
        getSharedPreferences("onboarding_prefs", Context.MODE_PRIVATE)
    }

    private val TOTAL_PAGES = 4

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val hasOnboarded = onboardingPrefs.getBoolean("has_onboarded", false)
        if (hasOnboarded && isAccessibilityEnabled() && isBatteryOptimizationIgnored()) {
            startMainFlow()
            return
        }

        setContentView(R.layout.activity_onboarding)

        viewPager = findViewById(R.id.viewPager)
        btnNext = findViewById(R.id.btnNext)
        btnCancel = findViewById(R.id.btnCancel)
        btnBattery = findViewById(R.id.btnBattery)
        btnAccessibility = findViewById(R.id.btnAccessibility)
        tvAndroid13Hint = findViewById(R.id.tvAndroid13Hint)

        adapter = OnboardingAdapter()
        viewPager.adapter = adapter

        tvAndroid13Hint.visibility = View.GONE

        viewPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                when (position) {
                    0 -> {
                        btnCancel.visibility = View.VISIBLE
                        btnCancel.text = "ОТМЕНА"
                        btnBattery.visibility = View.GONE
                        btnAccessibility.visibility = View.GONE
                        tvAndroid13Hint.visibility = View.GONE
                        btnNext.text = "ДАЛЕЕ"
                    }
                    1 -> {
                        btnCancel.visibility = View.VISIBLE
                        btnCancel.text = "НАЗАД"
                        btnBattery.visibility = View.VISIBLE
                        btnAccessibility.visibility = View.GONE
                        tvAndroid13Hint.visibility = View.GONE
                        btnNext.text = "ДАЛЕЕ"
                    }
                    2 -> {
                        btnCancel.visibility = View.VISIBLE
                        btnCancel.text = "НАЗАД"
                        btnBattery.visibility = View.GONE
                        btnAccessibility.visibility = View.VISIBLE
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            tvAndroid13Hint.visibility = View.VISIBLE
                        }
                        btnNext.text = "ДАЛЕЕ"
                    }
                    3 -> {
                        btnCancel.visibility = View.GONE
                        btnBattery.visibility = View.GONE
                        btnAccessibility.visibility = View.GONE
                        tvAndroid13Hint.visibility = View.GONE
                        btnNext.text = "ОТКРЫТЬ НАСТРОЙКИ"
                    }
                }
            }
        })

        // ===== ДАЛЕЕ / ОТКРЫТЬ НАСТРОЙКИ =====
        btnNext.setOnClickListener {
            val current = viewPager.currentItem
            if (current < TOTAL_PAGES - 1) {
                viewPager.currentItem = current + 1
            } else {
                if (isBatteryOptimizationIgnored() && isAccessibilityEnabled()) {
                    onboardingPrefs.edit().putBoolean("has_onboarded", true).apply()
                    startMainFlow()
                } else {
                    showMissingPermissionsDialog()
                }
            }
        }

        // ===== ОТМЕНА / НАЗАД =====
        btnCancel.setOnClickListener {
            when (viewPager.currentItem) {
                0 -> showExitDialog()
                1, 2 -> viewPager.currentItem -= 1
            }
        }

        // ===== Батарея =====
        btnBattery.setOnClickListener {
            SafeIntents.openBatterySettings(this)
        }

        // ===== Служба специальных возможностей =====
        btnAccessibility.setOnClickListener {
            SafeIntents.openAccessibilitySettings(this)
        }
    }

    private fun showExitDialog() {
        AlertDialog.Builder(this)
            .setTitle("Выйти?")
            .setMessage("Приложение не будет настроено. Вы сможете вернуться и настроить его позже.")
            .setPositiveButton("Выйти") { _, _ ->
                LockService.stop(this)
                finishAffinity()
            }
            .setNegativeButton("Остаться", null)
            .show()
    }

    private fun showMissingPermissionsDialog() {
        val missing = buildString {
            if (!isBatteryOptimizationIgnored()) append("• Настройка батареи\n")
            if (!isAccessibilityEnabled()) append("• Служба специальных возможностей\n")
        }

        AlertDialog.Builder(this)
            .setTitle("Нужны разрешения")
            .setMessage("Выдайте следующие разрешения:\n\n$missing")
            .setPositiveButton("OK", null)
            .show()
    }

    override fun onResume() {
        super.onResume()
        updatePermissionsState()
    }

    private fun updatePermissionsState() {
        val isBatteryOk = isBatteryOptimizationIgnored()
        val isAccessibilityOk = isAccessibilityEnabled()

        btnBattery.isEnabled = !isBatteryOk
        btnAccessibility.isEnabled = !isAccessibilityOk

        btnBattery.text = if (isBatteryOk) "✅ Батарея настроена" else "Настроить батарею"
        btnAccessibility.text = if (isAccessibilityOk) "✅ Служба включена" else "Включить службу"
    }

    private fun isAccessibilityEnabled(): Boolean {
        return try {
            val enabledServices = Settings.Secure.getString(
                contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false

            val target = ComponentName(this, GhostAccessibilityService::class.java)
            val splitter = TextUtils.SimpleStringSplitter(':')
            splitter.setString(enabledServices)

            while (splitter.hasNext()) {
                val component = ComponentName.unflattenFromString(splitter.next())
                if (component == target) return true
            }
            false
        } catch (e: Exception) {
            FlickLog.e({ "isAccessibilityEnabled failed" }, e)
            false
        }
    }

    private fun isBatteryOptimizationIgnored(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            pm.isIgnoringBatteryOptimizations(packageName)
        } else true
    }

    private fun startMainFlow() {
        LockService.stoppedByUser = false
        LockService.startIfPermitted(this)
        startActivity(Intent(this, SettingsActivity::class.java))
        finish()
    }
}