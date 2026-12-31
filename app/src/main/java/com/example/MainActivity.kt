package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.local.LocalPrefsRepository
import com.example.data.remote.AppUpdateRepository
import com.example.data.remote.RssNewsRepository
import com.example.ui.components.AppUpdateDialog
import com.example.ui.components.UpdateSourceConfigDialog
import com.example.ui.screens.AdminConsoleHost
import com.example.ui.screens.AdminLoginScreen
import com.example.ui.theme.QuickNewsTheme
import com.example.ui.viewmodel.AppUpdateViewModel
import com.example.ui.viewmodel.NewsViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            QuickNewsAdminAppRoot()
        }
    }
}

@Composable
fun QuickNewsAdminAppRoot() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefsRepo = remember(context) { LocalPrefsRepository(context.applicationContext) }
    val isDarkTheme by prefsRepo.isDarkTheme.collectAsStateWithLifecycle(initialValue = true)
    val onToggleTheme: () -> Unit = {
        scope.launch { prefsRepo.toggleTheme() }
    }

    val appUpdateViewModel: AppUpdateViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                AppUpdateViewModel(
                    updateRepo = AppUpdateRepository(),
                    prefsRepo = LocalPrefsRepository(app)
                )
            }
        }
    )

    val updateUiState by appUpdateViewModel.uiState.collectAsStateWithLifecycle()
    val showUpdateDialog by appUpdateViewModel.showDialog.collectAsStateWithLifecycle()
    val showConfigDialog by appUpdateViewModel.showConfigDialog.collectAsStateWithLifecycle()
    val updateSourceUrl by appUpdateViewModel.updateSourceUrl.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        appUpdateViewModel.checkOnLaunchIfConfigured()
    }

    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }
    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    QuickNewsTheme(darkTheme = isDarkTheme) {
        Surface(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing),
                contentAlignment = Alignment.TopCenter
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 720.dp)
                ) {
                    val user = currentUser
                    if (user == null) {
                        AdminLoginScreen(
                            isDarkTheme = isDarkTheme,
                            onToggleTheme = onToggleTheme,
                            onAuthSuccess = { currentUser = Firebase.auth.currentUser }
                        )
                    } else {
                        key(user.uid) {
                            val newsViewModel: NewsViewModel = viewModel(
                                key = "news_${user.uid}",
                                factory = viewModelFactory {
                                    initializer {
                                        val app = checkNotNull(this[APPLICATION_KEY]) {
                                            "APPLICATION_KEY missing from CreationExtras"
                                        }
                                        NewsViewModel(
                                            prefsRepo = LocalPrefsRepository(app),
                                            rssRepo = RssNewsRepository()
                                        )
                                    }
                                }
                            )
                            AdminConsoleHost(
                                currentUserId = user.uid,
                                userEmail = user.email.orEmpty(),
                                newsViewModel = newsViewModel,
                                appUpdateViewModel = appUpdateViewModel,
                                isDarkTheme = isDarkTheme,
                                onToggleTheme = onToggleTheme
                            )
                        }
                    }
                }
            }

            if (showUpdateDialog) {
                AppUpdateDialog(
                    state = updateUiState,
                    onDismissLater = appUpdateViewModel::dismissUpdateDialogForLater,
                    onUpdateNow = { appUpdateViewModel.startDownloadAndInstall(context) },
                    onOpenPermissionSettings = { appUpdateViewModel.openInstallPermissionSettings(context) }
                )
            }

            if (showConfigDialog) {
                UpdateSourceConfigDialog(
                    initialSource = updateSourceUrl,
                    onDismiss = appUpdateViewModel::dismissConfigDialog,
                    onSaveAndCheck = appUpdateViewModel::saveUpdateSourceAndCheck
                )
            }
        }
    }
}
