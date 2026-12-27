package calcite.world;

import calcite.world.SavedMapRenderer.Area;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;

/** Actual stock Nether density adaptation and exact independent structure feature cuts. */
public final class SharedStructuredTerrainTest {
    private static void check(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    public static void main(String[] args)throws Exception{
        String[] env={"CALCITE_TEST_SURFACE_ASSETS","CALCITE_TEST_CARVER_ASSETS","CALCITE_TEST_FEATURE_FACTS",
                "CALCITE_TEST_STRUCTURE_ASSETS","CALCITE_TEST_VANILLA_BUNDLE"};
        for(var key:env)if(System.getenv(key)==null){System.out.println("needs pinned stock assets");System.exit(77);}
        var inputs=new StockGeneratorRenderer.Inputs(Path.of(System.getenv(env[0])),Path.of(System.getenv(env[1])),
                Path.of(System.getenv(env[2])),Path.of(System.getenv(env[3])),Path.of(System.getenv(env[4])));
        var surfaces=SurfaceAssets.open(inputs.surfaces());var carvers=CarverAssets.open(inputs.carvers());
        var assets=StructureAssets.open(inputs.structures(),inputs.vanillaBundle());var pools=JigsawPools.openStock(inputs.vanillaBundle());
        String noise="minecraft:nether";var level=new NoiseTerrain.Level(0,256);long seed=42;
        var source=ClimateBiomeSource.read(Map.of("type","minecraft:multi_noise","preset","minecraft:nether"));
        var a=new ChunkPos(-12,0);var b=new ChunkPos(-11,0);
        var world=FreshWorldTerrain.withStructures(noise,seed,level,source,surfaces,carvers,assets,pools);
        var proof=world.structureProof(a);
        var rigid=new StructureBeardifier.Rigid(new StructureStarts.Box(-192,55,-1,-191,58,1),StructureBeardifier.THIN,0);
        check(proof.density().rigids().contains(rigid)&&proof.adapted(),"actual stock fossil beardifier");
        var replacement=FreshWorldTerrain.withStructures(noise,seed,level,source,surfaces,carvers,assets,pools);
        check(replacement.acceptsStructureProof(a,proof),"independent stock owner refused exact receipt");
        check(!replacement.acceptsStructureProof(b,proof),"wrong position proof");
        var wrongSeed=FreshWorldTerrain.withStructures(noise,seed+1,level,source,surfaces,carvers,assets,pools);
        check(!wrongSeed.acceptsStructureProof(a,proof),"wrong seed receipt");
        var wrongSource=FreshWorldTerrain.withStructures(noise,seed,level,
                ClimateBiomeSource.read(Map.of("type","minecraft:fixed","biome","minecraft:soul_sand_valley")),surfaces,carvers,assets,pools);
        check(!wrongSource.acceptsStructureProof(a,proof),"wrong biome source receipt");
        check(!replacement.acceptsStructureProof(a,new FreshWorldTerrain.StructureProof(seed,noise,level,source,a,proof.structures(),
                new StructureBeardifier.Input(List.of(),List.of()))),"changed density proof accepted");
        var changedRefs=new LinkedHashMap<>(proof.structures().children());changedRefs.put("References",new CompoundTag(Map.of()));
        check(!replacement.acceptsStructureProof(a,new FreshWorldTerrain.StructureProof(seed,noise,level,source,a,new CompoundTag(changedRefs),proof.density())),
                "changed reference proof accepted");
        // The density contribution is real, not just structure metadata.
        var adjusted=world.provenTerrain(a);var old=replacement.filteredTerrain(a,null);
        var plain=FreshWorldTerrain.withoutStructures(noise,seed,level,source,surfaces,carvers).filteredTerrain(a,null);
        int adaptedCells=0,nonzero=0;
        var beard=new StructureBeardifier(proof.density().rigids(),proof.density().junctions());
        for(int y=0;y<256;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            int state=adjusted.terrain().state(x,y,z);
            check(state==old.state(x,y,z),"proven terrain differs from ordinary structure owner");
            if(state!=plain.state(x,y,z))adaptedCells++;
            if(beard.value((a.x()<<4)+x,y,z)!=0f)nonzero++;
        }
        check(adaptedCells==781&&nonzero==4056,"pinned actual density/terrain adaptation count");
        check(adjusted.proof().equals(proof),"terrain receipt differs from exact input");
        int independent=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(a,1)).size()
                +FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(b,1)).size();
        int union=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(List.of(a,b),1)).size();
        var baseline=new HashMap<ChunkPos,byte[]>();var scratch=new ArrayList<Path>();
        var sidecars=new ArrayList<Map<ChunkPos,List<CompoundTag>>>();int[] bytes={0},bodies={0},fossils={0};
        var result=StockGeneratorChecker.check(inputs,seed,"minecraft:the_nether",
                new Area(a.x()<<4,0,(b.x()<<4)+15,15),List.of(1,2),System.out::println,(run,folder,entities)->{
                    scratch.add(folder);sidecars.add(entities);
                    for(var p:List.of(a,b))try(var file=AnvilRegionFile.openReadOnly(folder,p.regionX(),p.regionZ())){
                        var raw=file.read(p).orElseThrow();var original=baseline.putIfAbsent(p,raw);
                        if(original!=null)check(Arrays.equals(original,raw),"structure-adapted physical FULL body changed "+p+" "+run);
                        var doc=ChunkNbtDocument.read(raw);
                        check(doc.status().orElseThrow().equals("minecraft:full"),"not full "+p);
                        var saved=(CompoundTag)doc.tag().children().get("structures");
                        var starts=(CompoundTag)saved.children().get("starts");
                        if(starts.children().containsKey("minecraft:nether_fossil"))fossils[0]++;
                        bytes[0]+=raw.length;bodies[0]++;
                    }
                });
        check(result.equal()&&bodies[0]==6&&fossils[0]==3,"actual fossil checker "+result);
        var serial=result.runs().getFirst();
        check(serial.sharedPairs()==0&&serial.sharedTerrainPairs()==1&&serial.sharedGeneratedTerrain()==union
                &&serial.sharedStructureProofs()==union&&serial.verifiedStructureBases()==independent
                &&serial.sharedAdaptedBases()==4,"missing positive shared structure proofs "+serial);
        for(var done:result.runs().subList(1,3))check(done.sharedGeneratedTerrain()==0&&done.peakActive()==2,"parallel independent control");
        check(scratch.stream().noneMatch(Files::exists),"temporary worlds not retired");
        for(var run:sidecars){
            check(run.keySet().equals(sidecars.getFirst().keySet()),"entity positions differ");
            for(var at:run.keySet())check(GeneratorChunkDifference.entities(sidecars.getFirst().get(at),run.get(at)),"unnamed entity sidecar changed");
        }
        System.out.printf("structure-adapted checker: %d independent -> %d proven immutable terrain bases, %d adapted / %d rechecked proofs, %d changed blocks (%d density cells), %d exact FULL bodies (%d bytes), %d actual fossil starts%n",
                independent,union,serial.sharedAdaptedBases(),serial.verifiedStructureBases(),adaptedCells,nonzero,bodies[0],bytes[0],fossils[0]);
    }
}
