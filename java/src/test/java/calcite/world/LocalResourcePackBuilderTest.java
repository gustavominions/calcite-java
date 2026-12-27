package calcite.world;

import calcite.ServerMain;
import calcite.wire.ResourcePackDownloads;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.ZipFile;

/** D2661: actual owned local folder artifact, native file/raw limits. */
public final class LocalResourcePackBuilderTest {
    private static final long LIMIT=262_144_000L;
    private static final byte[] META="{\"pack\":{\"description\":\"fixture\",\"min_format\":[104,0],\"max_format\":[104,0]}}".getBytes(StandardCharsets.UTF_8);
    private static void check(boolean ok,String text){if(!ok)throw new AssertionError(text);}
    private static void eq(Object a,Object b){check(Objects.equals(a,b),a+" != "+b);}
    private static Path folder(Path temp,String name)throws Exception{
        Path root=Files.createDirectory(temp.resolve(name));Files.write(root.resolve("pack.mcmeta"),META);return root;
    }
    private static void put(Path root,String name,byte[] bytes)throws Exception{
        Path p=root.resolve(name);Files.createDirectories(p.getParent());Files.write(p,bytes);
    }
    private static void refuse(Path root,Path output,String message)throws Exception{
        try{LocalResourcePackBuilder.build(root,output);throw new AssertionError("created invalid pack: "+output);}
        catch(java.io.IOException refused){check(refused.getMessage().contains(message),refused.toString());}
    }
    private static List<String> names(ZipFile zip){return zip.stream().map(e->e.getName()).toList();}

    public static void main(String[] args)throws Exception{
        Path temp=Files.createTempDirectory("stock-resource-folder");
        try {
            Path source=folder(temp,"source");
            byte[] first={1,2,3},last={6,5,4,3};put(source,"assets/test/z.bin",last);put(source,"assets/test/a.bin",first);
            put(source,".DS_Store",new byte[]{1});put(source,"assets/.ignored/hidden.bin",new byte[]{2});
            Files.createDirectories(source.resolve("empty-dir"));
            Path one=temp.resolve("one.zip"),two=temp.resolve("two.zip");
            var made=LocalResourcePackBuilder.build(source,one);
            eq(made.files(),3);eq(made.rawBytes(),(long)META.length+first.length+last.length);
            eq(made.size(),Files.size(one));
            byte[] raw=Files.readAllBytes(one);
            eq(made.sha1(),HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(raw)));
            try(var zip=new ZipFile(one.toFile(),StandardCharsets.UTF_8)){
                eq(names(zip),List.of("assets/test/a.bin","assets/test/z.bin","pack.mcmeta"));
                for(var expected:Map.of("assets/test/a.bin",first,"assets/test/z.bin",last,"pack.mcmeta",META).entrySet())
                    try(var in=zip.getInputStream(zip.getEntry(expected.getKey()))){check(Arrays.equals(in.readAllBytes(),expected.getValue()),expected.getKey());}
            }
            eq(ServerMain.run(new String[]{"--pack-resource-folder",source.toString(),two.toString()}),0);
            check(Arrays.equals(raw,Files.readAllBytes(two)),"same source not deterministic");
            var mark=FileTime.fromMillis(946684800000L);Files.setLastModifiedTime(one,mark);
            refuse(source,one,"already exists");eq(Files.getLastModifiedTime(one),mark);
            check(Arrays.equals(raw,Files.readAllBytes(one)),"existing archive overwritten");
            refuse(source,source.resolve("inside.zip"),"outside");check(Files.notExists(source.resolve("inside.zip")),"output in input");
            // Both local callers explicitly request the same new output.
            // Exactly one complete artifact may win, never a replacement
            // after the competing caller's no-existence check.
            Path second=folder(temp,"second-source");put(second,"assets/test/second.bin",new byte[]{9,8,7});
            Path race=temp.resolve("race.zip");
            try(var threads=java.util.concurrent.Executors.newFixedThreadPool(2)){
                var barrier=new java.util.concurrent.CyclicBarrier(2);
                var tasks=new ArrayList<java.util.concurrent.Future<Optional<LocalResourcePackBuilder.Built>>>();
                for(Path input:List.of(source,second))tasks.add(threads.submit(()->{
                    barrier.await();
                    try{return Optional.of(LocalResourcePackBuilder.build(input,race));}
                    catch(java.io.IOException refused){return Optional.empty();}
                }));
                var results=new ArrayList<LocalResourcePackBuilder.Built>();
                for(var task:tasks)task.get(10,java.util.concurrent.TimeUnit.SECONDS).ifPresent(results::add);
                eq(results.size(),1);
                eq(results.getFirst().sha1(),HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(Files.readAllBytes(race))));
            }

            Path missing=Files.createDirectory(temp.resolve("missing"));
            put(missing,"assets/test/pack.mcmeta",META);
            refuse(missing,temp.resolve("missing.zip"),"root");
            check(Files.notExists(temp.resolve("missing.zip")),"nested metadata accepted");

            if(Files.getFileStore(temp).supportsFileAttributeView("posix")){
                var linked=folder(temp,"linked");Files.createSymbolicLink(linked.resolve("linked-file"),source.resolve("pack.mcmeta"));
                refuse(linked,temp.resolve("linked.zip"),"link");check(Files.notExists(temp.resolve("linked.zip")),"link followed");
                Files.createSymbolicLink(temp.resolve("linked-root"),source);
                refuse(temp.resolve("linked-root"),temp.resolve("linked-root.zip"),"real directory");
                Files.createSymbolicLink(temp.resolve("linked-output.zip"),one);
                refuse(source,temp.resolve("linked-output.zip"),"already exists");
                check(Files.isSymbolicLink(temp.resolve("linked-output.zip")),"output symlink overwritten");
                var portable=folder(temp,"portable");put(portable,"assets/test/bad name.bin",first);
                refuse(portable,temp.resolve("portable.zip"),"portable");
                var clash=folder(temp,"clash");put(clash,"Folder/file.bin",first);
                if(Files.notExists(clash.resolve("folder"))){
                    put(clash,"folder/other.bin",last);refuse(clash,temp.resolve("clash.zip"),"folders share");
                }
                var fileClash=folder(temp,"file-clash");put(fileClash,"A",first);
                if(Files.notExists(fileClash.resolve("a"))){
                    put(fileClash,"a/z.bin",last);refuse(fileClash,temp.resolve("file-clash.zip"),"also a folder");
                }
            }

            Path count=folder(temp,"count");
            Path leaf=Files.createDirectory(count.resolve("entries"));
            for(int i=0;i<LocalResourcePackBuilder.MAX_FILES-1;i++)Files.createFile(leaf.resolve("f%05d".formatted(i)));
            Path fullCount=temp.resolve("full-count.zip");
            var countPack=LocalResourcePackBuilder.build(count,fullCount);
            eq(countPack.files(),16384);eq(countPack.rawBytes(),(long)META.length);
            try(var zip=new ZipFile(fullCount.toFile())){
                eq(zip.size(),16384);eq(names(zip).getFirst(),"entries/f00000");eq(names(zip).getLast(),"pack.mcmeta");
            }
            Files.createFile(leaf.resolve("one-more"));
            Path countRefused=temp.resolve("count-over.zip");refuse(count,countRefused,"16384 files");check(Files.notExists(countRefused),"count +1 artifact");

            // Exact raw aggregate 250 MiB with a sparse real zero asset.
            Path large=folder(temp,"large"),payload=large.resolve("asset.bin");
            long payloadSize=LIMIT-META.length;
            try(var channel=FileChannel.open(payload,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)){
                channel.position(payloadSize-1);channel.write(ByteBuffer.wrap(new byte[]{0}));
            }
            Path full=temp.resolve("raw-full.zip");var largePack=LocalResourcePackBuilder.build(large,full);
            eq(largePack.rawBytes(),LIMIT);eq(largePack.files(),2);
            try(var archive=new ZipFile(full.toFile())){
                var entry=archive.getEntry("asset.bin");eq(entry.getSize(),payloadSize);
                try(var in=archive.getInputStream(entry)){
                    byte[] buf=new byte[65536],zeros=new byte[65536];long read=0;int n;
                    while((n=in.read(buf))>=0){if(n==0)continue;check(Arrays.mismatch(buf,0,n,zeros,0,n)==-1,"raw sparse contents");read+=n;}
                    eq(read,payloadSize);
                }
            }
            try(var downloads=new ResourcePackDownloads("/packs/")){
                eq(downloads.publish(full,"large.zip"),largePack.sha1());
                Files.write(payload,new byte[]{1},StandardOpenOption.APPEND);
                Path over=temp.resolve("raw-over.zip");
                refuse(large,over,"262144000 bytes together");
                check(Files.notExists(over)&&downloads.withdraw(largePack.sha1()),"raw refusal changed earlier pack");
            }
            try(var files=Files.list(temp)){
                check(files.noneMatch(p->p.getFileName().toString().startsWith(".calcite-resource-")),"abandoned stage");
            }
            System.out.println("native sorted folder/root/hidden/clash rules; actual 16384 files/+1 and 262144000 raw bytes/+1; exact contents, deterministic local ZIP, concurrent no-replace and valid SHA-1; no automatic serving");
        } finally {
            try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
    }
}
