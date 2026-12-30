package calcite.world;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** CAL-3208: only observe an independently readable strictly newer inline
 * stock terrain slot with a wholly out-of-range unrelated allocation.
 * No repair, write, force, allocation reuse or external sidecar. */
final class DamagedOversizedTerrainObservation {
    private static final int SECTOR=4096,HEADER=8192,SLOTS=1024;
    // A bounded ordinary file observation, not a general damaged MCA salvage.
    private static final long MAX_REGION=64L<<20;
    record Witness(Map<String,String> rows,Object identity,FileTime modified,long length){
        Witness { rows=Map.copyOf(rows); }
    }
    private DamagedOversizedTerrainObservation(){}
    static boolean marked(String value){return value!=null&&value.startsWith("damaged:");}

    static Witness capture(Path path,String folder,List<RescueJournalPlan.RegionEdit> edits)throws IOException{
        if(edits.isEmpty())throw new IOException("damaged observed terrain has no selected rows");
        var before=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
        if(!before.isRegularFile()||before.fileKey()==null||before.size()<HEADER||before.size()>MAX_REGION)
            throw new IOException("damaged observed terrain requires a bounded existing complete header and identity");
        StockRescueReplay.requireUnshared(path);
        try(var channel=FileChannel.open(path,StandardOpenOption.READ,NOFOLLOW_LINKS)){
            if(channel.size()!=before.size())throw new IOException("damaged observed terrain extent changed");
            var head=ByteBuffer.allocate(HEADER);read(channel,head,0);byte[] header=head.array();
            var used=new BitSet();used.set(0,2);var invalid=new BitSet();
            long sectors=(before.size()+SECTOR-1)/SECTOR;
            for(int i=0;i<SLOTS;i++){
                int loc=head.getInt(i*4);if(loc==0)continue;
                int first=loc>>>8,count=loc&255;
                if(first<2||count==0)throw new IOException("damaged observed terrain has bad header/size allocation");
                if((long)first*SECTOR>=before.size()){
                    invalid.set(i);continue; // wholly beyond every physical sector
                }
                int occupied=used.nextSetBit(first);
                if(first+count>sectors||occupied>=0&&occupied<first+count)
                    throw new IOException("damaged observed terrain has partial/overlapping allocation");
                used.set(first,first+count);
            }
            if(invalid.isEmpty())throw new IOException("damaged observed terrain has no independent out-of-range neighbor");
            var selected=new LinkedHashMap<String,byte[]>();var positions=new HashMap<String,ChunkPos>();
            var physicalSlots=new BitSet();
            for(var edit:edits){
                var at=edit.position();var key=RescueJournalPlan.terrainKey(folder,at);
                if(!RescueJournalPlan.mixedOversizedTerrainKey(key)||!edit.newestOversized()||edit.delete()||
                        !path.getFileName().toString().equals(at.regionFilename())||!Files.notExists(path.resolveSibling(at.externalFilename()),NOFOLLOW_LINKS))
                    throw new IOException("damaged observed terrain requires only newest oversized inline selected slots");
                int slot=(at.x()&31)+((at.z()&31)<<5);
                int loc=head.getInt(slot*4);
                if(loc==0||invalid.get(slot)||physicalSlots.get(slot))
                    throw new IOException("damaged observed terrain target slot missing/damaged/duplicated");
                physicalSlots.set(slot);
                byte[] raw=inline(channel,loc,before.size());
                RescueJournalPlan.validateRetainedTerrain(at,raw);
                if(!StockRescueReplay.newerSavedTerrain(at,raw,edit.payload()))
                    throw new IOException("damaged observed terrain selected current is not strictly newer");
                selected.put(key,sha().digest(raw));positions.put(key,at);
            }
            var hash=sha();var buf=ByteBuffer.allocate(64<<10);
            for(long at=0;at<before.size();){
                int n=(int)Math.min(buf.capacity(),before.size()-at);buf.clear().limit(n);
                read(channel,buf,at);hash.update(buf.array(),0,n);at+=n;
            }
            byte[] complete=hash.digest();
            var now=ByteBuffer.allocate(HEADER);read(channel,now,0);
            if(!Arrays.equals(header,now.array()))throw new IOException("damaged observed terrain raw header changed");
            var rows=new LinkedHashMap<String,String>();
            for(var entry:selected.entrySet()){
                var at=positions.get(entry.getKey());int slot=(at.x()&31)+((at.z()&31)<<5);
                byte[] raw=inline(channel,head.getInt(slot*4),before.size());
                if(!Arrays.equals(entry.getValue(),sha().digest(raw))||
                        !Files.notExists(path.resolveSibling(at.externalFilename()),NOFOLLOW_LINKS))
                    throw new IOException("damaged observed terrain selected raw body changed");
                // The persisted mixed-slot family binds the COMPLETE original
                // MCA as well as the selected position and signed raw time.
                var row=sha();row.update("calcite-oversized-damaged-inline-v1".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                row.update(complete);row.update(ByteBuffer.allocate(12).putInt(at.x()).putInt(at.z())
                        .putInt(head.getInt(SECTOR+slot*4)).array());row.update(raw);
                rows.put(entry.getKey(),"damaged:"+java.util.HexFormat.of().formatHex(row.digest()));
            }
            var after=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
            if(!after.isRegularFile()||!Objects.equals(before.fileKey(),after.fileKey())||before.size()!=after.size()||
                    before.size()!=channel.size()||!before.lastModifiedTime().equals(after.lastModifiedTime()))
                throw new IOException("damaged observed terrain changed during exact read");
            StockRescueReplay.requireUnshared(path);
            return new Witness(rows,before.fileKey(),before.lastModifiedTime(),before.size());
        }
    }
    private static byte[] inline(FileChannel file,int loc,long length)throws IOException{
        long start=(long)(loc>>>8)*SECTOR;var prefix=ByteBuffer.allocate(5);read(file,prefix,start);
        int n=prefix.getInt(0),codec=Byte.toUnsignedInt(prefix.get(4));
        if((codec&128)!=0||n<1||n>(loc&255)*SECTOR-4||start+4L+n>length)
            throw new IOException("damaged observed terrain invalid inline record");
        AnvilCompression.fromId(codec);
        var bytes=ByteBuffer.allocate(n+4);bytes.put(prefix.array());read(file,bytes,start+5);
        return bytes.array();
    }
    private static void read(FileChannel file,ByteBuffer into,long at)throws IOException{
        while(into.hasRemaining()){
            int count=file.read(into,at);if(count<=0)throw new IOException("damaged observed terrain short raw read");
            at+=count;
        }
    }
    private static MessageDigest sha(){
        try{return MessageDigest.getInstance("SHA-256");}
        catch(NoSuchAlgorithmException missing){throw new AssertionError(missing);}
    }
}
