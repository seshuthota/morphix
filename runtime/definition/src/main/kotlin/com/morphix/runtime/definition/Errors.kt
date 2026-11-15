package com.morphix.runtime.definition

import kotlinx.serialization.Serializable

/**
 * A definition or patch problem. [code] is stable so an agent can branch on it; [targetId] names the
 * node, screen, tab, data source or op (`ops[3]`) concerned; [hint] is one line of self-correction.
 */
@Serializable
data class DefinitionError(
    val code: String,
    val targetId: String,
    val message: String,
    val hint: String,
)

object DefinitionErrorCodes {
    // Decoding and versions
    const val DECODE_FAILED = "decode_failed"
    const val SCHEMA_TOO_NEW = "schema_too_new"
    const val SCHEMA_UNSUPPORTED = "schema_unsupported"

    // Structural
    const val INVALID_ID = "invalid_id"
    const val RESERVED_ID = "reserved_id"
    const val DUPLICATE_ID = "duplicate_id"
    const val LIMIT_EXCEEDED = "limit_exceeded"
    const val INVALID_VALUE = "invalid_value"
    const val INVALID_CONTAINER = "invalid_container"
    const val UNKNOWN_COMPONENT = "unknown_component"
    const val UNKNOWN_PROP = "unknown_prop"
    const val INVALID_PROP_TYPE = "invalid_prop_type"
    const val PROP_OUT_OF_RANGE = "prop_out_of_range"
    const val INVALID_ENUM = "invalid_enum"
    const val UNEXPECTED_DATA = "unexpected_data"
    const val UNEXPECTED_ITEM_CLICK = "unexpected_item_click"

    // Referential
    const val MISSING_DATA_SOURCE = "missing_data_source"
    const val UNKNOWN_DATA_SOURCE = "unknown_data_source"
    const val INVALID_QUERY = "invalid_query"
    const val ROW_TYPE_MISMATCH = "row_type_mismatch"
    const val UNKNOWN_SCREEN = "unknown_screen"
    const val UNKNOWN_NATIVE_SCREEN = "unknown_native_screen"
    const val UNKNOWN_ACTION = "unknown_action"
    const val UNKNOWN_ARG = "unknown_arg"
    const val MISSING_ARG = "missing_arg"
    const val INVALID_ARG = "invalid_arg"
    const val UNKNOWN_REF = "unknown_ref"

    // Semantic
    const val NO_TABS = "no_tabs"
    const val START_SCREEN_NOT_TAB = "start_screen_not_tab"
    const val MULTIPLE_PAGINATING = "multiple_paginating"
    const val PAGINATE_NOT_FLATTENABLE = "paginate_not_flattenable"

    // Warnings (never block a commit)
    const val CONTENT_AFTER_PAGINATING_LIST = "content_after_paginating_list"

    // Patch application
    const val EMPTY_PATCH = "empty_patch"
    const val UNKNOWN_TARGET = "unknown_target"
    const val NOT_A_CONTAINER = "not_a_container"
    const val CANNOT_REMOVE_ROOT = "cannot_remove_root"
    const val MOVE_INTO_SELF = "move_into_self"
    const val INVALID_MERGE = "invalid_merge"
}
