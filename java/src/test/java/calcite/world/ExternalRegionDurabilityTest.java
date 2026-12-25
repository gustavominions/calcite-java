package calcite.world;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.util.*;

/** CAL-2864 / D2665: an external .mcc is fenced independently of its .mca. */
public final class ExternalRegionDurabilityTest {
    private static final ChunkPos FIRST=new ChunkPos(0,0),SECOND=new ChunkPos(1,0);
    private static final AnvilCompression CODEC=AnvilCompression.STORED;
    private static byte[] external(int seed){
        var bytes=new byte[256*AnvilRegionFile.SECTOR_BYTES];
        new Random(seed).nextBytes(bytes);
        return bytes;
    }
    private static void verify(Path dir,ChunkPos at,byte[] bytes)throws IOException{
        assert Arrays.equals(bytes,Files.readAllBytes(dir.resolve(at.externalFilename())));
        try(var region=AnvilRegionFile.openReadOnly(dir,0,0)){
            assert region.isExternal(at);
            assert Arrays.equals(bytes,region.read(at).orElseThrow());
        }
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("calcite-external-region-durability");
        try{
            var dir=Files.createDirectory(root.resolve("single-and-batch"));
            byte[] first=external(2864),second=external(2665);
            try(var region=AnvilRegionFile.open(dir,0,0,false)){
                region.write(FIRST,first,CODEC,1);
                // Sidecar publication must already have completed before region close.
                verify(dir,FIRST,first);
                region.writePreflightBatch(List.of(new AnvilRegionFile.EncodedChunk(FIRST,second),
                        new AnvilRegionFile.EncodedChunk(SECOND,first)),CODEC,2);
                verify(dir,FIRST,second);verify(dir,SECOND,first);
            }
            verify(dir,FIRST,second);verify(dir,SECOND,first);
            // The ordinary inline path remains unchanged.
            try(var region=AnvilRegionFile.open(dir,0,0,false)){
                region.write(SECOND,new byte[]{7},CODEC,3);
            }
            try(var region=AnvilRegionFile.openReadOnly(dir,0,0)){
                assert Arrays.equals(region.read(SECOND).orElseThrow(),new byte[]{7});
                assert !region.isExternal(SECOND)&&Files.notExists(dir.resolve(SECOND.externalFilename()));
            }
            boolean sawDenied=denyDirectoryFence(root.resolve("denied"),first);
            System.out.println("ExternalRegionDurabilityTest: direct+batched external writes, 3,145,728 payload bytes; directory fence failure "+(sawDenied?"propagated":"not injectable on this filesystem/user"));
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }

    private static boolean denyDirectoryFence(Path folder,byte[] bytes)throws IOException{
        Files.createDirectory(folder);
        if(!Files.getFileStore(folder).supportsFileAttributeView("posix"))return false;
        var permissions=Files.getPosixFilePermissions(folder);
        try(var region=AnvilRegionFile.open(folder,0,0,false)){
            // Name creation/rename require write+search, but opening the directory for
            // fsync requires read. This is a real filesystem failure after the rename,
            // not an injected success on a fake storage implementation.
            Files.setPosixFilePermissions(folder,Set.of(PosixFilePermission.OWNER_WRITE,PosixFilePermission.OWNER_EXECUTE));
            if(Files.isReadable(folder))return false;
            try{
                region.write(FIRST,bytes,CODEC,4);
                throw new AssertionError("external write reported success with denied directory fence");
            }catch(AccessDeniedException expected){
                assert Files.size(folder.resolve(FIRST.externalFilename()))==bytes.length:
                        "failure was before the external rename";
            }finally{Files.setPosixFilePermissions(folder,permissions);}
            try{
                region.write(SECOND,new byte[]{1},CODEC,5);
                throw new AssertionError("region writer reused after failed publication");
            }catch(IOException expected){assert expected.getMessage().contains("reopening");}
        }finally{Files.setPosixFilePermissions(folder,permissions);}
        verify(folder,FIRST,bytes);
        return true;
    }
}
