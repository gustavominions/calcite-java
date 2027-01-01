package calcite.runtime;

import calcite.LocatorStockWorldFixture;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.plugin.*;
import calcite.wire.*;
import calcite.world.*;
import calcite.test.StandaloneSkip;
import fixture.chunkexpiry.ChunkRecordsPlugin;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.jar.*;

/** Actual ordinary stock factory, FULL holder departure/re-entry, local SPI records and cold files. */
public final class TrustedChunkSessionExpiryTest {
    private static final String OVER="minecraft:overworld", NETHER="minecraft:the_nether";
    private static final ChunkPos A=new ChunkPos(-33,64),B=new ChunkPos(40,-32),C=A;
    private static void check(boolean q,String why){if(!q)throw new AssertionError(why);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static Path jar(Path path,String id)throws IOException{
        var manifest=new Manifest();var a=manifest.getMainAttributes();
        a.put(Attributes.Name.MANIFEST_VERSION,"1.0");a.putValue("Calcite-Java-SPI","1");
        a.putValue("Calcite-Plugin-Id",id);a.putValue("Calcite-Plugin-Version","1.0.0");
        a.putValue("Calcite-Capabilities","events,persistence");
        try(var out=new JarOutputStream(Files.newOutputStream(path),manifest)){
            String entry=ChunkRecordsPlugin.class.getName().replace('.','/')+".class";
            out.putNextEntry(new JarEntry(entry));
            try(var in=Objects.requireNonNull(ChunkRecordsPlugin.class.getResourceAsStream("/"+entry))){in.transferTo(out);}
            out.closeEntry();
            out.putNextEntry(new JarEntry("META-INF/services/calcite.plugin.CalcitePlugin"));
            out.write((ChunkRecordsPlugin.class.getName()+"\n").getBytes(StandardCharsets.UTF_8));out.closeEntry();
        }
        return path;
    }
    private static PluginHost host(Path data,List<String> log)throws IOException{
        return new PluginHost(data,Set.of("alpha","beta"),log::add,Duration.ofSeconds(10),3,Duration.ofMinutes(1));
    }
    private static void event(PluginHost host,String event,String stage){
        host.dispatch(new PluginEvent(event,PluginEvent.Scope.GLOBAL,false,
                Map.of("stage",stage.getBytes(StandardCharsets.UTF_8)),Set.of()));
    }
    private static void report(PluginHost host,String stage){event(host,"report-chunks",stage);}
    private static List<String> rows(List<String> log){
        return log.stream().filter(l->l.matches("plugin (alpha|beta): (initial|reentry|departed|repeat|returned|cold) .*"))
                .map(l->l.substring(l.indexOf(": ")+2)).toList();
    }
    private static Path region(Path root,String world){
        return root.resolve("dimensions/minecraft/"+world.substring(world.indexOf(':')+1)+"/region");
    }
    private static void seedTerrain(Path root,String world,ChunkPos at)throws Exception{
        Path dir=Files.createDirectories(region(root,world));
        var doc=ChunkNbtDocument.createFull(at,world.equals(OVER)?-4:0);
        var tags=new LinkedHashMap<>(doc.tag().children());tags.put("isLightOn",new NbtCodec.ByteTag((byte)1));
        try(var file=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),false)){
            doc.withTag(new NbtCodec.CompoundTag(tags)).writeTo(file,AnvilCompression.DEFLATE,1);
        }
    }
    private static void load(TicketedStockLevel level,ChunkPos at,Type type)throws Exception{
        level.restoreTickets(List.of(new TicketSavedData.Restored(at,new Ticket(type,33))));
        long until=System.nanoTime()+30_000_000_000L;
        while(!level.fullResident(at)){
            level.settleBetweenTicks();level.startWork(at,true);level.startWork(at,false);
            if(System.nanoTime()>until)throw new IOException("physical FULL not held: "+at);
            Thread.sleep(1);
        }
        level.settleBetweenTicks();
        check(level.fullSnapshot(at).orElseThrow().position().equals(at),"wrong held source");
    }
    private static void leave(TicketedStockLevel level,ChunkPos at){
        for(int i=0;i<=Type.UNKNOWN.timeout;i++)level.ageTickets(true);
        check(!level.fullResident(at),"UNKNOWN holder did not leave");
    }
    private static void cut(PluginCohortCallbacks cb,long tick)throws IOException{
        check(cb.continuePlaying(tick,List.of()),"owner callback declined");
    }
    private static void coldImage(Path data,String plugin,int base)throws Exception{
        var wanted=new HashMap<String,byte[]>();
        for(var spec:List.of(Map.entry(OVER,A),Map.entry(OVER,B),Map.entry(NETHER,C))){
            int plus=spec.getKey().equals(NETHER)?3:spec.getValue().equals(A)?1:2;
            var key=PluginDataKey.chunk(spec.getKey(),spec.getValue().x(),spec.getValue().z(),PluginDataKey.Lifetime.SAVED,"n");
            wanted.put(key.ownerId(),ChunkRecordsPlugin.bytes(base+plus+40));
        }
        try(var in=new DataInputStream(Files.newInputStream(data.resolve(plugin+"/records-v1.bin")))){
            eq(in.readInt(),0x434a5031);eq(in.readInt(),3);
            for(int i=0;i<3;i++){
                eq(in.readUnsignedByte(),PluginDataKey.Owner.CHUNK.ordinal());
                String id=in.readUTF();eq(in.readUTF(),"n");eq(in.readInt(),10);
                check(Arrays.equals(in.readNBytes(10),wanted.remove(id)),"physical chunk record mismatch");
            }
            eq(in.read(),-1);check(wanted.isEmpty(),"missing cold records");
        }
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(config),root=Files.createTempDirectory("trusted-chunk-expiry");
        Path worldPath=root.resolve("world"),data=root.resolve("data");var log=new ArrayList<String>();
        try{
            StockWorldInitializer.createFlat(worldPath,assets,42);
            seedTerrain(worldPath,OVER,A);seedTerrain(worldPath,OVER,B);seedTerrain(worldPath,NETHER,C);
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            var factory=LocatorStockWorldFixture.factory(assets,registry,new LiveBlockPublications(),new TickRate());
            Path alpha=jar(root.resolve("alpha.jar"),"alpha"),beta=jar(root.resolve("beta.jar"),"beta");
            try(var save=SavedWorldStart.open(worldPath);var world=factory.open(save);var host=host(data,log)){
                host.loadTrusted(alpha);host.loadTrusted(beta);
                var cb=new PluginCohortCallbacks(host,(tick,players)->true);
                cb.worldOpened(world);
                try{
                    var over=world.level(OVER);var nether=world.level(NETHER);
                    eq(world.trustedChunkSessionLevels().get(OVER),over);
                    eq(world.trustedChunkSessionLevels().get(NETHER),nether);
                    load(over,A,Type.UNKNOWN);load(over,B,Type.PREGEN);load(nether,C,Type.PREGEN);
                    event(host,"seed-chunks","");cut(cb,1);report(host,"initial");
                    // The same position physically leaves and is re-held before
                    // the same owner cut: its logical session survives.
                    leave(over,A);load(over,A,Type.UNKNOWN);cut(cb,2);report(host,"reentry");
                    leave(over,A);check(over.fullResident(B)&&nether.fullResident(C),"unrelated FULL holder retired");
                    cut(cb,3);report(host,"departed");cut(cb,4);report(host,"repeat");
                    load(over,A,Type.UNKNOWN);event(host,"returned-chunk","");cut(cb,5);report(host,"returned");
                    host.flush();
                    coldImage(data,"alpha",10);coldImage(data,"beta",20);
                } finally {cb.stopped();}
            }
            // A physically reopened ordinary world and new plugin host carry
            // the same saved state, but no transient state reaches disk.
            try(var save=SavedWorldStart.open(worldPath);var host=host(data,log)){
                host.loadTrusted(alpha);host.loadTrusted(beta);report(host,"cold");
                check(save.realms().stream().anyMatch(r->r.name().equals(NETHER)),"cold dimension lost");
            }
            coldImage(data,"alpha",10);coldImage(data,"beta",20);
            for(var spec:List.of(Map.entry(OVER,A),Map.entry(OVER,B),Map.entry(NETHER,C))){
                var pos=spec.getValue();
                try(var file=AnvilRegionFile.openReadOnly(region(worldPath,spec.getKey()),pos.regionX(),pos.regionZ())){
                    check(file.read(pos).isPresent(),"cold physical FULL lost "+pos);
                }
            }
            if(args.length>0)rows(log).forEach(System.out::println);
            else try(var in=Objects.requireNonNull(TrustedChunkSessionExpiryTest.class.getResourceAsStream("/calcite/plugin/trusted-chunk-session-expiry-native.tsv"))){
                eq(rows(log),new String(in.readAllBytes(),StandardCharsets.UTF_8).lines().toList());
            }
            System.out.println("12 native owner rows; actual FULL eviction/re-entry; signed/dimension isolation; 12 physical saved checks, 3 cold region slots");
        }finally{try(var files=Files.walk(root)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}}
    }
}
