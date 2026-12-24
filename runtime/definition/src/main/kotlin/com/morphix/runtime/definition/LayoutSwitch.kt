package com.morphix.runtime.definition

/**
 * [saved] as it would replace [current]. The user's collections outlive any layout, so the types
 * they were made with come along: a type both have keeps today's fields, unless the saved layout
 * uses a field that is gone, and a type only today's layout has is added.
 */
fun layoutOnto(current: Experience, saved: Experience): Experience {
    val onlyNow = current.collectionTypes.filter { saved.collectionType(it.id) == null }
    val asToday = saved.copy(collectionTypes = saved.collectionTypes.map { current.collectionType(it.id) ?: it } + onlyNow)
    val asSaved = saved.copy(collectionTypes = saved.collectionTypes + onlyNow)
    return listOf(asToday, asSaved).firstOrNull { ExperienceValidator.validate(it).isEmpty() } ?: saved
}
