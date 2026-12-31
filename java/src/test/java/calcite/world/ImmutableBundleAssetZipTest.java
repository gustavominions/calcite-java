package calcite.world;

import calcite.plugin.LegacyBundle;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/** Real selected immutable local bundle assets: exact native ZIP and cold file receipts. */
public final class ImmutableBundleAssetZipTest {
    private static final String MODEL="assets/demo/items/front.json";
    private static final String SOURCE="assets/demo/textures/loose.bin";
    private static final String BEFORE="assets/demo/textures/edge_before.bin";
    private static final String AFTER="assets/demo/textures/edge_after.bin";
    private static final String PAGE="assets/demo/page/about.md";
    private static final String RESOURCE="/calcite/runtime/immutable-bundle-asset-zip-source.tsv";
    private record Expected(String name,long bytes,String sha1,String sha256,int conflicts,String order){}
    private static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
    private static byte[] text(String value){return value.getBytes(StandardCharsets.UTF_8);}
    private static byte[] data(int n,int seed){
        byte[] out=new byte[n];for(int j=0;j<n;j++)out[j]=(byte)(j*31+seed*17);return out;
    }
    private static String manifest(String id){
        return "id = \""+id+"\"\nversion = \"1.0.0\"\napi_version = \"1.0\"\n[directory]\ndescription_file = \""+PAGE+"\"\n";
    }
    private static void add(ZipOutputStream zip,String name,byte[] bytes)throws IOException{
        var crc=new CRC32();crc.update(bytes);var e=new ZipEntry(name);
        e.setMethod(ZipEntry.STORED);e.setSize(bytes.length);e.setCompressedSize(bytes.length);e.setCrc(crc.getValue());
        zip.putNextEntry(e);zip.write(bytes);zip.closeEntry();
    }
    private static Path bundle(Path root,String id,boolean first)throws IOException{
        Path path=root.resolve(id+".calcite");
        try(var zip=new ZipOutputStream(Files.newOutputStream(path,StandardOpenOption.CREATE_NEW),StandardCharsets.UTF_8)){
            add(zip,"plugin.toml",text(manifest(id)));
            add(zip,PAGE,text("not served"));add(zip,"assets/about.md",text("root ignored"));
            for(int j=0;j<6144;j++){
                int i=first?j:9215-j;
                add(zip,"assets/demo/textures/a_"+i+".bin",data(i%41,i+(first?0:117)));
            }
            add(zip,MODEL,text(first?"{}":"{\"model\":\"demo:front\"}"));
            if(first){
                add(zip,BEFORE,data(65536-30-BEFORE.length(),1));
                add(zip,AFTER,data(65536-30-AFTER.length()+1,2));
                add(zip,"assets/demo/textures/large.bin",data(196731,3));
                add(zip,"assets/demo/textures/empty.bin",new byte[0]);
            }
        }
        return path;
    }
    private static Path loose(Path root)throws IOException{
        Path source=Files.createDirectory(root.resolve("source"));
        Files.writeString(source.resolve("plugin.toml"),manifest("source"));
        Files.createDirectories(source.resolve(SOURCE).getParent());Files.write(source.resolve(SOURCE),data(747,19));
        return source;
    }
    private static LocalMergedResourcePack.Input input(String id,Path path)throws IOException{
        return LocalMergedResourcePack.Input.bundle(id,path,LegacyBundle.sha256(path));
    }
    private static List<Expected> expectations()throws IOException{
        try(var in=Objects.requireNonNull(ImmutableBundleAssetZipTest.class.getResourceAsStream(RESOURCE))){
            var values=new ArrayList<Expected>();
            for(var line:new String(in.readAllBytes(),StandardCharsets.UTF_8).lines().toList()){
                var f=line.split("\t");values.add(new Expected(f[0],Long.parseLong(f[1]),f[2],f[3],Integer.parseInt(f[4]),f[5]));
            }
            return List.copyOf(values);
        }
    }
    private static String hash(byte[] data,String type)throws Exception{
        return HexFormat.of().formatHex(MessageDigest.getInstance(type).digest(data));
    }
    private static String order(List<LocalMergedResourcePack.Conflict> rows)throws Exception{
        var out=new StringBuilder();for(var c:rows)out.append(c.name()).append('\t').append(c.winner()).append('\t').append(c.previous()).append('\n');
        return hash(text(out.toString()),"SHA-256");
    }
    private static LocalMergedResourcePack.Built make(List<LocalMergedResourcePack.Input> in,Path path,Expected want)throws Exception{
        var made=LocalMergedResourcePack.build(in,path).orElseThrow();
        check(made.archive().size()==want.bytes&&made.archive().sha1().equals(want.sha1),"native ZIP extent/hash");
        check(made.conflicts().size()==want.conflicts&&order(made.conflicts()).equals(want.order),"native conflict order");
        check(made.modelOwners().equals(Map.of(MODEL,"two")),"native winner provenance");
        return made;
    }
    private static byte[] cold(Path path,Expected want,Path nativePath)throws Exception{
        byte[] bytes=Files.readAllBytes(path);
        check(bytes.length==want.bytes&&hash(bytes,"SHA-1").equals(want.sha1)&&hash(bytes,"SHA-256").equals(want.sha256),
                "cold actual ZIP bytes");
        if(nativePath!=null)check(Arrays.equals(bytes,Files.readAllBytes(nativePath)), "actual native Zip image");
        try(var zip=new ZipFile(path.toFile(),StandardCharsets.UTF_8)){
            int n=0;String last=null;var entries=zip.entries();
            while(entries.hasMoreElements()){
                var entry=entries.nextElement();var name=entry.getName();
                check(n==0?name.equals("pack.mcmeta"):n==1||last.compareTo(name)<0,"native sorted ZIP order");
                check(entry.getMethod()==0&&!entry.isDirectory(),"native stored entry");
                byte[] body;
                try(var in=zip.getInputStream(entry)){body=in.readAllBytes();}
                var crc=new CRC32();crc.update(body);check(body.length==entry.getSize()&&crc.getValue()==entry.getCrc(),"cold local ZIP CRC");
                if(name.equals(BEFORE))check(Arrays.equals(body,data(65536-30-BEFORE.length(),1)),"coalesced boundary");
                if(name.equals(AFTER))check(Arrays.equals(body,data(65536-30-AFTER.length()+1,2)),"streamed boundary");
                last=name;n++;
            }
            check(n==(want.name.equals("mixed")?9223:9222),"native entry count");
            check(zip.getEntry(PAGE)==null&&zip.getEntry("assets/about.md")==null,"page/root file admitted");
        }
        return bytes;
    }
    private static void refuse(List<LocalMergedResourcePack.Input> in,Path path)throws Exception{
        try{LocalMergedResourcePack.build(in,path);throw new AssertionError("expected local refusal "+path);}
        catch(IOException expected){}
    }
    private static void cleanup(Path root)throws IOException{
        try(var files=Files.walk(root)){for(Path file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}
    }
    public static void main(String[] args)throws Exception{
        var wants=expectations();check(wants.size()==2,"native fixture");
        if(args.length==2&&args[0].equals("--bench")){
            benchmark(Path.of(args[1]),wants.getFirst());return;
        }
        var root=Files.createTempDirectory("immutable-bundle-zip");
        try{
            Path one=bundle(root,"one",true),two=bundle(root,"two",false),source=loose(root);
            var a=input("one",one);var b=input("two",two);var pure=List.of(a,b);
            var mixed=List.of(a,new LocalMergedResourcePack.Input("source",source,true),b);
            var first=root.resolve("bundles.zip");var second=root.resolve("mixed.zip");
            make(pure,first,wants.getFirst());make(mixed,second,wants.getLast());
            Path nativeDir=args.length==0?null:Path.of(args[0]);
            byte[] firstBytes=cold(first,wants.getFirst(),nativeDir==null?null:nativeDir.resolve("bundles.zip"));
            byte[] secondBytes=cold(second,wants.getLast(),nativeDir==null?null:nativeDir.resolve("mixed.zip"));
            if(nativeDir!=null){
                // Also exercise the exact local archives made by native snapshot's fixture.
                var na=input("one",nativeDir.resolve("one.calcite"));var nb=input("two",nativeDir.resolve("two.calcite"));
                var nativeInputs=List.of(na,nb);
                Path other=root.resolve("actual-native-inputs.zip");
                make(nativeInputs,other,wants.getFirst());check(Arrays.equals(firstBytes,Files.readAllBytes(other)),"native input ZIP");
            }
            // Existing local no-replace and source-pin policy remains intact.
            refuse(pure,first);check(Arrays.equals(firstBytes,Files.readAllBytes(first)),"existing destination replaced");
            Files.write(one,new byte[]{1},StandardOpenOption.TRUNCATE_EXISTING);
            var rejected=root.resolve("pin-failed.zip");refuse(pure,rejected);check(Files.notExists(rejected),"failed pin published");
            Files.write(source.resolve(SOURCE),new byte[]{2},StandardOpenOption.TRUNCATE_EXISTING);
            check(Arrays.equals(firstBytes,Files.readAllBytes(first))&&Arrays.equals(secondBytes,Files.readAllBytes(second)),
                    "already published bytes followed mutable sources");
            System.out.println("immutable bundle ZIP: "+(firstBytes.length+secondBytes.length)+" native stored ZIP bytes, 18,445 cold entries, "
                    +(wants.getFirst().conflicts+wants.getLast().conflicts)+" ordered conflicts, threshold/zero/large, native pinned archives, mixed fallback and no-replace/pin controls");
        }finally{cleanup(root);}
    }

    private static void benchmark(Path nativeDir,Expected expected)throws Exception{
        var in=List.of(input("one",nativeDir.resolve("one.calcite")),input("two",nativeDir.resolve("two.calcite")));
        var root=Files.createTempDirectory("immutable-bundle-zip-bench");
        var cpu=ManagementFactory.getThreadMXBean();
        try{
            for(int i=0;i<4;i++){
                Path output=root.resolve("run-"+i+".zip");
                long before=System.nanoTime(),cpuBefore=cpu.getCurrentThreadCpuTime();
                var made=LocalMergedResourcePack.build(in,output).orElseThrow();
                long elapsed=System.nanoTime()-before,cost=cpu.getCurrentThreadCpuTime()-cpuBefore;
                check(made.archive().sha1().equals(expected.sha1)&&made.archive().size()==expected.bytes,"benchmark native hash");
                check(hash(Files.readAllBytes(output),"SHA-256").equals(expected.sha256),"benchmark actual output");
                Files.delete(output);
                if(i>0)System.out.printf(java.util.Locale.ROOT,"%.3f\t%.3f\t%s%n",elapsed/1e6,cost/1e6,made.archive().sha1());
            }
        }finally{cleanup(root);}
    }
}
