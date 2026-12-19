package calcite.world;

import calcite.runtime.PlayerSaveFiles;
import calcite.runtime.PreparedCohortService;
import calcite.runtime.PreparedJoinPresentation;
import calcite.runtime.TickRate;
import calcite.test.StandaloneSkip;
import calcite.wire.*;
import java.io.EOFException;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Encrypted native loopback admissions against one saved-world cohort owner. */
public final class PreparedCohortTcpTest {
    private static final UUID A=new UUID(501,1), B=new UUID(501,8), SERVER=new UUID(33,44);
    private static final LoginPackets.Profile ALPHA=new LoginPackets.Profile(A,"CohortAlpha",List.of());
    private static final LoginPackets.Profile BETA=new LoginPackets.Profile(B,"CohortBeta",List.of());

    public static void main(String[] args)throws Exception {
        String export=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(export==null){StandaloneSkip.missing("CALCITE_TEST_REGISTRY_SNAPSHOT");return;}
        var registries=PinnedVanillaRegistrySnapshot.load(Path.of(export));
        Path root=Files.createTempDirectory("calcite-cohort-tcp-");
        try {
            SavedWorldStartTest.setUp(root);
            SavedWorldTcpAdmissionTest.addTerrain(root);
            var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            saves.save(B,saves.load(A).orElseThrow().data());
            exercise(root,registries);
            try(var reopened=SavedWorldStart.open(root)){
                SavedWorldTcpAdmissionTest.equal(reopened.metadata().name(),"Earlier world");
            }
            System.out.println("Prepared cohort TCP: two admissions, duplicate rejection, independent departure and reconnect");
        } finally {
            try(var paths=Files.walk(root)){
                for(var file:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(file);
            }
        }
    }

    private static void exercise(Path root,PinnedVanillaRegistrySnapshot registries)throws Exception {
        var stop=new AtomicBoolean();
        var players=new AtomicReference<List<PreparedCohortService.Player>>(List.of());
        var interaction=new AtomicReference<PreparedCohortService.Interaction>();
        var rate=new TickRate();
        var tab=new PlayRecipePackets.BookTab(false,false);
        var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),
                new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),
                new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var view=new PreparedJoinPresentation.OwnerView(new WireServer.Status(8,0,"Cohort fixture"),0,2,0,
                rate.snapshot(),recipes,effects,new PreparedOverworldEnvironment.Levels(0,0,0,0),
                new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),
                        PlayLevelInfoPackets.Stack.empty()));
        var policy=new PreparedCohortService.Policy("calcite-fixture",SERVER,32,true,rate,()->17L,4,2000,Duration.ofSeconds(5));
        var verifier=(LoginConfigurationSession.SessionVerifier)(name,digest,ip)->{
            SavedWorldTcpAdmissionTest.require(ip.isLoopbackAddress()&&digest.matches("[0-9A-V]{40}"),"invalid verifier transport");
            return List.of(ALPHA,BETA).stream().filter(p->p.name().equals(name)).findFirst();
        };
        try(var listener=PreparedCohortListener.bind(PreparedLoopbackLauncher.Family.IPV4,0,200,30000,4);
            var service=Executors.newSingleThreadExecutor()) {
            var address=listener.boundAddress();
            var observer=new PreparedCohortService.AfterTick(){
                public boolean continuePlaying(long tick,List<PreparedCohortService.Player> current){
                    players.set(current);return !stop.get();
                }
                public void interacted(PreparedCohortService.Interaction event){interaction.set(event);}
            };
            var drive=service.submit(()->PreparedCohortService.run(listener,root,registries,verifier,policy,
                    (ack,placed)->view,observer));
            try(var a=new Socket();var b=new Socket();var duplicate=new Socket();var reconnect=new Socket()) {
                try {
                    a.connect(address);a.setSoTimeout(20000);
                    var first=join(a,ALPHA,address.getPort());
                    SavedWorldTcpAdmissionTest.until(()->contains(players.get(),A));
                    b.connect(address);b.setSoTimeout(20000);
                    var second=join(b,BETA,address.getPort());
                    SavedWorldTcpAdmissionTest.require(first.entity()!=second.entity(),"entity IDs overlap");
                    SavedWorldTcpAdmissionTest.until(()->contains(players.get(),A)&&contains(players.get(),B));
                    observePeer(first,B,second.entity());
                    observePeer(second,A,first.entity());
                    var moved=new calcite.game.Vec3(-.5,64,-.4);
                    SavedWorldTcpAdmissionTest.move(first.client(),moved,16,7);
                    boolean synced=false;
                    for(int i=0;i<128&&!synced;i++){
                        byte[] packet=second.readAndObserve();
                        if(name(packet).equals("entity_position_sync")&&PlayEntityPackets.read(packet) instanceof PlayEntityPackets.Sync sync
                                &&sync.entity()==first.entity()&&sync.path() instanceof PlayEntityPackets.LinearPosition position){
                            var p=position.position();
                            synced=Math.abs(p.x()-moved.x())<1e-7&&Math.abs(p.y()-moved.y())<1e-7&&Math.abs(p.z()-moved.z())<1e-7;
                        }
                    }
                    SavedWorldTcpAdmissionTest.require(synced,"other peer did not receive accepted movement");
                    first.client().send(new PacketWriter().varInt(PacketRegistry.id(MinecraftProtocol.State.PLAY,
                            PacketRegistry.Direction.SERVERBOUND,"attack")).varInt(second.entity()).toByteArray());
                    SavedWorldTcpAdmissionTest.until(()->interaction.get()!=null);
                    SavedWorldTcpAdmissionTest.equal(interaction.get().source().id(),A);
                    SavedWorldTcpAdmissionTest.equal(interaction.get().target().id(),B);
                    SavedWorldTcpAdmissionTest.equal(interaction.get().request().kind(),PlayPeerInteraction.Kind.ATTACK);

                    duplicate.connect(address);duplicate.setSoTimeout(20000);
                    var rejected=new SavedWorldTcpAdmissionTest.Client(duplicate);
                    rejected.configure(ALPHA,address.getPort(),A,SERVER);
                    try {
                        rejected.read();
                        throw new AssertionError("duplicate UUID received configuration finish");
                    } catch(EOFException expected) { /* reservation refused before finish */ }
                    SavedWorldTcpAdmissionTest.until(()->contains(players.get(),A)&&contains(players.get(),B));

                    a.shutdownOutput();
                    Path backup=root.resolve("players/data/"+A+".dat_old");
                    SavedWorldTcpAdmissionTest.until(()->Files.exists(backup)&&!contains(players.get(),A)&&contains(players.get(),B));
                    reconnect.connect(address);reconnect.setSoTimeout(20000);
                    var third=join(reconnect,ALPHA,address.getPort());
                    SavedWorldTcpAdmissionTest.require(third.entity()!=first.entity()&&third.entity()!=second.entity(),"reconnect reused a live entity ID");
                    SavedWorldTcpAdmissionTest.until(()->contains(players.get(),A)&&contains(players.get(),B));
                    b.shutdownOutput();reconnect.shutdownOutput();
                    SavedWorldTcpAdmissionTest.until(()->!contains(players.get(),A)&&!contains(players.get(),B));
                } finally { stop.set(true); }
            } finally {
                stop.set(true);
                var result=drive.get(20,TimeUnit.SECONDS);
                SavedWorldTcpAdmissionTest.require(result.exits().stream().filter(e->e.saved()&&e.failure().isEmpty()).count()==3,
                        "three verified Play sessions must save independently");
                SavedWorldTcpAdmissionTest.require(result.exits().stream().anyMatch(e->!e.saved()&&e.failure().isPresent()),
                        "duplicate must be recorded as a failed admission");
            }
        }
    }

    private static boolean contains(List<PreparedCohortService.Player> players,UUID id){
        return players.stream().anyMatch(p->p.id().equals(id)&&p.motion().loaded()&&!p.motion().awaitingTeleport());
    }

    private record Peer(SavedWorldTcpAdmissionTest.Client client,int entity,Set<UUID> tabs,Set<Integer> spawned){
        byte[] readAndObserve()throws Exception {
            var packet=client.read();observe(packet,tabs,spawned);return packet;
        }
    }

    private static String name(byte[] packet)throws Exception {
        return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,
                new PacketReader(packet).varInt());
    }

    private static void observe(byte[] packet,Set<UUID> tabs,Set<Integer> spawned)throws Exception {
        switch(name(packet)){
            case "player_info_update" -> PlayPlayerListPacket.readUpdate(packet).entries().forEach(e->tabs.add(e.id()));
            case "add_entity" -> {
                if(PlayEntityPackets.read(packet) instanceof PlayEntityPackets.Spawn spawn)spawned.add(spawn.entity());
            }
            default -> {}
        }
    }

    private static void observePeer(Peer viewer,UUID target,int entity)throws Exception {
        for(int i=0;i<128&&(!viewer.tabs().contains(target)||!viewer.spawned().contains(entity));i++)viewer.readAndObserve();
        SavedWorldTcpAdmissionTest.require(viewer.tabs().contains(target)&&viewer.spawned().contains(entity),
                "peer tab and entity must be visible");
    }

    private static Peer join(Socket socket,LoginPackets.Profile profile,int port)throws Exception {
        var client=new SavedWorldTcpAdmissionTest.Client(socket);
        client.configure(profile,port,profile.id(),SERVER);
        SavedWorldTcpAdmissionTest.require(java.util.Arrays.equals(client.read(),ConfigurationPackets.finish()),"configuration finish");
        client.send(ConfigurationPackets.acceptedFinish());
        int entity=-1;boolean positioned=false;
        var tabs=new HashSet<UUID>();var spawned=new HashSet<Integer>();
        for(int i=0;i<128;i++) {
            byte[] packet=client.read();
            String name=name(packet);
            observe(packet,tabs,spawned);
            switch(name) {
                case "login" -> entity=PlayJoinPackets.readLogin(packet).entityId();
                case "player_position" -> {
                    var position=PlayJoinBootstrap.readPosition(packet);
                    SavedWorldTcpAdmissionTest.ack(client,position);
                    client.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
                    positioned=true;
                }
                case "chunk_batch_finished" -> {
                    PlayWorldPackets.readBatchFinish(packet);
                    client.send(PlayWorldPackets.writeBatchAcknowledged(30));
                    SavedWorldTcpAdmissionTest.require(entity>0&&positioned,"chunk sent before join");
                    return new Peer(client,entity,tabs,spawned);
                }
                default -> {}
            }
        }
        throw new AssertionError("initial chunk batch did not arrive");
    }
}
