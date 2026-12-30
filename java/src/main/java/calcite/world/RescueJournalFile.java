package calcite.world;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.channels.ClosedChannelException;
import java.nio.file.LinkOption;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Objects;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.zip.CRC32C;

/** Single-owner format-2 journal file. An uncertain write fences unless the
 * bounded ordinary same-descriptor exact reissue can prove and force it. */
final class RescueJournalFile implements AutoCloseable {
    private final FileChannel channel;
    private final Path path;
    private final Object fileKey;
    private MessageDigest committed;
    private long durableEnd;
    private record RetainedProof(long offset,byte[] header,int bodyLength,byte[] bodyHash){}
    private List<RetainedProof> pendingProof;
    private byte[] pendingHeader;
    private long sequence = 1;
    private boolean failed;
    private byte[] rewriteBuffer;
    private boolean rewriteStage,rewriteForced;
    private java.nio.file.attribute.FileTime rewriteForcedTime;
    private boolean rewriteProof;

    enum AppendPhase { PREFIX, BEFORE_FORCE }
    @FunctionalInterface interface AppendWitness {
        void observe(AppendPhase phase,int attempt,FileChannel held,long offset,byte[] exactFrame)throws IOException;
    }
    private AppendWitness appendWitness;

    private RescueJournalFile(Path path,FileChannel channel,boolean ordinary,boolean prepareOrdinary)throws IOException {
        this.path=path.toAbsolutePath().normalize();
        this.channel=channel;
        var attrs=Files.readAttributes(this.path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        if(!attrs.isRegularFile())throw new IOException("created journal is not an owned regular file");
        fileKey=attrs.fileKey();
        // A streamed retained/compaction history has its own source and
        // publication fences. Do not invent a retry proof for that handle.
        committed=ordinary&&fileKey!=null?sha256():null;
        pendingProof=prepareOrdinary&&fileKey!=null?new ArrayList<>():null;
    }

    synchronized void observeRecoverableAppend(AppendWitness witness)throws IOException{
        if(failed||!channel.isOpen()||appendWitness!=null)throw new IOException("journal append witness is not owned");
        appendWitness=Objects.requireNonNull(witness);
    }

    static MessageDigest sha256(){
        try{return MessageDigest.getInstance("SHA-256");}
        catch(NoSuchAlgorithmException missing){throw new AssertionError(missing);}
    }

    /** Create a new journal without replacing any existing file. */
    static RescueJournalFile create(Path path, RescueJournalFrames.Header header) throws IOException {
        return create(path,header,false,false);
    }

    /** Only a refused open, before any journal bytes are attempted, can defer compaction. */
    static final class OpenRefused extends IOException {
        private static final long serialVersionUID=1L;
        OpenRefused(IOException cause){super(cause.getMessage(),cause);}
    }

    static RescueJournalFile createForCompaction(Path path,RescueJournalFrames.Header header)throws IOException{
        return create(path,header,true,false);
    }

    static RescueJournalFile createForOrdinaryCompaction(Path path,RescueJournalFrames.Header header)throws IOException{
        return create(path,header,true,true);
    }

    /** The active unnamed metadata journal tracks exact committed bytes,
     * but retains the existing non-recoverable append path while held. */
    static RescueJournalFile createForHeldOrdinaryMetadata(Path path,RescueJournalFrames.Header header)throws IOException{
        return create(path,header,true,false,true);
    }

    private static RescueJournalFile create(Path path,RescueJournalFrames.Header header,boolean classifyOpen,boolean prepareOrdinary)throws IOException{
        return create(path,header,classifyOpen,prepareOrdinary,!classifyOpen);
    }

    private static RescueJournalFile create(Path path,RescueJournalFrames.Header header,boolean classifyOpen,boolean prepareOrdinary,boolean trackCommitted)throws IOException{
        byte[] start = RescueJournalWriter.start(header);
        FileChannel channel;
        try{
            channel=FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.READ,StandardOpenOption.WRITE,
                    LinkOption.NOFOLLOW_LINKS);
        }catch(IOException refused){
            if(classifyOpen)throw new OpenRefused(refused);
            throw refused;
        }
        try {
            var journal = new RescueJournalFile(path,channel,trackCommitted,prepareOrdinary);
            journal.writeDurably(start);
            journal.committed(start);
            if(journal.pendingProof!=null)journal.pendingHeader=start;
            return journal;
        } catch (IOException | RuntimeException failure) {
            try { channel.close(); } catch (IOException close) { failure.addSuppressed(close); }
            throw failure;
        }
    }

    /** CAL-3206 ordinary rewrite beside its final name. A refused create
     * never removes a preexisting stage. Only one final data force is needed. */
    static RescueJournalFile createRewriteStage(Path target,RescueJournalFrames.Header header,int piece)throws IOException{
        Path stage=target.resolveSibling(target.getFileName()+".tmp");
        if(!Files.notExists(target,LinkOption.NOFOLLOW_LINKS))
            throw new IOException("ordinary rewrite target is not absent");
        FileChannel channel;
        try{channel=FileChannel.open(stage,StandardOpenOption.CREATE_NEW,StandardOpenOption.READ,
                StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);}
        catch(IOException refused){throw new OpenRefused(refused);}
        RescueJournalFile writer=null;
        try{
            writer=new RescueJournalFile(stage,channel,false,true);
            writer.rewriteStage=true;
            if(writer.fileKey==null)throw new IOException("ordinary rewrite stage identity unavailable");
            writer.rewriteBuffer=new byte[Math.max(28,Math.min(piece,1<<20))];
            byte[] start=RescueJournalWriter.start(header);
            writer.pendingHeader=start;writer.failed=true;
            writer.writeBytes(start,start.length);writer.failed=false;
            return writer;
        }catch(IOException|RuntimeException failure){
            try{if(writer==null)channel.close();else writer.close();}
            catch(IOException close){failure.addSuppressed(close);}
            throw failure;
        }
    }

    synchronized Path rewriteStagePath()throws IOException{
        if(!rewriteStage)throw new IOException("not an ordinary rewrite stage");
        return path;
    }

    /** Each frame is bounded by the ordinary piece except a single larger
     * record. Coalesce small records and checksum from the actual streamed
     * bytes. An unverified frame is only ever in the private stage. */
    synchronized void appendRewritePiece(long tick,RescueJournalRetained source,RescueJournalRetained.Piece piece)throws IOException{
        if(!rewriteStage||rewriteBuffer==null||failed||!channel.isOpen()||pendingProof==null||sequence==0)
            throw new IOException("ordinary rewrite stage is not writable");
        long start=channel.position();
        byte[] head=ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN).putInt(0).putInt(0)
                .putLong(sequence).putLong(tick).putInt(piece.records()).array();
        var crc=new CRC32C();crc.update(head,8,20);var body=sha256();
        failed=true;System.arraycopy(head,0,rewriteBuffer,0,head.length);
        int[] used={head.length};
        source.copy(piece,crc,(bytes,count)->{
            body.update(bytes,0,count);
            for(int at=0;at<count;){
                int n=Math.min(count-at,rewriteBuffer.length-used[0]);
                System.arraycopy(bytes,at,rewriteBuffer,used[0],n);at+=n;used[0]+=n;
                if(used[0]==rewriteBuffer.length){writeBytes(rewriteBuffer,used[0]);used[0]=0;}
            }
        });
        if(channel.position()+used[0]-start!=piece.bytes())throw new IOException("rewrite piece extent differs");
        var fields=ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);
        fields.putInt(0,piece.bytes()-8).putInt(4,(int)crc.getValue());
        if(channel.position()==start){
            System.arraycopy(head,0,rewriteBuffer,0,head.length);
            writeBytes(rewriteBuffer,used[0]);
        }else{
            if(used[0]>0)writeBytes(rewriteBuffer,used[0]);
            // Length/checksum patch only after the complete retained payload
            // has passed its CRC and exact selected row proof.
            var patch=ByteBuffer.wrap(head,0,8);long at=start;
            while(patch.hasRemaining()){
                int n=channel.write(patch,at);if(n<=0)throw new IOException("rewrite frame patch stalled");at+=n;
            }
        }
        pendingProof.add(new RetainedProof(start,head,piece.bytes()-head.length,body.digest()));
        sequence++;failed=false;
    }

    /** Actual complete-extent force before the stage can acquire a new
     * journal name. The exact framed write proof follows the same inode
     * to its final descriptor and is verified once before any old removal. */
    synchronized void finishRewrite(long extent)throws IOException{
        if(!rewriteStage||failed||pendingProof==null||channel.position()!=extent)
            throw new IOException("ordinary rewrite stage extent differs");
        var before=owned();if(before.size()!=extent||channel.size()!=extent)throw new IOException("ordinary rewrite stage extent changed");
        channel.force(true);
        var after=owned();
        if(after.size()!=extent||!before.lastModifiedTime().equals(after.lastModifiedTime()))throw new IOException("ordinary rewrite stage changed during force");
        rewriteForced=true;rewriteForcedTime=after.lastModifiedTime();rewriteBuffer=null;
    }

    /** Publish only a new sibling name, never replace an existing journal.
     * Reopen the exact staged inode using the final name (important for the
     * subsequent same-descriptor ordinary append and Windows delete sharing). */
    @FunctionalInterface interface RewriteLinkWitness{void linked(Path staged,Path target)throws IOException;}
    static final class RewriteLinkUnsupported extends IOException{
        private static final long serialVersionUID=1L;
        RewriteLinkUnsupported(Throwable cause){super("ordinary atomic new-name link unsupported",cause);}
    }
    synchronized RescueJournalFile publishRewrite(Path target,long extent,RewriteLinkWitness witness)throws IOException{
        target=target.toAbsolutePath().normalize();
        if(!rewriteStage||!rewriteForced||failed||pendingProof==null||!path.equals(
                target.resolveSibling(target.getFileName()+".tmp"))||channel.position()!=extent||
                !Files.notExists(target,LinkOption.NOFOLLOW_LINKS))
            throw new IOException("ordinary rewrite publication receipt changed");
        var before=owned();
        if(before.size()!=extent||!before.lastModifiedTime().equals(rewriteForcedTime))
            throw new IOException("ordinary rewrite changed before publication");
        var proof=pendingProof;var header=pendingHeader;
        long nextSequence=sequence;
        channel.close();
        // Atomically create the new name without replacement. Java's
        // ATOMIC_MOVE may overwrite an intervening foreign destination.
        // On an owned same-directory regular file link+unlink has the
        // native new-name effect; durability of both names is fenced by
        // the caller before any prior journal is retired.
        try{Files.createLink(target,path);}
        catch(IOException|UnsupportedOperationException refused){
            String why=refused instanceof FileSystemException fs?fs.getReason():refused.getMessage();
            boolean unsupported=refused instanceof UnsupportedOperationException||why!=null&&(
                    why.equalsIgnoreCase("Operation not supported")||why.equalsIgnoreCase("The request is not supported")||
                    why.equalsIgnoreCase("Function not implemented"));
            // Only a definite unsupported operation with the still-absent
            // new name and exact stage may use the former strict writer.
            var held=owned();
            if(unsupported&&Files.notExists(target,LinkOption.NOFOLLOW_LINKS)&&held.size()==extent&&
                    held.lastModifiedTime().equals(rewriteForcedTime))throw new RewriteLinkUnsupported(refused);
            throw refused;
        }
        var after=Files.readAttributes(target,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        var staged=owned();
        if(!after.isRegularFile()||!fileKey.equals(after.fileKey())||after.size()!=extent||
                !after.lastModifiedTime().equals(rewriteForcedTime)||staged.size()!=extent||
                !staged.lastModifiedTime().equals(rewriteForcedTime))
            throw new IOException("ordinary rewrite published inode differs");
        if(witness!=null){
            witness.linked(path,target);
            var a=Files.readAttributes(target,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);var b=owned();
            if(!a.isRegularFile()||!fileKey.equals(a.fileKey())||a.size()!=extent||b.size()!=extent||
                    !a.lastModifiedTime().equals(rewriteForcedTime)||!b.lastModifiedTime().equals(rewriteForcedTime))
                throw new IOException("ordinary rewrite linked names changed");
        }
        Files.delete(path);rewriteStage=false;
        if(!Files.notExists(path,LinkOption.NOFOLLOW_LINKS))throw new IOException("ordinary rewrite stage name remains");
        var reopened=FileChannel.open(target,StandardOpenOption.READ,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
        try{
            var writer=new RescueJournalFile(target,reopened,false,false);
            if(!fileKey.equals(writer.fileKey))throw new IOException("ordinary rewrite reopened a different inode");
            writer.pendingProof=proof;writer.pendingHeader=header;writer.sequence=nextSequence;writer.rewriteProof=true;
            reopened.position(extent);return writer;
        }catch(IOException|RuntimeException failure){
            try{reopened.close();}catch(IOException close){failure.addSuppressed(close);}throw failure;
        }
    }

    synchronized void append(long tick, List<RescueJournalFrames.Record> records) throws IOException {
        append(tick,records,false);
    }
    /** Ordinary live saver only: on a recognized transient refusal, reissue
     * the very same complete payload at its original committed offset once. */
    synchronized void appendRecoverable(long tick,List<RescueJournalFrames.Record> records)throws IOException{
        append(tick,records,true);
    }
    private void append(long tick,List<RescueJournalFrames.Record> records,boolean recoverable)throws IOException{
        if (failed || !channel.isOpen()) throw new IOException("journal is closed or has an uncertain write");
        if(sequence==0)throw new IOException("journal sequence exhausted");
        byte[] frame=RescueJournalWriter.frame(sequence,tick,records);
        boolean eligible=recoverable&&committed!=null;
        long offset=eligible?channel.position():0;
        if(eligible&&offset!=durableEnd)throw new IOException("ordinary journal cursor differs from committed extent");
        try{writeDurably(frame,eligible?appendWitness:null,1,offset);}
        catch(IOException first){
            if(!eligible||!transientRefusal(first)||!channel.isOpen())throw first;
            try{
                // No truncation, new filename, force-only retry or guessed
                // position. Verify the complete committed prefix and actual
                // possibly partial suffix on this same held descriptor.
                verifyReissue(frame,offset,false);
            }catch(IOException refused){first.addSuppressed(refused);throw first;}
            try{
                channel.position(offset);
                writeDurably(frame,appendWitness,2,offset);
                // Verify exact complete reissued framed extent after its
                // actual metadata force, before publishing sequence state.
                failed=true;
                verifyReissue(frame,offset,true);
                failed=false;
            }catch(IOException retry){failed=true;retry.addSuppressed(first);throw retry;}
        }
        committed(frame);sequence++;
    }

    private void committed(byte[] raw){
        if(committed!=null)committed.update(raw);
        durableEnd+=raw.length;
    }

    static boolean transientRefusal(IOException failure){
        if(failure instanceof ClosedChannelException||failure instanceof InterruptedIOException||Thread.currentThread().isInterrupted())return false;
        String reason=failure instanceof FileSystemException fs?fs.getReason():failure.getMessage();
        return reason!=null&&(reason.equalsIgnoreCase("Resource temporarily unavailable")
                ||reason.equalsIgnoreCase("No space left on device")
                ||reason.equalsIgnoreCase("Disk quota exceeded")
                ||reason.equalsIgnoreCase("There is not enough space on the disk")
                ||reason.equalsIgnoreCase("The device is not ready"));
    }

    private BasicFileAttributes owned()throws IOException{
        var attrs=Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        if(!attrs.isRegularFile()||fileKey==null||!fileKey.equals(attrs.fileKey()))
            throw new IOException("ordinary journal reissue path identity changed");
        return attrs;
    }

    private void verifyReissue(byte[] intended,long offset,boolean completed)throws IOException{
        if(!channel.isOpen()||offset!=durableEnd||committed==null)
            throw new IOException("ordinary journal reissue has no committed descriptor proof");
        var prior=owned();long size=channel.size(),suffix=size-offset;
        if(prior.size()!=size||suffix<0||suffix>intended.length||completed&&suffix!=intended.length)
            throw new IOException("ordinary journal reissue extent differs from intended frame");
        byte[] known;
        try{known=((MessageDigest)committed.clone()).digest();}
        catch(CloneNotSupportedException unsupported){throw new IOException("ordinary journal committed hash unavailable",unsupported);}
        var observed=sha256();var buffer=ByteBuffer.allocate(64<<10);
        for(long at=0;at<offset;){
            int n=(int)Math.min(buffer.capacity(),offset-at);buffer.clear().limit(n);
            readExact(buffer,at);observed.update(buffer.array(),0,n);at+=n;
        }
        if(!Arrays.equals(known,observed.digest()))throw new IOException("ordinary journal reissue committed prefix changed");
        for(int at=0;at<suffix;){
            int n=(int)Math.min(buffer.capacity(),suffix-at);buffer.clear().limit(n);
            readExact(buffer,offset+at);
            if(!Arrays.equals(buffer.array(),0,n,intended,at,at+n))
                throw new IOException("ordinary journal reissue suffix isn't exact intended prefix");
            at+=n;
        }
        var after=owned();
        if(after.size()!=size||channel.size()!=size||!after.lastModifiedTime().equals(prior.lastModifiedTime()))
            throw new IOException("ordinary journal reissue input changed during proof");
    }

    private void readExact(ByteBuffer buffer,long position)throws IOException{
        while(buffer.hasRemaining()){
            int n=channel.read(buffer,position);
            if(n<=0)throw new IOException("ordinary journal reissue physical prefix read stalled");
            position+=n;
        }
    }

    /** Return only the exact existing committed chain captured by this owner. */
    synchronized byte[] committedSourceHash(long extent,Object ownerKey)throws IOException{
        if(committed==null)return null;
        if(failed||!channel.isOpen()||extent!=durableEnd||channel.position()!=extent||!Objects.equals(fileKey,ownerKey))
            throw new IOException("ordinary compaction source does not match committed descriptor");
        try{return ((MessageDigest)committed.clone()).digest();}
        catch(CloneNotSupportedException unsupported){return null;}
    }

    /** No proof is published until the complete exact successor and its name
     * have actually been forced, the original retained source checked, and
     * every framed byte is independently checked on this same descriptor. */
    synchronized void activateCompactedOrdinary(long extent,Object ownerKey)throws IOException{
        if(pendingProof==null)return;
        if(failed||!channel.isOpen()||!Objects.equals(fileKey,ownerKey)||channel.position()!=extent||
                sequence!=pendingProof.size()+1L)throw new IOException("ordinary compacted successor lacks held proof");
        var before=owned();
        if(before.size()!=extent||channel.size()!=extent)throw new IOException("ordinary compacted extent changed");
        var next=sha256();var buffer=ByteBuffer.allocate(rewriteProof?1<<20:64<<10);
        long at=checkExact(next,pendingHeader,buffer,0);
        for(var frame:pendingProof){
            if(frame.offset()!=at)throw new IOException("ordinary compacted frame offset changed");
            at=checkExact(next,frame.header(),buffer,at);
            var body=sha256();int left=frame.bodyLength();
            while(left>0){
                int n=Math.min(left,buffer.capacity());buffer.clear().limit(n);readExact(buffer,at);
                next.update(buffer.array(),0,n);body.update(buffer.array(),0,n);at+=n;left-=n;
            }
            if(!Arrays.equals(body.digest(),frame.bodyHash()))throw new IOException("ordinary compacted exact retained body changed");
        }
        var after=owned();
        if(at!=extent||after.size()!=extent||channel.size()!=extent||!after.lastModifiedTime().equals(before.lastModifiedTime()))
            throw new IOException("ordinary compacted successor changed during proof");
        pendingHeader=null;pendingProof=null;committed=next;durableEnd=extent;
    }

    private long checkExact(MessageDigest next,byte[] expected,ByteBuffer buffer,long at)throws IOException{
        for(int offset=0;offset<expected.length;){
            int n=Math.min(expected.length-offset,buffer.capacity());buffer.clear().limit(n);readExact(buffer,at);
            if(!Arrays.equals(buffer.array(),0,n,expected,offset,offset+n))
                throw new IOException("ordinary compacted exact frame/header changed");
            next.update(buffer.array(),0,n);offset+=n;at+=n;
        }
        return at;
    }

    /** CAL-3206: write a checked ordinary piece directly from the retained source offsets. */
    synchronized void appendRetained(long tick,RescueJournalRetained source,RescueJournalRetained.Piece piece)
            throws IOException {
        if(failed||!channel.isOpen())throw new IOException("journal is closed or has an uncertain write");
        if(sequence==0)throw new IOException("journal sequence exhausted");
        committed=null;
        long start=channel.position();
        var head=ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN);
        // Zero length is deliberately not a frame, even if a placeholder CRC happened to match.
        head.putInt(0).putInt(0).putLong(sequence).putLong(tick).putInt(piece.records());
        var crc=new CRC32C();crc.update(head.array(),8,20);
        // The old journal remains until every frame, including its patched checksum, is forced.
        // A failure after the placeholder/header leaves only an uncertain replacement.
        failed=true;
        writeBytes(head.array(),head.capacity());
        var bodyHash=pendingProof!=null?sha256():null;
        source.copy(piece,crc,(bytes,count)->{
            if(bodyHash!=null)bodyHash.update(bytes,0,count);
            writeBytes(bytes,count);
        });
        if(channel.position()-start!=piece.bytes())throw new IOException("retained frame extent differs");
        // Publish length last, only after the source checks and checksum are complete.
        patchInt(start+4,(int)crc.getValue());
        patchInt(start,piece.bytes()-8);
        channel.force(true);
        if(pendingProof!=null){
            head.putInt(0,piece.bytes()-8).putInt(4,(int)crc.getValue());
            pendingProof.add(new RetainedProof(start,head.array(),piece.bytes()-head.capacity(),bodyHash.digest()));
        }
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

    private void writeDurably(byte[] bytes)throws IOException{writeDurably(bytes,null,1,0);}
    private void writeDurably(byte[] bytes,AppendWitness witness,int attempt,long offset)throws IOException {
        // A failed write or force may have left a partial frame on disk.
        failed=true;
        var buffer=ByteBuffer.wrap(bytes);
        if(witness!=null){
            // Package-private fixture hook follows a real physical prefix
            // write; production does not split or simulate a write.
            buffer.limit(Math.min(37,bytes.length));
            writeBuffer(buffer);
            buffer.limit(bytes.length);
            witness.observe(AppendPhase.PREFIX,attempt,channel,offset,bytes.clone());
        }
        writeBuffer(buffer);
        if(witness!=null)witness.observe(AppendPhase.BEFORE_FORCE,attempt,channel,offset,bytes.clone());
        channel.force(true);
        failed=false;
    }
    private void writeBuffer(ByteBuffer buffer)throws IOException{
        while(buffer.hasRemaining())if(channel.write(buffer)<=0)throw new IOException("journal write made no progress");
    }

    @Override public synchronized void close() throws IOException {
        channel.close();
        // Only our exact still-owned unpublished sibling may be removed.
        // Unknown/replaced stage names and any final journal are untouched.
        if(rewriteStage&&fileKey!=null&&Files.exists(path,LinkOption.NOFOLLOW_LINKS)){
            var found=Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
            if(found.isRegularFile()&&fileKey.equals(found.fileKey()))Files.delete(path);
        }
    }
}
