package dev.huju.geckoclipper;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Durable, bounded, newest-first clip history. */
public final class ClipHistoryRepository {
    public static final int MAX_ENTRIES = 100;

    public interface Storage {
        String load();

        void save(String payload);
    }

    public interface Clock {
        long nowMillis();
    }

    public interface IdGenerator {
        String nextId();
    }

    private final Storage storage;
    private final Clock clock;
    private final IdGenerator idGenerator;
    private final int maxEntries;
    private List<ClipHistoryEntry> entries;

    public ClipHistoryRepository(
            Storage storage,
            Clock clock,
            IdGenerator idGenerator,
            int maxEntries
    ) {
        this.storage = Objects.requireNonNull(storage, "storage");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.idGenerator = Objects.requireNonNull(idGenerator, "idGenerator");
        if (maxEntries <= 0) {
            throw new IllegalArgumentException("maxEntries must be positive");
        }
        this.maxEntries = Math.min(MAX_ENTRIES, maxEntries);

        String payload;
        try {
            payload = storage.load();
        } catch (RuntimeException ignored) {
            payload = null;
        }
        entries = ClipHistoryCodec.decode(payload, this.maxEntries);
    }

    /** Returns an immutable newest-first snapshot. */
    public synchronized List<ClipHistoryEntry> entries() {
        return entries;
    }

    /** Records every receipt separately, including repeated shares of one URL. */
    public synchronized String recordReceived(Origin origin, String originalUrl) {
        Objects.requireNonNull(origin, "origin");
        if (originalUrl == null || originalUrl.isBlank()) {
            throw new IllegalArgumentException("originalUrl must not be blank");
        }

        String id = nextUniqueId();
        ClipHistoryEntry entry = ClipHistoryEntry.received(
                id,
                origin,
                originalUrl,
                Math.max(0L, clock.nowMillis())
        );
        List<ClipHistoryEntry> updated = new ArrayList<>(
                Math.min(maxEntries, entries.size() + 1)
        );
        updated.add(entry);
        for (int index = 0;
                index < entries.size() && updated.size() < maxEntries;
                index++) {
            updated.add(entries.get(index));
        }
        persist(updated);
        return id;
    }

    /** Updates resolved page metadata without changing history order or state. */
    public synchronized void updatePage(
            String id,
            String resolvedUrl,
            String title
    ) {
        int index = indexOf(id);
        if (index < 0) {
            return;
        }
        ClipHistoryEntry current = entries.get(index);
        // Once the handoff has launched, this metadata describes the source
        // of that immutable clipping attempt. Later browser navigation must
        // not make a saved note appear to belong to a different page.
        if (current.isSent()) {
            return;
        }
        String nextUrl = resolvedUrl == null || resolvedUrl.isBlank()
                ? current.resolvedUrl()
                : resolvedUrl;
        String nextTitle = title == null || title.isBlank() ? null : title;
        ClipHistoryEntry candidate = current.withPage(nextUrl, nextTitle);
        if (candidate.resolvedUrl().equals(current.resolvedUrl())
                && Objects.equals(candidate.title(), current.title())) {
            return;
        }

        replace(index, candidate);
    }

    /**
     * Transitions a received entry to sent. Repeated calls are no-ops.
     *
     * @return true only when this call changed the lifecycle
     */
    public synchronized boolean markSent(
            String id,
            ObsidianNoteTarget requestedTarget
    ) {
        Objects.requireNonNull(requestedTarget, "requestedTarget");
        if (!requestedTarget.isSaveTarget()) {
            throw new IllegalArgumentException("markSent needs a new/daily save target");
        }
        int index = indexOf(id);
        if (index < 0 || entries.get(index).isSent()) {
            return false;
        }

        replace(index, entries.get(index).withSent(
                clock.nowMillis(),
                requestedTarget
        ));
        return true;
    }

    /**
     * Confirms the actual note returned by Obsidian and replaces the requested
     * target (which also captures duplicate-name suffixes). Repeated callbacks
     * are no-ops.
     */
    public synchronized boolean markSaved(
            String id,
            ObsidianNoteTarget actualTarget
    ) {
        return markSavedAt(id, actualTarget, null);
    }

    /** Like {@link #markSaved(String, ObsidianNoteTarget)} with a known save time. */
    public synchronized boolean markSaved(
            String id,
            ObsidianNoteTarget actualTarget,
            long savedAtMillis
    ) {
        return markSavedAt(id, actualTarget, savedAtMillis);
    }

    private boolean markSavedAt(
            String id,
            ObsidianNoteTarget actualTarget,
            Long savedAtMillis
    ) {
        Objects.requireNonNull(actualTarget, "actualTarget");
        if (!actualTarget.isActualOpenTarget()) {
            throw new IllegalArgumentException("markSaved needs an open target");
        }
        int index = indexOf(id);
        if (index < 0) {
            return false;
        }
        ClipHistoryEntry current = entries.get(index);
        if (!current.isSent() || current.isSaved()) {
            return false;
        }

        replace(index, current.withSaved(
                savedAtMillis != null ? savedAtMillis : clock.nowMillis(),
                actualTarget
        ));
        return true;
    }

    /** Clears both the current snapshot and any malformed persisted remnants. */
    public synchronized void clear() {
        persist(List.of());
    }

    /** Removes one history entry without affecting any Obsidian note. */
    public synchronized boolean delete(String id) {
        int index = indexOf(id);
        if (index < 0) {
            return false;
        }
        List<ClipHistoryEntry> updated = new ArrayList<>(entries);
        updated.remove(index);
        persist(updated);
        return true;
    }

    private String nextUniqueId() {
        for (int attempt = 0; attempt < 32; attempt++) {
            String candidate = idGenerator.nextId();
            if (!ClipHistoryEntry.isValidId(candidate)) {
                continue;
            }
            if (indexOf(candidate) < 0) {
                return candidate;
            }
        }
        throw new IllegalStateException("IdGenerator did not produce a unique id");
    }

    private int indexOf(String id) {
        if (id == null) {
            return -1;
        }
        for (int index = 0; index < entries.size(); index++) {
            if (id.equals(entries.get(index).id())) {
                return index;
            }
        }
        return -1;
    }

    private void replace(int index, ClipHistoryEntry entry) {
        List<ClipHistoryEntry> updated = new ArrayList<>(entries);
        updated.set(index, entry);
        persist(updated);
    }

    private void persist(List<ClipHistoryEntry> updated) {
        List<ClipHistoryEntry> snapshot = List.copyOf(updated);
        storage.save(ClipHistoryCodec.encode(snapshot));
        entries = snapshot;
    }
}
