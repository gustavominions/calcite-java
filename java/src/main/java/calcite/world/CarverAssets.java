package calcite.world;

import calcite.data.JsonReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;

/** User-generated, explicitly loaded and authenticated local carver configuration. */
public final class CarverAssets {
    private static final int LIMIT=1024*1024;
    public static final String FILE_HASH="8f9bb1d5b39ffc1355b2072b5733c6209e0d1666cb61928a0b7a3eb6369b5c8e";
    public static final String CONTENT_HASH="53ec7ecc9544a671e1c0ef636f84253a66b31e2d156274e8b81994638a4e0ad7";
    private final Map<?,?> configs, biomes, tags;
    private final Set<Integer> uncarvable;

    private CarverAssets(List<?> asset) {
        configs=SurfaceAssets.map(asset.get(0));
        biomes=SurfaceAssets.map(asset.get(1));
        tags=SurfaceAssets.map(asset.get(2));
        var banned=new HashSet<Integer>();
        for(var item:ClimateRouter.list(asset.get(3))) banned.add(SurfaceAssets.state(item));
        uncarvable=Set.copyOf(banned);
    }

    public static CarverAssets open(Path input) throws IOException {
        if(!Files.isRegularFile(input)||Files.size(input)>LIMIT) throw new IOException("not a bounded generated carver asset");
        try {
            byte[] raw;
            try(var in=Files.newInputStream(input)) { raw=in.readNBytes(LIMIT+1); }
            var digest=MessageDigest.getInstance("SHA-256");
            if(raw.length>LIMIT||!FILE_HASH.equals(HexFormat.of().formatHex(digest.digest(raw))))
                throw new IOException("carver asset file SHA-256 mismatch");
            byte[] payload;
            try(var in=new GZIPInputStream(new ByteArrayInputStream(raw))) { payload=in.readNBytes(LIMIT+1); }
            if(payload.length>LIMIT||!CONTENT_HASH.equals(HexFormat.of().formatHex(digest.digest(payload))))
                throw new IOException("carver asset content SHA-256 mismatch");
            var table=ClimateRouter.list(JsonReader.parseFrame(new String(payload,StandardCharsets.US_ASCII)));
            if(table.size()!=4) throw new IOException("incorrect carver asset schema");
            return new CarverAssets(table);
        } catch(NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    Set<Integer> uncarvable() { return uncarvable; }

    List<CarvingGeometry.Carver> forBiome(String key,Map<String,CarvingGeometry.Carver> cache) {
        return list(biomes.get(key),cache);
    }

    List<CarvingGeometry.Carver> list(Object source,Map<String,CarvingGeometry.Carver> cache) {
        var out=new ArrayList<CarvingGeometry.Carver>();
        if(source instanceof List<?> list) {
            if(list.size()>4096) throw new IllegalArgumentException("too many carvers");
            for(var entry:list) resolve(entry,cache,out,0);
        } else resolve(source,cache,out,0);
        return List.copyOf(out);
    }

    private void resolve(Object entry,Map<String,CarvingGeometry.Carver> cache,List<CarvingGeometry.Carver> out,int depth) {
        if(depth>64||out.size()>4096) throw new IllegalArgumentException("carver tag budget");
        if(entry instanceof String label) {
            if(label.startsWith("#")) {
                List<?> members=ClimateRouter.list(tags.get(ClimateRouter.qualified(label.substring(1))));
                for(var member:members) {
                    if(member instanceof Map<?,?> row) {
                        String id=SurfaceAssets.text(row.get("id"));
                        if(!Boolean.FALSE.equals(row.get("required"))||has(id)) resolve(id,cache,out,depth+1);
                    } else resolve(member,cache,out,depth+1);
                }
            } else {
                String id=ClimateRouter.qualified(label);
                if(!configs.containsKey(id)) throw new IllegalArgumentException("unknown carver "+id);
                out.add(cache.computeIfAbsent(id,raw->CarvingGeometry.parse(configs.get(raw))));
            }
        } else out.add(CarvingGeometry.parse(entry));
    }

    private boolean has(String key) {
        return key.startsWith("#")?tags.containsKey(ClimateRouter.qualified(key.substring(1))):configs.containsKey(ClimateRouter.qualified(key));
    }
}
