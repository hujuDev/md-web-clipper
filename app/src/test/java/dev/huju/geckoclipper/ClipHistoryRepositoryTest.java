package dev.huju.geckoclipper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;

public final class ClipHistoryRepositoryTest {
    @Test
    public void repeatedSharesRemainDistinctAndNewestFirst() {
        MemoryStorage storage = new MemoryStorage();
        FakeClock clock = new FakeClock(1_000);
        SequentialIds ids = new SequentialIds();
        ClipHistoryRepository repository = repository(storage, clock, ids, 100);

        String first = repository.recordReceived(
                Origin.SHARE,
                "https://example.com/same"
        );
        String second = repository.recordReceived(
                Origin.SHARE,
                "https://example.com/same"
        );

        assertNotEquals(first, second);
        assertEquals(List.of(second, first), repository.entries().stream()
                .map(ClipHistoryEntry::id)
                .toList());
        assertEquals(1_001, repository.entries().get(0).receivedAt());
        assertEquals(ClipStatus.RECEIVED, repository.entries().get(0).status());
    }

    @Test
    public void boundedHistoryDropsOnlyTheOldestEntry() {
        ClipHistoryRepository repository = repository(
                new MemoryStorage(),
                new FakeClock(100),
                new SequentialIds(),
                2
        );

        String first = repository.recordReceived(Origin.SHARE, "https://one.test");
        String second = repository.recordReceived(Origin.VIEW, "https://two.test");
        String third = repository.recordReceived(Origin.TYPED, "https://three.test");

        assertEquals(List.of(third, second), repository.entries().stream()
                .map(ClipHistoryEntry::id)
                .toList());
        assertFalse(repository.entries().stream().anyMatch(e -> e.id().equals(first)));
    }

    @Test
    public void absoluteBoundNeverExceedsOneHundred() {
        ClipHistoryRepository repository = repository(
                new MemoryStorage(),
                new FakeClock(100),
                new SequentialIds(),
                500
        );

        for (int index = 0; index < 105; index++) {
            repository.recordReceived(Origin.TYPED, "https://example.com/" + index);
        }

        assertEquals(100, repository.entries().size());
        assertEquals("https://example.com/104", repository.entries().get(0).originalUrl());
        assertEquals("https://example.com/5", repository.entries().get(99).originalUrl());
    }

    @Test
    public void pageMetadataUpdatesWithoutChangingOriginalOrOrder() {
        ClipHistoryRepository repository = repository(
                new MemoryStorage(),
                new FakeClock(1),
                new SequentialIds(),
                100
        );
        String older = repository.recordReceived(
                Origin.SHARE,
                "https://short.test/a"
        );
        String newer = repository.recordReceived(
                Origin.TYPED,
                "https://other.test"
        );

        repository.updatePage(
                older,
                "https://canonical.test/article",
                "Fresh title"
        );

        assertEquals(List.of(newer, older), repository.entries().stream()
                .map(ClipHistoryEntry::id)
                .toList());
        ClipHistoryEntry entry = repository.entries().get(1);
        assertEquals("https://short.test/a", entry.originalUrl());
        assertEquals("https://canonical.test/article", entry.resolvedUrl());
        assertEquals("Fresh title", entry.title());

        repository.updatePage(older, null, "  ");
        assertEquals("https://canonical.test/article", repository.entries().get(1).resolvedUrl());
        assertNull(repository.entries().get(1).title());
    }

    @Test
    public void lifecycleIsIdempotentAndSavedTargetReplacesRequestedTarget() {
        FakeClock clock = new FakeClock(500);
        MemoryStorage storage = new MemoryStorage();
        ClipHistoryRepository repository = repository(
                storage,
                clock,
                new SequentialIds(),
                100
        );
        String id = repository.recordReceived(Origin.SHARE, "https://example.com");
        ObsidianNoteTarget requested = ObsidianNoteTarget.parseSaveUri(
                "obsidian://new?file=Article&vault=Notes&content=secret"
        );
        ObsidianNoteTarget otherRequest = ObsidianNoteTarget.parseSaveUri(
                "obsidian://new?file=Other&vault=Notes"
        );

        assertTrue(repository.markSent(id, requested));
        repository = repository(
                storage,
                clock,
                new SequentialIds(),
                100
        );
        ClipHistoryEntry sent = repository.entries().get(0);
        assertEquals(ClipStatus.SENT_TO_OBSIDIAN, sent.status());
        assertTrue(sent.isSent());
        assertFalse(sent.isSaved());
        assertEquals(Long.valueOf(501), sent.sentAt());
        assertNull(sent.savedAt());
        assertEquals("Notes · Article", sent.noteLabel());
        assertEquals(
                "obsidian://open?vault=Notes&file=Article",
                sent.openUri()
        );

        repository.updatePage(id, "https://other.example", "Other page");
        sent = repository.entries().get(0);
        assertEquals("https://example.com", sent.resolvedUrl());
        assertNull(sent.title());

        assertFalse(repository.markSent(id, otherRequest));
        assertEquals(requested, repository.entries().get(0).target());
        assertEquals(Long.valueOf(501), repository.entries().get(0).sentAt());

        ObsidianNoteTarget actual = ObsidianNoteTarget.parseOpenUri(
                "obsidian://open?vault=Notes&file=Article%201&content=discard"
        );
        assertTrue(repository.markSaved(id, actual));
        ClipHistoryEntry saved = repository.entries().get(0);
        assertEquals(ClipStatus.SAVED_IN_OBSIDIAN, saved.status());
        assertTrue(saved.isSent());
        assertTrue(saved.isSaved());
        assertEquals(Long.valueOf(501), saved.sentAt());
        assertEquals(Long.valueOf(502), saved.savedAt());
        assertEquals(actual, saved.target());
        assertEquals(
                "obsidian://open?vault=Notes&file=Article%201",
                saved.openUri()
        );

        ObsidianNoteTarget later = ObsidianNoteTarget.parseOpenUri(
                "obsidian://open?vault=Notes&file=Wrong"
        );
        assertFalse(repository.markSaved(id, later));
        assertEquals(actual, repository.entries().get(0).target());
        assertEquals(Long.valueOf(502), repository.entries().get(0).savedAt());
    }

    @Test
    public void savedCallbackCannotAdvanceDirectlyFromReceived() {
        ClipHistoryRepository repository = repository(
                new MemoryStorage(),
                new FakeClock(700),
                new SequentialIds(),
                100
        );
        String id = repository.recordReceived(Origin.VIEW, "https://example.com");
        ObsidianNoteTarget actual = ObsidianNoteTarget.parseOpenUri(
                "obsidian://open?vault=Notes&file=Article"
        );

        assertFalse(repository.markSaved(id, actual));

        ClipHistoryEntry received = repository.entries().get(0);
        assertNull(received.sentAt());
        assertNull(received.savedAt());
        assertNull(received.target());
        assertEquals(ClipStatus.RECEIVED, received.status());
    }

    @Test
    public void vaultConfirmedSaveRecordsTheFilesTimeNotTheCheckTime() {
        ClipHistoryRepository repository = repository(
                new MemoryStorage(),
                new FakeClock(1_000),
                new SequentialIds(),
                100
        );
        String id = repository.recordReceived(Origin.SHARE, "https://example.com");
        assertTrue(repository.markSent(id, ObsidianNoteTarget.parseSaveUri(
                "obsidian://new?vault=Notes&file=Article"
        )));
        ObsidianNoteTarget actual = ObsidianNoteTarget.parseOpenUri(
                "obsidian://open?vault=Notes&file=Article%201"
        );

        assertTrue(repository.markSaved(id, actual, 5_000));

        ClipHistoryEntry saved = repository.entries().get(0);
        assertEquals(Long.valueOf(5_000), saved.savedAt());
        assertEquals(actual.openUri(), saved.openUri());
        assertFalse(repository.markSaved(id, actual, 9_000));
        assertEquals(Long.valueOf(5_000), repository.entries().get(0).savedAt());
    }

    @Test
    public void lifecycleTimestampsClampAcrossWallClockRollback() {
        MemoryStorage storage = new MemoryStorage();
        ClipHistoryRepository repository = repository(
                storage,
                new QueueClock(1_000, 900, 800),
                new SequentialIds(),
                100
        );
        String id = repository.recordReceived(Origin.SHARE, "https://example.com");

        assertTrue(repository.markSent(id, ObsidianNoteTarget.parseSaveUri(
                "obsidian://new?vault=Notes&file=Article"
        )));
        assertTrue(repository.markSaved(id, ObsidianNoteTarget.parseOpenUri(
                "obsidian://open?vault=Notes&file=Article"
        )));

        ClipHistoryEntry saved = repository.entries().get(0);
        assertEquals(1_000, saved.receivedAt());
        assertEquals(Long.valueOf(1_000), saved.sentAt());
        assertEquals(Long.valueOf(1_000), saved.savedAt());

        ClipHistoryEntry reloaded = repository(
                storage,
                new FakeClock(2_000),
                new SequentialIds(),
                100
        ).entries().get(0);
        assertEquals(ClipStatus.SAVED_IN_OBSIDIAN, reloaded.status());
        assertEquals(Long.valueOf(1_000), reloaded.savedAt());
    }

    @Test
    public void negativeClockValuesClampToEpochWithoutBreakingLifecycle() {
        ClipHistoryRepository repository = repository(
                new MemoryStorage(),
                new QueueClock(-30, -20, -10),
                new SequentialIds(),
                100
        );
        String id = repository.recordReceived(Origin.SHARE, "https://example.com");
        repository.markSent(id, ObsidianNoteTarget.parseSaveUri(
                "obsidian://new?vault=Notes&file=Article"
        ));
        repository.markSaved(id, ObsidianNoteTarget.parseOpenUri(
                "obsidian://open?vault=Notes&file=Article"
        ));

        ClipHistoryEntry saved = repository.entries().get(0);
        assertEquals(0, saved.receivedAt());
        assertEquals(Long.valueOf(0), saved.sentAt());
        assertEquals(Long.valueOf(0), saved.savedAt());
    }

    @Test
    public void dailyRequestBecomesOpenableOnlyAfterActualCallback() {
        MemoryStorage storage = new MemoryStorage();
        FakeClock clock = new FakeClock(800);
        ClipHistoryRepository repository = repository(
                storage,
                clock,
                new SequentialIds(),
                100
        );
        String id = repository.recordReceived(Origin.SHARE, "https://example.com");
        ObsidianNoteTarget daily = ObsidianNoteTarget.parseSaveUri(
                "obsidian://daily?vault=Journal&content=secret"
        );
        repository.markSent(id, daily);
        repository = repository(
                storage,
                clock,
                new SequentialIds(),
                100
        );
        assertNull(repository.entries().get(0).openUri());

        ObsidianNoteTarget actual = ObsidianNoteTarget.parseOpenUri(
                "obsidian://open?vault=Journal&file=Daily%2F2026-08-27"
        );
        repository.markSaved(id, actual);

        assertEquals(actual.openUri(), repository.entries().get(0).openUri());
        assertEquals("Journal · Daily/2026-08-27", repository.entries().get(0).noteLabel());
    }

    @Test
    public void roundTripPreservesUnicodeDelimitersAndLifecycle() {
        MemoryStorage storage = new MemoryStorage();
        FakeClock clock = new FakeClock(1_000);
        ClipHistoryRepository first = repository(
                storage,
                clock,
                new SequentialIds(),
                100
        );
        String id = first.recordReceived(
                Origin.SHARE,
                "https://example.com/a?x=one\ttwo"
        );
        first.updatePage(
                id,
                "https://example.com/final",
                "Unicode ☃\nsecond line"
        );
        first.markSent(id, ObsidianNoteTarget.parseSaveUri(
                "obsidian://new?file=%E6%97%A5%E6%9C%AC%E8%AA%9E%2FNote&vault=My%20Vault"
        ));
        first.markSaved(id, ObsidianNoteTarget.parseOpenUri(
                "obsidian://open?vault=My%20Vault&file=%E6%97%A5%E6%9C%AC%E8%AA%9E%2FNote%201"
        ));

        ClipHistoryRepository reloaded = repository(
                storage,
                new FakeClock(2_000),
                new SequentialIds(),
                100
        );
        ClipHistoryEntry entry = reloaded.entries().get(0);

        assertEquals(id, entry.id());
        assertEquals("https://example.com/a?x=one\ttwo", entry.originalUrl());
        assertEquals("Unicode ☃\nsecond line", entry.title());
        assertEquals(ClipStatus.SAVED_IN_OBSIDIAN, entry.status());
        assertEquals(
                "obsidian://open?vault=My%20Vault&file=%E6%97%A5%E6%9C%AC%E8%AA%9E%2FNote%201",
                entry.openUri()
        );
        assertFalse(storage.payload.contains("second line"));
    }

    @Test
    public void titleIsTruncatedOnAValidUtf8BoundaryBeforePersistence() {
        MemoryStorage storage = new MemoryStorage();
        ClipHistoryRepository repository = repository(
                storage,
                new FakeClock(1),
                new SequentialIds(),
                100
        );
        String id = repository.recordReceived(Origin.VIEW, "https://example.com");
        String prefix = "a".repeat(510);

        repository.updatePage(id, "https://example.com", prefix + "😀tail");

        assertEquals(prefix, repository.entries().get(0).title());
        assertEquals(
                ClipHistoryEntry.MAX_TITLE_UTF8_BYTES - 2,
                repository.entries().get(0).title()
                        .getBytes(StandardCharsets.UTF_8).length
        );
        int savesAfterTruncation = storage.saveCount;
        repository.updatePage(id, "https://example.com", prefix + "😀tail");
        assertEquals(savesAfterTruncation, storage.saveCount);
        ClipHistoryEntry reloaded = repository(
                storage,
                new FakeClock(2),
                new SequentialIds(),
                100
        ).entries().get(0);
        assertEquals(prefix, reloaded.title());
    }

    @Test
    public void oversizedUrlsAreRejectedWithoutMutatingHistory() {
        MemoryStorage storage = new MemoryStorage();
        ClipHistoryRepository repository = repository(
                storage,
                new FakeClock(1),
                new SequentialIds(),
                100
        );
        String prefix = "https://example.com/";
        String largestUrl = prefix + "a".repeat(
                ClipHistoryEntry.MAX_URL_UTF8_BYTES - prefix.length()
        );
        String id = repository.recordReceived(Origin.VIEW, largestUrl);

        assertEquals(largestUrl, repository.entries().get(0).originalUrl());
        assertThrows(
                IllegalArgumentException.class,
                () -> repository.updatePage(id, largestUrl + "x", "Too large")
        );
        assertEquals(largestUrl, repository.entries().get(0).resolvedUrl());
        assertNull(repository.entries().get(0).title());
        assertThrows(
                IllegalArgumentException.class,
                () -> repository.recordReceived(Origin.SHARE, largestUrl + "x")
        );
        assertEquals(1, repository.entries().size());
    }

    @Test
    public void codecNeverPersistsMoreThanAbsoluteHistoryBound() {
        List<ClipHistoryEntry> entries = new ArrayList<>();
        for (int index = 0; index <= ClipHistoryRepository.MAX_ENTRIES; index++) {
            entries.add(ClipHistoryEntry.received(
                    "id-" + index,
                    Origin.TYPED,
                    "https://example.com/" + index,
                    index
            ));
        }

        assertThrows(
                IllegalArgumentException.class,
                () -> ClipHistoryCodec.encode(entries)
        );
        String payload = ClipHistoryCodec.encode(
                entries.subList(0, ClipHistoryRepository.MAX_ENTRIES)
        );
        assertEquals(
                ClipHistoryRepository.MAX_ENTRIES,
                ClipHistoryCodec.decode(payload, Integer.MAX_VALUE).size()
        );
    }

    @Test
    public void malformedRecordsAreSkippedWithoutLosingValidNeighbors() {
        MemoryStorage storage = new MemoryStorage();
        ClipHistoryRepository initial = repository(
                storage,
                new FakeClock(100),
                new SequentialIds(),
                100
        );
        String older = initial.recordReceived(Origin.SHARE, "https://older.test");
        String newer = initial.recordReceived(Origin.VIEW, "https://newer.test");
        String[] lines = storage.payload.split("\n", -1);
        storage.payload = lines[0]
                + "\nnot-a-record"
                + "\n" + lines[1]
                + "\nE\tbroken\tUNKNOWN\tfields"
                + "\n" + lines[2]
                + "\n" + lines[1];

        ClipHistoryRepository recovered = repository(
                storage,
                new FakeClock(200),
                new SequentialIds(),
                100
        );

        assertEquals(List.of(newer, older), recovered.entries().stream()
                .map(ClipHistoryEntry::id)
                .toList());

        storage.payload = "wrong-version\n" + lines[1];
        assertTrue(repository(
                storage,
                new FakeClock(1),
                new SequentialIds(),
                100
        ).entries().isEmpty());
    }

    @Test
    public void clearIsDurableAndSnapshotsAreImmutable() {
        MemoryStorage storage = new MemoryStorage();
        ClipHistoryRepository repository = repository(
                storage,
                new FakeClock(10),
                new SequentialIds(),
                100
        );
        repository.recordReceived(Origin.TYPED, "https://example.com");

        assertThrows(
                UnsupportedOperationException.class,
                () -> repository.entries().clear()
        );
        repository.clear();

        assertTrue(repository.entries().isEmpty());
        assertTrue(repository(
                storage,
                new FakeClock(20),
                new SequentialIds(),
                100
        ).entries().isEmpty());
    }

    @Test
    public void deletingOneEntryIsDurableAndLeavesItsNeighborsUntouched() {
        MemoryStorage storage = new MemoryStorage();
        ClipHistoryRepository repository = repository(
                storage,
                new FakeClock(10),
                new SequentialIds(),
                100
        );
        String oldest = repository.recordReceived(Origin.SHARE, "https://one.test");
        String middle = repository.recordReceived(Origin.VIEW, "https://two.test");
        String newest = repository.recordReceived(Origin.TYPED, "https://three.test");

        assertTrue(repository.delete(middle));
        assertFalse(repository.delete(middle));
        assertFalse(repository.delete("missing"));
        assertEquals(List.of(newest, oldest), repository.entries().stream()
                .map(ClipHistoryEntry::id)
                .toList());

        ClipHistoryRepository reloaded = repository(
                storage,
                new FakeClock(20),
                new SequentialIds(),
                100
        );
        assertEquals(List.of(newest, oldest), reloaded.entries().stream()
                .map(ClipHistoryEntry::id)
                .toList());
    }

    @Test
    public void failedStorageWriteDoesNotPublishInMemoryMutation() {
        MemoryStorage storage = new MemoryStorage();
        ClipHistoryRepository repository = repository(
                storage,
                new FakeClock(1),
                new SequentialIds(),
                100
        );
        storage.failSaves = true;

        assertThrows(
                IllegalStateException.class,
                () -> repository.recordReceived(Origin.SHARE, "https://example.com")
        );
        assertTrue(repository.entries().isEmpty());
    }

    @Test
    public void duplicateIdsAreRetriedAndWrongTargetKindsAreRejected() {
        MemoryStorage storage = new MemoryStorage();
        QueueIds ids = new QueueIds(
                "same",
                "x".repeat(ClipHistoryEntry.MAX_ID_UTF8_BYTES + 1),
                "same",
                "different"
        );
        ClipHistoryRepository repository = repository(
                storage,
                new FakeClock(1),
                ids,
                100
        );
        repository.recordReceived(Origin.SHARE, "https://one.test");
        String second = repository.recordReceived(Origin.SHARE, "https://two.test");
        assertEquals("different", second);

        ObsidianNoteTarget open = ObsidianNoteTarget.parseOpenUri(
                "obsidian://open?vault=V&file=F"
        );
        ObsidianNoteTarget save = ObsidianNoteTarget.parseSaveUri(
                "obsidian://new?vault=V&file=F"
        );
        assertThrows(
                IllegalArgumentException.class,
                () -> repository.markSent(second, open)
        );
        assertThrows(
                IllegalArgumentException.class,
                () -> repository.markSaved(second, save)
        );

        ObsidianNoteTarget oversizedRequest = ObsidianNoteTarget.parseSaveUri(
                "obsidian://new?file="
                        + "a".repeat(ClipHistoryEntry.MAX_TARGET_UTF8_BYTES)
        );
        assertThrows(
                IllegalArgumentException.class,
                () -> repository.markSent(second, oversizedRequest)
        );
        assertEquals(ClipStatus.RECEIVED, repository.entries().get(0).status());

        assertTrue(repository.markSent(second, save));
        ObsidianNoteTarget oversizedActual = ObsidianNoteTarget.parseOpenUri(
                "obsidian://open?file="
                        + "a".repeat(ClipHistoryEntry.MAX_TARGET_UTF8_BYTES)
        );
        assertThrows(
                IllegalArgumentException.class,
                () -> repository.markSaved(second, oversizedActual)
        );
        assertEquals(
                ClipStatus.SENT_TO_OBSIDIAN,
                repository.entries().get(0).status()
        );
    }

    private static ClipHistoryRepository repository(
            MemoryStorage storage,
            ClipHistoryRepository.Clock clock,
            ClipHistoryRepository.IdGenerator ids,
            int maxEntries
    ) {
        return new ClipHistoryRepository(storage, clock, ids, maxEntries);
    }

    private static final class MemoryStorage implements ClipHistoryRepository.Storage {
        private String payload;
        private boolean failSaves;
        private int saveCount;

        @Override
        public String load() {
            return payload;
        }

        @Override
        public void save(String payload) {
            if (failSaves) {
                throw new IllegalStateException("storage unavailable");
            }
            this.payload = payload;
            saveCount++;
        }
    }

    private static final class FakeClock implements ClipHistoryRepository.Clock {
        private long next;

        private FakeClock(long first) {
            next = first;
        }

        @Override
        public long nowMillis() {
            return next++;
        }
    }

    private static final class QueueClock implements ClipHistoryRepository.Clock {
        private final Queue<Long> values = new ArrayDeque<>();

        private QueueClock(long... values) {
            for (long value : values) {
                this.values.add(value);
            }
        }

        @Override
        public long nowMillis() {
            return values.remove();
        }
    }

    private static final class SequentialIds implements ClipHistoryRepository.IdGenerator {
        private int next;

        @Override
        public String nextId() {
            return "id-" + next++;
        }
    }

    private static final class QueueIds implements ClipHistoryRepository.IdGenerator {
        private final Queue<String> ids = new ArrayDeque<>();

        private QueueIds(String... values) {
            ids.addAll(List.of(values));
        }

        @Override
        public String nextId() {
            return ids.remove();
        }
    }
}
