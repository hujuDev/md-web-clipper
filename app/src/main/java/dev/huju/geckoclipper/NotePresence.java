package dev.huju.geckoclipper;

/** Whether a clip's note currently exists in the vault, independent of delivery. */
enum NotePresence {
    UNKNOWN,
    PRESENT,
    MISSING;

    /** A note that is known to be gone cannot be opened; otherwise try. */
    boolean canOpenNote() {
        return this != MISSING;
    }
}
