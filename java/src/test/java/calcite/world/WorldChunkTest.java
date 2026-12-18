package calcite.world;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

public final class WorldChunkTest {
    public static void main(String[] args) throws Exception {
        var flat=new ArrayList<List<Object>>();
        flat.add(op("fill",0,-64,0,15,-64,15,88));
        flat.add(op("fill",0,-63,0,15,-63,15,10));
        flat.add(op("fill",0,-62,0,15,-62,15,10));
        flat.add(op("fill",0,-61,0,15,-61,15,9));
        heights(flat);
        flat.add(op("counts"));
        flat.add(op("highest"));
        flat.add(op("write"));
        flat.add(op("recount"));
        flat.add(op("counts"));
        check("flat","bacae4f94d3c0c6517064e86fb6683ee819769479c9d6d706f992eb92f26df38",flat);

        var noChange=new ArrayList<List<Object>>();
        for(int id : new int[]{0,18650,18650,1,1,0,0}) noChange.add(op("set",3,70,9,id));
        noChange.add(op("block",3,70,9));
        heights(noChange);
        noChange.add(op("counts"));
        noChange.add(op("highest"));
        noChange.add(op("write"));
        check("no-change","cecbc9cb17cee5689f88c01895df80379611a4f9c298c3c9880ea4b932bebe0c",noChange);
        System.out.println("WorldChunkTest: flat and no-change section bytes and heightmaps match the 26.4.1 golden hashes");
    }

    private static void heights(List<List<Object>> ops) {
        for(int k=0;k<6;k++) ops.add(op("heightmap",k));
    }

    private static List<Object> op(Object... args) {
        return Arrays.stream(args).map(value->value instanceof Integer n ? n.longValue() : value).toList();
    }

    private static void check(String id,String expected,List<List<Object>> ops) throws Exception {
        byte[] body=ChunkOracle.run(Map.of("min_y",-64L,"sections",24L,"ops",ops));
        var sha=MessageDigest.getInstance("SHA-256");
        sha.update("{}".getBytes(StandardCharsets.UTF_8));
        sha.update(ByteBuffer.allocate(8).putLong(body.length).array());
        String actual=HexFormat.of().formatHex(sha.digest(body));
        if(!actual.equals(expected)) throw new AssertionError(id+": expected "+expected+", got "+actual);
    }
}
