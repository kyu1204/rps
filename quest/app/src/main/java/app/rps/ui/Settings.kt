package app.rps.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.rememberCoroutineScope
import app.rps.EventLog
import app.rps.LoginActivity
import app.rps.Psn
import kotlinx.coroutines.launch
import android.net.Uri
import android.provider.Settings as AndroidSettings
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.rps.Quality
import app.rps.R
import app.rps.Rumble
import app.rps.Store
import com.kyant.shapes.RoundedRectangle

private const val SOURCE_URL = "https://github.com/kyu1204/rps"

private enum class Section(val title: Int, val icon: ImageVector, val tile: Color)
{
	QUALITY(R.string.settings_quality, Icons.sparkles, Palette.blue),
	SCREEN(R.string.settings_screen, Icons.curved, Color(0xFF5E5CE6)),
	CONTROLLER(R.string.settings_controller, Icons.controller, Color(0xFF636366)),
	CONSOLE(R.string.settings_ps5, Icons.console, Color(0xFF0E7490)),
	ABOUT(R.string.settings_about, Icons.info, Color(0xFF636366))
}

@Composable
fun SettingsScreen(store: Store, onBack: () -> Unit, onUnlinked: () -> Unit)
{
	var section by remember { mutableStateOf(Section.QUALITY) }
	Row(Modifier.fillMaxSize().padding(28.dp), horizontalArrangement = Arrangement.spacedBy(28.dp))
	{
		Column(
			Modifier.width(320.dp).fillMaxHeight().glass(cardShape(38.dp)).padding(horizontal = 16.dp, vertical = 24.dp),
			verticalArrangement = Arrangement.spacedBy(4.dp))
		{
			Row(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 18.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically)
			{
				GlassIconButton(Icons.chevronLeft, onBack, size = 44.dp)
				Text(stringResource(R.string.settings), Type.title3.copy(fontSize = 28.sp))
			}
			Section.entries.forEach { SidebarItem(it, it == section) { section = it } }
		}

		val scroll = rememberScrollState()
		Column(
			Modifier
				.weight(1f)
				.fillMaxHeight()
				.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
				.drawWithContent {
					// what goes on past an edge fades out before it, instead of being cut through a row
					drawContent()
					val fade = 48.dp.toPx()
					val top = 1f - (scroll.value / fade).coerceIn(0f, 1f)
					val bottom = 1f - ((scroll.maxValue - scroll.value) / fade).coerceIn(0f, 1f)
					val edge = 8.dp.toPx() / size.height
					val inner = edge + fade / size.height
					drawRect(Brush.verticalGradient(
						0f to Color.Black.copy(alpha = top),
						edge to Color.Black.copy(alpha = top),
						inner to Color.Black,
						1f - inner to Color.Black,
						1f - edge to Color.Black.copy(alpha = bottom),
						1f to Color.Black.copy(alpha = bottom)), blendMode = BlendMode.DstIn)
				}
				.verticalScroll(scroll)
				.padding(horizontal = 34.dp, vertical = 26.dp))
		{
			Text(stringResource(section.title), Type.title1.copy(fontSize = 40.sp, lineHeight = 46.sp))
			when(section)
			{
				Section.QUALITY -> QualitySection(store)
				Section.SCREEN -> ScreenSection(store)
				Section.CONTROLLER -> ControllerSection(store)
				Section.CONSOLE -> ConsoleSection(store, onUnlinked)
				Section.ABOUT -> AboutSection()
			}
		}
	}
}

@Composable
private fun SidebarItem(section: Section, selected: Boolean, onClick: () -> Unit)
{
	val background by animateColorAsState(if(selected) Palette.blue.copy(alpha = 0.85f) else Color.Transparent, label = "sidebar")
	Row(
		Modifier
			.fillMaxWidth()
			.height(56.dp)
			.background(background, RoundedRectangle(16.dp))
			.clickable(remember { MutableInteractionSource() }, null, onClick = onClick)
			.padding(horizontal = 12.dp),
		horizontalArrangement = Arrangement.spacedBy(14.dp),
		verticalAlignment = Alignment.CenterVertically)
	{
		IconTile(section.icon, Color.White, 34.dp, if(selected) Color.White.copy(alpha = 0.22f) else section.tile, RoundedRectangle(9.dp))
		Text(stringResource(section.title), Type.body.copy(fontWeight = if(selected) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Medium))
	}
}

@Composable
private fun QualitySection(store: Store)
{
	// local copies so the UI recomposes, every change is written through
	var height by remember { mutableIntStateOf(store.height) }
	var fps by remember { mutableIntStateOf(store.fps) }
	var bitrate by remember { mutableIntStateOf(store.bitrate) }
	var hevc by remember { mutableStateOf(store.hevc) }
	val preset = Quality.entries.firstOrNull { it.height == height && it.fps == fps && it.bitrate == bitrate && hevc }

	Column(Modifier.padding(top = 24.dp).fillMaxWidth().glass(cardShape(26.dp), lens = false).padding(20.dp))
	{
		SegmentedControl(listOf(stringResource(R.string.quality_best), stringResource(R.string.quality_balanced), stringResource(R.string.quality_saver)), preset?.ordinal, { i ->
			val q = Quality.entries[i]
			store.applyQuality(q)
			height = q.height; fps = q.fps; bitrate = q.bitrate; hevc = true
		})
		Text(
			"${height}p · ${fps}fps · ${bitrate / 1000}Mbps. " + stringResource(when(preset)
			{
				Quality.BEST -> R.string.quality_best_note
				Quality.BALANCED -> R.string.quality_balanced_note
				Quality.SAVER -> R.string.quality_saver_note
				null -> R.string.quality_custom_note
			}),
			Type.subhead, Modifier.padding(start = 4.dp, end = 4.dp, top = 14.dp))
	}

	ListGroup(Modifier.padding(top = 30.dp), header = stringResource(R.string.settings_advanced), footer = stringResource(R.string.settings_advanced_footer))
	{
		ListRow(stringResource(R.string.settings_resolution), trailing = {
			SegmentedControl(listOf("1080p", "720p", "540p"), listOf(1080, 720, 540).indexOf(height), { i ->
				height = listOf(1080, 720, 540)[i]; store.height = height
			}, Modifier.width(300.dp), height = 38.dp)
		})
		ListRow(stringResource(R.string.settings_frame_rate), trailing = {
			SegmentedControl(listOf("60fps", "30fps"), listOf(60, 30).indexOf(fps), { i ->
				fps = listOf(60, 30)[i]; store.fps = fps
			}, Modifier.width(220.dp), height = 38.dp)
		})
		ListRow(stringResource(R.string.settings_bitrate), trailing = {
			ValueSlider(bitrate / 1000f, { v ->
				bitrate = (v * 1000).toInt(); store.bitrate = bitrate
			}, Modifier.width(300.dp), range = 5f..50f, steps = 1f)
			Text("${bitrate / 1000} Mbps", Type.bodySecondary, Modifier.width(90.dp), align = TextAlign.End)
		})
		ListRow(stringResource(R.string.settings_codec), divider = false, trailing = {
			SegmentedControl(listOf("HEVC", "H.264"), if(hevc) 0 else 1, { i ->
				hevc = i == 0; store.hevc = hevc
			}, Modifier.width(220.dp), height = 38.dp)
		})
	}
}

@Composable
private fun ScreenSection(store: Store)
{
	var screen by remember { mutableStateOf(store.screen) }
	var reset by remember { mutableStateOf(false) }
	ListGroup(Modifier.padding(top = 24.dp), header = stringResource(R.string.settings_vr_screen), footer = stringResource(R.string.settings_vr_screen_footer))
	{
		ListRow(stringResource(R.string.settings_current_screen), value = stringResource(R.string.settings_current_screen_value, screen.width, stringResource(if(screen.curved) R.string.screen_curved else R.string.screen_flat)))
		ListRow(stringResource(if(reset) R.string.settings_reset_done else R.string.settings_reset), labelColor = if(reset) Palette.green else Palette.blue, divider = false, onClick = {
			store.resetScreen()
			screen = store.screen
			reset = true
		})
	}
	ListGroup(Modifier.padding(top = 30.dp), header = stringResource(R.string.settings_vr_controls), footer = stringResource(R.string.settings_vr_controls_footer))
	{
		val controls = listOf(
			R.string.control_stick_x to R.string.control_size,
			R.string.control_stick_y to R.string.control_distance,
			R.string.control_grip_move to R.string.control_move,
			R.string.control_grip_push to R.string.control_distance,
			R.string.control_grip_both to R.string.control_size,
			R.string.control_trigger to R.string.control_press_bar,
			R.string.control_hand_pinch to R.string.control_press_bar,
			R.string.control_hand_move to R.string.control_move,
			R.string.control_hand_push to R.string.control_distance,
			R.string.control_hand_both to R.string.control_size,
			R.string.control_bar_immersive to R.string.control_room,
			R.string.control_a to R.string.control_flat_curved,
			R.string.control_b to R.string.control_immersive,
			R.string.control_x to R.string.control_brightness,
			R.string.control_y to R.string.control_summon,
			R.string.control_meta to R.string.control_recenter)
		controls.forEachIndexed { i, (label, value) -> ListRow(stringResource(label), value = stringResource(value), divider = i < controls.lastIndex) }
	}
}

@Composable
private fun ControllerSection(store: Store)
{
	val context = LocalContext.current
	val gamepad = rememberGamepad()
	var swap by remember { mutableStateOf(store.swapCrossCircle) }
	var rumble by remember { mutableStateOf(store.rumble) }
	var haptics by remember { mutableStateOf(store.padHaptics && context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) }
	// ponytail: a refused permission just leaves the toggle off, a pointer to the Quest's app permissions if people get stuck there
	val askNearby = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { haptics = it; store.padHaptics = it }
	ListGroup(Modifier.padding(top = 24.dp), header = stringResource(R.string.settings_connected_controller),
		footer = stringResource(R.string.settings_controller_footer))
	{
		ListRow(gamepad?.first ?: stringResource(R.string.settings_no_controller), value = gamepad?.second?.let { stringResource(R.string.settings_battery, it) })
		ListRow(stringResource(R.string.settings_bluetooth), labelColor = Palette.blue, divider = false, onClick = {
			context.startActivity(Intent(AndroidSettings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
		})
	}
	ListGroup(Modifier.padding(top = 30.dp), footer = stringResource(R.string.settings_rumble_footer))
	{
		ListRow(stringResource(R.string.settings_rumble), trailing = {
			SegmentedControl(listOf(R.string.rumble_off, R.string.rumble_light, R.string.rumble_normal, R.string.rumble_strong).map { stringResource(it) }, rumble.ordinal, { i ->
				rumble = Rumble.entries[i]; store.rumble = rumble
			}, Modifier.width(380.dp), height = 38.dp)
		})
		ListRow(stringResource(R.string.settings_pad_haptics), divider = false, trailing = {
			Toggle(haptics) {
				if(it)
					askNearby.launch(Manifest.permission.BLUETOOTH_CONNECT)
				else
				{
					haptics = false
					store.padHaptics = false
				}
			}
		})
	}
	ListGroup(Modifier.padding(top = 30.dp), footer = stringResource(R.string.settings_swap_footer))
	{
		ListRow(stringResource(R.string.settings_swap), divider = false, trailing = {
			Toggle(swap) { swap = it; store.swapCrossCircle = it }
		})
	}
}

@Composable
private fun ConsoleSection(store: Store, onUnlinked: () -> Unit)
{
	val console = store.console ?: return
	var confirm by remember { mutableStateOf(false) }
	ListGroup(Modifier.padding(top = 24.dp))
	{
		ListRow(stringResource(R.string.settings_name), value = console.name)
		ListRow(stringResource(R.string.settings_ip), value = console.host)
		ListRow(stringResource(R.string.settings_console_id), value = console.hostId, divider = false)
	}
	RemoteGroup(store)
	ListGroup(Modifier.padding(top = 30.dp), footer = stringResource(R.string.settings_unlink_footer))
	{
		ListRow(stringResource(R.string.settings_unlink), labelColor = Palette.red, divider = false, onClick = { confirm = true })
	}
	if(confirm)
	{
		Box(Modifier.padding(top = 24.dp).fillMaxWidth().glass(cardShape(26.dp), lens = false).padding(24.dp))
		{
			Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth())
			{
				Text(stringResource(R.string.settings_unlink_confirm, console.name), Type.headline)
				Row(Modifier.padding(top = 20.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp))
				{
					GlassButton(stringResource(R.string.cancel), { confirm = false }, Modifier.weight(1f))
					GlassButton(stringResource(R.string.settings_unlink_action), {
						store.console = null
						onUnlinked()
					}, Modifier.weight(1f), textColor = Palette.red)
				}
			}
		}
	}
}

/** Connections over the internet: on means a PSN sign-in token is kept on this headset, off deletes it */
@Composable
private fun RemoteGroup(store: Store)
{
	val context = LocalContext.current
	val scope = rememberCoroutineScope()
	var on by remember { mutableStateOf(store.psnRefreshToken != null) }
	var busy by remember { mutableStateOf(false) }
	var error by remember { mutableStateOf<Int?>(null) }
	val login = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
		val code = result.data?.getStringExtra(LoginActivity.EXTRA_CODE) ?: return@rememberLauncherForActivityResult
		busy = true
		scope.launch {
			try
			{
				val signedIn = Psn.signIn(code)
				// the PS5 only lets the account in that it was linked with
				if(signedIn.accountId == store.accountId)
				{
					store.psnRefreshToken = signedIn.refreshToken
					on = true
					EventLog.add(context, "Remote: turned on")
				}
				else
				{
					error = R.string.settings_remote_account
					EventLog.add(context, "Remote: signed in with another account than the PS5 is linked with")
				}
			}
			catch(e: Exception)
			{
				EventLog.add(context, "Remote: sign-in failed: ${e.message}")
				error = R.string.signin_error
			}
			busy = false
		}
	}
	ListGroup(Modifier.padding(top = 30.dp), footer = stringResource(error ?: R.string.settings_remote_footer))
	{
		ListRow(stringResource(R.string.settings_remote), divider = false, trailing = {
			if(busy)
				Spinner(Palette.text, 28.dp)
			else
				Toggle(on) {
					error = null
					if(it)
						login.launch(Intent(context, LoginActivity::class.java))
					else
					{
						store.psnRefreshToken = null
						on = false
						EventLog.add(context, "Remote: turned off")
					}
				}
		})
	}
}

@Composable
private fun AboutSection()
{
	val context = LocalContext.current
	Row(Modifier.padding(top = 24.dp), horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically)
	{
		IconTile(Icons.controller, Color.White, 64.dp, Palette.blue, RoundedRectangle(16.dp))
		Column()
		{
			Text("RPS", Type.title3)
			Text(stringResource(R.string.about_version, context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()), Type.subhead)
		}
	}
	ListGroup(Modifier.padding(top = 30.dp), footer = stringResource(R.string.about_license))
	{
		ListRow(stringResource(R.string.about_source), value = SOURCE_URL.removePrefix("https://"), divider = false, onClick = {
			context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SOURCE_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
		})
	}
	ListGroup(Modifier.padding(top = 30.dp), header = stringResource(R.string.about_credits), footer = stringResource(R.string.about_trademarks))
	{
		ListRow(stringResource(R.string.about_engine), value = "chiaki-ng · AGPL-3.0")
		ListRow(stringResource(R.string.about_openxr), value = "Khronos · Apache-2.0")
		ListRow(stringResource(R.string.about_audio), value = "Oboe · Apache-2.0")
		ListRow("Liquid Glass", value = "Kyant0 · Apache-2.0")
		ListRow("HiddenApiBypass", value = "LSPosed · Apache-2.0")
		ListRow(stringResource(R.string.about_font), value = "Pretendard · OFL-1.1")
		ListRow(stringResource(R.string.about_photo), value = "Osh33m, Soberian · CC BY-SA 4.0", divider = false)
	}
}
