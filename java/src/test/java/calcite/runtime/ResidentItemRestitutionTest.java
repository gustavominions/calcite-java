package calcite.runtime;

import calcite.game.Vec3;
import calcite.game.ChunkTickets.*;
import java.util.concurrent.*;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;

/** Native test.item_entity.falling and Body.restitute on real stock block contacts. */
public final class ResidentItemRestitutionTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final Stack ITEM=new Stack(StockItemData.id("minecraft:stone"),1,List.of());
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static int id(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static int type(String name){return R.blockType(id(name));}
    private static FreshStockLighting.Full terrain(){
        var reg=R.blockStates();var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,reg.size(),0);
        var col=new WorldChunk(0,16,ChunkProperties.vanilla26_4_1());
        for(int x=0;x<16;x++)for(int z=0;z<16;z++){
            int state=id("stone");
            if(x==4&&z==4)state=id("slime_block");
            if(x==7&&z==7)state=id("honey_block");
            if(x==10&&z==10)state=id("red_bed");
            palette.set(x,0,z,state);col.setBlock(x,0,z,state);
        }
        var doc=ChunkNbtDocument.createFull(COL,0).withSection(ChunkSectionNbt.create(0).withPalette(RuntimePalette.Kind.BLOCK_STATES,reg,palette));
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
        return new FreshStockLighting.Full(ChunkPacket.fromWorld(COL,col,ChunkPacket.Light.fromLayers(List.of(),List.of()),List.of()),
                new SavedChunkTicks.Queues(List.of(),List.of()),doc.withTag(new CompoundTag(fields)));
    }
    private static long[] bits(LiveItemEntities.View row){
        var p=row.position();var v=row.velocity();
        return new long[]{Double.doubleToRawLongBits(p.x()),Double.doubleToRawLongBits(p.y()),Double.doubleToRawLongBits(p.z()),
                Double.doubleToRawLongBits(v.x()),Double.doubleToRawLongBits(v.y()),Double.doubleToRawLongBits(v.z()),row.onGround()?1:0};
    }
    private static void falling(Path dir,LiveItemPhysics world)throws Exception{
        var store=new ItemEntityAnvil(dir);var owner=new LiveItemEntities(world,store,new AtomicInteger(6)::incrementAndGet,()->new UUID(81,7));
        owner.drop(null,ITEM,new Vec3(.5,2,.5),new Vec3(.05,.1,-.03),10).orElseThrow();
        // src/test/item_entity.calx falling: copied six independent native model checkpoints.
        long[][] want={
            {1,4603129179135383962L,4611821126416209019L,4602138387217362452L,4587222465388950324L,4588634794259581502L,-4639240842222564803L,0},
            {3,4604003057632505139L,4611814875425836104L,4601089733020817039L,4586942824536558100L,-4641620334321882528L,-4639576411245435472L,0},
            {5,4604842330573809421L,4611218355333661200L,4600082605491251901L,4586674257451466506L,-4631651508835091182L,-4639898691747545386L,0},
            {10,4606797973713744991L,4607182418800017408L,4597296447901382019L,4582722379430620273L,0,-4643740225447086765L,1},
            {20,4607247066584973478L,4607182418800017408L,4596063470326539083L,4562314857828583772L,-4630060704907059528L,-4664626371667634169L,1},
            {40,4607255889358522403L,4607182418800017408L,4596021121013504243L,4544882700758300756L,-4630060704907059528L,-4681942080450077393L,1}
        };
        int at=0;
        for(int tick=1;tick<=40;tick++){
            owner.tick(List.of(COL),tick,2);
            if(want[at][0]==tick){
                var got=bits(owner.views().getFirst());var expected=Arrays.copyOfRange(want[at],1,8);
                if(!Arrays.equals(got,expected))throw new AssertionError("native falling tick "+tick+": "+Arrays.toString(got)+" != "+Arrays.toString(expected));
                at++;
            }
        }
        eq(at,6);owner.flush(40,()->{});
        var row=store.read(COL).entities().getFirst().children();var view=owner.views().getFirst();
        eq(SavedBodyMotion.vector(row.get("Pos")),view.position());eq(SavedBodyMotion.vector(row.get("Motion")),view.velocity());
        var reload=new LiveItemEntities(world,new ItemEntityAnvil(dir),new AtomicInteger(6)::incrementAndGet,()->new UUID(81,7));
        reload.activate(COL);eq(Arrays.equals(bits(view),bits(reload.views().getFirst())),true);
        System.out.println("40 real stock stone fall/slide turns, 6/6 exact native seven-field raw-bit checkpoints, Anvil reopen");
    }
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static void contact(Path path,LiveItemPhysics world,String block,Vec3 surface,double height,double incoming,
                                boolean noGravity,float restitution)throws Exception{
        var at=new Vec3(surface.x(),surface.y()+height,surface.z());var velocity=new Vec3(0,incoming,0);
        var store=new ItemEntityAnvil(path);
        var fields=new LinkedHashMap<String,Tag>(Map.of("id",new StringTag("minecraft:item"),"UUID",LiveItemEntities.uuidTag(new UUID(97,1)),
                "Pos",vec(at),"Motion",vec(velocity),"Item",StockItemData.toSavedPlay(ITEM),
                "Age",new ShortTag((short)0),"PickupDelay",new ShortTag((short)10)));
        if(noGravity)fields.put("NoGravity",new ByteTag((byte)1));
        store.initializeIfAbsent(COL,List.of(new CompoundTag(fields)),0,()->{});
        var owner=new LiveItemEntities(world,store,new StockEntityIds(),UUID::randomUUID);
        owner.activate(COL);owner.tick(List.of(COL),1,2);var body=owner.views().getFirst();
        double gravity=noGravity?0:.04,ask=incoming-gravity,my=surface.y()-at.y();
        double r=-ask>gravity?restitution*.8F:0;
        double portion=r>0?my/ask:0;
        double expected=(portion*gravity-ask)*(1+portion*((double).98F-1))*r*.98F;
        eq(body.position(),surface);eq(body.onGround(),true);eq(Double.doubleToRawLongBits(body.velocity().y()),Double.doubleToRawLongBits(expected));
        owner.flush(1,()->{});var row=store.read(COL).entities().getFirst().children();
        eq(SavedBodyMotion.vector(row.get("Motion")),body.velocity());
        var reload=new LiveItemEntities(world,new ItemEntityAnvil(path),new StockEntityIds(),UUID::randomUUID);reload.activate(COL);
        eq(Arrays.equals(bits(body),bits(reload.views().getFirst())),true);
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("resident-item-restitution");var full=terrain();
        var storage=new TicketedStockChunks.Storage(){
            public Optional<FreshStockLighting.Full> load(ChunkPos p){return COL.equals(p)?Optional.of(full):Optional.empty();}
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated d,AtomicBoolean permit){throw new AssertionError("generation");}
        };
        var names=new SavedChunkTicks.Names(){public int id(String n){throw new AssertionError();}public String name(int n){throw new AssertionError();}};
        try(var pool=Executors.newSingleThreadExecutor();var level=new TicketedStockLevel(1,1,storage,c->{throw new AssertionError(c);},pool,false,new SavedChunkTicks(names,names),()->0L,new SavedChunkFeed.Dimension(0,16,false))){
            level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.PREGEN,33))));
            level.startWork(COL,true);pool.submit(()->{}).get(10,TimeUnit.SECONDS);level.startWork(COL,false);
            var shapes=MovementShapeCatalog.builtin();
            var world=new LiveItemPhysics(level,shapes,0,16);
            falling(root.resolve("fall"),world);
            if(args.length>0)return;
            String[] blocks={"stone","slime_block","honey_block","red_bed"};
            Vec3[] surfaces={new Vec3(2.5,1,2.5),new Vec3(4.5,1,4.5),new Vec3(7.5,.9375,7.5),new Vec3(10.5,.5625,10.5)};
            float[] bounces={0F,1F,0F,.75F};
            int n=0;
            for(int i=0;i<blocks.length;i++){
                eq(shapes.factors(type(blocks[i])).bounceRestitution(),bounces[i]);
                for(boolean noGravity:new boolean[]{false,true}){
                    contact(root.resolve("case"+n++),world,blocks[i],surfaces[i],.25,-.5,noGravity,bounces[i]);
                    contact(root.resolve("case"+n++),world,blocks[i],surfaces[i],.02,noGravity?-.04:0,noGravity,bounces[i]);
                }
            }
            System.out.println(n+" physical stock landing rows (stone, slime, honey, bed), partial-tick compensation, tiny fall threshold and noGravity, exact saved/reopened motion");
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
