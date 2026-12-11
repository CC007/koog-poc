package com.github.cc007.tools.app

import ai.koog.agents.core.tools.ToolRegistry
import ai.koog.agents.core.tools.reflect.asTool
import java.net.InetAddress
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.Base64

private const val MAX_RESPONSE_BYTES = 1_000_000
private val httpClient: HttpClient = HttpClient.newBuilder()
  .connectTimeout(Duration.ofSeconds(10))
  .followRedirects(HttpClient.Redirect.NEVER)
  .build()

val webToolRegistry = ToolRegistry {
  tool(
    ::searchWeb.asTool(
      name = "search_web",
      description = "Search DuckDuckGo and return result titles, summaries, and links for a query."
    )
  )
  tool(
    ::fetchWebsite.asTool(
      name = "fetch_website",
      description = "Fetch the contents of a public website URL after checking it against URLhaus malware reports."
    )
  )
}

private fun searchWeb(query: String): String {
  require(query.isNotBlank()) { "Search query must not be blank." }
  val encodedQuery = URLEncoder.encode(query, StandardCharsets.UTF_8)
  val request = HttpRequest.newBuilder(
    URI.create("https://html.duckduckgo.com/html/?q=$encodedQuery")
  ).header("User-Agent", USER_AGENT)
    .timeout(Duration.ofSeconds(30))
    .GET()
    .build()
  val html = send(request).body().toString(StandardCharsets.UTF_8)
  val results = SEARCH_RESULT_PATTERN.findAll(html).map { match ->
    val link = decodeHtml(match.groups[1]?.value.orEmpty())
    val title = stripHtml(match.groups[2]?.value.orEmpty())
    val summary = stripHtml(match.groups[3]?.value.orEmpty())
    "Title: $title\nSummary: $summary\nLink: $link"
  }.take(MAX_SEARCH_RESULTS).toList()
  return results.ifEmpty { listOf("No DuckDuckGo results found.") }.joinToString("\n\n")
}

private fun fetchWebsite(url: String): String {
  val uri = validatePublicHttpUrl(url)
  requireNotMalicious(uri)

  val request = HttpRequest.newBuilder(uri)
    .header("User-Agent", USER_AGENT)
    .timeout(Duration.ofSeconds(30))
    .GET()
    .build()
  val response = send(request)
  val contentType = response.headers().firstValue("content-type")
    .orElse("application/octet-stream")
    .orEmpty()
  val content = if (contentType.startsWith("text/") ||
    contentType.contains("json") ||
    contentType.contains("xml")
  ) {
    response.body().toString(StandardCharsets.UTF_8)
  } else {
    Base64.getEncoder().encodeToString(response.body())
  }
  return "Content-Type: $contentType\n\n$content"
}

private fun requireNotMalicious(uri: URI) {
  val body = "url=${URLEncoder.encode(uri.toString(), StandardCharsets.UTF_8)}"
  val request = HttpRequest.newBuilder(URI.create("https://urlhaus-api.abuse.ch/v1/url/"))
    .header("Content-Type", "application/x-www-form-urlencoded")
    .header("User-Agent", USER_AGENT)
    .timeout(Duration.ofSeconds(15))
    .POST(HttpRequest.BodyPublishers.ofString(body))
    .build()
  val response = send(request).body().toString(StandardCharsets.UTF_8)
  require(!response.contains("\"query_status\":\"ok\"")) {
    "Refusing to fetch a URL reported as malicious by URLhaus."
  }
}

private fun validatePublicHttpUrl(url: String): URI {
  val uri = URI.create(url)
  require(uri.scheme.equals("http", ignoreCase = true) || uri.scheme.equals("https", ignoreCase = true)) {
    "Only HTTP and HTTPS URLs are supported."
  }
  val host = requireNotNull(uri.host) { "URL must include a host." }
  require(InetAddress.getAllByName(host).all(::isPublicAddress)) {
    "Refusing to fetch a non-public network address."
  }
  return uri
}

private fun isPublicAddress(address: InetAddress): Boolean =
  !address.isAnyLocalAddress &&
    !address.isLoopbackAddress &&
    !address.isLinkLocalAddress &&
    !address.isSiteLocalAddress &&
    !address.isMulticastAddress

private fun send(request: HttpRequest): HttpResponse<ByteArray> {
  val response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray())
  require(response.statusCode() in 200..299) {
    "Request failed with HTTP ${response.statusCode()}."
  }
  require(response.body().size <= MAX_RESPONSE_BYTES) {
    "Response exceeds the $MAX_RESPONSE_BYTES-byte limit."
  }
  return response
}

private fun stripHtml(value: String): String =
  decodeHtml(value.replace(HTML_TAG_PATTERN, " ").replace(WHITESPACE_PATTERN, " ").trim())

private fun decodeHtml(value: String): String =
  value.replace("&amp;", "&").replace("&quot;", "\"").replace("&#x27;", "'").replace("&#39;", "'")

private const val USER_AGENT = "koog-poc/1.0"
private const val MAX_SEARCH_RESULTS = 10
private val SEARCH_RESULT_PATTERN = Regex(
  """<a[^>]*class="result__a"[^>]*href="([^"]+)"[^>]*>(.*?)</a>.*?<a[^>]*class="result__snippet"[^>]*>(.*?)</a>""",
  setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
)
private val HTML_TAG_PATTERN = Regex("""<[^>]+>""")
private val WHITESPACE_PATTERN = Regex("""\s+""")
