package app.rps

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.rps.ui.GlassIconButton
import app.rps.ui.Icon
import app.rps.ui.Icons
import app.rps.ui.Palette
import app.rps.ui.Text
import app.rps.ui.Type

/**
 * Sony's sign-in page. Its own activity because WebView renders blank inside the
 * graphics layers of the glass UI. Returns the authorization code of the redirect.
 */
class LoginActivity : ComponentActivity()
{
	companion object
	{
		const val EXTRA_CODE = "code"
	}

	@SuppressLint("SetJavaScriptEnabled")
	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)
		// where the page really is: a password goes in here, the bar must not claim Sony for any page
		var page by mutableStateOf(Uri.parse(Psn.loginUrl(Store(this).psnDuid)))
		setContent {
			Column(Modifier.fillMaxSize().background(Palette.background))
			{
				Row(Modifier.fillMaxWidth().padding(start = 28.dp, end = 16.dp, top = 14.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically)
				{
					val secure = page.scheme == "https"
					Icon(if(secure) Icons.lock else Icons.warning, if(secure) Palette.green else Palette.red, 18.dp)
					Text(page.host.orEmpty(), Type.callout.copy(color = Palette.secondary), Modifier.padding(start = 8.dp).weight(1f))
					GlassIconButton(Icons.close, { finish() }, size = 44.dp)
				}
				AndroidView(
					factory = { context ->
						WebView(context).apply {
							settings.javaScriptEnabled = true
							settings.domStorageEnabled = true
							CookieManager.getInstance().removeAllCookies(null)
							webViewClient = object : WebViewClient()
							{
								override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = redirect(request.url.toString())

								override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?)
								{
									if(redirect(url))
										return
									page = Uri.parse(url)
									super.onPageStarted(view, url, favicon)
								}
							}
							loadUrl(page.toString())
						}
					},
					modifier = Modifier.fillMaxSize())
			}
		}
	}

	private fun redirect(url: String): Boolean
	{
		if(!url.startsWith(Psn.REDIRECT_URL) || isFinishing)
			return false
		Uri.parse(url).getQueryParameter("code")?.let { setResult(RESULT_OK, Intent().putExtra(EXTRA_CODE, it)) }
		finish()
		return true
	}
}
