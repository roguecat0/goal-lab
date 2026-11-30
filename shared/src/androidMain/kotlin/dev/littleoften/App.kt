@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package dev.littleoften

import android.app.Activity
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.*
import androidx.lifecycle.compose.*
import androidx.navigation.compose.*
import kotlinx.coroutines.*

@Composable fun App(repository:JournalRepository,updater:AppUpdater?=null) {
 val state by repository.state.collectAsStateWithLifecycle()
 val data=state.data
 val dark=when(data?.preferences?.appearance){"light"->false;"dark"->true;else->isSystemInDarkTheme()}
 val context=LocalContext.current
 val view=LocalView.current
 SideEffect {
  val window=(context as? Activity)?.window
  if(window!=null) WindowCompat.getInsetsController(window,view).apply{isAppearanceLightStatusBars=!dark;isAppearanceLightNavigationBars=!dark}
 }
 LittleOftenTheme(dark) {
  Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background) {
   val session by repository.session.collectAsStateWithLifecycle()
   val current=session
   // The shared goal lives on the server, so the app needs an account.
   if(current==null) Box(Modifier.fillMaxSize()) // still loading: don't flash the main screen before the login screen
   else if(current.account==null) LoginScreen(repository.builtInUrl){url,user,password,create->repository.login(url,user,password,create)}
   else MainApp(repository,state,updater,current.account)
  }
 }
}

@Composable private fun MainApp(repository:JournalRepository,state:StoreState,updater:AppUpdater?,account:Account) {
 val scope=rememberCoroutineScope()
 val snackbar=remember{SnackbarHostState()}
 var busy by remember{mutableStateOf(false)}
 val lifecycle=androidx.lifecycle.compose.LocalLifecycleOwner.current
 // Keep settings in sync with other devices: on every return to the app, then every two minutes while it's visible.
 LaunchedEffect(lifecycle){lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED){while(true){repository.requestSync();delay(120_000)}}}
 var showUpdate by remember{mutableStateOf(false)}
 val updateState by (updater?.state?:remember{kotlinx.coroutines.flow.MutableStateFlow<UpdateState>(UpdateState.Idle)}).collectAsStateWithLifecycle()
 val syncStatus by repository.syncStatus.collectAsStateWithLifecycle()
 fun message(text:String,action:String?=null,undo:(suspend()->Unit)?=null) {
  scope.launch {
   snackbar.currentSnackbarData?.dismiss()
   if(snackbar.showSnackbar(text,actionLabel=action,withDismissAction=true,duration=if(action==null) SnackbarDuration.Short else SnackbarDuration.Long)==SnackbarResult.ActionPerformed) {
    try{undo?.invoke()}catch(e:Exception){if(e is CancellationException)throw e;snackbar.showSnackbar("That change could not be saved. Try again.")}
   }
  }
 }
 fun perform(block:suspend()->Unit) {
  if(busy)return
  scope.launch {busy=true;try{block()}catch(e:Exception){if(e is CancellationException)throw e;message(e.message?.takeIf{it.length<180}?:"Your change could not be saved. Please try again.")}finally{busy=false}}
 }
 // Once a day on launch: offer a newer release from GitHub.
 LaunchedEffect(updater){updater?.check()?.let{release->message("Version ${release.version} is available","Update"){showUpdate=true}}}
 var forceLogout by remember{mutableStateOf(false)}
 val nav=rememberNavController()
 val backStack by nav.currentBackStackEntryAsState()
 val route=backStack?.destination?.route?:"together"
 val preferences=state.data?.preferences?:Preferences()
 Scaffold(
  contentWindowInsets=WindowInsets(0),
  topBar={PageBar(when(route){"progress"->"Little Often";"settings"->"Settings";else->"Together"})},
  bottomBar={
   NavigationBar(containerColor=MaterialTheme.colorScheme.surfaceContainerLow) {
    listOf(Triple("together","Together",Icons.Outlined.Groups),Triple("progress","Progress",Icons.Outlined.Insights),Triple("settings","Settings",Icons.Outlined.Settings)).forEach{(destination,label,icon)->
     NavigationBarItem(selected=route==destination,onClick={nav.navigate(destination){popUpTo("together"){saveState=true};launchSingleTop=true;restoreState=true}},icon={Icon(icon,null)},label={Text(label)})
    }
   }
  },
  snackbarHost={SnackbarHost(snackbar)}
 ) { padding ->
  NavHost(navController=nav,startDestination="together",modifier=Modifier.padding(padding).consumeWindowInsets(padding)) {
   composable("together"){TogetherScreen(repository,account,preferences.haptics){text,action,onAction->message(text,action,onAction)}}
   composable("progress"){SharedProgressScreen(repository,account,preferences){text,action,onAction->message(text,action,onAction)}}
   composable("settings") {
    SettingsScreen(preferences,{prefs->perform{repository.setPreferences(prefs,preferences)}},
     account=account,syncStatus=syncStatus,
     onLogout={perform{try{repository.logout(force=false)}catch(e:SyncException){forceLogout=true}}},
     onRelogin={password->perform{repository.relogin(password);message("Logged in again")}},
     onSyncNow={perform{repository.syncNow();message("Settings synced")}},
     version=updater?.currentVersion?:"",updates=updater?.takeIf{it.enabled}?.let{updateSummary(it,updateState)},onUpdates={showUpdate=true})
   }
  }
 }
 if(showUpdate&&updater!=null) UpdateDialog(updater){showUpdate=false}
 if(forceLogout) AlertDialog(onDismissRequest={forceLogout=false},title={Text("Log out without syncing?")},text={Text("Your latest settings couldn't be synced to your account. If you log out now, changes made on this phone since the last sync will be lost.")},confirmButton={TextButton(enabled=!busy,onClick={perform{repository.logout(force=true);forceLogout=false}}){Text("Log out anyway",color=MaterialTheme.colorScheme.error)}},dismissButton={TextButton(onClick={forceLogout=false}){Text("Stay logged in")}})
}
