package com.aixiaohuadb.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WebDavClientTest {

    @Test
    fun `remote url quotes file name`() {
        val client = WebDavClient(
            WebDavConfig(url = "https://dav.example.com/voice-control/", remoteName = "backup latest.json"),
        )
        assertEquals(
            "https://dav.example.com/voice-control/backup%20latest.json",
            client.remoteUrl("backup latest.json"),
        )
    }

    @Test
    fun `timestamp placeholder is resolved`() {
        val client = WebDavClient(WebDavConfig(url = "https://dav.example.com/dav/"))
        val name = client.resolvedName("backup-{timestamp}.json")
        assertTrue(name.startsWith("backup-"))
        assertTrue(name.endsWith("Z.json"))
        assertTrue(name.none { it == '{' || it == '}' })
    }

    @Test
    fun `invalid url is rejected`() {
        val error = runCatching {
            WebDavClient(WebDavConfig(url = "ftp://dav.example.com/dav/"))
        }.exceptionOrNull()
        assertTrue(error is WebDavException)
        assertTrue(error!!.message!!.contains("http"))
    }
}
