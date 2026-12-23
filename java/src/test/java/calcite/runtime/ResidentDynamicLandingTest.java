package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** CAL-3045 native held_up and thrown_up cases, through the actual Java loose-item owner. */
public final class ResidentDynamicLandingTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final BlockPos LID=new BlockPos(1,5,10),PISTON=new BlockPos(3,5,13),UP=new BlockPos(10,5,10);
    private static final String[] COLORS={"white","orange","magenta","light_blue","yellow","lime","pink","gray","light_gray","cyan","purple","blue","brown","green","red","black"};
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static int id(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static int state(String name,String property,String value){return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(Map.of(property,new StringTag(value))))));}
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    private static CompoundTag piston(BlockPos at,String moved,int facing,boolean extension,float progress){return new CompoundTag(Map.of("id",new StringTag("minecraft:piston"),
            "x",new IntTag(at.x()),"y",new IntTag(at.y()),"z",new IntTag(at.z()),"blockState",new StringTag("minecraft:"+moved),
            "facing",new IntTag(facing),"progress",new FloatTag(progress),"extending",new ByteTag((byte)(extension?1:0)),"source",new ByteTag((byte)0)));}
    private static FreshStockLighting.Full fixture(){
        var states=R.blockStates();var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);
        var column=new WorldChunk(0,32,ChunkProperties.vanilla26_4_1());var cells=new LinkedHashMap<BlockPos,Integer>();
        cells.put(new BlockPos(2,4,2),id("oak_fence"));cells.put(new BlockPos(2,4,5),id("cobblestone_wall"));
        cells.put(new BlockPos(2,4,8),id("oak_fence_gate"));cells.put(LID,state("shulker_box","facing","east"));
        cells.put(PISTON,id("moving_piston"));cells.put(UP,id("moving_piston"));
        cells.put(new BlockPos(11,5,5),id("moving_piston")); // no block entity: no moving_shape to contribute
        cells.forEach((p,v)->{palette.set(p.x(),p.y(),p.z(),v);column.setBlock(p.x(),p.y(),p.z(),v);});
        var doc=ChunkNbtDocument.createFull(COL,0).withSection(ChunkSectionNbt.create(0).withPalette(RuntimePalette.Kind.BLOCK_STATES,states,palette));
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
        fields.put("block_entities",new ListTag(10,List.of(piston(PISTON,"stone",5,true,.5F),piston(UP,"oak_fence",1,false,0F),
                new CompoundTag(Map.of("id",new StringTag("minecraft:shulker_box"),"x",new IntTag(LID.x()),"y",new IntTag(LID.y()),"z",new IntTag(LID.z()))))));
        return new FreshStockLighting.Full(ChunkPacket.fromWorld(COL,column,ChunkPacket.Light.fromLayers(List.of(),List.of()),List.of()),
                new SavedChunkTicks.Queues(List.of(),List.of()),doc.withTag(new CompoundTag(fields)));
    }
    private static void dynamics(LivePlayWorld world,LiveItemPhysics physics)throws Exception {
        var probe=new Aabb(2.125,5.5,10.375,2.375,5.75,10.625);
        check(physics.blocks(probe).isEmpty(),"closed lid reached into neighbor");
        var lid=world.lids.opened(LID,false);
        for(int i=0;i<12;i++)world.lids.tick(Set.of(LID.chunk()));
        check(world.lids.progress(LID)==1,"opened lid didn't reach full progress");
        check(physics.blocks(probe).stream().anyMatch(c->c.block().equals(LID)),"open lid was not found in neighbor");
        var upward=physics.move(new Vec3(10.2,7,10.5),new Vec3(.3,.06,0));
        check(Math.abs(upward.position().x()-10.25)<1e-9,"moving fence in epsilon row (native thrown_up): "+upward);
        var noMotion=physics.move(new Vec3(11.5,6.5,5.5),new Vec3(0,-1,0));
        check(!noMotion.onGround()&&Math.abs(noMotion.position().y()-5.5)<1e-9,"absent piston body was treated as static collider");
        var pistonProbe=new Aabb(2.625,5.25,13.375,2.875,5.5,13.625);
        check(physics.blocks(pistonProbe).stream().anyMatch(c->c.block().equals(PISTON)),"moved stone absent");
        check(world.blockEntityField(PISTON,"progress",new FloatTag(1F)),"piston progress not updated");
        check(physics.blocks(pistonProbe).isEmpty(),"cached stale moving shape after progress update");
        check(world.blockEntityField(PISTON,"progress",new FloatTag(.5F)),"piston progress not restored");
        // Keep the real lid open during the held-up item ticks.
        check(lid.live(),"lid lost owner");
    }
    private static void heldUp(Path root,LiveItemPhysics physics)throws Exception{
        var storage=new ItemEntityAnvil(root);var counter=new AtomicInteger();
        var owner=new LiveItemEntities(physics,storage,new StockEntityIds(),()->new UUID(44,counter.incrementAndGet()));
        String[] suffix={"wool","terracotta","stained_glass","concrete"};double[] zs={2.5,5.5,8.5,10.5,13.5};
        int ordinal=0;
        for(int kind=0;kind<5;kind++)for(int up=0;up<12;up++){
            String name="minecraft:"+COLORS[ordinal%16]+"_"+suffix[ordinal/16];ordinal++;
            var stack=new Stack(StockItemData.id(name),1,List.of());double x=kind==3?2.25:kind==4?2.625:2.5;
            var at=new Vec3(x,7+up*.83,zs[kind]);
            check(owner.drop(null,stack,at,new Vec3(0,0,0),10).isPresent(),"item refused");
        }
        for(int tick=1;tick<=60;tick++)owner.tick(List.of(COL),tick,2);
        var views=owner.views();check(views.size()==60,"lost dropped items: "+views.size());
        for(var view:views){int kind=(view.entity()-1)/12;double want=kind<3?5.5:6;
            check(Math.abs(view.position().y()-want)<1e-6&&view.onGround(),"native held_up "+kind+" item "+view.entity()+": "+view.position()+" expected "+want);}
        owner.flush(60,()->{});var saved=storage.read(COL).entities();check(saved.size()==60,"wrong persisted items");
        owner.unload(COL);owner.activate(COL);check(owner.views().size()==60,"load lost held up items");
        for(var row:owner.views()){int kind=(row.entity()-61)/12;check(Math.abs(row.position().y()-(kind<3?5.5:6))<1e-6,"reopened landing changed");}
        System.out.println("60 real held-up items on fence/wall/gate/open lid/moving stone across 12 heights, 60 ticks and Anvil reload");
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("resident-dynamic-landing");var full=fixture();var reads=new AtomicInteger();var document=new AtomicReference<>(full.document());
        var storage=new TicketedStockChunks.Storage(){
            public Optional<FreshStockLighting.Full> load(ChunkPos c){reads.incrementAndGet();return c.equals(COL)?Optional.of(full):Optional.empty();}
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos c,FreshStockLighting.Generated body,AtomicBoolean permitted){throw new AssertionError("generated terrain");}
            public void save(ChunkPos c,ChunkNbtDocument expected,ChunkNbtDocument updated,AtomicBoolean permitted){
                check(c.equals(COL)&&permitted.get()&&document.get().tag().equals(expected.tag()),"bad fixture save lease");document.set(updated);
            }
        };
        var names=new SavedChunkTicks.Names(){public int id(String n){throw new AssertionError();}public String name(int id){throw new AssertionError();}};
        try(var pool=Executors.newSingleThreadExecutor();var level=new TicketedStockLevel(1,1,storage,c->{throw new AssertionError(c);},pool,false,new SavedChunkTicks(names,names),()->0L,new SavedChunkFeed.Dimension(0,32,false))){
            level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.PREGEN,33))));
            level.startWork(COL,true);pool.submit(()->{}).get(10,TimeUnit.SECONDS);level.startWork(COL,false);
            var world=new LivePlayWorld(level,false,e->{});var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),0,32,world,false,true);
            int before=reads.get();dynamics(world,physics);heldUp(root,physics);
            check(reads.get()==before,"collision shell loaded terrain");
            System.out.println("native thrown_up epsilon row, adjacent live witnesses, fresh piston progress and no new terrain reads");
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
