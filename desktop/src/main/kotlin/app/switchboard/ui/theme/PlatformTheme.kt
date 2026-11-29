package app.switchboard.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font

private fun font(file: String, weight: FontWeight, style: FontStyle = FontStyle.Normal) = Font(
    identity = file,
    data = FontFamily::class.java.getResourceAsStream("/fonts/$file")?.readBytes()
        ?: Thread.currentThread().contextClassLoader.getResourceAsStream("fonts/$file")!!.readBytes(),
    weight = weight,
    style = style,
)

val Inter = FontFamily(
    font("inter_regular.otf", FontWeight.Normal),
    font("inter_italic.otf", FontWeight.Normal, FontStyle.Italic),
    font("inter_medium.otf", FontWeight.Medium),
    font("inter_semibold.otf", FontWeight.SemiBold),
    font("inter_bold.otf", FontWeight.Bold),
    font("inter_extrabold.otf", FontWeight.ExtraBold),
    font("inter_black.otf", FontWeight.Black),
)

val InterDisplay = FontFamily(
    font("inter_display_bold.otf", FontWeight.Bold),
    font("inter_display_extrabold.otf", FontWeight.ExtraBold),
    font("inter_display_black.otf", FontWeight.Black),
)

/** Linux has no system color palette to follow; Material You uses your picked color. */
@Composable
fun systemColorScheme(dark: Boolean): ColorScheme? = null
