package dev.pclink.app

import android.os.Bundle
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import dagger.hilt.android.AndroidEntryPoint
import dev.pclink.app.ui.AuthScreen
import dev.pclink.app.ui.ConnectScreen
import dev.pclink.app.ui.DashboardScreen
import dev.pclink.app.ui.DevicesScreen
import dev.pclink.app.ui.LiveScreen
import dev.pclink.app.ui.PairScreen
import dev.pclink.app.ui.ProfileScreen
import dev.pclink.app.ui.FilesScreen
import dev.pclink.app.ui.ProcessesScreen
import dev.pclink.app.ui.ServerScreen
import dev.pclink.core.designsystem.theme.PcLinkTheme

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    /** The PC to show this phone on again, after the phone locked (1.0.0): its id and name. */
    private var resumeTarget: Pair<String, String>? = null
    private val resumeConsent = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { r ->
        val target = resumeTarget
        resumeTarget = null
        val data = r.data
        if (r.resultCode == RESULT_OK && data != null && target != null) {
            PhoneScreenService.start(this, r.resultCode, data, target.first, target.second)
        }
    }

    /** "O celular bloqueou — toque para continuar": Android asks again (its consent cannot be skipped), then it goes on. */
    private fun resumePhoneScreen(intent: android.content.Intent?) {
        val device = intent?.getStringExtra(PhoneScreenService.EXTRA_RESUME_DEVICE) ?: return
        val pc = intent.getStringExtra(PhoneScreenService.EXTRA_RESUME_PC).orEmpty()
        intent.removeExtra(PhoneScreenService.EXTRA_RESUME_DEVICE)
        getSystemService(android.app.NotificationManager::class.java).cancel(PhoneScreenService.RESUME_NOTIFICATION_ID)
        resumeTarget = device to pc
        resumeConsent.launch(getSystemService(android.media.projection.MediaProjectionManager::class.java).createScreenCaptureIntent())
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        resumePhoneScreen(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) resumePhoneScreen(intent)
        setContent {
            val dark = isSystemInDarkTheme()
            // Dark icons on the light theme, light icons on the dark one, also after a theme change while open.
            DisposableEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                    navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                )
                onDispose {}
            }
            PcLinkTheme(darkTheme = dark) { App() }
        }
    }
}

private object Routes {
    const val CONNECT = "connect"
    const val SERVER = "server"
    const val AUTH = "auth"
    const val DEVICES = "devices"
    const val PAIR = "pair"
    const val PROFILE = "profile"
    const val DASHBOARD = "device/{id}"
    const val PROCESSES = "device/{id}/processes"
    const val FILES = "device/{id}/files"
    fun files(id: String) = "device/$id/files"
    const val LIVE = "device/{id}/live/{monitor}"
    fun live(id: String, monitor: Int) = "device/$id/live/$monitor"
    fun dashboard(id: String) = "device/$id"
    fun processes(id: String) = "device/$id/processes"
}

@Composable
private fun App(vm: AppViewModel = hiltViewModel()) {
    val destination by vm.destination.collectAsStateWithLifecycle()
    Box(Modifier.fillMaxSize().background(PcLinkTheme.colors.background)) {
        if (destination != StartDestination.LOADING) {
            val start = remember {
                when (destination) {
                    StartDestination.DEVICES -> Routes.DEVICES
                    else -> Routes.CONNECT
                }
            }
            AppNavHost(rememberNavController(), start)
        }
    }
}

@Composable
private fun AppNavHost(nav: NavHostController, start: String) {
    fun NavHostController.reset(route: String) = navigate(route) { popUpTo(0) { inclusive = true } }
    NavHost(nav, startDestination = start) {
        composable(Routes.CONNECT) {
            ConnectScreen(onConnected = { nav.reset(Routes.DEVICES) }, onAdvanced = { nav.navigate(Routes.SERVER) })
        }
        composable(Routes.SERVER) {
            ServerScreen(onConnected = { nav.reset(Routes.AUTH) }, onUseCode = { nav.reset(Routes.CONNECT) })
        }
        composable(Routes.AUTH) {
            AuthScreen(onSignedIn = { nav.reset(Routes.DEVICES) }, onChangeServer = { nav.reset(Routes.SERVER) })
        }
        composable(Routes.DEVICES) {
            DevicesScreen(
                onOpen = { nav.navigate(Routes.dashboard(it)) },
                onPair = { nav.navigate(Routes.PAIR) },
                onProfile = { nav.navigate(Routes.PROFILE) },
                onLoggedOut = { nav.reset(Routes.CONNECT) },
            )
        }
        composable(Routes.PROFILE) {
            ProfileScreen(onBack = { nav.popBackStack() }, onLoggedOut = { nav.reset(Routes.CONNECT) })
        }
        composable(Routes.PAIR) {
            PairScreen(onClose = { nav.popBackStack() }, onPaired = { id ->
                nav.navigate(Routes.dashboard(id)) { popUpTo(Routes.DEVICES) }
            })
        }
        composable(Routes.LIVE) { LiveScreen(onBack = { nav.popBackStack() }) }
        composable(Routes.PROCESSES) { ProcessesScreen(onBack = { nav.popBackStack() }) }
        composable(Routes.FILES) { FilesScreen(onBack = { nav.popBackStack() }) }
        composable(Routes.DASHBOARD) {
            val id = it.arguments?.getString("id").orEmpty()
            DashboardScreen(onBack = { nav.popBackStack() }, onRemoved = { nav.reset(Routes.DEVICES) }, onProcesses = { nav.navigate(Routes.processes(id)) }, onFiles = { nav.navigate(Routes.files(id)) },
                onLiveView = { m -> nav.navigate(Routes.live(id, m)) })
        }
    }
}
