package calcite.runtime;

import calcite.game.*;
import calcite.game.ChunkTickets.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** CAL-549: native speed_factor_at for items/orbs and actual below-block friction. */
public final class ResidentSmallBodySurfaceTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final Vec3 V=new Vec3(.1,0,0);
    private record Case(String below,String here,Vec3 pos,Vec3 motion,float speed,float friction,boolean ground,float wetDrag){}
    private static final List<Case> CASES=List.of(
            new Case("soul_sand","air",new Vec3(.5,1.575,.5),V,.4F,.6F,false,1F), // exact native item_entity.soul_sand
            new Case("honey_block","air",new Vec3(4.5,1.575,3.5),V,.4F,.6F,false,1F),
            new Case("soul_sand","water",new Vec3(4.5,1.5,6.5),V,1F,.6F,false,.99F),
            new Case("soul_sand","bubble_column",new Vec3(4.5,1.5,9.5),V,1F,.6F,false,.99F),
            new Case("soul_sand","air",new Vec3(4.5,2.1,12.5),V,1F,.6F,false,1F),
            new Case("stone","air",new Vec3(10.5,1.1,3.5),new Vec3(.1,-.2,0),1F,.6F,true,1F),
            new Case("blue_ice","air",new Vec3(10.5,1.1,6.5),new Vec3(.1,-.2,0),1F,.989F,true,1F),
            new Case("packed_ice","air",new Vec3(10.5,1.1,9.5),new Vec3(.1,-.2,0),1F,.98F,true,1F));
    private static int id(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static FreshStockLighting.Full terrain(){
        var states=R.blockStates();var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);var column=new WorldChunk(0,16,ChunkProperties.vanilla26_4_1());
        for(var c:CASES){int x=(int)c.pos.x(),z=(int)c.pos.z();palette.set(x,0,z,id(c.below));column.setBlock(x,0,z,id(c.below));
            palette.set(x,1,z,id(c.here));column.setBlock(x,1,z,id(c.here));}
        palette.set(13,0,13,id("soul_sand"));column.setBlock(13,0,13,id("soul_sand"));
        var doc=ChunkNbtDocument.createFull(COL,0).withSection(ChunkSectionNbt.create(0).withPalette(RuntimePalette.Kind.BLOCK_STATES,states,palette));
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
        return new FreshStockLighting.Full(ChunkPacket.fromWorld(COL,column,ChunkPacket.Light.fromLayers(List.of(),List.of()),List.of()),new SavedChunkTicks.Queues(List.of(),List.of()),doc.withTag(new CompoundTag(fields)));
    }
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static void stock(Path root,LiveItemPhysics world)throws Exception{
        var store=new ItemEntityAnvil(root);var orbUuid=new UUID(773,1);var orbAt=new Vec3(13.5,1.575,13.5);
        store.initializeIfAbsent(COL,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:experience_orb"),"UUID",LiveItemEntities.uuidTag(orbUuid),
                "Pos",vec(orbAt),"Motion",vec(V),"Value",new ShortTag((short)3),"Count",new IntTag(1)))),0,()->{});
        var counter=new AtomicInteger();var owner=new LiveItemEntities(world,store,new StockEntityIds(),()->new UUID(10,counter.incrementAndGet()));
        var item=new Stack(StockItemData.id("minecraft:apple"),1,List.of());
        for(var c:CASES)owner.drop(null,item,c.pos,c.motion,10).orElseThrow();
        owner.tick(List.of(COL),1,2);eq(owner.views().size(),CASES.size());
        for(var v:owner.views()){
            var c=CASES.get(v.entity()-2);double vx=c.motion.x()*c.wetDrag;
            eq(v.position().x(),c.pos.x()+vx);eq(v.onGround(),c.ground);
            // speed factor before the one float friction×.98 or the regular air drag.
            eq(v.velocity().x(),vx*c.speed*(c.ground?.98F*c.friction:.98F));
        }
        var o=owner.orbViews().getFirst();eq(o.uuid(),orbUuid);eq(o.position().x(),orbAt.x()+.1);
        eq(o.velocity().x(),.1*.4F*.98F);eq(o.ground(),false);
        owner.flush(1,()->{});var before=store.read(COL).entities();eq(before.size(),CASES.size()+1);
        owner.unload(COL);owner.activate(COL);owner.flush(2,()->{});eq(store.read(COL).entities(),before);
        System.out.println("native CAL-549 soul sand .7 under a real falling item and orb; honey, water/bubble precedence, high air, ground stone/blue ice/packed ice, exact motion and persisted bytes");
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("small-body-surface");var full=terrain();
        var storage=new TicketedStockChunks.Storage(){
            public Optional<FreshStockLighting.Full> load(ChunkPos c){return COL.equals(c)?Optional.of(full):Optional.empty();}
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos c,FreshStockLighting.Generated body,AtomicBoolean permit){throw new AssertionError("new chunk");}
        };
        var names=new SavedChunkTicks.Names(){public int id(String n){throw new AssertionError();}public String name(int n){throw new AssertionError();}};
        try(var pool=Executors.newSingleThreadExecutor();var level=new TicketedStockLevel(1,1,storage,c->{throw new AssertionError(c);},pool,false,new SavedChunkTicks(names,names),()->0L,new SavedChunkFeed.Dimension(0,16,false))){
            level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.PREGEN,33))));level.startWork(COL,true);pool.submit(()->{}).get(10,TimeUnit.SECONDS);level.startWork(COL,false);
            stock(root,new LiveItemPhysics(level,MovementShapeCatalog.builtin(),0,16,new LivePlayWorld(level,false,e->{}),false,true));
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
