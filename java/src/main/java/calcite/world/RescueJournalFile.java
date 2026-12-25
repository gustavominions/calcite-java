package calcite.world;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.zip.CRC32C;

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

    /** CAL-3206: write a checked ordinary piece directly from the retained source offsets. */
    synchronized void appendRetained(long tick,RescueJournalRetained source,RescueJournalRetained.Piece piece)
            throws IOException {
        if(failed||!channel.isOpen())throw new IOException("journal is closed or has an uncertain write");
        if(sequence==0)throw new IOException("journal sequence exhausted");
        long start=channel.position();
        var head=ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN);
        // Zero length is deliberately not a frame, even if a placeholder CRC happened to match.
        head.putInt(0).putInt(0).putLong(sequence).putLong(tick).putInt(piece.records());
        var crc=new CRC32C();crc.update(head.array(),8,20);
        // The old journal remains until every frame, including its patched checksum, is forced.
        // A failure after the placeholder/header leaves only an uncertain replacement.
        failed=true;
        writeBytes(head.array(),head.capacity());
        source.copy(piece,crc,this::writeBytes);
        if(channel.position()-start!=piece.bytes())throw new IOException("retained frame extent differs");
        // Publish length last, only after the source checks and checksum are complete.
        patchInt(start+4,(int)crc.getValue());
        patchInt(start,piece.bytes()-8);
        channel.force(true);
        sequence++;failed=false;
    }

    private void patchInt(long place,int value)throws IOException{
        var encoded=ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value);
        encoded.flip();
        while(encoded.hasRemaining()){
            int n=channel.write(encoded,place);
            if(n<=0)throw new IOException("journal frame header write made no progress");
            place+=n;
        }
    }

    private void writeBytes(byte[] bytes,int count)throws IOException{
        var buffer=ByteBuffer.wrap(bytes,0,count);
        while(buffer.hasRemaining())
            if(channel.write(buffer)<=0)throw new IOException("journal write made no progress");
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
