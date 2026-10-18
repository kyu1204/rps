package app.rps

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Base64
import android.util.Log
import com.metallic.chiaki.lib.ChiakiLog
import com.metallic.chiaki.lib.Regist
import com.metallic.chiaki.lib.RegistEventSuccess
import com.metallic.chiaki.lib.RegistHost
import com.metallic.chiaki.lib.RegistInfo
import com.metallic.chiaki.lib.Target
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Links this app to a PS5 with the PIN from Settings > System > Remote Play > Link Device */
object Registration
{
	private const val TAG = "RPS.Regist"
	private const val ATTEMPTS = 3

	/**
	 * Throws with libchiaki's reason when the PS5 refused (wrong or expired PIN, pairing screen closed).
	 * In a 2D panel the Quest's Wi-Fi dozes between packets and loses some, so the radio is kept awake meanwhile and
	 * an attempt that died on the network is made again with the same PIN. A PS5 that answered (wrong PIN) is final.
	 */
	suspend fun register(context: Context, ip: String, accountId: String, pin: String): RegistHost
	{
		val wifi = context.getSystemService(WifiManager::class.java).createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, TAG)
		wifi.acquire()
		try
		{
			for(attempt in 1..ATTEMPTS)
			{
				try
				{
					return registerOnce(ip, accountId, pin)
				}
				catch(e: IllegalStateException)
				{
					if(attempt == ATTEMPTS || e.message?.contains("HTTP code") == true)
						throw e
					Log.w(TAG, "Attempt $attempt lost on the network, again: ${e.message}")
					delay(500)
				}
			}
			error("unreachable")
		}
		finally
		{
			wifi.release()
		}
	}

	private suspend fun registerOnce(ip: String, accountId: String, pin: String): RegistHost = withContext(Dispatchers.IO) {
		val result = CompletableDeferred<RegistHost?>()
		// why it failed, for the event log: INFO and up carries no keys (those are VERBOSE hexdumps)
		val problems = StringBuffer()
		val log = ChiakiLog(ChiakiLog.Level.INFO.value or ChiakiLog.Level.WARNING.value or ChiakiLog.Level.ERROR.value) { level, text ->
			Log.i(TAG, text)
			if(level != ChiakiLog.Level.INFO.value)
				problems.append(if(problems.isEmpty()) "" else "; ").append(text)
		}
		val info = RegistInfo(Target.PS5_1, ip, false, null, Base64.decode(accountId, Base64.NO_WRAP), pin.toInt())
		val regist = Regist(info, log) { result.complete((it as? RegistEventSuccess)?.host) }
		try
		{
			result.await() ?: throw IllegalStateException(problems.ifEmpty { "no reason given" }.toString())
		}
		finally
		{
			// not from the callback: dispose joins the regist thread
			regist.stop()
			regist.dispose()
		}
	}
}
