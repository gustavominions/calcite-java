package calcite.world;

import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.net.Socket;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual direct-local verified spectator on an existing private managed
 * realm. Exact world name and pinned dimension type, native local metadata,
 * twenty-five held physical FULL packets and actual acknowledgement owner.
 * No normal public PLAY, movement, new tickets or player save. */
public final class ManagedVerifiedPlayPreviewTest {
    private static final String NAME="local:verified_pose",TYPE="minecraft:overworld";
    private static final UUID APPROVED=new UUID(31,72),FOREIGN=new UUID(31,73),SESSION=new UUID(31,74);
    private static final LoginPackets.Profile PROFILE=new LoginPackets.Profile(APPROVED,"Alex",List.of());
    private static final ChunkPos AT=new ChunkPos(2,2);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final CompoundTag DESC=new CompoundTag(Map.of("seed",new LongTag(0),"dimension_type",new StringTag(TYPE),"generator",new StringTag(TYPE)));
    private static final Set<ChunkPos> HALO=Set.copyOf(new PlayerChunkView.View(AT,1).chunks());
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    @FunctionalInterface interface Action{void run()throws IOException;}
    private static void refused(Action task,String message)throws IOException{
        try{task.run();throw new AssertionError("missing refusal "+message);}catch(IOException failure){check(failure.toString().contains(message),failure.toString());}
    }
    private record Viewer(int entity,int chunks){}
    private static CompletableFuture<Viewer> client(PreparedCohortListener listener,PinnedVanillaRegistrySnapshot registry,Map<ChunkPos,byte[]> expected,boolean move){
        var result=new CompletableFuture<Viewer>();Thread.ofVirtual().start(()->{
            try(var socket=new Socket()){
                socket.connect(listener.boundAddress());socket.setSoTimeout(12000);var client=new SavedWorldTcpAdmissionTest.Client(socket);
                client.configure(PROFILE,listener.boundAddress().getPort(),FOREIGN,SESSION,false);
                check(Arrays.equals(client.read(),ConfigurationPackets.finish()),"actual managed CONFIG finish missing");client.send(ConfigurationPackets.acceptedFinish());
                var seen=new HashSet<ChunkPos>();boolean login=false,permission=false,identity=false,time=false,spawn=false,teleport=false,loaded=false,abilities=false,difficulty=false,batch=false;
                int batchCount=0,entity=-1;
                for(int i=0;i<512;i++){
                    byte[] body=client.next();if(body==null){
                        check(login&&permission&&identity&&time&&spawn&&teleport&&loaded&&abilities&&difficulty,"incomplete actual managed PLAY presentation");
                        if(!move)check(seen.equals(expected.keySet())&&!batch,"exact 25 managed FULL stream incomplete "+seen.size());
                        result.complete(new Viewer(entity,seen.size()));return;
                    }
                    String name=PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(body).varInt());
                    switch(name){
                        case "login"->{
                            check(!login,"duplicate managed login");var l=PlayJoinPackets.readLogin(body);entity=l.entityId();
                            check(entity>0&&l.onlineMode()&&!l.enforcesSecureChat()&&l.dimensions().equals(List.of(NAME))&&l.spawn().dimension().equals(NAME)&&
                                    l.spawn().dimensionType()==registry.networkId("minecraft:dimension_type",TYPE).orElseThrow()&&l.spawn().mode()==PlayJoinPackets.GameMode.SPECTATOR&&
                                    !l.spawn().flat()&&l.spawn().seaLevel()==63&&l.chunkRadius()==1,"managed native dimension identity/metadata differs: "+l);login=true;
                        }
                        case "change_difficulty"->{check(PlayJoinPackets.readDifficulty(body).difficulty()==PlayJoinPackets.Difficulty.EASY,"managed local difficulty differs");difficulty=true;}
                        case "player_abilities"->{check(PlayJoinPackets.readAbilities(body).equals(PlayJoinPackets.Abilities.of(PlayJoinPackets.GameMode.SPECTATOR)),"managed preview abilities differ");abilities=true;}
                        case "entity_event"->{var e=PlayJoinBootstrap.readEntityEvent(body);check(e.entityId()==entity&&e.event()==24,"managed spectator permission elevated");permission=true;}
                        case "player_info_update"->{for(var row:PlayPlayerListPacket.readUpdate(body).entries())check(row.id().equals(APPROVED)&&row.name().equals(PROFILE.name()),"managed local player identity differs");identity=true;}
                        case "set_time"->{var t=PlayLevelInfoPackets.readTime(body);check(t.gameTime()==100&&t.clocks().stream().anyMatch(c->c.id()==registry.networkId("minecraft:world_clock",TYPE).orElseThrow()&&c.totalTicks()==600),"managed local clock differs "+t);time=true;}
                        case "set_default_spawn_position"->{var s=PlayLevelInfoPackets.readSpawn(body);check(s.pos().dimension().equals(NAME)&&s.pos().pos().equals(new BlockPos(40,81,40))&&s.yaw()==30&&s.pitch()==12,"managed private anchor substituted root spawn");spawn=true;}
                        case "player_position"->{var p=PlayJoinBootstrap.readPosition(body);check(!teleport&&p.x()==40.5&&p.y()==81&&p.z()==40.5&&p.yaw()==30&&p.pitch()==12&&p.relativeFlags()==0,"managed saved position differs");
                            SavedWorldTcpAdmissionTest.ack(client,p);teleport=true;client.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));loaded=true;
                            if(move)client.send(PlayMovementPackets.write(new PlayMovementPackets.PositionRotation(41.5,81,40.5,30,12,1)));
                        }
                        case "chunk_batch_start"->{check(!batch,"nested managed batch");batch=true;batchCount=0;}
                        case "level_chunk_with_light"->{var chunk=ChunkPacket.decode(body);check(batch&&seen.add(chunk.position())&&Arrays.equals(body,expected.get(chunk.position())),"managed physical FULL bytes differ at "+chunk.position());batchCount++;}
                        case "chunk_batch_finished"->{check(batch&&batchCount==PlayWorldPackets.readBatchFinish(body),"managed batch count differs");batch=false;if(!move)client.send(PlayWorldPackets.writeBatchAcknowledged(64));}
                        default->{}
                    }
                }
                throw new AssertionError("managed PLAY exceeded bounded packet budget");
            }catch(Throwable failure){result.completeExceptionally(failure);}
        });return result;
    }
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));Path tmp=Files.createTempDirectory("managed-verified-play"),root=tmp.resolve("world"),journal=tmp.resolve("journal");
        try{
            Path fixture=args.length==1?Path.of(args[0]):tmp.resolve("fixture");if(args.length==0)ManagedAdoptedOverworldRuntimeTest.main(new String[]{"prepare",fixture.toString()});
            ManagedVerifiedPoseSourceTest.setup(root,assets,fixture);Path primary=root.resolve("players/data/"+APPROVED+".dat"),backup=root.resolve("players/data/"+APPROVED+".dat_old");byte[] p=Files.readAllBytes(primary),b=Files.readAllBytes(backup);
            Path region=root.resolve("dimensions/local/verified_pose/region");var physical=ManagedRuntimeLease.physicalRows(region,AT,HALO);var packets=new LinkedHashMap<ChunkPos,byte[]>();
            for(var row:physical.entrySet())packets.put(row.getKey(),SavedChunkFeed.decodeStock(ChunkNbtDocument.read(row.getValue()),BOUNDS).packet().encode());
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));var calls=new AtomicInteger();
            var verifier=new LoginConfigurationSession((name,hash,ip)->{check(name.equals(PROFILE.name())&&ip.isLoopbackAddress()&&!hash.isEmpty(),"actual managed local verifier transport");calls.incrementAndGet();return Optional.of(PROFILE);},LoginConfigurationSession.Configuration.fromPinnedVanilla(registry,"managed local preview"),SESSION,32,true);
            try(var save=SavedWorldStart.openWithPlayerPoseContinuity(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=ManagedVerifiedPoseSourceTest.world(save,assets);var handle=world.openManaged(lease)){
                ManagedVerifiedPoseSourceTest.await(world,handle);
                try(var context=world.bindManagedLocalContext(NAME,registry);var listener=PreparedCohortListener.bind(PreparedLoopbackLauncher.Family.IPV4,0,5000,5000,2)){
                    Viewer first;
                    try(var pose=context.reservePose(APPROVED)){
                        var peer=client(listener,registry,packets,false);check(context.serveVerifiedPreview(listener.accept(),verifier,pose).profile().equals(PROFILE),"managed preview verifier identity differs");
                        first=peer.get(12,TimeUnit.SECONDS);check(first.chunks()==25,"actual managed preview packet count differs");refused(pose::verify,"retired");
                    }
                    try(var pose=context.reservePose(APPROVED)){
                        var peer=client(listener,registry,packets,true);refused(()->context.serveVerifiedPreview(listener.accept(),verifier,pose),"refuses gameplay input");var second=peer.get(12,TimeUnit.SECONDS);check(second.entity()==first.entity()+1,"managed spectator did not consume actual private monotonic entity IDs");refused(pose::verify,"retired");
                    }
                    try(var next=context.reservePose(APPROVED)){next.verify();}
                    check(calls.get()==2,"actual verifier not used for both scoped connections");
                }
                check(handle.ready()&&!save.realms().stream().anyMatch(r->r.name().equals(NAME)),"managed preview damaged holder or exposed ordinary realm");
            }
            check(Arrays.equals(p,Files.readAllBytes(primary))&&Arrays.equals(b,Files.readAllBytes(backup)),"managed spectator changed physical player image");
            var after=ManagedRuntimeLease.physicalRows(region,AT,HALO);check(after.keySet().equals(physical.keySet()),"managed spectator changed physical slots");
            for(var row:physical.entrySet())check(Arrays.equals(row.getValue(),after.get(row.getKey())),"managed spectator changed physical FULL "+row.getKey());
            System.out.println("actual encrypted accepted-loopback managed spectator PLAY, exact managed world/type/sea/local clock/pose and 25 physical FULL bytes, real ACK owner, movement refusal and cleanup, no public realm or physical changes");
        }finally{try(var paths=Files.walk(tmp)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
    }
}
