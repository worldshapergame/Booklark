package com.worldshaper.bookworm

import com.worldshaper.bookworm.speech.EdgeToken
import org.junit.Assert.assertEquals
import org.junit.Test
import java.security.MessageDigest

/** The service's token, worked out as edge-tts 7.4.2 works it out (its values for these times). */
class EdgeTokenTest {
    @Test fun sameAsEdgeTts() {
        assertEquals("52BC7A17B50DFEC9-28C4394775C8751CD2F6859C030C06DB1489ACAB3B3A7651831FC26895177ED6", EdgeToken.at(0.0))
        assertEquals("2CD23A2CA0B2595A-F3C846C370E05F9CC83ACC5F995C5F5D87A4D0F14CE8936A0F902E64099E38A2", EdgeToken.at(1_700_000_000.0))
        assertEquals("B538F7BBB3CD8361-E46801D7149FAB338E06D8EE425515989069F4E177D2D6E7B0E7B586BD9F1D86", EdgeToken.at(1_765_000_123.5))
        assertEquals("6520191FED5F7A66-36BF6FECA68DDC10B0395D59BDE082C649CA5136C608D320AF9D7D1FAB073A9C", EdgeToken.at(1_796_000_000.0))
    }

    @Test fun theSameForFiveMinutes() {
        val t = 1_765_000_200.0 // 300 s into a five-minute stretch's boundary: the stretch starts at 1765000200
        assertEquals(EdgeToken.at(t), EdgeToken.at(t + 299.9))
        check(EdgeToken.at(t) != EdgeToken.at(t + 300.0))
    }

    @Test fun notPlainSha256() {
        val data = "13409473500000000006A5AA1D4EAFF4E9FB37E23D68491D6F4".toByteArray()
        check(!EdgeToken.sha256(data).contentEquals(MessageDigest.getInstance("SHA-256").digest(data)))
    }
}
