package calcite.world;

import calcite.data.JsonReader;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.zip.GZIPInputStream;

/** Versioned material data dependencies, not the unprocessed data pack. */
public final class SurfaceAssets {
    public static final String FILE_SHA256="3b1e7dd617ecdbdc98d708afaa17fe57fc1de03fef321c8f1018d3543027f65b";
    public static final String CONTENT_SHA256="3d4161bab2aba6ce292df131282236dbf0c9d20c20a83a81a5d0adcdb9579bdd";
    public static final String PURE_FILE_SHA256="8cdefdf12abe2b090a9e1f15983bdfa68144873bea5d42f7209291270af78a6c";
    public static final String PURE_CONTENT_SHA256="4ba19f6cfb16bf9596e560eaaa717bbe0abf770fc253e1733fc1fd71b7f3c03d";
    private static final int MAX_BYTES=2*1024*1024;
    final Map<?,?> settings, rules, conditions, noises, biomes, densities;

    private SurfaceAssets(List<?> table) {
        settings=map(table.get(0)); rules=map(table.get(1)); conditions=map(table.get(2));
        noises=map(table.get(3)); biomes=map(table.get(4)); densities=map(table.get(5));
    }

    record Settings(String name,int minY,int height,int sea,boolean legacy,String rule) {}

    Settings readSettings(String name) {
        var data=ClimateRouter.list(settings.get(name.startsWith("minecraft:")?name.substring(10):name));
        return new Settings(ClimateRouter.qualified(name),i(data.get(0)),i(data.get(1)),i(data.get(2)),
                bool(data.get(3)),text(data.get(4)));
    }

    static int state(Object value) {
        var registry=VanillaWorldRegistries.v26_4_1();
        if(value instanceof String name) return registry.blockStates().decode(new StringTag(name));
        var raw=map(value);
        String name=text(raw.get("id"));
        var state=new HashMap<String,Tag>();
        state.put("id",new StringTag(name));
        if(raw.get("properties") instanceof Map<?,?> requested&&!requested.isEmpty()) {
            var properties=new HashMap<String,Tag>();
            requested.forEach((k,v)->{
                if(k instanceof String key&&v instanceof String option)properties.put(key,new StringTag(option));
            });
            state.put("properties",new CompoundTag(properties));
        }
        // The vanilla state codec ignores invalid property options and uses the block default.
        return registry.blockStates().decode(new CompoundTag(state));
    }

    TerrainNoise.NormalParameters noiseParameters(String id) {
        Object encoded=noises.get(id);
        if(encoded==null) throw new IllegalArgumentException("unknown material noise "+id);
        var data=ClimateRouter.list(encoded);
        var norm=switch (data.get(3)) {
            case Boolean b -> b?TerrainNoise.Normalization.ENABLED:TerrainNoise.Normalization.DISABLED;
            case String s when s.equals("legacy") -> TerrainNoise.Normalization.LEGACY;
            default -> throw new IllegalArgumentException("unknown normalization");
        };
        return new TerrainNoise.NormalParameters(number(data.get(0)),i(data.get(1)),i(data.get(2)),norm,
                ClimateRouter.list(data.get(4)).stream().map(SurfaceAssets::number).toList());
    }

    static boolean bool(Object value) {
        if(value instanceof Boolean b) return b;
        throw new IllegalArgumentException("expected boolean");
    }

    static String text(Object value) {
        if(value instanceof String s) return s;
        throw new IllegalArgumentException("expected string");
    }

    static Map<?,?> map(Object value) {
        if(value instanceof Map<?,?> m) return m;
        throw new IllegalArgumentException("expected object");
    }

    static int i(Object value) { return ClimateRouter.integer(value); }
    static double number(Object value) {
        if(value instanceof Number n && Double.isFinite(n.doubleValue())) return n.doubleValue();
        throw new IllegalArgumentException("expected finite numeric scalar");
    }

    /** Reads only an explicitly supplied export; verifies the canonical content before any JSON interpretation. */
    public static SurfaceAssets open(Path path) throws IOException {
        if(!Files.isRegularFile(path)||Files.size(path)>MAX_BYTES)
            throw new IOException("not a bounded generated surface asset");
        try {
            byte[] compressed;
            try(var raw=Files.newInputStream(path)) { compressed=raw.readNBytes(MAX_BYTES+1); }
            var digest=MessageDigest.getInstance("SHA-256");
            String archive=HexFormat.of().formatHex(digest.digest(compressed));
            String expected=FILE_SHA256.equals(archive)?CONTENT_SHA256:PURE_FILE_SHA256.equals(archive)?PURE_CONTENT_SHA256:null;
            if(compressed.length>MAX_BYTES || expected==null)throw new IOException("surface asset file SHA-256 mismatch");
            byte[] bytes;
            try(var gzip=new GZIPInputStream(new ByteArrayInputStream(compressed))) {
                bytes=gzip.readNBytes(MAX_BYTES+1);
            }
            if(bytes.length>MAX_BYTES) throw new IOException("material tables exceed budget");
            String hash=HexFormat.of().formatHex(digest.digest(bytes));
            if(!expected.equals(hash)) throw new IOException("surface asset content SHA-256 mismatch");
            List<?> table=ClimateRouter.list(JsonReader.parseFrame(new String(bytes,StandardCharsets.UTF_8)));
            if(table.size()!=6) throw new IOException("incorrect surface table schema");
            return new SurfaceAssets(table);
        } catch(NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
}
