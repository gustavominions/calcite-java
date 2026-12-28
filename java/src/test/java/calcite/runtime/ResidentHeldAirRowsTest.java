package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Checks actual collision readers against the same catalog with its proof gate disabled. */
public final class ResidentHeldAirRowsTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static int id(String n){return R.blockStates().decode(new StringTag("minecraft:"+n));}
    private static final SavedChunkTicks.Names NAMES=new SavedChunkTicks.Names(){public int id(String n){return 0;} public String name(int i){return "minecraft:air";}};
    private static void eq(boolean yes,String detail){if(!yes)throw new AssertionError(detail);}
    private static List<String> bodies(LiveItemPhysics physics,Aabb box){
        return physics.blocks(box).stream().map(c->c.block()+":"+c.shape().boxes()).toList();
    }
    private static FreshStockLighting.Full fixture(ChunkPos pos){
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
        var chunk=new WorldChunk(0,2,ChunkProperties.vanilla26_4_1());
        for(int x=0;x<16;x++)for(int z=0;z<16;z++){palette.set(x,2,z,id("stone"));chunk.setBlock(x,2,z,id("stone"));}
        var document=ChunkNbtDocument.createFull(pos,0).withSection(ChunkSectionNbt.create(0).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
        var flags=new LinkedHashMap<>(document.tag().children());flags.put("isLightOn",new ByteTag((byte)1));
        return new FreshStockLighting.Full(ChunkPacket.fromWorld(pos,chunk,ChunkPacket.Light.fromLayers(List.of(),List.of()),List.of()),
                new SavedChunkTicks.Queues(List.of(),List.of()),document.withTag(new CompoundTag(flags)));
    }
    private static BlockPos at(ChunkPos c,int y){return new BlockPos(c.x()*16+7,y,c.z()*16+9);}
    private static List<ChunkPos> keys(HeldCollisionReads reads){
        return reads.slots().stream().map(HeldCollisionReads.Slot::position).toList();
    }
    private static void slots(TicketedStockLevel level,List<ChunkPos> square,ExecutorService pool)throws Exception{
        var a=square.get(0);var b=square.get(1);var c=square.get(2);var d=square.get(3);var miss=new ChunkPos(-7,-23);
        var reads=new HeldCollisionReads(level);
        try(reads){
            for(var p:square)eq(reads.state(at(p,2)).orElseThrow()==id("stone"),"held floor "+p);
            eq(keys(reads).equals(List.of(d,c,b,a)),"four native slots");
            reads.state(at(a,2));reads.state(at(b,2));
            eq(keys(reads).equals(List.of(d,c,b,a)),"native hits must not promote");
            eq(reads.state(at(miss,2)).isEmpty(),"remember missing");
            eq(keys(reads).equals(List.of(miss,d,c,b))&&!reads.slots().getFirst().held(),"fifth miss evicts oldest");
            reads.state(at(c,2));reads.state(at(miss,2));
            eq(keys(reads).equals(List.of(miss,d,c,b)),"missing hits also do not promote");
            reads.state(at(a,2));eq(keys(reads).equals(List.of(a,miss,d,c)),"re-read evicted chunk");
            try{
                pool.submit(()->reads.state(at(a,2))).get(10,TimeUnit.SECONDS);
                throw new AssertionError("foreign thread cache hit");
            }catch(ExecutionException refused){eq(refused.getCause() instanceof IllegalStateException,"owner check");}
        }
        try{reads.state(at(a,2));throw new AssertionError("closed scope reused");}
        catch(IllegalStateException expected){}
        try(var next=new HeldCollisionReads(level)){
            eq(next.slots().isEmpty(),"new synchronous query starts empty");
            // Direct ordered non-LRU reference of the source's four slots.
            var expected=new ArrayList<ChunkPos>();
            var random=new Random(3242);
            var probes=new ArrayList<>(square);probes.addAll(List.of(miss,new ChunkPos(3,-1),new ChunkPos(-1,2)));
            for(int i=0;i<4096;i++){
                ChunkPos key=probes.get(random.nextInt(probes.size()));
                var pos=new BlockPos(key.x()*16+random.nextInt(16),random.nextInt(35)-1,key.z()*16+random.nextInt(16));
                eq(next.state(pos).equals(level.block(pos)),"native FULL no-load result "+pos);
                if(!expected.contains(key)){expected.addFirst(key);if(expected.size()>4)expected.removeLast();}
                eq(keys(next).equals(expected),"native slot order "+i);
                for(var slot:next.slots())eq(slot.held()==square.contains(slot.position()),"slot holds or missing");
            }
        }
        // A remembered owner is not kept across scans. The new query sees
        // edits immediately; no retained live body or epoch-spanning miss.
        var first=level.editable(a).orElseThrow().world();
        first.setBlock(7,12,9,id("stone"));
        try(var next=new HeldCollisionReads(level)){eq(next.state(at(a,12)).orElseThrow()==id("stone"),"new query sees edit");}
        first.setBlock(7,12,9,0);
        try(var next=new HeldCollisionReads(level)){eq(next.state(at(a,12)).orElseThrow()==0,"new query sees clearing");}
        System.out.println("HeldCollisionReads: 4096 ordered stock FULL slot/result comparisons, exact hit/miss eviction, missing observations and scope expiry");
    }
    private static void nativeAirSweeps(TicketedStockLevel level,List<ChunkPos> held){
        var random=new Random(3242);int cases=0;
        for(int i=0;i<512;i++)try(var fast=new HeldCollisionReads(level);var scalar=new HeldCollisionReads(level)){
            // Reuse a genuine previous query cut, including one remembered
            // null outside the sweep; four newest-miss slots never promote hits.
            for(int j=0;j<random.nextInt(9);j++){
                var prior=j%3==0?new ChunkPos(-12,19):held.get(random.nextInt(held.size()));
                fast.state(at(prior,7));scalar.state(at(prior,7));
            }
            for(int pass=0;pass<4;pass++){
                int x0=random.nextInt(16),x1=x0+1+random.nextInt(79-x0);
                int z0=3,z1=x1>31?14:22,y0=4,y1=7+random.nextInt(7);
                // All actual terrain rows of this contained sweep are air.
                eq(fast.rememberAirSweep(x0,y0,z0,x1,y1,z1),"held native sweep refused");
                for(int z=z0;z<=z1;z++)for(int y=y0;y<=y1;y++)for(int x=x0;x<=x1;x++){
                    if((x==x0||x==x1)&&(y==y0||y==y1)&&(z==z0||z==z1))continue;
                    eq(scalar.state(new BlockPos(x,y,z)).orElseThrow()==0,"not an air sweep");
                }
                eq(fast.slots().equals(scalar.slots()),"native ask_across_to ordered slots "+i+":"+pass);
                cases++;
            }
        }
        try(var reads=new HeldCollisionReads(level)){
            reads.state(at(new ChunkPos(-1,0),7));reads.state(at(held.getFirst(),7));
            var before=reads.slots();
            eq(!reads.rememberAirSweep(-2,4,2,14,8,10)&&before.equals(reads.slots()),"remembered null changes no slot");
        }
        System.out.println("native ask_across: "+cases+" exact shared sweep cuts, up to five full columns, remembered-null refusal");
    }
    public static void main(String[] args)throws Exception{
        var square=List.of(COL,new ChunkPos(1,0),new ChunkPos(0,1),new ChunkPos(1,1));
        var heldPositions=new ArrayList<>(square);
        heldPositions.addAll(List.of(new ChunkPos(2,0),new ChunkPos(3,0),new ChunkPos(4,0)));
        var docs=new LinkedHashMap<ChunkPos,FreshStockLighting.Full>();for(var p:heldPositions)docs.put(p,fixture(p));
        var loads=new AtomicInteger();
        var storage=new TicketedStockChunks.Storage(){
            public Optional<FreshStockLighting.Full> load(ChunkPos c){loads.incrementAndGet();return Optional.ofNullable(docs.get(c));}
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos c,FreshStockLighting.Generated g,AtomicBoolean permit){throw new AssertionError("terrain generation");}
            public void save(ChunkPos c,ChunkNbtDocument expected,ChunkNbtDocument updated,AtomicBoolean permitted){throw new AssertionError("unexpected world save");}
        };
        var pinned=MovementShapeCatalog.builtin();
        MovementShapeCatalog slow;
        try(var in=MovementShapeCatalog.class.getResourceAsStream(MovementShapeCatalog.RESOURCE)){slow=MovementShapeCatalog.read(Objects.requireNonNull(in));}
        eq(pinned.pinnedStock()&&!slow.pinnedStock(),"catalog gates");
        try(var pool=Executors.newSingleThreadExecutor();var level=new TicketedStockLevel(1,1,storage,c->{throw new AssertionError(c);},pool,false,
                new SavedChunkTicks(NAMES,NAMES),()->0L,new SavedChunkFeed.Dimension(0,2,false))){
            level.restoreTickets(heldPositions.stream().map(p->new TicketSavedData.Restored(p,new Ticket(Type.PREGEN,33))).toList());
            for(var p:heldPositions)level.startWork(p,true);
            pool.submit(()->{}).get(10,TimeUnit.SECONDS);
            for(var p:heldPositions)level.startWork(p,false);
            var held=level.editable(COL).orElseThrow().world();
            var world=new LivePlayWorld(level,false,e->{});
            var a=new LiveItemPhysics(level,pinned,0,32,world,false,true);
            var b=new LiveItemPhysics(level,slow,0,32,world,false,true);
            int before=loads.get(),cases=0;
            var random=new Random(3242);
            // Exercise mixes of true empty rows, occupied rows and missing horizontal or out-of-bounds shells.
            double[] xs={.125,.5,2,8,14,15.875,-.125,16.125};
            for(int round=0;round<4;round++){
                if(round==1)held.setBlock(8,9,8,id("oak_fence"));
                if(round==2){held.setBlock(8,9,8,0);held.setBlock(0,14,0,id("water"));}
                if(round==3){held.setBlock(0,14,0,0);held.recount();}
                for(int i=0;i<xs.length;i++)for(int j=0;j<20;j++){
                    var feet=new Vec3(xs[i],(j*7)%34-1+.125,8+.25);
                    var delta=new Vec3(random.nextInt(5)*.125-.25,random.nextInt(7)*.25-.75,random.nextInt(5)*.125-.25);
                    var probe=new Aabb(feet.x()-.125,feet.y(),feet.z()-.125,feet.x()+.125,feet.y()+.25,feet.z()+.125).sweep(delta.x(),delta.y(),delta.z());
                    eq(bodies(a,probe).equals(bodies(b,probe)),"contacts "+probe);
                    eq(a.move(feet,delta).equals(b.move(feet,delta)),"rocket "+feet+" "+delta);
                    eq(a.moveItem(feet,delta,false).equals(b.moveItem(feet,delta,false)),"resident "+feet+" "+delta);
                    cases+=3;
                }
            }
            // At the center of a held air column, the mask must have been materialized;
            // a merely correct fallback would leave it conservative after the recount.
            held.recount();eq(held.nonEmptyYMask(0)==0xffff,"source reset");
            eq(a.blocks(new Aabb(8.25,6,8.25,8.75,7,8.75)).isEmpty(),"air collider");
            eq(held.nonEmptyYMask(0)==4,"actual owner materialized row proof");
            // All four corner owners are held; an air proof must examine each
            // before skipping. Adding a collider to the opposite corner must
            // immediately revoke it, including in another WorldChunk object.
            var shell=new Aabb(15,6,15,17,7,17);
            for(var p:square)level.editable(p).orElseThrow().world().recount();
            eq(a.blocks(shell).isEmpty(),"four held columns");
            for(var p:square)eq(level.editable(p).orElseThrow().world().nonEmptyYMask(0)==4,"corner owner not proved "+p);
            var corner=level.editable(square.getLast()).orElseThrow().world();
            corner.setBlock(0,6,0,id("stone"));
            eq(!a.blocks(shell).isEmpty()&&bodies(a,shell).equals(bodies(b,shell)),"neighbor edit must revoke");
            corner.setBlock(0,6,0,0);
            eq(a.blocks(shell).isEmpty(),"neighbor clear must restore");
            cases+=3;
            slots(level,square,pool);
            nativeAirSweeps(level,heldPositions);
            eq(loads.get()==before,"new load or ticket work");
            System.out.println("ResidentHeldAirRowsTest: "+cases+" live scalar-vs-row collision and movement comparisons; stale-proof edits, missing shells, no added loads");
        }
    }
}
