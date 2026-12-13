@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package dev.littleoften

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.*
import kotlinx.datetime.*

@Composable fun ProgressScreen(run:GoalRun,today:Long,preferences:Preferences,note:String="Every logged action belongs to this run. Points never carry into the next one.",onDay:(Long)->Unit) {
 val ended=run.ended(today)
 PageColumn {
  Space(12)
  Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally) {
   Muted(if(ended) "A chapter to keep" else "A little, often",size=14)
   Space(12)
   Heading(run.title,size=30)
   Space(12)
   Muted("${pointText(run.total)} gathered. ${pointText((run.target-run.total).coerceAtLeast(0))} to your target.",size=14)
   Space(6)
   Muted("${periodLabel(run)} · ${run.target} point target",size=12)
  }
  Space(24)
  Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.Bottom) {
   Heading(if(ended) "Your progress" else "Your pace",size=24)
   val elapsed=run.elapsed(today)
   val planned=run.target.toDouble()*elapsed/run.duration
   Muted(when {run.total>=run.target->"Target reached";ended->"Run ended";today<run.start->"Starts ${shortDate(run.start)}";run.total+0.5>=planned->"On pace";else->"Room to grow"},size=12)
  }
  Space(16)
  PaceVisual(run,today)
  Space(16)
  Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
   LegendItem("Earned points",dashed=false)
   LegendItem("Target pace",dashed=true)
  }
  if(run.entries.isEmpty()) {Space(20); Muted(if(today<run.start) "Your run begins ${fullDate(run.start)}. You can log your first action then." else "Your first action starts the story. Each point will appear here.",size=13)}
  Space(24)
  Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(16.dp)) {
   Column(Modifier.weight(1f),horizontalAlignment=Alignment.CenterHorizontally) {
    Heading(if(ended) "${run.total.toLong()*100/run.target}%" else "${run.remainingDays(today)}",size=30)
    Muted(if(ended) "of your target" else "days, including today",size=12)
   }
   Column(Modifier.weight(1f),horizontalAlignment=Alignment.CenterHorizontally) {
    Heading(if(ended) decimal(run.total.toDouble()/run.duration) else decimal(run.neededPerDay(today)),size=30)
    Muted(if(ended) "points per day" else "points / day needed",size=12)
   }
  }
  Space(28); HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant); Space(24)
  RunCalendar(run,today,preferences.mondayFirst,onDay)
  Space(32); HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant); Space(24)
  Heading("Daily distribution",size=28)
  Space(8)
  val elapsed=run.elapsed(today)
  Muted(if(elapsed==0) "Your daily rhythm will appear once your run starts." else "The shape of your $elapsed ${if(elapsed==1) "day" else "days"} so far.",size=13)
  Space(24)
  run.distribution(today).forEachIndexed { bucket,n ->
   Row(Modifier.fillMaxWidth().padding(bottom=18.dp).semantics(mergeDescendants=true){contentDescription="${if(bucket==5) "5 or more" else bucket} points: $n days"},verticalAlignment=Alignment.CenterVertically) {
    Box(Modifier.width(54.dp)) {Muted(if(bucket==5) "5+ pts" else "$bucket ${if(bucket==1) "pt" else "pts"}",size=13)}
    Box(Modifier.weight(1f).height(8.dp).background(MaterialTheme.colorScheme.primary.copy(alpha=.08f),CircleShape)) {
     if(n>0) Box(Modifier.fillMaxWidth(n.toFloat()/elapsed.coerceAtLeast(1)).fillMaxHeight().background(MaterialTheme.colorScheme.primary,CircleShape))
    }
    Box(Modifier.width(64.dp),contentAlignment=Alignment.CenterEnd) {Muted("$n ${if(n==1) "day" else "days"}",size=12)}
   }
  }
  Space(16)
  val active=run.entries.map{it.day}.distinct().size
  InfoNote("$active active ${if(active==1) "day" else "days"} · ${run.entries.size} ${if(run.entries.size==1) "entry" else "entries"}\n$note")
 }
}
/** A legend entry with a short sample of its chart line (drawn, so it needs no special glyphs in the font). */
@Composable private fun LegendItem(label:String,dashed:Boolean) {
 val color=MaterialTheme.colorScheme.onSurfaceVariant
 Row(verticalAlignment=Alignment.CenterVertically) {
  Canvas(Modifier.size(width=14.dp,height=8.dp)) {
   val y=size.height/2
   drawLine(color,Offset(0f,y),Offset(size.width,y),if(dashed) 1.dp.toPx() else 2.dp.toPx(),pathEffect=if(dashed) PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(),2.dp.toPx())) else null)
  }
  Spacer(Modifier.width(8.dp))
  Muted(label,size=11)
 }
}
@Composable private fun PaceVisual(run:GoalRun,today:Long) {
 val accent=MaterialTheme.colorScheme.primary
 val fill=MaterialTheme.colorScheme.primaryContainer
 val elapsed=run.elapsed(today)
 val maxPoints=maxOf(run.target,run.total,1)
 Column {
  Canvas(Modifier.fillMaxWidth().height(174.dp).semantics{contentDescription="${run.total} of ${run.target} points, over ${run.duration} days. ${run.remainingDays(today)} days remaining."}) {
   val pad=8.dp.toPx(); val w=size.width-pad*2; val h=size.height-pad*2
   fun pos(day:Int,points:Double)=Offset(pad+w*day/run.duration,pad+h-h*(points/maxPoints).toFloat())
   val baseline=pos(0,0.0)
   listOf(0.0,maxPoints/2.0,maxPoints.toDouble()).forEach { pts-> drawLine(accent.copy(alpha=.1f),pos(0,pts),pos(run.duration,pts),1.dp.toPx()) }
   drawLine(accent.copy(alpha=.45f),baseline,pos(run.duration,run.target.toDouble()),1.5.dp.toPx(),pathEffect=PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(),6.dp.toPx())))
   val line=Path().apply{moveTo(baseline.x,baseline.y)}
   var sum=0
   repeat(elapsed) { index-> sum+=run.dayPoints(run.start+index); val pt=pos(index+1,sum.toDouble());line.lineTo(pt.x,pt.y) }
   if(elapsed>0) {
    val area=Path().apply{addPath(line);lineTo(pos(elapsed,0.0).x,baseline.y);close()}
    drawPath(area,Brush.verticalGradient(listOf(fill.copy(alpha=.8f),fill.copy(alpha=.02f))))
    drawPath(line,accent,style=Stroke(2.5.dp.toPx(),cap=StrokeCap.Round,join=StrokeJoin.Round))
    drawCircle(accent,5.dp.toPx(),pos(elapsed,sum.toDouble()))
   }
  }
  Space(8)
  Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {Muted(shortDate(run.start),size=11);Muted("${shortDate(run.lastDay)} · ${run.target} pts",size=11)}
 }
}
@Composable internal fun RunCalendar(run:GoalRun,today:Long,mondayFirst:Boolean,onDay:(Long)->Unit, onMonth:((Long)->Unit)?=null, selected:Long?=null) {
 // Months are identified by their first day (days since 1970-01-01).
 val startMonth=monthStart(run.start); val endMonth=monthStart(run.lastDay)
 var monthValue by rememberSaveable(run.id) {mutableStateOf(monthStart(today.coerceIn(run.start,run.lastDay)))}
 val month=dayDate(monthValue)
 val monthLength=month.daysUntil(month.plus(1,DateTimeUnit.MONTH))
 val accent=MaterialTheme.colorScheme.primary
 val darkSurface=MaterialTheme.colorScheme.surface.luminance()<.3f
 val single=if(darkSurface) Color(0xFF73998A) else Color(0xFF7EAA98)
 Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
  Column(Modifier.weight(1f)) {Heading("Your ${monthName(monthValue)}",size=28);Space(4);Muted("${month.year} · Tap a day to ${if(onMonth==null) "see its entries" else "edit points"}",size=12)}
  if(onMonth!=null || startMonth!=endMonth) {
   IconButton(onClick={if(onMonth!=null) onMonth(startMonth-1) else monthValue=month.minus(1,DateTimeUnit.MONTH).toEpochDays()},enabled=if(onMonth!=null) startMonth>0 else monthValue>startMonth){Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft,"Previous month")}
   IconButton(onClick={if(onMonth!=null) onMonth(run.end+1) else monthValue=month.plus(1,DateTimeUnit.MONTH).toEpochDays()},enabled=if(onMonth!=null) run.end<today else monthValue<endMonth){Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight,"Next month")}
  }
 }
 Space(20)
 val days=if(mondayFirst) listOf("M","T","W","T","F","S","S") else listOf("S","M","T","W","T","F","S")
 Row(Modifier.fillMaxWidth()) {days.forEach{Box(Modifier.weight(1f),contentAlignment=Alignment.Center){Muted(it,size=11)}}}
 Space(8)
 val offset=if(mondayFirst) month.dayOfWeek.isoDayNumber-1 else month.dayOfWeek.isoDayNumber%7
 val rows=(offset+monthLength+6)/7
 repeat(rows){row->
  Row(Modifier.fillMaxWidth()) {
   repeat(7){col->
    val n=row*7+col-offset+1
    if(n !in 1..monthLength) Spacer(Modifier.weight(1f).height(54.dp)) else {
     val day=monthValue+n-1;val inRun=day in run.start..run.lastDay;val future=day>today
     val points=if(inRun) run.dayPoints(day) else 0
     Column(Modifier.weight(1f).heightIn(min=54.dp).clip(RoundedCornerShape(12.dp)).clickable(enabled=inRun&&!future,role=androidx.compose.ui.semantics.Role.Button){onDay(day)}.semantics(mergeDescendants=true){contentDescription="${fullDate(day)}: ${if(!inRun) "outside this run" else if(future) "upcoming" else pointText(points)}"},horizontalAlignment=Alignment.CenterHorizontally) {
      Space(4)
      Box(Modifier.size(32.dp).then(if(day==selected) Modifier.background(MaterialTheme.colorScheme.primaryContainer,CircleShape) else if(day==today&&inRun) Modifier.border(1.dp,accent,CircleShape) else Modifier),contentAlignment=Alignment.Center) {
       Text("$n",fontFamily=serifFamily(),fontSize=14.sp,color=if(inRun&&!future) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha=.5f))
      }
      Space(3)
      if(points>3&&!future) Text("+$points",fontSize=11.sp,color=accent)
      else Row(Modifier.height(6.dp),horizontalArrangement=Arrangement.spacedBy(2.dp)) {
       repeat(if(inRun&&!future) points.coerceAtLeast(0) else 0){Box(Modifier.size(5.dp).background(single,CircleShape))}
      }
      Space(5)
     }
    }
   }
  }
 }
}
private fun monthStart(day:Long):Long=dayDate(day).let{it.minus(it.day-1,DateTimeUnit.DAY)}.toEpochDays()
@Composable fun InfoNote(text:String) {
 Surface(shape=RoundedCornerShape(16.dp),color=MaterialTheme.colorScheme.surfaceContainer) {Text(text,Modifier.padding(18.dp),style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)}
}
