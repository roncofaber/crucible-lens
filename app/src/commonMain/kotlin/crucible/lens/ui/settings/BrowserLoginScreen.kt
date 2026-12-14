@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package crucible.lens.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import crucible.lens.data.auth.BrowserLoginState
import crucible.lens.data.auth.OAuthSessionManager
import crucible.lens.platform.getPlatformContext
import crucible.lens.platform.openSignInPage
import crucible.lens.ui.common.AppScaffold
import crucible.lens.ui.common.AppTopBar
import kotlinx.coroutines.launch

class BrowserLoginViewModel(private val sessions: OAuthSessionManager, private val stepUp: Boolean) : ViewModel() {
    val state = sessions.loginState

    init { start() }

    fun start() { viewModelScope.launch { sessions.startLogin(stepUp) } }

    override fun onCleared() {
        sessions.cancelLogin()
    }
}

@Composable
fun BrowserLoginScreen(viewModel: BrowserLoginViewModel, onBack: () -> Unit, onSignedIn: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = getPlatformContext()
    LaunchedEffect(state) {
        when (val current = state) {
            is BrowserLoginState.Waiting -> openSignInPage(context, current.authorizationUrl)
            BrowserLoginState.SignedIn -> onSignedIn()
            else -> Unit
        }
    }
    AppScaffold(topBar = { AppTopBar(title = "Sign in", onBack = onBack) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            when (val current = state) {
                is BrowserLoginState.Error -> {
                    Text(current.message, color = MaterialTheme.colorScheme.error)
                    Button(onClick = viewModel::start) { Text("Try again") }
                }
                is BrowserLoginState.Waiting -> {
                    Text("Finish signing in in your browser. You will return to Crucible Lens when sign-in is complete.")
                    Button(onClick = { openSignInPage(context, current.authorizationUrl) }) { Text("Open browser") }
                    Button(onClick = viewModel::start) { Text("Restart sign-in") }
                }
                else -> CircularProgressIndicator()
            }
        }
    }
}
