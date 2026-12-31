package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.PacketReader;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.CRC32;

/** Actual native REST file-places body for the same explicitly pinned
 * local inner stock server archive, and every physical warm member. */
public final class StockBootNativePlacesTest {
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static String[] nativeRow()throws IOException{
        try(var in=new BufferedReader(new InputStreamReader(Objects.requireNonNull(StockBootNativePlacesTest.class
                .getResourceAsStream("/calcite/runtime/stock-boot-inner-places-native.tsv")),StandardCharsets.US_ASCII))){
            var row=Objects.requireNonNull(in.readLine()).split("\t");
            check(row.length==8&&in.readLine()==null,"native complete places proof");return row;
        }
    }
    private static BasicFileAttributes attrs(Path path)throws IOException{return Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);}
    public static void main(String... args)throws Exception{
        String source=System.getenv("CALCITE_TEST_SERVER_JAR");
        if(source==null){StandaloneSkip.missing("CALCITE_TEST_SERVER_JAR");return;}
        var root=Files.createTempDirectory("native-boot-inner-places");
        try{
            var expected=nativeRow();Path jar=Path.of(source),cache=root.resolve("cache"),blocked=root.resolve("blocked");
            byte[] blocker={2,4,6};Files.write(blocked,blocker);
            var memory=VerifiedVanillaBundle.openForBoot(jar,blocked);
            check(Arrays.equals(memory.bootLocations(),new byte[]{0})&&Arrays.equals(blocker,Files.readAllBytes(blocked)),"native memory false marker");
            var cold=VerifiedVanillaBundle.openForBoot(jar,cache);
            byte[] part=cold.bootLocations();var placeFile=cache.resolve("vanilla-26.4.1-boot-places.bin");var before=attrs(placeFile);
            check(Arrays.equals(part,Files.readAllBytes(placeFile))&&part.length==Integer.parseInt(expected[3])
                    &&SavedWorldWritePlan.digest(part).equals(expected[4]),"native actual complete physical places bytes");
            var crc=new CRC32();crc.update(part);check(crc.getValue()==Long.parseUnsignedLong(expected[5]),"native places CRC");
            var reader=new PacketReader(part);
            check(reader.bool()&&reader.byteArray(16<<20).length==Integer.parseInt(expected[1])
                    &&reader.byteArray(16<<20).length==Integer.parseInt(expected[2]),"native table/name span extents");
            reader.finish();
            var warm=VerifiedVanillaBundle.openForBoot(root.resolve("not-present.jar"),cache);
            var after=attrs(placeFile);check(Arrays.equals(part,warm.bootLocations())&&Arrays.equals(part,Files.readAllBytes(placeFile))
                    &&Objects.equals(before.fileKey(),after.fileKey())&&before.lastModifiedTime().equals(after.lastModifiedTime()),
                    "warm exact physical places rewritten");
            var names=warm.worldFileNames();
            check(names==warm.worldFileNames()&&names.equals(cold.worldFileNames())&&names.equals(memory.worldFileNames())
                    &&names.size()==Integer.parseInt(expected[0]),"one native order for the actual pinned inner archive");
            byte[] lent=warm.bootLocations();lent[lent.length-1]^=1;
            check(Arrays.equals(part,warm.bootLocations()),"places immutable-image ownership");
            long total=0;var manifest=MessageDigest.getInstance("SHA-256");var member=MessageDigest.getInstance("SHA-256");
            for(var name:names){
                byte[] actual=warm.readWorldFile(name,16<<20),reference=memory.readWorldFile(name,16<<20);
                check(Arrays.equals(actual,reference),"actual warm local member differs "+name);
                total+=actual.length;
                var row=name+"\t"+actual.length+"\t"+HexFormat.of().formatHex(member.digest(actual))+"\n";
                manifest.update(row.getBytes(StandardCharsets.UTF_8));
            }
            var body=HexFormat.of().formatHex(manifest.digest());
            check(total==Long.parseLong(expected[6])&&body.equals(expected[7]),"native complete sorted physical warm member manifest "+body);
            System.out.println("Native REST places: "+names.size()+" rows, "+expected[1]+" table + "+expected[2]+" name bytes, "+part.length+
                    " exact physical bytes; every warm member exact ("+total+" raw bytes), physical cache inode/time retained");
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
