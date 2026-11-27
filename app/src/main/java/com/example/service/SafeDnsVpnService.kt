package com.example.service

import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import com.example.MainActivity
import com.example.data.local.AppPreferencesStore
import com.example.data.local.CachedFilterPolicy
import com.example.data.local.KidGuardDatabase
import com.example.data.repository.ContentFilterEngine
import com.example.data.repository.KidGuardRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer

class SafeDnsVpnService : VpnService() {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private var vpnInterface: ParcelFileDescriptor? = null
  @Volatile private var running = false
  @Volatile private var cachedPolicy = CachedFilterPolicy()

  private lateinit var repository: KidGuardRepository
  private lateinit var prefs: AppPreferencesStore
  private lateinit var networkMonitor: NetworkMonitor

  override fun onCreate() {
    super.onCreate()
    val dao = KidGuardDatabase.getInstance(this).offlineQueueDao()
    repository = KidGuardRepository(this, dao)
    prefs = AppPreferencesStore(this)
    networkMonitor = NetworkMonitor(this)
    scope.launch {
      prefs.cachedFilterPolicy.collect { policy ->
        cachedPolicy = policy
      }
    }
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == ACTION_STOP) {
      stopVpn()
      return START_NOT_STICKY
    }
    startVpn()
    return START_STICKY
  }

  override fun onRevoke() {
    super.onRevoke()
    stopVpn()
  }

  private fun startVpn() {
    if (running) return
    val openAppIntent =
      PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
      )
    val builder =
      Builder()
        .setSession("KidGuard SafeDNS")
        .setConfigureIntent(openAppIntent)
        .addAddress("10.0.0.2", 32)
        .addDnsServer("10.0.0.2")
        .addRoute("10.0.0.2", 32)

    vpnInterface =
      try {
        builder.establish()
      } catch (_: Exception) {
        null
      } ?: run {
        _isActive.value = false
        stopSelf()
        return
      }
    running = true
    _isActive.value = true

    scope.launch {
      prefs.setSafeDnsEnabled(true)
      val fd = vpnInterface ?: return@launch
      val input = FileInputStream(fd.fileDescriptor)
      val output = FileOutputStream(fd.fileDescriptor)
      val packet = ByteBuffer.allocate(32767)

      while (running) {
        try {
          packet.clear()
          val len = input.read(packet.array())
          if (len <= 0) continue
          packet.limit(len)

          val version = (packet.get(0).toInt() ushr 4) and 0xF
          if (version != 4 || len < 28) continue
          val ihl = (packet.get(0).toInt() and 0xF) * 4
          val protocol = packet.get(9).toInt() and 0xFF
          if (protocol != 17 || len < ihl + 8) continue // UDP only

          val dstPort =
            ((packet.get(ihl + 2).toInt() and 0xFF) shl 8) or (packet.get(ihl + 3).toInt() and 0xFF)
          if (dstPort != 53) continue

          val dnsOffset = ihl + 8
          val dnsLen = len - dnsOffset
          if (dnsLen < 12) continue

          val dnsBytes = ByteArray(dnsLen)
          System.arraycopy(packet.array(), dnsOffset, dnsBytes, 0, dnsLen)
          val queriedDomain = parseDnsQueryName(dnsBytes)
          if (queriedDomain.isBlank()) continue

          val policy = cachedPolicy
          val result =
            ContentFilterEngine.evaluateUrlOrDomain(
              rawInput = queriedDomain,
              child = policy.toChildDeviceStub(),
              customRules = policy.toBlockedDomainRules(),
            )
          val responseDns =
            if (result.isBlocked) {
              val childId = prefs.activeChildId.first()
              if (!childId.isNullOrBlank()) {
                repository.saveBlockedEventOfflineFirst(
                  childId = childId,
                  eventType = "WEBSITE",
                  target = queriedDomain,
                  reason = result.reason,
                  isNetworkAvailable = networkMonitor.checkCurrentConnectivity(),
                )
              }
              buildNxDomainResponse(dnsBytes)
            } else {
              forwardDnsQuery(dnsBytes)
            }

          if (responseDns != null) {
            val ipResponse = buildUdpIpv4Reply(packet.array(), ihl, responseDns)
            output.write(ipResponse)
          }
        } catch (_: Exception) {
          if (!running) break
        }
      }
    }
  }

  private fun parseDnsQueryName(dns: ByteArray): String {
    val labels = mutableListOf<String>()
    var idx = 12
    while (idx < dns.size) {
      val length = dns[idx].toInt() and 0xFF
      if (length == 0) break
      idx++
      if (idx + length > dns.size) break
      labels.add(String(dns, idx, length))
      idx += length
    }
    return labels.joinToString(".")
  }

  private fun buildNxDomainResponse(query: ByteArray): ByteArray {
    val resp = query.copyOf()
    if (resp.size >= 4) {
      resp[2] = (0x81).toByte() // QR=1, RD=1
      resp[3] = (0x83).toByte() // RA=1, RCODE=3 (NXDOMAIN)
    }
    return resp
  }

  private fun forwardDnsQuery(query: ByteArray): ByteArray? {
    return try {
      DatagramSocket().use { socket ->
        protect(socket)
        socket.soTimeout = 2500
        val upstream = InetAddress.getByName("8.8.8.8")
        socket.send(DatagramPacket(query, query.size, upstream, 53))
        val buf = ByteArray(2048)
        val reply = DatagramPacket(buf, buf.size)
        socket.receive(reply)
        buf.copyOf(reply.length)
      }
    } catch (_: Exception) {
      null
    }
  }

  private fun buildUdpIpv4Reply(req: ByteArray, reqIhl: Int, dnsPayload: ByteArray): ByteArray {
    val totalLen = 20 + 8 + dnsPayload.size
    val out = ByteArray(totalLen)
    // IPv4 header
    out[0] = 0x45.toByte()
    out[2] = ((totalLen ushr 8) and 0xFF).toByte()
    out[3] = (totalLen and 0xFF).toByte()
    out[8] = 64.toByte() // TTL
    out[9] = 17.toByte() // UDP
    // Swap src/dst IP
    System.arraycopy(req, 16, out, 12, 4)
    System.arraycopy(req, 12, out, 16, 4)
    val ipChecksum = calcChecksum(out, 0, 20)
    out[10] = ((ipChecksum ushr 8) and 0xFF).toByte()
    out[11] = (ipChecksum and 0xFF).toByte()

    // UDP header (swap ports)
    out[20] = req[reqIhl + 2]
    out[21] = req[reqIhl + 3]
    out[22] = req[reqIhl]
    out[23] = req[reqIhl + 1]
    val udpLen = 8 + dnsPayload.size
    out[24] = ((udpLen ushr 8) and 0xFF).toByte()
    out[25] = (udpLen and 0xFF).toByte()
    System.arraycopy(dnsPayload, 0, out, 28, dnsPayload.size)
    return out
  }

  private fun calcChecksum(buf: ByteArray, offset: Int, len: Int): Int {
    var sum = 0
    var i = offset
    while (i < offset + len) {
      val hi = buf[i].toInt() and 0xFF
      val lo = if (i + 1 < offset + len) buf[i + 1].toInt() and 0xFF else 0
      sum += (hi shl 8) or lo
      i += 2
    }
    while ((sum ushr 16) != 0) {
      sum = (sum and 0xFFFF) + (sum ushr 16)
    }
    return sum.inv() and 0xFFFF
  }

  private fun stopVpn() {
    running = false
    _isActive.value = false
    try {
      vpnInterface?.close()
    } catch (_: Exception) {}
    vpnInterface = null
    scope.launch { prefs.setSafeDnsEnabled(false) }
    stopSelf()
  }

  override fun onDestroy() {
    super.onDestroy()
    running = false
    _isActive.value = false
    try {
      vpnInterface?.close()
    } catch (_: Exception) {}
    networkMonitor.unregister()
    scope.cancel()
  }

  companion object {
    const val ACTION_STOP = "com.example.ACTION_STOP_VPN"
    private val _isActive = MutableStateFlow(false)
    val isActive: StateFlow<Boolean> = _isActive.asStateFlow()
  }
}
