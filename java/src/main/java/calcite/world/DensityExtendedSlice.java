package calcite.world;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.Map;

/** Opt-in replay of composed detached density transforms. */
public final class DensityExtendedSlice {
    private static final Set<String> ROUTER=Set.of("temperature","vegetation","continents","erosion","depth","ridges","chunk_surface_level","final_density");
    private DensityExtendedSlice() {}
    public record Result(Map<String,Object> output, List<byte[]> blobs) {}

    public static Result run(Map<?,?> input, List<byte[]> blobs) {
        return run(input,blobs,null);
    }

    public static Result run(Map<?,?> input,List<byte[]> blobs,StockDensityAssets assets) {
        Map<?,?> normalized=input;
        int minY=-64,height=384,sea=63;
        if(input.containsKey("settings")&&assets!=null) {
            if(input.containsKey("legacy_random")) throw new IllegalArgumentException("legacy_random comes from the settings");
            var preset=assets.settings(SurfaceAssets.text(input.get("settings")));
            minY=preset.minY();height=preset.height();sea=preset.sea();
            var copy=new LinkedHashMap<>(input);
            copy.remove("settings");
            var functions=new ArrayList<>();
            for(var raw:ClimateRouter.list(input.get("functions"))) {
                if(raw instanceof Map<?,?> root && root.size()==1 && root.containsKey("router")) {
                    String name=SurfaceAssets.text(root.get("router"));
                    Object expression=preset.fields().get(name);
                    if(!ROUTER.contains(name)||expression==null)
                        throw new UnsupportedOperationException("unknown stock noise router field "+name);
                    functions.add(Map.of("function",expression));
                } else functions.add(raw);
            }
            var framed=new LinkedHashMap<String,Object>();
            copy.forEach((k,v)->framed.put(SurfaceAssets.text(k),v));
            framed.put("legacy_random",preset.legacy());
            framed.put("functions",functions);
            normalized=framed;
        }
        var reader = new DensitySliceReader(normalized,true,true,assets,minY,height,sea);
        try {
            var result=DirectDensitySlice.runRoots(normalized,blobs,"extended density",reader::extendedRoot);
            return new Result(result.output(),result.blobs());
        } catch(DensityCompileRejection rejected) {
            return new Result(rejected.output(),List.of());
        }
    }
}
