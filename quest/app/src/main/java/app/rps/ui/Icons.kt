package app.rps.ui

import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Stroke icons in the style of SF Symbols, drawn white and tinted where used */
object Icons
{
	private fun stroke(vararg paths: String, width: Float = 1.8f): ImageVector =
		ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f).apply {
			paths.forEach {
				addPath(addPathNodes(it), stroke = SolidColor(Color.White), strokeLineWidth = width,
					strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
			}
		}.build()

	private fun fill(path: String): ImageVector =
		ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
			.addPath(addPathNodes(path), fill = SolidColor(Color.White)).build()

	private fun circle(cx: Float, cy: Float, r: Float) = "M${cx - r},${cy}a$r,$r 0 1,0 ${2 * r},0a$r,$r 0 1,0 ${-2 * r},0"

	private fun rect(x: Float, y: Float, w: Float, h: Float, r: Float) =
		"M${x + r},${y}h${w - 2 * r}a$r,$r 0 0 1 $r,${r}v${h - 2 * r}a$r,$r 0 0 1 ${-r},${r}h${-(w - 2 * r)}a$r,$r 0 0 1 ${-r},${-r}v${-(h - 2 * r)}a$r,$r 0 0 1 $r,${-r}z"

	val controller = stroke("M6 11h4", "M8 9v4", "M15 12h.01", "M18 10h.01",
		"M17.32 5H6.68a4 4 0 0 0-3.98 3.59l-.7 7.03A3 3 0 0 0 5 18.92c1.04 0 1.94-.6 2.37-1.52L8 16h8l.63 1.4A2.6 2.6 0 0 0 19 18.92a3 3 0 0 0 3-3.3l-.7-7.03A4 4 0 0 0 17.32 5z")
	val bolt = stroke("M13 2 4 14h7l-1 8 9-12h-7l1-8z")
	val expand = stroke("M15 3h6v6", "M9 21H3v-6", "M21 3l-7 7", "M3 21l7-7")
	val eye = stroke("M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7S2 12 2 12z", circle(12f, 12f, 3f))
	val lock = stroke(rect(5f, 11f, 14f, 10f, 2f), "M8 11V7a4 4 0 0 1 8 0v4")
	val check = stroke("M20 6 9 17l-5-5", width = 2.2f)
	val chevronRight = stroke("m9 18 6-6-6-6", width = 2.4f)
	val chevronLeft = stroke("m15 18-6-6 6-6", width = 2.4f)
	val gear = stroke(
		"M12.22 2h-.44a2 2 0 0 0-2 2v.18a2 2 0 0 1-1 1.73l-.43.25a2 2 0 0 1-2 0l-.15-.08a2 2 0 0 0-2.73.73l-.22.38a2 2 0 0 0 .73 2.73l.15.1a2 2 0 0 1 1 1.72v.51a2 2 0 0 1-1 1.74l-.15.09a2 2 0 0 0-.73 2.73l.22.38a2 2 0 0 0 2.73.73l.15-.08a2 2 0 0 1 2 0l.43.25a2 2 0 0 1 1 1.73V20a2 2 0 0 0 2 2h.44a2 2 0 0 0 2-2v-.18a2 2 0 0 1 1-1.73l.43-.25a2 2 0 0 1 2 0l.15.08a2 2 0 0 0 2.73-.73l.22-.39a2 2 0 0 0-.73-2.73l-.15-.08a2 2 0 0 1-1-1.74v-.5a2 2 0 0 1 1-1.74l.15-.09a2 2 0 0 0 .73-2.73l-.22-.38a2 2 0 0 0-2.73-.73l-.15.08a2 2 0 0 1-2 0l-.43-.25a2 2 0 0 1-1-1.73V4a2 2 0 0 0-2-2z",
		circle(12f, 12f, 3f), width = 1.7f)
	val play = fill("M7 4.5v15a1 1 0 0 0 1.5.86l12.5-7.5a1 1 0 0 0 0-1.72L8.5 3.64A1 1 0 0 0 7 4.5z")
	val refresh = stroke("M21 12a9 9 0 1 1-3-6.7L21 8", "M21 3v5h-5", width = 2.2f)
	val wifi = stroke("M5 12.55a11 11 0 0 1 14.08 0", "M1.42 9a16 16 0 0 1 21.16 0", "M8.53 16.11a6 6 0 0 1 6.95 0", "M12 20h.01", width = 1.9f)
	val curved = stroke("M3 7c6-2 12-2 18 0v10c-6-2-12-2-18 0z")
	val flat = stroke(rect(3f, 6f, 18f, 12f, 1.5f))
	val sparkles = stroke("M12 3l1.9 4.6L18.5 9l-4.6 1.9L12 15.5l-1.9-4.6L5.5 9l4.6-1.4z", "M19 15l.8 2 2 .8-2 .8-.8 2-.8-2-2-.8 2-.8z", width = 1.9f)
	val console = stroke(rect(8f, 2f, 8f, 20f, 3f), "M12 5v14", width = 1.9f)
	val info = stroke(circle(12f, 12f, 9f), "M12 16v-4", "M12 8h.01", width = 1.9f)
	val warning = stroke("M12 9v4", "M12 17h.01", "M10.29 3.86 1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z", width = 2f)
	val power = stroke("M12 2v10", "M18.4 6.6a9 9 0 1 1-12.77.04", width = 2f)
	val move = stroke("M5 9l-3 3 3 3", "M9 5l3-3 3 3", "M15 19l-3 3-3-3", "M19 9l3 3-3 3", "M2 12h20", "M12 2v20")
	val close = stroke("M18 6 6 18", "M6 6l12 12", width = 2.4f)
	val search = stroke(circle(11f, 11f, 8f), "m21 21-4.3-4.3", width = 2f)
	val signal = stroke("M2 20h.01", "M7 20v-4", "M12 20v-8", "M17 20V8", width = 2.2f)
	val minus = stroke("M5 12h14", width = 2.4f)
	val plus = stroke("M5 12h14", "M12 5v14", width = 2.4f)
	val eyeOff = stroke("M9.88 9.88a3 3 0 1 0 4.24 4.24", "M10.73 5.08A10.43 10.43 0 0 1 12 5c7 0 10 7 10 7a13.16 13.16 0 0 1-1.67 2.68",
		"M6.61 6.61A13.53 13.53 0 0 0 2 12s3 7 10 7a9.74 9.74 0 0 0 5.39-1.61", "m2 2 20 20")
	val sun = stroke(circle(12f, 12f, 4f), "M12 2v2", "M12 20v2", "m4.93 4.93 1.41 1.41", "m17.66 17.66 1.41 1.41", "M2 12h2", "M20 12h2", "m6.34 17.66-1.41 1.41", "m19.07 4.93-1.41 1.41", width = 1.9f)
	val bluetooth = stroke("m7 7 10 10-5 5V2l5 5L7 17", width = 1.9f)
}
