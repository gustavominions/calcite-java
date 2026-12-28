package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Aabb;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Native CAL-3225 flat-layer collision receipt over actual saved columns,
 * preserving ordinary held scalar traversal when a full row doesn't match. */
public final class StockFlatCollisionRowsTest {
    private static final ChunkPos WEST=new ChunkPos(0,0),EAST=new ChunkPos(1,0);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final int STONE=id("stone"),DIRT=id("dirt"),WATER=id("water");
    private static int id(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static ChunkNbtDocument flat(ChunkPos at){
        var initial=ChunkNbtDocument.createFull(at,-4);
        var fields=new LinkedHashMap<>(initial.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        for(int z=0;z<16;z++)for(int x=0;x<16;x++)palette.set(x,15,z,STONE);
        return initial.withTag(new CompoundTag(fields)).withSection(ChunkSectionNbt.create(3).withPalette(palette.kind(),REG.blockStates(),palette));
    }
    private static TicketedStockLevel level(Path storage){
        return TicketedStockReadinessTest.level(new TicketedStockChunks.Storage(){
            private final Map<ChunkPos,ChunkNbtDocument> docs=new HashMap<>();
            @Override public Optional<FreshStockLighting.Full> load(ChunkPos at)throws IOException{
                if(!at.equals(WEST)&&!at.equals(EAST))return Optional.empty();
                try(var file=AnvilRegionFile.openReadOnly(storage,at.regionX(),at.regionZ())){
                    var physical=ChunkNbtDocument.read(file.read(at).orElseThrow());
                    var doc=docs.getOrDefault(at,physical);docs.putIfAbsent(at,doc);
                    var loaded=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true));
                    return Optional.of(new FreshStockLighting.Full(loaded.packet(),new SavedChunkTicks.Queues(List.of(),List.of()),doc));
                }
            }
            @Override public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos at,FreshStockLighting.Generated generated,AtomicBoolean allowed){
                throw new AssertionError("flat collision must not create demand");
            }
            @Override public void save(ChunkPos at,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean allowed){
                // Adjacent FULL arrival may settle its pending ordinary light
                // frames. Keep that fixture-local owner exact; the source MCA
                // remains read-only and is independently reopened below.
                if(!allowed.get()||!docs.replace(at,before,after))throw new AssertionError("unexpected fixture save");
            }
        });
    }
    private static LiveItemPhysics physics(TicketedStockLevel level)throws IOException{
        var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{});
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos at,int n){throw new AssertionError();}
            public void event(BlockPos at,int id,int n){throw new AssertionError();}
            public void sound(BlockPos at,String name){throw new AssertionError();}
            public void blockChanged(BlockPos at){throw new AssertionError();}
        },new Random(0),1,2,false,true,true);
        var physics=new LiveItemPhysics(level,shapes,-64,320,play,true,true);
        physics.residentFluids(new LiveFluidCurrents(play,fluids));return physics;
    }
    private static void fixture(Path root)throws Exception{
        try(var level=level(root);var hold=level.holdSpawn(WEST)){
            StockLocalBlockCommandOwnerTest.load(level,WEST);StockLocalBlockCommandOwnerTest.load(level,EAST);
            var west=level.editable(WEST).orElseThrow().world();var east=level.editable(EAST).orElseThrow().world();
            var physics=physics(level);var feet=new Vec3(15.75,64,8);var width=.52F*4;
            var asks=List.of(new Vec3(0,-.08,0),new Vec3(.24,-.08,.12),new Vec3(.125,.42,-.1),new Vec3(-.25,0,0));
            var expected=new ArrayList<LiveItemEntities.DryFloor>();
            eq(west.stockUniformRow(63),STONE);eq(east.stockUniformRow(63),STONE);eq(west.stockUniformRow(64),0);
            try(var reads=new HeldCollisionReads(level)){
                eq(reads.uniformPlane(11,4,20,12,63),STONE);
                eq(reads.slots(),List.of(new HeldCollisionReads.Slot(EAST,true),new HeldCollisionReads.Slot(WEST,true)));
                eq(reads.uniformPlane(11,4,36,12,63),-1); // exact existing read scope, missing column
            }
            for(var ask:asks){
                var got=physics.simpleDryFloorCarry(feet,width,width,ask,true);
                if(got==null)throw new AssertionError("flat floor refused "+ask);
                expected.add(got);
            }
            // Real ordinary collision collector with a solid whole layer.
            // The two-column cold proof emits the exact same ordered
            // contact shapes and body results as the scalar mixed-row cut.
            var collision=new Aabb(14.75,63.5,7.25,17.25,64.25,9.75);
            long rows=physics.flatSweepRows();
            var contacts=physics.blocks(collision).stream().map(c->List.of(c.block(),c.shape().boxes())).toList();
            if(contacts.size()!=12||physics.flatSweepRows()<=rows)throw new AssertionError("whole non-air sweep not used "+contacts.size());
            var motions=new ArrayList<LiveItemEntities.Move>();rows=physics.flatSweepRows();
            for(var ask:asks)motions.add(physics.moveBody(feet,ask,width,width));
            if(physics.flatSweepRows()<=rows)throw new AssertionError("whole sweep not used by ordinary body move");
            // Outside the physical sweep but within its chunks: exact row
            // cache must decline, old rectangle-wise proof still succeeds.
            west.setBlock(0,63,0,DIRT);east.setBlock(15,63,15,DIRT);
            eq(west.stockUniformRow(63),-1);eq(east.stockUniformRow(63),-1);
            rows=physics.flatSweepRows();
            eq(physics.blocks(collision).stream().map(c->List.of(c.block(),c.shape().boxes())).toList(),contacts);
            eq(physics.flatSweepRows(),rows);
            for(int i=0;i<asks.size();i++)eq(physics.moveBody(feet,asks.get(i),width,width),motions.get(i));
            for(int i=0;i<asks.size();i++)eq(physics.simpleDryFloorCarry(feet,width,width,asks.get(i),true),expected.get(i));
            west.setBlock(0,63,0,STONE);east.setBlock(15,63,15,STONE);
            eq(west.stockUniformRow(63),STONE);eq(east.stockUniformRow(63),STONE);
            // An edited support in the covered area must be seen even if
            // occupancy doesn't change: same non-air count, different state.
            east.setBlock(0,63,8,DIRT);eq(east.stockUniformRow(63),-1);
            eq(physics.simpleDryFloorCarry(feet,width,width,asks.getFirst(),true),null);
            east.setBlock(0,63,8,STONE);
            east.setBlock(0,64,8,WATER);eq(east.stockUniformRow(64),-1);
            eq(physics.simpleDryFloorCarry(feet,width,width,asks.getFirst(),true),null);
            east.setBlock(0,64,8,0);eq(east.stockUniformRow(64),0);
            for(int i=0;i<asks.size();i++)eq(physics.simpleDryFloorCarry(feet,width,width,asks.get(i),true),expected.get(i));
            west.recount();eq(west.stockUniformRow(63),STONE);
        }
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("native-stock-flat-rows");
        try{
            var west=flat(WEST).bytes();var east=flat(EAST).bytes();
            try(var file=AnvilRegionFile.open(root,0,0,true)){
                file.write(WEST,west,AnvilCompression.DEFLATE,42);
                file.write(EAST,east,AnvilCompression.DEFLATE,42);
            }
            fixture(root);fixture(root);
            try(var file=AnvilRegionFile.openReadOnly(root,0,0)){
                eq(Arrays.equals(file.read(WEST).orElseThrow(),west),true);
                eq(Arrays.equals(file.read(EAST).orElseThrow(),east),true);
            }
            var custom=new WorldChunk(0,1,ChunkProperties.vanilla26_4_1().withAppendedStates(List.of(new ChunkProperties.CustomState(true,false,false,false,false))));
            eq(custom.stockUniformRow(0),-1);
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("native flat-layer proof: two physical cold FULL columns, ordered 12 solid contacts and actual body moves vs scalar, cross-edge floor, outside edits, inside changes, missing and custom refusal");
    }
}
