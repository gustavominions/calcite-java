package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.AuthoritativeMovement;
import calcite.game.ChunkDistanceManager;
import calcite.game.PlayMotionBinding;
import calcite.game.Vec3;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.wire.PlayWorldPackets;
import calcite.wire.PlayEntityPackets;
import calcite.wire.PacketReader;
import calcite.wire.PlayJoinBootstrap;
import calcite.wire.PlayJoinPackets;
import calcite.wire.PlayMovementPackets;
import calcite.wire.PlayPlayerListPacket;
import calcite.world.ChunkPacket;
import calcite.world.ChunkPos;
import calcite.world.FreshStockLighting;
import calcite.world.SavedChunkTicks;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public final class TicketedStockWithdrawalTest {
    private static final ChunkPos TARGET=new ChunkPos(-12,-29),INDEPENDENT=new ChunkPos(15,20);
    private static final ChunkPacket.Light LIGHT=ChunkPacket.Light.fromLayers(List.of(),List.of());
    private static final SavedChunkTicks.Queues EMPTY=new SavedChunkTicks.Queues(List.of(),List.of());
    private static final SavedChunkTicks.Names NAMES=new SavedChunkTicks.Names() {
        public String name(int kind){return "minecraft:air";}
        public int id(String name){return 0;}
    };

    public static void main(String[] args)throws Exception {
        withdrawnWorkerFinishesBeforeReplacement();
        replacedHolderRequeuesOnlyCurrentView();
        deathReleasesOnlyThePlayerTickets();
        var saved=new calcite.wire.NbtCodec.CompoundTag(java.util.Map.of(
                "Health",new calcite.wire.NbtCodec.FloatTag(0),
                "DeathTime",new calcite.wire.NbtCodec.IntTag(65554)));
        var restored=new StockPlayVitals(saved);
        assert restored.deathTime()==18&&restored.tickDeath()==19;
        assert restored.snapshot().children().get("DeathTime").equals(new calcite.wire.NbtCodec.ShortTag((short)19));
        acceptedPositionsChangeTheViewBeforeTheNextAction();
        sameTransportCarriesOnlyRealmBatchFlow();
        invalidBodyNeverBecomesFull();
        shutdownAbandonsNewWorkButKeepsInstalledBodies();
        shutdownDrainsLaterStoresAfterAnError();
        System.out.println("Stock withdrawal and shutdown: independent work, ready-again, death and packet-move views, valid bodies and ordered store drains");
    }

    private static void withdrawnWorkerFinishesBeforeReplacement()throws Exception {
        var graph=new ChunkDistanceManager();
        var jobs=new QueuedWorkers();
        var entered=new CountDownLatch(1);
        var release=new CountDownLatch(1);
        var reads=new AtomicInteger();
        try(var chunks=chunks(graph,jobs,position->{
            if(position.equals(TARGET)&&reads.incrementAndGet()==1){
                entered.countDown();
                try{
                    if(!release.await(5,TimeUnit.SECONDS))throw new IOException("withdrawal release timed out");
                }catch(InterruptedException failure){throw new IOException(failure);}
                return Optional.of(body(position,(byte)1));
            }
            return Optional.of(body(position,(byte)2));
        })) {
            wanted(graph,TARGET);
            assert chunks.advance(TARGET,true);
            var old=Thread.ofPlatform().start(jobs.take());
            try{
                assert entered.await(5,TimeUnit.SECONDS);
                graph.removeTicket(TARGET.pack(),Type.PREGEN,33);
                settle(graph);
                chunks.reap();
                wanted(graph,TARGET);
                wanted(graph,INDEPENDENT);
                assert !chunks.advance(TARGET,true)&&chunks.ready(TARGET).isEmpty();
                assert chunks.advance(INDEPENDENT,true);
                jobs.take().run();
                assert !chunks.advance(INDEPENDENT,false)&&chunks.ready(INDEPENDENT).isPresent();
                assert reads.get()==1;
            }finally{
                release.countDown();
                assert old.join(Duration.ofSeconds(5));
            }
            assert chunks.ready(TARGET).isEmpty();
            assert chunks.advance(TARGET,true);
            jobs.take().run();
            assert !chunks.advance(TARGET,false)&&reads.get()==2;
            assert chunks.ready(TARGET).orElseThrow().sections()[0]==2;
        }
    }

    private static void replacedHolderRequeuesOnlyCurrentView()throws Exception {
        var graph=new ChunkDistanceManager();
        var jobs=new QueuedWorkers();
        var loads=new AtomicInteger();
        try(var chunks=chunks(graph,jobs,at->{
            assert at.equals(TARGET);
            return Optional.of(body(at,(byte)loads.incrementAndGet()));
        });var here=SavedChunkViewSource.ticketed(chunks);var moving=SavedChunkViewSource.ticketed(chunks)){
            var first=new PlayerChunkView(here,PlayerChunkView.Rate.vanilla(),1024);
            var second=new PlayerChunkView(moving,PlayerChunkView.Rate.vanilla(),1024);
            var near=new PlayerChunkView.View(TARGET,2);
            var far=new PlayerChunkView.View(INDEPENDENT,2);
            first.track(near,true);second.track(near,true);
            completeHolder(graph,chunks,jobs);
            sendMarker(here,first,1);sendMarker(moving,second,1);
            here.pumpStock(first,0);moving.pumpStock(second,0);
            assert first.next(TARGET,false).isEmpty()&&second.next(TARGET,false).isEmpty();

            withdrawHolder(graph,chunks);
            moving.takeStockReady(second);
            var leaving=second.track(far,true);
            assert leaving.forgotten().contains(TARGET);
            var forget=leaving.packets().get(leaving.forgotten().indexOf(TARGET)+1);
            assert PlayWorldPackets.readForgetChunk(forget).equals(TARGET);

            completeHolder(graph,chunks,jobs);
            here.takeStockReady(first);moving.takeStockReady(second);
            assert first.pending(TARGET)&&!first.sent(TARGET);
            assert !second.pending(TARGET)&&!second.sent(TARGET)&&second.next(INDEPENDENT,false).isEmpty();
            try{
                first.sendNext(TARGET,false,batch->{throw new IOException("egress full");});
                throw new AssertionError("rejected batch was accepted");
            }catch(IOException expected){assert expected.getMessage().equals("egress full");}
            assert first.pending(TARGET)&&!first.sent(TARGET)&&first.unacknowledged()==0;
            sendMarker(here,first,2);

            second.track(near,true);sendMarker(moving,second,2);
            withdrawHolder(graph,chunks);
            completeHolder(graph,chunks,jobs);
            moving.takeStockReady(second);
            var afterArrival=second.track(far,true);
            assert !afterArrival.forgotten().contains(TARGET)&&!second.pending(TARGET);
            sendMarker(here,first,3);
            here.pumpStock(first,0);
            assert first.next(TARGET,false).isEmpty()&&loads.get()==3;
        }
    }

    private static void completeHolder(ChunkDistanceManager graph,TicketedStockChunks chunks,QueuedWorkers jobs)throws IOException{
        wanted(graph,TARGET);
        assert chunks.advance(TARGET,true);
        jobs.take().run();
        assert !chunks.advance(TARGET,false)&&chunks.ready(TARGET).isPresent();
    }

    private static void withdrawHolder(ChunkDistanceManager graph,TicketedStockChunks chunks) {
        graph.removeTicket(TARGET.pack(),Type.PREGEN,33);
        settle(graph);chunks.reap();
        assert chunks.ready(TARGET).isEmpty();
    }

    private static void sendMarker(SavedChunkViewSource source,PlayerChunkView view,int marker)throws IOException {
        source.pumpStock(view,0);
        view.sendNext(TARGET,false,batch->{
            assert batch.chunks().equals(List.of(TARGET));
            assert ChunkPacket.decode(batch.packets().get(1)).sections()[0]==marker;
            assert view.pending(TARGET)&&!view.sent(TARGET)&&view.unacknowledged()==0;
        });
        assert view.sent(TARGET)&&view.unacknowledged()==1;
        view.batchReceived(9);
    }

    private static void deathReleasesOnlyThePlayerTickets()throws Exception {
        var jobs=new QueuedWorkers();
        var collision=new AuthoritativeMovement.World() {
            public AuthoritativeMovement.Physics simulate(AuthoritativeMovement.Snapshot old,Vec3 delta,boolean ground){
                assert delta.x()==0&&delta.y()==0&&delta.z()==0;
                return old.physics();
            }
            public boolean boxFree(AuthoritativeMovement.Snapshot state,Aabb box){return true;}
            public boolean collidesWithAnythingNew(AuthoritativeMovement.Snapshot state,Aabb box,Vec3 at){return false;}
            public boolean noBlocksAround(AuthoritativeMovement.Snapshot state){return true;}
        };
        var facing=new AuthoritativeMovement.Angles(0,0);
        var player=new AuthoritativeMovement(collision,center(TARGET),facing);
        var motion=new PlayMotionBinding(player,()->AuthoritativeMovement.Rules.DEFAULT,()->true);
        var storage=new TicketedStockChunks.Storage() {
            public Optional<FreshStockLighting.Full> load(ChunkPos pos){return Optional.of(body(pos,(byte)4));}
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos pos,FreshStockLighting.Generated data,AtomicBoolean permit){
                throw new AssertionError("death/respawn does not generate columns");
            }
        };
        try(var level=new TicketedStockLevel(2,2,storage,pos->{throw new AssertionError("unexpected generation");},
                jobs,true,new SavedChunkTicks(NAMES,NAMES),()->0L)) {
            var source=level.view();
            var view=new PlayerChunkView(source,PlayerChunkView.Rate.vanilla(),1024);
            var departed=new ArrayList<Integer>();
            level.onPlayerLeave(departed::add);
            var selectorEntries=new java.util.concurrent.atomic.AtomicLong();
            try(var session=new BoundedPlayTranscript.Session(motion,view,source,2,1,motion.snapshot(),(who,step)->{})
                    .withSelectorEntryClock(selectorEntries::incrementAndGet).withTicketedPlayer(level,42)) {
                assert session.selectorEntryOrder()==1;
                level.settleBetweenTicks();
                assert level.fullDemand().contains(TARGET)&&!level.fullDemand().contains(INDEPENDENT);
                var beside=new ChunkPos(TARGET.x()+1,TARGET.z());
                for(var at:List.of(TARGET,beside)){
                    assert level.startWork(at,true);
                    jobs.take().run();
                    assert !level.startWork(at,false)&&level.available(at);
                }
                view.track(new PlayerChunkView.View(TARGET,2),true);
                assert view.next(TARGET,false).getFirst().chunks().contains(TARGET);
                var delta=List.of(new PlayWorldPackets.BiomeData(TARGET,new byte[]{0}));
                assert view.biomeUpdate(delta).isPresent();
                view.readyAgain(beside);
                assert view.pending(beside)&&view.unacknowledged()==1;
                var tracking=new PreparedPeerTracking();
                var corpse=observer(42,motion::snapshot,session::entityInLevel,PlayJoinPackets.GameMode.SURVIVAL);
                var viewer=observer(43,()->new AuthoritativeMovement(collision,center(TARGET),facing).snapshot(),
                        ()->true,PlayJoinPackets.GameMode.SURVIVAL);
                var spectator=observer(44,()->new AuthoritativeMovement(collision,center(TARGET),facing).snapshot(),
                        ()->true,PlayJoinPackets.GameMode.SPECTATOR);
                var watchers=List.of(corpse,viewer,spectator);
                tracking.update(watchers,DEATH_VIEW);
                assert tracking.paired(43,42)&&tracking.paired(44,42);
                var vitals=new StockPlayVitals(null);
                try(var hold=level.holdSpawn(INDEPENDENT)) {
                    player.die();
                    vitals.status().setHealth(0,20);
                    vitals.died("minecraft:overworld",player.snapshot().position(),false);
                    for(int tick=1;tick<20;tick++){
                        assert !session.tickTicketedDeath(vitals.tickDeath(),()->{throw new AssertionError("early removal event");});
                        tracking.update(watchers,DEATH_VIEW);
                        assert tracking.paired(43,42)&&tracking.paired(44,42)&&session.entityInLevel();
                    }
                    level.settleBetweenTicks();
                    assert level.fullDemand().contains(TARGET)&&departed.isEmpty();
                    viewer.packets().clear();spectator.packets().clear();
                    assert session.tickTicketedDeath(vitals.tickDeath(),()->{
                        assert session.entityInLevel()&&tracking.paired(43,42)&&tracking.paired(44,42);
                        byte[] event=PlayJoinBootstrap.writeEntityEvent(new PlayJoinBootstrap.EntityEvent(42,(byte)60));
                        viewer.packets().add(event);spectator.packets().add(event);
                    });
                    assert !session.tickTicketedDeath(vitals.tickDeath(),()->{throw new AssertionError("duplicate removal event");});
                    tracking.update(watchers,DEATH_VIEW);
                    for(var witness:List.of(viewer,spectator)){
                        assert witness.packets().size()==2;
                        assert PlayJoinBootstrap.readEntityEvent(witness.packets().getFirst())
                                .equals(new PlayJoinBootstrap.EntityEvent(42,(byte)60));
                        assert PlayEntityPackets.read(witness.packets().getLast()).equals(new PlayEntityPackets.Remove(List.of(42)));
                        witness.packets().clear();
                    }
                    assert !tracking.paired(43,42)&&!tracking.paired(44,42);
                    level.settleBetweenTicks();
                    assert departed.equals(List.of(42));
                    assert !level.fullDemand().contains(TARGET)&&level.fullDemand().contains(INDEPENDENT);
                    assert view.layout().isEmpty()&&view.tracked().isEmpty()&&!view.pending(beside)&&!view.sent(TARGET);
                    assert view.biomeUpdate(delta).isEmpty()&&view.next(TARGET,false).isEmpty();
                    try{
                        session.arriveTicketed(level,motion.snapshot());
                        throw new AssertionError("dead player reacquired destination tickets");
                    }catch(IllegalStateException expected){assert expected.getMessage().contains("requires a live player");}
                    assert session.selectorEntryOrder()==1&&selectorEntries.get()==1;
                    // The other actual level owner uses the same entry clock.
                    try(var other=markerLevel(jobs,(byte)9)){
                        var secondMotion=new PlayMotionBinding(new AuthoritativeMovement(collision,center(INDEPENDENT),facing),
                                ()->AuthoritativeMovement.Rules.DEFAULT,()->true);
                        var secondSource=other.view();
                        var secondView=new PlayerChunkView(secondSource,PlayerChunkView.Rate.vanilla(),1024);
                        try(var second=new BoundedPlayTranscript.Session(secondMotion,secondView,secondSource,2,1,
                                secondMotion.snapshot(),(who,step)->{}).withSelectorEntryClock(selectorEntries::incrementAndGet)
                                .withTicketedPlayer(other,46)){
                            assert second.selectorEntryOrder()==2&&session.selectorEntryOrder()==1;
                        }
                    }
                    assert level.startWork(INDEPENDENT,true);
                    jobs.take().run();
                    assert !level.startWork(INDEPENDENT,false)&&level.available(INDEPENDENT);

                    try(var arrival=level.view()){
                        var next=view.rebuildCarryingFlow(arrival,1024);
                        assert next.unacknowledged()==1&&next.layout().isEmpty();
                        var teleport=motion.respawn(collision,center(INDEPENDENT),facing);
                        vitals.revive(false);
                        assert vitals.deathTime()==0;
                        assert teleport.id()>0&&motion.snapshot().awaitingTeleport();
                        session.arriveTicketed(level,motion.snapshot());
                        assert session.selectorEntryOrder()==3;
                        tracking.update(watchers,DEATH_VIEW);
                        assert !tracking.paired(43,42)&&!tracking.paired(44,42);
                        var spot=center(INDEPENDENT);
                        motion.receive(new PlayMovementPackets.TeleportAccepted(teleport.id(),spot.x(),spot.y(),spot.z(),0,0));
                        assert !motion.snapshot().awaitingTeleport();
                        tracking.update(watchers,DEATH_VIEW);
                        assert tracking.paired(43,42)&&tracking.paired(44,42);
                        for(var witness:List.of(viewer,spectator)){
                            assert witness.packets().size()==3;
                            assert PlayEntityPackets.read(witness.packets().get(1)) instanceof PlayEntityPackets.Spawn spawn
                                    &&spawn.entity()==42&&spawn.uuid().equals(corpse.tab().id());
                        }
                        next.track(new PlayerChunkView.View(INDEPENDENT,2),true);
                        assert next.pending(INDEPENDENT)&&!next.sent(INDEPENDENT)&&next.next(INDEPENDENT,false).isEmpty();
                        hold.close();
                        level.settleBetweenTicks();
                        assert !level.fullDemand().contains(TARGET)&&level.fullDemand().contains(INDEPENDENT);
                    }
                }
                player.die();
                vitals.status().setHealth(0,20);
                vitals.died("minecraft:overworld",player.snapshot().position(),false);
                for(int tick=0;tick<5;tick++)
                    assert !session.tickTicketedDeath(vitals.tickDeath(),()->{throw new AssertionError("early event after new life");});
                // Completing the respawn early uses removal, not event 60.
                session.retireTicketedDeathView();
                assert session.selectorEntryOrder()==3&&selectorEntries.get()==3;
                assert !session.tickTicketedDeath(vitals.tickDeath(),()->{throw new AssertionError("early respawn emitted event 60");});
            }
            level.settleBetweenTicks();
            assert departed.equals(List.of(42,42))&&!level.fullDemand().contains(INDEPENDENT);
        }
    }

    private record Observer(int id,PlayPlayerListPacket.Entry tab,Supplier<AuthoritativeMovement.Snapshot> motion,
                            BooleanSupplier inLevel,List<byte[]> packets) {}

    private static Observer observer(int id,Supplier<AuthoritativeMovement.Snapshot> motion,BooleanSupplier active,
                                     PlayJoinPackets.GameMode mode){
        var tab=new PlayPlayerListPacket.Entry(new UUID(0,id),"viewer"+id,List.of(),Optional.empty(),mode,
                true,0,Optional.empty(),0,true);
        return new Observer(id,tab,motion,active,new ArrayList<>());
    }

    private static final PreparedPeerTracking.PeerView<Observer> DEATH_VIEW=new PreparedPeerTracking.PeerView<>() {
        public OptionalInt listed(Observer peer){return OptionalInt.of(peer.id());}
        public Optional<PreparedWorldPlay.PeerState> state(Observer peer){
            var current=peer.motion().get();
            return current.awaitingTeleport()?Optional.empty():Optional.of(
                    new PreparedWorldPlay.PeerState(peer.id(),"minecraft:overworld",peer.tab(),current));
        }
        public boolean inLevel(Observer peer){return peer.inLevel().getAsBoolean();}
        public boolean sees(Observer peer,PreparedWorldPlay.PeerState target){return true;}
        public boolean send(Observer peer,List<byte[]> packets){peer.packets().addAll(packets);return true;}
    };

    private static Vec3 center(ChunkPos at){return new Vec3(at.x()*16+.5,64,at.z()*16+.5);}

    private static void acceptedPositionsChangeTheViewBeforeTheNextAction()throws Exception {
        var a=new ChunkPos(0,0);var b=new ChunkPos(1,0);var leaving=new ChunkPos(-3,0);
        var nearA=new PlayerChunkView.View(a,2);var nearB=new PlayerChunkView.View(b,2);
        var blocked=new AtomicBoolean();
        var collision=new AuthoritativeMovement.World() {
            public AuthoritativeMovement.Physics simulate(AuthoritativeMovement.Snapshot old,Vec3 delta,boolean ground){
                var at=old.position();
                return new AuthoritativeMovement.Physics(new Vec3(at.x()+delta.x(),at.y()+delta.y(),at.z()+delta.z()),
                        new Vec3(0,0,0),ground,false,false,true,null,false);
            }
            public boolean boxFree(AuthoritativeMovement.Snapshot state,Aabb box){return true;}
            public boolean collidesWithAnythingNew(AuthoritativeMovement.Snapshot state,Aabb box,Vec3 at){return blocked.get();}
            public boolean noBlocksAround(AuthoritativeMovement.Snapshot state){return false;}
        };
        var controller=new AuthoritativeMovement(collision,new Vec3(15.75,64,8),new AuthoritativeMovement.Angles(0,0));
        controller.markLoaded();
        var motion=new PlayMotionBinding(controller,()->AuthoritativeMovement.Rules.DEFAULT,()->true);
        var jobs=new QueuedWorkers();
        var storage=new TicketedStockChunks.Storage() {
            public Optional<FreshStockLighting.Full> load(ChunkPos pos){return Optional.of(body(pos,(byte)5));}
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos pos,FreshStockLighting.Generated data,AtomicBoolean permit){
                throw new AssertionError("movement must not generate columns");
            }
        };
        try(var level=new TicketedStockLevel(4,2,storage,pos->{throw new AssertionError("unexpected generation");},
                jobs,true,new SavedChunkTicks(NAMES,NAMES),()->0L)){
            var source=level.view();
            var view=new PlayerChunkView(source,PlayerChunkView.Rate.vanilla(),1024);
            try(var session=new BoundedPlayTranscript.Session(motion,view,source,2,1,motion.snapshot(),(who,step)->{})
                    .withTicketedPlayer(level,45)){
                level.settleBetweenTicks();
                for(var at:List.of(a,leaving)){
                    assert level.startWork(at,true);
                    jobs.take().run();
                    assert !level.startWork(at,false)&&level.available(at);
                }
                var held=level.fullDemand();
                view.track(nearA,true);
                source.takeStockReady(view);
                assert view.next(a,false).getFirst().chunks().equals(List.of(a,leaving));
                assert view.sent(a)&&view.sent(leaving);
                var action=List.of(new PlayWorldPackets.BiomeData(a,new byte[]{5}),
                        new PlayWorldPackets.BiomeData(leaving,new byte[]{6}));
                assert PlayWorldPackets.readBiomes(view.biomeUpdate(action).orElseThrow()).equals(action);

                // Several complete client input frames can arrive in the same server turn.
                motion.beginOwnerTick();
                var outward=acceptPosition(session,motion,new PlayMovementPackets.Position(16.25,64,8,1));
                assert view.layout().orElseThrow().equals(nearB)&&!view.sent(leaving)&&view.sent(a);
                assert PlayWorldPackets.readChunkCenter(outward.getFirst()).equals(new PlayWorldPackets.ChunkCenter(1,0));
                var forgotten=new ArrayList<ChunkPos>();
                for(var raw:outward.subList(1,outward.size()))forgotten.add(PlayWorldPackets.readForgetChunk(raw));
                assert forgotten.equals(nearA.chunks().stream().filter(at->!nearB.sees(at)).toList());
                assert level.fullDemand().equals(held); // no distance settlement occurred

                byte[] middle=view.biomeUpdate(action).orElseThrow();
                assert PlayWorldPackets.readBiomes(middle).equals(List.of(action.getFirst()));
                assert acceptPosition(session,motion,new PlayMovementPackets.TickEnd()).isEmpty();
                assert acceptPosition(session,motion,new PlayMovementPackets.Position(16.50,64,8,1)).isEmpty();
                assert acceptPosition(session,motion,new PlayMovementPackets.TickEnd()).isEmpty();
                var home=acceptPosition(session,motion,new PlayMovementPackets.PositionRotation(15.75,64,8,0,0,1));
                var timeline=new ArrayList<>(outward);timeline.add(middle);timeline.addAll(home);
                assert PlayWorldPackets.readChunkCenter(timeline.get(outward.size()+1)).equals(new PlayWorldPackets.ChunkCenter(0,0));
                assert view.layout().orElseThrow().equals(nearA)&&view.pending(leaving)&&!view.sent(leaving);
                assert level.fullDemand().equals(held);

                acceptPosition(session,motion,new PlayMovementPackets.TickEnd());
                blocked.set(true);
                var packet=new PlayMovementPackets.Position(16.25,64,8,1);
                var rejected=motion.receive(packet);
                assert rejected.result().outcome()==AuthoritativeMovement.Outcome.BLOCKED&&rejected.correctionPacket()!=null;
                assert session.trackAcceptedStockMovement(packet,rejected).isEmpty()
                        &&view.layout().orElseThrow().equals(nearA)&&level.fullDemand().equals(held);
            }
        }
    }

    private static List<byte[]> acceptPosition(BoundedPlayTranscript.Session session,PlayMotionBinding motion,
                                                PlayMovementPackets.Inbound authored)throws IOException {
        var packet=PlayMovementPackets.read(PlayMovementPackets.write(authored));
        var reply=motion.receive(packet);
        assert reply.disconnectKey()==null;
        if(packet instanceof PlayMovementPackets.Movement)assert reply.result().outcome()==AuthoritativeMovement.Outcome.ACCEPTED;
        return session.trackAcceptedStockMovement(packet,reply);
    }

    private static void sameTransportCarriesOnlyRealmBatchFlow()throws Exception {
        var jobs=new QueuedWorkers();
        var collision=new AuthoritativeMovement.World() {
            public AuthoritativeMovement.Physics simulate(AuthoritativeMovement.Snapshot old,Vec3 delta,boolean ground){
                assert delta.x()==0&&delta.y()==0&&delta.z()==0;
                return old.physics();
            }
            public boolean boxFree(AuthoritativeMovement.Snapshot state,Aabb box){return true;}
            public boolean collidesWithAnythingNew(AuthoritativeMovement.Snapshot state,Aabb box,Vec3 at){return false;}
            public boolean noBlocksAround(AuthoritativeMovement.Snapshot state){return false;}
        };
        var origin=center(TARGET);
        var angle=new AuthoritativeMovement.Angles(0,0);
        var controller=new AuthoritativeMovement(collision,origin,angle);
        controller.markLoaded();
        var motion=new PlayMotionBinding(controller,()->AuthoritativeMovement.Rules.DEFAULT,()->true);
        try(var from=markerLevel(jobs,(byte)11);var to=markerLevel(jobs,(byte)22);
            var offside=from.holdSpawn(TARGET);var landing=to.holdSpawn(TARGET)){
            var oldSource=from.view();
            var oldView=new PlayerChunkView(oldSource,PlayerChunkView.Rate.vanilla(),1024);
            var selectorEntries=new java.util.concurrent.atomic.AtomicLong();
            try(var session=new BoundedPlayTranscript.Session(motion,oldView,oldSource,2,1,motion.snapshot(),(who,step)->{})
                    .withSelectorEntryClock(selectorEntries::incrementAndGet).withTicketedPlayer(from,45)){
                assert session.selectorEntryOrder()==1;
                for(var level:List.of(from,to)){
                    level.settleBetweenTicks();
                    assert level.startWork(TARGET,true);
                    jobs.take().run();
                    assert !level.startWork(TARGET,false)&&level.available(TARGET);
                }
                oldView.track(new PlayerChunkView.View(TARGET,2),true);
                oldSource.takeStockReady(oldView);
                assert marker(oldView.next(TARGET,false))==11;
                oldView.batchReceived(5.5f); // first receipt opens the ten-batch connection window
                for(int i=0;i<2;i++){
                    oldView.readyAgain(TARGET);
                    assert marker(oldView.next(TARGET,false))==11;
                }
                assert oldView.sent(TARGET)&&oldView.unacknowledged()==2;
                var oldOnly=new ChunkPos(TARGET.x()+1,TARGET.z());
                oldView.readyAgain(oldOnly);

                int warp=motion.changeRealm(collision,origin,angle).id();
                var destination=to.view();
                var carried=session.carryTicketedView(to,destination,motion.snapshot(),2,1,1024);
                assert session.selectorEntryOrder()==2;
                session.beginRealmWait(warp,true);
                assert carried.unacknowledged()==2&&carried.desiredPerTick()==5.5f;
                assert !session.openChunkView()&&carried.pending(TARGET)&&!carried.sent(TARGET)&&!carried.pending(oldOnly);
                assert carried.biomeUpdate(List.of(new PlayWorldPackets.BiomeData(TARGET,new byte[]{11}))).isEmpty();
                assert waiting(session,PlayWorldPackets.writeBatchAcknowledged(7),false)==null;
                var bad=PlayMovementPackets.write(new PlayMovementPackets.Position(origin.x()+1,origin.y(),origin.z(),1));
                assert waiting(session,bad,true)==null&&motion.snapshot().position().equals(origin);
                assert waiting(session,acknowledge(warp+1,origin),true)==null&&!session.openChunkView();
                oldView.batchReceived(63);
                assert carried.unacknowledged()==2&&carried.desiredPerTick()==5.5f&&motion.snapshot().awaitingTeleport();

                var accepted=waiting(session,acknowledge(warp,origin),true);
                assert accepted!=null&&!accepted.snapshot().awaitingTeleport();
                session.finishRealmWait(accepted.snapshot());
                assert session.selectorEntryOrder()==2;
                assert session.openChunkView();
                destination.takeStockReady(carried);
                assert marker(carried.next(TARGET,false))==22; // inherited window admits more than a single outstanding batch
                assert carried.unacknowledged()==3&&carried.sent(TARGET)&&!carried.sent(oldOnly);

                int back=motion.changeRealm(collision,origin,angle).id();
                var returning=from.view();
                var next=session.carryTicketedView(from,returning,motion.snapshot(),2,1,1024);
                assert session.selectorEntryOrder()==3;
                session.beginRealmWait(back,true);
                assert next.unacknowledged()==3&&!session.openChunkView()&&!next.sent(TARGET);
                assert waiting(session,PlayWorldPackets.writeBatchAcknowledged(6.5f),true)==null;
                assert next.unacknowledged()==2&&next.desiredPerTick()==6.5f;
                assert !session.openChunkView()&&motion.snapshot().awaitingTeleport()&&motion.snapshot().position().equals(origin);
                assert waiting(session,bad,true)==null&&!session.openChunkView();
                assert waiting(session,acknowledge(warp,origin),true)==null&&!session.openChunkView();
                var returned=waiting(session,acknowledge(back,origin),true);
                assert returned!=null;
                session.finishRealmWait(returned.snapshot());
                assert session.selectorEntryOrder()==3&&selectorEntries.get()==3;
                assert session.openChunkView();
                returning.takeStockReady(next);
                assert marker(next.next(TARGET,false))==11;
            }
        }

        var separateSource=new SavedChunkViewSource(at->Optional.empty(),1);
        var separate=new PlayerChunkView(separateSource,PlayerChunkView.Rate.vanilla(),1024);
        var separateMotion=new PlayMotionBinding(new AuthoritativeMovement(collision,origin,angle),
                ()->AuthoritativeMovement.Rules.DEFAULT,()->true);
        try(var unrelated=new BoundedPlayTranscript.Session(separateMotion,separate,separateSource,2,1,
                separateMotion.snapshot(),(who,step)->{})){
            unrelated.beginRealmWait(55,false);
            assert waiting(unrelated,PlayWorldPackets.writeBatchAcknowledged(27),true)==null;
            assert separate.desiredPerTick()==9&&!unrelated.openChunkView();
        }
    }

    private static TicketedStockLevel markerLevel(QueuedWorkers jobs,byte marker){
        var storage=new TicketedStockChunks.Storage() {
            public Optional<FreshStockLighting.Full> load(ChunkPos at){return Optional.of(body(at,marker));}
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos at,FreshStockLighting.Generated data,AtomicBoolean permit){
                throw new AssertionError("realm flow must not generate columns");
            }
        };
        return new TicketedStockLevel(2,2,storage,at->{throw new AssertionError("unexpected generation");},
                jobs,true,new SavedChunkTicks(NAMES,NAMES),()->0L);
    }

    private static int marker(List<PlayerChunkView.Batch> batches)throws IOException{
        assert batches.size()==1&&batches.getFirst().chunks().equals(List.of(TARGET));
        return ChunkPacket.decode(batches.getFirst().packets().get(1)).sections()[0];
    }

    private static PlayMotionBinding.Reply waiting(BoundedPlayTranscript.Session session,byte[] body,boolean transportActive)
            throws IOException{
        return session.receiveWhileAwaitingRealm(new PacketReader(body).varInt(),body,transportActive);
    }

    private static byte[] acknowledge(int warp,Vec3 origin){
        return PlayMovementPackets.write(new PlayMovementPackets.TeleportAccepted(warp,origin.x(),origin.y(),origin.z(),0,0));
    }

    private static void invalidBodyNeverBecomesFull()throws Exception {
        var graph=new ChunkDistanceManager();
        var jobs=new QueuedWorkers();
        try(var chunks=chunks(graph,jobs,ignored->Optional.of(body(INDEPENDENT,(byte)3)))) {
            wanted(graph,TARGET);
            assert chunks.advance(TARGET,true);
            jobs.take().run();
            try{
                chunks.advance(TARGET,false);
                throw new AssertionError("mismatched body accepted");
            }catch(IOException expected){
                assert expected.getMessage().equals("loaded chunk position differs from its ticket");
            }
            assert chunks.ready(TARGET).isEmpty()&&chunks.full(TARGET).isEmpty()&&chunks.editable(TARGET).isEmpty();
            assert chunks.readyForTicketExpiry(TARGET);
        }
    }

    private static void shutdownAbandonsNewWorkButKeepsInstalledBodies()throws Exception {
        var graph=new ChunkDistanceManager();
        var jobs=new QueuedWorkers();
        var reads=new ArrayList<ChunkPos>();
        try(var frontier=chunks(graph,jobs,at->{reads.add(at);return Optional.of(body(at,(byte)0));})) {
            wanted(graph,TARGET);
            wanted(graph,INDEPENDENT);
            assert frontier.advance(TARGET,true);
            jobs.take().run();
            assert !frontier.advance(TARGET,false)&&frontier.ready(TARGET).isPresent();
            frontier.pin(TARGET);
            assert frontier.advance(INDEPENDENT,true);
            frontier.stopLaunching();
            jobs.take().run();
            assert !frontier.advance(INDEPENDENT,true)&&frontier.ready(INDEPENDENT).isEmpty();
            assert reads.equals(List.of(TARGET)):reads;
            assert frontier.full(TARGET).isPresent();
            frontier.unpin(TARGET);
        }
    }

    private static void shutdownDrainsLaterStoresAfterAnError()throws Exception {
        var order=new ArrayList<String>();
        var chunksFailure=new IOException("chunks");
        var residentsFailure=new IllegalStateException("residents");
        try{
            TicketedStockWorld.drainStores(()->{order.add("chunks");throw chunksFailure;},
                    ()->{order.add("residents");throw residentsFailure;},()->order.add("detach"));
            throw new AssertionError("lost shutdown error");
        }catch(IOException failure){
            assert failure==chunksFailure&&List.of(failure.getSuppressed()).equals(List.of(residentsFailure));
        }
        assert order.equals(List.of("chunks","residents","detach")):order;
    }

    private static FreshStockLighting.Full body(ChunkPos at,byte marker) {
        return new FreshStockLighting.Full(new ChunkPacket(at,List.of(),new byte[]{marker},List.of(),LIGHT),EMPTY);
    }

    private static void wanted(ChunkDistanceManager graph,ChunkPos pos){
        graph.addTicket(pos.pack(),new Ticket(Type.PREGEN,33));
        settle(graph);
    }

    private static void settle(ChunkDistanceManager graph){while(graph.update()){} }

    @FunctionalInterface private interface Read { Optional<FreshStockLighting.Full> load(ChunkPos at)throws IOException; }

    private static TicketedStockChunks chunks(ChunkDistanceManager graph,QueuedWorkers jobs,Read read) {
        var storage=new TicketedStockChunks.Storage() {
            public Optional<FreshStockLighting.Full> load(ChunkPos pos)throws IOException{return read.load(pos);}
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos pos,FreshStockLighting.Generated data,AtomicBoolean permit){
                throw new AssertionError("withdrawal proof must not publish");
            }
        };
        return new TicketedStockChunks(graph,storage,at->{throw new AssertionError("withdrawal proof must not generate");},
                jobs,true,new SavedChunkTicks(NAMES,NAMES),()->0L);
    }

    private static final class QueuedWorkers extends AbstractExecutorService {
        private final ArrayDeque<Runnable> jobs=new ArrayDeque<>();
        Runnable take(){return jobs.removeFirst();}
        public void execute(Runnable job){jobs.addLast(job);}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long time,TimeUnit unit){return false;}
    }
}
