package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.config.OrderedProperties;
import calcite.runtime.*;
import calcite.test.StandaloneSkip;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.net.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.io.*;

public final class StockLocalPackConfigurationTcpTest {
    static final UUID SERVER=new UUID(1752,1);
    static final LoginPackets.Profile PLAYER=new LoginPackets.Profile(new UUID(1752,2),"Alex",List.of());
    private static void check(boolean v,String msg){if(!v)throw new AssertionError(msg);}
    private static void eq(Object a,Object b){check(Objects.equals(a,b),a+" != "+b);}
    private static String name(byte[] p)throws Exception{return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt());}
    public static void main(String[] args)throws Exception{
        String configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(configured==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(configured),temp=Files.createTempDirectory("local-pack-config");
        try{
            Path folder=Files.createDirectory(temp.resolve("folder"));Files.writeString(folder.resolve("pack.mcmeta"),"{}");
            var artifact=LocalResourcePackBuilder.build(folder,temp.resolve("owned.zip"));byte[] bytes=Files.readAllBytes(artifact.archive());
            for(var invalid:List.of(new InetSocketAddress("127.0.0.1",0),
                    new InetSocketAddress(InetAddress.getByAddress(new byte[]{(byte)192,0,2,1}),25565),
                    InetSocketAddress.createUnresolved("example.invalid",25565))){
                try(var refused=LocalPluginPack.open(artifact.archive(),artifact.sha1(),invalid)){
                    throw new AssertionError("invalid local address accepted");
                }catch(IllegalArgumentException expected){}
            }
            try(var refused=LocalPluginPack.open(artifact.archive(),"0".repeat(40),new InetSocketAddress("127.0.0.1",25565))){
                throw new AssertionError("wrong pin accepted");
            }catch(IOException expected){check(expected.getMessage().contains("SHA-1 differs"),expected.toString());}
            Path world=temp.resolve("world");StockWorldInitializer.createFlat(world,assets,42);
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            var spawn=LevelDatFile.readCurrent(world).spawn().pos();var saves=new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC());
            saves.save(PLAYER.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("playerGameType",new IntTag(1))),"minecraft:overworld",
                    new SavedPlayerPosition.Position(spawn.x()+.5,spawn.y(),spawn.z()+.5),new SavedPlayerPosition.Rotation(0,0)));
            var rate=new TickRate();var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
            var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
            var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
            var policy=new PreparedCohortService.Policy("local-pack",SERVER,32,true,rate,()->17L,2,1000,Duration.ofSeconds(8));
            var stop=new AtomicBoolean();var ready=new AtomicBoolean();var reports=new ConcurrentLinkedQueue<ConfigurationPackets.ResourcePackReply>();
            var pub=new LiveBlockPublications();var factory=LocatorStockWorldFixture.factory(assets,registry,pub,rate);
            var properties=OrderedProperties.decode(new byte[0]).properties();
            var status=new WireServer.Status(2,0,"local pack fixture");
            try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2);
                var pack=LocalPluginPack.open(artifact.archive(),artifact.sha1(),listener.boundAddress());
                var service=Executors.newSingleThreadExecutor()){
                try{pack.offer();throw new AssertionError("unbound pack may offer");}catch(IllegalStateException expected){}
                try(var wrong=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2)){
                    try{pack.bind(wrong);throw new AssertionError("same pack bound to another address");}catch(IllegalStateException expected){}
                }
                pack.bind(listener);
                try{pack.bind(listener);throw new AssertionError("double bind");}catch(IllegalStateException expected){}
                var offer=pack.offer();
                eq(offer.id(),UUID.fromString("6eaa18f6-0f93-30a9-bb5a-f3979f07952b"));
                eq(offer.url(),"http://127.0.0.1:"+listener.boundAddress().getPort()+"/"+artifact.sha1()+".zip");
                eq(offer.hash(),artifact.sha1());eq(offer.required(),false);eq(offer.prompt(),Optional.empty());
                var observer=new PreparedCohortService.AfterTick(){
                    public LoginConfigurationSession.Configuration networkConfiguration(LoginConfigurationSession.Configuration config)throws IOException{
                        return ServerNetworkSettings.load(config,properties,temp.resolve("conduct"),Optional.of(pack.offer()));
                    }
                    public void worldOpened(PreparedCohortService.TicketedWorld owner)throws IOException{
                        owner.bindFunctionRunner(ignored->{});owner.setGameRule("spawn_mobs",0);owner.setGameRule("random_tick_speed",0);
                    }
                    public void configurationResourcePackStatus(calcite.plugin.CalciteV1AdmissionView.Net owner,ConfigurationPackets.ResourcePackReply reply){
                        reports.add(reply);
                    }
                    public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players){
                        if(players.size()==1&&players.getFirst().motion().loaded())ready.set(true);
                        return !stop.get();
                    }
                };
                var address=listener.boundAddress();
                var drive=service.submit(()->PreparedCohortService.runWithTicketedWorld(listener,world,registry,
                        (n,digest,ip)->n.equals(PLAYER.name())?Optional.of(PLAYER):Optional.empty(),policy,
                        (ack,placed)->new PreparedJoinPresentation.OwnerView(status,0,2,0,rate.snapshot(),recipes,effects,
                                new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                        observer,factory,pub));
                try(var socket=new Socket()){
                    socket.connect(address);socket.setSoTimeout(15000);var client=new SavedWorldTcpAdmissionTest.Client(socket);
                    client.configure(PLAYER,address.getPort(),PLAYER.id(),SERVER,false);
                    byte[] raw=client.read();eq(ConfigurationPackets.readResourcePackOffer(raw),offer);
                    byte[] exact=new PacketWriter().varInt(PacketRegistry.id(MinecraftProtocol.State.CONFIGURATION,PacketRegistry.Direction.CLIENTBOUND,"resource_pack_push"))
                            .uuid(offer.id()).string(offer.url(),32767).string(offer.hash(),40).bool(false).bool(false).toByteArray();
                    check(Arrays.equals(raw,exact),"exact pinned configuration offer body");
                    // Serve only the exact local artifact on the same actual listener.
                    var url=URI.create(offer.url());check(url.getHost().equals("127.0.0.1")&&url.getPort()==address.getPort(),"unexpected URL");
                    try(var web=new Socket()){
                        web.connect(address);web.setSoTimeout(5000);web.getOutputStream().write(("GET "+url.getRawPath()+" HTTP/1.1\r\n\r\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                        web.getOutputStream().flush();byte[] res=web.getInputStream().readNBytes(1_048_576);int start=-1;
                        for(int i=0;i+3<res.length;i++)if(res[i]==13&&res[i+1]==10&&res[i+2]==13&&res[i+3]==10){start=i+4;break;}
                        check(start>=0&&Arrays.equals(Arrays.copyOfRange(res,start,res.length),bytes),"actual pack GET bytes");
                    }
                    var declined=new ConfigurationPackets.ResourcePackReply(offer.id(),ConfigurationPackets.ResourcePackAction.DECLINED);
                    client.send(ConfigurationPackets.writeResourcePackReply(declined));eq(Arrays.equals(ConfigurationPackets.finish(),client.read()),true);
                    client.send(ConfigurationPackets.acceptedFinish());
                    for(int i=0;i<1024;i++){
                        byte[] p=client.read();if(name(p).equals("player_position")){SavedWorldTcpAdmissionTest.ack(client,PlayJoinBootstrap.readPosition(p));client.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));}
                        if(name(p).equals("chunk_batch_finished")){client.send(PlayWorldPackets.writeBatchAcknowledged(30));break;}
                    }
                    SavedWorldTcpAdmissionTest.until(ready::get);eq(List.copyOf(reports),List.of(declined));
                    stop.set(true);for(int i=0;i<1024;i++){byte[] p=client.next();if(p==null||name(p).equals("disconnect"))break;}
                }finally{stop.set(true);var result=drive.get(30,TimeUnit.SECONDS);
                    check(result.exits().size()==2&&result.exits().stream().allMatch(e->e.failure().isEmpty())
                            &&result.exits().stream().anyMatch(e->e.player().equals(Optional.of(PLAYER.id()))&&e.saved())
                            &&result.exits().stream().anyMatch(e->e.player().isEmpty()&&!e.saved()),"unhealthy cohort "+result.exits());}
            }
            check(Arrays.equals(bytes,Files.readAllBytes(artifact.archive())),"pack bytes changed");
            System.out.println("local pinned pack config: real encrypted existing admission, native plugin UUID and exact SHA-1/URL/optional wire, exact GET on same listener, decline remains optional and healthy physical player save");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
