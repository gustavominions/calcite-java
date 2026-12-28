package calcite.world;

import calcite.test.StandaloneSkip;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** CAL-3146: actual pinned stock boot data from one source, with its disk
 * places serialized only when the physical cache is kept. */
public final class StockBootFilesParityTest {
    public static void main(String[] args)throws Exception{
        String supplied=System.getenv("CALCITE_TEST_SERVER_JAR");
        if(supplied==null){StandaloneSkip.missing("CALCITE_TEST_SERVER_JAR");return;}
        Path jar=Path.of(supplied),root=Files.createTempDirectory("stock-boot-files");
        try{
            Path obstruction=root.resolve("blocked");byte[] blocker={7,4,3};Files.write(obstruction,blocker);
            var memory=VerifiedVanillaBundle.openForBoot(jar,obstruction);
            check(Arrays.equals(memory.bootLocations(),new byte[]{0})&&Arrays.equals(Files.readAllBytes(obstruction),blocker),
                    "blocked acquisition persisted memory places or replaced obstruction");
            Path cache=root.resolve("cache");
            var disk=VerifiedVanillaBundle.openForBoot(jar,cache);
            byte[] places=disk.bootLocations();
            Path locations=cache.resolve("vanilla-26.4.1-boot-places.bin");
            check(places.length>1000&&places[0]==1&&Arrays.equals(places,Files.readAllBytes(locations)),"disk places absent");
            var names=memory.worldFileNames();
            check(names.equals(disk.worldFileNames())&&names.size()>1000,"world file enumeration differs");
            int checked=0;long bytes=0;
            for(int i=0;i<names.size();i+=97){
                String name=names.get(i);
                byte[] a=memory.readWorldFile(name,16<<20),b=disk.readWorldFile(name,16<<20);
                check(Arrays.equals(a,b),"actual disk and memory file differs "+name);checked++;bytes+=a.length;
            }
            // Actual warm acquisition can use the authenticated local cache
            // when the original source isn't available; no fresh outer read.
            var warm=VerifiedVanillaBundle.openForBoot(root.resolve("missing.jar"),cache);
            check(Arrays.equals(places,warm.bootLocations())&&warm.worldFileNames().equals(names),"warm places differ");
            // Damaged offsets are never trusted. The verified cache data
            // remains usable and regenerates the fixed location payload.
            Files.write(locations,new byte[]{1,0,0,0,1});
            var rebuilt=VerifiedVanillaBundle.openForBoot(root.resolve("missing.jar"),cache);
            check(Arrays.equals(rebuilt.bootLocations(),places)&&Arrays.equals(Files.readAllBytes(locations),places),"changed places reused");
            // A held boot's disk data cannot silently follow a replaced file.
            Path archive=cache.resolve("vanilla-26.4.1-server.jar");
            int offset;
            try(var in=new java.io.DataInputStream(new java.io.ByteArrayInputStream(places))){
                check(in.readBoolean()&&in.readInt()==names.size()&&in.readUTF().equals(names.getFirst()),"first disk place");
                offset=in.readInt();
            }
            var stamp=Files.getLastModifiedTime(archive);
            try(var channel=java.nio.channels.FileChannel.open(archive,StandardOpenOption.READ,StandardOpenOption.WRITE)){
                var one=java.nio.ByteBuffer.allocate(1);check(channel.read(one,offset)==1,"member byte unavailable");
                byte changed=(byte)(one.array()[0]^1);
                channel.write(java.nio.ByteBuffer.wrap(new byte[]{changed}),offset);channel.force(true);
            }
            // Even a same-inode/same-extent timestamp substitution cannot
            // authorize an altered compressed member.
            Files.setLastModifiedTime(archive,stamp);
            try{rebuilt.readWorldFile(names.getFirst(),16<<20);throw new AssertionError("changed archive accepted");}
            catch(IOException expected){}
            System.out.println("verified boot places: "+names.size()+" files, "+checked+" disk/memory members, "+bytes+" source bytes, warm cache exact");
            System.out.println("ok");
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static void check(boolean ok,String detail){if(!ok)throw new AssertionError(detail);}
}
