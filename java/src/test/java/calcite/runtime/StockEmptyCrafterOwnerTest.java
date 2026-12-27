package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.FlowingFluid.Direction;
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

/** Real empty crafter trigger, stored flags, inherited countdown and failure packet. */
public final class StockEmptyCrafterOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";
    private static final String[] ORIENT={"down_east","down_north","down_south","down_west","up_east","up_north","up_south","up_west","east_up","north_up","south_up","west_up"};
    private static final int POWER=state("redstone_block"),STONE=state("stone"),AIR=state("air"),KIND=state("crafter");
    private static final BlockPos BUSY=new BlockPos(4,22,4),FINISH=new BlockPos(11,22,4),SILENT=new BlockPos(4,22,11);
    private record Crafter(BlockPos p,String orientation,int mask,boolean triggered,boolean crafting,int left){
        int state(boolean t,boolean c){return crafter(orientation,t,c);}
        int state(){return state(triggered,crafting);}
        CompoundTag row(boolean t,int l){return StockEmptyCrafterOwnerTest.row(p,mask,t,l);}
        BlockPos source(){return p.offset(0,0,-1);}
    }
    private static List<Crafter> rows(){
        var out=new ArrayList<Crafter>();for(int i=0;i<12;i++)out.add(new Crafter(new BlockPos(4+(i%2)*7,4+(i/4)*6,4+(i%4/2)*7),
                ORIENT[i],i==0?7:(1<<(i%9))-1,false,false,0));return List.copyOf(out);
    }
    private static final List<Crafter> ACTIVE=rows();
    private static final List<Crafter> TIMERS=List.of(new Crafter(BUSY,"north_up",0,true,true,3),
            new Crafter(FINISH,"east_up",1,false,true,2),new Crafter(SILENT,"up_north",3,false,false,1));
    private static final List<Crafter> GUARDS=List.of(new Crafter(new BlockPos(11,22,11),"west_up",0,false,false,0),
            new Crafter(new BlockPos(4,28,4),"down_east",0,false,false,0),new Crafter(new BlockPos(11,28,4),"up_south",0,false,false,0),
            new Crafter(new BlockPos(4,28,11),"south_up",0,false,false,0),new Crafter(new BlockPos(11,28,11),"down_west",0,false,false,0));
    private static final BlockPos COMP=ACTIVE.getFirst().p.offset(-1,0,0);
    private static final int COMP_OFF=state("comparator","facing","east","mode","compare","powered","false"),
            COMP_ON=state("comparator","facing","east","mode","compare","powered","true");
    private static int state(String name,String... kv){
        var f=new LinkedHashMap<String,Tag>();for(int i=0;i<kv.length;i+=2)f.put(kv[i],new StringTag(kv[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(f))));
    }
    private static int crafter(String orientation,boolean triggered,boolean crafting){return state("crafter","orientation",orientation,"triggered",""+triggered,"crafting",""+crafting);}
    private static int[] slots(int mask){return java.util.stream.IntStream.range(0,9).filter(i->(mask&(1<<i))!=0).toArray();}
    private static CompoundTag row(BlockPos p,int mask,boolean t,int left){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:crafter"));f.put("x",new IntTag(p.x()));
        f.put("y",new IntTag(p.y()));f.put("z",new IntTag(p.z()));f.put("Items",new ListTag(0,List.of()));
        f.put("disabled_slots",new IntArrayTag(slots(mask)));f.put("triggered",new IntTag(t?1:0));f.put("crafting_ticks_remaining",new IntTag(left));
        return new CompoundTag(f);
    }
    private static CompoundTag guard(int index){
        var c=GUARDS.get(index);var f=new LinkedHashMap<>(c.row(false,0).children());
        switch(index){
            case 0->f.put("Items",new ListTag(10,List.of(new CompoundTag(Map.of("Slot",new ByteTag((byte)1),"id",new StringTag("minecraft:stick"),"count",new IntTag(1))))));
            case 1->{f.put("LootTable",new StringTag("minecraft:chests/simple_dungeon"));f.put("LootTableSeed",new IntTag(1));}
            case 2->f.put("custom_name",new StringTag("opaque"));
            case 3->f.put("triggered",new StringTag("0"));
            case 4->f.put("crafting_ticks_remaining",new IntTag(7));
        }
        return new CompoundTag(f);
    }
    private static CompoundTag comparator(int output){return new CompoundTag(Map.of("id",new StringTag("minecraft:comparator"),"x",new IntTag(COMP.x()),
            "y",new IntTag(COMP.y()),"z",new IntTag(COMP.z()),"OutputSignal",new IntTag(output)));}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static void matrix(){
        var p=ACTIVE.getFirst().p;int n=0;
        for(String orientation:ORIENT)for(int mask=0;mask<512;mask++)for(boolean triggered:new boolean[]{false,true}){
            var r=row(p,mask,triggered,0);eq(StockEmptyCrafter.disabled(r),Integer.bitCount(mask));
            check(StockEmptyCrafter.canonical(p,crafter(orientation,triggered,false),r),"canonical empty crafter");
            check(!StockEmptyCrafter.canonical(p,crafter(orientation,!triggered,false),r),"wrong saved triggered");n++;
        }
        eq(n,12288);
        var bare=new CompoundTag(Map.of("id",new StringTag("minecraft:crafter"),"x",new IntTag(p.x()),"y",new IntTag(p.y()),"z",new IntTag(p.z())));
        check(StockEmptyCrafter.canonical(p,crafter("north_up",false,false),bare),"fresh empty default row");
        eq(StockEmptyCrafter.disabled(bare),0);eq(StockEmptyCrafter.remaining(bare),0);
        check(!StockEmptyCrafter.canonical(p,crafter("north_up",true,false),bare),"fresh default row not triggered");
    }
    private record Edit(BlockPos p,int state,int flags){}
    private static void expect(LivePlayWorld w,Crafter c,boolean t,boolean crafting,int left){
        eq(w.state(c.p).orElseThrow(),c.state(t,crafting));eq(w.blockEntity(c.p),Optional.of(c.row(t,left)));
        eq(StockEmptyCrafter.signal(w,c.p,c.state(t,crafting)),OptionalInt.of(Integer.bitCount(c.mask)));
    }
    private static void set(LivePlayWorld w,BlockPos p,int s)throws IOException{
        if(w.state(p).orElseThrow()!=s)check(w.replace(p,s,3).isPresent(),"actual source edit "+p);
    }
    private static void packet(LiveBlockPublications.Packet p,BlockPos at){
        eq(p.dimension(),DIM);eq(p.effect(),new Vec3(at.x(),at.y(),at.z()));eq(p.radius(),64D);eq(p.except(),-1);
        var data=ByteBuffer.allocate(18).put((byte)48).putInt(1050).putLong(at.pack()).putInt(0).put((byte)0).array();
        check(Arrays.equals(p.body(),data),"native failure event data");
        eq(LiveBlockPublications.packetsFor(List.of(p),(d,c,l)->true,(d,location,r)->false).size(),0);
        eq(LiveBlockPublications.packetsFor(List.of(p),(d,c,l)->false,(d,location,r)->true).size(),1);
    }
    private static void run()throws Exception{
        String assets=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(assets==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS/features.gz");return;}
        var facts=StockFluidFacts.open(Path.of(assets).resolve("features.gz"));
        var dir=Files.createTempDirectory("stock-empty-crafter");var disk=new Columns(dir);var age=new AtomicLong();
        var events=new ArrayList<BlockPos>();var edits=new ArrayList<Edit>();
        try{
            for(int pass=0;pass<2;pass++){
                var wref=new LivePlayWorld[1];var bref=new LiveBlockUpdates[1];var stations=new LiveStockStations[1];
                var pubs=new LiveBlockPublications();
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                    new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                        public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                        public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{stations[0].tick(cols,null,null,null,null,null,bref[0].crafters);}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{wref[0].saveTicks(p,q,time,TICKS);}
                    },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;var q=calcite.world.BlockPos.unpack(e.block().packedPosition());var p=new BlockPos(q.x(),q.y(),q.z());int flags=wref[0].updateFlags();
                        edits.add(new Edit(p,e.block().stateId(),flags));bref[0].changed(e,flags);
                        if(StockEmptyCrafter.handles(e.block().stateId())&&flags==2&&R.commandText(e.block().stateId()).contains("triggered=true"))
                            check(wref[0].hasBlockTick(KIND,p),"rising trigger schedules before outward flags2");
                    });wref[0]=world;world.bind(sim);
                    var noRandom=new RandomGenerator(){public long nextLong(){throw new AssertionError("empty crafter random draw");}};
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),facts,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("incorrect center event route");}
                        public void eventFrom(BlockPos p,int id,int data,int except){
                            eq(id,1050);eq(data,0);eq(except,-1);events.add(p);pubs.levelEventFrom(DIM,p,id,data,except);
                        }
                        public void sound(BlockPos p,String id){throw new AssertionError("extra sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid");}
                    },noRandom,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    stations[0]=new LiveStockStations(world,level,blocks,null);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==0){
                        for(var c:ACTIVE)expect(world,c,false,false,0);
                        for(var c:TIMERS)expect(world,c,c.triggered,c.crafting,c.left);
                        for(int i=0;i<GUARDS.size();i++)eq(world.blockEntity(GUARDS.get(i).p),Optional.of(guard(i)));
                        var quasi=ACTIVE.get(1);set(world,quasi.p.offset(1,1,0),POWER);set(world,quasi.p.offset(0,-1,0),STONE);
                        expect(world,quasi,false,false,0);check(!world.hasBlockTick(KIND,quasi.p),"no dispenser quasi-power for crafter");
                        set(world,quasi.p.offset(1,1,0),AIR);
                        blocks.analogChanged(ACTIVE.getFirst().p);
                        age.set(1);sim.tickAt(true,1,0);
                        expect(world,TIMERS.get(0),true,true,2);expect(world,TIMERS.get(1),false,true,1);expect(world,TIMERS.get(2),false,false,0);
                        set(world,TIMERS.get(0).source(),AIR);expect(world,TIMERS.get(0),false,false,2);
                        var first=ACTIVE.getFirst();disk.refuse=true;
                        try{set(world,first.source(),POWER);throw new AssertionError("expected crafter physical failure");}
                        catch(UncheckedIOException e){check(e.getCause().getMessage().contains("crafter rise refusal"),"actual refusal");}
                        var saved=disk.read(COL).orElseThrow();eq(SavedChunkFeed.decodeStock(saved,BOUNDS).world().block(first.p.x(),first.p.y(),first.p.z()),first.state());
                        check(((ListTag)saved.tag().children().get("block_entities")).elements().contains(first.row(false,0)),"physical row not prematurely triggered");
                        check(!world.hasBlockTick(KIND,first.p),"no premature pulse");eq(events,List.of());disk.refuse=false;
                        world.flush();expect(world,first,true,false,0);world.flush();check(world.hasBlockTick(KIND,first.p),"retry schedules exactly once");
                        for(var c:ACTIVE.subList(1,12)){set(world,c.source(),POWER);expect(world,c,true,false,0);}
                        for(var c:GUARDS){set(world,c.source(),POWER);eq(world.state(c.p).orElseThrow(),c.state());check(!world.hasBlockTick(KIND,c.p),"guard no pulse");}
                        age.set(2);sim.tickAt(true,2,0);expect(world,TIMERS.get(0),false,false,1);expect(world,TIMERS.get(1),false,false,0);
                        eq(world.state(COMP).orElseThrow(),COMP_ON);eq(world.blockEntity(COMP),Optional.of(comparator(3)));
                        for(int i=0;i<6;i++){var c=ACTIVE.get(i);set(world,c.source(),AIR);expect(world,c,false,false,0);check(world.hasBlockTick(KIND,c.p),"falling retains scheduled pulse");}
                        age.set(3);sim.tickAt(true,3,0);expect(world,TIMERS.get(0),false,false,0);eq(events,List.of());eq(pubs.drain(),List.of());
                    }else{
                        for(int i=0;i<12;i++)expect(world,ACTIVE.get(i),i>=6,false,0);
                        for(var c:TIMERS)expect(world,c,false,false,0);
                        eq(world.state(COMP).orElseThrow(),COMP_ON);eq(world.blockEntity(COMP),Optional.of(comparator(3)));
                        age.set(4);sim.tickAt(true,4,0);eq(events,List.of());eq(pubs.drain(),List.of());
                        age.set(5);sim.tickAt(true,5,0);eq(events,ACTIVE.stream().map(Crafter::p).toList());
                        var packets=pubs.drain();eq(packets.size(),12);for(int i=0;i<12;i++)packet(packets.get(i),events.get(i));
                        for(int i=0;i<12;i++){var c=ACTIVE.get(i);expect(world,c,i>=6,false,0);check(!world.hasBlockTick(KIND,c.p),"one empty failure per pulse");}
                        for(int i=6;i<12;i++)set(world,ACTIVE.get(i).source(),AIR);
                        for(var c:ACTIVE){set(world,c.source(),POWER);expect(world,c,true,false,0);}
                        age.set(8);sim.tickAt(true,8,0);eq(events.size(),12);
                        age.set(9);sim.tickAt(true,9,0);eq(events.size(),24);
                        packets=pubs.drain();eq(packets.size(),12);for(int i=0;i<12;i++)packet(packets.get(i),events.get(12+i));
                        for(var c:ACTIVE){expect(world,c,true,false,0);check(!world.hasBlockTick(KIND,c.p),"no repeated held-high failure");}
                        for(int i=0;i<GUARDS.size();i++){var c=GUARDS.get(i);eq(world.blockEntity(c.p),Optional.of(guard(i)));eq(world.state(c.p).orElseThrow(),c.state());}
                    }
                }
                var persisted=disk.read(COL).orElseThrow();var queue=TICKS.read(COL,persisted.tag());eq(queue.blocks().size(),pass==0?12:0);
                if(pass==0)for(var c:ACTIVE)check(queue.blocks().contains(new ScheduledBlockTicks.Saved(KIND,c.p,2,0)),"physical exact remaining due");
            }
            eq(edits.stream().filter(e->e.p.equals(FINISH)&&e.flags==3).toList(),List.of(new Edit(FINISH,TIMERS.get(1).state(false,false),3)));
            eq(edits.stream().filter(e->e.p.equals(BUSY)&&e.flags==2).toList(),List.of(new Edit(BUSY,TIMERS.get(0).state(false,false),2)));
            check(edits.stream().noneMatch(e->e.p.equals(SILENT)),"already noncrafting countdown has no block publication");
        }finally{try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String[] args)throws Exception{
        matrix();run();
        System.out.println("empty stock crafter: 12288 canonical orientation/slot/trigger rows, 12 actual powered orientations, 24 byte-exact failure packets over cold queue, physical retry and quasi refusal, 3 historical empty countdowns, real comparator3, five guards");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        final Path dir;boolean refuse;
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
                for(var c:ACTIVE){states.put(c.p,c.state());rows.add(c.row(false,0));}
                for(var c:TIMERS){states.put(c.p,c.state());rows.add(c.row(c.triggered,c.left));if(c.triggered)states.put(c.source(),POWER);}
                for(int i=0;i<GUARDS.size();i++){var c=GUARDS.get(i);states.put(c.p,c.state());rows.add(guard(i));}
                states.put(COMP,COMP_OFF);states.put(COMP.offset(0,-1,0),STONE);rows.add(comparator(0));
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
            check(permit.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical compare");
            var first=ACTIVE.getFirst();
            if(refuse&&p.equals(COL)&&SavedChunkFeed.decodeStock(after,BOUNDS).world().block(first.p.x(),first.p.y(),first.p.z())==first.state(true,false))
                throw new IOException("crafter rise refusal");
            write(after);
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
