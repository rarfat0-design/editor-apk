package com.newseditor.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.media3.common.util.UnstableApi

@UnstableApi
class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // ব্যাকগ্রাউন্ডে কাজ চলার নোটিফিকেশন দেখানোর অনুমতি (অ্যান্ড্রয়েড ১৩+)
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) {}
                .launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFFE53935),
                    onPrimary = Color.White,
                    background = Color(0xFF0E0E10),
                    surface = Color(0xFF1B1B1F),
                    surfaceVariant = Color(0xFF26262C),
                ),
            ) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    App(vm)
                    CrashDialog()
                }
            }
        }
    }
}

@UnstableApi
@Composable
fun App(vm: MainViewModel) {
    var screen by rememberSaveable { mutableStateOf("home") }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }

    BackHandler(enabled = screen != "home") {
        screen = when (screen) {
            "editor" -> "presets"
            "edit" -> "import"
            else -> "home"
        }
    }

    when (screen) {
        "home" -> HomeScreen(
            onPreset = { screen = "presets" },
            onImport = { screen = "import" },
            onAuto = { screen = "auto" },
        )
        "presets" -> PresetListScreen(
            vm,
            onBack = { screen = "home" },
            onNew = { editingId = null; screen = "editor" },
            onEdit = { editingId = it.id; screen = "editor" },
        )
        "editor" -> PresetEditorScreen(
            vm,
            existing = vm.presets.firstOrNull { it.id == editingId },
            onClose = { screen = "presets" },
        )
        "import" -> ImportScreen(vm, onBack = { screen = "home" }, onEdit = { screen = "edit" })
        "auto" -> AutoScreen(vm, onBack = { screen = "home" }, onDone = { screen = "edit" })
        "edit" -> EditScreen(vm, onBack = { screen = "import" }, onEditPreset = { screen = "presets" })
    }
}
