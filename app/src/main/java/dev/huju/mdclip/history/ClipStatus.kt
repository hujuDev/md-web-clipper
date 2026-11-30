package dev.huju.mdclip.history

/** The durable lifecycle of one clipping attempt. */
enum class ClipStatus {
    RECEIVED,
    SENT_TO_OBSIDIAN,
    SAVED_IN_OBSIDIAN,
}
