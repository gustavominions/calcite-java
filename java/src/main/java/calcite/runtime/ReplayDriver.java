package calcite.runtime;

import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.SavedWorldStart;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

/** Drives a detached world from recorded owner events. No listener or login verifier is created. */
public final class ReplayDriver {
    private ReplayDriver() {}

    /** Supplies the same world and presentation configuration used by the recorder. */
    public interface Environment extends AutoCloseable {
        PreparedCohortService.TicketedWorld openWorld(SavedWorldStart save)throws IOException;
        PreparedWorldPlay.JoinPackets presentation(PinnedVanillaRegistrySnapshot registries,
                PreparedCohortService.TicketedWorld world)throws IOException;
        default List<byte[]> scoreboardJoinState()throws IOException{return List.of();}
        /** Install the same gameplay callbacks used by the recording owner. */
        default void configure(PreparedWorldPlay peer)throws IOException {}
        default int operatorLevel(java.util.UUID player){return 0;}
        default void beforeWorld(long tick,List<PreparedWorldPlay> peers)throws IOException {}
        default void afterPeers(long tick,List<PreparedWorldPlay> peers)throws IOException {}
        default void afterTracking(long tick,List<PreparedWorldPlay> peers)throws IOException {}
        default java.util.Optional<LiveBlockPublications> publications(){return java.util.Optional.empty();}
        default java.util.Optional<TickRate> rate(){return java.util.Optional.empty();}
        @Override default void close()throws IOException {}
    }
    @FunctionalInterface public interface Factory {
        Environment open(Path privateWorld,ReplayInputTape tape)throws IOException;
    }
    public record Report(long ticks,long compared,long differences,java.util.Optional<ReplayInputTape.Difference> first) {}
    public static int activePlayers(List<PreparedWorldPlay> peers){
        int count=0;for(var peer:peers)if(peer.peerState().isPresent())count++;return count;
    }

    /** The destination must be new. The original snapshot is never opened for writes. */
    public static Report run(Path recording,Path privateWorld,PinnedVanillaRegistrySnapshot base,Factory factory)
            throws IOException {
        return run(recording,privateWorld,base,factory,false,false);
    }
    /** Explicit private fixture only; the public replay entry still rejects diagnostic tapes. */
    static Report runStockAudit(Path recording,Path privateWorld,PinnedVanillaRegistrySnapshot base,Factory factory)throws IOException{
        return run(recording,privateWorld,base,factory,true,false);
    }
    /** Distinct explicit private locate capture/replay fixture. */
    static Report runStockLocateAudit(Path recording,Path privateWorld,PinnedVanillaRegistrySnapshot base,Factory factory)throws IOException{
        return run(recording,privateWorld,base,factory,true,true);
    }
    private static Report run(Path recording,Path privateWorld,PinnedVanillaRegistrySnapshot base,Factory factory,boolean audit,boolean locateAudit)throws IOException{
        try(var tape=openWholeOwnerReplay(recording,privateWorld,audit,locateAudit);
            var save=SavedWorldStart.openWithPlayerPoseContinuity(privateWorld);
            var env=factory.open(privateWorld,tape)) {
            save.enableTicketedBootstrap();
            var registries=save.registry(base);
            var world=env.openWorld(save);
            boolean[] worldClosed={false};
            try(var closeWorld=(AutoCloseWorld)()->{if(!worldClosed[0]){worldClosed[0]=true;world.close();}};
                var storage=java.util.concurrent.Executors.newSingleThreadExecutor();
                var privateLocate=locateAudit?StockLocateTcpAudit.open(save,world,tape):null) {
                var peers=new TreeMap<Long,PreparedWorldPlay>();
                env.publications().ifPresent(publications->publications.bindFrameLoadSounds(sound->{
                    for(var peer:peers.values())if(peer.seesEffect(sound.dimension(),sound.effect(),sound.radius()))
                        peer.sendPeer(List.of(sound.body()));
                }));
                var ids=new StockEntityIds();
                world.bindEntityIds(ids);
                var packets=env.presentation(registries,world);
                var tracking=new PreparedPeerTracking();
                var locator=new StockLocator();
                var plates=new LivePressurePlates();
                long[] ticks={0};
                long[] freeze={env.rate().map(TickRate::freezeRevision).orElse(0L)};
                try {
                    tape.replayTicks((now,input)->{
                        long tick=++ticks[0];
                        var before=List.copyOf(peers.values());
                        world.handedMillis(now);
                        env.beforeWorld(tick,before);
                        PreparedCohortService.runWorldPhase(world,tick,age->{
                            for(var peer:before)if(peer.peerState().isPresent())peer.sendPeer(age);
                        });
                        publishWeather(world.drainWeatherUpdates(),before);
                        var live=new ArrayList<PreparedWorldPlay>();
                        long last=Long.MIN_VALUE;
                        while(true){
                            Long existing=peers.higherKey(last);
                            var next=input.peekPlayEvent().orElse(null);
                            Long joining=next!=null&&next.tag()==ReplayInputTape.JAVA_PLAY_ADMISSION
                                    &&next.connection()>last?next.connection():null;
                            Long key;
                            if(existing==null)key=joining;
                            else if(joining==null)key=existing;
                            else key=Math.min(existing,joining);
                            if(key==null)break;
                            if(joining!=null&&joining.equals(key)){
                                if(peers.containsKey(key))throw new IOException("duplicate recorded connection "+key);
                                var event=input.nextPlayEvent().orElseThrow();
                                Result admission=event.admission().orElseThrow();
                                var peer=PreparedWorldPlay.prepare(save,admission,input::randomLong,
                                        ids,packets);
                                try {
                                    peer.withTicketedWorld(world,registries);
                                    peer.withScoreboardJoin(env::scoreboardJoinState);
                                    peer.withCohortHat(body->peers.values().forEach(viewer->tracking.sendHat(peer.peerId(),viewer,body)));
                                    peer.withCohortCollision(box->{
                                        var actor=peer.peerState().orElse(null);
                                        if(actor==null)return false;
                                        for(var other:peers.values())if(other!=peer){
                                            var state=other.peerState().orElse(null);
                                            if(state!=null&&state.dimension().equals(actor.dimension())
                                                    &&state.motion().box().intersects(box))return false;
                                        }
                                        return true;
                                    });
                                    if(audit&&input.recordedTransient()){
                                        // Same stock owner recipient order and tracking gate as live.
                                        peer.withCohortTrackingOutput((source,body,transientPacket)->{
                                            for(var viewer:peers.values())if(viewer!=peer&&
                                                    tracking.paired(viewer.listedEntity().orElse(-1),source.entity())&&viewer.seesPeer(source)){
                                                if(transientPacket)viewer.sendTransientPeer(body);
                                                else viewer.sendPeer(List.of(body));
                                            }
                                        });
                                        peer.withCohortSound((source,body)->{
                                            for(var viewer:peers.values())if(viewer!=peer){
                                                var listener=viewer.peerState().orElse(null);
                                                if(listener==null||!source.dimension().equals(listener.dimension()))continue;
                                                var at=source.motion().position();var ear=listener.motion().position();
                                                double dx=at.x()-ear.x(),dy=at.y()-ear.y(),dz=at.z()-ear.z();
                                                if(dx*dx+dy*dy+dz*dz<16*16)viewer.sendTransientPeer(body);
                                            }
                                        });
                                    }
                                    peer.withCohortCommandTree((player,stock)->{
                                        int permission=env.operatorLevel(player.id());
                                        return calcite.command.StockCommandTree.withTickControls(
                                                calcite.command.StockCommandTree.withDialogs(stock,permission),permission);
                                    });
                                    env.configure(peer);
                                    if(privateLocate!=null)privateLocate.bindReplay(peer,env::operatorLevel);
                                    peer.startRecordedReplay(input,key);
                                    peers.put(key,peer);
                                } catch(IOException|RuntimeException failure){peer.close();throw failure;}
                            }
                            var peer=peers.get(key);
                            while((next=input.peekPlayEvent().orElse(null))!=null&&next.connection()==key
                                    &&next.tag()!=ReplayInputTape.JAVA_PLAY_PACKET){
                                var event=input.nextPlayEvent().orElseThrow();
                                if(event.tag()==ReplayInputTape.JAVA_PLAY_FINAL_OPTIONS)
                                    peer.recordedFinalOptions(event.admission().orElseThrow());
                                else if(event.tag()==ReplayInputTape.JAVA_PLAY_LEAVE){
                                    release(peer,storage);peers.remove(key);peer=null;break;
                                } else throw new IOException("unexpected recorded lifecycle event "+event.tag());
                            }
                            if(peer!=null){
                                peer.recordedTick(now);
                                live.add(peer);
                            }
                            last=key;
                        }
                        if(privateLocate!=null)privateLocate.afterPeers();
                        PreparedCohortService.finishSleeping(live,save,world);
                        if(env.publications().isPresent()){
                            var changes=env.publications().orElseThrow().drain();
                            for(var peer:live){
                                var bodies=LiveBlockPublications.packetsFor(changes,peer.peerEntityId(),peer::seesChunk,peer::seesEffect);
                                if(!bodies.isEmpty())peer.sendPeer(bodies);
                            }
                        }
                        var clocks=world.drainClockUpdates(registries);
                        for(var peer:live)peer.peerState().ifPresent(state->{
                            var body=clocks.get(state.dimension());if(body!=null)peer.sendPeer(List.of(body));
                        });
                        publishWeather(world.drainBorderUpdates(),live);
                        var difficulty=world.drainDifficultyUpdate();
                        if(difficulty.isPresent())for(var peer:live)peer.sendPeer(List.of(difficulty.orElseThrow()));
                        if(env.rate().isPresent()){
                            var rate=env.rate().orElseThrow();
                            if(freeze[0]!=rate.freezeRevision()){
                                freeze[0]=rate.freezeRevision();var state=rate.snapshot();
                                var body=calcite.wire.PlayLevelInfoPackets.writeTickingState(
                                        new calcite.wire.PlayLevelInfoPackets.TickingState(state.rate(),state.frozen()));
                                for(var peer:live)peer.sendPeer(List.of(body));
                            }
                        }
                        env.afterPeers(tick,List.copyOf(live));
                        tracking.update(live);
                        if(audit){
                            boolean enabled;
                            try{enabled=world.gameRule("locator_bar")!=0;}
                            catch(UnsupportedOperationException unavailable){enabled=false;}
                            locator.update(live,enabled);
                        }
                        var players=new ArrayList<PreparedCohortService.Player>();
                        for(var peer:live)peer.peerState().ifPresent(p->players.add(new PreparedCohortService.Player(
                                p.tab().id(),p.tab().name(),p.entity(),p.dimension(),p.motion(),p.level(),
                                p.food(),p.saturation(),p.selectedSlot(),p.health())));
                        plates.update(world,players);
                        env.afterTracking(tick,List.copyOf(live));
                        PreparedCohortService.finishChunkBarrier(()->tracking.tickPlayerList(live),live,
                                peer->true,PreparedWorldPlay::sendChunksAtBarrier);
                        if(input.hasNextTick()&&env.rate().isPresent()
                                &&world.completedTick(env.rate().orElseThrow().autosaveInterval(true))){
                            for(var peer:live){
                                var snapshot=peer.checkpointSnapshot();
                                if(snapshot.isPresent()){
                                    var data=snapshot.orElseThrow();
                                    try{storage.submit(()->{peer.writeCheckpoint(data);return null;}).get();}
                                    catch(InterruptedException interrupted){
                                        Thread.currentThread().interrupt();throw new IOException("replay checkpoint interrupted",interrupted);
                                    }catch(java.util.concurrent.ExecutionException failure){
                                        throw new IOException("replay checkpoint failed",failure.getCause());
                                    }
                                }
                            }
                        }
                    },audit?terminal->{
                        if(privateLocate!=null)privateLocate.close();
                        drainAuditPeers(terminal,peers,storage);
                        closeWorld.close();
                    }:null);
                    for(var peer:peers.values())release(peer,storage);
                } finally {
                    for(var peer:peers.values())peer.close();
                }
                return new Report(tape.ticks(),tape.compared(),tape.differences(),tape.firstDifference());
            }
        }
    }

    @FunctionalInterface private interface AutoCloseWorld extends AutoCloseable{@Override void close()throws IOException;}
    private record TerminalPeer(long connection,PreparedWorldPlay owner,PreparedCohortService.Player player){}
    private static void drainAuditPeers(StockShutdownReceipt terminal,TreeMap<Long,PreparedWorldPlay> peers,
                                        java.util.concurrent.ExecutorService storage)throws IOException{
        var joined=new ArrayList<TerminalPeer>();
        for(var entry:peers.entrySet())entry.getValue().shutdownPlayer().ifPresent(p->
                joined.add(new TerminalPeer(entry.getKey(),entry.getValue(),p)));
        joined.sort(java.util.Comparator.comparingInt(p->p.player().entity()));
        var roster=joined.stream().map(p->new StockShutdownReceipt.Peer(p.connection(),p.player().id(),p.player().entity())).toList();
        if(!terminal.peers().equals(roster))throw new IOException("recorded stock shutdown roster differs");
        var preceding=new ArrayList<byte[]>();
        for(var peer:joined){
            peer.owner().closeForServerStop(preceding);
            preceding.add(PreparedCohortService.leftMessage(PreparedCohortService.plainDisplayName(peer.player())));
        }
        for(var peer:peers.values())release(peer,storage);
        peers.clear();
    }

    private static ReplayInputTape openWholeOwnerReplay(Path recording,Path privateWorld,boolean audit,boolean locateAudit)throws IOException{
        var tape=ReplayInputTape.replay(recording);
        try{
            if(tape.recordedParallelRegions())throw new IOException("parallel-regions replay requires the regional world executor");
            if(tape.stockViewAudit()){
                if(!audit)throw new IOException("stock view audit requires authoritative chunk readiness replay");
                tape.enableStockAuditReplay();
            }else if(audit)throw new IOException("private fixture requires stock audit input");
            if(tape.recordedManagedPasses()&&!(locateAudit&&tape.recordedManagedMapPasses()))throw new IOException("managed pass replay requires the exact live pass owner");
            if(tape.recordedLocateAnswers()&&!locateAudit)throw new IOException("locate replay requires the live search and ordered chunk-read owner");
            if(locateAudit){
                if(!audit||!tape.recordedLocateAnswers())throw new IOException("private locate fixture requires recorded tag80");
                tape.enableStockLocateAudit();
            }
            ReplayWorldSnapshot.materialize(ReplayWorldSnapshot.beside(recording),privateWorld);
            return tape;
        }catch(IOException|RuntimeException|Error failure){tape.close();throw failure;}
    }

    private static void publishWeather(java.util.Map<String,List<byte[]>> updates,List<PreparedWorldPlay> peers){
        for(var peer:peers)peer.peerState().ifPresent(state->{
            var bodies=updates.get(state.dimension());if(bodies!=null)peer.sendPeer(bodies);
        });
    }
    private static void release(PreparedWorldPlay peer,java.util.concurrent.ExecutorService storage)throws IOException{
        peer.close();
        try{storage.submit(()->peer.flushVerifiedPose()).get();}
        catch(InterruptedException interrupted){
            Thread.currentThread().interrupt();throw new IOException("replay player save interrupted",interrupted);
        }catch(java.util.concurrent.ExecutionException failure){
            throw new IOException("replay player save failed",failure.getCause());
        }
    }
}
