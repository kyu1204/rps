package app.rps

import android.content.Context
import android.util.Base64
import com.metallic.chiaki.lib.Codec
import com.metallic.chiaki.lib.ConnectInfo
import com.metallic.chiaki.lib.ConnectVideoProfile
import com.metallic.chiaki.lib.RegistHost
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom

/** The one PS5 this app is linked to */
class Console(
	val name: String,
	val host: String,
	val hostId: String,
	val registKey: ByteArray,
	val rpKey: ByteArray
)

enum class Quality(val width: Int, val height: Int, val fps: Int, val bitrate: Int)
{
	BEST(1920, 1080, 60, 50000),
	BALANCED(1920, 1080, 60, 30000),
	SAVER(1280, 720, 60, 15000)
}

/**
 * How strong the DualSense rumbles: times the level haptics.h makes of the PS5's haptics (hits ~15-94 of 255 at 1x).
 * 1x was too strong in the hands (2026-12-13), so that is STRONG now.
 * [haptics] is for a DualSense that plays the haptics as they are (PadHaptics), where 1x is what the game sends.
 */
enum class Rumble(val gain: Float, val haptics: Float) { OFF(0f, 0f), LIGHT(0.2f, 0.5f), NORMAL(0.4f, 1f), STRONG(1f, 2f) }

/** What the VR screen looks like, written by xr.c (struct Screen) */
class ScreenState(val width: Float, val curved: Boolean)

class Store(context: Context)
{
	companion object
	{
		/** kbit/s */
		const val REMOTE_MAX_BITRATE = 15000
	}

	private val prefs = context.getSharedPreferences("rps", Context.MODE_PRIVATE)
	private val screenFile = File(context.filesDir, "xr_screen.bin")

	var accountId: String?
		get() = prefs.getString("account_id", null)
		set(value) = prefs.edit().putString("account_id", value).apply()

	/** Lets [Psn.accessToken] get tokens for connections over the internet, null for sign-ins of 0.1.x */
	var psnRefreshToken: String?
		get() = prefs.getString("psn_refresh_token", null)
		set(value) = prefs.edit().putString("psn_refresh_token", value).apply()

	/** Names this headset to PSN (the format of chiaki_holepunch_generate_client_device_uid), made once */
	val psnDuid: String
		get() = prefs.getString("psn_duid", null) ?: ("0000000700410080" + ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) })
			.also { prefs.edit().putString("psn_duid", it).apply() }

	var console: Console?
		get()
		{
			val host = prefs.getString("console_host", null) ?: return null
			return Console(
				name = prefs.getString("console_name", null) ?: "PS5",
				host = host,
				hostId = prefs.getString("console_host_id", null) ?: "",
				registKey = Base64.decode(prefs.getString("console_regist_key", ""), Base64.NO_WRAP),
				rpKey = Base64.decode(prefs.getString("console_rp_key", ""), Base64.NO_WRAP))
		}
		set(value)
		{
			prefs.edit().apply {
				if(value == null)
					listOf("console_name", "console_host", "console_host_id", "console_regist_key", "console_rp_key").forEach { remove(it) }
				else
				{
					putString("console_name", value.name)
					putString("console_host", value.host)
					putString("console_host_id", value.hostId)
					putString("console_regist_key", Base64.encodeToString(value.registKey, Base64.NO_WRAP))
					putString("console_rp_key", Base64.encodeToString(value.rpKey, Base64.NO_WRAP))
				}
			}.apply()
		}

	fun link(found: Discovery.Found, host: RegistHost)
	{
		// the name from discovery: the JNI turns every non ASCII byte of the registration's nickname into '?' (a Korean name)
		console = Console(found.name, found.ip, found.hostId, host.rpRegistKey, host.rpKey)
	}

	/** null when the advanced values don't match a preset */
	val quality: Quality?
		get() = Quality.entries.firstOrNull { it.height == height && it.fps == fps && it.bitrate == bitrate } ?.takeIf { hevc }

	fun applyQuality(quality: Quality)
	{
		height = quality.height
		fps = quality.fps
		bitrate = quality.bitrate
		hevc = true
	}

	var height: Int
		get() = prefs.getInt("height", Quality.BEST.height)
		set(value) = prefs.edit().putInt("height", value).apply()

	var fps: Int
		get() = prefs.getInt("fps", Quality.BEST.fps)
		set(value) = prefs.edit().putInt("fps", value).apply()

	/** kbit/s */
	var bitrate: Int
		get() = prefs.getInt("bitrate", Quality.BEST.bitrate)
		set(value) = prefs.edit().putInt("bitrate", value).apply()

	var hevc: Boolean
		get() = prefs.getBoolean("hevc", true)
		set(value) = prefs.edit().putBoolean("hevc", value).apply()

	var vrHintShown: Boolean
		get() = prefs.getBoolean("vr_hint_shown", false)
		set(value) = prefs.edit().putBoolean("vr_hint_shown", value).apply()

	var swapCrossCircle: Boolean
		get() = prefs.getBoolean("swap_cross_circle", false)
		set(value) = prefs.edit().putBoolean("swap_cross_circle", value).apply()

	/** A DualSense on Bluetooth plays the PS5's haptics as they are (PadHaptics), needs the nearby devices permission */
	var padHaptics: Boolean
		get() = prefs.getBoolean("pad_haptics", false)
		set(value) = prefs.edit().putBoolean("pad_haptics", value).apply()

	var rumble: Rumble
		get() = Rumble.entries.getOrElse(prefs.getInt("rumble", Rumble.NORMAL.ordinal)) { Rumble.NORMAL }
		set(value) = prefs.edit().putInt("rumble", value.ordinal).apply()

	val screen: ScreenState
		get()
		{
			val bytes = try { screenFile.readBytes() } catch(e: Exception) { null }
			// magic u32, XrPosef (7 floats), float width, bool curved
			if(bytes == null || bytes.size < 37)
				return ScreenState(4.0f, false)
			val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
			return ScreenState(buffer.getFloat(32), bytes[36].toInt() != 0)
		}

	fun resetScreen() = screenFile.delete()

	fun connectInfo(console: Console, remote: Boolean = false): ConnectInfo
	{
		val width = when(height) { 1080 -> 1920; 720 -> 1280; else -> 960 }
		// ponytail: one cap for every connection over the internet (home upload and the network outside are unknown);
		// its own quality setting, or measuring the path, when 15 Mbit/s turns out wrong for people
		val rate = if(remote) minOf(bitrate, REMOTE_MAX_BITRATE) else bitrate
		val video = ConnectVideoProfile(width, height, fps, rate, if(hevc) Codec.CODEC_H265 else Codec.CODEC_H264)
		return ConnectInfo(true, console.host, console.registKey, console.rpKey, video, remote)
	}
}
