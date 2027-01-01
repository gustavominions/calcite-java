package calcite.world;

import calcite.OnlineEntityCheckpointLaneTest;
import calcite.OnlinePeriodicTerrainQueuesTest;
import calcite.game.*;
import calcite.game.BlockPos;
import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;

/** Actual registered stock ticket roster plus current reserved ordinary
 * player, live queue and entity owners through OnlineWorldFactory autosave. */
public final class StockOrdinaryRosterMixedTest {
    private static final UUID ID=new UUID(506,212);
    private static final LoginConfigurationSession.Result VERIFIED=new LoginConfigurationSession.Result(
            new LoginPackets.Profile(ID,"MixedResident",List.of()),ConfigurationPackets.ClientInformation.defaults(),Optional.empty(),true);
    private static final String NBT="players/data/"+ID+".dat",STATS="players/stats/"+ID+".json",ADV="players/advancements/"+ID+".json";
    private static final String DIM="minecraft:overworld",BASE="dimensions/minecraft/overworld/",LEVEL="level.dat",
            CLOCKS="data/minecraft/world_clocks.dat",RULES="data/minecraft/game_rules.dat",SCHEDULE="data/minecraft/scheduled_events.dat";
    private static final ChunkPos A=new ChunkPos(0,0),B=new ChunkPos(1,0),OTHER=new ChunkPos(3,3);
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static String key(String folder,ChunkPos p){return BASE+folder+"/c."+p.x()+"."+p.z()+".chunk";}
    private static byte[] raw(Path world,String key)throws IOException{
        if(!key.endsWith(".chunk"))return Files.readAllBytes(world.resolve(key));
        var slash=key.lastIndexOf('/');var coords=key.substring(slash+3,key.length()-6).split("\\.");
        var pos=new ChunkPos(Integer.parseInt(coords[0]),Integer.parseInt(coords[1]));
        try(var region=AnvilRegionFile.openReadOnly(world.resolve(key.substring(0,slash)),pos.regionX(),pos.regionZ())){
            return region.readJournalRecord(pos).orElseThrow();
        }
    }
    private static Map<String,byte[]> journal(Path logs,long tick,List<String> expected,long bodyTick)throws IOException{
        var frames=new ArrayList<RescueJournalFrames.Batch>();
        try(var files=Files.list(logs)){
            for(var path:files.filter(p->p.getFileName().toString().matches("journal-[0-9]+\\.bin")).toList()){
                var frame=RescueJournalFrames.read(Files.readAllBytes(path));check(frame.problem()==null&&frame.torn()==0,"complete common frame");
                for(var batch:frame.batches())if(batch.tick()==tick)frames.add(batch);
            }
        }
        var found=frames.stream().map(f->f.records().stream().map(RescueJournalFrames.Record::key).toList()).toList();
        check(frames.size()==1&&found.getFirst().equals(expected),"one native-relative-order active mixed frame: "+found+" expected "+expected);
        var result=new LinkedHashMap<String,byte[]>();
        for(var row:frames.getFirst().records()){
            check(row.tick()==(row.key().startsWith(BASE+"region/")?bodyTick:tick),"captured row tick "+row.key());
            result.put(row.key(),row.payload());
        }
        return result;
    }
    private static PlayerStatistics stats(int value){var s=new PlayerStatistics(false);s.awardCustom("jump",value);return s;}
    private static byte[] adv(String time){return ("{\"minecraft:story/root\":{\"criteria\":{\"crafting_table\":\""+time+"\"},\"done\":true},\"DataVersion\":"+MinecraftProtocol.DATA_VERSION+"}").getBytes(java.nio.charset.StandardCharsets.UTF_8);}
    private static void player(Path world)throws Exception{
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
    private static void changeRegistered(TicketedStockLevel level,String method,int entity,AuthoritativeMovement.Snapshot motion)throws Exception{
        var m=motion==null?TicketedStockLevel.class.getDeclaredMethod(method,int.class):
                TicketedStockLevel.class.getDeclaredMethod(method,int.class,AuthoritativeMovement.Snapshot.class);
        m.setAccessible(true);if(motion==null)m.invoke(level,entity);else m.invoke(level,entity,motion);
    }
    private static void exact(Path world,Map<String,byte[]> frame,boolean metadata)throws IOException{
        for(var row:frame.entrySet())if(metadata||!row.getKey().equals(LEVEL)&&!row.getKey().equals(CLOCKS)&&!row.getKey().equals(RULES))
            check(Arrays.equals(raw(world,row.getKey()),row.getValue()),"physical exact "+row.getKey());
    }
    private static void test(Path folder,Path assets,boolean fault)throws Exception{
        Path world=folder.resolve("world"),logs=Files.createDirectories(folder.resolve("logs"));
        OnlineEntityCheckpointLaneTest.fixture(world,assets);player(world);
        var pinned=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var oldPlayer=raw(world,NBT);var oldStats=raw(world,STATS);var oldAdv=raw(world,ADV);
        var oldLevel=new byte[1][];var oldTerrain=new LinkedHashMap<String,byte[]>();var oldEntities=new LinkedHashMap<String,byte[]>();
        var frame=new LinkedHashMap<String,byte[]>();var latest=new LinkedHashMap<String,byte[]>();
        var neighbor=raw(world,key("entities",OTHER));var neighborTerrain=raw(world,key("region",OTHER));
        var terrainOrder=new ArrayList<ChunkPos>();var expected=new ArrayList<String>();
        int[] bodyTick={0},primaryCalls={0};boolean[] armed={false},wrote={false},younger={false};var simBox=new TicketedStockSimulation[1];
        var stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
        try(var save=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20);var lane=Executors.newSingleThreadExecutor()){
            check(save.coalesceJournaledOrdinaryRegionSync(),"existing journaled stock policy");
            save.observeMixedPlayerPrimary(()->{
                if(!armed[0]||++primaryCalls[0]!=1)return;
                frame.putAll(journal(logs,71,expected,bodyTick[0]));
                check(Arrays.equals(raw(world,NBT),frame.get(NBT))&&Arrays.equals(Files.readAllBytes(world.resolve(NBT+"_old")),oldPlayer),"exact moved player primary and backup");
                check(Arrays.equals(raw(world,STATS),oldStats)&&Arrays.equals(raw(world,ADV),oldAdv)&&Arrays.equals(raw(world,LEVEL),oldLevel[0]),"progress/level not published before player receipt");
                for(var row:oldTerrain.entrySet())check(Arrays.equals(raw(world,row.getKey()),row.getValue()),"terrain not published first");
                for(var row:oldEntities.entrySet())check(Arrays.equals(raw(world,row.getKey()),row.getValue()),"entity not published first");
                check(!save.checkpointDrainedRescue(),"common in-flight frame cannot drain");
            });
            save.observeOrdinaryRegionFence((phase,file)->{
                if(!armed[0])return;
                if(phase==SavedWorldStart.OrdinaryRegionFencePhase.JOURNALED&&!fault&&!younger[0]){
                    younger[0]=true;check(simBox[0].scheduleBlock(new ScheduledBlockTicks.Tick(stone,new BlockPos(1,64,2),10030,1,80)),"real younger queue");
                }
                if(phase==SavedWorldStart.OrdinaryRegionFencePhase.WRITTEN&&fault){wrote[0]=true;throw new IOException("actual active mixed terrain body/header before force");}
            });
            try(var owner=OnlineEntityCheckpointLaneTest.open(save,lane,assets,pinned,true)){
                owner.stockGameRules().set("advance_weather",0);
                var schedule=owner.scheduledFunctions().orElseThrow();
                schedule.schedule("minecraft:baseline",9999,new SavedScheduledFunctions.Callback(SavedScheduledFunctions.Kind.FUNCTION,"minecraft:baseline"));
                owner.checkpointLocalWorld();owner.checkpointLocalWorld();
                var clockField=SavedWorldStart.class.getDeclaredField("stockClockSave");clockField.setAccessible(true);
                var clock=(SavedWorldStart.StockClockSave)clockField.get(save);int[] attempts={0};
                if(!fault)clock.observeLevelRetry(path->{if(path.endsWith("level.dat_old")&&++attempts[0]==1)throw new IOException("Resource temporarily unavailable");});
                var sim=OnlinePeriodicTerrainQueuesTest.simulation(owner);simBox[0]=sim;
                try(var lease=save.reservePlayer(VERIFIED)){
                    var prepared=lane.submit(lease::prepare).get();
                    var placement=prepared.begin(VERIFIED,()->17);
                    check(placement.tick()==PlayerPlacement.State.READY,"existing prepared stock placement");
                    var joined=placement.commit(()->481);var anchor=prepared.realmAnchor(VERIFIED,joined);
                    var vitals=new StockPlayVitals(joined.savedData());var firstClose=close(joined,anchor,8.5);
                    changeRegistered(owner.level(),"enter",anchor.entity(),firstClose.snapshot());
                    OnlineEntityCheckpointLaneTest.step(owner);
                    for(var at:List.of(A,B)){
                        check(sim.scheduleBlock(new ScheduledBlockTicks.Tick(stone,new BlockPos(at.x()*16+1,64,1),10000,-1,at.x())),"actual held stock queue");
                        oldTerrain.put(key("region",at),raw(world,key("region",at)));
                        oldEntities.put(key("entities",at),raw(world,key("entities",at)));
                    }
                    terrainOrder.addAll(OnlinePeriodicTerrainQueuesTest.registered(sim).stream().map(v->(BlockPos.ChunkPos)v)
                            .map(v->new ChunkPos(v.x(),v.z())).filter(List.of(A,B)::contains).toList());
                    check(terrainOrder.size()==2,"actual two queue owners");
                    expected.addAll(List.of(NBT,STATS,ADV));terrainOrder.forEach(at->expected.add(key("region",at)));
                    expected.addAll(List.of(key("entities",A),key("entities",B),LEVEL,CLOCKS,SCHEDULE,RULES));
                    schedule.schedule("minecraft:later",10020,new SavedScheduledFunctions.Callback(SavedScheduledFunctions.Kind.FUNCTION,"minecraft:later"));
                    oldLevel[0]=raw(world,LEVEL);bodyTick[0]=(int)owner.gameTime();owner.stockGameRules().set("random_tick_speed",1);
                    save.rescueTick(71);armed[0]=true;owner.bringAutosaveForward(1);
                    var first=lease.checkpointLiveStockSnapshot(VERIFIED,firstClose,new PlayerInventory<>(),0,vitals,null,null,stats(9).saveJson(),adv("2026-12-23 11:00:01 +0000"));
                    if(!fault){
                        var newer=close(joined,anchor,8.53125);changeRegistered(owner.level(),"moved",anchor.entity(),newer.snapshot());
                        TicketedStockWorld.MultiDimension actualWorld=null;
                        for(var field:owner.getClass().getDeclaredFields())if(field.getType()==TicketedStockWorld.MultiDimension.class){
                            field.setAccessible(true);actualWorld=(TicketedStockWorld.MultiDimension)field.get(owner);
                        }
                        check(actualWorld!=null,"actual online spatial owner");
                        try(var refused=save.beginOrdinaryMixedRoster(List.of(first),lane)){
                            check(refused!=null&&!actualWorld.ordinaryMixedMetadataIdle(refused),"older pose not the exact registered current roster");
                            check(actualWorld.captureOrdinaryMixedEntities(refused)==null&&actualWorld.captureOrdinaryMixedTerrain(refused)==null,"no spatial capture for stale roster");
                        }
                        check(primaryCalls[0]==0&&Arrays.equals(oldPlayer,raw(world,NBT))&&Arrays.equals(oldStats,raw(world,STATS)),
                                "preappend roster refusal had no physical player publication");
                        first=lease.checkpointLiveStockSnapshot(VERIFIED,newer,new PlayerInventory<>(),0,vitals,null,null,stats(9).saveJson(),adv("2026-12-23 11:00:01 +0000"));
                    }
                    var selectedPlayer=first;
                    try{
                        var selected=owner.completedStockTick(6000,null,()->List.of(selectedPlayer));
                        check(selected.due()&&selected.playersSaved()&&!fault&&frame.size()==expected.size()&&younger[0],"actual active online combined generation must select");
                    }catch(SavedWorldStart.SaveWriteUncertain fenced){
                        if(!fault)throw fenced;check(fenced.part()==SavedWorldStart.SaveWriteUncertain.Part.TERRAIN&&wrote[0]&&!frame.isEmpty(),"typed spatial uncertainty with durable player");throw fenced;
                    }
                    exact(world,frame,false);
                    check(clock.hasPendingLevel()&&save.ordinaryOwedFamilies().size()==1&&Arrays.equals(raw(world,LEVEL),oldLevel[0]),
                            "independent typed level debt after player/spatial/schedule acceptance");
                    check(Arrays.equals(raw(world,CLOCKS),frame.get(CLOCKS))&&Arrays.equals(raw(world,RULES),frame.get(RULES)),"physical clock/rule sibling receipt");
                    Thread.sleep(1100);owner.completedTick(6000);lane.submit(()->{}).get(10,TimeUnit.SECONDS);owner.completedTick(6000);
                    check(!clock.hasPendingLevel()&&save.ordinaryOwedFamilies().isEmpty(),"exact older level retry");
                    exact(world,frame,true);check(Arrays.equals(neighbor,raw(world,key("entities",OTHER)))&&Arrays.equals(neighborTerrain,raw(world,key("region",OTHER))),"unchecked neighbors unchanged");
                    var secondClose=close(joined,anchor,8.625);changeRegistered(owner.level(),"moved",anchor.entity(),secondClose.snapshot());
                    OnlineEntityCheckpointLaneTest.step(owner);save.rescueTick(72);owner.bringAutosaveForward(1);
                    var second=lease.checkpointLiveStockSnapshot(VERIFIED,secondClose,new PlayerInventory<>(),0,vitals,null,null,stats(9).saveJson(),adv("2026-12-23 11:00:01 +0000"));
                    var actual=owner.completedStockTick(6000,null,()->List.of(second));check(actual.due()&&actual.playersSaved(),"younger actual combined generation");
                    var later=new ArrayList<String>();later.add(NBT);terrainOrder.forEach(at->later.add(key("region",at)));later.addAll(List.of(key("entities",A),key("entities",B),LEVEL,CLOCKS));
                    latest.putAll(frame);latest.putAll(journal(logs,72,later,owner.gameTime()));
                    check(Arrays.equals(Files.readAllBytes(world.resolve(NBT+"_old")),frame.get(NBT)),"younger previous player exact");
                    exact(world,latest,true);
                    var queues=SavedChunkTicks.stockOwner().read(A,ChunkNbtDocument.read(OnlinePeriodicTerrainQueuesTest.raw(world,A)).tag());
                    check(queues.blocks().size()==2,"younger live queue preserved");
                    changeRegistered(owner.level(),"leave",anchor.entity(),null);lease.closeAfterPlayShutdown();
                }
            }
        }catch(IOException failed){if(!fault||!wrote[0]||frame.isEmpty())throw failed;}
        try(var cold=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
            exact(world,fault?frame:latest,fault);
            check(Arrays.equals(neighbor,raw(world,key("entities",OTHER)))&&Arrays.equals(neighborTerrain,raw(world,key("region",OTHER))),"cold unchecked neighbors unchanged");
        }
        System.out.println("actual registered ordinary roster + mixed queue terrain + entities: "+(fault?"common frame, actual terrain uncertainty and cold":"two exact newer cuts, younger queue and cold"));
    }
    private static final String ALPHA="data/alpha/command_storage.dat",BETA="data/beta/command_storage.dat",GAMMA="data/gamma/command_storage.dat";
    private enum EpochEnding { HEALTHY, DEBT, FENCED }
    private static CompoundTag noise(int seed,int size){
        var bytes=new byte[size];new Random(seed).nextBytes(bytes);return new CompoundTag(Map.of("payload",new ByteArrayTag(bytes)));
    }
    private static RescueJournalFrames.Read readLog(Path path)throws IOException{
        var parsed=RescueJournalFrames.read(Files.readAllBytes(path));
        check(parsed.header()!=null&&parsed.problem()==null&&parsed.torn()==0,"complete exact epoch journal");return parsed;
    }
    private static void take(Map<String,RescueJournalFrames.Record> rows,RescueJournalFrames.Read log){
        for(var batch:log.batches())for(var row:batch.records())rows.put(row.key(),row);
    }
    private static void sameRows(Map<String,RescueJournalFrames.Record> want,Map<String,RescueJournalFrames.Record> actual){
        check(new ArrayList<>(want.keySet()).equals(new ArrayList<>(actual.keySet())),"native retained latest key order "+actual.keySet()+" expected "+want.keySet());
        for(var key:want.keySet()){
            var a=want.get(key);var b=actual.get(key);
            check(a.kind()==b.kind()&&a.tick()==b.tick()&&Arrays.equals(a.payload(),b.payload()),"exact retained epoch row "+key);
        }
    }
    /** Real >8MiB active roster cut. The old named frame and an unnamed
     * successor coexist while actual physical player/terrain/entity/global
     * owners are still outstanding. Younger owned command rows really
     * append during the physical terrain handoff. */
    private static void testEpoch(Path folder,Path assets,EpochEnding ending)throws Exception{
        Path world=folder.resolve("world"),logs=Files.createDirectories(folder.resolve("logs"));
        OnlineEntityCheckpointLaneTest.fixture(world,assets);player(world);
        var pinned=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var earlier=logs.resolve("journal-1.bin");var unnamed=logs.resolve("journal-3.bin");var named=logs.resolve("journal-5.bin");
        var oldPlayer=raw(world,NBT);var oldLevel=new byte[1][];var oldSchedule=new byte[1][];
        var expected=new ArrayList<String>();var selected=new LinkedHashMap<String,byte[]>();var later=new LinkedHashMap<String,byte[]>();
        var union=new LinkedHashMap<String,RescueJournalFrames.Record>();var oldSha=new byte[1][];var oldLength=new long[1];
        var terrainOrder=new ArrayList<ChunkPos>();
        var neighbor=raw(world,key("entities",OTHER));var storeBox=new SavedWorldStart.StockCommandStorage[1];
        var simBox=new TicketedStockSimulation[1];int[] bodyTick={0},primary={0},scheduleAttempts={0},levelAttempts={0};
        boolean[] armed={false},younger={false},wrote={false};
        int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
        try(var save=SavedWorldStart.openWithRescueJournal(world,logs,"world",24L<<20);var lane=Executors.newSingleThreadExecutor()){
            check(save.coalesceJournaledOrdinaryRegionSync(),"existing named stock policy");
            save.observeMixedPlayerPrimary(()->{
                if(!armed[0]||++primary[0]!=1)return;
                selected.putAll(journal(logs,71,expected,bodyTick[0]));
                var first=readLog(earlier);var waiting=readLog(unnamed);
                check(!first.header().levelHash().isEmpty()&&first.batches().getLast().tick()==71&&waiting.header().levelHash().isEmpty()&&waiting.batches().isEmpty()&&
                        !Files.exists(named),"journal sync, then unnamed successor before physical selected files");
                check(Arrays.equals(raw(world,NBT),selected.get(NBT))&&Arrays.equals(Files.readAllBytes(world.resolve(NBT+"_old")),oldPlayer)&&
                        Arrays.equals(raw(world,LEVEL),oldLevel[0]),"physical original player pair while held level is old");
                oldSha[0]=SavedWorldWritePlan.digest(Files.readAllBytes(earlier)).getBytes(java.nio.charset.StandardCharsets.US_ASCII);
                oldLength[0]=Files.size(earlier);check(!save.checkpointDrainedRescue(),"held selected epoch cannot prune");
            });
            save.observeOrdinaryRegionFence((phase,file)->{
                if(!armed[0])return;
                if(phase==SavedWorldStart.OrdinaryRegionFencePhase.JOURNALED&&!younger[0]){
                    younger[0]=true;
                    check(Files.exists(unnamed)&&!Files.exists(named),"physical terrain follows earlier common frame");
                    save.rescueTick(72);
                    storeBox[0].write("alpha","state",noise(91,8000)); // younger replaces an old key
                    storeBox[0].write("gamma","state",noise(92,4000)); // younger independent key
                    check(simBox[0].scheduleBlock(new ScheduledBlockTicks.Tick(stone,new BlockPos(1,64,2),10030,1,80)),"actual younger queue remains unhanded");
                    check(Files.size(earlier)==oldLength[0]&&Arrays.equals(oldSha[0],SavedWorldWritePlan.digest(Files.readAllBytes(earlier)).getBytes(java.nio.charset.StandardCharsets.US_ASCII)),
                            "earlier named extent unchanged while physical files are outstanding");
                    var waiting=readLog(unnamed);
                    check(waiting.header().levelHash().isEmpty()&&waiting.batches().size()==2&&waiting.batches().stream().allMatch(batch->batch.tick()==72),"actual later records in unnamed writer");
                    take(union,readLog(earlier));take(union,waiting);
                    check(union.get(ALPHA).tick()==72&&union.get(BETA).tick()==30&&union.get(GAMMA).tick()==72,"exact older/later retained sources");
                }
                if(ending==EpochEnding.FENCED&&phase==SavedWorldStart.OrdinaryRegionFencePhase.WRITTEN){
                    wrote[0]=true;throw new IOException("actual large epoch terrain body/header before force");
                }
            });
            try(var owner=OnlineEntityCheckpointLaneTest.open(save,lane,assets,pinned,true)){
                owner.stockGameRules().set("advance_weather",0);
                var schedule=owner.scheduledFunctions().orElseThrow();
                schedule.schedule("minecraft:baseline",9999,new SavedScheduledFunctions.Callback(SavedScheduledFunctions.Kind.FUNCTION,"minecraft:baseline"));
                owner.checkpointLocalWorld();owner.checkpointLocalWorld();
                var clockField=SavedWorldStart.class.getDeclaredField("stockClockSave");clockField.setAccessible(true);
                var clock=(SavedWorldStart.StockClockSave)clockField.get(save);
                var sf=SavedWorldStart.class.getDeclaredField("ordinaryScheduleOwner");sf.setAccessible(true);
                var scheduleSave=(SavedWorldStart.StockFunctionSchedule)sf.get(save);
                if(ending==EpochEnding.DEBT)clock.observeLevelRetry(path->{if(path.endsWith("level.dat_old")&&++levelAttempts[0]==1)throw new IOException("Resource temporarily unavailable");});
                scheduleSave.observeReissue((attempt,temp,target,raw)->{
                    if(!armed[0])return;
                    int count=++scheduleAttempts[0];
                    if(count==1||ending==EpochEnding.DEBT&&count==2){
                        check(Files.exists(earlier)&&Files.exists(unnamed)&&!Files.exists(named)&&Arrays.equals(raw,selected.get(SCHEDULE)),
                                "last actual ancillary writer must not see a prematurely released named base");
                        check(Arrays.equals(raw(world,NBT),selected.get(NBT))&&Arrays.equals(raw(world,key("entities",A)),selected.get(key("entities",A)))&&
                                Arrays.equals(raw(world,LEVEL),ending==EpochEnding.DEBT?oldLevel[0]:selected.get(LEVEL)),"physical sibling receipts precede epoch release");
                    }
                    if(ending==EpochEnding.DEBT&&count<=2)throw new IOException("Resource temporarily unavailable");
                });
                var storage=save.stockCommandStorage(world);storeBox[0]=storage;
                save.rescueTick(30);storage.write("beta","state",noise(2,4096));
                for(int i=1;i<=14&&Files.size(earlier)<=8L<<20;i++){
                    save.rescueTick(30+i);storage.write("alpha","state",noise(i,900_000));
                }
                check(Files.size(earlier)>8L<<20&&Files.size(earlier)<24L<<20,"real >8MiB physical command history");
                var sim=OnlinePeriodicTerrainQueuesTest.simulation(owner);simBox[0]=sim;
                try(var lease=save.reservePlayer(VERIFIED)){
                    var prepared=lane.submit(lease::prepare).get();var placement=prepared.begin(VERIFIED,()->17);
                    check(placement.tick()==PlayerPlacement.State.READY,"actual current stock placement");
                    var joined=placement.commit(()->481);var anchor=prepared.realmAnchor(VERIFIED,joined);
                    var vitals=new StockPlayVitals(joined.savedData());var firstClose=close(joined,anchor,8.5);
                    changeRegistered(owner.level(),"enter",anchor.entity(),firstClose.snapshot());
                    OnlineEntityCheckpointLaneTest.step(owner);
                    for(var at:List.of(A,B))check(sim.scheduleBlock(new ScheduledBlockTicks.Tick(stone,new BlockPos(at.x()*16+1,64,1),10000,-1,at.x())),"actual held epoch queue");
                    terrainOrder.addAll(OnlinePeriodicTerrainQueuesTest.registered(sim).stream().map(v->(BlockPos.ChunkPos)v)
                            .map(v->new ChunkPos(v.x(),v.z())).filter(List.of(A,B)::contains).toList());
                    expected.addAll(List.of(NBT,STATS,ADV));terrainOrder.forEach(at->expected.add(key("region",at)));
                    expected.addAll(List.of(key("entities",A),key("entities",B),LEVEL,CLOCKS,SCHEDULE,RULES));
                    schedule.schedule("minecraft:later",10020,new SavedScheduledFunctions.Callback(SavedScheduledFunctions.Kind.FUNCTION,"minecraft:later"));
                    oldLevel[0]=raw(world,LEVEL);oldSchedule[0]=raw(world,SCHEDULE);bodyTick[0]=(int)owner.gameTime();
                    owner.stockGameRules().set("random_tick_speed",1);
                    save.rescueTick(71);armed[0]=true;owner.bringAutosaveForward(1);
                    var first=lease.checkpointLiveStockSnapshot(VERIFIED,firstClose,new PlayerInventory<>(),0,vitals,null,null,stats(9).saveJson(),adv("2026-12-23 11:00:01 +0000"));
                    try{
                        var result=owner.completedStockTick(6000,null,()->List.of(first));
                        check(ending!=EpochEnding.FENCED&&result.due()&&result.playersSaved()&&younger[0],"actual large combined epoch selected");
                    }catch(SavedWorldStart.SaveWriteUncertain fenced){
                        if(ending!=EpochEnding.FENCED)throw fenced;
                        check(fenced.part()==SavedWorldStart.SaveWriteUncertain.Part.TERRAIN&&wrote[0]&&younger[0]&&
                                Files.exists(earlier)&&Files.exists(unnamed)&&!Files.exists(named),"uncertain physical owner cannot release held epoch");
                        throw fenced;
                    }
                    check(!Files.exists(earlier)&&!Files.exists(unnamed)&&Files.isRegularFile(named),"named epoch only after actual independent receipts");
                    var retained=new LinkedHashMap<String,RescueJournalFrames.Record>();var released=readLog(named);take(retained,released);
                    var wanted=new LinkedHashMap<>(union);
                    if(ending==EpochEnding.HEALTHY)
                        for(var key:selected.keySet())if(!key.endsWith(".chunk"))wanted.remove(key);
                    sameRows(wanted,retained);
                    check(released.header().levelHash().equals(SavedWorldWritePlan.digest(raw(world,LEVEL))),"named successor actual level identity");
                    for(var key:List.of(ALPHA,BETA,GAMMA))check(Arrays.equals(raw(world,key),wanted.get(key).payload()),"later exact owned command file");
                    if(ending==EpochEnding.DEBT){
                        check(clock.hasPendingLevel()&&save.ordinaryOwedFamilies().size()==2&&
                                Arrays.equals(raw(world,LEVEL),oldLevel[0])&&Arrays.equals(raw(world,SCHEDULE),oldSchedule[0]),"independent exact level and schedule debts, no forgotten records");
                        Thread.sleep(1100);owner.completedTick(6000);lane.submit(()->{}).get(10,TimeUnit.SECONDS);owner.completedTick(6000);
                        check(!clock.hasPendingLevel()&&save.ordinaryOwedFamilies().isEmpty(),"named debts retry independently");
                    }else check(!clock.hasPendingLevel()&&save.ordinaryOwedFamilies().isEmpty(),"healthy released epoch has no debt");
                    exact(world,selected,true);
                    var nextClose=close(joined,anchor,8.625);changeRegistered(owner.level(),"moved",anchor.entity(),nextClose.snapshot());
                    OnlineEntityCheckpointLaneTest.step(owner);save.rescueTick(73);owner.bringAutosaveForward(1);
                    var next=lease.checkpointLiveStockSnapshot(VERIFIED,nextClose,new PlayerInventory<>(),0,vitals,null,null,stats(9).saveJson(),adv("2026-12-23 11:00:01 +0000"));
                    var result=owner.completedStockTick(6000,null,()->List.of(next));check(result.due()&&result.playersSaved(),"next actual generation after named epoch");
                    var nextKeys=new ArrayList<String>();nextKeys.add(NBT);terrainOrder.forEach(at->nextKeys.add(key("region",at)));
                    nextKeys.addAll(List.of(key("entities",A),key("entities",B),LEVEL,CLOCKS));
                    later.putAll(selected);later.putAll(journal(logs,73,nextKeys,owner.gameTime()));
                    check(Arrays.equals(Files.readAllBytes(world.resolve(NBT+"_old")),selected.get(NBT)),"younger player exact earlier primary");
                    exact(world,later,true);
                    var queues=SavedChunkTicks.stockOwner().read(A,ChunkNbtDocument.read(OnlinePeriodicTerrainQueuesTest.raw(world,A)).tag());
                    check(queues.blocks().size()==2,"younger queue survived older physical epoch");
                    changeRegistered(owner.level(),"leave",anchor.entity(),null);lease.closeAfterPlayShutdown();
                }
            }
        }catch(IOException failure){if(ending!=EpochEnding.FENCED||!wrote[0]||selected.isEmpty()||union.isEmpty())throw failure;}
        try(var cold=SavedWorldStart.openWithRescueJournal(world,logs,"world",24L<<20)){
            exact(world,ending==EpochEnding.FENCED?selected:later,ending==EpochEnding.FENCED);
            for(var key:List.of(ALPHA,BETA,GAMMA))check(Arrays.equals(raw(world,key),union.get(key).payload()),"cold exact younger/unselected journal row");
            check(Arrays.equals(neighbor,raw(world,key("entities",OTHER))),"unselected entity source untouched");
        }
        System.out.println("actual >8MiB active mixed epoch: "+ending+" / ordered later rows, exact named retention and cold");
    }
    public static void main(String[] args)throws Exception{
        var given=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(given==null){calcite.test.StandaloneSkip.missing("stock assets");return;}
        var root=Files.createTempDirectory("stock-roster-mixed");
        try{
            if(args.length==1&&args[0].equals("--epoch")){
                for(var ending:EpochEnding.values())testEpoch(root.resolve(ending.name()),Path.of(given),ending);
            }else{test(root.resolve("healthy"),Path.of(given),false);test(root.resolve("fault"),Path.of(given),true);}
        }
        finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
