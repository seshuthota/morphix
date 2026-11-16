package com.morphix.agent

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/**
 * The eval harness run against the scripted model. This proves the harness and the tool path; it
 * says nothing about how well a real model would do (see [LiveEvalTest]).
 */
class ScriptedEvalTest {
    @Test
    fun `every scripted case passes`() = runTest {
        val cases = EvalCases.all + EvalCases.scriptedOnly
        val report = AgentEval.run(cases, FakeCore(EvalCases.rows)) { ScriptedChatModel() }
        assertEquals(cases.size, report.passed, report.summary())
    }
}
