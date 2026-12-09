package com.example.catgatekeeper

import android.Manifest
import android.app.Activity
import android.app.AppOpsManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import android.text.InputType
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var limitInput: EditText
    private lateinit var breakInput: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("cg", MODE_PRIVATE)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 96, 48, 48)
        }
        fun label(t: String) = TextView(this).apply { text = t; textSize = 16f; setPadding(0, 32, 0, 0) }
        fun button(t: String, onClick: () -> Unit) = Button(this).apply {
            text = t; setOnClickListener { onClick() }
        }
        fun number(value: Int) = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(value.toString())
        }

        root.addView(TextView(this).apply { text = "🐱 Cat Gatekeeper для YouTube"; textSize = 22f })
        root.addView(label("Лимит просмотра YouTube (минут)"))
        limitInput = number(prefs.getInt("limitMin", 20)).also { root.addView(it) }
        root.addView(label("Длительность перерыва (секунд)"))
        breakInput = number(prefs.getInt("breakSec", 60)).also { root.addView(it) }

        root.addView(button("1. Доступ к статистике использования") {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        })
        root.addView(button("2. Разрешить показ поверх других окон") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })
        root.addView(button("Запустить") { start(prefs) })
        root.addView(button("Остановить") {
            stopService(Intent(this, WatchService::class.java)); refresh()
        })
        status = TextView(this).apply { setPadding(0, 32, 0, 0) }
        root.addView(status, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        setContentView(root)

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    override fun onResume() { super.onResume(); refresh() }

    private fun start(prefs: android.content.SharedPreferences) {
        if (!hasUsageAccess() || !Settings.canDrawOverlays(this)) { refresh(); return }
        prefs.edit()
            .putInt("limitMin", limitInput.text.toString().toIntOrNull()?.coerceAtLeast(1) ?: 20)
            .putInt("breakSec", breakInput.text.toString().toIntOrNull()?.coerceAtLeast(5) ?: 60)
            .apply()
        startForegroundService(Intent(this, WatchService::class.java))
        refresh()
    }

    private fun hasUsageAccess(): Boolean {
        val ops = getSystemService(APP_OPS_SERVICE) as AppOpsManager
        val mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun refresh() {
        status.text = buildString {
            append(if (hasUsageAccess()) "✅ Доступ к статистике\n" else "❌ Нет доступа к статистике\n")
            append(if (Settings.canDrawOverlays(this@MainActivity)) "✅ Показ поверх окон\n" else "❌ Нет разрешения на показ поверх окон\n")
            append(if (WatchService.running) "▶️ Сервис работает" else "⏹ Сервис остановлен")
        }
    }
}
