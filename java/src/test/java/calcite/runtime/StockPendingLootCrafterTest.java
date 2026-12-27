package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

/** CAL-335 native pending-loot crafter: no materialization in comparator/craft. */
public final class StockPendingLootCrafterTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";
    private static final String[] ORIENT={"down_east","down_north","down_south","down_west","up_east","up_north","up_south","up_west","east_up","north_up","south_up","west_up"};
    private static final StringTag TABLE=new StringTag("minecraft:chests/simple_dungeon");
    private static final int POWER=state("redstone_block"),STONE=state("stone"),AIR=state("air"),KIND=state("crafter"),
            COMP_OFF=state("comparator","facing","east","mode","compare","powered","false"),
            COMP_ON=state("comparator","facing","east","mode","compare","powered","true");
    private record Row(BlockPos p,int i,int mask){
        int state(boolean t){return crafter(ORIENT[i],t);}
        BlockPos source(){return p.offset(0,0,-1);}
        CompoundTag original(){
            var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:crafter"));f.put("x",new IntTag(p.x()));
            f.put("y",new IntTag(p.y()));f.put("z",new IntTag(p.z()));f.put("LootTable",TABLE);
            if(i%4!=0)f.put("LootTableSeed",new LongTag(i%4==1?0L:i%4==2?Long.MIN_VALUE+i:Long.MAX_VALUE-i));
            if(i%3!=0)f.put("Items",new ListTag(i%3==1?0:10,List.of()));
            if(mask!=0||i%2==0)f.put("disabled_slots",new IntArrayTag(slots(mask)));
            if(i%2==0)f.put("triggered",new IntTag(0));if(i%3==2)f.put("crafting_ticks_remaining",new IntTag(0));
            return new CompoundTag(f);
        }
        CompoundTag changed(boolean t){var f=new LinkedHashMap<>(original().children());f.put("triggered",new IntTag(t?1:0));return new CompoundTag(f);}
    }
    private static List<Row> rows(){
        var out=new ArrayList<Row>();for(int i=0;i<12;i++)out.add(new Row(new BlockPos(5+(i%2)*7,4+(i/4)*6,4+(i%4/2)*7),i,
                i==0?7:i==1?511:i==2?0:(1<<(i%9))-1));return List.copyOf(out);
    }
    private static final List<Row> ACTIVE=rows();
    private static final BlockPos DIRECT=ACTIVE.get(0).p.offset(-1,0,0),CONDUCTOR=ACTIVE.get(1).p.offset(-1,0,0),
            THROUGH=ACTIVE.get(1).p.offset(-2,0,0),ZERO=ACTIVE.get(2).p.offset(-1,0,0);
    private static final Map<BlockPos,Integer> COMP=Map.of(DIRECT,3,THROUGH,9,ZERO,0);
    private static final Row[] GUARDS={new Row(new BlockPos(5,22,4),0,1),new Row(new BlockPos(12,22,4),1,1),
        new Row(new BlockPos(5,22,11),2,1),new Row(new BlockPos(12,22,11),3,1)};
    private static int state(String name,String... kv){
        var f=new LinkedHashMap<String,Tag>();for(int i=0;i<kv.length;i+=2)f.put(kv[i],new StringTag(kv[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(f))));
    }
    private static int crafter(String orientation,boolean triggered){return state("crafter","orientation",orientation,"triggered",""+triggered,"crafting","false");}
    private static int[] slots(int mask){return java.util.stream.IntStream.range(0,9).filter(i->(mask&(1<<i))!=0).toArray();}
    private static CompoundTag comparator(BlockPos p,int output){return new CompoundTag(Map.of("id",new StringTag("minecraft:comparator"),
            "x",new IntTag(p.x()),"y",new IntTag(p.y()),"z",new IntTag(p.z()),"OutputSignal",new IntTag(output)));}
    private static CompoundTag guard(int n){
        var f=new LinkedHashMap<>(GUARDS[n].original().children());
        switch(n){
            case 0->f.put("Items",new ListTag(10,List.of(new CompoundTag(Map.of("Slot",new ByteTag((byte)8),"id",new StringTag("minecraft:stick"),"count",new IntTag(1))))));
            case 1->f.put("LootTable",new IntTag(1));
            case 2->f.put("LootTableSeed",new IntTag(3));
            case 3->f.put("LootTable",new StringTag("custom:unchecked"));
        }
        return new CompoundTag(f);
    }
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static void matrix(){
        int n=0;var p=ACTIVE.getFirst().p;
        for(int mask=0;mask<512;mask++)for(int i=0;i<12;i++){
            var r=new Row(p,i,mask);check(StockEmptyCrafter.canonical(p,r.state(false),r.original()),"canonical absent/default table row");
            eq(StockEmptyCrafter.disabled(r.original()),Integer.bitCount(mask));n++;
        }
        eq(n,6144);
    }
    private static void expect(LivePlayWorld w,Row row,boolean t,boolean changed){
        eq(w.state(row.p).orElseThrow(),row.state(t));eq(w.blockEntity(row.p),Optional.of(changed?row.changed(t):row.original()));
        eq(StockEmptyCrafter.signal(w,row.p,row.state(t)),OptionalInt.of(Integer.bitCount(row.mask)));
    }
    private static void set(LivePlayWorld world,BlockPos at,int state)throws IOException{
        if(world.state(at).orElseThrow()!=state)check(world.replace(at,state,3).isPresent(),"source edit");
    }
    private static void packet(LiveBlockPublications.Packet p,BlockPos at){
        eq(p.dimension(),DIM);eq(p.effect(),new Vec3(at.x(),at.y(),at.z()));eq(p.radius(),64D);eq(p.except(),-1);
        check(Arrays.equals(p.body(),ByteBuffer.allocate(18).put((byte)48).putInt(1050).putLong(at.pack()).putInt(0).put((byte)0).array()),"native event bytes");
    }
    private static void run()throws Exception{
        String assets=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(assets==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS/features.gz");return;}
        var facts=StockFluidFacts.open(Path.of(assets).resolve("features.gz"));
        var dir=Files.createTempDirectory("pending-loot-crafter");var disk=new Columns(dir);var age=new AtomicLong();
        var events=new ArrayList<BlockPos>();var transitions=new ArrayList<BlockPos>();
        try{
            for(int pass=0;pass<2;pass++){
                var wref=new LivePlayWorld[1];var bref=new LiveBlockUpdates[1];
                var pubs=new LiveBlockPublications();
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                    new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                        public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                        public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{bref[0].crafters.tick(cols);}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{wref[0].saveTicks(p,q,time,TICKS);}
                    },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        var q=calcite.world.BlockPos.unpack(e.block().packedPosition());var p=new BlockPos(q.x(),q.y(),q.z());int flags=wref[0].updateFlags();
                        if(StockEmptyCrafter.handles(e.block().stateId())){eq(flags,2);transitions.add(p);}
                        bref[0].changed(e,flags);
                    });wref[0]=world;world.bind(sim);
                    var noRng=new RandomGenerator(){public long nextLong(){throw new AssertionError("pending table must not consume RNG or unpack");}};
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),facts,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("loot/drop");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("wrong event route");}
                        public void eventFrom(BlockPos p,int id,int data,int except){
                            eq(id,1050);eq(data,0);eq(except,-1);events.add(p);pubs.levelEventFrom(DIM,p,id,data,except);
                        }
                        public void sound(BlockPos p,String id){throw new AssertionError("extra sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid");}
                    },noRng,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==0){
                        for(var row:ACTIVE)expect(world,row,false,false);
                        for(int i=0;i<4;i++){eq(world.blockEntity(GUARDS[i].p),Optional.of(guard(i)));eq(StockEmptyCrafter.signal(world,GUARDS[i].p,GUARDS[i].state(false)),OptionalInt.empty());}
                        blocks.analogChanged(ACTIVE.get(0).p);blocks.analogChanged(ACTIVE.get(1).p);blocks.analogChanged(ACTIVE.get(2).p);
                        age.set(1);sim.tickAt(true,1,0);
                        for(var row:ACTIVE){set(world,row.source(),POWER);expect(world,row,true,true);}
                        for(var row:GUARDS){set(world,row.source(),POWER);eq(world.state(row.p).orElseThrow(),row.state(false));check(!world.hasBlockTick(KIND,row.p),"unsupported pending row no trigger");}
                        age.set(2);sim.tickAt(true,2,0);
                        for(var e:COMP.entrySet()){eq(world.state(e.getKey()).orElseThrow(),e.getValue()>0?COMP_ON:COMP_OFF);eq(world.blockEntity(e.getKey()),Optional.of(comparator(e.getKey(),e.getValue())));}
                        for(int i=0;i<6;i++){var row=ACTIVE.get(i);set(world,row.source(),AIR);expect(world,row,false,true);}
                        age.set(3);sim.tickAt(true,3,0);
                        eq(events,List.of());eq(pubs.drain(),List.of());
                    }else{
                        for(int i=0;i<12;i++)expect(world,ACTIVE.get(i),i>=6,true);
                        for(var e:COMP.entrySet())eq(world.blockEntity(e.getKey()),Optional.of(comparator(e.getKey(),e.getValue())));
                        age.set(4);sim.tickAt(true,4,0);eq(events,List.of());
                        age.set(5);sim.tickAt(true,5,0);eq(events,ACTIVE.stream().map(Row::p).toList());
                        var packets=pubs.drain();eq(packets.size(),12);for(int i=0;i<12;i++)packet(packets.get(i),events.get(i));
                        for(int i=0;i<12;i++){var row=ACTIVE.get(i);expect(world,row,i>=6,true);check(!world.hasBlockTick(KIND,row.p),"one native empty failure");}
                        for(int i=6;i<12;i++)set(world,ACTIVE.get(i).source(),AIR);
                        for(var row:ACTIVE){set(world,row.source(),POWER);expect(world,row,true,true);}
                        age.set(9);sim.tickAt(true,9,0);eq(events.size(),24);packets=pubs.drain();eq(packets.size(),12);
                        for(int i=0;i<12;i++){packet(packets.get(i),events.get(12+i));expect(world,ACTIVE.get(i),true,true);}
                        for(int i=0;i<4;i++)eq(world.blockEntity(GUARDS[i].p),Optional.of(guard(i)));
                        for(var e:COMP.entrySet())eq(world.blockEntity(e.getKey()),Optional.of(comparator(e.getKey(),e.getValue())));
                    }
                }
                var doc=disk.read(COL).orElseThrow();var rows=((ListTag)doc.tag().children().get("block_entities")).elements();
                for(int i=0;i<12;i++)check(rows.contains(ACTIVE.get(i).changed(pass==1||i>=6)),"table, seed and untouched default fields preserved");
                var queue=TICKS.read(COL,doc.tag());eq(queue.blocks().size(),pass==0?12:0);
                if(pass==0)for(var r:ACTIVE)check(queue.blocks().contains(new ScheduledBlockTicks.Saved(KIND,r.p,2,0)),"exact pending due");
            }
            eq(transitions.size(),36);
        }finally{try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String[] args)throws Exception{
        matrix();run();
        System.out.println("stock pending-loot crafter: 6144 orientation/slot/default rows, 12 physical table+seed owners, 36 flags2 transitions, 24 native-format fail packets and cold timers, direct3/conductor9/zero comparator controls, no RNG/loot unpack, four guarded rows");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        final Path dir;
        Columns(Path dir){this.dir=dir;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}
            catch(NoSuchFileException e){return Optional.empty();}
        }
        void write(ChunkNbtDocument doc)throws IOException{
            var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);
            if(doc==null){
                var states=new LinkedHashMap<BlockPos,Integer>();var rows=new ArrayList<Tag>();
                for(var r:ACTIVE){states.put(r.p,r.state(false));rows.add(r.original());}
                for(int i=0;i<4;i++){states.put(GUARDS[i].p,GUARDS[i].state(false));rows.add(guard(i));}
                states.put(CONDUCTOR,STONE);
                for(var c:COMP.keySet()){states.put(c,COMP_OFF);states.put(c.offset(0,-1,0),STONE);rows.add(comparator(c,0));}
                doc=ChunkNbtDocument.createFull(p,0);
                for(int y=0;y<2;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    if(p.equals(COL))for(var e:states.entrySet()){var at=e.getKey();if(at.y()>>4==y)palette.set(at.x(),at.y()&15,at.z(),e.getValue());}
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(COL))f.put("block_entities",new ListTag(10,rows));
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var d=SavedChunkFeed.decodeStock(doc,BOUNDS);return Optional.of(new FreshStockLighting.Full(d.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException{
            check(permit.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical compare");write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean permit){throw new AssertionError("generation");}
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return true;}
    }
}
