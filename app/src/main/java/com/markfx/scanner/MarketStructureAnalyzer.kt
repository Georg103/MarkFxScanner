package com.markfx.scanner
import kotlin.math.abs
import kotlin.math.max
object MarketStructureAnalyzer {
 enum class Bias { UP, DOWN, NEUTRAL }
 data class Finding(val name:String,val bias:Bias,val explanation:String)
 private data class Bar(val high:Double,val low:Double,val close:Double){ val range get()=high-low }
 private data class Pivot(val index:Int,val price:Double)
 fun analyze(entries:List<ClosedCandleHistory.Entry>):List<Finding>{
  if(entries.size<9)return emptyList()
  val recent=entries.takeLast(30)
  if(recent.zipWithNext().any{(a,b)->b.boundaryId!=a.boundaryId+1L})return emptyList()
  val bars=recent.map{Bar(it.candle.high,it.candle.low,it.candle.close)}
  if(bars.any{!it.high.isFinite()||!it.low.isFinite()||!it.close.isFinite()||it.high<=it.low||it.close<it.low||it.close>it.high})return emptyList()
  val ranges=bars.map{it.range}.sorted();val medianRange=ranges[ranges.size/2]
  if(medianRange<=0.0)return emptyList()
  val tolerance=max(medianRange*0.65,1e-12)
  val highs=mutableListOf<Pivot>();val lows=mutableListOf<Pivot>()
  for(i in 2 until bars.lastIndex-1){
   val b=bars[i];val ns=bars.subList(i-2,i+3).filterIndexed{index,_->index!=2}
   if(ns.all{b.high>=it.high}&&ns.any{b.high>it.high})highs.add(Pivot(i,b.high))
   if(ns.all{b.low<=it.low}&&ns.any{b.low<it.low})lows.add(Pivot(i,b.low))
  }
  val out=mutableListOf<Finding>()
  if(highs.size>=2&&lows.size>=2){
   val h1=highs[highs.lastIndex-1];val h2=highs.last();val l1=lows[lows.lastIndex-1];val l2=lows.last()
   if(h2.price>h1.price+tolerance*.25&&l2.price>l1.price+tolerance*.25)out.add(Finding("Восходящая структура HH/HL",Bias.UP,"Локальные максимумы и минимумы повышаются"))
   else if(h2.price<h1.price-tolerance*.25&&l2.price<l1.price-tolerance*.25)out.add(Finding("Нисходящая структура LH/LL",Bias.DOWN,"Локальные максимумы и минимумы понижаются"))
  }
  if(highs.size>=2){
   val a=highs[highs.lastIndex-1];val b=highs.last();val neck=bars.subList(a.index+1,b.index).minOfOrNull{it.low}
   if(b.index-a.index>=3&&abs(a.price-b.price)<=tolerance&&neck!=null){
    val ok=bars.last().close<neck-medianRange*.12
    out.add(Finding(if(ok)"Двойная вершина подтверждена" else "Возможная двойная вершина",if(ok)Bias.DOWN else Bias.NEUTRAL,if(ok)"Закрытие пробило минимум между вершинами" else "Два близких максимума; пробой основания не подтверждён"))
   }
  }
  if(lows.size>=2){
   val a=lows[lows.lastIndex-1];val b=lows.last();val neck=bars.subList(a.index+1,b.index).maxOfOrNull{it.high}
   if(b.index-a.index>=3&&abs(a.price-b.price)<=tolerance&&neck!=null){
    val ok=bars.last().close>neck+medianRange*.12
    out.add(Finding(if(ok)"Двойное дно подтверждено" else "Возможное двойное дно",if(ok)Bias.UP else Bias.NEUTRAL,if(ok)"Закрытие пробило максимум между минимумами" else "Два близких минимума; пробой основания не подтверждён"))
   }
  }
  val last=bars.last();val ph=highs.lastOrNull{it.index<bars.lastIndex-1};val pl=lows.lastOrNull{it.index<bars.lastIndex-1}
  if(ph!=null){
   if(last.close>ph.price+medianRange*.12)out.add(Finding("Пробой сопротивления закрытием",Bias.UP,"Свеча закрылась выше локального максимума"))
   else if(last.high>ph.price+medianRange*.12&&last.close<ph.price)out.add(Finding("Ложный пробой вверх / сбор ликвидности",Bias.DOWN,"Максимум вышел выше уровня, но закрытие вернулось под него"))
  }
  if(pl!=null){
   if(last.close<pl.price-medianRange*.12)out.add(Finding("Пробой поддержки закрытием",Bias.DOWN,"Свеча закрылась ниже локального минимума"))
   else if(last.low<pl.price-medianRange*.12&&last.close>pl.price)out.add(Finding("Ложный пробой вниз / сбор ликвидности",Bias.UP,"Минимум вышел ниже уровня, но закрытие вернулось над ним"))
  }
  return out.distinctBy{it.name}
 }
}