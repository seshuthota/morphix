package com.morphix.agent

import com.morphix.runtime.definition.ExperienceValidator
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

/**
 * Guards the shape of the request suite: about twenty cases per demo family, unique names (the live
 * eval filters by name), valid start definitions, and no change case that a no-op would already pass.
 */
class EvalSuiteTest {

    @Test
    fun `the suite has about twenty cases per demo family`() {
        assertTrue(EvalCases.all.size >= 60, "the suite has only ${EvalCases.all.size} cases")
        DemoFamily.entries.forEach { family ->
            val count = EvalCases.all.count { it.family == family }
            // Layout grew with the P8 search and channel cases and the P10 multi-part cases.
            assertTrue(count in 18..45, "${family.label} has $count cases")
        }
    }

    @Test
    fun `case names are unique`() {
        val duplicates = EvalCases.all.groupingBy { it.name }.eachCount().filterValues { it > 1 }.keys
        assertEquals(emptySet(), duplicates)
    }

    @Test
    fun `every family covers ambiguous and impossible requests`() {
        DemoFamily.entries.forEach { family ->
            val noChange = EvalCases.all.count { it.family == family && it.expect is Expectation.NoChange }
            assertTrue(noChange >= 2, "${family.label} has $noChange no-change cases")
        }
    }

    @Test
    fun `every start definition is valid`() {
        EvalCases.all.forEach { case ->
            val errors = ExperienceValidator.validate(case.start)
            assertEquals(emptyList(), errors, "${case.name} starts from an invalid definition")
        }
    }

    @Test
    fun `a change case cannot pass without changing anything`() {
        EvalCases.all.forEach { case ->
            when (val expect = case.expect) {
                is Expectation.Changes ->
                    assertTrue(!expect.check(case.start, case.start), "${case.name} already passes on its start definition")

                is Expectation.Combined ->
                    assertTrue(
                        !expect.changes(case.start, case.start),
                        "${case.name} already passes its definition check on its start definition",
                    )

                else -> Unit
            }
        }
    }
}
