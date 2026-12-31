package calcite.world;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import calcite.wire.PacketReader;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Arrays;
import java.util.Objects;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Java stock boot data's fixed local cache. No installation discovery,
 * download, arbitrary paths from cache metadata or new asset authority. */
final class StockBootFiles {
    private static final String SERVER="vanilla-26.4.1-server.jar";
    private static final String GSON="vanilla-26.4.1-gson.jar";
    private static final String PLACES="vanilla-26.4.1-boot-places.bin";
    private static final String LANGUAGE="vanilla-26.4.1-boot-language.bin";
    private final Path cache;
    record Cached(byte[] server,byte[] gson,DiskView disk) {}
    StockBootFiles(Path cache){this.cache=cache.toAbsolutePath().normalize();}

    private void checkDirectory()throws IOException{
        for(Path p=cache;p!=null;p=p.getParent())
            if(!Files.isDirectory(p,NOFOLLOW_LINKS))throw new IOException("cache is not a real directory");
    }
    Cached read()throws IOException{
        if(!Files.isDirectory(cache,NOFOLLOW_LINKS))return null;
        checkDirectory();
        byte[] server=readOwned(cache.resolve(SERVER),32<<20),gson=readOwned(cache.resolve(GSON),1<<20);
        if(server==null||gson==null)return null;
        return new Cached(server,gson,disk(cache.resolve(SERVER),server.length));
    }

    DiskView keep(byte[] server,byte[] gson)throws IOException{
        try{Files.createDirectory(cache);RescueFilesystem.syncDirectory(cache.getParent());}
        catch(FileAlreadyExistsException exists){}
        checkDirectory();
        if(!matches(cache.resolve(SERVER),server,32<<20))writeOwned(cache.resolve(SERVER),server);
        if(!matches(cache.resolve(GSON),gson,1<<20))writeOwned(cache.resolve(GSON),gson);
        return disk(cache.resolve(SERVER),server.length);
    }

    private boolean matches(Path path,byte[] expected,int limit)throws IOException{
        var attrs=attributes(path);
        if(attrs!=null&&!attrs.isRegularFile())throw new IOException("invalid vanilla cache file: "+path.getFileName());
        return attrs!=null&&attrs.size()==expected.length&&Arrays.equals(readOwned(path,limit),expected);
    }

    void saveLocations(VerifiedVanillaBundle bundle,DiskView disk)throws IOException{
        byte[] places=bundle.bootLocations(),selected=places;
        if(places.length<=1||places[0]!=1)throw new IOException("memory-backed data has no disk locations");
        try{
            byte[] previous=readOwned(cache.resolve(PLACES),4<<20);
            // Only the actual verified layout is admitted from disk. Reuse
            // that persisted locations payload when exact; never trust an
            // offset or file name just because it was in a boot cache.
            if(Arrays.equals(previous,places))selected=previous;
            else writeOwned(cache.resolve(PLACES),places);
        }catch(IOException refused){
            // Existing pinned data is still usable; an unavailable boot
            // location cache is not a reason to acquire the outer bundle twice.
            System.err.println("Couldn't save vanilla boot locations: "+refused.getMessage());
        }
        disk.bind(selected);
    }

    /** Optional native language part, from this same fixed checked cache. */
    java.util.Map<String,String> readLanguage(){
        try{
            checkDirectory();byte[] bytes=readOwned(cache.resolve(LANGUAGE),StockBootLanguage.FILE_BYTES);
            return bytes==null?null:StockBootLanguage.decode(bytes);
        }catch(IOException invalid){return null;}
    }

    void keepLanguage(java.util.Map<String,String> words){
        try{
            checkDirectory();writeOwned(cache.resolve(LANGUAGE),StockBootLanguage.encode(words));
        }catch(IOException|IllegalArgumentException refused){
            System.err.println("Couldn't keep vanilla boot language: "+refused.getMessage());
        }
    }

    private byte[] readOwned(Path path,int limit)throws IOException{
        var attrs=attributes(path);
        if(attrs==null)return null;
        if(!attrs.isRegularFile()||attrs.size()>limit)throw new IOException("invalid vanilla cache file: "+path.getFileName());
        try(var input=Files.newInputStream(path,NOFOLLOW_LINKS)){
            byte[] bytes=input.readNBytes(limit+1);
            if(bytes.length>limit||bytes.length!=attrs.size()||!same(attrs,attributes(path)))throw new IOException("vanilla cache file changed");
            return bytes;
        }
    }

    private void writeOwned(Path path,byte[] bytes)throws IOException{
        checkDirectory();
        var before=attributes(path);
        if(before!=null&&!before.isRegularFile())throw new IOException("invalid vanilla cache file: "+path.getFileName());
        Path temp=Files.createTempFile(cache,".vanilla-pinned-",".pending");
        try{
            Files.write(temp,bytes,StandardOpenOption.WRITE,NOFOLLOW_LINKS);
            try(var channel=FileChannel.open(temp,StandardOpenOption.WRITE,NOFOLLOW_LINKS)){channel.force(true);}
            if(!same(before,attributes(path)))throw new IOException("vanilla cache target changed");
            Files.move(temp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            RescueFilesystem.syncDirectory(cache);
        }finally{Files.deleteIfExists(temp);}
    }

    private DiskView disk(Path path,int length)throws IOException{
        var identity=attributes(path);
        if(identity==null||!identity.isRegularFile()||identity.size()!=length)throw new IOException("invalid kept vanilla archive");
        return new DiskView(path,length,identity);
    }

    /** Disk spans are admitted by the exact persisted/recomputed places
     * payload, not arbitrary offsets passed by consumers. */
    static final class DiskView implements StockZipIndex.DiskRead{
        private final Path path;
        private final int length;
        private final BasicFileAttributes identity;
        private long[] spans;
        private DiskView(Path path,int length,BasicFileAttributes identity){this.path=path;this.length=length;this.identity=identity;}
        private static long span(int offset,int count){return (long)offset<<32|Integer.toUnsignedLong(count);}
        void bind(byte[] places)throws IOException{
            if(spans!=null)throw new IOException("vanilla disk places already bound");
            var reader=new PacketReader(places);
            if(!reader.bool())throw new IOException("expected disk places");
            var tableBytes=reader.byteArray(16<<20);var names=reader.byteArray(16<<20);reader.finish();
            if(tableBytes.length%12!=0)throw new IOException("invalid disk places table");
            int count=tableBytes.length/12;
            if(count<=0||count>65535)throw new IOException("invalid disk place count");
            var table=ByteBuffer.wrap(tableBytes).order(ByteOrder.LITTLE_ENDIAN);
            var found=new long[count];int at=0,priorFrom=-1;
            var decoder=StandardCharsets.UTF_8.newDecoder();var chars=CharBuffer.allocate(256);
            for(int i=0;i<count;i++){
                int nameLength=Short.toUnsignedInt(table.getShort()),method=Short.toUnsignedInt(table.getShort());
                int offset=table.getInt(),packed=table.getInt();
                int end=at+nameLength;
                if(nameLength==0||end>names.length||method!=8||offset<0||packed<0||(long)offset+packed>length
                        ||priorFrom>=0&&Arrays.compareUnsigned(names,priorFrom,at,names,at,end)>=0)
                    throw new IOException("invalid pinned disk place");
                // Preserve strict decoded-name validation without retaining
                // one String or boxed span per table row.
                if(chars.capacity()<nameLength)chars=CharBuffer.allocate(nameLength);
                chars.clear();decoder.reset();
                var input=ByteBuffer.wrap(names,at,nameLength);
                var result=decoder.decode(input,chars,true);
                if(!result.isUnderflow()||input.hasRemaining()||!decoder.flush(chars).isUnderflow())
                    throw new IOException("invalid pinned disk name");
                found[i]=span(offset,packed);priorFrom=at;at=end;
            }
            if(at!=names.length)throw new IOException("trailing pinned disk names");
            Arrays.sort(found);
            for(int i=1;i<found.length;i++)if(found[i-1]==found[i])
                throw new IOException("duplicate pinned disk place");
            spans=found;
        }
        @Override public byte[] read(int offset,int count)throws IOException{
            if(spans==null||Arrays.binarySearch(spans,span(offset,count))<0||!same(identity,attributes(path)))
                throw new IOException("kept vanilla archive or disk place changed");
            byte[] bytes=new byte[count];var dst=ByteBuffer.wrap(bytes);
            try(var channel=FileChannel.open(path,StandardOpenOption.READ,NOFOLLOW_LINKS)){
                long at=offset;
                while(dst.hasRemaining()){
                    int n=channel.read(dst,at);
                    if(n<=0)throw new IOException("short kept vanilla data file");
                    at+=n;
                }
            }
            if(!same(identity,attributes(path)))throw new IOException("kept vanilla archive changed during read");
            return bytes;
        }
    }

    private static BasicFileAttributes attributes(Path path)throws IOException{
        try{return Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);}
        catch(NoSuchFileException missing){return null;}
    }
    private static boolean same(BasicFileAttributes a,BasicFileAttributes b){
        return a==null?b==null:b!=null&&a.isRegularFile()==b.isRegularFile()&&a.size()==b.size()
                &&Objects.equals(a.fileKey(),b.fileKey())&&a.lastModifiedTime().equals(b.lastModifiedTime());
    }
}
