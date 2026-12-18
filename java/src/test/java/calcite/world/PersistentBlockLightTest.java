package calcite.world;

import calcite.wire.PacketWriter;
import calcite.world.LightSectionTopology.Section;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

public final class PersistentBlockLightTest {
    private static final LightStates STATES = LightStates.vanilla26_4_1();
    private final int minY, sections;
    private final Map<ChunkPos, WorldChunk> chunks = new HashMap<>();
    private final PersistentBlockLight engine;
    private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    private final DataOutputStream out = new DataOutputStream(bytes);
    private int count;

    private PersistentBlockLightTest(int minY, int sections) {
        this.minY = minY;
        this.sections = sections;
        engine = new PersistentBlockLight(STATES, this::state);
    }

    public static void main(String[] args) throws Exception {
        int cases = 0, operations = 0;
        String[] metadata = null;
        PersistentBlockLightTest scenario = null;
        try (var resource = PersistentBlockLightTest.class.getResourceAsStream("block-only-light-26.4.1.tsv");
             var reader = new BufferedReader(new InputStreamReader(resource, StandardCharsets.UTF_8))) {
            for (String line; (line = reader.readLine()) != null;) {
                String[] row = line.split("\t");
                if (row[0].equals("case")) {
                    if (scenario != null) operations += scenario.check(metadata);
                    metadata = row;
                    scenario = new PersistentBlockLightTest(n(row,2),n(row,3));
                    cases++;
                } else scenario.op(row);
            }
        }
        if (scenario != null) operations += scenario.check(metadata);
        if (cases != 3) throw new AssertionError("expected the three complete original sky-disabled fixture cases");
        System.out.println("PersistentBlockLightTest: "+cases+" original no-skylight cases, "+operations+" exact wire/state operations");
    }

    private int state(int x,int y,int z) {
        WorldChunk chunk=chunks.get(new ChunkPos(x>>4,z>>4));
        return chunk == null ? FixedBlockLight.MISSING_CHUNK_STATE : chunk.block(x&15,y,z&15);
    }

    private void op(String[] a) throws Exception {
        count++;
        switch (a[0]) {
            case "chunk" -> chunks.put(cp(a),new WorldChunk(minY,sections,ChunkProperties.vanilla26_4_1()));
            case "fill" -> {
                for(int y=n(a,2);y<=n(a,5);y++) for(int x=n(a,1);x<=n(a,4);x++) for(int z=n(a,3);z<=n(a,6);z++)
                    place(x,y,z,n(a,7),false);
            }
            case "random" -> {
                boolean tell=n(a,1)!=0;
                var rng=new Draws(Long.parseLong(a[2]));
                int draws=n(a,3);
                int[] ids=java.util.Arrays.stream(a[4].split(",")).mapToInt(Integer::parseInt).toArray();
                int x0=n(a,5),y0=n(a,6),z0=n(a,7),x1=n(a,8),y1=n(a,9),z1=n(a,10);
                for(int i=0;i<draws;i++) {
                    int x=x0+rng.next()%(x1-x0+1),y=y0+rng.next()%(y1-y0+1),z=z0+rng.next()%(z1-z0+1);
                    place(x,y,z,ids[rng.next()%ids.length],tell);
                }
            }
            case "set" -> out.writeInt(place(n(a,1),n(a,2),n(a,3),n(a,4),true));
            case "sources" -> { /* the original operation computes skylight sources only */ }
            case "sections" -> engine.initializeChunkSections(cp(a),chunks.get(cp(a)));
            case "status" -> engine.updateSectionStatus(sec(a,1),n(a,4)!=0);
            case "enable" -> engine.setLightEnabled(cp(a),n(a,3)!=0);
            case "retain" -> engine.retainData(cp(a),n(a,3)!=0);
            case "propagate" -> engine.propagateChunk(cp(a),chunks.get(cp(a)));
            case "check" -> engine.checkBlock(new BlockPos(n(a,1),n(a,2),n(a,3)));
            case "queue" -> {
                if(n(a,1)==0) {
                    int mode=n(a,5);
                    NibbleLayer data = null;
                    if(mode==1) data=new NibbleLayer(n(a,6));
                    else if(mode==2) {
                        var rng=new Draws(Long.parseLong(a[6]));
                        byte[] src=new byte[2048];
                        for(int i=0;i<src.length;i++) src[i]=(byte)rng.next();
                        data=NibbleLayer.fromBytes(src);
                    }
                    engine.queueSectionData(sec(a,2),data);
                }
            }
            case "run" -> out.writeInt(engine.runLightUpdates().drainedEntries());
            case "work" -> out.writeBoolean(engine.hasLightWork());
            case "on" -> out.writeBoolean(engine.lightEnabled(cp(a)));
            case "value" -> out.writeByte(n(a,1)==0?engine.lightValue(new BlockPos(n(a,2),n(a,3),n(a,4))):0);
            case "layer" -> {
                NibbleLayer layer = n(a,1)==0 ? engine.dataForPacket(sec(a,2)).orElse(null) : null;
                if (layer == null) out.writeByte(0);
                else if (layer.isEmpty()) out.writeByte(1);
                else { out.writeByte(2); out.write(layer.toBytes()); }
            }
            case "light" -> writeLight(cp(a));
            default -> throw new IllegalArgumentException("unsupported original operation "+a[0]);
        }
    }

    private int place(int x,int y,int z,int id,boolean tell) {
        var world = chunks.get(new ChunkPos(x>>4,z>>4));
        if (tell) return engine.editBlock(world,new BlockPos(x,y,z),id);
        return world.setBlock(x&15,y,z&15,id);
    }

    private void writeLight(ChunkPos pos) throws Exception {
        var present=new BitSet(); var empty=new BitSet();
        List<byte[]> populated=new ArrayList<>();
        for(int i=0;i<sections+2;i++) {
            var layer=engine.dataForPacket(new Section(pos.x(),(minY>>4)-1+i,pos.z()));
            if(layer.isEmpty()) continue;
            NibbleLayer data=layer.orElseThrow();
            if(data.isEmpty()) empty.set(i);
            else { present.set(i); populated.add(data.toBytes()); }
        }
        var w=new PacketWriter().varInt(0).byteArray(present.toByteArray(),32).varInt(0)
                .byteArray(empty.toByteArray(),32).varInt(0).varInt(populated.size());
        for(byte[] plane:populated) w.byteArray(plane,2048);
        byte[] data=w.toByteArray();
        out.writeInt(data.length);
        out.write(data);
    }

    private int check(String[] fields) throws Exception {
        byte[] data=bytes.toByteArray();
        var d=MessageDigest.getInstance("SHA-256");
        d.update(new byte[]{'{','}'});
        d.update(ByteBuffer.allocate(8).putLong(data.length).array());
        String actual=HexFormat.of().formatHex(d.digest(data));
        if (!actual.equals(fields[4])) throw new AssertionError(fields[1]+": expected "+fields[4]+", got "+actual+" after "+count+" ops");
        return count;
    }

    private static ChunkPos cp(String[] a) { return new ChunkPos(n(a,1),n(a,2)); }
    private static Section sec(String[] a,int i) { return new Section(n(a,i),n(a,i+1),n(a,i+2)); }
    private static int n(String[] a,int i) { return Integer.parseInt(a[i]); }
    private static final class Draws {
        long state;
        Draws(long seed) { state=seed; }
        int next() { state=state*6364136223846793005L+1442695040888963407L; return (int)(state>>>33); }
    }
}
