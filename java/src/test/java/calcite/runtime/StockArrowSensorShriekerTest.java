package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.MovementShapeCatalog;
import calcite.game.PlayDiggingBinding;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Real saved projectile receipt -> ordinary sensor -> same-column non-summoning shrieker. */
public final class StockArrowSensorShriekerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos SENSOR=new BlockPos(8,6,8),SHRIEKER=new BlockPos(11,6,8);
    private static final UUID P=new UUID(1,2),ARROW=new UUID(7,1),MISSING=new UUID(7,2);
    private static final String DIM="minecraft:overworld";
    private static final CompoundTag EMPTY=new CompoundTag(Map.of("selector",new CompoundTag(Map.of("tick",new LongTag(-1))),"event_delay",new IntTag(0)));
    private static int state(String name,String... kv){
        var f=new LinkedHashMap<String,Tag>();for(int i=0;i<kv.length;i+=2)f.put(kv[i],new StringTag(kv[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(f))));
    }
    private static int sensor(String phase,int power){return state("sculk_sensor","sculk_sensor_phase",phase,"power",""+power,"waterlogged","false");}
    private static int shrieker(boolean summon,boolean shrieking){return state("sculk_shrieker","can_summon",""+summon,"shrieking",""+shrieking,"waterlogged","false");}
    private static CompoundTag event(String name,UUID source,Vec3 origin,float distance,boolean owner){
        var f=new LinkedHashMap<String,Tag>();f.put("game_event",new StringTag("minecraft:"+name));
        f.put("source",LiveItemEntities.uuidTag(source));if(owner)f.put("projectile_owner",LiveItemEntities.uuidTag(P));
        f.put("pos",new ListTag(6,List.of(new DoubleTag(origin.x()),new DoubleTag(origin.y()),new DoubleTag(origin.z()))));
        f.put("distance",new FloatTag(distance));return new CompoundTag(f);
    }
    private static CompoundTag current(CompoundTag event,int delay){
        return new CompoundTag(Map.of("selector",new CompoundTag(Map.of("tick",new LongTag(-1))),"event",event,"event_delay",new IntTag(delay)));
    }
    private static CompoundTag candidate(CompoundTag e,long now){
        return new CompoundTag(Map.of("selector",new CompoundTag(Map.of("event",e,"tick",new LongTag(now))),"event_delay",new IntTag(0)));
    }
    private static CompoundTag row(BlockPos p,CompoundTag listener,int value){
        boolean sensor=p.equals(SENSOR);
        return new CompoundTag(Map.of("id",new StringTag("minecraft:"+(sensor?"sculk_sensor":"sculk_shrieker")),
            "x",new IntTag(p.x()),"y",new IntTag(p.y()),"z",new IntTag(p.z()),"listener",listener,
            sensor?"last_vibration_frequency":"warning_level",new IntTag(value)));
    }
    private static final CompoundTag TENDRILS=event("sculk_sensor_tendrils_clicking",ARROW,new Vec3(8.5,6.5,8.5),3F,true);
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static int block(ChunkNbtDocument doc,BlockPos p)throws IOException{
        return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(p.x(),p.y(),p.z());
    }
    private static void expect(LivePlayWorld w,BlockPos p,int state,CompoundTag listener,int value){
        eq(w.state(p).orElseThrow(),state);eq(w.blockEntity(p).orElseThrow(),row(p,listener,value));
    }
    private static void physical(Columns disk,int source,int target,CompoundTag sender,CompoundTag receiver)throws Exception{
        var doc=disk.read(CENTER).orElseThrow();eq(block(doc,SENSOR),source);eq(block(doc,SHRIEKER),target);
        eq(doc.tag().children().get("block_entities"),new ListTag(10,List.of(sender,receiver)));
    }
    private static void run(String mode)throws Exception{
        boolean live=mode.equals("liveCold"),expired=mode.equals("expired"),failure=mode.equals("failure"),
                accepted=live||expired||failure,summon=mode.equals("summon");
        boolean wrong=mode.equals("wrongContact");
        var sourceEvent=event("projectile_land",mode.equals("missing")?MISSING:ARROW,
                wrong?new Vec3(5.5,6.5,8.5):new Vec3(4.5,6.5,8.5),wrong?3F:4F,false);
        var sourceListener=current(sourceEvent,1);
        var targetListener=mode.equals("busy")?current(TENDRILS,1):EMPTY;
        int off=sensor("inactive",0),armed=shrieker(summon,false),active=sensor("active",8);
        var root=Files.createTempDirectory("stock-arrow-sensor-shrieker");var disk=new Columns(root.resolve("region"),sourceListener,targetListener,armed,
                mode.equals("wool"),wrong);
        var store=new ItemEntityAnvil(root.resolve("entities"));
        store.initializeIfAbsent(CENTER,List.of(StockEmbeddedArrowSourceTest.row(1,P,new Vec3(4.5,6.25,8.5),live?100:1199,7)),0,()->{});
        var age=new AtomicLong();var draws=new AtomicInteger();var order=new ArrayList<String>();var pubs=new LiveBlockPublications();
        var random=new java.util.Random(1){@Override public float nextFloat(){draws.incrementAndGet();return .25f;}};
        int passes=accepted?(live?3:2):1;
        try{
            for(int pass=0;pass<passes;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var vref=new LiveSavedVibrations[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                        new TicketedStockSimulation.Hooks(){
                            public void block(calcite.game.ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                            public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                            public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{vref[0].tick(cols);}
                            public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                        },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,edit->{
                        if(edit.block()==null)return;
                        var at=calcite.world.BlockPos.unpack(edit.block().packedPosition());var p=new BlockPos(at.x(),at.y(),at.z());
                        order.add((p.equals(SENSOR)?"sensor":"shrieker")+wref[0].updateFlags());
                        bref[0].changed(edit,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                        public void event(BlockPos p,int id,int data){
                            eq(p,SHRIEKER);eq(id,3007);eq(data,0);
                            check(wref[0].hasBlockTick(bref[0].blockKind(armed),SHRIEKER),"shrieker deadline before event");
                            order.add("shriek");pubs.levelEvent(DIM,p,id,data);
                        }
                        public void sound(BlockPos p,String id){throw new AssertionError("direct sound");}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){
                            eq(p,SENSOR);eq(volume,1f);eq(pitch,.85f);
                            order.add(id.endsWith("_stop")?"stopSound":"click");
                        }
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid");}
                    },random,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    var v=new LiveSavedVibrations(level,world,blocks);vref[0]=v;
                    v.feedback((from,to,delay)->{
                        order.add((to.equals(SENSOR)?"sourceParticle":"targetParticle")+delay);return true;
                    });
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    var items=new LiveItemEntities(new LiveItemPhysics(level,MovementShapeCatalog.builtin(),0,32,null,true,true),
                            store,new AtomicInteger()::incrementAndGet,()->new UUID(8,1));
                    items.activate(CENTER);v.arrowSources(items,Set.of(P));
                    if(pass==0){
                        items.tick(List.of(CENTER),1,2);items.flush(1,()->{});eq(store.read(CENTER).entities().size(),live?1:0);
                        age.set(1);
                        if(failure){
                            disk.refuse.set(true);sim.tickAt(false,1,0);
                            try{v.tickRow(SENSOR.chunk(),row(SENSOR,sourceListener,5));throw new AssertionError("injected fail");}
                            catch(IOException expected){check(expected.getMessage().contains("pair refusal"),"physical refusal");}
                            physical(disk,off,armed,row(SENSOR,sourceListener,5),row(SHRIEKER,EMPTY,3));
                            eq(order,List.of());eq(draws.get(),0);
                            check(!world.hasBlockTick(blocks.blockKind(off),SENSOR),"no timer on failure");
                            disk.refuse.set(false);world.flush();
                        }else sim.tickAt(true,1,0);
                        if(!accepted){
                            physical(disk,off,armed,row(SENSOR,sourceListener,5),row(SHRIEKER,targetListener,3));
                            eq(order,List.of());eq(draws.get(),0);continue;
                        }
                        expect(world,SENSOR,active,EMPTY,2);expect(world,SHRIEKER,armed,candidate(TENDRILS,1),3);
                        physical(disk,active,armed,row(SENSOR,EMPTY,2),row(SHRIEKER,candidate(TENDRILS,1),3));
                        eq(order,List.of("sourceParticle1","sensor3","click"));eq(draws.get(),1);
                        if(live)continue; // close/reopen with a live physical source and saved selector
                    }
                    if(pass==0&&!live||pass==1&&live){
                        expect(world,SENSOR,active,EMPTY,2);expect(world,SHRIEKER,armed,candidate(TENDRILS,1),3);
                        order.clear();for(int tick=2;tick<=4;tick++){
                            items.tick(List.of(CENTER),tick,2);age.set(tick);sim.tickAt(true,tick,0);
                            if(tick<4)expect(world,SHRIEKER,armed,current(TENDRILS,4-tick),3);
                        }
                        expect(world,SHRIEKER,shrieker(false,true),EMPTY,0);
                        eq(order,List.of("targetParticle3","targetParticle3","shrieker2","shriek"));
                        var effects=pubs.drain();eq(effects.size(),1);
                        check(Arrays.equals(effects.getFirst().body(),PlayDiggingBinding.levelEvent(3007,SHRIEKER,0,false)),"native shriek packet");
                        items.flush(4,()->{});
                        continue;
                    }
                    if(accepted){
                        expect(world,SHRIEKER,shrieker(false,true),EMPTY,0);
                        order.clear();age.set(30);sim.tickAt(true,30,0);expect(world,SENSOR,active,EMPTY,2);
                        age.set(31);sim.tickAt(true,31,0);expect(world,SENSOR,sensor("cooldown",0),EMPTY,2);
                        age.set(41);sim.tickAt(true,41,0);expect(world,SENSOR,off,EMPTY,2);
                        age.set(93);sim.tickAt(true,93,0);expect(world,SHRIEKER,shrieker(false,true),EMPTY,0);
                        age.set(94);sim.tickAt(true,94,0);expect(world,SHRIEKER,armed,EMPTY,0);
                        eq(order,List.of("sensor3","sensor3","stopSound","shrieker3"));eq(draws.get(),2);
                    }
                }
            }
        }finally{try(var fs=Files.walk(root)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String[] args)throws Exception{
        for(var mode:List.of("expired","liveCold","failure","wrongContact","missing","wool","summon","busy"))run(mode);
        System.out.println("ordinary stone-source arrow saved receipt → sensor frequency2/power8 → tendrils frequency0/owner selector → shriek, retained and live cold source, atomic disk retry, 30/10/90 exact turns, five refusal cases");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;private final CompoundTag source,target;private final int shrieker;private final boolean wool,extraStone;
        private final AtomicBoolean refuse=new AtomicBoolean();
        Columns(Path dir,CompoundTag source,CompoundTag target,int shrieker,boolean wool,boolean extraStone)throws IOException{
            this.dir=Files.createDirectories(dir);this.source=source;this.target=target;this.shrieker=shrieker;this.wool=wool;this.extraStone=extraStone;
        }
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
                doc=ChunkNbtDocument.createFull(p,0);
                for(int y=0;y<2;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    if(p.equals(CENTER)&&y==0){
                        palette.set(SENSOR.x(),SENSOR.y(),SENSOR.z(),sensor("inactive",0));
                        palette.set(SHRIEKER.x(),SHRIEKER.y(),SHRIEKER.z(),shrieker);
                        palette.set(4,6,8,state("stone"));if(extraStone)palette.set(5,6,8,state("stone"));
                        if(wool)palette.set(9,6,8,state("white_wool"));
                    }
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(CENTER))f.put("block_entities",new ListTag(10,List.of(row(SENSOR,source,5),row(SHRIEKER,target,3))));
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical compare");
            if(p.equals(CENTER)&&refuse.get()&&block(after,SENSOR)==sensor("active",8))throw new IOException("pair refusal");
            write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean ok){throw new AssertionError("generation");}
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
