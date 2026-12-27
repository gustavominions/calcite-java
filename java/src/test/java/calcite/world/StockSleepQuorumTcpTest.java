package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.runtime.*;
import calcite.game.PlayerPose;
import calcite.test.StandaloneSkip;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.net.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Actual stock sleep quorum uses the current authorized gamerule, not its startup snapshot. */
public final class StockSleepQuorumTcpTest {
    private static final UUID SERVER=new UUID(574,820);
    private static final LoginPackets.Profile A=new LoginPackets.Profile(new UUID(574,821),"Alex",List.of()),
            B=new LoginPackets.Profile(new UUID(574,822),"Steve",List.of());
    private static final String OVER="minecraft:overworld",CLOCK="minecraft:overworld";
    private static final BlockPos HEAD=new BlockPos(2,64,1),FOOT=new BlockPos(2,64,2);
    private static final ChunkPos C=new ChunkPos(0,0);
    private static final long NIGHT=13000,MORNING=24000;
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void eq(Object a,Object b,String why){check(Objects.equals(a,b),why+": "+a+" != "+b);}
    private static int bed(String part){return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:red_bed"),
            "properties",new CompoundTag(Map.of("part",new StringTag(part),"facing",new StringTag("north"),"occupied",new StringTag("false"))))));}
    private static void prepare(Path root)throws Exception{
        var dir=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/region"));var states=REG.blockStates();
        var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);
        for(int x=0;x<16;x++)for(int z=0;z<16;z++)floor.set(x,15,z,states.decode(new StringTag("minecraft:stone")));
        var section=ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,states,floor);
        for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++){
            var at=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(at,-4).withSection(section);
            if(at.equals(C)){
                var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);
                blocks.set(HEAD.x(),0,HEAD.z(),bed("head"));blocks.set(FOOT.x(),0,FOOT.z(),bed("foot"));
                doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,states,blocks));
            }
            var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));f.put("block_entities",new ListTag(0,List.of()));
            try(var file=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),false)){doc.withTag(new CompoundTag(f)).writeTo(file,AnvilCompression.DEFLATE,1);}
        }
        var players=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        for(var p:List.of(A,B))players.save(p.id(),PlayerSaveFiles.withPose(
                new CompoundTag(Map.of("playerGameType",new IntTag(1))),OVER,
                new SavedPlayerPosition.Position(p.equals(A)?.5:6.5,64,1.5),new SavedPlayerPosition.Rotation(-90,0)));
    }
    private static void physical(Path root)throws Exception{
        try(var saved=SavedWorldStart.open(root)){
            var clock=saved.stockClockStart().clocks().global().clocks().stream().filter(c->c.name().equals(CLOCK)).findFirst().orElseThrow();
            eq(clock.totalTicks(),MORNING,"physical saved wake marker");
            eq(clock.paused(),true,"physical clock pause retained");eq(saved.sleepingPercentage(),50,"cold authorized rule");
        }
        try(var region=AnvilRegionFile.openReadOnly(root.resolve("dimensions/minecraft/overworld/region"),0,0)){
            var data=ChunkNbtDocument.readFrom(region,C).orElseThrow().section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
            eq(data.get(HEAD.x(),0,HEAD.z()),bed("head"),"physical bed head unoccupied");eq(data.get(FOOT.x(),0,FOOT.z()),bed("foot"),"physical bed foot unoccupied");
        }
    }
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(path==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(path),tmp=Files.createTempDirectory("stock-sleep-quorum-tcp");
        try{
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            Path world=tmp.resolve("world");StockWorldInitializer.createFlat(world,assets,42);prepare(world);
            exercise(world,assets,registry);physical(world);
        }finally{try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("actual encrypted stock sleep quorum: two active peers + one 110-turn sleeper cannot wake at 100%; non-op denied, live authenticated operator 50% wakes at next same owner cut, cold rule/clock/bed and two healthy saves");
    }
    private static void exercise(Path root,Path assets,PinnedVanillaRegistrySnapshot registry)throws Exception{
        var rate=new TickRate();rate.setRate(40);
        var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("sleep-quorum-fixture",SERVER,32,true,rate,()->17L,2,2000,Duration.ofSeconds(8));
        var stop=new AtomicBoolean();var awake=new AtomicBoolean();var rule=new AtomicInteger(100);var awakeAt=new AtomicLong();
        var peers=new AtomicInteger();var sleepTurns=new AtomicInteger();var afterCommand=new AtomicInteger();var changedTick=new AtomicLong();
        var authorized=new AtomicInteger();var denied=new AtomicInteger();
        var observer=new PreparedCohortService.AfterTick(){
            PreparedCohortService.TicketedWorld owner;long tick;
            public void worldOpened(PreparedCohortService.TicketedWorld value)throws java.io.IOException{
                owner=value;owner.bindFunctionRunner(ignored->{});owner.setGameRule("spawn_mobs",0);owner.setGameRule("random_tick_speed",0);
                owner.changeClock(CLOCK,false,(int)NIGHT);owner.pauseClock(CLOCK,true);owner.setGameRule("advance_time",1);
                owner.setGameRule("advance_weather",0);
            }
            public int operatorLevel(UUID id){return id.equals(B.id())?2:0;}
            public void beforeTick(long t){tick=t;}
            public Optional<List<byte[]>> command(PreparedCohortService.Player p,String line,List<PreparedCohortService.Player> online,
                    PreparedCohortService.CommandAccess access)throws java.io.IOException{
                var reply=StockGameRuleCommands.execute(line,operatorLevel(p.id()),true,p,owner,access,owner.stockGameRules());
                if(line.equals("gamerule players_sleeping_percentage 50")){
                    if(p.id().equals(A.id())){check(reply.isEmpty(),"existing non-op permission changed");denied.incrementAndGet();}
                    else {check(reply.isPresent(),"allowed stock rule command refused");authorized.incrementAndGet();changedTick.set(tick);}
                }
                return reply;
            }
            public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players){
                peers.set(players.size());
                try{
                    rule.set(owner.gameRule("players_sleeping_percentage"));
                    if(players.size()==2){
                        var a=players.stream().filter(p->p.id().equals(A.id())).findFirst().orElseThrow();
                        var b=players.stream().filter(p->p.id().equals(B.id())).findFirst().orElseThrow();
                        check(b.motion().profile().body().pose()!=PlayerPose.SLEEPING,"second peer unexpectedly asleep");
                        if(a.motion().profile().body().pose()==PlayerPose.SLEEPING){
                            sleepTurns.incrementAndGet();
                            if(authorized.get()>0&&afterCommand.incrementAndGet()>40)return false;
                        }else if(sleepTurns.get()>0){
                            awake.set(true);awakeAt.set(tick);
                            eq(owner.commandClock(OVER,CLOCK,false).orElseThrow().totalTicks(),MORNING,"actual wake marker");
                            return false;
                        }
                    }
                }catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}
                return !stop.get();
            }
        };
        var pub=new LiveBlockPublications();var factory=LocatorStockWorldFixture.factory(assets,registry,pub,rate);
        var status=new WireServer.Status(2,0,"sleep quorum fixture",List.of(),Optional.empty(),true,"");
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
                eq(rule.get(),100,"initial current quorum");
                a.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("gamerule players_sleeping_percentage 50")));
                readMessage(a,"command.unknown.command");
                SavedWorldTcpAdmissionTest.until(()->denied.get()==1);eq(rule.get(),100,"non-op cannot mutate current rule");
                a.send(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0,HEAD.pack(),1,.5f,.5625f,.5f,false,false,1)));
                readPosition(a);
                SavedWorldTcpAdmissionTest.until(()->sleepTurns.get()>=110||awake.get()||drive.isDone());
                check(sleepTurns.get()>=110&&!awake.get()&&rule.get()==100,"one sleeper cannot wake with two active peers at 100%");
                b.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("gamerule players_sleeping_percentage 50")));
                readMessage(b,"commands.gamerule.set");
                SavedWorldTcpAdmissionTest.until(()->awake.get()||drive.isDone());
                check(awake.get()&&authorized.get()==1&&rule.get()==50,"live authorized rule did not release the deep sleeper");
                eq(awakeAt.get(),changedTick.get(),"same owner barrier uses new rule");
                readPosition(a);stop.set(true);drain(a);drain(b);
            }finally{stop.set(true);var result=drive.get(30,TimeUnit.SECONDS);
                check(result.exits().size()==2&&result.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"unhealthy cohort "+result.exits());}
        }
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
    private static void readPosition(SavedWorldTcpAdmissionTest.Client c)throws Exception{
        for(int i=0;i<1024;i++){
            var p=c.next();if(p==null)break;
            if(name(p).equals("player_position")){SavedWorldTcpAdmissionTest.ack(c,PlayJoinBootstrap.readPosition(p));return;}
            keepAlive(c,p);
        }
        throw new AssertionError("sleep/wake position packet absent");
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
