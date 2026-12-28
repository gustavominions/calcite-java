package calcite.world;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32C;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Ordinary single-file retained-record rewrite. Payloads are never retained in its index. */
final class RescueJournalRetained implements AutoCloseable {
    private static final int BUFFER=64*1024, FRAME=8, BATCH=20, RECORD=15;

    record Expected(long tick,int length,long checksum) {}
    private record Slice(String key,int kind,long tick,long offset,int bytes,int length,long payloadSum,long recordSum,byte[] exactHash) {}
    static final class Piece {
        private final List<Slice> rows;
        private final int bytes;
        private Piece(List<Slice> rows,int bytes){this.rows=List.copyOf(rows);this.bytes=bytes;}
        int bytes(){return bytes;}
        int records(){return rows.size();}
    }
    @FunctionalInterface interface Output { void write(byte[] bytes,int count)throws IOException; }
    static final class CheckpointTooLarge extends IOException{
        private static final long serialVersionUID=1L;
        CheckpointTooLarge(){super("individual journal record exceeds drained checkpoint budget");}
    }

    private final Path path;
    private final long size;
    private final Object fileKey;
    private final FileChannel input;
    private final byte[] copyBuffer=new byte[BUFFER];
    private List<Piece> pieces=List.of();
    private Map<String,Slice> indexed=Map.of();
    private long tick, rewrittenBytes;

    private RescueJournalRetained(Path path,long size,Object fileKey,FileChannel input){
        this.path=path;this.size=size;this.fileKey=fileKey;this.input=input;
    }

    /** Scan only the exact owner extent and header; fail before replacement creation on invalid data. */
    static RescueJournalRetained open(Path path,long size,Object ownerKey,byte[] header,
                                      Map<String,Expected> expected)throws IOException {
        return open(path,size,ownerKey,header,expected,null);
    }

    static RescueJournalRetained open(Path path,long size,Object ownerKey,byte[] header,
                                      Map<String,Expected> expected,byte[] exactSourceHash)throws IOException {
        return open(path,size,ownerKey,header,expected,exactSourceHash,0);
    }

    static RescueJournalRetained openCheckpoint(Path path,long size,Object ownerKey,byte[] header,
                                      Map<String,Expected> expected,byte[] exactSourceHash,int recordLimit)throws IOException{
        if(recordLimit<=0||exactSourceHash==null)throw new IOException("invalid drained checkpoint bound");
        return open(path,size,ownerKey,header,expected,exactSourceHash,recordLimit);
    }

    private static RescueJournalRetained open(Path path,long size,Object ownerKey,byte[] header,
                                      Map<String,Expected> expected,byte[] exactSourceHash,int recordLimit)throws IOException {
        if(path==null||header==null)throw new IOException("missing active journal");
        var attrs=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
        if(!attrs.isRegularFile()||attrs.size()!=size||ownerKey!=null&&!ownerKey.equals(attrs.fileKey()))
            throw new IOException("active journal changed before compaction");
        var input=FileChannel.open(path,StandardOpenOption.READ,NOFOLLOW_LINKS);
        var retained=new RescueJournalRetained(path,size,attrs.fileKey(),input);
        try{
            retained.verifySource();
            retained.index(header,expected,exactSourceHash,recordLimit);
            retained.verifySource();
            return retained;
        }catch(IOException|RuntimeException failure){
            try{input.close();}catch(IOException close){failure.addSuppressed(close);}
            throw failure;
        }
    }

    long tick(){return tick;}
    long rewrittenBytes(){return rewrittenBytes;}
    List<Piece> pieces(){return pieces;}

    void verifySource()throws IOException{
        var attrs=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
        if(!attrs.isRegularFile()||attrs.size()!=size||input.size()!=size||
                fileKey!=null&&!fileKey.equals(attrs.fileKey()))
            throw new IOException("active journal changed during compaction");
    }

    private void index(byte[] header,Map<String,Expected> expected,byte[] exactSourceHash,int recordLimit)throws IOException{
        var scan=new Cursor(input,size,exactSourceHash!=null?RescueJournalFile.sha256():null);
        var actualHeader=new byte[header.length];
        scan.take(actualHeader,actualHeader.length,null,null,null);
        // The owner created these exact bytes, including the format-2 header CRC.
        if(!java.util.Arrays.equals(actualHeader,header))
            throw new IOException("active journal header changed");
        var latest=new LinkedHashMap<String,Slice>();
        byte[] frameHead=new byte[FRAME],batchHead=new byte[BATCH],recordHead=new byte[11],lengthHead=new byte[4];
        var frameFields=ByteBuffer.wrap(frameHead).order(ByteOrder.LITTLE_ENDIAN);
        var batchFields=ByteBuffer.wrap(batchHead).order(ByteOrder.LITTLE_ENDIAN);
        var rowFields=ByteBuffer.wrap(recordHead).order(ByteOrder.LITTLE_ENDIAN);
        var lengthFields=ByteBuffer.wrap(lengthHead).order(ByteOrder.LITTLE_ENDIAN);
        var crc=new CRC32C();var recordCRC=new CRC32C();var payloadCRC=new CRC32C();
        long nextSequence=1;
        while(scan.at()<size){
            scan.take(frameHead,FRAME,null,null,null);
            int body=frameFields.getInt(0),sum=frameFields.getInt(4);
            if(body<BATCH||body>Integer.MAX_VALUE-FRAME||body>size-scan.at())
                throw new IOException("invalid active journal frame length");
            long end=scan.at()+body;
            crc.reset();
            scan.take(batchHead,BATCH,crc,null,null);
            if(batchFields.getLong(0)!=nextSequence++)throw new IOException("active journal sequence changed");
            long batchTick=batchFields.getLong(8);
            if(Long.compareUnsigned(batchTick,tick)>0)tick=batchTick;
            int count=batchFields.getInt(16);
            if(count<0||count>(end-scan.at())/RECORD)
                throw new IOException("invalid active journal record count");
            for(int i=0;i<count;i++){
                long offset=scan.at();
                if(end-offset<RECORD)throw new IOException("short active journal record");
                scan.take(recordHead,recordHead.length,crc,null,null);
                int kind=Byte.toUnsignedInt(recordHead[0]);
                long rowTick=rowFields.getLong(1);
                int keyLength=Short.toUnsignedInt(rowFields.getShort(9));
                if(end-scan.at()<keyLength+4L)throw new IOException("invalid active journal record key length");
                byte[] keyBytes=new byte[keyLength];
                scan.take(keyBytes,keyLength,crc,null,null);
                String key=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(keyBytes)).toString();
                scan.take(lengthHead,lengthHead.length,crc,null,null);
                int length=lengthFields.getInt(0);
                if(length<0||length>end-scan.at())throw new IOException("invalid active journal payload length");
                if(expected.containsKey(key)){
                    recordCRC.reset();payloadCRC.reset();
                    recordCRC.update(recordHead);recordCRC.update(keyBytes);recordCRC.update(lengthHead);
                    var rowHash=exactSourceHash!=null?RescueJournalFile.sha256():null;
                    if(rowHash!=null){rowHash.update(recordHead);rowHash.update(keyBytes);rowHash.update(lengthHead);}
                    byte[] checked=null;
                    if(recordLimit>0){
                        if(length>recordLimit)throw new CheckpointTooLarge();
                        checked=new byte[length];
                    }
                    scan.take(checked,length,crc,recordCRC,payloadCRC,rowHash);
                    if(checked!=null)RescueJournalPlan.validateCheckpointRecord(kind,key,checked);
                    var previous=latest.get(key);
                    if(previous==null||!RescueJournalRotation.spatial(key)
                            ||Long.compareUnsigned(previous.tick(),rowTick)<=0)
                        latest.put(key,new Slice(key,kind,rowTick,offset,Math.toIntExact(scan.at()-offset),
                                length,payloadCRC.getValue(),recordCRC.getValue(),rowHash==null?null:rowHash.digest()));
                }else{
                    if(recordLimit>0)throw new IOException("unexpected history key in drained checkpoint journal");
                    scan.take(null,length,crc,null,null);
                }
            }
            if(scan.at()!=end||(int)crc.getValue()!=sum)throw new IOException("invalid active journal frame checksum or extent");
        }

        if(exactSourceHash!=null&&!Arrays.equals(exactSourceHash,scan.exactHash.digest()))
            throw new IOException("active ordinary journal committed source hash changed before compaction");
        // Validate every retained key before admitting any of its offsets.
        var indexedKeys=new LinkedHashMap<String,Slice>();
        for(var entry:expected.entrySet()){
            var found=latest.get(entry.getKey());var want=entry.getValue();
            if(found==null||found.kind()!=1||found.tick()!=want.tick())
                throw new IOException("missing retained journal record");
            if(found.length()!=want.length()||found.payloadSum()!=want.checksum())
                throw new IOException("retained journal record differs");
            indexedKeys.put(entry.getKey(),found);
        }
        indexed=Map.copyOf(indexedKeys);
        pieces=piecesFor(expected.keySet());
        for(var p:pieces)rewrittenBytes=add(rewrittenBytes,p.bytes());
    }

    RescueJournalFrames.Record checkpointRecord(String key)throws IOException{
        var row=indexed.get(key);
        if(row==null||row.exactHash()==null)throw new IOException("missing exact checkpoint record");
        byte[] payload=new byte[row.length()];
        int head=RECORD+key.getBytes(StandardCharsets.UTF_8).length;
        int[] offset={0};
        copy(new Piece(List.of(row),FRAME+BATCH+row.bytes()),new CRC32C(),(bytes,count)->{
            int skip=Math.min(count,Math.max(0,head-offset[0]));
            if(skip<count)System.arraycopy(bytes,skip,payload,offset[0]+skip-head,count-skip);
            offset[0]+=count;
        });
        if(offset[0]!=head+payload.length)throw new IOException("checkpoint record extent changed");
        return new RescueJournalFrames.Record(row.kind(),row.tick(),key,payload);
    }

    /** Compare the exact encoded latest selected record from this owned
     * extent; no heap materialization of the whole active journal. */
    void verifyExactPayload(String key,byte[] intended)throws IOException{
        verifySource();var before=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
        var row=indexed.get(key);
        if(row==null||row.length()!=intended.length)throw new IOException("pending exact journal record differs");
        byte[] name=key.getBytes(StandardCharsets.UTF_8);
        byte[] header=ByteBuffer.allocate(RECORD+name.length).order(ByteOrder.LITTLE_ENDIAN).put((byte)row.kind())
                .putLong(row.tick()).putShort((short)name.length).put(name).putInt(intended.length).array();
        int[] offset={0};
        copy(new Piece(List.of(row),FRAME+BATCH+row.bytes()),new CRC32C(),(bytes,count)->{
            for(int i=0;i<count;i++){
                int at=offset[0]++;
                if(at>=header.length+intended.length||bytes[i]!=(at<header.length?header[at]:intended[at-header.length]))
                    throw new IOException("pending exact journal record bytes differ");
            }
        });
        verifySource();var after=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
        if(offset[0]!=header.length+intended.length||!before.lastModifiedTime().equals(after.lastModifiedTime()))throw new IOException("pending source journal changed during proof");
    }

    /** A staged base may have interleaved latest keys in two checked files.
     * Reframe exactly the requested source run, without retaining its payloads. */
    List<Piece> piecesFor(Iterable<String> keys)throws IOException{
        var out=new ArrayList<Piece>();var rows=new ArrayList<Slice>();
        long bytes=FRAME+BATCH;
        for(var key:keys){
            var found=indexed.get(key);
            if(found==null)throw new IOException("unindexed retained journal key");
            if(!rows.isEmpty()&&bytes+found.bytes()>RescueJournalWriter.REWRITE_PIECE){
                out.add(new Piece(rows,Math.toIntExact(bytes)));
                rows.clear();bytes=FRAME+BATCH;
            }
            bytes+=found.bytes();
            if(bytes>Integer.MAX_VALUE)throw new IOException("retained journal frame exceeds Java format limits");
            rows.add(found);
        }
        if(!rows.isEmpty())out.add(new Piece(rows,Math.toIntExact(bytes)));
        return List.copyOf(out);
    }

    private static long add(long a,long b)throws IOException{
        try{return Math.addExact(a,b);}catch(ArithmeticException overflow){throw new IOException("journal size exhausted",overflow);}
    }

    /** Exact original record encoding and checksum, read again in bounded pieces. */
    void copy(Piece piece,CRC32C frameCRC,Output output)throws IOException{
        var crc=new CRC32C();
        var buffer=ByteBuffer.wrap(copyBuffer);
        for(var row:piece.rows){
            crc.reset();
            var rowHash=row.exactHash()!=null?RescueJournalFile.sha256():null;
            long at=row.offset();int left=row.bytes();
            while(left>0){
                int count=Math.min(left,copyBuffer.length);
                buffer.clear().limit(count);
                long place=at;
                while(buffer.hasRemaining()){
                    int read=input.read(buffer,place);
                    if(read<=0)throw new IOException("retained journal read made no progress");
                    place+=read;
                }
                crc.update(copyBuffer,0,count);frameCRC.update(copyBuffer,0,count);
                if(rowHash!=null)rowHash.update(copyBuffer,0,count);
                output.write(copyBuffer,count);
                at+=count;left-=count;
            }
            if(crc.getValue()!=row.recordSum()||rowHash!=null&&!Arrays.equals(rowHash.digest(),row.exactHash()))
                throw new IOException("retained journal record changed during copy");
        }
    }

    /** A small buffered cursor, updating checksums for only the bytes consumed. */
    private static final class Cursor {
        private final FileChannel input;
        private final long end;
        private final byte[] bytes=new byte[BUFFER];
        private final ByteBuffer buffer=ByteBuffer.wrap(bytes);
        private int next,limit;
        private long at;
        private final MessageDigest exactHash;
        Cursor(FileChannel input,long end,MessageDigest exactHash){this.input=input;this.end=end;this.exactHash=exactHash;}
        long at(){return at;}
        void take(byte[] into,int count,CRC32C a,CRC32C b,CRC32C c)throws IOException {
            take(into,count,a,b,c,null);
        }
        void take(byte[] into,int count,CRC32C a,CRC32C b,CRC32C c,MessageDigest rowHash)throws IOException {
            if(count<0||count>end-at)throw new IOException("short active journal");
            int copied=0;
            while(copied<count){
                if(next==limit)fill();
                int n=Math.min(count-copied,limit-next);
                if(into!=null)System.arraycopy(bytes,next,into,copied,n);
                if(a!=null)a.update(bytes,next,n);
                if(b!=null)b.update(bytes,next,n);
                if(c!=null)c.update(bytes,next,n);
                if(exactHash!=null)exactHash.update(bytes,next,n);
                if(rowHash!=null)rowHash.update(bytes,next,n);
                next+=n;copied+=n;at+=n;
            }
        }
        private void fill()throws IOException{
            buffer.clear().limit((int)Math.min(bytes.length,end-at));
            int n=input.read(buffer,at);
            if(n<=0)throw new IOException("journal read made no progress");
            next=0;limit=n;
        }
    }
    @Override public void close()throws IOException{input.close();}
}
