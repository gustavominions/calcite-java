package calcite.world;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;

/** Binary outputs for the upstream chunk section and heightmap probe. */
public final class ChunkOracle {
    private ChunkOracle() {}
    private static final WorldChunk.Heightmap[] KINDS=WorldChunk.Heightmap.values();

    public static byte[] run(Map<String,Object> input) throws IOException {
        var c=new WorldChunk(number(input.get("min_y")),number(input.get("sections")),ChunkProperties.vanilla26_4_1());
        var bytes=new ByteArrayOutputStream();
        var out=new DataOutputStream(bytes);
        for(Object item:list(input.get("ops"))) {
            var op=list(item);
            switch(string(op.getFirst())) {
                case "set" -> out.writeInt(c.setBlock(n(op,1),n(op,2),n(op,3),n(op,4)));
                case "fill" -> {
                    int lx=n(op,1),ly=n(op,2),lz=n(op,3),hx=n(op,4),hy=n(op,5),hz=n(op,6),id=n(op,7);
                    if(lx<0 || lz<0 || hx>=16 || hz>=16 || ly<c.minY() || hy>=c.maxYExclusive() || hx<lx || hy<ly || hz<lz)
                        throw new IllegalArgumentException("invalid local fill box");
                    for(int y=ly;y<=hy;y++) for(int x=lx;x<=hx;x++) for(int z=lz;z<=hz;z++) c.setBlock(x,y,z,id);
                }
                case "random_sets" -> {
                    var rng=new Draws(Long.parseLong(string(op.get(1))));
                    int count=n(op,2),low=n(op,4),high=n(op,5),changed=0;
                    int[] states=list(op.get(3)).stream().mapToInt(ChunkOracle::number).toArray();
                    if(count<0 || count>1<<20 || low<c.minY() || high>=c.maxYExclusive() || high<low || states.length==0)
                        throw new IllegalArgumentException("invalid random set operation");
                    for(int i=0;i<count;i++) {
                        int x=rng.next()%16,z=rng.next()%16,y=low+rng.next()%(high-low+1);
                        if(c.setBlock(x,y,z,states[rng.next()%states.length])>=0) changed++;
                    }
                    out.writeInt(changed);
                }
                case "block" -> out.writeInt(c.block(n(op,1),n(op,2),n(op,3)));
                case "update" -> out.writeBoolean(c.updateHeightmap(KINDS[n(op,1)],n(op,2),n(op,3),n(op,4),n(op,5)));
                case "prime" -> {
                    var kinds=EnumSet.noneOf(WorldChunk.Heightmap.class);
                    for(Object k:list(op.get(1))) kinds.add(KINDS[number(k)]);
                    c.primeHeightmaps(kinds);
                }
                case "heightmap" -> {
                    long[] words=c.heightWords(KINDS[n(op,1)]);
                    out.writeInt(words.length);
                    for(long word:words) out.writeLong(word);
                }
                case "highest" -> out.writeInt(c.highestSectionBase());
                case "counts" -> {
                    for(int j=0;j<c.sectionCount();j++) {
                        var counts=c.counts(j);
                        out.writeInt(counts.nonEmpty()); out.writeInt(counts.ticking());
                        out.writeInt(counts.fluid()); out.writeInt(counts.tickingFluid());
                    }
                }
                case "recount" -> c.recount();
                case "write" -> {
                    byte[] wire=c.writeSections();
                    out.writeInt(wire.length);
                    out.write(wire);
                }
                default -> throw new IllegalArgumentException("unknown chunk operation");
            }
        }
        return bytes.toByteArray();
    }
    private static int n(List<?> vals,int i) { return number(vals.get(i)); }
    private static int number(Object value) {
        if(!(value instanceof Long n)) throw new IllegalArgumentException("expected integer");
        return Math.toIntExact(n);
    }
    private static String string(Object value) {
        if(!(value instanceof String text)) throw new IllegalArgumentException("expected string");
        return text;
    }
    private static List<?> list(Object value) {
        if(!(value instanceof List<?> values)) throw new IllegalArgumentException("expected array");
        return values;
    }
    private static final class Draws {
        long state;
        Draws(long seed) { state=seed; }
        int next() {
            state=state*6364136223846793005L+1442695040888963407L;
            return (int)(state>>>33);
        }
    }
}
