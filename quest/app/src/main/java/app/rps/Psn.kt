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

/**
 * PSN sign-in: the account id the PS5 registration needs (same flow as chiaki-ng's psn-account-id.py)
 * and the tokens for connections over the internet (same scopes as chiaki-ng's GUI, see holepunch.h).
 */
object Psn
{
	// Remote Play Windows client
	private const val CLIENT_ID = "ba495a24-818c-472b-b12d-ff231c1b5745"
	private const val CLIENT_SECRET = "mvaiZkRsAsI1IBkY"
	private const val TOKEN_URL = "https://auth.api.sonyentertainmentnetwork.com/2.0/oauth/token"
	const val REDIRECT_URL = "https://remoteplay.dl.playstation.net/remoteplay/redirect"
	// what a connection over the internet needs on top of psn:clientapp
	private const val SCOPE = "psn:clientapp referenceDataService:countryConfig.read pushNotification:webSocket.desktop.connect sessionManager:remotePlaySession.system.update"

	/** Sony's sign-in page in the headset's language. duid: [Store.psnDuid], it names this headset to PSN. */
	fun loginUrl(duid: String): String
	{
		val locale = Locale.getDefault().let { if(it.language.isEmpty() || it.country.isEmpty()) "en_US" else "${it.language}_${it.country}" }
		return "https://auth.api.sonyentertainmentnetwork.com/2.0/oauth/authorize" +
			"?service_entity=urn:service-entity:psn&response_type=code&client_id=$CLIENT_ID" +
			"&redirect_uri=$REDIRECT_URL&scope=${SCOPE.replace(" ", "%20")}&request_locale=$locale&ui=pr&service_logo=ps" +
			"&layout_type=popup&smcid=remoteplay&prompt=always&PlatformPrivacyWs1=minimal&duid=$duid&"
	}

	private val auth = "Basic " + Base64.encodeToString("$CLIENT_ID:$CLIENT_SECRET".toByteArray(), Base64.NO_WRAP)

	private fun encode(text: String) = URLEncoder.encode(text, "UTF-8")

	/** Sony answered, but not with what was asked for: 400/401 on a token means the sign-in is over */
	class HttpError(val code: Int, text: String) : IllegalStateException("PSN request failed: $code $text")

	/** accountId: base64 of the 8 byte little endian account id. refreshToken: for [accessToken]. */
	class Login(val accountId: String, val refreshToken: String)

	/** Authorization code from the redirect -> who signed in */
	suspend fun signIn(code: String): Login = withContext(Dispatchers.IO) {
		val body = "grant_type=authorization_code&code=${encode(code)}&scope=${encode(SCOPE)}&redirect_uri=${encode(REDIRECT_URL)}&"
		val tokens = JSONObject(request(TOKEN_URL, body))
		val userId = JSONObject(request("$TOKEN_URL/${encode(tokens.getString("access_token"))}", null)).getString("user_id").toLong()
		val bytes = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(userId).array()
		Login(Base64.encodeToString(bytes, Base64.NO_WRAP), tokens.getString("refresh_token"))
	}

	/**
	 * A fresh access token for one connection over the internet. Blocks, not for the main thread.
	 * ponytail: one request per connection instead of keeping the access token and its expiry.
	 */
	fun accessToken(store: Store): String
	{
		val refresh = store.psnRefreshToken ?: throw HttpError(401, "not signed in for connections over the internet")
		val body = "grant_type=refresh_token&refresh_token=${encode(refresh)}&scope=${encode(SCOPE)}&redirect_uri=${encode(REDIRECT_URL)}&"
		val tokens = JSONObject(request(TOKEN_URL, body))
		// Sony may hand out a new refresh token with every use
		tokens.optString("refresh_token").takeIf { it.isNotEmpty() }?.let { store.psnRefreshToken = it }
		return tokens.getString("access_token")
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
				throw HttpError(code, text)
			return text
		}
		finally
		{
			connection.disconnect()
		}
	}
}
