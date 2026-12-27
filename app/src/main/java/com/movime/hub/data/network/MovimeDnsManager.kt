package com.movime.hub.data.network

import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import java.net.Inet4Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

enum class DohMode(
    val id: String,
    val label: String,
    val badge: String,
    val subtitle: String
) {
    CLOUDFLARE(
        id = "cloudflare",
        label = "Cloudflare (1.1.1.1)",
        badge = "1.1.1.1",
        subtitle = "Fast encrypted DNS · bypasses ISP blocks"
    ),
    GOOGLE(
        id = "google",
        label = "Google (8.8.8.8)",
        badge = "8.8.8.8",
        subtitle = "Reliable Google DNS over HTTPS"
    ),
    ADGUARD(
        id = "adguard",
        label = "AdGuard DNS",
        badge = "ADGUARD",
        subtitle = "Encrypted DNS with ad & tracker filtering"
    ),
    SYSTEM(
        id = "system",
        label = "System DNS (Off)",
        badge = "SYSTEM",
        subtitle = "Use device or ISP default DNS"
    );

    companion object {
        fun fromId(raw: String?): DohMode {
            val clean = raw?.trim()?.lowercase(Locale.US).orEmpty()
            return entries.firstOrNull { it.id == clean } ?: CLOUDFLARE
        }
    }
}

/**
 * In-built Private DNS (DoH-first) resolver modeled after GalxPlay's GalxDnsManager.
 * Queries encrypted DNS (Cloudflare 1.1.1.1 / Google 8.8.8.8 / AdGuard) BEFORE ISP DNS
 * so Indian 5G carriers cannot return fake block-page public IPv4 addresses.
 */
object MovimeDnsManager {
    private const val CACHE_TTL_MS = 15L * 60L * 1000L
    private const val DOH_FAILURE_COOLDOWN_MS = 60L * 1000L
    private const val MAX_CACHE_ENTRIES = 512

    private data class CachedEntry(
        val addresses: List<InetAddress>,
        val expiresAtMs: Long
    )

    @Volatile
    private var currentMode: DohMode = DohMode.CLOUDFLARE

    @Volatile
    private var activeResolver: Dns? = null

    @Volatile
    private var dohFailedUntilMs: Long = 0L

    private val cache = ConcurrentHashMap<String, CachedEntry>()
    private val resolverByMode = ConcurrentHashMap<DohMode, Dns>()

    private val bootstrapClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(1200, TimeUnit.MILLISECONDS)
            .readTimeout(1500, TimeUnit.MILLISECONDS)
            .writeTimeout(1200, TimeUnit.MILLISECONDS)
            .callTimeout(1800, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    fun getMode(): DohMode = currentMode

    fun applyMode(mode: DohMode) {
        currentMode = mode
        activeResolver = if (mode == DohMode.SYSTEM) Dns.SYSTEM else getOrCreateDohResolver(mode)
        cache.clear()
    }

    fun clearCache() {
        cache.clear()
    }

    fun evictHost(hostname: String) {
        cache.remove(hostname.trim().lowercase(Locale.US).trimEnd('.'))
    }

    @Throws(UnknownHostException::class)
    fun lookup(hostname: String): List<InetAddress> {
        val host = hostname.trim().lowercase(Locale.US).trimEnd('.')
        if (host.isEmpty()) throw UnknownHostException("Empty hostname")

        if (host == "localhost" || host == "localhost.localdomain" || isLiteralIp(host)) {
            return Dns.SYSTEM.lookup(hostname)
        }

        val mode = currentMode
        if (mode == DohMode.SYSTEM) {
            return Dns.SYSTEM.lookup(hostname)
        }

        val now = System.currentTimeMillis()
        cache[host]?.let { cached ->
            if (cached.expiresAtMs > now && cached.addresses.isNotEmpty()) {
                return cached.addresses
            }
        }

        // DoH-FIRST resolution with fast 1.8s timeout & 60s failure cooldown so playback NEVER stalls for 2 minutes
        val dohResolved = if (now >= dohFailedUntilMs) {
            val resolver = activeResolver ?: getOrCreateDohResolver(mode).also { activeResolver = it }
            try {
                val all = resolver.lookup(host)
                val ipv4 = all.filterIsInstance<Inet4Address>()
                if (ipv4.isNotEmpty()) ipv4 else all
            } catch (_: Throwable) {
                dohFailedUntilMs = System.currentTimeMillis() + DOH_FAILURE_COOLDOWN_MS
                emptyList()
            }
        } else {
            emptyList()
        }

        val finalResolved = if (dohResolved.isNotEmpty()) {
            dohResolved
        } else {
            val sysAll = runCatching { Dns.SYSTEM.lookup(host) }.getOrDefault(emptyList())
            val sysV4 = sysAll.filterIsInstance<Inet4Address>()
            if (sysV4.isNotEmpty()) sysV4 else sysAll
        }

        if (finalResolved.isNotEmpty()) {
            if (cache.size >= MAX_CACHE_ENTRIES) cache.clear()
            cache[host] = CachedEntry(
                addresses = finalResolved,
                expiresAtMs = now + CACHE_TTL_MS
            )
            return finalResolved
        }

        throw UnknownHostException("Unable to resolve $host via DoH (${mode.label}) or System DNS")
    }

    private fun getOrCreateDohResolver(mode: DohMode): Dns {
        return resolverByMode.getOrPut(mode) {
            try {
                when (mode) {
                    DohMode.CLOUDFLARE -> DnsOverHttps.Builder()
                        .client(bootstrapClient)
                        .url("https://cloudflare-dns.com/dns-query".toHttpUrl())
                        .bootstrapDnsHosts(
                            InetAddress.getByName("1.1.1.1"),
                            InetAddress.getByName("1.0.0.1")
                        )
                        .build()

                    DohMode.GOOGLE -> DnsOverHttps.Builder()
                        .client(bootstrapClient)
                        .url("https://dns.google/dns-query".toHttpUrl())
                        .bootstrapDnsHosts(
                            InetAddress.getByName("8.8.8.8"),
                            InetAddress.getByName("8.8.4.4")
                        )
                        .build()

                    DohMode.ADGUARD -> DnsOverHttps.Builder()
                        .client(bootstrapClient)
                        .url("https://dns.adguard-dns.com/dns-query".toHttpUrl())
                        .bootstrapDnsHosts(
                            InetAddress.getByName("94.140.14.14"),
                            InetAddress.getByName("94.140.15.15")
                        )
                        .build()

                    DohMode.SYSTEM -> Dns.SYSTEM
                }
            } catch (_: Throwable) {
                Dns.SYSTEM
            }
        }
    }

    private fun isLiteralIp(host: String): Boolean {
        val clean = host.removePrefix("[").removeSuffix("]")
        if (clean.contains(':')) return true
        val parts = clean.split('.')
        return parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 }
    }
}
