package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.runtime.*;
import calcite.game.PlayerDigging;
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

/** Actual survival mining completion uses the current existing block-drop rule. */
public final class StockLiveBlockDropsTcpTest {
    private static final UUID SERVER=new UUID(1689,921);
    private static final LoginPackets.Profile A=new LoginPackets.Profile(new UUID(1689,922),"Alex",List.of()),
            B=new LoginPackets.Profile(new UUID(1689,923),"Steve",List.of());
    private static final String OVER="minecraft:overworld";
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final int STONE=REG.blockStates().decode(new StringTag("minecraft:stone"));
    private static final Stack COBBLE=new Stack(StockItemData.id("minecraft:cobblestone"),1,List.of());
    private static final ChunkPos C=new ChunkPos(0,0);
    private static final List<BlockPos> TARGETS=List.of(new BlockPos(3,64,6),new BlockPos(4,64,6),new BlockPos(5,64,6));
    private static final int ITEM_ENTITY=StatisticRegistry.VANILLA_26_4_1.entityTypeId("minecraft:item");
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void eq(Object a,Object b,String why){check(Objects.equals(a,b),why+": "+a+" != "+b);}
    private static String name(byte[] p)throws Exception{return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt());}
    private static void prepare(Path root)throws Exception{
        var dir=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/region"));var states=REG.blockStates();
        var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);
        for(int x=0;x<16;x++)for(int z=0;z<16;z++)floor.set(x,15,z,STONE);
        var section=ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,states,floor);
        for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++){
            var at=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(at,-4).withSection(section);
            if(at.equals(C)){
                var targets=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);
                for(var target:TARGETS)targets.set(target.x(),0,target.z(),STONE);
                doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,states,targets));
            }
            var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));f.put("block_entities",new ListTag(0,List.of()));
            try(var file=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),false)){doc.withTag(new CompoundTag(f)).writeTo(file,AnvilCompression.DEFLATE,1);}
        }
        var players=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        var item=new CompoundTag(Map.of("Slot",new ByteTag((byte)0),"id",new StringTag("minecraft:iron_pickaxe"),
                "count",new IntTag(1),"components",new CompoundTag(Map.of("minecraft:damage",new IntTag(3)))));
        players.save(A.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("Inventory",new ListTag(10,List.of(item)),
                "SelectedItemSlot",new IntTag(0),"playerGameType",new IntTag(0))),OVER,
                new SavedPlayerPosition.Position(3.5,64,3.5),new SavedPlayerPosition.Rotation(0,0)));
        players.save(B.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("playerGameType",new IntTag(1))),OVER,
                new SavedPlayerPosition.Position(8.5,64,3.5),new SavedPlayerPosition.Rotation(0,0)));
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(root.resolve("data/minecraft/game_rules.dat")),
                new CompoundTag(Map.of("minecraft:block_drops",new ByteTag((byte)0),"minecraft:spawn_mobs",new ByteTag((byte)0))),ignored->{});
    }
    private static void physical(Path root,UUID drop)throws Exception{
        try(var saved=SavedWorldStart.open(root)){eq(saved.stockGameRules().flag("block_drops"),false,"cold rule");}
        try(var region=AnvilRegionFile.openReadOnly(root.resolve("dimensions/minecraft/overworld/region"),0,0)){
            var blocks=ChunkNbtDocument.readFrom(region,C).orElseThrow().section(4).orElseThrow()
                    .palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
            for(var p:TARGETS)eq(blocks.get(p.x(),0,p.z()),0,"physical mined target "+p);
        }
        var storage=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities"));
        var rows=storage.read(C).entities();eq(rows.size(),1,"one physical native drop");
        var row=rows.getFirst();eq(row.children().get("id"),new StringTag("minecraft:item"),"cold drop kind");
        eq(StockItemData.fromSaved((CompoundTag)row.children().get("Item"),true).stack(),COBBLE,"cold drop stack");
        var parts=new int[]{(int)(drop.getMostSignificantBits()>>>32),(int)drop.getMostSignificantBits(),
                (int)(drop.getLeastSignificantBits()>>>32),(int)drop.getLeastSignificantBits()};
        eq(row.children().get("UUID"),new IntArrayTag(parts),"same live drop UUID");
        var player=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC()).load(A.id()).orElseThrow().data();
        var inv=(ListTag)player.children().get("Inventory");
        var held=inv.elements().stream().filter(t->t instanceof CompoundTag c&&new ByteTag((byte)0).equals(c.children().get("Slot")))
                .map(t->StockItemData.fromSaved((CompoundTag)t,true).stack()).findFirst().orElseThrow();
        eq(ScalarItemStacks.builtin().effective(held,ScalarItemStacks.Component.DAMAGE),new ScalarItemStacks.NumberValue(6),"exact three wear increments");
        eq(new PlayerStatisticsFiles(root).load(A.id(),false).orElseThrow().value("minecraft:mined","minecraft:stone"),3,"cold mined count");
    }
    private record Seen(long tick,List<Integer> blocks,List<LiveItemEntities.View> items){}
    private static final class Wire {
        final List<PlayEntityPackets.Spawn> items=new ArrayList<>();
        final List<byte[]> metadata=new ArrayList<>();
        void saw(byte[] p)throws Exception{
            switch(name(p)){
                case "add_entity"->{var q=PlayEntityPackets.read(p);if(q instanceof PlayEntityPackets.Spawn s&&s.type()==ITEM_ENTITY)items.add(s);}
                case "set_entity_data"->metadata.add(p);
                default->{}
            }
        }
    }
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(path==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(path),tmp=Files.createTempDirectory("stock-live-block-drops-tcp");
        try{
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            Path world=tmp.resolve("world");StockWorldInitializer.createFlat(world,assets,42);prepare(world);
            UUID drop=exercise(world,assets,registry);physical(world,drop);
        }finally{try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("actual encrypted survival mining: false/true/false at completion, three stone blocks and tool wear/stats, exactly one tracked cold cobblestone, both real peers and two healthy saves");
    }
    private static UUID exercise(Path root,Path assets,PinnedVanillaRegistrySnapshot registry)throws Exception{
        var rate=new TickRate();rate.setRate(40);
        var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("live-block-drops",SERVER,32,true,rate,()->17L,2,2000,Duration.ofSeconds(8));
        var stop=new AtomicBoolean();var seen=new AtomicReference<Seen>();var onGround=new AtomicBoolean();
        var authorized=new AtomicInteger();var denied=new AtomicInteger();var rule=new AtomicBoolean();
        var observer=new PreparedCohortService.AfterTick(){
            PreparedCohortService.TicketedWorld owner;
            public void worldOpened(PreparedCohortService.TicketedWorld value)throws java.io.IOException{
                owner=value;owner.bindFunctionRunner(ignored->{});owner.setGameRule("spawn_mobs",0);owner.setGameRule("random_tick_speed",0);
                owner.setGameRule("advance_weather",0);eq(owner.gameRule("block_drops"),0,"physical startup rule false");
            }
            public int operatorLevel(UUID id){return id.equals(B.id())?2:0;}
            public Optional<List<byte[]>> command(PreparedCohortService.Player p,String line,List<PreparedCohortService.Player> online,
                    PreparedCohortService.CommandAccess access)throws java.io.IOException{
                var reply=StockGameRuleCommands.execute(line,operatorLevel(p.id()),true,p,owner,access,owner.stockGameRules());
                if(line.startsWith("gamerule block_drops ")){
                    if(p.id().equals(A.id())){check(reply.isEmpty(),"non-op mutation refused");denied.incrementAndGet();}
                    else {check(reply.isPresent(),"allowed stock rule refused");authorized.incrementAndGet();}
                }
                return reply;
            }
            public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players){
                if(players.size()==2){
                    var a=players.stream().filter(p->p.id().equals(A.id())).findFirst().orElseThrow();
                    onGround.set(a.motion().physics().onGround());
                    try{
                        rule.set(owner.gameRule("block_drops")!=0);
                        var level=owner.level(OVER);
                        var blocks=TARGETS.stream().map(p->level.block(new calcite.game.BlockPos(p.x(),p.y(),p.z())).orElse(-1)).toList();
                        seen.set(new Seen(tick,blocks,owner.liveItems(OVER).orElseThrow().views()));
                    }catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}
                }
                return !stop.get();
            }
        };
        var pub=new LiveBlockPublications();var factory=LocatorStockWorldFixture.factory(assets,registry,pub,rate);
        var status=new WireServer.Status(2,0,"live block drops fixture",List.of(),Optional.empty(),true,"");
        var authority=java.security.KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic();var chat=new PreparedCohortService.ChatPolicy(List.of(authority),100,100);
        UUID drop;
        try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2);var service=Executors.newSingleThreadExecutor()){
            var address=listener.boundAddress();
            var drive=service.submit(()->PreparedCohortService.runWithTicketedWorld(listener,root,registry,
                    (n,digest,ip)->List.of(A,B).stream().filter(p->p.name().equals(n)).findFirst(),policy,
                    (ack,placed)->new PreparedJoinPresentation.OwnerView(status,2,2,0,rate.snapshot(),recipes,effects,
                            new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                    observer,factory,pub,chat));
            try(var sa=new Socket();var sb=new Socket()){
                var aw=new Wire();var bw=new Wire();var a=join(sa,address,A,aw);var b=join(sb,address,B,bw);
                SavedWorldTcpAdmissionTest.until(()->seen.get()!=null&&seen.get().blocks.equals(List.of(STONE,STONE,STONE)));
                a.send(PlayMovementPackets.write(new PlayMovementPackets.Position(3.5,64,3.5,1)));
                a.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                SavedWorldTcpAdmissionTest.until(onGround::get);
                a.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("gamerule block_drops true")));
                readMessage(a,"command.unknown.command",aw);SavedWorldTcpAdmissionTest.until(()->denied.get()==1);
                eq(rule.get(),false,"non-op cannot change rule");
                for(int i=0;i<TARGETS.size();i++){
                    var p=TARGETS.get(i);int start=41+2*i;
                    a.send(action(PlayerDigging.Action.START_DESTROY_BLOCK,p,start));
                    readAck(a,start,aw);check(seen.get().blocks.get(i)==STONE,"stone still present at START "+i);
                    // Change after START but before STOP: the native completion cut owns suppression.
                    if(i>0){
                        b.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("gamerule block_drops "+(i==1?"true":"false"))));
                        readMessage(b,"commands.gamerule.set",bw);
                        final boolean expected=i==1;SavedWorldTcpAdmissionTest.until(()->rule.get()==expected);
                    }
                    long begin=seen.get().tick;SavedWorldTcpAdmissionTest.until(()->seen.get().tick>=begin+20);
                    a.send(action(PlayerDigging.Action.STOP_DESTROY_BLOCK,p,start+1));readAck(a,start+1,aw);
                    final int at=i;SavedWorldTcpAdmissionTest.until(()->seen.get().blocks.get(at)==0);
                    var rows=seen.get().items;
                    eq(rows.size(),i==0?0:1,"current completion drop count "+i);
                    if(i>0)eq(rows.getFirst().stack(),COBBLE,"exact existing stock cobblestone");
                }
                eq(authorized.get(),2,"two authorized commands");drop=seen.get().items.getFirst().uuid();
                a.send(PlayRespawnPackets.writeClientCommand(PlayRespawnPackets.ClientCommand.REQUEST_STATS));
                var mined=StatisticRegistry.VANILLA_26_4_1.find("minecraft:mined","minecraft:stone").orElseThrow();
                boolean stat=false;
                for(int i=0;i<1024;i++){
                    var p=a.read();aw.saw(p);
                    if(name(p).equals("award_stats")){
                        check(PlayStatsPackets.readAward(p).stats().contains(new PlayStatsPackets.Stat(PlayStatsPackets.Kind.MINED,mined.value(),3)),
                                "actual mined count includes suppressed drops");
                        stat=true;break;
                    }
                    keepAlive(a,p);
                }check(stat,"actual statistics reply");
                stop.set(true);drain(a,aw);drain(b,bw);
                int liveId=seen.get().items.getFirst().entity();
                eq(aw.items.stream().map(PlayEntityPackets.Spawn::uuid).toList(),List.of(drop),"miner gets only actual enabled item");
                eq(bw.items.stream().map(PlayEntityPackets.Spawn::uuid).toList(),List.of(drop),"peer gets only actual enabled item");
                byte[] expected=PlayItemEntityPackets.metadata(liveId,COBBLE);
                check(aw.metadata.stream().anyMatch(p->Arrays.equals(p,expected))&&bw.metadata.stream().anyMatch(p->Arrays.equals(p,expected)),
                        "both existing tracker audiences receive exact cobblestone stack metadata");
            }finally{stop.set(true);var result=drive.get(30,TimeUnit.SECONDS);
                check(result.exits().size()==2&&result.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"unhealthy cohort "+result.exits());}
        }
        return drop;
    }
    private static byte[] action(PlayerDigging.Action action,BlockPos at,int sequence){
        return PlayBlockActionPackets.writeAction(new PlayBlockActionPackets.PlayerAction(action.ordinal(),at.pack(),1,sequence));
    }
    private static SavedWorldTcpAdmissionTest.Client join(Socket socket,InetSocketAddress address,LoginPackets.Profile profile,Wire wire)throws Exception{
        socket.connect(address);socket.setSoTimeout(12000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
        c.configure(profile,address.getPort(),profile.id(),SERVER,false);check(Arrays.equals(ConfigurationPackets.finish(),c.read()),"finish");c.send(ConfigurationPackets.acceptedFinish());
        for(int i=0;i<512;i++){
            var p=c.read();wire.saw(p);switch(name(p)){
                case "player_position"->{SavedWorldTcpAdmissionTest.ack(c,PlayJoinBootstrap.readPosition(p));c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));}
                case "chunk_batch_finished"->{c.send(PlayWorldPackets.writeBatchAcknowledged(30));return c;}
                default->keepAlive(c,p);
            }
        }
        throw new AssertionError("missing initial chunk batch");
    }
    private static void readAck(SavedWorldTcpAdmissionTest.Client c,int sequence,Wire wire)throws Exception{
        for(int i=0;i<1024;i++){
            var p=c.read();wire.saw(p);
            if(name(p).equals("block_changed_ack")&&PlayBlockActionPackets.readResponse(p).equals(new PlayBlockActionPackets.Ack(sequence)))return;
            keepAlive(c,p);
        }
        throw new AssertionError("missing block acknowledgement "+sequence);
    }
    private static void keepAlive(SavedWorldTcpAdmissionTest.Client c,byte[] p)throws Exception{
        if(name(p).equals("keep_alive"))c.send(ConnectionPackets.keepAlive(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.SERVERBOUND,
                ConnectionPackets.readKeepAlive(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,p)));
    }
    private static void readMessage(SavedWorldTcpAdmissionTest.Client c,String key,Wire wire)throws Exception{
        for(int i=0;i<1024;i++){
            var p=c.next();if(p==null)break;wire.saw(p);
            if(name(p).equals("system_chat")){
                var msg=PlayChatPresentation.decodeSystem(p);
                if(msg.content() instanceof CompoundTag tag&&new StringTag(key).equals(tag.children().get("translate")))return;
            }
            keepAlive(c,p);
        }
        throw new AssertionError("command reply absent "+key);
    }
    private static void drain(SavedWorldTcpAdmissionTest.Client c,Wire wire)throws Exception{
        for(int i=0;i<1024;i++){var p=c.next();if(p==null)return;wire.saw(p);}
        throw new AssertionError("did not drain");
    }
}
