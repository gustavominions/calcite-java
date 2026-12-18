package calcite.world;

import calcite.data.JsonReader;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class CarvingGeometryTest {
    public static void main(String[] args) throws Exception {
        fixtureMasks();
        savedUpgrade();
    }

    private static void fixtureMasks() throws Exception {
        var raw=Objects.requireNonNull(CarvingGeometryTest.class.getResourceAsStream("/calcite/oracle/carver-synthetic-fixtures.json"));
        Map<?,?> row;
        try(raw) {
            var fixtures=(List<?>)JsonReader.parseFrame(new String(raw.readAllBytes(),StandardCharsets.UTF_8));
            row=(Map<?,?>)((Map<?,?>)fixtures.getFirst()).get("source");
        }
        var shape=ClimateRouter.list(row.get("level"));
        var level=new NoiseTerrain.Level(SurfaceAssets.i(shape.get(0)),SurfaceAssets.i(shape.get(1)));
        var bounds=new CarverProviders.Bounds(-64,384,63);
        var source=ClimateRouter.list(row.get("carvers")).stream().map(CarvingGeometry::parse).toList();
        var result=new ByteArrayOutputStream();
        try(var bytes=new DataOutputStream(result)) {
            for(var item:ClimateRouter.list(row.get("ops"))) {
                var step=ClimateRouter.list(item);
                long seed=Long.parseLong(SurfaceAssets.text(row.get("seed")));
                int x=SurfaceAssets.i(step.get(1)),z=SurfaceAssets.i(step.get(2));
                var mask=CarvingGeometry.generate(seed,x,z,level,bounds,false,(cx,cz)->source);
                if(mask.size()==0||mask.carved(-1,0,0)||mask.carved(0,level.topExclusive(),0))
                    throw new AssertionError("carving mask out of bounds or empty");
                for(int y=level.topExclusive()-7;y<level.topExclusive();y++)
                    for(int lx=0;lx<16;lx++) for(int lz=0;lz<16;lz++)
                        if(mask.carved(lx,y,lz)) throw new AssertionError("protected roof leaked into ordinary carving");
                bytes.writeInt(mask.words().length);
                for(long word:mask.words()) bytes.writeLong(word);
            }
        }
        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(result.toByteArray()));
        if(!EXPECTED_MASK.equals(hash)) throw new AssertionError("pinned carver mask: "+hash);
    }

    private static final String EXPECTED_MASK="601379ec2095dcff9d8b97c96ba3b07295368e9b0953547f6603a0a53c2b45ca";

    private static void savedUpgrade() {
        var whole=new NoiseTerrain.Level(-64,96);
        var lower=new NoiseTerrain.Level(-64,64);
        int air=id("air"),stone=id("stone"),bedrock=id("bedrock"),deep=id("deepslate"),water=id("water");
        int[] lowerBlocks=new int[lower.height()*256], floor=new int[256], surface=new int[256];
        Arrays.fill(lowerBlocks,stone);
        lowerBlocks[256]=water;
        var marks=new ArrayList<List<Integer>>();
        marks.add(List.of(16));
        marks.addAll(List.of(List.of(),List.of(),List.of()));
        var generated=new NoiseTerrain.Chunk(lower,lowerBlocks,floor,surface,marks);
        var original=ChunkRetrogen.read(Map.of(
                "layers",List.of(List.of(0L,0L,"minecraft:bedrock")),
                "blocks",List.of(List.of(0L,5L,0L,"minecraft:bedrock"),List.of(1L,11L,0L,"minecraft:water")),
                "missing_bedrock",List.of(List.of(16L,-16L)), "target_status","minecraft:features"
        ),whole);
        var output=original.apply(whole,generated);
        same(output.state(0,-63,0),air,"missing-bedrock column");
        same(output.state(1,-63,0),stone,"adjacent carver column");
        same(output.state(0,0,0),deep,"old bedrock converted");
        same(output.state(0,5,0),bedrock,"saved block outside bottom five preserved");
        same(output.state(1,11,0),water,"upper saved water kept");
        same(output.worldSurface(1,0),12,"surface reprime");
        same(output.oceanFloor(1,0),1,"floor reprime ignores saved fluids");
        if(!output.fluidUpdates(-4).equals(List.of(16))) throw new AssertionError("preexisting generated fluid mark must survive the bedrock mask");
    }

    private static int id(String name) { return SurfaceAssets.state("minecraft:"+name); }
    private static void same(int a,int b,String what) { if(a!=b) throw new AssertionError(what+": "+a+" != "+b); }
}
