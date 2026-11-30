package com.pereiranord.book.core.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class GhAsset(
    val name: String,
    @SerialName("browser_download_url") val url: String,
    val size: Long = 0,
)

@Serializable
data class GhRelease(
    @SerialName("tag_name") val tag: String,
    val name: String? = null,
    val body: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GhAsset> = emptyList(),
)

/** Regras puras do verificador de atualização (testáveis sem Android). */
object UpdateLogic {
    /** Hosts dos quais o APK pode ser baixado (o GitHub redireciona para o CDN dele). */
    val ALLOWED_HOSTS = setOf(
        "api.github.com",
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "github-releases.githubusercontent.com",
    )

    fun isAllowedHost(host: String?): Boolean = host != null && host.lowercase() in ALLOWED_HOSTS

    /** "v0.3.1" → [0,3,1]. Ignora sufixos como "-debug". */
    fun parseVersion(v: String): List<Int>? {
        val core = v.trim().removePrefix("v").removePrefix("V").substringBefore('-').substringBefore('+')
        val parts = core.split('.').map { it.toIntOrNull() ?: return null }
        return if (parts.isEmpty()) null else parts
    }

    fun isNewer(remote: String, local: String): Boolean {
        val r = parseVersion(remote) ?: return false
        val l = parseVersion(local) ?: return false
        for (i in 0 until maxOf(r.size, l.size)) {
            val a = r.getOrElse(i) { 0 }; val b = l.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    fun pickApk(release: GhRelease): GhAsset? =
        release.assets.firstOrNull { it.name.endsWith(".apk", ignoreCase = true) }

    fun pickChecksumAsset(release: GhRelease, apk: GhAsset): GhAsset? =
        release.assets.firstOrNull { it.name.equals(apk.name + ".sha256", true) }
            ?: release.assets.firstOrNull { it.name.endsWith(".sha256", true) }

    private val HEX64 = Regex("\\b([a-fA-F0-9]{64})\\b")

    /** Extrai o primeiro hash SHA-256 (64 hex) de um texto (arquivo .sha256 ou notas da versão). */
    fun extractSha256(text: String?): String? {
        if (text == null) return null
        val labeled = Regex("SHA-?256[^a-fA-F0-9]*([a-fA-F0-9]{64})", RegexOption.IGNORE_CASE).find(text)
        return (labeled?.groupValues?.get(1) ?: HEX64.find(text)?.groupValues?.get(1))?.lowercase()
    }
}
