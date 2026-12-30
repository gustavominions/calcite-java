package calcite.world;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/** D2670 detached current inline sidecar input. No write, storage or activation authority. */
final class StartupSidecarRead<T> {
    private record Identity(Object fileKey,long length,FileTime modified){}
    private record Physical(Identity identity,byte[] raw){}
    record Resolved<T>(byte[] raw,T decoded,boolean reused){}
    @FunctionalInterface interface Decode<T>{T decode(byte[] raw)throws IOException;}
    static final class Stats{
        final AtomicInteger captured=new AtomicInteger(),reused=new AtomicInteger(),changed=new AtomicInteger();
        final AtomicLong bytes=new AtomicLong();
        void capture(StartupSidecarRead<?> read){captured.incrementAndGet();bytes.addAndGet(read.size());}
        void consume(StartupSidecarRead<?> read,boolean same){
            (same?reused:changed).incrementAndGet();bytes.addAndGet(-read.size());
        }
    }
    private final Path folder;
    private final ChunkPos pos;
    private final Physical source;
    private final T decoded;
    private StartupSidecarRead(Path folder,ChunkPos pos,Physical source,T decoded){
        this.folder=folder;this.pos=pos;this.source=source;this.decoded=decoded;
    }
    int size(){return source.raw.length;}
    static <T> StartupSidecarRead<T> capture(Path folder,ChunkPos pos,long remaining,Decode<T> decoder)throws IOException{
        return capture(folder,pos,remaining,decoder,null);
    }
    static <T> StartupSidecarRead<T> capture(Path folder,ChunkPos pos,long remaining,Decode<T> decoder,
            StartupRegionReads scope)throws IOException{
        if(remaining<=0)return null;
        var path=folder.toAbsolutePath().normalize();
        var source=physical(path,pos,scope);
        if(source==null||source.raw==null||source.raw.length>remaining)return null;
        T decoded=decoder.decode(source.raw);
        return decoded==null?null:new StartupSidecarRead<>(path,pos,source,decoded);
    }
    Resolved<T> revalidate(Path folder,ChunkPos at)throws IOException{
        if(!pos.equals(at)||!this.folder.equals(folder.toAbsolutePath().normalize()))
            throw new IOException("startup sidecar receipt owner differs");
        var current=physical(this.folder,at);
        if(current==null)return null; // absent/changed external/unsafe region: existing owner rereads
        boolean same=source.identity.fileKey()!=null&&source.identity.equals(current.identity)&&Arrays.equals(source.raw,current.raw);
        return new Resolved<>(current.raw,same?decoded:null,same);
    }
    private static Identity identity(Path region)throws IOException{
        var a=Files.readAttributes(region,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        if(!a.isRegularFile())throw new IOException("startup sidecar region is not regular: "+region);
        return new Identity(a.fileKey(),a.size(),a.lastModifiedTime());
    }
    private static Physical physical(Path folder,ChunkPos at)throws IOException{
        return physical(folder,at,null);
    }
    private static Physical physical(Path folder,ChunkPos at,StartupRegionReads scope)throws IOException{
        Path file=folder.resolve(at.regionFilename()),external=folder.resolve(at.externalFilename());
        Identity before;
        try{before=identity(file);}catch(NoSuchFileException missing){
            if(Files.notExists(file,LinkOption.NOFOLLOW_LINKS))return null;throw missing;
        }
        byte[] raw;
        var captured=scope==null?null:scope.inline(folder,at);
        if(captured!=null)raw=captured.raw();
        else try(var region=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){
            if(!region.diagnostics().isEmpty()||region.isExternal(at)||!Files.notExists(external,LinkOption.NOFOLLOW_LINKS))return null;
            raw=region.read(at).orElse(null);
        }
        if(!before.equals(identity(file))||!Files.notExists(external,LinkOption.NOFOLLOW_LINKS))return null;
        return new Physical(before,raw);
    }
}
