package com.zerotracex.relay.backend

import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import java.util.function.UnaryOperator
import org.mozilla.javascript.BaseFunction
import org.mozilla.javascript.ClassShutter
import org.mozilla.javascript.Context
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.RhinoException
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.Undefined

data class BackendRequest(
    val method: String,
    val url: String,
    val path: String,
    val headers: Map<String, String>,
    val query: Map<String, String>,
    val body: String,
)

data class BackendResponse(
    val status: Int,
    val headers: Map<String, String>,
    val body: String,
)

data class FetchedResponse(
    val status: Int,
    val headers: Map<String, String>,
    val body: String,
)

fun interface BackendFetcher {
    fun fetch(url: String, method: String, headers: Map<String, String>, body: String?): FetchedResponse
}

class BackendTimeoutException : Exception("Backend timed out")

class BackendScriptException(message: String) : Exception(message)

/**
 * Small JavaScript backend runner. It executes a stripped-down synchronous
 * subset of the Worker-style `server.js` API on Rhino, without Android or Java
 * access. `async`/`await` are accepted for Worker-style source and run
 * synchronously because outbound fetch calls are synchronous here.
 */
object BackendScript {
    const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
    private const val MAX_HEADERS = 32
    private const val MAX_HEADER_VALUE = 2048
    private val HEADER_NAME = Regex("^[A-Za-z0-9!#$%&'*+.^_`|~-]{1,64}$")

    /** Returns null when the handler returned nothing, so Relay can serve a static file instead. */
    fun execute(
        serverJs: String,
        request: BackendRequest,
        secrets: Map<String, String>,
        timeoutMs: Long = 3000L,
        fetcher: BackendFetcher,
    ): BackendResponse? {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        val factory = DeadlineContextFactory(deadline)
        val cx = factory.enterContext()
        try {
            cx.setLanguageVersion(Context.VERSION_ES6)
            cx.setJavaToJSONConverter(UnaryOperator { value -> value })
            val scope = cx.initSafeStandardObjects()
            val http = object : BaseFunction() {
                override fun call(
                    cx: Context,
                    scope: Scriptable,
                    thisObj: Scriptable?,
                    args: Array<Any>,
                ): Any {
                    if (System.nanoTime() > deadline) throw BackendTimeoutException()
                    val url = Context.toString(args.getOrNull(0) ?: "")
                    val method = Context.toString(args.getOrNull(1) ?: "GET").uppercase(Locale.US)
                    val headerText = Context.toString(args.getOrNull(2) ?: "")
                    val rawBody = args.getOrNull(3)
                    val body = if (rawBody == null || rawBody === Undefined.instance) null else Context.toString(rawBody)
                    return try {
                        val result = fetcher.fetch(url, method, parseEncodedMap(headerText), body)
                        if (System.nanoTime() > deadline) throw BackendTimeoutException()
                        encodeResult(result.status, result.headers, result.body)
                    } catch (timeout: BackendTimeoutException) {
                        throw timeout
                    } catch (error: Exception) {
                        val message = (error.message ?: "Request failed").take(200)
                        encodeResult(0, emptyMap(), message)
                    }
                }
            }
            ScriptableObject.putProperty(scope, "__relayHttp", http)
            cx.evaluateString(scope, PRELUDE, "relay-prelude.js", 1, null)
            cx.evaluateString(scope, transformSource(serverJs), "server.js", 1, null)

            val requestJson = buildRequestJson(request)
            val secretsJson = buildJsonObject(secrets)
            val wrapper = """
                (function () {
                  var handler = (typeof __relayDefault !== "undefined") ? __relayDefault : null;
                  if (!handler && typeof module !== "undefined" && module.exports) handler = module.exports;
                  var fn = null;
                  if (typeof handler === "function") fn = handler;
                  else if (handler && typeof handler.fetch === "function") fn = handler.fetch;
                  else if (typeof handle === "function") fn = handle;
                  if (!fn) throw new Error("server.js must export default { fetch(request, env) { ... } }");
                  var request = JSON.parse(${jsString(requestJson)});
                  request.text = function () { return request.body || ""; };
                  request.json = function () { return JSON.parse(request.body || "null"); };
                  var env = JSON.parse(${jsString(secretsJson)});
                  var result = fn.call(handler, request, env);
                  if (result === undefined || result === null) return "";
                  if (result && typeof result.then === "function" && !result.__relayResponse) {
                    throw new Error("Use synchronous fetch calls inside server.js");
                  }
                  if (typeof result === "string") {
                    return __encodeResponse(200, { "Content-Type": "text/plain; charset=utf-8" }, result);
                  }
                  if (typeof result === "object") {
                    var body = result._body !== undefined ? result._body : (result.body !== undefined ? result.body : "");
                    if (typeof body !== "string") body = JSON.stringify(body);
                    var status = Number(result.status);
                    if (!(status >= 200 && status <= 599)) status = 200;
                    return __encodeResponse(status, result.headers || {}, body);
                  }
                  return __encodeResponse(200, { "Content-Type": "text/plain; charset=utf-8" }, String(result));
                })()
            """.trimIndent()
            val encoded = Context.toString(cx.evaluateString(scope, wrapper, "relay-runner.js", 1, null))
            if (encoded.isEmpty()) return null
            return decodeResult(encoded)
        } catch (timeout: BackendTimeoutException) {
            throw BackendTimeoutException()
        } catch (error: AssertionError) {
            // Rhino asserts stack cleanup when an instruction observer aborts a call;
            // keep timeouts working when the JVM runs with assertions enabled.
            if (factory.timedOut || System.nanoTime() > deadline) throw BackendTimeoutException()
            throw error
        } catch (error: RhinoException) {
            if (factory.timedOut || System.nanoTime() > deadline) throw BackendTimeoutException()
            val message = error.details()?.take(180)?.replace(Regex("[\\r\\n]+"), " ") ?: "Backend script error"
            throw BackendScriptException(message)
        } catch (error: Exception) {
            if (factory.timedOut || System.nanoTime() > deadline) throw BackendTimeoutException()
            throw BackendScriptException("Backend script error")
        } finally {
            Context.exit()
        }
    }

    /** Converts modern Worker-style source into syntax Rhino can run synchronously. */
    fun transformSource(source: String): String {
        val out = StringBuilder(source.length + 32)
        var i = 0
        var lastSignificant = '\u0000'
        while (i < source.length) {
            val ch = source[i]
            if (ch == '/' && i + 1 < source.length && source[i + 1] == '/') {
                val end = source.indexOf('\n', i).let { if (it < 0) source.length else it }
                out.append(source, i, end)
                i = end
                continue
            }
            if (ch == '/' && i + 1 < source.length && source[i + 1] == '*') {
                val end = source.indexOf("*/", i + 2).let { if (it < 0) source.length else it + 2 }
                out.append(source, i, end)
                i = end
                continue
            }
            if (ch == '\'' || ch == '"' || ch == '`') {
                val end = if (ch == '`') skipTemplate(source, i) else skipString(source, i, ch)
                out.append(source, i, end)
                i = end
                lastSignificant = 'a'
                continue
            }
            if (ch == '/' && looksLikeRegexStart(lastSignificant)) {
                val end = skipRegex(source, i)
                if (end > i + 1) {
                    out.append(source, i, end)
                    i = end
                    lastSignificant = 'a'
                    continue
                }
            }
            if (isIdentStart(ch)) {
                var j = i + 1
                while (j < source.length && isIdentPart(source[j])) j++
                val word = source.substring(i, j)
                if (word == "export") {
                    val next = skipWhitespace(source, j)
                    if (source.startsWith("default", next) && (next + 7 >= source.length || !isIdentPart(source[next + 7]))) {
                        out.append("var __relayDefault = ")
                        i = next + 7
                        lastSignificant = '='
                        continue
                    }
                }
                if (word == "async") {
                    val next = skipWhitespace(source, j)
                    val nextChar = source.getOrNull(next)
                    if (nextChar == '(' || (nextChar != null && isIdentStart(nextChar))) {
                        out.append(' ')
                        i = next
                        continue
                    }
                }
                if (word == "await" && lastSignificant != '.') {
                    out.append(' ')
                    i = j
                    continue
                }
                out.append(word)
                i = j
                lastSignificant = 'a'
                continue
            }
            if (!ch.isWhitespace()) lastSignificant = ch
            out.append(ch)
            i++
        }
        return out.toString()
    }

    private fun looksLikeRegexStart(prev: Char): Boolean = when (prev) {
        '\u0000', '(', '=', ':', ',', '!', '&', '|', '?', '{', '}', ';', '[', '+', '-', '*', '%', '<', '>' -> true
        else -> prev == '\n'
    }

    private fun skipRegex(source: String, start: Int): Int {
        var i = start + 1
        var inClass = false
        while (i < source.length) {
            val ch = source[i]
            if (ch == '\\') {
                i += 2
                continue
            }
            if (ch == '[') {
                inClass = true
            } else if (ch == ']') {
                inClass = false
            } else if (ch == '/' && !inClass) {
                i++
                while (i < source.length && isIdentPart(source[i])) i++
                return i
            } else if (ch == '\n') {
                return start
            }
            i++
        }
        return start
    }

    private fun skipTemplate(source: String, start: Int): Int {
        var i = start + 1
        while (i < source.length) {
            val ch = source[i]
            if (ch == '\\') {
                i += 2
                continue
            }
            if (ch == '`') return i + 1
            if (ch == '$' && i + 1 < source.length && source[i + 1] == '{') {
                i = skipTemplateExpression(source, i + 2)
                continue
            }
            i++
        }
        return source.length
    }

    private fun skipTemplateExpression(source: String, start: Int): Int {
        var i = start
        var depth = 1
        while (i < source.length && depth > 0) {
            val ch = source[i]
            if (ch == '\'' || ch == '"') {
                i = skipString(source, i, ch)
                continue
            }
            if (ch == '`') {
                i = skipTemplate(source, i)
                continue
            }
            if (ch == '/' && i + 1 < source.length && source[i + 1] == '/') {
                i = source.indexOf('\n', i).let { if (it < 0) source.length else it }
                continue
            }
            if (ch == '/' && i + 1 < source.length && source[i + 1] == '*') {
                i = source.indexOf("*/", i + 2).let { if (it < 0) source.length else it + 2 }
                continue
            }
            when (ch) {
                '{' -> depth++
                '}' -> depth--
            }
            i++
        }
        return i
    }

    private fun skipString(source: String, start: Int, quote: Char): Int {
        var i = start + 1
        while (i < source.length) {
            val ch = source[i]
            if (ch == '\\') {
                i += 2
                continue
            }
            if (ch == quote) return i + 1
            if (ch == '\n') return i
            i++
        }
        return source.length
    }

    private fun skipWhitespace(source: String, from: Int): Int {
        var i = from
        while (i < source.length && source[i].isWhitespace()) i++
        return i
    }

    private fun isIdentStart(ch: Char): Boolean = ch == '_' || ch == '$' || ch.isLetter()
    private fun isIdentPart(ch: Char): Boolean = isIdentStart(ch) || ch.isDigit()

    private fun buildRequestJson(request: BackendRequest): String {
        val headers = request.headers.entries.joinToString(",") { (key, value) ->
            "${jsString(key.lowercase(Locale.US))}:${jsString(value)}"
        }
        val query = request.query.entries.joinToString(",") { (key, value) ->
            "${jsString(key)}:${jsString(value)}"
        }
        return """{"method":${jsString(request.method.uppercase(Locale.US))},"url":${jsString(request.url)},"path":${jsString(request.path)},"headers":{$headers},"query":{$query},"body":${jsString(request.body)}}"""
    }

    private fun buildJsonObject(values: Map<String, String>): String =
        values.entries.joinToString(prefix = "{", postfix = "}") { (key, value) ->
            "${jsString(key)}:${jsString(value)}"
        }

    fun jsString(value: String): String {
        val out = StringBuilder(value.length + 2)
        out.append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> out.append("\\\\")
                '"' -> out.append("\\\"")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                '\u2028' -> out.append("\\u2028")
                '\u2029' -> out.append("\\u2029")
                else -> if (ch.code < 0x20) {
                    out.append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    out.append(ch)
                }
            }
        }
        out.append('"')
        return out.toString()
    }

    private fun parseEncodedMap(encoded: String): Map<String, String> {
        if (encoded.isBlank()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        encoded.split('&').forEach { pair ->
            val eq = pair.indexOf('=')
            if (eq > 0) {
                val key = URLDecoder.decode(pair.substring(0, eq), "UTF-8")
                val value = URLDecoder.decode(pair.substring(eq + 1), "UTF-8")
                result[key] = value
            }
        }
        return result
    }

    private fun encodeResult(status: Int, headers: Map<String, String>, body: String): String {
        val headerLine = headers.entries.joinToString("&") { (key, value) ->
            "${percentEncode(key)}=${percentEncode(value)}"
        }
        return "$status\n$headerLine\n$body"
    }

    private fun decodeResult(encoded: String): BackendResponse {
        val first = encoded.indexOf('\n')
        if (first < 0) throw BackendScriptException("Backend returned an invalid response")
        val second = encoded.indexOf('\n', first + 1)
        if (second < 0) throw BackendScriptException("Backend returned an invalid response")
        val status = encoded.substring(0, first).trim().toIntOrNull()?.coerceIn(200, 599) ?: 200
        val headersText = encoded.substring(first + 1, second)
        val body = encoded.substring(second + 1)
        if (body.toByteArray(Charsets.UTF_8).size > MAX_RESPONSE_BYTES) {
            throw BackendScriptException("Backend response is too large")
        }
        val headers = LinkedHashMap<String, String>()
        if (headersText.isNotBlank()) {
            headersText.split('&').forEach { pair ->
                val eq = pair.indexOf('=')
                if (eq > 0 && headers.size < MAX_HEADERS) {
                    val key = URLDecoder.decode(pair.substring(0, eq), "UTF-8")
                    val value = URLDecoder.decode(pair.substring(eq + 1), "UTF-8").replace("\r", "").replace("\n", "")
                    if (HEADER_NAME.matches(key) && value.length <= MAX_HEADER_VALUE) {
                        headers[key] = value
                    }
                }
            }
        }
        return BackendResponse(status, headers, body)
    }

    private fun percentEncode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private class DeadlineContextFactory(private val deadline: Long) : ContextFactory() {
        @Volatile var timedOut: Boolean = false

        override fun makeContext(): Context {
            val cx = super.makeContext()
            cx.setLanguageVersion(Context.VERSION_ES6)
            cx.setOptimizationLevel(-1)
            cx.setMaximumInterpreterStackDepth(64)
            cx.setInstructionObserverThreshold(10_000)
            cx.setClassShutter(ClassShutter { false })
            return cx
        }

        override fun observeInstructionCount(cx: Context, instructionCount: Int) {
            if (System.nanoTime() > deadline) {
                timedOut = true
                throw BackendTimeoutException()
            }
        }
    }

    private val PRELUDE = """
        function __pctDecode(value) {
          try { return decodeURIComponent(String(value).replace(/\+/g, "%20")); }
          catch (e) { return String(value); }
        }
        function __encHeaders(headers) {
          var parts = [];
          if (headers) {
            for (var k in headers) {
              if (Object.prototype.hasOwnProperty.call(headers, k)) {
                parts.push(encodeURIComponent(String(k).toLowerCase()) + "=" + encodeURIComponent(String(headers[k])));
              }
            }
          }
          return parts.join("&");
        }
        function __decodeRaw(raw) {
          var first = raw.indexOf("\n");
          var second = raw.indexOf("\n", first + 1);
          if (first < 0 || second < 0) return { status: 0, headers: {}, body: "Bad gateway response" };
          var status = Number(raw.substring(0, first));
          var headerText = raw.substring(first + 1, second);
          var body = raw.substring(second + 1);
          var headers = {};
          if (headerText) {
            var pairs = headerText.split("&");
            for (var i = 0; i < pairs.length; i++) {
              var eq = pairs[i].indexOf("=");
              if (eq > 0) headers[decodeURIComponent(pairs[i].substring(0, eq))] = decodeURIComponent(pairs[i].substring(eq + 1));
            }
          }
          return { status: status, headers: headers, body: body };
        }
        function __encodeResponse(status, headers, body) {
          var parts = [];
          if (headers) {
            for (var k in headers) {
              if (Object.prototype.hasOwnProperty.call(headers, k)) {
                parts.push(encodeURIComponent(String(k)) + "=" + encodeURIComponent(String(headers[k])));
              }
            }
          }
          return String(status) + "\n" + parts.join("&") + "\n" + String(body == null ? "" : body);
        }
        function Response(body, init) {
          init = init || {};
          this.status = init.status == null ? 200 : Number(init.status);
          this.headers = init.headers || {};
          this._body = body == null ? "" : String(body);
          this.ok = this.status >= 200 && this.status < 300;
          this.__relayResponse = true;
        }
        Response.prototype.text = function () { return this._body; };
        Response.prototype.json = function () { return JSON.parse(this._body); };
        Response.prototype.then = function (onFulfilled, onRejected) {
          try {
            return typeof onFulfilled === "function" ? onFulfilled(this) : this;
          } catch (e) {
            if (typeof onRejected === "function") return onRejected(e);
            throw e;
          }
        };
        Response.prototype.catch = function (onRejected) { return this.then(null, onRejected); };
        Response.json = function (data, init) {
          init = init || {};
          var headers = {};
          if (init.headers) for (var k in init.headers) headers[k] = init.headers[k];
          headers["Content-Type"] = "application/json; charset=utf-8";
          return new Response(JSON.stringify(data), { status: init.status == null ? 200 : init.status, headers: headers });
        };
        function fetch(url, options) {
          options = options || {};
          var method = options.method ? String(options.method).toUpperCase() : "GET";
          var headers = options.headers || {};
          var body = (options.body === undefined || options.body === null) ? null : String(options.body);
          var raw = String(__relayHttp(String(url), method, __encHeaders(headers), body));
          var parsed = __decodeRaw(raw);
          if (parsed.status <= 0) throw new Error(parsed.body || "Request failed");
          return new Response(parsed.body, { status: parsed.status, headers: parsed.headers });
        }
        function URLSearchParams(input) {
          this._pairs = [];
          if (typeof input === "string") {
            var s = input.charAt(0) === "?" ? input.substring(1) : input;
            if (s) {
              var parts = s.split("&");
              for (var i = 0; i < parts.length; i++) {
                var eq = parts[i].indexOf("=");
                var k = __pctDecode(eq >= 0 ? parts[i].substring(0, eq) : parts[i]);
                var v = __pctDecode(eq >= 0 ? parts[i].substring(eq + 1) : "");
                this._pairs.push([k, v]);
              }
            }
          } else if (input) {
            for (var key in input) {
              if (Object.prototype.hasOwnProperty.call(input, key)) this._pairs.push([String(key), String(input[key])]);
            }
          }
        }
        URLSearchParams.prototype.get = function (name) {
          for (var i = 0; i < this._pairs.length; i++) if (this._pairs[i][0] === String(name)) return this._pairs[i][1];
          return null;
        };
        URLSearchParams.prototype.getAll = function (name) {
          var result = [];
          for (var i = 0; i < this._pairs.length; i++) if (this._pairs[i][0] === String(name)) result.push(this._pairs[i][1]);
          return result;
        };
        URLSearchParams.prototype.has = function (name) { return this.get(name) !== null; };
        URLSearchParams.prototype.append = function (name, value) { this._pairs.push([String(name), String(value)]); };
        URLSearchParams.prototype.set = function (name, value) {
          var first = true;
          var next = [];
          for (var i = 0; i < this._pairs.length; i++) {
            if (this._pairs[i][0] === String(name)) {
              if (first) { next.push([String(name), String(value)]); first = false; }
            } else next.push(this._pairs[i]);
          }
          if (first) next.push([String(name), String(value)]);
          this._pairs = next;
        };
        URLSearchParams.prototype.toString = function () {
          var parts = [];
          for (var i = 0; i < this._pairs.length; i++) {
            parts.push(encodeURIComponent(this._pairs[i][0]) + "=" + encodeURIComponent(this._pairs[i][1]));
          }
          return parts.join("&");
        };
        function URL(input, base) {
          var s = String(input);
          if (base && s.indexOf("://") < 0) {
            var b = new URL(base);
            if (s.charAt(0) === "/") s = b.protocol + "//" + b.host + s;
            else {
              var dir = b.pathname.substring(0, b.pathname.lastIndexOf("/") + 1);
              s = b.protocol + "//" + b.host + dir + s;
            }
          }
          this.href = s;
          var hash = s.indexOf("#");
          var noHash = hash >= 0 ? s.substring(0, hash) : s;
          var q = noHash.indexOf("?");
          var beforeQuery = q >= 0 ? noHash.substring(0, q) : noHash;
          this.search = q >= 0 ? noHash.substring(q) : "";
          this.hash = hash >= 0 ? s.substring(hash) : "";
          var scheme = beforeQuery.indexOf("://");
          if (scheme >= 0) {
            this.protocol = beforeQuery.substring(0, scheme + 1);
            var rest = beforeQuery.substring(scheme + 3);
            var slash = rest.indexOf("/");
            this.host = slash >= 0 ? rest.substring(0, slash) : rest;
            this.hostname = this.host.replace(/:[0-9]+$/, "");
            this.pathname = slash >= 0 ? rest.substring(slash) : "/";
            this.origin = this.protocol + "//" + this.host;
          } else {
            this.protocol = "";
            this.host = "";
            this.hostname = "";
            this.pathname = beforeQuery;
            this.origin = "";
          }
          this.searchParams = new URLSearchParams(this.search);
        }
        URL.prototype.toString = function () { return this.href; };
        URL.prototype.valueOf = function () { return this.href; };
        var console = { log: function () {}, info: function () {}, warn: function () {}, error: function () {} };
    """.trimIndent()
}
