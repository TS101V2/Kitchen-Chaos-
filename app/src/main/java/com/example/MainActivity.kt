package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.DeviceCapabilityDetector
import com.example.data.KitchenRepository
import com.example.data.LocalOfflineStore
import com.example.data.SettingsPreferences
import com.example.data.attemptAutoSignIn
import com.example.data.isFirebaseConfigured
import com.example.data.safeAuthStateFlow
import com.example.data.safeCurrentFirebaseUser
import com.example.data.signOut
import com.example.update.AppUpdaterRepository
import com.example.ui.AppScreen
import com.example.ui.AuthScreen
import com.example.ui.CampaignScreen
import com.example.ui.GameScreen
import com.example.ui.KitchenViewModel
import com.example.ui.LobbyScreen
import com.example.ui.MainMenuScreen
import com.example.ui.MultiplayerHubScreen
import com.example.ui.WardrobeScreen
import com.example.ui.theme.KitchenChaosTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        runCatching {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            val controller = WindowInsetsControllerCompat(window, window.decorView)
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        setContent {
            KitchenChaosTheme {
                AppContent()
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            runCatching {
                val controller = WindowInsetsControllerCompat(window, window.decorView)
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
}

@Composable
fun AppContent() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val firebaseReady = remember(context) { isFirebaseConfigured(context) }
    val credentialManager = remember(context) {
        runCatching { CredentialManager.create(context) }.getOrNull()
    }
    val authFlow = remember(context, firebaseReady) { safeAuthStateFlow(context) }
    val currentUser by authFlow
        .collectAsStateWithLifecycle(initialValue = safeCurrentFirebaseUser(context))

    var autoSignInAttempted by remember { mutableStateOf(false) }
    var offlineSoloSession by rememberSaveable { mutableStateOf(false) }
    var signedInUserFallback by remember { mutableStateOf(safeCurrentFirebaseUser(context)) }

    LaunchedEffect(firebaseReady) {
        val cm = credentialManager ?: return@LaunchedEffect
        if (firebaseReady && !autoSignInAttempted && safeCurrentFirebaseUser(context) == null) {
            autoSignInAttempted = true
            attemptAutoSignIn(
                context = context,
                credentialManager = cm,
                onAuthSuccess = {
                    signedInUserFallback = safeCurrentFirebaseUser(context)
                },
                onUnauthenticated = {},
                scope = scope
            )
        }
    }

    val user = currentUser ?: signedInUserFallback
    if (user == null && !offlineSoloSession) {
        AuthScreen(
            firebaseReady = firebaseReady,
            onAuthSuccess = {
                signedInUserFallback = safeCurrentFirebaseUser(context)
            },
            onPlayOffline = { offlineSoloSession = true }
        )
    } else {
        val offlineUid = remember(context) { LocalOfflineStore(context).getOrCreateOfflineUid() }
        val uid = user?.uid ?: offlineUid
        val displayName = user?.displayName ?: "Chef ${offlineUid.takeLast(4).uppercase()}"
        key(uid) {
            val viewModel: KitchenViewModel = viewModel(
                key = uid,
                factory = viewModelFactory {
                    initializer {
                        val app = checkNotNull(this[APPLICATION_KEY])
                        val repo = KitchenRepository(app)
                        KitchenViewModel(
                            repository = repo,
                            currentUserId = uid,
                            initialDisplayName = displayName,
                            settingsPreferences = SettingsPreferences(app),
                            deviceProfile = DeviceCapabilityDetector.detect(app),
                            updaterRepository = AppUpdaterRepository(app),
                            applicationContext = app
                        )
                    }
                }
            )

            DisposableEffect(uid) {
                onDispose {
                    viewModel.voiceChat.release()
                }
            }

            val screen by viewModel.currentScreen.collectAsStateWithLifecycle()
            when (screen) {
                AppScreen.MENU -> MainMenuScreen(
                    viewModel = viewModel,
                    onSignOut = {
                        viewModel.voiceChat.release()
                        offlineSoloSession = false
                        signedInUserFallback = null
                        val cm = credentialManager
                        if (cm != null && firebaseReady) {
                            signOut(credentialManager = cm, scope = scope, context = context)
                        }
                    }
                )
                AppScreen.CAMPAIGN -> CampaignScreen(viewModel)
                AppScreen.WARDROBE -> WardrobeScreen(viewModel)
                AppScreen.MULTIPLAYER_HUB -> MultiplayerHubScreen(viewModel)
                AppScreen.LOBBY -> LobbyScreen(viewModel)
                AppScreen.GAME -> GameScreen(viewModel)
            }
        }
    }
}
