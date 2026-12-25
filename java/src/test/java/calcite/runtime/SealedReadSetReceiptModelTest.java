package calcite.runtime;

import calcite.game.ChunkDistanceManager;
import calcite.world.ChunkPos;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Test-only protocol model, not a storage implementation or live scheduling change.
 * Existing stock storage retains its strict region read sets.
 */
public final class SealedReadSetReceiptModelTest {
    private static final ChunkPos A=new ChunkPos(31,31),B=new ChunkPos(32,31),SHARED=region(A),OTHER=region(B),
            A_ONLY=new ChunkPos(-1,-1),B_ONLY=new ChunkPos(2,2);
    private enum Result { CREATED, STALE, WITHDRAWN, FENCED }
    private record Lane(ChunkPos position,ChunkDistanceManager.Demand demand,long gameTime,
                        AtomicBoolean permit,Set<ChunkPos> regions) {
        Lane {
            Objects.requireNonNull(demand);Objects.requireNonNull(permit);
            regions=Set.copyOf(regions);
        }
    }
    /** Only an actual absent->present terrain commit supplies an own-group receipt. */
    private record Receipt(ChunkPos position,ChunkPos region,long before,long after) {}
    private static final class World {
        long revision,discarded;
        boolean fenced;
        final Map<ChunkPos,Long> version=new HashMap<>();
        final Set<ChunkPos> occupied=new HashSet<>();
        long version(ChunkPos at){return version.getOrDefault(at,0L);}
        Receipt create(ChunkPos pos) {
            if(!occupied.add(pos))throw new AssertionError("a supposed creation had an existing body");
            var r=region(pos);long before=version(r);long after=++revision;version.put(r,after);
            return new Receipt(pos,r,before,after);
        }
        void foreign(ChunkPos r){version.put(r,++revision);}
    }

    private static final class Sealed {
        private final World world;
        private final long observation;
        private final Map<ChunkPos,Long> expected=new HashMap<>();
        private final Map<ChunkPos,Lane> pending=new LinkedHashMap<>();
        private final Set<ChunkPos> created=new HashSet<>();

        // Model the storage monitor taken once for all already admitted reads. Refuse
        // if the old scheduler could not have started all lanes before a publication.
        Sealed(World world,int availableActiveWorkers,List<Lane> lanes) {
            this.world=world;
            if(lanes.isEmpty()||lanes.size()>25||lanes.size()>availableActiveWorkers||world.fenced)
                throw new IllegalArgumentException("no simultaneous old schedule");
            observation=world.revision;
            var permits=Collections.newSetFromMap(new IdentityHashMap<AtomicBoolean,Boolean>());
            for(var lane:lanes){
                if(!lane.permit().get()||!permits.add(lane.permit())||world.occupied.contains(lane.position())
                        ||!lane.regions().contains(region(lane.position()))||pending.put(lane.position(),lane)!=null)
                    throw new IllegalArgumentException("invalid sealed member");
                for(var r:lane.regions())expected.put(r,world.version(r));
            }
        }

        // In production this entire operation would require the existing storage monitor.
        // Do not replace the original global stamp with a newly captured global revision.
        Result create(Lane lane) {
            if(pending.get(lane.position())!=lane)return Result.STALE;
            pending.remove(lane.position());
            if(!lane.permit().get())return Result.WITHDRAWN;
            if(world.fenced)return Result.FENCED;
            if(observation<world.discarded)return Result.STALE; // version history became uncertain
            for(var r:lane.regions())if(world.version(r)!=expected.get(r))return Result.STALE;
            if(world.occupied.contains(lane.position()))return Result.STALE;
            // Successful normal durable publication produces a single region receipt.
            var receipt=world.create(lane.position());
            check(receipt.before()==expected.get(receipt.region()),"foreign version was folded into group");
            check(created.add(lane.position()),"duplicate speculative creation");
            // Advance JUST the receipt's written region. Updating all expected versions
            // would hide interference in another lane's distinct read footprint.
            expected.put(receipt.region(),receipt.after());
            return Result.CREATED;
        }
    }

    public static void main(String[] args) {
        for(boolean reversed:new boolean[]{false,true}) {
            var world=new World();Lane a=lane(A,1,100,A_ONLY,SHARED,OTHER), b=lane(B,2,101,B_ONLY,SHARED,OTHER);
            var sealed=new Sealed(world,2,List.of(a,b));
            var first=reversed?b:a;var second=reversed?a:b;
            check(sealed.create(first)==Result.CREATED,"first same-snapshot member failed");
            check(sealed.create(second)==Result.CREATED,"exact own-region advance not accepted");
            check(sealed.create(first)==Result.STALE,"receipt accepted twice");
        }
        {
            var world=new World();Lane a=lane(A,1,100,A_ONLY,SHARED,OTHER), b=lane(B,2,101,B_ONLY,SHARED,OTHER);
            var sealed=new Sealed(world,2,List.of(a,b));
            world.foreign(B_ONLY); // A does not read this region
            check(sealed.create(a)==Result.CREATED,"unrelated mutation blocked independent first lane");
            check(sealed.create(b)==Result.STALE,"own write laundered foreign B-only mutation");
        }
        {
            var world=new World();Lane a=lane(A,1,100,SHARED,OTHER), b=lane(B,2,101,SHARED,OTHER);
            var sealed=new Sealed(world,2,List.of(a,b));
            check(sealed.create(a)==Result.CREATED,"first creation failed");
            world.foreign(SHARED); // even an owner edit of A after commit is not the original receipt
            check(sealed.create(b)==Result.STALE,"later edit got forgiven by own receipt");
        }
        {
            var world=new World();Lane a=lane(A,1,100,SHARED,OTHER), b=lane(B,2,101,SHARED,OTHER);
            var sealed=new Sealed(world,2,List.of(a,b));b.permit().set(false);
            var replacement=lane(B,3,102,SHARED,OTHER);
            check(sealed.create(replacement)==Result.STALE,"stale lane was rebound to new demand");
            check(sealed.create(b)==Result.WITHDRAWN,"withdrawn lane reached storage");
            check(sealed.create(a)==Result.CREATED&&!world.occupied.contains(B),"withdrawal removed unrelated member");
        }
        {
            var world=new World();Lane a=lane(A,1,100,SHARED,OTHER), b=lane(B,2,101,SHARED,OTHER);
            var sealed=new Sealed(world,2,List.of(a,b));
            check(sealed.create(a)==Result.CREATED,"initial receipt missing");
            world.discarded=world.revision; // simulate losing old version evidence
            check(sealed.create(b)==Result.STALE,"discarded version evidence was accepted");
        }
        {
            var world=new World();Lane a=lane(A,1,100,SHARED,OTHER), b=lane(B,2,101,SHARED,OTHER);
            var sealed=new Sealed(world,2,List.of(a,b));world.fenced=true;
            check(sealed.create(a)==Result.FENCED&&sealed.create(b)==Result.FENCED,"possible partial write was retried");
        }
        {
            var world=new World();Lane a=lane(A,1,100,SHARED,OTHER), b=lane(B,2,101,SHARED,OTHER);
            try{new Sealed(world,1,List.of(a,b));throw new AssertionError("serial scheduler was misrepresented");}
            catch(IllegalArgumentException expected){}
        }
        System.out.println("Sealed receipt model: 2 legal orders, foreign mutations, distinct demand/permit, eviction, lease fence and worker-cap refusals");
    }
    private static Lane lane(ChunkPos pos,long epoch,long time,ChunkPos... read) {
        return new Lane(pos,new ChunkDistanceManager.Demand(epoch,epoch),time,new AtomicBoolean(true),Set.of(read));
    }
    private static ChunkPos region(ChunkPos p){return new ChunkPos(p.regionX(),p.regionZ());}
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
}
