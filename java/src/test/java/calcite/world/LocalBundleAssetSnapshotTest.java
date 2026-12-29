package calcite.world;

import calcite.ServerMain;
import calcite.plugin.LegacyBundle;
import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

import static calcite.world.LocalMergedResourcePackTest.*;

public final class LocalBundleAssetSnapshotTest {
    record File(String name,String text){}
    static String manifest(String id){
        return "id = \""+id+"\"\nversion = \"1.0.0\"\napi_version = \"1.0\"\n\n[directory]\ndescription_file = \"assets/demo/page/about.md\"\ntranslations_file = \"assets/demo/page/texts.json\"\n";
    }
    static List<File> ONE=List.of(new File(lang,"one lang"),new File(model,"one model"),
            new File("assets/demo/textures/a.bin","one texture"),new File("assets/demo/page/about.md","not served"),
            new File("assets/demo/page/texts.json","not served"),new File("assets/about.md","root ignored"));
    static List<File> TWO=List.of(new File(model,"two model"),new File(lang,"two lang"),new File("assets/demo/textures/z.bin","two texture"));
    static Path bundle(Path temp,String id,List<File> files)throws IOException{
        Path path=temp.resolve(id+".calcite");
        // A local read-only bundle need not have the directory store's canonical
        // physical record order. Preserve the selected archive's entry order.
        try(var zip=new ZipOutputStream(Files.newOutputStream(path,StandardOpenOption.CREATE_NEW),StandardCharsets.UTF_8)){
            add(zip,"plugin.toml",manifest(id));
            for(var file:files)add(zip,file.name,file.text);
        }
        return path;
    }
    static void add(ZipOutputStream zip,String name,String text)throws IOException{
        byte[] data=text.getBytes(StandardCharsets.UTF_8);var entry=new ZipEntry(name);var crc=new CRC32();crc.update(data);
        entry.setMethod(ZipEntry.STORED);entry.setSize(data.length);entry.setCompressedSize(data.length);entry.setCrc(crc.getValue());
        zip.putNextEntry(entry);zip.write(data);zip.closeEntry();
    }
    static LocalMergedResourcePack.Input input(String id,Path archive)throws IOException{
        return LocalMergedResourcePack.Input.bundle(id,archive,LegacyBundle.sha256(archive));
    }
    static Path source(Path temp)throws IOException{
        Path root=Files.createDirectory(temp.resolve("source"));
        put(root,"plugin.toml",manifest("source"));put(root,model,"source model");put(root,lang,"source lang");
        put(root,"assets/demo/textures/source.bin","source texture");put(root,"assets/demo/page/about.md","not served");
        return root;
    }
    static List<String> rows(String label,LocalMergedResourcePack.Built made){
        var out=new ArrayList<String>();
        for(var c:made.conflicts())out.add(label+"\t"+c.name()+"\t"+c.winner()+"\t"+c.previous());
        out.add(label+"\tzip\t"+made.archive().sha1());return out;
    }
    static LocalMergedResourcePack.Built merge(List<LocalMergedResourcePack.Input> inputs,Path path)throws Exception{
        return LocalMergedResourcePack.build(inputs,path).orElseThrow();
    }
    static void compare(Path actual,Path expected)throws IOException{
        check(Arrays.equals(Files.readAllBytes(actual),Files.readAllBytes(expected)),"native stored ZIP byte mismatch");
    }
    static void large(Path temp)throws Exception{
        Path root=Files.createDirectory(temp.resolve("large-source"));put(root,"plugin.toml",manifest("large"));
        Path payload=Files.createDirectories(root.resolve("assets/demo/textures")).resolve("large.bin");
        try(var channel=FileChannel.open(payload,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)){
            channel.position((128L<<20)-1);channel.write(ByteBuffer.wrap(new byte[]{0}));
        }
        Path archive=LocalPluginBundleBuilder.build(root,temp.resolve("large.calcite")).bundle();
        var result=merge(List.of(input("large",archive)),temp.resolve("large.zip"));
        try(var zip=new ZipFile(result.archive().archive().toFile())){
            var entry=zip.getEntry("assets/demo/textures/large.bin");eq(entry.getSize(),128L<<20);eq(entry.getMethod(),0);
            long count=0;var crc=new CRC32();try(var in=zip.getInputStream(entry)){byte[] buffer=new byte[65536];for(int n;(n=in.read(buffer))!=-1;){count+=n;crc.update(buffer,0,n);}}
            eq(count,128L<<20);eq(crc.getValue(),entry.getCrc());
        }
        check(result.archive().size()>=(128L<<20),"actual stored ZIP data volume");
    }
    public static void main(String[] args)throws Exception{
        Path temp=Files.createTempDirectory("local-bundle-asset-snapshot");
        try{
            Path one=bundle(temp,"one",ONE),two=bundle(temp,"two",TWO),source=source(temp);
            Path empty=bundle(temp,"empty",List.of(new File("assets/demo/page/about.md","not served"),new File("assets/demo/page/texts.json","not served")));
            check(LocalMergedResourcePack.build(List.of(input("empty",empty)),temp.resolve("empty.zip")).isEmpty(),"page-only bundle creates pack");
            var bundles=merge(List.of(input("one",one),input("two",two)),temp.resolve("bundles.zip"));
            var mixedInputs=List.of(new LocalMergedResourcePack.Input("source",source,true),input("one",one),input("two",two));
            var mixed=merge(mixedInputs,temp.resolve("mixed.zip"));
            eq(bundles.archive().sha1(),"f1eb83490fff88257ab49fe5f573b0284677214c");
            eq(mixed.archive().sha1(),"3e49bfe51b5f1cd38cf7df31a562fe48ae4dfbd1");
            eq(mixed.modelOwners(),Map.of(model,"two"));
            eq(mixed.conflicts(),List.of(new LocalMergedResourcePack.Conflict(lang,"one","source"),
                    new LocalMergedResourcePack.Conflict(model,"one","source"),new LocalMergedResourcePack.Conflict(model,"two","one"),
                    new LocalMergedResourcePack.Conflict(lang,"two","one")));
            if(args.length>0){
                Path nativeDir=Path.of(args[0]);compare(bundles.archive().archive(),nativeDir.resolve("bundles.zip"));
                compare(mixed.archive().archive(),nativeDir.resolve("mixed.zip"));
                var nativeMixed=merge(List.of(new LocalMergedResourcePack.Input("source",nativeDir.resolve("source"),true),
                        input("one",nativeDir.resolve("one.calcite")),input("two",nativeDir.resolve("two.calcite"))),temp.resolve("actual-native-inputs.zip"));
                compare(nativeMixed.archive().archive(),mixed.archive().archive());eq(nativeMixed.conflicts(),mixed.conflicts());
                if(args.length>1){var transcript=new ArrayList<>(rows("bundles",bundles));transcript.addAll(rows("mixed",mixed));eq(transcript,Files.readAllLines(Path.of(args[1])));}
            }
            Path cli=temp.resolve("cli.zip");
            eq(ServerMain.run(new String[]{"--pack-resource-bundle-assets",cli.toString(),"one="+LegacyBundle.sha256(one)+"="+one,"two="+LegacyBundle.sha256(two)+"="+two}),0);
            compare(cli,bundles.archive().archive());
            try(var zip=new ZipFile(mixed.archive().archive().toFile())){
                eq(zip.stream().map(ZipEntry::getName).toList(),List.of("pack.mcmeta",model,lang,"assets/demo/textures/a.bin","assets/demo/textures/source.bin","assets/demo/textures/z.bin"));
            }
            refuse(List.of(LocalMergedResourcePack.Input.bundle("one",one,"0".repeat(64))),temp.resolve("wrong-pin.zip"),"SHA-256");
            refuse(List.of(input("wrong",one)),temp.resolve("wrong-id.zip"),"matching literal id");
            Path original=Files.copy(one,temp.resolve("mutable.calcite"));String old=LegacyBundle.sha256(original);
            Path privateDir;
            try(var spools=new LocalBundleAssetSnapshot.Spools()){
                var captured=LocalBundleAssetSnapshot.capture(original,old,"one",spools);privateDir=captured.spool().getParent();
                eq(captured.assets().stream().map(LocalBundleAssetSnapshot.Asset::name).toList(),List.of(lang,model,"assets/demo/textures/a.bin"));
                Files.write(original,new byte[]{1},StandardOpenOption.TRUNCATE_EXISTING);
                var first=captured.assets().getFirst();var bytes=ByteBuffer.allocate(first.size());
                try(var in=FileChannel.open(captured.spool(),StandardOpenOption.READ)){while(bytes.hasRemaining())check(in.read(bytes,first.offset()+bytes.position())>0,"private asset spool truncated");}
                eq(new String(bytes.array(),StandardCharsets.UTF_8),"one lang");
                refuse(List.of(LocalMergedResourcePack.Input.bundle("one",original,old)),temp.resolve("changed.zip"),"SHA-256");
            }
            check(Files.notExists(privateDir),"private bundle asset snapshot remained after close");
            if(Files.getFileStore(temp).supportsFileAttributeView("posix")){
                Path alias=temp.resolve("linked.calcite");Files.createSymbolicLink(alias,one);
                refuse(List.of(LocalMergedResourcePack.Input.bundle("one",alias,LegacyBundle.sha256(one))),temp.resolve("link.zip"),"real local");
            }
            // Verify actual raw stream and selected asset CRC at the individual native-size bound.
            large(temp);
            live(temp,bundles.archive(),mixed.archive(),one);
            System.out.println("green: native source+bundle snapshots and archive order; exact stored ZIPs/owner/hash, page omissions, one pinned selected-spool read, 128MiB actual raw asset under limited heap, local worker cold successor");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
