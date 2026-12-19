package app.rps

import android.content.Context
import android.net.ConnectivityManager
import android.util.Log
import com.metallic.chiaki.lib.DiscoveryService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets

/** PS5 discovery protocol (UDP 9302) */
object Discovery
{
	private const val TAG = "RPS.Discovery"
	private const val PORT = 9302
	private val SEARCH = "SRCH * HTTP/1.1\ndevice-discovery-protocol-version:00030010\n".toByteArray(StandardCharsets.UTF_8)

	// Upstream router subnets of common Korean ISP routers (KT, SK, LG U+) and defaults. A PS5 behind the
	// first router of a double NAT setup is still reachable by unicast, broadcasts don't get there.
	private val COMMON_SUBNETS = listOf("172.30.1", "192.168.0", "192.168.1", "192.168.35", "192.168.219", "192.168.10", "192.168.100", "192.168.2", "10.0.0", "10.0.1")

	data class Found(val ip: String, val name: String, val hostId: String, val standby: Boolean, val rttMs: Long)

	/** Sweeps the local /24 and the common router subnets, returns every PS5 that answered */
	suspend fun scan(context: Context, timeoutMs: Int = 2500): List<Found> = withContext(Dispatchers.IO) {
		val subnets = (listOfNotNull(localSubnet(context)) + COMMON_SUBNETS).distinct()
		DatagramSocket().use { socket ->
			socket.broadcast = true
			val start = System.nanoTime()
			send(socket, "255.255.255.255")
			for(subnet in subnets)
				for(i in 1..254)
					send(socket, "$subnet.$i")
			receive(socket, timeoutMs, start)
		}
	}

	/** Status of a known console, null when it doesn't answer */
	suspend fun probe(ip: String, timeoutMs: Int = 1500): Found? = withContext(Dispatchers.IO) {
		DatagramSocket().use { socket ->
			val start = System.nanoTime()
			send(socket, ip)
			receive(socket, timeoutMs, start, stopAfterFirst = true).firstOrNull()
		}
	}

	/** Network round trip in ms (ICMP), the discovery reply is answered too slowly by the PS5 to measure with */
	suspend fun ping(ip: String): Long? = withContext(Dispatchers.IO) {
		try
		{
			val process = ProcessBuilder("ping", "-c", "1", "-W", "1", ip).redirectErrorStream(true).start()
			val output = process.inputStream.bufferedReader().use { it.readText() }
			process.waitFor()
			Regex("time=([0-9.]+)").find(output)?.groupValues?.get(1)?.toDouble()?.toLong()
		}
		catch(e: Exception)
		{
			null
		}
	}

	suspend fun wakeup(ip: String, registKey: ByteArray) = withContext(Dispatchers.IO) {
		// the wakeup credential is the regist key's hex string
		val end = registKey.indexOfFirst { it == 0.toByte() }.let { if(it >= 0) it else registKey.size }
		val credential = String(registKey, 0, end, StandardCharsets.UTF_8).toULongOrNull(16)
		if(credential == null)
		{
			Log.e(TAG, "Bad regist key, can't wake up")
			return@withContext
		}
		DiscoveryService.wakeup(null, ip, credential, true)
	}

	private fun send(socket: DatagramSocket, ip: String)
	{
		try
		{
			socket.send(DatagramPacket(SEARCH, SEARCH.size, InetAddress.getByName(ip), PORT))
		}
		catch(e: Exception)
		{
			// unreachable subnets just fail to send
		}
	}

	private fun receive(socket: DatagramSocket, timeoutMs: Int, start: Long, stopAfterFirst: Boolean = false): List<Found>
	{
		val found = linkedMapOf<String, Found>()
		val deadline = System.currentTimeMillis() + timeoutMs
		val buffer = ByteArray(2048)
		while(true)
		{
			val left = deadline - System.currentTimeMillis()
			if(left <= 0)
				break
			socket.soTimeout = left.toInt()
			val packet = DatagramPacket(buffer, buffer.size)
			try
			{
				socket.receive(packet)
			}
			catch(e: SocketTimeoutException)
			{
				break
			}
			val rtt = (System.nanoTime() - start) / 1_000_000
			parse(packet.address.hostAddress ?: continue, String(packet.data, 0, packet.length, StandardCharsets.UTF_8), rtt)?.let {
				found.putIfAbsent(it.ip, it)
			}
			if(stopAfterFirst && found.isNotEmpty())
				break
		}
		return found.values.toList()
	}

	fun parse(ip: String, response: String, rttMs: Long): Found?
	{
		val lines = response.lines()
		val status = lines.firstOrNull() ?: return null
		val fields = lines.drop(1).mapNotNull { line ->
			val i = line.indexOf(':')
			if(i > 0) line.substring(0, i) to line.substring(i + 1).trim() else null
		}.toMap()
		if(fields["host-type"] != "PS5")
			return null
		return Found(
			ip = ip,
			name = fields["host-name"] ?: "PS5",
			hostId = fields["host-id"] ?: "",
			standby = status.contains(" 620"),
			rttMs = rttMs)
	}

	fun isLocal(context: Context, ip: String) = localSubnet(context)?.let { ip.startsWith("$it.") } ?: false

	private fun localSubnet(context: Context): String?
	{
		val connectivity = context.getSystemService(ConnectivityManager::class.java)
		val link = connectivity.getLinkProperties(connectivity.activeNetwork) ?: return null
		val address = link.linkAddresses.map { it.address }.firstOrNull { it is Inet4Address } ?: return null
		return address.hostAddress?.substringBeforeLast('.')
	}
}
