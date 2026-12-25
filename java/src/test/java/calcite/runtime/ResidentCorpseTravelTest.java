package calcite.runtime;

import calcite.game.*;
import calcite.game.ChunkTickets.*;
import calcite.world.*;
import calcite.world.ChunkPos;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public final class ResidentCorpseTravelTest {
    private static final ChunkPos WEST=new ChunkPos(0,0),EAST=new ChunkPos(1,0);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final double DRAG=(double)(.6F*.91F), VY=-.08*(double).98F;
    private static int id(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static ListTag vector(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag corpse(String type,long key,double x,double z,double vx,int death){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:"+type),"UUID",LiveItemEntities.uuidTag(new UUID(3051,key)),
                "Pos",vector(x,-60,z),"Motion",vector(vx,-.1,0),"Health",new FloatTag(0),
                "OnGround",new ByteTag((byte)1),"DeathTime",new ShortTag((short)death),"fall_distance",new DoubleTag(4.25)));
    }
    private static FreshStockLighting.Full column(ChunkPos pos)throws Exception {
        var states=REG.blockStates();
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);
        for(int y=0;y<4;y++){
            int state=id(y==0?"bedrock":y==3?"grass_block":"dirt");
            for(int z=0;z<16;z++)for(int x=0;x<16;x++)palette.set(x,y,z,state);
        }
        // A built-in raised stone in the eastern column has to suppress the narrow
        // neutral-floor shortcut near it, rather than letting a corpse go through it.
        if(pos.equals(EAST))palette.set(2,4,2,id("stone"));
        var doc=ChunkNbtDocument.createFull(pos,-4).withSection(ChunkSectionNbt.create(-4).withPalette(palette.kind(),states,palette));
        var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(f));
        var decoded=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true));
        return new FreshStockLighting.Full(decoded.packet(),new SavedChunkTicks.Queues(List.of(),List.of()),doc);
    }
    private static void eq(Object got,Object expected){if(!Objects.equals(got,expected))throw new AssertionError(got+" != "+expected);}
    private static LiveResidentMobs.View view(LiveItemEntities owner,long key){
        return owner.mobViews().stream().filter(v->v.uuid().equals(new UUID(3051,key))).findFirst().orElseThrow();
    }
    private static CompoundTag row(ItemEntityAnvil storage,ChunkPos at,long key)throws Exception{
        return storage.read(at).entities().stream().filter(e->LiveItemEntities.uuid(e.children().get("UUID")).equals(new UUID(3051,key))).findFirst().orElseThrow();
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("resident-corpse-flat");
        try{
            var storage=new ItemEntityAnvil(root);
            var mobs=List.of(corpse("pig",1,15.9,8.5,3,0),corpse("cow",2,15.9,5.5,3,0),
                    corpse("sheep",3,15.9,11.5,3,0),corpse("pig",4,15.9,2.5,3,0),
                    corpse("pig",5,15.9,14.5,3,19),corpse("pig",7,10.5,8.5,.002,0));
            storage.initializeIfAbsent(WEST,mobs,0,()->{});
            storage.initializeIfAbsent(EAST,List.of(corpse("pig",6,16.1,8.5,-3,0)),0,()->{});
            var full=Map.of(WEST,column(WEST),EAST,column(EAST));var reads=new AtomicInteger();
            var docs=new HashMap<ChunkPos,ChunkNbtDocument>();
            full.forEach((c,v)->docs.put(c,v.document()));
            var bodies=new TicketedStockChunks.Storage(){
                public Optional<FreshStockLighting.Full> load(ChunkPos c){reads.incrementAndGet();return Optional.ofNullable(full.get(c));}
                public void save(ChunkPos c,ChunkNbtDocument expected,ChunkNbtDocument updated,AtomicBoolean permitted){
                    if(!permitted.get()||!docs.replace(c,expected,updated))throw new AssertionError("bad fixture owner save "+c);
                }
                public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos c,FreshStockLighting.Generated d,AtomicBoolean permitted){
                    throw new AssertionError("unexpected terrain generation "+c);
                }
            };
            var names=new SavedChunkTicks.Names(){public int id(String s){throw new AssertionError(s);}public String name(int v){throw new AssertionError(v);}};
            try(var pool=Executors.newSingleThreadExecutor();var level=new TicketedStockLevel(1,1,bodies,p->{throw new AssertionError(p);},
                    pool,false,new SavedChunkTicks(names,names),()->0L,new SavedChunkFeed.Dimension(-64,24,true))){
                level.restoreTickets(List.of(new TicketSavedData.Restored(WEST,new Ticket(Type.PREGEN,33)),
                    new TicketSavedData.Restored(EAST,new Ticket(Type.PREGEN,33))));
                level.startWork(WEST,true);level.startWork(EAST,true);
                pool.submit(()->{}).get(10,TimeUnit.SECONDS);level.startWork(WEST,false);level.startWork(EAST,false);level.settleBetweenTicks();
                var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320,new LivePlayWorld(level,true,e->{}),false,true);
                var ids=new AtomicInteger();
                var owner=new LiveItemEntities(physics,storage,ids::incrementAndGet,UUID::randomUUID);
                owner.bindBodySeeds(new RegionCounters.Seeds(3051L,0),()->1234L);
                owner.activate(WEST);owner.activate(EAST);
                var rngBefore=new HashMap<Long,WorldgenRandom.Legacy.State>();
                for(long key:new long[]{1,2,3,4,6,7})rngBefore.put(key,owner.bodyRandomState(new UUID(3051,key)).orElseThrow());
                int before=reads.get();
                owner.tick(List.of(WEST,EAST),1,2);owner.flush(1,()->{});
                for(long key=1;key<=3;key++){
                    var orb=view(owner,key);
                    double z=key==1?8.5:key==2?5.5:11.5;
                    eq(orb.position(),new Vec3(18.9,-60,z));
                    eq(orb.velocity(),new Vec3(3*DRAG,VY,0));
                    eq(orb.health(),0F);
                    var saved=row(storage,EAST,key).children();
                    eq(saved.get("fall_distance"),new DoubleTag(0));eq(saved.get("DeathTime"),new ShortTag((short)1));
                }
                eq(view(owner,4).position(),new Vec3(15.9,-60,2.5));
                if(owner.mobViews().stream().anyMatch(v->v.uuid().equals(new UUID(3051,5))))throw new AssertionError("death turn moved or retained");
                eq(view(owner,6).position(),new Vec3(16.1-3,-60,8.5));
                eq(view(owner,6).velocity(),new Vec3(-3*DRAG,VY,0));
                eq(row(storage,WEST,6).children().get("fall_distance"),new DoubleTag(0));
                eq(row(storage,WEST,4).children().get("fall_distance"),new DoubleTag(4.25));
                eq(view(owner,7).position(),new Vec3(10.5,-60,8.5));
                eq(view(owner,7).velocity(),new Vec3(0,VY,0));
                eq(row(storage,WEST,7).children().get("fall_distance"),new DoubleTag(0));
                for(var entry:rngBefore.entrySet())
                    eq(owner.bodyRandomState(new UUID(3051,entry.getKey())).orElseThrow(),entry.getValue());
                eq(storage.read(WEST).entities().size(),3);
                eq(storage.read(EAST).entities().size(),3);
                owner.unload(WEST);owner.unload(EAST);owner.activate(WEST);owner.activate(EAST);
                owner.tick(List.of(WEST,EAST),2,2);owner.flush(2,()->{});
                for(long key=1;key<=3;key++){
                    var orb=view(owner,key);
                    double z=key==1?8.5:key==2?5.5:11.5;
                    eq(orb.position(),new Vec3(18.9+3*DRAG,-60,z));
                    eq(orb.velocity(),new Vec3((3*DRAG)*DRAG,VY,0));
                    var saved=row(storage,EAST,key).children();
                    eq(saved.get("fall_distance"),new DoubleTag(0));eq(saved.get("DeathTime"),new ShortTag((short)2));
                }
                eq(view(owner,6).position(),new Vec3((16.1-3)-3*DRAG,-60,8.5));
                eq(view(owner,6).velocity(),new Vec3((-3*DRAG)*DRAG,VY,0));
                eq(view(owner,7).position(),new Vec3(10.5,-60,8.5));
                eq(reads.get(),before);
                System.out.println("CAL-3051 corpse slide: pig/cow/sheep across flat loaded seam both ways, clamp and zero body RNG draws, exact residual air travel and death count; blocked sweep and final death excluded; Anvil re-admission, no extra terrain reads");
            }
        }finally{try(var paths=Files.walk(root)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
