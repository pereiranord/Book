package com.pereiranord.book.core.browser

import java.net.URLEncoder

/** Bloqueio de anúncios e rastreadores por domínio (lista embutida, sem baixar nada). */
object AdBlock {
    private val DOMAINS = setOf(
        // Anúncios
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com", "pagead2.googlesyndication.com",
        "adnxs.com", "adsrvr.org", "amazon-adsystem.com", "criteo.com", "criteo.net", "taboola.com", "outbrain.com",
        "pubmatic.com", "rubiconproject.com", "openx.net", "casalemedia.com", "smartadserver.com", "teads.tv", "yieldmo.com",
        "media.net", "advertising.com", "adform.net", "moatads.com", "adcolony.com", "applovin.com", "unityads.unity3d.com",
        "ads.yahoo.com", "adsafeprotected.com", "serving-sys.com", "zedo.com", "popads.net", "propellerads.com", "mgid.com",
        "revcontent.com", "sharethrough.com", "33across.com", "indexww.com", "spotxchange.com", "bidswitch.net", "contextweb.com",
        "adroll.com", "quantserve.com", "ads-twitter.com", "ads.linkedin.com", "adsystem.com",
        // Rastreadores / analytics
        "google-analytics.com", "googletagmanager.com", "googletagservices.com", "analytics.google.com", "stats.g.doubleclick.net",
        "connect.facebook.net", "pixel.facebook.com", "graph.facebook.com", "scorecardresearch.com", "hotjar.com", "mixpanel.com",
        "segment.io", "segment.com", "amplitude.com", "newrelic.com", "nr-data.net", "chartbeat.com", "chartbeat.net", "crazyegg.com",
        "mouseflow.com", "fullstory.com", "clarity.ms", "bat.bing.com", "analytics.tiktok.com", "ads.tiktok.com", "branch.io",
        "adjust.com", "appsflyer.com", "kochava.com", "omtrdc.net", "demdex.net", "everesttech.net", "bluekai.com", "krxd.net",
        "exelator.com", "rlcdn.com", "agkn.com", "tapad.com", "addthis.com", "sharethis.com", "yandex.ru/metrika", "mc.yandex.ru",
    )

    fun isBlocked(host: String?): Boolean {
        val h = host?.lowercase()?.trimEnd('.') ?: return false
        if (h in DOMAINS) return true
        var i = h.indexOf('.')
        while (i >= 0) {
            val parent = h.substring(i + 1)
            if (parent in DOMAINS) return true
            i = h.indexOf('.', i + 1)
        }
        return false
    }
}

/** Interpreta o que foi digitado na barra: endereço (sempre HTTPS) ou busca no DuckDuckGo. */
object UrlInput {
    private val HAS_SCHEME = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://")
    private val HOSTLIKE = Regex("^[^\\s/]+\\.[a-zA-Z]{2,}(:\\d+)?(/.*)?$")

    const val SEARCH = "https://duckduckgo.com/?q="

    fun resolve(input: String): String {
        val t = input.trim()
        if (t.isEmpty()) return ""
        if (t.startsWith("https://", true)) return t
        if (t.startsWith("http://", true)) return "https://" + t.substring(7)
        if (!HAS_SCHEME.containsMatchIn(t) && !t.contains(' ') && HOSTLIKE.matches(t)) return "https://$t"
        return SEARCH + URLEncoder.encode(t, "UTF-8")
    }

    /** Links http:// viram https:// (o Book não navega sem criptografia). */
    fun upgrade(url: String): String = if (url.startsWith("http://", true)) "https://" + url.substring(7) else url

    fun isWeb(url: String): Boolean = url.startsWith("https://", true) || url.startsWith("http://", true)

    fun hostOf(url: String): String? = runCatching { java.net.URI(url).host?.lowercase() }.getOrNull()
}
