package calcite.world;

import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.net.Socket;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual verified local managed Survival movement shifts a native 25-FULL
 * view between two preheld resident centers. The real clean departure saves
 * only the safe accepted pose, then a second authenticated movement to an
 * unsupported airborne movement is refused without changing either image. */
public final class ManagedVerifiedOrdinaryMovementTest {
    private static final String NAME="local:verified_pose",TYPE="minecraft:overworld";
    private static final UUID APPROVED=new UUID(31,72),FOREIGN=new UUID(31,73),SESSION=new UUID(31,74);
    private static final LoginPackets.Profile PROFILE=new LoginPackets.Profile(APPROVED,"Alex",List.of());
    private static final ChunkPos A=new ChunkPos(2,2),B=new ChunkPos(3,2);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final CompoundTag DESC=new CompoundTag(Map.of("seed",new LongTag(0),"dimension_type",new StringTag(TYPE),"generator",new StringTag(TYPE)));
    private static final Set<ChunkPos> HALO=new LinkedHashSet<>();
    static{HALO.addAll(new PlayerChunkView.View(A,1).chunks());HALO.addAll(new PlayerChunkView.View(B,1).chunks());}
    private static final SavedPlayerPosition.Position INITIAL=new SavedPlayerPosition.Position(40.5,81,40.5),FINAL=new SavedPlayerPosition.Position(48.2,81,40.5);
    private static final SavedPlayerPosition.Rotation LOOK=new SavedPlayerPosition.Rotation(45,20);
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    @FunctionalInterface interface Action{void run()throws IOException;}
    private static void refused(Action task,String message)throws IOException{
        try{task.run();throw new AssertionError("missing refusal "+message);}catch(IOException failure){check(failure.toString().contains(message),failure.toString());}
    }
    private static Path region(Path root){return root.resolve("dimensions/local/verified_pose/region");}
    private static void setup(Path root,Path assets,Path fixture)throws Exception{
        ManagedVerifiedPoseSourceTest.setup(root,assets,fixture);
        // Second explicit resident center: actual existing configured stock
        // flat source adds its five current FULL dependencies, not fake
        // section headers. Two native views share a 30-column physical cut.
        var generation=StockWorldGeneration.open(StockWorldInitializer.settings(0,true,false),TYPE,SurfaceAssets.open(assets.resolve("surface.json.gz")),CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),null);
        try(var file=AnvilRegionFile.open(region(root),0,0,false)){
            for(var at:HALO)if(!file.hasChunk(at)){
                var cohort=generation.begin(at);while(cohort.advance()){}
                var actual=FreshStockLighting.finishStorage(at,cohort.take().orElseThrow(),true,SavedChunkTicks.WORLDGEN,0,GeneratedBlockRegistry.stock());
                check(actual.entities().isEmpty()&&actual.pois().isEmpty()&&!SavedPostProcessing.hasMarks(actual.document())&&!SavedPendingBlockEntity.waiting(actual.document()),"additional FULL not settled");
                var fields=new LinkedHashMap<>(actual.document().tag().children());fields.put("LastUpdate",new LongTag(100));var doc=actual.document().withTag(new CompoundTag(fields));
                file.writePreflightCompressed(at,AnvilCompression.DEFLATE.compress(doc.bytes()),AnvilCompression.DEFLATE,1);
            }
            file.force();
        }
        var area=new LinkedHashMap<ChunkPos,SavedChunkFeed.LoadedChunk>();for(var row:ManagedRuntimeLease.physicalRows(region(root),A,HALO).entrySet())area.put(row.getKey(),SavedChunkFeed.decodeStock(ChunkNbtDocument.read(row.getValue()),BOUNDS));
        int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
        var positions=new ArrayList<BlockPos>();for(int x=41;x<=48;x++)positions.add(new BlockPos(x,80,40));
        positions.add(new BlockPos(44,80,41));positions.add(new BlockPos(44,80,42));positions.add(new BlockPos(44,81,41));
        var writes=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();for(var pos:positions){
            var edit=LiveChunkEditor.replace(area,pos,stone,true).orElseThrow();for(var change:edit.changes()){
                area.put(change.position(),SavedChunkFeed.decodeStock(change.document(),BOUNDS));writes.put(change.position(),change.document());
            }
        }
        try(var file=AnvilRegionFile.open(region(root),0,0,false)){for(var row:writes.entrySet())file.writePreflightCompressed(row.getKey(),AnvilCompression.DEFLATE.compress(row.getValue().bytes()),AnvilCompression.DEFLATE,1);file.force();}
    }
    private record ClientReceipt(int chunks,int forgotten,ChunkPos center){}
    private static CompletableFuture<ClientReceipt> client(PreparedCohortListener listener,Map<ChunkPos,byte[]> expected,boolean airborne,boolean gap){
        var result=new CompletableFuture<ClientReceipt>();Thread.ofVirtual().start(()->{
            try(var socket=new Socket()){
                socket.connect(listener.boundAddress());socket.setSoTimeout(18000);var peer=new SavedWorldTcpAdmissionTest.Client(socket);
                peer.configure(PROFILE,listener.boundAddress().getPort(),FOREIGN,SESSION,false);
                check(Arrays.equals(peer.read(),ConfigurationPackets.finish()),"actual scoped CONFIG finish absent");peer.send(ConfigurationPackets.acceptedFinish());
                var seen=new HashSet<ChunkPos>();var forgotten=new HashSet<ChunkPos>();var all=new HashSet<ChunkPos>();boolean moved=false,closed=false,batch=false,played=false,teleported=false,corrected=false,inventory=false,slot=false;
                ChunkPos center=airborne||gap?B:A;int count=0;
                for(int n=0;n<512;n++){
                    var body=peer.next();if(body==null){check(played&&teleported&&moved&&closed&&inventory&&slot&&(airborne||gap||corrected),"managed ordinary movement connection did not complete actual receipt");
                        check(airborne||gap?all.size()==25:all.size()==30&&forgotten.size()==5&&seen.equals(Set.copyOf(new PlayerChunkView.View(B,1).chunks())),"actual managed moved view differs: "+all.size()+"/"+forgotten.size());
                        result.complete(new ClientReceipt(all.size(),forgotten.size(),center));return;}
                    String name=PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(body).varInt());
                    switch(name){
                        case "login"->{var l=PlayJoinPackets.readLogin(body);check(l.spawn().dimension().equals(NAME)&&l.dimensions().equals(List.of(NAME))&&l.spawn().mode()==PlayJoinPackets.GameMode.SURVIVAL,"managed movement substituted dimension or mode");played=true;}
                        case "set_held_slot"->{check(PlayJoinPackets.readHeldSlot(body)==2,"saved selected slot differs");slot=true;}
                        case "container_set_content"->{var stock=PlayContainerPackets.readContent(body,ScalarItemStacks.builtin().stockMapCodec());check(stock.container()==0&&stock.slots().size()==46&&stock.slots().get(38)!=null&&stock.slots().get(38).count()==7,"ordinary stock inventory differs");inventory=true;}
                        case "player_position"->{var p=PlayJoinBootstrap.readPosition(body);
                            if(!teleported){var initial=airborne||gap?FINAL:INITIAL;check(p.x()==initial.x()&&p.y()==initial.y()&&p.z()==initial.z(),"managed movement initial pose differs");
                                SavedWorldTcpAdmissionTest.ack(peer,p);peer.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));teleported=true;}
                            else{
                                check(!airborne&&!gap&&moved&&!corrected&&p.x()==44.5&&p.y()==81&&p.z()==40.5,"actual native wall collision correction differs");
                                corrected=true;SavedWorldTcpAdmissionTest.ack(peer,p);peer.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                                for(double x:new double[]{45.5,46.5,47.5,48.2}){
                                    peer.send(PlayMovementPackets.write(new PlayMovementPackets.PositionRotation(x,81,40.5,LOOK.yaw(),LOOK.pitch(),1)));peer.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                                }
                            }
                        }
                        case "set_chunk_cache_center"->{var c=PlayWorldPackets.readChunkCenter(body);center=new ChunkPos(c.x(),c.z());check(center.equals(A)||center.equals(B),"unapproved view center");}
                        case "forget_level_chunk"->{var at=PlayWorldPackets.readForgetChunk(body);check(seen.remove(at)&&forgotten.add(at),"invalid forgotten native view column");}
                        case "chunk_batch_start"->{check(!batch,"nested managed batch");batch=true;count=0;}
                        case "level_chunk_with_light"->{var chunk=ChunkPacket.decode(body);check(batch&&seen.add(chunk.position())&&all.add(chunk.position())&&Arrays.equals(body,expected.get(chunk.position())),"managed movement physical FULL differs at "+chunk.position());count++;}
                        case "chunk_batch_finished"->{check(batch&&count==PlayWorldPackets.readBatchFinish(body),"managed move batch count differs");batch=false;peer.send(PlayWorldPackets.writeBatchAcknowledged(64));
                            if(!moved&&teleported&&seen.equals(Set.copyOf(new PlayerChunkView.View(center,1).chunks()))){
                                check(center.equals(airborne||gap?B:A),"wrong initial view");moved=true;peer.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                                if(airborne||gap){peer.send(PlayMovementPackets.write(new PlayMovementPackets.PositionRotation(gap?49.2:48.2,gap?81:83,40.5,55,20,gap?1:0)));peer.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));socket.shutdownOutput();closed=true;}
                                else{
                                    for(double x:new double[]{41.5,42.5,43.5,44.5}){
                                        peer.send(PlayMovementPackets.write(new PlayMovementPackets.Position(x,81,40.5,1)));peer.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                                    }
                                    // The proposed position crosses the wall: the native
                                    // collision owner must correct, not a preflight refusal.
                                    peer.send(PlayMovementPackets.write(new PlayMovementPackets.Position(44.5,81,41.9,1)));
                                }
                            }else if(moved&&!airborne&&!gap&&!closed&&center.equals(B)&&seen.equals(Set.copyOf(new PlayerChunkView.View(B,1).chunks()))){peer.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));socket.shutdownOutput();closed=true;}
                        }
                        default->{}
                    }
                }
                throw new AssertionError("managed movement packet budget exceeded");
            }catch(Throwable failure){result.completeExceptionally(failure);}
        });return result;
    }
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));Path tmp=Files.createTempDirectory("managed-verified-motion"),root=tmp.resolve("world"),journal=tmp.resolve("journal");
        try{
            Path fixture=args.length==1?Path.of(args[0]):tmp.resolve("fixture");if(args.length==0)ManagedAdoptedOverworldRuntimeTest.main(new String[]{"prepare",fixture.toString()});
            setup(root,assets,fixture);Path primary=root.resolve("players/data/"+APPROVED+".dat"),backup=root.resolve("players/data/"+APPROVED+".dat_old");byte[] old=Files.readAllBytes(primary),previous=Files.readAllBytes(backup);
            var playerFiles=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());var prior=playerFiles.load(APPROVED).orElseThrow().data();
            var physical=ManagedRuntimeLease.physicalRows(region(root),A,HALO);var packets=new LinkedHashMap<ChunkPos,byte[]>();
            for(var row:physical.entrySet())packets.put(row.getKey(),SavedChunkFeed.decodeStock(ChunkNbtDocument.read(row.getValue()),BOUNDS).packet().encode());
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));var calls=new AtomicInteger();
            var verifier=new LoginConfigurationSession((name,hash,ip)->{check(name.equals(PROFILE.name())&&ip.isLoopbackAddress()&&!hash.isEmpty(),"actual managed local verifier transport");calls.incrementAndGet();return Optional.of(PROFILE);},LoginConfigurationSession.Configuration.fromPinnedVanilla(registry,"managed local movement"),SESSION,32,true);
            try(var save=SavedWorldStart.openWithPlayerPoseContinuity(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,A,journal,true,Set.of(A,B));var world=ManagedVerifiedPoseSourceTest.world(save,assets);var handle=world.openManaged(lease)){
                ManagedVerifiedPoseSourceTest.await(world,handle);
                try(var context=world.bindManagedLocalContext(NAME,registry);var listener=PreparedCohortListener.bind(PreparedLoopbackLauncher.Family.IPV4,0,5000,5000,2)){
                    try(var pose=context.reservePose(APPROVED)){
                        check(pose.savedPose().position().orElseThrow().equals(INITIAL),"initial actual pose differs");
                        var peer=client(listener,packets,false,false);check(context.serveVerifiedOrdinaryMovement(listener.accept(),verifier,pose).profile().equals(PROFILE),"verified movement lost player identity");
                        check(peer.get(15,TimeUnit.SECONDS).equals(new ClientReceipt(30,5,B)),"managed movement view receipt differs");
                    }
                    var saved=playerFiles.load(APPROVED).orElseThrow().data();check(saved.equals(PlayerSaveFiles.withPose(prior,NAME,FINAL,LOOK)),"physical saved pose altered unrelated player data");
                    check(Arrays.equals(Files.readAllBytes(backup),old)&&!Arrays.equals(Files.readAllBytes(primary),old)&&!Arrays.equals(previous,old),"actual durable primary/backup rotation differs");
                    byte[] now=Files.readAllBytes(primary),nowBackup=Files.readAllBytes(backup);
                    try(var pose=context.reservePose(APPROVED)){
                        check(pose.savedPose().position().orElseThrow().equals(FINAL)&&pose.savedPose().rotation().orElseThrow().equals(LOOK),"actual new managed pose cannot readmit");
                        var peer=client(listener,packets,true,false);refused(()->context.serveVerifiedOrdinaryMovement(listener.accept(),verifier,pose),"exceeds exact local packet bounds");peer.get(15,TimeUnit.SECONDS);
                    }
                    check(Arrays.equals(now,Files.readAllBytes(primary))&&Arrays.equals(nowBackup,Files.readAllBytes(backup)),"unsupported airborne movement overwrote valid saved pose");
                    try(var pose=context.reservePose(APPROVED)){
                        var peer=client(listener,packets,false,true);refused(()->context.serveVerifiedOrdinaryMovement(listener.accept(),verifier,pose),"dry passive support");peer.get(15,TimeUnit.SECONDS);
                    }
                    check(Arrays.equals(now,Files.readAllBytes(primary))&&Arrays.equals(nowBackup,Files.readAllBytes(backup)),"unsupported swept gap overwrote valid saved pose");
                    check(calls.get()==3,"actual local verifier sessions absent");
                }
                check(handle.ready()&&!save.realms().stream().anyMatch(r->r.name().equals(NAME)),"managed movement leaked realm or changed holder");
            }
            try(var reopened=SavedWorldStart.openWithPlayerPoseContinuity(root);var lease=reopened.openManagedRuntime("local",NAME,DESC,assets,A,journal,true,Set.of(A,B));var world=ManagedVerifiedPoseSourceTest.world(reopened,assets);var handle=world.openManaged(lease)){
                ManagedVerifiedPoseSourceTest.await(world,handle);
                try(var context=world.bindManagedLocalContext(NAME,registry);var source=context.reservePose(APPROVED)){
                    check(source.savedPose().position().orElseThrow().equals(FINAL)&&source.savedPose().rotation().orElseThrow().equals(LOOK),"cold actual player pose source did not reopen");
                }
            }
            var after=ManagedRuntimeLease.physicalRows(region(root),A,HALO);check(after.keySet().equals(physical.keySet()),"managed movement changed physical slots");for(var row:physical.entrySet())check(Arrays.equals(row.getValue(),after.get(row.getKey())),"managed spectator movement changed physical FULL "+row.getKey());
            System.out.println("actual verified managed original Survival dry movement and native wall correction across two resident centers / 30 exact physical FULLs, 5 forget packets and native ACKs / durable pose-only primary+backup and cold source readmission / unsafe airborne movement and unsupported ground gap refused");
        }finally{try(var paths=Files.walk(tmp)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
    }
}
