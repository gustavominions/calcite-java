package calcite.world;

import java.nio.file.Path;
import java.util.Map;

/** Actual stock structure→density→surface/carver owner handoff, on CPU alone. */
public final class NativeSurfaceHandoffTest {
    private static int blocks,biomes,heights,marks,carvedCells,adaptedCells;
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static ClimateBiomeSource biomeSource(String name) {
        return ClimateBiomeSource.read(Map.of("type","minecraft:multi_noise","preset","minecraft:"+name));
    }
    private static void compare(FreshWorldTerrain.Column a,FreshWorldTerrain.Column b) {
        check(a.position().equals(b.position())&&a.structures().equals(b.structures()),"structure metadata");
        check(a.noiseBiomes().size()==b.noiseBiomes().size(),"biome sections");
        for(int i=0;i<a.noiseBiomes().size();i++) {
            var x=a.noiseBiomes().get(i);var y=b.noiseBiomes().get(i);
            check(x.sameExact(y),"biome palette");biomes+=x.entries();
        }
        var level=a.terrain().level();
        check(level.equals(b.terrain().level()),"level extent");
        for(int z=0;z<16;z++)for(int x=0;x<16;x++) {
            check(a.terrain().oceanFloor(x,z)==b.terrain().oceanFloor(x,z) &&
                a.terrain().worldSurface(x,z)==b.terrain().worldSurface(x,z),"surface/carving heights");
            heights+=2;
            for(int y=level.minY();y<level.topExclusive();y++) {
                check(a.terrain().state(x,y,z)==b.terrain().state(x,y,z),"surface/carving block "+x+","+y+","+z);
                blocks++;
            }
        }
        for(int sy=level.minY()>>4;sy<level.topExclusive()>>4;sy++){
            check(a.terrain().fluidUpdates(sy).equals(b.terrain().fluidUpdates(sy)),"fluid postprocess order");
            marks+=a.terrain().fluidUpdates(sy).size();
        }
    }
    private static int changes(NoiseTerrain.Chunk a,NoiseTerrain.Chunk b) {
        int count=0;
        for(int y=a.level().minY();y<a.level().topExclusive();y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
            if(a.state(x,y,z)!=b.state(x,y,z))count++;
        return count;
    }
    public static void main(String[] args)throws Exception{
        String[] vars={"CALCITE_TEST_SURFACE_ASSETS","CALCITE_TEST_CARVER_ASSETS",
            "CALCITE_TEST_STRUCTURE_ASSETS","CALCITE_TEST_VANILLA_BUNDLE"};
        for(String key:vars)if(System.getenv(key)==null){System.out.println("needs pinned stock assets");System.exit(77);}
        var surface=SurfaceAssets.open(Path.of(System.getenv(vars[0])));
        var carvers=CarverAssets.open(Path.of(System.getenv(vars[1])));
        var assets=StructureAssets.open(Path.of(System.getenv(vars[2])),Path.of(System.getenv(vars[3])));
        var pools=JigsawPools.openStock(Path.of(System.getenv(vars[3])));

        long seed=42;
        var nether=biomeSource("nether");
        var tall=new NoiseTerrain.Level(0,256);
        var world=FreshWorldTerrain.withStructures("nether",seed,tall,nether,surface,carvers,assets,pools);
        var reference=FreshWorldTerrain.withStructures("nether",seed,tall,nether,surface,carvers,assets,pools);
        var unstructured=FreshWorldTerrain.withoutStructures("nether",seed,tall,nether,surface,carvers);
        for(var chunk:new ChunkPos[]{new ChunkPos(-12,0),new ChunkPos(-11,0)}){
            if(chunk.x()==-12)check(world.structureProof(chunk).adapted(),"expected actual stock fossil influence "+chunk);
            var baseline=world.generate(chunk);
            var packed=reference.generateCpuReference(chunk);
            compare(baseline,packed);
            // The reference did not discard the actual beardifier.
            adaptedCells+=changes(baseline.terrain(),unstructured.generate(chunk).terrain());
            compare(baseline,reference.generate(chunk));
        }

        var over=biomeSource("overworld");
        var height=new NoiseTerrain.Level(-64,384);
        var old=FreshWorldTerrain.withoutStructures("overworld",seed,height,over,surface,carvers);
        var given=FreshWorldTerrain.withoutStructures("overworld",seed,height,over,surface,carvers);
        var surfaceOnly=new SurfaceTerrain(surface,"overworld",seed,over,null);
        for(var chunk:new ChunkPos[]{new ChunkPos(0,0),new ChunkPos(-3,5),new ChunkPos(-3,6)}){
            var normal=old.generate(chunk);
            compare(normal,given.generateCpuReference(chunk));
            carvedCells+=changes(normal.terrain(),surfaceOnly.chunk(chunk.x(),chunk.z(),height));
        }
        // Signed partial/no-overlap cases preserve level-relative heightmaps.
        var partial=new NoiseTerrain.Level(-48,16);
        var shortOver=FreshWorldTerrain.withoutStructures("overworld",seed,partial,over,surface,carvers);
        var pos=new ChunkPos(-3,5);
        compare(shortOver.generate(pos),shortOver.generateCpuReference(pos));
        var disjoint=new NoiseTerrain.Level(-64,16);
        var shortNether=FreshWorldTerrain.withoutStructures("nether",seed,disjoint,nether,surface,carvers);
        compare(shortNether.generate(pos),shortNether.generateCpuReference(pos));

        check(adaptedCells>=781,"fossil adaptation missing");
        check(carvedCells>0&&marks>0,"real carver/mark evidence missing");
        System.out.printf("Native stock surface/carver handoff: %d blocks, %d heights, %d biome cells, %d marks; %d actual structure-adapted and %d carved blocks%n",
            blocks,heights,biomes,marks,adaptedCells,carvedCells);
    }
}
