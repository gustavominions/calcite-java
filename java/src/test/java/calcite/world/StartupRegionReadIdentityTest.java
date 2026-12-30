package calcite.world;

import java.io.RandomAccessFile;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** A cached detached read must never follow the old physical allocation
 * after same-inode/same-size/same-time header or pathname replacement. */
public final class StartupRegionReadIdentityTest {
    static void same(byte[] a,byte[] b){if(!Arrays.equals(a,b))throw new AssertionError("physical body changed");}
    public static void main(String... args)throws Exception{
        Path folder=Files.createTempDirectory("startup-read-identity");
        try{
            var a=new ChunkPos(-31,1);var b=new ChunkPos(-30,1);var absent=new ChunkPos(-29,1);
            byte[] left=ChunkNbtDocument.createFull(a,-4).bytes(),right=ChunkNbtDocument.createFull(b,-4).bytes();
            try(var file=AnvilRegionFile.open(folder,a.regionX(),a.regionZ(),true)){
                file.write(a,left,AnvilCompression.DEFLATE,18);
                file.write(b,right,AnvilCompression.DEFLATE,19);
            }
            Path path=folder.resolve(a.regionFilename());byte[] before=Files.readAllBytes(path);
            var attrs=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
            try(var scope=new StartupRegionReads(true)){
                same(left,scope.terrain(folder,a).orElseThrow());
                // Physically move both slots in a valid allocation, preserving
                // the exact extent, inode and modification time.
                try(var file=new RandomAccessFile(path.toFile(),"rw")){
                    file.seek(a.regionIndex()*4L);int x=file.readInt();
                    file.seek(b.regionIndex()*4L);int y=file.readInt();
                    file.seek(a.regionIndex()*4L);file.writeInt(y);
                    file.seek(b.regionIndex()*4L);file.writeInt(x);
                }
                Files.setLastModifiedTime(path,attrs.lastModifiedTime());
                var now=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
                if(now.size()!=attrs.size()||!Objects.equals(now.fileKey(),attrs.fileKey())||!now.lastModifiedTime().equals(attrs.lastModifiedTime()))
                    throw new AssertionError("invalid exact metadata control");
                same(right,scope.terrain(folder,a).orElseThrow());
                same(left,scope.terrain(folder,b).orElseThrow());
                // Changed name identity, with original exact raw bytes.
                Path replacement=Files.createTempFile(folder,"replacement-",".mca");
                Files.write(replacement,before);Files.setLastModifiedTime(replacement,attrs.lastModifiedTime());
                Files.move(replacement,path,StandardCopyOption.REPLACE_EXISTING);
                same(left,scope.terrain(folder,a).orElseThrow());
                same(right,scope.terrain(folder,b).orElseThrow());
                if(scope.terrain(folder,absent).isPresent())throw new AssertionError("missing slot");
                Files.write(folder.resolve(absent.externalFilename()),new byte[]{1,2,3});
                try{scope.terrain(folder,absent);throw new AssertionError("orphan external accepted");}
                catch(java.io.IOException expected){if(!expected.getMessage().contains("orphan"))throw expected;}
                Files.delete(folder.resolve(absent.externalFilename()));
                // Exceed the native 64-file capacity with actual signed MCA
                // sources and access the evicted original through its folder.
                for(int i=0;i<66;i++){
                    var distant=new ChunkPos(32*(i+2),-32);
                    byte[] body=ChunkNbtDocument.createFull(distant,-4).bytes();
                    try(var file=AnvilRegionFile.open(folder,distant.regionX(),distant.regionZ(),true)){
                        file.write(distant,body,AnvilCompression.DEFLATE,i);
                    }
                    same(body,scope.terrain(folder,distant).orElseThrow());
                }
                same(left,scope.terrain(folder,a).orElseThrow());
            }
            same(before,Files.readAllBytes(path));
            System.out.println("same metadata header swap, new same-body path, orphan, 66 physical regions and exact reopened original");
        }finally{try(var paths=Files.walk(folder)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
