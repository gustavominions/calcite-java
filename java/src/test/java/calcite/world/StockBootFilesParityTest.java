package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.PacketReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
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
            var in=new PacketReader(places);
            check(in.bool(),"native disk places marker");
            byte[] tableBytes=in.byteArray(16<<20),nameBytes=in.byteArray(16<<20);in.finish();
            var table=ByteBuffer.wrap(tableBytes).order(ByteOrder.LITTLE_ENDIAN);
            int nameLength=Short.toUnsignedInt(table.getShort()),method=Short.toUnsignedInt(table.getShort());
            check(tableBytes.length==names.size()*12&&method==8
                    &&new String(nameBytes,0,nameLength,StandardCharsets.UTF_8).equals(names.getFirst()),"first native disk place");
            int offset=table.getInt();
            // Same-size altered native compressed offset also falls back to
            // the exact recomputed pinned local layout rather than gaining
            // authority from the compact cache format.
            byte[] badOffset=places.clone();int prefix=1,n=tableBytes.length;
            do{prefix++;n>>>=7;}while(n!=0);
            badOffset[prefix+4]^=1;Files.write(locations,badOffset);
            rebuilt=VerifiedVanillaBundle.openForBoot(root.resolve("missing.jar"),cache);
            check(Arrays.equals(rebuilt.bootLocations(),places)&&Arrays.equals(Files.readAllBytes(locations),places),"same-extent offset cache reused");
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
