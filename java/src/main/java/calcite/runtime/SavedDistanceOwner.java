package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.game.ChunkDistanceManager;
import calcite.wire.ProtocolException;
import calcite.world.ChunkPacket;
import calcite.world.ChunkPos;
import calcite.world.SavedWorldStart;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Explicit saved-only owner phase: one fixed realm and bounded admitted peers, already proven FULL
 * columns. The level owner calls settleBetweenTicks after processing its Play tick. This class
 * does not generate, read/write Anvil, or pretend a held but missing chunk is FULL.
 */
public final class SavedDistanceOwner {
    private static final int ENTITY_SQUARE=2, FULL=PlayerPlacement.FULL_LEVEL, MAX_DISPATCH=100_000, MAX_ROUNDS=10_000, PLAYER_LOADS=256, MAX_MEMBERS=8;
    private final Thread owner=Thread.currentThread();
    private final ChunkDistanceManager graph=new ChunkDistanceManager();
    private final Map<ChunkPos,ChunkPacket> ready;
    private final SavedWorldStart.Prepared initialCohort;
    private final SavedWorldStart.Landing approvedLanding;
    private final boolean spectatorsGenerateChunks;
    private final int viewRange,simulationRange;
    private Member first;
    private final Map<Integer,Member> members=new LinkedHashMap<>();
    private boolean dirty=true,reapAfterDeparture;

    public SavedDistanceOwner(SavedWorldStart.Prepared terrain,PlayerPlacement.Join joined,
                              int viewRange,int simulationRange,boolean spectatorsGenerateChunks)throws ProtocolException{
        this(Objects.requireNonNull(terrain).distanceCohort(Objects.requireNonNull(joined)),terrain,null,
                viewRange,simulationRange,spectatorsGenerateChunks);
        first=issue(visit(terrain,joined),terrain,joined,null);
    }

    /** A distinct, initially empty owner graph for this one previously validated saved landing. */
    public SavedDistanceOwner(SavedWorldStart.Landing landing,int viewRange,int simulationRange,boolean spectatorsGenerateChunks){
        this(Objects.requireNonNull(landing).distanceCohort(),null,landing,viewRange,simulationRange,spectatorsGenerateChunks);
    }
    private SavedDistanceOwner(Map<ChunkPos,ChunkPacket> ready,SavedWorldStart.Prepared terrain,SavedWorldStart.Landing landing,
                               int viewRange,int simulationRange,boolean spectatorsGenerateChunks){
        if(viewRange<1||viewRange>3||simulationRange<1||simulationRange>3)
            throw new IllegalArgumentException("distance cohort only supports fixed ranges 1..3");
        if(ready.isEmpty()||ready.size()>81)throw new IllegalArgumentException("invalid bounded distance cohort");
        this.ready=ready;this.initialCohort=terrain;this.approvedLanding=landing;
        this.spectatorsGenerateChunks=spectatorsGenerateChunks;
        this.viewRange=viewRange;this.simulationRange=simulationRange;
        graph.maxExecuting(PLAYER_LOADS); // pinned Calcite Level.PLAYER_LOADS; not the detached Oracle default
        graph.viewDistance(viewRange);graph.simulationDistance(simulationRange);
    }

    public Member member(){
        check();
        if(first==null)throw new IllegalStateException("saved landing has no initial Config admission");
        return first;
    }
    /** Attach a distinct verified placement to the *same* locked and decoded terrain, never another realm. */
    public Member member(SavedWorldStart.Prepared prepared,PlayerPlacement.Join joined)throws ProtocolException{
        check();
        if(initialCohort==null)throw new ProtocolException("target distance expects an owner-authorized arrival");
        initialCohort.requireSharedDistanceCohort(prepared,joined);
        var visit=visit(prepared,joined);
        vacant(visit);
        return issue(visit,prepared,joined,null);
    }
    private static Vec3 loadedPoint(PlayerPlacement.Join joined){
        var p=joined.position();return new Vec3(p.x(),p.y(),p.z());
    }
    private static Visit visit(SavedWorldStart.Prepared prepared,PlayerPlacement.Join joined)throws ProtocolException{
        return new Visit(joined.player(),joined.entityId(),loadedPoint(joined),joined.mode().name(),joined.dimension(),
                prepared.distanceDimensionType(joined));
    }
    private record Visit(UUID player,int entity,Vec3 position,String mode,String dimension,String dimensionType){}
    private void vacant(Visit who)throws ProtocolException{
        if(members.size()==MAX_MEMBERS||members.containsKey(who.entity())||
                members.values().stream().anyMatch(p->p.visit.player().equals(who.player())))
            throw new ProtocolException("saved distance member is duplicate or above the bounded limit");
    }
    private Member issue(Visit who,SavedWorldStart.Prepared admission,PlayerPlacement.Join placement,PlaySavedRealmTransfer.Anchor realm){
        var selected=new Member(who,admission,placement,realm);
        members.put(who.entity(),selected);return selected;
    }
    Member arrival(Member leaving,Result verified,PlaySavedRealmTransfer requested,PlaySavedRealmTransfer.Anchor into)throws ProtocolException{
        return arrival(leaving,verified,requested.landing(),requested.source(),into,requested.viewRadius(),requested.actor().mode().name());
    }
    Member arrival(Member leaving,Result verified,SavedWorldStart.Landing landing,PlaySavedRealmTransfer.Anchor from,
                   PlaySavedRealmTransfer.Anchor into,int radius,String mode)throws ProtocolException{
        check();leaving.checkRealm(verified,from);
        var old=leaving.graphOwner();
        if(old==this||landing!=approvedLanding||old.viewRange!=viewRange||old.simulationRange!=simulationRange||
                old.spectatorsGenerateChunks!=spectatorsGenerateChunks||radius!=viewRange||!from.sameAdmission(into))
            throw new ProtocolException("distance handoff target must be the exact prepared landing and owner ranges");
        var visit=new Visit(verified.profile().id(),into.entity(),approvedLanding.position(),mode,into.dimension(),
                approvedLanding.dimensionType());
        vacant(visit);
        return issue(visit,null,null,into);
    }
    /** Replacement stays detached until the old membership has actually left this graph. */
    Member rebirth(Member leaving,Result verified,SavedWorldStart.Landing landing,PlaySavedRealmTransfer.Anchor from,
                   PlaySavedRealmTransfer.Anchor into,int radius)throws ProtocolException{
        check();leaving.checkRealm(verified,from);
        if(leaving.graphOwner()!=this||initialCohort==null||radius!=viewRange||!from.sameAdmission(into)||from==into||
                !from.dimension().equals(into.dimension()))
            throw new ProtocolException("same-realm respawn must renew its live membership in one graph");
        initialCohort.requireSameDistanceRespawn(landing);
        var visit=new Visit(verified.profile().id(),into.entity(),landing.position(),
                AuthoritativeMovement.Mode.SURVIVAL.name(),into.dimension(),landing.dimensionType());
        return new Member(visit,null,null,into,leaving);
    }
    public int members(){check();return members.size();}
    /** Immutable packet handoff; the storage worker cannot mutate membership or advertise new readiness. */
    public SavedChunkViewSource.Reader reader(){check();return p->Optional.ofNullable(ready.get(p));}
    public record Levels(int loading,int simulation,Optional<ChunkDistanceManager.Holder> holder) {}
    public Levels levels(ChunkPos at){
        check();long key=at.pack();
        return new Levels(graph.loadingLevel(key),graph.simulationLevel(key),Optional.ofNullable(graph.holder(key)));
    }
    public int holders(){check();return graph.activeChunks().size();}

    /** Entity residency uses this exact prepared cohort's holder and simulation range, not chunk sends. */
    public boolean preparedEntityReady(SavedWorldStart.Prepared source,ChunkPos at)throws ProtocolException{
        check();
        if(source==null||source!=initialCohort)throw new ProtocolException("entity readiness belongs to another prepared cohort");
        var levels=levels(at);
        return first.entered&&!first.ended&&ready.containsKey(at)&&levels.simulation()<=ChunkDistanceManager.ENTITY_LEVEL&&
                levels.holder().map(h->h.readiness()==ChunkDistanceManager.EntityReadiness.READY).orElse(false);
    }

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
            if(!changed){
                dirty=false;
                // A real level runs tick_unload with other players still present. This saved cohort
                // has no dirty chunks or asynchronous unload/save side effects; retire only holders
                // already marked for dropping, after outgoing/incoming membership has settled.
                if(reapAfterDeparture){reapAfterDeparture=false;reclaimUnloaded();}
                else graph.promote();
                return;
            }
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

    /** One per admitted player; changes are queued until the shared owner settles between ticks. */
    public final class Member {
        private final Visit visit;
        private final SavedWorldStart.Prepared admission;
        private final PlayerPlacement.Join placement;
        private final Member replaces;
        private PlaySavedRealmTransfer.Anchor realm;
        private ChunkPos section;
        private boolean holds,entered,ended;
        private Member(Visit visit,SavedWorldStart.Prepared admission,PlayerPlacement.Join placement,PlaySavedRealmTransfer.Anchor realm){
            this(visit,admission,placement,realm,null);
        }
        private Member(Visit visit,SavedWorldStart.Prepared admission,PlayerPlacement.Join placement,PlaySavedRealmTransfer.Anchor realm,Member replaces){
            this.visit=visit;this.admission=admission;this.placement=placement;this.realm=realm;this.replaces=replaces;
        }
        private SavedDistanceOwner graphOwner(){return SavedDistanceOwner.this;}
        private void checkRealm(Result verified,PlaySavedRealmTransfer.Anchor wanted)throws ProtocolException{
            check();
            if(!entered||ended||realm==null||realm!=wanted||wanted.entity()!=visit.entity()||!verified.profile().id().equals(visit.player()))
                throw new ProtocolException("distance source membership is stale or belongs to another admission");
        }
        boolean mayResume(Result active,PlayRegistryResume plan,AuthoritativeMovement.Snapshot position){
            check();
            return entered&&!ended&&members.get(visit.entity())==this&&visit.player().equals(active.profile().id())&&
                    plan.entityId()==visit.entity()&&position.loaded()&&!position.awaitingTeleport()&&position.profile().body().alive()&&
                    !position.profile().posture().changingDimension()&&plan.machine().preservesSavedVanilla(active);
        }
        PlayRegistryResume.View resumeView(Result active,PlayRegistryResume plan,PlayRegistryResume.State state,
                                           AuthoritativeMovement.Snapshot position)throws ProtocolException{
            var view=state.view();var login=state.prefix().login();
            if(!mayResume(active,plan,position)||!login.onlineMode()||login.entityId()!=visit.entity()||
                    !login.spawn().dimension().equals(visit.dimension())||
                    plan.machine().savedVanillaDimensionType(visit.dimensionType()).orElse(-1)!=login.spawn().dimensionType()||
                    login.chunkRadius()!=viewRange||login.simulationDistance()!=simulationRange||view.radius()!=viewRange)
                throw new ProtocolException("registry resume disagrees with the admitted saved realm, type or ticket ranges");
            return new PlayRegistryResume.View(reader(),view.rate(),view.radius(),view.slots(),view.requestsPerTick(),view.bytesPerTick());
        }
        void enterInitial(AuthoritativeMovement.Snapshot who,PlaySavedRealmTransfer.Anchor current)throws ProtocolException{
            if(admission==null)throw new ProtocolException("a saved landing cannot substitute for an initial admission");
            if(current!=null){admission.requireDistanceRealm(placement,current);realm=current;}
            enter(who);
        }
        void enter(AuthoritativeMovement.Snapshot who){
            check();
            if(entered||ended||!visit.position().equals(who.position())||!visit.mode().equals(who.profile().mode().name()))
                throw new IllegalStateException("saved distance entry does not match admitted player");
            if(replaces!=null){
                if(!replaces.ended||members.putIfAbsent(visit.entity(),this)!=null)
                    throw new IllegalStateException("old saved distance membership still active during rebirth");
            }else if(members.get(visit.entity())!=this)throw new IllegalStateException("missing reserved distance membership");
            entered=true;moved(who);
        }
        void moved(AuthoritativeMovement.Snapshot who){
            check();
            if(!entered||ended)throw new IllegalStateException("saved distance is not attached");
            var next=chunk(who);
            if(!ready.containsKey(next))throw new IllegalStateException("player left the prepared distance cohort");
            boolean shouldHold=who.profile().mode()!=AuthoritativeMovement.Mode.SPECTATOR||spectatorsGenerateChunks;
            if(holds&&(!shouldHold||!next.equals(section))){
                graph.removePlayer(section.pack(),visit.entity());dirty=true;
            }
            if(shouldHold&&(!holds||!next.equals(section))){
                graph.addPlayer(next.pack(),visit.entity());dirty=true;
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
                if(holds){
                    holds=false;graph.removePlayer(section.pack(),visit.entity());dirty=true;reapAfterDeparture=true;
                }
                members.remove(visit.entity(),this);
            }
        }
    }
}
