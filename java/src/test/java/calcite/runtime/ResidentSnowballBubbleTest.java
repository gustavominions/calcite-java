package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Native first_tick_bubbles, projectile_bubble_column and short/axial precise contacts. */
public final class ResidentSnowballBubbleTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final Vec3 ZERO=new Vec3(0,0,0);
    private record Case(Vec3 at,Vec3 motion,boolean gravity,double first,double[] end,boolean waterAfterFirst,double[] secondEnd){}
    private static final List<Case> CASES=List.of(
            new Case(new Vec3(2.5,5.3,2.5),ZERO,false,.1,new double[]{.1},true,new double[]{.1}),
            new Case(new Vec3(5.5,5.5,2.5),ZERO,false,-.03,new double[]{-.03},true,new double[]{-.03}),
            new Case(new Vec3(8.5,5.4,2.5),ZERO,false,.06,new double[]{.06},true,new double[]{.06}),
            new Case(new Vec3(11.5,5.5,2.5),ZERO,false,-.03,new double[]{-.03},true,new double[]{-.03}),
            new Case(new Vec3(2.5,5.8,6.5),new Vec3(0,.35,0),false,.1,new double[]{},false,new double[]{}),
            new Case(new Vec3(5.75,5.3,6.5),new Vec3(.5,0,0),false,0,new double[]{.1},true,new double[]{.1}),
            new Case(new Vec3(1.5,5.3,11.5),new Vec3(4.3,0,0),false,0,new double[]{.1,.1},false,new double[]{}),
            new Case(new Vec3(10.5,5.4,6.5),ZERO,true,.1,new double[]{.1},true,new double[]{.1}));
    private static int id(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static int bubble(boolean drag){return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:bubble_column"),
            "properties",new CompoundTag(Map.of("drag",new StringTag(Boolean.toString(drag)))))));}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static FreshStockLighting.Full fixture(){
        var states=R.blockStates();var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);var world=new WorldChunk(0,16,ChunkProperties.vanilla26_4_1());
        var cells=new LinkedHashMap<BlockPos,Integer>();for(int x:new int[]{2,5,8,11})cells.put(new BlockPos(x,5,2),bubble(x==5||x==11));
        cells.put(new BlockPos(8,6,2),id("water"));cells.put(new BlockPos(11,6,2),id("water"));
        for(int x:new int[]{2,6,10})cells.put(new BlockPos(x,5,6),bubble(false));
        cells.put(new BlockPos(3,5,11),bubble(false));cells.put(new BlockPos(4,5,11),bubble(false));
        cells.put(new BlockPos(12,5,12),bubble(false));cells.put(new BlockPos(13,5,12),bubble(true));
        cells.forEach((p,v)->{palette.set(p.x(),p.y(),p.z(),v);world.setBlock(p.x(),p.y(),p.z(),v);});
        var doc=ChunkNbtDocument.createFull(COL,0).withSection(ChunkSectionNbt.create(0).withPalette(RuntimePalette.Kind.BLOCK_STATES,states,palette));
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
        return new FreshStockLighting.Full(ChunkPacket.fromWorld(COL,world,ChunkPacket.Light.fromLayers(List.of(),List.of()),List.of()),new SavedChunkTicks.Queues(List.of(),List.of()),doc.withTag(new CompoundTag(fields)));
    }
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static CompoundTag saved(int i,Case c)throws Exception{
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:snowball"));f.put("UUID",LiveItemEntities.uuidTag(new UUID(71,i+1)));
        f.put("Pos",vec(c.at));f.put("Motion",vec(c.motion));if(!c.gravity)f.put("NoGravity",new ByteTag((byte)1));
        f.put("Item",StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:snowball"),1,List.of())));return new CompoundTag(f);
    }
    private record Expected(Vec3 p,Vec3 v){}
    private static Expected nativeTick(Case c,Expected start,boolean first){
        double up=start.v.y();if(first)up+=c.first;if(c.gravity)up-=.03;
        double drag=first||!c.waterAfterFirst?.99F:.8F;
        var before=new Vec3(start.v.x()*drag,up*drag,start.v.z()*drag);
        var next=new Vec3(start.p.x()+before.x(),start.p.y()+before.y(),start.p.z()+before.z());
        double y=before.y();for(double impulse:first?c.end:c.secondEnd)y+=impulse;
        return new Expected(next,new Vec3(before.x(),y,before.z()));
    }
    private static void stock(Path root,LiveItemPhysics world)throws Exception{
        var store=new ItemEntityAnvil(root);var rows=new ArrayList<CompoundTag>();for(int i=0;i<CASES.size();i++)rows.add(saved(i,CASES.get(i)));
        store.initializeIfAbsent(COL,rows,0,()->{});var owner=new LiveItemEntities(world,store,new StockEntityIds(),UUID::randomUUID);owner.activate(COL);
        var expected=CASES.stream().map(c->new Expected(c.at,c.motion)).toArray(Expected[]::new);
        for(int tick=1;tick<=2;tick++){
            owner.tick(List.of(COL),tick,2);eq(owner.snowballViews().size(),CASES.size());
            for(var view:owner.snowballViews()){
                int i=(int)view.uuid().getLeastSignificantBits()-1;var c=CASES.get(i);var next=nativeTick(c,expected[i],tick==1);expected[i]=next;
                eq(view.position(),next.p);eq(view.velocity(),next.v);
            }
        }
        owner.flush(2,()->{});var before=store.read(COL).entities();eq(before.size(),CASES.size());owner.unload(COL);owner.activate(COL);
        for(var view:owner.snowballViews()){var next=expected[(int)view.uuid().getLeastSignificantBits()-1];eq(view.position(),next.p);eq(view.velocity(),next.v);}
        owner.flush(3,()->{});eq(store.read(COL).entities(),before);
        var mixed=new Vec3(13,5.3,12.5);
        eq(world.snowballBubbleY(mixed,mixed,.3,true),(.3+.1)-.03); // section/cell order
        eq(world.snowballBubbleY(mixed,mixed,.3,false),.3); // mixed inside DDA deliberately outside this port
        var unknown=new Vec3(.03,5.5,0);eq(world.snowballBubbleY(unknown,unknown,.3,true),.3);
        System.out.println("8 real loaded snowballs × 2 exact native impulse turns, including loaded first tick, up/down open/submerged, exit/enter, 2-column axial sweep, gravity; Anvil reload and mixed/unknown guards");
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("snowball-bubbles");var full=fixture();var reads=new AtomicInteger();
        var storage=new TicketedStockChunks.Storage(){
            public Optional<FreshStockLighting.Full> load(ChunkPos c){reads.incrementAndGet();return COL.equals(c)?Optional.of(full):Optional.empty();}
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos c,FreshStockLighting.Generated body,AtomicBoolean permit){throw new AssertionError("new chunk");}
        };
        var names=new SavedChunkTicks.Names(){public int id(String n){throw new AssertionError();}public String name(int n){throw new AssertionError();}};
        try(var pool=Executors.newSingleThreadExecutor();var level=new TicketedStockLevel(1,1,storage,c->{throw new AssertionError(c);},pool,false,new SavedChunkTicks(names,names),()->0L,new SavedChunkFeed.Dimension(0,16,false))){
            level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.PREGEN,33))));level.startWork(COL,true);pool.submit(()->{}).get(10,TimeUnit.SECONDS);level.startWork(COL,false);
            int before=reads.get();stock(root,new LiveItemPhysics(level,MovementShapeCatalog.builtin(),0,16,new LivePlayWorld(level,false,e->{}),false,true));eq(reads.get(),before);
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
