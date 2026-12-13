package dev.littleoften

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

@Composable fun SettingsScreen(repository:JournalRepository,preferences:Preferences,onPreferences:(Preferences)->Unit,account:Account,syncStatus:SyncStatus,onLogout:()->Unit,onRelogin:(String)->Unit,onSyncNow:()->Unit,version:String="",updates:String?=null,onUpdates:()->Unit={}) {
 var editing by remember{mutableStateOf(false)}
 var appearance by remember{mutableStateOf(false)}
 var accountDialog by remember{mutableStateOf(false)}
 var privacy by remember{mutableStateOf(false)}
 PageColumn {
  Space(16)
  Heading("Make it yours.",size=32);Space(12)
  Muted("A few thoughtful settings. Everything else can stay simple.")
  Space(32)
  Heading("Everyday preferences",size=24);Space(12)
  SettingRow(Icons.Outlined.Edit,"Edit daily points","Add or remove points for today or a past day",{editing=true})
  SettingRow(Icons.Outlined.Palette,"Appearance",when(preferences.appearance){"light"->"Light";"dark"->"Dark";else->"Follow system"},{appearance=true})
  SettingToggle(Icons.Outlined.CalendarViewWeek,"Week starts on Monday",if(preferences.mondayFirst) "Monday through Sunday" else "Sunday through Saturday",preferences.mondayFirst){onPreferences(preferences.copy(mondayFirst=it))}
  SettingToggle(Icons.Outlined.TouchApp,"Haptic feedback","A gentle confirmation when you log",preferences.haptics){onPreferences(preferences.copy(haptics=it))}
  Space(28);Heading("Account and app",size=24);Space(12)
  SettingRow(Icons.Outlined.AccountCircle,"Account",accountSummary(account,syncStatus),{accountDialog=true})
  if(updates!=null) SettingRow(Icons.Outlined.SystemUpdate,"App updates",updates,onUpdates)
  SettingRow(Icons.Outlined.Lock,"Privacy","What is stored, and where",{privacy=true})
  Space(28)
  Muted("Little Often",size=14);Muted("Version $version · A little, often.",size=12)
 }
 if(editing) DailyPointsDialog(repository,preferences.mondayFirst){editing=false}
 if(appearance) AlertDialog(onDismissRequest={appearance=false},title={Text("Appearance")},text={Column{
  listOf("system" to "Follow system","light" to "Light","dark" to "Dark").forEach{(id,label)->
   Row(Modifier.fillMaxWidth().clickable{onPreferences(preferences.copy(appearance=id));appearance=false}.padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically){RadioButton(selected=preferences.appearance==id,onClick=null);Spacer(Modifier.width(12.dp));Text(label)}
  }
 }},confirmButton={TextButton(onClick={appearance=false}){Text("Done")}})
 if(accountDialog) AccountDialog(account,syncStatus,onSyncNow,onLogout,onRelogin){accountDialog=false}
 if(privacy) AlertDialog(onDismissRequest={privacy=false},title={Text("Your data")},text={Text("There are no ads or analytics.\n\nYour conversations are logged on your sync server under your account, over HTTPS. Everyone with an account on that server sees your username and points on the leaderboard; nothing else about your entries is shared. Your password is never stored on this device.\n\nYour settings are kept on this device and synced to your account. Logging out removes them from this device.${if(updates!=null) "\n\nOnce a day the app asks GitHub whether a newer version has been released. Updates are only installed when you confirm them." else ""}\n\nDays follow your device's local date.")},confirmButton={TextButton(onClick={privacy=false}){Text("Got it")}})
}
private fun accountSummary(account:Account?,status:SyncStatus):String = when {
 account==null -> "Not logged in"
 status is SyncStatus.Syncing -> "${account.username} · Syncing…"
 status is SyncStatus.SessionExpired -> "${account.username} · Log in again to keep syncing"
 status is SyncStatus.Failed -> "${account.username} · ${status.message}"
 status is SyncStatus.Synced -> "${account.username} · Synced at ${clockTime(status.at)}"
 else -> "Logged in as ${account.username}"
}
@Composable private fun AccountDialog(account:Account,status:SyncStatus,onSyncNow:()->Unit,onLogout:()->Unit,onRelogin:(String)->Unit,onDismiss:()->Unit) {
 val expired=status is SyncStatus.SessionExpired
 var password by remember{mutableStateOf("")}
 AlertDialog(onDismissRequest=onDismiss,icon={Icon(Icons.Outlined.AccountCircle,null)},title={Text(account.username)},text={Column(Modifier.verticalScroll(rememberScrollState())) {
  Muted(account.url.removePrefix("https://"),size=13);Space(8)
  Text(accountSummary(account,status).substringAfter(" · ",""),style=MaterialTheme.typography.bodyMedium);Space(16)
  if(expired) {
   Text("The server ended this phone's session, for example after a password change. Enter your password to keep syncing.")
   Space(12)
   OutlinedTextField(password,{password=it},label={Text("Password")},singleLine=true,visualTransformation=PasswordVisualTransformation(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password),modifier=Modifier.fillMaxWidth())
  } else Text("Your settings sync to your account. Logging out removes them from this phone; your account keeps them.")
 }},confirmButton={
  if(expired) TextButton(enabled=password.isNotEmpty(),onClick={onRelogin(password);onDismiss()}){Text("Log in")}
  else TextButton(enabled=status!=SyncStatus.Syncing,onClick={onSyncNow();onDismiss()}){Text("Sync now")}
 },dismissButton={TextButton(onClick={onLogout();onDismiss()}){Text("Log out",color=MaterialTheme.colorScheme.error)}})
}
@Composable private fun SettingRow(icon:ImageVector,title:String,summary:String,onClick:()->Unit,enabled:Boolean=true,danger:Boolean=false) {
 val color=if(danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
 Row(Modifier.fillMaxWidth().clipForClick().clickable(enabled=enabled,onClick=onClick).padding(vertical=18.dp,horizontal=4.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)) {
  Icon(icon,null,tint=if(enabled) color else MaterialTheme.colorScheme.outline)
  Column(Modifier.weight(1f)){Text(title,color=if(enabled) color else MaterialTheme.colorScheme.outline,style=MaterialTheme.typography.bodyLarge);Space(4);Muted(summary,size=12)}
  Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight,null,tint=MaterialTheme.colorScheme.outline,modifier=Modifier.size(20.dp))
 }
}
private fun Modifier.clipForClick()=this.clip(RoundedCornerShape(12.dp))
@Composable private fun SettingToggle(icon:ImageVector,title:String,summary:String,checked:Boolean,onChecked:(Boolean)->Unit) {
 Row(Modifier.fillMaxWidth().padding(vertical=14.dp,horizontal=4.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)) {
  Icon(icon,null,tint=MaterialTheme.colorScheme.onSurface)
  Column(Modifier.weight(1f)){Text(title,style=MaterialTheme.typography.bodyLarge);Space(4);Muted(summary,size=12)}
  Switch(checked=checked,onCheckedChange=onChecked,modifier=Modifier.semanticsLabel(title))
 }
}
private fun Modifier.semanticsLabel(label:String)=this.then(Modifier.semantics{contentDescription=label})
