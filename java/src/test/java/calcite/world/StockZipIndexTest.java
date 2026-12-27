package calcite.world;

import calcite.test.StandaloneSkip;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.StandardOpenOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** CAL-1818: physical ZIP order and data from the pinned, actual Java stock boot owner. */
public final class StockZipIndexTest {
    private static final String SERVER="META-INF/versions/26.4.1/server-26.4.1.jar",
            GSON="META-INF/libraries/com/google/code/gson/gson/2.15.0/gson-2.15.0.jar";
    public static void main(String[] args)throws Exception{
        String configured=System.getenv("CALCITE_TEST_SERVER_JAR");
        if(configured==null){StandaloneSkip.missing("CALCITE_TEST_SERVER_JAR");return;}
        Path jar=Path.of(configured);
        var bundle=VerifiedVanillaBundle.openIndexed(jar);
        byte[] inner=null,gson=null;
        // Independent original sequential extraction, already authenticated by actual owner.
        try(var zip=new ZipInputStream(Files.newInputStream(jar))){
            for(var e=zip.getNextEntry();e!=null;e=zip.getNextEntry()){
                if(e.getName().equals(SERVER))inner=zip.readAllBytes();
                else if(e.getName().equals(GSON))gson=zip.readAllBytes();
            }
        }
        check(inner!=null&&gson!=null&&Arrays.equals(gson,bundle.gsonBytes()),"outer members");
        check(sha(inner).equals("806f583879ef42ce53b9f2bc27d4af5334168e1d1a6ce39112cfa5c9421aca5f"),"inner digest");
        byte[] a=new byte[8192],b=new byte[8192];
        var digest=MessageDigest.getInstance("SHA-256");
        long bytes=0,compressed=0;int count=0,selected=0;
        try(var old=new ZipInputStream(new ByteArrayInputStream(inner));var indexed=bundle.serverEntries()){
            for(var e=old.getNextEntry();e!=null;e=old.getNextEntry()){
                var peer=indexed.getNextEntry();metadata(e,peer);
                count++;
                digest.update(e.getName().getBytes(StandardCharsets.UTF_8));digest.update((byte)0);
                for(;;){
                    int x=old.readNBytes(a,0,a.length),y=indexed.readNBytes(b,0,b.length);
                    check(x==y&&Arrays.mismatch(a,0,x,b,0,y)==-1,"bytes "+e.getName());
                    digest.update(a,0,x);bytes+=x;
                    if(x==0)break;
                }
                metadata(e,peer);compressed+=e.getCompressedSize();
                if(e.getName().startsWith("data/")&&!e.isDirectory())selected++;
            }
            check(indexed.getNextEntry()==null,"extra entry");
        }
        check(count==19142&&bytes==60_981_130L&&compressed==23_171_332L,
                "complete pinned physical archive");
        String hash=HexFormat.of().formatHex(digest.digest());
        check(hash.equals("bc7de0d58fc84524470dba4188b8fe9ad911fb737b8ca64cb037b90356d2c672"),"physical manifest digest");
        var index=new StockZipIndex(inner);
        // Direct named entry uses the same path as the real outer bundle; no unrelated read.
        byte[] named=index.read("data/minecraft/zombie_nautilus_variant/warm.json",280);
        check(named!=null&&named.length==280&&index.read("absent",100)==null,"named lookup");
        try{index.read("data/minecraft/zombie_nautilus_variant/warm.json",279);throw new AssertionError("member bound");}
        catch(IOException expected){check(expected.getMessage().contains("bound"),"wrong bound failure");}
        try(var skipped=index.cursor();var partial=index.cursor()){
            int seen=0;
            for(var e=skipped.getNextEntry();e!=null;e=skipped.getNextEntry()){
                check(skipped.compressedBytesRead()==0,"unrequested member inflated");seen++;
            }
            check(seen==count&&skipped.compressedBytesRead()==0,"all unrequested members");
            var first=partial.getNextEntry();
            check(first.getName().equals("META-INF/MANIFEST.MF")&&partial.available()==1,"first entry");
            byte[] prefix=partial.readNBytes(17);
            check(prefix.length==17&&partial.compressedBytesRead()>0,"lazy inflation");
            partial.closeEntry();
            check(partial.compressedBytesRead()==first.getCompressedSize()&&partial.available()==0,"partial read CRC fence");
            var second=partial.getNextEntry();
            check(second!=null&&partial.skip(11)==11,"skip requested member");
            partial.closeEntry();
            check(partial.compressedBytesRead()==second.getCompressedSize(),"skip CRC fence");
            // Public cursor retains independent entries, not a mutable shared ZipEntry.
            check(first.getName().equals("META-INF/MANIFEST.MF")&&first.getSize()==2_872_350,"old entry stable");
        }
        try(var indexCursor=bundle.serverEntries();var old=new ZipInputStream(new ByteArrayInputStream(inner))){
            var first=indexCursor.getNextEntry();old.getNextEntry();
            check(indexCursor.read()==old.read(),"single-byte read");
            check(indexCursor.skip(32)==old.skip(32),"skip");
            check(Arrays.equals(indexCursor.readNBytes(80),old.readNBytes(80)),"read after skip");
            indexCursor.getNextEntry();old.getNextEntry();check(first.getSize()==2_872_350,"advance CRC/size");
            check(Arrays.equals(indexCursor.readAllBytes(),old.readAllBytes()),"next entry after partial");
        }
        // A correctly sized wrong archive cannot reach the private index from the owner.
        Path bad=Files.createTempFile("stock-archive-wrong-hash-",".jar");
        try{
            try(var file=FileChannel.open(bad,StandardOpenOption.WRITE)){
                file.position(Files.size(jar)-1);file.write(ByteBuffer.wrap(new byte[]{0}));
            }
            try{VerifiedVanillaBundle.openIndexed(bad);throw new AssertionError("wrong hash accepted");}
            catch(IOException expected){check(expected.getMessage().contains("SHA-256"),"wrong hash fence");}
        }finally{Files.deleteIfExists(bad);}
        // Defense-in-depth CRC fixture for the *private* reader. Production rejects
        // these modified bytes at SHA verification before constructing the index.
        byte[] wrongCrc=inner.clone();
        int end=wrongCrc.length-22;
        int central=ByteBuffer.wrap(wrongCrc,end+16,4).order(ByteOrder.LITTLE_ENDIAN).getInt();
        String last="data/minecraft/zombie_nautilus_variant/warm.json";
        int lastCentral=end-46-last.getBytes(StandardCharsets.UTF_8).length;
        wrongCrc[central-12]^=1;wrongCrc[lastCentral+16]^=1;
        try{new StockZipIndex(wrongCrc).read(last,280);throw new AssertionError("wrong CRC accepted");}
        catch(IOException expected){check(expected.getMessage().contains("inflated sums"),"wrong CRC fence");}
        System.out.println("CAL-1818: "+count+" ordered entries, "+selected+" stock data files, "+bytes
                +" exact bytes; "+compressed+" compressed bytes; physical-order SHA-256 "+hash
                +"; skip-only cursor consumed 0 compressed bytes, independent CRC/size fences");
    }
    private static void metadata(ZipEntry a,ZipEntry b){
        check(b!=null&&a.getName().equals(b.getName())&&a.isDirectory()==b.isDirectory()
                &&a.getMethod()==b.getMethod()&&a.getSize()==b.getSize()
                &&a.getCompressedSize()==b.getCompressedSize()&&a.getCrc()==b.getCrc()
                &&a.getTimeLocal().equals(b.getTimeLocal())&&a.getTime()==b.getTime()
                &&Arrays.equals(a.getExtra(),b.getExtra()),"metadata "+a.getName());
    }
    private static String sha(byte[] bytes)throws Exception{
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
    private static void check(boolean yes,String detail){if(!yes)throw new AssertionError(detail);}

}
