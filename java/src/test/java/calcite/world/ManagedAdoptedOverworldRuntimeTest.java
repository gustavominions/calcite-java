package calcite.world;

import calcite.runtime.*;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Explicitly authored existing current Overworld save: the actual stock
 * configured flat generator supplies complete FULL terrain/light and naturally
 * no postprocessing. This models a previously built flat area of a managed
 * normal-noise world; it is not a claim about fresh normal-noise generation or
 * its unresolved marks. The physical source declares saved future block/fluid
 * queues and a saved passive cow, and adoption never regenerates it. */
public final class ManagedAdoptedOverworldRuntimeTest {
    private static final ChunkPos AT=new ChunkPos(2,2);
    private static final String NAME="local:adopted",TYPE="minecraft:overworld";
    private static final long SEED=0;
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-64,384);
    private static final SavedChunkTicks CODEC=SavedChunkTicks.stockOwner();
    private static final CompoundTag DESC=new CompoundTag(Map.of("seed",new LongTag(SEED),"dimension_type",new StringTag(TYPE),"generator",new StringTag(TYPE)));
    private static final IntArrayTag COW=new IntArrayTag(new int[]{2,4,6,8});
    private static final Set<ChunkPos> HALO=new LinkedHashSet<>();
    static{for(int z=0;z<=4;z++)for(int x=0;x<=4;x++)HALO.add(new ChunkPos(x,z));}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static Path folder(Path root){return root.resolve("dimensions/local/adopted");}
    private static Path clock(Path root){return folder(root).resolve("data/minecraft/world_border.dat");}
    private static ItemEntityAnvil entities(Path root){return new ItemEntityAnvil(folder(root).resolve("entities"));}
    private static ListTag vector(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag cow(){return new CompoundTag(Map.of("id",new StringTag("minecraft:cow"),"UUID",COW,"Pos",vector(40,200,40),"Motion",vector(0,0,0),"Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))),"Invulnerable",new ByteTag((byte)1),"Health",new FloatTag(10),"Age",new IntTag(0)));}
    private static SavedWorldClocks clocks(){return SavedWorldClocks.load(Optional.of(new CompoundTag(Map.of(TYPE,new CompoundTag(Map.of("total_ticks",new LongTag(600),"rate",new FloatTag(1.5f)))))));}
    private static void existingFixture(Path dir,Path assets)throws Exception{
        Files.createDirectories(dir);
        var generation=StockWorldGeneration.open(StockWorldInitializer.settings(SEED,true,false),TYPE,
                SurfaceAssets.open(assets.resolve("surface.json.gz")),CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),null);
        int grass=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:grass_block"));
        int dirt=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:dirt"));
        try(var file=AnvilRegionFile.open(dir,0,0,true)){
            for(var at:HALO){
                var cohort=generation.begin(at);while(cohort.advance()){}
                var actual=FreshStockLighting.finishStorage(at,cohort.take().orElseThrow(),true,SavedChunkTicks.WORLDGEN,0,GeneratedBlockRegistry.stock());
                var doc=actual.document();check(actual.entities().isEmpty()&&actual.pois().isEmpty()&&!SavedPostProcessing.hasMarks(doc)&&!SavedPendingBlockEntity.waiting(doc),"actual configured flat source not settled");
                check(!(doc.tag().children().get("block_entities") instanceof ListTag be)||be.elements().isEmpty(),"flat source has block entity");
                // Author valid saved future work in this existing source.
                // Native queues can retain stale fluid entries after removal;
                // the body cut never reaches their due time or invents a tick.
                var queues=at.equals(AT)?new SavedChunkTicks.Queues(List.of(
                        new Saved(grass,new calcite.game.BlockPos(40,-61,40),9,0),new Saved(dirt,new calcite.game.BlockPos(41,-62,40),9,1)),
                        List.of(new Saved(1,new calcite.game.BlockPos(40,-60,40),9,0),new Saved(2,new calcite.game.BlockPos(41,-60,41),9,1))):new SavedChunkTicks.Queues(List.of(),List.of());
                var fields=new LinkedHashMap<>(doc.tag().children());fields.putAll(CODEC.pack(100,queues).children());
                doc=doc.withTag(new CompoundTag(fields));file.writePreflightCompressed(at,AnvilCompression.DEFLATE.compress(doc.bytes()),AnvilCompression.DEFLATE,1);
            }
            file.force();
        }
        check(ManagedRuntimeLease.physicalRows(dir,AT,HALO).keySet().equals(HALO),"fixture real FULL halo missing");
    }
    private static TicketedStockWorld.MultiDimension world(SavedWorldStart save,Path assets)throws IOException{
        var generation=save.stockGeneration(TYPE,SurfaceAssets.open(assets.resolve("surface.json.gz")),CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),null);
        return new TicketedStockWorld.MultiDimension(save,List.of(new TicketedStockWorld.Spec(generation,SavedChunkTicks.stockOwner(),unused->TicketedStockWorld.MultiDimension.headlessHooks(),2,2,1,1,()->false,time->{})));
    }
    private static void await(TicketedStockWorld.MultiDimension world,TicketedStockWorld.MultiDimension.ManagedHeadless handle)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(120);while(!handle.ready()){check(System.nanoTime()-deadline<0,"adopted actual held FULL timeout");world.tick();Thread.sleep(2);}
    }
    private static byte[] raw(Path root,ChunkPos at)throws Exception{
        try(var file=AnvilRegionFile.openReadOnly(folder(root).resolve("region"),0,0)){return file.read(at).orElseThrow();}
    }
    private static void setup(Path root,Path assets,Path fixture)throws Exception{
        StockWorldInitializer.createFlat(root,assets,77);
        var rules=new StockGameRules(new CompoundTag(Map.of()),false);rules.set("random_tick_speed",0);rules.set("advance_weather",0);rules.set("mob_griefing",0);rules.set("mob_drops",0);
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(root.resolve("data/minecraft/game_rules.dat")),rules.snapshot().pack(),unused->{});
        try(var save=SavedWorldStart.open(root)){save.createManagedRealm("local",NAME,DESC,assets);}
        Files.copy(fixture.resolve("r.0.0.mca"),folder(root).resolve("region/r.0.0.mca"));
        entities(root).initializeIfAbsent(AT,List.of(cow()),1,()->{});
        var fields=new LinkedHashMap<>(PreparedWorldBorder.pack(PreparedWorldBorder.Settings.defaults()).children());
        fields.put("calcite:world_settings",new CompoundTag(Map.of("clocks",clocks().pack(),"spawning",new ByteTag((byte)0),"difficulty",new ByteTag((byte)1))));
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(clock(root)),new CompoundTag(fields),unused->{});
    }
    private static void state(Path root,int elapsed)throws Exception{
        var doc=ChunkNbtDocument.read(raw(root,AT));var q=CODEC.read(AT,doc.tag());
        check(!q.blocks().isEmpty(),"actual future native block queue lost");
        for(var tick:q.blocks())check(tick.delay()==9-elapsed,"actual elapsed block delay differs: "+tick.delay());
        for(var tick:q.fluids())check(tick.delay()==9-elapsed,"actual elapsed fluid delay differs");
        check(doc.tag().children().get("LastUpdate").equals(new LongTag(100+elapsed)),"actual adopted saved age differs");
        var rs=entities(root).read(AT).entities();check(rs.size()==1&&COW.equals(rs.getFirst().children().get("UUID")),"actual adopted cow lost");
        double y=((DoubleTag)((ListTag)rs.getFirst().children().get("Pos")).elements().get(1)).value();
        check(elapsed==0?y==200:y<200,"actual adopted cow did not move");
        var wanted=clocks();for(int i=0;i<elapsed;i++)wanted=wanted.tick(true,true);
        check(ManagedResidentBank.local(Files.readAllBytes(clock(root))).clocks().clocks().equals(wanted.clocks()),"actual local clock differs");
    }
    private static long little(byte[] bytes){var b=java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN);return bytes.length==4?b.getInt():b.getLong();}
    private static void localTimeCuts(Path root,Path assets,Path fixture,Path journal)throws Exception{
        setup(root,assets,fixture);
        var begin=ManagedResidentBank.local(Files.readAllBytes(clock(root)));
        var init=begin.clocks().withTime(TYPE,600,false).pack();
        var entries=new LinkedHashMap<>(init.children());var main=new LinkedHashMap<>(((CompoundTag)entries.get(TYPE)).children());
        main.put("partial_tick",new FloatTag(.25f));entries.put(TYPE,new CompoundTag(main));
        var initial=SavedWorldClocks.load(Optional.of(new CompoundTag(entries)));
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(clock(root)),begin.with(initial),unused->{});
        var oldClock=Files.readAllBytes(clock(root));var oldTerrain=raw(root,AT);
        var rootRules=Files.readAllBytes(root.resolve("data/minecraft/game_rules.dat"));
        try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var h=world.openManaged(lease)){
            await(world,h);var shared=world.clocks();var a=h.localState();
            check(a.seed()==0&&a.clock().totalTicks()==600&&a.clock().partialTick()==.25f&&a.clock().rate()==1.5f,"unexpected own clock");
            check(a.state().difficulty()==1&&!a.state().spawning()&&a.state().timeRunning()&&a.state().weather()==0&&
                    a.state().pvp()==(a.rules().values().get("pvp")!=0)&&a.rules().values().get("random_tick_speed")==0,"adopted state source differs");
            h.setLocalTime(9000);h.setLocalTime(600);
            check(h.drainLocalNotices().isEmpty()&&h.localState().clock().partialTick()==0,"typed round trip or fraction reset differs");
            h.setLocalTime(23999);h.setLocalTime(12000);
            var events=h.drainLocalNotices();check(events.size()==1&&events.getFirst().name().equals("world_state_change"),"missing coalesced own TIME");
            var f=events.getFirst().fields();
            check(new String(f.get("world"),java.nio.charset.StandardCharsets.UTF_8).equals(NAME)&&little(f.get("what"))==0&&little(f.get("cause"))==0&&
                    little(f.get("before"))==600&&little(f.get("after"))==12000,"incorrect local notice");
            h.residentTick();h.residentTick();
            check(h.query("time query time").result().orElseThrow()==12003&&h.drainLocalNotices().isEmpty(),"passage generated notice or lost rate");
            h.setLocalTime(1000);h.residentTick();h.residentTick();
            check(h.localState().clock().totalTicks()==1003&&shared.equals(world.clocks()),"backward local write leaked into root");
            try{h.setLocalTime(-1);throw new AssertionError("negative local set");}catch(IOException expected){}
            lease.residentWitness(()->{throw new IOException("controlled local time cut");});
        }catch(IOException cut){check(cut.toString().contains("controlled local time cut")||cut.toString().contains("retained"),cut.toString());}
        check(Arrays.equals(oldClock,Files.readAllBytes(clock(root)))&&Arrays.equals(oldTerrain,raw(root,AT)),"physical images changed before durable recovery");
        int batches=0;for(var image:OfflineWorldRecovery.journals(journal).values())for(var batch:RescueJournalFrames.read(image).batches()){
            var keys=batch.records().stream().map(RescueJournalFrames.Record::key).toList();
            if(keys.stream().anyMatch(k->k.endsWith("world_border.dat"))){
                batches++;check(keys.stream().anyMatch(k->k.endsWith("entities/c.2.2.chunk"))&&keys.stream().anyMatch(k->k.endsWith("region/c.2.2.chunk")),"incomplete adopted composite cut");
            }
        }
        check(batches==1,"missing composite clock publication");
        try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var h=world.openManaged(lease)){
            await(world,h);var recovered=h.localState().clock();
            check(recovered.totalTicks()==1003&&recovered.partialTick()==0&&recovered.rate()==1.5f&&h.drainLocalNotices().isEmpty(),"wrong cold bank or replayed notice");
            var bank=ManagedResidentBank.local(Files.readAllBytes(clock(root)));
            check(bank.stable().equals(begin.stable())&&bank.clocks().clocks().get(1).totalTicks()==4,"unrelated local settings/other clock changed");
            var doc=ChunkNbtDocument.read(raw(root,AT));var q=CODEC.read(AT,doc.tag());
            check(doc.tag().children().get("LastUpdate").equals(new LongTag(104))&&!q.blocks().isEmpty()&&q.blocks().getFirst().delay()==5&&
                    !q.fluids().isEmpty()&&q.fluids().getFirst().delay()==5&&COW.equals(entities(root).read(AT).entities().getFirst().children().get("UUID")),
                    "physical cold terrain/queue/roster differs");
            h.residentTick();
        }
        var cli=new String[]{"--run-managed-world",root.toString(),NAME,TYPE,TYPE,"0",assets.toString(),"2","2",journal.toString(),"1","ordinary=0:0","set-time=42","query=time,state"};
        check(ManagedLocalRuntime.cli(cli)==0,"managed local CLI failed");
        var end=ManagedResidentBank.local(Files.readAllBytes(clock(root)));
        check(end.clocks().clocks().getFirst().totalTicks()==43&&end.clocks().clocks().getFirst().partialTick()==.5f&&
                end.clocks().clocks().get(1).totalTicks()==6,"real CLI / cold clock mismatch");
        try(var save=SavedWorldStart.open(root)){check(save.commandSeed()==77&&save.metadata().time()==0&&
                Arrays.equals(rootRules,Files.readAllBytes(root.resolve("data/minecraft/game_rules.dat"))),"root state changed");}
        System.out.println("adopted local set-time: six turns; coalesced and cancelled TIME notices; backward write, compound journal recovery, other clock and physical queues; local CLI exact");
    }
    private static void localOverrideCuts(Path root,Path assets,Path fixture,Path journal,boolean moving)throws Exception{
        setup(root,assets,fixture);
        var begin=ManagedResidentBank.local(Files.readAllBytes(clock(root)));
        var fields=new LinkedHashMap<>(begin.data().children());
        if(moving){
            var border=new PreparedWorldBorder(PreparedWorldBorder.Settings.defaults(),29_999_984);
            border.setSize(1000,0);border.setSize(2000,12);fields.putAll(border.pack().children());
        }
        var initial=new ManagedResidentBank.LocalClock(new CompoundTag(fields),begin.clocks()).withSettings(Map.of(
                "weather",new CompoundTag(Map.of("opaque",new IntTag(321),"clear_weather_time",new IntTag(35),"rain_time",new IntTag(0),
                    "thunder_time",new IntTag(0),"raining",new ByteTag((byte)0),"thundering",new ByteTag((byte)0)))));
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(clock(root)),initial.data(),unused->{});
        var beforeClock=Files.readAllBytes(clock(root));var beforeTerrain=raw(root,AT);
        byte[] rootRules=Files.readAllBytes(root.resolve("data/minecraft/game_rules.dat"));
        // Establish the genuine receipt and committed physical ledger. Then
        // emulate a pre-v2 receipt using the exact former native basis, not
        // a newly chosen owner or a relaxation of its existing hash.
        try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var h=world.openManaged(lease)){await(world,h);}
        Path receipt=ManagedRuntimeLease.receiptPath(root,NAME);
        var v2=Files.readString(receipt);
        String label=moving?"local-moving-border ":"local-clock ";
        String v1=v2.replace("saved overworld v2","saved overworld v1")
                .replace(label+ManagedResidentBank.digest(initial.adoptionBasis(moving)),label+ManagedResidentBank.digest(moving?initial.stableBorder():initial.stable()));
        check(!v1.equals(v2),"legacy identity test not constructed");Files.writeString(receipt,v1);
        try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var h=world.openManaged(lease)){
            await(world,h);check(Files.readString(receipt).equals(v2),"verified v1 identity did not migrate");
            var a=h.localState();check(a.state().pvp()&&a.state().difficulty()==1&&!a.state().spawning()&&a.weather().clearTime()==35,"actual initial overrides differ");
            h.setLocalPvp(false);h.setLocalPvp(true);h.setLocalDifficulty(calcite.wire.PlayJoinPackets.Difficulty.HARD);h.setLocalDifficulty(calcite.wire.PlayJoinPackets.Difficulty.EASY);
            check(h.drainLocalNotices().isEmpty(),"local state round trip emitted");
            // A canonical but external change of a permitted field must not
            // be mistaken for the private runtime's own accepted transition.
            WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(clock(root)),initial.withSettings(Map.of("pvp",new ByteTag((byte)0))).data(),unused->{});
            try{h.setLocalPvp(false);throw new AssertionError("external current clock source accepted");}catch(IOException expected){}
            Files.write(clock(root),beforeClock);
            check(h.localState().state().pvp(),"stale rejected write mutated live state");
            h.setLocalPvp(false);h.setLocalDifficulty(calcite.wire.PlayJoinPackets.Difficulty.NORMAL);h.setLocalDifficulty(calcite.wire.PlayJoinPackets.Difficulty.HARD);
            h.setLocalSpawning(false);h.setLocalWeather(StockWeatherCommands.Kind.CLEAR,60);h.setLocalWeather(StockWeatherCommands.Kind.CLEAR,120);
            var events=h.drainLocalNotices();check(events.size()==2,"unexpected scoped local state notice count");
            var pvp=events.get(0).fields();var difficulty=events.get(1).fields();
            check(little(pvp.get("what"))==3&&little(pvp.get("before"))==1&&little(pvp.get("after"))==0&&little(pvp.get("cause"))==0&&
                    little(difficulty.get("what"))==2&&little(difficulty.get("before"))==1&&little(difficulty.get("after"))==3,"native typed changes differ");
            try{h.setLocalSpawning(true);throw new AssertionError("unsupported positive spawning");}catch(IOException expected){}
            try{h.setLocalWeather(StockWeatherCommands.Kind.RAIN,80);throw new AssertionError("unsupported rain");}catch(IOException expected){}
            try{h.setLocalWeather(StockWeatherCommands.Kind.THUNDER,80);throw new AssertionError("unsupported thunder");}catch(IOException expected){}
            h.residentTick();h.residentTick();h.residentTick();
            check(h.localState().weather().clearTime()==120&&h.drainLocalNotices().isEmpty(),"frozen weather timer did not stay exact");
            lease.residentWitness(()->{throw new IOException("controlled overrides cut");});
        }catch(IOException cut){check(cut.toString().contains("controlled overrides cut")||cut.toString().contains("retained"),cut.toString());}
        check(Arrays.equals(beforeClock,Files.readAllBytes(clock(root)))&&Arrays.equals(beforeTerrain,raw(root,AT)),"premature physical override publication");
        try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var h=world.openManaged(lease)){
            await(world,h);var recovered=h.localState();
            check(!recovered.state().pvp()&&recovered.state().difficulty()==3&&!recovered.state().spawning()&&recovered.weather().clearTime()==120&&
                    recovered.weather().rainTime()==0&&recovered.weather().thunderTime()==0&&h.drainLocalNotices().isEmpty(),"wrong cold overrides or replayed notice");
            var physical=ManagedResidentBank.local(Files.readAllBytes(clock(root)));
            check(physical.adoptionBasis(moving).equals(initial.adoptionBasis(moving)),"unrelated local fields changed");
            var want=initial.border();for(int i=0;i<3;i++)want.tick();
            check(physical.motionEquals(want)&&physical.clocks().clocks().equals(initial.clocks().tick(true,true).tick(true,true).tick(true,true).clocks()),"actual border/clock cold cut differs");
            var doc=ChunkNbtDocument.read(raw(root,AT));check(doc.tag().children().get("LastUpdate").equals(new LongTag(103))&&
                    CODEC.read(AT,doc.tag()).blocks().getFirst().delay()==6&&COW.equals(entities(root).read(AT).entities().getFirst().children().get("UUID")),"cold terrain and cow not in same cut");
        }
        String[] cli={"--run-managed-world",root.toString(),NAME,TYPE,TYPE,"0",assets.toString(),"2","2",journal.toString(),"1","ordinary=0:0","set-time=42","pvp=true","difficulty=normal","spawning=false","clear-weather=99","query=time,state"};
        check(ManagedLocalRuntime.cli(cli)==0,"local override CLI failed");
        var finalClock=ManagedResidentBank.local(Files.readAllBytes(clock(root)));
        check(finalClock.border().pvp(false)&&finalClock.border().difficulty(new calcite.wire.PlayJoinPackets.DifficultyChange(calcite.wire.PlayJoinPackets.Difficulty.EASY,false)).difficulty()==calcite.wire.PlayJoinPackets.Difficulty.NORMAL&&
                finalClock.weather().orElseThrow().clearTime()==99&&finalClock.clocks().clocks().getFirst().totalTicks()==43&&
                finalClock.clocks().clocks().getFirst().partialTick()==.5f&&finalClock.adoptionBasis(moving).equals(initial.adoptionBasis(moving)),"final physical typed override CLI differs");
        try(var save=SavedWorldStart.open(root)){check(save.commandSeed()==77&&save.metadata().time()==0&&Arrays.equals(rootRules,Files.readAllBytes(root.resolve("data/minecraft/game_rules.dat"))),"root settings changed");}
        // Neither the v2 basis nor a valid new tag is sufficient admission.
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(clock(root)),finalClock.withSettings(Map.of("pvp",new ByteTag((byte)0))).data(),unused->{});
        try(var save=SavedWorldStart.open(root);var ignored=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT))){
            throw new AssertionError("external canonical override bypassed v2 committed receipt");
        }catch(IOException refused){check(refused.getMessage().contains("physical source changed"),refused.toString());}
        System.out.println("adopted local overrides "+(moving?"moving":"static")+" border: verified v1 migration; local PvP/difficulty/disabled spawning/clear weather; native typed coalescing and CAS stale refusal; compound cold recovery and CLI exact");
    }
    private static void localBorderCuts(Path root,Path assets,Path fixture,Path journal)throws Exception{
        setup(root,assets,fixture);
        var initial=ManagedResidentBank.local(Files.readAllBytes(clock(root)));
        byte[] oldClock=Files.readAllBytes(clock(root)),oldTerrain=raw(root,AT);
        PreparedWorldBorder.Settings rootBorder;
        try(var save=SavedWorldStart.open(root)){rootBorder=save.liveBorder(TYPE).settings();}
        var receipt=ManagedRuntimeLease.receiptPath(root,NAME);
        try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var h=world.openManaged(lease)){
            await(world,h);var start=h.localBorder();var oldReceipt=Files.readString(receipt);
            check(start.diameter()==PreparedWorldBorder.MAX_SIZE&&start.remainingTicks()==0&&oldReceipt.contains("saved overworld v2"),"wrong initial physical v2 border");
            try{h.setLocalBorderSize(7,0);throw new AssertionError("short border covers live halo");}catch(IOException expected){}
            check(h.localBorder().equals(start)&&Files.readString(receipt).equals(oldReceipt),"refused geometry upgraded receipt or changed owner");
            var external=new LinkedHashMap<>(initial.data().children());external.put("center_x",new DoubleTag(1));
            WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(clock(root)),new CompoundTag(external),unused->{});
            try{h.setLocalBorderCenter(40,40);throw new AssertionError("external physical source accepted");}catch(IOException expected){}
            Files.write(clock(root),oldClock);
            h.setLocalBorderCenter(40,40);h.setLocalBorderSize(1000,0);
            check(Files.readString(receipt).contains("saved overworld v3\nlocal-border-v3 ")&&h.localBorder().centerX()==40&&h.localBorder().diameter()==1000,"typed accepted border did not upgrade CAS");
            try{h.setLocalBorderCenter(10000,10000);throw new AssertionError("border excluded actual held FULL");}catch(IOException expected){}
            h.setLocalBorderSize(400,12);
            for(int i=0;i<4;i++)h.residentTick();
            var halfway=h.localBorder();check(halfway.diameter()==800&&halfway.target()==400&&halfway.remainingTicks()==8,"wrong actual shrinking border");
            // Same-current size in native WorldChange.Size is a real change:
            // cancel the in-flight lerp, unlike /worldborder no-op semantics.
            h.setLocalBorderSize(800,0);
            check(h.localBorder().diameter()==800&&h.localBorder().target()==800&&h.localBorder().remainingTicks()==0,"same-current native size failed to cancel lerp");
            h.setLocalBorderSize(1200,8);h.setLocalBorderCenter(42,41);
            h.residentTick();h.residentTick();var end=h.localBorder();
            check(end.centerX()==42&&end.centerZ()==41&&end.diameter()==900&&end.target()==1200&&end.remainingTicks()==6&&h.drainLocalNotices().isEmpty(),
                    "actual growing border or state notices differ");
            lease.residentWitness(()->{throw new IOException("controlled local border cut");});
        }catch(IOException cut){check(cut.toString().contains("controlled local border cut")||cut.toString().contains("retained"),cut.toString());}
        check(Arrays.equals(oldClock,Files.readAllBytes(clock(root)))&&Arrays.equals(oldTerrain,raw(root,AT)),"premature physical border publication");
        state(root,0);
        try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var h=world.openManaged(lease)){
            await(world,h);state(root,6);var cold=h.localBorder();
            check(cold.centerX()==42&&cold.centerZ()==41&&cold.diameter()==900&&cold.target()==1200&&cold.remainingTicks()==6,"wrong physical v3 cold border");
            var physical=ManagedResidentBank.local(Files.readAllBytes(clock(root)));
            check(physical.adoptionBorderBasis().equals(initial.adoptionBorderBasis())&&physical.border().settings().pvp()==null,"unrelated border or local fields changed");
            h.residentTick();check(h.localBorder().diameter()==950&&h.localBorder().remainingTicks()==5,"actual cold lerp continuation differs");
        }
        state(root,7);
        String[] cli={"--run-managed-world",root.toString(),NAME,TYPE,TYPE,"0",assets.toString(),"2","2",journal.toString(),"1","ordinary=0:0","border-size=1000:0","border-center=40:40","query=border,time"};
        check(ManagedLocalRuntime.cli(cli)==0,"actual native local border CLI failed");state(root,8);
        var finalClock=ManagedResidentBank.local(Files.readAllBytes(clock(root)));var end=finalClock.border().settings();
        check(end.x()==40&&end.z()==40&&end.size()==1000&&end.lerpTime()==0&&end.target()==1000&&finalClock.adoptionBorderBasis().equals(initial.adoptionBorderBasis()),"final physical border differs");
        try(var save=SavedWorldStart.open(root)){check(save.liveBorder(TYPE).settings().equals(rootBorder)&&save.commandSeed()==77&&save.metadata().time()==0,"root border or clocks changed");}
        var external=new LinkedHashMap<>(finalClock.data().children());external.put("center_x",new DoubleTag(41));
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(clock(root)),new CompoundTag(external),unused->{});
        try(var save=SavedWorldStart.open(root);var ignored=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT))){throw new AssertionError("canonical v3 external geometry bypassed ledger");}
        catch(IOException refused){check(refused.getMessage().contains("physical source changed"),refused.toString());}
        System.out.println("actual managed own native border v2→v3 CAS; static→shrink→same-size cancel→grow, center mid-lerp; 8 actual turns with resident cow and future queues, compound cold recovery, actual CLI, external geometry refused, root untouched");
    }
    private static void localReadCuts(Path root,Path assets,Path fixture,Path journal)throws Exception{
        setup(root,assets,fixture);
        var initial=ManagedResidentBank.local(Files.readAllBytes(clock(root)));var bank=initial.clocks().withTime(TYPE,-1,true).withPause(TYPE,true);
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(clock(root)),initial.with(bank),unused->{});
        byte[] rootRules=Files.readAllBytes(root.resolve("data/minecraft/game_rules.dat")),oldClock=Files.readAllBytes(clock(root)),oldTerrain=raw(root,AT);
        var env=EnvironmentOracle.open(assets.resolve("server-26.4.1.jar"));
        final int clockFlags=calcite.plugin.StockWorldState.HAS_CLOCK|calcite.plugin.StockWorldState.HAS_WEATHER;
        try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var h=world.openManaged(lease)){
            await(world,h);var shared=world.clocks();
            var negative=h.localWorldState();check(negative.time()==-1&&negative.day()==-1&&negative.dayLength()==24000&&negative.dimensionType().equals(TYPE)&&
                    negative.moonPhase()==env.moonPhase(TYPE,-1)&&negative.difficulty()==1&&negative.flags()==(clockFlags|calcite.plugin.StockWorldState.PVP),
                    "native paused signed saved world_state projection differs");
            check(h.localGameRule("spawn_mobs").orElseThrow().equals("false")&&h.localState().rules().values().get("spawn_mobs")==1&&
                    h.localGameRule("minecraft:spawn_mobs").orElseThrow().equals("false")&&h.localGameRule(":pvp").orElseThrow().equals("true")&&
                    h.localGameRule("advance_time").orElseThrow().equals("true")&&h.localGameRule("random_tick_speed").orElseThrow().equals("0"),
                    "native local versus shared rules differ");
            for(String refused:List.of("foreign:pvp","minecraft:unknown_rule","minecraft:max_minecart_speed","minecraft:","pvp:",""))check(h.localGameRule(refused).isEmpty(),"unknown rule admitted "+refused);
            check(h.drainLocalNotices().isEmpty(),"read-only state generated a notice");
            h.setLocalPvp(false);h.setLocalDifficulty(calcite.wire.PlayJoinPackets.Difficulty.NORMAL);
            for(int day=0;day<8;day++){
                h.setLocalTime(day*24000);
                var current=h.localWorldState();
                // Native authenticated minecraft:day / minecraft:moon track;
                // the eight period boundaries are the actual moon ordinals.
                check(current.day()==day&&current.time()==day*24000L&&current.dayLength()==24000&&current.moonPhase()==day&&current.difficulty()==2&&
                        current.flags()==clockFlags&&h.localGameRule("pvp").orElseThrow().equals("false")&&current.equals(h.localWorldState()),
                        "wrong local full world_state at moon day "+day+": "+current);
            }
            var events=h.drainLocalNotices();check(events.size()==3,"pure reads altered coalesced state notice count");
            var time=events.stream().map(calcite.plugin.PluginEvent::fields).filter(f->little(f.get("what"))==0).findFirst().orElseThrow();
            check(little(time.get("before"))==-1&&little(time.get("after"))==168000&&little(time.get("cause"))==0,"native signed time endpoints differ");
            for(int i=0;i<3;i++)h.residentTick();
            check(h.localWorldState().time()==168000&&h.localWorldState().day()==7&&h.drainLocalNotices().isEmpty()&&world.clocks().equals(shared),
                    "paused local clock, root clock or read-only notifications differ");
            lease.residentWitness(()->{throw new IOException("controlled full typed read cut");});
        }catch(IOException cut){check(cut.toString().contains("controlled full typed read cut")||cut.toString().contains("retained"),cut.toString());}
        check(Arrays.equals(oldClock,Files.readAllBytes(clock(root)))&&Arrays.equals(oldTerrain,raw(root,AT)),"premature physical read owner publication");
        try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var h=world.openManaged(lease)){
            await(world,h);var recovered=h.localWorldState();
            check(recovered.time()==168000&&recovered.day()==7&&recovered.moonPhase()==7&&recovered.flags()==clockFlags&&recovered.difficulty()==2&&
                    h.localGameRule("minecraft:pvp").orElseThrow().equals("false")&&h.drainLocalNotices().isEmpty(),"cold native world_state projection differs");
            var doc=ChunkNbtDocument.read(raw(root,AT));check(doc.tag().children().get("LastUpdate").equals(new LongTag(103))&&
                    CODEC.read(AT,doc.tag()).blocks().getFirst().delay()==6&&COW.equals(entities(root).read(AT).entities().getFirst().children().get("UUID")),
                    "cold native read cut lost terrain or resident");
            check(ManagedResidentBank.local(Files.readAllBytes(clock(root))).clocks().clocks().get(1).totalTicks()==3,"unrelated local clock did not tick independently");
        }
        String[] cli={"--run-managed-world",root.toString(),NAME,TYPE,TYPE,"0",assets.toString(),"2","2",journal.toString(),"1","ordinary=0:0","query=world-state,rule:pvp,rule:minecraft:spawn_mobs,rule:random_tick_speed,rule:no_such_rule"};
        check(ManagedLocalRuntime.cli(cli)==0,"native full state/read-only rule CLI failed");
        try(var save=SavedWorldStart.open(root)){check(save.commandSeed()==77&&save.metadata().time()==0&&Arrays.equals(rootRules,Files.readAllBytes(root.resolve("data/minecraft/game_rules.dat"))),"root changed by local reads");}
        var cold=ManagedResidentBank.local(Files.readAllBytes(clock(root)));
        check(cold.clocks().clocks().getFirst().totalTicks()==168000&&cold.clocks().clocks().getFirst().paused()&&cold.clocks().clocks().get(1).totalTicks()==4,
                "native read-only CLI changed local clock semantics");
        System.out.println("native private full world_state / world_game_rule read owner: negative floor day; paused local clock, eight native moon phases, exact flags and override/shared strings, actual coalesced mutations, four physical turns/cold journal, root rules unchanged");
    }
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        if(args.length==2&&args[0].equals("prepare")){existingFixture(Path.of(args[1]),assets);return;}
        Path tmp=Files.createTempDirectory("adopted-overworld"),root=tmp.resolve("world"),journal=tmp.resolve("journal");
        try{
            if(args.length>=1&&args[0].equals("local-read")){
                Path fixture=args.length==2?Path.of(args[1]):tmp.resolve("fixture");
                if(args.length!=2)existingFixture(fixture,assets);
                localReadCuts(root,assets,fixture,journal);return;
            }
            if(args.length>=1&&args[0].equals("local-border")){
                Path fixture=args.length==2?Path.of(args[1]):tmp.resolve("fixture");
                if(args.length!=2)existingFixture(fixture,assets);
                localBorderCuts(root,assets,fixture,journal);return;
            }
            if(args.length>=1&&args[0].equals("local-overrides")){
                Path fixture=args.length==2?Path.of(args[1]):tmp.resolve("fixture");
                if(args.length!=2)existingFixture(fixture,assets);
                localOverrideCuts(root,assets,fixture,journal,false);
                localOverrideCuts(tmp.resolve("moving-world"),assets,fixture,tmp.resolve("moving-journal"),true);
                return;
            }
            if(args.length>=1&&args[0].equals("local-state")){
                Path fixture=args.length==2?Path.of(args[1]):tmp.resolve("fixture");
                if(args.length!=2)existingFixture(fixture,assets);
                localTimeCuts(root,assets,fixture,journal);return;
            }
            Path fixture=args.length==1?Path.of(args[0]):tmp.resolve("fixture");if(args.length==0)existingFixture(fixture,assets);
            setup(root,assets,fixture);state(root,0);byte[] old=raw(root,AT);
            try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var handle=world.openManaged(lease)){
                check(lease.adoptedOverworld(),"existing physical terrain not adopted");await(world,handle);for(int i=0;i<4;i++)handle.residentTick();
                lease.residentWitness(()->{throw new IOException("controlled adopted queue/entity/clock cut");});
            }catch(IOException failure){check(failure.toString().contains("controlled adopted")||failure.toString().contains("retained"),failure.toString());}
            check(Arrays.equals(old,raw(root,AT)),"actual adopted terrain changed before compound recovery");state(root,0);
            int batches=0;for(var raw:OfflineWorldRecovery.journals(journal).values())for(var batch:RescueJournalFrames.read(raw).batches()){
                if(batch.records().stream().anyMatch(r->r.key().contains("/entities/c."))){batches++;
                    check(batch.records().stream().anyMatch(r->r.key().endsWith("/region/c.2.2.chunk"))&&batch.records().stream().anyMatch(r->r.key().endsWith("/data/minecraft/world_border.dat")),"actual adopted joint checkpoint incomplete");}
            }
            check(batches==1,"actual adopted durable batch absent");
            try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var handle=world.openManaged(lease)){
                state(root,4);await(world,handle);for(int i=0;i<4;i++)handle.residentTick();
                try{handle.residentTick();throw new AssertionError("unsupported due work was executed");}catch(IOException refused){check(refused.getMessage().contains("due block/fluid"),refused.toString());}
            }
            state(root,8);
            try(var save=SavedWorldStart.open(root)){check(save.commandSeed()==77&&save.metadata().time()==0,"root changed");}
            System.out.println("actual adopted managed Overworld authored existing stock FULL halo 25 / native future queues and moving passive body eight turns / real compound terrain+entity+clock recovery / refusal at due ninth turn");
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
