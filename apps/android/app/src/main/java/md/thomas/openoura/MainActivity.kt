package md.thomas.openoura

import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import md.thomas.openoura.ble.RingSync
import md.thomas.openoura.store.AppUiMode
import md.thomas.openoura.store.UiModeStore
import md.thomas.openoura.ui.AppNav
import md.thomas.openoura.ui.OpenOuraTheme
import md.thomas.openoura.ui.SummaryViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        val initialMode = UiModeStore.load(this)
        val initialSystemDark =
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        applyEdgeToEdge(initialMode, initialSystemDark)
        super.onCreate(savedInstanceState)
        setContent {
            var uiMode by remember { mutableStateOf(initialMode) }
            val systemDark = isSystemInDarkTheme()

            SideEffect {
                applyEdgeToEdge(uiMode, systemDark)
            }

            OpenOuraTheme(uiMode = uiMode, dark = systemDark) {
                val vm: SummaryViewModel = viewModel()
                val ring: RingSync = viewModel()
                // System-bar insets are applied once inside AppNav, so every destination
                // gets them rather than only the ones that accept a modifier.
                AppNav(
                    vm = vm,
                    ring = ring,
                    uiMode = uiMode,
                    onSelectUiMode = { next ->
                        uiMode = next
                        UiModeStore.save(this@MainActivity, next)
                    },
                )
            }
        }
    }

    private fun applyEdgeToEdge(mode: AppUiMode, systemDark: Boolean) {
        if (mode == AppUiMode.RING_DARK) {
            enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
                navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            )
        } else {
            enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { systemDark },
                navigationBarStyle = SystemBarStyle.auto(
                    Color.argb(0xe6, 0xFF, 0xFF, 0xFF),
                    Color.argb(0x80, 0x1b, 0x1b, 0x1b),
                ) { systemDark },
            )
        }
    }
}
