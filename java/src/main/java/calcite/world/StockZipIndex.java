package calcite.world;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.List;
import calcite.wire.PacketWriter;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Compressed offsets for the two immutable SHA-pinned 26.4.1 stock archives.
 * This is not a general ZIP reader: the verified stock layout is ZIP32, UTF-8,
 * deflated, no extra fields/comments/disks, contiguous local files and optional
 * signed 32-bit data descriptors. A different asset needs its own verified format.
 */
final class StockZipIndex {
    private static final int LOCAL=0x04034b50, CENTRAL=0x02014b50, END=0x06054b50, DESCRIPTOR=0x08074b50;
    private record Member(String name,int nameLength,int start,int compressed,int size,long crc,int flags,LocalDateTime time) {
        boolean descriptor(){return (flags&8)!=0;}
        ZipEntry entry() {
            ZipEntry result=new ZipEntry(name);
            result.setMethod(ZipEntry.DEFLATED);result.setTimeLocal(time);
            if(!descriptor())sums(result);
            return result;
        }
        void sums(ZipEntry result){result.setSize(size);result.setCompressedSize(compressed);result.setCrc(crc);}
    }
    private final byte[] archive;
    private final Member[] order;
    private final Map<String,Member> named;
    // Native Data owns one sorted file-name/places view per archive.
    // Raw local-name spans avoid a second per-member UTF encoding.
    private record Files(Member[] rows,List<String> names){}
    private Files files;
    private byte[] diskPlaces;

    // Caller authenticates these exact, exclusively owned bytes before indexing.
    StockZipIndex(byte[] archive)throws IOException {
        this.archive=archive;
        int end=archive.length-22;
        require(end>=0&&u32(archive,end)==END&&u16(archive,end+4)==0&&u16(archive,end+6)==0
                &&u16(archive,end+20)==0,"end");
        int count=u16(archive,end+10);
        require(count>0&&count!=0xffff&&count==u16(archive,end+8),"member count");
        int central=nonnegative(archive,end+16),centralLength=nonnegative(archive,end+12);
        require((long)central+centralLength==end&&count<=centralLength/46,"central bounds");
        order=new Member[count];named=new HashMap<>(count*2);
        int at=central,local=0,priorDos=0;
        LocalDateTime priorTime=null;
        for(int i=0;i<count;i++){
            require(at<=end-46&&u32(archive,at)==CENTRAL,"central member");
            int flags=u16(archive,at+8),nameLength=u16(archive,at+28),dos=u32(archive,at+12);
            long crc=Integer.toUnsignedLong(u32(archive,at+16));
            int compressed=nonnegative(archive,at+20),size=nonnegative(archive,at+24);
            require((flags==0x800||flags==0x808)&&u16(archive,at+6)==20&&u16(archive,at+10)==8
                    &&nameLength>0&&u16(archive,at+30)==0&&u16(archive,at+32)==0
                    &&u16(archive,at+34)==0&&at+46L+nameLength<=end&&local==nonnegative(archive,at+42),
                    "central layout");
            require(local<=central-30&&u32(archive,local)==LOCAL&&u16(archive,local+4)==20
                    &&u16(archive,local+6)==flags&&u16(archive,local+8)==8&&u32(archive,local+10)==dos
                    &&u16(archive,local+26)==nameLength&&u16(archive,local+28)==0,"local header");
            long startLong=local+30L+nameLength,afterLong=startLong+compressed;
            require(afterLong+(flags==0x808?16:0)<=central&&size<=compressed*1032L+1024,"member bounds");
            int start=(int)startLong,after=(int)afterLong;
            for(int j=0;j<nameLength;j++)
                require(archive[at+46+j]==archive[local+30+j],"local name");
            String name=new String(archive,at+46,nameLength,StandardCharsets.UTF_8);
            if(flags==0x808){
                require(u32(archive,local+14)==0&&u32(archive,local+18)==0&&u32(archive,local+22)==0
                        &&u32(archive,after)==DESCRIPTOR&&Integer.toUnsignedLong(u32(archive,after+4))==crc
                        &&u32(archive,after+8)==compressed&&u32(archive,after+12)==size,"descriptor");
                local=after+16;
            }else{
                require(Integer.toUnsignedLong(u32(archive,local+14))==crc&&u32(archive,local+18)==compressed
                        &&u32(archive,local+22)==size,"local sums");
                local=after;
            }
            if(priorTime==null||priorDos!=dos){priorTime=dosTime(dos);priorDos=dos;}
            Member member=new Member(name,nameLength,start,compressed,size,crc,flags,priorTime);
            require(named.putIfAbsent(name,member)==null,"duplicate member");
            order[i]=member;at+=46+nameLength;
        }
        require(at==end&&local==central,"archive span");
    }

    @FunctionalInterface interface DiskRead {byte[] read(int offset,int count)throws IOException;}
    Cursor cursor(){return new Cursor(null);}
    Cursor cursor(DiskRead read){return new Cursor(read);}
    private synchronized Files files(){
        if(files==null){
            var rows=Arrays.stream(order).filter(m->!m.name.endsWith("/")).toArray(Member[]::new);
            // The native sorted name order is unsigned UTF-8 bytes, and
            // these are the already verified matching local/central names.
            Arrays.sort(rows,(a,b)->Arrays.compareUnsigned(archive,a.start-a.nameLength,a.start,
                    archive,b.start-b.nameLength,b.start));
            files=new Files(rows,Arrays.stream(rows).map(Member::name).toList());
        }
        return files;
    }
    List<String> fileNames(){return files().names();}
    synchronized byte[] locations(boolean disk)throws IOException{
        // Native REST: disk-presence bool, then Data.write_places' two
        // byte arrays. A memory-backed view has no serializable places.
        if(!disk)return new byte[]{0};
        if(diskPlaces==null){
            var rows=files().rows();
            int nameBytes=0;
            for(var row:rows)nameBytes=Math.addExact(nameBytes,row.nameLength);
            int tableBytes=Math.multiplyExact(rows.length,12);
            if(nameBytes>16<<20||tableBytes>16<<20)throw new IOException("stock boot places exceed native bounds");
            var table=ByteBuffer.allocate(tableBytes).order(ByteOrder.LITTLE_ENDIAN);
            var names=new byte[nameBytes];int nameAt=0;
            for(var row:rows){
                table.putShort((short)row.nameLength).putShort((short)ZipEntry.DEFLATED)
                        .putInt(row.start).putInt(row.compressed);
                System.arraycopy(archive,row.start-row.nameLength,names,nameAt,row.nameLength);
                nameAt+=row.nameLength;
            }
            diskPlaces=new PacketWriter(1+tableBytes+nameBytes+8).bool(true)
                    .byteArray(table.array(),16<<20).byteArray(names,16<<20).toByteArray();
        }
        // Existing callers receive their own immutable-image copy.
        return diskPlaces.clone();
    }
    byte[] read(String name,int limit)throws IOException {return read(name,limit,null);}
    byte[] read(String name,int limit,DiskRead disk)throws IOException {
        Member member=named.get(name);
        if(member==null)return null;
        if(member.size>limit)throw new IOException("stock bundle member exceeds bound");
        try(Cursor cursor=new Cursor(disk)){
            cursor.select(member);
            byte[] bytes=cursor.readNBytes(limit+1);
            if(bytes.length>limit)throw new IOException("stock bundle member exceeds bound");
            return bytes;
        }
    }

    /**
     * The inherited raw inflater is reused by this private ZIP-compatible cursor.
     * Only a requested member is inflated; advancing an entirely unread member
     * uses the authenticated, cross-checked offset rather than inflating it to
     * discover its end. Started members are always checked before advancing.
     */
    final class Cursor extends ZipInputStream {
        private final CRC32 crc=new CRC32();
        private int next,produced;
        private Member current;
        private ZipEntry visible;
        private boolean started,finished,closed;
        private byte[] drain;
        private final DiskRead disk;
        Cursor(DiskRead disk){super(InputStream.nullInputStream());this.disk=disk;}
        long compressedBytesRead(){return inf.getBytesRead();}
        private ZipEntry select(Member member){
            current=member;visible=member.entry();started=false;finished=false;produced=0;
            return visible;
        }
        @Override public ZipEntry getNextEntry()throws IOException{
            ensureOpen();closeEntry();
            return next==order.length?null:select(order[next++]);
        }
        @Override public int read(byte[] bytes,int off,int length)throws IOException{
            ensureOpen();Objects.checkFromIndexSize(off,length,bytes.length);
            if(length==0)return 0;
            if(current==null||finished)return -1;
            if(!started){
                started=true;crc.reset();inf.reset();
                if(disk==null)inf.setInput(archive,current.start,current.compressed);
                else{
                    byte[] raw=disk.read(current.start,current.compressed);
                    // Disk data never gains authority from a mutable pathname
                    // or CRC alone: compare its exact compressed member to
                    // this boot's authenticated archive before inflation.
                    if(raw.length!=current.compressed||!java.util.Arrays.equals(archive,current.start,
                            current.start+current.compressed,raw,0,raw.length))
                        throw new IOException("cached stock member differs from pinned data: "+current.name);
                    inf.setInput(raw);
                }
            }
            int read;
            try{read=inf.inflate(bytes,off,length);}
            catch(DataFormatException invalid){throw new IOException("invalid verified stock member "+current.name,invalid);}
            if(read>0){
                require(read<=current.size-produced,"inflated size");
                crc.update(bytes,off,read);produced+=read;
            }
            if(inf.finished()){
                if(produced!=current.size||inf.getBytesRead()!=current.compressed||crc.getValue()!=current.crc)
                    throw new IOException("invalid verified stock ZIP inflated sums: "+current.name);
                finished=true;current.sums(visible);
            }else if(read==0)throw new IOException("invalid verified stock ZIP incomplete member: "+current.name);
            return read==0?-1:read;
        }
        @Override public void closeEntry()throws IOException{
            ensureOpen();
            if(current==null)return;
            // A partially read member retains the old read-to-CRC fence.
            if(started&&!finished){
                if(drain==null)drain=new byte[8192];
                while(read(drain,0,drain.length)!=-1){}
            }
            current.sums(visible);current=null;visible=null;finished=true;
        }
        @Override public int available()throws IOException{ensureOpen();return finished?0:1;}
        @Override public void close()throws IOException{
            if(closed)return;
            closed=true;current=null;visible=null;super.close();
        }
        private void ensureOpen()throws IOException{if(closed)throw new IOException("Stream closed");}
    }
    private static LocalDateTime dosTime(int dos)throws IOException{
        try{return LocalDateTime.of(1980+(dos>>>25),(dos>>>21)&15,(dos>>>16)&31,(dos>>>11)&31,
                (dos>>>5)&63,(dos&31)*2);}
        catch(DateTimeException invalid){throw new IOException("invalid verified stock timestamp",invalid);}
    }
    private static int nonnegative(byte[] b,int off)throws IOException{
        int value=u32(b,off);require(value>=0,"ZIP32 extent");return value;
    }
    private static int u16(byte[] b,int o){return (b[o]&255)|((b[o+1]&255)<<8);}
    private static int u32(byte[] b,int o){return u16(b,o)|(u16(b,o+2)<<16);}
    private static void require(boolean valid,String reason)throws IOException{
        if(!valid)throw new IOException("invalid verified stock ZIP "+reason);
    }
}
