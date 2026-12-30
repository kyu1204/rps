package app.rps.ui

import android.content.Context
import android.hardware.input.InputManager
import android.view.InputDevice
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.rps.Console
import app.rps.Discovery
import app.rps.EventLog
import app.rps.Gamepad
import app.rps.Quality
import app.rps.R
import app.rps.Store
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class Power { CHECKING, ON, STANDBY, OFFLINE }

@Composable
fun HomeScreen(store: Store, console: Console, streamError: Pair<String, String?>?, onDismissError: () -> Unit, onPlay: () -> Unit, onPlayRemote: () -> Unit, onSettings: () -> Unit)
{
	// signed in for connections over the internet: a PS5 that isn't on this network can still be reached through PSN
	val remote = remember { store.psnRefreshToken != null }
	val context = LocalContext.current
	val scope = rememberCoroutineScope()
	var power by remember { mutableStateOf(Power.CHECKING) }
	var rtt by remember { mutableStateOf<Long?>(null) }
	var waking by remember { mutableStateOf(false) }
	var host by remember { mutableStateOf(console.host) }
	val gamepad = rememberGamepad()
	val screen = remember { store.screen }

	// keep the status fresh while the panel is open
	LaunchedEffect(host) {
		val samples = ArrayDeque<Long>()
		while(true)
		{
			val found = Discovery.probe(host)
			power = when
			{
				found == null -> Power.OFFLINE
				found.standby -> Power.STANDBY
				else -> Power.ON
			}
			// min of the last few: single samples catch Wi-Fi power save wakeups
			val ping = if(found != null && !found.standby) Discovery.ping(host) else null
			if(ping != null)
			{
				samples.addLast(ping)
				if(samples.size > 4)
					samples.removeFirst()
				rtt = samples.min()
			}
			else
			{
				samples.clear()
				rtt = null
			}
			delay(2000)
		}
	}

	fun search()
	{
		scope.launch {
			// the address may have changed (DHCP), look for the same console again
			power = Power.CHECKING
			val found = Discovery.scan(context).firstOrNull { it.hostId == console.hostId }
			if(found != null && found.ip != host)
			{
				store.console = Console(console.name, found.ip, console.hostId, console.registKey, console.rpKey)
				host = found.ip
			}
			else if(found == null)
				power = Power.OFFLINE
		}
	}

	fun primary()
	{
		when(power)
		{
			Power.ON -> onPlay()
			Power.STANDBY -> scope.launch {
				waking = true
				EventLog.add(context, "Waking ${console.name}")
				Discovery.wakeup(host, console.registKey)
				// a PS5 takes ~10-20 s to come out of rest mode
				repeat(40) {
					delay(1000)
					val found = Discovery.probe(host)
					if(found != null && !found.standby)
					{
						waking = false
						onPlay()
						return@launch
					}
				}
				waking = false
			}
			Power.OFFLINE -> if(remote) onPlayRemote() else search()
			Power.CHECKING -> search()
		}
	}

	Box(Modifier.fillMaxSize())
	{
		Row(Modifier.fillMaxWidth().height(112.dp).padding(horizontal = 48.dp), verticalAlignment = Alignment.CenterVertically)
		{
			Text("RPS", Type.headline.copy(fontSize = 22.sp, color = Palette.secondary), Modifier.weight(1f))
			GlassIconButton(Icons.gear, onSettings)
		}

		Column(Modifier.fillMaxSize().padding(top = 128.dp, bottom = 44.dp), horizontalAlignment = Alignment.CenterHorizontally)
		{
			GlassCard(Modifier.width(940.dp), radius = 46.dp)
			{
				Row(Modifier.padding(horizontal = 48.dp, vertical = 36.dp), horizontalArrangement = Arrangement.spacedBy(48.dp), verticalAlignment = Alignment.CenterVertically)
				{
					val gone = power == Power.OFFLINE && !remote
					val photoAlpha by animateFloatAsState(when { power == Power.STANDBY -> 0.78f; gone -> 0.45f; else -> 1f }, label = "photo")
					Image(
						painterResource(R.drawable.ps5), "PS5",
						Modifier.size(160.dp, 348.dp).alpha(photoAlpha),
						contentScale = ContentScale.Fit,
						colorFilter = if(gone) ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }) else null)
					Column(Modifier.weight(1f))
					{
						Text(console.name, Type.largeTitle.copy(fontSize = 54.sp, lineHeight = 60.sp), maxLines = 1)
						val (dot, label, detail) = when
						{
							waking -> Triple(Palette.orange, R.string.home_waking, R.string.home_waking_detail)
							power == Power.ON -> Triple(Palette.green, R.string.power_on, R.string.home_on_detail)
							power == Power.STANDBY -> Triple(Palette.orange, R.string.power_standby, R.string.home_standby_detail)
							power == Power.OFFLINE && remote -> Triple(Palette.blue, R.string.home_away, R.string.home_away_detail)
							power == Power.OFFLINE -> Triple(Palette.gray, R.string.home_offline, R.string.home_offline_detail)
							else -> Triple(Palette.gray, R.string.checking, R.string.home_checking_detail)
						}
						val dotColor by animateColorAsState(dot, label = "dot")
						Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically)
						{
							StatusDot(dotColor)
							Text(stringResource(label), Type.headline)
						}
						Text(stringResource(detail), Type.bodySecondary, Modifier.padding(top = 6.dp))
						Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp))
						{
							val quality = store.quality
							SmallChip("${store.height}p")
							SmallChip("${store.fps}fps")
							SmallChip(when(quality) { Quality.BEST -> stringResource(R.string.home_quality_best); Quality.BALANCED -> stringResource(R.string.quality_balanced); Quality.SAVER -> stringResource(R.string.quality_saver); null -> "${store.bitrate / 1000}Mbps" })
						}
						Row(Modifier.padding(top = 32.dp), horizontalArrangement = Arrangement.spacedBy(12.dp))
						{
							PrimaryButton(
								text = stringResource(when
								{
									waking -> R.string.home_waking
									power == Power.ON -> R.string.home_play
									power == Power.STANDBY -> R.string.home_wake_play
									power == Power.OFFLINE && remote -> R.string.home_play_remote
									power == Power.OFFLINE -> R.string.search_again
									else -> R.string.checking
								}),
								onClick = ::primary,
								modifier = Modifier.width(300.dp),
								icon = if(power == Power.OFFLINE && !remote) Icons.refresh else Icons.play,
								loading = waking || power == Power.CHECKING,
								height = 66.dp)
							if(power == Power.OFFLINE && remote)
								GlassButton(stringResource(R.string.search_again), ::search, icon = Icons.refresh, height = 66.dp)
						}
					}
				}
			}

			androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))

			Row(horizontalArrangement = Arrangement.spacedBy(14.dp))
			{
				Chip(gamepad?.let { "${it.first}${it.second?.let { b -> " · $b%" } ?: ""}" } ?: stringResource(R.string.home_no_controller), Icons.controller,
					if(gamepad != null) Palette.text else Palette.tertiary)
				if(power == Power.ON)
					rtt?.let {
						val (word, color) = when { it < 15 -> R.string.home_network_good to Palette.green; it < 40 -> R.string.home_network_fair to Palette.orange; else -> R.string.home_network_poor to Palette.red }
						Chip(stringResource(R.string.home_network, stringResource(word), it), Icons.wifi, color)
					}
				Chip(stringResource(R.string.home_screen, screen.width, stringResource(if(screen.curved) R.string.screen_curved else R.string.screen_flat)), if(screen.curved) Icons.curved else Icons.flat)
			}
		}

		AnimatedVisibility(streamError != null, enter = fadeIn(), exit = fadeOut())
		{
			StreamEndedAlert(streamError?.first ?: "", streamError?.second, onDismissError, onReconnect = { onDismissError(); primary() })
		}
	}
}

@Composable
private fun SmallChip(text: String)
{
	Box(Modifier.height(32.dp).background(Color.White.copy(alpha = 0.10f), capsule).padding(horizontal = 14.dp), contentAlignment = Alignment.Center)
	{
		Text(text, Type.callout.copy(fontSize = 15.sp, color = Color(0xDBEBEBF5)))
	}
}

@Composable
private fun StreamEndedAlert(message: String, detail: String?, onDismiss: () -> Unit, onReconnect: () -> Unit)
{
	Sheet(onDismiss, width = 560.dp, height = 400.dp)
	{
		Column(Modifier.fillMaxSize().padding(start = 36.dp, end = 36.dp, top = 34.dp, bottom = 30.dp), horizontalAlignment = Alignment.CenterHorizontally)
		{
			IconTile(Icons.warning, Color(0xFFFFB340), 60.dp, Palette.orange.copy(alpha = 0.20f), CircleShape)
			Text(stringResource(R.string.home_disconnected), Type.title3, Modifier.padding(top = 18.dp))
			Text(message, Type.subhead, Modifier.padding(top = 8.dp), align = TextAlign.Center)
			if(!detail.isNullOrEmpty())
				Text(detail, Type.footnote, Modifier.padding(top = 8.dp), align = TextAlign.Center, maxLines = 2)
			androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
			Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp))
			{
				GlassButton(stringResource(R.string.home_back), onDismiss, Modifier.weight(1f))
				PrimaryButton(stringResource(R.string.home_reconnect), onReconnect, Modifier.weight(1f), height = 54.dp)
			}
		}
	}
}

/** Name and battery percent of the connected gamepad, updates on connect/disconnect */
@Composable
fun rememberGamepad(): Pair<String, Int?>?
{
	val context = LocalContext.current
	var gamepad by remember { mutableStateOf(findGamepad(context)) }
	DisposableEffect(Unit) {
		val input = context.getSystemService(InputManager::class.java)
		val listener = object : InputManager.InputDeviceListener
		{
			override fun onInputDeviceAdded(id: Int) { gamepad = findGamepad(context) }
			override fun onInputDeviceRemoved(id: Int) { gamepad = findGamepad(context) }
			override fun onInputDeviceChanged(id: Int) { gamepad = findGamepad(context) }
		}
		input.registerInputDeviceListener(listener, null)
		onDispose { input.unregisterInputDeviceListener(listener) }
	}
	return gamepad
}

fun findGamepad(context: Context): Pair<String, Int?>?
{
	val device = InputDevice.getDeviceIds().asSequence()
		.mapNotNull { InputDevice.getDevice(it) }
		.firstOrNull { it.isExternal && it.vendorId != Gamepad.META_VENDOR_ID && it.sources and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD }
		?: return null
	val name = if(device.vendorId == Gamepad.SONY_VENDOR_ID || device.name.contains("DualSense", true)) "DualSense" else device.name
	val battery = device.batteryState.takeIf { it.isPresent }?.capacity?.takeIf { !it.isNaN() }?.let { (it * 100).toInt() }
	return name to battery
}
