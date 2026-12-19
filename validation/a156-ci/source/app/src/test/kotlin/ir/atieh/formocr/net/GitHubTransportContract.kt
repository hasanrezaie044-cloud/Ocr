package ir.atieh.formocr.net

import ir.atieh.formocr.pipeline.training.ModelIndex
import ir.atieh.formocr.pipeline.training.ModelCategory
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CancellationException

/** Shared by JUnit and the host executable. All connections are in-memory fakes. */
object GitHubTransportContract {
    private class Fake(url: URL, val status: Int = 200, val location: String? = null,
        val payload: String = "payload", val failure: Throwable? = null) : HttpURLConnection(url) {
        val sent = LinkedHashMap<String, String>()
        val written = ByteArrayOutputStream()
        var disconnected = false
        override fun connect() {}
        override fun usingProxy() = false
        override fun disconnect() { disconnected = true }
        override fun setRequestProperty(key: String, value: String) { sent[key] = value }
        override fun getResponseCode(): Int { failure?.let { throw it };return status }
        override fun getHeaderField(name: String): String? = if(name.equals("Location",true)) location else null
        override fun getHeaderFields(): MutableMap<String, MutableList<String>> = mutableMapOf("X-Test" to mutableListOf("ok"))
        override fun getInputStream() = ByteArrayInputStream(payload.toByteArray())
        override fun getErrorStream() = ByteArrayInputStream("refused".toByteArray())
        override fun getOutputStream() = written
        fun header(name:String) = sent.entries.firstOrNull { it.key.equals(name,true) }?.value
    }

    fun run(root: File): Int {
        root.mkdirs();val dest = File(root,"download-test.bin")
        var checks = 0
        fun verify(value:Boolean) { check(value);checks++ }
        fun refused(block:()->Unit) {
            var caught=false
            try { block() } catch(e:SecurityException) { caught=true }
            verify(caught)
        }
        val headers=mapOf("Authorization" to "Bearer unit-test-only", "Cookie" to "unit=test", "Host" to "not-a-real-host")
        val allowed=listOf("https://api.github.com/repos/a/b", "https://github.com/a/b/m.zip",
            "https://objects.githubusercontent.com/a", "https://release-assets.githubusercontent.com/a?x=1%20x", "HTTPS://API.GITHUB.COM:443/repos/a/b")
        for(url in allowed) verify(GitHubUrlPolicy.validate(url).host.isNotEmpty())
        val bad=listOf("http://github.com/a", "https://github.com.example.invalid/a", "https://example.invalid/a",
            "https://user@github.com/a", "https://github.com:444/a", "https://127.0.0.1/a",
            "https://github.com./a", "https://github.com/a#fragment", "https://github.com/a\r\nX: y",
            "https://github.com\\@example.invalid/a", "//github.com/a", "file:///a", "https://%67ithub.com/a")
        for(url in bad) {
            var opens=0;dest.writeText("keep")
            refused { Http.downloadWithConnections(url,dest,headers) { opens++;error("transport must not be reached") } }
            verify(opens==0);verify(dest.readText()=="keep")
        }
        // The catalogue now uses the same real URL policy, not startsWith(https).
        for(url in allowed + bad) {
            val entry=ModelIndex.Entry(ModelCategory.TEXT,"unit","model.zip",url,
                "a".repeat(64),4,1,30,emptyMap(),null)
            verify(entry.problems().isEmpty() == (url in allowed))
        }
        // Normal API call: credentials remain on the requested GitHub API origin.
        lateinit var ordinary:Fake
        val response=Http.requestWithConnections("GET","https://api.github.com/repos/a/b",headers) {
            Fake(it,payload="{}").also { f -> ordinary=f }
        }
        verify(response.ok && response.body=="{}")
        verify(ordinary.header("Authorization")==headers["Authorization"])
        verify(ordinary.header("Host")==null && !ordinary.instanceFollowRedirects)
        verify(ordinary.disconnected)
        // Every cross-host read redirect drops credentials and never restores them.
        val chain=ArrayList<Fake>()
        val result=Http.downloadWithConnections("https://api.github.com/releases/assets/1",dest,headers) { url ->
            val f=when(chain.size) {
                0 -> Fake(url,302,"https://github.com/a/b/releases/download/v/a.zip")
                1 -> Fake(url,307,"https://release-assets.githubusercontent.com/a.zip?signature=unit")
                else -> Fake(url,payload="asset")
            };chain.add(f);f
        }
        verify(result.ok && dest.readText()=="asset" && chain.size==3)
        verify(chain[0].header("Authorization")!=null)
        verify(chain.drop(1).all { it.header("Authorization")==null && it.header("Cookie")==null })
        verify(chain.all { it.disconnected && !it.instanceFollowRedirects })
        // Relative same-host read redirects retain credentials.
        val same=ArrayList<Fake>()
        Http.requestWithConnections("GET","https://api.github.com/old",headers) { url ->
            Fake(url,if(same.isEmpty()) 301 else 200,if(same.isEmpty()) "/new" else null).also { same.add(it) }
        }
        verify(same.size==2 && same[1].url.path=="/new")
        verify(same.all { it.header("Authorization")!=null && it.requestMethod=="GET" && it.disconnected })
        for(location in listOf("https://example.invalid/asset", "http://github.com/asset", "//example.invalid/a", "https://github.com:444/a")) {
            val opened=ArrayList<Fake>();dest.writeText("keep")
            refused { Http.downloadWithConnections("https://github.com/a",dest,headers) { Fake(it,302,location).also { f -> opened.add(f) } } }
            verify(opened.size==1 && opened[0].disconnected)
            verify(dest.readText()=="keep")
        }
        // API response redirects cannot turn into asset downloads.
        val apiRedirects=ArrayList<Fake>()
        refused { Http.requestWithConnections("GET","https://api.github.com/a",headers) {
            Fake(it,302,"https://github.com/a").also { f -> apiRedirects.add(f) }
        } }
        verify(apiRedirects.size==1 && apiRedirects[0].disconnected)
        // A redirect must never replay upload/dispatch bytes or change PUT into GET.
        val writes=ArrayList<Fake>()
        refused { Http.requestWithConnections("PUT","https://api.github.com/a",headers,"body".toByteArray(),"application/json") {
            Fake(it,307,"https://api.github.com/b").also { f -> writes.add(f) }
        } }
        verify(writes.size==1 && writes[0].written.toString("UTF-8")=="body" && writes[0].disconnected)
        // Bounded redirect loop, each connection closed before the next hop.
        val loop=ArrayList<Fake>()
        refused { Http.downloadWithConnections("https://github.com/a",dest) {
            Fake(it,302,"/a").also { f -> loop.add(f) }
        } }
        verify(loop.size==GitHubUrlPolicy.MAX_REDIRECTS+1 && loop.all { it.disconnected })
        var firstAsset:Fake?=null
        Http.downloadWithConnections("https://objects.githubusercontent.com/a",dest,headers) {
            Fake(it).also { f -> firstAsset=f }
        }
        verify(firstAsset!!.header("Authorization")==null && firstAsset!!.header("Cookie")==null)
        verify(firstAsset!!.header("Host")==null)
        val back=ArrayList<Fake>()
        Http.downloadWithConnections("https://api.github.com/a",dest,headers) { url ->
            val f=when(back.size) {
                0 -> Fake(url,302,"https://objects.githubusercontent.com/a")
                1 -> Fake(url,302,"https://api.github.com/back")
                else -> Fake(url)
            };back.add(f);f
        }
        verify(back.size==3 && back[2].header("Authorization")==null)
        lateinit var missing:Fake
        refused { Http.downloadWithConnections("https://github.com/a",dest) { Fake(it,302).also { f -> missing=f } } }
        verify(missing.disconnected)
        for(failure in listOf(IOException("unit-test I/O"), CancellationException("unit-test cancel"))) {
            lateinit var failed:Fake;var caught=false
            try { Http.downloadWithConnections("https://github.com/a",dest) { Fake(it,failure=failure).also { f -> failed=f } } }
            catch(t:Throwable) { caught=t===failure }
            verify(caught && failed.disconnected)
        }
        // Existing response/error semantics and retry classification remain intact.
        lateinit var denied:Fake;dest.writeText("keep")
        val refusedResponse=Http.downloadWithConnections("https://github.com/a",dest) { Fake(it,404).also { f -> denied=f } }
        verify(refusedResponse.code==404 && refusedResponse.body=="refused" && denied.disconnected)
        verify(dest.readText()=="keep")
        verify(Retry().retryable(Http.Response(429,"")) && !Retry().retryable(Http.Response(401,"")))
        dest.delete()
        return checks
    }
}
