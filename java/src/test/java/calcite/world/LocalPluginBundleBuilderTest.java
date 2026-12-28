package calcite.world;

import calcite.ServerMain;
import calcite.plugin.LegacyBundle;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;

public final class LocalPluginBundleBuilderTest {
    private static final byte[] MANIFEST="id = \"packed\"\nname = \"Packed\"\n".getBytes(StandardCharsets.UTF_8);
    private static void check(boolean v,String msg){if(!v)throw new AssertionError(msg);}
    private static void eq(Object a,Object b){check(Objects.equals(a,b),a+" != "+b);}
    private static void put(Path root,String name,byte[] bytes)throws IOException{
        Path file=root.resolve(name);Files.createDirectories(file.getParent());Files.write(file,bytes);
    }
    private static Path root(Path dir,String name)throws IOException{
        Path p=Files.createDirectory(dir.resolve(name));put(p,"plugin.toml",MANIFEST);return p;
    }
    private static void sparse(Path file,long size)throws IOException{
        Files.createDirectories(file.getParent());try(var out=new RandomAccessFile(file.toFile(),"rw")){out.setLength(size);}
    }
    private static void refuses(Path root,Path target,String why)throws Exception{
        try{LocalPluginBundleBuilder.build(root,target);throw new AssertionError("accepted "+why);}
        catch(IOException expected){check(expected.getMessage().contains(why),expected.toString());}
        check(Files.notExists(target,LinkOption.NOFOLLOW_LINKS),"refused bundle published");
    }
    private static String sha(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
    private static long crc(byte[] bytes){var c=new CRC32();c.update(bytes);return c.getValue();}

    // Independently transcribed native directory_inspect.calx local_header,
    // central_record, end_bytes and layout. Exact canonical metadata, not
    // compressed-byte equivalence with Calx's deflater.
    private static void raw(ByteArrayOutputStream out,long n,int bytes){for(int i=0;i<bytes;i++)out.write((int)(n>>>(8*i))&255);}
    private static byte[] local(String name,int method,long crc,long packed,long size){
        var out=new ByteArrayOutputStream();raw(out,0x04034b50,4);
        for(int n:new int[]{20,2048,method,0,33})raw(out,n,2);
        for(long n:new long[]{crc,packed,size})raw(out,n,4);raw(out,name.length(),2);raw(out,0,2);
        out.writeBytes(name.getBytes(StandardCharsets.US_ASCII));return out.toByteArray();
    }
    private static byte[] central(String name,int method,long crc,long packed,long size,long offset){
        var out=new ByteArrayOutputStream();raw(out,0x02014b50,4);
        for(int n:new int[]{0x314,20,2048,method,0,33})raw(out,n,2);
        for(long n:new long[]{crc,packed,size})raw(out,n,4);
        raw(out,name.length(),2);for(int i=0;i<4;i++)raw(out,0,2);
        raw(out,0x81a40000L,4);raw(out,offset,4);out.writeBytes(name.getBytes(StandardCharsets.US_ASCII));return out.toByteArray();
    }
    private static byte[] end(int entries,long extent,long offset){
        var out=new ByteArrayOutputStream();raw(out,0x06054b50,4);
        for(int n:new int[]{0,0,entries,entries})raw(out,n,2);raw(out,extent,4);raw(out,offset,4);raw(out,0,2);return out.toByteArray();
    }
    private static void exact(byte[] source,int at,byte[] expected,String label){
        check(at>=0&&at+expected.length<=source.length&&Arrays.equals(Arrays.copyOfRange(source,at,at+expected.length),expected),label);
    }
    private static void inspectShape(byte[] zip,SortedMap<String,byte[]> expected)throws Exception{
        ByteBuffer b=ByteBuffer.wrap(zip).order(ByteOrder.LITTLE_ENDIAN);
        int e=zip.length-22;int directory=b.getInt(e+16),length=b.getInt(e+12);
        exact(zip,e,end(expected.size(),length,directory),"canonical end");eq(directory+length,e);
        int r=directory,offset=0,compressedFiles=0,storedFiles=0;
        for(var entry:expected.entrySet()){
            var name=entry.getKey();var bytes=entry.getValue();int method=Short.toUnsignedInt(b.getShort(r+10)),packed=b.getInt(r+20);
            eq(Integer.toUnsignedLong(b.getInt(r+16)),crc(bytes));eq(b.getInt(r+24),bytes.length);
            eq(b.getInt(r+42),offset);
            var h=local(name,method,crc(bytes),packed,bytes.length);var c=central(name,method,crc(bytes),packed,bytes.length,offset);
            exact(zip,r,c,"central "+name);exact(zip,offset,h,"local "+name);
            int data=offset+h.length;
            if(method==0){storedFiles++;eq(packed,bytes.length);exact(zip,data,bytes,"stored "+name);}
            else{
                compressedFiles++;eq(method,8);check(packed<bytes.length,"deflate not smaller");
                var inf=new Inflater(true);try{
                    inf.setInput(zip,data,packed);byte[] decoded=new byte[bytes.length+1];int n=inf.inflate(decoded);
                    eq(n,bytes.length);check(inf.finished()&&inf.getRemaining()==0,"deflate exact termination");
                    check(Arrays.equals(Arrays.copyOf(decoded,n),bytes),"inflated "+name);
                }finally{inf.end();}
            }
            offset=data+packed;r+=c.length;
        }
        eq(r,e);eq(offset,directory);check(compressedFiles>0&&storedFiles>0,"need both native methods");
    }

    private static void shape(Path temp)throws Exception{
        Path root=root(temp,"source");var files=new TreeMap<String,byte[]>();files.put("plugin.toml",MANIFEST);
        files.put("pack.mcmeta","{}".getBytes(StandardCharsets.UTF_8));files.put("plugin.wasm",new byte[]{0,97,115,109,1,0,0,0});
        files.put("native/linux-x64.so",new byte[]{1,3,7});files.put("src/Main.calx",new byte[0]);
        files.put("data/packed/demo.bin",new byte[8192]);files.put("assets/packed/texture.bin",new byte[]{9,8,7});
        for(var entry:files.entrySet())put(root,entry.getKey(),entry.getValue());
        put(root,"assets/.git/HEAD",new byte[]{1});put(root,"other.txt",new byte[]{2});put(root,".secret",new byte[]{3});
        Path a=temp.resolve("a.calcite"),b=temp.resolve("b.calcite");
        var first=LocalPluginBundleBuilder.build(root,a);eq(first.files(),files.size());eq(first.warnings(),List.of());
        eq(first.raw(),files.values().stream().mapToLong(x->x.length).sum());eq(first.sha256(),sha(Files.readAllBytes(a)));
        Files.setLastModifiedTime(root.resolve("data/packed/demo.bin"),java.nio.file.attribute.FileTime.fromMillis(1_000_000_000L));
        eq(ServerMain.run(new String[]{"--pack-plugin",root.toString(),b.toString()}),0);
        check(Arrays.equals(Files.readAllBytes(a),Files.readAllBytes(b)),"same actual contents should produce identical Java archive");
        inspectShape(Files.readAllBytes(a),files);
        var read=LegacyBundle.inspect(a);eq(read.manifest(),new String(MANIFEST,StandardCharsets.UTF_8));eq(read.packMeta(),true);
        eq(read.nativeTargets(),List.of("linux-x64"));eq(read.dataEntries(),List.of("data/packed/demo.bin"));eq(read.assetEntries(),List.of("assets/packed/texture.bin"));
        String rows="data/packed/demo.bin\0"+crc(files.get("data/packed/demo.bin"))+"\0"+8192+"\npack.mcmeta\0"+crc(files.get("pack.mcmeta"))+"\0"+2;
        eq(read.dataHash(),sha(rows.getBytes(StandardCharsets.UTF_8)));
        check(Arrays.equals(Files.readAllBytes(root.resolve("plugin.toml")),MANIFEST),"source touched");
        try{LocalPluginBundleBuilder.build(root,a);throw new AssertionError("overwrote target");}
        catch(IOException refused){check(refused.getMessage().contains("already exists"),refused.toString());}
        Path concurrent=temp.resolve("race.calcite");
        try(var pool=Executors.newFixedThreadPool(2)){
            Callable<Boolean> attempt=()->{try{LocalPluginBundleBuilder.build(root,concurrent);return true;}catch(FileAlreadyExistsException losing){return false;}catch(IOException losing){
                if(losing.getMessage().contains("already exists"))return false;throw losing;}};
            var x=pool.submit(attempt);var y=pool.submit(attempt);check(x.get()!=y.get(),"concurrent publication has !=1 winner");
        }
        check(Arrays.equals(Files.readAllBytes(concurrent),Files.readAllBytes(a)),"race corrupted winner");
    }
    private static void bounds(Path temp)throws Exception{
        var W=LocalPluginBundleBuilder.Warning.class;
        long d=128L<<20,m=16384;
        eq(LocalPluginBundleBuilder.warnings(8192,d,d,m,m),List.of());
        eq(LocalPluginBundleBuilder.warnings(8193,d+1,d+1,m+1,m+1),List.of(W.getEnumConstants()));
        Path many=root(temp,"many");
        Path data=Files.createDirectory(many.resolve("data"));
        for(int i=0;i<8190;i++)Files.createFile(data.resolve("x"+i));
        put(many,"pack.mcmeta",new byte[16384]);
        var exact=LocalPluginBundleBuilder.build(many,temp.resolve("entries.calcite"));eq(exact.files(),8192);eq(exact.warnings(),List.of());
        Files.createFile(data.resolve("extra"));put(many,"pack.mcmeta",new byte[16385]);
        var over=LocalPluginBundleBuilder.build(many,temp.resolve("over.calcite"));eq(over.files(),8193);
        eq(over.warnings(),List.of(LocalPluginBundleBuilder.Warning.FILES,LocalPluginBundleBuilder.Warning.PACK_META));
        // Local bundle count is intentionally larger than the directory warning.
        Files.delete(data.resolve("extra"));
        for(int i=8190;i<65532;i++)Files.createFile(data.resolve("x"+i));
        var maxFiles=LocalPluginBundleBuilder.build(many,temp.resolve("local-count.calcite"));
        eq(maxFiles.files(),65534);eq(maxFiles.warnings(),List.of(LocalPluginBundleBuilder.Warning.FILES,LocalPluginBundleBuilder.Warning.PACK_META));
        check(maxFiles.packed()<128L<<20,"local count fixture packed bound");
        try(var z=new ZipFile(maxFiles.bundle().toFile())){eq(z.size(),65534);}
        Files.createFile(data.resolve("extra"));
        refuses(many,temp.resolve("count-over.calcite"),"more than 65534");
        try(var all=Files.walk(many)){for(var p:all.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        Path manifestDir=root(temp,"manifest-bound");
        for(int n:new int[]{16384,16385}){
            byte[] extended=Arrays.copyOf(MANIFEST,n);Arrays.fill(extended,MANIFEST.length,extended.length,(byte)'#');
            put(manifestDir,"plugin.toml",extended);
            var row=LocalPluginBundleBuilder.build(manifestDir,temp.resolve("manifest"+n+".calcite"));
            eq(row.warnings(),n==16384?List.of():List.of(LocalPluginBundleBuilder.Warning.MANIFEST));
        }
        // Actual 512 MiB aggregate boundary using sparse zero sources, at
        // most 128 MiB per entry; all reads stream under a small heap.
        Path big=root(temp,"big");
        for(int i=0;i<4;i++)sparse(big.resolve("data/f"+i),i==3?d-MANIFEST.length:d);
        var large=LocalPluginBundleBuilder.build(big,temp.resolve("large.calcite"));eq(large.raw(),512L<<20);
        eq(large.files(),5);eq(large.warnings(),List.of(LocalPluginBundleBuilder.Warning.UNPACKED));
        try(var z=new ZipFile(large.bundle().toFile())){
            byte[] buffer=new byte[65536];long total=0;
            for(int i=0;i<4;i++)try(var in=z.getInputStream(z.getEntry("data/f"+i))){
                int n;while((n=in.read(buffer))!=-1){total+=n;for(int j=0;j<n;j++)if(buffer[j]!=0)throw new AssertionError("wrong sparse byte");}
            }
            eq(total,(512L<<20)-MANIFEST.length);
        }
        sparse(big.resolve("data/f3"),d-MANIFEST.length+1);refuses(big,temp.resolve("raw-over.calcite"),"raw contents exceed");
        sparse(big.resolve("data/f0"),d+1);refuses(big,temp.resolve("file-over.calcite"),"bundle entry exceeds");
        Path meta=root(temp,"meta");sparse(meta.resolve("pack.mcmeta"),1048577);refuses(meta,temp.resolve("meta-over.calcite"),"bundle entry exceeds");
    }
    private static void refusals(Path temp)throws Exception{
        int i=0;
        for(String id:List.of("minecraft","calcite")){
            Path bad=root(temp,"reserved"+i++);put(bad,"plugin.toml",("id = \""+id+"\"\n").getBytes(StandardCharsets.UTF_8));
            refuses(bad,temp.resolve("bad"+i+".calcite"),"reserved plugin id");
        }
        Path malformed=root(temp,"malformed");put(malformed,"plugin.toml",new byte[]{(byte)0xff});refusesMalformed(malformed,temp.resolve("utf.calcite"));
        Path identity=root(temp,"identity");put(identity,"plugin.toml","\"id\" = \"packed\"\n".getBytes(StandardCharsets.UTF_8));
        refuses(identity,temp.resolve("identity.calcite"),"plain literal plugin id");
        Path badNative=root(temp,"nativewrong");put(badNative,"native/sub/wrong.so",new byte[]{1});
        refuses(badNative,temp.resolve("nativewrong.calcite"),"not a native library");
        Path badName=root(temp,"badname");put(badName,"assets/con.txt",new byte[]{1});refuses(badName,temp.resolve("badname.calcite"),"invalid portable");
        Path clash=root(temp,"clash");put(clash,"data/Name/a",new byte[]{1});
        if(!Files.exists(clash.resolve("data/name/a"))){put(clash,"data/name/b",new byte[]{2});refuses(clash,temp.resolve("clash.calcite"),"case clash");}
        Path links=root(temp,"links");Files.createDirectories(links.resolve("assets"));
        try{
            Files.createSymbolicLink(links.resolve("assets/link"),links.resolve("plugin.toml"));
            refuses(links,temp.resolve("links.calcite"),"not a regular file");
        }catch(UnsupportedOperationException|FileSystemException unsupported){}
        Path missing=Files.createDirectory(temp.resolve("missing"));refuses(missing,temp.resolve("missing.calcite"),"missing plugin.toml");
    }
    private static void refusesMalformed(Path root,Path out)throws Exception{
        try{LocalPluginBundleBuilder.build(root,out);throw new AssertionError("accepted malformed manifest UTF-8");}
        catch(java.nio.charset.CharacterCodingException expected){}
        check(Files.notExists(out),"malformed output exists");
    }
    public static void main(String[] args)throws Exception{
        Path temp=Files.createTempDirectory("native-local-plugin-bundle");
        try{shape(temp);refusals(temp);bounds(temp);}
        finally{try(var all=Files.walk(temp)){for(var p:all.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("local plugin bundle: canonical source ZIP32 local+central+end exact, stored/deflate and sorted fields, current local LegacyBundle fingerprint, native 8192/8193+16384/16385 warnings, actual streamed raw 512MiB and +1 refusal, per-entry limits, no overwrite and concurrent one-winner");
    }
}
