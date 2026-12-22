package com.taplock.accessibility

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.taplock.accessibility.service.DoubleTapLockService

class MainActivity : ComponentActivity() {

    private val serviceEnabledState = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                val enabled by serviceEnabledState
                Surface(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Text(
                            text = "TapLock",
                            style = MaterialTheme.typography.headlineMedium
                        )
                        Text(
                            text = "v2.0.0 · Zone: full-screen · Overlay: invisible · Home only: on · Lock screen: on",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            text = if (enabled) {
                                "Accessibility service is active. Double tap anywhere on the screen to turn the screen off."
                            } else {
                                "Enable TapLock in Android Accessibility Settings to turn the screen off with a double tap."
                            },
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Button(onClick = { openAccessibilitySettings() }) {
                            Text(if (enabled) "Manage Accessibility Service" else "Open Accessibility Settings")
                        }
                        OutlinedButton(onClick = { requestBatteryExemption() }) {
                            Text("Disable Battery Optimization")
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        serviceEnabledState.value = isServiceEnabled(this)
    }

    private fun openAccessibilitySettings() {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        startActivity(intent)
    }

    private fun requestBatteryExemption() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        }
    }

    private fun isServiceEnabled(context: Context): Boolean {
        val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        val expected = ComponentName(context, DoubleTapLockService::class.java)
        return am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { info ->
                val svc = info.resolveInfo.serviceInfo
                svc.packageName == expected.packageName && svc.name == expected.className
            }
    }
}
