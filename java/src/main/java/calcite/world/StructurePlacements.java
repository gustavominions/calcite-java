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
        if(!ringLocations.isEmpty())throw new IllegalStateException("stronghold rings already computed");
        horizontal=new StockHorizontalBiome(climate);return this;
    }

    List<Entry> eligible() { return eligible; }
    List<Entry> concentricSets() { return eligible.stream().filter(e->e.placement instanceof Concentric).toList(); }

    List<ChunkPos> ringPositions(Entry entry) {
        if(!(entry.placement instanceof Concentric r)||!eligible.contains(entry)) return List.of();
        return ringLocations.computeIfAbsent(entry.name,unused->rings(r));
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
            case Concentric r -> ringPositions(entry).contains(new ChunkPos(x,z))&&allows(r.rule,x,z,depth);
        };
    }

    static ChunkPos potential(long seed,RandomSpread place,int x,int z) {
        int cellX=Math.floorDiv(x,place.spacing),cellZ=Math.floorDiv(z,place.spacing),bound=place.spacing-place.separation;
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

    private List<ChunkPos> rings(Concentric placement) {
        var result=new ArrayList<ChunkPos>();
        var rng=new WorldgenRandom.Legacy(ringSeed);
        double angle=rng.nextDouble()*Math.PI*2.0;
        int circle=0,slot=0,spread=placement.spread;
        for(int i=0;i<placement.count;i++) {
            int distance=placement.distance;
            double radius=(4*distance+distance*circle*6)+(rng.nextDouble()-.5)*(distance*2.5);
            int x=(int)Math.round(Math.cos(angle)*radius),z=(int)Math.round(Math.sin(angle)*radius);
            var search=rng.fork();
            result.add(preferred(x,z,placement.preferred,search));
            angle+=Math.PI*2.0/spread;
            if(++slot==spread) {
                circle++; slot=0;
                spread+=2*spread/(circle+1);
                spread=Math.min(spread,placement.count-i);
                angle+=rng.nextDouble()*Math.PI*2.0;
            }
        }
        return List.copyOf(result);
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
