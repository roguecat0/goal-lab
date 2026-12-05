package dev.littleoften

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector

private val LightPalette=lightColorScheme(
 primary=Color(0xFF506B64),onPrimary=Color.White,primaryContainer=Color(0xFFD3E5DC),onPrimaryContainer=Color(0xFF183D32),
 secondary=Color(0xFF54645D),secondaryContainer=Color(0xFFDDE8E1),onSecondaryContainer=Color(0xFF263E33),
 background=Color(0xFFF2F5F1),onBackground=Color(0xFF252E2A),surface=Color(0xFFF2F5F1),onSurface=Color(0xFF252E2A),
 surfaceVariant=Color(0xFFE1E8E1),onSurfaceVariant=Color(0xFF56645D),outline=Color(0xFF75847B),outlineVariant=Color(0xFFCED8CF),
 surfaceContainer=Color(0xFFE8EEE7),surfaceContainerLow=Color(0xFFEDF2EB),surfaceContainerHigh=Color(0xFFE0E8DF)
)
private val DarkPalette=darkColorScheme(
 primary=Color(0xFFAFCFC0),onPrimary=Color(0xFF14392D),primaryContainer=Color(0xFF304E42),onPrimaryContainer=Color(0xFFD2EADD),
 secondary=Color(0xFFBACABD),secondaryContainer=Color(0xFF354A3E),onSecondaryContainer=Color(0xFFDBE8DB),
 background=Color(0xFF141C18),onBackground=Color(0xFFE0E8DF),surface=Color(0xFF141C18),onSurface=Color(0xFFE0E8DF),
 surfaceVariant=Color(0xFF344137),onSurfaceVariant=Color(0xFFB7C6B9),outline=Color(0xFF85988A),outlineVariant=Color(0xFF3E5043),
 surfaceContainer=Color(0xFF1E2A22),surfaceContainerLow=Color(0xFF18231C),surfaceContainerHigh=Color(0xFF29382D)
)
@Composable fun LittleOftenTheme(dark:Boolean,content:@Composable ()->Unit) {
 MaterialTheme(colorScheme=if(dark) DarkPalette else LightPalette,typography=Typography(
  headlineLarge=Typography().headlineLarge.copy(fontFamily=serifFamily(),fontWeight=FontWeight.Normal),
  headlineMedium=Typography().headlineMedium.copy(fontFamily=serifFamily(),fontWeight=FontWeight.Normal),
  headlineSmall=Typography().headlineSmall.copy(fontFamily=serifFamily(),fontWeight=FontWeight.Normal)
 ),content=content)
}
@Composable fun Space(n:Int=16) { Spacer(Modifier.height(n.dp)) }
@Composable fun Heading(text:String,modifier:Modifier=Modifier,size:Int=28) {
 Text(text,modifier=modifier,fontFamily=serifFamily(),fontSize=size.sp,lineHeight=(size*1.2).sp,color=MaterialTheme.colorScheme.onSurface)
}
@Composable fun Muted(text:String,modifier:Modifier=Modifier,size:Int=14) {
 Text(text,modifier=modifier,color=MaterialTheme.colorScheme.onSurfaceVariant,fontSize=size.sp,lineHeight=(size*1.5).sp)
}
@Composable fun PageColumn(modifier:Modifier=Modifier,content:@Composable ColumnScope.()->Unit) {
 Box(modifier.fillMaxSize(),contentAlignment=Alignment.TopCenter) {
  Column(Modifier.widthIn(max=640.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=24.dp).padding(bottom=32.dp),content=content)
 }
}
@Composable fun PrimaryButton(text:String,onClick:()->Unit,modifier:Modifier=Modifier,enabled:Boolean=true,icon:ImageVector?=null) {
 Button(onClick=onClick,enabled=enabled,modifier=modifier.fillMaxWidth().heightIn(min=56.dp),shape=RoundedCornerShape(14.dp),contentPadding=PaddingValues(horizontal=20.dp,vertical=14.dp)) {
  if(icon!=null) { Icon(icon,null,Modifier.size(20.dp)); Spacer(Modifier.width(10.dp)) }
  Text(text,fontSize=16.sp)
 }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable fun PageBar(title:String,onBack:(()->Unit)?=null,actions:@Composable RowScope.()->Unit={}) {
 TopAppBar(title={Text(title,fontSize=20.sp,fontFamily=serifFamily())},navigationIcon={if(onBack!=null) IconButton(onClick=onBack){Icon(Icons.AutoMirrored.Outlined.ArrowBack,"Back")}},actions=actions,colors=TopAppBarDefaults.topAppBarColors(containerColor=MaterialTheme.colorScheme.background))
}
@Composable fun RuleLine(task:TaskRule) {
 Text(task.name,style=MaterialTheme.typography.titleMedium)
 Space(4)
 Muted("First each day: ${task.first} pts · Every repeat: ${task.repeat} pts",size=13)
}
fun periodLabel(run:GoalRun):String="${shortDate(run.start)} – ${fullDate(run.lastDay)}"
fun pointText(n:Int)="$n ${if(n==1) "point" else "points"}"
