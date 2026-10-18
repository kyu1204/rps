package app.rps.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle

val LocalBackdrop = staticCompositionLocalOf<Backdrop?> { null }

/** Dark ambient scene with soft light pools, the content the Liquid Glass refracts */
@Composable
fun Scene(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit)
{
	val backdrop = rememberLayerBackdrop()
	Box(modifier.fillMaxSize().background(Palette.background))
	{
		Box(Modifier.fillMaxSize().layerBackdrop(backdrop))
		{
			Box(Modifier.offset((-160).dp, (-220).dp).size(720.dp)
				.blur(120.dp, BlurredEdgeTreatment.Unbounded)
				.background(Color(0xFF1D4ED8).copy(alpha = 0.42f), CircleShape))
			Box(Modifier.align(Alignment.BottomEnd).offset(220.dp, 280.dp).size(780.dp)
				.blur(130.dp, BlurredEdgeTreatment.Unbounded)
				.background(Color(0xFF0E7490).copy(alpha = 0.38f), CircleShape))
		}
		CompositionLocalProvider(LocalBackdrop provides backdrop) { content() }
	}
}

/** Liquid Glass material: refracting, blurred, vibrant, with a specular rim */
@Composable
fun Modifier.glass(shape: Shape, tint: Color = Color.White.copy(alpha = 0.07f), blurRadius: Dp = 18.dp, lens: Boolean = true): Modifier
{
	val backdrop = LocalBackdrop.current ?: return this.background(Color.White.copy(alpha = 0.10f), shape)
	return this.drawBackdrop(
		backdrop = backdrop,
		shape = { shape },
		effects = {
			vibrancy()
			blur(blurRadius.toPx())
			if(lens)
				lens(14.dp.toPx(), 28.dp.toPx())
		},
		onDrawSurface = { drawRect(tint) })
}

fun cardShape(radius: Dp = 36.dp): Shape = RoundedRectangle(radius)
val capsule: Shape get() = Capsule()

/** Press shrink and hover brighten, the visionOS hover effect for controller rays and hands */
@Composable
private fun Modifier.interactive(interaction: MutableInteractionSource, enabled: Boolean, onClick: () -> Unit, hoverOverlay: Color = Color.White.copy(alpha = 0.08f), shape: Shape): Modifier
{
	val pressed by interaction.collectIsPressedAsState()
	val hovered by interaction.collectIsHoveredAsState()
	val scale by animateFloatAsState(if(pressed) 0.96f else if(hovered) 1.02f else 1f, spring(stiffness = 700f), label = "scale")
	val overlay by animateColorAsState(if(hovered || pressed) hoverOverlay else Color.Transparent, label = "hover")
	return this
		.graphicsLayer { scaleX = scale; scaleY = scale }
		.clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
		.drawWithContent {
			drawContent()
			if(overlay.alpha > 0f)
				drawOutline(shape.createOutline(size, layoutDirection, this), overlay)
		}
}

@Composable
fun Icon(icon: ImageVector, tint: Color = Palette.text, size: Dp = 24.dp, modifier: Modifier = Modifier)
{
	Image(icon, contentDescription = null, modifier = modifier.size(size), colorFilter = ColorFilter.tint(tint))
}

/** Solid white capsule, one per screen */
@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true, loading: Boolean = false, height: Dp = 58.dp)
{
	val interaction = remember { MutableInteractionSource() }
	Row(
		modifier
			.height(height)
			.interactive(interaction, enabled && !loading, onClick, Color.Black.copy(alpha = 0.06f), capsule)
			.background(if(enabled) Color.White else Color.White.copy(alpha = 0.35f), capsule)
			.padding(horizontal = 28.dp),
		horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
		verticalAlignment = Alignment.CenterVertically)
	{
		if(loading)
			Spinner(Color.Black, 22.dp)
		else if(icon != null)
			Icon(icon, Color.Black, 22.dp)
		Text(text, Type.button)
	}
}

/** Glass capsule for secondary actions */
@Composable
fun GlassButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, textColor: Color = Palette.text, height: Dp = 54.dp, selected: Boolean = false)
{
	val interaction = remember { MutableInteractionSource() }
	val color = if(selected) Color.Black else textColor
	Row(
		modifier
			.height(height)
			.interactive(interaction, true, onClick, shape = capsule)
			// a toggle that's on fills like a selected segment
			.then(if(selected) Modifier.background(Color.White.copy(alpha = 0.92f), capsule) else Modifier.glass(capsule))
			.padding(horizontal = 26.dp),
		horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
		verticalAlignment = Alignment.CenterVertically)
	{
		if(icon != null)
			Icon(icon, color, 20.dp)
		Text(text, Type.callout.copy(fontSize = Type.body.fontSize, color = color))
	}
}

/** Plain blue text button */
@Composable
fun LinkButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = Palette.blue)
{
	val interaction = remember { MutableInteractionSource() }
	Box(
		modifier
			.heightIn(min = 46.dp)
			.interactive(interaction, true, onClick, shape = capsule)
			.padding(horizontal = 20.dp),
		contentAlignment = Alignment.Center)
	{
		Text(text, Type.callout.copy(fontSize = Type.subhead.fontSize, color = color))
	}
}

@Composable
fun GlassIconButton(icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 56.dp)
{
	val interaction = remember { MutableInteractionSource() }
	Box(
		modifier
			.size(size)
			.interactive(interaction, true, onClick, shape = CircleShape)
			.glass(CircleShape),
		contentAlignment = Alignment.Center)
	{
		Icon(icon, Palette.text, size * 0.46f)
	}
}

@Composable
fun GlassCard(modifier: Modifier = Modifier, radius: Dp = 36.dp, content: @Composable ColumnScope.() -> Unit)
{
	Column(modifier.glass(cardShape(radius)), content = content)
}

@Composable
fun StepDots(count: Int, index: Int)
{
	Row(horizontalArrangement = Arrangement.spacedBy(8.dp))
	{
		repeat(count) {
			val width by animateDpAsState(if(it == index) 22.dp else 7.dp, label = "dot")
			Box(Modifier.size(width, 7.dp).background(if(it == index) Color.White else Color.White.copy(alpha = 0.32f), RoundedCornerShape(4.dp)))
		}
	}
}

@Composable
fun IconTile(icon: ImageVector, tint: Color = Palette.cyan, size: Dp = 54.dp, background: Color = Palette.blue.copy(alpha = 0.18f), shape: Shape = RoundedRectangle(16.dp))
{
	Box(Modifier.size(size).background(background, shape), contentAlignment = Alignment.Center)
	{
		Icon(icon, tint, size * 0.48f)
	}
}

@Composable
fun SegmentedControl(options: List<String>, selected: Int?, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, height: Dp = 46.dp)
{
	Row(
		modifier.background(Color.Black.copy(alpha = 0.30f), RoundedCornerShape(16.dp)).padding(4.dp),
		horizontalArrangement = Arrangement.spacedBy(4.dp))
	{
		options.forEachIndexed { i, option ->
			val interaction = remember { MutableInteractionSource() }
			val isSelected = i == selected
			val background by animateColorAsState(if(isSelected) Color.White.copy(alpha = 0.92f) else Color.Transparent, label = "segment")
			Box(
				Modifier
					.weight(1f)
					.height(height)
					.interactive(interaction, true, { onSelect(i) }, shape = RoundedCornerShape(12.dp))
					.background(background, RoundedCornerShape(12.dp)),
				contentAlignment = Alignment.Center)
			{
				Text(option, Type.callout.copy(fontSize = Type.subhead.fontSize, color = if(isSelected) Color.Black else Palette.text))
			}
		}
	}
}

/** iOS grouped list section */
@Composable
fun ListGroup(modifier: Modifier = Modifier, header: String? = null, footer: String? = null, content: @Composable ColumnScope.() -> Unit)
{
	Column(modifier)
	{
		if(header != null)
			Text(header, Type.footnote.copy(color = Palette.tertiary), Modifier.padding(start = 20.dp, bottom = 10.dp))
		Column(Modifier.fillMaxWidth().glass(cardShape(22.dp), lens = false), content = content)
		if(footer != null)
			Text(footer, Type.footnote, Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp))
	}
}

@Composable
fun ListRow(label: String, modifier: Modifier = Modifier, value: String? = null, labelColor: Color = Palette.text, chevron: Boolean = false, divider: Boolean = true, onClick: (() -> Unit)? = null, trailing: (@Composable () -> Unit)? = null)
{
	val interaction = remember { MutableInteractionSource() }
	Column(modifier)
	{
		Row(
			Modifier
				.fillMaxWidth()
				.heightIn(min = 60.dp)
				.then(if(onClick != null) Modifier.interactive(interaction, true, onClick, shape = RoundedCornerShape(0.dp)) else Modifier)
				.padding(horizontal = 20.dp),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(12.dp))
		{
			Text(label, Type.body.copy(color = labelColor), Modifier.weight(1f))
			if(value != null)
				Text(value, Type.bodySecondary)
			trailing?.invoke()
			if(chevron)
				Icon(Icons.chevronRight, Palette.tertiary, 16.dp)
		}
		if(divider)
			Box(Modifier.padding(start = 20.dp).fillMaxWidth().height(1.dp).background(Palette.separator))
	}
}

/** iOS switch */
@Composable
fun Toggle(checked: Boolean, onChange: (Boolean) -> Unit)
{
	val interaction = remember { MutableInteractionSource() }
	val track by animateColorAsState(if(checked) Palette.green else Color.White.copy(alpha = 0.16f), label = "track")
	val knob by animateDpAsState(if(checked) 22.dp else 2.dp, spring(stiffness = 800f), label = "knob")
	Box(
		Modifier
			.size(51.dp, 31.dp)
			.clip(capsule)
			.clickable(interaction, null, role = Role.Switch) { onChange(!checked) }
			.background(track, capsule))
	{
		Box(Modifier.offset(knob, 2.dp).size(27.dp).background(Color.White, CircleShape))
	}
}

/** iOS slider: white thumb on a thin track, blue fill */
@Composable
fun ValueSlider(value: Float, onChange: (Float) -> Unit, modifier: Modifier = Modifier, range: ClosedFloatingPointRange<Float> = 0f..1f, steps: Float = 0f)
{
	var width by remember { mutableStateOf(IntSize.Zero) }
	val currentOnChange by rememberUpdatedState(onChange)
	val density = LocalDensity.current
	// the thumb stays inside the slider like on iOS: its center runs from one radius in to one radius short of the end
	val thumb = with(density) { 28.dp.toPx() }
	val travel = (width.width - thumb).coerceAtLeast(1f)
	fun valueAt(x: Float): Float
	{
		val fraction = ((x - thumb / 2) / travel).coerceIn(0f, 1f)
		val raw = range.start + fraction * (range.endInclusive - range.start)
		return if(steps > 0f) (Math.round(raw / steps) * steps).coerceIn(range) else raw
	}
	val fraction = ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
	val center = thumb / 2 + travel * fraction
	Box(
		modifier
			.height(36.dp)
			.onSizeChanged { width = it }
			.pointerInput(range, steps) { detectTapGestures { currentOnChange(valueAt(it.x)) } }
			.pointerInput(range, steps) { detectHorizontalDragGestures { change, _ -> currentOnChange(valueAt(change.position.x)) } },
		contentAlignment = Alignment.CenterStart)
	{
		Box(Modifier.fillMaxWidth().height(5.dp).background(Color.White.copy(alpha = 0.18f), capsule))
		Box(Modifier.width(with(density) { center.toDp() }).height(5.dp).background(Palette.blue, capsule))
		Box(Modifier.offset(x = with(density) { (center - thumb / 2).toDp() }).size(28.dp).background(Color.White, CircleShape))
	}
}

@Composable
fun Spinner(color: Color = Palette.text, size: Dp = 40.dp)
{
	val rotation by rememberInfiniteTransition(label = "spinner").animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "rotation")
	Canvas(Modifier.size(size).graphicsLayer { rotationZ = rotation })
	{
		val stroke = size.toPx() * 0.1f
		drawCircle(color.copy(alpha = 0.2f), radius = this.size.minDimension / 2 - stroke / 2, style = Stroke(stroke))
		drawArc(color, -90f, 100f, false, topLeft = Offset(stroke / 2, stroke / 2),
			size = androidx.compose.ui.geometry.Size(this.size.width - stroke, this.size.height - stroke), style = Stroke(stroke, cap = StrokeCap.Round))
	}
}

@Composable
fun StatusDot(color: Color, size: Dp = 11.dp)
{
	Box(Modifier.size(size).background(color, CircleShape))
}

@Composable
fun Chip(text: String, icon: ImageVector? = null, iconTint: Color = Palette.text, onClick: (() -> Unit)? = null)
{
	val interaction = remember { MutableInteractionSource() }
	Row(
		Modifier
			.height(50.dp)
			.then(if(onClick != null) Modifier.interactive(interaction, true, onClick, shape = capsule) else Modifier)
			.glass(capsule, tint = Color.White.copy(alpha = 0.04f), lens = false)
			.padding(horizontal = 20.dp),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(10.dp))
	{
		if(icon != null)
			Icon(icon, iconTint, 22.dp)
		Text(text, Type.callout)
	}
}

/** Centered column filling the screen, the shape of every onboarding page */
@Composable
fun Page(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit)
{
	Column(
		modifier.fillMaxSize().padding(top = 64.dp, bottom = 52.dp),
		horizontalAlignment = Alignment.CenterHorizontally,
		content = content)
}

@Composable
fun ColumnScope.Fill() = Spacer(Modifier.weight(1f))

@Composable
fun Title(text: String, subtitle: String? = null)
{
	Text(text, Type.title1, Modifier.padding(top = 30.dp), align = TextAlign.Center)
	if(subtitle != null)
		Text(subtitle, Type.bodySecondary.copy(fontSize = Type.headline.fontSize), Modifier.padding(top = 12.dp).width(760.dp), align = TextAlign.Center)
}

@Composable
fun Divider(modifier: Modifier = Modifier) = Box(modifier.width(1.dp).fillMaxHeight().background(Color.White.copy(alpha = 0.18f)))
