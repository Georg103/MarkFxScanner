package com.markfx.scanner
import org.junit.Assert.assertTrue
import org.junit.Test
class MarketGeometryAnalyzerTest {
 private fun entry(id:Long,open:Double,high:Double,low:Double,close:Double)=ClosedCandleHistory.Entry(id,OHLCRecognizer.Candle(id.toInt(),open,high,low,close,if(close>=open)"бычья" else "медвежья"),3)
 @Test fun rejectsHistoryAcrossCaptureGap(){val rows=(1L..20L).map{id->val p=100.0+id*.2;entry(if(id==20L)21L else id,p,p+.3,p-.3,p+.1)};assertTrue(MarketGeometryAnalyzer.analyze(rows).isEmpty())}
 @Test fun rejectsInvalidOhlc(){val rows=(1L..20L).map{id->entry(id,100.0,99.0,98.0,100.5)};assertTrue(MarketGeometryAnalyzer.analyze(rows).isEmpty())}
 @Test fun flatSequenceDoesNotInventPatternsOrLevels(){val rows=(1L..20L).map{id->entry(id,100.0,100.2,99.8,100.0)};assertTrue(MarketGeometryAnalyzer.analyze(rows).isEmpty())}
}