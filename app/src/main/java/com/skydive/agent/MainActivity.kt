package com.skydive.agent

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.skydive.agent.accessibility.SkydiveAccessibilityService
import com.skydive.agent.data.SecurePrefs
import com.skydive.agent.overlay.SkydiveOverlayService

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = SecurePrefs(applicationContext)

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    SetupScreen(prefs = prefs)
                }
            }
        }
    }
}

@Composable
private fun SetupScreen(prefs: SecurePrefs) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var apiKey by remember { mutableStateOf(prefs.geminiApiKey) }
    var modelName by remember { mutableStateOf(prefs.modelName) }
    var maxSteps by remember { mutableFloatStateOf(prefs.maxSteps.toFloat()) }
    var confirmRisky by remember { mutableStateOf(prefs.requireConfirmOnRisky) }
    var savedNotice by remember { mutableStateOf("") }

    var hasOverlay by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var hasAccessibility by remember { mutableStateOf(SkydiveAccessibilityService.isConnected) }
    var hasMic by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var overlayActive by remember { mutableStateOf(SkydiveOverlayService.isRunning) }

    fun refreshStates() {
        hasOverlay = Settings.canDrawOverlays(context)
        hasAccessibility = SkydiveAccessibilityService.isConnected
        hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        overlayActive = SkydiveOverlayService.isRunning
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshStates()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val micLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { refreshStates() }

    val ready = hasOverlay && hasAccessibility && hasMic && apiKey.isNotBlank()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "Skydive Agent",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "On-device Android screen-control agent powered directly by the Gemini API.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("1. Permissions", fontWeight = FontWeight.SemiBold)

                PermissionRow(
                    title = "Accessibility Service",
                    granted = hasAccessibility,
                    buttonLabel = "Enable"
                ) {
                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }

                PermissionRow(
                    title = "Display Over Other Apps",
                    granted = hasOverlay,
                    buttonLabel = "Allow"
                ) {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:${context.packageName}")
                        )
                    )
                }

                PermissionRow(
                    title = "Microphone (Voice Input)",
                    granted = hasMic,
                    buttonLabel = "Grant"
                ) {
                    val perms = buildList {
                        add(Manifest.permission.RECORD_AUDIO)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            add(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }.toTypedArray()
                    micLauncher.launch(perms)
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("2. Gemini Settings (Stored Locally)", fontWeight = FontWeight.SemiBold)

                OutlinedTextField(
                    value = apiKey,
                    onValueChange = {
                        apiKey = it
                        savedNotice = ""
                    },
                    label = { Text("Gemini API Key") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = modelName,
                    onValueChange = {
                        modelName = it
                        savedNotice = ""
                    },
                    label = { Text("Model Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text("Max steps per task: ${maxSteps.toInt()}")
                Slider(
                    value = maxSteps,
                    onValueChange = { maxSteps = it },
                    valueRange = 5f..30f,
                    steps = 24
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Confirm risky actions (Send/Pay/Delete)")
                    Switch(checked = confirmRisky, onCheckedChange = { confirmRisky = it })
                }

                Button(
                    onClick = {
                        prefs.geminiApiKey = apiKey
                        prefs.modelName = modelName
                        prefs.maxSteps = maxSteps.toInt()
                        prefs.requireConfirmOnRisky = confirmRisky
                        savedNotice = "Saved securely on device."
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Save Settings")
                }

                if (savedNotice.isNotEmpty()) {
                    Text(savedNotice, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                enabled = ready,
                onClick = {
                    prefs.geminiApiKey = apiKey
                    prefs.modelName = modelName
                    val intent = Intent(context, SkydiveOverlayService::class.java)
                    ContextCompat.startForegroundService(context, intent)
                    overlayActive = true
                },
                modifier = Modifier.weight(1f)
            ) {
                Text(if (overlayActive) "Overlay Running" else "Start Overlay")
            }

            OutlinedButton(
                onClick = {
                    context.stopService(Intent(context, SkydiveOverlayService::class.java))
                    overlayActive = false
                },
                modifier = Modifier.weight(1f)
            ) {
                Text("Stop Overlay")
            }
        }

        if (!ready) {
            Text(
                text = "Complete all 3 permissions and save a Gemini API key to enable the floating overlay.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    granted: Boolean,
    buttonLabel: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = if (granted) "Ready" else "Required",
                style = MaterialTheme.typography.bodySmall,
                color = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
            )
        }
        OutlinedButton(onClick = onClick) {
            Text(if (granted) "Open" else buttonLabel)
        }
    }
}
