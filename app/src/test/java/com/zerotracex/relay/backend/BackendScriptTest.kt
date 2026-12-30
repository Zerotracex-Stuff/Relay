package com.zerotracex.relay.backend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BackendScriptTest {
    private fun request(
        method: String = "GET",
        path: String = "/api/hello",
        query: Map<String, String> = emptyMap(),
        body: String = "",
    ) = BackendRequest(
        method = method,
        url = "http://demo.local$path",
        path = path,
        headers = mapOf("host" to "demo.local", "accept" to "application/json"),
        query = query,
        body = body,
    )

    private val noFetch = BackendFetcher { _, _, _, _ ->
        throw AssertionError("fetch should not be called")
    }

    @Test
    fun runsWorkerStyleHandlerWithSecretsAndJson() {
        val source = """
            export default {
              async fetch(request, env) {
                if (request.path === "/api/hello") {
                  return Response.json({
                    greeting: env.GREETING,
                    name: request.query.name,
                    method: request.method
                  });
                }
                return null;
              }
            }
        """.trimIndent()
        val response = BackendScript.execute(
            serverJs = source,
            request = request(query = mapOf("name" to "Ada")),
            secrets = mapOf("GREETING" to "hi"),
            timeoutMs = 2_000,
            fetcher = noFetch,
        )!!
        assertEquals(200, response.status)
        assertTrue(response.headers["Content-Type"].orEmpty().startsWith("application/json"))
        assertTrue(response.body.contains("\"greeting\":\"hi\""))
        assertTrue(response.body.contains("\"name\":\"Ada\""))
        assertTrue(response.body.contains("\"method\":\"GET\""))
    }

    @Test
    fun returnsNullSoStaticFilesCanBeServed() {
        val source = """
            export default {
              fetch(request) {
                if (request.path.startsWith("/api/")) return new Response("api");
                return null;
              }
            }
        """.trimIndent()
        val api = BackendScript.execute(source, request(path = "/api/x"), emptyMap(), 2_000, noFetch)!!
        assertEquals("api", api.body)
        assertNull(BackendScript.execute(source, request(path = "/index.html"), emptyMap(), 2_000, noFetch))
    }

    @Test
    fun handlesRequestBodyAndOutboundFetch() {
        var seenUrl = ""
        var seenHeader = ""
        val source = """
            export default {
              async fetch(request, env) {
                const body = await request.json();
                const res = await fetch("https://api.example.com/v1?q=" + body.q, {
                  method: "POST",
                  headers: { "Authorization": "Bearer " + env.TOKEN, "Content-Type": "application/json" },
                  body: JSON.stringify({ q: body.q })
                });
                const data = await res.json();
                return Response.json({ answer: data.answer, token: env.TOKEN }, { status: 201 });
              }
            }
        """.trimIndent()
        val fetcher = BackendFetcher { url, method, headers, body ->
            seenUrl = "$method $url $body"
            seenHeader = headers.entries.firstOrNull { it.key.equals("Authorization", ignoreCase = true) }?.value.orEmpty()
            FetchedResponse(200, mapOf("Content-Type" to "application/json"), """{"answer":"ok"}""")
        }
        val response = BackendScript.execute(
            serverJs = source,
            request = request(method = "POST", path = "/api/ask", body = """{"q":"relay"}"""),
            secrets = mapOf("TOKEN" to "secret-token"),
            timeoutMs = 2_000,
            fetcher = fetcher,
        )!!
        assertEquals(201, response.status)
        assertTrue(response.body.contains("\"answer\":\"ok\""))
        assertTrue(response.body.contains("\"token\":\"secret-token\""))
        assertTrue(seenUrl.contains("POST https://api.example.com/v1?q=relay"))
        assertEquals("Bearer secret-token", seenHeader)
    }

    @Test
    fun stopsRunawayLoopsAtTheTimeout() {
        val source = """
            export default {
              fetch() {
                while (true) {}
              }
            }
        """.trimIndent()
        assertThrows(BackendTimeoutException::class.java) {
            BackendScript.execute(source, request(), emptyMap(), timeoutMs = 120, fetcher = noFetch)
        }
    }

    @Test
    fun rejectsMissingExportAndJavaAccess() {
        assertThrows(BackendScriptException::class.java) {
            BackendScript.execute("const x = 1;", request(), emptyMap(), 2_000, noFetch)
        }
        val source = """
            export default {
              fetch() {
                return new java.io.File("/").getPath();
              }
            }
        """.trimIndent()
        assertThrows(BackendScriptException::class.java) {
            BackendScript.execute(source, request(), emptyMap(), 2_000, noFetch)
        }
    }

    @Test
    fun transformLeavesStringsAloneAndStripsSyntaxWords() {
        val source = """
            export default {
              async fetch(request) {
                const label = "async await export default";
                // await in a comment
                const value = await getValue();
                return label + value;
              }
            }
        """.trimIndent()
        val transformed = BackendScript.transformSource(source)
        assertTrue(transformed.contains("\"async await export default\""))
        assertTrue(transformed.contains("// await in a comment"))
        assertTrue(transformed.contains("var __relayDefault ="))
        assertTrue(!transformed.contains("async fetch"))
        assertTrue(!transformed.contains("await getValue"))
    }
}
