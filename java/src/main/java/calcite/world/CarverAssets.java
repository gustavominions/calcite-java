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
import java.util.LinkedHashSet;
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
        var registry=VanillaWorldRegistries.v26_4_1();
        var types=new HashSet<Integer>();
        for(var item:ClimateRouter.list(asset.get(3))) types.add(registry.blockType(SurfaceAssets.state(item)));
        // The tag contains blocks, and protects every state of each tagged block.
        var banned=new HashSet<Integer>();
        for(int state=0;state<registry.blockStates().size();state++)
            if(types.contains(registry.blockType(state))) banned.add(state);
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
            for(var entry:list) {
                // LIST_CODEC accepts a tag in place of the whole holder set. Each
                // element of an explicit list is a single holder, which cannot be a tag.
                if(entry instanceof String label&&label.startsWith("#"))
                    throw new IllegalArgumentException("carver tag in holder list");
                resolve(entry,cache,out,0);
            }
        } else resolve(source,cache,out,0);
        return List.copyOf(out);
    }

    private void resolve(Object entry,Map<String,CarvingGeometry.Carver> cache,List<CarvingGeometry.Carver> out,int depth) {
        if(depth>64||out.size()>4096) throw new IllegalArgumentException("carver tag budget");
        if(entry instanceof String label) {
            if(label.startsWith("#")) {
                var ids=new LinkedHashSet<String>();
                tag(ClimateRouter.qualified(label.substring(1)),ids,new HashSet<>(),depth);
                for(String id:ids) resolve(id,cache,out,depth+1);
            } else {
                String id=ClimateRouter.qualified(label);
                if(!configs.containsKey(id)) throw new IllegalArgumentException("unknown carver "+id);
                out.add(cache.computeIfAbsent(id,raw->CarvingGeometry.parse(configs.get(raw))));
            }
        } else out.add(CarvingGeometry.parse(entry));
    }

    private void tag(String id,Set<String> out,Set<String> visiting,int depth) {
        if(depth>64||out.size()>4096) throw new IllegalArgumentException("carver tag budget");
        if(!visiting.add(id)) throw new IllegalArgumentException("carver tag cycle "+id);
        try {
            if(!tags.containsKey(id)) throw new IllegalArgumentException("unknown carver tag "+id);
            for(var member:ClimateRouter.list(tags.get(id))) {
                String key;
                boolean required=true;
                if(member instanceof Map<?,?> row) {
                    key=SurfaceAssets.text(row.get("id"));
                    required=!Boolean.FALSE.equals(row.get("required"));
                } else key=SurfaceAssets.text(member);
                if(!required&&!has(key)) continue;
                if(key.startsWith("#")) tag(ClimateRouter.qualified(key.substring(1)),out,visiting,depth+1);
                else {
                    String full=ClimateRouter.qualified(key);
                    if(!configs.containsKey(full)) throw new IllegalArgumentException("unknown carver "+full);
                    out.add(full);
                    if(out.size()>4096) throw new IllegalArgumentException("carver tag budget");
                }
            }
        } finally { visiting.remove(id); }
    }

    private boolean has(String key) {
        return key.startsWith("#")?tags.containsKey(ClimateRouter.qualified(key.substring(1))):configs.containsKey(ClimateRouter.qualified(key));
    }
}
