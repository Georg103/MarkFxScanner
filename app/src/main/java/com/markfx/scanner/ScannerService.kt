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
        root.addView(TextView(this).apply {
            text = "MARK FX SCANNER • DEMO"
            textSize = 16f
            setTextColor(Color.CYAN)
        })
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
        root.addView(Button(this).apply {
            text = "ЗАКРЫТЬ СКАНЕР"
            setOnClickListener { stopSelf() }
        })
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 20
            y = 180
        }
        panel = root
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
            override fun onStop() {
                stopSelf()
            }
        }
        projection?.registerCallback(callback, captureHandler)
        virtualDisplay = projection?.createVirtualDisplay(
            "MarkFxScreenCapture",
            width,
            height,
            metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            captureHandler
        )
        updateStatus("Захват включён • ждём кадры")
    }

    private fun analyzeFrame(image: Image) {
        val plane = image.planes.firstOrNull() ?: return
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val width = image.width
        val height = image.height
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)

        // Предварительная область графика: центральная часть экрана.
        // Это только грубый цветовой счётчик, не распознавание свечей и не торговый сигнал.
        val left = (width * 0.02f).toInt()
        val right = (width * 0.98f).toInt()
        val top = (height * 0.18f).toInt()
        val bottom = (height * 0.58f).toInt()
        var green = 0
        var red = 0
        var sampled = 0
        val stepX = (width / 180).coerceAtLeast(1)
        val stepY = (height / 180).coerceAtLeast(1)

        var y = top
        while (y < bottom) {
            var x = left
            while (x < right) {
                val index = y * rowStride + x * pixelStride
                if (index >= 0 && index + 2 < bytes.size) {
                    val r = bytes[index].toInt() and 0xff
                    val g = bytes[index + 1].toInt() and 0xff
                    val b = bytes[index + 2].toInt() and 0xff
                    if (g > 115 && g > r * 1.35 && g > b * 1.15) green++
                    if (r > 145 && r > g * 1.35 && r > b * 1.2) red++
                    sampled++
                }
                x += stepX
            }
            y += stepY
        }
        frameCount++
        val gPct = if (green + red > 0) green * 100 / (green + red) else 0
        val rPct = if (green + red > 0) red * 100 / (green + red) else 0
        updateStatus(
            "Кадров: $frameCount\n" +
            "Цветовые точки в области графика: зелёные $green ($gPct%), красные $red ($rPct%)\n" +
            "Это тест захвата, не BUY/SELL. Сигналы пока отключены."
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
