package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Actual held ominous trial non-spawn turns with world-specific seed and cold cache. */
public final class StockTrialDispensingOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld",ROOT="minecraft:trial_chamber/melee/zombie/";
    private static final CompoundTag SPAWN=new CompoundTag(Map.of("entity",new CompoundTag(Map.of("id",new StringTag("minecraft:zombie")))));
    private static final String[] DATA={"registered_players","current_mobs","cooldown_ends_at","next_mob_spawns_at",
            "total_mobs_spawned","spawn_data","ejecting_loot_table"};
    private static final Map<String,String[]> DATA_ROWS=new HashMap<>();
    private static final long[] WORLDS={0,712341234,-912341};
    private static BlockPos pos(int id){return new BlockPos(3+id%3*4,5,3+id/3*4);}
    private static int state(String phase){
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:trial_spawner"),"properties",
                new CompoundTag(Map.of("trial_spawner_state",new StringTag(phase),"ominous",new StringTag("true"))))));
    }
    private static CompoundTag row(int id,boolean terminal){
        var p=pos(id);var data=new HashMap<String,Tag>();
        if(id!=4)data.put("registered_players",new ListTag(11,List.of(new IntArrayTag(new int[]{0,0,0,1}))));
        if(!terminal){data.put("total_mobs_spawned",new IntTag(id==2?100:1));data.put("next_mob_spawns_at",new LongTag(id==3?999:10000));}
        data.put("cooldown_ends_at",new LongTag(terminal?37000:id==1?1000:2000));
        data.put("spawn_data",SPAWN);
        var f=new HashMap<String,Tag>();for(String key:DATA)if(data.containsKey(key))f.put(key,data.get(key));
        f.put("id",new StringTag("minecraft:trial_spawner"));f.put("x",new IntTag(p.x()));f.put("y",new IntTag(p.y()));f.put("z",new IntTag(p.z()));
        f.put("keepPacked",new ByteTag((byte)0));f.put("normal_config",new StringTag(ROOT+"normal"));
        f.put("ominous_config",new StringTag(ROOT+"ominous"));
        return new CompoundTag(f);
    }
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static String hash(CompoundTag raw)throws Exception{
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(NbtCodec.writeNetwork(raw)));
    }
    private static void compare(StockTrialDispensing.Weighted item,String weight,String expected,String why)throws Exception{
        eq(item.weight(),Integer.parseInt(weight));
        var raw=StockItemData.toSavedPlay(item.stack());
        check(hash(raw).equals(expected),why+" "+raw+" "+hash(raw)+" != "+expected);
    }
    private static void direct(StockBlockLoot base,List<String[]> rows)throws Exception{
        var sequences=SavedRandomSequences.load(42,Optional.empty());var loot=base.withSequences(()->sequences);
        var before=sequences.packed();boolean dirty=sequences.dirty();
        check(loot.stockTrialDispensingReady(),"verified stock authored trial document");
        for(int n=0;n<128;n++){
            var a=DATA_ROWS.get("R/"+n+"/0");var b=DATA_ROWS.get("R/"+n+"/1");
            var pos=new BlockPos(Integer.parseInt(a[3]),Integer.parseInt(a[4]),Integer.parseInt(a[5]));
            long seed=StockTrialDispensing.seed(Long.parseLong(a[2]),pos);eq(seed,Long.parseLong(a[6]));
            var expected=loot.stockTrialDispensing(seed);
            compare(expected.get(0),a[8],a[9],"explicit "+n+" pool0");
            compare(expected.get(1),b[8],b[9],"explicit "+n+" pool1");
        }
        check(sequences.completionNames().isEmpty()&&sequences.dirty()==dirty&&before.equals(sequences.packed()),"nonzero must not borrow named sequence");
    }
    private static void expectedSequence(long world,SavedRandomSequences seq,String[] nativeTick){
        if(world==0){
            eq(seq.completionNames(),List.of(StockTrialDispensing.TABLE));
            var rows=(CompoundTag)seq.packed().children().get("sequences");var entry=(CompoundTag)rows.children().get(StockTrialDispensing.TABLE);
            var bits=((LongArrayTag)entry.children().get("source")).value();
            eq(bits[0],Long.parseLong(nativeTick[5]));eq(bits[1],Long.parseLong(nativeTick[6]));
        }else check(seq.completionNames().isEmpty(),"nonzero actual world never borrows stock sequence");
    }
    private static void held(StockBlockLoot base,StockFluidFacts facts,long worldSeed)throws Exception{
        var folder=Files.createTempDirectory("stock-trial-dispensing");var wd=Files.createDirectory(folder.resolve("world"));
        SavedWorldStartTest.setUp(wd);var disk=new Columns(Files.createDirectory(folder.resolve("terrain")));var age=new AtomicLong(999);
        try{
            for(int pass=0;pass<2;pass++)try(var savedWorld=SavedWorldStart.open(wd)){
                var persisted=savedWorld.prepareStockRandomSequences();var sequences=persisted.values();
                var loot=base.withSequences(persisted::values);var levelRng=new StockLevelRandom(7241);
                var wref=new LivePlayWorld[1];var bref=new LiveBlockUpdates[1];var station=new LiveStockStations[1];var trial=new LiveStockTrialSpawners[1];
                var pubs=new LiveBlockPublications();
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                    new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                        public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                        public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{station[0].tick(cols,null,null,null,null,null,null,trial[0]);}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{wref[0].saveTicks(p,q,time,TICKS);}
                    },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{if(e.block()!=null)pubs.sink(DIM).accept(e);bref[0].changed(e,wref[0].updateFlags());});wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),facts,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("unowned trial drop");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("unowned trial event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("unowned trial sound");}
                        public void blockChanged(BlockPos p){}
                    },levelRng,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    station[0]=new LiveStockStations(world,level,blocks,null);
                    trial[0]=new LiveStockTrialSpawners(world,level,blocks,fluids,()->true,pubs,DIM);
                    trial[0].dispensing(loot,()->worldSeed);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    for(int tick=0;tick<3;tick++){
                        long now=1000+pass*3+tick;age.set(now);sim.tickAt(true,now,0);
                        var nativeTick=DATA_ROWS.get("T/"+worldSeed+"/"+pass+"/"+tick);
                        eq(levelRng.snapshot().seed(),Long.parseLong(nativeTick[4]));
                        expectedSequence(worldSeed,sequences,nativeTick);
                        // Cache creation is per physical held BE lifetime. On
                        // cold reopen the terminal row remains reward-waiting.
                        for(int id=0;id<(pass==0?3:2);id++){
                            var cached=trial[0].cachedDispensing(pos(id));eq(cached.size(),2);
                            for(int j=0;j<2;j++){
                                var ref=DATA_ROWS.get("C/"+worldSeed+"/"+pass+"/"+id+"/"+j);
                                compare(cached.get(j),ref[5],ref[6],"held seed "+worldSeed+" "+pass+" "+id+"/"+j);
                            }
                        }
                        if(pass==1)check(trial[0].cachedDispensing(pos(2)).isEmpty(),"cold terminal has no fresh dispensing");
                        for(int id=3;id<5;id++)check(trial[0].cachedDispensing(pos(id)).isEmpty(),"unowned spawn/detection input not rolled");
                        for(int id=0;id<5;id++){
                            eq(world.state(pos(id)).orElseThrow(),state(id==2?"waiting_for_reward_ejection":"active"));
                            eq(hash(world.blockEntity(pos(id)).orElseThrow()),hash(row(id,id==2)));
                            var physical=disk.read(COL).orElseThrow();var db=((ListTag)physical.tag().children().get("block_entities")).elements();
                            eq(hash((CompoundTag)db.get(id)),hash(row(id,id==2)));
                        }
                    }
                    trial[0].unload(new BlockPos.ChunkPos(0,0));for(int id=0;id<5;id++)check(trial[0].cachedDispensing(pos(id)).isEmpty(),"released BE lifetime");
                }
                persisted.checkpoint();check(!sequences.dirty(),"explicit named sequence checkpoint");
            }
            try(var reopened=SavedWorldStart.open(wd)){
                expectedSequence(worldSeed,reopened.prepareStockRandomSequences().values(),DATA_ROWS.get("T/"+worldSeed+"/1/2"));
            }
        }finally{try(var paths=Files.walk(folder)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    public static void main(String[] args)throws Exception{
        Path jar=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_SERVER_JAR")));
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT"))));
        var base=StockBlockLoot.load(jar,registry);
        var rows=Files.readAllLines(Path.of(args.length>0?args[0]:"java/src/test/resources/calcite/runtime/stock-trial-dispensing-native.tsv")).stream().map(l->l.split("\t")).toList();
        for(var r:rows)switch(r[0]){
            case "R"->DATA_ROWS.put("R/"+r[1]+"/"+r[7],r);
            case "C"->DATA_ROWS.put("C/"+r[1]+"/"+r[2]+"/"+r[3]+"/"+r[4],r);
            case "T"->DATA_ROWS.put("T/"+r[1]+"/"+r[2]+"/"+r[3],r);
            default->throw new AssertionError(r[0]);}
        eq(rows.size(),304);direct(base,rows);
        var facts=StockFluidFacts.open(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS"))).resolve("features.gz"));
        for(long world:WORLDS)held(base,facts,world);
        System.out.println("128 signed world/position seeds, 256 exact native authored stock items, 15 actual held cached pairs across three worlds and cold reopen, 18 exact native level+named sequence cuts, no fabricated item-spawner or mob event");
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;Columns(Path dir){this.dir=dir;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}catch(NoSuchFileException e){return Optional.empty();}}
        void write(ChunkNbtDocument d)throws IOException{var p=d.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){d.writeTo(f,AnvilCompression.DEFLATE,1);}}
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);if(doc==null){
                doc=ChunkNbtDocument.createFull(p,0);
                for(int y=0;y<2;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    if(p.equals(COL)&&y==0)for(int n=0;n<5;n++){var at=pos(n);palette.set(at.x(),at.y()&15,at.z(),state("active"));}
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));}
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(COL)){var rows=new ArrayList<Tag>();for(int n=0;n<5;n++)rows.add(row(n,false));f.put("block_entities",new ListTag(10,rows));}
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var d=SavedChunkFeed.decodeStock(doc,BOUNDS);return Optional.of(new FreshStockLighting.Full(d.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException{
            check(permit.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"actual physical trial compare");write(after);}
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean permit){throw new AssertionError("generation");}
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return true;}
    }
}
