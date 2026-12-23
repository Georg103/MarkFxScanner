package com.markfx.scanner
import org.junit.Assert.assertTrue
import org.junit.Test
class MarketStructureAnalyzerTest {
 private fun entry(id:Long,open:Double,high:Double,low:Double,close:Double)=ClosedCandleHistory.Entry(id,OHLCRecognizer.Candle(id.toInt(),open,high,low,close,if(close>=open)"бычья" else "медвежья"),3)
 @Test fun ignoresDiscontinuousHistory(){
  val entries=(1L..9L).map{id->val p=10.0+id*.1;entry(if(id==9L)11L else id,p,p+.2,p-.2,p+.05)}
  assertTrue(MarketStructureAnalyzer.analyze(entries).isEmpty())
 }
 @Test fun rejectsInvalidOhlc(){
  val entries=(1L..9L).map{id->entry(id,10.0,9.0,8.0,10.5)}
  assertTrue(MarketStructureAnalyzer.analyze(entries).isEmpty())
 }
}