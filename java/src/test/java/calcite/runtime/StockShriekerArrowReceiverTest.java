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

/** Physical saved tendrils carried by an already-expired ordinary arrow. */
public final class StockShriekerArrowReceiverTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos POS=new BlockPos(8,6,8);
    private static final UUID P=new UUID(1,2),Q=new UUID(1,3),ARROW=new UUID(7,1);
    private static final String DIM="minecraft:overworld";
    private static final CompoundTag EMPTY=new CompoundTag(Map.of("selector",new CompoundTag(Map.of("tick",new LongTag(-1))),"event_delay",new IntTag(0)));
    private static int shrieker(boolean summon,boolean shrieking){
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_shrieker"),
                "properties",new CompoundTag(Map.of("can_summon",new StringTag(""+summon),"shrieking",new StringTag(""+shrieking),"waterlogged",new StringTag("false"))))));
    }
    private static CompoundTag event(String name,UUID source,UUID owner){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("game_event",new StringTag("minecraft:"+name));fields.put("distance",new FloatTag(3));
        fields.put("pos",new ListTag(6,List.of(new DoubleTag(5.5),new DoubleTag(6.5),new DoubleTag(8.5))));
        fields.put("source",LiveItemEntities.uuidTag(source));if(owner!=null)fields.put("projectile_owner",LiveItemEntities.uuidTag(owner));
        return new CompoundTag(fields);
    }
    private static CompoundTag listener(CompoundTag event,int delay){
        return new CompoundTag(Map.of("selector",new CompoundTag(Map.of("tick",new LongTag(-1))),
                "event",event,"event_delay",new IntTag(delay)));
    }
    private static CompoundTag row(CompoundTag listener,int warning){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_shrieker"),"x",new IntTag(POS.x()),"y",new IntTag(POS.y()),
                "z",new IntTag(POS.z()),"warning_level",new IntTag(warning),"listener",listener));
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void eq(Object a,Object b){check(Objects.equals(a,b),a+" != "+b);}
    private static void receipt(LivePlayWorld w,int state,CompoundTag listener,int warning){
        eq(w.state(POS).orElseThrow(),state);eq(w.blockEntity(POS).orElseThrow(),row(listener,warning));
    }
    private static int block(ChunkNbtDocument doc)throws IOException{
        return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(POS.x(),POS.y(),POS.z());
    }
    private static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static CompoundTag sourceRow(String family,String mode)throws Exception{
        if(family.equals("arrow"))return StockEmbeddedArrowSourceTest.row(1,P,new Vec3(4.5,6.25,8.5),1199,7);
        var f=new LinkedHashMap<String,Tag>();
        f.put("UUID",LiveItemEntities.uuidTag(ARROW));f.put("Pos",vec(new Vec3(3.5,6.5,8.5)));f.put("Motion",vec(new Vec3(1,0,0)));
        f.put("NoGravity",new ByteTag((byte)1));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        switch(family){
            case "item","pickup"->{f.put("id",new StringTag("minecraft:item"));
                f.put("Item",new CompoundTag(Map.of("id",new StringTag("minecraft:stone"),"count",new IntTag(1))));
                f.put("Motion",vec(new Vec3(0,0,0)));f.put("Age",new ShortTag((short)(family.equals("pickup")?0:5999)));
                f.put("PickupDelay",new ShortTag((short)0));f.put("Health",new ShortTag((short)5));
                if(!mode.equals("unowned"))f.put("Thrower",LiveItemEntities.uuidTag(P));
                // ItemEntity.getOwner for vibration is Thrower, NOT pickup Owner.
                if(!family.equals("pickup"))f.put("Owner",LiveItemEntities.uuidTag(Q));
            }
            case "snowball"->{f.put("id",new StringTag("minecraft:snowball"));f.put("Owner",LiveItemEntities.uuidTag(P));
                f.put("Item",new CompoundTag(Map.of("id",new StringTag("minecraft:snowball"),"count",new IntTag(1))));}
            case "rocket"->{f.putAll(GoneRocketSourceTest.row(1,P,false,3,3).children());f.put("Pos",vec(new Vec3(3.5,6.5,8.5)));}
            case "fireball"->{f.putAll(GoneSmallFireballSourceTest.row(1,P).children());f.put("Pos",vec(new Vec3(3.5,6.5,8.5)));}
            default->throw new AssertionError(family);
        }
        return new CompoundTag(f);
    }
    private static List<?> sources(LiveItemEntities items,String family,long time,Set<UUID> online){
        return switch(family){case "arrow"->items.responsibleArrowSources(time,online);case "item","pickup"->items.responsibleItemSources(time,online);
            case "snowball"->items.responsibleSnowballSources(time,online);case "rocket"->items.responsibleFireworkSources(time,online);
            case "fireball"->items.responsibleSmallFireballSources(time,online);default->throw new AssertionError(family);};
    }
    private static void run(String mode,String family)throws Exception{
        boolean good=mode.equals("good"),fail=mode.equals("failure"),late=mode.equals("late"),candidate=mode.equals("candidate"),
                accepted=good||fail||late||candidate,summon=mode.equals("summoning");
        int arrival=late?100:candidate?3:2;
        CompoundTag e=event(mode.equals("wrongEvent")?"projectile_land":"sculk_sensor_tendrils_clicking",
                mode.equals("unknown")?new UUID(9,1):ARROW,mode.equals("wrongOwner")?Q:candidate&&!family.equals("item")&&!family.equals("pickup")?P:null);
        int initial=shrieker(summon,false);
        var original=candidate?new CompoundTag(Map.of("selector",new CompoundTag(Map.of("event",e,"tick",new LongTag(0))),"event_delay",new IntTag(0)))
                :listener(e,good?2:1);
        var dir=Files.createTempDirectory("stock-shrieker-arrow");var disk=new Columns(dir.resolve("region"),initial,original);
        var itemDisk=new ItemEntityAnvil(dir.resolve("entities"));
        itemDisk.initializeIfAbsent(CENTER,List.of(sourceRow(family,mode)),0,()->{});
        var age=new AtomicLong();var order=new ArrayList<String>();var events=new LiveBlockPublications();
        var rng=new java.util.Random(0){@Override public long nextLong(){throw new AssertionError("native non-summoning no RNG");}
            @Override public float nextFloat(){throw new AssertionError("native non-summoning no RNG");}};
        try{
            for(int pass=0;pass<(accepted?2:1);pass++){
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
                        order.add("flags"+wref[0].updateFlags());bref[0].changed(edit,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drop");}
                        public void event(BlockPos p,int id,int data){
                            eq(p,POS);eq(id,3007);eq(data,0);order.add("event");
                            check(wref[0].hasBlockTick(bref[0].blockKind(initial),POS),"deadline queued before shriek event");
                            events.levelEvent(DIM,p,id,data);
                        }
                        public void sound(BlockPos p,String id){throw new AssertionError("sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid edit");}
                    },rng,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    var v=new LiveSavedVibrations(level,world,blocks);vref[0]=v;
                    v.feedback((from,to,delay)->{eq(to,POS);order.add("particle"+delay);return true;});
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    var items=new LiveItemEntities(new LiveItemPhysics(level,MovementShapeCatalog.builtin(),0,32,null,true,true),
                            itemDisk,new AtomicInteger()::incrementAndGet,()->new UUID(8,1));
                    items.activate(CENTER);
                    v.arrowSources(items,mode.equals("offline")?Set.of():Set.of(P));
                    if(pass==0){
                        // Source expires/collides or is truly picked up, before reception and physical save.
                        var live=sources(items,family,0,Set.of(P));eq(live.size(),mode.equals("unowned")?0:1);
                        if(family.equals("pickup")){
                            age.set(1);var inventory=new calcite.game.PlayerInventory<calcite.wire.ScalarItemStacks.Stack>();
                            eq(items.pickup(Q,new calcite.game.Aabb(3,6,8,4,7,9),inventory,0),1);
                        }else items.tick(List.of(CENTER),1,2);
                        items.flush(1,()->{});eq(itemDisk.read(CENTER).entities(),List.of());
                        eq(sources(items,family,100,Set.of(P)),live);eq(sources(items,family,101,Set.of(P)),List.of());
                        eq(sources(items,family,100,Set.of(Q)),List.of());
                        var cold=new LiveItemEntities(new LiveItemPhysics(level,MovementShapeCatalog.builtin(),0,32,null,true,true),
                                new ItemEntityAnvil(dir.resolve("entities")),new AtomicInteger()::incrementAndGet,UUID::randomUUID);
                        cold.activate(CENTER);eq(sources(cold,family,100,Set.of(P)),List.of());
                        if(good){age.set(1);sim.tickAt(true,1,0);receipt(world,initial,listener(e,1),3);eq(order,List.of("particle2"));}
                        if(candidate){
                            age.set(1);sim.tickAt(true,1,0);receipt(world,initial,listener(e,2),3);eq(order,List.of("particle3","particle3"));
                            age.set(2);sim.tickAt(true,2,0);receipt(world,initial,listener(e,1),3);
                        }
                        age.set(mode.equals("expired")?101:arrival);
                        if(fail){
                            // Before the attempted arrival, the physical state and listener were still idle.
                            disk.refuse.set(true);
                            sim.tickAt(false,2,0);
                            try{v.tickRow(POS.chunk(),row(original,3));throw new AssertionError("expected injected save refusal");}
                            catch(IOException expected){check(expected.getMessage().contains("atomic shrieker refusal"),"actual physical refusal");}
                            var old=disk.read(CENTER).orElseThrow();
                            eq(block(old),initial);eq(old.tag().children().get("block_entities"),new ListTag(10,List.of(row(original,3))));
                            eq(order,List.of());check(events.drain().isEmpty(),"no outgoing effects on failed save");
                            check(!world.hasBlockTick(blocks.blockKind(initial),POS),"no deadline before commit");
                            disk.refuse.set(false);world.flush();
                        }else sim.tickAt(true,age.get(),0);
                        if(accepted){
                            receipt(world,shrieker(false,true),EMPTY,0);
                            eq(order,good?List.of("particle2","flags2","event"):candidate?
                                    List.of("particle3","particle3","flags2","event"):List.of("particle1","flags2","event"));
                            var p=events.drain();eq(p.size(),1);check(Arrays.equals(p.getFirst().body(),PlayDiggingBinding.levelEvent(3007,POS,0,false)),"native 3007 packet");
                            var doc=disk.read(CENTER).orElseThrow();eq(block(doc),shrieker(false,true));eq(doc.tag().children().get("block_entities"),new ListTag(10,List.of(row(EMPTY,0))));
                        }else{
                            receipt(world,initial,original,3);eq(order,List.of());check(events.drain().isEmpty(),"refused no event");
                            check(!world.hasBlockTick(blocks.blockKind(initial),POS),"refused no deadline");
                        }
                    }else{
                        receipt(world,shrieker(false,true),EMPTY,0);
                        check(world.hasBlockTick(blocks.blockKind(initial),POS),"saved +90 timer");
                        order.clear();age.set(arrival+89);sim.tickAt(true,age.get(),0);receipt(world,shrieker(false,true),EMPTY,0);eq(order,List.of());
                        age.set(arrival+90);sim.tickAt(true,age.get(),0);receipt(world,initial,EMPTY,0);eq(order,List.of("flags3"));check(events.drain().isEmpty(),"ordinary shutoff quiet");
                    }
                }
                var doc=disk.read(CENTER).orElseThrow();var ticks=TICKS.read(CENTER,doc.tag());
                if(accepted&&pass==0){
                    eq(ticks.blocks().size(),1);eq(ticks.blocks().getFirst().delay(),90);eq(ticks.blocks().getFirst().priority(),0);
                }else check(ticks.blocks().isEmpty(),"no outstanding shrieker tick");
            }
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String[] args)throws Exception{
        for(var mode:List.of("good","failure","late","candidate","offline","unknown","wrongOwner","wrongEvent","expired","summoning"))run(mode,"arrow");
        for(var mode:List.of("good","late","expired","offline","wrongOwner","unowned"))run(mode,"item");
        run("good","pickup");
        for(var family:List.of("snowball","rocket","fireball"))run("good",family);
        System.out.println("saved ordinary shrieker: retained arrow, expired item, actual pickup, snowball, free rocket and small fireball; ages 1/99 and selector, physical isolated frequency0 arrival, exact roster/owner refusals, atomic state/listener/warning, flags2 then 3007 and +90, flags3 quiet cold stop, storage retry exactly once");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;private final int initial;private final CompoundTag listener;
        private final AtomicBoolean refuse=new AtomicBoolean();
        Columns(Path dir,int initial,CompoundTag listener)throws IOException{this.dir=Files.createDirectories(dir);this.initial=initial;this.listener=listener;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}
            catch(NoSuchFileException missing){return Optional.empty();}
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
                        palette.set(POS.x(),POS.y(),POS.z(),initial);
                        palette.set(4,6,8,R.blockStates().decode(new StringTag("minecraft:stone")));
                    }
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(CENTER))f.put("block_entities",new ListTag(10,List.of(row(listener,3))));
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical owner compare and save");
            if(p.equals(CENTER)&&refuse.get()&&block(after)==shrieker(false,true))throw new IOException("atomic shrieker refusal");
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
