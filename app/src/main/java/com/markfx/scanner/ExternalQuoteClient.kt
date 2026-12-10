package com.markfx.scanner

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Read-only external quote adapter. The provider feed is indicative and is never
 * used to create or modify the scanner's BUY/SELL decision.
 */
object ExternalQuoteClient {
    data class Quote(
        val symbol: String,
        val bid: Double,
        val ask: Double,
        val mid: Double,
        val source: String,
        val marketState: String,
        val stale: Boolean,
        val quoteAgeSeconds: Long,
        val timestamp: String
    )

    fun fetch(symbol: String): Quote {
        require(symbol.matches(Regex("[A-Z]{6}|(BTC|ETH|LTC|XRP|BCH|ADA|SOL|DOT|DOGE)(USD|EUR|GBP)"))) {
            "unsupported symbol"
        }
        val connection = (URL("https://biquote.io/api/$symbol?allowStale=false").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5000
            readTimeout = 5000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "MarkFXScanner/1.0")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(body)
            val bid = json.optDouble("bid", Double.NaN)
            val ask = json.optDouble("ask", Double.NaN)
            val mid = json.optDouble("mid", Double.NaN)
            if (!bid.isFinite() || !ask.isFinite() || !mid.isFinite() ||
                bid <= 0.0 || ask <= 0.0 || mid <= 0.0 || ask < bid
            ) throw IllegalStateException("invalid quote payload")
            return Quote(
                symbol = json.optString("symbol", symbol),
                bid = bid,
                ask = ask,
                mid = mid,
                source = json.optString("source", "внешний поставщик"),
                marketState = json.optString("marketState", "unknown"),
                stale = json.optBoolean("stale", true),
                quoteAgeSeconds = json.optLong("quoteAgeSeconds", Long.MAX_VALUE),
                timestamp = json.optString("timestamp", "")
            )
        } finally {
            connection.disconnect()
        }
    }
}
