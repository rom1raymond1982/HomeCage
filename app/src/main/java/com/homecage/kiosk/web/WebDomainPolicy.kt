package com.homecage.kiosk.web

import java.net.IDN
import java.net.URI
import java.util.Locale

/**
 * Checks whether a web host belongs to one of the explicitly allowed domains.
 *
 * "example.com" matches "example.com" and "shop.example.com",
 * but not "example.com.evil.test" or "notexample.com".
 */
object WebDomainPolicy {

    /**
     * Converts a domain entered by a parent to a canonical ASCII hostname.
     * Entries must be hostnames only: no scheme, path, port, wildcard or credentials.
     */
    fun normalizeDomain(value: String): String? {
        val candidate = value.trim().trimEnd('.')
        if (candidate.isEmpty() || candidate.length > 253) return null
        if (candidate.any { it.isWhitespace() }) return null
        if (candidate.any { it in "/\\:@?#*" }) return null

        val ascii = runCatching {
            IDN.toASCII(candidate, IDN.USE_STD3_ASCII_RULES)
        }.getOrNull()?.lowercase(Locale.ROOT) ?: return null

        if (ascii.length > 253) return null
        val labels = ascii.split('.')
        if (labels.any { label ->
                label.isEmpty() || label.length > 63 ||
                    !label.first().isLetterOrDigit() ||
                    !label.last().isLetterOrDigit() ||
                    label.any { !it.isLetterOrDigit() && it != '-' }
            }
        ) return null

        return ascii
    }

    /** Returns true only for the exact allowed domain or a true subdomain. */
    fun isAllowedHost(host: String?, allowedDomains: Collection<String>): Boolean {
        val normalizedHost = host?.let(::normalizeDomain) ?: return false

        return allowedDomains
            .asSequence()
            .mapNotNull(::normalizeDomain)
            .any { allowed ->
                normalizedHost == allowed || normalizedHost.endsWith(".$allowed")
            }
    }

    /** Accepts only HTTP(S) URLs whose hostname matches the whitelist. */
    fun isAllowedUrl(url: String, allowedDomains: Collection<String>): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") return false
        if (uri.rawUserInfo != null) return false

        return isAllowedHost(uri.host, allowedDomains)
    }
}
