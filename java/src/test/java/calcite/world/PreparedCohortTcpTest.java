package calcite.world;

import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.runtime.PlayerSaveFiles;
import calcite.runtime.SavedPlayerPosition;
import calcite.wire.NbtCodec.*;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Encrypted native loopback admissions against one saved-world cohort owner. */
public final class PreparedCohortTcpTest {
    private static final UUID A=new UUID(501,1), B=new UUID(501,8), C=new UUID(501,9), SERVER=new UUID(33,44);
    private static final Vec3 A_START=new Vec3(8.5,64,8.5), B_START=new Vec3(8.5,64,8.75),
            A_MOVED=new Vec3(8.6,64,8.5), A_CANCELLED=new Vec3(8.7,64,8.5), C_MOVED=new Vec3(9.625,64,8.5);
    private static final LoginPackets.Profile ALPHA=new LoginPackets.Profile(A,"CohortAlpha",List.of());
    private static final LoginPackets.Profile BETA=new LoginPackets.Profile(B,"CohortBeta",List.of());

    private static final LoginPackets.Profile GAMMA=new LoginPackets.Profile(C,"CohortGamma",List.of());

    private static final byte[] ICON=java.util.HexFormat.of().parseHex("89504e470d0a1a0a0000000d4948445200000040000000400806");
    private static final String MOTD="um mundo §a / ☀";
    private static final String CONTACT="operators@example.invalid";

    public static void main(String[] args)throws Exception {
        String export=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(export==null){StandaloneSkip.missing("CALCITE_TEST_REGISTRY_SNAPSHOT");return;}
        var registries=PinnedVanillaRegistrySnapshot.load(Path.of(export));
        Path root=Files.createTempDirectory("calcite-cohort-tcp-");
        try {
            SavedWorldStartTest.setUp(root);
            var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            savedPlayer(saves,A,A_START);
            savedPlayer(saves,B,B_START);
            savedPlayer(saves,C,new Vec3(9.5,64,8.5));
            Files.deleteIfExists(root.resolve("players/data/"+A+".dat_old"));
            Files.write(root.resolve("icon.png"),ICON);
            exercise(root,registries,false,true);
            checkStored(saves,A,A_MOVED,16,7);
            checkStored(saves,B,B_START,0,0);
            checkStored(saves,C,C_MOVED,25,3);
            for(var id:List.of(A,B,C))
                SavedWorldTcpAdmissionTest.require(Files.size(root.resolve("players/stats/"+id+".json"))>0,
                        "missing statistics after a verified save for "+id);
            exercise(root,registries,true,true);
            exercise(root,registries,true,false);
            checkStored(saves,A,A_MOVED,16,7);
            checkStored(saves,B,B_START,0,0);
            try(var reopened=SavedWorldStart.open(root)){
                SavedWorldTcpAdmissionTest.equal(reopened.metadata().name(),"Earlier world");
            }
            System.out.println("Prepared cohort TCP: three admissions, two movement recipients, move veto, independent saves and warm/cold reconnect");
        } finally {
            try(var paths=Files.walk(root)){
                for(var file:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(file);
            }
        }
    }

    private static void savedPlayer(PlayerSaveFiles saves,UUID id,Vec3 pos)throws Exception {
        saves.save(id,PlayerSaveFiles.withPose(new CompoundTag(Map.of("fixture_owner",new StringTag(id.toString()),
                "SelectedItemSlot",new IntTag(5),"Inventory",new ListTag(10,List.of(
                        new CompoundTag(Map.of("Slot",new ByteTag((byte)5),"count",new IntTag(3),
                                "id",new StringTag("minecraft:stone"))))))),
                "minecraft:overworld",new SavedPlayerPosition.Position(pos.x(),pos.y(),pos.z()),
                id.equals(A)?new SavedPlayerPosition.Rotation(Float.NEGATIVE_INFINITY,30):new SavedPlayerPosition.Rotation(0,0)));
    }

    private static void checkStored(PlayerSaveFiles saves,UUID id,Vec3 expected,float yaw,float pitch)throws Exception {
        var saved=saves.load(id).orElseThrow();
        SavedWorldTcpAdmissionTest.equal(saved.from(),PlayerSaveFiles.From.CURRENT);
        var pose=SavedPlayerPosition.read(saved.data());
        SavedWorldTcpAdmissionTest.equal(pose.position(),Optional.of(new SavedPlayerPosition.Position(expected.x(),expected.y(),expected.z())));
        SavedWorldTcpAdmissionTest.equal(pose.rotation(),Optional.of(new SavedPlayerPosition.Rotation(yaw,pitch)));
        SavedWorldTcpAdmissionTest.equal(saved.data().children().get("fixture_owner"),new StringTag(id.toString()));
        SavedWorldTcpAdmissionTest.equal(saved.data().children().get("SelectedItemSlot"),new IntTag(5));
        var stock=(ListTag)saved.data().children().get("Inventory");
        SavedWorldTcpAdmissionTest.equal(stock.elements().size(),1);
        var item=(CompoundTag)stock.elements().getFirst();
        SavedWorldTcpAdmissionTest.equal(item.children().get("count"),new IntTag(3));
        SavedWorldTcpAdmissionTest.equal(item.children().get("id"),new StringTag("minecraft:stone"));
    }

    private static void exercise(Path root,PinnedVanillaRegistrySnapshot registries,boolean cold,boolean enabled)throws Exception {
        var stop=new AtomicBoolean();
        var players=new AtomicReference<List<PreparedCohortService.Player>>(List.of());
        var interaction=new AtomicReference<PreparedCohortService.Interaction>();
        var cancellation=new AtomicBoolean();
        Path data=root.resolve("players/data");
        byte[] originalA=Files.readAllBytes(data.resolve(A+".dat")),originalB=Files.readAllBytes(data.resolve(B+".dat"));
        var rate=new TickRate();
        var tab=new PlayRecipePackets.BookTab(false,false);
        var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),
                new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),
                new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var props=new calcite.config.OrderedProperties();
        props.set("motd",MOTD);props.set("status-contact-details",CONTACT);
        props.set("hide-online-players",Boolean.toString(cold));props.set("enable-status",Boolean.toString(enabled));
        props.set("enable-legacy-status",Boolean.toString(!cold||!enabled));
        var listing=StockServerList.load(props,root.resolve("settings"),root,4,false,issue->{throw new AssertionError(issue);});
        var view=new PreparedJoinPresentation.OwnerView(listing.initial(),0,2,0,
                rate.snapshot(),recipes,effects,new PreparedOverworldEnvironment.Levels(0,0,0,0),
                new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),
                        PlayLevelInfoPackets.Stack.empty()));
        var policy=new PreparedCohortService.Policy("calcite-fixture",SERVER,32,true,rate,()->17L,4,2000,Duration.ofSeconds(5));
        var verifier=(LoginConfigurationSession.SessionVerifier)(name,digest,ip)->{
            SavedWorldTcpAdmissionTest.require(ip.isLoopbackAddress()&&digest.matches("[0-9A-V]{40}"),"invalid verifier transport");
            return List.of(ALPHA,BETA,GAMMA).stream().filter(p->p.name().equals(name)).findFirst();
        };
        var roster=new StockStatusRoster(listing.initial(),listing.hidden());
        try(var listener=PreparedCohortListener.bind(new java.net.InetSocketAddress("127.0.0.1",0),200,30000,4,
                roster,listing,32,true);
            var service=Executors.newSingleThreadExecutor()) {
            var address=listener.boundAddress();
            var group=List.of(new PlayChatPresentation.SystemMessage(new StringTag("short"),false).encode(),
                    new PlayChatPresentation.SystemMessage(new StringTag("shared ".repeat(300)),false).encode());
            var particle=new PlayParticlePackets.Particle(PlayParticlePackets.Type.FLAME,PlayParticlePackets.Simple.INSTANCE);
            var visibleFx=new PlayParticlePackets.Update(particle,false,false,40.4999,64.5,8.5,0,0,0,0,0,0,1,
                    PlayParticlePackets.Randomization.DEFAULT).encode();
            var filteredFx=new PlayParticlePackets.Update(particle,false,false,40.5,64.5,8.5,0,0,0,0,0,0,2,
                    PlayParticlePackets.Randomization.DEFAULT).encode();
            var observer=new PreparedCohortService.AfterTick(){
                private PreparedCohortService.PluginWorldMessages fx;
                public void bindPluginMessages(PreparedCohortService.PluginMessages sink){
                    fx=(PreparedCohortService.PluginWorldMessages)sink;
                }
                @Override public int operatorLevel(UUID id){return id.equals(B)?2:0;}
                @Override public PlayCommandSuggestions.Response suggestions(PreparedCohortService.Player player,
                        PlayCommandSuggestions.Request request) {
                    if(request.command().startsWith("/recipe "))return calcite.command.StockRecipeArguments.suggestions(
                            request,player.id().equals(A)?2:0,List.of("minecraft:oak_planks","minecraft:stone"))
                            .orElseGet(()->PlayCommandSuggestions.empty(request));
                    return new PlayCommandSuggestions.Response(request.id(),9,1,
                            player.id().equals(A)?List.of("quest"):List.of());
                }
                public Optional<List<byte[]>> command(PreparedCohortService.Player sender,String command,
                        List<PreparedCohortService.Player> current,PreparedCohortService.CommandAccess access)throws java.io.IOException {
                    if(command.equals("random roll 1..3")){
                        var result=calcite.runtime.StockRandomCommand.execute(command,0,true,new StringTag(sender.name()),
                                new calcite.runtime.StockRandomCommand.Access(){
                                    public Optional<SavedRandomSequences> sequences(){return Optional.empty();}
                                    public java.util.OptionalInt random(int bound){return java.util.OptionalInt.of(bound-1);}
                                    public void broadcast(List<byte[]> packets)throws java.io.IOException{access.broadcastSystem(packets);}
                                });
                        if(result.isEmpty())throw new AssertionError("stock roll command not handled");
                        access.notifyAdmins(sender.id(),message("admin reply",false));
                        access.broadcast(List.of(message("broadcast fence",true)));
                        return Optional.of(List.of(message("private reply",false),message("source fence",true)));
                    }
                    if(!command.equals("group"))return Optional.empty();
                    fx.particles("minecraft:the_nether",8.5,64.5,8.5,filteredFx);
                    fx.particles(sender.dimension(),40.5,64.5,8.5,filteredFx); // exactly 32 from both block centers
                    fx.particles(sender.dimension(),40.4999,64.5,8.5,visibleFx);
                    access.broadcast(group);
                    return Optional.of(List.of());
                }
                public boolean continuePlaying(long tick,List<PreparedCohortService.Player> current){
                    players.set(current);return !stop.get();
                }
                public void interacted(PreparedCohortService.Interaction event){interaction.set(event);}
                public boolean listensForMovement(boolean block){return !block;}
                public AuthoritativeMovement.Cancel cancelMovement(PreparedCohortService.Player player,AuthoritativeMovement.Proposed move){
                    if(player.id().equals(A)&&move.destination().equals(A_CANCELLED)){
                        cancellation.set(true);
                        return AuthoritativeMovement.Cancel.MOVE;
                    }
                    return AuthoritativeMovement.Cancel.NONE;
                }
            };
            var lifecycle=new ConnectionLifecycleFixture();
            var records=new PlayerEntityRecordFixture(cold);
            var runtime=new calcite.plugin.CalciteV1CohortRuntime(List.of(lifecycle.module(),records.module(),PlayChannelFixture.module("echo"),PlayChannelFixture.module("next")),root.resolve("plugins"),observer);
            var drive=service.submit(()->PreparedCohortService.run(listener,root,registries,verifier,policy,
                    (ack,placed)->view,runtime));
            try(var a=new Socket();var b=new Socket();var witness=new Socket();var duplicate=new Socket();var reconnect=new Socket()) {
                try {
                    // Consume a connection slot without creating a player (the two handle sequences now differ).
                    try(var unused=new Socket(address.getAddress(),address.getPort())){unused.shutdownOutput();}
                    a.connect(address);a.setSoTimeout(20000);
                    var first=join(a,ALPHA,address.getPort());
                    SavedWorldTcpAdmissionTest.until(()->contains(players.get(),A));
                    b.connect(address);b.setSoTimeout(20000);
                    var second=join(b,BETA,address.getPort());
                    SavedWorldTcpAdmissionTest.require(first.entity()!=second.entity(),"entity IDs overlap");
                    SavedWorldTcpAdmissionTest.until(()->contains(players.get(),A)&&contains(players.get(),B));
                    for(var peer:List.of(first,second)){
                        var raw=new byte[peer==first?32767:1];new java.util.Random(peer.entity()).nextBytes(raw);
                        peer.client().send(PlayChannelFixture.packet("lanes:absent",new byte[0]));
                        // A native NET response does not require a prior client channel announcement.
                        peer.client().send(PlayChannelFixture.packet("lanes:echo",raw));
                        for(int i=0;;i++){
                            if(i==128)throw new AssertionError("missing play custom payload");
                            var body=peer.readAndObserve();
                            if(!name(body).equals("custom_payload"))continue;
                            var reply=ConfigurationPackets.readCustomPayload(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,body);
                            SavedWorldTcpAdmissionTest.require(reply.channel().equals("lanes:echo")&&java.util.Arrays.equals(raw,reply.bytes()),"play payload crossed sockets or changed");
                            break;
                        }
                    }
                    observePeer(first,B,second.entity());
                    observePeer(second,A,first.entity());
                    float firstYaw=first.initial().yaw();
                    SavedWorldTcpAdmissionTest.require(firstYaw>=0&&firstYaw<360,"nonfinite saved yaw reached Play");
                    checkJoin(first,cold?A_MOVED:A_START,cold?16:firstYaw,cold?7:30);
                    var paired=second.spawned().get(first.entity());
                    SavedWorldTcpAdmissionTest.equal(paired.yaw(),PlayEntityPackets.packDegrees(firstYaw));
                    SavedWorldTcpAdmissionTest.equal(paired.headYaw(),paired.yaw());
                    SavedWorldTcpAdmissionTest.equal(paired.pitch(),PlayEntityPackets.packDegrees(first.initial().pitch()));
                    checkJoin(second,B_START,0,0);
                    SavedWorldTcpAdmissionTest.equal(second.hats().get(A),false);
                    for(int mask:new int[]{64,65,1,64})first.client().send(clientSkin(mask));
                    for(var viewer:List.of(first,second))for(boolean hat:new boolean[]{true,false,true})
                        expectHat(viewer,A,hat);
                    if(enabled)checkStatus(address,2,cold,0);else checkQuiet(address);
                    checkLegacy(address,enabled&&listing.legacyEnabled());
                    first.client().send(clientSkin(193,ConfigurationPackets.MainHand.LEFT,true));
                    var changed=List.of(new PlayEntityMetadata.Field(15,new PlayEntityMetadata.IntegerField(42,0)),
                            new PlayEntityMetadata.Field(16,new PlayEntityMetadata.Tiny((byte)193)));
                    for(var viewer:List.of(first,second))expectAppearance(viewer,first.entity(),changed);

                    var playAck=ConfigurationPackets.writeResourcePackReply(MinecraftProtocol.State.PLAY,
                            new ConfigurationPackets.ResourcePackReply(new UUID(0,7),ConfigurationPackets.ResourcePackAction.ACCEPTED));
                    var advertised="lanes:echo".getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    for(int turn=0;turn<2;turn++){
                        var receiver=turn==0?first:second;var silent=turn==0?second:first;
                        receiver.client().send(PlayChannelFixture.packet("minecraft:register",advertised));
                        silent.client().send(PlayChannelFixture.packet("minecraft:unregister",advertised));
                        receiver.client().send(playAck);silent.client().send(playAck);
                        for(int marker=1;marker<=3;marker++)expectChannel(receiver,new byte[]{(byte)marker});
                        // Its own immediate echo is a fence after the other connection's three deferred packets.
                        silent.client().send(PlayChannelFixture.packet("lanes:echo",new byte[]{-7}));
                        expectChannel(silent,new byte[]{-7});
                    }
                    SavedWorldTcpAdmissionTest.until(()->lifecycle.postChecks()==4);
                    var request=new PlayCommandSuggestions.Request(73,"/trigger q");
                    first.client().send(request.encode());second.client().send(request.encode());
                    for(var peer:List.of(first,second)) {
                        byte[] expected=new PlayCommandSuggestions.Response(73,9,1,
                                peer==first?List.of("quest"):List.of()).encode();
                        boolean seen=false;
                        for(int i=0;i<128&&!seen;i++) {
                            byte[] body=peer.readAndObserve();
                            if(!name(body).equals("command_suggestions"))continue;
                            SavedWorldTcpAdmissionTest.require(java.util.Arrays.equals(body,expected),"suggestion bytes differ");
                            seen=true;
                        }
                        SavedWorldTcpAdmissionTest.require(seen,"missing command suggestions");
                    }
                    var recipeRequest=new PlayCommandSuggestions.Request(74,"/recipe give @s oak");
                    first.client().send(recipeRequest.encode());second.client().send(recipeRequest.encode());
                    for(var peer:List.of(first,second)) {
                        var response=peer==first?new PlayCommandSuggestions.Response(74,16,3,List.of("minecraft:oak_planks")):
                                PlayCommandSuggestions.empty(recipeRequest);
                        boolean seen=false;
                        for(int i=0;i<128&&!seen;i++) {
                            byte[] body=peer.readAndObserve();
                            if(!name(body).equals("command_suggestions"))continue;
                            SavedWorldTcpAdmissionTest.require(java.util.Arrays.equals(body,response.encode()),"recipe suggestion permission differs");
                            seen=true;
                        }
                        SavedWorldTcpAdmissionTest.require(seen,"missing recipe suggestions");
                    }
                    first.client().send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("group")));
                    for(var peer:List.of(first,second)) {
                        int seen=0,particles=0;
                        for(int i=0;i<128&&seen<group.size();i++) {
                            byte[] body=peer.readAndObserve();
                            if(name(body).equals("level_particles")){
                                SavedWorldTcpAdmissionTest.require(java.util.Arrays.equals(body,visibleFx),"particle from wrong world/range");
                                particles++;continue;
                            }
                            if(!name(body).equals("system_chat"))continue;
                            SavedWorldTcpAdmissionTest.require(java.util.Arrays.equals(body,group.get(seen++)), "broadcast bytes or order");
                        }
                        SavedWorldTcpAdmissionTest.require(seen==group.size(),"missing shared play frame");
                        SavedWorldTcpAdmissionTest.require(particles==1,"expected one nearby plugin particle packet");
                    }
                    System.out.println("Shared Play: two encrypted peers observed one in-range particle and the ordered broadcast");
                    if(cold&&enabled)checkChatVisibility(first,second);
                    if(cold){
                        b.shutdownOutput();
                        SavedWorldTcpAdmissionTest.until(()->!contains(players.get(),B)&&contains(players.get(),A));
                        if(enabled)checkStatus(address,1,true,0);else checkQuiet(address);
                        a.shutdownOutput();
                        SavedWorldTcpAdmissionTest.until(()->!contains(players.get(),A)&&!contains(players.get(),B));
                        return;
                    }

                    SavedWorldTcpAdmissionTest.move(first.client(),A_CANCELLED,85,14);
                    for(int i=0;i<128;i++){
                        byte[] packet=first.readAndObserve();
                        if(!name(packet).equals("player_position"))continue;
                        var correction=PlayJoinBootstrap.readPosition(packet);
                        SavedWorldTcpAdmissionTest.equal(PlayEntityPackets.packDegrees(correction.yaw()),PlayEntityPackets.packDegrees(firstYaw));
                        checkPosition(correction,A_START,correction.yaw(),30);
                        SavedWorldTcpAdmissionTest.ack(first.client(),correction);
                        break;
                    }
                    SavedWorldTcpAdmissionTest.require(cancellation.get(),"prebound cancellation hook did not veto verified move");
                    SavedWorldTcpAdmissionTest.until(()->contains(players.get(),A));
                    witness.connect(address);witness.setSoTimeout(20000);
                    var other=join(witness,GAMMA,address.getPort());
                    SavedWorldTcpAdmissionTest.until(()->contains(players.get(),C));
                    observePeer(other,A,first.entity());
                    SavedWorldTcpAdmissionTest.equal(other.hats().get(A),true);
                    expectAppearance(other,first.entity(),changed);
                    checkStatus(address,3,false,1);
                    first.client().send(clientSkin(0,ConfigurationPackets.MainHand.RIGHT));
                    var defaults=List.of(new PlayEntityMetadata.Field(15,new PlayEntityMetadata.IntegerField(42,1)),
                            new PlayEntityMetadata.Field(16,new PlayEntityMetadata.Tiny((byte)0)));
                    for(var viewer:List.of(first,second,other)){
                        expectHat(viewer,A,false);
                        expectAppearance(viewer,first.entity(),defaults);
                    }
                    SavedWorldTcpAdmissionTest.move(first.client(),A_MOVED,16,7);
                    observeAcceptedMovement(second,first.entity());
                    observeAcceptedMovement(other,first.entity());
                    SavedWorldTcpAdmissionTest.move(other.client(),C_MOVED,25,3);
                    SavedWorldTcpAdmissionTest.until(()->players.get().stream().anyMatch(player->
                            player.id().equals(C)&&player.motion().position().equals(C_MOVED)));
                    witness.setSoLinger(true,0);
                    witness.close();
                    SavedWorldTcpAdmissionTest.until(()->!contains(players.get(),C));
                    checkStatus(address,2,false,0);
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
                    SavedWorldTcpAdmissionTest.require(java.util.Arrays.equals(originalA,Files.readAllBytes(backup)),"wrong first-player backup");
                    SavedWorldTcpAdmissionTest.require(java.util.Arrays.equals(originalB,Files.readAllBytes(data.resolve(B+".dat"))),
                            "peer save changed while still connected");
                    reconnect.connect(address);reconnect.setSoTimeout(20000);
                    var third=join(reconnect,ALPHA,address.getPort());
                    checkJoin(third,A_MOVED,16,7);
                    SavedWorldTcpAdmissionTest.equal(third.hats().get(A),false);
                    SavedWorldTcpAdmissionTest.require(third.entity()!=first.entity()&&third.entity()!=second.entity(),"reconnect reused a live entity ID");
                    SavedWorldTcpAdmissionTest.until(()->contains(players.get(),A)&&contains(players.get(),B));
                    b.shutdownOutput();reconnect.shutdownOutput();
                    SavedWorldTcpAdmissionTest.until(()->!contains(players.get(),A)&&!contains(players.get(),B));
                } finally { stop.set(true); }
            } finally {
                stop.set(true);
                var result=drive.get(20,TimeUnit.SECONDS);
                SavedWorldTcpAdmissionTest.equal(lifecycle.joined(),cold?2:4);
                SavedWorldTcpAdmissionTest.equal(records.joins(),cold?2:4);
                SavedWorldTcpAdmissionTest.require(result.exits().stream().filter(e->e.saved()&&e.failure().isEmpty()).count()==(cold?2:3),
                        "verified Play sessions must save independently: "+result.exits());
                if(!cold){
                    SavedWorldTcpAdmissionTest.require(result.exits().stream().anyMatch(e->e.player().equals(Optional.of(C))
                            &&e.saved()&&e.failure().isPresent()),"transport loss must retain the verified snapshot: "+result.exits());
                    SavedWorldTcpAdmissionTest.require(result.exits().stream().anyMatch(e->!e.saved()&&e.failure().isPresent()),
                            "duplicate must be recorded as a failed admission");
                }
            }
        }
    }

    private static void observeAcceptedMovement(Peer viewer,int entity)throws Exception {
        boolean synced=false;
        for(int i=0;i<128&&!synced;i++){
            byte[] packet=viewer.readAndObserve();
            switch(name(packet)){
                case "entity_position_sync" -> {
                    if(PlayEntityPackets.read(packet) instanceof PlayEntityPackets.Sync sync
                            &&sync.entity()==entity){
                        var p=switch(sync.path()){
                            case PlayEntityPackets.LinearPosition linear -> linear.position();
                            case PlayEntityPackets.SteppedPosition steps -> steps.steps().getLast().position();
                        };
                        synced=new Vec3(p.x(),p.y(),p.z()).equals(A_MOVED);
                    }
                }
                case "move_entity_pos","move_entity_pos_rot" -> {
                    if(PlayEntityPackets.read(packet) instanceof PlayEntityPackets.Delta delta&&delta.entity()==entity){
                        var offset=switch(delta.path()){
                            case PlayEntityPackets.LinearDelta linear -> linear.offset();
                            case PlayEntityPackets.SteppedDelta steps -> steps.steps().getFirst().offset();
                        };
                        synced=offset.x()==Math.round(A_MOVED.x()*4096)-Math.round(A_START.x()*4096)
                                &&offset.y()==0&&offset.z()==0;
                    }
                }
            }
        }
        SavedWorldTcpAdmissionTest.require(synced,"other peer did not receive accepted movement");
    }

    private static void expectChannel(Peer peer,byte[] expected)throws Exception{
        for(int i=0;i<128;i++){
            var body=peer.readAndObserve();if(!name(body).equals("custom_payload"))continue;
            var reply=ConfigurationPackets.readCustomPayload(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,body);
            SavedWorldTcpAdmissionTest.require(reply.channel().equals("lanes:echo")&&java.util.Arrays.equals(reply.bytes(),expected),
                    "deferred payload out of order or delivered to unannounced receiver");
            return;
        }
        throw new AssertionError("deferred payload did not arrive");
    }

    private static boolean contains(List<PreparedCohortService.Player> players,UUID id){
        return players.stream().anyMatch(p->p.id().equals(id)&&p.motion().loaded()&&!p.motion().awaitingTeleport());
    }

    private static byte[] clientSkin(int mask){return clientSkin(mask,ConfigurationPackets.MainHand.RIGHT);}
    private static byte[] clientSkin(int mask,ConfigurationPackets.MainHand hand){return clientSkin(mask,hand,false);}
    private static byte[] clientSkin(int mask,ConfigurationPackets.MainHand hand,boolean listed){
        var d=ConfigurationPackets.ClientInformation.defaults();
        return PlayClientInformationPacket.write(new ConfigurationPackets.ClientInformation(d.language(),d.viewDistance(),
                d.chatVisibility(),d.chatColors(),mask,hand,d.textFiltering(),listed,d.particleStatus()));
    }

    private static byte[] message(String text,boolean overlay)throws java.io.IOException{
        return new PlayChatPresentation.SystemMessage(new StringTag(text),overlay).encode();
    }

    private static byte[] chatSetting(ConfigurationPackets.ChatVisibility visibility){
        var d=ConfigurationPackets.ClientInformation.defaults();
        return PlayClientInformationPacket.write(new ConfigurationPackets.ClientInformation(d.language(),d.viewDistance(),
                visibility,d.chatColors(),d.modelCustomisation(),d.mainHand(),d.textFiltering(),false,d.particleStatus()));
    }

    private static void checkChatVisibility(Peer source,Peer other)throws Exception{
        for(boolean hideSource:new boolean[]{true,false}){
            var hidden=ConfigurationPackets.ChatVisibility.HIDDEN;var system=ConfigurationPackets.ChatVisibility.SYSTEM;
            source.client().send(chatSetting(hideSource?hidden:system));
            other.client().send(chatSetting(hideSource?system:hidden));
            var ready=new PlayCommandSuggestions.Request(79,"/trigger q");
            other.client().send(ready.encode());
            boolean received=false;
            for(int i=0;i<128&&!received;i++){
                var body=other.readAndObserve();
                if(name(body).equals("command_suggestions")){
                    var read=new PacketReader(body);read.varInt();if(read.varInt()!=79)continue;
                    SavedWorldTcpAdmissionTest.require(java.util.Arrays.equals(body,
                            new PlayCommandSuggestions.Response(79,9,1,List.of()).encode()),"wrong visibility barrier");
                    received=true;
                }
            }
            SavedWorldTcpAdmissionTest.require(received,"recipient options did not reach owner");
            source.client().send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("unknown_visibility_probe")));
            source.client().send(new PlayCommandSuggestions.Request(80,"/trigger q").encode());
            int unknown=0;boolean fence=false;
            for(int i=0;i<128&&!fence;i++){
                var packet=source.readAndObserve();
                if(name(packet).equals("system_chat")){
                    SavedWorldTcpAdmissionTest.equal(messageText(packet),"command.unknown.command");unknown++;
                }else if(name(packet).equals("command_suggestions")){
                    var read=new PacketReader(packet);read.varInt();if(read.varInt()!=80)continue;
                    SavedWorldTcpAdmissionTest.require(java.util.Arrays.equals(packet,
                            new PlayCommandSuggestions.Response(80,9,1,List.of("quest")).encode()),"source fence");fence=true;
                }
            }
            SavedWorldTcpAdmissionTest.require(fence,"unknown-command fence missing");
            SavedWorldTcpAdmissionTest.equal(unknown,hideSource?0:1);
            source.client().send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("random roll 1..3")));
            expectMessages(source,hideSource?List.of("broadcast fence:overlay","source fence:overlay"):
                    List.of("commands.random.roll","broadcast fence:overlay","private reply","source fence:overlay"));
            expectMessages(other,hideSource?List.of("commands.random.roll","admin reply","broadcast fence:overlay"):
                    List.of("broadcast fence:overlay"));
        }
    }

    private static void expectMessages(Peer peer,List<String> expected)throws Exception{
        int seen=0;
        for(int i=0;i<128&&seen<expected.size();i++){
            var packet=peer.readAndObserve();if(!name(packet).equals("system_chat"))continue;
            SavedWorldTcpAdmissionTest.equal(messageText(packet),expected.get(seen++));
        }
        SavedWorldTcpAdmissionTest.equal(seen,expected.size());
    }

    private static String messageText(byte[] packet)throws java.io.IOException{
        var msg=PlayChatPresentation.decodeSystem(packet);
        String text=msg.content() instanceof StringTag simple?simple.value():
                ((StringTag)((CompoundTag)msg.content()).children().get("translate")).value();
        return text+(msg.overlay()?":overlay":"");
    }

    private static void checkQuiet(java.net.InetSocketAddress address)throws Exception{
        try(var probe=new Socket(address.getAddress(),address.getPort())){
            probe.setSoTimeout(3000);
            var frames=TcpFrameCodec.uncompressed();
            frames.write(probe.getOutputStream(),new MinecraftProtocol.Handshake(778,"localhost",address.getPort(),MinecraftProtocol.Intent.STATUS).encode());
            probe.getOutputStream().flush();
            SavedWorldTcpAdmissionTest.equal(probe.getInputStream().read(),-1);
        }
    }

    private static void checkLegacy(java.net.InetSocketAddress address,boolean enabled)throws Exception{
        try(var probe=new Socket(address.getAddress(),address.getPort())){
            probe.setSoTimeout(3000);probe.getOutputStream().write(new byte[]{(byte)0xfe,1});probe.shutdownOutput();
            byte[] reply=probe.getInputStream().readAllBytes();
            byte[] expected=enabled?LegacyStatus.response(LegacyStatus.Kind.V1,new WireServer.Status(4,2,MOTD)):new byte[0];
            SavedWorldTcpAdmissionTest.require(java.util.Arrays.equals(reply,expected),"unexpected legacy response");
        }
    }

    private static void checkStatus(java.net.InetSocketAddress address,int online,boolean hidden,int alpha)throws Exception{
        try(var poll=new Socket()){
            poll.connect(address,3000);poll.setSoTimeout(5000);
            var frames=TcpFrameCodec.uncompressed();var out=poll.getOutputStream();
            frames.write(out,new MinecraftProtocol.Handshake(779,"localhost",address.getPort(),MinecraftProtocol.Intent.STATUS).encode());
            frames.write(out,new byte[]{0});
            byte[] ping=new PacketWriter().varInt(1).i64(42).toByteArray();frames.write(out,ping);out.flush();
            var in=new PacketReader(frames.read(poll.getInputStream()));
            SavedWorldTcpAdmissionTest.equal(in.varInt(),0);
            var json=in.string(32767);in.finish();
            SavedWorldTcpAdmissionTest.require(json.contains("\"description\":\""+MOTD+"\"")&&json.contains("\"contact\":\""+CONTACT+"\"")&&
                    json.contains("data:image/png;base64,"+java.util.Base64.getEncoder().encodeToString(ICON)),json);
            SavedWorldTcpAdmissionTest.require(json.contains("\"online\":"+online+",")||json.contains("\"online\":"+online+"}"),json);
            SavedWorldTcpAdmissionTest.equal(json.contains("\"sample\""),!hidden);
            SavedWorldTcpAdmissionTest.equal(json.contains(A.toString()),alpha==1);
            SavedWorldTcpAdmissionTest.equal(json.contains(ALPHA.name()),alpha==1);
            SavedWorldTcpAdmissionTest.require(!json.contains(B.toString())&&!json.contains(C.toString())&&
                    !json.contains(BETA.name())&&!json.contains(GAMMA.name()),"unlisted identity escaped into the status response");
            int anonymous=hidden?0:online-alpha;
            String redacted="\"id\":\"00000000-0000-0000-0000-000000000000\",\"name\":\"Anonymous Player\"";
            SavedWorldTcpAdmissionTest.equal(json.split(redacted,-1).length-1,anonymous);
            SavedWorldTcpAdmissionTest.require(java.util.Arrays.equals(frames.read(poll.getInputStream()),ping),"status ping");
        }
    }

    private static void expectAppearance(Peer viewer,int entity,List<PlayEntityMetadata.Field> expected)throws Exception{
        for(int i=0;i<128;i++){
            if(expected.equals(viewer.appearance().get(entity)))return;
            viewer.readAndObserve();
        }
        throw new AssertionError("missing player hand and skin metadata");
    }

    private static void expectHat(Peer viewer,UUID subject,boolean expected)throws Exception{
        for(int i=0;i<128;i++){
            byte[] packet=viewer.readAndObserve();
            if(!name(packet).equals("player_info_update"))continue;
            var update=PlayPlayerListPacket.readUpdate(packet);
            if(update.actions()!=PlayPlayerListPacket.HAT)continue;
            SavedWorldTcpAdmissionTest.equal(update.entries().size(),1);
            SavedWorldTcpAdmissionTest.equal(update.entries().getFirst().id(),subject);
            SavedWorldTcpAdmissionTest.equal(update.entries().getFirst().hat(),expected);
            return;
        }
        throw new AssertionError("missing tab hat update");
    }

    private record Peer(SavedWorldTcpAdmissionTest.Client client,int entity,Set<UUID> tabs,Map<UUID,Boolean> hats,Map<Integer,PlayEntityPackets.Spawn> spawned,
                        Map<Integer,List<PlayEntityMetadata.Field>> appearance,PlayJoinBootstrap.PlayerPosition initial){
        byte[] readAndObserve()throws Exception {
            var packet=client.read();observe(packet,tabs,hats,spawned,appearance);return packet;
        }
    }

    private static String name(byte[] packet)throws Exception {
        return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,
                new PacketReader(packet).varInt());
    }

    private static void observe(byte[] packet,Set<UUID> tabs,Map<UUID,Boolean> hats,Map<Integer,PlayEntityPackets.Spawn> spawned,
            Map<Integer,List<PlayEntityMetadata.Field>> appearance)throws Exception {
        switch(name(packet)){
            case "player_info_update" -> {
                var update=PlayPlayerListPacket.readUpdate(packet);
                for(var entry:update.entries()){
                    tabs.add(entry.id());
                    if((update.actions()&PlayPlayerListPacket.HAT)!=0)hats.put(entry.id(),entry.hat());
                }
            }
            case "set_entity_data" -> {
                var update=PlayEntityMetadata.read(packet);
                var subset=update.fields().stream().filter(f->f.slot()==15||f.slot()==16).toList();
                if(!subset.isEmpty())appearance.put(update.entity(),subset);
            }
            case "add_entity" -> {
                if(PlayEntityPackets.read(packet) instanceof PlayEntityPackets.Spawn spawn)spawned.putIfAbsent(spawn.entity(),spawn);
            }
            default -> {}
        }
    }

    private static void observePeer(Peer viewer,UUID target,int entity)throws Exception {
        for(int i=0;i<128&&(!viewer.tabs().contains(target)||!viewer.spawned().containsKey(entity));i++)viewer.readAndObserve();
        SavedWorldTcpAdmissionTest.require(viewer.tabs().contains(target)&&viewer.spawned().containsKey(entity),
                "peer tab and entity must be visible");
    }

    private static void checkPosition(PlayJoinBootstrap.PlayerPosition actual,Vec3 expected,float yaw,float pitch){
        SavedWorldTcpAdmissionTest.equal(new Vec3(actual.x(),actual.y(),actual.z()),expected);
        SavedWorldTcpAdmissionTest.equal(actual.yaw(),yaw);
        SavedWorldTcpAdmissionTest.equal(actual.pitch(),pitch);
    }

    private static void checkJoin(Peer peer,Vec3 expected,float yaw,float pitch){
        checkPosition(peer.initial(),expected,yaw,pitch);
    }

    private static Peer join(Socket socket,LoginPackets.Profile profile,int port)throws Exception {
        var client=new SavedWorldTcpAdmissionTest.Client(socket);
        client.configure(profile,port,profile.id(),SERVER,true);
        SavedWorldTcpAdmissionTest.require(java.util.Arrays.equals(client.read(),ConfigurationPackets.finish()),"configuration finish");
        client.send(ConfigurationPackets.acceptedFinish());
        int entity=-1;boolean announced=false,serverData=false;PlayJoinBootstrap.PlayerPosition initial=null;
        var tabs=new HashSet<UUID>();var hats=new HashMap<UUID,Boolean>();var spawned=new HashMap<Integer,PlayEntityPackets.Spawn>();
        var appearance=new HashMap<Integer,List<PlayEntityMetadata.Field>>();
        for(int i=0;i<128;i++) {
            byte[] packet=client.read();
            String name=name(packet);
            observe(packet,tabs,hats,spawned,appearance);
            switch(name) {
                case "login" -> entity=PlayJoinPackets.readLogin(packet).entityId();
                case "server_data" -> {
                    var data=PlayJoinBootstrap.readServerData(packet);
                    SavedWorldTcpAdmissionTest.equal(data.motd(),new StringTag(MOTD));
                    SavedWorldTcpAdmissionTest.require(java.util.Arrays.equals(data.icon().orElseThrow(),ICON),"wrong play server icon");
                    serverData=true;
                }
                case "player_position" -> {
                    var position=PlayJoinBootstrap.readPosition(packet);
                    SavedWorldTcpAdmissionTest.ack(client,position);
                    client.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
                    initial=position;
                }
                case "custom_payload" -> {
                    var p=ConfigurationPackets.readCustomPayload(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,packet);
                    SavedWorldTcpAdmissionTest.require(initial!=null&&!announced&&p.channel().equals("minecraft:register")&&
                            new String(p.bytes(),java.nio.charset.StandardCharsets.UTF_8).equals("lanes:echo\0lanes:next"),"play announcement or order");
                    announced=true;
                }
                case "chunk_batch_finished" -> {
                    SavedWorldTcpAdmissionTest.require(announced&&serverData,"missing server data or play channel announcement");
                    PlayWorldPackets.readBatchFinish(packet);
                    client.send(PlayWorldPackets.writeBatchAcknowledged(30));
                    SavedWorldTcpAdmissionTest.require(entity>0&&initial!=null,"chunk sent before join");
                    return new Peer(client,entity,tabs,hats,spawned,appearance,initial);
                }
                default -> {}
            }
        }
        throw new AssertionError("initial chunk batch did not arrive");
    }
}
