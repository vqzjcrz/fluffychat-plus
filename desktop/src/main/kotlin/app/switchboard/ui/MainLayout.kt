package app.switchboard.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.switchboard.platform.LogoMark
import app.switchboard.ui.home.HomeScreen
import app.switchboard.ui.home.LocalRoomUi
import app.switchboard.ui.home.RoomUi
import app.switchboard.ui.home.RoomUiHost
import app.switchboard.ui.theme.Sbt

/**
 * Desktop layout: spaces and chats on the left, the open chat (or settings) on the
 * right. Narrow windows fall back to one screen at a time, like the phone.
 */
@Composable
fun MainLayout(nav: Nav, ui: RoomUi) {
    val c = Sbt.c
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { nav.messages.collect { snackbar.showSnackbar(it) } }
    val density = LocalDensity.current
    val wide = remember { androidx.compose.runtime.mutableStateOf(true) }
    CompositionLocalProvider(LocalNav provides nav, LocalRoomUi provides ui) {
        Box(
            Modifier.fillMaxSize().background(c.background)
                .onSizeChanged { wide.value = with(density) { it.width.toDp() } >= 760.dp },
        ) {
            val screen = nav.current
            if (wide.value) {
                Row(Modifier.fillMaxSize()) {
                    Box(Modifier.width(400.dp).fillMaxHeight()) { HomeScreen() }
                    Box(Modifier.width(1.dp).fillMaxHeight().background(c.line))
                    Box(Modifier.weight(1f).fillMaxHeight().background(c.background)) {
                        if (screen == Screen.Home) EmptyPane() else ScreenContent(screen)
                    }
                }
            } else {
                HomeScreen()
                if (screen != Screen.Home) Box(Modifier.fillMaxSize().background(c.background)) { ScreenContent(screen) }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp))
        }
        RoomUiHost(ui)
        VerifyPrompt(nav)
    }
}

@Composable
private fun EmptyPane() {
    val c = Sbt.c
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center) {
        LogoMark(Modifier.size(72.dp).clip(RoundedCornerShape(18.dp)))
        Spacer(Modifier.height(14.dp))
        Text("Pick a chat", style = Sbt.rowTitle, color = c.text)
        Spacer(Modifier.height(4.dp))
        Text("Esc goes back · Ctrl+Q quits", style = Sbt.small, color = c.textMuted)
    }
}
