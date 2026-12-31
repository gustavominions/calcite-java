package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayBlockEventPacket;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** Exact native passive Age/cooldown cuts on already-saved held gateways. */
public final class StockGatewayTimerOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final BlockPos[] POS={new BlockPos(8,20,8),new BlockPos(9,22,8),new BlockPos(-16,23,24),new BlockPos(-15,26,24),new BlockPos(24,25,8),new BlockPos(25,28,8),new BlockPos(40,20,8)};
    private static final BlockPos BAD=new BlockPos(56,20,8),FOREIGN=BAD.offset(0,3,0);
    private static final BlockPos HIVE=new BlockPos(10,25,8);
    private static final Map<Integer,Long> HIVE_RNG=new HashMap<>();
    private static final Long[] INITIAL={198L,2398L,2399L,null,Long.MAX_VALUE-1,-1L,2300L};
    private static final int[][] GROUPS={{0,1},{2,3},{4,5},{6}};
    private static final Map<String,String[]> NATIVE=new LinkedHashMap<>();
    private static final Map<String,List<String[]>> EVENTS=new LinkedHashMap<>();
    private static final Map<ChunkPos,List<CompoundTag>> ROWS=new LinkedHashMap<>();
    private static final Map<BlockPos,Integer> CELLS=new LinkedHashMap<>();
    private static int STATE,BLOCK;
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void check(boolean b,String message){if(!b)throw new AssertionError(message);}
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static ChunkPos col(BlockPos p){return new ChunkPos(p.x()>>4,p.z()>>4);}
    private static CompoundTag row(BlockPos p,Long age,boolean foreign){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:end_gateway"));f.put("x",new IntTag(p.x()));f.put("y",new IntTag(p.y()));f.put("z",new IntTag(p.z()));f.put("keepPacked",new ByteTag((byte)0));
        if(age!=null)f.put("Age",new LongTag(age));
        if(p.equals(POS[1])){f.put("exit_portal",new IntArrayTag(new int[]{9999,72,-9821}));f.put("ExactTeleport",new ByteTag((byte)1));}
        if(foreign)f.put("opaque",new StringTag("preserved"));return new CompoundTag(f);
    }
    private static CompoundTag hiveRow(int elapsed){
        var bees=new ArrayList<Tag>();for(int initial:new int[]{10,20})bees.add(new CompoundTag(Map.of(
                "entity_data",new CompoundTag(Map.of("id",new StringTag("minecraft:bee"))),
                "ticks_in_hive",new IntTag(initial+elapsed),"min_ticks_in_hive",new IntTag(600))));
        return new CompoundTag(Map.of("id",new StringTag("minecraft:beehive"),"x",new IntTag(HIVE.x()),"y",new IntTag(HIVE.y()),
                "z",new IntTag(HIVE.z()),"keepPacked",new ByteTag((byte)0),"bees",new ListTag(10,bees)));
    }
    private static void plan(){
        for(int i=0;i<POS.length;i++){
            var p=POS[i];CELLS.put(p,STATE);ROWS.computeIfAbsent(col(p),ignored->new ArrayList<>()).add(row(p,INITIAL[i],false));
        }
        CELLS.put(HIVE,state("bee_nest"));ROWS.get(col(HIVE)).add(hiveRow(0));
        CELLS.put(BAD,STATE);CELLS.put(FOREIGN,STATE);CELLS.put(BAD.offset(1,0,0),state("comparator"));
        ROWS.computeIfAbsent(col(BAD),ignored->new ArrayList<>()).add(row(BAD,199L,false));ROWS.get(col(FOREIGN)).add(row(FOREIGN,2399L,true));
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
        throw new AssertionError("missing gateway "+p);
    }
    private static ChunkNbtDocument physical(Path dir,ChunkPos c)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(dir,c.regionX(),c.regionZ())){return ChunkNbtDocument.readFrom(region,c).orElseThrow();}
    }
    private static byte[] raw(Path dir,ChunkPos c)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(dir,c.regionX(),c.regionZ())){return region.read(c).orElseThrow();}
    }
    private static Path region(Path dir,ChunkPos c){return dir.resolve("r."+c.regionX()+"."+c.regionZ()+".mca");}
    private static void verifyProjection(ChunkPacket packet,BlockPos p,CompoundTag row){
        var expected=FreshStockLighting.project(col(p),row).orElseThrow();
        int count=0;for(var actual:packet.blockEntities())if(actual.packedXz()==expected.packedXz()&&actual.y()==expected.y()){
            eq(actual,expected);count++;
        }
        eq(count,1);
    }
    private static int events(List<LiveBlockPublications.Packet> actual,List<String[]> expected)throws IOException{
        eq(actual.size(),expected.size());for(int i=0;i<actual.size();i++){
            var r=expected.get(i);int x=Integer.parseInt(r[3]),y=Integer.parseInt(r[4]),z=Integer.parseInt(r[5]);int block=Integer.parseInt(r[6]),b0=Integer.parseInt(r[7]),b1=Integer.parseInt(r[8]);
            var at=new calcite.world.BlockPos(x,y,z);var packet=PlayBlockEventPacket.fromHeard(at,b0,b1,block);
            check(Arrays.equals(actual.get(i).body(),packet.encode()),"native delayed gateway block event envelope");eq(actual.get(i).effect(),new Vec3(x,y,z));
            eq(Integer.parseInt(r[9]),40);
        }
        return actual.size();
    }
    private static final class Immediate extends AbstractExecutorService{
        boolean stopped;public void execute(Runnable r){r.run();}public void shutdown(){stopped=true;}public List<Runnable> shutdownNow(){stopped=true;return List.of();}
        public boolean isShutdown(){return stopped;}public boolean isTerminated(){return stopped;}public boolean awaitTermination(long t,TimeUnit u){return stopped;}
    }
    private static void run(boolean cold,int[] totals)throws Exception{
        var temp=Files.createTempDirectory("stock-gateway-timer");var root=Files.createDirectory(temp.resolve("world"));var logs=Files.createDirectory(temp.resolve("logs"));SavedWorldStartTest.setUp(root);
        var dir=root.resolve("dimensions/minecraft/overworld/region");var age=new AtomicLong();var output=new LiveBlockPublications();var current=INITIAL.clone();var hiveRng=new StockLevelRandom(9123);
        try{
            for(int pass=0;pass<(cold?2:1);pass++)try(var save=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var bounds=save.realms().stream().filter(r->r.name().equals(DIM)).findFirst().orElseThrow().bounds();
                var storage=save.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                var wref=new LivePlayWorld[1];var bref=new LiveBlockUpdates[1];var stations=new LiveStockStations[1];var gateways=new LiveStockGatewayTimers[1];var hives=new LiveStockHiveTimers[1];
                var analog=new ArrayList<String>();
                try(var level=new TicketedStockLevel(2,1,storage,p->{throw new AssertionError("unexpected generation "+p);},new Immediate(),bounds.hasSky(),TICKS,age::get,bounds);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected dynamic block tick");}
                        public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected fluid tick");}
                        public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{
                            gateways[0].runEvents(cols);
                            for(int[] group:GROUPS){var p=POS[group[0]];check(cols.contains(p.chunk()),"actual prepared gateway ticker "+p);
                                stations[0].tick(Set.of(p.chunk()),null,null,null,null,null,null,null,null,null,hives[0],gateways[0]);}
                            stations[0].tick(Set.of(BAD.chunk()),null,null,null,null,null,null,null,null,null,hives[0],gateways[0]);
                        }
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{wref[0].saveTicks(p,q,time,TICKS);}
                        public void released(BlockPos.ChunkPos p){gateways[0].unload(p);}
                    },age::get);var view=level.view()){
                    var tickets=new ArrayList<TicketSavedData.Restored>();for(int[] group:GROUPS)tickets.add(new TicketSavedData.Restored(col(POS[group[0]]),new Ticket(Type.FORCED,31)));
                    tickets.add(new TicketSavedData.Restored(col(BAD),new Ticket(Type.FORCED,31)));
                    level.restoreTickets(tickets);for(var p:level.fullDemand())writeIfAbsent(dir,p,bounds,pass==0);for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,bounds.hasSky(),edit->{throw new AssertionError("passive gateway must not edit terrain");});wref[0]=world;world.bind(sim);
                    var facts=StockFluidFacts.open(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS"))).resolve("features.gz"));
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),facts,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("no drops");}public void event(BlockPos p,int i,int d){throw new AssertionError("no fluid event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("no fluid sound");}public void blockChanged(BlockPos p){throw new AssertionError("no fluid edit");}
                    },new StockLevelRandom(42),1,2,false,true,true);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    stations[0]=new LiveStockStations(world,level,blocks,null);gateways[0]=new LiveStockGatewayTimers(world,level,p->{
                        int id=Arrays.asList(POS).indexOf(p);check(id>=0,"unproved comparator owner");analog.add(id+":"+LiveStockGatewayTimers.age(world.blockEntity(p).orElseThrow()));blocks.analogChanged(p);
                    },output,DIM);
                    hives[0]=new LiveStockHiveTimers(world,level,hiveRng,output,DIM);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    eq(world.blockEntity(HIVE).orElseThrow(),hiveRow((int)age.get()));
                    for(int i=0;i<POS.length;i++){
                        eq(world.blockEntity(POS[i]).orElseThrow(),row(POS[i],current[i],false));eq(get(physical(dir,col(POS[i])),POS[i]),row(POS[i],current[i],false));eq(gateways[0].cooldown(POS[i]),0);
                    }
                    var before=new LinkedHashMap<ChunkPos,byte[]>();var stamps=new LinkedHashMap<Path,FileTime>();
                    for(var c:ROWS.keySet()){before.put(c,raw(dir,c));stamps.put(region(dir,c),Files.getLastModifiedTime(region(dir,c)));}
                    var held=Set.copyOf(level.fullDemand());String scenario=cold?(pass==0?"before":"cold"):"warm";
                    for(long t=pass==0?1:16;t<=(cold?(pass==0?15:18):46);t++){
                        age.set(t);analog.clear();sim.tickAt(true,t,0);var expectedAnalog=new ArrayList<String>();
                        totals[1]+=events(output.drain(),EVENTS.getOrDefault(scenario+"/"+t,List.of()));
                        for(int i=0;i<POS.length;i++){
                            var r=NATIVE.get(scenario+"/"+t+"/"+i);check(r!=null,"missing native row");current[i]=Long.parseLong(r[4]);var p=POS[i];
                            eq(world.blockEntity(p).orElseThrow(),row(p,current[i],false));eq(gateways[0].cooldown(p),Integer.parseInt(r[5]));
                            eq(get(level.fullSnapshot(col(p)).orElseThrow(),p),row(p,current[i],false));
                            verifyProjection(view.ready(col(p)).orElseThrow(),p,row(p,current[i],false));
                            var resend=view.resendReady(col(p));if(resend.isPresent()){verifyProjection(resend.orElseThrow(),p,row(p,current[i],false));totals[4]++;}
                            for(var n:r[6].split(","))if(n.startsWith("A:"))expectedAnalog.add(i+":"+n.substring(2));
                            totals[0]++;
                        }
                        eq(world.blockEntity(HIVE).orElseThrow(),hiveRow((int)t));eq(hiveRng.snapshot().seed(),HIVE_RNG.get((int)t));
                        verifyProjection(view.ready(col(HIVE)).orElseThrow(),HIVE,hiveRow((int)t));
                        eq(get(level.fullSnapshot(col(HIVE)).orElseThrow(),HIVE),hiveRow((int)t));
                        eq(analog,expectedAnalog);totals[3]+=analog.size();eq(world.blockEntity(BAD).orElseThrow(),row(BAD,199L,false));eq(world.blockEntity(FOREIGN).orElseThrow(),row(FOREIGN,2399L,true));
                        eq(Set.copyOf(level.fullDemand()),held);
                        for(var e:before.entrySet()){check(Arrays.equals(raw(dir,e.getKey()),e.getValue()),"passive gateway wrote its physical row per tick "+t);totals[2]++;}
                        for(var e:stamps.entrySet())eq(Files.getLastModifiedTime(e.getKey()),e.getValue());
                    }
                    check(!level.beginInhabitedCheckpoint(age.get()),"ordinary terrain group must still refuse block-entity differences");
                    level.checkpointInhabited(age.get());
                    for(int i=0;i<POS.length;i++){
                        var doc=physical(dir,col(POS[i]));eq(get(doc,POS[i]),row(POS[i],current[i],false));eq(doc.tag().children().get("LastUpdate"),new LongTag(age.get()));
                    }
                    eq(get(physical(dir,col(HIVE)),HIVE),hiveRow((int)age.get()));
                    eq(get(physical(dir,col(BAD)),BAD),row(BAD,199L,false));eq(get(physical(dir,col(FOREIGN)),FOREIGN),row(FOREIGN,2399L,true));
                    if(cold&&pass==0)check(gateways[0].cooldown(POS[1])>0,"cold cut inside native cooldown");
                }
            }
            for(int i=0;i<POS.length;i++)eq(get(physical(dir,col(POS[i])),POS[i]),row(POS[i],current[i],false));
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    public static void main(String[] args)throws Exception{
        Path source=Path.of(args.length>0?args[0]:"java/src/test/resources/calcite/runtime/stock-gateway-timer-native.tsv");
        for(String line:Files.readAllLines(source)){
            var r=line.split("[|]",-1);switch(r[0]){
                case "facts" -> {STATE=Integer.parseInt(r[1]);BLOCK=Integer.parseInt(r[2]);}
                case "turn" -> NATIVE.put(r[1]+"/"+r[2]+"/"+r[3],r);
                case "event" -> EVENTS.computeIfAbsent(r[1]+"/"+r[2],ignored->new ArrayList<>()).add(r);
                default -> throw new AssertionError(line);
            }
        }
        // Native previously compiled occupied-hive trace gives the exact
        // shared LCG after each positive draw. First 46 draws have no buzz.
        for(String line:Files.readAllLines(Path.of("java/src/test/resources/calcite/runtime/stock-hive-timer-native.tsv"))){
            var r=line.split("[|]",-1);if(!r[0].equals("turn"))continue;
            int draws=Integer.parseInt(r[5]);if(draws<=46){eq(r[6],"");HIVE_RNG.put(draws,Long.parseLong(r[4]));}
        }
        eq(HIVE_RNG.size(),46);
        eq(NATIVE.size(),448);eq(STATE,state("end_gateway"));eq(BLOCK,R.blockType(STATE));plan();var totals=new int[5];run(false,totals);run(true,totals);
        eq(totals[0],448);eq(totals[1],6);eq(totals[2],320);eq(totals[3],19);check(totals[4]>0,"existing resend projection never available");
        System.out.println("448 native gateway ticks, 19 exact comparator call observations, 6 delayed block events, 320 raw/mtime no-write checks, "+totals[4]+" existing resend projections; cold Age/cooldown reset, wrapping, mixed hive rows and source refusals exact");
    }
}
