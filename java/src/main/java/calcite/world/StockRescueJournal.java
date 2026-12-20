package calcite.world;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** One format-2 journal file. The caller owns the save and its journal directory exclusively. */
final class StockRescueJournal implements AutoCloseable {
    private final FileChannel file;
    private final StockRescueJournalBatch batches = new StockRescueJournalBatch();
    private long size;
    private boolean uncertain;

    private StockRescueJournal(FileChannel file, long size) {
        this.file = file;
        this.size = size;
    }

    /** Publish a new ordinal without replacing an older file. No compaction or retirement here. */
    static StockRescueJournal start(Path directory, long ordinal, RescueJournalFrames.Header header)
            throws IOException {
        if (ordinal == 0) throw new IllegalArgumentException("expected a positive journal ordinal");
        if (!Files.isDirectory(directory, NOFOLLOW_LINKS))
            throw new IOException("expected an owned journal directory");
        var name = directory.resolve("journal-" + Long.toUnsignedString(ordinal) + ".bin");
        var head = RescueJournalFrames.fileStart(header);
        var temp = Files.createTempFile(directory, ".journal-", ".tmp");
        FileChannel file = null;
        try {
            file = FileChannel.open(temp, StandardOpenOption.WRITE, NOFOLLOW_LINKS);
            write(file, 0, head);
            file.force(true);
            Files.createLink(name, temp);
            Files.delete(temp);
            try (var parent = FileChannel.open(directory, StandardOpenOption.READ, NOFOLLOW_LINKS)) {
                parent.force(true);
            }
            return new StockRescueJournal(file, head.length);
        } catch (IOException | RuntimeException failure) {
            if (file != null) {
                try { file.close(); }
                catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            }
            try { Files.deleteIfExists(temp); }
            catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    /** One frame and one sync. After an uncertain write, keep the file for recovery. */
    boolean append(long tick, List<StockRescueJournalBatch.Entry> records) throws IOException {
        if (uncertain || !file.isOpen()) throw new IOException("journal cannot accept another batch");
        var pending = batches.prepare(tick, records);
        if (pending == null) return false;
        var bytes = pending.bytes();
        long end;
        try { end = Math.addExact(size, bytes.length); }
        catch (ArithmeticException overflow) {
            batches.discard(pending);
            throw new IOException("journal size exhausted", overflow);
        }
        uncertain = true;
        write(file, size, bytes);
        file.force(true);
        batches.appended(pending);
        size = end;
        uncertain = false;
        return true;
    }

    private static void write(FileChannel file, long offset, byte[] bytes) throws IOException {
        var buffer = ByteBuffer.wrap(bytes);
        while (buffer.hasRemaining()) {
            int written = file.write(buffer, offset);
            if (written <= 0) throw new IOException("journal write made no progress");
            offset += written;
        }
    }

    @Override public void close() throws IOException { file.close(); }
}
