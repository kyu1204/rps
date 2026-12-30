package app.rps

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.CombinedVibration
import android.os.SystemClock
import android.os.VibrationEffect
import android.util.Base64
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
import com.metallic.chiaki.lib.Holepunch
import com.metallic.chiaki.lib.LoginPinRequestEvent
import com.metallic.chiaki.lib.QuitEvent
import com.metallic.chiaki.lib.RumbleEvent
import com.metallic.chiaki.lib.Session
import com.metallic.chiaki.xr.XrNative
import java.io.File
import java.security.KeyStore
import kotlin.concurrent.thread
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
	private var padHaptics: PadHaptics? = null
	// between onResume and onPause, where a connection that took its time may still become a session
	private var wantSession = false
	private var remoteConnecting = false
	private var remoteCanceled = false
	private var overlay: VrOverlay? = null
	private val overlayState by lazy { OverlayState(Store(this).console?.name ?: "PS5", connectInfo?.remote == true) }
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
		wantSession = true
		startSession()
	}

	override fun onPause()
	{
		super.onPause()
		wantSession = false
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

	/** Over the internet: PSN wakes the PS5 and introduces the two sides, far too slow for the main thread */
	private fun startRemote(info: ConnectInfo)
	{
		if(remoteConnecting)
			return
		remoteConnecting = true
		EventLog.add(this, "Remote: connecting through PSN")
		val started = SystemClock.elapsedRealtime()
		thread(name = "remote") {
			val result = runCatching {
				val store = Store(this)
				val accountId = Base64.decode(store.accountId, Base64.NO_WRAP)
				val token = Psn.accessToken(store)
				rootsPem(this)
				Holepunch.connect(token, File(cacheDir, "holepunch.log").absolutePath) to accountId
			}
			runOnUiThread {
				remoteConnecting = false
				val seconds = (SystemClock.elapsedRealtime() - started) / 1000
				val connected = result.getOrNull()
				if(remoteCanceled || !wantSession || session != null || current !== this)
				{
					// given up meanwhile (Cancel, headset taken off): no error, and again if the stream is back
					EventLog.add(this, "Remote: canceled after $seconds s")
					remoteCanceled = false
					connected?.let { Holepunch.free(it.first) }
					if(wantSession)
						startSession()
				}
				else if(connected == null)
				{
					val error = result.exceptionOrNull()
					val reason = (error as? CreateError)?.errorCode?.toString() ?: error?.message
					EventLog.add(this, "Remote: failed after $seconds s: $reason")
					val signedOut = error is Psn.HttpError && (error.code == 400 || error.code == 401)
					exitToPanel(getString(if(signedOut) R.string.stream_error_remote_signin else R.string.stream_error_remote), reason)
				}
				else
				{
					EventLog.add(this, "Remote: control connection through after $seconds s")
					startSession(connected.first, connected.second)
				}
			}
		}
	}

	private fun startSession(holepunch: Long = 0, psnAccountId: ByteArray? = null)
	{
		val info = connectInfo ?: return
		if(session != null || current !== this)
			return
		if(info.remote && holepunch == 0L)
		{
			startRemote(info)
			return
		}
		try
		{
			val session = Session(info, File(cacheDir, "stream.log").absolutePath, false, holepunch, psnAccountId)
			session.eventCallback = { runOnUiThread { onSessionEvent(it) } }
			session.start()
			surface?.let { session.setSurface(it) }
			this.session = session
			val store = Store(this)
			if(store.padHaptics && store.rumble != Rumble.OFF && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED)
				padHaptics = PadHaptics(this, store.rumble.haptics) { session.hapticsRead(it) }
		}
		catch(e: CreateError)
		{
			Log.e(TAG, "Failed to create session", e)
			exitToPanel(getString(R.string.stream_error_create), e.errorCode.toString())
		}
	}

	private fun stopSession()
	{
		if(remoteConnecting && !remoteCanceled)
		{
			remoteCanceled = true
			Holepunch.cancel()
		}
		gamepad.device?.vibratorManager?.cancel()
		padHaptics?.stop()
		padHaptics = null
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
		// the controller is playing the haptics themselves: rumble would take its actuators away from them
		if(vibrator == null || rumbleGain == 0f || padHaptics?.playing == true)
			return
		try
		{
			if(amplitude == 0)
				vibrator.cancel()
			else
			{
				// until the PS5 says otherwise: legacy rumble comes once per change, haptics every 30 ms
				vibrator.vibrate(CombinedVibration.createParallel(VibrationEffect.createOneShot(5000, amplitude)))
				padHaptics?.rumbled = true
			}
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

/**
 * libchiaki's HTTPS can't read Android's root store: writes the system roots as one PEM file,
 * where its curl looks for them (CURL_CA_BUNDLE in build.gradle.kts, the same file)
 */
fun rootsPem(context: Context)
{
	val file = File(context.cacheDir, "roots.pem")
	val roots = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
	file.bufferedWriter().use { out ->
		// "system:" leaves out roots the user installed, like the platform does for apps
		for(alias in roots.aliases().toList().filter { it.startsWith("system:") })
		{
			out.write("-----BEGIN CERTIFICATE-----\n")
			out.write(Base64.encodeToString(roots.getCertificate(alias).encoded, Base64.NO_WRAP).chunked(64).joinToString("\n"))
			out.write("\n-----END CERTIFICATE-----\n")
		}
	}
}
