package calcite.world;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

public final class DurableRegionCreationTest {
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("calcite-durable-region-create");
        try{
            var dir=root.resolve("new-dimension/storage/region");
            var pos=new ChunkPos(-33,65);
            byte[] first={21,9,100,-4,0,16},next={3,8,14,6,19};
            try(var file=AnvilRegionFile.open(dir,pos.regionX(),pos.regionZ(),true)){
                file.write(pos,first,AnvilCompression.DEFLATE,41);
                file.force();
            }
            try(var file=AnvilRegionFile.openReadOnly(dir,pos.regionX(),pos.regionZ())){
                assert Arrays.equals(file.read(pos).orElseThrow(),first)&&file.timestamp(pos)==41;
            }
            try(var file=AnvilRegionFile.open(dir,pos.regionX(),pos.regionZ(),true)){
                file.write(pos,next,AnvilCompression.DEFLATE,42);
            }
            try(var file=AnvilRegionFile.openReadOnly(dir,pos.regionX(),pos.regionZ())){
                assert Arrays.equals(file.read(pos).orElseThrow(),next)&&file.timestamp(pos)==42;
            }
            // A real replay can publish an empty missing region for a clear-only image.
            try(var file=AnvilRegionFile.openForReplay(dir,0,0,true)){file.force();}
            assert Files.size(dir.resolve("r.0.0.mca"))==0;
            try(var file=AnvilRegionFile.openReadOnly(dir,0,0)){assert !file.hasChunk(new ChunkPos(0,0));}
            if(!System.getProperty("os.name","").toLowerCase(Locale.ROOT).startsWith("windows")){
                lostDirectory(root);
                replacedName(root);
            }
            System.out.println("DurableRegionCreationTest: real nested names, first/replaced MCA and empty replay; POSIX publication-failure refusal");
        }finally{try(var paths=Files.walk(root)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }

    private static void lostDirectory(Path root)throws Exception{
        var start=Files.createDirectory(root.resolve("initial"));var moved=root.resolve("moved");
        // An empty newly allocated region's inode can still be synced after its
        // directory was renamed away. That is not a successful save of its name.
        var file=AnvilRegionFile.openForReplay(start,0,0,true);
        try{
            Files.move(start,moved,StandardCopyOption.ATOMIC_MOVE);
            try{file.force();throw new AssertionError("missing new region name reported durable");}
            catch(IOException expected){}
        }finally{
            try{file.close();throw new AssertionError("missing new region name closed successfully");}
            catch(IOException expected){}
        }
        assert Files.size(moved.resolve("r.0.0.mca"))==0&&!Files.exists(start);
        try(var reopened=AnvilRegionFile.openReadOnly(moved,0,0)){assert !reopened.hasChunk(new ChunkPos(0,0));}
    }

    private static void replacedName(Path root)throws Exception{
        var dir=Files.createDirectory(root.resolve("replaced"));
        var name=dir.resolve("r.0.0.mca");var original=dir.resolve("original");
        var file=AnvilRegionFile.openForReplay(dir,0,0,true);
        try{
            Files.move(name,original,StandardCopyOption.ATOMIC_MOVE);
            Files.write(name,new byte[]{1,2,3},StandardOpenOption.CREATE_NEW);
            try{file.force();throw new AssertionError("replacement region name reported durable");}
            catch(IOException expected){}
        }finally{
            try{file.close();throw new AssertionError("replacement region name closed successfully");}
            catch(IOException expected){}
        }
        assert Files.size(original)==0&&Arrays.equals(Files.readAllBytes(name),new byte[]{1,2,3});
    }
}
