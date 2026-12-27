package calcite.runtime;

import calcite.game.ChunkTickets;
import calcite.game.ScheduledBlockTicks;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Native dry map pixel sampling through the actual current FULL owner. */
public final class StockMapDryTerrainOwnerTest {
    private static final ChunkPos AT=new ChunkPos(-1,-1),OUT=new ChunkPos(80,80);
    private static final int X=-16,Z=-16;
    private static int state(String id){return VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:"+id));}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void replace(TicketedStockLevel level,int dx,int y,int dz,int state){
        eq(level.lighting().replace(new BlockPos(X+dx,y,Z+dz),state).isPresent(),true);
    }
    private static void physical(Path root)throws Exception{
        SavedWorldStartTest.setUp(root);StockLocalBlockCommandOwnerTest.seed(root);
        var region=root.resolve("dimensions/minecraft/overworld/region").resolve("r.-1.-1.mca");
        var spec=new TicketedStockWorld.Spec("minecraft:overworld",StockLocalBlockCommandOwnerTest.settings(root),SavedChunkTicks.stockOwner(),
                at->{throw new AssertionError("map sample requested generation "+at);},
                owner->new TicketedStockSimulation.Hooks(){
                    public void block(ScheduledBlockTicks.Owned t){throw new AssertionError();}
                    public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError();}
                    public void save(calcite.game.BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time){}
                },2,2,true,1,1,()->false,t->{});
        try(var saved=SavedWorldStart.open(root);var world=new TicketedStockWorld(saved,spec)){
            var level=world.level();
            // Physical bytes exist on disk but are not a published holder.
            eq(level.stockDryMapPixel(X,Z,0).isEmpty(),true);
            eq(level.stockDryMapPixel(OUT.x()*16,OUT.z()*16,0).isEmpty(),true);
            var restored=new ArrayList<TicketSavedData.Restored>();
            for(int z=-2;z<=0;z++)for(int x=-2;x<=0;x++)restored.add(new TicketSavedData.Restored(
                    new ChunkPos(x,z),new ChunkTickets.Ticket(ChunkTickets.Type.SPAWN_SEARCH,33)));
            level.restoreTickets(restored);
            // Demand exists but has not published its image yet.
            eq(level.stockDryMapPixel(X,Z,0).isEmpty(),true);
            for(var pos:level.fullDemand())StockLocalBlockCommandOwnerTest.load(level,pos);
            level.settleBetweenTicks();eq(level.fullResident(AT),true);
            var disk=Files.readAllBytes(region);var demand=Set.copyOf(level.fullDemand());
            for(int scale=0;scale<=4;scale++){
                eq(level.stockDryMapPixel(X,Z,scale).orElseThrow(),new WorldChunk.DryMapPixel(11,-64,1<<scale));
            }
            eq(Arrays.equals(disk,Files.readAllBytes(region)),true);
            eq(Set.copyOf(level.fullDemand()),demand);
            eq(level.stockDryMapPixel(X+1,Z,1).isEmpty(),true); // unaligned
            eq(level.stockDryMapPixel(X,Z,5).isEmpty(),true); // invalid map scale
            int stone=state("stone"),glass=state("glass"),dirt=state("dirt"),water=state("water"),air=state("air");
            // Actual mutable lighting/heightmap owner edits. Read-only
            // physical payload remains irrelevant to a current holder:
            // the native map samples the live heightmap and blocks.
            replace(level,0,5,0,stone);replace(level,0,6,0,glass);
            replace(level,0,7,1,dirt);replace(level,1,9,0,dirt);replace(level,1,11,1,stone);
            var current=level.stockDryMapPixel(X,Z,1).orElseThrow();
            eq(current,new WorldChunk.DryMapPixel(11,8,2)); // exact tie: stone encountered first
            eq(level.stockDryMapPixel(X,Z,0).orElseThrow(),new WorldChunk.DryMapPixel(11,5,1));
            eq(current.shaded(0,64,64),(byte)46);
            eq(current.shaded(8,64,64),(byte)45);
            eq(current.shaded(9,64,64),(byte)44);
            eq(current.shaded(9,64,65),(byte)45);
            replace(level,0,12,0,water);
            eq(level.stockDryMapPixel(X,Z,1).isEmpty(),true); // unsupported water-depth branch
            replace(level,0,12,0,air);
            eq(level.stockDryMapPixel(X,Z,1).orElseThrow(),current);
            byte[] editedDisk=Files.readAllBytes(region);
            for(int i=0;i<20;i++)eq(level.stockDryMapPixel(X,Z,1).orElseThrow(),current);
            eq(Arrays.equals(editedDisk,Files.readAllBytes(region)),true);
            eq(Set.copyOf(level.fullDemand()),demand);
            for(int i=0;i<=ChunkTickets.Type.SPAWN_SEARCH.timeout;i++)level.ageTickets(true);
            eq(level.fullResident(AT),false);eq(level.stockDryMapPixel(X,Z,1).isEmpty(),true);
            eq(level.stockDryMapPixel(OUT.x()*16,OUT.z()*16,0).isEmpty(),true);
        }
    }
    private static void pure(){
        var stock=ChunkProperties.vanilla26_4_1();var chunk=new WorldChunk(-64,24,stock);
        int dirt=state("dirt"),stone=state("stone"),grass=state("grass_block");
        // Every scale's exact mean and first-tie behavior. Flat map
        // pixels can be independently checked without a live scan.
        for(int x=0;x<16;x++)for(int z=0;z<16;z++){
            int y=-10+x+z;int s=x<8?dirt:stone;
            chunk.setBlock(x,y,z,s);
        }
        for(int exp=0;exp<=4;exp++){
            int n=1<<exp;var read=chunk.stockDryMapPixel(0,0,exp).orElseThrow();
            eq(read,new WorldChunk.DryMapPixel(10,-10+n-1,n));
        }
        chunk.setBlock(0,0,0,grass);
        eq(chunk.stockDryMapPixel(0,0,0).orElseThrow(),new WorldChunk.DryMapPixel(1,0,1));
        eq(chunk.stockDryMapPixel(Integer.MAX_VALUE,0,0).isEmpty(),true);
        int wet=VanillaWorldRegistries.v26_4_1().blockStates().decode(new CompoundTag(Map.of(
                "id",new StringTag("minecraft:oak_slab"),"properties",new CompoundTag(Map.of(
                "type",new StringTag("bottom"),"waterlogged",new StringTag("true"))))));
        chunk.setBlock(0,1,0,wet);
        eq(chunk.stockDryMapPixel(0,0,0).isEmpty(),true);
        var extended=new WorldChunk(-64,24,stock.withAppendedStates(List.of(new ChunkProperties.CustomState(false,false,false,false,true))));
        eq(extended.stockDryMapPixel(0,0,0).isEmpty(),true); // no guessed custom color
    }
    public static void main(String[] args)throws Exception{
        pure();var root=Files.createTempDirectory("stock-map-dry-terrain");
        try{physical(root);System.out.println("native dry map pixel prerequisites: 5 scales, transparent descent, first color tie, exact signed height / shade, current FULL Anvil holder + edits, no read/write/ticket widening, fluid and withdrawn/custom refused");}
        finally{try(var paths=Files.walk(root)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
