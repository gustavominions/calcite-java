package calcite.world;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Objects;

/** Optional whole-file proof for an existing ordinary unjournaled metadata
 * save with already accepted separate player families. A changed length,
 * identity or any byte (including unused sectors) cannot authorize drain. */
final class OrdinaryTerrainBeforeImage {
    private static final long MAX=4L<<20;
    private final Path path;
    private final Object fileKey;
    private final long length;
    private final byte[] digest;
    private OrdinaryTerrainBeforeImage(Path path,Object fileKey,long length,byte[] digest){
        this.path=path;this.fileKey=fileKey;this.length=length;this.digest=digest;
    }
    static boolean clockOnly(ChunkNbtDocument before,ChunkNbtDocument after){
        if(!before.position().equals(after.position())||!before.rootName().equals(after.rootName())
                ||!(after.tag().children().get("LastUpdate") instanceof calcite.wire.NbtCodec.LongTag)
                ||!(after.tag().children().get("InhabitedTime") instanceof calcite.wire.NbtCodec.LongTag))return false;
        var a=new LinkedHashMap<>(before.tag().children());var b=new LinkedHashMap<>(after.tag().children());
        for(String key:java.util.List.of("LastUpdate","InhabitedTime")){a.remove(key);b.remove(key);}
        return a.equals(b);
    }
    private static BasicFileAttributes attributes(Path path)throws IOException{
        return Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
    }
    /** No extra healthy write refusal if the optional proof cannot be made. */
    static OrdinaryTerrainBeforeImage capture(Path path)throws IOException{
        var before=attributes(path);
        if(!before.isRegularFile()||before.fileKey()==null||before.size()<AnvilRegionFile.HEADER_BYTES||before.size()>MAX)
            return null;
        var digest=digest(path,before.size());
        var after=attributes(path);
        if(!after.isRegularFile()||!Objects.equals(before.fileKey(),after.fileKey())||before.size()!=after.size()
                ||!before.lastModifiedTime().equals(after.lastModifiedTime()))return null;
        return new OrdinaryTerrainBeforeImage(path,before.fileKey(),before.size(),digest);
    }
    boolean stillExact()throws IOException{
        var before=attributes(path);
        if(!before.isRegularFile()||!Objects.equals(fileKey,before.fileKey())||before.size()!=length)return false;
        byte[] actual=digest(path,length);
        var after=attributes(path);
        return after.isRegularFile()&&Objects.equals(fileKey,after.fileKey())&&after.size()==length
                &&before.lastModifiedTime().equals(after.lastModifiedTime())&&Arrays.equals(digest,actual);
    }
    private static byte[] digest(Path path,long length)throws IOException{
        final MessageDigest hash;
        try{hash=MessageDigest.getInstance("SHA-256");}
        catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
        try(var channel=FileChannel.open(path,StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS)){
            if(channel.size()!=length)throw new IOException("ordinary terrain source length changed");
            var buffer=ByteBuffer.allocate(65536);
            long remaining=length;
            while(remaining>0){
                buffer.clear();buffer.limit((int)Math.min(buffer.capacity(),remaining));
                int n=channel.read(buffer);
                if(n<=0)throw new IOException("ordinary terrain source truncated");
                hash.update(buffer.array(),0,n);remaining-=n;
            }
            if(channel.size()!=length)throw new IOException("ordinary terrain source length changed");
        }
        return hash.digest();
    }
}
