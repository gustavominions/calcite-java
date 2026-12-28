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

/** One actual stock listener is rebuilt on its same encrypted transport and ticket graph. */
public final class StockRegistryRefreshTcpTest{
    static final UUID SERVER=new UUID(1743,1);
    static final LoginPackets.Profile A=new LoginPackets.Profile(new UUID(1743,2),"Alex",List.of());
    static final LoginPackets.Profile B=new LoginPackets.Profile(new UUID(1743,3),"Steve",List.of());
    static final String DIM="minecraft:overworld";
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static String name(byte[] p)throws Exception{return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt());}
    static void seed(Path world)throws Exception{
        var dir=Files.createDirectories(world.resolve("dimensions/minecraft/overworld/region"));
        for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++){
            var at=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(at,-4);
            var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));f.put("block_entities",new ListTag(0,List.of()));
            try(var file=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),false)){doc.withTag(new CompoundTag(f)).writeTo(file,AnvilCompression.DEFLATE,1);}
        }
        var stone=new CompoundTag(Map.of("Slot",new ByteTag((byte)2),"id",new StringTag("minecraft:stone"),"count",new IntTag(5)));
        new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC()).save(A.id(),PlayerSaveFiles.withPose(new CompoundTag(
                Map.of("SelectedItemSlot",new IntTag(2),"Inventory",new ListTag(10,List.of(stone)),"playerGameType",new IntTag(1))),
                DIM,new SavedPlayerPosition.Position(1.5,64,1.5),new SavedPlayerPosition.Rotation(30,12)));
        new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC()).save(B.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("playerGameType",new IntTag(1))),
                DIM,new SavedPlayerPosition.Position(8.5,64,1.5),new SavedPlayerPosition.Rotation(0,0)));
    }
    static final class Frame{
        Map<ChunkPos,String> chunks=new HashMap<>();
        byte[] inventory,board,commands; int entity,warp,slot,permission; boolean fresh;
        void accept(byte[] p,SavedWorldTcpAdmissionTest.Client c)throws Exception{
            switch(name(p)){
                case "entity_event"->permission=PlayJoinBootstrap.readEntityEvent(p).event()-24;
                case "login"->entity=PlayJoinPackets.readLogin(p).entityId();
                case "player_position"->{var pos=PlayJoinBootstrap.readPosition(p);warp=pos.teleportId();SavedWorldTcpAdmissionTest.ack(c,pos);
                    c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));}
                case "container_set_content"->inventory=p;
                case "set_objective"->board=p;
                case "commands"->commands=p;
                case "server_data"->fresh=true;
                case "set_held_slot"->slot=PlayJoinPackets.readHeldSlot(p);
                case "level_chunk_with_light"->{var at=ChunkPacket.decode(p).position();
                    check(chunks.put(at,HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(p)))==null,"duplicate chunk "+at);}
                case "chunk_batch_finished"->c.send(PlayWorldPackets.writeBatchAcknowledged(64));
                default->{}
            }
        }
    }
    static byte[] board(String name)throws Exception{return new PlayScoreboardPackets.SetObjective(name,new PlayScoreboardPackets.Add(
            new PlayScoreboardPackets.ObjectiveView(new StringTag(name),PlayScoreboardPackets.Render.INTEGER,Optional.empty()))).encode();}
    public static void main(String[] args)throws Exception{
        String ap=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(ap==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(ap),dir=Files.createTempDirectory("stock-registry-refresh-"),world=dir.resolve("world");
        try{
            StockWorldInitializer.createFlat(world,assets,42);seed(world);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            var pub=new LiveBlockPublications();var rate=new TickRate();rate.setRate(40);
            var policy=new PreparedCohortService.Policy("stock registry",SERVER,32,true,rate,()->17L,2,1600,Duration.ofSeconds(8));
            var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
            var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
            var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
            var asked=new AtomicBoolean();var stop=new AtomicBoolean();var epoch=new AtomicBoolean();var seq=new AtomicLong();
            var secondVerified=new CountDownLatch(1);var secondConfigured=new AtomicBoolean();var auth=new AtomicInteger();var placements=new AtomicReference<RegionScheduler.Placement>();
            var status=new WireServer.Status(1,0,"stock registry fixture",List.of(),Optional.empty(),false,"");
            byte[] firstBoard=board("initial"),nextBoard=board("live");
            var actions=new PreparedCohortService.AfterTick(){
                PreparedCohortService.TicketedWorld level;
                public int operatorLevel(UUID id){return epoch.get()&&id.equals(A.id())?2:0;}
                public boolean enablesSameStockRegistryRefresh(){return true;}
                public boolean requestsSameStockRegistryRefresh(long t,PreparedCohortService.Player player){
                    if(!A.id().equals(player.id()))return false;seq.set(player.selectorEntered());return player.motion().loaded()&&!player.motion().awaitingTeleport()&&asked.compareAndSet(true,false);
                }
                public void worldOpened(PreparedCohortService.TicketedWorld w)throws java.io.IOException{
                    level=w;w.bindFunctionRunner(s->{});w.setGameRule("spawn_mobs",0);w.setGameRule("random_tick_speed",0);w.setGameRule("advance_weather",0);
                }
                public List<byte[]> scoreboardJoinState(){return List.of(epoch.get()?nextBoard:firstBoard);}
                public boolean continuePlaying(long t,List<PreparedCohortService.Player> players){
                    placements.set(level.regionPlacement());return !stop.get();
                }
            };
            try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,22000,2);
                var worker=Executors.newSingleThreadExecutor();var arrivals=Executors.newSingleThreadExecutor()){
                var drive=worker.submit(()->PreparedCohortService.runWithTicketedWorld(listener,world,registry,(n,digest,ip)->{
                    auth.incrementAndGet();if(n.equals(B.name())){secondVerified.countDown();return Optional.of(B);}return n.equals(A.name())?Optional.of(A):Optional.empty();},policy,(a,j)->new PreparedJoinPresentation.OwnerView(
                            status,0,1,0,rate.snapshot(),recipes,effects,new PreparedOverworldEnvironment.Levels(0,0,0,0),
                            new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                        actions,LocatorStockWorldFixture.factory(assets,registry,pub,rate),pub));
                try(var socket=new Socket()){
                    socket.connect(listener.boundAddress());socket.setSoTimeout(12000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
                    c.configure(A,listener.boundAddress().getPort(),A.id(),SERVER,false);check(Arrays.equals(c.read(),ConfigurationPackets.finish()),"initial finish");
                    c.send(ConfigurationPackets.acceptedFinish());var initial=new Frame();while(initial.chunks.size()<49)initial.accept(c.read(),c);
                    check(initial.fresh&&Arrays.equals(initial.board,firstBoard)&&initial.slot==2&&initial.inventory!=null,"actual stock join");
                    var tickets=placements.get().tickets();long order=seq.get();check(order>0,"admitted selector receipt");
                    asked.set(true);for(;;){byte[] p=c.read();if(name(p).equals("start_configuration"))break;initial.accept(p,c);}
                    var newcomer=arrivals.submit(()->{
                        try(var other=new Socket()){
                            other.connect(listener.boundAddress());other.setSoTimeout(12000);var b=new SavedWorldTcpAdmissionTest.Client(other);
                            b.configure(B,listener.boundAddress().getPort(),B.id(),SERVER,false);
                            secondConfigured.set(true);check(Arrays.equals(b.read(),ConfigurationPackets.finish()),"new peer finish");
                            b.send(ConfigurationPackets.acceptedFinish());var view=new Frame();while(view.chunks.size()<49)view.accept(b.read(),b);
                            other.shutdownOutput();return view.entity;
                        }
                    });
                    check(secondVerified.await(5,TimeUnit.SECONDS),"next peer passed ordinary verifier");
                    c.send(RegistryReconfiguration.ackPacket());var offered=ConfigurationPackets.readKnownPacks(PacketRegistry.Direction.CLIENTBOUND,c.read());
                    c.send(ConfigurationPackets.writeKnownPacks(PacketRegistry.Direction.SERVERBOUND,offered));
                    for(String id:PinnedVanillaRegistrySnapshot.REGISTRY_ORDER)eq(ConfigurationPackets.readRegistry(c.read()).id(),id);
                    check(!ConfigurationPackets.readTags(c.read()).isEmpty(),"stock tags");check(Arrays.equals(c.read(),ConfigurationPackets.finish()),"finish");
                    eq(placements.get().tickets(),tickets);check(!secondConfigured.get(),"new admission cannot configure ahead of retained peer");epoch.set(true);c.send(ConfigurationPackets.acceptedFinish());
                    var resumed=new Frame();while(resumed.chunks.size()<49)resumed.accept(c.read(),c);
                    eq(resumed.entity,initial.entity);eq(resumed.warp,initial.warp+1);eq(initial.permission,0);eq(resumed.permission,2);check(Arrays.equals(resumed.commands,CommandTreePacket.write(calcite.command.StockCommandTree.player(2))),"commands for actual current permission");eq(resumed.slot,2);eq(resumed.chunks,initial.chunks);
                    check(!resumed.fresh&&Arrays.equals(resumed.inventory,initial.inventory)&&Arrays.equals(resumed.board,nextBoard),"current view and inventory");
                    eq(seq.get(),order);eq(auth.get(),2);check(newcomer.get(15,TimeUnit.SECONDS)!=initial.entity,"waiting verified peer joined separately");
                    socket.shutdownOutput();
                }catch(Exception|AssertionError failure){stop.set(true);throw new AssertionError("stock registry failed "+drive.get(30,TimeUnit.SECONDS).exits(),failure);}finally{stop.set(true);}
                var report=drive.get(30,TimeUnit.SECONDS);check(report.exits().size()==2&&report.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"exit "+report.exits());
            }
            var saved=new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC()).load(A.id()).orElseThrow().data();
            eq(saved.children().get("SelectedItemSlot"),new IntTag(2));eq(((ListTag)saved.children().get("Inventory")).elements().size(),1);
            System.out.println("encrypted stock refresh: retained entity, tickets, selector, 49 exact chunks, fresh permission + board and preserved inventory; second verified login waits then joins, two healthy saves");
        }finally{try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
