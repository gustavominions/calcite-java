package calcite.world;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.Optional;
import java.util.zip.*;

/** Renderer-only port of storage/region.calx stored_in and unpack_cut.
 * A complete, bounded NBT root may be drawn before a cut zlib/gzip stream ends.
 * Never pass these bytes to a live holder, storage writer or journal replay. */
final class SavedMapRegionReader implements AutoCloseable {
    private static final long MOST_REGION=2147483648L;
    private static final int LIMIT=AnvilCompression.MAX_INFLATED_BYTES;
    private final Path folder;
    private final FileChannel file;
    private final int rx,rz;
    private final int[] locations=new int[1024];
    private SavedMapRegionReader(Path folder,int rx,int rz,FileChannel file)throws IOException{
        this.folder=folder;this.rx=rx;this.rz=rz;this.file=file;
        if(file.size()>MOST_REGION)throw new IOException("region exceeds map size limit");
        ByteBuffer header=ByteBuffer.allocate(4096);
        while(header.hasRemaining()){
            int n=file.read(header,header.position());
            if(n<=0)break;
        }
        header.flip();for(int i=0;header.remaining()>=4;i++)locations[i]=header.getInt();
    }
    static SavedMapRegionReader open(Path folder,int x,int z)throws IOException{
        Path path=folder.resolve("r."+x+"."+z+".mca");
        var attributes=Files.readAttributes(path,java.nio.file.attribute.BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        if(!attributes.isRegularFile())throw new IOException("not a regular region file");
        var file=FileChannel.open(path,StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS);
        try{return new SavedMapRegionReader(folder,x,z,file);}
        catch(IOException|RuntimeException failure){file.close();throw failure;}
    }
    Optional<ChunkNbtDocument> read(ChunkPos pos)throws IOException{
        if(pos.regionX()!=rx||pos.regionZ()!=rz)throw new IllegalArgumentException("position outside map region");
        int location=locations[pos.regionIndex()];
        if(location==0)return Optional.empty();
        long start=(long)(location>>>8)*4096;
        int sectors=location&255;
        // The map reads detached bytes at a declared slot, never repairs allocation metadata.
        // Do not read the region header or any bytes beyond that slot.
        long size=file.size();
        if(size>MOST_REGION||start<8192||sectors==0||size-start<5)throw new IOException("invalid map slot");
        ByteBuffer prefix=ByteBuffer.allocate(5);
        readFully(prefix,start);
        int declared=prefix.getInt(0),id=Byte.toUnsignedInt(prefix.get(4));
        if(declared==0)throw new IOException("missing allocated stream");
        byte[] bytes;
        if((id&128)!=0){
            var path=folder.resolve(pos.externalFilename());
            if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)||Files.size(path)>LIMIT)throw new IOException("missing or oversized external map stream");
            try(var in=Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS)){
                bytes=AnvilCompression.readBounded(in,LIMIT);
            }
        }else{
            long stream=(long)declared-1;
            long available=Math.min((long)sectors*4096,size-start)-5;
            if(stream<0||stream>available)throw new IOException("truncated declared map stream");
            ByteBuffer body=ByteBuffer.allocate((int)stream);readFully(body,start+5);bytes=body.array();
        }
        return Optional.of(ChunkNbtDocument.readMapPrefix(inflate(AnvilCompression.fromId(id&127),bytes)));
    }
    private void readFully(ByteBuffer target,long at)throws IOException{
        while(target.hasRemaining()){
            int n=file.read(target,at);
            if(n<=0)throw new EOFException("truncated region bytes");
            at+=n;
        }
    }
    private static byte[] inflate(AnvilCompression type,byte[] bytes)throws IOException{
        if(type==AnvilCompression.STORED||type==AnvilCompression.LZ4)return type.decompress(bytes);
        var source=new ByteArrayInputStream(bytes);
        var result=new ByteArrayOutputStream(Math.min(262144,Math.max(4096,bytes.length*4)));
        try(InputStream in=type==AnvilCompression.GZIP?new GZIPInputStream(source):new InflaterInputStream(source)){
            byte[] buf=new byte[8192];
            try{
                for(int n;(n=in.read(buf))!=-1;){
                    if(n>LIMIT-result.size())throw new IOException("map inflated size limit exceeded");
                    result.write(buf,0,n);
                }
            }catch(EOFException cut){
                // Read what came before the truncated compression stream; the complete tag is checked separately.
                if(result.size()==LIMIT)throw cut;
            }catch(ZipException invalid){
                // Native unpack_cut accepts only gzip trailer checksum errors, not zlib checksum
                // or malformed compressed body errors.
                if(type!=AnvilCompression.GZIP||!"Corrupt GZIP trailer".equals(invalid.getMessage()))throw invalid;
            }
        }
        return result.toByteArray();
    }
    public void close()throws IOException{file.close();}
}
