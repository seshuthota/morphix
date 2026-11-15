package com.morphix.runtime.definition

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Property/fuzz tests: thousands of random definitions and patch sequences, all seeded. */
class PropertyTest {

    @Test
    fun `random legal definitions validate and round-trip`() {
        repeat(500) { seed ->
            val experience = RandomExperiences(seed.toLong()).validExperience()
            val errors = ExperienceValidator.validate(experience)
            assertEquals(emptyList(), errors, "seed $seed")
            val json = ExperienceCodec.encode(experience)
            val decoded = assertIs<DecodeResult.Ok<Experience>>(ExperienceCodec.decode(json), "seed $seed").value
            assertEquals(experience, decoded, "seed $seed")
        }
    }

    @Test
    fun `random patch sequences never crash and accepted results stay valid within limits`() {
        var accepted = 0
        var rejected = 0
        repeat(300) { seed ->
            val gen = RandomExperiences(seed.toLong())
            var current = gen.validExperience()
            repeat(25) { step ->
                val patch = gen.patch(current)
                when (val result = DefinitionPipeline.apply(current, patch)) {
                    is PatchResult.Applied -> {
                        accepted++
                        current = result.experience
                        assertEquals(emptyList(), ExperienceValidator.validate(current), "seed $seed step $step")
                        assertLimits(current)
                    }
                    is PatchResult.Rejected -> {
                        rejected++
                        assertTrue(result.errors.isNotEmpty())
                        result.errors.forEach {
                            assertTrue(it.code.isNotBlank() && it.message.isNotBlank() && it.hint.isNotBlank(), "$it")
                        }
                    }
                }
            }
        }
        assertTrue(accepted > 500, "accepted $accepted")
        assertTrue(rejected > 500, "rejected $rejected")
    }

    @Test
    fun `random json mutations never throw`() {
        val json = ExperienceCodec.encode(defaultExperience())
        val random = kotlin.random.Random(7)
        repeat(2_000) {
            val chars = json.toCharArray()
            repeat(1 + random.nextInt(4)) {
                val i = random.nextInt(chars.size)
                chars[i] = "{}[]\":,0a-".random(random)
            }
            when (val result = ExperienceCodec.decodeValid(String(chars))) {
                is DecodeResult.Ok -> assertEquals(emptyList(), ExperienceValidator.validate(result.value))
                is DecodeResult.Failed -> assertTrue(result.errors.isNotEmpty())
            }
        }
    }

    @Test
    fun `demo patches apply in sequence to the default`() {
        var current = defaultExperience()
        DemoPatches.all.forEach { (name, patch) ->
            current = DefinitionPipeline.apply(current, patch).applied().also { assertLimits(it) }
            assertTrue(ExperienceValidator.validate(current).isEmpty(), name)
        }
        assertTrue(current.contentRules.hideShorts)
        assertEquals(ThemeMode.Dark, current.theme.mode)
    }

    private fun assertLimits(e: Experience) {
        assertTrue(e.screens.size <= Limits.MAX_SCREENS)
        assertTrue(e.dataSources.size <= Limits.MAX_DATA_SOURCES)
        assertTrue(e.navigation.tabs.size in 1..Limits.MAX_TABS)
        e.screens.forEach { screen ->
            assertTrue(screen.root.allNodes().size <= Limits.MAX_NODES_PER_SCREEN)
            screen.root.walk { _, depth, _ -> assertTrue(depth <= Limits.MAX_DEPTH) }
        }
    }
}
