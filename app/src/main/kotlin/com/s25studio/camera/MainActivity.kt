package com.s25studio.camera

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.luminance
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.s25studio.camera.ui.theme.SystemBarIcons
import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.s25studio.camera.data.AppSettings
import com.s25studio.camera.ui.S25Root
import com.s25studio.camera.ui.screens.PermissionScreen
import com.s25studio.camera.ui.theme.S25Theme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val settings by graph.settings.settings.collectAsState(initial = AppSettings(), context = kotlinx.coroutines.Dispatchers.Main.immediate)
            S25Theme(settings.uiStyle, settings.theme) {
                PermissionGate { S25Root(settings) }
            }
        }
    }
}

@Composable
private fun PermissionGate(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var denied by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok; denied = !ok
    }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }
    // Coming back from the phone's Settings with the permission granted there.
    LifecycleResumeEffect(Unit) {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) granted = true
        onPauseOrDispose {}
    }
    if (!granted) SystemBarIcons(onDark = MaterialTheme.colorScheme.background.luminance() < 0.5f)
    if (granted) content() else PermissionScreen(denied) { launcher.launch(Manifest.permission.CAMERA) }
}
