package com.markfx.scanner
import kotlin.math.abs
/** Контекстные фигуры: каналы, флаги/вымпелы, зоны уровней и коррекции Фибоначчи. */
object MarketGeometryAnalyzer {
 enum class Bias { UP, DOWN, NEUTRAL }
 data class Finding(val name:String,val bias:Bias,val explanation:String)
 private data class Pivot(val index:Int,val price:Double)
 fun analyze(entries:List<ClosedCandleHistory.Entry>):List<Finding>{
  if(entries.size<12)return emptyList()
  val data=entries.takeLast(30)
  if(data.zipWithNext().any{(a,b)->b.boundaryId!=a.boundaryId+1L})return emptyList()
  val c=data.map{it.candle}
  if(c.any{!it.open.isFinite()||!it.high.isFinite()||!it.low.isFinite()||!it.close.isFinite()||it.high<=it.low||it.open !in it.low..it.high||it.close !in it.low..it.high})return emptyList()
  val ranges=c.map{it.high-it.low}.sorted();val median=ranges[ranges.size/2];if(median<=0.0)return emptyList()
  val highs=pivots(c,true);val lows=pivots(c,false);val out=mutableListOf<Finding>()
  channel(highs,lows,median,out);flag(c,median,out);zones(highs,lows,median,out);fib(c,median,out)
  return out.distinctBy{it.name}
 }
 private fun pivots(c:List<OHLCRecognizer.Candle>,high:Boolean):List<Pivot>{val out=mutableListOf<Pivot>();for(i in 1 until c.lastIndex){val v=if(high)c[i].high else c[i].low;val a=if(high)c[i-1].high else c[i-1].low;val b=if(high)c[i+1].high else c[i+1].low;if(if(high)v>=a&&v>b else v<=a&&v<b)out.add(Pivot(i,v))};return out}
 private fun slope(p:List<Pivot>)=if(p.size<2)0.0 else (p.last().price-p.first().price)/(p.last().index-p.first().index).coerceAtLeast(1)
 private fun channel(h:List<Pivot>,l:List<Pivot>,m:Double,out:MutableList<Finding>){if(h.size<3||l.size<3)return;val u=h.takeLast(3);val d=l.takeLast(3);val su=slope(u);val sd=slope(d);val tol=m*.18;if(abs(su-sd)>tol)return;val top=u.map{it.price-su*it.index}.average();val bottom=d.map{it.price-sd*it.index}.average();if(top<=bottom||top-bottom<m*1.2)return;val name=when{su>tol*.15->"Восходящий канал";su < -tol*.15->"Нисходящий канал";else->"Горизонтальный канал"};out.add(Finding(name,Bias.NEUTRAL,"Границы примерно параллельны; канал задаёт контекст, но не направление входа"))}
 private fun flag(c:List<OHLCRecognizer.Candle>,m:Double,out:MutableList<Finding>){if(c.size<12)return;val pole=c.subList(c.size-12,c.size-7);val cons=c.takeLast(6);val move=pole.last().close-pole.first().open;if(abs(move)<m*3.0)return;val up=move>0.0;val height=abs(move);val top=cons.maxOf{it.high};val bottom=cons.minOf{it.low};val retrace=if(up)(pole.last().close-bottom)/height else(top-pole.last().close)/height;if(top<=bottom||retrace !in 0.0..0.65||top-bottom>height*.8)return;val a=cons.take(3);val b=cons.takeLast(3);val narrowing=(b.maxOf{it.high}-b.minOf{it.low})<(a.maxOf{it.high}-a.minOf{it.low})*.82;val bias=if(up&&c.last().close>top+m*.12)Bias.UP else if(!up&&c.last().close<bottom-m*.12)Bias.DOWN else Bias.NEUTRAL;val label=if(narrowing)"Вымпел" else "Флаг";out.add(Finding(if(bias==Bias.NEUTRAL)"Возможный "+label else label+": пробой по импульсу",bias,if(bias==Bias.NEUTRAL)"После импульса возникла консолидация; пробой закрытием не подтверждён" else "Пробой консолидации закрытием подтверждён по направлению импульса"))}
 private fun zones(h:List<Pivot>,l:List<Pivot>,m:Double,out:MutableList<Finding>){fun cluster(p:List<Pivot>)=p.takeLast(6).groupBy{(it.price/(m*.65)).toLong()}.values.maxByOrNull{it.size}.orEmpty();if(cluster(h).size>=2)out.add(Finding("Зона сопротивления",Bias.NEUTRAL,"Несколько локальных максимумов сосредоточены в одной ценовой области"));if(cluster(l).size>=2)out.add(Finding("Зона поддержки",Bias.NEUTRAL,"Несколько локальных минимумов сосредоточены в одной ценовой области"))}
 private fun fib(c:List<OHLCRecognizer.Candle>,m:Double,out:MutableList<Finding>){val w=c.takeLast(20);val hi=w.indices.maxByOrNull{w[it].high}?:return;val lo=w.indices.minByOrNull{w[it].low}?:return;val high=w[hi].high;val low=w[lo].low;val span=high-low;if(span<m*4.0||hi==lo)return;val levels=if(lo<hi)listOf(high-span*.382,high-span*.5,high-span*.618)else listOf(low+span*.382,low+span*.5,low+span*.618);val price=c.last().close;val index=levels.indices.minByOrNull{abs(price-levels[it])}?:return;if(abs(price-levels[index])<=m*.35){val label=listOf("38,2%","50%","61,8%")[index];out.add(Finding("Уровень Фибоначчи "+label,Bias.NEUTRAL,"Цена рядом с коррекцией "+label+" последнего локального импульса; уровень не является самостоятельным сигналом"))}}
}