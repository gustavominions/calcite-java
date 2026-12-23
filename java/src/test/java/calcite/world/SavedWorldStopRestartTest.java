package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.game.Aabb;
import calcite.game.AuthoritativeMovement;
import calcite.game.BodyKinematics;
import calcite.game.Mining;
import calcite.game.MovementCollisionWorld;
import calcite.game.MovementShapeCatalog;
import calcite.game.PlayMotionBinding;
import calcite.game.PlayerDigging;
import calcite.game.Vec3;
import calcite.runtime.BoundedPlayTranscript;
import calcite.runtime.ConfigSpawnBridge;
import calcite.runtime.PlayDigIngress;
import calcite.runtime.PlayerChunkView;
import calcite.runtime.PlayerPlacement;
import calcite.runtime.PlayerSaveFiles;
import calcite.runtime.SavedChunkViewSource;
import calcite.runtime.SavedPlayerPosition.Position;
import calcite.runtime.SavedPlayerPosition.Rotation;
import calcite.wire.*;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.net.*;
import java.nio.file.*;
import java.time.Clock;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static calcite.wire.MinecraftProtocol.State.PLAY;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;

public final class SavedWorldStopRestartTest {
    private static final String DEEP="fixture:deep", OVERWORLD="minecraft:overworld";
    private static final LoginPackets.Profile PROFILE=new LoginPackets.Profile(new UUID(501,1),"LoadedPlayer",List.of());
    private static final UUID CLAIM=new UUID(501,177);
    private static final ChunkPos CENTER=new ChunkPos(-1,-1);
    private static final BlockPos FLOOR=new BlockPos(-1,63,-1), LAMP=new BlockPos(-1,67,-1), EAST_LIGHT=new BlockPos(0,67,-1);
    private static final Position ORIGINAL_POSE=new Position(-.5,64,-.5), SAVED_POSE=new Position(-.25,64,-.375);
    private static final Rotation ORIGINAL_LOOK=new Rotation(-45,12), SAVED_LOOK=new Rotation(31,9);
    private static final int GLOWSTONE=9099, TEMPLATE=347, COMPRESSION=32;
    private static final SavedChunkFeed.Dimension NETHER=new SavedChunkFeed.Dimension(0,16,false);
    private static final String MARKER=".calcite-stop-restart-fixture";
    private enum Cycle { STOP_AND_SAVE, REOPEN }

    private record Save(SavedWorldWritePlan world,CompoundTag player) {}
    private static final class Host implements ConfigSpawnBridge.Host,BoundedPlayTranscript.Host {
        final SavedWorldStart world;
        final PinnedVanillaRegistrySnapshot registry;
        final Cycle cycle;
        final AtomicReference<SavedWorldStart.Prepared> prepared=new AtomicReference<>();
        final AtomicReference<BoundedPlayTranscript.CloseInfo> close=new AtomicReference<>();
        final AtomicReference<AuthoritativeMovement.Snapshot> movement=new AtomicReference<>();
        final AtomicInteger opens=new AtomicInteger(),allocations=new AtomicInteger(),edits=new AtomicInteger();
        final int entity;
        volatile PlayPreChunkJoin tail;
        SavedLightingWorld lighting;
        MovementShapeCatalog shapeTable;
        AuthoritativeMovement motion;
        PlayerPlacement.Join join;
        Thread owner;

        Host(SavedWorldStart world,PinnedVanillaRegistrySnapshot registry,Cycle cycle){
            this.world=world;this.registry=registry;this.cycle=cycle;
            entity=cycle==Cycle.STOP_AND_SAVE?602:703;
        }
        void warm(Path root)throws IOException{
            equal(owner,null);owner=Thread.currentThread();
            equal(owner.isVirtual(),false);
            lighting=SavedLightingWorld.open(feed(root),CENTER).orElseThrow();
            shapeTable=MovementShapeCatalog.builtin();
            equal(lighting.blockState(LAMP),cycle==Cycle.STOP_AND_SAVE?GLOWSTONE:0);
            equal(lighting.lightValue(false,EAST_LIGHT),cycle==Cycle.STOP_AND_SAVE?14:0);
        }
        void checkOwner(){equal(Thread.currentThread(),owner);}
        public PlayerPlacement begin(Result r)throws IOException{checkOwner();return prepared.get().begin(r,()->17);}
        public void recheckAdmission(Result r){checkOwner();equal(r.profile(),PROFILE);}
        public int nextEntityId(){checkOwner();equal(allocations.incrementAndGet(),1);return entity;}
        public PlayJoinBootstrap.Bootstrap bootstrap(Result r,PlayerPlacement.Join value)throws IOException{
            checkOwner();equal(r.profile(),PROFILE);join=value;equal(join.dimension(),DEEP);
            var p=join.position();var look=join.rotation();
            var move=new Vec3(p.x(),p.y(),p.z());
            motion=new AuthoritativeMovement(new MovementCollisionWorld(new MovementCollisionWorld.Geometry(){
                public List<BodyKinematics.Contact> blocks(AuthoritativeMovement.Snapshot who,Aabb area,MovementCollisionWorld.Query q){
                    var out=new ArrayList<BodyKinematics.Contact>();
                    for(int x=(int)Math.floor(area.minX())-1;x<=(int)Math.floor(area.maxX())+1;x++)
                        for(int y=(int)Math.floor(area.minY())-1;y<=(int)Math.floor(area.maxY())+1;y++)
                            for(int z=(int)Math.floor(area.minZ())-1;z<=(int)Math.floor(area.maxZ())+1;z++){
                                var shape=shapeTable.byState(lighting.blockState(new BlockPos(x,y,z)));
                                if(shape.boxes().isEmpty())continue;
                                var absolute=shape.move(x,y,z);
                                if(absolute.boxes().stream().anyMatch(area::intersects))
                                    out.add(new BodyKinematics.Contact(new calcite.game.BlockPos(x,y,z),absolute));
                            }
                    return out;
                }
                public boolean isAir(AuthoritativeMovement.Snapshot s,calcite.game.BlockPos at){return lighting.blockState(BlockPos.unpack(at.pack()))==0;}
            }),move,new AuthoritativeMovement.Angles(look.yaw(),look.pitch()));
            motion.profile(new AuthoritativeMovement.Profile(AuthoritativeMovement.Mode.CREATIVE,
                    new AuthoritativeMovement.Abilities(false,true,.05F),AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER));
            var warp=motion.teleport(move,motion.snapshot().facing());
            var prefix=prepared.get().prefix(registry,r,join,20,2,2,false);
            var me=new PlayPlayerListPacket.Entry(PROFILE.id(),PROFILE.name(),PROFILE.properties(),Optional.empty(),join.mode(),
                    true,0,Optional.empty(),0,true);
            tail=new PlayPreChunkJoin(List.of(),me,world.border(),world.time(registry),world.worldSpawn(),
                    List.of(),new PlayLevelInfoPackets.TickingState(20,false),0,new PlayWorldPackets.ChunkCenter(CENTER.x(),CENTER.z()),List.of(),
                    new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty()));
            var tab=new PlayRecipePackets.BookTab(false,false);
            var root=new CommandTreePacket.Node(new CommandTreePacket.Root(),false,false,List.of(),OptionalInt.empty());
            return new PlayJoinBootstrap.Bootstrap(prefix,new PlayRecipePackets.Update(List.of(),PlayRecipePackets.RegistryEntries.empty()),
                    new PlayJoinBootstrap.EntityEvent(entity,(byte)24),new CommandTreePacket.Tree(List.of(root),0),
                    new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(PlayRecipePackets.RegistryEntries.empty(),true),
                    PlayJoinBootstrap.readPosition(PlayMotionBinding.encodeTeleport(warp)),new PlayJoinBootstrap.ServerData(new StringTag(world.metadata().name()),Optional.empty()));
        }
        public BoundedPlayTranscript.Session open(Result r)throws IOException{
            checkOwner();equal(r.profile(),PROFILE);equal(opens.incrementAndGet(),1);
            var detached=prepared.get().packet(CENTER).orElseThrow();
            var source=new SavedChunkViewSource(c->c.equals(CENTER)?Optional.of(detached):Optional.empty(),1);
            return new BoundedPlayTranscript.Session(new PlayMotionBinding(motion,()->AuthoritativeMovement.Rules.DEFAULT,()->true),
                    new PlayerChunkView(source,PlayerChunkView.Rate.vanilla(),PlayerChunkView.DEFAULT_BYTES_PER_TICK),source,2,1,motion.snapshot(),
                    (who,reply)->{checkOwner();equal(who.profile(),PROFILE);movement.set(reply.snapshot());},null,null,
                    cycle==Cycle.STOP_AND_SAVE?digging():null);
        }
        private PlayDigIngress digging()throws IOException{
            var facts=Mining.Blocks.builtin();
            var attributes=new Mining.Attributes(){
                public double efficiency(){return 0;}
                public double breakSpeed(){return 1;}
                public double submergedSpeed(){return .2;}
            };
            return new PlayDigIngress(out->new PlayerDigging(new PlayerDigging.World(){
                public PlayerDigging.View player(){
                    checkOwner();var snapshot=motion.snapshot();
                    return new PlayerDigging.View(entity,0,snapshot.loaded(),snapshot.position(),snapshot.profile().body().pose(),
                            1,5,AuthoritativeMovement.Mode.CREATIVE,true,true,0);
                }
                public PlayerDigging.Equipment equipment(){return new PlayerDigging.Equipment(true,null,attributes,false,true,-1,-1,false);}
                public PlayerDigging.Cell state(int dim,calcite.game.BlockPos p){
                    checkOwner();if(p.pack()!=LAMP.pack())return null;
                    int actual=lighting.blockState(LAMP);
                    return new PlayerDigging.Cell(actual,TEMPLATE,facts.hardness(TEMPLATE),actual==0,false);
                }
                public int maximumY(int dimension){return NETHER.maxY()-1;}
                public PlayerDigging.BreakOutcome breakBlock(PlayerDigging.Target t){
                    checkOwner();equal(t.block().pack(),LAMP.pack());equal(t.state().state(),GLOWSTONE);
                    out.edited(lighting.replaceBlock(LAMP,0).orElseThrow());equal(edits.incrementAndGet(),1);
                    return PlayerDigging.BreakOutcome.BROKEN;
                }
                public void sendAck(PlayerDigging.View p,int sequence){out.acknowledge(sequence);}
            },facts));
        }
        public void closed(Result r,BoundedPlayTranscript.CloseInfo reason){checkOwner();equal(r.profile(),PROFILE);require(close.compareAndSet(null,reason),"duplicate close");}
        Save freeze()throws IOException{
            checkOwner();equal(edits.get(),1);
            var departed=close.get();equal(departed.reason(),BoundedPlayTranscript.CloseReason.OWNER_SHUTDOWN);
            var p=departed.snapshot().position();var r=departed.snapshot().facing();
            var where=new Position(p.x(),p.y(),p.z());var look=new Rotation(r.yaw(),r.pitch());
            equal(where,SAVED_POSE);equal(look,SAVED_LOOK);
            equal(lighting.blockState(LAMP),0);equal(lighting.lightValue(false,EAST_LIGHT),0);
            var saved=PlayerSaveFiles.withPose(join.savedData(),join.dimension(),where,look);
            var write=lighting.prepareSave();
            require(write.chunks().containsAll(List.of(CENTER,EAST_LIGHT.chunk())),"save plan missed changed neighbor");
            require(write.chunks().stream().map(SavedWorldWritePlan.Region::containing).distinct().count()>=2,"save did not involve independent regions");
            return new Save(write,saved);
        }
    }

    public static void main(String[] args)throws Exception{
        String registryPath=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(registryPath==null){
            StandaloneSkip.missing("CALCITE_TEST_REGISTRY_SNAPSHOT");
            return;
        }
        Path export=args.length==2&&args[0].equals("--emit-regions")?Path.of(args[1]).toRealPath():null;
        if(args.length!=0&&export==null){
            if(args.length!=3||!args[0].equals("--controlled-child"))throw new IllegalArgumentException("expected controlled fixture child");
            Path root=Path.of(args[2]).toAbsolutePath().normalize();
            requireControlled(root);
            cycle(root,PinnedVanillaRegistrySnapshot.load(Path.of(registryPath)),Cycle.valueOf(args[1]));
            return;
        }
        Path root=Files.createTempDirectory("calcite-stop-restart-").toRealPath();
        String guard=UUID.randomUUID().toString();
        try{
            Files.writeString(root.resolve(MARKER),guard,StandardOpenOption.CREATE_NEW);
            SavedWorldStartTest.setUp(root);
            seed(root);
            var retained=Files.readAllBytes(root.resolve("level.dat"));
            var claimed=playerPath(root,CLAIM);
            var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            saves.save(CLAIM,PlayerSaveFiles.withPose(null,OVERWORLD,new Position(8.5,64,8.5),new Rotation(90,2)));
            var claimedBefore=Files.readAllBytes(claimed);
            var old=Files.readAllBytes(playerPath(root,PROFILE.id()));
            child(root,guard,Cycle.STOP_AND_SAVE);
            var current=Files.readAllBytes(playerPath(root,PROFILE.id()));
            require(!Arrays.equals(old,current),"verified player save was not replaced");
            require(Arrays.equals(old,Files.readAllBytes(root.resolve("players/data/"+PROFILE.id()+".dat_old"))),"old player save bytes not retained");
            var newChunk=feed(root).read(CENTER).orElseThrow().encode();
            child(root,guard,Cycle.REOPEN);
            require(Arrays.equals(newChunk,feed(root).read(CENTER).orElseThrow().encode()),"reopened JVM changed saved terrain");
            require(Arrays.equals(current,Files.readAllBytes(playerPath(root,PROFILE.id()))),"reopened JVM changed player save");
            require(Arrays.equals(claimedBefore,Files.readAllBytes(claimed)),"client-claimed UUID save changed");
            require(Arrays.equals(retained,Files.readAllBytes(root.resolve("level.dat"))),"level metadata changed unexpectedly");
            try(var reacquired=SavedWorldStart.open(root)){equal(reacquired.metadata().name(),"Earlier world");}
            if(export!=null){
                for(var position:List.of(CENTER,EAST_LIGHT.chunk())){
                    var file="r."+position.regionX()+"."+position.regionZ()+".mca";
                    Files.copy(regionPath(root).resolve(file),export.resolve(file));
                }
            }
            System.out.println("Saved-world stop/restart: two independent JVMs and encrypted joins, drain-before-save with old lock held, retained verified player pose and exact reopened chunk/light");
        }finally{
            try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
        System.out.println("ok");
    }

    private static void cycle(Path root,PinnedVanillaRegistrySnapshot registry,Cycle cycle)throws Exception{
        byte[] oldPlayer=Files.readAllBytes(playerPath(root,PROFILE.id()));
        byte[] oldChunk=feed(root).read(CENTER).orElseThrow().encode();
        var written=new AtomicBoolean();var stop=new AtomicBoolean();var warmed=new CompletableFuture<Void>();
        var nonce=new UUID(1122,cycle==Cycle.STOP_AND_SAVE?1:2);
        try(var world=SavedWorldStart.open(root);var listener=new ServerSocket();var socket=new Socket();
            var network=Executors.newVirtualThreadPerTaskExecutor();
            var disk=Executors.newSingleThreadExecutor();var coordinator=Executors.newSingleThreadExecutor()){
            var host=new Host(world,registry,cycle);
            var bridge=new ConfigSpawnBridge(host,1,Duration.ofSeconds(8));
            var play=new BoundedPlayTranscript(host,24,4,Duration.ofSeconds(4));
            var verify=new AtomicInteger();
            var login=new LoginConfigurationSession((name,digest,ip)->{
                require(ip.isLoopbackAddress()&&name.equals(PROFILE.name())&&digest.matches("[0-9A-V]{40}"),"fixture authority input");
                verify.incrementAndGet();return Optional.of(PROFILE);
            },world.configuration(registry,"calcite-locked-restart-fixture"),nonce,COMPRESSION,true);
            listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(),0));listener.setSoTimeout(10000);
            var owner=coordinator.submit(()->{
                try{
                    try{host.warm(root);warmed.complete(null);}
                    catch(IOException|RuntimeException failure){warmed.completeExceptionally(failure);throw failure;}
                    while(!stop.get()){bridge.tick();play.tick(System.nanoTime()/1_000_000);Thread.sleep(2);}
                }finally{play.shutdownOnCoordinator();bridge.shutdownOnCoordinator();}
                // The Swing/Play writer cannot mutate state; freeze the stopped owner's snapshot, not disk.
                return cycle==Cycle.STOP_AND_SAVE?host.freeze():null;
            });
            boolean outcomeChecked=false;
            try{
                warmed.get(8,TimeUnit.SECONDS);
                var accepted=network.submit(()->{
                    try(var peer=listener.accept()){
                        peer.setSoTimeout(10000);
                        var in=peer.getInputStream();
                        var hs=MinecraftProtocol.Handshake.decode(TcpFrameCodec.uncompressed().read(in));
                        equal(hs.intent(),MinecraftProtocol.Intent.LOGIN);equal(hs.protocolVersion(),779);
                        return login.runWithPlayConversation(in,peer.getOutputStream(),peer.getInetAddress(),r->{
                            try{host.prepared.set(disk.submit(()->world.prepare(r)).get(8,TimeUnit.SECONDS));}
                            catch(ExecutionException e){throw new IOException("saved restart preparation failed",e.getCause());}
                            catch(TimeoutException|InterruptedException e){throw new IOException("saved restart preparation interrupted",e);}
                            var reservation=bridge.prepare(r);
                            return new LoginConfigurationSession.PreparedSpawn(){
                                public PlayJoinBootstrap.Bootstrap admit(Result next)throws IOException{return reservation.admit(next);}
                                public Optional<PlayPreChunkJoin> preChunkTail(Result next){return Optional.of(host.tail);}
                                public void close()throws IOException{reservation.close();}
                            };
                        },(r,channel)->play.run(r,new BoundedPlayTranscript.PacketChannel(){
                            public byte[] receive()throws IOException{return channel.receive();}
                            public void send(byte[] body)throws IOException{channel.send(body);}
                            public void stopReading()throws IOException{if(!peer.isInputShutdown())peer.shutdownInput();}
                        }));
                    }
                });
                socket.connect(listener.getLocalSocketAddress(),6000);socket.setSoTimeout(10000);
                var client=new SavedWorldTcpAdmissionTest.Client(socket);
                client.configure(PROFILE,listener.getLocalPort(),CLAIM,nonce);
                require(Arrays.equals(client.read(),ConfigurationPackets.finish()),"finish after actual cohort ready");
                equal(host.allocations.get(),0);client.send(ConfigurationPackets.acceptedFinish());
                var initial=joined(client,cycle,host.entity);
                PlayWorldPackets.readBatchStart(client.read());
                require(Arrays.equals(client.read(),oldChunk),"first Play chunk is exact saved generation");
                equal(PlayWorldPackets.readBatchFinish(client.read()),1);
                client.send(PlayWorldPackets.writeBatchAcknowledged(10));
                client.send(PlayMovementPackets.write(new PlayMovementPackets.TeleportAccepted(initial.teleportId(),initial.x(),initial.y(),initial.z(),initial.yaw(),initial.pitch())));
                client.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
                if(cycle==Cycle.STOP_AND_SAVE){
                    client.send(PlayMovementPackets.write(new PlayMovementPackets.PositionRotation(SAVED_POSE.x(),SAVED_POSE.y(),SAVED_POSE.z(),SAVED_LOOK.yaw(),SAVED_LOOK.pitch(),1)));
                    client.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                    client.send(PlayBlockActionPackets.writeAction(new PlayBlockActionPackets.PlayerAction(PlayerDigging.Action.START_DESTROY_BLOCK.ordinal(),LAMP.pack(),1,17)));
                    equal(PlayBlockActionPackets.readResponse(client.read()),new PlayBlockActionPackets.Update(LAMP.pack(),0));
                    var publishedLight=client.read();
                    equal(ChunkPacket.LightUpdate.decode(publishedLight).position(),CENTER);
                    equal(PlayBlockActionPackets.readResponse(client.read()),new PlayBlockActionPackets.Ack(17));
                    await(()->host.movement.get()!=null&&host.movement.get().position().x()==SAVED_POSE.x());
                    require(Arrays.equals(oldPlayer,Files.readAllBytes(playerPath(root,PROFILE.id()))),"live tick wrote player file");
                    require(Arrays.equals(oldChunk,feed(root).read(CENTER).orElseThrow().encode()),"live tick wrote chunk file");
                    stop.set(true); // actual owner stop with peer still open
                    var bundle=owner.get(10,TimeUnit.SECONDS);
                    equal(accepted.get(10,TimeUnit.SECONDS).profile(),PROFILE);
                    require(!play.connected()&&bridge.pending()==0,"transport not drained before disk save");
                    var writer=disk.submit(()->{
                        validateLock(root);
                        writeWorld(root,bundle.world());
                        new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC()).save(PROFILE.id(),bundle.player());
                        written.set(true);
                        return null;
                    });
                    writer.get(10,TimeUnit.SECONDS);
                    validateLock(root); // first JVM still holds it until after the writer
                    require(written.get(),"disposable stop snapshot was not saved");
                    var reopened=SavedLightingWorld.open(feed(root),CENTER).orElseThrow();
                    byte[] rebuilt=new ChunkPacket.LightUpdate(CENTER,reopened.snapshot(CENTER).orElseThrow().light()).encode();
                    require(Arrays.equals(publishedLight,rebuilt),
                            "rebuilt center light differs from published: "+HexFormat.of().formatHex(publishedLight)+" vs "+HexFormat.of().formatHex(rebuilt));
                }else{
                    // Send a real post-join control input and then release the network/owner cleanly without a write.
                    client.send(PlayMovementPackets.write(new PlayMovementPackets.Rotation(37,6,1)));
                    client.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                    socket.shutdownOutput();
                    equal(accepted.get(9,TimeUnit.SECONDS).profile(),PROFILE);
                    equal(host.close.get().reason(),BoundedPlayTranscript.CloseReason.PEER_EOF);
                    var snapshot=host.close.get().snapshot();
                    equal(snapshot.position(),new Vec3(SAVED_POSE.x(),SAVED_POSE.y(),SAVED_POSE.z()));
                    equal(snapshot.facing(),new AuthoritativeMovement.Angles(37,6));
                    require(snapshot.loaded()&&!snapshot.awaitingTeleport(),"reopened session did not run live movement owner");
                    equal(host.edits.get(),0);require(!play.connected(),"second Play did not drain");
                }
                equal(host.opens.get(),1);equal(host.allocations.get(),1);equal(verify.get(),1);
                outcomeChecked=true;
            }finally{
                stop.set(true);
                try{owner.get(10,TimeUnit.SECONDS);}
                catch(ExecutionException|TimeoutException cleanup){if(outcomeChecked)throw cleanup;}
            }
            equal(bridge.pending(),0);
        }
        System.out.println(cycle+": authenticated fixture session completed");
    }

    private static PlayJoinBootstrap.PlayerPosition joined(SavedWorldTcpAdmissionTest.Client c,Cycle cycle,int entity)throws Exception{
        PlayJoinBootstrap.PlayerPosition state=null;
        for(String name:SavedWorldTcpAdmissionTest.PLAY_ORDER){
            var body=c.read();equal(PacketRegistry.name(PLAY,CLIENTBOUND,new PacketReader(body).varInt()),name);
            switch(name){
                case "login" -> {
                    var login=PlayJoinPackets.readLogin(body);
                    equal(login.entityId(),entity);equal(login.spawn().dimension(),DEEP);equal(login.spawn().mode(),PlayJoinPackets.GameMode.CREATIVE);
                }
                case "set_held_slot" -> equal(PlayJoinPackets.readHeldSlot(body),5);
                case "player_position" -> {
                    state=PlayJoinBootstrap.readPosition(body);
                    equal(new Position(state.x(),state.y(),state.z()),cycle==Cycle.STOP_AND_SAVE?ORIGINAL_POSE:SAVED_POSE);
                    equal(new Rotation(state.yaw(),state.pitch()),cycle==Cycle.STOP_AND_SAVE?ORIGINAL_LOOK:SAVED_LOOK);
                }
                default -> { }
            }
        }
        return Objects.requireNonNull(state);
    }

    private static void seed(Path root)throws Exception{
        var dir=regionPath(root);
        var names=VanillaWorldRegistries.v26_4_1().blockStates();
        try(var file=AnvilRegionFile.open(dir,CENTER.regionX(),CENTER.regionZ(),false)){
            var disk=ChunkNbtDocument.readFrom(file,CENTER).orElseThrow();
            var floor=disk.section(3).orElseThrow();
            var states=floor.palette(RuntimePalette.Kind.BLOCK_STATES,names).orElseThrow();
            states.set(FLOOR.x()&15,FLOOR.y()&15,FLOOR.z()&15,1);
            disk.withSection(floor.withPalette(RuntimePalette.Kind.BLOCK_STATES,names,states)).writeTo(file,AnvilCompression.DEFLATE,53);
        }
        var lit=SavedLightingWorld.open(feed(root),CENTER).orElseThrow();
        var edit=lit.replaceBlock(LAMP,GLOWSTONE).orElseThrow();
        equal(edit.block().stateId(),GLOWSTONE);equal(lit.lightValue(false,EAST_LIGHT),14);
        writeWorld(root,lit.prepareSave());
    }
    private static void writeWorld(Path root,SavedWorldWritePlan plan)throws IOException{
        var regions=new LinkedHashMap<SavedWorldWritePlan.Region,AnvilRegionFile>();
        try{
            for(var key:plan.chunks().stream().map(SavedWorldWritePlan.Region::containing).distinct().toList())
                regions.put(key,AnvilRegionFile.open(regionPath(root),key.x(),key.z(),true));
            plan.writeTo(regions,AnvilCompression.DEFLATE,77);
        }finally{
            IOException failed=null;
            for(var file:regions.values())try{file.close();}catch(IOException e){
                if(failed==null)failed=e;else failed.addSuppressed(e);
            }
            if(failed!=null)throw failed;
        }
    }
    private static SavedChunkFeed feed(Path root){return SavedChunkFeed.vanilla(regionPath(root),NETHER,(p,b)->Optional.empty());}
    private static Path regionPath(Path root){return root.resolve("dimensions/fixture/deep/region");}
    private static Path playerPath(Path root,UUID id){return root.resolve("players/data/"+id+".dat");}

    private static void child(Path root,String marker,Cycle cycle)throws Exception{
        Path log=root.resolve(cycle.name()+".log");
        var java=Path.of(System.getProperty("java.home"),"bin","java");
        var cmd=new ProcessBuilder(java.toString(),"-ea","-Djava.io.tmpdir="+System.getProperty("java.io.tmpdir"),
                "-cp",System.getProperty("java.class.path"),SavedWorldStopRestartTest.class.getName(),
                "--controlled-child",cycle.name(),root.toString()).redirectErrorStream(true).redirectOutput(log.toFile());
        cmd.environment().put("CALCITE_STOP_RESTART_FIXTURE",marker);
        var child=cmd.start();
        try{
            if(!child.waitFor(55,TimeUnit.SECONDS))throw new AssertionError("child JVM did not exit: "+cycle);
            if(child.exitValue()!=0)throw new AssertionError("child JVM failed: "+cycle+"\n"+Files.readString(log));
            require(Files.readString(log).contains(cycle+": authenticated fixture session completed"),"missing child outcome");
        }finally{if(child.isAlive()){child.destroyForcibly();child.waitFor(5,TimeUnit.SECONDS);}}
    }
    private static void requireControlled(Path root)throws IOException{
        var parent=Path.of(System.getProperty("java.io.tmpdir")).toRealPath();
        var token=System.getenv("CALCITE_STOP_RESTART_FIXTURE");
        require(root.equals(root.toRealPath())&&root.getParent().equals(parent)&&root.getFileName().toString().startsWith("calcite-stop-restart-")
                &&token!=null&&token.matches("[0-9a-f-]{36}")&&Files.isRegularFile(root.resolve(MARKER),LinkOption.NOFOLLOW_LINKS)
                &&Files.readString(root.resolve(MARKER)).equals(token),"refusing to write outside parent-created disposable fixture");
    }
    private static void validateLock(Path root)throws IOException{
        try(var duplicate=SavedWorldStart.open(root)){
            require(!duplicate.realms().isEmpty(),"unrelated saved metadata issue");
            throw new AssertionError("existing owner did not retain the lock");
        }catch(IOException occupied){require(occupied.getMessage().contains("already held"),"unexpected lock failure: "+occupied);}
    }
    private static void await(java.util.function.BooleanSupplier check)throws Exception{
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        while(!check.getAsBoolean()&&System.nanoTime()<end)Thread.sleep(2);
        require(check.getAsBoolean(),"owner tick timed out");
    }
    private static void equal(Object a,Object b){require(Objects.equals(a,b),a+" != "+b);}
    private static void require(boolean ok,String why){if(!ok)throw new AssertionError(why);}
}
