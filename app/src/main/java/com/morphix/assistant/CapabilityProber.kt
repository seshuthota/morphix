package com.morphix.assistant

import com.morphix.agent.CapabilityProbe
import com.morphix.agent.ModelProfile
import com.morphix.agent.OpenAiCompatChatModel
import com.morphix.agent.ProbeReport

/** Measures what a profile can do. An interface so the Assistant is tested without a network. */
fun interface CapabilityProber {
    suspend fun probe(profile: ModelProfile): ProbeReport
}

/** The real check: three short requests to the profile's endpoint. */
class NetworkCapabilityProber : CapabilityProber {
    override suspend fun probe(profile: ModelProfile): ProbeReport =
        CapabilityProbe(OpenAiCompatChatModel(profile)).run()
}
