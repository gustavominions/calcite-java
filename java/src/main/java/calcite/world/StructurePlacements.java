package calcite.world;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Seeded set placement only; an eligible chunk is not yet a generated or saved structure start. */
public final class StructurePlacements {
    enum Reducer { DEFAULT, LEGACY_1, LEGACY_2, LEGACY_3 }
    record Common(Reducer reducer,float frequency,int salt,String other,int exclusion) {}
    sealed interface Placement permits RandomSpread,Concentric,Origin {}
    record RandomSpread(Common rule,int spacing,int separation,boolean triangular) implements Placement {}
    record Concentric(Common rule,int distance,int spread,int count,Set<String> preferred) implements Placement {}
    record Origin() implements Placement {}
    record Member(String name,int weight,Set<String> biomes) {}
    record Entry(String name,Placement placement,List<Member> members) {}

    private static final int NEAR=112;
    private final long seed,ringSeed;
    private final ClimateBiomeSource source;
    private final ClimateRouter climate;
    private final ClimateBiomeSource.Resolver biomes;
    private StockHorizontalBiome horizontal;
    private final ChunkPos origin;
    private final List<Entry> eligible;
    private final Map<String,Entry> byName=new HashMap<>();
    private final Map<String,List<ChunkPos>> ringLocations=new HashMap<>();
    private RingStages scopedRingBlock,scheduledRings;

    public StructurePlacements(StructureAssets assets,String setting,long seed,ClimateBiomeSource source) {
        this(assets,setting,seed,source,new ChunkPos(0,0));
    }

    StructurePlacements(StructureAssets assets,String setting,long seed,ClimateBiomeSource source,ChunkPos origin) {
        this(assets,setting,seed,source,origin,null);
    }
    StructurePlacements(StructureAssets assets,String setting,long seed,ClimateBiomeSource source,ChunkPos origin,
                        Set<String> selected) {
        this(assets,setting,seed,source,origin,selected,seed);
    }
    /** The native flat StructureState retains the world seed for spreading,
     * frequency and starts, but uses zero only for concentric rings. */
    static StructurePlacements forFlat(StructureAssets assets,long seed,ClimateBiomeSource source,Set<String> selected) {
        return new StructurePlacements(assets,"minecraft:overworld",seed,source,new ChunkPos(0,0),selected,0L);
    }
    private StructurePlacements(StructureAssets assets,String setting,long seed,ClimateBiomeSource source,ChunkPos origin,
                                Set<String> selected,long ringSeed) {
        this.seed=seed; this.ringSeed=ringSeed; this.source=source; this.origin=origin;
        climate=new ClimateRouter(setting,seed);
        biomes=source.resolver(climate);
        Set<String> possibilities=Set.copyOf(source.possibleBiomes());
        var allowed=new ArrayList<Entry>();
        for(var candidate:assets.sets()) {
            byName.put(candidate.name,candidate);
            if((selected==null||selected.contains(candidate.name))&&
                    candidate.members.stream().anyMatch(m->m.biomes.stream().anyMatch(possibilities::contains))) allowed.add(candidate);
        }
        eligible=List.copyOf(allowed);
    }

    /** Explicit native source comparison lane; the default scalar owner
     * remains selected until a reproducible measured gain is established. */
    StructurePlacements withNativeHorizontalPlane(){
        if(!ringLocations.isEmpty()||scheduledRings!=null)throw new IllegalStateException("stronghold rings already owned");
        horizontal=new StockHorizontalBiome(climate);return this;
    }

    List<Entry> eligible() { return eligible; }
    List<Entry> concentricSets() { return eligible.stream().filter(e->e.placement instanceof Concentric).toList(); }

    List<ChunkPos> ringPositions(Entry entry) {
        if(!(entry.placement instanceof Concentric r)||!eligible.contains(entry)) return List.of();
        if(scheduledRings!=null)throw new IllegalStateException("partial ring owner has no complete lookup");
        return ringLocations.computeIfAbsent(entry.name,unused->rings(r));
    }

    /** Native Scheduler.need delays a STARTS block if an unresolved
     * ring origin can meet its rectangle or exclusion envelope. Admit
     * the independent cold schedule only when the actual eligible ring
     * distances prove separation for every origin, regardless of seed.
     * The nearest radius is at least 2.75*distance. Dividing by 1.5
     * rather than sqrt(2), then subtracting two for rounding, is a
     * conservative lower bound on one origin coordinate's magnitude.
     * Native expands each block by 2*RING_REACH + most_exclusion,
     * including excluded sets in the verified definition table. */
    boolean independentColdStartBlocks(List<ChunkPos> blocks){
        long reach=16L+mostExclusion();
        for(var entry:concentricSets()){
            var ring=(Concentric)entry.placement;
            if(ring.distance<=0)return false;
            long inner=11L*ring.distance/6L-2;
            for(var block:blocks){
                long x=(long)block.x()*4,z=(long)block.z()*4;
                long max=Math.max(Math.max(Math.abs(x),Math.abs(x+3)),Math.max(Math.abs(z),Math.abs(z+3)));
                if(max+reach>=inner)return false;
            }
        }
        return !blocks.isEmpty();
    }

    private int mostExclusion(){
        int exclusion=0;
        for(var entry:byName.values()){
            var common=switch(entry.placement){
                case RandomSpread r->r.rule;
                case Concentric r->r.rule;
                case Origin ignored->null;
            };
            if(common!=null)exclusion=Math.max(exclusion,common.exclusion);
        }
        return exclusion;
    }

    /** Native prepare_block_spread for one stock 4x4 Starts job. This
     * is a positional candidate mask, never a generated start or an
     * authorization to skip the remaining frequency/exclusion checks. */
    final class BlockSpread {
        private final int x0,z0;
        private final byte[] status=new byte[eligible.size()];
        private final short[] masks=new short[eligible.size()];
        private BlockSpread(int x0,int z0){
            this.x0=x0;this.z0=z0;
            int x1=x0+3,z1=z0+3;
            for(int i=0;i<eligible.size();i++){
                var place=eligible.get(i).placement;
                int mask=0;
                if(place instanceof RandomSpread s && s.spacing>=4){
                    int gx0=Math.floorDiv(x0,s.spacing),gx1=Math.floorDiv(x1,s.spacing);
                    int gz0=Math.floorDiv(z0,s.spacing),gz1=Math.floorDiv(z1,s.spacing);
                    for(int gx=gx0;gx<=gx1;gx++)for(int gz=gz0;gz<=gz1;gz++){
                        var at=potentialCell(seed,s,gx,gz);
                        if(at.x()>=x0&&at.x()<=x1&&at.z()>=z0&&at.z()<=z1)
                            mask|=1<<(((at.z()-z0)<<2)|(at.x()-x0));
                    }
                }else if(place instanceof Origin){
                    if(origin.x()>=x0&&origin.x()<=x1&&origin.z()>=z0&&origin.z()<=z1)
                        mask=1<<(((origin.z()-z0)<<2)|(origin.x()-x0));
                }else continue; // rings and spacing <4 retain the original path
                status[i]=(byte)(mask==0?1:2);masks[i]=(short)mask;
            }
        }
        boolean permits(int index,int x,int z){
            if(x<x0||x>x0+3||z<z0||z>z0+3)throw new IllegalArgumentException("foreign block spread coordinate");
            var entry=eligible.get(index);
            if(status[index]==1)return false;
            if(status[index]!=2)return canStart(entry,x,z);
            int bit=1<<(((z-z0)<<2)|(x-x0));
            if((masks[index]&bit)==0)return false;
            return switch(entry.placement){
                case RandomSpread s -> allows(s.rule,x,z,0);
                case Origin ignored -> true;
                case Concentric ignored -> canStart(entry,x,z);
            };
        }
    }
    BlockSpread prepareBlockSpread(int x0,int z0){
        final int limit=30_000_000>>4;
        if((x0&3)!=0||(z0&3)!=0||x0<-limit||x0>limit-4||z0<-limit||z0>limit-4)
            throw new IllegalArgumentException("block spread outside stock world");
        return new BlockSpread(x0,z0);
    }

    boolean canStart(Entry entry,int x,int z) { return canStart(entry,x,z,0); }

    private boolean canStart(Entry entry,int x,int z,int depth) {
        if(depth>32) throw new IllegalArgumentException("structure exclusion nesting too deep");
        return switch(entry.placement) {
            case Origin ignored -> x==origin.x()&&z==origin.z();
            case RandomSpread s -> {
                var potential=potential(seed,s,x,z);
                yield potential.x()==x&&potential.z()==z&&allows(s.rule,x,z,depth);
            }
            case Concentric r -> ringContains(entry,x,z)&&allows(r.rule,x,z,depth);
        };
    }

    private boolean ringContains(Entry entry,int x,int z){
        if(scopedRingBlock!=null)return scopedRingBlock.contains(entry,x,z);
        return ringPositions(entry).contains(new ChunkPos(x,z));
    }

    static ChunkPos potential(long seed,RandomSpread place,int x,int z) {
        return potentialCell(seed,place,Math.floorDiv(x,place.spacing),Math.floorDiv(z,place.spacing));
    }
    private static ChunkPos potentialCell(long seed,RandomSpread place,int cellX,int cellZ) {
        int bound=place.spacing-place.separation;
        int rx=0,rz=0;
        if(bound!=1) {
            var rng=WorldgenRandom.legacy(0);
            rng.setLargeFeatureWithSalt(seed,cellX,cellZ,place.rule.salt);
            rx=offset(rng,bound,place.triangular); rz=offset(rng,bound,place.triangular);
        }
        return new ChunkPos(cellX*place.spacing+rx,cellZ*place.spacing+rz);
    }

    private static int offset(WorldgenRandom rng,int bound,boolean triangular) {
        int value=rng.nextInt(bound);
        return triangular?(value+rng.nextInt(bound))/2:value;
    }

    private boolean allows(Common placement,int x,int z,int depth) {
        if(placement.frequency<1f&&!frequency(seed,placement,x,z)) return false;
        if(placement.other!=null) {
            var other=byName.get(placement.other);
            if(other==null) throw new IllegalArgumentException("unknown structure exclusion set "+placement.other);
            int radius=placement.exclusion;
            for(int tx=x-radius;tx<x+radius+1;tx++) for(int tz=z-radius;tz<z+radius+1;tz++)
                if(canStart(other,tx,tz,depth+1)) return false;
        }
        return true;
    }

    static boolean frequency(long seed,Common rule,int x,int z) {
        var random=WorldgenRandom.legacy(0);
        return switch(rule.reducer) {
            case DEFAULT -> {
                random.setLargeFeatureWithSalt(seed,rule.salt,x,z);
                yield random.nextFloat()<rule.frequency;
            }
            case LEGACY_1 -> {
                random.setSeed((long)((x>>4)^((z>>4)<<4))^seed);
                random.nextInt();
                yield random.nextInt((int)(1.0f/rule.frequency))==0;
            }
            case LEGACY_2 -> {
                random.setLargeFeatureWithSalt(seed,x,z,10387320);
                yield random.nextFloat()<rule.frequency;
            }
            case LEGACY_3 -> {
                random.setLargeFeatureSeed(seed,x,z);
                yield random.nextDouble()<(double)rule.frequency;
            }
        };
    }

    /** Native searches_of + ring_search. One cursor retains the existing ordered
     * search draws, resolver's last leaf, and the original ring/world seed split. */
    private final class RingCursor {
        private final Concentric placement;
        private final ArrayList<ChunkPos> result=new ArrayList<>();
        private final WorldgenRandom.Legacy rng=new WorldgenRandom.Legacy(ringSeed);
        private double angle=rng.nextDouble()*Math.PI*2.0;
        private int circle,slot,spread,drawn;
        private RingCursor(Concentric placement){this.placement=placement;spread=placement.spread;}
        boolean pending(){return drawn<placement.count;}
        private RingRequest draw(){
            if(!pending())throw new IllegalStateException("ring search exhausted");
            int i=drawn++;
            int distance=placement.distance;
            double radius=(4*distance+distance*circle*6)+(rng.nextDouble()-.5)*(distance*2.5);
            int x=(int)Math.round(Math.cos(angle)*radius),z=(int)Math.round(Math.sin(angle)*radius);
            var search=rng.fork();
            angle+=Math.PI*2.0/spread;
            if(++slot==spread){
                circle++;slot=0;
                spread+=2*spread/(circle+1);
                spread=Math.min(spread,placement.count-i);
                angle+=rng.nextDouble()*Math.PI*2.0;
            }
            return new RingRequest(new ChunkPos(x,z),search);
        }
        void search(){
            var request=draw();
            result.add(resolve(placement,request));
        }
        List<ChunkPos> complete(){
            if(pending()||result.size()!=placement.count)throw new IllegalStateException("unfinished ring search list");
            return List.copyOf(result);
        }
    }

    private record RingRequest(ChunkPos origin,WorldgenRandom.Legacy rng){}
    private ChunkPos resolve(Concentric placement,RingRequest request){
        return preferred(request.origin.x(),request.origin.z(),placement.preferred,request.rng);
    }

    private List<ChunkPos> rings(Concentric placement){
        var cursor=new RingCursor(placement);
        while(cursor.pending())cursor.search();
        return cursor.complete();
    }

    /** The same local pure native searches, all drawn in original RNG order.
     * The generic stage advances the complete list; only a scheduled STARTS
     * block may consume a strictly bounded subset via its exclusion envelope.
     * Neither route exposes an incomplete list as a complete lookup. */
    final class RingStages {
        private final Entry entry;
        private final Concentric placement;
        private final List<RingRequest> requests;
        private final ChunkPos[] results;
        private final long reach=16L+mostExclusion();
        private int remaining,next;
        private ChunkPos block;
        private RingStages(Entry entry,Concentric placement){
            this.entry=entry;this.placement=placement;
            var cursor=new RingCursor(placement);
            var drawn=new ArrayList<RingRequest>();
            while(cursor.pending())drawn.add(cursor.draw());
            requests=List.copyOf(drawn);
            results=new ChunkPos[requests.size()];remaining=results.length;
        }
        boolean pending(){return remaining!=0;}
        int count(){return results.length;}
        ChunkPos origin(int index){return requests.get(index).origin;}
        ChunkPos resolved(int index){
            var found=results[index];
            if(found==null)throw new IllegalStateException("ring search incomplete");
            return found;
        }
        boolean overlaps(ChunkPos at,int index){
            var p=origin(index);long x=(long)at.x()*4,z=(long)at.z()*4;
            return p.x()>=x-reach&&p.x()<=x+3+reach&&p.z()>=z-reach&&p.z()<=z+3+reach;
        }
        void advance(){
            while(next<results.length&&results[next]!=null)next++;
            advance(next);
        }
        private void requirePending(int index){
            if(index<0||index>=results.length||results[index]!=null||block!=null)
                throw new IllegalStateException("outside pending ring search");
        }
        private void install(int index,ChunkPos p){
            var o=origin(index);
            if(Math.abs((long)p.x()-o.x())>8||Math.abs((long)p.z()-o.z())>8)
                throw new IllegalStateException("native ring search outside its source reach");
            results[index]=p;
            if(--remaining==0&&ringLocations.putIfAbsent(entry.name,List.of(results))!=null)
                throw new IllegalStateException("staged ring list already owned");
        }
        void advance(int index){
            requirePending(index);
            install(index,resolve(placement,requests.get(index)));
        }
        boolean shareable(){return scheduledRings==this&&biomes.stockBlockEligible()&&horizontal==null;}
        FreshStockRingDependencies.Request request(int index){return new FreshStockRingDependencies.Request(index,origin(index));}
        ClimateBiomeSource.StockLeaf leaf(){
            if(!shareable())throw new IllegalStateException("foreign ring receipt owner");
            return biomes.stockLeaf();
        }
        FreshStockRingDependencies.Receipt makeReceipt(int index){
            var before=leaf();
            advance(index);
            return new FreshStockRingDependencies.Receipt(request(index),before,leaf(),resolved(index));
        }
        void useReceipt(int index,FreshStockRingDependencies.Receipt receipt){
            requirePending(index);
            var expected=request(index);
            if(!shareable()||!expected.equals(receipt.request())||!expected.inside(receipt.resolved()))
                throw new IllegalStateException("foreign ring search receipt");
            // Resolver history is semantic. A position alone is not an
            // interchangeable search result, even for the same seed.
            biomes.restoreStockLeaf(receipt.before(),receipt.after());
            install(index,receipt.resolved());
        }
        void claimScheduled(){
            if(scheduledRings!=null||scopedRingBlock!=null||remaining!=results.length||ringLocations.containsKey(entry.name))
                throw new IllegalStateException("ring schedule requires untouched existing owner");
            scheduledRings=this;
        }
        void enterBlock(ChunkPos at){
            if(scheduledRings!=this||block!=null||scopedRingBlock!=null||ringLocations.containsKey(entry.name))
                throw new IllegalStateException("ring block already owned");
            for(int i=0;i<results.length;i++)if(overlaps(at,i)&&results[i]==null)
                throw new IllegalStateException("STARTS precedes its overlapping ring search");
            block=at;scopedRingBlock=this;
        }
        void leaveBlock(){
            if(scopedRingBlock!=this||block==null)throw new IllegalStateException("foreign ring block");
            scopedRingBlock=null;block=null;
        }
        private boolean contains(Entry e,int x,int z){
            if(e!=entry||block==null)throw new IllegalStateException("unowned partial ring lookup");
            long bx=(long)block.x()*4,bz=(long)block.z()*4,exclusion=reach-16;
            if(x<bx-exclusion||x>bx+3+exclusion||z<bz-exclusion||z>bz+3+exclusion)
                throw new IllegalStateException("ring lookup outside scheduled STARTS exclusion");
            for(int i=0;i<results.length;i++){
                var p=results[i];
                if(p==null){
                    var o=origin(i);
                    if(Math.abs((long)x-o.x())<=8&&Math.abs((long)z-o.z())<=8)
                        throw new IllegalStateException("unresolved matching ring candidate");
                }else if(p.x()==x&&p.z()==z)return true;
            }
            return false;
        }
        boolean belongsTo(StructurePlacements owner){return owner==StructurePlacements.this;}
    }

    RingStages prepareStockRingStages(){
        var sets=concentricSets();
        if(sets.size()!=1||scheduledRings!=null)return null;
        var entry=sets.getFirst();
        if(!entry.name.equals("minecraft:strongholds")||!(entry.placement instanceof Concentric ring)
                ||ring.count!=128||ringLocations.containsKey(entry.name))return null;
        return new RingStages(entry,ring);
    }

    private ChunkPos preferred(int x,int z,Set<String> choices,WorldgenRandom.Legacy random) {
        var fallback=new ChunkPos(x,z);
        if(choices.isEmpty()) return fallback;
        int bx=(x<<4)+8,bz=(z<<4)+8;
        if(source.fixedBiome()) {
            if(!choices.contains(source.possibleBiomes().getFirst())) return fallback;
            return new ChunkPos((bx-NEAR+random.nextInt(NEAR*2+1))>>4,(bz-NEAR+random.nextInt(NEAR*2+1))>>4);
        }
        if(horizontal!=null){
            var batch=horizontal.pick(biomes,bx,0,bz,NEAR,choices,random);
            if(batch.handled()){
                var selected=batch.point();return selected==null?fallback:new ChunkPos(selected.x()>>4,selected.z()>>4);
            }
        }
        // Existing scalar owner remains unchanged beyond the stock plane cut.
        int cx=bx>>2,cz=bz>>2,r=NEAR>>2,matches=0;
        ChunkPos selected=fallback;
        for(int dz=-r;dz<=r;dz++) for(int dx=-r;dx<=r;dx++) {
            int qx=cx+dx,qz=cz+dz;
            if(choices.contains(biomes.biomeAtQuart(qx,0,qz))) {
                if(matches==0||random.nextInt(matches+1)==0) selected=new ChunkPos(qx>>2,qz>>2);
                matches++;
            }
        }
        return selected;
    }
}
