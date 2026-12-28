package calcite.world;

import calcite.ServerMain;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;

public final class LocalDirectoryBundlePreflightTest {
    private static final byte[] MANIFEST="id = \"packed\"\nname = \"Packed\"\n".getBytes(StandardCharsets.UTF_8);
    private static final byte[] META="{\"pack\":{}}".getBytes(StandardCharsets.UTF_8);
    private static void check(boolean v,String msg){if(!v)throw new AssertionError(msg);}
    private static void eq(Object a,Object b){check(Objects.equals(a,b),a+" != "+b);}
    private static long crc(byte[] raw){var c=new CRC32();c.update(raw);return c.getValue();}
    private static String sha(byte[] raw)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));}
    private static void put(Path root,String name,byte[] bytes)throws IOException{
        Path path=root.resolve(name);Files.createDirectories(path.getParent());Files.write(path,bytes);
    }
    private static Path folder(Path temp,String name)throws IOException{
        Path p=Files.createDirectory(temp.resolve(name));put(p,"plugin.toml",MANIFEST);put(p,"pack.mcmeta",META);return p;
    }
    private static void sparse(Path p,long size)throws IOException{
        Files.createDirectories(p.getParent());try(var file=new RandomAccessFile(p.toFile(),"rw")){file.setLength(size);}
    }
    private static void refuses(Path p,String message)throws Exception{
        try {LocalDirectoryBundlePreflight.inspect(p);throw new AssertionError("accepted "+p);}
        catch(IOException expected){check(expected.getMessage().contains(message),expected.toString()+" expected "+message);}
    }
    private static byte[] bytes(ByteBuffer b){byte[] raw=new byte[b.remaining()];b.get(raw);return raw;}
    private record Spec(String name,int method,long crc,long size,byte[] packed){}
    private static Spec stored(String n,byte[] raw){return new Spec(n,0,crc(raw),raw.length,raw);}
    private static byte[] compressed(byte[] raw){
        var d=new Deflater(Deflater.DEFAULT_COMPRESSION,true);
        try{d.setInput(raw);d.finish();byte[] result=new byte[raw.length+32];int n=d.deflate(result);check(d.finished(),"fixture compression");return Arrays.copyOf(result,n);}
        finally{d.end();}
    }
    private static Path archive(Path p,List<Spec> specs)throws IOException{
        // Construct intentionally bad but canonical-shaped fixtures; canonical
        // header encoders independently checked by LocalPluginBundleBuilderTest.
        var bytes=new ByteArrayOutputStream();var rows=new ArrayList<LocalPluginBundleBuilder.Row>();
        for(var spec:specs){
            var e=new LocalPluginBundleBuilder.Row(spec.name.getBytes(StandardCharsets.UTF_8),spec.method,spec.crc,spec.packed.length,spec.size,bytes.size());
            rows.add(e);bytes.writeBytes(LocalDirectoryBundlePreflightTest.bytes(LocalPluginBundleBuilder.local(e)));bytes.writeBytes(spec.packed);
        }
        int directory=bytes.size();
        for(var row:rows)bytes.writeBytes(LocalDirectoryBundlePreflightTest.bytes(LocalPluginBundleBuilder.central(row)));
        bytes.writeBytes(LocalDirectoryBundlePreflightTest.bytes(LocalPluginBundleBuilder.end(rows.size(),bytes.size()-directory,directory)));
        return Files.write(p,bytes.toByteArray());
    }
    private static Path changed(Path dir,byte[] good,String name,int at)throws IOException{
        byte[] bad=good.clone();bad[at]^=1;return Files.write(dir.resolve(name+".calcite"),bad);
    }
    private static void layouts(Path temp)throws Exception{
        Path in=folder(temp,"good");
        put(in,"data/demo/empty",new byte[0]);put(in,"data/demo/large",new byte[8192]);put(in,"assets/demo/one",new byte[]{1,2,3});
        var built=LocalPluginBundleBuilder.build(in,temp.resolve("good.calcite"));
        byte[] good=Files.readAllBytes(built.bundle());
        var actual=LocalDirectoryBundlePreflight.inspect(built.bundle());
        eq(actual.files(),built.files());eq(actual.raw(),built.raw());eq(actual.packed(),built.packed());eq(actual.sha256(),sha(good));eq(actual.problems(),List.of());
        eq(ServerMain.run(new String[]{"--inspect-plugin-upload",built.bundle().toString()}),0);
        int end=good.length-22,central=ByteBuffer.wrap(good).order(ByteOrder.LITTLE_ENDIAN).getInt(end+16);
        refuses(changed(temp,good,"eocd",end+4),"noncanonical end record");
        refuses(changed(temp,good,"central-flag",central+8),"noncanonical central record");
        refuses(changed(temp,good,"local-date",12),"noncanonical local header");
        refuses(changed(temp,good,"central-offset",central+42),"noncanonical central record");
        byte[] comment=Arrays.copyOf(good,good.length+1);refuses(Files.write(temp.resolve("comment.calcite"),comment),"missing canonical ZIP end");
        var m=stored("plugin.toml",MANIFEST);byte[] zeros=new byte[8192],z=compressed(zeros);
        var trailing=Arrays.copyOf(z,z.length+1);trailing[trailing.length-1]=7;
        refuses(archive(temp.resolve("trailing.calcite"),List.of(m,new Spec("data/packed",8,crc(zeros),zeros.length,trailing))),"trailing bytes");
        refuses(archive(temp.resolve("overinflate.calcite"),List.of(m,new Spec("data/packed",8,crc(zeros),zeros.length-1,z))),"inflates past");
        refuses(archive(temp.resolve("underinflate.calcite"),List.of(m,new Spec("data/packed",8,crc(zeros),zeros.length+1,z))),"size or CRC differs");
        refuses(archive(temp.resolve("truncated.calcite"),List.of(m,new Spec("data/packed",8,crc(zeros),zeros.length,Arrays.copyOf(z,z.length-1)))),"truncated deflate");
        refuses(archive(temp.resolve("crc.calcite"),List.of(m,new Spec("data/stored",0,0,1,new byte[]{7}))),"size or CRC differs");
        refuses(archive(temp.resolve("folderentry.calcite"),List.of(m,stored("data/",new byte[0]))),"canonical bundle file name");
        refuses(archive(temp.resolve("clash.calcite"),List.of(m,stored("data/A/x",new byte[0]),stored("data/a/y",new byte[0]))),"folder case clash");
        refuses(archive(temp.resolve("path.calcite"),List.of(m,stored("../outside",new byte[0]))),"canonical bundle file name");
        refuses(archive(temp.resolve("native.calcite"),List.of(m,stored("native/sub/file.so",new byte[0]))),"invalid direct native");
        refuses(archive(temp.resolve("missing.calcite"),List.of(stored("data/x",new byte[0]))),"no plugin.toml");
        // Native layout does not demand lexical record order; it demands each
        // physical record follows its predecessor. Both fixtures valid.
        var unsorted=LocalDirectoryBundlePreflight.inspect(archive(temp.resolve("unsorted.calcite"),List.of(stored("pack.mcmeta",META),m)));
        eq(unsorted.problems(),List.of());
        var invalid=archive(temp.resolve("badmeta.calcite"),List.of(m,stored("pack.mcmeta","{}".getBytes(StandardCharsets.UTF_8))));
        eq(LocalDirectoryBundlePreflight.inspect(invalid).problems(),List.of("pack.mcmeta is not a JSON object with a pack object"));
        eq(ServerMain.run(new String[]{"--inspect-plugin-upload",invalid.toString()}),1);
        var oversized=archive(temp.resolve("metaprob.calcite"),List.of(m,stored("pack.mcmeta",new byte[16385])));
        eq(LocalDirectoryBundlePreflight.inspect(oversized).problems(),List.of("pack.mcmeta exceeds 16 KiB directory limit"));
        var brokenOversized=archive(temp.resolve("metabadcrc.calcite"),List.of(m,new Spec("pack.mcmeta",0,0,16385,new byte[16385])));
        refuses(brokenOversized,"size or CRC differs"); // problem isn't a reason to skip CRC.
        var issues=new ArrayList<Spec>();issues.add(m);
        for(int i=0;i<104;i++)issues.add(stored("unknown"+i,new byte[0]));
        var cap=LocalDirectoryBundlePreflight.inspect(archive(temp.resolve("problems.calcite"),issues));eq(cap.problems().size(),100);eq(cap.omittedProblems(),4);
    }
    private static void limits(Path temp)throws Exception{
        Path packedOver=temp.resolve("packed-over.calcite");sparse(packedOver,LocalDirectoryBundlePreflight.UPLOAD_MAX+1);refuses(packedOver,"within 128 MiB");
        Files.delete(packedOver);
        Path in=folder(temp,"raw");long small=LocalDirectoryBundlePreflight.UPLOAD_MAX-MANIFEST.length-META.length;
        sparse(in.resolve("data/zeros"),small);
        var exact=LocalPluginBundleBuilder.build(in,temp.resolve("raw.calcite"));eq(exact.raw(),LocalDirectoryBundlePreflight.UPLOAD_MAX);
        var inspected=LocalDirectoryBundlePreflight.inspect(exact.bundle());eq(inspected.raw(),LocalDirectoryBundlePreflight.UPLOAD_MAX);eq(inspected.sha256(),exact.sha256());
        sparse(in.resolve("data/zeros"),small+1);
        var over=LocalPluginBundleBuilder.build(in,temp.resolve("raw-over.calcite"));refuses(over.bundle(),"raw or per-entry size limit");
        Path many=folder(temp,"many");Path assets=Files.createDirectory(many.resolve("assets"));
        for(int i=0;i<8190;i++)Files.createFile(assets.resolve("f"+i));
        var count=LocalPluginBundleBuilder.build(many,temp.resolve("8192.calcite"));
        eq(LocalDirectoryBundlePreflight.inspect(count.bundle()).files(),8192);
        Files.createFile(assets.resolve("plus"));var tooMany=LocalPluginBundleBuilder.build(many,temp.resolve("8193.calcite"));
        refuses(tooMany.bundle(),"entry count or central size");
        Path central=temp.resolve("central-over.calcite");
        try(var out=Files.newOutputStream(central)){
            byte[] zero=new byte[65536];for(int n=0;n<32;n++)out.write(zero);out.write(0);
            out.write(bytes(LocalPluginBundleBuilder.end(0,2097153,0)));
        }
        refuses(central,"entry count or central size");
        Path manifest=folder(temp,"manifest");
        for(int size:new int[]{16384,16385}){
            byte[] text=Arrays.copyOf(MANIFEST,size);Arrays.fill(text,MANIFEST.length,size,(byte)'#');put(manifest,"plugin.toml",text);
            var a=LocalPluginBundleBuilder.build(manifest,temp.resolve("manifest"+size+".calcite"));
            if(size==16384)eq(LocalDirectoryBundlePreflight.inspect(a.bundle()).problems(),List.of());
            else refuses(a.bundle(),"plugin.toml exceeds 16 KiB");
        }
    }
    public static void main(String[] args)throws Exception{
        Path temp=Files.createTempDirectory("native-local-directory-preflight");
        try{layouts(temp);limits(temp);}
        finally{try(var all=Files.walk(temp)){for(var p:all.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("local directory preflight: actual canonical packer SHA/CRC, exact metadata/offset/EOCD gates, no trailing/under/overflow/CRC, 8192/8193 entries and 2MiB central/16KiB manifest, actual 128MiB raw/+1 and sparse packed +1, 100 problem cap, pack metadata problem still verifies CRC, no upload");
    }
}
