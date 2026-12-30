package app.rps

import android.app.Presentation
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import app.rps.ui.Divider
import app.rps.ui.GlassIconButton
import app.rps.ui.Icon
import app.rps.ui.IconTile
import app.rps.ui.Icons
import app.rps.ui.Palette
import app.rps.ui.PrimaryButton
import app.rps.ui.SegmentedControl
import app.rps.ui.Spinner
import app.rps.ui.Text
import app.rps.ui.Type
import app.rps.ui.ValueSlider
import app.rps.ui.capsule
import app.rps.ui.cardShape
import com.metallic.chiaki.xr.XrNative

/** What the VR UI shows, written from the stream activity */
class OverlayState(val consoleName: String, val remote: Boolean = false)
{
	var connecting by mutableStateOf(true)
	var hint by mutableStateOf(false)
	var screenWidth by mutableFloatStateOf(4f)
	var curved by mutableStateOf(false)
	var passthrough by mutableStateOf(true)
	var brightness by mutableFloatStateOf(1f)
	var cursor by mutableStateOf<Offset?>(null)
}

/**
 * The VR UI: views drawn into the UI surface swapchain of xr.c through a virtual display,
 * controller rays arrive as pointer events.
 */
class VrOverlay(private val activity: ComponentActivity, val state: OverlayState, private val onEnd: () -> Unit, private val onHintDone: () -> Unit)
{
	private var display: VirtualDisplay? = null
	private var presentation: Presentation? = null
	private var downTime = 0L
	private var hovering = false

	fun attach(surface: Surface, width: Int, height: Int)
	{
		detach()
		val displayManager = activity.getSystemService(DisplayManager::class.java)
		// 2x density: the 1800 x 450 px surface is laid out as 900 x 225 dp
		val virtual = displayManager.createVirtualDisplay("rps-vr-ui", width, height, 320, surface, DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY)
		display = virtual
		presentation = Presentation(activity, virtual.display).apply {
			window?.setBackgroundDrawable(ColorDrawable(AndroidColor.TRANSPARENT))
			val view = ComposeView(context).apply {
				setContent { StreamOverlay(state, onEnd, onHintDone) }
			}
			setContentView(view)
			// compose needs these owners from the view tree, a presentation window doesn't set them
			window?.decorView?.let {
				it.setViewTreeLifecycleOwner(activity)
				it.setViewTreeViewModelStoreOwner(activity)
				it.setViewTreeSavedStateRegistryOwner(activity)
			}
			show()
		}
	}

	fun detach()
	{
		presentation?.dismiss()
		presentation = null
		display?.release()
		display = null
	}

	/**
	 * A controller ray or hand acts like a mouse, so the events follow Android's mouse contract exactly:
	 * hover enter/move, hover exit before the button goes down, down/move/up with the primary button,
	 * then hover enter again. Mixing touch presses with mouse hovers made clicks get lost now and then.
	 */
	/** the views drawing the UI surface, tests look buttons up in it */
	val root get() = presentation?.window?.decorView

	fun pointer(x: Float, y: Float, action: Int)
	{
		val view = root ?: return
		val now = SystemClock.uptimeMillis()
		fun send(motionAction: Int, buttonState: Int = 0)
		{
			val properties = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE })
			val coords = arrayOf(MotionEvent.PointerCoords().also { it.x = x; it.y = y; it.pressure = if(buttonState != 0) 1f else 0f })
			val event = MotionEvent.obtain(downTime, now, motionAction, 1, properties, coords, 0, buttonState, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0)
			when(motionAction)
			{
				MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> view.dispatchTouchEvent(event)
				else -> view.dispatchGenericMotionEvent(event)
			}
			event.recycle()
		}
		when(action)
		{
			XrNative.POINTER_HOVER ->
			{
				if(!hovering)
					send(MotionEvent.ACTION_HOVER_ENTER)
				hovering = true
				send(MotionEvent.ACTION_HOVER_MOVE)
			}
			XrNative.POINTER_DOWN ->
			{
				if(hovering)
					send(MotionEvent.ACTION_HOVER_EXIT)
				hovering = false
				downTime = now
				send(MotionEvent.ACTION_DOWN, MotionEvent.BUTTON_PRIMARY)
			}
			XrNative.POINTER_MOVE -> send(MotionEvent.ACTION_MOVE, MotionEvent.BUTTON_PRIMARY)
			XrNative.POINTER_UP -> send(MotionEvent.ACTION_UP)
			XrNative.POINTER_EXIT ->
			{
				if(hovering)
					send(MotionEvent.ACTION_HOVER_EXIT)
				hovering = false
			}
		}
		state.cursor = if(action == XrNative.POINTER_EXIT) null else Offset(x, y)
	}
}

/** Dark translucent glass, there is nothing behind it to refract in VR */
private fun Modifier.vrGlass(shape: Shape) = this
	.background(Color(0xD91C1C24), shape)
	.border(1.dp, Color.White.copy(alpha = 0.16f), shape)

@Composable
private fun StreamOverlay(state: OverlayState, onEnd: () -> Unit, onHintDone: () -> Unit)
{
	Box(Modifier.fillMaxSize())
	{
		// no alpha animations in here: offscreen alpha layers composite as black/garbage into the XR
		// surface, fading is done by the compositor (color scale in xr.c)
		if(state.connecting)
			Box(Modifier.align(Alignment.Center)) { ConnectingCard(state.consoleName, state.remote, onEnd) }
		else
			Column(Modifier.align(Alignment.TopCenter), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp))
			{
				ControlBar(state, onEnd)
				if(state.hint)
					Hint(onHintDone)
			}
		state.cursor?.let { cursor ->
			val density = LocalDensity.current
			Box(
				Modifier
					.offset(with(density) { cursor.x.toDp() } - 7.dp, with(density) { cursor.y.toDp() } - 7.dp)
					.size(14.dp)
					.background(Color.White.copy(alpha = 0.9f), CircleShape)
					.border(2.dp, Color.Black.copy(alpha = 0.25f), CircleShape))
		}
	}
}

@Composable
private fun ConnectingCard(name: String, remote: Boolean, onCancel: () -> Unit)
{
	Row(
		Modifier.vrGlass(cardShape(40.dp)).padding(horizontal = 30.dp, vertical = 24.dp),
		horizontalArrangement = Arrangement.spacedBy(20.dp),
		verticalAlignment = Alignment.CenterVertically)
	{
		Spinner(Palette.text, 36.dp)
		Column(verticalArrangement = Arrangement.spacedBy(4.dp))
		{
			Text(stringResource(R.string.vr_connecting, name), Type.title3.copy(fontSize = 24.sp))
			Text(stringResource(if(remote) R.string.vr_connecting_remote_detail else R.string.vr_connecting_detail), Type.subhead)
		}
		Box(Modifier.width(8.dp))
		app.rps.ui.GlassButton(stringResource(R.string.cancel), onCancel, height = 48.dp)
	}
}

@Composable
private fun ControlBar(state: OverlayState, onEnd: () -> Unit)
{
	Row(
		Modifier.padding(top = 8.dp).height(72.dp).vrGlass(capsule).padding(horizontal = 12.dp),
		horizontalArrangement = Arrangement.spacedBy(10.dp),
		verticalAlignment = Alignment.CenterVertically)
	{
		GlassIconButton(Icons.minus, { XrNative.command(XrNative.CMD_SIZE, 0.8f) }, size = 48.dp)
		Text("%.1f m".format(state.screenWidth), Type.headline.copy(fontSize = 18.sp), Modifier.width(60.dp), align = TextAlign.Center)
		GlassIconButton(Icons.plus, { XrNative.command(XrNative.CMD_SIZE, 1.25f) }, size = 48.dp)
		Divider(Modifier.height(34.dp))
		SegmentedControl(listOf(stringResource(R.string.screen_flat), stringResource(R.string.screen_curved)), if(state.curved) 1 else 0, { i ->
			XrNative.command(XrNative.CMD_CURVED, i.toFloat())
		}, Modifier.width(170.dp), height = 44.dp)
		Divider(Modifier.height(34.dp))
		Icon(Icons.sun, Palette.text, 22.dp)
		ValueSlider(state.brightness, { XrNative.command(XrNative.CMD_BRIGHTNESS, it) }, Modifier.width(110.dp))
		// the room off: just the screen in the dark, like the B button
		app.rps.ui.GlassButton(stringResource(R.string.vr_immersive), { XrNative.command(XrNative.CMD_PASSTHROUGH, if(state.passthrough) 0f else 1f) },
			height = 48.dp, icon = Icons.eyeOff, selected = !state.passthrough)
		Divider(Modifier.height(34.dp))
		app.rps.ui.GlassButton(stringResource(R.string.vr_end), onEnd, height = 48.dp, textColor = Color(0xFFFF6961))
	}
}

@Composable
private fun Hint(onDone: () -> Unit)
{
	Row(
		Modifier.vrGlass(capsule).padding(start = 12.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
		horizontalArrangement = Arrangement.spacedBy(14.dp),
		verticalAlignment = Alignment.CenterVertically)
	{
		IconTile(Icons.move, Palette.cyan, 44.dp, Palette.blue.copy(alpha = 0.22f), CircleShape)
		Column()
		{
			Text(stringResource(R.string.vr_hint_title), Type.callout.copy(fontSize = 17.sp))
			Text(stringResource(R.string.vr_hint_text), Type.footnote.copy(color = Palette.secondary))
		}
		PrimaryButton(stringResource(R.string.vr_hint_ok), onDone, height = 44.dp)
	}
}
