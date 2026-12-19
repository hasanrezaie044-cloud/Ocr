package ir.atieh.formocr.net

import java.net.URI
import java.util.Locale

/** Code-enforced destinations: Android network-security-config is not a host firewall. */
internal object GitHubUrlPolicy {
    const val MAX_REDIRECTS = 5
    private val hosts = setOf("api.github.com", "github.com", "objects.githubusercontent.com",
        "release-assets.githubusercontent.com")
    private val accountHosts = setOf("api.github.com", "github.com")
    private val sensitive = setOf("authorization", "cookie", "cookie2", "proxy-authorization")

    fun validate(raw: String, apiOnly: Boolean = false): URI {
        fun reject(): Nothing = throw SecurityException("GitHub HTTPS destination refused")
        if (raw.any { it <= ' ' || it == '\\' || it == '\u007f' }) reject()
        val uri = try { URI(raw) } catch (e: java.net.URISyntaxException) { reject() }
        val host = uri.host?.lowercase(Locale.ROOT) ?: reject()
        if (!uri.scheme.equals("https", ignoreCase = true) || uri.rawUserInfo != null ||
            uri.rawFragment != null || uri.port !in setOf(-1, 443) || host !in hosts ||
            (apiOnly && host != "api.github.com")) reject()
        return uri
    }

    fun initialHeaders(url: URI, headers: Map<String, String>): Map<String, String> =
        headers.filterKeys { key ->
            val name = key.lowercase(Locale.ROOT)
            name != "host" && name != "proxy-authorization" &&
                (url.host.lowercase(Locale.ROOT) in accountHosts || name !in sensitive)
        }

    fun redirectedHeaders(from: URI, to: URI, headers: Map<String, String>): Map<String, String> =
        if (from.host.equals(to.host, ignoreCase = true)) initialHeaders(to, headers)
        else initialHeaders(to, headers.filterKeys { it.lowercase(Locale.ROOT) !in sensitive })

    fun redirect(from: URI, location: String?, method: String, followed: Int, apiOnly: Boolean): URI {
        if (method !in setOf("GET", "HEAD")) throw SecurityException("Redirect of a modifying request refused")
        if (followed >= MAX_REDIRECTS) throw SecurityException("GitHub redirect limit exceeded")
        if (location.isNullOrEmpty()) throw SecurityException("Missing GitHub redirect destination")
        // Resolve relative paths without network access; every hop is revalidated.
        if (location.any { it <= ' ' || it == '\\' || it == '\u007f' }) throw SecurityException("Invalid GitHub redirect")
        val next = try { from.resolve(URI(location)) }
            catch (e: java.net.URISyntaxException) { throw SecurityException("Invalid GitHub redirect") }
        return validate(next.toString(), apiOnly)
    }
}
