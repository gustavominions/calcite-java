package calcite.world;

/** The selected historical chunk fix rejects the data rather than leaving it unread. */
public final class HistoricalChunkLoadFailure extends IllegalArgumentException {
    HistoricalChunkLoadFailure(String message) { super(message); }
}
