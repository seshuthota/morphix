package com.morphix.agent

import java.util.Collections
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/**
 * The eval harness run against the scripted model. This proves the harness and the tool path; it
 * says nothing about how well a real model would do (see [LiveEvalTest]). Cases the keyword
 * stand-in has no rule for are left to the live eval.
 */
class ScriptedEvalTest {
    @Test
    fun `every scripted case passes`() = runTest {
        val cases = EvalCases.all.filter { it.scripted } + EvalCases.scriptedOnly
        val report = AgentEval.run(cases, FakeCore(EvalCases.rows)) { ScriptedChatModel() }
        assertEquals(cases.size, report.passed, report.summary())
    }

    @Test
    fun `the parallel runner runs every case once and keeps the order`() = runTest {
        val cases = EvalCases.all.filter { it.scripted }.take(6)
        val seen = Collections.synchronizedSet(mutableSetOf<String>())
        val report = AgentEval.runParallel(
            cases = cases,
            core = { FakeCore(EvalCases.rows) },
            models = listOf({ ScriptedChatModel() }, { ScriptedChatModel() }),
            onResult = { seen += it.case.name },
        )
        assertEquals(cases.map { it.name }, report.results.map { it.case.name })
        assertEquals(cases.map { it.name }.toSet(), seen)
        assertEquals(cases.size, report.passed, report.summary())
    }
}
