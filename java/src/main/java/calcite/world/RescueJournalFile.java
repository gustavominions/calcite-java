package calcite.world;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

/** Single-owner format-2 journal file. An uncertain write permanently fences this handle. */
final class RescueJournalFile implements AutoCloseable {
    private final FileChannel channel;
    private long sequence = 1;
    private boolean failed;

    private RescueJournalFile(FileChannel channel) {
        this.channel = channel;
    }

    /** Create a new journal without replacing any existing file. */
    static RescueJournalFile create(Path path, RescueJournalFrames.Header header) throws IOException {
        return create(path,header,false);
    }

    /** Only a refused open, before any journal bytes are attempted, can defer compaction. */
    static final class OpenRefused extends IOException {
        private static final long serialVersionUID=1L;
        OpenRefused(IOException cause){super(cause.getMessage(),cause);}
    }

    static RescueJournalFile createForCompaction(Path path,RescueJournalFrames.Header header)throws IOException{
        return create(path,header,true);
    }

    private static RescueJournalFile create(Path path,RescueJournalFrames.Header header,boolean classifyOpen)throws IOException{
        byte[] start = RescueJournalWriter.start(header);
        FileChannel channel;
        try{
            channel=FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE,
                    LinkOption.NOFOLLOW_LINKS);
        }catch(IOException refused){
            if(classifyOpen)throw new OpenRefused(refused);
            throw refused;
        }
        var journal = new RescueJournalFile(channel);
        try {
            journal.writeDurably(start);
            return journal;
        } catch (IOException | RuntimeException failure) {
            try { channel.close(); } catch (IOException close) { failure.addSuppressed(close); }
            throw failure;
        }
    }

    synchronized void append(long tick, List<RescueJournalFrames.Record> records) throws IOException {
        if (failed || !channel.isOpen()) throw new IOException("journal is closed or has an uncertain write");
        if(sequence==0)throw new IOException("journal sequence exhausted");
        byte[] frame = RescueJournalWriter.frame(sequence, tick, records);
        writeDurably(frame);
        sequence++;
    }

    private void writeDurably(byte[] bytes) throws IOException {
        // A failed write or force may have left a partial frame on disk.
        failed = true;
        var buffer = ByteBuffer.wrap(bytes);
        while (buffer.hasRemaining())
            if(channel.write(buffer)<=0)throw new IOException("journal write made no progress");
        channel.force(true);
        failed = false;
    }

    @Override public synchronized void close() throws IOException {
        channel.close();
    }
}
