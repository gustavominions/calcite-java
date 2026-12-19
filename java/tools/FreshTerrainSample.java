package calcite.world;

import calcite.data.JsonReader;
import calcite.wire.NbtCodec.CompoundTag;
import java.io.DataOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Replay a default-carver case through the fresh-world entry point. Local tooling only. */
public final class FreshTerrainSample {
    public static void main(String[] args) throws Exception {
        var input=(Map<?,?>)JsonReader.parseFrame(Files.readString(Path.of(args[0])));
        var shape=(List<?>)input.get("level");
        var level=new NoiseTerrain.Level(n(shape.get(0)),n(shape.get(1)));
        long seed=Long.parseLong((String)input.get("seed"));
        var world=FreshWorldTerrain.withoutStructures((String)input.get("settings"),seed,level,
                ClimateBiomeSource.read(input.get("source")),SurfaceAssets.open(Path.of(args[1])),
                CarverAssets.open(Path.of(args[2])));
        var out=new DataOutputStream(System.out);
        for(var entry:(List<?>)input.get("ops")) {
            var op=(List<?>)entry;
            if(op.size()!=3 || !"carve".equals(op.get(0))) throw new IllegalArgumentException("expected carve");
            var pos=new ChunkPos(n(op.get(1)),n(op.get(2)));
            var generated=world.generate(pos);
            requireEmptyStructures(generated.structures());
            TerrainOracle.writeChunk(generated.terrain(),out);
            if(args.length>3 && "--handoff".equals(args[3])) {
                var assembled=world.assemble(pos);
                requireEmptyStructures(assembled.structures());
                var body=assembled.terrain().column();
                for(int y=level.minY();y<level.topExclusive();y++) for(int z=0;z<16;z++) for(int x=0;x<16;x++)
                    if(body.block(x,y,z)!=generated.terrain().state(x,y,z))
                        throw new IllegalStateException("handoff block differs at "+pos+" / "+x+","+y+","+z);
                if(assembled.terrain().noiseBiomes().size()!=level.height()/16
                        || assembled.terrain().postProcessing().size()!=level.height()/16)
                    throw new IllegalStateException("handoff section count differs");
            }
        }
        out.flush();
    }
    private static void requireEmptyStructures(CompoundTag tag) {
        for(String key:List.of("starts","References"))
            if(!(tag.children().get(key) instanceof CompoundTag c) || !c.children().isEmpty())
                throw new IllegalStateException("unexpected structure metadata: "+key);
    }
    private static int n(Object value) { return Math.toIntExact((Long)value); }
}
