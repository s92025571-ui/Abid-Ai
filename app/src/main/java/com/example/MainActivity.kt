package com.example

import android.app.AlertDialog
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.BuildConfig
import com.example.ai.configureAppCheck
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.example.ui.AbidAssistantViewModel
import com.example.ui.screens.AssistantScreen
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SplashScreen
import com.example.ui.theme.AbidAiTheme

const val ROUTE_SPLASH = "splash"
const val ROUTE_ASSISTANT = "assistant"
const val ROUTE_HISTORY = "history"
const val ROUTE_SETTINGS = "settings"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Configure Firebase App Check with launch intent before any UI or Firebase operations
        configureAppCheck(this, intent)

        // DEBUG ONLY: request an App Check token so the SDK creates its debug secret,
        // then show that secret for registration in the Firebase Console.
        if (BuildConfig.DEBUG) {
            // Show the SDK-generated debug secret even when token exchange fails.
            // An unregistered debug secret can itself cause the token request to fail,
            // but the secret is still needed to register the device in Firebase Console.
            val showDebugToken = { errorMessage: String? ->
                val persistenceKey = FirebaseApp.getInstance().persistenceKey
                val prefs = getSharedPreferences(
                    "com.google.firebase.appcheck.debug.store.$persistenceKey",
                    MODE_PRIVATE
                )
                val debugSecret = prefs.getString(
                    "com.google.firebase.appcheck.debug.DEBUG_SECRET",
                    null
                )
                AlertDialog.Builder(this)
                    .setTitle("Firebase App Check Debug Token")
                    .setMessage(
                        if (!debugSecret.isNullOrBlank()) {
                            "Register this exact token in Firebase Console > App Check > Manage debug tokens:\n\n$debugSecret"
                        } else {
                            "Debug token is not available yet.\n\n$errorMessage"
                        }
                    )
                    .setPositiveButton("OK", null)
                    .show()
            }

            FirebaseAppCheck.getInstance().getAppCheckToken(false)
                .addOnSuccessListener { showDebugToken(null) }
                .addOnFailureListener { error ->
                    android.util.Log.e("AppCheckInit", "Could not exchange App Check debug token", error)
                    showDebugToken(error.localizedMessage)
                }
        }

        enableEdgeToEdge()
        setContent {
            val viewModel: AbidAssistantViewModel = viewModel()
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            val messages by viewModel.messages.collectAsStateWithLifecycle()
            val sessions by viewModel.sessions.collectAsStateWithLifecycle()
            val currentSessionId by viewModel.currentSessionId.collectAsStateWithLifecycle()
            val inputText by viewModel.inputText.collectAsStateWithLifecycle()
            val generationState by viewModel.generationState.collectAsStateWithLifecycle()
            val speechState by viewModel.speechState.collectAsStateWithLifecycle()
            val ttsState by viewModel.ttsState.collectAsStateWithLifecycle()
            val handsFreeActive by viewModel.handsFreeActive.collectAsStateWithLifecycle()
            val connectionStatus by viewModel.connectionStatus.collectAsStateWithLifecycle()

            val lifecycleOwner = LocalLifecycleOwner.current
            DisposableEffect(lifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_STOP) {
                        viewModel.onAppBackgrounded()
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose {
                    lifecycleOwner.lifecycle.removeObserver(observer)
                }
            }

            AbidAiTheme(themeMode = settings.themeMode) {
                val navController = rememberNavController()

                NavHost(
                    navController = navController,
                    startDestination = ROUTE_SPLASH
                ) {
                    composable(ROUTE_SPLASH) {
                        SplashScreen(
                            onSplashComplete = {
                                navController.navigate(ROUTE_ASSISTANT) {
                                    popUpTo(ROUTE_SPLASH) { inclusive = true }
                                }
                            }
                        )
                    }

                    composable(ROUTE_ASSISTANT) {
                        AssistantScreen(
                            messages = messages,
                            inputText = inputText,
                            settings = settings,
                            generationState = generationState,
                            speechState = speechState,
                            ttsState = ttsState,
                            handsFreeActive = handsFreeActive,
                            onInputChange = viewModel::updateInputText,
                            onSendMessage = viewModel::sendMessage,
                            onNewChat = viewModel::startNewChat,
                            onOpenHistory = { navController.navigate(ROUTE_HISTORY) },
                            onOpenSettings = { navController.navigate(ROUTE_SETTINGS) },
                            onStartVoiceInput = viewModel::startVoiceInput,
                            onStopVoiceInput = viewModel::stopVoiceInput,
                            onToggleHandsFree = viewModel::toggleHandsFreeMode,
                            onStopHandsFree = viewModel::stopHandsFreeMode,
                            onReplayMessage = viewModel::replayMessage,
                            onStopSpeaking = viewModel::stopSpeaking,
                            onToggleMute = viewModel::toggleMute,
                            onRetryErrorMessage = viewModel::retryLastPrompt,
                            onClearVoiceNotices = viewModel::clearVoiceNotices
                        )
                    }

                    composable(ROUTE_HISTORY) {
                        HistoryScreen(
                            sessions = sessions,
                            activeSessionId = currentSessionId,
                            onBack = { navController.popBackStack() },
                            onSelectSession = { sessionId ->
                                viewModel.selectSession(sessionId)
                                navController.popBackStack()
                            },
                            onDeleteSession = viewModel::deleteSession,
                            onClearAllHistory = viewModel::clearAllHistory,
                            onNewChat = {
                                viewModel.startNewChat()
                                navController.popBackStack()
                            }
                        )
                    }

                    composable(ROUTE_SETTINGS) {
                        SettingsScreen(
                            settings = settings,
                            connectionStatus = connectionStatus,
                            ttsState = ttsState,
                            onBack = { navController.popBackStack() },
                            onTestConnection = viewModel::testGeminiConnection,
                            onSelectModel = viewModel::updateSelectedModel,
                            onToggleVoiceResponses = viewModel::updateVoiceResponsesEnabled,
                            onSpeechSpeedChange = viewModel::updateSpeechSpeed,
                            onSelectLanguage = viewModel::updateLanguagePreference,
                            onSelectTheme = viewModel::updateThemeMode,
                            onClearHistory = viewModel::clearAllHistory
                        )
                    }
                }
            }
        }
    }
}
