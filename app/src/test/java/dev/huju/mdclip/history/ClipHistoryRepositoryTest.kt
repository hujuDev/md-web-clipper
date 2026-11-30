package dev.huju.mdclip.history

import dev.huju.mdclip.obsidian.ObsidianNoteTarget
import java.util.ArrayDeque
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipHistoryRepositoryTest {
    @Test
    fun repeatedSharesRemainDistinctAndNewestFirst() {
        val repository = repository(MemoryStorage(), FakeClock(1_000))

        val first = repository.recordReceived(Origin.SHARE, "https://example.com/same")
        val second = repository.recordReceived(Origin.SHARE, "https://example.com/same")

        assertNotEquals(first, second)
        assertEquals(listOf(second, first), repository.ids())
        assertEquals(1_001L, repository.entries()[0].receivedAt)
        assertEquals(ClipStatus.RECEIVED, repository.entries()[0].status)
    }

    @Test
    fun boundedHistoryDropsOnlyTheOldestEntry() {
        val repository = repository(MemoryStorage(), FakeClock(100), maxEntries = 2)

        val first = repository.recordReceived(Origin.SHARE, "https://one.test")
        val second = repository.recordReceived(Origin.VIEW, "https://two.test")
        val third = repository.recordReceived(Origin.TYPED, "https://three.test")

        assertEquals(listOf(third, second), repository.ids())
        assertFalse(first in repository.ids())
    }

    @Test
    fun absoluteBoundNeverExceedsOneHundred() {
        val repository = repository(MemoryStorage(), FakeClock(100), maxEntries = 500)

        repeat(105) { index -> repository.recordReceived(Origin.TYPED, "https://example.com/$index") }

        assertEquals(100, repository.entries().size)
        assertEquals("https://example.com/104", repository.entries()[0].originalUrl)
        assertEquals("https://example.com/5", repository.entries()[99].originalUrl)
    }

    @Test
    fun pageMetadataUpdatesWithoutChangingOriginalOrOrder() {
        val repository = repository(MemoryStorage(), FakeClock(1))
        val older = repository.recordReceived(Origin.SHARE, "https://short.test/a")
        val newer = repository.recordReceived(Origin.TYPED, "https://other.test")

        repository.updatePage(older, "https://canonical.test/article", "Fresh title")

        assertEquals(listOf(newer, older), repository.ids())
        val entry = repository.entries()[1]
        assertEquals("https://short.test/a", entry.originalUrl)
        assertEquals("https://canonical.test/article", entry.resolvedUrl)
        assertEquals("Fresh title", entry.title)

        repository.updatePage(older, null, "  ")
        assertEquals("https://canonical.test/article", repository.entries()[1].resolvedUrl)
        assertNull(repository.entries()[1].title)
    }

    @Test
    fun lifecycleIsIdempotentAndSavedTargetReplacesRequestedTarget() {
        val clock = FakeClock(500)
        val storage = MemoryStorage()
        var repository = repository(storage, clock)
        val id = repository.recordReceived(Origin.SHARE, "https://example.com")
        val requested = saveTarget("obsidian://new?file=Article&vault=Notes&content=secret")
        val otherRequest = saveTarget("obsidian://new?file=Other&vault=Notes")

        assertTrue(repository.markSent(id, requested))
        repository = repository(storage, clock)
        var sent = repository.entries()[0]
        assertEquals(ClipStatus.SENT_TO_OBSIDIAN, sent.status)
        assertTrue(sent.isSent)
        assertFalse(sent.isSaved)
        assertEquals(501L, sent.sentAt)
        assertNull(sent.savedAt)
        assertEquals("Notes · Article", sent.noteLabel)
        assertEquals("obsidian://open?vault=Notes&file=Article", sent.openUri)

        repository.updatePage(id, "https://other.example", "Other page")
        sent = repository.entries()[0]
        assertEquals("https://example.com", sent.resolvedUrl)
        assertNull(sent.title)

        assertFalse(repository.markSent(id, otherRequest))
        assertEquals(requested, repository.entries()[0].target)
        assertEquals(501L, repository.entries()[0].sentAt)

        val actual = openTarget("obsidian://open?vault=Notes&file=Article%201&content=discard")
        assertTrue(repository.markSaved(id, actual))
        val saved = repository.entries()[0]
        assertEquals(ClipStatus.SAVED_IN_OBSIDIAN, saved.status)
        assertTrue(saved.isSent)
        assertTrue(saved.isSaved)
        assertEquals(501L, saved.sentAt)
        assertEquals(502L, saved.savedAt)
        assertEquals(actual, saved.target)
        assertEquals("obsidian://open?vault=Notes&file=Article%201", saved.openUri)

        val later = openTarget("obsidian://open?vault=Notes&file=Wrong")
        assertFalse(repository.markSaved(id, later))
        assertEquals(actual, repository.entries()[0].target)
        assertEquals(502L, repository.entries()[0].savedAt)
    }

    @Test
    fun savedCallbackCannotAdvanceDirectlyFromReceived() {
        val repository = repository(MemoryStorage(), FakeClock(700))
        val id = repository.recordReceived(Origin.VIEW, "https://example.com")

        assertFalse(repository.markSaved(id, openTarget("obsidian://open?vault=Notes&file=Article")))
        val received = repository.entries()[0]
        assertNull(received.sentAt)
        assertNull(received.savedAt)
        assertNull(received.target)
        assertEquals(ClipStatus.RECEIVED, received.status)
    }

    @Test
    fun vaultConfirmedSaveRecordsTheFilesTimeNotTheCheckTime() {
        val repository = repository(MemoryStorage(), FakeClock(1_000))
        val id = repository.recordReceived(Origin.SHARE, "https://example.com")
        assertTrue(repository.markSent(id, saveTarget("obsidian://new?vault=Notes&file=Article")))
        val actual = openTarget("obsidian://open?vault=Notes&file=Article%201")

        assertTrue(repository.markSaved(id, actual, 5_000))

        val saved = repository.entries()[0]
        assertEquals(5_000L, saved.savedAt)
        assertEquals(actual.openUri, saved.openUri)
        assertFalse(repository.markSaved(id, actual, 9_000))
        assertEquals(5_000L, repository.entries()[0].savedAt)
    }

    @Test
    fun lifecycleTimestampsClampAcrossWallClockRollback() {
        val storage = MemoryStorage()
        val repository = repository(storage, QueueClock(1_000, 900, 800))
        val id = repository.recordReceived(Origin.SHARE, "https://example.com")

        assertTrue(repository.markSent(id, saveTarget("obsidian://new?vault=Notes&file=Article")))
        assertTrue(repository.markSaved(id, openTarget("obsidian://open?vault=Notes&file=Article")))

        val saved = repository.entries()[0]
        assertEquals(1_000L, saved.receivedAt)
        assertEquals(1_000L, saved.sentAt)
        assertEquals(1_000L, saved.savedAt)

        val reloaded = repository(storage, FakeClock(2_000)).entries()[0]
        assertEquals(ClipStatus.SAVED_IN_OBSIDIAN, reloaded.status)
        assertEquals(1_000L, reloaded.savedAt)
    }

    @Test
    fun negativeClockValuesClampToEpochWithoutBreakingLifecycle() {
        val repository = repository(MemoryStorage(), QueueClock(-30, -20, -10))
        val id = repository.recordReceived(Origin.SHARE, "https://example.com")
        repository.markSent(id, saveTarget("obsidian://new?vault=Notes&file=Article"))
        repository.markSaved(id, openTarget("obsidian://open?vault=Notes&file=Article"))

        val saved = repository.entries()[0]
        assertEquals(0L, saved.receivedAt)
        assertEquals(0L, saved.sentAt)
        assertEquals(0L, saved.savedAt)
    }

    @Test
    fun dailyRequestBecomesOpenableOnlyAfterActualCallback() {
        val storage = MemoryStorage()
        val clock = FakeClock(800)
        var repository = repository(storage, clock)
        val id = repository.recordReceived(Origin.SHARE, "https://example.com")
        repository.markSent(id, saveTarget("obsidian://daily?vault=Journal&content=secret"))
        repository = repository(storage, clock)
        assertNull(repository.entries()[0].openUri)

        val actual = openTarget("obsidian://open?vault=Journal&file=Daily%2F2026-08-27")
        repository.markSaved(id, actual)

        assertEquals(actual.openUri, repository.entries()[0].openUri)
        assertEquals("Journal · Daily/2026-08-27", repository.entries()[0].noteLabel)
    }

    @Test
    fun roundTripPreservesUnicodeDelimitersAndLifecycle() {
        val storage = MemoryStorage()
        val first = repository(storage, FakeClock(1_000))
        val id = first.recordReceived(Origin.SHARE, "https://example.com/a?x=one\ttwo")
        first.updatePage(id, "https://example.com/final", "Unicode ☃\nsecond line")
        first.markSent(
            id,
            saveTarget("obsidian://new?file=%E6%97%A5%E6%9C%AC%E8%AA%9E%2FNote&vault=My%20Vault"),
        )
        first.markSaved(
            id,
            openTarget("obsidian://open?vault=My%20Vault&file=%E6%97%A5%E6%9C%AC%E8%AA%9E%2FNote%201"),
        )

        val entry = repository(storage, FakeClock(2_000)).entries()[0]

        assertEquals(id, entry.id)
        assertEquals("https://example.com/a?x=one\ttwo", entry.originalUrl)
        assertEquals("Unicode ☃\nsecond line", entry.title)
        assertEquals(ClipStatus.SAVED_IN_OBSIDIAN, entry.status)
        assertEquals(
            "obsidian://open?vault=My%20Vault&file=%E6%97%A5%E6%9C%AC%E8%AA%9E%2FNote%201",
            entry.openUri,
        )
        assertFalse(storage.payload!!.contains("second line"))
    }

    @Test
    fun titleIsTruncatedOnAValidUtf8BoundaryBeforePersistence() {
        val storage = MemoryStorage()
        val repository = repository(storage, FakeClock(1))
        val id = repository.recordReceived(Origin.VIEW, "https://example.com")
        val prefix = "a".repeat(510)

        repository.updatePage(id, "https://example.com", prefix + "😀tail")

        assertEquals(prefix, repository.entries()[0].title)
        assertEquals(
            ClipHistoryEntry.MAX_TITLE_UTF8_BYTES - 2,
            repository.entries()[0].title!!.toByteArray(Charsets.UTF_8).size,
        )
        val savesAfterTruncation = storage.saveCount
        repository.updatePage(id, "https://example.com", prefix + "😀tail")
        assertEquals(savesAfterTruncation, storage.saveCount)
        assertEquals(prefix, repository(storage, FakeClock(2)).entries()[0].title)
    }

    @Test
    fun oversizedUrlsAreRejectedWithoutMutatingHistory() {
        val repository = repository(MemoryStorage(), FakeClock(1))
        val prefix = "https://example.com/"
        val largestUrl = prefix + "a".repeat(ClipHistoryEntry.MAX_URL_UTF8_BYTES - prefix.length)
        val id = repository.recordReceived(Origin.VIEW, largestUrl)

        assertEquals(largestUrl, repository.entries()[0].originalUrl)
        assertThrows(IllegalArgumentException::class.java) {
            repository.updatePage(id, largestUrl + "x", "Too large")
        }
        assertEquals(largestUrl, repository.entries()[0].resolvedUrl)
        assertNull(repository.entries()[0].title)
        assertThrows(IllegalArgumentException::class.java) {
            repository.recordReceived(Origin.SHARE, largestUrl + "x")
        }
        assertEquals(1, repository.entries().size)
    }

    @Test
    fun codecNeverPersistsMoreThanAbsoluteHistoryBound() {
        val entries = (0..ClipHistoryRepository.MAX_ENTRIES).map { index ->
            ClipHistoryEntry.received("id-$index", Origin.TYPED, "https://example.com/$index", index.toLong())
        }

        assertThrows(IllegalArgumentException::class.java) { ClipHistoryCodec.encode(entries) }
        val payload = ClipHistoryCodec.encode(entries.subList(0, ClipHistoryRepository.MAX_ENTRIES))
        assertEquals(ClipHistoryRepository.MAX_ENTRIES, ClipHistoryCodec.decode(payload, Int.MAX_VALUE).size)
    }

    @Test
    fun malformedRecordsAreSkippedWithoutLosingValidNeighbors() {
        val storage = MemoryStorage()
        val initial = repository(storage, FakeClock(100))
        val older = initial.recordReceived(Origin.SHARE, "https://older.test")
        val newer = initial.recordReceived(Origin.VIEW, "https://newer.test")
        val lines = storage.payload!!.split("\n")
        storage.payload = lines[0] +
            "\nnot-a-record" +
            "\n" + lines[1] +
            "\nE\tbroken\tUNKNOWN\tfields" +
            "\n" + lines[2] +
            "\n" + lines[1]

        assertEquals(listOf(newer, older), repository(storage, FakeClock(200)).ids())

        storage.payload = "wrong-version\n" + lines[1]
        assertTrue(repository(storage, FakeClock(1)).entries().isEmpty())
    }

    @Test
    fun clearIsDurableAndSnapshotsAreImmutable() {
        val storage = MemoryStorage()
        val repository = repository(storage, FakeClock(10))
        repository.recordReceived(Origin.TYPED, "https://example.com")
        repository.recordReceived(Origin.TYPED, "https://example.org")

        assertThrows(UnsupportedOperationException::class.java) {
            (repository.entries() as MutableList<ClipHistoryEntry>).clear()
        }
        assertThrows(UnsupportedOperationException::class.java) {
            (repository(storage, FakeClock(15)).entries() as MutableList<ClipHistoryEntry>).clear()
        }
        repository.clear()

        assertTrue(repository.entries().isEmpty())
        assertTrue(repository(storage, FakeClock(20)).entries().isEmpty())
    }

    @Test
    fun deletingOneEntryIsDurableAndLeavesItsNeighborsUntouched() {
        val storage = MemoryStorage()
        val repository = repository(storage, FakeClock(10))
        val oldest = repository.recordReceived(Origin.SHARE, "https://one.test")
        val middle = repository.recordReceived(Origin.VIEW, "https://two.test")
        val newest = repository.recordReceived(Origin.TYPED, "https://three.test")

        assertTrue(repository.delete(middle))
        assertFalse(repository.delete(middle))
        assertFalse(repository.delete("missing"))
        assertEquals(listOf(newest, oldest), repository.ids())

        assertEquals(listOf(newest, oldest), repository(storage, FakeClock(20)).ids())
    }

    @Test
    fun failedStorageWriteDoesNotPublishInMemoryMutation() {
        val storage = MemoryStorage()
        val repository = repository(storage, FakeClock(1))
        storage.failSaves = true

        assertThrows(IllegalStateException::class.java) {
            repository.recordReceived(Origin.SHARE, "https://example.com")
        }
        assertTrue(repository.entries().isEmpty())
    }

    @Test
    fun duplicateIdsAreRetriedAndWrongTargetKindsAreRejected() {
        val ids = QueueIds("same", "x".repeat(ClipHistoryEntry.MAX_ID_UTF8_BYTES + 1), "same", "different")
        val repository = repository(MemoryStorage(), FakeClock(1), ids)
        repository.recordReceived(Origin.SHARE, "https://one.test")
        val second = repository.recordReceived(Origin.SHARE, "https://two.test")
        assertEquals("different", second)

        val open = openTarget("obsidian://open?vault=V&file=F")
        val save = saveTarget("obsidian://new?vault=V&file=F")
        assertThrows(IllegalArgumentException::class.java) { repository.markSent(second, open) }
        assertThrows(IllegalArgumentException::class.java) { repository.markSaved(second, save) }

        val oversizedRequest = saveTarget("obsidian://new?file=" + "a".repeat(ClipHistoryEntry.MAX_TARGET_UTF8_BYTES))
        assertThrows(IllegalArgumentException::class.java) { repository.markSent(second, oversizedRequest) }
        assertEquals(ClipStatus.RECEIVED, repository.entries()[0].status)

        assertTrue(repository.markSent(second, save))
        val oversizedActual = openTarget("obsidian://open?file=" + "a".repeat(ClipHistoryEntry.MAX_TARGET_UTF8_BYTES))
        assertThrows(IllegalArgumentException::class.java) { repository.markSaved(second, oversizedActual) }
        assertEquals(ClipStatus.SENT_TO_OBSIDIAN, repository.entries()[0].status)
    }

    private fun repository(
        storage: MemoryStorage,
        clock: ClipHistoryRepository.Clock,
        ids: ClipHistoryRepository.IdGenerator = SequentialIds(),
        maxEntries: Int = 100,
    ) = ClipHistoryRepository(storage, clock, ids, maxEntries)

    private fun ClipHistoryRepository.ids(): List<String> = entries().map { it.id }

    private fun saveTarget(uri: String) = ObsidianNoteTarget.parseSaveUri(uri)!!

    private fun openTarget(uri: String) = ObsidianNoteTarget.parseOpenUri(uri)!!

    private class MemoryStorage : ClipHistoryRepository.Storage {
        var payload: String? = null
        var failSaves = false
        var saveCount = 0

        override fun load(): String? = payload

        override fun save(payload: String) {
            if (failSaves) {
                throw IllegalStateException("storage unavailable")
            }
            this.payload = payload
            saveCount++
        }
    }

    private class FakeClock(private var next: Long) : ClipHistoryRepository.Clock {
        override fun nowMillis(): Long = next++
    }

    private class QueueClock(vararg values: Long) : ClipHistoryRepository.Clock {
        private val values = ArrayDeque(values.toList())

        override fun nowMillis(): Long = values.remove()
    }

    private class SequentialIds : ClipHistoryRepository.IdGenerator {
        private var next = 0

        override fun nextId(): String = "id-${next++}"
    }

    private class QueueIds(vararg values: String) : ClipHistoryRepository.IdGenerator {
        private val ids = ArrayDeque(values.toList())

        override fun nextId(): String = ids.remove()
    }
}
