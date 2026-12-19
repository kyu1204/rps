package app.rps

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.os.CombinedVibration
import android.os.VibrationEffect
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.core.content.IntentCompat
import com.metallic.chiaki.lib.ConnectInfo
import com.metallic.chiaki.lib.ConnectedEvent
import com.metallic.chiaki.lib.CreateError
import com.metallic.chiaki.lib.Event
import com.metallic.chiaki.lib.LoginPinRequestEvent
import com.metallic.chiaki.lib.QuitEvent
import com.metallic.chiaki.lib.RumbleEvent
import com.metallic.chiaki.lib.Session
import com.metallic.chiaki.xr.XrNative
import java.io.File
import kotlin.math.max

/** Immersive stream: the decoder renders into an OpenXR compositor layer, see src/main/cpp/xr.c */
class StreamActivity : ComponentActivity()
{
	companion object
	{
		const val EXTRA_CONNECT_INFO = "connect_info"
		private const val TAG = "RPS.Stream"

		// Horizon OS may launch the immersive activity twice, only the newest one streams
		private var current: StreamActivity? = null
	}

	private var connectInfo: ConnectInfo? = null
	private var session: Session? = null
	private var overlay: VrOverlay? = null
	private val overlayState by lazy { OverlayState(Store(this).console?.name ?: "PS5") }
	private var surface: Surface? = null
	private val gamepad by lazy {
		Gamepad(Store(this).swapCrossCircle, onDevice = {
			EventLog.add(this, "Controller ${it.name}, vendor ${"%04x".format(it.vendorId)} product ${"%04x".format(it.productId)}, vibrators ${it.vibratorManager.vibratorIds.size}")
		}, onTouchpadClick = {
			if(touchpadClicks++ == 0)
				EventLog.add(this, "First touchpad click from ${it.device?.name}, source ${"%x".format(it.source)}")
		}) { session?.setControllerState(it) }
	}
	private val rumbleGain by lazy { Store(this).rumble.gain }
	private var rumbles = 0
	private var touchpadClicks = 0
	private var lastScreen: String? = null
	// once the screen stops changing: a dragged slider or stick changes it every frame
	private val logScreen = Runnable { EventLog.add(this, "Screen $lastScreen") }

	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)
		val info = IntentCompat.getParcelableExtra(intent, EXTRA_CONNECT_INFO, ConnectInfo::class.java)
		if(info == null)
		{
			finish()
			return
		}
		connectInfo = info
		current?.takeIf { it !== this }?.let {
			Log.i(TAG, "Replacing an older stream activity")
			it.stopSession()
			it.overlay?.detach()
			it.finish()
		}
		current = this
		overlay = VrOverlay(this, overlayState, onEnd = { exitToPanel(null) }, onHintDone = ::hintDone)
		installStreamDebug({ gamepad.onKey(it) }) { x, y ->
			overlay?.pointer(x, y, XrNative.POINTER_DOWN)
			window.decorView.postDelayed({ overlay?.pointer(x, y, XrNative.POINTER_UP) }, 80)
		}
		XrNative.start(this, File(filesDir, "xr_screen.bin").absolutePath, info.videoProfile.width, info.videoProfile.height)
	}

	override fun onResume()
	{
		super.onResume()
		startSession()
	}

	override fun onPause()
	{
		super.onPause()
		stopSession()
	}

	override fun onDestroy()
	{
		super.onDestroy()
		if(current === this)
			current = null
		if(connectInfo == null)
			return
		// decoder and UI have to let go of their surfaces before the XR thread destroys the swapchains
		stopSession()
		overlay?.detach()
		XrNative.stop(this)
	}

	private fun startSession()
	{
		val info = connectInfo ?: return
		if(session != null || current !== this)
			return
		try
		{
			val session = Session(info, File(cacheDir, "stream.log").absolutePath, false)
			session.eventCallback = { runOnUiThread { onSessionEvent(it) } }
			session.start()
			surface?.let { session.setSurface(it) }
			this.session = session
		}
		catch(e: CreateError)
		{
			Log.e(TAG, "Failed to create session", e)
			exitToPanel(getString(R.string.stream_error_create), e.errorCode.toString())
		}
	}

	private fun stopSession()
	{
		gamepad.device?.vibratorManager?.cancel()
		session?.let {
			it.stop()
			it.dispose()
		}
		session = null
	}

	private fun onSessionEvent(event: Event)
	{
		when(event)
		{
			is ConnectedEvent ->
			{
				Log.i(TAG, "Connected")
				connectInfo?.videoProfile?.let { EventLog.add(this, "Stream connected ${it.width}x${it.height}@${it.maxFPS} ${it.bitrate} kbit/s ${it.codec}") }
				overlayState.connecting = false
				val hint = !Store(this).vrHintShown
				overlayState.hint = hint
				XrNative.setUi(if(hint) XrNative.UI_ORNAMENT_SHOWN else XrNative.UI_ORNAMENT)
				if(hint)
					window.decorView.postDelayed({ if(overlayState.hint) hintDone() }, 20000)
			}
			is QuitEvent ->
			{
				Log.i(TAG, "Quit: ${event.reason} ${event.reasonString}")
				EventLog.add(this, "Stream ended: ${event.reason}${event.reasonString?.let { " ($it)" } ?: ""}, rumble events $rumbles")
				if(event.reason.isError)
					exitToPanel(quitMessage(event.reason.value), event.reasonString ?: event.reason.toString())
				else
					exitToPanel(null)
			}
			is LoginPinRequestEvent ->
			{
				// only happens when the PS5 user has a login passcode, there is no UI for it in here
				Log.w(TAG, "Login PIN requested")
				exitToPanel(getString(R.string.stream_error_login_pin), null)
			}
			is RumbleEvent -> rumble(event)
		}
	}

	@Suppress("unused") // called from xr.c on the XR thread
	fun onXrSurface(surface: Surface?) = runOnUiThread {
		this.surface = surface
		session?.setSurface(surface)
	}

	@Suppress("unused") // called from xr.c on the XR thread
	fun onXrUiSurface(surface: Surface?, width: Int, height: Int) = runOnUiThread {
		if(surface != null) overlay?.attach(surface, width, height) else overlay?.detach()
	}

	@Suppress("unused") // called from xr.c on the XR thread
	fun onXrPointer(x: Float, y: Float, action: Int) = runOnUiThread {
		if(action == XrNative.POINTER_DOWN)
			EventLog.add(this, "Control bar pressed at ${x.toInt()}, ${y.toInt()}")
		overlay?.pointer(x, y, action)
	}

	@Suppress("unused") // called from xr.c on the XR thread whenever the screen changed
	fun onXrScreen(width: Float, curved: Boolean, passthrough: Boolean, brightness: Float) = runOnUiThread {
		val screen = "%.1f m %s, passthrough %s, room %.0f%%".format(width, if(curved) "curved" else "flat", if(passthrough) "on" else "off", brightness * 100)
		if(screen != lastScreen)
		{
			lastScreen = screen
			window.decorView.removeCallbacks(logScreen)
			window.decorView.postDelayed(logScreen, 500)
		}
		overlayState.screenWidth = width
		overlayState.curved = curved
		overlayState.passthrough = passthrough
		overlayState.brightness = brightness
	}

	private fun hintDone()
	{
		Store(this).vrHintShown = true
		overlayState.hint = false
		XrNative.setUi(XrNative.UI_ORNAMENT)
	}

	@Suppress("unused") // called from xr.c on the XR thread, e.g. quit from the system menu
	fun onXrExit() = runOnUiThread { finish() }

	/** Hybrid app pattern: Home opens the panel for us once this immersive task is gone */
	@SuppressLint("UnsafeImplicitIntentLaunch") // the launcher is meant, CATEGORY_HOME never matches our own activities
	private fun exitToPanel(error: String?, detail: String? = null)
	{
		val panel = Intent(this, MainActivity::class.java)
			.setAction(Intent.ACTION_MAIN)
			.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
			.putExtra(MainActivity.EXTRA_STREAM_ERROR, error)
			.putExtra(MainActivity.EXTRA_STREAM_DETAIL, detail)
		val pendingPanel = PendingIntent.getActivity(this, 0, panel, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
		startActivity(Intent(Intent.ACTION_MAIN)
			.addCategory(Intent.CATEGORY_HOME)
			.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
			.putExtra("extra_launch_in_home_pending_intent", pendingPanel))
		finishAndRemoveTask()
	}

	/** ChiakiQuitReason in words, see chiaki-ng/lib/include/chiaki/session.h */
	private fun quitMessage(reason: Int) = getString(when(reason)
	{
		4 -> R.string.stream_quit_in_use
		3, 8, 9 -> R.string.stream_quit_refused
		5 -> R.string.stream_quit_crash
		6 -> R.string.stream_quit_version
		12 -> R.string.stream_quit_shutdown
		13 -> R.string.stream_quit_psn
		else -> R.string.stream_quit_disconnected
	})

	private fun rumble(event: RumbleEvent)
	{
		val level = max(event.left.toInt(), event.right.toInt())
		val amplitude = (level * rumbleGain).toInt().coerceAtMost(255)
		val vibrator = gamepad.device?.vibratorManager
		if(rumbles++ == 0)
			EventLog.add(this, "First rumble from the PS5 (strength $level x $rumbleGain) to ${gamepad.device?.name ?: "no controller yet"}")
		if(vibrator == null || rumbleGain == 0f)
			return
		try
		{
			if(amplitude == 0)
				vibrator.cancel()
			else
				// until the PS5 says otherwise: legacy rumble comes once per change, haptics every 30 ms
				vibrator.vibrate(CombinedVibration.createParallel(VibrationEffect.createOneShot(5000, amplitude)))
		}
		catch(e: Exception)
		{
			EventLog.add(this, "Rumble failed: ${e.message}")
		}
	}

	@SuppressLint("RestrictedApi") // overriding it is fine, lint takes androidx.core's own override for a private API
	override fun dispatchKeyEvent(event: KeyEvent) = gamepad.onKey(event) || super.dispatchKeyEvent(event)

	override fun onGenericMotionEvent(event: MotionEvent) = gamepad.onMotion(event) || gamepad.onTouchpad(event) || super.onGenericMotionEvent(event)

	override fun dispatchTouchEvent(event: MotionEvent) = gamepad.onTouchpad(event) || super.dispatchTouchEvent(event)
}
