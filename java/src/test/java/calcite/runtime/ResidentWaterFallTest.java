package calcite.runtime;

import calcite.game.*;
import calcite.game.FlowingFluid.*;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;

public final class ResidentWaterFallTest {
    private static final ChunkPos COLUMN=new ChunkPos(0,0);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final double[][] MOVES={
        {.5,3.625,.5,.5,3.5,.5},{.5,3.5,.5,.5,3.3,.5},{.5,1.2,.5,3.5,1.1,3.5},
        {.5,1.2,.5,3.5,1.1,4.5},{3.5,1.2,3.5,-1.5,-1.3,-1.5},{3.5,.4,3.5,3.5,.4,3.5},
        {.5,20.2,.5,4.5,-.4,4.5},{3.5,.5,3.5,20.5,4,-1.5},{.5,3.44444445,.5,.5,3.44444444,.5}
    };
    private static final class Cell implements FluidCurrents.Blocks{
        calcite.game.BlockPos wet;
        int family=1;
        public int state(calcite.game.BlockPos at){return at.equals(wet)?family:0;}
        public Liquid fluid(int id){return new Liquid(id,id==0?0:4,false);}
        public int emptyFluid(){return 0;}
        public boolean water(int f){return f==1;}
        public boolean lava(int f){return f==2;}
        public boolean loaded(int x,int z,int y){return true;}
        public boolean hasFluidSections(int x,int z,int from,int to){return true;}
        public boolean swimmable(int f){return f==1;}
        public boolean fluidFlowBlocker(int id){return false;}
        public boolean ice(int id){return false;}
        public boolean sturdy(int id,calcite.game.BlockPos p,Direction face){return false;}
    }
    private static void nativeVectors()throws Exception{
        var expected=new HashSet<String>();
        try(var in=Objects.requireNonNull(ResidentWaterFallTest.class.getResourceAsStream("resident-water-sweep-26.4.1.tsv"))){
            new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().filter(s->!s.startsWith("#")).forEach(expected::add);
        }
        var cells=new Cell();var failures=new ArrayList<String>();
        for(int i=0;i<MOVES.length;i++){
            var m=MOVES[i];double half=.9F/2;
            var b=new Aabb(m[0]-half,m[1],m[2]-half,m[0]+half,m[1]+1.4F,m[2]+half);
            var delta=new Vec3(m[3]-m[0],m[4]-m[1],m[5]-m[2]);
            for(int x=-2;x<6;x++)for(int y=-2;y<6;y++)for(int z=-2;z<6;z++){
                cells.wet=new calcite.game.BlockPos(x,y,z);
                String key=i+" "+x+" "+y+" "+z;
                if(ResidentFallContact.touchesWater(cells,b,delta,delta)!=expected.contains(key))failures.add(key);
            }
        }
        if(!failures.isEmpty())throw new AssertionError("native contact differences "+failures);
        var feet=new Aabb(.1,.25,.1,.9,1.65,.9);var down=new Vec3(0,-.125,0);
        cells.wet=new calcite.game.BlockPos(0,0,0);
        same(ResidentFallContact.after(cells,feet,down,down,4,false).pendingDistance(),0);
        cells.family=2;
        same(ResidentFallContact.after(cells,feet,down,down,4,false).pendingDistance(),2.0625);
        cells.family=0;
        same(ResidentFallContact.after(cells,feet,down,down,4,false).pendingDistance(),4.125);
        same(ResidentFallContact.after(cells,feet,down,down,4,true).pendingDistance(),0);
    }
    static TicketedStockLevel level(int state){
        return TicketedStockReadinessTest.level(new TicketedStockChunks.Storage(){
            final Map<ChunkPos,ChunkNbtDocument> docs=new HashMap<>();
            public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit){
                if(!permit.get()||!docs.replace(p,before,after))throw new AssertionError("unexpected chunk save");
            }
            public Optional<FreshStockLighting.Full> load(ChunkPos pos)throws java.io.IOException{
                var initial=ChunkNbtDocument.createFull(pos,-4);
                var fields=new LinkedHashMap<>(initial.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
                var doc=initial.withTag(new CompoundTag(fields));
                if(pos.equals(COLUMN)&&state!=0){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
                    palette.set(8,0,8,state);
                    doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(palette.kind(),REG.blockStates(),palette));
                }
                var prev=docs.putIfAbsent(pos,doc);if(prev!=null)doc=prev;
                var column=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true));
                return Optional.of(new FreshStockLighting.Full(column.packet(),new SavedChunkTicks.Queues(List.of(),List.of()),doc));
            }
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos pos,FreshStockLighting.Generated data,AtomicBoolean permit){
                throw new AssertionError("unexpected generation");
            }
        });
    }
    static LiveItemEntities residents(TicketedStockLevel level,ItemEntityAnvil store,boolean drops)throws Exception{
        var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{});
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(calcite.game.BlockPos p,int limit){throw new AssertionError();}
            public void event(calcite.game.BlockPos p,int id,int data){throw new AssertionError();}
            public void sound(calcite.game.BlockPos p,String id){throw new AssertionError();}
            public void blockChanged(calcite.game.BlockPos p){throw new AssertionError();}
        },new Random(1),1,2,false,true,true);
        var physics=new LiveItemPhysics(level,shapes,-64,320,play,true,drops);physics.residentFluids(new LiveFluidCurrents(play,fluids));
        var owner=new LiveItemEntities(physics,store,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
        owner.activate(COLUMN);return owner;
    }
    private static ListTag vector(double x,double y,double z){
        return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));
    }
    private static double savedFall(ItemEntityAnvil store)throws Exception{
        return ((DoubleTag)store.read(COLUMN).entities().getFirst().children().get("fall_distance")).value();
    }
    private static void same(double got,double expected){
        if(Double.doubleToRawLongBits(got)!=Double.doubleToRawLongBits(expected))throw new AssertionError(got+" != "+expected);
    }
    private static void stock()throws Exception{
        var root=Files.createTempDirectory("resident-flowing-water");
        try{
            var store=new ItemEntityAnvil(root);
            var row=new CompoundTag(Map.of("id",new StringTag("minecraft:cow"),"UUID",LiveItemEntities.uuidTag(new UUID(0,47)),
                    "Pos",vector(8.5,65,8.5),"Motion",vector(0,-.4,0),"NoGravity",new ByteTag((byte)1),
                    "fall_distance",new FloatTag(4.5F)));
            store.initializeIfAbsent(COLUMN,List.of(row),0,()->{});
            double entered;
            try(var level=level(REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:water"),"properties",new CompoundTag(Map.of("level",new StringTag("4")))))));var hold=level.holdSpawn(COLUMN)){
                level.settleBetweenTicks();level.startWork(COLUMN,true);level.startWork(COLUMN,false);
                var owner=residents(level,store,true);
                owner.tick(List.of(COLUMN),1,2);owner.flush(1,()->{});
                double y=owner.mobViews().getFirst().position().y();
                if(y<=64+(double)(4F/9F))throw new AssertionError("must start above the flowing surface");
                same(savedFall(store),4.5+(65-y));
                owner.tick(List.of(COLUMN),2,2);owner.flush(2,()->{});
                entered=owner.mobViews().getFirst().position().y();
                if(entered>=64+(double)(4F/9F))throw new AssertionError("did not cross the surface: "+entered);
                same(savedFall(store),0);
            }
            try(var level=level(0);var hold=level.holdSpawn(COLUMN)){
                level.settleBetweenTicks();level.startWork(COLUMN,true);level.startWork(COLUMN,false);
                store=new ItemEntityAnvil(root);var owner=residents(level,store,true);
                same(owner.mobViews().getFirst().position().y(),entered);
                owner.tick(List.of(COLUMN),3,2);owner.flush(3,()->{});
                double dy=entered-owner.mobViews().getFirst().position().y();
                if(!(dy>0))throw new AssertionError("expected dry fall after reopen");
                same(savedFall(store),dy);
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    public static void main(String[] args)throws Exception{nativeVectors();stock();}
}
