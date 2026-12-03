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
    @Volatile private var priceScaleText = "ожидаем чтение ценовой шкалы"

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
        root.addView(TextView(this).apply {
            text = "СОСТОЯНИЕ СКАНЕРА"
            textSize = 12f
            setTextColor(Color.rgb(130, 190, 205))
            setPadding(0, 14, 0, 4)
        })
        statusText = TextView(this).apply {
            text = "СИГНАЛ: НЕТ ДАННЫХ\nОжидаем первый кадр экрана"
            textSize = 14f
            setTextColor(Color.WHITE)
            setPadding(12, 12, 12, 14)
            setBackgroundColor(Color.rgb(22, 43, 53))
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

        // UI обновляем реже, чтобы не перегружать главный поток на каждом кадре.
        if (frameCount % 8 != 0) return

        val vision = CandleVision.analyze(bytes, image.width, image.height, plane.rowStride, plane.pixelStride)
        if (frameCount % 40 == 0) {
            PriceScaleReader.read(bytes, image.width, image.height, plane.rowStride, plane.pixelStride) { text ->
                priceScaleText = text
                updateStatus(
                    "СИГНАЛ: НЕТ ДАННЫХ\\n" +
                    "Свечей-кандидатов: ${vision.closes.size}\\n" +
                    "Цены справа (OCR): $priceScaleText\\n" +
                    "BUY / SELL: ОТКЛЮЧЕНЫ"
                )
            }
        }
        updateStatus(
            "СИГНАЛ: НЕТ ДАННЫХ\n" +
            "Причина: цены свечей пока не распознаны\n" +
            "━━━━━━━━━━━━━━━━━━\n" +
            "РАСПОЗНАВАНИЕ\n" +
            "Свечей-кандидатов: ${vision.closes.size}\n" +
            "Зелёных: ${vision.greenBars}  |  Красных: ${vision.redBars}\n" +
            "Последняя: ${vision.lastDirection}\n" +
            "Качество: ${vision.confidence}\n" +
            "━━━━━━━━━━━━━━━━━━\n" +
            "ГРАФИК: 10 сек / свеча\n" +
            "RSI / EMA / MACD: не считаны\n" +
            "BUY / SELL: ОТКЛЮЧЕНЫ"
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
