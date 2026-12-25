package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.world.*;
import calcite.world.ChunkPos;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** cal_2849: no synthetic solid at an absent neighbor of a held resident body. */
public final class HeldCenterEdgeCollisionTest {
    private static final ChunkPos WEST=new ChunkPos(0,0),EAST=new ChunkPos(1,0);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static int stone(){return R.blockStates().decode(new StringTag("minecraft:stone"));}
    private static FreshStockLighting.Full column(ChunkPos at)throws Exception{
        var states=R.blockStates();
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);
        for(int z=0;z<16;z++)for(int x=0;x<16;x++)palette.set(x,0,z,stone());
        if(at.equals(EAST))for(int z=0;z<16;z++)for(int y=1;y<4;y++)palette.set(0,y,z,stone());
        var doc=ChunkNbtDocument.createFull(at,0).withSection(ChunkSectionNbt.create(0).withPalette(palette.kind(),states,palette));
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(fields));
        var decoded=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(0,1,false));
        return new FreshStockLighting.Full(decoded.packet(),new SavedChunkTicks.Queues(List.of(),List.of()),doc);
    }
    private static void same(double a,double b){if(Double.doubleToRawLongBits(a)!=Double.doubleToRawLongBits(b))throw new AssertionError(a+" != "+b);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void run(boolean wall)throws Exception{
        var root=Files.createTempDirectory("edge-held-center");
        try{
            var columns=wall?Map.of(WEST,column(WEST),EAST,column(EAST)):Map.of(WEST,column(WEST));
            var reads=new AtomicInteger();var docs=new HashMap<ChunkPos,ChunkNbtDocument>();
            columns.forEach((p,v)->docs.put(p,v.document()));
            var storage=new TicketedStockChunks.Storage(){
                public Optional<FreshStockLighting.Full> load(ChunkPos p){reads.incrementAndGet();return Optional.ofNullable(columns.get(p));}
                public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated body,AtomicBoolean permission){
                    throw new AssertionError("unexpected generation "+p);
                }
                public void save(ChunkPos p,ChunkNbtDocument old,ChunkNbtDocument now,AtomicBoolean permission){
                    if(!permission.get()||!docs.replace(p,old,now))throw new AssertionError("bad storage publication "+p);
                }
            };
            var names=new SavedChunkTicks.Names(){public int id(String s){throw new AssertionError(s);}public String name(int v){throw new AssertionError(v);}};
            try(var workers=Executors.newSingleThreadExecutor();var level=new TicketedStockLevel(1,1,storage,p->{throw new AssertionError(p);},
                    workers,false,new SavedChunkTicks(names,names),()->0L,new SavedChunkFeed.Dimension(0,1,false))){
                level.restoreTickets(columns.keySet().stream().map(p->new TicketSavedData.Restored(p,new Ticket(Type.PREGEN,33))).toList());
                for(var p:columns.keySet())level.startWork(p,true);
                workers.submit(()->{}).get(10,TimeUnit.SECONDS);
                for(var p:columns.keySet())level.startWork(p,false);
                level.settleBetweenTicks();
                var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),0,16);
                if(!physics.available(WEST)||physics.available(EAST)!=wall)throw new AssertionError("fixture FULL state");
                int before=reads.get();
                var pig=LiveResidentMobs.type("minecraft:pig");
                var feet=new Vec3(15.2,1.125,8.5);
                var toward=new Vec3(.7,-.25,0);
                var moved=physics.moveBody(feet,toward,pig.width(),pig.height());
                double boundary=feet.x()+(16-(feet.x()+pig.width()/2));
                same(moved.position().x(),wall?boundary:feet.x()+toward.x());
                same(moved.position().y(),1);same(moved.position().z(),8.5);eq(moved.onGround(),true);
                var small=new Vec3(15.7,1.125,8.5);
                var ask=new Vec3(.25,-.25,0);
                var item=physics.moveItem(small,ask,false);
                same(item.position().x(),wall?15.875:15.95);same(item.position().y(),1);
                eq(item.support(),new BlockPos(15,0,8));eq(item.supportKnown(),true);

                // Mirror the ordinary center path at the cold west and north
                // edges. The mover's center and all movement along it stay held.
                var left=physics.moveBody(new Vec3(.8,1.125,7.5),new Vec3(-.75,-.25,0),pig.width(),pig.height());
                same(left.position().x(),.8-.75);eq(left.onGround(),true);
                var north=physics.moveBody(new Vec3(7.5,1.125,.8),new Vec3(0,-.25,-.75),pig.width(),pig.height());
                same(north.position().z(),.8-.75);eq(north.onGround(),true);

                // Where the requested center actually leaves for an unavailable
                // column, the previous conservative owner admission remains.
                if(!wall){
                    var outbound=physics.moveItem(small,new Vec3(.6,-.25,0),false);
                    same(outbound.position().x(),15.875);
                    var generic=physics.move(new Vec3(15.7,2,8.5),new Vec3(.25,0,0));
                    same(generic.position().x(),15.875);
                }

                var store=new ItemEntityAnvil(root);var ids=new AtomicInteger();
                var owner=new LiveItemEntities(physics,store,ids::incrementAndGet,()->new UUID(2849,ids.get()));
                var drop=owner.drop(null,new Stack(StockItemData.id("minecraft:stone"),1,List.of()),
                        new Vec3(15.7,2,8.5),new Vec3(.25,0,0),20).orElseThrow();
                owner.tick(List.of(WEST),1,2);owner.flush(1,()->{});
                var live=owner.views().getFirst();same(live.position().x(),wall?15.875:15.95);
                eq(store.read(WEST).entities().size(),1);eq(store.read(EAST).entities().size(),0);
                owner.unload(WEST);owner.activate(WEST);
                var saved=owner.views().getFirst();eq(saved.uuid(),drop.uuid());eq(saved.position(),live.position());
                eq(reads.get(),before);
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    public static void main(String[] args)throws Exception{
        run(false);run(true);
        System.out.println("cal_2849 held center: absent neighbor has no fake shape, actual held wall still clips; two mirrored edges, outbound/generic fence, support and actual item Anvil reopen; no terrain load");
    }
}
