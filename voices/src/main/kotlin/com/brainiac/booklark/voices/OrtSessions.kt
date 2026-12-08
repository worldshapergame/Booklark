package com.brainiac.booklark.voices

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtException
import ai.onnxruntime.OrtLoggingLevel
import ai.onnxruntime.OrtSession
import ai.onnxruntime.OrtSession.SessionOptions.OptLevel

/**
 * Models opened with ONNX Runtime's full optimisations, at most [threads] threads each; [quiet] keeps its warnings out
 * of the log.
 *
 * Booklark's own ONNX Runtime has only the operators its models use, and the ones the full optimisations made of them
 * where that was checked. Should another processor's optimisations join nodes into one it lacks, the model is opened
 * again with only the basic optimisations, which make nothing new: a little slower, but read all the same.
 */
class OrtSessions(private val env: OrtEnvironment, threads: Int, quiet: Boolean = false) : AutoCloseable {
    private val full = options(threads, quiet, OptLevel.ALL_OPT)
    private val basic = options(threads, quiet, OptLevel.BASIC_OPT)

    fun open(path: String): OrtSession = fallingBack({ env.createSession(path, full) }) { env.createSession(path, basic) }

    override fun close() {
        full.close()
        basic.close()
    }

    companion object {
        private fun options(threads: Int, quiet: Boolean, level: OptLevel) = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads)
            setInterOpNumThreads(1)
            setOptimizationLevel(level)
            if (quiet) setSessionLogLevel(OrtLoggingLevel.ORT_LOGGING_LEVEL_ERROR)
        }

        /** [full]'s session, or [basic]'s when [full] made a node no kernel here runs. */
        internal fun <T> fallingBack(full: () -> T, basic: () -> T): T = try {
            full()
        } catch (e: OrtException) {
            if (e.code != OrtException.OrtErrorCode.ORT_NOT_IMPLEMENTED) throw e
            System.err.println("ONNX Runtime: ${e.message}; opening with the basic optimisations")
            basic()
        }
    }
}
