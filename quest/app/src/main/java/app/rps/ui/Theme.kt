package app.rps.ui

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.rps.R

/** Apple dark palette */
object Palette
{
	val background = Color(0xFF0A0B10)
	val text = Color(0xF5FFFFFF)
	val secondary = Color(0xB3EBEBF5)
	val tertiary = Color(0x9EEBEBF5)
	val separator = Color(0x14FFFFFF)
	val blue = Color(0xFF0A84FF)
	val cyan = Color(0xFF5AC8FA)
	val green = Color(0xFF30D158)
	val orange = Color(0xFFFF9F0A)
	val red = Color(0xFFFF453A)
	val gray = Color(0xFF8E8E93)
}

private fun pretendard(weight: Int) =
	Font(R.font.pretendard, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)))

// SF Pro can't ship on Android, Pretendard is drawn after it (and Apple SD Gothic Neo for Hangul)
val Pretendard = FontFamily(pretendard(400), pretendard(500), pretendard(600), pretendard(700))

object Type
{
	val largeTitle = TextStyle(fontFamily = Pretendard, fontSize = 56.sp, lineHeight = 62.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.02).em, color = Palette.text)
	val title1 = TextStyle(fontFamily = Pretendard, fontSize = 44.sp, lineHeight = 52.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.02).em, color = Palette.text)
	val title2 = TextStyle(fontFamily = Pretendard, fontSize = 34.sp, lineHeight = 42.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.01).em, color = Palette.text)
	val title3 = TextStyle(fontFamily = Pretendard, fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold, color = Palette.text)
	val headline = TextStyle(fontFamily = Pretendard, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
	val body = TextStyle(fontFamily = Pretendard, fontSize = 18.sp, lineHeight = 26.sp, color = Palette.text)
	val bodySecondary = body.copy(color = Palette.secondary)
	val subhead = TextStyle(fontFamily = Pretendard, fontSize = 17.sp, lineHeight = 25.sp, color = Palette.secondary)
	val callout = TextStyle(fontFamily = Pretendard, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium, color = Palette.text)
	val footnote = TextStyle(fontFamily = Pretendard, fontSize = 15.sp, lineHeight = 21.sp, color = Palette.tertiary)
	val button = TextStyle(fontFamily = Pretendard, fontSize = 19.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, color = Color.Black)
}

@Composable
fun Text(text: String, style: TextStyle, modifier: Modifier = Modifier, align: TextAlign? = null, maxLines: Int = Int.MAX_VALUE)
{
	BasicText(
		text = text,
		modifier = modifier,
		style = if(align != null) style.copy(textAlign = align) else style,
		maxLines = maxLines,
		overflow = TextOverflow.Ellipsis)
}
