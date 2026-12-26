package calcite.world;

import calcite.game.BlockPos;
import calcite.runtime.StockLocateStarts;
import calcite.runtime.LocateSearchTape;
import java.io.IOException;
import java.util.*;
import static calcite.runtime.LocateSearchTape.*;

/**
 * A proof of a positive native random-spread search using only known starts. The present
 * owner cannot publish unknown STRUCTURE_STARTS reads yet. Rather than guessing, an
 * unknown candidate in either of the two searches refuses the whole proof.
 */
public final class StockKnownLocate {
    private StockKnownLocate(){}
    @FunctionalInterface public interface Read { StockLocateStarts at(ChunkPos column)throws IOException; }
    /** The two native worker answers, with their separate ordered physical observation cuts. */
    public record Proof(Found answer,Found reads) {}
    private record Candidate(long distance,ChunkPos column){}
    private static final Comparator<Candidate> NEAREST=Comparator.comparingLong(Candidate::distance)
            .thenComparingInt(c->c.column.x()).thenComparingInt(c->c.column.z());
    private static final int LIMIT=30_000_000>>4;
    // A bounded supported path, not the native global search cap. Unknown work must fall
    // back to a future generator-owner implementation rather than report not-found.
    private static final int PROBE_LIMIT=26;

    static Optional<Proof> prove(long seed,StructurePlacements.RandomSpread place,String structure,
                                  BlockPos from,Read read)throws IOException{
        if(Math.abs((long)from.x())>=29_999_984 || Math.abs((long)from.z())>=29_999_984)
            return Optional.empty();
        var cx=from.x()>>4; var cz=from.z()>>4;
        var look=new Look(structure,read);
        ChunkPos best=null;long bestD=Long.MAX_VALUE;
        // Native nearest_structure: sort each ring by (horizontal square, x, z), retain
        // the strict-nearest candidate, stop when no later ring can beat it.
        for(int r=0;r<PROBE_LIMIT;r++){
            long near=Math.max(0L,(long)(r-1)*place.spacing()*16-16);
            if(near*near>=bestD)break;
            var order=new ArrayList<Candidate>();
            for(var c:ring(seed,place,cx,cz,r)){
                long d=square(from,c);if(d<bestD)order.add(new Candidate(d,c));
            }
            order.sort(NEAREST);
            for(var candidate:order){
                if(candidate.distance>=bestD)break;
                var hit=look.has(candidate.column);
                if(hit.isEmpty())return Optional.empty();
                if(hit.get()){best=candidate.column;bestD=candidate.distance;break;}
            }
            if(r+1==PROBE_LIMIT && Math.max(0L,(long)r*place.spacing()*16-16)*
                    Math.max(0L,(long)r*place.spacing()*16-16)<bestD)return Optional.empty();
        }
        if(best==null)return Optional.empty();
        var answer=new Found(Optional.of(new BlockPos(best.x()<<4,0,best.z()<<4)),Optional.empty(),structure,
                -1,false,true,OptionalLong.empty(),List.of(),List.of(),0,List.of(),List.of(),look.takeScans());
        // Native nearest_map_structure: first valid start along ring edges, x outer, z
        // inner. It is *not* necessarily the start from the nearest-distance answer.
        // This second pass shares the first pass's look as the native worker does.
        boolean mapFound=false;
        outer:for(int r=0;r<PROBE_LIMIT;r++)for(var c:ring(seed,place,cx,cz,r)){
            var hit=look.has(c);if(hit.isEmpty())return Optional.empty();
            if(hit.get()){mapFound=true;break outer;}
        }
        if(!mapFound)return Optional.empty();
        var reads=new Found(Optional.empty(),Optional.empty(),"",-1,false,false,OptionalLong.empty(),
                List.of(),List.of(),0,List.of(),List.of(),look.takeScans());
        return Optional.of(new Proof(answer,reads));
    }

    /** A nearest-pass observation: known physical/held names or actual set probe. */
    public record ProbeObservation(StockLocateStarts look,Optional<Set<String>> probe){
        public ProbeObservation{
            Objects.requireNonNull(look);probe=probe.map(Set::copyOf);
            if(look.known().isPresent()&&probe.isPresent())throw new IllegalArgumentException("known starts need no probe");
        }
    }
    @FunctionalInterface public interface ProbeLook{ProbeObservation at(ChunkPos at)throws IOException;}
    public record NearestSelection(Found answer,List<Scan> scans){
        public NearestSelection{Objects.requireNonNull(answer);scans=List.copyOf(scans);}
    }
    public record CommandSelection(NearestSelection nearest,MapReadSelection map){
        public CommandSelection{Objects.requireNonNull(nearest);Objects.requireNonNull(map);}
    }
    static Optional<NearestSelection> nearestProbe(long seed,StructurePlacements.RandomSpread place,String structure,
                                                 BlockPos from,ProbeLook look)throws IOException{
        if(Math.abs((long)from.x())>=29_999_984||Math.abs((long)from.z())>=29_999_984)return Optional.empty();
        int cx=from.x()>>4,cz=from.z()>>4;
        ChunkPos best=null;long bestD=Long.MAX_VALUE;var scans=new ArrayList<Scan>();
        for(int r=0;r<PROBE_LIMIT;r++){
            long near=Math.max(0L,(long)(r-1)*place.spacing()*16-16);
            if(near*near>=bestD)break;
            var order=new ArrayList<Candidate>();
            for(var c:ring(seed,place,cx,cz,r)){
                long d=square(from,c);if(d<bestD)order.add(new Candidate(d,c));
            }
            order.sort(NEAREST);
            for(var candidate:order){
                if(candidate.distance>=bestD)break;
                var at=candidate.column;
                if(at.x()<-LIMIT||at.x()>=LIMIT||at.z()<-LIMIT||at.z()>=LIMIT)return Optional.empty();
                var observed=look.at(at);
                if(!observed.look().column().equals(at))throw new IOException("misrouted nearest start observation");
                observed.look().read().ifPresent(scans::add);
                var names=observed.look().known().or(()->observed.probe());
                if(names.isEmpty())return Optional.empty();
                if(names.orElseThrow().contains(structure)){best=at;bestD=candidate.distance;break;}
            }
            if(r+1==PROBE_LIMIT&&Math.max(0L,(long)r*place.spacing()*16-16)*
                    Math.max(0L,(long)r*place.spacing()*16-16)<bestD)return Optional.empty();
        }
        if(best==null)return Optional.empty();
        var answer=new Found(Optional.of(new BlockPos(best.x()<<4,0,best.z()<<4)),Optional.empty(),structure,
                -1,false,true,OptionalLong.empty(),List.of(),List.of(),0,List.of(),List.of(),scans);
        return Optional.of(new NearestSelection(answer,scans));
    }

    /** One map-pass observation from an actual storage/generator worker. A forced
     * load corresponds to native Saved.Load; missing/Made candidates only enter the
     * reads list when real generation finds the requested start. */
    public record MapObservation(StockLocateStarts look,Optional<Set<String>> generated,boolean load){
        public MapObservation{
            Objects.requireNonNull(look);generated=generated.map(Set::copyOf);
            if(look.known().isPresent()&&(load||generated.isPresent())||
                    load&&generated.isEmpty())throw new IllegalArgumentException("invalid map candidate");
        }
    }
    @FunctionalInterface public interface MapLook { MapObservation at(ChunkPos column)throws IOException; }
    public record MapReadSelection(ChunkPos found,List<ChunkPos> reads,List<Scan> scans){
        public MapReadSelection{
            Objects.requireNonNull(found);reads=List.copyOf(reads);scans=List.copyOf(scans);
            if(new HashSet<>(reads).size()!=reads.size())throw new IllegalArgumentException("duplicate map reads");
        }
    }
    /** Native nearest_spread/generating_at, ordered x edge then z, one stock set/name.
     * Deliberately separate from nearest_structure's set-specific probing answer. */
    static Optional<MapReadSelection> mapReads(long seed,StructurePlacements.RandomSpread place,String structure,
                                               BlockPos from,MapLook look)throws IOException{
        if(Math.abs((long)from.x())>=29_999_984||Math.abs((long)from.z())>=29_999_984)return Optional.empty();
        var reads=new LinkedHashSet<ChunkPos>();var scans=new ArrayList<Scan>();
        for(int r=0;r<PROBE_LIMIT;r++)for(var at:ring(seed,place,from.x()>>4,from.z()>>4,r)){
            if(at.x()<-LIMIT||at.x()>=LIMIT||at.z()<-LIMIT||at.z()>=LIMIT)return Optional.empty();
            var observed=look.at(at);
            if(!observed.look().column().equals(at))throw new IOException("misrouted map starts observation");
            observed.look().read().ifPresent(scans::add);
            if(observed.look().known().isPresent()){
                if(observed.look().known().orElseThrow().contains(structure))
                    return Optional.of(new MapReadSelection(at,List.copyOf(reads),scans));
                continue;
            }
            if(observed.generated().isEmpty())return Optional.empty();
            if(observed.load())reads.add(at);
            if(observed.generated().orElseThrow().contains(structure)){
                reads.add(at);return Optional.of(new MapReadSelection(at,List.copyOf(reads),scans));
            }
        }
        return Optional.empty();
    }
    private static List<ChunkPos> ring(long seed,StructurePlacements.RandomSpread p,int cx,int cz,int r){
        var out=new ArrayList<ChunkPos>();
        for(int dx=-r;dx<=r;dx++) {
            if(dx==-r||dx==r)for(int dz=-r;dz<=r;dz++)out.add(StructurePlacements.potential(seed,p,cx+dx*p.spacing(),cz+dz*p.spacing()));
            else {
                out.add(StructurePlacements.potential(seed,p,cx+dx*p.spacing(),cz-r*p.spacing()));
                out.add(StructurePlacements.potential(seed,p,cx+dx*p.spacing(),cz+r*p.spacing()));
            }
        }
        return out;
    }
    private static long square(BlockPos from,ChunkPos at){
        long dx=(long)from.x()-(at.x()<<4),dz=(long)from.z()-(at.z()<<4);
        return dx*dx+dz*dz;
    }
    private static final class Look {
        private final String name;
        private final Read read;
        private final Map<ChunkPos,StockLocateStarts> known=new HashMap<>();
        private final List<Scan> scans=new ArrayList<>();
        Look(String name,Read read){this.name=name;this.read=read;}
        Optional<Boolean> has(ChunkPos at)throws IOException{
            if(at.x()<-LIMIT||at.x()>=LIMIT||at.z()<-LIMIT||at.z()>=LIMIT)return Optional.empty();
            var old=known.get(at);
            if(old==null){
                old=read.at(at);if(!old.column().equals(at))throw new IOException("misrouted locate start scan");
                known.put(at,old);old.read().ifPresent(scans::add);
            }
            return old.known().map(s->s.contains(name));
        }
        List<Scan> takeScans(){var copy=List.copyOf(scans);scans.clear();return copy;}
    }
}
