package dev.huju.mdclip.obsidian

/** Whether a clip's note currently exists in the vault, independent of delivery. */
internal enum class NotePresence {
    UNKNOWN,
    PRESENT,
    MISSING,
    ;

    /** A note that is known to be gone cannot be opened; otherwise try. */
    fun canOpenNote(): Boolean = this != MISSING
}
