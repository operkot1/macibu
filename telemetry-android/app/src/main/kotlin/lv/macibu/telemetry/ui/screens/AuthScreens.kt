package lv.macibu.telemetry.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import lv.macibu.telemetry.AppContainer
import lv.macibu.telemetry.ui.components.BigButton
import lv.macibu.telemetry.ui.theme.C

/** Text input used across the app: soft filled surface, hairline outline only when focused. */
@Composable
fun Field(value: String, label: String, onChange: (String) -> Unit, password: Boolean = false, modifier: Modifier = Modifier.fillMaxWidth()) {
    OutlinedTextField(
        value, onChange, label = { Text(label) }, singleLine = true, modifier = modifier,
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = if (password) KeyboardOptions(keyboardType = KeyboardType.Password) else KeyboardOptions.Default,
        textStyle = MaterialTheme.typography.bodyLarge,
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = C.Surface2, unfocusedContainerColor = C.Surface2, disabledContainerColor = C.Surface2,
            focusedBorderColor = C.Accent, unfocusedBorderColor = C.Surface2,
            focusedLabelColor = C.Accent, unfocusedLabelColor = C.Muted, cursorColor = C.Accent,
            focusedTextColor = C.Text, unfocusedTextColor = C.Text,
        ),
    )
}

/**
 * Wide screens: calm brand panel on the left, form on the right (max 440 dp).
 * Narrow screens: the form alone, centered.
 */
@Composable
private fun AuthLayout(title: String, subtitle: String, content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().background(C.Bg)) {
        val wide = maxWidth >= 840.dp
        val form: @Composable (Modifier) -> Unit = { mod ->
            Column(
                mod.widthIn(max = 440.dp).fillMaxWidth().background(C.Surface, RoundedCornerShape(24.dp)).padding(28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(title, style = MaterialTheme.typography.headlineMedium)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = C.Muted, modifier = Modifier.padding(bottom = 6.dp))
                content()
            }
        }
        if (wide) {
            Row(Modifier.fillMaxSize()) {
                BrandPanel(Modifier.weight(1f).fillMaxHeight())
                Box(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(32.dp), contentAlignment = Alignment.Center) {
                    form(Modifier)
                }
            }
        } else {
            Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    AppMark()
                    form(Modifier)
                }
            }
        }
    }
}

@Composable
private fun AppMark() {
    Box(Modifier.size(56.dp).background(C.AccentSoft, RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
        Icon(Icons.Outlined.Speed, null, tint = C.Accent, modifier = Modifier.size(30.dp))
    }
}

@Composable
private fun BrandPanel(modifier: Modifier) {
    Column(
        modifier.background(C.Surface).padding(horizontal = 56.dp, vertical = 48.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.Center,
    ) {
        AppMark()
        Text("Driving School Telemetry", style = MaterialTheme.typography.headlineLarge, modifier = Modifier.padding(top = 28.dp))
        Text(
            "Every lesson recorded, scored and explained — so students see exactly what to practise next.",
            style = MaterialTheme.typography.bodyLarge, color = C.Muted, modifier = Modifier.padding(top = 12.dp).widthIn(max = 460.dp),
        )
        Column(Modifier.padding(top = 36.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Feature(Icons.Outlined.Lock, "Works offline, encrypted on the device", "Lessons sync to the school server when a network is available.")
            Feature(Icons.Outlined.Insights, "Explainable 0–100 score", "Every deducted point is linked to a moment on the route.")
            Feature(Icons.Outlined.Bluetooth, "GPS, motion sensors and OBD2", "Uses whatever the head unit has; missing data is never invented.")
        }
    }
}

@Composable
private fun Feature(icon: ImageVector, title: String, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.size(40.dp).background(C.Surface2, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = C.Muted, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.widthIn(max = 400.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(text, style = MaterialTheme.typography.bodyMedium, color = C.Muted)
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
    AuthLayout("First launch", "Create the driving school administrator account. Data is stored encrypted on this device.") {
        Field(name, "Administrator name", { name = it })
        Field(login, "Login", { login = it })
        Field(pass, "Password (≥ 8 characters, letters and digits)", { pass = it }, password = true)
        Field(pass2, "Repeat password", { pass2 = it }, password = true)
        error?.let { Text(it, color = C.Danger, style = MaterialTheme.typography.bodyMedium) }
        BigButton("Create account", Modifier.fillMaxWidth().padding(top = 6.dp)) {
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
    AuthLayout("Sign in", "Administrator, instructor or student") {
        Field(login, "Login", { login = it })
        Field(pass, "Password", { pass = it }, password = true)
        error?.let { Text(it, color = C.Danger, style = MaterialTheme.typography.bodyMedium) }
        BigButton(if (busy) "Checking…" else "Sign in", Modifier.fillMaxWidth().padding(top = 6.dp), enabled = !busy) {
            busy = true
            scope.launch { error = container.sessions.login(login, pass); busy = false; if (error == null) { pass = ""; onDone() } }
        }
    }
}
