package calcite.world;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Projection for independently checking placement and rings before start generation is ready. */
public final class StructurePlacementOracle {
    private StructurePlacementOracle() {}
    private record Step(String kind,int x,int z,int size) {}

    public static TerrainOracle.Result run(Map<?,?> input,List<byte[]> blobs,StructureAssets assets,SurfaceAssets surfaces) throws IOException {
        return run(input,blobs,assets,surfaces,null);
    }

    public static TerrainOracle.Result run(Map<?,?> input,List<byte[]> blobs,StructureAssets assets,SurfaceAssets surfaces,
                                          JigsawPools jigsawPools) throws IOException {
        if(!blobs.isEmpty()) throw new IllegalArgumentException("`structures` takes no blobs");
        long seed=Long.parseLong(SurfaceAssets.text(input.get("seed")));
        String settings=SurfaceAssets.text(input.get("settings"));
        var dimensions=ClimateRouter.list(input.get("level"));
        if(dimensions.size()!=2) throw new IllegalArgumentException("`level` must be [min_y, height]");
        var level=new NoiseTerrain.Level(SurfaceAssets.i(dimensions.get(0)),SurfaceAssets.i(dimensions.get(1)));
        var steps=ClimateRouter.list(input.get("ops"));
        if(steps.size()>64) throw new IllegalArgumentException("at most 64 ops");
        var parsed=new ArrayList<Step>();
        for(int i=0;i<steps.size();i++) {
            var op=ClimateRouter.list(steps.get(i));
            if(op.isEmpty()) throw new IllegalArgumentException("`ops`["+i+"] must be a non-empty array");
            switch(SurfaceAssets.text(op.getFirst())) {
                case "placement" -> {
                    if(op.size()!=4) throw new IllegalArgumentException("`ops`["+i+"] must have 4 elements");
                    int size=SurfaceAssets.i(op.get(3));
                    if(size<1||size>256) throw new IllegalArgumentException("`ops`["+i+"][3] must be 1 to 256");
                    parsed.add(new Step("placement",SurfaceAssets.i(op.get(1)),SurfaceAssets.i(op.get(2)),size));
                }
                case "rings" -> {
                    if(op.size()!=1) throw new IllegalArgumentException("`ops`["+i+"] must have 1 element");
                    parsed.add(new Step("rings",0,0,0));
                }
                case "starts","bearded" -> {
                    if(op.size()!=3) throw new IllegalArgumentException("`ops`["+i+"] must have 3 elements");
                    parsed.add(new Step(SurfaceAssets.text(op.getFirst()),SurfaceAssets.i(op.get(1)),SurfaceAssets.i(op.get(2)),0));
                }
                case "ring_starts","ring_bearded" -> {
                    if(op.size()!=2) throw new IllegalArgumentException("`ops`["+i+"] must have 2 elements");
                    int n=SurfaceAssets.i(op.get(1));
                    if("ring_starts".equals(op.getFirst())&&(n<0||n>16))
                        throw new IllegalArgumentException("`ops`["+i+"][1] must be 0 to 16");
                    parsed.add(new Step(SurfaceAssets.text(op.getFirst()),0,0,n));
                }
                default -> throw new UnsupportedOperationException("structure operation is not yet supported");
            }
        }
        ClimateBiomeSource source;
        try { source=ClimateBiomeSource.read(input.get("source")); }
        catch(IllegalArgumentException bad) { return new TerrainOracle.Result(Map.of("invalid","source"),List.of()); }
        var placement=new StructurePlacements(assets,settings,seed,source);
        var bytes=new ByteArrayOutputStream();
        try(var out=new DataOutputStream(bytes)) {
            StructureStarts starts=null;
            for(var step:parsed) switch(step.kind) {
                case "rings" -> writeRings(out,placement);
                case "placement" -> writePlacement(out,placement,step);
                case "starts","bearded","ring_starts","ring_bearded" -> {
                    if(starts==null) starts=new StructureStarts(surfaces,assets,placement,seed,settings,level,source,jigsawPools);
                    switch(step.kind) {
                        case "starts" -> out.write(starts.serialized(step.x,step.z));
                        case "bearded" -> starts.bearded(step.x,step.z,out);
                        case "ring_starts" -> {
                            for(var set:placement.concentricSets()) {
                                var ring=placement.ringPositions(set);
                                int count=Math.min(step.size,ring.size());
                                out.writeInt(count);
                                for(int i=0;i<count;i++) out.write(starts.serialized(ring.get(i).x(),ring.get(i).z()));
                            }
                        }
                        case "ring_bearded" -> {
                            for(var set:placement.concentricSets()) {
                                var ring=placement.ringPositions(set);
                                boolean found=step.size>=0&&step.size<ring.size();
                                out.writeBoolean(found);
                                if(found) starts.bearded(ring.get(step.size).x(),ring.get(step.size).z(),out);
                            }
                        }
                        default -> throw new AssertionError(step.kind);
                    }
                }
                default -> throw new AssertionError(step.kind);
            }
        }
        return new TerrainOracle.Result(Map.of(),List.of(bytes.toByteArray()));
    }

    private static void writePlacement(DataOutputStream out,StructurePlacements placement,Step area) throws IOException {
        out.writeInt(placement.eligible().size());
        for(var set:placement.eligible()) {
            out.writeUTF(set.name());
            var hits=new ArrayList<ChunkPos>();
            for(int z=area.z; z<area.z+area.size; z++) for(int x=area.x; x<area.x+area.size; x++)
                if(placement.canStart(set,x,z)) hits.add(new ChunkPos(x,z));
            writePositions(out,hits);
        }
    }

    private static void writeRings(DataOutputStream out,StructurePlacements placement) throws IOException {
        var rings=placement.concentricSets();
        out.writeInt(rings.size());
        for(var set:rings) {
            out.writeUTF(set.name());
            writePositions(out,placement.ringPositions(set));
        }
    }

    private static void writePositions(DataOutputStream out,List<ChunkPos> found) throws IOException {
        out.writeInt(found.size());
        for(var pos:found) { out.writeInt(pos.x()); out.writeInt(pos.z()); }
    }
}
