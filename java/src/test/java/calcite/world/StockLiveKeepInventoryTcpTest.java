package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.runtime.*;
import calcite.test.StandaloneSkip;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import java.net.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Actual ordinary scalar death and respawn independently consult the current stock keep rule. */
public final class StockLiveKeepInventoryTcpTest {
    private static final UUID SERVER=new UUID(1689,931);
    private static final LoginPackets.Profile A=new LoginPackets.Profile(new UUID(1689,932),"Alex",List.of()),
            B=new LoginPackets.Profile(new UUID(1689,933),"Steve",List.of());
    private static final String OVER="minecraft:overworld";
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final Stack STONE=new Stack(StockItemData.id("minecraft:stone"),2,List.of()),
            BOOTS=new Stack(StockItemData.id("minecraft:iron_boots"),1,List.of());
    private enum Case {
        KEEP_KEEP(true,true), KEEP_LOSE(true,false), DROP_KEEP(false,true), DROP_LOSE(false,false);
        final boolean death,respawn;
        Case(boolean death,boolean respawn){this.death=death;this.respawn=respawn;}
        boolean retains(){return death&&respawn;}
        int expectedXp(){return retains()?3:0;}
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
            var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));f.put("block_entities",new ListTag(0,List.of()));
            try(var file=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),false)){doc.withTag(new CompoundTag(f)).writeTo(file,AnvilCompression.DEFLATE,1);}
        }
        var stone=new CompoundTag(Map.of("Slot",new ByteTag((byte)2),"id",new StringTag("minecraft:stone"),"count",new IntTag(2)));
        var boots=new CompoundTag(Map.of("id",new StringTag("minecraft:iron_boots"),"count",new IntTag(1)));
        var data=new LinkedHashMap<String,Tag>();data.put("Health",new FloatTag(1F));data.put("foodLevel",new IntTag(20));
        data.put("foodSaturationLevel",new FloatTag(0F));data.put("playerGameType",new IntTag(0));
        data.put("Fire",new ShortTag((short)1600));data.put("Inventory",new ListTag(10,List.of(stone)));
        data.put("equipment",new CompoundTag(Map.of("feet",boots)));data.put("SelectedItemSlot",new IntTag(2));
        data.put("XpLevel",new IntTag(3));data.put("XpTotal",new IntTag(27));data.put("XpP",new FloatTag(.25F));
        data.put("XpSeed",new IntTag(77));data.put("Score",new IntTag(7));
        var players=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        players.save(A.id(),PlayerSaveFiles.withPose(new CompoundTag(data),OVER,
                new SavedPlayerPosition.Position(12.5,64,12.5),new SavedPlayerPosition.Rotation(0,0)));
        players.save(B.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("playerGameType",new IntTag(1))),OVER,
                new SavedPlayerPosition.Position(2.5,64,2.5),new SavedPlayerPosition.Rotation(0,0)));
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(root.resolve("data/minecraft/game_rules.dat")),
                new CompoundTag(Map.of("minecraft:natural_health_regeneration",new ByteTag((byte)0),
                        "minecraft:fire_damage",new ByteTag((byte)0),"minecraft:keep_inventory",new ByteTag((byte)(kind.death?0:1)),
                        "minecraft:spawn_mobs",new ByteTag((byte)0))),ignored->{});
    }
    private static void physical(Path root,Case kind,int expectedNewSeed)throws Exception{
        try(var saved=SavedWorldStart.open(root)){
            eq(saved.stockGameRules().flag("keep_inventory"),kind.respawn,"cold final rule");
        }
        var player=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC()).load(A.id()).orElseThrow().data().children();
        var inv=(ListTag)player.get("Inventory");
        var equipped=player.get("equipment") instanceof CompoundTag c?c.children():Map.<String,Tag>of();
        if(kind.retains()){
            eq(inv.elements().size(),1,"cold kept inventory");
            eq(StockItemData.fromSaved((CompoundTag)inv.elements().getFirst(),true).stack(),STONE,"cold kept stone");
            eq(StockItemData.fromSaved((CompoundTag)equipped.get("feet"),true).stack(),BOOTS,"cold kept boots");
        }else{
            eq(inv.elements().size(),0,"cold discarded/dropped inventory");
            check(equipped.isEmpty(),"cold discarded/dropped equipment");
        }
        eq(player.get("SelectedItemSlot"),new IntTag(kind.respawn?2:0),"cold selected slot");
        eq(player.get("XpLevel"),new IntTag(kind.expectedXp()),"cold XP level");
        eq(player.get("XpTotal"),new IntTag(kind.retains()?27:0),"cold XP total");
        eq(player.get("XpP"),new FloatTag(kind.retains()?.25F:0F),"cold XP progress");
        eq(player.get("XpSeed"),new IntTag(77),"native XP seed retained");
        var second=PlayerSaveFiles.readOnly(root.resolve("players/data")).load(B.id()).orElseThrow().data().children();
        eq(second.get("XpSeed"),new IntTag(expectedNewSeed),"actual admitted saved-zero player consumes constructor cursor");
        check(!second.containsKey("constructorRandom")&&!second.containsKey("Random")&&!second.containsKey("random"),"private body cursor not in cold save");
        eq(player.get("Score"),new IntTag(kind.respawn?7:0),"score follows native respawn keep flag");
        eq(player.get("Health"),new FloatTag(20F),"cold respawn health");
        eq(new PlayerStatisticsFiles(root).load(A.id(),false).orElseThrow().value("minecraft:custom","minecraft:deaths"),1,"one real death, no duplicate on respawn");
        var disk=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities"));
        var items=new ArrayList<Stack>();int xp=0;
        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)for(var row:disk.read(new ChunkPos(x,z)).entities()){
            var fields=row.children();
            if(new StringTag("minecraft:item").equals(fields.get("id")))
                items.add(StockItemData.fromSaved((CompoundTag)fields.get("Item"),true).stack());
            else if(new StringTag("minecraft:experience_orb").equals(fields.get("id"))){
                int value=fields.get("Value") instanceof ShortTag t?t.value():((IntTag)fields.get("Value")).value();
                int count=fields.get("Count") instanceof IntTag t?t.value():1;xp+=value*count;
            }else throw new AssertionError("unexpected physical entity "+fields.get("id"));
        }
        if(kind.death){eq(items,List.of(),"kept scalar death emits no physical items");eq(xp,0,"kept scalar death emits no XP");}
        else {eq(new HashSet<>(items),Set.of(STONE,BOOTS),"exact physical death drops");eq(items.size(),2,"no duplicated death drops");eq(xp,21,"exact existing death XP once");}
    }
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(path==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(path),tmp=Files.createTempDirectory("stock-live-keep-inventory-tcp");
        try{
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            for(Case kind:args.length==0?List.of(Case.values()):List.of(Case.valueOf(args[0]))){
                Path world=tmp.resolve(kind.name());StockWorldInitializer.createFlat(world,assets,42);prepare(world,kind);
                int expected=exercise(world,assets,registry,kind);physical(world,kind,expected);
                System.out.println(kind+": actual current death/respawn cuts, exact scalar inventory/XP/score/seed/slot cold state and no duplicate items/XP,2 healthy saves");
            }
        }finally{try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static int exercise(Path root,Path assets,PinnedVanillaRegistrySnapshot registry,Case kind)throws Exception{
        var rate=new TickRate();rate.setRate(40);
        var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("live-keep-inventory",SERVER,32,true,rate,()->17L,2,2000,Duration.ofSeconds(8));
        var stop=new AtomicBoolean();var players=new AtomicReference<List<PreparedCohortService.Player>>(List.of());
        var drops=new AtomicReference<List<LiveItemEntities.View>>(List.of());var tick=new AtomicLong();
        var denied=new AtomicInteger();var authorized=new AtomicInteger();
        var expectedSeed=new AtomicReference<Integer>();
        var observer=new PreparedCohortService.AfterTick(){
            PreparedCohortService.TicketedWorld owner;
            public void worldOpened(PreparedCohortService.TicketedWorld value)throws java.io.IOException{
                owner=value;owner.bindFunctionRunner(ignored->{});owner.setGameRule("spawn_mobs",0);owner.setGameRule("random_tick_speed",0);
                owner.setGameRule("advance_weather",0);eq(owner.gameRule("keep_inventory"),kind.death?0:1,"physical startup opposite rule");
                eq(owner.gameRule("fire_damage"),0,"physical initial fire damage off");
            }
            public int operatorLevel(UUID id){return id.equals(B.id())?2:0;}
            public Optional<List<byte[]>> command(PreparedCohortService.Player p,String line,List<PreparedCohortService.Player> online,
                    PreparedCohortService.CommandAccess access)throws java.io.IOException{
                var reply=StockGameRuleCommands.execute(line,operatorLevel(p.id()),true,p,owner,access,owner.stockGameRules());
                if(line.startsWith("gamerule keep_inventory ")){
                    if(p.id().equals(A.id())){check(reply.isEmpty(),"non-op keep mutation refused");denied.incrementAndGet();}
                    else {check(reply.isPresent(),"allowed keep rule refused");authorized.incrementAndGet();}
                }
                return reply;
            }
            public boolean continuePlaying(long now,List<PreparedCohortService.Player> active)throws java.io.IOException{
                players.set(active);tick.set(now);
                drops.set(owner.liveItems(OVER).orElseThrow().views());
                return !stop.get();
            }
        };
        var pub=new LiveBlockPublications();var factory=LocatorStockWorldFixture.factory(assets,registry,pub,rate);
        var status=new WireServer.Status(2,0,"keep inventory fixture",List.of(),Optional.empty(),true,"");
        var authority=java.security.KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic();var chat=new PreparedCohortService.ChatPolicy(List.of(authority),100,100);
        try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2);var service=Executors.newSingleThreadExecutor()){
            var address=listener.boundAddress();
            var drive=service.submit(()->PreparedCohortService.runWithTicketedWorld(listener,root,registry,
                    (n,digest,ip)->List.of(A,B).stream().filter(p->p.name().equals(n)).findFirst(),policy,
                    (ack,placed)->{
                        if(placed.player().equals(B.id())){
                            var constructor=WorldgenRandom.Legacy.fromState(Objects.requireNonNull(placed.constructorRandom()));
                            expectedSeed.set(constructor.nextInt());
                        }
                        return new PreparedJoinPresentation.OwnerView(status,2,2,0,rate.snapshot(),recipes,effects,
                            new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty()));
                    },
                    observer,factory,pub,chat));
            try(var sa=new Socket();var sb=new Socket()){
                var a=join(sa,address,A);var b=join(sb,address,B);
                SavedWorldTcpAdmissionTest.until(()->players.get().size()==2&&players.get().stream().anyMatch(p->p.id().equals(A.id())&&p.motion().loaded()));
                a.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("gamerule keep_inventory "+kind.death)));
                readMessage(a,"command.unknown.command");SavedWorldTcpAdmissionTest.until(()->denied.get()==1);
                b.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("gamerule keep_inventory "+kind.death)));
                readMessage(b,"commands.gamerule.set");
                b.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("gamerule fire_damage true")));
                readMessage(b,"commands.gamerule.set");
                boolean dead=false;
                for(int i=0;i<1024;i++){
                    byte[] p=a.read();if(name(p).equals("set_health")&&PlayRespawnPackets.readHealth(p).health()==0){dead=true;break;}
                    keepAlive(a,p);
                }
                check(dead,"existing saved fire caused actual ordinary death");
                long cut=tick.get();
                SavedWorldTcpAdmissionTest.until(()->tick.get()>=cut+3);
                eq(drops.get().size(),kind.death?0:2,"current keep rule at actual death "+kind);
                if(!kind.death)eq(new HashSet<>(drops.get().stream().map(LiveItemEntities.View::stack).toList()),Set.of(STONE,BOOTS),"exact actual scalar drops");
                if(kind.respawn!=kind.death){
                    b.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("gamerule keep_inventory "+kind.respawn)));
                    readMessage(b,"commands.gamerule.set");
                }
                b.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("gamerule fire_damage false")));
                readMessage(b,"commands.gamerule.set");
                a.send(PlayRespawnPackets.writeClientCommand(PlayRespawnPackets.ClientCommand.PERFORM_RESPAWN));
                boolean respawn=false,position=false;PlayRespawnPackets.Experience xp=null;PlayContainerPackets.ContentUpdate<Stack> menu=null;
                for(int i=0;i<1024;i++){
                    byte[] p=a.read();
                    switch(name(p)){
                        case "respawn"->{PlayRespawnPackets.readRespawn(p);respawn=true;}
                        case "player_position"->{if(respawn){SavedWorldTcpAdmissionTest.ack(a,PlayJoinBootstrap.readPosition(p));
                            a.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));position=true;}}
                        case "set_experience"->{if(respawn)xp=PlayRespawnPackets.readExperience(p);}
                        case "container_set_content"->{if(respawn)menu=PlayContainerPackets.readContent(p,ScalarItemStacks.builtin().stockMapCodec());}
                        default->keepAlive(a,p);
                    }
                    if(respawn&&position&&xp!=null&&menu!=null)break;
                }
                check(respawn&&position&&xp!=null&&menu!=null,"actual clean respawn packets "+kind);
                eq(xp,new PlayRespawnPackets.Experience(kind.retains()?.25F:0F,kind.expectedXp(),kind.retains()?27:0),"respawn XP without re-credit "+kind);
                eq(menu.slots().get(38),kind.retains()?STONE:null,"respawn scalar hotbar "+kind);
                eq(menu.slots().get(8),kind.retains()?BOOTS:null,"respawn scalar equipment "+kind);
                eq(menu.cursor(),null,"closed scalar cursor");
                SavedWorldTcpAdmissionTest.until(()->players.get().stream().anyMatch(p->p.id().equals(A.id())&&p.health()==20&&p.motion().loaded()&&!p.motion().awaitingTeleport()));
                eq(drops.get().size(),kind.death?0:2,"no second death-drop at respawn");
                eq(authorized.get(),kind.death==kind.respawn?1:2,"exact authorized keep transitions");
                stop.set(true);drain(a);drain(b);
            }finally{stop.set(true);var result=drive.get(30,TimeUnit.SECONDS);
                check(result.exits().size()==2&&result.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"unhealthy cohort "+result.exits());}
        }
        return Objects.requireNonNull(expectedSeed.get(),"actual admitted constructor receipt");
    }
    private static SavedWorldTcpAdmissionTest.Client join(Socket socket,InetSocketAddress address,LoginPackets.Profile profile)throws Exception{
        socket.connect(address);socket.setSoTimeout(15000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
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
    private static void drain(SavedWorldTcpAdmissionTest.Client c)throws Exception{for(int i=0;i<1024;i++)if(c.next()==null)return;throw new AssertionError("did not drain");}
}
