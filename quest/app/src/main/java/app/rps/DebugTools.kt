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

/** The last 4 bytes of a Bluetooth output report: CRC32 over the HIDP header (0xA2) and the report. */
private fun padCrc(report: ByteArray): ByteArray
{
	val crc = java.util.zip.CRC32().apply { update(0xA2); update(report, 0, report.size - 4) }.value
	for(i in 0..3)
		report[report.size - 4 + i] = (crc shr (8 * i)).toByte()
	return report
}

/**
 * DualSense output report 0x32, its haptics over Bluetooth: stereo signed 8 bit samples at 3 kHz, 64 bytes a block.
 * Two layouts are around: chiaki-ng's (also DS5Dongle's, one or two blocks) and SAxense's (one block, longer config).
 */
private fun padHapticsReport(seq: Int, counter: Int, samples: ByteArray, saxense: Boolean): ByteArray
{
	val head = if(saxense)
		intArrayOf(0x32, seq shl 4, 0x91, 7, 0xFE, 0, 0, 0, 0, 0xFF, counter, 0x92, 64)
	else
		intArrayOf(0x32, seq shl 4, 0x91, 4, 0x66, 48, 48, counter, if(samples.size > 64) 0xD2 else 0x92, 64)
	val report = ByteArray(142)
	head.forEachIndexed { i, v -> report[i] = v.toByte() }
	samples.copyInto(report, head.size)
	return padCrc(report)
}

/**
 * Debug builds only: can this headset send a Bluetooth DualSense its haptics through the hidden HID host (sendData)?
 * The kernel driver keeps the pad, and there is no hidraw on the Quest.
 *   adb shell settings put global hidden_api_policy 1; adb shell pm grant app.rps android.permission.BLUETOOTH_CONNECT
 *   adb shell am broadcast -a app.rps.PADHAPTICS  -> three short ticks (chiaki-ng's layout), a second later one long hum (SAxense's),
 *                                                   what the calls returned in events.log
 */
@android.annotation.SuppressLint("MissingPermission")
private fun padHapticsProbe(context: Context)
{
	val log = { text: String -> EventLog.add(context, "Pad haptics: $text") }
	// chiaki-ng's test vector for its layout
	val vector = padHapticsReport(5, 42, ByteArray(128) { (it * 7 + 3).toByte() }, false)
	log("layout check ${vector.takeLast(4) == listOf(0x3F, 0x5F, 0xFF, 0xE1).map { it.toByte() }}")
	val asked = runCatching {
		context.getSystemService(android.bluetooth.BluetoothManager::class.java).adapter.getProfileProxy(context, object : android.bluetooth.BluetoothProfile.ServiceListener
		{
			override fun onServiceConnected(profile: Int, proxy: android.bluetooth.BluetoothProfile)
			{
				kotlin.concurrent.thread(name = "pad haptics") {
					log(runCatching {
						val pad = proxy.connectedDevices.firstOrNull { it.name?.contains("DualSense") == true }
							?: error("no DualSense among ${proxy.connectedDevices.map { it.name }}")
						val sendData = proxy.javaClass.getMethod("sendData", android.bluetooth.BluetoothDevice::class.java, String::class.java)
						val send = { report: ByteArray -> sendData.invoke(proxy, pad, report.joinToString("") { "%02X".format(it) }) == true }
						// rumble leaves the pad's actuators in rumble emulation, a state report without those bits gives them back to haptics
						val state = send(padCrc(ByteArray(78).also { it[0] = 0x31; it[2] = 0x10 }))
						var seq = 0
						var counter = 0
						fun play(ms: Int, hz: Int, saxense: Boolean, on: (Int) -> Boolean): String
						{
							val frames = if(saxense) 32 else 64
							val start = System.nanoTime()
							var taken = 0
							var reports = 0
							while(reports * frames / 3 < ms)
							{
								val first = reports * frames
								val samples = ByteArray(frames * 2) {
									val frame = first + it / 2
									if(on(frame / 3)) (100 * kotlin.math.sin(2 * Math.PI * hz * frame / 3000)).toInt().toByte() else 0
								}
								if(send(padHapticsReport(seq++, counter, samples, saxense)))
									taken++
								counter += frames / 32
								reports++
								val wait = start + reports * frames * 1_000_000_000L / 3000 - System.nanoTime()
								if(wait > 0)
									Thread.sleep(wait / 1_000_000, (wait % 1_000_000).toInt())
							}
							return "$taken of $reports reports taken in ${(System.nanoTime() - start) / 1_000_000} ms"
						}
						val ticks = play(750, 200, false) { it % 250 < 100 }
						Thread.sleep(1000)
						val hum = play(1000, 100, true) { true }
						"${proxy.javaClass.simpleName} to ${pad.name}: state report $state, ticks $ticks, hum $hum"
					}.getOrElse { (it.cause ?: it).toString() })
				}
			}
			override fun onServiceDisconnected(profile: Int) {}
		}, 4 /* BluetoothProfile.HID_HOST, hidden */)
	}
	log("HID host asked for: ${asked.getOrElse { it }}")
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
