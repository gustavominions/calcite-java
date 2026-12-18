package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.ChunkDistanceManager;
import calcite.wire.ProtocolException;
import calcite.world.ChunkPacket;
import calcite.world.ChunkPos;
import calcite.world.SavedWorldStart;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Explicit saved-only owner phase: one fixed realm and admitted player, already proven FULL
 * columns. The level owner calls settleBetweenTicks after processing its Play tick. This class
 * does not generate, read/write Anvil, or pretend a held but missing chunk is FULL.
 */
public final class SavedDistanceOwner {
    private static final int ENTITY_SQUARE=2, FULL=PlayerPlacement.FULL_LEVEL, MAX_DISPATCH=100_000, MAX_ROUNDS=10_000, PLAYER_LOADS=256;
    private final Thread owner=Thread.currentThread();
    private final ChunkDistanceManager graph=new ChunkDistanceManager();
    private final Map<ChunkPos,ChunkPacket> ready;
    private final PlayerPlacement.Join joined;
    private final boolean spectatorsGenerateChunks;
    private final Member member=new Member();
    private boolean dirty=true;

    public SavedDistanceOwner(SavedWorldStart.Prepared terrain,PlayerPlacement.Join joined,
                              int viewRange,int simulationRange,boolean spectatorsGenerateChunks)throws ProtocolException{
        if(viewRange<1||viewRange>3||simulationRange<1||simulationRange>3)
            throw new IllegalArgumentException("distance cohort only supports fixed ranges 1..3");
        this.joined=Objects.requireNonNull(joined);
        ready=Objects.requireNonNull(terrain).distanceCohort(joined);
        if(ready.isEmpty()||ready.size()>81)throw new IllegalArgumentException("invalid bounded distance cohort");
        this.spectatorsGenerateChunks=spectatorsGenerateChunks;
        graph.maxExecuting(PLAYER_LOADS); // pinned Calcite Level.PLAYER_LOADS; not the detached Oracle default
        graph.viewDistance(viewRange);
        graph.simulationDistance(simulationRange);
    }

    public Member member(){check();return member;}
    /** Immutable packet handoff; the storage worker cannot mutate membership or advertise new readiness. */
    public SavedChunkViewSource.Reader reader(){check();return p->Optional.ofNullable(ready.get(p));}
    public record Levels(int loading,int simulation,Optional<ChunkDistanceManager.Holder> holder) {}
    public Levels levels(ChunkPos at){
        check();long key=at.pack();
        return new Levels(graph.loadingLevel(key),graph.simulationLevel(key),Optional.ofNullable(graph.holder(key)));
    }
    public int holders(){check();return graph.activeChunks().size();}

    public void settleBetweenTicks(){
        check();
        // No independent disk or generation jobs can change this immutable cohort's readiness.
        if(!dirty)return;
        int dispatches=0;
        for(int round=0;round<MAX_ROUNDS;round++){
            boolean changed=graph.update();
            // Native Level.drain dispatches first; it runs at most one main task before updating
            // holder levels again. Only fully prepared old columns may complete a waiter at once.
            while(graph.dispatch()){
                changed=true;
                if(++dispatches>MAX_DISPATCH)throw new IllegalStateException("bounded distance dispatcher did not settle");
            }
            if(graph.main())changed=true;
            for(long key:graph.waitingChunks()){
                if(fullAround(ChunkPos.unpack(key))&&graph.markEntityReady(key,true))changed=true;
            }
            if(!changed){graph.promote();dirty=false;return;}
        }
        throw new IllegalStateException("bounded distance level did not settle");
    }
    public void reclaimUnloaded(){
        check();
        if(dirty)throw new IllegalStateException("settle distance work before reclaiming holders");
        graph.dropUnloaded();
        while(graph.unload()){/* all are read-only holder references, never a save or an entity removal */}
        graph.promote();
    }
    private boolean fullAround(ChunkPos center){
        for(int z=-ENTITY_SQUARE;z<=ENTITY_SQUARE;z++)for(int x=-ENTITY_SQUARE;x<=ENTITY_SQUARE;x++){
            var at=new ChunkPos(center.x()+x,center.z()+z);
            if(!ready.containsKey(at)||graph.loadingLevel(at.pack())>FULL)return false;
        }
        return true;
    }
    private void check(){
        if(Thread.currentThread()!=owner)throw new IllegalStateException("saved distance must run on its world owner");
    }

    /** Single admitted player; changes are queued until the owner settles them between ticks. */
    public final class Member {
        private ChunkPos section;
        private boolean holds,entered,ended;
        private Member(){}
        void enter(AuthoritativeMovement.Snapshot who){
            check();
            if(entered||ended||!joined.chunk().equals(chunk(who))||!joined.mode().name().equals(who.profile().mode().name()))
                throw new IllegalStateException("saved distance entry does not match admitted player");
            entered=true;moved(who);
        }
        void moved(AuthoritativeMovement.Snapshot who){
            check();
            if(!entered||ended)throw new IllegalStateException("saved distance is not attached");
            var next=chunk(who);
            if(!ready.containsKey(next))throw new IllegalStateException("player left the prepared distance cohort");
            boolean shouldHold=who.profile().mode()!=AuthoritativeMovement.Mode.SPECTATOR||spectatorsGenerateChunks;
            if(holds&&(!shouldHold||!next.equals(section))){
                graph.removePlayer(section.pack(),joined.entityId());dirty=true;
            }
            if(shouldHold&&(!holds||!next.equals(section))){
                graph.addPlayer(next.pack(),joined.entityId());dirty=true;
            }
            holds=shouldHold;section=next;
        }
        private ChunkPos chunk(AuthoritativeMovement.Snapshot who){
            return ChunkPos.containing(who.position().x(),who.position().z());
        }
        boolean eligible(ChunkPos at){
            check();return entered&&!ended&&ready.containsKey(at)&&graph.loadingLevel(at.pack())<=FULL;
        }
        void close(){
            check();
            if(!ended){
                ended=true;
                if(holds){holds=false;graph.removePlayer(section.pack(),joined.entityId());dirty=true;}
            }
        }
    }
}
