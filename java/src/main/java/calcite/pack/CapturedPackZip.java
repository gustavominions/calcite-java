package calcite.pack;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.ZipEntry;

/** A checked ordinary central directory of the same held world-pack descriptor.
 * The local reader must consume and verify every corresponding row before publication. */
final class CapturedPackZip {
    private static final int END=0x06054b50, END64=0x06064b50, LOCATOR64=0x07064b50,
            CENTRAL=0x02014b50, LOCAL=0x04034b50;
    private static final long WIDE=0xffffffffL;
    private record Bounds(long start,long size,int count) {}
    record Member(String name,long size,long compressed,long crc,int method){
        void requireLocal(ZipEntry entry,int actual)throws IOException{
            require(name.equals(entry.getName())&&size==actual&&size==entry.getSize()
                    &&compressed==entry.getCompressedSize()&&crc==entry.getCrc()&&method==entry.getMethod(),
                    "local member differs from central directory");
        }
    }

    private final FileChannel file;
    private final Bounds bounds;
    private final long maxMember,end;
    private final ByteBuffer header=bytes(46),local=bytes(30);
    private long at,priorEnd;
    private int index;

    CapturedPackZip(FileChannel file,int maxEntries,long maxMember)throws IOException{
        this.file=file;this.maxMember=maxMember;bounds=bounds(file,maxEntries);at=bounds.start;end=at+bounds.size;
    }

    /** Only the current central row is kept. Positional reads do not move
     * the already held local stream or retain all archive names twice. */
    Member next()throws IOException{
        if(index==bounds.count)return null;
        require(end-at>=46,"short central row");readAt(file,header,at);
        require(header.getInt(0)==CENTRAL,"central row signature");
        int flags=u16(header,8),method=u16(header,10),nameLength=u16(header,28),extraLength=u16(header,30),commentLength=u16(header,32);
        long next=at+46L+nameLength+extraLength+commentLength;
        require(next<=end&&nameLength>0&&u16(header,34)==0&&(flags&1)==0
                &&(method==ZipEntry.STORED||method==ZipEntry.DEFLATED),"ordinary central row");
        long size=u32(header,24),compressed=u32(header,20),where=u32(header,42),crc=u32(header,16);
        var name=bytes(nameLength);readAt(file,name,at+46);
        if(size==WIDE||compressed==WIDE||where==WIDE){
            var extra=bytes(extraLength);readAt(file,extra,at+46L+nameLength);
            int x=0;
            while(extraLength-x>=4){
                int id=u16(extra,x),length=u16(extra,x+2);x+=4;
                require(length<=extraLength-x,"short central extra field");
                if(id==1){
                    int stop=x+length;
                    if(size==WIDE){require(stop-x>=8,"missing ZIP64 size");size=extra.getLong(x);x+=8;}
                    if(compressed==WIDE){require(stop-x>=8,"missing ZIP64 compressed size");compressed=extra.getLong(x);x+=8;}
                    if(where==WIDE){require(stop-x>=8,"missing ZIP64 member offset");where=extra.getLong(x);}
                    break;
                }
                x+=length;
            }
        }
        require(size>=0&&size<=maxMember&&compressed>=0&&compressed!=WIDE&&where!=WIDE&&where>=priorEnd&&where<=bounds.start-30,
                "central member bounds/order");
        require(index!=0||where==0,"initial local header");
        readAt(file,local,where);
        int localName=u16(local,26),localExtra=u16(local,28);
        long payload=where+30L+localName+localExtra;
        require(local.getInt(0)==LOCAL&&u16(local,6)==flags&&u16(local,8)==method&&localName==nameLength
                &&payload<=bounds.start&&compressed<=bounds.start-payload,"local member extent");
        var localBytes=bytes(localName);readAt(file,localBytes,where+30);
        require(Arrays.equals(name.array(),localBytes.array()),"local member name differs");
        String decoded=StandardCharsets.UTF_8.newDecoder().decode(name).toString();
        require(!decoded.endsWith("/")||size==0,"nonempty directory member");
        at=next;priorEnd=payload+compressed;index++;
        return new Member(decoded,size,compressed,crc,method);
    }

    void finish()throws IOException{
        require(index==bounds.count&&at==end,"central directory span/count");
    }

    private static Bounds bounds(FileChannel file,int maxEntries)throws IOException{
        long length=file.size();require(length>=22,"missing end of directory");
        int tailSize=(int)Math.min(length,65_557);
        var tail=bytes(tailSize);long tailStart=length-tailSize;readAt(file,tail,tailStart);
        int pos=tailSize-22;
        while(pos>=0&&(tail.getInt(pos)!=END||pos+22+u16(tail,pos+20)!=tailSize))pos--;
        require(pos>=0,"missing end of directory");
        require(u16(tail,pos+4)==0&&u16(tail,pos+6)==0&&u16(tail,pos+8)==u16(tail,pos+10),"multi-disk directory");
        long count=u16(tail,pos+10),size=u32(tail,pos+12),start=u32(tail,pos+16),limit=tailStart+pos;
        if(count==0xffff||size==WIDE||start==WIDE){
            require(limit>=76,"missing ZIP64 end");
            var locator=bytes(20);readAt(file,locator,limit-20);
            long end64=locator.getLong(8);
            require(locator.getInt(0)==LOCATOR64&&locator.getInt(4)==0&&locator.getInt(16)==1
                    &&end64>=0&&end64<=limit-76,"invalid ZIP64 locator");
            var wide=bytes(56);readAt(file,wide,end64);
            long record=wide.getLong(4);
            require(wide.getInt(0)==END64&&record>=44&&record==limit-20-end64-12
                    &&wide.getInt(16)==0&&wide.getInt(20)==0&&wide.getLong(24)==wide.getLong(32),"invalid ZIP64 end");
            count=wide.getLong(32);size=wide.getLong(40);start=wide.getLong(48);limit=end64;
        }
        require(count>=0&&count<=maxEntries&&size>=0&&start>=0&&start<=limit&&size==limit-start&&count<=size/46,
                "central directory bounds");
        return new Bounds(start,size,(int)count);
    }

    private static ByteBuffer bytes(int length){return ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN);}
    private static void readAt(FileChannel file,ByteBuffer out,long at)throws IOException{
        out.clear();
        while(out.hasRemaining()){
            int n=file.read(out,at+out.position());
            if(n<=0)throw new IOException("truncated captured pack ZIP");
        }
        out.flip();
    }
    private static int u16(ByteBuffer data,int at){return Short.toUnsignedInt(data.getShort(at));}
    private static long u32(ByteBuffer data,int at){return Integer.toUnsignedLong(data.getInt(at));}
    static void require(boolean ok,String reason)throws IOException{
        if(!ok)throw new IOException("invalid captured pack ZIP: "+reason);
    }
}
