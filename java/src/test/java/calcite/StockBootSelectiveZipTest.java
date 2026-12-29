package calcite;

import calcite.runtime.LiveBlockPublications;
import calcite.runtime.TickRate;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.VerifiedVanillaBundle;
import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.ZipInputStream;

/** Actual boot catalog readers reuse the already authenticated inner places. */
public final class StockBootSelectiveZipTest {
    private record Manifest(int rows,long bytes,String sha){}
    public static void main(String[] args)throws Exception{
        String cfg=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(cfg==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        Path assets=Path.of(cfg);
        if(args.length!=0&&args[0].equals("--timing")){timing(assets);return;}
        prove(assets);
    }
    private static Manifest manifest(VerifiedVanillaBundle bundle)throws Exception{
        var rows=new TreeSet<String>();long bytes=0;var digest=MessageDigest.getInstance("SHA-256");
        try(var left=bundle.serverEntries();var right=bundle.serverEntries()){
            for(var e=left.getNextEntry();e!=null;e=left.getNextEntry()){
                var peer=right.getNextEntry();
                check(peer!=null&&peer.getName().equals(e.getName()),"independent cursor entry order");
                String name=e.getName();
                if(e.isDirectory()||!(name.startsWith("data/")||name.equals("assets/minecraft/lang/en_us.json")
                        ||name.equals("assets/minecraft/lang/deprecated.json")))continue;
                byte[] data=left.readNBytes(1+(1<<20)),other=right.readNBytes(1+(1<<20));
                check(data.length<=1<<20&&Arrays.equals(data,other),"selective member bytes "+name);
                check(rows.add(name+"\t"+data.length+"\t"+HexFormat.of().formatHex(digest.digest(data))),"duplicate member");
                bytes+=data.length;
            }
            check(right.getNextEntry()==null,"extra member");
        }
        for(String row:rows)digest.update((row+"\n").getBytes(StandardCharsets.UTF_8));
        return new Manifest(rows.size(),bytes,HexFormat.of().formatHex(digest.digest()));
    }
    private static byte[] member(VerifiedVanillaBundle bundle,String target)throws IOException{
        try(var zip=bundle.serverEntries()){
            for(var e=zip.getNextEntry();e!=null;e=zip.getNextEntry())if(e.getName().equals(target))return zip.readNBytes(1<<20);
        }
        throw new AssertionError("missing pinned member "+target);
    }
    private static String languageHash(OnlineWorldFactory factory)throws Exception{
        var digest=MessageDigest.getInstance("SHA-256");var language=factory.pluginLanguage();
        check(language.size()>1000,"missing stock language");
        for(var e:new TreeMap<>(language).entrySet()){
            byte[] key=e.getKey().getBytes(StandardCharsets.UTF_8),value=e.getValue().getBytes(StandardCharsets.UTF_8);
            digest.update(ByteBuffer.allocate(8).putInt(key.length).putInt(value.length).array());digest.update(key);digest.update(value);
        }
        return HexFormat.of().formatHex(digest.digest());
    }
    private static OnlineWorldFactory factory(Path assets,PinnedVanillaRegistrySnapshot registry,VerifiedVanillaBundle bundle)throws IOException{
        return new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(dim,edit)->{},new TickRate()::runs,true,true,bundle);
    }
    private static Manifest nativeManifest()throws IOException{
        try(var in=Objects.requireNonNull(StockBootSelectiveZipTest.class.getResourceAsStream("stock-boot-zip-selective-native.tsv"))){
            var f=new String(in.readAllBytes(),StandardCharsets.UTF_8).strip().split("\t");
            return new Manifest(Integer.parseInt(f[0]),Long.parseLong(f[1]),f[2]);
        }
    }
    private static void erase(Path root)throws IOException{
        try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
    }
    private static void prove(Path assets)throws Exception{
        Path jar=assets.resolve("server-26.4.1.jar");var root=Files.createTempDirectory("boot-stock-zip-selective");
        try{
            var stock=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            var blocked=root.resolve("blocked");byte[] sentinel={7,2,4};Files.write(blocked,sentinel);
            var boot=VerifiedVanillaBundle.openForBoot(jar,blocked);
            try(var zip=boot.serverEntries()){
                check(zip.getClass()!=ZipInputStream.class,"boot stock ZIP still traverses raw deflate stream");
            }
            check(Arrays.equals(sentinel,Files.readAllBytes(blocked)),"blocked cache changed");
            var want=nativeManifest();
            check(want.equals(manifest(boot)),"native selective boot manifest mismatch");
            String actual=languageHash(factory(assets,stock,boot));
            // Ordinary explicit local open is unchanged: the raw ZIP view
            // gives the same complete source and actual stock factory.
            var raw=VerifiedVanillaBundle.open(jar);
            try(var zip=raw.serverEntries()){check(zip.getClass()==ZipInputStream.class,"nonboot default changed");}
            check(want.equals(manifest(raw)),"raw stock manifest differs");
            check(actual.equals(languageHash(factory(assets,stock,raw))),"actual catalog language mismatch");
            raw=null;
            // Warm boot can use a verified local cached acquisition even
            // when the explicitly supplied original is absent.
            var disk=VerifiedVanillaBundle.openForBoot(jar,root.resolve("cache"));
            var warm=VerifiedVanillaBundle.openForBoot(root.resolve("absent.jar"),root.resolve("cache"));
            try(var zip=warm.serverEntries()){check(zip.getClass()!=ZipInputStream.class,"warm boot raw ZIP traversal");}
            check(want.equals(manifest(warm)),"warm native selective manifest mismatch");
            String target="data/minecraft/world_clock/overworld.json";
            byte[] selected=member(disk,target);
            var cachedInner=root.resolve("cache/vanilla-26.4.1-server.jar");
            // Only our disposable test cache is changed. The held ZIP
            // view must keep its authenticated memory, never follow this
            // separate mutable disk world-file place.
            try(var channel=FileChannel.open(cachedInner,StandardOpenOption.READ,StandardOpenOption.WRITE)){
                var b=ByteBuffer.allocate(1);check(channel.read(b,0)==1,"cache fixture absent");
                channel.write(ByteBuffer.wrap(new byte[]{(byte)(b.array()[0]^1)}),0);channel.force(true);
            }
            check(Arrays.equals(selected,member(warm,target))&&Arrays.equals(selected,member(disk,target)),"boot ZIP followed mutated disk path");
            System.out.printf("boot stock selective ZIP: %d native source members, %,d exact bytes, SHA %s; raw/blocked/warm readers agree, actual factory language %s, disk cache cannot alter the held ZIP view%n",
                    want.rows,want.bytes,want.sha,actual);
        }finally{erase(root);}
    }
    private static void timing(Path assets)throws Exception{
        Path root=Files.createTempDirectory("boot-stock-zip-timing");
        try{
            var blocked=root.resolve("blocked");Files.write(blocked,new byte[]{1});
            var bundle=VerifiedVanillaBundle.openForBoot(assets.resolve("server-26.4.1.jar"),blocked);
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            // Both timed versions have already done the same authenticated
            // acquisition and built the same world places index.
            long start=System.nanoTime();var factory=factory(assets,registry,bundle);long elapsed=System.nanoTime()-start;
            System.out.printf(Locale.ROOT,"factory_ms=%.6f language=%s%n",elapsed/1e6,languageHash(factory));
        }finally{erase(root);}
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
}
