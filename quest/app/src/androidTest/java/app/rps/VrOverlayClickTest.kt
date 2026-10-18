package app.rps

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.test.platform.app.InstrumentationRegistry
import com.metallic.chiaki.xr.XrNative
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * Controller rays and pinches reach the VR UI as synthetic pointer events (xr.c -> VrOverlay.pointer), every gesture
 * has to click, the first one of a session included. Runs on any phone or emulator, not just the Quest:
 *   adb -s <serial> shell am instrument -w app.rps.test/androidx.test.runner.AndroidJUnitRunner
 */
class VrOverlayClickTest
{
	private val instrumentation = InstrumentationRegistry.getInstrumentation()
	private val reader = ImageReader.newInstance(1800, 450, PixelFormat.RGBA_8888, 2)
	private lateinit var activity: MainActivity
	private lateinit var overlay: VrOverlay
	private var end = Offset.Zero
	@Volatile private var ends = 0
	@Volatile private var frame: Bitmap? = null

	@Before
	fun attach()
	{
		activity = instrumentation.startActivitySync(
			Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
		// stands in for the compositor taking the UI surface's buffers
		reader.setOnImageAvailableListener({ r ->
			r.acquireLatestImage()?.use { image ->
				val plane = image.planes[0]
				frame = Bitmap.createBitmap(plane.rowStride / plane.pixelStride, image.height, Bitmap.Config.ARGB_8888)
					.apply { copyPixelsFromBuffer(plane.buffer) }
			}
		}, Handler(Looper.getMainLooper()))
		instrumentation.runOnMainSync {
			overlay = VrOverlay(activity, OverlayState("PS5").apply { connecting = false }, onEnd = { ends++ }, onHintDone = {})
			overlay.attach(reader.surface, 1800, 450)
		}
		SystemClock.sleep(1000)
		end = center(instrumentation.targetContext.getString(R.string.vr_end))
	}

	/** where the button with this label is on the UI surface, px */
	private fun center(label: String): Offset
	{
		var found = Offset.Unspecified
		instrumentation.runOnMainSync {
			fun views(view: View): Sequence<View> =
				sequenceOf(view) + ((view as? ViewGroup)?.let { group -> (0 until group.childCount).asSequence().flatMap { views(group.getChildAt(it)) } } ?: emptySequence())
			fun nodes(node: SemanticsNode): Sequence<SemanticsNode> = sequenceOf(node) + node.children.asSequence().flatMap(::nodes)
			val compose = views(overlay.root!!).filterIsInstance<ViewRootForTest>().first()
			found = nodes(compose.semanticsOwner.unmergedRootSemanticsNode)
				.first { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true }
				.boundsInRoot.center
		}
		return found
	}

	@After
	fun detach()
	{
		instrumentation.runOnMainSync { overlay.detach() }
		activity.finish()
		reader.close()
	}

	private fun send(action: Int, waitMs: Long, x: Float = end.x)
	{
		instrumentation.runOnMainSync { overlay.pointer(x, end.y, action) }
		SystemClock.sleep(waitMs)
	}

	/** the click that got lost on the Quest: point at the bar, pinch 0.5 s later, release 0.25 s after that */
	@Test
	fun firstGestureClicks()
	{
		send(XrNative.POINTER_HOVER, 500)
		send(XrNative.POINTER_DOWN, 250)
		send(XrNative.POINTER_UP, 300)
		assertEquals(1, ends)
	}

	/** a pinch starting in the frame the ray reaches the bar, nothing hovered before */
	@Test
	fun pressWithoutHoverClicks()
	{
		send(XrNative.POINTER_DOWN, 100)
		send(XrNative.POINTER_UP, 300)
		assertEquals(1, ends)
	}

	@Test
	fun everyGestureClicks()
	{
		repeat(3) {
			send(XrNative.POINTER_HOVER, 100, end.x - 20f)
			send(XrNative.POINTER_HOVER, 100)
			send(XrNative.POINTER_DOWN, 100)
			send(XrNative.POINTER_UP, 300)
		}
		send(XrNative.POINTER_EXIT, 100)
		assertEquals(3, ends)
	}

	/** the bar draws into the UI surface, the picture is left in files/vr_ui.png for a look */
	@Test
	fun barRenders()
	{
		instrumentation.runOnMainSync {
			overlay.state.passthrough = false
			overlay.state.hint = true
		}
		SystemClock.sleep(800)
		val bitmap = frame!!
		File(activity.getExternalFilesDir(null), "vr_ui.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
		assert(Color.alpha(bitmap.getPixel(end.x.toInt(), end.y.toInt())) > 128)
	}

	/** the room toggle is in the bar, next to the end button */
	@Test
	fun barHasImmersiveToggle()
	{
		val immersive = center(instrumentation.targetContext.getString(R.string.vr_immersive))
		assertEquals(end.y, immersive.y, 1f)
		assert(immersive.x < end.x)
	}
}
