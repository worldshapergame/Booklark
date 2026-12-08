package com.brainiac.booklark.voices

import ai.onnxruntime.OrtException
import ai.onnxruntime.OrtException.OrtErrorCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.fail
import org.junit.Test

/** When a model is opened again with fewer optimisations. */
class OrtSessionsTest {
    @Test fun theFullOptimisationsAreTriedFirst() {
        var basic = 0
        assertEquals("full", OrtSessions.fallingBack({ "full" }) { basic++; "basic" })
        assertEquals(0, basic)
    }

    @Test fun aNodeWithNoKernelOpensTheModelAgainWithTheBasicOnes() {
        val made = OrtSessions.fallingBack({
            throw OrtException(OrtErrorCode.ORT_NOT_IMPLEMENTED, "Could not find an implementation for FusedConv(1) node")
        }) { "basic" }
        assertEquals("basic", made)
    }

    @Test fun otherFaultsAreNotHidden() {
        val broken = OrtException(OrtErrorCode.ORT_INVALID_PROTOBUF, "Load model failed")
        try {
            OrtSessions.fallingBack<String>({ throw broken }) { fail("a broken model isn't opened again"); "" }
            fail("the fault is passed on")
        } catch (e: OrtException) {
            assertSame(broken, e)
        }
    }
}
