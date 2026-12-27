package calcite.world;

import calcite.LocatorStockWorldFixture;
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

/** Actual peaceful player vitals sample the current authorized regeneration rule. */
public final class StockLiveNaturalRegenerationTcpTest {
    private static final UUID SERVER=new UUID(1689,901);
    private static final LoginPackets.Profile A=new LoginPackets.Profile(new UUID(1689,902),"Alex",List.of()),
            B=new LoginPackets.Profile(new UUID(1689,903),"Steve",List.of());
    private static final String OVER="minecraft:overworld";
    private static final PlayRespawnPackets.Health INITIAL=new PlayRespawnPackets.Health(12,15,0);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void eq(Object a,Object b,String why){check(Objects.equals(a,b),why+": "+a+" != "+b);}
    private static void prepare(Path root)throws Exception{
        var dir=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/region"));var states=REG.blockStates();
        var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);
        for(int x=0;x<16;x++)for(int z=0;z<16;z++)floor.set(x,15,z,states.decode(new StringTag("minecraft:stone")));
        var section=ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,states,floor);
        for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++){
            var at=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(at,-4).withSection(section);
            var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));f.put("block_entities",new ListTag(0,List.of()));
            try(var file=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),false)){doc.withTag(new CompoundTag(f)).writeTo(file,AnvilCompression.DEFLATE,1);}
        }
        var players=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        for(var p:List.of(A,B))players.save(p.id(),PlayerSaveFiles.withPose(
                p.equals(A)?new CompoundTag(Map.of("Health",new FloatTag(12F),"foodLevel",new IntTag(15),
                        "foodSaturationLevel",new FloatTag(0F),"foodExhaustionLevel",new FloatTag(0F),"playerGameType",new IntTag(0))):
                        new CompoundTag(Map.of("playerGameType",new IntTag(1))),OVER,
                new SavedPlayerPosition.Position(p.equals(A)?.5:6.5,64,1.5),new SavedPlayerPosition.Rotation(-90,0)));
        var old=LevelDatFile.readCurrent(root);
        var peaceful=new LevelData(old.name(),old.gameType(),new LevelData.Difficulty("peaceful",false,false),
                old.allowCommands(),old.time(),old.spawn(),old.initialized(),old.brands(),old.modded(),
                old.removedFeatures(),old.versionHistory(),old.player(),old.packs(),old.features());
        LevelDatFile.saveCurrent(root,peaceful,System.currentTimeMillis());
        var file=root.resolve("data/minecraft/game_rules.dat");
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(file),
                new CompoundTag(Map.of("minecraft:natural_health_regeneration",new ByteTag((byte)0))),ignored->{});
    }
    private static void physical(Path root,PlayRespawnPackets.Health finalHealth)throws Exception{
        try(var saved=SavedWorldStart.open(root)){
            eq(saved.stockGameRules().flag("natural_health_regeneration"),false,"cold final rule");
            eq(saved.metadata().difficulty().name(),"peaceful","cold difficulty");
        }
        var player=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC()).load(A.id()).orElseThrow().data().children();
        eq(player.get("Health"),new FloatTag(finalHealth.health()),"cold exact health");
        eq(player.get("foodLevel"),new IntTag(finalHealth.food()),"cold exact food");
        eq(player.get("foodSaturationLevel"),new FloatTag(finalHealth.saturation()),"cold exact saturation");
    }
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(path==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(path),tmp=Files.createTempDirectory("stock-natural-regeneration-tcp");
        try{
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            Path world=tmp.resolve("world");StockWorldInitializer.createFlat(world,assets,42);prepare(world);
            var result=exercise(world,assets,registry);physical(world,result);
            System.out.println("actual encrypted stock natural regen: initial false, non-op denied, live true then false, 30+ stable turns on both sides and cold exact "+result+", 2 healthy saves");
        }finally{try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static PlayRespawnPackets.Health exercise(Path root,Path assets,PinnedVanillaRegistrySnapshot registry)throws Exception{
        var rate=new TickRate();rate.setRate(40);
        var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("live-natural-regen-fixture",SERVER,32,true,rate,()->17L,2,2000,Duration.ofSeconds(8));
        var stop=new AtomicBoolean();var peers=new AtomicInteger();var heldBefore=new AtomicInteger();var enabledTurns=new AtomicInteger();
        var heldAfter=new AtomicInteger();var authorized=new AtomicInteger();var denied=new AtomicInteger();
        var finalHealth=new AtomicReference<PlayRespawnPackets.Health>();var observed=new AtomicReference<PlayRespawnPackets.Health>(INITIAL);
        var observer=new PreparedCohortService.AfterTick(){
            PreparedCohortService.TicketedWorld owner;
            public void worldOpened(PreparedCohortService.TicketedWorld value)throws java.io.IOException{
                owner=value;owner.bindFunctionRunner(ignored->{});owner.setGameRule("spawn_mobs",0);owner.setGameRule("random_tick_speed",0);
                owner.setGameRule("advance_weather",0);
                eq(owner.gameRule("natural_health_regeneration"),0,"physical startup rule false");
                eq(owner.difficulty().orElseThrow().difficulty(),PlayJoinPackets.Difficulty.PEACEFUL,"actual peaceful rule");
            }
            public int operatorLevel(UUID id){return id.equals(B.id())?2:0;}
            public Optional<List<byte[]>> command(PreparedCohortService.Player p,String line,List<PreparedCohortService.Player> online,
                    PreparedCohortService.CommandAccess access)throws java.io.IOException{
                var reply=StockGameRuleCommands.execute(line,operatorLevel(p.id()),true,p,owner,access,owner.stockGameRules());
                if(line.startsWith("gamerule natural_health_regeneration ")){
                    if(p.id().equals(A.id())){check(reply.isEmpty(),"existing non-op permission changed");denied.incrementAndGet();}
                    else {check(reply.isPresent(),"allowed stock rule command refused");authorized.incrementAndGet();}
                }
                return reply;
            }
            public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players){
                peers.set(players.size());
                if(players.size()==2){
                    var a=players.stream().filter(p->p.id().equals(A.id())).findFirst().orElseThrow();
                    var hp=new PlayRespawnPackets.Health(a.health(),a.food(),a.saturation());observed.set(hp);
                    if(authorized.get()==0){eq(hp,INITIAL,"disabled live owner unchanged");heldBefore.incrementAndGet();}
                    else if(authorized.get()==1){
                        check(hp.health()>=12&&hp.food()>=15,"native natural regen must not reduce vitals");
                        if(enabledTurns.incrementAndGet()>80&&hp.health()<14)return false;
                    }else{
                        var last=finalHealth.get();
                        if(last==null){check(hp.health()>=14&&hp.food()>=18&&hp.saturation()>=2,"actual native peaceful turns missing");finalHealth.set(hp);}
                        else eq(hp,last,"disabled again must stop vitals progression");
                        if(heldAfter.incrementAndGet()>=35)return false;
                    }
                }
                return !stop.get();
            }
        };
        var pub=new LiveBlockPublications();var factory=LocatorStockWorldFixture.factory(assets,registry,pub,rate);
        var status=new WireServer.Status(2,0,"natural regen fixture",List.of(),Optional.empty(),true,"");
        var authority=java.security.KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic();var chat=new PreparedCohortService.ChatPolicy(List.of(authority),100,100);
        try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2);var service=Executors.newSingleThreadExecutor()){
            var address=listener.boundAddress();
            var drive=service.submit(()->PreparedCohortService.runWithTicketedWorld(listener,root,registry,
                    (n,digest,ip)->List.of(A,B).stream().filter(p->p.name().equals(n)).findFirst(),policy,
                    (ack,placed)->new PreparedJoinPresentation.OwnerView(status,2,2,0,rate.snapshot(),recipes,effects,
                            new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                    observer,factory,pub,chat));
            try(var sa=new Socket();var sb=new Socket()){
                var a=join(sa,address,A);var b=join(sb,address,B);SavedWorldTcpAdmissionTest.until(()->peers.get()==2);
                a.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("gamerule natural_health_regeneration true")));
                readMessage(a,"command.unknown.command");SavedWorldTcpAdmissionTest.until(()->denied.get()==1&&heldBefore.get()>=35);
                eq(observed.get(),INITIAL,"35+ stable disabled turns");
                b.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("gamerule natural_health_regeneration true")));
                readMessage(b,"commands.gamerule.set");
                var wire=new ArrayList<PlayRespawnPackets.Health>();
                for(int i=0;i<1024;i++){
                    byte[] p=a.next();if(p==null)break;
                    if(name(p).equals("set_health")){
                        var h=PlayRespawnPackets.readHealth(p);wire.add(h);
                        if(h.health()>=14&&h.food()>=18&&h.saturation()>=2)break;
                    }
                    keepAlive(a,p);
                }
                check(wire.stream().anyMatch(h->h.health()>=14&&h.food()>=18&&h.saturation()>=2),
                        "live enabled rule did not regenerate the admitted player");
                b.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("gamerule natural_health_regeneration false")));
                readMessage(b,"commands.gamerule.set");
                SavedWorldTcpAdmissionTest.until(()->heldAfter.get()>=35||drive.isDone());
                check(heldAfter.get()>=35&&authorized.get()==2,"disabled live control not observed");
                stop.set(true);
                for(int i=0;i<1024;i++){
                    byte[] p=a.next();if(p==null)break;
                    if(name(p).equals("set_health"))wire.add(PlayRespawnPackets.readHealth(p));
                }
                eq(wire.getLast(),finalHealth.get(),"last actual health packet equals cold owner state");
                drain(b);
            }finally{stop.set(true);var result=drive.get(30,TimeUnit.SECONDS);
                check(result.exits().size()==2&&result.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"unhealthy cohort "+result.exits());}
        }
        return Objects.requireNonNull(finalHealth.get());
    }
    private static SavedWorldTcpAdmissionTest.Client join(Socket socket,InetSocketAddress address,LoginPackets.Profile profile)throws Exception{
        socket.connect(address);socket.setSoTimeout(12000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
        c.configure(profile,address.getPort(),profile.id(),SERVER,false);check(Arrays.equals(ConfigurationPackets.finish(),c.read()),"finish");c.send(ConfigurationPackets.acceptedFinish());
        for(int i=0;i<512;i++){
            var p=c.read();switch(name(p)){
                case "player_position"->{SavedWorldTcpAdmissionTest.ack(c,PlayJoinBootstrap.readPosition(p));c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));}
                case "chunk_batch_finished"->{c.send(PlayWorldPackets.writeBatchAcknowledged(30));return c;}
                default->keepAlive(c,p);
            }
        }
        throw new AssertionError("missing initial chunk batch");
    }
    private static void keepAlive(SavedWorldTcpAdmissionTest.Client c,byte[] p)throws Exception{
        if(name(p).equals("keep_alive"))c.send(ConnectionPackets.keepAlive(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.SERVERBOUND,
                ConnectionPackets.readKeepAlive(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,p)));
    }
    private static void readMessage(SavedWorldTcpAdmissionTest.Client c,String key)throws Exception{
        for(int i=0;i<1024;i++){
            var p=c.next();if(p==null)break;
            if(name(p).equals("system_chat")){
                var msg=PlayChatPresentation.decodeSystem(p);
                if(msg.content() instanceof CompoundTag tag&&new StringTag(key).equals(tag.children().get("translate")))return;
            }
            keepAlive(c,p);
        }
        throw new AssertionError("command reply absent "+key);
    }
    private static String name(byte[] p)throws Exception{return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt());}
    private static void drain(SavedWorldTcpAdmissionTest.Client c)throws Exception{for(int i=0;i<1024;i++)if(c.next()==null)return;throw new AssertionError("did not drain");}
}
