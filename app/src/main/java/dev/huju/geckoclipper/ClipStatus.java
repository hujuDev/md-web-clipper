package dev.huju.geckoclipper;

/** The durable lifecycle of one clipping attempt. */
public enum ClipStatus {
    RECEIVED,
    SENT_TO_OBSIDIAN,
    SAVED_IN_OBSIDIAN
}
