package app.rps

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.rps.ui.FindScreen
import app.rps.ui.HomeScreen
import app.rps.ui.PinScreen
import app.rps.ui.Scene
import app.rps.ui.SettingsScreen
import app.rps.ui.SignInScreen
import app.rps.ui.WelcomeScreen

class MainActivity : ComponentActivity()
{
	companion object
	{
		const val EXTRA_STREAM_ERROR = "stream_error"
		const val EXTRA_STREAM_DETAIL = "stream_detail"
	}

	/** Why the last stream ended, shown once on the home screen */
	private val streamError = mutableStateOf<Pair<String, String?>?>(null)

	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)
		streamError.value = streamErrorOf(intent)
		val store = Store(this)
		installDebugTools()
		installRemoteDebug(store) { store.console?.let { play(store, it, remote = true) } }
		setContent {
			App(store, streamError.value, { streamError.value = null }) { console, remote -> play(store, console, remote) }
		}
	}

	override fun onNewIntent(intent: Intent)
	{
		super.onNewIntent(intent)
		streamError.value = streamErrorOf(intent)
	}

	private fun streamErrorOf(intent: Intent) = intent.getStringExtra(EXTRA_STREAM_ERROR)?.let { it to intent.getStringExtra(EXTRA_STREAM_DETAIL) }

	private fun play(store: Store, console: Console, remote: Boolean = false)
	{
		// Quest hybrid app: the immersive activity gets its own task and the panel closes
		startActivity(Intent(this, StreamActivity::class.java)
			.setAction(Intent.ACTION_MAIN)
			.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
			.putExtra(StreamActivity.EXTRA_CONNECT_INFO, store.connectInfo(console, remote)))
		finishAndRemoveTask()
	}
}

private enum class Route { WELCOME, SIGN_IN, FIND, PIN, HOME, SETTINGS }

@Composable
private fun App(store: Store, streamError: Pair<String, String?>?, onDismissError: () -> Unit, onPlay: (Console, Boolean) -> Unit)
{
	var route by remember {
		mutableStateOf(when
		{
			store.console != null -> Route.HOME
			store.accountId != null -> Route.FIND
			else -> Route.WELCOME
		})
	}
	var found by remember { mutableStateOf<Discovery.Found?>(null) }

	BackHandler(route == Route.SETTINGS || route == Route.SIGN_IN || route == Route.PIN) {
		route = when(route)
		{
			Route.SETTINGS -> Route.HOME
			Route.SIGN_IN -> Route.WELCOME
			else -> Route.FIND
		}
	}

	Scene()
	{
		AnimatedContent(route, transitionSpec = { (fadeIn(tween(320)) + scaleIn(tween(320), initialScale = 0.98f)) togetherWith fadeOut(tween(180)) }, label = "route") { r ->
			when(r)
			{
				Route.WELCOME -> WelcomeScreen { route = Route.SIGN_IN }
				Route.SIGN_IN -> SignInScreen(
					onSignedIn = { store.accountId = it.accountId; store.psnRefreshToken = it.refreshToken; route = Route.FIND },
					onCancel = { route = Route.WELCOME })
				Route.FIND -> FindScreen { found = it; route = Route.PIN }
				Route.PIN -> PinScreen(found!!, store.accountId!!) { host ->
					store.link(found!!, host)
					route = Route.HOME
				}
				Route.HOME -> store.console?.let { console ->
					HomeScreen(store, console, streamError, onDismissError,
						onPlay = { onPlay(store.console ?: console, false) },
						onPlayRemote = { onPlay(store.console ?: console, true) },
						onSettings = { route = Route.SETTINGS })
				}
				Route.SETTINGS -> SettingsScreen(store, onBack = { route = Route.HOME }, onUnlinked = { route = Route.FIND })
			}
		}
	}
}
