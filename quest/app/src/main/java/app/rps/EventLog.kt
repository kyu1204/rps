package app.rps

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * What happened in the app that matters for checking it works (linking, streams, controllers),
 * in a file adb can read without root and without racing the logcat ring buffer:
 *   adb shell cat /sdcard/Android/data/app.rps/files/events.log
 */
object EventLog
{
	private const val MAX_BYTES = 256 * 1024
	private val format = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)

	@Synchronized
	fun add(context: Context, text: String)
	{
		Log.i("RPS.Event", text)
		try
		{
			val file = File(context.getExternalFilesDir(null), "events.log")
			// ponytail: keep the newer half once it grows past MAX_BYTES, a ring buffer isn't worth it here
			if(file.length() > MAX_BYTES)
				file.writeText(file.readText().takeLast(MAX_BYTES / 2))
			file.appendText("${format.format(Date())} $text\n")
		}
		catch(e: Exception)
		{
			Log.e("RPS.Event", "Failed to write event log", e)
		}
	}
}
