package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Actual FULL terrain and admitted entity owners across signed stock movement seams. */
public final class ResidentHeldSeamCarryTest {
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final ChunkPos C=new ChunkPos(0,0),E=new ChunkPos(1,0),W=new ChunkPos(-1,0),
            N=new ChunkPos(0,-1),S=new ChunkPos(0,1),SE=new ChunkPos(1,1),NW=new ChunkPos(-1,-1);
    private static final UUID UUID1=new UUID(0,47);
    private static final double AIR=(double)(1F-(1F-.91F)*1F),DRAG=(double)(1F-(1F-.98F)*1F);
    private static final double GROUND=(double)((1F-(1F-.6F)*1F)*(1F-(1F-.91F)*1F));
    private static int id(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static void check(boolean yes,String message){if(!yes)throw new AssertionError(message);}
    private static void same(double got,double want){check(Double.doubleToRawLongBits(got)==Double.doubleToRawLongBits(want),got+" != "+want);}
    private static void same(Vec3 got,Vec3 want){same(got.x(),want.x());same(got.y(),want.y());same(got.z(),want.z());}
    private static ListTag vector(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static Vec3 vector(Tag tag){
        var t=((ListTag)tag).elements();
        return new Vec3(((DoubleTag)t.get(0)).value(),((DoubleTag)t.get(1)).value(),((DoubleTag)t.get(2)).value());
    }
    private static CompoundTag body(String species,Vec3 p,Vec3 v,double fall,boolean gravity){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+species));f.put("UUID",LiveItemEntities.uuidTag(UUID1));
        f.put("Pos",vector(p));f.put("Motion",vector(v));f.put("fall_distance",new DoubleTag(fall));
        if(!gravity)f.put("NoGravity",new ByteTag((byte)1));
        return new CompoundTag(f);
    }

    private static final class Terrain implements TicketedStockChunks.Storage {
        final Map<ChunkPos,ChunkNbtDocument> docs=new HashMap<>();
        int reads;
        final Set<ChunkPos> held;
        final boolean floor,solid;
        Terrain(Collection<ChunkPos> held,boolean floor,boolean solid){this.held=Set.copyOf(held);this.floor=floor;this.solid=solid;}
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit){
            check(permit.get()&&docs.replace(p,before,after),"unexpected terrain write");
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos pos)throws java.io.IOException{
            reads++;
            if(!held.contains(pos))return Optional.empty();
            var initial=ChunkNbtDocument.createFull(pos,-4);
            var fields=new LinkedHashMap<>(initial.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
            var doc=initial.withTag(new CompoundTag(fields));
            if(floor){
                var p=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
                for(int x=0;x<16;x++)for(int z=0;z<16;z++){p.set(x,14,z,id("stone"));p.set(x,15,z,id("stone"));}
                doc=doc.withSection(ChunkSectionNbt.create(3).withPalette(p.kind(),REG.blockStates(),p));
            }
            if(solid&&pos.equals(E)){
                var p=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
                p.set(2,12,8,id("stone")); // nearby shell, not a collision along the request
                doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(p.kind(),REG.blockStates(),p));
            }
            var old=docs.putIfAbsent(pos,doc);if(old!=null)doc=old;
            var column=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true));
            return Optional.of(new FreshStockLighting.Full(column.packet(),new SavedChunkTicks.Queues(List.of(),List.of()),doc));
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos pos,FreshStockLighting.Generated generated,AtomicBoolean permit){
            throw new AssertionError("new terrain generation "+pos);
        }
    }
    private static final class Fixture implements AutoCloseable {
        final Terrain terrain;
        final TicketedStockLevel level;
        final ArrayList<AutoCloseable> holds=new ArrayList<>();
        Fixture(List<ChunkPos> held,boolean floor,boolean solid)throws Exception{
            terrain=new Terrain(held,floor,solid);level=TicketedStockReadinessTest.level(terrain);
            for(var col:held)holds.add(level.holdSpawn(col));
            level.settleBetweenTicks();
            for(var col:held){level.startWork(col,true);level.startWork(col,false);}
            for(var col:held)check(level.full(col).isPresent(),"terrain FULL "+col);
        }
        LiveItemEntities owner(ItemEntityAnvil store,List<ChunkPos> admitted)throws Exception{
            var owner=ResidentWaterFallTest.residents(level,store,true);
            for(var c:admitted)owner.activate(c);
            return owner;
        }
        public void close()throws Exception{
            for(var h:holds)h.close();
            level.close();
        }
    }
    private static void verify(LiveItemEntities owner,ItemEntityAnvil store,List<ChunkPos> checked,Vec3 p,Vec3 v,double fall,boolean ground)throws Exception{
        var mob=owner.mobViews().stream().filter(m->m.uuid().equals(UUID1)).findFirst().orElseThrow();
        same(mob.position(),p);same(mob.velocity(),v);check(mob.ground()==ground,"ground "+mob.ground());
        var actual=ChunkPos.containing(p.x(),p.z());int count=0;
        for(var col:checked)for(var row:store.read(col).entities()){
            if(!LiveItemEntities.uuidTag(UUID1).equals(row.children().get("UUID")))continue;
            count++;check(col.equals(actual),"wrong owner "+col+" vs "+actual);
            var saved=row.children();same(vector(saved.get("Pos")),p);same(vector(saved.get("Motion")),v);
            same(((DoubleTag)saved.get("fall_distance")).value(),fall);
            check((((ByteTag)saved.get("OnGround")).value()!=0)==ground,"saved ground");
        }
        check(count==1,"one physical resident row, got "+count);
    }
    private static void clean(Path root)throws Exception{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    private static void travel(String species,List<ChunkPos> held,Vec3 p,Vec3 v,boolean floor,boolean gravity,boolean reopen)throws Exception{
        Path root=Files.createTempDirectory("resident-held-seam");
        try{
            var store=new ItemEntityAnvil(root);double fall=1;boolean ground=false;
            store.initializeIfAbsent(C,List.of(body(species,p,v,fall,gravity)),0,()->{});
            int ticks=reopen?2:1;
            for(int tick=1;tick<=ticks;tick++){
                if(tick>1)store=new ItemEntityAnvil(root);
                try(var f=new Fixture(held,floor,false)){
                    var owner=f.owner(store,held);int reads=f.terrain.reads;var owners=owner.loadedColumns();
                    var from=ChunkPos.containing(p.x(),p.z());
                    double across=ground?GROUND:AIR;
                    ground=floor&&v.y()<64-p.y();
                    Vec3 next=new Vec3(p.x()+v.x(),p.y()+(ground?64-p.y():v.y()),p.z()+v.z());
                    if(next.y()<p.y())fall+=p.y()-next.y();
                    if(ground)fall=0;
                    p=next;v=new Vec3(v.x()*across,((ground?0:v.y())-(gravity?.08:0))*DRAG,v.z()*across);
                    owner.tick(List.of(from),tick,2);owner.flush(tick,()->{});
                    verify(owner,store,held,p,v,fall,ground);
                    check(f.terrain.reads==reads,"carry requested terrain");
                    check(owner.loadedColumns().equals(owners),"carry admitted an entity owner");
                }
            }
        }finally{clean(root);}
    }
    private static void refused(String kind)throws Exception{
        Path root=Files.createTempDirectory("resident-held-seam-refused");
        try{
            var store=new ItemEntityAnvil(root);
            boolean corner=kind.equals("corner");
            Vec3 p=new Vec3(15.7,75,corner?15.7:8.5),v=new Vec3(.4,.125,corner?.4:0);
            store.initializeIfAbsent(C,List.of(body("cow",p,v,1,false)),0,()->{});
            if(kind.equals("opaque"))store.initializeIfAbsent(E,List.of(new CompoundTag(Map.of(
                    "id",new StringTag("minecraft:oak_boat"),"UUID",LiveItemEntities.uuidTag(new UUID(0,48)),
                    "Pos",vector(new Vec3(18,79,8)),"Motion",vector(new Vec3(0,0,0))))),0,()->{});
            List<ChunkPos> held=kind.equals("missing")?List.of(C):corner?List.of(C,E,S):List.of(C,E);
            List<ChunkPos> admitted=kind.equals("terrain")?List.of(C):held;
            try(var f=new Fixture(held,false,kind.equals("solid"))){
                var owner=f.owner(store,admitted);int reads=f.terrain.reads;var owners=owner.loadedColumns();
                owner.tick(List.of(C),1,2);owner.flush(1,()->{});
                Vec3 ask=new Vec3(v.x()*.5,v.y(),v.z()*.5);
                verify(owner,store,held,new Vec3(p.x()+ask.x(),p.y()+ask.y(),p.z()+ask.z()),
                        new Vec3(ask.x()*.91,ask.y()*.98,ask.z()*.91),1,false);
                check(f.terrain.reads==reads,"refused carry requested terrain");
                check(owner.loadedColumns().equals(owners),"refused carry admitted an entity owner");
            }
        }finally{clean(root);}
    }
    public static void main(String[] args)throws Exception{
        travel("cow",List.of(C,E),new Vec3(15.7,75,8.5),new Vec3(.4,.125,0),false,false,true);
        travel("pig",List.of(C,W),new Vec3(.2,75,8.5),new Vec3(-.4,-.125,0),false,false,false);
        travel("sheep",List.of(C,E,S,SE),new Vec3(15.7,75,15.7),new Vec3(.4,.125,.4),false,false,false);
        travel("mooshroom",List.of(C,W,N,NW),new Vec3(.2,75,.2),new Vec3(-.4,.125,-.4),false,false,false);
        travel("cow",List.of(C,N),new Vec3(8.5,64.25,.2),new Vec3(0,-.5,-.4),true,true,true);
        travel("pig",List.of(C,E),new Vec3(15.8,75,8.5),new Vec3(0,0,0),false,true,false);
        for(String kind:List.of("missing","terrain","opaque","solid","corner"))refused(kind);
        System.out.println("ResidentHeldSeamCarryTest: six witnessed routes/eight turns, signs and corners, airborne and floor, two cold reopens, five refused owners, no terrain loads");
    }
}
