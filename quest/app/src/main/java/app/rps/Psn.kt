package app.rps

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/** PSN sign-in for the account id the PS5 registration needs, same flow as chiaki-ng's psn-account-id.py */
object Psn
{
	// Remote Play Windows client
	private const val CLIENT_ID = "ba495a24-818c-472b-b12d-ff231c1b5745"
	private const val CLIENT_SECRET = "mvaiZkRsAsI1IBkY"
	private const val TOKEN_URL = "https://auth.api.sonyentertainmentnetwork.com/2.0/oauth/token"
	const val REDIRECT_URL = "https://remoteplay.dl.playstation.net/remoteplay/redirect"

	/** Sony's sign-in page in the headset's language */
	val loginUrl: String
		get()
		{
			val locale = Locale.getDefault().let { if(it.language.isEmpty() || it.country.isEmpty()) "en_US" else "${it.language}_${it.country}" }
			return "https://auth.api.sonyentertainmentnetwork.com/2.0/oauth/authorize" +
				"?service_entity=urn:service-entity:psn&response_type=code&client_id=$CLIENT_ID" +
				"&redirect_uri=$REDIRECT_URL&scope=psn:clientapp&request_locale=$locale&ui=pr&service_logo=ps" +
				"&layout_type=popup&smcid=remoteplay&prompt=always&PlatformPrivacyWs1=minimal&"
		}

	private val auth = "Basic " + Base64.encodeToString("$CLIENT_ID:$CLIENT_SECRET".toByteArray(), Base64.NO_WRAP)

	/** Authorization code from the redirect -> base64 of the 8 byte little endian account id */
	suspend fun accountId(code: String): String = withContext(Dispatchers.IO) {
		val body = "grant_type=authorization_code&code=${URLEncoder.encode(code, "UTF-8")}&redirect_uri=${URLEncoder.encode(REDIRECT_URL, "UTF-8")}&"
		val token = JSONObject(request(TOKEN_URL, body)).getString("access_token")
		val userId = JSONObject(request("$TOKEN_URL/${URLEncoder.encode(token, "UTF-8")}", null)).getString("user_id").toLong()
		val bytes = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(userId).array()
		Base64.encodeToString(bytes, Base64.NO_WRAP)
	}

	private fun request(url: String, body: String?): String
	{
		val connection = URL(url).openConnection() as HttpURLConnection
		try
		{
			connection.setRequestProperty("Authorization", auth)
			connection.connectTimeout = 10000
			connection.readTimeout = 10000
			if(body != null)
			{
				connection.requestMethod = "POST"
				connection.doOutput = true
				connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
				connection.outputStream.use { it.write(body.toByteArray()) }
			}
			val code = connection.responseCode
			val text = (if(code in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
			if(code !in 200..299)
				throw IllegalStateException("PSN request failed: $code $text")
			return text
		}
		finally
		{
			connection.disconnect()
		}
	}
}
