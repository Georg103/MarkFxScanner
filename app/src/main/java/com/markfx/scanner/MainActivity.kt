package com.markfx.scanner

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private val requestCapture = 4102

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 56, 40, 40)
        }
        layout.addView(TextView(this).apply {
            text = "MARK FX SCANNER • ANALYSIS TEST"
            textSize = 26f
        })
        layout.addView(TextView(this).apply {
            text = "Экспериментальный анализ графика по изображению: свечи, RSI 14, EMA 9/21 и MACD 12/26/9. Точность распознавания нужно проверить."
            textSize = 15f
            setPadding(0, 20, 0, 24)
        })
        layout.addView(Button(this).apply {
            text = "ЗАПУСТИТЬ СКАНЕР"
            setOnClickListener { prepareScanner() }
        })
        layout.addView(Button(this).apply {
            text = "ОСТАНОВИТЬ СКАНЕР"
            setOnClickListener { stopService(Intent(this@MainActivity, ScannerService::class.java)) }
        })
        setContentView(layout)
    }

    private fun prepareScanner() {
        if (!Settings.canDrawOverlays(this)) {
            startActivity(Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            ))
            return
        }
        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(manager.createScreenCaptureIntent(), requestCapture)
    }

    @Deprecated("Compatibility callback for this prototype")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == requestCapture && resultCode == RESULT_OK && data != null) {
            val serviceIntent = Intent(this, ScannerService::class.java).apply {
                putExtra(ScannerService.EXTRA_RESULT_CODE, resultCode)
                putExtra(ScannerService.EXTRA_RESULT_DATA, data)
            }
            startForegroundService(serviceIntent)
        }
    }
}
