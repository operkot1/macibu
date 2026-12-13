package lv.macibu.telemetry.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import lv.macibu.telemetry.AppContainer
import lv.macibu.telemetry.ui.components.BigButton
import lv.macibu.telemetry.ui.components.Card
import lv.macibu.telemetry.ui.theme.C

@Composable
fun Field(value: String, label: String, onChange: (String) -> Unit, password: Boolean = false, modifier: Modifier = Modifier.fillMaxWidth()) {
    OutlinedTextField(
        value, onChange, label = { Text(label) }, singleLine = true, modifier = modifier,
        visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = if (password) KeyboardOptions(keyboardType = KeyboardType.Password) else KeyboardOptions.Default,
        textStyle = MaterialTheme.typography.bodyLarge,
    )
}

@Composable
private fun CenterForm(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), contentAlignment = Alignment.Center) {
        Card(Modifier.widthIn(max = 560.dp).fillMaxWidth(), padding = 24.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) { content() }
        }
    }
}

@Composable
fun SetupScreen(container: AppContainer, onDone: () -> Unit) {
    var login by remember { mutableStateOf("admin") }
    var name by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var pass2 by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    CenterForm {
        Text("First launch", style = MaterialTheme.typography.headlineMedium)
        Text("Create the driving school administrator account. Data is stored encrypted on this device.", color = C.Muted)
        Field(name, "Administrator name", { name = it })
        Field(login, "Login", { login = it })
        Field(pass, "Password (≥ 8 characters, letters and digits)", { pass = it }, password = true)
        Field(pass2, "Repeat password", { pass2 = it }, password = true)
        error?.let { Text(it, color = C.Danger) }
        BigButton("Create", Modifier.fillMaxWidth()) {
            if (pass != pass2) { error = "Passwords do not match"; return@BigButton }
            scope.launch { error = container.sessions.createFirstAdmin(login, name.ifBlank { "Administrator" }, pass); if (error == null) onDone() }
        }
    }
}

@Composable
fun LoginScreen(container: AppContainer, onDone: () -> Unit) {
    var login by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    CenterForm {
        Text("Driving School Telemetry", style = MaterialTheme.typography.headlineMedium)
        Text("Sign in as administrator, instructor or student", color = C.Muted)
        Field(login, "Login", { login = it })
        Field(pass, "Password", { pass = it }, password = true)
        error?.let { Text(it, color = C.Danger) }
        BigButton(if (busy) "Checking…" else "Sign in", Modifier.fillMaxWidth(), enabled = !busy) {
            busy = true
            scope.launch { error = container.sessions.login(login, pass); busy = false; if (error == null) { pass = ""; onDone() } }
        }
    }
}
