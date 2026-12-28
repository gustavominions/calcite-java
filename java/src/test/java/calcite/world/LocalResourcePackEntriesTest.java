package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipFile;

/** CAL-3159: exact native unnamed entries compound, actual sorted streamed 250 MiB local output. */
public final class LocalResourcePackEntriesTest {
    private static final long LIMIT=262_144_000L;
    private static final byte[] META="{\"pack\":{\"description\":\"entries\"}}".getBytes(StandardCharsets.UTF_8);
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void field(DataOutputStream out,String name,int size)throws IOException{
        byte[] text=name.getBytes(StandardCharsets.US_ASCII);out.writeByte(7);out.writeShort(text.length);out.write(text);out.writeInt(size);
    }
    private static Path sparse(Path root,String name,long raw)throws IOException{
        Path file=root.resolve(name);try(var channel=FileChannel.open(file,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)){
            var bytes=new ByteArrayOutputStream();try(var out=new DataOutputStream(bytes)){
                out.writeByte(10);field(out,"pack.mcmeta",META.length);out.write(META);field(out,"assets/sparse.bin",Math.toIntExact(raw-META.length));
            }
            var head=ByteBuffer.wrap(bytes.toByteArray());while(head.hasRemaining())channel.write(head);
            channel.position(channel.position()+raw-META.length);channel.write(ByteBuffer.wrap(new byte[]{0}));
        }return file;
    }
    private static void refused(Path input,Path output)throws IOException{
        try{LocalResourcePackBuilder.buildEntries(input,output);throw new AssertionError("bad entries accepted "+input);}
        catch(IOException expected){check(Files.notExists(output),"bad entries published partial ZIP");}
    }
    private static Path raw(Path root,String name,String... names)throws IOException{
        Path file=root.resolve(name);try(var out=new DataOutputStream(Files.newOutputStream(file))){
            out.writeByte(10);for(String entry:names){field(out,entry,0);}out.writeByte(0);
        }return file;
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("local-native-pack-entries");
        try{
            var folder=Files.createDirectory(root.resolve("folder"));Files.write(folder.resolve("pack.mcmeta"),META);
            Files.createDirectories(folder.resolve("assets/a"));byte[] data={0,1,-1,42};Files.write(folder.resolve("assets/a/z.bin"),data);
            var entries=new LinkedHashMap<String,Tag>();entries.put("pack.mcmeta",new ByteArrayTag(META));entries.put("assets/a/z.bin",new ByteArrayTag(data));
            Path nbt=root.resolve("entries.nbt");Files.write(nbt,NbtCodec.writeNetwork(new CompoundTag(entries)));
            var first=LocalResourcePackBuilder.build(folder,root.resolve("folder.zip"));var second=LocalResourcePackBuilder.buildEntries(nbt,root.resolve("entries.zip"));
            check(first.sha1().equals(second.sha1())&&Arrays.equals(Files.readAllBytes(first.archive()),Files.readAllBytes(second.archive())),"identical sorted Java folder/entries ZIP bytes");
            check(second.files()==2&&second.rawBytes()==META.length+data.length,"exact native entry bytes");
            for(var bad:List.of(raw(root,"traversal.nbt","pack.mcmeta","../a.txt"),raw(root,"absolute.nbt","pack.mcmeta","/a.txt"),raw(root,"duplicates.nbt","pack.mcmeta","a","A"),
                    raw(root,"filefolder.nbt","pack.mcmeta","a","a/b"),raw(root,"missing.nbt","assets/a/pack.mcmeta"),raw(root,"duplicateExact.nbt","pack.mcmeta","pack.mcmeta")))
                refused(bad,root.resolve("bad.zip"));
            Path wrong=root.resolve("wrong.nbt");Files.write(wrong,NbtCodec.writeNetwork(new CompoundTag(Map.of("pack.mcmeta",new StringTag("not bytes")))));refused(wrong,root.resolve("wrong.zip"));
            Path trailing=root.resolve("trailing.nbt");Files.write(trailing,Files.readAllBytes(nbt));Files.write(trailing,new byte[]{0},StandardOpenOption.APPEND);refused(trailing,root.resolve("trailing.zip"));
            Path count=root.resolve("count.nbt");try(var out=new DataOutputStream(Files.newOutputStream(count))){out.writeByte(10);field(out,"pack.mcmeta",0);
                for(int i=1;i<16384;i++)field(out,"assets/a/f"+i,0);out.writeByte(0);}
            check(LocalResourcePackBuilder.buildEntries(count,root.resolve("count.zip")).files()==16384,"exact native entry count");
            Path overflow=root.resolve("count-over.nbt");try(var out=new DataOutputStream(Files.newOutputStream(overflow))){out.writeByte(10);field(out,"pack.mcmeta",0);
                for(int i=1;i<=16384;i++)field(out,"assets/a/f"+i,0);out.writeByte(0);}refused(overflow,root.resolve("count-over.zip"));
            long overhead=1L+7+"pack.mcmeta".length()+7+"assets/sparse.bin".length()+1,largestRaw=LIMIT-overhead;
            var largestInput=sparse(root,"largest.nbt",largestRaw);check(Files.size(largestInput)==LIMIT,"native encoded request cap fixture");
            var largest=LocalResourcePackBuilder.buildEntries(largestInput,root.resolve("largest.zip"));
            check(largest.rawBytes()==largestRaw&&largest.size()<2_000_000,"exact 250 MiB streamed sparse encoded entries");
            try(var zip=new ZipFile(largest.archive().toFile())){check(zip.getEntry("assets/sparse.bin").getSize()==largestRaw-META.length,"raw sparse payload exact length");}
            refused(sparse(root,"too-large.nbt",largestRaw+1),root.resolve("over.zip"));
            System.out.println("native entries: byte-identical deterministic Java folder ZIP, traversal/duplicates/type/trailing refused, 16384/+1 files and exact 262144000/+1 encoded bytes under small heap");
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
