package app.rps

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.view.PixelCopy
import java.io.File

/**
 * Debug builds only: drive the panel from adb while nobody wears the headset.
 *   adb shell am broadcast -a app.rps.SHOT                      -> files/shot.png (real window pixels)
 *   adb shell am broadcast -a app.rps.TAP --ef x 640 --ef y 400 -> tap at dp coordinates
 */
fun Activity.installDebugTools()
{
	if(applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0)
		return
	val receiver = object : BroadcastReceiver()
	{
		override fun onReceive(context: Context, intent: Intent)
		{
			when(intent.action)
			{
				"app.rps.SHOT" -> shot()
				"app.rps.TAP" -> tap(intent.getFloatExtra("x", 0f), intent.getFloatExtra("y", 0f))
				"app.rps.PADHAPTICS" -> padHapticsProbe(context)
			}
		}
	}
	registerReceiver(receiver, IntentFilter().apply { addAction("app.rps.SHOT"); addAction("app.rps.TAP"); addAction("app.rps.PADHAPTICS") }, Context.RECEIVER_EXPORTED)
}

/**
 * Debug builds only: PadHaptics without a PS5, a tick every quarter of a second for two seconds on the DualSense.
 *   adb shell pm grant app.rps android.permission.BLUETOOTH_CONNECT; adb shell am broadcast -a app.rps.PADHAPTICS
 */
private fun padHapticsProbe(context: Context)
{
	// chiaki-ng's test vector for the report
	val vector = PadHaptics.report(5, 42, ByteArray(PadHaptics.BLOCK) { (it * 7 + 3).toByte() })
	EventLog.add(context, "Pad haptics: report check ${vector.takeLast(4) == listOf(0x3F, 0x5F, 0xFF, 0xE1).map { it.toByte() }}")
	var frame = 0
	val haptics = PadHaptics(context, 1f) { block ->
		for(i in block.indices step 2)
		{
			val sample = if(frame / 3 % 250 < 100) (100 * kotlin.math.sin(2 * Math.PI * 200 * frame / 3000)).toInt().toByte() else 0
			block[i] = sample
			block[i + 1] = sample
			frame++
		}
		true
	}
	Handler(Looper.getMainLooper()).postDelayed({ haptics.stop() }, 2000)
}

private fun Activity.shot()
{
	val view = window.decorView
	val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
	PixelCopy.request(window, bitmap, { result ->
		val file = File(getExternalFilesDir(null), "shot.png")
		file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
		Log.i("RPS.Debug", "shot ${view.width}x${view.height} result $result -> $file")
	}, Handler(Looper.getMainLooper()))
}

private fun Activity.tap(xDp: Float, yDp: Float)
{
	val density = resources.displayMetrics.density
	val x = xDp * density
	val y = yDp * density
	val time = SystemClock.uptimeMillis()
	val view = window.decorView
	MotionEvent.obtain(time, time, MotionEvent.ACTION_DOWN, x, y, 0).also { view.dispatchTouchEvent(it); it.recycle() }
	MotionEvent.obtain(time, time + 60, MotionEvent.ACTION_UP, x, y, 0).also { view.dispatchTouchEvent(it); it.recycle() }
	Log.i("RPS.Debug", "tap $xDp,$yDp dp")
}

/**
 * Debug builds only: press a gamepad button for a realistic time, adb's input taps last 1 ms.
 *   adb shell am broadcast -a app.rps.PAD --es key KEYCODE_BUTTON_A --ei ms 120
 */
fun Activity.installStreamDebug(onKey: (android.view.KeyEvent) -> Unit, onVrTap: (Float, Float) -> Unit)
{
	if(applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0)
		return
	val handler = Handler(Looper.getMainLooper())
	val receiver = object : BroadcastReceiver()
	{
		override fun onReceive(context: Context, intent: Intent)
		{
			val code = android.view.KeyEvent.keyCodeFromString(intent.getStringExtra("key") ?: return)
			onKey(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code))
			handler.postDelayed({ onKey(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code)) }, intent.getIntExtra("ms", 120).toLong())
			Log.i("RPS.Debug", "pad ${intent.getStringExtra("key")}")
		}
	}
	registerReceiver(receiver, IntentFilter("app.rps.PAD"), Context.RECEIVER_EXPORTED)
	// a controller click on the VR UI at surface px: adb shell am broadcast -a app.rps.VRTAP --ef x 513 --ef y 88
	registerReceiver(object : BroadcastReceiver()
	{
		override fun onReceive(context: Context, intent: Intent) = onVrTap(intent.getFloatExtra("x", 0f), intent.getFloatExtra("y", 0f))
	}, IntentFilter("app.rps.VRTAP"), Context.RECEIVER_EXPORTED)
	// fake right controller, e.g. aim at the UI and pull the trigger:
	// adb shell am broadcast -a app.rps.XRCTL --ez retarget true --ez ui true --ef u 0.3 --ef v 0.2 --ez select true
	registerReceiver(object : BroadcastReceiver()
	{
		override fun onReceive(context: Context, intent: Intent) = com.metallic.chiaki.xr.XrNative.debugController(
			intent.getBooleanExtra("active", true), intent.getBooleanExtra("retarget", false), intent.getBooleanExtra("ui", true),
			intent.getFloatExtra("u", 0.5f), intent.getFloatExtra("v", 0.5f),
			intent.getBooleanExtra("select", false), intent.getBooleanExtra("grab", false),
			intent.getFloatExtra("sx", 0f), intent.getFloatExtra("sy", 0f),
			intent.getFloatExtra("x", 0.15f), intent.getFloatExtra("y", -0.3f), intent.getFloatExtra("z", 0f),
			intent.getBooleanExtra("lgrab", false), intent.getFloatExtra("lx", -0.15f), intent.getFloatExtra("ly", -0.3f), intent.getFloatExtra("lz", 0f),
			intent.getBooleanExtra("hand", false))
	}, IntentFilter("app.rps.XRCTL"), Context.RECEIVER_EXPORTED)
	// any screen command: adb shell am broadcast -a app.rps.XRCMD --ei cmd 99 --ef value 1
	registerReceiver(object : BroadcastReceiver()
	{
		override fun onReceive(context: Context, intent: Intent) =
			com.metallic.chiaki.xr.XrNative.command(intent.getIntExtra("cmd", 0), intent.getFloatExtra("value", 0f))
	}, IntentFilter("app.rps.XRCMD"), Context.RECEIVER_EXPORTED)
	// force a VR UI mode: adb shell am broadcast -a app.rps.VRUI --ei mode 3
	registerReceiver(object : BroadcastReceiver()
	{
		override fun onReceive(context: Context, intent: Intent) = com.metallic.chiaki.xr.XrNative.setUi(intent.getIntExtra("mode", 3))
	}, IntentFilter("app.rps.VRUI"), Context.RECEIVER_EXPORTED)
}

/**
 * Debug builds only: connections over the internet before the app has a UI for them.
 *   adb shell am broadcast -a app.rps.PSN --es refresh <refresh token>  -> as if signed in with the remote scopes
 *   adb shell am broadcast -a app.rps.REMOTE                           -> stream through PSN instead of the stored address
 *   adb shell am broadcast -a app.rps.REMOTECHECK                      -> everything before the PS5 is woken, result in events.log
 *   adb shell am broadcast -a app.rps.REMOTEDRY                        -> the whole connection for a minute without a screen (an emulator
 *                                                                         has no OpenXR): WAKES THE PS5, session events in events.log;
 *                                                                         --ez rest true: 5 s of stream, then the PS5 is sent back to rest mode
 */
fun Activity.installRemoteDebug(store: Store, onRemote: () -> Unit)
{
	if(applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0)
		return
	registerReceiver(object : BroadcastReceiver()
	{
		override fun onReceive(context: Context, intent: Intent)
		{
			when(intent.action)
			{
				"app.rps.PSN" -> intent.getStringExtra("refresh")?.let { store.psnRefreshToken = it; Log.i("RPS.Debug", "PSN refresh token set") }
				"app.rps.REMOTE" -> onRemote()
				"app.rps.REMOTECHECK" -> kotlin.concurrent.thread(name = "remote check") {
					val result = runCatching {
						val token = Psn.accessToken(store)
						rootsPem(context)
						com.metallic.chiaki.lib.Holepunch.check(token, File(context.cacheDir, "holepunch.log").absolutePath)
					}
					EventLog.add(context, "Remote check: ${result.exceptionOrNull()?.let { (it as? com.metallic.chiaki.lib.CreateError)?.errorCode?.toString() ?: it.toString() } ?: "ok"}")
				}
				"app.rps.REMOTEDRY" -> kotlin.concurrent.thread(name = "remote dry") {
					val result = runCatching {
						val console = store.console ?: error("no PS5 linked")
						rootsPem(context)
						val handle = com.metallic.chiaki.lib.Holepunch.connect(Psn.accessToken(store), File(context.cacheDir, "holepunch.log").absolutePath)
						EventLog.add(context, "Remote dry: control connection through")
						val session = com.metallic.chiaki.lib.Session(store.connectInfo(console, remote = true), File(context.cacheDir, "stream.log").absolutePath, true,
							handle, android.util.Base64.decode(store.accountId, android.util.Base64.NO_WRAP))
						val connected = java.util.concurrent.CountDownLatch(1)
						session.eventCallback = {
							EventLog.add(context, "Remote dry: $it")
							if(it is com.metallic.chiaki.lib.ConnectedEvent)
								connected.countDown()
						}
						session.start()
						if(intent.getBooleanExtra("rest", false))
						{
							connected.await(50, java.util.concurrent.TimeUnit.SECONDS)
							Thread.sleep(5_000)
							EventLog.add(context, "Remote dry: rest mode asked, ${session.gotoBed()}")
							Thread.sleep(3_000)
						}
						else
							Thread.sleep(60_000)
						session.stop()
						session.dispose()
					}
					EventLog.add(context, "Remote dry: ${result.exceptionOrNull()?.let { (it as? com.metallic.chiaki.lib.CreateError)?.errorCode?.toString() ?: it.toString() } ?: "done"}")
				}
			}
		}
	}, IntentFilter().apply { addAction("app.rps.PSN"); addAction("app.rps.REMOTE"); addAction("app.rps.REMOTECHECK"); addAction("app.rps.REMOTEDRY") }, Context.RECEIVER_EXPORTED)
}
