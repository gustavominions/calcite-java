package calcite.world;

import calcite.OnlineEntityCheckpointLaneTest;
import calcite.game.*;
import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;
import static calcite.world.StockOrdinaryPoiMixedTest.*;

/** Current registered stock player + original native POI repair source
 * in one actual OnlineWorldFactory generation, no fixed-owner gate change. */
public final class StockOrdinaryActivePoiMixedTest {
    private static final UUID ID=new UUID(506,213);
    private static final LoginConfigurationSession.Result VERIFIED=new LoginConfigurationSession.Result(
            new LoginPackets.Profile(ID,"PoiResident",List.of()),ConfigurationPackets.ClientInformation.defaults(),Optional.empty(),true);
    private static final String NBT="players/data/"+ID+".dat",STATS="players/stats/"+ID+".json",ADV="players/advancements/"+ID+".json";
    private static final String DIM="minecraft:overworld",BASE="dimensions/minecraft/overworld/",LEVEL="level.dat",
            CLOCKS="data/minecraft/world_clocks.dat",RULES="data/minecraft/game_rules.dat";
    private static PlayerStatistics stats(int value){var s=new PlayerStatistics(false);s.awardCustom("jump",value);return s;}
    private static byte[] adv(String time){return ("{\"minecraft:story/root\":{\"criteria\":{\"crafting_table\":\""+time+"\"},\"done\":true},\"DataVersion\":"+MinecraftProtocol.DATA_VERSION+"}").getBytes(java.nio.charset.StandardCharsets.UTF_8);}
    private static void setup(Path world,Path assets,List<Row> rows)throws Exception{
        OnlineEntityCheckpointLaneTest.fixture(world,assets);
        for(var row:rows){
            var states=VanillaWorldRegistries.v26_4_1().blockStates();var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);
            palette.set(2,3,4,states.decode(new StringTag("minecraft:lodestone")));
            var bare=ChunkNbtDocument.createFull(row.at(),-4).withSection(ChunkSectionNbt.create(4)
                    .withPalette(RuntimePalette.Kind.BLOCK_STATES,states,palette));
            var fields=new LinkedHashMap<>(bare.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
            put(world.resolve(BASE+"region"),row.at(),bare.withTag(new CompoundTag(fields)).bytes());
            put(world.resolve(BASE+"poi"),row.at(),row.before());
        }
        Files.createDirectories(world.resolve("players/data"));
        new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC()).save(ID,PlayerSaveFiles.withPose(
                new CompoundTag(Map.of("playerGameType",new IntTag(3),"FixtureExtra",new StringTag("keep"),"SelectedItemSlot",new IntTag(0))),
                DIM,new SavedPlayerPosition.Position(8.5,64,8.5),new SavedPlayerPosition.Rotation(0,0)));
        new PlayerStatisticsFiles(world).save(ID,stats(3));
        new PlayerProgressFiles(world).saveAdvancementsSnapshot(ID,adv("2026-12-23 11:00:00 +0000"),bytes->{});
    }
    private static BoundedPlayTranscript.CloseInfo close(PlayerPlacement.Join joined,PlaySavedRealmTransfer.Anchor anchor,double x){
        var p=new Vec3(x,joined.position().y(),joined.position().z());
        var facing=new AuthoritativeMovement.Angles(joined.rotation().yaw(),joined.rotation().pitch());
        var physics=new AuthoritativeMovement.Physics(p,new Vec3(0,0,0),false,false,false,false,null,false);
        var profile=new AuthoritativeMovement.Profile(AuthoritativeMovement.Mode.SPECTATOR,AuthoritativeMovement.Abilities.SURVIVAL,
                AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER);
        var motion=new AuthoritativeMovement.Snapshot(physics,facing,profile,p,p,new Vec3(0,0,0),10,0,0,false,0,true,false);
        return new BoundedPlayTranscript.CloseInfo(BoundedPlayTranscript.CloseReason.OWNER_SHUTDOWN,motion,Optional.empty(),Optional.of(anchor));
    }
    private static void registered(TicketedStockLevel level,String method,int entity,AuthoritativeMovement.Snapshot motion)throws Exception{
        var m=motion==null?TicketedStockLevel.class.getDeclaredMethod(method,int.class):
                TicketedStockLevel.class.getDeclaredMethod(method,int.class,AuthoritativeMovement.Snapshot.class);
        m.setAccessible(true);if(motion==null)m.invoke(level,entity);else m.invoke(level,entity,motion);
    }
    private static <T> T field(Object owner,Class<T> type)throws Exception{
        for(var field:owner.getClass().getDeclaredFields())if(field.getType()==type){field.setAccessible(true);return type.cast(field.get(owner));}
        throw new AssertionError("actual owner missing "+type);
    }
    private static <T> T field(Object owner,String name,Class<T> type)throws Exception{
        var f=owner.getClass().getDeclaredField(name);f.setAccessible(true);return type.cast(f.get(owner));
    }
    private static Map<String,byte[]> frame(Path logs,long tick,List<Row> selected,List<String> player,List<String> suffix)throws IOException{
        var expected=new ArrayList<>(player);selected.forEach(row->expected.add(key(row)));expected.addAll(suffix);
        var cuts=batches(logs,tick);var found=cuts.stream().map(c->c.records().stream().map(RescueJournalFrames.Record::key).toList()).toList();
        check(cuts.size()==1&&found.getFirst().equals(expected),"one native active player/POI/level frame: "+found+" expected "+expected);
        var result=new LinkedHashMap<String,byte[]>();
        for(var row:cuts.getFirst().records()){check(row.tick()==tick,"native POI and player captured tick");result.put(row.key(),row.payload());}
        return result;
    }
    private static byte[] terrain(Path world,Row row)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(world.resolve(BASE+"region"),row.at().regionX(),row.at().regionZ())){
            return file.read(row.at()).orElseThrow();
        }
    }
    private static void exactPlayer(Path world,Map<String,byte[]> expected)throws IOException{
        for(var key:List.of(NBT,STATS,ADV))check(Arrays.equals(expected.get(key),Files.readAllBytes(world.resolve(key))),"physical player "+key);
    }
    private static void test(Path folder,Path assets,boolean fault)throws Exception{
        var world=folder.resolve("world");var logs=Files.createDirectories(folder.resolve("logs"));var rows=rows();
        setup(world,assets,rows);
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var last=rows.getLast().at().regionFilename();var selected=rows.stream().filter(r->!r.at().regionFilename().equals(last)).toList();
        var younger=rows.stream().filter(r->r.at().regionFilename().equals(last)).toList();
        var originalPlayer=Files.readAllBytes(world.resolve(NBT));var oldLevel=new byte[1][];
        var selectedFrame=new LinkedHashMap<String,byte[]>();var latest=new LinkedHashMap<String,byte[]>();
        var sourceBefore=new LinkedHashMap<Row,byte[]>();for(var row:rows)sourceBefore.put(row,terrain(world,row));
        var storeBox=new TicketedStockChunks.Storage[1];int[] observed={0,0},players={0};boolean[] armed={false};
        var staleAfter=new Row[1];var staleStamp=new FileTime[1];
        try(var save=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20);var lane=Executors.newSingleThreadExecutor()){
            check(save.coalesceJournaledOrdinaryRegionSync(),"existing named stock policy");
            save.observeMixedPlayerPrimary(()->{
                if(!armed[0]||++players[0]!=1)return;
                selectedFrame.putAll(frame(logs,71,selected,List.of(NBT,STATS,ADV),List.of(LEVEL,RULES)));
                check(Arrays.equals(Files.readAllBytes(world.resolve(NBT)),selectedFrame.get(NBT))&&
                        Arrays.equals(Files.readAllBytes(world.resolve(NBT+"_old")),originalPlayer),"exact primary/backup before POI bodies");
                for(var row:selected)check(Arrays.equals(row.before(),physical(world,row)),"durable whole frame before original POI body");
                check(!save.checkpointDrainedRescue(),"common physical receipt holds journal");
            });
            save.observeOrdinaryRegionFence((phase,file)->{
                if(!armed[0])return;
                if(phase==SavedWorldStart.OrdinaryRegionFencePhase.JOURNALED){
                    if(++observed[0]==1){
                        exactPlayer(world,selectedFrame);
                        admit(save,storeBox[0],younger); // real live later source, original exact terrain held
                    }
                    if(fault&&observed[0]==2){
                        var earlier=selected.getFirst().at().regionFilename();
                        for(var row:selected)check(save.pendingStockPoi(DIM,row.at()).isEmpty()==row.at().regionFilename().equals(earlier),"only earlier forced/closed region acked");
                        // Disturb the actual second terrain source *after*
                        // the first region's receipt. The held source check,
                        // not this witness, must refuse its physical POI body.
                        var later=selected.stream().filter(r->!r.at().regionFilename().equals(earlier)).findFirst().orElseThrow();
                        var dir=world.resolve(BASE+"region");var path=dir.resolve(later.at().regionFilename());
                        staleAfter[0]=later;staleStamp[0]=Files.getLastModifiedTime(path);
                        var doc=ChunkNbtDocument.read(sourceBefore.get(later));
                        var changed=new LinkedHashMap<>(doc.tag().children());changed.put("LastUpdate",new LongTag(91));
                        put(dir,later.at(),doc.withTag(new CompoundTag(changed)).bytes());Files.setLastModifiedTime(path,staleStamp[0]);
                    }
                }
                if(phase==SavedWorldStart.OrdinaryRegionFencePhase.SYNCED)observed[1]++;
            });
            try(var owner=OnlineEntityCheckpointLaneTest.open(save,lane,assets,registry,true)){
                owner.stockGameRules().set("advance_weather",0);owner.checkpointLocalWorld();owner.checkpointLocalWorld();
                var actualWorld=field(owner,TicketedStockWorld.MultiDimension.class);
                var weather=field(owner,StockWeatherCycle.class);
                var schedule=field(save,"ordinaryScheduleOwner",SavedWorldStart.StockFunctionSchedule.class);
                var sequences=field(save,"ordinaryRandomSequenceOwner",SavedWorldStart.StockRandomSequenceSave.class);
                var watches=field(save,"ordinaryStopwatchOwner",SavedWorldStart.StockStopwatchSave.class);
                var clock=clock(save);int[] attempts={0};
                if(!fault)clock.observeLevelRetry(path->{if(path.endsWith("level.dat_old")&&++attempts[0]==1)throw new IOException("Resource temporarily unavailable");});
                var store=storage(save);storeBox[0]=store;
                try(var lease=save.reservePlayer(VERIFIED)){
                    var prepared=lane.submit(lease::prepare).get();var placement=prepared.begin(VERIFIED,()->17);
                    check(placement.tick()==PlayerPlacement.State.READY,"actual player prepared placement");
                    var joined=placement.commit(()->481);var anchor=prepared.realmAnchor(VERIFIED,joined);var vitals=new StockPlayVitals(joined.savedData());
                    var first=close(joined,anchor,8.5);registered(owner.level(),"enter",anchor.entity(),first.snapshot());
                    owner.settleBeforeGlobalPhase();
                    admit(save,store,selected); // real ordinary loaded FULL and native repair
                    owner.stockGameRules().set("random_tick_speed",4);oldLevel[0]=Files.readAllBytes(world.resolve(LEVEL));
                    save.rescueTick(71);
                    var snapshot=lease.checkpointLiveStockSnapshot(VERIFIED,first,new PlayerInventory<>(),0,vitals,null,null,stats(9).saveJson(),adv("2026-12-23 11:00:01 +0000"));
                    if(!fault){
                        // The same terrain file with its restored mtime
                        // cannot lend a repair when the saved source changed.
                        var row=selected.getFirst();var dir=world.resolve(BASE+"region");var path=dir.resolve(row.at().regionFilename());
                        var stamp=Files.getLastModifiedTime(path);var doc=ChunkNbtDocument.read(sourceBefore.get(row));
                        var changed=new LinkedHashMap<>(doc.tag().children());changed.put("LastUpdate",new LongTag(47));
                        put(dir,row.at(),doc.withTag(new CompoundTag(changed)).bytes());Files.setLastModifiedTime(path,stamp);
                        try(var roster=save.beginOrdinaryMixedRoster(List.of(snapshot),lane)){
                            check(roster!=null&&actualWorld.ordinaryMixedMetadataIdle(roster),"actual active roster before stale terrain source gate");
                            var entities=actualWorld.captureOrdinaryMixedEntities(roster);var terrain=actualWorld.captureOrdinaryMixedTerrain(roster);
                            check(entities!=null&&terrain!=null&&!save.checkpointOrdinaryMixedRosterWorld(roster,clock,owner.gameTime(),
                                    actualWorld.clocks(),3000,owner.difficulty().orElseThrow().difficulty(),weather.snapshot(),save.borderSettings(),
                                    schedule,sequences,watches,System.nanoTime(),entities,terrain),"actual mixed owner refuses stale original terrain before append");
                        }
                        check(batches(logs,71).isEmpty()&&Arrays.equals(originalPlayer,Files.readAllBytes(world.resolve(NBT)))&&
                                Arrays.equals(row.before(),physical(world,row)),"no append or physical side effect for stale repair");
                        put(dir,row.at(),sourceBefore.get(row));Files.setLastModifiedTime(path,stamp);
                    }
                    armed[0]=true;owner.bringAutosaveForward(1);
                    try{
                        var result=owner.completedStockTick(6000,null,()->List.of(snapshot));
                        check(result.due()&&result.playersSaved()&&!fault&&observed[1]==2,"actual current active POI shared generation selected");
                    }catch(SavedWorldStart.SaveWriteUncertain uncertain){
                        if(!fault)throw uncertain;
                        check(uncertain.part()==SavedWorldStart.SaveWriteUncertain.Part.POI&&observed[1]==1&&staleAfter[0]!=null&&
                                uncertain.getCause().getMessage().contains("active POI original FULL terrain source changed"),"exact held original terrain refusal after first real POI receipt");
                        check(Arrays.equals(staleAfter[0].before(),physical(world,staleAfter[0])),"second POI physical row still old");
                        throw uncertain;
                    }
                    exactPlayer(world,selectedFrame);check(clock.hasPendingLevel()&&save.ordinaryOwedFamilies().size()==1,"independently held level debt");
                    for(var row:selected)check(Arrays.equals(row.after(),physical(world,row))&&
                            Arrays.equals(selectedFrame.get(key(row)),journalPhysical(world,row))&&save.pendingStockPoi(DIM,row.at()).isEmpty(),"native physical POI receipt");
                    for(var row:younger)check(Arrays.equals(row.before(),physical(world,row))&&save.pendingStockPoi(DIM,row.at()).isPresent(),"younger actual source still dirty");
                    check(Arrays.equals(oldLevel[0],Files.readAllBytes(world.resolve(LEVEL)))&&Arrays.equals(selectedFrame.get(RULES),Files.readAllBytes(world.resolve(RULES))),"independent global receipt");
                    Thread.sleep(1100);owner.completedTick(6000);lane.submit(()->{}).get(10,TimeUnit.SECONDS);owner.completedTick(6000);
                    check(!clock.hasPendingLevel()&&save.ordinaryOwedFamilies().isEmpty()&&Arrays.equals(selectedFrame.get(LEVEL),Files.readAllBytes(world.resolve(LEVEL))),"exact level debt retry");
                    var second=close(joined,anchor,8.625);registered(owner.level(),"moved",anchor.entity(),second.snapshot());
                    save.rescueTick(72);owner.bringAutosaveForward(1);
                    var next=lease.checkpointLiveStockSnapshot(VERIFIED,second,new PlayerInventory<>(),0,vitals,null,null,stats(9).saveJson(),adv("2026-12-23 11:00:01 +0000"));
                    var ok=owner.completedStockTick(6000,null,()->List.of(next));check(ok.due()&&ok.playersSaved(),"younger actual shared player/POI frame");
                    latest.putAll(selectedFrame);latest.putAll(frame(logs,72,younger,List.of(NBT),List.of(LEVEL)));
                    exactPlayer(world,latest);check(Arrays.equals(Files.readAllBytes(world.resolve(NBT+"_old")),selectedFrame.get(NBT)),"younger previous primary");
                    for(var row:younger)check(Arrays.equals(row.after(),physical(world,row))&&Arrays.equals(latest.get(key(row)),journalPhysical(world,row))&&save.pendingStockPoi(DIM,row.at()).isEmpty(),"younger exact receipt");
                    registered(owner.level(),"leave",anchor.entity(),null);lease.closeAfterPlayShutdown();
                }
            }
        }catch(IOException expected){
            if(!fault||selectedFrame.isEmpty()||observed[1]!=1||staleAfter[0]==null)throw expected;
            // Undo only this test's out-of-owner terrain disturbance before
            // inspecting normal cold journal recovery of the captured cut.
            var row=staleAfter[0];var dir=world.resolve(BASE+"region");
            put(dir,row.at(),sourceBefore.get(row));Files.setLastModifiedTime(dir.resolve(row.at().regionFilename()),staleStamp[0]);
        }
        try(var recovered=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
            exactPlayer(world,fault?selectedFrame:latest);
            for(var row:selected)check(Arrays.equals(row.after(),physical(world,row))&&Arrays.equals(selectedFrame.get(key(row)),journalPhysical(world,row)),"cold native selected POI");
            for(var row:younger)check(Arrays.equals(fault?row.before():row.after(),physical(world,row)),"cold younger owner");
            if(fault)check(Arrays.equals(selectedFrame.get(LEVEL),Files.readAllBytes(world.resolve(LEVEL)))&&
                    Arrays.equals(selectedFrame.get(RULES),Files.readAllBytes(world.resolve(RULES))),"cold exact intended global banks");
            for(var row:rows)check(Arrays.equals(sourceBefore.get(row),terrain(world,row)),"read-only original terrain source exact");
        }
        System.out.println("actual current registered player + native POI: "+(fault?"actual later terrain drift fenced after earlier POI physical receipt, exact cold":"stale terrain refused, 12 older + 4 younger exact native repairs and player/level debt"));
    }
    public static void main(String[] args)throws Exception{
        var given=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(given==null){calcite.test.StandaloneSkip.missing("stock assets");return;}
        var temp=Files.createTempDirectory("stock-active-poi");
        try{test(temp.resolve("ok"),Path.of(given),false);test(temp.resolve("fault"),Path.of(given),true);}
        finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
