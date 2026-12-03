package com.markfx.scanner

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class ScannerService : Service() {
    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL_ID = "markfx_capture"
        private const val NOTIFICATION_ID = 101
    }

    private var windowManager: WindowManager? = null
    private var panel: LinearLayout? = null
    private var statusText: TextView? = null
    private var projection: MediaProjection? = null
    private var imageReader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private var frameCount = 0

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        @Suppress("DEPRECATION")
        val data = intent?.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
        if (data == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = manager.getMediaProjection(resultCode, data)
        showOverlay()
        startCapture()
        return START_NOT_STICKY
    }

    private fun showOverlay() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 18, 24, 18)
            setBackgroundColor(Color.rgb(13, 25, 34))
        }
        val dragHandle = TextView(this).apply {
            text = "☰ MARK FX SCANNER • ПЕРЕМЕСТИТЬ"
            textSize = 16f
            setTextColor(Color.CYAN)
            setPadding(12, 12, 12, 12)
            setBackgroundColor(Color.rgb(28, 55, 68))
            minWidth = 280
        }
        root.addView(Button(this).apply {
            text = "✕ ЗАКРЫТЬ СКАНЕР"
            setOnClickListener {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        })
        root.addView(dragHandle)
        root.addView(TextView(this).apply {
            text = "ЗАХВАТ ЭКРАНА: ЗАПУСК..."
            textSize = 13f
            setTextColor(Color.WHITE)
            setPadding(0, 14, 0, 8)
        })
        statusText = TextView(this).apply {
            text = "Ожидаем первый кадр экрана"
            textSize = 12f
            setTextColor(Color.YELLOW)
            setPadding(0, 0, 0, 12)
        }
        root.addView(statusText)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            x = 0
            y = 100
        }
        panel = root
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        dragHandle.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = (startX + (event.rawX - downRawX).toInt()).coerceAtLeast(0)
                    params.y = (startY + (event.rawY - downRawY).toInt()).coerceAtLeast(0)
                    runCatching { windowManager?.updateViewLayout(root, params) }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> true
                else -> false
            }
        }
        windowManager?.addView(root, params)
    }

    private fun startCapture() {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager?.defaultDisplay?.getRealMetrics(metrics)
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        if (width <= 0 || height <= 0) {
            updateStatus("Не удалось определить размер экрана")
            stopSelf()
            return
        }
        captureThread = HandlerThread("MarkFxFrameReader").also { it.start() }
        captureHandler = Handler(captureThread!!.looper)
        imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        imageReader?.setOnImageAvailableListener({ reader ->
            val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                analyzeFrame(image)
            } finally {
                image.close()
            }
        }, captureHandler)
        val callback = object : MediaProjection.Callback() {
            override fun onStop() { stopSelf() }
        }
        projection?.registerCallback(callback, captureHandler)
        virtualDisplay = projection?.createVirtualDisplay(
            "MarkFxScreenCapture", width, height, metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface, null, captureHandler
        )
        updateStatus("Захват включён • ждём кадры")
    }

    private fun analyzeFrame(image: Image) {
        val plane = image.planes.firstOrNull() ?: return
        val buffer = plane.buffer
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)
        frameCount++

        val vision = CandleVision.analyze(bytes, image.width, image.height, plane.rowStride, plane.pixelStride)
        val enoughCandles = vision.closes.size >= 35 && !vision.confidence.startsWith("недостаточно")

        // Индикаторы пока считаются по координатам пикселей, а не по рыночным ценам.
        // Поэтому запрещаем вывод направления, пока распознавание свечей не подтверждено.
        val analysis = if (enoughCandles) TechnicalAnalysis.analyze(vision.closes) else null
        val indicatorText = if (analysis == null) {
            "АНАЛИЗ НЕ ГОТОВ: найдено свечей ${vision.closes.size}, нужно минимум 35"
        } else {
            "RSI 14: %.1f | EMA 9: %.1f | EMA 21: %.1f\\n".format(
                analysis.rsi14, analysis.ema9, analysis.ema21
            ) +
            "MACD: %.2f | Signal: %.2f | Hist: %.2f\\n".format(
                analysis.macd, analysis.macdSignal, analysis.macdHistogram
            ) +
            "ИНДИКАТОРЫ ПО ПИКСЕЛЯМ: направление не выдаётся до проверки цен."
        }

        updateStatus(
            "Кадров: $frameCount\\n" +
            "Таймфрейм графика: 10 секунд • 35 свечей = около 5 мин 50 сек\\n" +
            "Распознано свечных групп: ${vision.closes.size} (зелёных ${vision.greenBars}, красных ${vision.redBars})\\n" +
            "${vision.lastDirection}\\n" +
            "Качество: ${vision.confidence}\\n" +
            indicatorText + "\\n" +
            "ЗАЩИТА: торговое направление отключено до точного распознавания свечей."
        )
    }

    private fun updateStatus(message: String) {
        statusText?.post { statusText?.text = message }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Mark FX screen capture", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder.setContentTitle("Mark FX Scanner")
            .setContentText("Сессия захвата экрана активна")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .build()
    }

    override fun onDestroy() {
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        captureThread?.quitSafely()
        captureThread = null
        captureHandler = null
        panel?.let { view -> runCatching { windowManager?.removeView(view) } }
        panel = null
        projection?.stop()
        projection = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
