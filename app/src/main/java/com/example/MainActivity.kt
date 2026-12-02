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
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.KitchenRepository
import com.example.data.SettingsPreferences
import com.example.data.attemptAutoSignIn
import com.example.data.authStateFlow
import com.example.data.signOut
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
import com.google.firebase.Firebase
import com.google.firebase.auth.auth

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
        setContent {
            KitchenChaosTheme {
                AppContent()
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            val controller = WindowInsetsControllerCompat(window, window.decorView)
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
    }
}

@Composable
fun AppContent() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember { CredentialManager.create(context) }
    val currentUser by Firebase.auth.authStateFlow()
        .collectAsStateWithLifecycle(initialValue = Firebase.auth.currentUser)

    var autoSignInAttempted by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (!autoSignInAttempted && Firebase.auth.currentUser == null) {
            autoSignInAttempted = true
            attemptAutoSignIn(
                context = context,
                credentialManager = credentialManager,
                onAuthSuccess = {},
                onUnauthenticated = {},
                scope = scope
            )
        }
    }

    val user = currentUser
    if (user == null) {
        AuthScreen(onAuthSuccess = {})
    } else {
        val uid = user.uid
        val displayName = user.displayName ?: "Chef"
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
                            settingsPreferences = SettingsPreferences(app)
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
                        signOut(credentialManager = credentialManager, scope = scope)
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
