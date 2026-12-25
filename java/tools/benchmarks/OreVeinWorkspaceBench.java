package calcite.world;

import com.sun.management.ThreadMXBean;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * A/B the real stock vein placers on repeatable detached mixed-rock regions, not chunk generation time.
 * A witness includes every RNG draw, per-attempt return, all nine columns and final queues per region.
 * Compare the witness files byte-for-byte before timing without draw tracing.
 */
public final class OreVeinWorkspaceBench {
    private static final List<String> STOCK=List.of(("ice_cave_ore_andesite ice_cave_ore_diorite ice_cave_ore_gravel "
            +"ore_andesite ore_blackstone ore_clay ore_coal ore_coal_buried ore_copper_large ore_copper_small "
            +"ore_diamond_buried ore_diamond_large ore_diamond_medium ore_diamond_small ore_diorite ore_dirt "
            +"ore_emerald ore_gold ore_gold_buried ore_granite ore_gravel ore_gravel_nether ore_infested ore_iron "
            +"ore_iron_small ore_lapis ore_lapis_buried ore_magma ore_nether_gold ore_quartz ore_redstone ore_soul_sand ore_tuff").split(" "));
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-32,64);
    private static final ThreadMXBean BEAN=(ThreadMXBean)ManagementFactory.getThreadMXBean();
    private static final int COLS=9, ATTEMPTS=194, REGIONS=12;
    private static final class DrawTrace implements WorldRandomBits {
        private final WorldRandomBits source;
        private final ByteArrayOutputStream trace=new ByteArrayOutputStream();
        DrawTrace(WorldRandomBits source) { this.source=source; }
        public void setSeed(long seed) { source.setSeed(seed); }
        public int nextBits(int bits) {
            int value=source.nextBits(bits);
            trace.write(bits);
            for(int shift=24;shift>=0;shift-=8)trace.write(value>>>shift);
            return value;
        }
    }
    record Plan(FeatureRegion.Pos[] pos, int[] features, byte[] placed) {}
    public static void main(String[] args) throws Exception {
        if(args.length!=2)throw new IllegalArgumentException("usage: <features.gz> <bench|witness-file>");
        var facts=FeatureFacts.open(Path.of(args[0]));
        var features=new ArrayList<OreFeatures>();
        for(var name:STOCK)features.add(new OreFeatures(SurfaceAssets.map(facts.definition("feature",name)),facts));
        var states=new int[LEVEL.height()];
        var materials=List.of("deepslate","netherrack","stone","diorite","granite","tuff");
        for(int i=0;i<states.length;i++) states[i]=SurfaceAssets.state(i%19==4||i>=56?"air":materials.get(i/8%materials.size()));
        var flat=new NoiseTerrain.Column(LEVEL.minY(),states,24,24);
        // Build center positions up front. Include stock clipping, section edges, exposed rock and below-zero restrictions.
        var plans=new Plan[REGIONS];
        for(int k=0;k<REGIONS;k++) {
            int cx=k-8,cz=3-k;
            var prng=new Random(42+k);
            var pos=new FeatureRegion.Pos[ATTEMPTS];
            var picks=new int[ATTEMPTS];
            for(int i=0;i<ATTEMPTS;i++) {
                pos[i]=new FeatureRegion.Pos((cx<<4)-16+prng.nextInt(48),-33+prng.nextInt(67),(cz<<4)-16+prng.nextInt(48));
                picks[i]=i%features.size();
            }
            plans[k]=new Plan(pos,picks,new byte[ATTEMPTS]);
        }
        boolean timing=args[1].equals("bench");
        try(var out=timing?null:new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(Path.of(args[1]))))) {
            // Include lazy region workspace growth in timing. Exclude fixture creation and serialization.
            for(int round=timing?-20:0;round<(timing?21:1);round++) {
                long cpu=0,wall=0,alloc=0,success=0, rngWitness=0;
                for(int k=0;k<REGIONS;k++) {
                    ArrayList<FeatureRegion.Chunk> chunks=new ArrayList<>(COLS);
                    for(int c=0;c<COLS;c++)chunks.add(new FeatureRegion.Chunk(LEVEL,flat));
                    var region=new FeatureRegion(k-8,3-k,facts,chunks,89823L+k,null,null,0,64);
                    if((k&3)==2)region.withBelowZeroWrites();
                    var rand=k%2==0?WorldgenRandom.xoroshiro(89823L+k):WorldgenRandom.legacy(89823L+k);
                    DrawTrace trace=null;
                    if(out!=null) {
                        trace=new DrawTrace(rand.underlyingSource());
                        rand=new WorldgenRandom(trace);
                    }
                    var plan=plans[k];
                    long a=BEAN.getCurrentThreadAllocatedBytes(),t=BEAN.getCurrentThreadCpuTime(),w=System.nanoTime();
                    for(int i=0;i<ATTEMPTS;i++) {
                        boolean placed=features.get(plan.features[i]).vein(region,rand,plan.pos[i]);
                        plan.placed[i]=(byte)(placed?1:0);
                        if(placed)success++;
                    }
                    wall+=System.nanoTime()-w;cpu+=BEAN.getCurrentThreadCpuTime()-t;alloc+=BEAN.getCurrentThreadAllocatedBytes()-a;
                    long state=rand.nextLong();rngWitness=rngWitness*31+state;
                    if(out!=null) {
                        out.writeInt(trace.trace.size());
                        trace.trace.writeTo(out);
                        out.write(plan.placed);
                        out.writeLong(state);
                        region.emit(out,false);
                    }
                }
                if(round>=0)System.out.printf(Locale.ROOT,"%d,%d,%d,%d,%d,%d,%x%n",round,REGIONS*ATTEMPTS,cpu,wall,alloc,success,rngWitness);
            }
        }
    }
}
