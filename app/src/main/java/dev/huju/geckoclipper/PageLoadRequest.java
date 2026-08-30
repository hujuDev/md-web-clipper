package dev.huju.geckoclipper;

import java.util.Objects;

/**
 * One top-level page load together with its explicit history behavior.
 *
 * <p>Keeping the disposition in the request prevents ordinary reloads and
 * History's Open page action from accidentally creating new receipt rows.</p>
 */
final class PageLoadRequest {
    interface ReceiptRecorder {
        String record(Origin origin, String url);
    }

    enum HistoryDisposition {
        PRESERVE,
        RECORD_NEW,
        REUSE_EXISTING
    }

    private final String url;
    private final boolean autoClipRequested;
    private final HistoryDisposition historyDisposition;
    private final Origin receiptOrigin;
    private final String existingHistoryEntryId;
    private final String existingHistoryTitle;

    private PageLoadRequest(
            String url,
            boolean autoClipRequested,
            HistoryDisposition historyDisposition,
            Origin receiptOrigin,
            String existingHistoryEntryId,
            String existingHistoryTitle
    ) {
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException("A page URL is required");
        }
        this.url = url;
        this.autoClipRequested = autoClipRequested;
        this.historyDisposition = Objects.requireNonNull(
                historyDisposition,
                "historyDisposition"
        );
        this.receiptOrigin = receiptOrigin;
        this.existingHistoryEntryId = existingHistoryEntryId;
        this.existingHistoryTitle = existingHistoryTitle;

        if (historyDisposition == HistoryDisposition.RECORD_NEW) {
            Objects.requireNonNull(receiptOrigin, "receiptOrigin");
            if (existingHistoryEntryId != null) {
                throw new IllegalArgumentException(
                        "A new receipt cannot reuse a history entry"
                );
            }
        } else if (receiptOrigin != null) {
            throw new IllegalArgumentException(
                    "Only a recorded page load may declare a receipt origin"
            );
        }

        if (historyDisposition == HistoryDisposition.REUSE_EXISTING) {
            if (!ClipHistoryEntry.isValidId(existingHistoryEntryId)) {
                throw new IllegalArgumentException(
                        "A history reopen needs an existing entry ID"
                );
            }
        } else if (existingHistoryEntryId != null || existingHistoryTitle != null) {
            throw new IllegalArgumentException(
                    "Only a history reopen may bind existing metadata"
            );
        }
    }

    static PageLoadRequest preserve(String url, boolean autoClipRequested) {
        return new PageLoadRequest(
                url,
                autoClipRequested,
                HistoryDisposition.PRESERVE,
                null,
                null,
                null
        );
    }

    static PageLoadRequest recorded(
            String url,
            boolean autoClipRequested,
            Origin origin
    ) {
        return new PageLoadRequest(
                url,
                autoClipRequested,
                HistoryDisposition.RECORD_NEW,
                origin,
                null,
                null
        );
    }

    static PageLoadRequest reopenHistory(ClipHistoryEntry entry) {
        Objects.requireNonNull(entry, "entry");
        String resolvedUrl = entry.resolvedUrl();
        String url = resolvedUrl == null || resolvedUrl.isBlank()
                ? entry.originalUrl()
                : resolvedUrl;
        return new PageLoadRequest(
                url,
                false,
                HistoryDisposition.REUSE_EXISTING,
                null,
                entry.id(),
                entry.title()
        );
    }

    HistoryBinding resolveHistory(
            String currentHistoryEntryId,
            String currentHistoryTitle,
            boolean urlCanBeRecorded,
            ReceiptRecorder receiptRecorder
    ) {
        switch (historyDisposition) {
            case RECORD_NEW:
                Objects.requireNonNull(receiptRecorder, "receiptRecorder");
                return new HistoryBinding(
                        urlCanBeRecorded
                                ? receiptRecorder.record(receiptOrigin, url)
                                : null,
                        null
                );
            case REUSE_EXISTING:
                return new HistoryBinding(
                        existingHistoryEntryId,
                        existingHistoryTitle
                );
            case PRESERVE:
                return new HistoryBinding(
                        currentHistoryEntryId,
                        currentHistoryTitle
                );
            default:
                throw new AssertionError(
                        "Unhandled history disposition " + historyDisposition
                );
        }
    }

    String url() {
        return url;
    }

    boolean autoClipRequested() {
        return autoClipRequested;
    }

    HistoryDisposition historyDisposition() {
        return historyDisposition;
    }

    Origin receiptOrigin() {
        return receiptOrigin;
    }

    String existingHistoryEntryId() {
        return existingHistoryEntryId;
    }

    String existingHistoryTitle() {
        return existingHistoryTitle;
    }

    static final class HistoryBinding {
        private final String entryId;
        private final String title;

        private HistoryBinding(String entryId, String title) {
            this.entryId = entryId;
            this.title = title;
        }

        String entryId() {
            return entryId;
        }

        String title() {
            return title;
        }
    }
}
