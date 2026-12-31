package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlaySoundPackets;
import calcite.wire.ScalarItemStacks;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** Native occupied hive clocks through real ticketed stations and physical Anvil checkpoints. */
public final class StockHiveTimerOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final BlockPos[] POS={new BlockPos(8,20,8),new BlockPos(9,22,8),new BlockPos(-16,23,24),new BlockPos(-15,26,24),new BlockPos(24,25,8)};
    private static final BlockPos BAD=new BlockPos(25,25,8);
    private static final int[][] INITIAL={{0,30,51},{600,599},{350,401,499},{},{100,300}};
    private static final int[][] GROUPS={{0,1},{4},{2,3}};
    private static final Map<String,String[]> NATIVE=new LinkedHashMap<>();
    private static final Map<ChunkPos,List<CompoundTag>> ROWS=new LinkedHashMap<>();
    private static final Map<BlockPos,Integer> CELLS=new LinkedHashMap<>();
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void check(boolean b,String message){if(!b)throw new AssertionError(message);}
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static ChunkPos col(BlockPos p){return new ChunkPos(p.x()>>4,p.z()>>4);}
    private static CompoundTag row(BlockPos p,int[] ticks,boolean foreign){
        var bees=new ArrayList<Tag>();for(int t:ticks){var data=new LinkedHashMap<String,Tag>();data.put("id",new StringTag("minecraft:bee"));
            if(foreign)data.put("Health",new FloatTag(10));
            bees.add(new CompoundTag(Map.of("entity_data",new CompoundTag(data),"ticks_in_hive",new IntTag(t),"min_ticks_in_hive",new IntTag(600))));}
        var fields=new LinkedHashMap<String,Tag>();fields.put("id",new StringTag("minecraft:beehive"));fields.put("x",new IntTag(p.x()));fields.put("y",new IntTag(p.y()));fields.put("z",new IntTag(p.z()));fields.put("keepPacked",new ByteTag((byte)0));fields.put("bees",new ListTag(bees.isEmpty()?0:10,bees));
        return new CompoundTag(fields);
    }
    private static int[] values(CompoundTag row){
        var bees=(ListTag)row.children().get("bees");return bees.elements().stream().mapToInt(t->((IntTag)((CompoundTag)t).children().get("ticks_in_hive")).value()).toArray();
    }
    private static void sameValues(CompoundTag row,int[] ticks){check(Arrays.equals(values(row),ticks),"hive field values "+Arrays.toString(values(row))+" / "+Arrays.toString(ticks));}
    private static void plan(){
        for(int i=0;i<POS.length;i++){
            var p=POS[i];int value=state(i%2==0?"bee_nest":"beehive");check(LiveStockHiveTimers.isHive(value),"stock hive block state");
            CELLS.put(p,value);ROWS.computeIfAbsent(col(p),ignored->new ArrayList<>()).add(row(p,INITIAL[i],false));
        }
        CELLS.put(BAD,state("beehive"));ROWS.get(col(BAD)).add(row(BAD,new int[]{20},true));
    }
    private static ChunkNbtDocument body(ChunkPos c,SavedChunkFeed.Dimension bounds){
        var doc=ChunkNbtDocument.createFull(c,bounds.minY()>>4);var sections=new TreeMap<Integer,RuntimePalette>();
        for(var cell:CELLS.entrySet())if(col(cell.getKey()).equals(c)){
            var p=cell.getKey();var palette=sections.computeIfAbsent(p.y()>>4,ignored->new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0));
            palette.set(p.x()&15,p.y()&15,p.z()&15,cell.getValue());
        }
        for(var r:sections.entrySet())doc=doc.withSection(ChunkSectionNbt.create(r.getKey()).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),r.getValue()));
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
        if(ROWS.containsKey(c))fields.put("block_entities",new ListTag(10,new ArrayList<Tag>(ROWS.get(c))));
        return doc.withTag(new CompoundTag(fields));
    }
    private static void writeIfAbsent(Path dir,ChunkPos c,SavedChunkFeed.Dimension bounds,boolean initial)throws IOException{
        try(var region=AnvilRegionFile.open(dir,c.regionX(),c.regionZ(),true)){
            if(initial||region.read(c).isEmpty())body(c,bounds).writeTo(region,AnvilCompression.DEFLATE,1);
        }
    }
    private static CompoundTag get(ChunkNbtDocument doc,BlockPos p){
        for(var raw:((ListTag)doc.tag().children().get("block_entities")).elements())if(raw instanceof CompoundTag row&&LiveStockHiveTimers.at(p,row))return row;
        throw new AssertionError("missing occupied hive "+p);
    }
    private static ChunkNbtDocument physical(Path dir,ChunkPos c)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(dir,c.regionX(),c.regionZ())){return ChunkNbtDocument.readFrom(region,c).orElseThrow();}
    }
    private static byte[] raw(Path dir,ChunkPos c)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(dir,c.regionX(),c.regionZ())){return region.read(c).orElseThrow();}
    }
    private static Path region(Path dir,ChunkPos c){return dir.resolve("r."+c.regionX()+"."+c.regionZ()+".mca");}
    private static int[] parse(String v){return v.isEmpty()?new int[0]:Arrays.stream(v.split(",")).mapToInt(Integer::parseInt).toArray();}
    private static int sounds(List<LiveBlockPublications.Packet> actual,List<String> expected)throws IOException{
        eq(actual.size(),expected.size());for(int i=0;i<actual.size();i++){
            var r=expected.get(i).split(":");eq(r[0],"block.beehive.work");long seed=Long.parseLong(r[1]);int x=Integer.parseInt(r[2]),y=Integer.parseInt(r[3]),z=Integer.parseInt(r[4]);
            var at=new Vec3(x+.5,y,z+.5);int sound=ScalarItemStacks.builtin().stockSoundId("minecraft:block.beehive.work");
            var packet=new PlaySoundPackets.At(new PlaySoundPackets.Registered(sound),PlaySoundPackets.Source.BLOCKS,PlaySoundPackets.Position.fromBlocks(at.x(),at.y(),at.z()),1,1,seed);
            check(Arrays.equals(actual.get(i).body(),packet.encode()),"native hive sound body");eq(actual.get(i).effect(),at);
        }
        return actual.size();
    }
    private static final class Immediate extends AbstractExecutorService{
        boolean stopped;public void execute(Runnable r){r.run();}public void shutdown(){stopped=true;}public List<Runnable> shutdownNow(){stopped=true;return List.of();}
        public boolean isShutdown(){return stopped;}public boolean isTerminated(){return stopped;}public boolean awaitTermination(long t,TimeUnit u){return stopped;}
    }
    public static void main(String[] arg)throws Exception{
        Path source=Path.of(arg.length>0?arg[0]:"java/src/test/resources/calcite/runtime/stock-hive-timer-native.tsv");
        for(String line:Files.readAllLines(source)){var r=line.split("[|]",-1);NATIVE.put(r[0]+"/"+r[1]+"/"+r[2],r);}
        eq(NATIVE.size(),409);plan();var temp=Files.createTempDirectory("stock-hive-timer");var root=Files.createDirectory(temp.resolve("world"));var logs=Files.createDirectory(temp.resolve("logs"));SavedWorldStartTest.setUp(root);
        var dir=root.resolve("dimensions/minecraft/overworld/region");var age=new AtomicLong();var output=new LiveBlockPublications();var rng=new StockLevelRandom(9123);
        var current=new int[POS.length][];for(int i=0;i<POS.length;i++)current[i]=INITIAL[i].clone();
        var totals=new int[3];
        try{
            for(int pass=0;pass<2;pass++)try(var save=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var bounds=save.realms().stream().filter(r->r.name().equals(DIM)).findFirst().orElseThrow().bounds();
                var storage=save.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                var wref=new LivePlayWorld[1];var bref=new LiveBlockUpdates[1];var stations=new LiveStockStations[1];var hives=new LiveStockHiveTimers[1];var lastRng=new long[GROUPS.length];
                try(var level=new TicketedStockLevel(2,1,storage,p->{throw new AssertionError("unexpected generation "+p);},new Immediate(),bounds.hasSky(),TICKS,age::get,bounds);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected scheduled block");}
                        public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected scheduled fluid");}
                        public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{
                            for(int i=0;i<GROUPS.length;i++){
                                var p=POS[GROUPS[i][0]];check(cols.contains(p.chunk()),"actual prepared hive ticker "+p);
                                stations[0].tick(Set.of(p.chunk()),null,null,null,null,null,null,null,null,null,hives[0]);lastRng[i]=rng.snapshot().seed();
                            }
                        }
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{wref[0].saveTicks(p,q,time,TICKS);}
                    },age::get)){
                    var tickets=new ArrayList<TicketSavedData.Restored>();for(int[] group:GROUPS)tickets.add(new TicketSavedData.Restored(col(POS[group[0]]),new Ticket(Type.FORCED,31)));
                    level.restoreTickets(tickets);for(var p:level.fullDemand())writeIfAbsent(dir,p,bounds,pass==0);
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,bounds.hasSky(),edit->{throw new AssertionError("hive must not edit blocks");});wref[0]=world;world.bind(sim);
                    var facts=StockFluidFacts.open(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS"))).resolve("features.gz"));
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),facts,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("no drops");}public void event(BlockPos p,int i,int d){throw new AssertionError("no event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("no fluid sound");}public void blockChanged(BlockPos p){throw new AssertionError("no fluid edit");}
                    },rng,1,2,false,true,true);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    stations[0]=new LiveStockStations(world,level,blocks,null);hives[0]=new LiveStockHiveTimers(world,level,rng,output,DIM);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    for(int i=0;i<POS.length;i++){sameValues(world.blockEntity(POS[i]).orElseThrow(),current[i]);sameValues(get(physical(dir,col(POS[i])),POS[i]),current[i]);}
                    var before=new LinkedHashMap<ChunkPos,byte[]>();var stamps=new LinkedHashMap<Path,FileTime>();
                    for(int[] group:GROUPS){var c=col(POS[group[0]]);before.put(c,raw(dir,c));stamps.put(region(dir,c),Files.getLastModifiedTime(region(dir,c)));}
                    for(long time=pass==0?1:101;time<=(pass==0?100:102);time++){
                        age.set(time);sim.tickAt(true,time,0);var expectedSounds=new ArrayList<String>();
                        for(int g=0;g<GROUPS.length;g++){
                            String[] last=null;for(int id:GROUPS[g]){
                                var r=NATIVE.get((pass==0?"turn":"cold")+"/"+time+"/"+id);
                                if(r!=null){current[id]=parse(r[3]);last=r;if(!r[6].isEmpty())expectedSounds.add(r[6]);totals[0]++;}
                                sameValues(world.blockEntity(POS[id]).orElseThrow(),current[id]);
                                sameValues(get(level.fullSnapshot(col(POS[id])).orElseThrow(),POS[id]),current[id]);
                            }
                            check(last!=null,"missing native RNG row");eq(lastRng[g],Long.parseLong(last[4]));
                        }
                        eq(world.blockEntity(BAD).orElseThrow(),row(BAD,new int[]{20},true));totals[1]+=sounds(output.drain(),expectedSounds);
                        for(var e:before.entrySet()){check(Arrays.equals(raw(dir,e.getKey()),e.getValue()),"physical hive row written during local turn "+time+" "+e.getKey());totals[2]++;}
                        for(var e:stamps.entrySet())eq(Files.getLastModifiedTime(e.getKey()),e.getValue());
                    }
                    if(pass==0){
                        // Existing ordinary terrain group excludes any block-entity diff.
                        // Preserve that refusal: use the existing per-column durable checkpoint.
                        check(!level.beginInhabitedCheckpoint(age.get()),"ordinary region group must still refuse hive row changes");
                    }
                    level.checkpointInhabited(age.get());
                    for(int i=0;i<POS.length;i++){
                        var doc=physical(dir,col(POS[i]));sameValues(get(doc,POS[i]),current[i]);
                        eq(get(doc,POS[i]),world.blockEntity(POS[i]).orElseThrow());
                        check(doc.tag().children().get("LastUpdate").equals(new LongTag(age.get())),"same captured save time");
                    }
                    eq(get(physical(dir,col(BAD)),BAD),row(BAD,new int[]{20},true));
                }
            }
            for(int i=0;i<POS.length;i++)sameValues(get(physical(dir,col(POS[i])),POS[i]),current[i]);
            eq(totals[0],409);eq(totals[1],3);eq(totals[2],306);
            eq(LiveStockHiveTimers.advance(POS[1],row(POS[1],new int[]{601,600},false)),null);
            eq(LiveStockHiveTimers.advance(POS[0],row(POS[0],new int[]{4},true)),null);
            System.out.println("409 exact native rows; 307 occupied ticks, 3 bottom-center buzzes, 306 physical no-write checks; existing grouped refusal and physical column checkpoint, signed cold continuation and strict release/foreign refusals");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
