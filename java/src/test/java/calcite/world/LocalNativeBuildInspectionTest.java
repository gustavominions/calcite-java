package calcite.world;

import calcite.ServerMain;
import java.io.IOException;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public final class LocalNativeBuildInspectionTest {
    static final List<String> KEYS=List.of("linux-x64","linux-arm64","windows-x64","windows-arm64","macos-x64","macos-arm64");
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    static String entry(String key){return "native/"+key+(key.startsWith("windows-")?".dll":key.startsWith("macos-")?".dylib":".so");}
    static LocalNativeBuildInspection.Report read(String key,byte[] bytes,int piece){
        var scan=new LocalNativeBuildInspection.Reader(key,entry(key));
        for(int at=0;at<bytes.length;at+=piece)scan.bytes(bytes,at,Math.min(piece,bytes.length-at));
        return scan.finish();
    }
    static String row(LocalNativeBuildInspection.Report report){
        return report.key()+"\t"+report.reportedBadge()+"\t"+String.join("|",report.problems())+"\t"+report.note().orElse("");
    }
    static void compareNative(Path reference,Path file,byte[] bytes)throws Exception{
        if(reference==null)return;
        var process=new ProcessBuilder(reference.toString(),file.toString()).redirectErrorStream(true).start();
        var output=new String(process.getInputStream().readAllBytes(),StandardCharsets.UTF_8).lines().toList();
        check(process.waitFor(20,java.util.concurrent.TimeUnit.SECONDS)&&process.exitValue()==0,"native reader failed "+output);
        eq(KEYS.stream().map(key->row(read(key,bytes,17))).toList(),output);
    }
    // These are inert header arrays, never loaded or offered as real libraries.
    static byte[] inertHeader(String key){
        boolean arm=key.endsWith("-arm64");
        var bytes=ByteBuffer.allocate(key.startsWith("windows-")?65560:64).order(ByteOrder.LITTLE_ENDIAN);
        if(key.startsWith("linux-")){
            bytes.putInt(0,0x464c457f).put(4,(byte)2).put(5,(byte)1).putShort(16,(short)3).putShort(18,(short)(arm?183:62));
        }else if(key.startsWith("windows-")){
            // PE signature crosses the 64 KiB chunk edge. Only the data reader sees this.
            int pe=65533;
            bytes.put(0,(byte)'M').put(1,(byte)'Z').putInt(60,pe).putInt(pe,0x4550)
                    .putShort(pe+4,(short)(arm?0xaa64:0x8664)).putShort(pe+22,(short)0x2000).putShort(pe+24,(short)0x20b);
        }else bytes.putInt(0,0xfeedfacf).putInt(4,arm?0x0100000c:0x01000007).putInt(12,6);
        return bytes.array();
    }
    static Path bundle(Path temp,String label,Map<String,byte[]> files)throws IOException{
        Path root=Files.createDirectory(temp.resolve(label));
        Files.writeString(root.resolve("plugin.toml"),"id = \"sample\"\nversion = \"1.0.0\"\napi_version = \"1.0\"\n");
        for(var f:files.entrySet()){
            Path p=root.resolve(f.getKey());Files.createDirectories(p.getParent());Files.write(p,f.getValue());
        }
        return LocalPluginBundleBuilder.build(root,temp.resolve(label+".calcite")).bundle();
    }
    public static void main(String[] args)throws Exception{
        Path temp=Files.createTempDirectory("native-build-inspection");
        try{
            Path nativeReference=args.length>1?Path.of(args[1]).toAbsolutePath():null;
            int compared=0;var inert=new TreeMap<String,byte[]>();
            for(String key:KEYS){
                byte[] bytes=inertHeader(key);
                var result=read(key,bytes,65536);
                eq(result.problems(),List.of());eq(result.reportedBadge(),LocalNativeBuildInspection.TRUSTED);
                eq(result.claim(),Optional.empty());eq(result.note(),Optional.empty());
                eq(read(key,bytes,3),result);
                Path fixture=Files.write(temp.resolve(key+".bin"),bytes);compareNative(nativeReference,fixture,bytes);compared+=6;
                inert.put(entry(key),bytes);
            }
            Path plain=bundle(temp,"inert",inert);
            var clean=LocalDirectoryBundlePreflight.inspectBuilds(plain);
            eq(clean.archive().problems(),List.of());eq(clean.nativeBuilds().size(),6);
            check(clean.nativeBuilds().stream().allMatch(x->x.claim().isEmpty()),"inert format is not descriptor or trust proof");
            check(clean.archive().sha256().equals(calcite.plugin.LegacyBundle.sha256(plain)),"exact ZIP inspection digest");
            Path absent=bundle(temp,"absent",Map.of("data/sample/no-build.txt",new byte[]{2}));
            eq(LocalDirectoryBundlePreflight.inspect(absent).problems(),List.of());
            eq(LocalDirectoryBundlePreflight.inspectBuilds(absent).archive().problems(),List.of("targets: the bundle has neither plugin.wasm nor a native library"));
            Path wasm=bundle(temp,"wasm",Map.of("plugin.wasm",new byte[]{0,0x61,0x73,0x6d,1,0,0,0}));
            var wasmReport=LocalDirectoryBundlePreflight.inspectBuilds(wasm);
            check(wasmReport.wasmPresent()&&wasmReport.nativeBuilds().isEmpty(),"Wasm presence only");
            var unknown=bundle(temp,"unlisted",Map.of("native/freebsd-x64.so",new byte[]{1},"native/linux-arm64.dll",new byte[]{1}));
            var unlisted=LocalDirectoryBundlePreflight.inspectBuilds(unknown);
            eq(unlisted.archive().problems().size(),2);eq(unlisted.nativeBuilds().size(),0);
            if(args.length>0){
                Path genuine=Path.of(args[0]).toAbsolutePath();byte[] bytes=Files.readAllBytes(genuine);
                compareNative(nativeReference,genuine,bytes);compared+=6;
                var actual=read("linux-x64",bytes,65536);
                check(actual.claim().isPresent()&&actual.problems().isEmpty(),"actual Calx artifact descriptor");
                check(actual.claim().orElseThrow().fuel()&&!actual.claim().orElseThrow().trustedRequired(),"native compiler descriptor claims only");
                for(int piece:new int[]{1,7,17,31,4096,65535})eq(read("linux-x64",bytes,piece),actual);
                // Inspect a repeated observation as data only; never construct or load library code.
                var repeated=new LocalNativeBuildInspection.Reader("linux-x64",entry("linux-x64"));
                repeated.bytes(bytes,0,bytes.length);repeated.bytes(bytes,0,bytes.length);
                var duplicate=repeated.finish();
                check(duplicate.claim().isEmpty()&&duplicate.note().orElseThrow().contains("there twice")
                        &&duplicate.reportedBadge().equals(LocalNativeBuildInspection.TRUSTED),"ambiguous descriptor cannot yield stronger self claim");
                var files=new TreeMap<String,byte[]>();for(String key:KEYS)files.put(entry(key),bytes);
                Path packagePath=bundle(temp,"genuine",files);
                var report=LocalDirectoryBundlePreflight.inspectBuilds(packagePath);
                eq(report.archive().problems().size(),5);eq(report.nativeBuilds().size(),6);
                for(var r:report.nativeBuilds())eq(r,read(r.key(),bytes,65536));
                eq(report.archive().sha256(),calcite.plugin.LegacyBundle.sha256(packagePath));
                check(LocalDirectoryBundlePreflight.inspect(packagePath).problems().isEmpty(),"old structural-only semantics changed");
                eq(ServerMain.run(new String[]{"--inspect-plugin-builds",packagePath.toString()}),1);
                Path accepted=bundle(temp,"genuine-local",Map.of(entry("linux-x64"),bytes));
                eq(ServerMain.run(new String[]{"--inspect-plugin-builds",accepted.toString()}),0);
            }
            System.out.println("green: local streaming ZIP native build metadata; "+compared+" independent native comparisons, six format targets, 64KiB PE boundary, genuine compiler self claim, repeated claim downgraded, no library loaded");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
