package com.aixiaohuadb.config

import org.junit.Assert.assertFalse
import org.junit.Test

class SpeakerConfigDefaultTest {
    @Test
    fun `speaker gate defaults off so voice path is not blocked`() {
        assertFalse(AppConfig.DEFAULT.speaker.enabled)
        assertFalse(SpeakerConfig().enabled)
    }
}
