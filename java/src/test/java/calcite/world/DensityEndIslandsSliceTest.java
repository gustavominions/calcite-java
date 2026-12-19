package calcite.world;

import calcite.data.JsonReader;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Published strict-math fixtures for direct named and inline End islands. */
public final class DensityEndIslandsSliceTest {
    public static void main(String[] args) throws Exception {
        Path repo=Files.isDirectory(Path.of("cases/density"))?Path.of("."):Path.of("..");
        var cases=(List<?>)object(JsonReader.parseFrame(Files.readString(
                repo.resolve("cases/density/generated.json")))).get("cases");
        var hashes=object(object(JsonReader.parseFrame(Files.readString(
                repo.resolve("expected/26.4.1/density.json")))).get("hashes"));
        var ids=Set.of("vanilla-end-islands","vanilla-end-islands-legacy-cached","type-end-islands","tree-115");
        int count=0;
        for(var raw:cases) {
            var row=object(raw);
            String id=(String)row.get("id");
            if(!ids.contains(id)) continue;
            var input=object(row.get("input"));
            var blobs=(List<?>)row.get("blobs");
            var result=DensityExtendedSlice.run(input,List.of(points(blobs.getFirst())));
            if(!result.output().equals(Map.of("functions",List.of(
                    Map.of("axes",5,"range",List.of("bf580000","3f100000"))))))
                throw new AssertionError(id+": unexpected metadata "+result.output());
            var hash=MessageDigest.getInstance("SHA-256");
            hash.update("{\"functions\":[{\"axes\":5,\"range\":[\"bf580000\",\"3f100000\"]}]}".getBytes(StandardCharsets.UTF_8));
            for(byte[] data:result.blobs()) {
                hash.update(ByteBuffer.allocate(8).putLong(data.length).array());
                hash.update(data);
            }
            String actual=HexFormat.of().formatHex(hash.digest());
            if(!actual.equals(hashes.get(id))) throw new AssertionError(id+": "+actual);
            count++;
        }
        if(count!=ids.size()) throw new AssertionError("missing End islands fixtures");
    }

    private static Map<?,?> object(Object value) { return (Map<?,?>)value; }

    private static byte[] points(Object definition) throws Exception {
        var bytes=new ByteArrayOutputStream();
        try(var out=new DataOutputStream(bytes)) {
            for(var item:(List<?>)definition) {
                var field=object(item);
                if(field.get("i32") instanceof List<?> values) {
                    for(var value:values) out.writeInt(Integer.parseInt(value.toString()));
                    continue;
                }
                if(!"i32_range".equals(field.get("gen"))) throw new IllegalArgumentException("unknown point generator");
                String seed=field.get("seed").toString();
                long state=seed.startsWith("-")?Long.parseLong(seed):Long.parseUnsignedLong(seed);
                int count=Math.toIntExact((Long)field.get("count"));
                for(int i=0;i<count;i++) for(var raw:(List<?>)field.get("ranges")) {
                    var range=(List<?>)raw;
                    long min=Integer.parseInt(range.get(0).toString()),max=Integer.parseInt(range.get(1).toString());
                    state+=0x9e3779b97f4a7c15L;
                    long mix=(state^(state>>>30))*0xbf58476d1ce4e5b9L;
                    mix=(mix^(mix>>>27))*0x94d049bb133111ebL;
                    out.writeInt((int)(min+Long.remainderUnsigned(mix^(mix>>>31),max-min+1)));
                }
            }
        }
        return bytes.toByteArray();
    }
}
