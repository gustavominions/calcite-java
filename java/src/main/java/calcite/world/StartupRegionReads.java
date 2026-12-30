package calcite.world;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.LinkedHashMap;
import java.util.Optional;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Native RegionStorage.read_stored/find's retained read descriptors, only
 * during ordinary detached first-level preparation. The caller owns the
 * exclusive world monitor and there are no active terrain/sidecar writers.
 * Never retain an absent name, unknown identity, external stream, bad header
 * or a handle beyond this read cut. Every later admission still reopens and
 * checks the exact physical record in the existing owner. */
final class StartupRegionReads implements AutoCloseable {
    private static final int KEPT = 64;
    private record Identity(Object key,long length,FileTime time) {}
    private record Held(Identity identity,AnvilRegionFile region) {}
    record Inline(byte[] raw) {} // null raw is an absent slot; null Inline is unsupported
    private final boolean enabled;
    private final LinkedHashMap<Path,Held> kept = new LinkedHashMap<>(16,.75f,true);

    StartupRegionReads(boolean enabled){this.enabled=enabled;}

    Optional<byte[]> terrain(Path folder,ChunkPos at)throws IOException{
        var captured=inline(folder,at);
        return captured==null?VoidChunkFrontier.read(folder,at):Optional.ofNullable(captured.raw());
    }

    Inline inline(Path folder,ChunkPos at)throws IOException{
        if(!enabled)return null;
        Path path=folder.resolve(at.regionFilename());
        Path external=folder.resolve(at.externalFilename());
        try{
            Identity before=identity(path);
            var entry=kept.get(path);
            if(entry!=null&&!entry.identity.equals(before)){drop(path);entry=null;}
            if(before==null||before.key==null||!Files.notExists(external,NOFOLLOW_LINKS))return null;
            if(entry==null){
                // Close the least recently used actual descriptor before opening
                // another, never holding more than the native limit.
                if(kept.size()==KEPT)drop(kept.firstEntry().getKey());
                var file=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ());
                boolean retained=false;
                try{
                    if(!file.diagnostics().isEmpty()||!before.equals(identity(path)))return null;
                    entry=new Held(before,file);kept.put(path,entry);retained=true;
                }finally{if(!retained)file.close();}
            }
            // No positive shortcut based solely on file time, size or
            // identity. Read the actual body, then verify its selected
            // allocation/timestamp and the original physical file.
            // An absent slot has no detached receipt; verify its location
            // too so a changed same-size/mtime header takes the fresh path.
            if(entry.region.isExternal(at))return null;
            byte[] raw=entry.region.read(at).orElse(null);
            if(!entry.region.currentReadSlot(at)||!before.equals(identity(path))
                    ||!Files.notExists(external,NOFOLLOW_LINKS)){drop(path);return null;}
            return new Inline(raw);
        }catch(IOException failure){
            try{drop(path);}catch(IOException close){failure.addSuppressed(close);}
            throw failure;
        }
    }

    private static Identity identity(Path path)throws IOException{
        BasicFileAttributes attrs;
        try{attrs=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);}
        catch(NoSuchFileException missing){return null;}
        if(!attrs.isRegularFile()||(attrs.size()!=0&&attrs.size()<AnvilRegionFile.HEADER_BYTES))
            throw new IOException("invalid startup region: "+path);
        return new Identity(attrs.fileKey(),attrs.size(),attrs.lastModifiedTime());
    }

    private void drop(Path path)throws IOException{
        var old=kept.remove(path);
        if(old!=null)old.region.close();
    }

    @Override public void close()throws IOException{
        IOException failure=null;
        while(!kept.isEmpty())try{drop(kept.firstEntry().getKey());}
        catch(IOException e){if(failure==null)failure=e;else failure.addSuppressed(e);}
        if(failure!=null)throw failure;
    }
}
