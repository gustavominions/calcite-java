package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.net.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import static calcite.world.UninitializedPreviousLevelStartupTest.*;

/** CAL-3119/CAL-3121 together: actual first failed bind, damaged physically
 * readable primary, and the exact original uninitialized previous level. */
public final class PristineDamagedFirstLevelStartupTest {
    private static final String MAIN="level.dat",OLD="level.dat_old",SETTINGS="data/minecraft/world_gen_settings.dat";
    static List<Path> archives(Path world)throws IOException{
        try(var files=Files.list(world)){
            return files.filter(p->p.getFileName().toString().startsWith("level.dat_corrupted_")).toList();
        }
    }
    static Path fixture(Path tmp,String name,byte[] primary,byte[] previous,byte[] settings)throws IOException{
        Path w=Files.createDirectories(tmp.resolve(name).resolve("world"));
        Files.createDirectories(w.resolve(SETTINGS).getParent());Files.createDirectory(w.resolve("plugin-data"));
        Files.write(w.resolve(MAIN),primary);Files.write(w.resolve(OLD),previous);Files.write(w.resolve(SETTINGS),settings);
        return w;
    }
    static byte[] encoded(Tag tag)throws IOException{
        return AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",tag)));
    }
    static void refuse(Path w,byte[] bad,byte[] old)throws Exception{
        try(var ignored=SavedWorldStart.openForReopenedStockStartup(w,null,null,0,777)){
            throw new AssertionError("non-pristine uninitialized source accepted");
        }catch(IOException|IllegalArgumentException expected){}
        same(w.resolve(MAIN),bad,"refused primary changed");same(w.resolve(OLD),old,"refused backup changed");
        check(archives(w).isEmpty(),"archive despite rejected source");
    }
    static void checkRecovery(Path w,byte[] bad,byte[] old,byte[] settings,boolean reopened,Path witness)throws Exception{
        try(var owns=reopened?SavedWorldStart.openForReopenedStockStartup(w,null,null,0,777):
                    SavedWorldStart.openForStockStartup(w,null,null,0)){
            check(!owns.metadata().initialized()&&owns.commandSeed()==1234,"retained original uninitialized identity");
            same(w.resolve(MAIN),old,"restored original");same(w.resolve(OLD),old,"valid backup retained");
            same(w.resolve(SETTINGS),settings,"generator changed");
            check(archives(w).size()==1,"archive missing or duplicated");
            var archived=archives(w).getFirst();same(archived,bad,"archived original corruption");
            check(!Files.exists(w.resolve("dimensions")),"speculative terrain publication");
            if(witness!=null){
                Files.createDirectories(witness);
                Files.write(witness.resolve("source"),bad);Files.write(witness.resolve("backup"),old);
                Files.copy(archived,witness.resolve("archived"));Files.copy(w.resolve(MAIN),witness.resolve("restored"));
            }
        }
        try(var owns=SavedWorldStart.openForStockStartup(w,null,null,0)){
            check(!owns.metadata().initialized()&&owns.commandSeed()==1234,"cold recovered level");
        }
        check(archives(w).size()==1,"cold reopening duplicated archive");
    }
    public static void main(String[] args)throws Exception{
        String assetsEnv=System.getenv("CALCITE_TEST_FULL_ASSETS");
        if(assetsEnv==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_FULL_ASSETS");return;}
        Path assets=Path.of(assetsEnv).toAbsolutePath(), tmp=Files.createTempDirectory("pristine-damaged-world"),
                live=tmp.resolve("world");
        try(var occupied=new ServerSocket()){
            occupied.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"),0));
            props(tmp,1234,"gold_block");
            var first=start(tmp,live,assets,occupied.getLocalPort(),"first");
            check(first.status()!=0&&first.log().contains("BindException"),first.log());
            byte[] old=Files.readAllBytes(live.resolve(MAIN)), settings=Files.readAllBytes(live.resolve(SETTINGS));
            check(!LevelDatFile.readCurrent(live).initialized()&&!Files.exists(live.resolve("dimensions")),"physical first level");
            byte[] junk={0x17,0x42,0x32,0x63,0x65,0x78},cut=Arrays.copyOf(old,14),
                    badNbt=AnvilCompression.GZIP.compress(new byte[]{10,0,0,42,0,0,0}),badRoot=encoded(new IntTag(42));
            var bads=List.of(junk,cut,badNbt,badRoot);
            for(int i=0;i<bads.size();i++){
                byte[] bad=bads.get(i);var w=fixture(tmp,"case"+i,bad,old,settings);
                checkRecovery(w,bad,old,settings,i%2==0,args.length==1?Path.of(args[0]).resolve("case"+i):null);
            }
            // Changing only the damage classifier to accept every primary would wrongly admit these.
            Path w=fixture(tmp,"refusals",junk,old,settings);
            try(var ignored=SavedWorldStart.open(w)){throw new AssertionError("passive recovery");}
            catch(IOException|IllegalArgumentException expected){}
            same(w.resolve(MAIN),junk,"passive changed primary");check(archives(w).isEmpty(),"passive archive");
            try(var channel=FileChannel.open(w.resolve("session.lock"),StandardOpenOption.WRITE);var held=channel.lock()){
                refuse(w,junk,old);
            }
            Path foreign=w.resolve("plugin-data/foreign");Files.write(foreign,junk);refuse(w,junk,old);Files.delete(foreign);
            Path region=Files.createDirectories(w.resolve("dimensions/minecraft/overworld/region"));
            try(var file=AnvilRegionFile.open(region,0,0,true)){ChunkNbtDocument.createFull(new ChunkPos(0,0),-4).writeTo(file,AnvilCompression.DEFLATE,1);}
            Path mca=region.resolve("r.0.0.mca");byte[] terrain=Files.readAllBytes(mca);
            refuse(w,junk,old);same(mca,terrain,"foreign terrain");Files.delete(mca);
            try(var files=Files.walk(w.resolve("dimensions"))){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
            Files.delete(w.resolve(SETTINGS));refuse(w,junk,old);Files.write(w.resolve(SETTINGS),settings);
            var previous=WorldTimeFiles.document(WorldTimeFiles.Image.capture(w.resolve(OLD)));
            var fields=new LinkedHashMap<>(((CompoundTag)((CompoundTag)previous.tag()).children().get("Data")).children());
            fields.put("Time",new LongTag(1));byte[] changed=encoded(new CompoundTag(Map.of("Data",new CompoundTag(fields))));
            Files.write(w.resolve(OLD),changed);refuse(w,junk,changed);Files.write(w.resolve(OLD),old);
            fields.put("DataVersion",new IntTag(calcite.wire.MinecraftProtocol.DATA_VERSION+1));
            byte[] incompatible=encoded(new CompoundTag(Map.of("Data",new CompoundTag(fields))));
            Files.write(w.resolve(MAIN),incompatible);refuse(w,incompatible,old);
            // The actual world from the failed bind goes through the production
            // CLI's recovery using persisted, not newly supplied, properties.
            Files.write(live.resolve(OLD),old);Files.write(live.resolve(MAIN),cut);
            props(tmp,99,"stone");
            var retry=start(tmp,live,assets,0,"rebind");
            check(retry.status()==0&&retry.log().contains("Stopped after 5 ticks")&&retry.log().contains("Attempting to use fallback"),retry.log());
            same(live.resolve(SETTINGS),settings,"saved properties changed");
            check(archives(live).size()==1,"live archive missing");same(archives(live).getFirst(),cut,"live damaged source archive");
            checkGold(live,assets);same(live.resolve(SETTINGS),settings,"cold generation image changed");
            System.out.println("four damaged pristine first-level fallbacks + 7 refusal controls, actual occupied first bind and conflicting-properties five-tick reopen, 1024 cold gold/bedrock/air cells");
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
