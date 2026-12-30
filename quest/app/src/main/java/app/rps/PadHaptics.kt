package app.rps

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.SystemClock
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.util.zip.CRC32
import kotlin.concurrent.thread

/**
 * The PS5's haptics as they are, on a DualSense over Bluetooth.
 *
 * Over USB the DualSense is a sound card and its voice coils are two channels of it. Over Bluetooth it takes the same
 * samples (3 kHz, stereo, signed 8 bit) in output report 0x32. Android has no API for that: the kernel driver owns the
 * controller and only knows rumble, and the Quest has no hidraw. But the Bluetooth HID host sends any report to a connected
 * device (sendData, a hidden method) for an app with the nearby devices permission.
 * Report layout as chiaki-ng (lib/src/dualsensebt.c) and DS5Dongle send it.
 *
 * [read] fills one block of [BLOCK] bytes on this class's clock, false when there is nothing to send (Session.hapticsRead).
 * Nothing is read while no DualSense is connected over Bluetooth, the session makes rumble of the haptics then.
 */
@SuppressLint("MissingPermission")
class PadHaptics(private val context: Context, private val gain: Float, private val read: (ByteArray) -> Boolean)
{
	companion object
	{
		/** Two blocks of 32 frames, one report every 21.33 ms */
		const val BLOCK = 128
		private const val PERIOD_NS = BLOCK / 2 * 1_000_000_000L / 3000
		private const val HID_HOST = 4 // BluetoothProfile.HID_HOST, hidden
		private const val HEX = "0123456789ABCDEF"

		/** The last 4 bytes of a Bluetooth output report: CRC32 over the HIDP header (0xA2) and the report */
		private fun crc(report: ByteArray): ByteArray
		{
			val crc = CRC32().apply { update(0xA2); update(report, 0, report.size - 4) }.value
			for(i in 0..3)
				report[report.size - 4 + i] = (crc shr (8 * i)).toByte()
			return report
		}

		/** Output report 0x32 with [BLOCK] bytes of samples; [counter] counts the blocks, [seq] the reports */
		fun report(seq: Int, counter: Int, samples: ByteArray): ByteArray
		{
			val report = ByteArray(142)
			// config block (0x11, 4 bytes): audio flags without the microphone, the controller's buffer length twice, the
			// block counter; then the haptics block (0x12, two of them) with 64 bytes each
			intArrayOf(0x32, seq shl 4, 0x91, 4, 0x66, 48, 48, counter, 0xD2, 64).forEachIndexed { i, v -> report[i] = v.toByte() }
			samples.copyInto(report, 10)
			return crc(report)
		}

		/** Rumble leaves the actuators in rumble emulation, a state report (0x31) without its bits gives them back to haptics */
		private fun stateReport() = crc(ByteArray(78).also { it[0] = 0x31; it[2] = 0x10 })
	}

	@Volatile private var running = true
	@Volatile private var loudAt = 0L
	private var sender: Thread? = null

	/** Set after the controller was made to rumble: the next haptics need the actuators back */
	@Volatile var rumbled = true

	/** Haptics are on the controller right now. The PS5 sends some of them as rumble too, which would silence them. */
	val playing get() = SystemClock.uptimeMillis() - loudAt < 250

	init
	{
		runCatching {
			// max-target-o: reflection alone is refused for an app that targets a newer Android
			HiddenApiBypass.addHiddenApiExemptions("Landroid/bluetooth/BluetoothHidHost;")
			context.getSystemService(BluetoothManager::class.java).adapter.getProfileProxy(context, object : BluetoothProfile.ServiceListener
			{
				override fun onServiceConnected(profile: Int, host: BluetoothProfile)
				{
					sender = thread(name = "pad haptics") {
						runCatching { send(host) }.onFailure { EventLog.add(context, "Haptics to the controller failed: ${it.cause ?: it}") }
						runCatching { context.getSystemService(BluetoothManager::class.java).adapter.closeProfileProxy(HID_HOST, host) }
					}
				}
				override fun onServiceDisconnected(profile: Int) {}
			}, HID_HOST)
		}.onFailure { EventLog.add(context, "Haptics to the controller failed: $it") }
	}

	private fun send(host: BluetoothProfile)
	{
		val sendData = host.javaClass.getMethod("sendData", BluetoothDevice::class.java, String::class.java)
		val hex = CharArray(2 * 142)
		// the stack takes the report as hex digits
		fun send(pad: BluetoothDevice, report: ByteArray): Boolean
		{
			for(i in report.indices)
			{
				hex[2 * i] = HEX[report[i].toInt() shr 4 and 15]
				hex[2 * i + 1] = HEX[report[i].toInt() and 15]
			}
			return sendData.invoke(host, pad, String(hex, 0, 2 * report.size)) == true
		}
		val block = ByteArray(BLOCK)
		var pad: BluetoothDevice? = null
		var looked = 0L
		var reports = 0
		var next = System.nanoTime()
		while(running)
		{
			val now = SystemClock.uptimeMillis()
			if(pad == null && now - looked >= 1000)
			{
				looked = now
				pad = host.connectedDevices.firstOrNull { it.name?.contains("DualSense") == true }
				if(pad != null)
				{
					rumbled = true
					EventLog.add(context, "Haptics as they are to ${pad.name} (x $gain)")
				}
			}
			if(pad != null && read(block))
			{
				var loud = false
				for(i in block.indices)
				{
					if(gain != 1f)
						block[i] = (block[i] * gain).toInt().coerceIn(-127, 127).toByte()
					loud = loud || block[i] != 0.toByte()
				}
				if(rumbled)
				{
					rumbled = false
					send(pad, stateReport())
				}
				// seq is 4 bits in the report, the counter 8
				if(send(pad, report(reports and 15, 2 * reports and 255, block)))
				{
					reports++
					if(loud)
						loudAt = now
				}
				else
				{
					// gone: back to rumble (on whatever sends input) until it is connected again
					EventLog.add(context, "Haptics: ${pad.name} is not connected anymore")
					pad = null
				}
			}
			next += PERIOD_NS
			val wait = next - System.nanoTime()
			if(wait > 0)
				Thread.sleep(wait / 1_000_000, (wait % 1_000_000).toInt())
			else if(wait < -4 * PERIOD_NS)
				next = System.nanoTime() // far behind (a stalled call): no burst to catch up
		}
		EventLog.add(context, "Haptics: $reports reports to the controller")
	}

	/** Ends the sender, before the session it reads from goes away */
	fun stop()
	{
		running = false
		sender?.join(1000)
	}
}
