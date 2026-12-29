package dev.clydevibe.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ApiRequestSupportTest {
    @Test fun acceptsHttpAndHttpsUrls() {
        assertEquals("https", ApiRequestSupport.validateUrl("https://example.com/v1").protocol)
        assertEquals("http", ApiRequestSupport.validateUrl("http://127.0.0.1:8080/health").protocol)
        assertEquals("http", ApiRequestSupport.validateUrl("http://localhost:8080/health").protocol)
    }

    @Test fun rejectsUnsupportedOrAmbiguousUrls() {
        assertThrows(IllegalArgumentException::class.java) { ApiRequestSupport.validateUrl("ftp://example.com/file") }
        assertThrows(IllegalArgumentException::class.java) { ApiRequestSupport.validateUrl("http://api.example.com/v1") }
        assertThrows(IllegalArgumentException::class.java) { ApiRequestSupport.validateUrl("https:///missing-host") }
        assertThrows(IllegalArgumentException::class.java) { ApiRequestSupport.validateUrl("https://user:pass@example.com") }
        assertThrows(IllegalArgumentException::class.java) { ApiRequestSupport.validateUrl("not a url") }
    }

    @Test fun parsesHeadersAndIgnoresBlankLines() {
        assertEquals(
            listOf("Accept" to "application/json", "X-Trace" to "abc-123"),
            ApiRequestSupport.parseHeaders("Accept: application/json\n\nX-Trace: abc-123"),
        )
    }

    @Test fun rejectsMalformedAndInjectedHeaders() {
        assertThrows(IllegalArgumentException::class.java) { ApiRequestSupport.parseHeaders("MissingSeparator") }
        assertThrows(IllegalArgumentException::class.java) { ApiRequestSupport.parseHeaders("Bad Header: value") }
        assertThrows(IllegalArgumentException::class.java) { ApiRequestSupport.parseHeaders("X-Test: safe\r\nInjected: yes") }
    }

    @Test fun removesCredentialsFromSavedCollections() {
        val result = ApiRequestSupport.removeSensitiveHeaders(
            "Accept: application/json\nAuthorization: Bearer secret\nCookie: session=secret\nX-Api-Key: secret\nX-Trace: abc",
        )
        assertEquals("Accept: application/json\nX-Trace: abc", result)
    }
}
