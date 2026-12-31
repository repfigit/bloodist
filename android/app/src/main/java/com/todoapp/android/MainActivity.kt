package com.todoapp.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.todoapp.android.notifications.ReminderWorker
import com.todoapp.android.ui.TodoAppScreen
import com.todoapp.android.ui.TodoTheme
import com.todoapp.android.ui.TodoViewModel

class MainActivity : ComponentActivity() {
    private val openQuickAddSignal = mutableStateOf(0)

    private val requestNotifPerm = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* handled silently */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ReminderWorker.schedule(applicationContext)

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            requestNotifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        handleIntent(intent)

        setContent {
            TodoTheme {
                val vm: TodoViewModel = viewModel()
                androidx.compose.runtime.DisposableEffect(Unit) {
                    val obs = androidx.lifecycle.LifecycleEventObserver { _, event ->
                        if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                            vm.onForeground()
                        }
                    }
                    lifecycle.addObserver(obs)
                    onDispose { lifecycle.removeObserver(obs) }
                }
                TodoAppScreen(vm = vm, quickAddSignal = openQuickAddSignal.value)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_QUICK_ADD, false) == true) {
            openQuickAddSignal.value += 1
        }
    }

    companion object {
        const val EXTRA_QUICK_ADD = "com.todoapp.android.EXTRA_QUICK_ADD"
    }
}
