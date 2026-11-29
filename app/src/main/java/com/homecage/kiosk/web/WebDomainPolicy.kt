package com.homecage.kiosk.web

import android.net.Uri
import java.net.IDN
import java.util.Locale

/**
 * Exact host matching with a label boundary:
 * example.org matches example.org and *.example.org,
 * but never example.org.attacker.test or myexample.org.
 */
object WebDomainPolicy {
    fun normalizeDomain(raw: String): String? {
        val candidate = raw.trim().trimEnd('.').lowercase(Locale.ROOT)
        if (candidate.isEmpty() || candidate.contains("://") ||
            candidate.any { it == '/' || it == '?' || it == '#' || it == '@' || it == ':' || it == '*' }
        ) return null

        val ascii = runCatching { IDN.toASCII(candidate, IDN.USE_STD3_ASCII_RULES) }
            .getOrNull()?.lowercase(Locale.ROOT) ?: return null

        if (ascii.length > 253 || !ascii.contains('.')) return null
        if (ascii.matches(Regex("""\d{1,3}(\.\d{1,3}){3}"""))) return null

        val labels = ascii.split('.')
        if (labels.size < 2 || labels.any { label ->
                label.isEmpty() || label.length > 63 ||
                    !label.matches(Regex("""[a-z0-9](?:[a-z0-9-]*[a-z0-9])?"""))
            }
        ) return null

        return ascii
    }

    fun isAllowedUrl(rawUrl: String, allowedDomains: Set<String>): Boolean {
        val uri = runCatching { Uri.parse(rawUrl) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (!uri.userInfo.isNullOrEmpty()) return false
        if (uri.port != -1 && uri.port != 443) return false

        val host = uri.host?.let { normalizeDomain(it) } ?: return false
        val normalized = allowedDomains.mapNotNull(::normalizeDomain)
        return normalized.any { domain ->
            host == domain || host.endsWith(".$domain")
        }
    }
}
