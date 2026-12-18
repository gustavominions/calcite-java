package calcite.world;

import calcite.game.AuthoritativeMovement;
import calcite.game.PlayMotionBinding;
import calcite.game.Vec3;
import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.LoginConfigurationSession.Result;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static calcite.wire.MinecraftProtocol.State.PLAY;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;

public final class SavedRealmTransferTest {
    static final LoginPackets.Profile PROFILE=new LoginPackets.Profile(new UUID(501,1),"LoadedPlayer",List.of());
    static final UUID CLAIMED=new UUID(501,199), SERVER=new UUID(765,321);
    static final String FROM="fixture:deep", TO="minecraft:overworld";
    private static final BlockPos SOURCE_FEET=new BlockPos(-1,64,-1), TARGET_FEET=new BlockPos(8,64,8), WALL=new BlockPos(9,64,8);
    static final Vec3 SOURCE=new Vec3(-.5,64,-.5), TARGET=new Vec3(8.5,64,8.5), MOVED=new Vec3(8.5,64,8.65);
    private static final int ENTITY=555;
    static final AuthoritativeMovement.Angles LOOK=new AuthoritativeMovement.Angles(32,10);
    private static final List<String> TRANSFER_ORDER=List.of("respawn","change_difficulty","entity_event","commands","player_position",
            "set_chunk_cache_center","player_abilities","initialize_border","set_time","set_default_spawn_position",
            "game_event","game_event","game_event","game_event","ticking_state","ticking_step","container_set_content","set_held_slot","post_effects");

    record Ready(SavedWorldStart.Prepared spawn,SavedWorldStart.Landing source,SavedWorldStart.Landing target){}
    record Subject(LoginPackets.Profile profile,int entity,String from,String to,BlockPos sourceFeet,BlockPos targetFeet,
                   AuthoritativeMovement.Angles arrival,boolean weathered){
        Vec3 origin(){return new Vec3(sourceFeet.x()+.5,sourceFeet.y(),sourceFeet.z()+.5);}
        Vec3 destination(){return new Vec3(targetFeet.x()+.5,targetFeet.y(),targetFeet.z()+.5);}
    }
    record GraphTrace(int sourceMembers,int targetMembers,int sourceHolders,int targetHolders,
                      SavedDistanceOwner.Levels source,SavedDistanceOwner.Levels target){}
    static final class DistanceProbe{
        final AtomicReference<GraphTrace> pending=new AtomicReference<>(),after=new AtomicReference<>();
    }
    static final class Owner implements ConfigSpawnBridge.Host,BoundedPlayTranscript.Host {
        final SavedWorldStart world;
        final PinnedVanillaRegistrySnapshot registry;
        final Subject who;
        final Vec3 origin;
        final boolean capturePose;
        final DistanceProbe distanceProbe;
        SavedDistanceOwner sourceDistance,targetDistance;
        final AtomicReference<SavedWorldStart.Landing> foreign=new AtomicReference<>();
        final AtomicReference<SavedWorldStart.PlayerPoseWrite> poseWrite=new AtomicReference<>();
        final AtomicBoolean probeStale=new AtomicBoolean(), staleRejected=new AtomicBoolean();
        private PlaySavedRealmTransfer.Anchor firstRealm;
        final AtomicReference<Ready> ready=new AtomicReference<>();
        final AtomicReference<AuthoritativeMovement.Snapshot> latest=new AtomicReference<>();
        final AtomicReference<AuthoritativeMovement.Outcome> latestMove=new AtomicReference<>();
        final AtomicReference<BoundedPlayTranscript.CloseInfo> ended=new AtomicReference<>();
        final AtomicBoolean signal=new AtomicBoolean(), moved=new AtomicBoolean();
        final AtomicInteger allocations=new AtomicInteger(),opens=new AtomicInteger();
        private Thread owner;
        private AuthoritativeMovement player;
        private PlayerPlacement.Join joined;
        private PlayJoinPackets.Prefix prefix;
        private PlayDimensionTransition.View level;
        volatile PlayPreChunkJoin tail;

        Owner(SavedWorldStart world,PinnedVanillaRegistrySnapshot registry){
            this(world,registry,new Subject(PROFILE,ENTITY,FROM,TO,SOURCE_FEET,TARGET_FEET,LOOK,true));
        }
        Owner(SavedWorldStart world,PinnedVanillaRegistrySnapshot registry,Subject who){
            this(world,registry,who,who.origin(),false);
        }
        Owner(SavedWorldStart world,PinnedVanillaRegistrySnapshot registry,Subject who,Vec3 origin,boolean capturePose){
            this(world,registry,who,origin,capturePose,null);
        }
        Owner(SavedWorldStart world,PinnedVanillaRegistrySnapshot registry,Subject who,Vec3 origin,boolean capturePose,DistanceProbe distanceProbe){
            this.world=world;this.registry=registry;this.who=who;this.origin=origin;this.capturePose=capturePose;this.distanceProbe=distanceProbe;
        }
        private void check(){
            if(owner==null)owner=Thread.currentThread();
            equal(Thread.currentThread(),owner);
        }
        public PlayerPlacement begin(Result r)throws IOException{check();equal(r.profile(),who.profile());return ready.get().spawn().begin(r,()->17);}
        public void recheckAdmission(Result r){check();equal(r.profile(),who.profile());}
        public int nextEntityId(){check();equal(allocations.incrementAndGet(),1);return who.entity();}
        public PlayJoinBootstrap.Bootstrap bootstrap(Result r,PlayerPlacement.Join p)throws IOException{
            check();equal(p.dimension(),who.from());equal(p.player(),who.profile().id());joined=p;
            var position=new Vec3(p.position().x(),p.position().y(),p.position().z());equal(position,origin);
            var facing=new AuthoritativeMovement.Angles(p.rotation().yaw(),p.rotation().pitch());
            player=new AuthoritativeMovement(ready.get().source().collision(),position,facing);
            player.profile(new AuthoritativeMovement.Profile(AuthoritativeMovement.Mode.CREATIVE,
                    new AuthoritativeMovement.Abilities(p.abilities().flying(),p.abilities().mayFly(),p.abilities().flyingSpeed()),
                    AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER));
            var warp=player.teleport(position,facing);
            prefix=ready.get().spawn().prefix(registry,r,p,20,2,2,false);
            var me=new PlayPlayerListPacket.Entry(who.profile().id(),who.profile().name(),who.profile().properties(),Optional.empty(),p.mode(),
                    true,0,Optional.empty(),0,true);
            var command=new CommandTreePacket.Tree(List.of(new CommandTreePacket.Node(new CommandTreePacket.Root(),false,false,List.of(),OptionalInt.empty())),0);
            var inv=new PlayLevelInfoPackets.Content(0,1,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty());
            var border=world.border();var time=world.time(registry);var spawn=world.worldSpawn();
            var tick=new PlayLevelInfoPackets.TickingState(20,false);
            tail=new PlayPreChunkJoin(List.of(),me,border,time,spawn,List.of(),tick,0,
                    new PlayWorldPackets.ChunkCenter(p.chunk().x(),p.chunk().z()),List.of(),inv);
            level=new PlayDimensionTransition.View(command,List.of(),new PlayDimensionTransition.Level(border,time,spawn,
                    who.weathered()?Optional.of(new PlayDimensionTransition.Rain(0,0)):Optional.empty(),tick,0),
                    new PlayLevelInfoPackets.Content(0,2,inv.slots(),inv.carried()),List.of(),List.of());
            var tab=new PlayRecipePackets.BookTab(false,false);
            return new PlayJoinBootstrap.Bootstrap(prefix,new PlayRecipePackets.Update(List.of(),PlayRecipePackets.RegistryEntries.empty()),
                    new PlayJoinBootstrap.EntityEvent(who.entity(),(byte)24),command,
                    new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(PlayRecipePackets.RegistryEntries.empty(),true),
                    PlayJoinBootstrap.readPosition(PlayMotionBinding.encodeTeleport(warp)),new PlayJoinBootstrap.ServerData(new NbtCodec.StringTag(world.metadata().name()),Optional.empty()));
        }
        public BoundedPlayTranscript.Session open(Result r)throws IOException{
            check();equal(r.profile(),who.profile());equal(opens.incrementAndGet(),1);
            var prepared=ready.get().spawn();
            if(capturePose){
                var copy=new PlayerPlacement.Join(joined.player(),joined.entityId(),joined.dimension(),joined.position(),joined.rotation(),
                        joined.mode(),joined.previousMode(),joined.selectedSlot(),joined.abilities(),joined.mayBuild(),joined.savedData());
                try{prepared.realmAnchor(r,copy);throw new AssertionError("uncommitted equivalent placement bound a realm");}
                catch(calcite.wire.ProtocolException denied){require(denied.getMessage().contains("cannot bind"),"wrong placement refusal");}
            }
            firstRealm=prepared.realmAnchor(r,joined);
            if(distanceProbe!=null){
                sourceDistance=new SavedDistanceOwner(prepared,joined,2,2,true);
                targetDistance=new SavedDistanceOwner(ready.get().target(),2,2,true);
            }
            var center=ready.get().spawn().packet(joined.chunk()).orElseThrow();
            var source=new SavedChunkViewSource(p->p.equals(center.position())?Optional.of(center):Optional.empty(),1);
            var view=new PlayerChunkView(source,PlayerChunkView.Rate.vanilla(),PlayerChunkView.DEFAULT_BYTES_PER_TICK);
            return new BoundedPlayTranscript.Session(new PlayMotionBinding(player,()->AuthoritativeMovement.Rules.DEFAULT,()->true),view,source,
                    2,1,player.snapshot(),(auth,move)->{
                        check();equal(auth.profile(),who.profile());latest.set(move.snapshot());
                        if(move.result()!=null&&(move.result().outcome()==AuthoritativeMovement.Outcome.BLOCKED||move.result().acted()))
                            latestMove.set(move.result().outcome());
                    },null,null,null,null,firstRealm,sourceDistance==null?null:sourceDistance.member());
        }
        public void closed(Result r,BoundedPlayTranscript.CloseInfo close)throws IOException{
            check();equal(r.profile(),who.profile());require(ended.compareAndSet(null,close),"owner closed more than once");
            require(firstRealm.sameAdmission(close.savedRealm().orElseThrow()),"closed realm left admitted identity");
            if(capturePose){
                var prepared=ready.get().spawn();
                var wrong=new BoundedPlayTranscript.CloseInfo(close.reason(),close.snapshot(),close.failure(),
                        Optional.of(new PlaySavedRealmTransfer.Anchor(world,close.savedRealm().orElseThrow().dimension(),who.entity())));
                try{prepared.detachPose(r,wrong);throw new AssertionError("unrelated admission token prepared a write");}
                catch(calcite.wire.ProtocolException denied){require(denied.getMessage().contains("admission"),"wrong close rejection");}
                poseWrite.set(prepared.detachPose(r,close).orElseThrow());
                try{prepared.detachPose(r,close);throw new AssertionError("close detached twice");}
                catch(calcite.wire.ProtocolException denied){require(denied.getMessage().contains("admission"),"duplicate close rejection");}
            }
        }
        private GraphTrace graphTrace(){
            check();
            return new GraphTrace(sourceDistance.members(),targetDistance.members(),
                    sourceDistance.holders(),targetDistance.holders(),sourceDistance.levels(who.sourceFeet().chunk()),
                    targetDistance.levels(who.targetFeet().chunk()));
        }
        void settleDistances(){
            if(sourceDistance==null)return;
            check();sourceDistance.settleBetweenTicks();targetDistance.settleBetweenTicks();
            if(sourceDistance.members()==0)sourceDistance.reclaimUnloaded();
            if(targetDistance.members()==0)targetDistance.reclaimUnloaded();
            distanceProbe.after.set(graphTrace());
        }
        private PlaySavedRealmTransfer transfer(int id,SavedWorldStart.Landing landing,PlaySavedRealmTransfer.Anchor source){
            return transfer(id,landing,source,targetDistance);
        }
        private PlaySavedRealmTransfer transfer(int id,SavedWorldStart.Landing landing,PlaySavedRealmTransfer.Anchor source,SavedDistanceOwner distance){
            var spawn=prefix.login().spawn();
            var actor=new PlayDimensionTransition.Player(id,spawn.mode(),spawn.previousMode(),spawn.lastDeath(),spawn.portalCooldown(),
                    0,prefix.abilities(),prefix.heldSlot());
            return new PlaySavedRealmTransfer(registry,landing,actor,level,who.arrival(),2,source,distance);
        }
        private void denied(BoundedPlayTranscript play,PlaySavedRealmTransfer proposal,String reason)throws IOException{
            try{play.transferSavedRealm(proposal);throw new AssertionError("stale or foreign realm target applied");}
            catch(calcite.wire.ProtocolException expected){require(expected.getMessage().contains(reason),"unexpected transfer rejection: "+expected);}
        }
        void transitions(BoundedPlayTranscript play)throws IOException{
            if(probeStale.compareAndSet(true,false)){
                check();var before=player.snapshot();
                // The last successful transfer crossed the boundary; even the owner's former source is no longer authorized.
                denied(play,transfer(who.entity(),ready.get().source(),firstRealm),"source lease is stale");
                equal(player.snapshot(),before);staleRejected.set(true);
            }
            if(!signal.compareAndSet(true,false))return;
            check();equal(play.currentSavedRealm(),Optional.of(firstRealm));equal(firstRealm.dimension(),who.from());
            var target=ready.get().target();
            denied(play,transfer(who.entity()+1,target,firstRealm),"active player");
            var wrong=foreign.get();
            if(wrong!=null)denied(play,transfer(who.entity(),wrong,firstRealm),"active player and saved world");
            equal(player.snapshot().position(),origin);
            if(distanceProbe!=null){
                var before=graphTrace();
                denied(play,transfer(who.entity(),target,firstRealm,null),"both checked realm graphs");
                denied(play,transfer(who.entity(),target,firstRealm,sourceDistance),"exact prepared landing");
                equal(graphTrace(),before);
            }
            require(play.transferSavedRealm(transfer(who.entity(),target,firstRealm)),"entitled saved realm transfer did not commit");
            if(distanceProbe!=null)distanceProbe.pending.set(graphTrace());
            var live=play.currentSavedRealm().orElseThrow();
            equal(live.dimension(),who.to());equal(live.entity(),who.entity());
            require(firstRealm.sameAdmission(live)&&live!=firstRealm,"target did not retain single admission and change source lease");
            require(!play.transferSavedRealm(transfer(who.entity(),target,firstRealm)),"second transfer admitted while target teleport pending");
            moved.set(true);
        }
    }

    public static void main(String[] args)throws Exception {
        String asset=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(asset==null){System.out.println("Saved realm transfer skipped: requires the verified local registry export");return;}
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(asset));
        Path path=Files.createTempDirectory("calcite-saved-realm");
        try{
            SavedWorldStartTest.setUp(path);plantWall(path);
            var data=readScene(path);
            cycle(path,registry,data,null,Persistence.NONE);
            require(Arrays.equals(data.sourceChunk(),feed(path,FROM).read(SOURCE_FEET.chunk()).orElseThrow().encode()),"source save changed");
            require(Arrays.equals(data.targetChunk(),feed(path,TO).read(TARGET_FEET.chunk()).orElseThrow().encode()),"target save changed");
            require(Arrays.equals(data.player(),Files.readAllBytes(path.resolve("players/data/"+PROFILE.id()+".dat"))),"player save changed");
            try(var reopened=SavedWorldStart.open(path)){equal(reopened.metadata().name(),"Earlier world");}
            System.out.println("Saved realm transfer: same encrypted socket and entity, authenticated target gate, exact ready Anvil, old input fenced and destination collision verified");
        }finally{
            try(var paths=Files.walk(path)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }

    enum Persistence { NONE, TRANSFER, REOPEN }
    static SavedWorldStart.PlayerPoseWrite cycle(Path path,PinnedVanillaRegistrySnapshot registry,FilesBefore data,
                                                SavedWorldStart other,Persistence mode)throws Exception{
        return cycle(path,registry,data,other,mode,null);
    }
    static SavedWorldStart.PlayerPoseWrite cycle(Path path,PinnedVanillaRegistrySnapshot registry,FilesBefore data,
                                                SavedWorldStart other,Persistence mode,DistanceProbe distanceProbe)throws Exception{
        var stop=new AtomicBoolean();
        var verify=new AtomicInteger();
        try(var world=SavedWorldStart.open(path);var listener=new ServerSocket();var sock=new Socket();
            var socketLane=Executors.newVirtualThreadPerTaskExecutor();var disk=Executors.newSingleThreadExecutor();var coordinator=Executors.newSingleThreadExecutor()){
            boolean reopen=mode==Persistence.REOPEN;
            var subject=reopen?new Subject(PROFILE,ENTITY+1,TO,FROM,TARGET_FEET,SOURCE_FEET,LOOK,false):
                    new Subject(PROFILE,ENTITY,FROM,TO,SOURCE_FEET,TARGET_FEET,LOOK,true);
            var host=new Owner(world,registry,subject,reopen?MOVED:SOURCE,mode!=Persistence.NONE,distanceProbe);
            var bridge=new ConfigSpawnBridge(host,1,Duration.ofSeconds(8));
            var play=new BoundedPlayTranscript(host,24,4,Duration.ofSeconds(4));
            var login=new LoginConfigurationSession((name,digest,address)->{
                require(address.isLoopbackAddress()&&name.equals(PROFILE.name())&&digest.matches("[0-9A-V]{40}"),"fixture authority");
                verify.incrementAndGet();return Optional.of(PROFILE);
            },world.configuration(registry,"saved-realm-fixture"),SERVER,32,true);
            listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(),0));listener.setSoTimeout(10000);
            var sim=coordinator.submit(()->{
                try{
                    while(!stop.get()){
                        bridge.tick();host.transitions(play);play.tick(System.nanoTime()/1_000_000);host.settleDistances();Thread.sleep(2);
                    }
                }finally{play.shutdownOnCoordinator();bridge.shutdownOnCoordinator();host.settleDistances();}
                return null;
            });
            var network=socketLane.submit(()->{
                try(var server=listener.accept()){
                    server.setSoTimeout(10000);
                    var in=server.getInputStream();var handshake=MinecraftProtocol.Handshake.decode(TcpFrameCodec.uncompressed().read(in));
                    equal(handshake.intent(),MinecraftProtocol.Intent.LOGIN);equal(handshake.protocolVersion(),779);
                    return login.runWithPlayConversation(in,server.getOutputStream(),server.getInetAddress(),r->{
                        try{
                            host.ready.set(disk.submit(()->{
                                var prepared=world.prepare(r);
                                var source=world.prepareLanding(r,subject.from(),subject.sourceFeet());
                                var target=world.prepareLanding(r,subject.to(),subject.targetFeet());
                                if(other!=null)host.foreign.set(other.prepareLanding(r,TO,TARGET_FEET));
                                try{world.prepareLanding(r,TO,WALL);throw new AssertionError("obstructed landing accepted");}
                                catch(IOException refused){require(refused.getMessage().contains("obstructed"),"wrong landing denial "+refused);}
                                return new Ready(prepared,source,target);
                            }).get(8,TimeUnit.SECONDS));
                        }catch(ExecutionException e){throw new IOException("saved realm fixture preparation",e.getCause());}
                        catch(TimeoutException e){throw new IOException("saved realm prepare budget exceeded",e);}
                        catch(InterruptedException e){Thread.currentThread().interrupt();throw new InterruptedIOException();}
                        var handoff=bridge.prepare(r);
                        return new LoginConfigurationSession.PreparedSpawn(){
                            public PlayJoinBootstrap.Bootstrap admit(Result options)throws IOException{return handoff.admit(options);}
                            public Optional<PlayPreChunkJoin> preChunkTail(Result options){equal(options.profile(),PROFILE);return Optional.of(host.tail);}
                            public void close()throws IOException{handoff.close();}
                        };
                    },(auth,channel)->play.run(auth,new BoundedPlayTranscript.PacketChannel(){
                        public byte[] receive()throws IOException{return channel.receive();}
                        public void send(byte[] body)throws IOException{channel.send(body);}
                        public void stopReading()throws IOException{if(!server.isInputShutdown())server.shutdownInput();}
                    }));
                }
            });
            try{
                sock.connect(listener.getLocalSocketAddress(),6000);sock.setSoTimeout(10000);
                var client=new SavedWorldTcpAdmissionTest.Client(sock);
                client.configure(PROFILE,listener.getLocalPort(),CLAIMED,SERVER);
                require(Arrays.equals(client.read(),ConfigurationPackets.finish()),"ready source and destination before Config Finish");
                equal(host.allocations.get(),0);client.send(ConfigurationPackets.acceptedFinish());
                PlayJoinBootstrap.PlayerPosition initial=null;
                for(String name:SavedWorldTcpAdmissionTest.PLAY_ORDER){
                    byte[] p=client.read();equal(packetName(p),name);
                    if(name.equals("login")){
                        var initialJoin=PlayJoinPackets.readLogin(p);
                        equal(initialJoin.spawn().dimension(),subject.from());equal(initialJoin.entityId(),subject.entity());
                    }
                    if(name.equals("player_position"))initial=PlayJoinBootstrap.readPosition(p);
                }
                require(initial!=null,"missing initial position");
                equal(pos(initial),host.origin);
                if(reopen){equal(initial.yaw(),39F);equal(initial.pitch(),9F);}
                PlayWorldPackets.readBatchStart(client.read());
                require(Arrays.equals(client.read(),reopen?data.targetChunk():data.sourceChunk()),"source actual saved terrain");
                equal(PlayWorldPackets.readBatchFinish(client.read()),1);
                client.send(PlayWorldPackets.writeBatchAcknowledged(20));
                ack(client,initial);client.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
                waitFor(()->host.latest.get()!=null&&host.latest.get().loaded()&&!host.latest.get().awaitingTeleport());
                if(reopen){
                    move(client,new Vec3(8.5,64,8.78),40,8);
                    waitFor(()->host.latest.get().position().equals(new Vec3(8.5,64,8.78)));
                    sock.shutdownOutput();equal(network.get(10,TimeUnit.SECONDS).profile(),PROFILE);
                    equal(host.ended.get().reason(),BoundedPlayTranscript.CloseReason.PEER_EOF);
                    // Exercise an unused detached plan after this second lock's lifetime, not merely a repeated commit.
                    return host.poseWrite.get();
                }
                // This fixture control is local owner authority, not a clientbound request/command.
                if(distanceProbe!=null){
                    waitFor(()->distanceProbe.after.get()!=null&&distanceProbe.after.get().source().loading()==31);
                    var admitted=distanceProbe.after.get();
                    equal(admitted.sourceMembers(),1);equal(admitted.targetMembers(),0);
                    assertLevels(admitted.source(),31,29,calcite.game.ChunkDistanceManager.EntityReadiness.READY);
                    assertLevels(admitted.target(),45,33,null);
                    equal(admitted.targetHolders(),0);
                }
                host.signal.set(true);
                PlayJoinBootstrap.PlayerPosition arrival=null;
                for(String name:TRANSFER_ORDER){
                    var p=client.read();equal(packetName(p),name);
                    if(name.equals("respawn")){
                        var respawn=PlayRespawnPackets.readRespawn(p);
                        equal(respawn.spawn().dimension(),TO);equal(respawn.spawn().dimensionType(),0);
                        equal(respawn.spawn().portalCooldown(),9);
                    }
                    if(name.equals("entity_event"))equal(PlayJoinBootstrap.readEntityEvent(p).entityId(),ENTITY);
                    if(name.equals("player_position")){
                        arrival=PlayJoinBootstrap.readPosition(p);
                        equal(arrival.teleportId(),initial.teleportId()+1);equal(pos(arrival),TARGET);equal(arrival.yaw(),LOOK.yaw());
                    }
                    if(name.equals("set_chunk_cache_center"))equal(PlayWorldPackets.readChunkCenter(p),new PlayWorldPackets.ChunkCenter(0,0));
                    if(name.equals("container_set_content"))equal(PlayLevelInfoPackets.readContent(p).state(),2);
                    if(name.equals("set_held_slot"))equal(PlayJoinPackets.readHeldSlot(p),5);
                }
                require(arrival!=null,"missing destination teleport");
                client.send(PlayWorldPackets.writeBatchAcknowledged(25)); // an old reply must not alter the new view window
                ack(client,initial);
                move(client,SOURCE,90,0); // queued old-world motion before ACK must not place/turn the target
                waitFor(()->host.latest.get().awaitingTeleport());
                int before=host.latest.get().tick();
                waitFor(()->host.latest.get().tick()>before+4);
                equal(host.latest.get().position(),TARGET);equal(host.latest.get().facing(),LOOK);
                if(distanceProbe!=null){
                    var linearized=distanceProbe.pending.get();
                    equal(linearized.sourceMembers(),0);equal(linearized.targetMembers(),1);
                    assertLevels(linearized.source(),31,29,calcite.game.ChunkDistanceManager.EntityReadiness.READY);
                    assertLevels(linearized.target(),45,33,null);
                    waitFor(()->distanceProbe.after.get().sourceHolders()==0&&distanceProbe.after.get().target().loading()==31);
                    var settled=distanceProbe.after.get();
                    assertLevels(settled.source(),45,33,null);
                    assertLevels(settled.target(),31,29,calcite.game.ChunkDistanceManager.EntityReadiness.READY);
                    equal(settled.targetMembers(),1);
                    // Graph readiness alone does not make a pre-ACK chunk batch legal.
                    sock.setSoTimeout(150);
                    try{client.read();throw new AssertionError("target packet arrived before its teleport ACK");}
                    catch(SocketTimeoutException expected){/* no pending target data */}
                    finally{sock.setSoTimeout(10000);}
                }
                ack(client,arrival);
                // The first target batch may contain another ready chunk, but its nearest chunk is first.
                require(verifyBatch(client,data.targetChunk())>=1,"new realm did not stream any chunk");
                move(client,MOVED,37,9);
                waitFor(()->host.latest.get().position().equals(MOVED));
                require(!host.latest.get().profile().posture().changingDimension(),"valid target ACK did not clear realm barrier");
                equal(host.latestMove.get(),AuthoritativeMovement.Outcome.ACCEPTED);
                move(client,new Vec3(9.15,64,8.65),39,9);
                var correction=PlayJoinBootstrap.readPosition(client.read());
                equal(pos(correction),MOVED);equal(correction.teleportId(),arrival.teleportId()+1);
                equal(host.latestMove.get(),AuthoritativeMovement.Outcome.BLOCKED);
                ack(client,correction);client.send(PlayWorldPackets.writeBatchAcknowledged(25));
                waitFor(()->!host.latest.get().awaitingTeleport());
                host.probeStale.set(true);waitFor(()->host.staleRejected.get());
                sock.shutdownOutput();
                equal(network.get(10,TimeUnit.SECONDS).profile(),PROFILE);
                equal(host.ended.get().reason(),BoundedPlayTranscript.CloseReason.PEER_EOF);
                equal(host.ended.get().snapshot().position(),MOVED);
                if(distanceProbe!=null){
                    waitFor(()->distanceProbe.after.get().targetHolders()==0);
                    var drained=distanceProbe.after.get();
                    equal(drained.sourceMembers(),0);equal(drained.targetMembers(),0);
                    assertLevels(drained.source(),45,33,null);
                    assertLevels(drained.target(),45,33,null);
                }
                require(host.moved.get()&&!play.connected()&&verify.get()==1&&host.opens.get()==1&&host.allocations.get()==1,
                        "transfer reused protocol/auth and player ownership");
                if(mode==Persistence.TRANSFER){
                    stop.set(true);sim.get(8,TimeUnit.SECONDS);
                    var plan=host.poseWrite.get();
                    require(plan!=null&&bridge.pending()==0,"owner did not detach a drained close");
                    disk.submit(()->{
                        try(var duplicate=SavedWorldStart.open(path)){
                            throw new AssertionError("world lock acquired before pose commit: "+duplicate.metadata().name());
                        }catch(IOException denied){require(denied.getMessage().contains("session.lock"),"unrelated lock denial");}
                        plan.write();
                        try{plan.write();throw new AssertionError("pose plan written twice");}
                        catch(IOException denied){require(denied.getMessage().contains("already used"),"wrong duplicate-write denial");}
                        return null;
                    }).get(8,TimeUnit.SECONDS);
                    return plan;
                }
                return null;
            }finally{stop.set(true);sim.get(8,TimeUnit.SECONDS);equal(bridge.pending(),0);}
        }
    }
    private static void assertLevels(SavedDistanceOwner.Levels got,int loading,int simulation,
                                     calcite.game.ChunkDistanceManager.EntityReadiness ready){
        equal(got.loading(),loading);equal(got.simulation(),simulation);
        equal(got.holder().map(calcite.game.ChunkDistanceManager.Holder::readiness).orElse(null),ready);
    }
    static int verifyBatch(SavedWorldTcpAdmissionTest.Client c,byte[] expected)throws IOException{
        PlayWorldPackets.readBatchStart(c.read());
        require(Arrays.equals(c.read(),expected),"destination center not exact saved packet");
        int chunks=1;
        for(int i=0;i<4;i++){
            byte[] packet=c.read();String name=packetName(packet);
            if(name.equals("chunk_batch_finished")){equal(PlayWorldPackets.readBatchFinish(packet),chunks);return chunks;}
            equal(name,"level_chunk_with_light");chunks++;
        }
        throw new IOException("bounded target batch did not finish");
    }
    static String packetName(byte[] data)throws IOException{return PacketRegistry.name(PLAY,CLIENTBOUND,new PacketReader(data).varInt());}
    static Vec3 pos(PlayJoinBootstrap.PlayerPosition p){return new Vec3(p.x(),p.y(),p.z());}
    static void ack(SavedWorldTcpAdmissionTest.Client c,PlayJoinBootstrap.PlayerPosition p)throws IOException{
        c.send(PlayMovementPackets.write(new PlayMovementPackets.TeleportAccepted(p.teleportId(),p.x(),p.y(),p.z(),p.yaw(),p.pitch())));
    }
    static void move(SavedWorldTcpAdmissionTest.Client c,Vec3 v,float yaw,float pitch)throws IOException{
        c.send(PlayMovementPackets.write(new PlayMovementPackets.PositionRotation(v.x(),v.y(),v.z(),yaw,pitch,1)));
        c.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
    }
    record FilesBefore(byte[] sourceChunk,byte[] targetChunk,byte[] player){}
    static FilesBefore readScene(Path path)throws IOException{
        return new FilesBefore(feed(path,FROM).read(SOURCE_FEET.chunk()).orElseThrow().encode(),
                feed(path,TO).read(TARGET_FEET.chunk()).orElseThrow().encode(),
                Files.readAllBytes(path.resolve("players/data/"+PROFILE.id()+".dat")));
    }
    static SavedChunkFeed feed(Path path,String realm){
        var dims=realm.equals(TO)?new SavedChunkFeed.Dimension(-64,24,true):new SavedChunkFeed.Dimension(0,16,false);
        return SavedChunkFeed.vanilla(path.resolve("dimensions/"+realm.replace(':','/')+"/region"),dims,(p,n)->Optional.empty());
    }
    static void plantWall(Path root)throws Exception{
        var c=TARGET_FEET.chunk();
        try(var f=AnvilRegionFile.open(root.resolve("dimensions/minecraft/overworld/region"),c.regionX(),c.regionZ(),false)){
            var doc=ChunkNbtDocument.readFrom(f,c).orElseThrow();
            var reg=VanillaWorldRegistries.v26_4_1().blockStates();
            var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,reg.size(),0);
            palette.set(WALL.x()&15,WALL.y()&15,WALL.z()&15,1);
            doc.withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,reg,palette)).writeTo(f,AnvilCompression.DEFLATE,76);
        }
    }
    static void waitFor(java.util.function.BooleanSupplier c)throws Exception{
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(6);
        while(!c.getAsBoolean()&&System.nanoTime()<until)Thread.sleep(2);
        require(c.getAsBoolean(),"expected owner state did not arrive");
    }
    static void equal(Object a,Object b){require(Objects.equals(a,b),a+" != "+b);}
    static void require(boolean value,String why){if(!value)throw new AssertionError(why);}
}
