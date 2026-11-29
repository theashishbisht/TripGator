package app.tripgator.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.tripgator.R

/**
 * Every colour TripGator picks itself. The comment after each one is its purpose: review/framework.html is built
 * from these lines. Anything not listed is Material 3's standard dark theme.
 */
object Palette {
    val Green = Color(0xFF8BC34A)       // Primary: main buttons, connected state
    val Amber = Color(0xFFF2B705)       // Secondary and tertiary: warnings and notices
    val Route = Color(0xFF2979FF)       // Chosen route on both maps; unlike traffic's green, orange and red
    val RouteEdge = Color(0xFF0B2F8A)   // Dark edge under the chosen route
    val OtherRoute = Color(0xFF78828C)  // Routes you can choose but haven't, on both maps
    val StopDot = Color(0xFFD32F2F)     // Stops and destination on the OpenStreetMap map
    val StartDot = Color(0xFF2E7D32)    // Chosen start on the OpenStreetMap map
    val MeDot = Color(0xFF1E88E5)       // Your position on the OpenStreetMap map
    val MapButton = Color(0xFFFFFFFF)   // My location and Pick location buttons on a light map
    val MapButtonInk = Color(0xFF5F6368) // Their icon and text on a light map
    val MapButtonDark = Color(0xFF2B2930) // The same buttons on the dark map
    val MapButtonDarkInk = Color(0xFFCAC4D0) // Their icon and text on the dark map
    val DotEdge = Color(0xFFFFFFFF)     // Ring around the OpenStreetMap dots
}

/** For the MapLibre map, which takes colours as text. */
fun Color.hex(): String = "#%06X".format(toArgb() and 0xFFFFFF)

/** Heavy, tightly cut capitals for titles, in the manner of the film poster for The Odyssey (see the Framework page). */
val TitleFont = FontFamily(Font(R.font.inter_tight_black, FontWeight.Black))

private val type = Typography().run {
    copy(
        headlineLarge = headlineLarge.copy(fontFamily = TitleFont, fontWeight = FontWeight.Black, letterSpacing = 1.sp),
        titleLarge = titleLarge.copy(fontFamily = TitleFont, fontWeight = FontWeight.Black, letterSpacing = 0.8.sp),
    )
}

@Composable
fun TripGatorTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(primary = Palette.Green, secondary = Palette.Amber, tertiary = Palette.Amber),
    typography = type,
    content = content,
)
