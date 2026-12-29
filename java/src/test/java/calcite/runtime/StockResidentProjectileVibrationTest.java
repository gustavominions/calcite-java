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

/** Native exact entity-face source after a real harmless or damaging resident hit. */
public final class StockResidentProjectileVibrationTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);

    private static final UUID P=new UUID(1,2),ARROW=new UUID(7,1),MISSING=new UUID(7,2),VICTIM=new UUID(7,3);
    private static final Vec3 FACE=new Vec3(4.5-(double).9F*.5,6.5,8.5);
    private static final Vec3 BODY=new Vec3(4.5,6,8.5);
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
    private static CompoundTag row(BlockPos p,CompoundTag listener,int value,boolean sensor){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:"+(sensor?"sculk_sensor":"sculk_shrieker")),
            "x",new IntTag(p.x()),"y",new IntTag(p.y()),"z",new IntTag(p.z()),"listener",listener,
            sensor?"last_vibration_frequency":"warning_level",new IntTag(value)));
    }
    private static CompoundTag sensorRow(BlockPos p,CompoundTag listener,int v){return row(p,listener,v,true);}
    private static CompoundTag shriekerRow(BlockPos p,CompoundTag listener,int v){return row(p,listener,v,false);}
    private static Vec3 center(BlockPos p){return new Vec3(p.x()+.5,p.y()+.5,p.z()+.5);}
    private static float distance(Vec3 a,Vec3 b){double x=a.x()-b.x(),y=a.y()-b.y(),z=a.z()-b.z();return (float)Math.sqrt(x*x+y*y+z*z);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static int block(ChunkNbtDocument doc,BlockPos p)throws IOException{
        return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(p.x(),p.y(),p.z());
    }
    private static void expect(LivePlayWorld w,BlockPos p,int state,CompoundTag listener,int value){
        eq(w.state(p).orElseThrow(),state);eq(w.blockEntity(p).orElseThrow(),row(p,listener,value,R.commandText(state).startsWith("minecraft:sculk_sensor")));
    }
    private static void physical(Columns disk,int source,int target,CompoundTag sender,CompoundTag receiver)throws Exception{
        var doc=disk.read(CENTER).orElseThrow();eq(block(doc,disk.sensor),source);eq(block(doc,disk.shriekerPos),target);
        eq(doc.tag().children().get("block_entities"),new ListTag(10,List.of(sender,receiver)));
    }
    private static CompoundTag shot(String family,String mode)throws IOException{
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+family));
        f.put("UUID",LiveItemEntities.uuidTag(ARROW));
        if(!mode.equals("unowned")&&!mode.equals("headless-unowned"))f.put("Owner",LiveItemEntities.uuidTag(P));
        f.put("Pos",new ListTag(6,List.of(new DoubleTag(3.5),new DoubleTag(6.5),new DoubleTag(8.5))));
        f.put("Motion",new ListTag(6,List.of(new DoubleTag(1),new DoubleTag(0),new DoubleTag(0))));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        if(!mode.equals("firstShot"))f.put("HasBeenShot",new ByteTag((byte)1));
        f.put("NoGravity",new ByteTag((byte)1));f.put("LeftOwner",new ByteTag((byte)1));
        if(family.equals("snowball"))f.put("Item",StockItemData.toSavedPlay(new calcite.wire.ScalarItemStacks.Stack(StockItemData.id("minecraft:snowball"),1,List.of())));
        else f.put("acceleration_power",new DoubleTag(.1));
        return new CompoundTag(f);
    }
    private static CompoundTag cow(String family,String mode)throws IOException{
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:cow"));f.put("UUID",LiveItemEntities.uuidTag(VICTIM));
        f.put("Pos",new ListTag(6,List.of(new DoubleTag(4.5),new DoubleTag(6),new DoubleTag(8.5))));
        f.put("Motion",new ListTag(6,List.of(new DoubleTag(0),new DoubleTag(0),new DoubleTag(0))));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Health",new FloatTag(10));f.put("NoAI",new ByteTag((byte)1));f.put("NoGravity",new ByteTag((byte)1));
        f.put("PersistenceRequired",new ByteTag((byte)1));
        if(family.equals("small_fireball")&&!mode.startsWith("damage"))f.put("Invulnerable",new ByteTag((byte)1));
        return new CompoundTag(f);
    }
    private static void run(String family,String mode)throws Exception{
        boolean damage=mode.startsWith("damage"),landWins=mode.startsWith("damage-land"),failSecond=mode.equals("damage-land-retry"),
                failure=mode.equals("failure")||mode.endsWith("-retry"),quiet=mode.startsWith("headless"),
                opaque=mode.endsWith("opaque"),wool=mode.endsWith("wool"),offline=mode.endsWith("offline"),
                accepted=mode.equals("good")||failure||quiet||damage&&!opaque&&!wool&&!offline;
        var SENSOR=new BlockPos(landWins?2:8,6,8);var SHRIEKER=new BlockPos(landWins?5:11,6,8);
        float DIST=distance(FACE,center(SENSOR));float damageDist=distance(BODY,center(SENSOR));
        int travel=(int)(damage&&!landWins?damageDist:DIST),arrival=1+travel,shriekAt=arrival+3;
        int off=sensor("inactive",0),armed=shrieker(false,false),active=sensor("active",landWins?12:8);
        var TENDRILS=event("sculk_sensor_tendrils_clicking",ARROW,center(SENSOR),3F,true);
        var injury=event("entity_damage",VICTIM,BODY,damageDist,false);
        var dir=Files.createTempDirectory("stock-thrown-sensor-shrieker");
        var target=mode.equals("busy")?current(TENDRILS,1):EMPTY;
        var disk=new Columns(dir.resolve("region"),EMPTY,target,armed,wool,false,SENSOR,SHRIEKER);
        var store=new ItemEntityAnvil(dir.resolve("entities"));
        var roots=new ArrayList<CompoundTag>(List.of(cow(family,mode),shot(family,mode)));
        if(opaque)roots.add(new CompoundTag(Map.of("id",new StringTag("minecraft:armor_stand"),
                "UUID",LiveItemEntities.uuidTag(MISSING),"Pos",new ListTag(6,List.of(new DoubleTag(2),new DoubleTag(6),new DoubleTag(2))))));
        store.initializeIfAbsent(CENTER,roots,0,()->{});
        var age=new AtomicLong();var draws=new AtomicInteger();var order=new ArrayList<String>();var pubs=new LiveBlockPublications();
        var random=new Random(1){@Override public float nextFloat(){draws.incrementAndGet();return .25f;}};
        var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var vref=new LiveSavedVibrations[1];
        try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                new TicketedStockSimulation.Hooks(){
                    public void block(calcite.game.ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                    public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                    public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{vref[0].tick(cols);}
                    public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                },age::get)){
            var tickets=new ArrayList<TicketSavedData.Restored>();
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)tickets.add(new TicketSavedData.Restored(new ChunkPos(x,z),new Ticket(Type.FORCED,31)));
            level.restoreTickets(tickets);
            for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
            level.promoteWaitingBodies();level.settleBetweenTicks();
            var world=new LivePlayWorld(level,false,edit->{
                if(edit.block()==null)return;var at=calcite.world.BlockPos.unpack(edit.block().packedPosition());
                var p=new BlockPos(at.x(),at.y(),at.z());check(p.equals(SENSOR)||p.equals(SHRIEKER),"unexpected block edit "+p);
                order.add((p.equals(SENSOR)?"sensor":"shrieker")+wref[0].updateFlags());bref[0].changed(edit,wref[0].updateFlags());
            });wref[0]=world;world.bind(sim);
            var shapes=MovementShapeCatalog.builtin();
            var fluids=new LiveFluidWorld(world,shapes,new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                public void event(BlockPos p,int id,int data){
                    eq(p,SHRIEKER);eq(id,3007);eq(data,0);
                    check(wref[0].hasBlockTick(bref[0].blockKind(armed),SHRIEKER),"physical deadline first");
                    order.add("shriek");pubs.levelEvent(DIM,p,id,data);
                }
                public void sound(BlockPos p,String id){throw new AssertionError("direct sound");}
                public void stockSound(BlockPos p,String id,float volume,float pitch){
                    eq(p,SENSOR);eq(volume,1f);eq(pitch,.85f);order.add(id.endsWith("_stop")?"stopSound":"click");
                }
                public void blockChanged(BlockPos p){throw new AssertionError("fluid");}
            },random,1,2,false,false,false);
            var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
            var v=new LiveSavedVibrations(level,world,blocks);vref[0]=v;
            v.feedback((from,to,delay)->{order.add((to.equals(SENSOR)?"sourceParticle":"targetParticle")+delay);return true;});
            sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
            var physics=new LiveItemPhysics(level,shapes,0,32,world,true,true);
            physics.ordinaryArrowLand(v::prepareArrowLand,v::commitArrowLand);physics.ordinaryEntityLand(v::prepareEntityProjectileLand);physics.ordinaryDamagingProjectileLand(v::prepareDamagingFireballLand);physics.blockImpacts(blocks);
            var items=new LiveItemEntities(physics,store,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)items.activate(new ChunkPos(x,z));
            if(quiet)v.productionArrowSources(items,Set.of());else v.arrowSources(items,offline?Set.of():Set.of(P));
            age.set(1);sim.tickAt(false,1,0);
            var source=event("projectile_land",ARROW,FACE,DIST,!mode.equals("headless-unowned"));
            if(failure){
                if(failSecond)disk.refuseLand.set(true);else disk.refuse.set(true);
                try{items.tick(List.of(CENTER),1,2);throw new AssertionError("missing physical refusal");}
                catch(IOException expected){check(expected.getMessage().contains("pair refusal"),"known refusal");}
                eq(store.read(CENTER).entities().size(),2);physical(disk,off,armed,sensorRow(SENSOR,failSecond?candidate(injury,1):EMPTY,5),shriekerRow(SHRIEKER,target,3));
                eq(disk.posts,failSecond?List.of("minecraft:entity_damage"):List.of());
                eq(order,List.of());eq(draws.get(),0);disk.refuse.set(false);disk.refuseLand.set(false);
            }else items.tick(List.of(CENTER),1,2);
            items.flush(1,()->{});
            var retained=store.read(CENTER).entities();eq(retained.size(),opaque?2:1);
            var saved=retained.stream().filter(r->VICTIM.equals(LiveItemEntities.uuid(r.children().get("UUID")))).findFirst().orElseThrow();
            eq(saved.children().get("Health"),new FloatTag(damage?5:10));
            if(damage)eq(saved.children().get("Fire"),new ShortTag((short)100));
            eq(items.snowballViews(),List.of());eq(items.blazeFireballViews(),List.of());
            if(!accepted){
                physical(disk,off,armed,sensorRow(SENSOR,EMPTY,5),shriekerRow(SHRIEKER,target,3));eq(order,List.of());eq(draws.get(),0);return;
            }
            var chosen=damage&&!landWins?injury:source;
            physical(disk,off,armed,sensorRow(SENSOR,candidate(chosen,1),5),shriekerRow(SHRIEKER,EMPTY,3));
            eq(disk.posts,damage?(landWins?List.of("minecraft:entity_damage","minecraft:projectile_land"):List.of("minecraft:entity_damage")):List.of("minecraft:projectile_land"));
            if(quiet||damage&&!landWins){
                for(int t=2;t<=shriekAt;t++){age.set(t);sim.tickAt(true,t,0);}
                physical(disk,active,armed,sensorRow(SENSOR,EMPTY,damage?7:2),shriekerRow(SHRIEKER,EMPTY,3));
                eq(draws.get(),1);eq(pubs.drain(),List.of());
                check(order.stream().noneMatch(x->x.startsWith("target")||x.startsWith("shriek")),"no native tendrils receiver without responsible player");
                return;
            }
            eq(items.projectileGoneContact(ARROW,P,FACE,100,true),true);
            eq(items.projectileGoneContact(ARROW,P,FACE,101,true),false);
            eq(items.projectileGoneContact(ARROW,P,new Vec3(4.5,6.5,8.5),2,true),false);
            for(int t=2;t<=arrival;t++){age.set(t);sim.tickAt(true,t,0);}
            physical(disk,active,armed,sensorRow(SENSOR,EMPTY,2),shriekerRow(SHRIEKER,candidate(TENDRILS,arrival),3));
            eq(draws.get(),1);eq(order,List.of("sourceParticle"+travel,"sourceParticle"+travel,"sensor3","click"));
            order.clear();for(int t=arrival+1;t<=shriekAt;t++){age.set(t);sim.tickAt(true,t,0);}
            physical(disk,active,shrieker(false,true),sensorRow(SENSOR,EMPTY,2),shriekerRow(SHRIEKER,EMPTY,0));
            eq(order,List.of("targetParticle3","targetParticle3","shrieker2","shriek"));
            var effects=pubs.drain();eq(effects.size(),1);
            check(Arrays.equals(effects.getFirst().body(),PlayDiggingBinding.levelEvent(3007,SHRIEKER,0,false)),"native event packet");
            age.set(arrival+30);sim.tickAt(true,age.get(),0);age.set(arrival+40);sim.tickAt(true,age.get(),0);age.set(shriekAt+89);sim.tickAt(true,age.get(),0);expect(world,SHRIEKER,shrieker(false,true),EMPTY,0);
            age.set(shriekAt+90);sim.tickAt(true,age.get(),0);expect(world,SHRIEKER,armed,EMPTY,0);
            physical(disk,off,armed,sensorRow(SENSOR,EMPTY,2),shriekerRow(SHRIEKER,EMPTY,0));
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String[] args)throws Exception{
        for(String family:List.of("snowball","small_fireball"))
            for(String mode:List.of("good","failure","firstShot","unowned","offline","wool","busy","headless-unowned","headless-offline","opaque"))run(family,mode);
        for(var mode:List.of("damage","damage-first-retry","damage-land","damage-land-first-retry","damage-land-retry","damage-wool","damage-opaque","damage-offline"))run("small_fireball",mode);
        System.out.println("28 real resident entity impacts incl 5 positive damage routes + 3 actual damage-event refusals: physical victim health10→5/Fire100, ENTITY_DAMAGE before PROJECTILE_LAND, nearer source wins, exact ordered physical selectors, both write-refusal cuts, no repeated damage, victim frequency7 quiet vs projectile frequency2/3007/+90");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;private final CompoundTag source,target;private final int shrieker;private final boolean wool,extraStone;
        private final BlockPos sensor,shriekerPos;
        private final AtomicBoolean refuse=new AtomicBoolean(),refuseLand=new AtomicBoolean();
        private final ArrayList<String> posts=new ArrayList<>();
        Columns(Path dir,CompoundTag source,CompoundTag target,int shrieker,boolean wool,boolean extraStone,BlockPos sensor,BlockPos shriekerPos)throws IOException{
            this.dir=Files.createDirectories(dir);this.source=source;this.target=target;this.shrieker=shrieker;this.wool=wool;this.extraStone=extraStone;
            this.sensor=sensor;this.shriekerPos=shriekerPos;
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
                        palette.set(sensor.x(),sensor.y(),sensor.z(),sensor("inactive",0));
                        palette.set(shriekerPos.x(),shriekerPos.y(),shriekerPos.z(),shrieker);
                        if(extraStone)palette.set(5,6,8,state("stone"));
                        if(wool)palette.set(9,6,8,state("white_wool"));
                    }
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(CENTER))f.put("block_entities",new ListTag(10,List.of(sensorRow(sensor,source,5),shriekerRow(shriekerPos,target,3))));
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical compare");
            if(p.equals(CENTER)){
                String old=selector(before),next=selector(after);
                if(refuse.get()||refuseLand.get()&&"minecraft:projectile_land".equals(next)&&!Objects.equals(old,next))throw new IOException("pair refusal");
                if(next!=null&&!Objects.equals(old,next))posts.add(next);
            }
            write(after);
        }
        private static String selector(ChunkNbtDocument doc){
            var row=(CompoundTag)((ListTag)doc.tag().children().get("block_entities")).elements().getFirst();
            var listener=(CompoundTag)row.children().get("listener");var selected=(CompoundTag)listener.children().get("selector");
            if(!new LongTag(1).equals(selected.children().get("tick"))||!(selected.children().get("event") instanceof CompoundTag event))return null;
            return ((StringTag)event.children().get("game_event")).value();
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
