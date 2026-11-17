package com.morphix.data.local.repo

import com.morphix.data.local.Interest
import com.morphix.data.local.InterestProfileStore
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

@Singleton
class InterestProfileStoreImpl @Inject constructor() : InterestProfileStore {
    private val state = MutableStateFlow<List<Interest>>(emptyList())

    override val interests: StateFlow<List<Interest>> = state

    override fun publish(interests: List<Interest>) {
        state.value = interests
    }
}
