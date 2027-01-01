package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Actual named ordinary online POI repair + metadata mixed frame using
 * pinned native POI rows and real existing stock storage loads. */
public final class StockOrdinaryPoiMixedTest {
    private static final String DIM="minecraft:overworld",BASE="dimensions/minecraft/overworld/",
            LEVEL="level.dat",RULES="data/minecraft/game_rules.dat";
    record Row(ChunkPos at,byte[] before,byte[] after){}
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    static List<Row> rows()throws IOException{
        try(var in=StockOrdinaryPoiMixedTest.class.getResourceAsStream("/calcite/world/stock-poi-checkpoint-native.tsv")){
            if(in==null)throw new IOException("native POI rows missing");
            var result=new ArrayList<Row>();
            for(var line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).lines().toList()){
                var f=line.split("\t");result.add(new Row(new ChunkPos(Integer.parseInt(f[0]),Integer.parseInt(f[1])),
                        HexFormat.of().parseHex(f[2]),HexFormat.of().parseHex(f[3])));
            }
            return List.copyOf(result);
        }
    }
    static void fixture(Path world,Path assets,List<Row> rows)throws Exception{
        StockWorldInitializer.createFlat(world,assets,42);
        for(var row:rows){
            var states=VanillaWorldRegistries.v26_4_1().blockStates();
            var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);
            palette.set(2,3,4,states.decode(new StringTag("minecraft:lodestone")));
            var bare=ChunkNbtDocument.createFull(row.at,-4).withSection(ChunkSectionNbt.create(4)
                    .withPalette(RuntimePalette.Kind.BLOCK_STATES,states,palette));
            var fields=new LinkedHashMap<>(bare.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
            put(world.resolve(BASE+"region"),row.at,bare.withTag(new CompoundTag(fields)).bytes());
            put(world.resolve(BASE+"poi"),row.at,row.before);
        }
    }
    static void put(Path directory,ChunkPos pos,byte[] raw)throws IOException{
        try(var file=AnvilRegionFile.open(directory,pos.regionX(),pos.regionZ(),true)){
            file.write(pos,raw,AnvilCompression.DEFLATE,42);
        }
    }
    static byte[] physical(Path world,Row row)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(world.resolve(BASE+"poi"),row.at.regionX(),row.at.regionZ())){
            return file.read(row.at).orElseThrow();
        }
    }
    static byte[] journalPhysical(Path world,Row row)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(world.resolve(BASE+"poi"),row.at.regionX(),row.at.regionZ())){
            return file.readJournalRecord(row.at).orElseThrow();
        }
    }
    static String key(Row row){return BASE+"poi/c."+row.at.x()+"."+row.at.z()+".chunk";}
    static List<RescueJournalFrames.Batch> batches(Path logs,long tick)throws IOException{
        var out=new ArrayList<RescueJournalFrames.Batch>();
        try(var files=Files.list(logs)){
            for(var path:files.filter(p->p.getFileName().toString().matches("journal-[0-9]+\\.bin")).toList()){
                var r=RescueJournalFrames.read(Files.readAllBytes(path));check(r.problem()==null&&r.torn()==0,"complete journal");
                for(var batch:r.batches())if(batch.tick()==tick)out.add(batch);
            }
        }
        return out;
    }
    static Map<String,byte[]> journal(Path logs,long tick,List<Row> selected,List<String> suffix)throws IOException{
        var cuts=batches(logs,tick);var keys=cuts.stream().map(c->c.records().stream().map(RescueJournalFrames.Record::key).toList()).toList();
        var expected=new ArrayList<String>();selected.forEach(row->expected.add(key(row)));expected.addAll(suffix);
        check(cuts.size()==1&&keys.getFirst().equals(expected),"one dimension-before-level named frame: "+keys);
        var result=new LinkedHashMap<String,byte[]>();for(var record:cuts.getFirst().records())result.put(record.key(),record.payload());return result;
    }
    static TicketedStockChunks.Storage storage(SavedWorldStart save)throws Exception{
        var field=SavedWorldStart.class.getDeclaredField("stockBootstraps");field.setAccessible(true);
        var value=((Map<?,?>)field.get(save)).get(DIM);
        var method=value.getClass().getDeclaredMethod("storage");method.setAccessible(true);
        return (TicketedStockChunks.Storage)method.invoke(value);
    }
    static SavedWorldStart.StockClockSave clock(SavedWorldStart save)throws Exception{
        var f=SavedWorldStart.class.getDeclaredField("stockClockSave");f.setAccessible(true);return (SavedWorldStart.StockClockSave)f.get(save);
    }
    static void bind(PreparedCohortService.TicketedWorld owner)throws IOException{
        owner.bindFunctionRunner(ignored->{});owner.stockGameRules().set("random_tick_speed",0);
        owner.stockGameRules().set("spawn_mobs",0);owner.stockGameRules().set("advance_weather",0);owner.handedMillis(1000);
    }
    static void admit(SavedWorldStart save,TicketedStockChunks.Storage store,List<Row> rows)throws IOException{
        for(var row:rows){
            check(store.load(row.at).isPresent(),"physical FULL source load");
            check(save.pendingStockPoi(DIM,row.at).orElseThrow().equals(ChunkSidecarNbt.read(row.after)),"native pending POI");
        }
    }
    static void test(Path folder,Path assets,boolean fault)throws Exception{
        var world=folder.resolve("world");var logs=Files.createDirectories(folder.resolve("logs"));var rows=rows();
        fixture(world,assets,rows);
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        // Real ordinary healthy initial ticket/metadata baseline; no POI load.
        try(var save=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20);var lane=Executors.newSingleThreadExecutor()){
            save.enableTicketedBootstrap();check(save.coalesceJournaledOrdinaryRegionSync(),"named POI policy");
            try(var owner=LocatorStockWorldFixture.factory(assets,registry,new LiveBlockPublications(),new TickRate()).open(save,lane)){
                bind(owner);owner.checkpointLocalWorld();
            }
            check(save.checkpointDrainedRescue(),"baseline retire");
        }
        var lastRegion=rows.getLast().at.regionFilename();var first=rows.stream().filter(r->!r.at.regionFilename().equals(lastRegion)).toList();
        var younger=rows.stream().filter(r->r.at.regionFilename().equals(lastRegion)).toList();
        var before=Files.readAllBytes(world.resolve(LEVEL));
        var intended=new LinkedHashMap<String,byte[]>();int[] observed={0,0};var storeBox=new TicketedStockChunks.Storage[1];
        try(var save=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20);var lane=Executors.newSingleThreadExecutor()){
            save.enableTicketedBootstrap();check(save.coalesceJournaledOrdinaryRegionSync(),"mixed source policy");
            save.observeOrdinaryRegionFence((phase,file)->{
                if(phase==SavedWorldStart.OrdinaryRegionFencePhase.JOURNALED){
                    observed[0]++;
                    if(observed[0]==1){
                        intended.putAll(journal(logs,71,first,List.of(LEVEL,RULES)));
                        for(var row:first)check(Arrays.equals(row.before,physical(world,row)),"all POI sources before body");
                        // Actual live owner discovers a younger different
                        // region after the frame is durable. It cannot be
                        // acknowledged by the earlier physical receipts.
                        admit(save,storeBox[0],younger);
                        check(!save.checkpointDrainedRescue(),"held metadata blocks journal retirement");
                    }
                    if(fault&&observed[0]==2){
                        String prior=first.getFirst().at.regionFilename();
                        for(var row:first)check(save.pendingStockPoi(DIM,row.at).isEmpty()==row.at.regionFilename().equals(prior),
                                "only the earlier forced-and-closed region acknowledged");
                        throw new IOException("induced POI publication refusal after earlier physical receipt");
                    }
                }
                if(phase==SavedWorldStart.OrdinaryRegionFencePhase.SYNCED)observed[1]++;
            });
            try(var owner=LocatorStockWorldFixture.factory(assets,registry,new LiveBlockPublications(),new TickRate()).open(save,lane)){
                bind(owner);var store=storage(save);storeBox[0]=store;
                admit(save,store,first);
                var clock=clock(save);int[] attempts={0};
                if(!fault)clock.observeLevelRetry(path->{if(path.endsWith("level.dat_old")&&++attempts[0]==1)
                    throw new IOException("Resource temporarily unavailable");});
                owner.stockGameRules().set("random_tick_speed",4);
                save.rescueTick(71);owner.bringAutosaveForward(1);
                try{check(owner.completedTick(6000),"actual mixed POI periodic dispatch");if(fault)throw new AssertionError("fault accepted");}
                catch(SavedWorldStart.SaveWriteUncertain uncertain){
                    if(!fault)throw uncertain;
                    check(uncertain.part()==SavedWorldStart.SaveWriteUncertain.Part.POI&&observed[1]==1,"exact POI fence and accepted earlier region");
                    throw uncertain;
                }
                check(!intended.isEmpty()&&clock.hasPendingLevel()&&save.ordinaryOwedFamilies().size()==1,"one independently deferred level");
                for(var row:first){
                    check(save.pendingStockPoi(DIM,row.at).isEmpty(),"physical POI receipt accepted");
                    check(Arrays.equals(intended.get(key(row)),journalPhysical(world,row))&&Arrays.equals(row.after,physical(world,row)),"native POI raw exact");
                }
                for(var row:younger)check(save.pendingStockPoi(DIM,row.at).isPresent()&&Arrays.equals(row.before,physical(world,row)),"younger POI still dirty");
                check(Arrays.equals(before,Files.readAllBytes(world.resolve(LEVEL))),"old level retained");
                check(Arrays.equals(intended.get(RULES),Files.readAllBytes(world.resolve(RULES))),"healthy rules sibling");
                Thread.sleep(1100);owner.completedTick(6000);lane.submit(()->{}).get(10,TimeUnit.SECONDS);owner.completedTick(6000);
                check(!clock.hasPendingLevel()&&save.ordinaryOwedFamilies().isEmpty()&&Arrays.equals(intended.get(LEVEL),Files.readAllBytes(world.resolve(LEVEL))),"exact older level retry");
                save.rescueTick(72);owner.bringAutosaveForward(1);check(owner.completedTick(6000),"actual younger POI frame");
                var second=journal(logs,72,younger,List.of(LEVEL));
                for(var row:younger)check(Arrays.equals(second.get(key(row)),journalPhysical(world,row))&&save.pendingStockPoi(DIM,row.at).isEmpty(),"next physical POI receipt");
            }
        }catch(IOException expected){if(!fault||intended.isEmpty()||observed[1]!=1)throw expected;}
        try(var recovered=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
            for(var row:first)check(Arrays.equals(row.after,physical(world,row))&&Arrays.equals(intended.get(key(row)),journalPhysical(world,row)),"cold selected native raw");
            if(fault){
                for(var row:younger)check(Arrays.equals(row.before,physical(world,row)),"unhanded younger not replayed");
                check(Arrays.equals(intended.get(LEVEL),Files.readAllBytes(world.resolve(LEVEL)))&&
                        Arrays.equals(intended.get(RULES),Files.readAllBytes(world.resolve(RULES))),"cold durable siblings");
            }else for(var row:younger)check(Arrays.equals(row.after,physical(world,row)),"cold younger accepted");
        }
        System.out.println("actual named mixed POI: "+(fault?"partial region fence and exact cold journal recovery":"native first region set, independent level debt, younger actual frame and cold")+" "+first.size()+"+"+younger.size()+" rows");
    }
    public static void main(String[] args)throws Exception{
        String a=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(a==null){calcite.test.StandaloneSkip.missing("stock assets");return;}
        Path root=Files.createTempDirectory("stock-poi-mixed");
        try{test(root.resolve("ok"),Path.of(a),false);test(root.resolve("fault"),Path.of(a),true);}
        finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
