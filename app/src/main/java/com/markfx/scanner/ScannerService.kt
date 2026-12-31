package com.markfx.scanner

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.AlertDialog
import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.Rect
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
import android.os.Looper
import android.os.SystemClock
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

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
    private var detailText: TextView? = null
    private var explanationTextView: TextView? = null
    private var explanationScrollView: ScrollView? = null
    private var journalScrollView: ScrollView? = null
    private var journalSummaryText: TextView? = null
    private var detailsScrollView: ScrollView? = null
    private var chartProfileButton: Button? = null
    @Volatile private var activeChartProfile = "По умолчанию — S10"
    @Volatile private var detectedAsset = ""
    @Volatile private var activeChartTimeframe = "S10"
    @Volatile private var autoProfileDetectionEnabled = true
    @Volatile private var assetOcrRunning = false
    @Volatile private var profileGeneration = 0L
    private var lastAssetCandidate = ""
    private var stableAssetReads = 0
    private var captureText: TextView? = null
    private var detailsExpanded = false
    private var projection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var imageReader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private var externalQuoteExecutor: ScheduledExecutorService? = null
    @Volatile private var externalQuote: ExternalQuoteClient.Quote? = null
    @Volatile private var externalQuoteStatus = "ожидаем распознавание обычной валютной пары"
    private var frameCount = 0
    // Lightweight timing diagnostics for the capture hot path; measurements do not affect signals.
    @Volatile private var lastFrameAnalysisMs = 0L
    @Volatile private var lastVisionAnalysisMs = 0L
    @Volatile private var lastOhlcAnalysisMs = 0L
    @Volatile private var maxFrameAnalysisMs = 0L
    @Volatile private var slowFrameAnalysisCount = 0L
    // Reused on the single capture thread: avoids allocating a full-screen
    // RGBA byte array for every analyzed frame (often several MB per frame).
    private var frameBuffer = ByteArray(0)
    private var lastStatusUiFrame = 0
    private var lastDetailsUiFrame = 0
    private var lastCaptureUiFrame = 0
    @Volatile private var lastFrameElapsedRealtime = 0L
    @Volatile private var lastCaptureError = ""
    private val mainHandler = Handler(Looper.getMainLooper())
    private val captureWatchdog = object : Runnable {
        override fun run() {
            val lastFrame = lastFrameElapsedRealtime
            if (projection != null && lastFrame > 0L) {
                val age = SystemClock.elapsedRealtime() - lastFrame
                if (age > 5_000L) updateCapture("ЗАХВАТ ЗАСТОПОРИЛСЯ • нет кадров ${age / 1000} сек")
            }
            if (projection != null) mainHandler.postDelayed(this, 2_000L)
        }
    }
    private val ohlcHistory = OhlcHistory(requiredStableFrames = 3)
    private var candleCloseHistory = CandleCloseHistory(capacity = 200)
    private var closedCandleHistory = ClosedCandleHistory(capacity = 200, requiredStableFrames = 3)
    private val candleLifecycleGuard = CandleLifecycleGuard(requiredStableFrames = 3)
    private val marketTrainingDataset = MarketTrainingDataset(capacity = 1000)
    @Volatile private var lastLifecycleDecision = "ожидаем проверку lifecycle"
    @Volatile private var latestStableSnapshot = CandleCloseSnapshotSelector.Snapshot(null, 0, -1, false, -1, "S10")
    // Candidate captured while the timer is still in the final seconds of the old candle.
    // Never substitute a newly forming candle captured after rollover.
    @Volatile private var pendingFinalCloseSnapshot: CandleCloseSnapshotSelector.Snapshot? = null

    // Согласование нескольких последовательных кадров отсекает разовые цветовые всплески.
    private var previousFrameSignature: FrameSignature? = null
    private var stableFrameCount = 0
    private data class FrameSignature(val candidates: Int, val green: Int, val red: Int, val trend: String)
    @Volatile private var priceScaleText = "ожидаем чтение ценовой шкалы"
    @Volatile private var priceScaleLevels: List<PriceScaleReader.PriceLevel> = emptyList()
    @Volatile private var priceScaleReadFrame = -1
    private val priceScaleStability = PriceScaleStabilityTracker()
    @Volatile private var lastDetailsText = "Детали появятся после анализа кадра"
    @Volatile private var lastRenderedDetails = ""
    @Volatile private var priceOcrRunning = false
    @Volatile private var candleTimerText = "таймер ещё не распознан"
    @Volatile private var candleTimerRunning = false
    private val candleBoundaryTracker = CandleBoundaryTracker()
    private fun journalPreferences() = getSharedPreferences("signal_journal_${profileStorageKey(activeChartProfile)}", MODE_PRIVATE)
    private fun manualTradePreferences() = getSharedPreferences("manual_trade_journal_${profileStorageKey(activeChartProfile)}", MODE_PRIVATE)
    private val chartProfileSettings by lazy { getSharedPreferences("chart_profile_settings", MODE_PRIVATE) }
    private val signalJournal = mutableListOf<SignalJournal.Entry>()
    private val manualTradeJournal = mutableListOf<ManualTradeJournal.Entry>()
    private val signalOutcomeAudit = SignalOutcomeAudit(capacity = 500)
    @Volatile private var candleBoundaryCount = 0
    @Volatile private var rejectedCloseCount = 0
    @Volatile private var lastCloseDecision = "ожидаем первое закрытие"
    @Volatile private var cachedClosedSignalReport: SignalExplanation.Report? = null
    @Volatile private var cachedClosedSignalState: SignalPresentation.State? = null
    // Rebuild expensive diagnostics only when the visual evidence actually changes.
    @Volatile private var lastVisualEvidenceKey: String? = null

    /** Старую сохранённую историю нельзя считать свежим входом после запуска/смены графика. */
    private fun invalidateSignalUntilFreshClose(reason: String) {
        val report = SignalExplanation.Report(
            "НЕТ СИГНАЛА — ожидаем новое подтверждённое закрытие",
            listOf(reason),
            listOf("Сигнал по сохранённой истории не продлевается после перезапуска или смены профиля"),
            false
        )
        cachedClosedSignalReport = report
        cachedClosedSignalState = SignalPresentation.create(
            report,
            hasValidatedCloseHistory = closedCandleHistory.closes().size >= 35,
            boundaryId = candleBoundaryCount.toLong(),
            sourceFrame = frameCount,
            currentFrame = frameCount,
            sourceElapsedRealtimeMs = SystemClock.elapsedRealtime(),
            currentElapsedRealtimeMs = SystemClock.elapsedRealtime()
        )
        lastVisualEvidenceKey = null
        updateSignalExplanation(report)
    }

    /** Пересчёт сигнала только после подтверждённого закрытия. */
    private fun refreshClosedSignalSnapshot() {
        val entries = closedCandleHistory.analysisSnapshot()
        val closes = entries.map { it.candle.close }
        val regime = MarketRegimeAnalyzer.analyze(entries)
        val report = SignalExplanation.from(
            TechnicalAnalysis.analyze(closes),
            hasValidatedCloseHistory = closes.size >= 35,
            regime = regime,
            candleEntries = entries,
            session = MarketSessionAnalyzer.analyze()
        )
        val state = SignalPresentation.create(
            report,
            hasValidatedCloseHistory = closes.size >= 35,
            boundaryId = candleBoundaryCount.toLong(),
            sourceFrame = frameCount,
            currentFrame = frameCount,
            sourceElapsedRealtimeMs = SystemClock.elapsedRealtime(),
            currentElapsedRealtimeMs = SystemClock.elapsedRealtime()
        )
        cachedClosedSignalReport = report
        cachedClosedSignalState = state
        lastVisualEvidenceKey = null
        updateSignalExplanation(report)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        // A second permission result can reach an already-running Service.
        // Do not replace its projection/thread/reader and leak the previous capture pipeline.
        if (projection != null) {
            updateCapture("Сканер уже активен • повторный запуск пропущен")
            return START_NOT_STICKY
        }
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        @Suppress("DEPRECATION")
        val data = intent?.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
        if (data == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = manager.getMediaProjection(resultCode, data)
        activeChartProfile = chartProfileSettings.getString("active_profile", "По умолчанию — S10") ?: "По умолчанию — S10"
        autoProfileDetectionEnabled = chartProfileSettings.getBoolean("auto_profile_detection", true)
        loadSignalJournal()
        loadManualTradeJournal()
        loadSignalOutcomeAudit()
        loadClosedCandleHistory()
        loadMarketTrainingDataset()
        invalidateSignalUntilFreshClose("Сканер запущен: ожидаем первое новое закрытие этой сессии")
        showOverlay()
        startExternalQuoteMonitor()
        startCapture()
        return START_NOT_STICKY
    }

    /**
     * Внешняя котировка используется только как независимый справочный источник.
     * Для OTC и нераспознанных инструментов запросы не выполняются.
     * Она не участвует в расчёте BUY/SELL.
     */
    private fun startExternalQuoteMonitor() {
        if (externalQuoteExecutor != null) return
        externalQuoteExecutor = Executors.newSingleThreadScheduledExecutor()
        externalQuoteExecutor?.scheduleWithFixedDelay({
            val asset = detectedAsset.trim().uppercase(Locale.ROOT)
            if (asset.isBlank()) {
                externalQuoteStatus = "ожидаем распознавание актива"
                externalQuote = null
                return@scheduleWithFixedDelay
            }
            if (asset.endsWith(" OTC")) {
                externalQuote = null
                externalQuoteStatus = "OTC: внешняя котировка отключена — источник не отражает внутренние цены Pocket Option"
                return@scheduleWithFixedDelay
            }
            val symbol = asset.replace("/", "")
            if (!symbol.matches(Regex("[A-Z]{6}")) &&
                !symbol.matches(Regex("(BTC|ETH|LTC|XRP|BCH|ADA|SOL|DOT|DOGE)(USD|EUR|GBP)"))
            ) {
                externalQuote = null
                externalQuoteStatus = "внешний источник не поддерживает распознанный инструмент $asset"
                return@scheduleWithFixedDelay
            }
            runCatching { ExternalQuoteClient.fetch(symbol) }
                .onSuccess { quote ->
                    externalQuote = quote
                    externalQuoteStatus = if (quote.stale || quote.quoteAgeSeconds > 120L ||
                        !quote.marketState.equals("open", ignoreCase = true)
                    ) {
                        "Внешняя котировка устарела или рынок закрыт"
                    } else {
                        "Внешняя котировка получена"
                    }
                }
                .onFailure {
                    externalQuote = null
                    externalQuoteStatus = "внешний источник временно недоступен: ${it.message ?: "ошибка сети"}"
                }
        }, 0, 20, TimeUnit.SECONDS)
    }

    private fun externalQuoteLines(lastClose: ClosedCandleHistory.Entry?): List<String> {
        val quote = externalQuote
        if (quote == null) return listOf(
            "ВНЕШНИЕ ДАННЫЕ: $externalQuoteStatus",
            "Внешние котировки не влияют на BUY/SELL"
        )
        val age = quote.quoteAgeSeconds.coerceAtLeast(0L)
        val state = when {
            quote.stale || age > 120L -> "УСТАРЕЛА ($age сек.)"
            !quote.marketState.equals("open", ignoreCase = true) -> "РЫНОК ЗАКРЫТ"
            else -> "актуальность по источнику: $age сек."
        }
        val gap = lastClose?.candle?.close?.takeIf { it > 0.0 }?.let { close ->
            val percent = (quote.mid / close - 1.0) * 100.0
            " • ${if (percent >= 0) "+" else ""}${"%.4f".format(Locale.US, percent)}% от последнего закрытого close"
        } ?: ""
        return listOf(
            "ВНЕШНЯЯ КОТИРОВКА ${quote.symbol}: ${"%.6f".format(Locale.US, quote.mid)}",
            "Источник: ${quote.source} • $state$gap",
            "Это независимый ориентир, не синхронное сравнение с текущей ценой Pocket Option и не торговый сигнал"
        )
    }

    private fun showOverlay() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12, 10, 12, 10)
            setBackgroundColor(Color.rgb(13, 25, 34))
        }
        root.addView(Button(this).apply {
            text = "✕ ЗАКРЫТЬ"
            textSize = 12f
            setOnClickListener {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }, LinearLayout.LayoutParams(-1, -2))
        val dragHandle = TextView(this).apply {
            text = "☰ MARK FX • ПЕРЕМЕСТИТЬ"
            textSize = 14f
            setTextColor(Color.CYAN)
            setPadding(10, 8, 10, 8)
            setBackgroundColor(Color.rgb(28, 55, 68))
        }
        root.addView(dragHandle)
        captureText = TextView(this).apply {
            text = "Захват: запускается…"
            textSize = 10f
            setTextColor(Color.LTGRAY)
            setPadding(2, 6, 2, 4)
        }
        root.addView(captureText)
        statusText = TextView(this).apply {
            text = "НЕТ ДАННЫХ\nОжидание первого кадра"
            textSize = 12f
            setTextColor(Color.WHITE)
            setPadding(10, 10, 10, 10)
            setBackgroundColor(Color.rgb(22, 43, 53))
        }
        // Длинная диагностика прокручивается внутри ограниченной области,
        // чтобы кнопки профиля, объяснения и журнала не уходили за экран.
        val statusScrollView = ScrollView(this).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = true
            setBackgroundColor(Color.rgb(22, 43, 53))
            addView(statusText, ViewGroup.LayoutParams(-1, -2))
        }
        root.addView(statusScrollView, LinearLayout.LayoutParams(
            -1, (resources.displayMetrics.heightPixels * 0.22f).toInt().coerceIn(150, 300)
        ))
        root.addView(Button(this).apply {
            text = "ПОКАЗАТЬ ПОДРОБНОСТИ"
            textSize = 11f
            setOnClickListener {
                detailsExpanded = !detailsExpanded
                detailsScrollView?.visibility = if (detailsExpanded) View.VISIBLE else View.GONE
                text = if (detailsExpanded) "СКРЫТЬ ПОДРОБНОСТИ" else "ПОКАЗАТЬ ПОДРОБНОСТИ"
            }
        })
        chartProfileButton = Button(this).apply {
            textSize = 10f
            setOnClickListener { showChartProfileDialog() }
        }
        updateChartProfileButton()
        root.addView(chartProfileButton)
        val explanationText = TextView(this).apply {
            text = SignalExplanation.from(null, false).let { report ->
                (listOf(report.headline) + report.supportingFactors.map { "• $it" } +
                    report.opposingFactors.map { "• $it" }).joinToString("\n")
            }
            textSize = 12f
            setTextColor(Color.LTGRAY)
            setPadding(10, 8, 10, 8)
            setBackgroundColor(Color.rgb(18, 34, 43))
        }
        explanationTextView = explanationText
        explanationScrollView = ScrollView(this).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = true
            visibility = View.GONE
            setBackgroundColor(Color.rgb(18, 34, 43))
            addView(explanationText, ViewGroup.LayoutParams(-1, -2))
        }
        root.addView(Button(this).apply {
            text = "ПОЧЕМУ НЕТ СИГНАЛА?"
            textSize = 11f
            setOnClickListener {
                explanationScrollView?.visibility = if (explanationScrollView?.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            }
        })
        root.addView(explanationScrollView, LinearLayout.LayoutParams(
            -1, (resources.displayMetrics.heightPixels * 0.16f).toInt().coerceIn(110, 210)
        ))
        val journalText = TextView(this).apply {
            text = "Журнал появится после регистрации сигналов"
            textSize = 12f
            setTextColor(Color.LTGRAY)
            setPadding(10, 8, 10, 8)
            setBackgroundColor(Color.rgb(18, 34, 43))
        }
        journalScrollView = ScrollView(this).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = true
            visibility = View.GONE
            setBackgroundColor(Color.rgb(18, 34, 43))
            addView(journalText, ViewGroup.LayoutParams(-1, -2))
        }
        journalSummaryText = journalText
        val manualResultRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            val outcomes = listOf("WIN" to ManualTradeJournal.Outcome.WIN, "LOSS" to ManualTradeJournal.Outcome.LOSS, "DRAW" to ManualTradeJournal.Outcome.DRAW)
            outcomes.forEach { (label, outcome) ->
                addView(Button(this@ScannerService).apply {
                    text = label
                    textSize = 10f
                    setOnClickListener { recordManualTradeOutcome(outcome) }
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
        }
        root.addView(manualResultRow)
        root.addView(Button(this).apply {
            text = "СТАТИСТИКА И ЖУРНАЛ"
            textSize = 11f
            setOnClickListener {
                val showJournal = journalScrollView?.visibility != View.VISIBLE
                if (showJournal) journalText.text = buildJournalSummary()
                journalScrollView?.visibility = if (showJournal) View.VISIBLE else View.GONE
                text = if (showJournal) "СКРЫТЬ ЖУРНАЛ" else "СТАТИСТИКА И ЖУРНАЛ"
            }
        })
        root.addView(journalScrollView, LinearLayout.LayoutParams(
            -1, (resources.displayMetrics.heightPixels * 0.16f).toInt().coerceIn(110, 210)
        ))
        val detailsContent = TextView(this).apply {
            text = "Детали появятся после анализа кадра"
            textSize = 12f
            setTextColor(Color.LTGRAY)
            setPadding(10, 8, 10, 8)
            setBackgroundColor(Color.rgb(18, 34, 43))
            visibility = View.VISIBLE
        }
        detailText = detailsContent
        detailsScrollView = ScrollView(this).apply {
            isFillViewport = false
            visibility = View.GONE
            setBackgroundColor(Color.rgb(18, 34, 43))
            addView(detailsContent, ViewGroup.LayoutParams(-1, -2))
        }
        root.addView(detailsScrollView, LinearLayout.LayoutParams(
            -1, (resources.displayMetrics.heightPixels * 0.18f).toInt().coerceIn(120, 230)
        ))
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
            // Keep the draggable panel compact so its moving exclusion mask does not
            // hide most of the chart from the fixed screen-space analysis region.
            width = (112f * resources.displayMetrics.density).toInt()
                .coerceAtMost((resources.displayMetrics.widthPixels * 0.32f).toInt())
                .coerceAtLeast(120)
        }
        panel = root
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        dragHandle.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX; downRawY = event.rawY
                    startX = params.x; startY = params.y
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
        try {
            captureThread = HandlerThread("MarkFxFrameReader").also { it.start() }
            mainHandler.removeCallbacks(captureWatchdog)
            mainHandler.postDelayed(captureWatchdog, 2_000L)
            captureHandler = Handler(captureThread!!.looper)
            imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            imageReader?.setOnImageAvailableListener({ reader ->
                var image: Image? = null
                try {
                    // acquireLatestImage can itself throw when the reader is closing
                    // or its small image queue is exhausted. Keep it inside the same
                    // per-frame guard as analysis so one bad callback cannot kill capture.
                    image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
                    val hadError = lastCaptureError.isNotBlank()
                    analyzeFrame(image)
                    lastCaptureError = ""
                    if (hadError) updateCapture("Захват восстановлен • кадров: $frameCount")
                } catch (error: RuntimeException) {
                    val message = error.javaClass.simpleName + (error.message?.let { ": $it" } ?: "")
                    if (message != lastCaptureError) {
                        lastCaptureError = message
                        updateCapture("ОШИБКА ОБРАБОТКИ КАДРА • $message")
                    }
                } finally {
                    image?.close()
                }
            }, captureHandler)
            val callback = object : MediaProjection.Callback() {
                override fun onStop() { stopSelf() }
            }
            projectionCallback = callback
            projection?.registerCallback(callback, captureHandler)
            virtualDisplay = projection?.createVirtualDisplay(
                "MarkFxScreenCapture", width, height, metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader?.surface, null, captureHandler
            )
            if (virtualDisplay == null) {
                throw IllegalStateException("MediaProjection не создал VirtualDisplay")
            }
            updateCapture("Захват активен • ожидаем кадры")
        } catch (error: RuntimeException) {
            lastCaptureError = error.javaClass.simpleName + (error.message?.let { ": $it" } ?: "")
            updateCapture("НЕ УДАЛОСЬ ЗАПУСТИТЬ ЗАХВАТ • $lastCaptureError")
            stopSelf()
        }
    }

    private fun analyzeFrame(image: Image) {
        lastFrameElapsedRealtime = SystemClock.elapsedRealtime()
        val plane = image.planes.firstOrNull() ?: return
        frameCount++

        // Пропускаем кадры ДО копирования пикселей: это снижает лишние выделения памяти
        // и нагрузку на CPU, не меняя частоту анализа (каждый третий кадр).
        if (frameCount % 3 != 0) return

        val buffer = plane.buffer
        val byteCount = buffer.remaining()
        if (frameBuffer.size != byteCount) frameBuffer = ByteArray(byteCount)
        buffer.get(frameBuffer)
        // All pixel/OCR readers copy their required crop synchronously before
        // returning; this array is not retained by asynchronous ML Kit callbacks.
        val bytes = frameBuffer
        // Координаты собственной панели на экране исключаются из анализа графика.
        val overlayRect = panel?.let { view ->
            val location = IntArray(2)
            view.getLocationOnScreen(location)
            Rect(location[0], location[1], location[0] + view.width, location[1] + view.height)
        }
        val analysisStartedNs = SystemClock.elapsedRealtimeNanos()
        val visionStartedNs = SystemClock.elapsedRealtimeNanos()
        val vision = CandleVision.analyze(
            bytes, image.width, image.height, plane.rowStride, plane.pixelStride, overlayRect
        )
        lastVisionAnalysisMs = (SystemClock.elapsedRealtimeNanos() - visionStartedNs) / 1_000_000L
        val ohlcStartedNs = SystemClock.elapsedRealtimeNanos()
        val ohlc = OHLCRecognizer.recognize(
            bytes, image.width, image.height, plane.rowStride, plane.pixelStride,
            overlayRect, priceScaleLevels
        )
        lastOhlcAnalysisMs = (SystemClock.elapsedRealtimeNanos() - ohlcStartedNs) / 1_000_000L
        val stableOhlc = ohlcHistory.update(ohlc.candles)
        // Сохраняем только правый (самый новый по экрану) стабильный кандидат.
        // Он остаётся экспериментальным и не считается подтверждённым OHLC.
        val newestStable = stableOhlc.maxByOrNull { it.candle.x }
        val scaleValidated = PriceScaleReader.validatedLevels(priceScaleLevels).size >= 2
        val scaleFresh = priceScaleReadFrame >= 0 && frameCount - priceScaleReadFrame in 0..60
        // Не теряем последний стабильный кандидат из-за единичного кадра,
        // на котором OCR не смог повторно выделить тело свечи. Сохраняем исходный
        // номер кадра, чтобы ниже можно было честно проверить возраст кандидата.
        val previousStableSnapshot = latestStableSnapshot
        latestStableSnapshot = when {
            newestStable != null -> CandleCloseSnapshotSelector.Snapshot(
                newestStable.candle,
                newestStable.stableFrames,
                frameCount,
                scaleValidated && scaleFresh,
                priceScaleReadFrame,
                activeChartTimeframe
            )
            previousStableSnapshot.candle != null &&
                frameCount - previousStableSnapshot.frame in 0..18 -> previousStableSnapshot
            else -> CandleCloseSnapshotSelector.Snapshot(null, 0, frameCount, false, priceScaleReadFrame, activeChartTimeframe)
        }
        if (frameCount - lastCaptureUiFrame >= 15) {
            lastCaptureUiFrame = frameCount
            updateCapture("Захват активен • кадров: $frameCount")
        }
        val trend = vision.recentTrend
        val currentSignature = FrameSignature(
            vision.bodyCandidates, vision.greenBars, vision.redBars, trend
        )
        val previousSignature = previousFrameSignature
        val frameConsistent = previousSignature != null &&
            previousSignature.trend == currentSignature.trend &&
            kotlin.math.abs(previousSignature.candidates - currentSignature.candidates) <=
                maxOf(5, (currentSignature.candidates * 0.40f).toInt()) &&
            kotlin.math.abs(previousSignature.green - currentSignature.green) <= 5 &&
            kotlin.math.abs(previousSignature.red - currentSignature.red) <= 5
        stableFrameCount = if (frameConsistent) stableFrameCount + 1 else 1
        previousFrameSignature = currentSignature
        val framesStable = stableFrameCount >= 3
        // Разброс размеров тел — только диагностическая заметка и не должен
        // перекрывать основное направление, иначе панель почти всегда показывает предупреждение.
        val strengthLabel = when (vision.signalStrength) {
            "сильная визуальная согласованность" -> "СИЛЬНАЯ"
            "умеренная визуальная согласованность" -> "УМЕРЕННАЯ"
            "слабая визуальная согласованность" -> "СЛАБАЯ"
            else -> "НЕ ОПРЕДЕЛЕНА"
        }
        val stabilityLabel = if (framesStable) " • КАДРЫ УСТОЙЧИВЫ" else " • ПРОВЕРКА КАДРОВ"
        val headline = when {
            vision.bodyCandidates < 10 -> "МАЛО ВИЗУАЛЬНЫХ ОБЪЕКТОВ$stabilityLabel"
            trend.contains("вверх") -> "НАБЛЮДЕНИЕ ПО ЦВЕТАМ: ВВЕРХ ($strengthLabel)$stabilityLabel"
            trend.contains("вниз") -> "НАБЛЮДЕНИЕ ПО ЦВЕТАМ: ВНИЗ ($strengthLabel)$stabilityLabel"
            trend.contains("боковое") -> "НАБЛЮДЕНИЕ: СМЕШАННАЯ КАРТИНА$stabilityLabel"
            else -> "НАПРАВЛЕНИЕ НЕЯСНО$stabilityLabel"
        }
        val validatedCloses = closedCandleHistory.closes()
        val indicators = TechnicalAnalysis.analyze(validatedCloses)
        if (cachedClosedSignalReport == null || cachedClosedSignalState == null) {
            refreshClosedSignalSnapshot()
        }
        val signalEntries = closedCandleHistory.analysisSnapshot()
        val regimeAssessment = MarketRegimeAnalyzer.analyze(signalEntries)
        val ohlcAssessment = OhlcSignalFilter.assess(
            signalEntries,
            indicators?.signal ?: TechnicalAnalysis.Signal.NONE
        )
        val baseSignalReport = cachedClosedSignalReport
            ?: SignalExplanation.from(
                indicators,
                hasValidatedCloseHistory = validatedCloses.size >= 35,
                regime = regimeAssessment,
                candleEntries = signalEntries
            )
        // Stable visual color bias is a soft confirmation/warning only.
        // It cannot create a directional signal or override validated OHLC analysis.
        val signalReport = VisualColorSignalEvidence.apply(
            report = baseSignalReport,
            recentTrend = vision.recentTrend,
            strength = vision.signalStrength,
            candidateCount = vision.bodyCandidates,
            recentCount = vision.recentCount,
            stableFrames = stableFrameCount
        )
        // Color observation changes only occasionally; refresh the quality panel on
        // evidence transitions, not on every captured frame.
        val visualEvidenceKey = (
            signalReport.supportingFactors.filter { it.startsWith("Цветовое наблюдение:") } +
                signalReport.opposingFactors.filter { it.startsWith("Цветовое наблюдение противоречит") }
            ).joinToString("|")
        if (lastVisualEvidenceKey != visualEvidenceKey) {
            lastVisualEvidenceKey = visualEvidenceKey
            updateSignalExplanation(signalReport)
        }
        val cachedState = cachedClosedSignalState
            ?: SignalPresentation.create(
                signalReport,
                validatedCloses.size >= 35,
                candleBoundaryCount.toLong(),
                frameCount,
                frameCount,
                sourceElapsedRealtimeMs = SystemClock.elapsedRealtime(),
                currentElapsedRealtimeMs = SystemClock.elapsedRealtime()
            )
        // Re-evaluate freshness on every analyzed frame using monotonic time.
        // This keeps the short entry window consistent across different capture FPS.
        val signalState = SignalPresentation.create(
            signalReport,
            validatedCloses.size >= 35,
            cachedState.boundaryId,
            cachedState.sourceFrame,
            frameCount,
            maxAgeFrames = 48,
            sourceElapsedRealtimeMs = cachedState.sourceElapsedRealtimeMs,
            currentElapsedRealtimeMs = SystemClock.elapsedRealtime(),
            maxAgeMillis = 2_000L
        )
        val indicatorSummary = if (indicators.rsi14 == null || indicators.ema9 == null ||
            indicators.ema21 == null || indicators.macd == null ||
            indicators.macdSignal == null || indicators.macdHistogram == null
        ) {
            "Недостаточно проверенных закрытий: ${validatedCloses.size}/35"
        } else {
            "RSI(14): ${"%.2f".format(indicators.rsi14)} | " +
                "EMA(9): ${"%.5f".format(indicators.ema9)} | " +
                "EMA(21): ${"%.5f".format(indicators.ema21)} | " +
                "MACD: ${"%.6f".format(indicators.macd)} | " +
                "сигнальная: ${"%.6f".format(indicators.macdSignal)} | " +
                "гистограмма: ${"%.6f".format(indicators.macdHistogram)} | " +
                "оценка: ${indicators.signal}"
        }
        if (frameCount - lastStatusUiFrame >= 15) {
            lastStatusUiFrame = frameCount
        updateStatus(
            "${signalState.headline}\\n" +
            "${signalState.explanation}\\n" +
            headline + "\\n" +
            "Визуальных кандидатов: ${vision.greenBars + vision.redBars}  |  Зелёных: ${vision.greenBars}  Красных: ${vision.redBars}\\n" +
            "Последняя группа: ${vision.lastDirection}\\n" +
            "График: ${activeChartProfile}\\n" +
            "Автоопределение: ${if (detectedAsset.isBlank()) "ожидаем название актива" else "$detectedAsset / $activeChartTimeframe"}\\n" +
            "Непрерывная история для индикаторов: ${validatedCloses.size}/35 • всего принято закрытий: ${closedCandleHistory.size()}\\n" +
            "Закрытия: принято ${closedCandleHistory.size()} • отклонено $rejectedCloseCount • переходов $candleBoundaryCount\\n" +
            "Последнее закрытие: $lastCloseDecision\\n" +
            "Качество последней свечи: ${closedCandleHistory.lastQualitySummary()}\\n" +
            "Последний сигнал: ${lastSignalSummary()}"
        )
        }
        val patternAgreement = when {
            vision.patternDirection == "нет" -> "паттерн не добавляет подтверждения"
            vision.patternDirection == "нейтрально" -> "паттерн нейтральный"
            vision.patternDirection.contains("вверх") && vision.recentTrend.contains("вверх") ->
                "предварительное совпадение направления вверх"
            vision.patternDirection.contains("вниз") && vision.recentTrend.contains("вниз") ->
                "предварительное совпадение направления вниз"
            else -> "нет совпадения или недостаточно данных"
        }
        if (frameCount - lastDetailsUiFrame >= 30) {
            lastDetailsUiFrame = frameCount
        lastDetailsText =
            "Последние группы: ${vision.recentCount}\\n" +
            "Цветовой уклон: ${vision.recentTrend}\\n" +
            "Сила визуального сигнала: ${vision.signalStrength}\\n" +
            "Смена уклона: ${vision.reversalStatus}\\n" +
            "Паттерн: ${vision.pattern}\\n" +
            "Направление паттерна: ${vision.patternDirection}\\n" +
            "Согласование: ${patternAgreement}\\n" +
            "Качество: ${vision.confidence}\\n" +
            "Кандидаты тел: ${vision.bodyCandidates}\\n" +
            "Согласование кадров: ${stableFrameCount} подряд; нужно 3\\n" +
            "Размер кадра: ${image.width} × ${image.height}px; stride: ${plane.rowStride}/${plane.pixelStride}\\n" +
            "Производительность: кадр ${lastFrameAnalysisMs} мс; Vision ${lastVisionAnalysisMs} мс; OHLC ${lastOhlcAnalysisMs} мс; максимум ${maxFrameAnalysisMs} мс; медленных кадров (≥250 мс): ${slowFrameAnalysisCount}\\n" +
            "Область анализа: X 25–62%, Y 18–78%; ценовая шкала и правая панель исключены\\n" +
            "Исключение панели: ${overlayRect?.let { "${it.left},${it.top}–${it.right},${it.bottom}" } ?: "нет"}\\n" +
            "Возможные тени: ${vision.wickCandidates}\\n" +
            "Проверка теней: ${vision.wickSummary}\\n" +
            "Разброс размеров тел: ${vision.volatilityStatus}\\n" +
            "Разброс тел: ${vision.bodyHeightSpread}\\n" +
            "Статус подсказки: ${signalState.headline}\\n" +
            "Причина: ${signalState.explanation}\\n" +
            "ДИАГНОСТИКА СИГНАЛА (по закрытым свечам):\\n" +
            "Кандидат индикаторов: ${indicators?.signal ?: "нет данных"}\\n" +
            "Режим рынка: ${regimeAssessment.regime} — ${regimeAssessment.explanation}\\n" +
            "Свечной фильтр: ${if (ohlcAssessment.blocked) "БЛОКИРУЕТ" else "не блокирует"} — ${ohlcAssessment.explanation}\\n" +
            "Факторы за: ${signalReport.supportingFactors.joinToString("; ").ifBlank { "нет" }}\\n" +
            "Факторы против: ${signalReport.opposingFactors.joinToString("; ").ifBlank { "нет" }}\\n" +
            "График: $activeChartTimeframe / свеча\\n" +
            "Фильтр: цвет + геометрия + непрерывность; тени оцениваются отдельно\\n" +
            "ВНИМАНИЕ: найденные объекты — кандидаты, не подтверждённые свечи\\n" +
            "Распознавание тел и теней экспериментальное; OHLC не подтверждены\\n" +
            "RSI / EMA / MACD по закрытым свечам: $indicatorSummary\\n" +
            "История OHLC: ${validatedCloses.size} подтверждённых записей; визуальные кандидаты отдельно не используются для сигналов\\n" +
            "Таймер свечи: $candleTimerText\\n" +
            "Актив OCR: ${if (detectedAsset.isBlank()) "не распознан — профиль не меняем" else detectedAsset}\\n" +
            "Переходов таймера к новой свече замечено: $candleBoundaryCount\\n" +
            "Принято закрытий в истории: ${closedCandleHistory.size()}\\n" +
            "Отклонено закрытий с запуска: $rejectedCloseCount\\n" +
            "Последнее решение: $lastCloseDecision\\n" +
            "Параллельная проверка lifecycle: $lastLifecycleDecision\\n" +
            "Ценовая шкала OCR: ${priceScaleText}\\n" +
            "Возраст шкалы: ${if (priceScaleReadFrame < 0) "ещё не читалась" else "${frameCount - priceScaleReadFrame} кадров"} (допуск 60)\\n" +
            "Координаты отметок X/Y: ${priceScaleLevels.joinToString { "${it.x.toInt()}/${it.y.toInt()}" }}\\n" +
            "Отметок OCR: ${priceScaleLevels.size}; проверенных по порядку цены/Y: ${PriceScaleReader.validatedLevels(priceScaleLevels).size}\\n" +
            "Калибровка: ${if (PriceScaleReader.validatedLevels(priceScaleLevels).size >= 2) "порядок шкалы согласован, интерполяция возможна" else "шкала не подтверждена; цены свечей не рассчитываются"}\\n" +
            "Проверка шага шкалы: ${PriceScaleReader.spacingDiagnostic(priceScaleLevels)}\\n" +
            "Повторяемость OCR: ${priceScaleStability.diagnostic()}\\n" +
            "Это подписи шкалы, не подтверждённая текущая цена\\n" +
            "OHLC: ${ohlc.message}; отклонено: ${ohlc.rejected}\\n" +
            "Кандидатов, совпавших в 3 кадрах: ${stableOhlc.size}\\n" +
            "Подтверждённых закрытий в буфере: ${candleCloseHistory.size()} / 200\\n" +
            "Последние подтверждённые цены закрытия: ${candleCloseHistory.snapshot().takeLast(5).joinToString(", ") { "%.5f".format(it) }}\\n" +
            "Последние стабильные кандидаты: ${stableOhlc.takeLast(3).joinToString(" | ") { "O ${"%.5f".format(it.candle.open)} H ${"%.5f".format(it.candle.high)} L ${"%.5f".format(it.candle.low)} C ${"%.5f".format(it.candle.close)} (${it.stableFrames} кадра)" }}\\n" +
            "Индикаторы рассчитаны по подтверждённым закрытиям; качество экранного распознавания всё равно требует проверки\\n" +
            "Сигнал: минимум 2 из 4 факторов EMA, MACD, RSI и движения цены; 3 из 4 — усиленный"
        updateDetails(lastDetailsText)

        }
        // OCR таймера рядом с текущей свечой.
        if (frameCount % 6 == 0 && !candleTimerRunning) {
            candleTimerRunning = true
            // OCR завершится позже. Снимок привязываем к кадру чтения таймера;
            // для закрытия используем сохранённый кандидат из последних секунд старой свечи.
            val timerReadFrame = frameCount
            val closeAtTimerRead = latestStableSnapshot
            val timerProfileGeneration = profileGeneration
            try {
CandleTimerReader.read(bytes, image.width, image.height, plane.rowStride, plane.pixelStride) { reading ->
                // ML Kit may invoke its callback on a worker thread. Apply all timer
                // state changes on the capture thread so they cannot race analyzeFrame().
                postCaptureCallback(
                    timerProfileGeneration,
                    onRejected = {
                        candleTimerRunning = false
                        candleTimerText = "не удалось передать результат OCR таймера в поток захвата"
                    }
                ) {
                try {
                candleTimerRunning = false
                if (reading == null) {
                    candleBoundaryTracker.observe(null)
                    candleTimerText = "не распознан (ожидаем метку S5/S10/M1/M5 и таймер)"
                } else {
                    if (reading.seconds <= 4 &&
                        reading.timeframe.equals(activeChartTimeframe, ignoreCase = true)
                    ) {
                        // Keep the most recent valid pre-rollover candidate if this OCR
                        // callback happens to miss OHLC. The selector still enforces the
                        // frame-age limit, so preserving it cannot make a stale candle valid.
                        closeAtTimerRead.takeIf {
                            it.candle != null && it.timeframe.equals(reading.timeframe, ignoreCase = true)
                        }?.let { pendingFinalCloseSnapshot = it }
                    }
                    val observation = candleBoundaryTracker.observe(reading.seconds, reading.periodSeconds)
                    if (observation.boundaryDetected) {
                        val boundaryCloseSnapshot = CandleCloseSnapshotSelector.select(
                            pending = pendingFinalCloseSnapshot,
                            boundaryFrame = timerReadFrame,
                            timeframe = reading.timeframe
                        )
                        pendingFinalCloseSnapshot = null
                        // A confirmed S10 rollover starts a new candle cycle.
                        // Discard cross-frame matches from the previous cycle.
                        candleBoundaryCount++
                        // Допускаем свечу к индикаторам только после стабильного распознавания,
                        // проверки OHLC, свежей ценовой шкалы и перехода таймера.
                        val lifecycleDecision = candleLifecycleGuard.validate(
                            boundaryId = candleBoundaryCount.toLong(),
                            timerTimeframe = reading.timeframe,
                            timerPeriodSeconds = reading.periodSeconds,
                            candidate = CandleLifecycleGuard.Candidate(
                                candle = boundaryCloseSnapshot?.candle,
                                stableFrames = (boundaryCloseSnapshot?.stableFrames ?: 0),
                                sourceFrame = (boundaryCloseSnapshot?.frame ?: -1),
                                scaleFrame = (boundaryCloseSnapshot?.scaleFrame ?: -1),
                                priceScaleValidated = (boundaryCloseSnapshot?.priceScaleValidated == true),
                                timeframe = (boundaryCloseSnapshot?.timeframe ?: reading.timeframe)
                            ),
                            currentFrame = timerReadFrame
                        )
                        lastLifecycleDecision = if (lifecycleDecision.accepted) {
                            "LIFECYCLE PASS: ${lifecycleDecision.reason}"
                        } else {
                            "LIFECYCLE REJECT: ${lifecycleDecision.reason}"
                        }
                        // Lifecycle — обязательный допуск, а не только диагностический shadow-check.
                        // История и индикаторы получают закрытие только после всех проверок guard.
                        val acceptedClose = lifecycleDecision.accepted &&
                            closedCandleHistory.record(
                                boundaryId = candleBoundaryCount.toLong(),
                                candidate = boundaryCloseSnapshot?.candle,
                                stableFrames = (boundaryCloseSnapshot?.stableFrames ?: 0),
                                priceScaleValidated = (boundaryCloseSnapshot?.priceScaleValidated == true) &&
                                    timerReadFrame - (boundaryCloseSnapshot?.frame ?: -1) in 0..18
                            )
                        // Commit only after authoritative history accepts the candle.
                        if (acceptedClose) candleLifecycleGuard.markAccepted(candleBoundaryCount.toLong())
                        persistClosedCandleHistory()
                        if (acceptedClose) {
                            boundaryCloseSnapshot?.candle?.close?.let { close ->
                                signalOutcomeAudit.resolveAtClose(candleBoundaryCount.toLong(), System.currentTimeMillis(), close)
                                persistSignalOutcomeAudit()
                                candleCloseHistory.record(candleBoundaryCount.toLong(), close)
                                val featureSnapshot = MarketFeatureExtractor.extract(closedCandleHistory.analysisSnapshot())
                                marketTrainingDataset.observeAcceptedClose(
                                    profile = activeChartProfile,
                                    boundaryId = candleBoundaryCount.toLong(),
                                    timestampMillis = System.currentTimeMillis(),
                                    close = close,
                                    features = if (featureSnapshot.ready) featureSnapshot.features.toList() else emptyList()
                                )
                                persistMarketTrainingDataset()
                            }
                            lastCloseDecision = "принято: закрытие ${candleBoundaryCount}"
                        } else {
                            rejectedCloseCount++
                            lastCloseDecision = when {
                                boundaryCloseSnapshot?.candle == null -> "отклонено: нет стабильного кандидата до перехода таймера"
                                (boundaryCloseSnapshot?.stableFrames ?: 0) < 3 -> "отклонено: стабильность ${(boundaryCloseSnapshot?.stableFrames ?: 0)}/3"
                                !(boundaryCloseSnapshot?.priceScaleValidated == true) -> "отклонено: ценовая шкала не подтверждена/устарела"
                                timerReadFrame - (boundaryCloseSnapshot?.frame ?: -1) !in 0..18 -> "отклонено: кандидат старше 18 кадров"
                                !lifecycleDecision.accepted -> "отклонено lifecycle: " + lifecycleDecision.reason
                                else -> "отклонено: " + closedCandleHistory.lastRecordDecision()
                            }
                        }
                        val boundaryEntries = closedCandleHistory.analysisSnapshot()
                        val boundaryCloses = boundaryEntries.map { it.candle.close }
                        val boundaryIndicators = TechnicalAnalysis.analyze(boundaryCloses)
                        val boundaryRegime = MarketRegimeAnalyzer.analyze(boundaryEntries)
                        val boundaryOhlc = OhlcSignalFilter.assess(
                            boundaryEntries,
                            boundaryIndicators?.signal ?: TechnicalAnalysis.Signal.NONE
                        )
                        // A rejected close must not refresh the lifetime of a signal
                        // derived from older candles. Invalidate it until a new
                        // validated close arrives.
                        if (acceptedClose) {
                            refreshClosedSignalSnapshot()
                        } else {
                            val rejectedReport = SignalExplanation.Report(
                                "НЕТ СИГНАЛА — последнее закрытие не подтверждено",
                                listOf("Ожидаем корректную свечу с проверенными OHLC и таймером"),
                                listOf("Предыдущий сигнал не продлевается после пропуска закрытия"),
                                false
                            )
                            cachedClosedSignalReport = rejectedReport
                            cachedClosedSignalState = SignalPresentation.create(
                                rejectedReport,
                                hasValidatedCloseHistory = closedCandleHistory.closes().size >= 35,
                                boundaryId = candleBoundaryCount.toLong(),
                                sourceFrame = timerReadFrame,
                                currentFrame = timerReadFrame,
                                sourceElapsedRealtimeMs = SystemClock.elapsedRealtime(),
                                currentElapsedRealtimeMs = SystemClock.elapsedRealtime()
                            )
                            lastVisualEvidenceKey = null
                            updateSignalExplanation(rejectedReport)
                        }
                        val boundaryState = cachedClosedSignalState
                            ?: SignalPresentation.create(
                                SignalExplanation.from(
                                    boundaryIndicators,
                                    hasValidatedCloseHistory = boundaryCloses.size >= 35,
                                    regime = MarketRegimeAnalyzer.analyze(boundaryEntries),
                                    candleEntries = boundaryEntries
                                ),
                                boundaryCloses.size >= 35,
                                candleBoundaryCount.toLong(),
                                timerReadFrame,
                                timerReadFrame,
                                sourceElapsedRealtimeMs = SystemClock.elapsedRealtime(),
                                currentElapsedRealtimeMs = SystemClock.elapsedRealtime()
                            )
                        val journalDirection = when (boundaryState.direction) {
                            SignalPresentation.Direction.BUY -> SignalJournal.Direction.BUY
                            SignalPresentation.Direction.SELL -> SignalJournal.Direction.SELL
                            SignalPresentation.Direction.NONE -> SignalJournal.Direction.NONE
                        }
                        val closeDecisionReason = if (acceptedClose) boundaryState.explanation else
                            "Закрытие пропущено: " + when {
                                boundaryCloseSnapshot?.candle == null -> "нет стабильного кандидата до перехода таймера"
                                (boundaryCloseSnapshot?.stableFrames ?: 0) < 3 -> "недостаточно стабильных кадров (${(boundaryCloseSnapshot?.stableFrames ?: 0)}/3)"
                                !(boundaryCloseSnapshot?.priceScaleValidated == true) -> "ценовая шкала не подтверждена или устарела"
                                timerReadFrame - (boundaryCloseSnapshot?.frame ?: -1) !in 0..18 -> "кандидат OHLC устарел"
                                !lifecycleDecision.accepted -> lifecycleDecision.reason
                                else -> closedCandleHistory.lastRecordDecision()
                            }
                        val signalDiagnostics = "Индикаторы: ${boundaryIndicators?.signal ?: "нет данных"}; " +
                            "режим: ${boundaryRegime.regime}; свечной фильтр: ${boundaryOhlc.explanation}"
                        val signalFeatures = if (acceptedClose && journalDirection != SignalJournal.Direction.NONE) {
                            MarketFeatureExtractor.extract(boundaryEntries).let { snapshot ->
                                if (snapshot.ready) snapshot.features.toList() else emptyList()
                            }
                        } else emptyList()
                        recordJournalEntry(
                            SignalJournal.Entry(
                                candleBoundaryCount.toLong(),
                                System.currentTimeMillis(),
                                if (acceptedClose) journalDirection else SignalJournal.Direction.NONE,
                                "$closeDecisionReason; $signalDiagnostics",
                                signalFeatures
                            )
                        )
                        if (acceptedClose && journalDirection != SignalJournal.Direction.NONE) {
                            val direction = if (journalDirection == SignalJournal.Direction.BUY) SignalOutcomeAudit.Direction.BUY else SignalOutcomeAudit.Direction.SELL
                            boundaryCloseSnapshot?.candle?.close?.let { close ->
                                signalOutcomeAudit.recordSignal(
                                    SignalOutcomeAudit.Pending(candleBoundaryCount.toLong(), System.currentTimeMillis(), direction, close, boundaryState.explanation)
                                )
                                persistSignalOutcomeAudit()
                            }
                        }
                        // Не стираем кандидат, распознанный уже после кадра OCR.
                        if (latestStableSnapshot.frame <= timerReadFrame) {
                            latestStableSnapshot = CandleCloseSnapshotSelector.Snapshot(null, 0, timerReadFrame, false, priceScaleReadFrame, activeChartTimeframe)
                        }
                        ohlcHistory.reset()
                        previousFrameSignature = null
                        stableFrameCount = 0
                    }
                    activeChartTimeframe = reading.timeframe
                    candleTimerText = "${reading.timeframe} • ${reading.label} • стабильных чтений: ${observation.stableReads}"
                    maybeApplyDetectedProfile()
                }
                } catch (error: RuntimeException) {
                    candleTimerText = "ошибка обработки результата OCR таймера"
                    updateCapture("Ошибка обработки OCR таймера: ${error.javaClass.simpleName}")
                } finally {
                    candleTimerRunning = false
                }
                }
            }
            } catch (_: RuntimeException) {
                candleTimerRunning = false
                candleTimerText = "ошибка запуска OCR таймера"
            }
        }

        // OCR выполняется периодически, а не на каждом кадре, чтобы не перегружать устройство.
        if (frameCount % 90 == 0 && !assetOcrRunning) {
            assetOcrRunning = true
            val assetProfileGeneration = profileGeneration
            try {
AssetProfileReader.read(bytes, image.width, image.height, plane.rowStride, plane.pixelStride) { asset ->
                postCaptureCallback(
                    assetProfileGeneration,
                    onRejected = {
                        assetOcrRunning = false
                        updateCapture("Не удалось передать результат OCR актива в поток захвата")
                    }
                ) {
                    try {
                    assetOcrRunning = false
                    if (asset == null) {
                        // Один неудачный OCR-кадр не означает смену актива.
                    } else {
                        if (asset == lastAssetCandidate) stableAssetReads++ else {
                            lastAssetCandidate = asset
                            stableAssetReads = 1
                        }
                        if (stableAssetReads >= 3 && detectedAsset != asset) {
                            detectedAsset = asset
                            maybeApplyDetectedProfile()
                        }
                    }
                    } catch (error: RuntimeException) {
                        updateCapture("Ошибка обработки OCR актива: ${error.javaClass.simpleName}")
                    } finally {
                        assetOcrRunning = false
                    }
                }
            }
            } catch (_: RuntimeException) {
                assetOcrRunning = false
                updateCapture("Не удалось запустить OCR актива")
            }
        }
        if ((frameCount % 45 == 0 || priceScaleReadFrame < 0 || frameCount - priceScaleReadFrame > 45) && !priceOcrRunning) {
            priceOcrRunning = true
            val priceReadFrame = frameCount
            val priceProfileGeneration = profileGeneration
            try {
PriceScaleReader.read(bytes, image.width, image.height, plane.rowStride, plane.pixelStride) { levels, recognized ->
                // OCR callback выполняется вне capture-потока. Публикуем результат
                // через тот же Handler, что и analyzeFrame(), чтобы состояние шкалы
                // и флаг выполнения не читались/записывались одновременно из разных потоков.
                postCaptureCallback(
                    priceProfileGeneration,
                    onRejected = {
                        priceOcrRunning = false
                        priceScaleText = "не удалось передать результат OCR шкалы в поток захвата"
                    }
                ) {
                    try {
                    priceOcrRunning = false
                    priceScaleLevels = levels
                    priceScaleReadFrame = priceReadFrame
                    priceScaleStability.add(levels)
                    if (recognized != priceScaleText) {
                        priceScaleText = recognized
                        // Полный текст анализа обновится на следующем кадре;
                        // не затираем остальные подробности результатом OCR.
                    }
                    } catch (error: RuntimeException) {
                        priceScaleText = "ошибка обработки результата OCR ценовой шкалы"
                        updateCapture("Ошибка OCR ценовой шкалы: ${error.javaClass.simpleName}")
                    } finally {
                        priceOcrRunning = false
                    }
                }
            }
            } catch (_: RuntimeException) {
                priceOcrRunning = false
                priceScaleText = "ошибка запуска OCR ценовой шкалы"
            }
        }
        lastFrameAnalysisMs = (SystemClock.elapsedRealtimeNanos() - analysisStartedNs) / 1_000_000L
        maxFrameAnalysisMs = maxOf(maxFrameAnalysisMs, lastFrameAnalysisMs)
        if (lastFrameAnalysisMs >= 250L) slowFrameAnalysisCount++
    }


    /** Post OCR results safely; a stopped Handler must not leave a task marked as running. */
    private fun postCaptureCallback(
        requestGeneration: Long,
        onRejected: () -> Unit,
        action: () -> Unit
    ) {
        val handler = captureHandler
        val accepted = handler?.post {
            if (requestGeneration == profileGeneration) action()
        } ?: false
        if (!accepted && requestGeneration == profileGeneration) onRejected()
    }

    private fun profileStorageKey(profile: String): String {
        val normalized = profile.trim().lowercase(Locale.ROOT)
        val safe = normalized.replace(Regex("[^a-z0-9_-]"), "_").take(28).ifBlank { "chart" }
        return safe + "_" + Integer.toHexString(normalized.hashCode())
    }

    private fun candleHistoryPreferences() =
        getSharedPreferences("validated_candle_history_${profileStorageKey(activeChartProfile)}", MODE_PRIVATE)

    private fun marketTrainingPreferences() =
        getSharedPreferences("market_training_dataset_${profileStorageKey(activeChartProfile)}", MODE_PRIVATE)

    private fun loadMarketTrainingDataset() {
        val preferences = marketTrainingPreferences()
        val restored = mutableListOf<MarketTrainingDataset.Entry>()
        var pending: MarketTrainingDataset.Pending? = null
        runCatching {
            val array = JSONArray(preferences.getString("entries", "[]") ?: "[]")
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                val values = item.getJSONArray("features")
                val features = (0 until values.length()).map { values.getDouble(it).toFloat() }
                val outcome = runCatching {
                    MarketTrainingDataset.Outcome.valueOf(item.optString("outcome", "FLAT"))
                }.getOrDefault(MarketTrainingDataset.Outcome.FLAT)
                restored.add(
                    MarketTrainingDataset.Entry(
                        profile = item.optString("profile", activeChartProfile),
                        boundaryId = item.optLong("boundaryId"),
                        timestampMillis = item.optLong("timestampMillis"),
                        referenceClose = item.optDouble("referenceClose", Double.NaN),
                        outcomeClose = item.optDouble("outcomeClose", Double.NaN),
                        features = features,
                        outcome = outcome
                    )
                )
            }
            val rawPending = preferences.getString("pending", null)
            if (!rawPending.isNullOrBlank()) {
                val item = JSONObject(rawPending)
                val values = item.getJSONArray("features")
                pending = MarketTrainingDataset.Pending(
                    profile = item.optString("profile", activeChartProfile),
                    boundaryId = item.optLong("boundaryId"),
                    timestampMillis = item.optLong("timestampMillis"),
                    referenceClose = item.optDouble("referenceClose", Double.NaN),
                    features = (0 until values.length()).map { values.getDouble(it).toFloat() }
                )
            }
        }.onFailure {
            restored.clear()
            pending = null
        }
        marketTrainingDataset.restore(restored, pending)
    }

    private fun persistMarketTrainingDataset() {
        val entries = JSONArray()
        marketTrainingDataset.snapshot().forEach { entry ->
            entries.put(JSONObject().apply {
                put("profile", entry.profile)
                put("boundaryId", entry.boundaryId)
                put("timestampMillis", entry.timestampMillis)
                put("referenceClose", entry.referenceClose)
                put("outcomeClose", entry.outcomeClose)
                put("features", JSONArray(entry.features))
                put("outcome", entry.outcome.name)
            })
        }
        val pending = marketTrainingDataset.pendingSnapshot()?.let { item ->
            JSONObject().apply {
                put("profile", item.profile)
                put("boundaryId", item.boundaryId)
                put("timestampMillis", item.timestampMillis)
                put("referenceClose", item.referenceClose)
                put("features", JSONArray(item.features))
            }.toString()
        }
        marketTrainingPreferences().edit()
            .putString("entries", entries.toString())
            .putString("pending", pending)
            .apply()
    }

    private fun maybeApplyDetectedProfile() {
        if (!autoProfileDetectionEnabled) return
        val asset = detectedAsset
        val timeframe = activeChartTimeframe
        if (asset.isBlank() || timeframe.isBlank()) return
        if (stableAssetReads < 3 || lastAssetCandidate != asset) return
        val detectedProfile = "$asset — $timeframe"
        if (activeChartProfile != detectedProfile) {
            switchChartProfile(detectedProfile)
            updateStatus(
                "График распознан автоматически: $detectedProfile\\n" +
                    "Загружена отдельная история: ${closedCandleHistory.size()}/35"
            )
        }
    }
    private fun updateChartProfileButton() {
        val button = chartProfileButton ?: return
        val label = "ГРАФИК: $activeChartProfile • " +
            (if (autoProfileDetectionEnabled) "АВТО" else "РУЧНОЙ") + " • СМЕНИТЬ"
        button.post {
            if (chartProfileButton === button) button.text = label
        }
    }

    private fun showChartProfileDialog() {
        val field = EditText(this).apply {
            setSingleLine(true)
            setText(activeChartProfile)
            hint = "Например EUR/USD — S10"
            setSelection(text.length)
        }
        val autoCheck = CheckBox(this).apply {
            text = "Автоматически определять актив и период"
            isChecked = autoProfileDetectionEnabled
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 12, 48, 0)
            addView(field)
            addView(autoCheck)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Профиль графика")
            .setMessage("Выбери профиль вручную или включи автоматическое определение.")
            .setView(content)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Применить", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (autoCheck.isChecked) {
                    autoProfileDetectionEnabled = true
                    chartProfileSettings.edit().putBoolean("auto_profile_detection", true).apply()
                    maybeApplyDetectedProfile()
                    if (detectedAsset.isBlank()) updateStatus("Автоопределение включено. Ожидаем распознавание актива.")
                } else {
                    val selected = field.text.toString().trim()
                    if (selected.length < 3) {
                        field.error = "Укажи актив и таймфрейм"
                        return@setOnClickListener
                    }
                    autoProfileDetectionEnabled = false
                    chartProfileSettings.edit().putBoolean("auto_profile_detection", false).apply()
                    if (selected != activeChartProfile) {
                        switchChartProfile(selected)
                    } else {
                        updateStatus("Ручной профиль закреплён: $activeChartProfile")
                    }
                }
                updateChartProfileButton()
                dialog.dismiss()
            }
        }
        dialog.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        dialog.show()
    }

    private fun switchChartProfile(profile: String) {
        // Profile state is shared with the capture pipeline. Serialize all switches
        // on its handler instead of racing UI-thread changes against frame analysis.
        val handler = captureHandler
        if (handler != null && Looper.myLooper() != handler.looper) {
            handler.post { switchChartProfile(profile) }
            return
        }
        if (profile == activeChartProfile) return
        profileGeneration++
        candleTimerRunning = false
        assetOcrRunning = false
        priceOcrRunning = false
        persistClosedCandleHistory()
        persistMarketTrainingDataset()
        activeChartProfile = profile
        chartProfileSettings.edit().putString("active_profile", profile).apply()
        closedCandleHistory = ClosedCandleHistory(capacity = 200, requiredStableFrames = 3)
        candleCloseHistory = CandleCloseHistory(capacity = 200)
        candleBoundaryCount = 0
        rejectedCloseCount = 0
        lastCloseDecision = "ожидаем первое закрытие"
        ohlcHistory.reset()
        candleBoundaryTracker.reset()
        candleLifecycleGuard.reset()
        lastLifecycleDecision = "ожидаем проверку lifecycle для нового профиля"
        latestStableSnapshot = CandleCloseSnapshotSelector.Snapshot(null, 0, -1, false, -1, activeChartTimeframe)
        pendingFinalCloseSnapshot = null
        previousFrameSignature = null
        stableFrameCount = 0
        priceScaleLevels = emptyList()
        priceScaleReadFrame = -1
        priceScaleStability.reset()
        priceScaleText = "ожидаем чтение шкалы для нового графика"
        loadClosedCandleHistory()
        loadSignalJournal()
        loadManualTradeJournal()
        loadSignalOutcomeAudit()
        loadMarketTrainingDataset()
        updateChartProfileButton()
        invalidateSignalUntilFreshClose("Профиль изменён: сначала дождись нового подтверждённого закрытия")
        updateStatus("Профиль переключён: $activeChartProfile\nИстория этого графика: ${closedCandleHistory.size()}/35\nОжидаем новые подтверждённые закрытия")
    }

    private fun loadClosedCandleHistory() {
        val preferences = candleHistoryPreferences()
        if (activeChartProfile == "По умолчанию — S10" && !preferences.contains("entries")) {
            val legacy = getSharedPreferences("validated_candle_history", MODE_PRIVATE)
            if (legacy.contains("entries")) {
                preferences.edit()
                    .putString("entries", legacy.getString("entries", "[]"))
                    .putInt("boundaryCount", legacy.getInt("boundaryCount", 0))
                    .apply()
            }
        }
        val raw = preferences.getString("entries", "[]") ?: "[]"
        val restored = mutableListOf<ClosedCandleHistory.Entry>()
        runCatching {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                val direction = item.optString("direction", "")
                val candle = OHLCRecognizer.Candle(
                    x = item.optInt("x"),
                    open = item.optDouble("open", Double.NaN),
                    high = item.optDouble("high", Double.NaN),
                    low = item.optDouble("low", Double.NaN),
                    close = item.optDouble("close", Double.NaN),
                    direction = direction
                )
                restored.add(
                    ClosedCandleHistory.Entry(
                        boundaryId = item.optLong("boundaryId"),
                        candle = candle,
                        stableFrames = item.optInt("stableFrames")
                    )
                )
            }
        }.onFailure {
            restored.clear()
        }
        closedCandleHistory.restore(restored)
        candleCloseHistory.restore(closedCandleHistory.snapshot())
        candleBoundaryCount = maxOf(
            preferences.getInt("boundaryCount", 0),
            closedCandleHistory.lastBoundaryId().coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        )
    }

    private fun persistClosedCandleHistory() {
        val array = JSONArray()
        closedCandleHistory.snapshot().forEach { entry ->
            val candle = entry.candle
            array.put(JSONObject().apply {
                put("boundaryId", entry.boundaryId)
                put("stableFrames", entry.stableFrames)
                put("x", candle.x)
                put("open", candle.open)
                put("high", candle.high)
                put("low", candle.low)
                put("close", candle.close)
                put("direction", candle.direction)
            })
        }
        candleHistoryPreferences().edit()
            .putString("entries", array.toString())
            .putInt("boundaryCount", candleBoundaryCount)
            .apply()
    }

    private fun updateSignalExplanation(report: SignalExplanation.Report) {
        val lines = listOf(report.headline) +
            report.supportingFactors.map { "• $it" } +
            report.opposingFactors.map { "• $it" }
        val closes = closedCandleHistory.closes()
        val indicators = TechnicalAnalysis.analyze(closes)
        val indicatorLines = if (indicators.rsi14 == null || indicators.ema9 == null ||
            indicators.ema21 == null || indicators.macd == null || indicators.macdSignal == null
        ) {
            listOf("Индикаторы: недостаточно данных (${closes.size}/35 закрытий)")
        } else {
            val emaVote = indicators.emaVote
            val macdVote = indicators.macdVote
            val rsiVote = indicators.rsiVote
            val priceVote = indicators.priceActionSignal
            val buyVotes = listOf(emaVote, macdVote, rsiVote, priceVote)
                .count { it == TechnicalAnalysis.Signal.UP }
            val sellVotes = listOf(emaVote, macdVote, rsiVote, priceVote)
                .count { it == TechnicalAnalysis.Signal.DOWN }
            fun voteLabel(vote: TechnicalAnalysis.Signal): String = when (vote) {
                TechnicalAnalysis.Signal.UP -> "BUY ✓"
                TechnicalAnalysis.Signal.DOWN -> "SELL ✓"
                TechnicalAnalysis.Signal.NONE -> "нейтрально"
            }
            listOf(
                "ДИАГНОСТИКА ГОЛОСОВ (те же правила, что у сигнала)",
                "EMA 9/21: ${voteLabel(emaVote)}",
                "MACD: ${voteLabel(macdVote)}",
                "RSI ${"%.1f".format(indicators.rsi14)}: ${voteLabel(rsiVote)}",
                "Движение цены: ${voteLabel(priceVote)}",
                "ИТОГО: BUY $buyVotes/4 • SELL $sellVotes/4",
                "EMA 9: ${"%.6f".format(indicators.ema9)} • EMA 21: ${"%.6f".format(indicators.ema21)}",
                "MACD: ${"%.6f".format(indicators.macd)} • сигнал: ${"%.6f".format(indicators.macdSignal)}",
                "Закрытых свечей: ${closes.size}"
            )
        }
        // Keep ML input on the same uninterrupted candle suffix as indicators/signals.
        // Missing timer boundaries must not make non-adjacent closes look consecutive.
        val historyEntries = closedCandleHistory.analysisSnapshot()
        val marketFeatures = MarketFeatureExtractor.extract(historyEntries)
        // Keep ML training isolated to the active asset/timeframe profile.
        val profileTrainingEntries = marketTrainingDataset.snapshot()
            .filter { it.profile == activeChartProfile }
        val featureLines = if (!marketFeatures.ready) {
            listOf("РЫНОЧНЫЕ ПРИЗНАКИ: ожидание данных (${marketFeatures.candleCount}/${MarketFeatureExtractor.MIN_CANDLES})")
        } else {
            val features = marketFeatures.featureMap()
            listOf(
                "ТЕХНИЧЕСКАЯ ОСНОВА ДЛЯ ML (пока без влияния на сигнал)",
                marketFeatures.summary,
                "Обучающая выборка: ${profileTrainingEntries.size} размечено • ${if (marketTrainingDataset.pendingSnapshot()?.profile == activeChartProfile) "1 ожидает исхода" else "нет ожидающего"}",
                "Тренд-эффективность: ${"%.2f".format(features["trend_efficiency_10"] ?: 0f)} • волатильность: ${"%.5f".format(features["volatility_10"] ?: 0f)}",
                "EMA gap/ATR: ${"%.2f".format(features["ema_gap_atr"] ?: 0f)} • MACD hist/ATR: ${"%.2f".format(features["macd_hist_atr"] ?: 0f)}",
                "Свечи за 10: BUY ${"%.0f".format((features["bullish_ratio_10"] ?: 0f) * 10)} • SELL ${"%.0f".format((features["bearish_ratio_10"] ?: 0f) * 10)}"
            )
        }
        val aiPrediction = MarketAiModel.evaluateAndPredict(
            profileTrainingEntries,
            if (marketFeatures.ready) marketFeatures.features.toList() else emptyList()
        )
        val quality = SignalQualityAssessment.evaluate(report, aiPrediction)
        val qualityLines = listOf(
            "ОЦЕНКА СОГЛАСОВАННОСТИ (не вероятность выигрыша)",
            quality.score?.let { "${quality.label}: $it/100" } ?: quality.label
        ) + quality.details
        val proposedDirection = when {
            report.isActionable && report.headline.startsWith("BUY:") -> SignalJournal.Direction.BUY
            report.isActionable && report.headline.startsWith("SELL:") -> SignalJournal.Direction.SELL
            else -> SignalJournal.Direction.NONE
        }
        val manualOutcomeModel = ManualOutcomeModel.evaluate(
            manualTradeJournal,
            if (marketFeatures.ready) marketFeatures.features.toList() else emptyList(),
            proposedDirection
        )
        val manualOutcomeLines = if (manualOutcomeModel.ready) {
            listOf(
                "МОДЕЛЬ ПО ТВОИМ РЕАЛЬНЫМ ОТМЕТКАМ (экспериментальная, не гарантия)",
                "Оценка модели WIN (не откалибрована; это не шанс выигрыша): ${"%.1f".format(Locale.US, manualOutcomeModel.probabilityWin!! * 100)}%",
                "Проверка: ${"%.1f".format(Locale.US, manualOutcomeModel.balancedAccuracy!! * 100)}% balanced accuracy • ${manualOutcomeModel.validationCount} новых сделок",
                manualOutcomeModel.status
            )
        } else {
            listOf(
                "МОДЕЛЬ ПО ТВОИМ РЕАЛЬНЫМ ОТМЕТКАМ: пока не допущена",
                "Размечено со снимками: ${manualOutcomeModel.sampleCount}/60 WIN/LOSS",
                manualOutcomeModel.status
            )
        }
        val aiLines = if (aiPrediction.ready) {
            listOf(
                "ЛОКАЛЬНЫЙ ИИ (экспериментальная оценка, не меняет сигнал)",
                "Оценка направления следующей свечи (не откалибрована): BUY ${"%.1f".format(aiPrediction.probabilityUp!! * 100)}% • SELL ${"%.1f".format(aiPrediction.probabilityDown!! * 100)}%",
                "Уверенность модели (не вероятность): ${"%.1f".format(aiPrediction.confidence!! * 100)}% • проверка: ${"%.1f".format(aiPrediction.validationBalancedAccuracy!! * 100)}% balanced accuracy",
                aiPrediction.status
            )
        } else {
            listOf(
                "ЛОКАЛЬНЫЙ ИИ: пока не допущен к оценке",
                aiPrediction.status,
                "Обучающих примеров: ${profileTrainingEntries.size} • требуется минимум 80 направленных исходов и успешная проверка"
            )
        }
        val lastClose = historyEntries.lastOrNull()
        val closeInfo = if (lastClose == null) {
            "Последнее принятое закрытие: отсутствует"
        } else {
            "Последнее принятое закрытие: №${lastClose.boundaryId} • close ${"%.6f".format(lastClose.candle.close)} • стабильных кадров: ${lastClose.stableFrames}"
        }
        val externalLines = externalQuoteLines(lastClose)
        val text = (lines + listOf("График: $activeChartProfile") + indicatorLines + featureLines + aiLines + qualityLines + manualOutcomeLines + closeInfo + externalLines).joinToString("\n")
        explanationTextView?.post {
            if (explanationTextView?.text?.toString() != text) {
                explanationTextView?.text = text
            }
        }
    }
    private fun lastSignalSummary(): String {
        val last = signalJournal.lastOrNull {
            it.direction == SignalJournal.Direction.BUY ||
                it.direction == SignalJournal.Direction.SELL
        } ?: return "пока не было"
        val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
            .format(Date(last.timestampMillis))
        return "${last.direction.name} в $time"
    }

    private fun signalOutcomePreferences() =
        getSharedPreferences("signal_outcome_audit_${profileStorageKey(activeChartProfile)}", MODE_PRIVATE)

    private fun loadSignalOutcomeAudit() {
        val restored = mutableListOf<SignalOutcomeAudit.Entry>()
        var pending: SignalOutcomeAudit.Pending? = null
        runCatching {
            val array = JSONArray(signalOutcomePreferences().getString("entries", "[]") ?: "[]")
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                restored.add(SignalOutcomeAudit.Entry(
                    item.optLong("boundaryId"), item.optLong("timestampMillis"),
                    SignalOutcomeAudit.Direction.valueOf(item.getString("direction")),
                    item.optDouble("entryClose", Double.NaN), item.optLong("exitBoundaryId"),
                    item.optLong("exitTimestampMillis"), item.optDouble("exitClose", Double.NaN),
                    SignalOutcomeAudit.Outcome.valueOf(item.getString("outcome")), item.optString("reason", "")
                ))
            }
            signalOutcomePreferences().getString("pending", null)?.takeIf { it.isNotBlank() }?.let { raw ->
                val item = JSONObject(raw)
                pending = SignalOutcomeAudit.Pending(
                    item.optLong("boundaryId"), item.optLong("timestampMillis"),
                    SignalOutcomeAudit.Direction.valueOf(item.getString("direction")),
                    item.optDouble("entryClose", Double.NaN), item.optString("reason", "")
                )
            }
        }.onFailure { restored.clear(); pending = null }
        signalOutcomeAudit.restore(restored, pending)
    }

    private fun persistSignalOutcomeAudit() {
        val array = JSONArray()
        signalOutcomeAudit.snapshot().forEach { entry ->
            array.put(JSONObject().apply {
                put("boundaryId", entry.boundaryId); put("timestampMillis", entry.timestampMillis)
                put("direction", entry.direction.name); put("entryClose", entry.entryClose)
                put("exitBoundaryId", entry.exitBoundaryId); put("exitTimestampMillis", entry.exitTimestampMillis)
                put("exitClose", entry.exitClose); put("outcome", entry.outcome.name); put("reason", entry.reason)
            })
        }
        val pending = signalOutcomeAudit.pendingSnapshot()?.let { item ->
            JSONObject().apply {
                put("boundaryId", item.boundaryId); put("timestampMillis", item.timestampMillis)
                put("direction", item.direction.name); put("entryClose", item.entryClose); put("reason", item.reason)
            }.toString()
        }
        signalOutcomePreferences().edit().putString("entries", array.toString()).putString("pending", pending).apply()
    }

    private fun loadSignalJournal() {
        signalJournal.clear()
        val raw = journalPreferences().getString("entries", "[]") ?: "[]"
        runCatching {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                val direction = runCatching {
                    SignalJournal.Direction.valueOf(item.optString("direction", "NONE"))
                }.getOrDefault(SignalJournal.Direction.NONE)
                val featuresJson = item.optJSONArray("features")
                val features = if (featuresJson == null) emptyList() else (0 until featuresJson.length()).map { index -> featuresJson.optDouble(index, Double.NaN).toFloat() }
                signalJournal.add(SignalJournal.Entry(item.optLong("boundaryId"), item.optLong("timestampMillis"), direction, item.optString("reason", ""), features))
            }
        }
        signalJournal.sortBy { it.timestampMillis }
    }

    private fun recordJournalEntry(entry: SignalJournal.Entry) {
        val updated = SignalJournal.append(signalJournal, entry)
        signalJournal.clear()
        signalJournal.addAll(updated)
        val array = JSONArray()
        signalJournal.forEach { item ->
            array.put(JSONObject().apply {
                put("boundaryId", item.boundaryId)
                put("timestampMillis", item.timestampMillis)
                put("direction", item.direction.name)
                put("reason", item.reason)
                put("features", JSONArray(item.features))
            })
        }
        journalPreferences().edit().putString("entries", array.toString()).apply()
    }

    private fun loadManualTradeJournal() {
        manualTradeJournal.clear()
        val raw = manualTradePreferences().getString("entries", "[]") ?: "[]"
        runCatching {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                manualTradeJournal.add(ManualTradeJournal.Entry(
                    item.optLong("signalBoundaryId"), item.optLong("timestampMillis"),
                    SignalJournal.Direction.valueOf(item.getString("direction")),
                    ManualTradeJournal.Outcome.valueOf(item.getString("outcome")),
                    item.optJSONArray("features")?.let { values -> (0 until values.length()).map { index -> values.optDouble(index, Double.NaN).toFloat() } } ?: emptyList()
                ))
            }
        }.onFailure { manualTradeJournal.clear() }
        manualTradeJournal.sortBy { it.timestampMillis }
    }

    private fun recordManualTradeOutcome(outcome: ManualTradeJournal.Outcome) {
        val available = ManualTradeJournal.unrecordedSignals(signalJournal, manualTradeJournal)
        if (available.isEmpty()) {
            updateStatus("Нет неразмеченных BUY/SELL. Сначала дождись нового сигнала.")
            return
        }
        val formatter = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        val labels = available.map { signal ->
            "${signal.direction.name} • ${formatter.format(Date(signal.timestampMillis))} • сигнал №${signal.boundaryId}"
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("К какому сигналу относится результат?")
            .setItems(labels) { _, which ->
                available.getOrNull(which)?.let { selected ->
                    saveManualTradeOutcome(selected, outcome)
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun saveManualTradeOutcome(
        signal: SignalJournal.Entry,
        outcome: ManualTradeJournal.Outcome
    ) {
        val entry = ManualTradeJournal.Entry(
            signal.boundaryId, System.currentTimeMillis(), signal.direction, outcome, signal.features
        )
        val updated = ManualTradeJournal.append(manualTradeJournal, entry)
        if (updated.lastOrNull()?.signalBoundaryId != entry.signalBoundaryId) {
            updateStatus("Этот сигнал уже размечен или запись некорректна.")
            return
        }
        manualTradeJournal.clear()
        manualTradeJournal.addAll(updated)
        val array = JSONArray()
        manualTradeJournal.forEach { item -> array.put(JSONObject().apply {
            put("signalBoundaryId", item.signalBoundaryId); put("timestampMillis", item.timestampMillis)
            put("direction", item.direction.name); put("outcome", item.outcome.name)
            put("features", JSONArray(item.features))
        }) }
        manualTradePreferences().edit().putString("entries", array.toString()).apply()
        journalSummaryText?.text = buildJournalSummary()
        updateStatus(if (entry.features.size == MarketFeatureExtractor.FEATURE_COUNT) {
            "Результат привязан к сигналу №${signal.boundaryId}: ${entry.direction.name} • ${entry.outcome.name}. Снимок сохранён."
        } else {
            "Результат привязан к сигналу №${signal.boundaryId}, но без полного снимка признаков; в обучение он не попадёт."
        })
    }

    private fun buildJournalSummary(): String {
        val summary = SignalJournal.summarize(signalJournal)
        val formatter = SimpleDateFormat("dd.MM HH:mm:ss", Locale.getDefault())
        val recent = signalJournal.takeLast(8).asReversed().joinToString("\n") { entry ->
            "${formatter.format(Date(entry.timestampMillis))} • ${entry.direction.name} • ${entry.reason}"
        }
        val buy = signalOutcomeAudit.stats(SignalOutcomeAudit.Direction.BUY)
        val sell = signalOutcomeAudit.stats(SignalOutcomeAudit.Direction.SELL)
        val all = signalOutcomeAudit.stats()
        val manualBuy = ManualTradeJournal.summarize(manualTradeJournal, SignalJournal.Direction.BUY)
        val manualSell = ManualTradeJournal.summarize(manualTradeJournal, SignalJournal.Direction.SELL)
        val manualAll = ManualTradeJournal.summarize(manualTradeJournal)
        // Compare BUY and SELL separately: pooling directions can hide opposite effects.
        val volatilityBuySplit = ManualTradeJournal.splitByFeature(manualTradeJournal, 8, "волатильность BUY", SignalJournal.Direction.BUY)
        val volatilitySellSplit = ManualTradeJournal.splitByFeature(manualTradeJournal, 8, "волатильность SELL", SignalJournal.Direction.SELL)
        val trendBuySplit = ManualTradeJournal.splitByFeature(manualTradeJournal, 9, "эффективность тренда BUY", SignalJournal.Direction.BUY)
        val trendSellSplit = ManualTradeJournal.splitByFeature(manualTradeJournal, 9, "эффективность тренда SELL", SignalJournal.Direction.SELL)
        fun manualLine(label: String, stats: ManualTradeJournal.Stats): String {
            val rate = stats.winRate?.let { "${"%.1f".format(Locale.US, it * 100)}%" } ?: "—"
            return "$label: ${stats.wins} WIN • ${stats.losses} LOSS • ${stats.draws} DRAW • WIN rate $rate (${stats.decisiveTotal} сделок без DRAW)"
        }
        fun splitLine(split: ManualTradeJournal.FeatureSplit): String {
            val threshold = split.threshold?.let { "%.4f".format(Locale.US, it) } ?: "нет данных"
            val sampleNote = if (ManualTradeJournal.hasComparableSplitSample(split)) "" else
                " • МАЛО ДАННЫХ: нужно минимум 5 WIN/LOSS в каждой группе"
            return "${split.featureName} (медиана $threshold)$sampleNote: ≤ — ${manualLine("≤", split.lowerOrEqual)}; > — ${manualLine(">", split.above)}"
        }
        fun line(label: String, stats: SignalOutcomeAudit.Stats): String {
            val rate = stats.winRate?.let { "${"%.1f".format(Locale.US, it * 100)}%" } ?: "—"
            return "$label: ${stats.wins} WIN • ${stats.losses} LOSS • ${stats.draws} DRAW • точность $rate"
        }
        return "ЖУРНАЛ СИГНАЛОВ\n" +
            "Всего записей: ${summary.total}\n" +
            "BUY: ${summary.buys} • SELL: ${summary.sells} • НЕТ СИГНАЛА: ${summary.noSignals}\n" +
            "ОЦЕНКА ПО СЛЕДУЮЩЕЙ СВЕЧЕ (НЕ результат брокерской сделки)\n" +
            line("BUY", buy) + "\n" + line("SELL", sell) + "\n" + line("ВСЕ", all) + "\n" +
            "Экспирация, спред и выплата не учитываются.\n" +
            "МОИ РЕАЛЬНЫЕ СДЕЛКИ (результат отмечен вручную)\n" +
            manualLine("BUY", manualBuy) + "\n" + manualLine("SELL", manualSell) + "\n" + manualLine("ВСЕ", manualAll) + "\n" +
            "Записей реальных сделок: ${manualAll.total}. Один результат на один сигнал.\n" +
            "РАЗБОР УСЛОВИЙ (полные снимки; порог — медиана выборки, не прогноз):\n" +
            splitLine(volatilityBuySplit) + "\n" +
            splitLine(volatilitySellSplit) + "\n" +
            splitLine(trendBuySplit) + "\n" +
            splitLine(trendSellSplit) + "\n" +
            (if (signalOutcomeAudit.pendingSnapshot() != null) "Ожидает следующего закрытия для оценки.\n" else "") +
            (if (recent.isBlank()) "Пока нет записей." else "Последние события:\n$recent")
    }

    private fun updateStatus(message: String) {
        val readable = message.replace("\\n", "\n")
        statusText?.post { statusText?.text = readable }
    }

    private fun updateDetails(message: String) {
        // Не присваиваем TextView тот же текст на каждом кадре: это вызывает мигание.
        if (message == lastRenderedDetails) return
        lastRenderedDetails = message
        val readable = message.replace("\\n", "\n")
        detailText?.post {
            if (detailText?.text?.toString() != readable) detailText?.text = readable
        }
    }

    private fun updateCapture(message: String) {
        captureText?.post { captureText?.text = message }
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
        mainHandler.removeCallbacks(captureWatchdog)

        // Stop new callbacks before tearing down the HandlerThread. Unregistering
        // after quitSafely() leaves a window where MediaProjection can dispatch
        // onStop/onImageAvailable into a looper that is already shutting down.
        imageReader?.setOnImageAvailableListener(null, null)
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null

        val activeProjection = projection
        val callback = projectionCallback
        if (activeProjection != null && callback != null) {
            runCatching { activeProjection.unregisterCallback(callback) }
        }
        projectionCallback = null
        activeProjection?.let { runCatching { it.stop() } }
        projection = null

        externalQuoteExecutor?.shutdownNow()
        externalQuoteExecutor = null
        externalQuote = null
        captureThread?.quitSafely()
        captureThread = null
        captureHandler = null
        panel?.let { view -> runCatching { windowManager?.removeView(view) } }
        panel = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
