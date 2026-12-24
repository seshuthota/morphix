package com.morphix.agent

/**
 * The user's named layouts, as far as the Assistant may use them: read their names, keep the layout
 * in use under a new name, and offer one to look at. It cannot replace, rename or delete one, and
 * offering switches nothing: the user previews it and decides.
 */
interface LayoutShelf {
    /** The names, as the user wrote them. */
    fun names(): List<String>

    /** Keeps the layout in use as [name]. Null when it is saved, otherwise why it was not. */
    fun save(name: String): String?

    /** The layout called [name], or null when there is none this app can open. */
    fun find(name: String): LayoutOffer?
}

/** A saved layout the Assistant points the user to; [inUse] when switching to it would change nothing. */
data class LayoutOffer(val id: String, val name: String, val inUse: Boolean = false)
