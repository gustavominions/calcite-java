package calcite.world;

import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.runtime.BoundedPlayTranscript;
import calcite.runtime.PlayOptionsAudience;
import calcite.wire.LoginPackets;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayJoinBootstrap;
import calcite.wire.PlayMovementPackets;
import calcite.wire.PlayPlayerAbilitiesRequest;
import calcite.wire.ProtocolException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import static calcite.wire.PlayJoinPackets.GameMode.*;
import static calcite.world.SavedPlayClientOptionsTcpTest.*;
import static calcite.world.SavedWorldTcpAdmissionTest.*;

public final class SavedFlightInputTcpTest {
    private static final LoginPackets.Profile FLYER=new LoginPackets.Profile(new UUID(530,1),"FlightOwner",List.of());
    private static final LoginPackets.Profile WALKER=new LoginPackets.Profile(new UUID(530,2),"GroundOwner",List.of());
    private static final LoginPackets.Profile DISABLED=new LoginPackets.Profile(new UUID(530,3),"UnboundOwner",List.of());
    private static final Vec3 HIGHER=new Vec3(ORIGIN.x(),ORIGIN.y()+30,ORIGIN.z());
    private static final Vec3 TOO_HIGH=new Vec3(ORIGIN.x(),ORIGIN.y()+60,ORIGIN.z());

    public static void main(String[] args)throws Exception{
        String snapshot=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(snapshot==null){System.out.println("Saved flight TCP fixture skipped: requires verified local registry export");return;}
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(snapshot));
        Path root=Files.createTempDirectory("calcite-saved-flight-input");
        try{
            seed(root,Map.of(FLYER,new SavedActor(CREATIVE,.5f),WALKER,new SavedActor(SURVIVAL,.05f),
                    DISABLED,new SavedActor(CREATIVE,.05f)));
            var before=bytesByRelativePath(root);
            run(root,registry);
            checkSavedBytes(root,before);
            System.out.println("Saved flight ingress: encrypted TCP, gated raw flight requests, 30-block authorized flight, no echo or cross-peer grants, default and malformed paths closed.");
        }finally{
            try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }

    private static void run(Path root,PinnedVanillaRegistrySnapshot registry)throws Exception{
        var disk=feed(root);
        var stop=new AtomicBoolean();
        var clock=new AtomicLong();
        byte[] edge=disk.read(EDGE).orElseThrow().encode();
        try(var world=SavedWorldStart.open(root);var server=new ServerSocket();
            var flyerSocket=new Socket();var walkerSocket=new Socket();var disabledSocket=new Socket();
            var ownerPool=Executors.newSingleThreadExecutor();var network=Executors.newVirtualThreadPerTaskExecutor();
            var storage=Executors.newFixedThreadPool(2)){
            server.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(),0));server.setSoTimeout(10000);
            var unusedAudience=new PlayOptionsAudience();
            var flyer=new Peer(world,registry,disk,unusedAudience,FLYER,WALKER,401,false,false,true);
            var walker=new Peer(world,registry,disk,unusedAudience,WALKER,FLYER,402,false,false,true);
            var disabled=new Peer(world,registry,disk,unusedAudience,DISABLED,FLYER,403,false,false,false);
            var peers=List.of(flyer,walker,disabled);
            var owner=ownerPool.submit(()->{
                try{while(!stop.get()){
                    long now=clock.get();
                    for(var peer:peers)peer.tick(now);
                    Thread.sleep(2);
                }}finally{
                    for(var peer:peers){peer.play.shutdownOnCoordinator();peer.bridge.shutdownOnCoordinator();}
                }
                return null;
            });
            try{
                var a=network.submit(()->flyer.accept(server,storage));
                var clientA=start(flyerSocket,server,flyer,edge,CREATIVE);
                var b=network.submit(()->walker.accept(server,storage));
                var clientB=start(walkerSocket,server,walker,edge,SURVIVAL);
                var c=network.submit(()->disabled.accept(server,storage));
                var clientC=start(disabledSocket,server,disabled,edge,CREATIVE);
                until(()->loaded(flyer)&&loaded(walker)&&loaded(disabled));
                exact(flyer,new AuthoritativeMovement.Abilities(false,true,.5f));
                exact(walker,AuthoritativeMovement.Abilities.SURVIVAL);

                clientA.send(new PlayPlayerAbilitiesRequest(255).encode());
                clientB.send(new PlayPlayerAbilitiesRequest(255).encode());
                // Owner-observable ordered marker for B: it proves the prior flags were handled despite no reply.
                clientB.send(PlayMovementPackets.write(new PlayMovementPackets.Rotation(51,0,1)));
                until(()->flying(flyer)&&walker.afterMovement.get().facing().yaw()==51);
                exact(flyer,new AuthoritativeMovement.Abilities(true,true,.5f));
                exact(walker,AuthoritativeMovement.Abilities.SURVIVAL);
                require(!flyer.afterMovement.get().awaitingTeleport(),"flight itself must not trigger teleport");

                clock.set(15000);
                equal(endAtKeepAlive(clientA).size(),0);
                equal(endAtKeepAlive(clientB).size(),0); // no direct ability echo to sender or peer
                equal(endAtKeepAlive(clientC).size(),0);

                clientA.send(PlayMovementPackets.write(new PlayMovementPackets.Position(HIGHER.x(),HIGHER.y(),HIGHER.z(),0)));
                clientA.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                until(()->flyer.afterMovement.get().position().equals(HIGHER));
                require(!flyer.afterMovement.get().awaitingTeleport(),"authorized elevated speed should accept a 30-block flight");
                exact(flyer,new AuthoritativeMovement.Abilities(true,true,.5f));
                clientA.send(new PlayPlayerAbilitiesRequest(253).encode()); // all bits except requested-flight bit
                until(()->!flying(flyer));
                exact(flyer,new AuthoritativeMovement.Abilities(false,true,.5f));
                clientA.send(PlayMovementPackets.write(new PlayMovementPackets.Position(TOO_HIGH.x(),TOO_HIGH.y(),TOO_HIGH.z(),0)));
                clientA.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                byte[] warp=clientA.read();
                equal(name(warp),"player_position");
                var correction=PlayJoinBootstrap.readPosition(warp);
                equal(new Vec3(correction.x(),correction.y(),correction.z()),HIGHER);
                require(flyer.afterMovement.get().awaitingTeleport(),"30-block nonflying move corrected");

                clientC.send(new PlayPlayerAbilitiesRequest(2).encode());
                until(()->disabled.close.get()!=null);
                equal(disabled.close.get().reason(),BoundedPlayTranscript.CloseReason.REJECTED_PACKET);
                bad(c); // trusted mayFly does not imply the server owner opted into the route
                clientA.send(new byte[]{(byte)PlayPlayerAbilitiesRequest.ID,2,0});
                until(()->flyer.close.get()!=null);
                equal(flyer.close.get().reason(),BoundedPlayTranscript.CloseReason.REJECTED_PACKET);
                exact(flyer,new AuthoritativeMovement.Abilities(false,true,.5f));
                bad(a);
                clientB.send(PlayMovementPackets.write(new PlayMovementPackets.Rotation(69,0,1)));
                until(()->walker.afterMovement.get().facing().yaw()==69);
                exact(walker,AuthoritativeMovement.Abilities.SURVIVAL);
                walkerSocket.shutdownOutput();
                until(()->walker.close.get()!=null);
                equal(walker.close.get().reason(),BoundedPlayTranscript.CloseReason.PEER_EOF);
                equal(b.get(6,TimeUnit.SECONDS).profile(),WALKER);
            }finally{stop.set(true);owner.get(8,TimeUnit.SECONDS);}
        }
    }

    private static boolean loaded(Peer p){
        var s=p.afterMovement.get();
        return s!=null&&s.loaded()&&!s.awaitingTeleport();
    }
    private static boolean flying(Peer p){return p.afterMovement.get().profile().abilities().flying();}
    private static void exact(Peer p,AuthoritativeMovement.Abilities expected){equal(p.afterMovement.get().profile().abilities(),expected);}
    private static void bad(java.util.concurrent.Future<?> lease)throws Exception{
        try{lease.get(6,TimeUnit.SECONDS);throw new AssertionError("unauthorized packet succeeded");}
        catch(ExecutionException rejected){require(rejected.getCause() instanceof ProtocolException,"unexpected lease failure");}
    }
}
