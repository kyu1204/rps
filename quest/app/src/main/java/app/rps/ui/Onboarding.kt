package app.rps.ui

import android.content.Intent
import android.util.Log
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import app.rps.Discovery
import app.rps.EventLog
import app.rps.LoginActivity
import app.rps.Psn
import app.rps.R
import app.rps.Registration
import com.kyant.shapes.RoundedRectangle
import com.metallic.chiaki.lib.RegistHost
import kotlinx.coroutines.launch

private const val TAG = "RPS.Onboarding"

@Composable
fun WelcomeScreen(onContinue: () -> Unit)
{
	Page(Modifier.padding(top = 12.dp))
	{
		Box(Modifier.size(92.dp).glass(RoundedRectangle(26.dp)), contentAlignment = Alignment.Center)
		{
			Icon(Icons.controller, Palette.text, 46.dp)
		}
		Text(stringResource(R.string.welcome_title), Type.largeTitle, Modifier.padding(top = 30.dp), align = TextAlign.Center)
		Text(stringResource(R.string.welcome_subtitle), Type.bodySecondary.copy(fontSize = 21.sp), Modifier.padding(top = 14.dp), align = TextAlign.Center)
		Column(Modifier.padding(top = 46.dp).width(600.dp), verticalArrangement = Arrangement.spacedBy(26.dp))
		{
			Feature(Icons.bolt, stringResource(R.string.feature_latency), stringResource(R.string.feature_latency_text))
			Feature(Icons.expand, stringResource(R.string.feature_screen), stringResource(R.string.feature_screen_text))
			Feature(Icons.eye, stringResource(R.string.feature_room), stringResource(R.string.feature_room_text))
		}
		Fill()
		PrimaryButton(stringResource(R.string.action_continue), onContinue, Modifier.width(340.dp))
		Text(stringResource(R.string.welcome_footnote), Type.footnote, Modifier.padding(top = 16.dp), align = TextAlign.Center)
	}
}

@Composable
private fun Feature(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, description: String)
{
	Row(horizontalArrangement = Arrangement.spacedBy(20.dp))
	{
		IconTile(icon)
		Column(verticalArrangement = Arrangement.spacedBy(4.dp))
		{
			Text(title, Type.headline)
			Text(description, Type.subhead)
		}
	}
}

@Composable
fun SignInScreen(onSignedIn: (String) -> Unit, onCancel: () -> Unit)
{
	var busy by remember { mutableStateOf(false) }
	var error by remember { mutableStateOf<String?>(null) }
	val scope = rememberCoroutineScope()
	val context = LocalContext.current
	val signInError = stringResource(R.string.signin_error)
	val login = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
		val code = result.data?.getStringExtra(LoginActivity.EXTRA_CODE)
		if(code == null)
		{
			EventLog.add(context, "PSN sign-in closed without a code")
			return@rememberLauncherForActivityResult
		}
		busy = true
		scope.launch {
			try
			{
				val accountId = Psn.accountId(code)
				EventLog.add(context, "PSN sign-in ok")
				onSignedIn(accountId)
			}
			catch(e: Exception)
			{
				Log.e(TAG, "PSN account id failed", e)
				EventLog.add(context, "PSN sign-in failed: ${e.message}")
				error = signInError
			}
			busy = false
		}
	}

	Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center)
	{
		GlassCard(Modifier.width(620.dp), radius = 40.dp)
		{
			Column(Modifier.fillMaxWidth().padding(start = 48.dp, end = 48.dp, top = 40.dp, bottom = 30.dp), horizontalAlignment = Alignment.CenterHorizontally)
			{
				StepDots(3, 0)
				Box(Modifier.padding(top = 28.dp)) { IconTile(Icons.lock, Palette.cyan, 76.dp, Palette.blue.copy(alpha = 0.20f), CircleShape) }
				Text(stringResource(R.string.signin_title), Type.title2, Modifier.padding(top = 22.dp), align = TextAlign.Center)
				Text(stringResource(R.string.signin_text), Type.bodySecondary, Modifier.padding(top = 12.dp), align = TextAlign.Center)
				Column(Modifier.padding(top = 26.dp).fillMaxWidth().background(Color.White.copy(alpha = 0.06f), RoundedRectangle(20.dp)))
				{
					CheckRow(stringResource(R.string.signin_no_password), true)
					CheckRow(stringResource(R.string.signin_account_id), true)
					CheckRow(stringResource(R.string.signin_unlink), false)
				}
				error?.let { Text(it, Type.subhead.copy(color = Palette.red), Modifier.padding(top = 18.dp), align = TextAlign.Center) }
				PrimaryButton(stringResource(if(busy) R.string.checking else R.string.signin_button), {
					error = null
					login.launch(Intent(context, LoginActivity::class.java))
				}, Modifier.padding(top = 28.dp).fillMaxWidth(), loading = busy)
				LinkButton(stringResource(R.string.cancel), onCancel, Modifier.padding(top = 10.dp))
			}
		}
	}
}

@Composable
private fun CheckRow(text: String, divider: Boolean)
{
	Column()
	{
		Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 15.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically)
		{
			Icon(Icons.check, Palette.green, 22.dp)
			Text(text, Type.body.copy(fontSize = 17.sp))
		}
		if(divider)
			Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.separator))
	}
}

/** Dimmed scrim with a glass sheet on top */
@Composable
fun Sheet(onDismiss: () -> Unit, width: androidx.compose.ui.unit.Dp = 760.dp, height: androidx.compose.ui.unit.Dp = 700.dp, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit)
{
	Box(
		Modifier
			.fillMaxSize()
			.background(Color.Black.copy(alpha = 0.5f))
			.clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss),
		contentAlignment = Alignment.Center)
	{
		Column(
			Modifier
				.size(width, height)
				.clickable(remember { MutableInteractionSource() }, null) { }
				.glass(cardShape(40.dp), tint = Color(0xFF1C1C24).copy(alpha = 0.72f)),
			content = content)
	}
}

private sealed interface FindState
{
	data object Searching : FindState
	data object NotFound : FindState
	data class Found(val found: Discovery.Found) : FindState
}

@Composable
fun FindScreen(onUse: (Discovery.Found) -> Unit)
{
	val context = LocalContext.current
	var attempt by remember { mutableIntStateOf(0) }
	var state by remember { mutableStateOf<FindState>(FindState.Searching) }
	var manual by remember { mutableStateOf(false) }

	LaunchedEffect(attempt) {
		state = FindState.Searching
		val found = Discovery.scan(context)
		Log.i(TAG, "Scan found $found")
		EventLog.add(context, if(found.isEmpty()) "Scan found no PS5" else "Scan found ${found.joinToString { "${it.name} ${it.ip}${if(it.standby) " (standby)" else ""}" }}")
		state = found.firstOrNull()?.let { FindState.Found(it) } ?: FindState.NotFound
	}

	Page()
	{
		StepDots(3, 1)
		when(val s = state)
		{
			FindState.Searching ->
			{
				Title(stringResource(R.string.find_searching), stringResource(R.string.find_searching_text))
				Box(Modifier.padding(top = 70.dp)) { SearchPulse() }
				Fill()
			}
			FindState.NotFound ->
			{
				Title(stringResource(R.string.find_none), stringResource(R.string.find_none_text))
				ListGroup(Modifier.padding(top = 40.dp).width(640.dp))
				{
					ListRow(stringResource(R.string.find_tip_remote_play))
					ListRow(stringResource(R.string.find_tip_network), divider = false)
				}
				Fill()
				PrimaryButton(stringResource(R.string.search_again), { attempt++ }, Modifier.width(340.dp), icon = Icons.refresh)
				LinkButton(stringResource(R.string.find_add_ip), { manual = true }, Modifier.padding(top = 12.dp))
			}
			is FindState.Found ->
			{
				Title(stringResource(R.string.find_found), stringResource(R.string.find_found_text))
				FoundCard(s.found, Modifier.padding(top = 40.dp))
				Fill()
				PrimaryButton(stringResource(R.string.find_use), { onUse(s.found) }, Modifier.width(340.dp))
				Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically)
				{
					LinkButton(stringResource(R.string.search_again), { attempt++ })
					Box(Modifier.size(4.dp).background(Palette.tertiary, CircleShape))
					LinkButton(stringResource(R.string.find_add_ip), { manual = true })
				}
			}
		}
	}

	if(manual)
		ManualIpSheet(onFound = { manual = false; state = FindState.Found(it) }, onDismiss = { manual = false })
}

@Composable
private fun FoundCard(found: Discovery.Found, modifier: Modifier = Modifier)
{
	val context = LocalContext.current
	val local = remember(found.ip) { Discovery.isLocal(context, found.ip) }
	GlassCard(modifier.width(760.dp))
	{
		Row(Modifier.padding(horizontal = 36.dp, vertical = 24.dp), horizontalArrangement = Arrangement.spacedBy(34.dp), verticalAlignment = Alignment.CenterVertically)
		{
			Image(painterResource(R.drawable.ps5), "PS5", Modifier.size(124.dp, 270.dp), contentScale = ContentScale.Fit)
			Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp))
			{
				Text(found.name, Type.title2.copy(fontSize = 36.sp))
				Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically)
				{
					StatusDot(if(found.standby) Palette.orange else Palette.green, 10.dp)
					Text(stringResource(if(found.standby) R.string.power_standby else R.string.power_on), Type.callout.copy(fontSize = 18.sp))
				}
				Text(stringResource(if(local) R.string.found_local else R.string.found_upstream, found.ip), Type.subhead)
			}
		}
	}
}

@Composable
private fun SearchPulse()
{
	val transition = rememberInfiniteTransition(label = "pulse")
	val t by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(1800)), label = "t")
	Box(Modifier.size(260.dp), contentAlignment = Alignment.Center)
	{
		for(i in 0..2)
		{
			val p = (t + i / 3f) % 1f
			Box(Modifier.size(120.dp).scale(1f + p * 1.1f).alpha(1f - p).border(2.dp, Palette.cyan.copy(alpha = 0.6f), CircleShape))
		}
		Box(Modifier.size(120.dp).glass(CircleShape), contentAlignment = Alignment.Center)
		{
			Icon(Icons.search, Palette.text, 48.dp)
		}
	}
}

@Composable
private fun ManualIpSheet(onFound: (Discovery.Found) -> Unit, onDismiss: () -> Unit)
{
	var ip by remember { mutableStateOf("") }
	var busy by remember { mutableStateOf(false) }
	var error by remember { mutableStateOf<String?>(null) }
	val scope = rememberCoroutineScope()
	val manualError = stringResource(R.string.manual_error)
	val focus = remember { FocusRequester() }
	LaunchedEffect(Unit) { focus.requestFocus() }

	Sheet(onDismiss, width = 620.dp, height = 420.dp)
	{
		Column(Modifier.fillMaxSize().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally)
		{
			Text(stringResource(R.string.find_add_ip), Type.title2)
			Text(stringResource(R.string.manual_text), Type.subhead, Modifier.padding(top = 10.dp), align = TextAlign.Center)
			BasicTextField(
				value = ip,
				onValueChange = { v -> ip = v.filter { it.isDigit() || it == '.' }.take(15) },
				singleLine = true,
				textStyle = Type.title3.copy(textAlign = TextAlign.Center),
				cursorBrush = SolidColor(Palette.blue),
				keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
				modifier = Modifier
					.padding(top = 28.dp)
					.fillMaxWidth()
					.height(64.dp)
					.background(Color.White.copy(alpha = 0.08f), RoundedRectangle(18.dp))
					.padding(vertical = 16.dp)
					.focusRequester(focus))
			error?.let { Text(it, Type.subhead.copy(color = Palette.red), Modifier.padding(top = 12.dp)) }
			Fill()
			PrimaryButton(stringResource(R.string.manual_add), {
				busy = true
				error = null
				scope.launch {
					val found = Discovery.probe(ip.trim())
					busy = false
					if(found != null) onFound(found) else error = manualError
				}
			}, Modifier.fillMaxWidth(), enabled = ip.count { it == '.' } == 3, loading = busy)
		}
	}
}

@Composable
fun PinScreen(found: Discovery.Found, accountId: String, onLinked: (RegistHost) -> Unit)
{
	var code by remember { mutableStateOf("") }
	var linking by remember { mutableStateOf(false) }
	var error by remember { mutableStateOf<String?>(null) }
	var help by remember { mutableStateOf(false) }
	val focus = remember { FocusRequester() }
	val keyboard = LocalSoftwareKeyboardController.current
	val context = LocalContext.current
	val noAnswer = stringResource(R.string.pin_error_no_answer)
	val refused = stringResource(R.string.pin_error_refused)

	LaunchedEffect(Unit) { focus.requestFocus() }
	LaunchedEffect(code) {
		if(code.length != 8 || linking)
			return@LaunchedEffect
		// complete code: link right away, like a verification code on iPhone
		linking = true
		error = null
		var reason: String? = null
		val host = try { Registration.register(context, found.ip, accountId, code) } catch(e: Exception) { Log.e(TAG, "Regist failed", e); reason = e.message; null }
		linking = false
		EventLog.add(context, if(host != null) "Linked to ${found.name} at ${found.ip}" else "Link with ${found.ip} refused: $reason")
		if(host != null)
			onLinked(host)
		else
		{
			// libchiaki's reason tells "nobody answered" (the pairing screen isn't open) from "the PS5 said no" (wrong or old code)
			error = if(reason?.contains("search") == true) noAnswer else refused
			code = ""
		}
	}

	Page()
	{
		StepDots(3, 2)
		Title(stringResource(R.string.pin_title), stringResource(R.string.pin_text))
		MenuPath(stringArrayResource(R.array.pin_menu).toList(), Modifier.padding(top = 26.dp))
		Box(Modifier.padding(top = 52.dp), contentAlignment = Alignment.Center)
		{
			BasicTextField(
				value = code,
				onValueChange = { v -> if(!linking) code = v.filter(Char::isDigit).take(8) },
				keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
				modifier = Modifier.size(1.dp).alpha(0f).focusRequester(focus))
			Row(
				Modifier.clickable(remember { MutableInteractionSource() }, null) { focus.requestFocus(); keyboard?.show() },
				horizontalArrangement = Arrangement.spacedBy(30.dp))
			{
				for(group in 0..1)
					Row(horizontalArrangement = Arrangement.spacedBy(12.dp))
					{
						for(i in group * 4 until group * 4 + 4)
							DigitBox(code.getOrNull(i)?.toString() ?: "", focused = i == code.length && !linking)
					}
			}
		}
		Row(Modifier.padding(top = 26.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically)
		{
			if(linking)
				Spinner(Palette.text, 20.dp)
			Text(
				when
				{
					linking -> stringResource(R.string.pin_linking)
					error != null -> error!!
					else -> stringResource(R.string.pin_hint)
				},
				Type.subhead.copy(color = if(error != null && !linking) Palette.red else Palette.secondary), align = TextAlign.Center)
		}
		Fill()
		LinkButton(stringResource(R.string.pin_help), { help = true })
	}

	if(help)
		Sheet({ help = false }, width = 640.dp, height = 470.dp)
		{
			Column(Modifier.fillMaxSize().padding(40.dp))
			{
				Text(stringResource(R.string.pin_help_title), Type.title2)
				ListGroup(Modifier.padding(top = 24.dp))
				{
					ListRow(stringResource(R.string.pin_help_1))
					ListRow(stringResource(R.string.pin_help_2))
					ListRow(stringResource(R.string.pin_help_3))
					ListRow(stringResource(R.string.pin_help_4), divider = false)
				}
				Fill()
				PrimaryButton(stringResource(R.string.ok), { help = false }, Modifier.fillMaxWidth())
			}
		}
}

@Composable
private fun DigitBox(digit: String, focused: Boolean)
{
	Box(
		Modifier
			.size(66.dp, 86.dp)
			.then(
				if(focused) Modifier.background(Palette.blue.copy(alpha = 0.12f), RoundedRectangle(18.dp)).border(2.dp, Palette.blue, RoundedRectangle(18.dp))
				else Modifier.glass(RoundedRectangle(18.dp), lens = false)),
		contentAlignment = Alignment.Center)
	{
		Text(digit, Type.title1.copy(fontSize = 40.sp, lineHeight = 44.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold))
	}
}

@Composable
private fun MenuPath(steps: List<String>, modifier: Modifier = Modifier)
{
	Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically)
	{
		steps.forEachIndexed { i, step ->
			val last = i == steps.lastIndex
			Box(
				Modifier
					.height(40.dp)
					.then(if(last) Modifier.background(Color.White, capsule) else Modifier.glass(capsule, lens = false))
					.padding(horizontal = 18.dp),
				contentAlignment = Alignment.Center)
			{
				Text(step, Type.callout.copy(color = if(last) Color.Black else Palette.text))
			}
			if(!last)
				Icon(Icons.chevronRight, Palette.secondary, 16.dp)
		}
	}
}
