package app.switchboard.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.switchboard.platform.PlatformBackHandler
import app.switchboard.ui.home.HomeScreen
import app.switchboard.ui.home.LocalRoomUi
import app.switchboard.ui.home.RoomUi
import app.switchboard.ui.home.RoomUiHost
import app.switchboard.ui.theme.Sbt

/** Phone layout: one screen at a time, with the chat list underneath. */
@Composable
fun MainLayout(nav: Nav, ui: RoomUi) {
    val c = Sbt.c
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { nav.messages.collect { snackbar.showSnackbar(it) } }
    CompositionLocalProvider(LocalNav provides nav, LocalRoomUi provides ui) {
        Box(Modifier.fillMaxSize().background(c.background).statusBarsPadding().navigationBarsPadding()) {
            // Home stays underneath so it keeps its place while a chat is open.
            HomeScreen()
            val screen = nav.current
            PlatformBackHandler(enabled = nav.stack.size > 1) { nav.pop() }
            if (screen != Screen.Home) {
                Box(Modifier.fillMaxSize().background(c.background)) { ScreenContent(screen) }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 80.dp))
        }
        RoomUiHost(ui)
        VerifyPrompt(nav)
    }
}

