package app.switchboard.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ExitToApp
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.switchboard.core.Prefs
import app.switchboard.platform.DesktopNotifier
import app.switchboard.ui.LocalNav
import app.switchboard.ui.common.ScreenHeader
import app.switchboard.ui.common.SectionLabel
import app.switchboard.ui.theme.Sbt

/** Notification settings on Linux: notify-send notifications while the app runs. */
@Composable
fun SettingsNotificationsScreen() {
    val c = Sbt.c
    val nav = LocalNav.current
    val available by DesktopNotifier.available.collectAsState()
    var enabled by remember { mutableStateOf(Prefs.getBool(DesktopNotifier.KEY_ENABLED, true)) }
    var sound by remember { mutableStateOf(Prefs.getBool(DesktopNotifier.KEY_SOUND, true)) }
    var text by remember { mutableStateOf(Prefs.getBool(DesktopNotifier.KEY_SHOW_TEXT, true)) }
    var background by remember { mutableStateOf(Prefs.getBool(app.switchboard.KEY_BACKGROUND, true)) }
    Column(Modifier.fillMaxSize().background(c.background)) {
        ScreenHeader("Notifications", onBack = { nav.pop() })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Column(
                Modifier.fillMaxWidth().padding(16.dp).background(c.surface, RoundedCornerShape(16.dp))
                    .border(1.dp, c.line, RoundedCornerShape(16.dp)).padding(16.dp),
            ) {
                Text(
                    if (available) "Notifications show up through your notification daemon (swaync, mako, dunst…) while Switchboard is running. Clicking one opens the chat."
                    else "notify-send isn't installed, so Switchboard can't show notifications. Install libnotify (on CachyOS/Arch: sudo pacman -S libnotify).",
                    style = Sbt.body, color = if (available) c.text else c.danger,
                )
            }
            ToggleRow("Desktop notifications", "Per-chat settings (mute, mentions only, snooze) still apply", enabled) {
                enabled = it; Prefs.putBool(DesktopNotifier.KEY_ENABLED, it)
            }
            ToggleRow("Play a sound", null, sound) { sound = it; Prefs.putBool(DesktopNotifier.KEY_SOUND, it) }
            ToggleRow("Show message text", "Off: notifications only say who it's from", text) { text = it; Prefs.putBool(DesktopNotifier.KEY_SHOW_TEXT, it) }
            SectionLabel("When you close the window")
            ToggleRow("Keep running in the background", "Notifications keep coming; open Switchboard again to bring the window back", background) {
                background = it; Prefs.putBool(app.switchboard.KEY_BACKGROUND, it)
            }
            app.switchboard.ui.common.ListRow("Quit Switchboard", "Ctrl+Q", Icons.AutoMirrored.Outlined.ExitToApp) {
                kotlin.system.exitProcess(0)
            }
            SectionLabel("Tip")
            Text(
                "To keep notifications coming, start Switchboard when you log in: add  exec-once = switchboard  to your Hyprland config.",
                style = Sbt.small, color = c.textMuted, modifier = Modifier.padding(horizontal = 20.dp),
            )
        }
    }
}
