package calcite;

import calcite.runtime.LiveBlockPublications;
import calcite.runtime.TickRate;
import calcite.wire.PacketReader;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.EnvironmentOracle;
import calcite.world.PackedStockLanguage;
import calcite.world.VerifiedVanillaBundle;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.CRC32;

/** Physical native LANGUAGE cache part in the actual authenticated stock boot. */
public final class StockBootLanguageCacheTest {
    private static final String PART="vanilla-26.4.1-boot-language.bin";
    private record Native(int ends,int texts,int bytes,String sha,long crc){}
    public static void main(String[] args)throws Exception{
        String cfg=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(cfg==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        Path assets=Path.of(cfg);
        if(args.length!=0){timing(assets,args);return;}
        Path temp=Files.createTempDirectory("stock-boot-language");
        try{
            Path jar=assets.resolve("server-26.4.1.jar"),cache=temp.resolve("cache"),part=cache.resolve(PART);
            var baseline=EnvironmentOracle.open(VerifiedVanillaBundle.openIndexed(jar),true);
            var expected=baseline.language();
            check(expected.size()==8281&&! (expected instanceof PackedStockLanguage),"default stock map");
            var boot=VerifiedVanillaBundle.openForBoot(jar,cache);
            EnvironmentOracle.open(boot,false);
            check(Files.notExists(part),"disabled language wrote a cache part");
            compare(expected,EnvironmentOracle.open(boot,true));
            byte[] exact=Files.readAllBytes(part);nativePart(exact);
            // A real warm opening can use the authenticated inner archive
            // even when the original outer path is absent. A valid language
            // cache is retained without another publication.
            FileTime old=FileTime.fromMillis(1_500_000_000_000L);Files.setLastModifiedTime(part,old);
            var warm=VerifiedVanillaBundle.openForBoot(temp.resolve("missing.jar"),cache);
            var held=EnvironmentOracle.open(warm,true);compare(expected,held);
            check(Arrays.equals(exact,Files.readAllBytes(part))&&old.equals(Files.getLastModifiedTime(part)),"warm part rewritten");
            // Ordinary private malformed fixture copies: no malformed body
            // or stale format/build header can provide a translation.
            var bad=new ArrayList<byte[]>();
            byte[] changed=exact.clone();changed[changed.length-1]^=1;bad.add(changed);
            changed=exact.clone();changed[7]^=1;bad.add(changed); // version
            changed=exact.clone();changed[8]^=1;bad.add(changed); // build key
            changed=exact.clone();changed[47]^=1;bad.add(changed); // part CRC
            bad.add(Arrays.copyOf(exact,exact.length-1));bad.add(Arrays.copyOf(exact,exact.length+1));
            for(byte[] bytes:bad){
                Files.write(part,bytes);
                compare(expected,held);
                compare(expected,EnvironmentOracle.open(warm,true));
                check(Arrays.equals(exact,Files.readAllBytes(part)),"bad part was not repaired");
            }
            Files.delete(part);compare(expected,EnvironmentOracle.open(warm,true));
            check(Arrays.equals(exact,Files.readAllBytes(part)),"missing part was not rebuilt");
            // A nonregular cache target remains outside the exact held-file
            // owner. Fallback uses raw stock language without replacing it.
            Files.delete(part);Files.createDirectory(part);
            compare(expected,EnvironmentOracle.open(warm,true));
            check(Files.isDirectory(part),"nonregular target overwritten");Files.delete(part);
            // The cache owner still does not follow a link: the target is
            // our own harmless neighboring fixture, not a live user file.
            Path target=temp.resolve("outside-part");byte[] sentinel={8,2,1};Files.write(target,sentinel);
            boolean linked=false;
            try{Files.createSymbolicLink(part,target);linked=true;}
            catch(UnsupportedOperationException|FileSystemException unavailable){}
            if(linked){
                compare(expected,EnvironmentOracle.open(warm,true));
                check(Files.isSymbolicLink(part)&&Arrays.equals(sentinel,Files.readAllBytes(target)),"linked part followed");
                Files.delete(part);
            }
            Path blocked=temp.resolve("blocked");byte[] blocker={7,4,3};Files.write(blocked,blocker);
            var memory=VerifiedVanillaBundle.openForBoot(jar,blocked);
            compare(expected,EnvironmentOracle.open(memory,true));
            check(Arrays.equals(blocker,Files.readAllBytes(blocked)),"blocked cache target changed");
            calcite.plugin.CalciteV1TextPlainTest.verify(expected);
            calcite.oracle.TextTranslationOracleTest.verify(EnvironmentOracle.open(warm,true).language());
            nativePart(Files.readAllBytes(part));
            System.out.printf("native boot language: %,d keys, exact native part %,d bytes; cold/warm, %d invalid copies and missing part repaired, disabled/memory/nonregular controls, runtime MapN/translation parity; link control %s%n",
                    expected.size(),nativeManifest().bytes,bad.size(),linked?"checked":"unavailable");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static Native nativeManifest()throws IOException{
        try(var in=Objects.requireNonNull(StockBootLanguageCacheTest.class.getResourceAsStream("stock-boot-language-part-native.tsv"))){
            var f=new String(in.readAllBytes(),StandardCharsets.UTF_8).strip().split("\t");
            return new Native(Integer.parseInt(f[0]),Integer.parseInt(f[1]),Integer.parseInt(f[2]),f[3],Long.parseLong(f[4]));
        }
    }
    private static void nativePart(byte[] file)throws Exception{
        var want=nativeManifest();check(file.length==want.bytes+48,"Java part envelope");
        byte[] body=Arrays.copyOfRange(file,48,file.length);
        check(sha(body).equals(want.sha),"native part SHA");
        CRC32 crc=new CRC32();crc.update(body);check(crc.getValue()==want.crc,"native part CRC");
        var reader=new PacketReader(body);
        check(reader.byteArray(want.ends).length==want.ends&&reader.byteArray(want.texts).length==want.texts,"native two-array layout");
        reader.finish();
    }
    private static void compare(Map<String,String> expected,EnvironmentOracle environment){
        var actual=environment.language();
        check(!(actual instanceof PackedStockLanguage)&&expected.equals(actual),"language rows or original map representation changed");
        for(String key:List.of("","missing.stock.language","\u0000","😀"))
            check(Objects.equals(expected.get(key),actual.get(key)),"absent fallback");
        try{actual.put("new","bad");throw new AssertionError("mutable language cache map");}
        catch(UnsupportedOperationException correct){}
    }
    private static String sha(byte[] data)throws Exception{
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }
    private static String languageHash(Map<String,String> language)throws Exception{
        var hash=MessageDigest.getInstance("SHA-256");
        for(var row:new TreeMap<>(language).entrySet()){
            byte[] key=row.getKey().getBytes(StandardCharsets.UTF_8),value=row.getValue().getBytes(StandardCharsets.UTF_8);
            hash.update(ByteBuffer.allocate(8).putInt(key.length).putInt(value.length).array());hash.update(key);hash.update(value);
        }
        return HexFormat.of().formatHex(hash.digest());
    }
    private static void timing(Path assets,String[] args)throws Exception{
        Path cache=Path.of(args[1]),jar=assets.resolve("server-26.4.1.jar");
        if(args[0].equals("--prepare")){
            var boot=VerifiedVanillaBundle.openForBoot(jar,cache);
            EnvironmentOracle.open(boot,true);nativePart(Files.readAllBytes(cache.resolve(PART)));return;
        }
        var boot=VerifiedVanillaBundle.openForBoot(cache.resolve("absent.jar"),cache);
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        long start=System.nanoTime();
        Map<String,String> words;
        if(args[0].equals("--factory")){
            var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(dim,edit)->{},new TickRate()::runs,true,true,boot);
            words=factory.pluginLanguage();
        }else if(args[0].equals("--environment"))words=EnvironmentOracle.open(boot,true).language();
        else throw new IllegalArgumentException("unknown timing profile");
        long elapsed=System.nanoTime()-start;
        System.out.printf(Locale.ROOT,"profile=%s elapsed_ms=%.6f rows=%d language=%s%n",args[0],elapsed/1e6,words.size(),languageHash(words));
    }
    private static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
}
