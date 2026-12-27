package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.runtime.*;
import calcite.test.StandaloneSkip;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.game.Vec3;
import java.net.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Real ordinary admitted player environment turns consult the current stock damage rules. */
public final class StockLiveEnvironmentalRulesTcpTest {
    private static final UUID SERVER=new UUID(1689,911);
    private static final LoginPackets.Profile A=new LoginPackets.Profile(new UUID(1689,912),"Alex",List.of()),
            B=new LoginPackets.Profile(new UUID(1689,913),"Steve",List.of());
    private static final String OVER="minecraft:overworld";
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private enum Case {
        DROWN("drowning_damage",18F,64), FIRE("fire_damage",19F,64),
        FALL_DISABLED("fall_damage",20F,71), FALL_ENABLED("fall_damage",16F,71);
        final String rule;final float expected;final double y;
        Case(String rule,float expected,double y){this.rule=rule;this.expected=expected;this.y=y;}
        boolean fall(){return this==FALL_DISABLED||this==FALL_ENABLED;}
    }
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void eq(Object a,Object b,String why){check(Objects.equals(a,b),why+": "+a+" != "+b);}
    private static String name(byte[] p)throws Exception{return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt());}
    private static void prepare(Path root,Case kind)throws Exception{
        var dir=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/region"));var states=REG.blockStates();
        var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);
        for(int x=0;x<16;x++)for(int z=0;z<16;z++)floor.set(x,15,z,states.decode(new StringTag("minecraft:stone")));
        var section=ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,states,floor);
        for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++){
            var at=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(at,-4).withSection(section);
            if(kind==Case.DROWN&&at.equals(new ChunkPos(0,0))){
                var pool=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);
                int water=states.decode(new StringTag("minecraft:water"));
                for(int px=1;px<=3;px++)for(int pz=1;pz<=3;pz++)for(int y=0;y<4;y++)pool.set(px,y,pz,water);
                doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,states,pool));
            }
            var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));f.put("block_entities",new ListTag(0,List.of()));
            try(var file=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),false)){doc.withTag(new CompoundTag(f)).writeTo(file,AnvilCompression.DEFLATE,1);}
        }
        var players=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        var data=new LinkedHashMap<String,Tag>();data.put("Health",new FloatTag(20F));data.put("foodLevel",new IntTag(20));
        data.put("foodSaturationLevel",new FloatTag(0F));data.put("playerGameType",new IntTag(0));
        if(kind==Case.DROWN)data.put("Air",new ShortTag((short)-19));
        if(kind==Case.FIRE)data.put("Fire",new ShortTag((short)1600));
        players.save(A.id(),PlayerSaveFiles.withPose(new CompoundTag(data),OVER,
                new SavedPlayerPosition.Position(2.5,kind.y,2.5),new SavedPlayerPosition.Rotation(0,0)));
        players.save(B.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("playerGameType",new IntTag(1))),OVER,
                new SavedPlayerPosition.Position(6.5,64,6.5),new SavedPlayerPosition.Rotation(0,0)));
        var file=root.resolve("data/minecraft/game_rules.dat");
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(file),
                new CompoundTag(Map.of("minecraft:natural_health_regeneration",new ByteTag((byte)0),
                        "minecraft:drowning_damage",new ByteTag((byte)0),"minecraft:fire_damage",new ByteTag((byte)0),
                        "minecraft:fall_damage",new ByteTag((byte)0))),ignored->{});
    }
    private static void physical(Path root,Case kind,float finalHealth)throws Exception{
        try(var saved=SavedWorldStart.open(root)){
            for(var rule:List.of("drowning_damage","fire_damage","fall_damage"))
                eq(saved.stockGameRules().flag(rule),false,"cold final rule "+rule);
        }
        var player=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC()).load(A.id()).orElseThrow().data().children();
        eq(player.get("Health"),new FloatTag(finalHealth),"cold exact health "+kind);
        if(kind==Case.FIRE)check(player.get("Fire") instanceof ShortTag t&&t.value()>0&&t.value()<1600,"burning timer still advances");
        if(kind==Case.DROWN)check(player.get("Air") instanceof ShortTag t&&t.value()<=0,"air still advances and bubbles reset it");
        if(kind.fall()){
            var pos=(ListTag)player.get("Pos");eq(pos.elements().get(1),new DoubleTag(64F),"cold landing Y");
            eq(player.get("fall_distance"),new DoubleTag(0),"cold landing fall distance cleared");
        }
    }
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(path==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(path),tmp=Files.createTempDirectory("stock-live-environment-rules-tcp");
        try{
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            for(Case kind:args.length==0?List.of(Case.values()):List.of(Case.valueOf(args[0]))){
                Path world=tmp.resolve(kind.name());StockWorldInitializer.createFlat(world,assets,42);prepare(world,kind);
                float result=exercise(world,assets,registry,kind);physical(world,kind,result);
                System.out.println(kind+": actual current damage gate, first native stock hit "+kind.expected+", physical final "+result+" and two healthy saves");
            }
        }finally{try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private record Seen(PreparedCohortService.Player a,long tick){}
    private static float exercise(Path root,Path assets,PinnedVanillaRegistrySnapshot registry,Case kind)throws Exception{
        var rate=new TickRate();rate.setRate(40);
        var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("live-environment-rules",SERVER,32,true,rate,()->17L,2,2000,Duration.ofSeconds(8));
        var stop=new AtomicBoolean();var seen=new AtomicReference<Seen>();
        var enabled=new AtomicBoolean();var authorized=new AtomicInteger();var denied=new AtomicInteger();
        var firstHit=new AtomicReference<Float>();var enabledTurns=new AtomicInteger();
        var afterDisable=new AtomicInteger();var finalHealth=new AtomicReference<Float>();
        var observer=new PreparedCohortService.AfterTick(){
            PreparedCohortService.TicketedWorld owner;
            public void worldOpened(PreparedCohortService.TicketedWorld value)throws java.io.IOException{
                owner=value;owner.bindFunctionRunner(ignored->{});owner.setGameRule("spawn_mobs",0);owner.setGameRule("random_tick_speed",0);
                owner.setGameRule("advance_weather",0);
                for(var rule:List.of("drowning_damage","fire_damage","fall_damage"))
                    eq(owner.gameRule(rule),0,"physical startup rule false "+rule);
            }
            public int operatorLevel(UUID id){return id.equals(B.id())?2:0;}
            public Optional<List<byte[]>> command(PreparedCohortService.Player p,String line,List<PreparedCohortService.Player> online,
                    PreparedCohortService.CommandAccess access)throws java.io.IOException{
                var reply=StockGameRuleCommands.execute(line,operatorLevel(p.id()),true,p,owner,access,owner.stockGameRules());
                if(line.startsWith("gamerule "+kind.rule+" ")){
                    if(p.id().equals(A.id())){check(reply.isEmpty(),"existing non-op permission changed");denied.incrementAndGet();}
                    else{
                        check(reply.isPresent(),"allowed stock damage rule refused");authorized.incrementAndGet();
                        enabled.set(line.endsWith("true"));
                        for(var rule:List.of("drowning_damage","fire_damage","fall_damage"))
                            eq(owner.gameRule(rule),rule.equals(kind.rule)&&enabled.get()?1:0,"only requested rule changes "+rule);
                    }
                }
                return reply;
            }
            public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players){
                if(players.size()==2){
                    var a=players.stream().filter(p->p.id().equals(A.id())).findFirst().orElseThrow();
                    if(a.motion().loaded()&&!a.motion().awaitingTeleport()){
                        seen.set(new Seen(a,tick));
                        if(authorized.get()==0)eq(a.health(),20F,"initial disabled "+kind);
                        else if(enabled.get()){
                            if(a.health()<20F)firstHit.compareAndSet(null,a.health());
                            if(enabledTurns.incrementAndGet()>80&&firstHit.get()==null)return false;
                        }else if(authorized.get()>=2){
                            if(finalHealth.get()==null)finalHealth.set(a.health());
                            else eq(a.health(),finalHealth.get(),"disabled after native hit stays stable "+kind);
                            if(afterDisable.incrementAndGet()>=35)return false;
                        }
                    }
                }
                return !stop.get();
            }
        };
        var pub=new LiveBlockPublications();var factory=LocatorStockWorldFixture.factory(assets,registry,pub,rate);
        var status=new WireServer.Status(2,0,"environment rule fixture",List.of(),Optional.empty(),true,"");
        var authority=java.security.KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic();var chat=new PreparedCohortService.ChatPolicy(List.of(authority),100,100);
        try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2);var service=Executors.newSingleThreadExecutor()){
            var address=listener.boundAddress();
            var drive=service.submit(()->PreparedCohortService.runWithTicketedWorld(listener,root,registry,
                    (n,digest,ip)->List.of(A,B).stream().filter(p->p.name().equals(n)).findFirst(),policy,
                    (ack,placed)->new PreparedJoinPresentation.OwnerView(status,2,2,0,rate.snapshot(),recipes,effects,
                            new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                    observer,factory,pub,chat));
            try(var sa=new Socket();var sb=new Socket()){
                var wire=new ArrayList<PlayRespawnPackets.Health>();var a=join(sa,address,A,wire);var b=join(sb,address,B,new ArrayList<>());
                SavedWorldTcpAdmissionTest.until(()->seen.get()!=null);eq(seen.get().a.motion().position(),new Vec3(2.5,kind.y,2.5),"saved source pose "+kind);
                a.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("gamerule "+kind.rule+" true")));
                readMessage(a,"command.unknown.command",wire);
                SavedWorldTcpAdmissionTest.until(()->denied.get()==1);
                if(!kind.fall()){
                    long before=seen.get().tick;
                    SavedWorldTcpAdmissionTest.until(()->seen.get().tick>=before+35);
                    eq(seen.get().a.health(),20F,"35+ stable disabled health "+kind);
                }
                if(kind!=Case.FALL_DISABLED){
                    b.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("gamerule "+kind.rule+" true")));
                    readMessage(b,"commands.gamerule.set",new ArrayList<>());
                }
                if(kind.fall()){
                    for(double y:new double[]{67.5,64.0}){
                        a.send(PlayMovementPackets.write(new PlayMovementPackets.Position(2.5,y,2.5,y==64?1:0)));
                        a.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                        SavedWorldTcpAdmissionTest.until(()->seen.get().a.motion().position().y()==y||drive.isDone());
                        eq(seen.get().a.motion().position().y(),y,"real accepted movement "+kind);
                    }
                    check(seen.get().a.motion().physics().onGround(),"real stone landing");
                    eq(seen.get().a.health(),kind.expected,"actual stock landing rule "+kind);
                }
                if(kind==Case.FALL_DISABLED){
                    finalHealth.set(20F);stop.set(true);
                }else{
                    SavedWorldTcpAdmissionTest.until(()->firstHit.get()!=null||drive.isDone());
                    eq(firstHit.get(),kind.expected,"live current rule did not apply expected native stock damage "+kind);
                    b.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("gamerule "+kind.rule+" false")));
                    readMessage(b,"commands.gamerule.set",new ArrayList<>());
                    SavedWorldTcpAdmissionTest.until(()->afterDisable.get()>=35||drive.isDone());
                    check(afterDisable.get()>=35&&authorized.get()==2,"disabled live control not observed "+kind);
                    stop.set(true);
                }
                for(int i=0;i<1024;i++){
                    byte[] p=a.next();if(p==null)break;
                    if(name(p).equals("set_health"))wire.add(PlayRespawnPackets.readHealth(p));
                }
                if(kind!=Case.FALL_DISABLED)
                    check(wire.stream().anyMatch(h->h.health()==kind.expected),"native first actual health packet absent "+kind);
                eq(wire.getLast().health(),finalHealth.get(),"last health packet equals final owner "+kind);
                drain(b);
            }finally{stop.set(true);var result=drive.get(30,TimeUnit.SECONDS);
                check(result.exits().size()==2&&result.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"unhealthy cohort "+result.exits());}
        }
        return Objects.requireNonNull(finalHealth.get());
    }
    private static SavedWorldTcpAdmissionTest.Client join(Socket socket,InetSocketAddress address,LoginPackets.Profile profile,List<PlayRespawnPackets.Health> health)throws Exception{
        socket.connect(address);socket.setSoTimeout(12000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
        c.configure(profile,address.getPort(),profile.id(),SERVER,false);check(Arrays.equals(ConfigurationPackets.finish(),c.read()),"finish");c.send(ConfigurationPackets.acceptedFinish());
        for(int i=0;i<512;i++){
            var p=c.read();switch(name(p)){
                case "player_position"->{SavedWorldTcpAdmissionTest.ack(c,PlayJoinBootstrap.readPosition(p));c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));}
                case "chunk_batch_finished"->{c.send(PlayWorldPackets.writeBatchAcknowledged(30));return c;}
                case "set_health"->health.add(PlayRespawnPackets.readHealth(p));
                default->keepAlive(c,p);
            }
        }
        throw new AssertionError("missing initial chunk batch");
    }
    private static void keepAlive(SavedWorldTcpAdmissionTest.Client c,byte[] p)throws Exception{
        if(name(p).equals("keep_alive"))c.send(ConnectionPackets.keepAlive(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.SERVERBOUND,
                ConnectionPackets.readKeepAlive(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,p)));
    }
    private static void readMessage(SavedWorldTcpAdmissionTest.Client c,String key,List<PlayRespawnPackets.Health> health)throws Exception{
        for(int i=0;i<1024;i++){
            var p=c.next();if(p==null)break;
            if(name(p).equals("system_chat")){
                var msg=PlayChatPresentation.decodeSystem(p);
                if(msg.content() instanceof CompoundTag tag&&new StringTag(key).equals(tag.children().get("translate")))return;
            }
            if(name(p).equals("set_health"))health.add(PlayRespawnPackets.readHealth(p));
            keepAlive(c,p);
        }
        throw new AssertionError("command reply absent "+key);
    }
    private static void drain(SavedWorldTcpAdmissionTest.Client c)throws Exception{for(int i=0;i<1024;i++)if(c.next()==null)return;throw new AssertionError("did not drain");}
}
