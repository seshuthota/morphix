package com.morphix.layouts

import com.morphix.agent.LayoutOffer
import com.morphix.agent.LayoutShelf
import com.morphix.runtime.definition.DecodeResult
import com.morphix.runtime.definition.Experience
import com.morphix.runtime.definition.ExperienceCodec
import com.morphix.runtime.definition.layoutOnto

/** The Assistant's view of [store]. */
class StoredLayoutShelf(private val store: SavedLayoutStore, private val current: () -> Experience?) : LayoutShelf {
    override fun names(): List<String> = store.layouts.value.map { it.name }

    override fun save(name: String): String? {
        val layout = current() ?: return "The layout is not loaded yet."
        return when {
            name.isBlank() -> "A layout needs a name."

            name.trim().length > SavedLayoutStore.MAX_NAME -> "A name can have ${SavedLayoutStore.MAX_NAME} characters."

            store.named(name) != null -> "There is already a layout called \"${name.trim()}\". Only the user can replace it, under Layouts."

            store.layouts.value.size >= SavedLayoutStore.MAX_LAYOUTS ->
                "There is room for ${SavedLayoutStore.MAX_LAYOUTS} layouts. The user can delete one under Layouts."

            store.save(name, ExperienceCodec.encode(layout)) -> null

            else -> "The layout could not be saved."
        }
    }

    override fun find(name: String): LayoutOffer? {
        val layout = store.named(name) ?: return null
        val saved = (ExperienceCodec.decodeValid(layout.json) as? DecodeResult.Ok)?.value ?: return null
        return LayoutOffer(layout.id, layout.name, inUse = current()?.let { layoutOnto(it, saved) == it } == true)
    }
}
