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

/** Two actual stock listeners are rebuilt on its same encrypted transport and ticket graph. */
public final class StockRegistryRefreshTcpTest{
    static final UUID SERVER=new UUID(1743,1);
    static final LoginPackets.Profile A=new LoginPackets.Profile(new UUID(1743,2),"Alex",List.of());
    static final LoginPackets.Profile B=new LoginPackets.Profile(new UUID(1743,3),"Steve",List.of());
    static final LoginPackets.Profile C=new LoginPackets.Profile(new UUID(1743,4),"Sam",List.of());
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
        for(var peer:List.of(B,C))new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC()).save(peer.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("playerGameType",new IntTag(1))),
                DIM,new SavedPlayerPosition.Position(8.5,64,1.5),new SavedPlayerPosition.Rotation(0,0)));
    }
    static final class Frame{
        Map<ChunkPos,String> chunks=new HashMap<>();
        byte[] inventory,board,commands; int entity,warp,slot,permission; List<UUID> roster; boolean fresh;
        void accept(byte[] p,SavedWorldTcpAdmissionTest.Client c)throws Exception{
            switch(name(p)){
                case "entity_event"->{var event=PlayJoinBootstrap.readEntityEvent(p);if(event.entityId()==entity)permission=event.event()-24;}
                case "player_info_update"->{if(roster==null)roster=PlayPlayerListPacket.readUpdate(p).entries().stream().map(PlayPlayerListPacket.Entry::id).toList();}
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
    static SavedWorldTcpAdmissionTest.Client join(Socket socket,PreparedCohortListener listener,LoginPackets.Profile who)throws Exception{
        socket.connect(listener.boundAddress());socket.setSoTimeout(12000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
        c.configure(who,listener.boundAddress().getPort(),who.id(),SERVER,false);
        check(Arrays.equals(c.read(),ConfigurationPackets.finish()),"initial finish");c.send(ConfigurationPackets.acceptedFinish());return c;
    }
    static Frame readView(SavedWorldTcpAdmissionTest.Client c)throws Exception{
        var frame=new Frame();while(frame.chunks.size()<49)frame.accept(c.read(),c);return frame;
    }
    static void start(SavedWorldTcpAdmissionTest.Client c,Frame frame)throws Exception{
        for(;;){byte[] p=c.read();if(name(p).equals("start_configuration"))return;frame.accept(p,c);}
    }
    static void configureAgain(SavedWorldTcpAdmissionTest.Client c)throws Exception{
        c.send(RegistryReconfiguration.ackPacket());var offered=ConfigurationPackets.readKnownPacks(PacketRegistry.Direction.CLIENTBOUND,c.read());
        c.send(ConfigurationPackets.writeKnownPacks(PacketRegistry.Direction.SERVERBOUND,offered));
        for(String id:PinnedVanillaRegistrySnapshot.REGISTRY_ORDER)eq(ConfigurationPackets.readRegistry(c.read()).id(),id);
        check(!ConfigurationPackets.readTags(c.read()).isEmpty(),"stock tags");check(Arrays.equals(c.read(),ConfigurationPackets.finish()),"finish");
    }
    static void verify(Frame initial,Frame resumed,int permission,Set<UUID> roster,byte[] currentBoard)throws Exception{
        eq(resumed.entity,initial.entity);eq(resumed.warp,initial.warp+1);eq(resumed.slot,initial.slot);eq(resumed.chunks,initial.chunks);
        eq(initial.permission,0);eq(resumed.permission,permission);eq(Set.copyOf(resumed.roster),roster);
        check(resumed.roster.size()==roster.size(),"unique roster");check(Arrays.equals(resumed.commands,CommandTreePacket.write(calcite.command.StockCommandTree.player(permission))),"current permission tree");
        check(!resumed.fresh&&Arrays.equals(resumed.inventory,initial.inventory)&&Arrays.equals(resumed.board,currentBoard),"current board and inventory");
    }
    public static void main(String[] args)throws Exception{
        String ap=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(ap==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(ap),dir=Files.createTempDirectory("stock-registry-refresh-"),world=dir.resolve("world");
        try{
            StockWorldInitializer.createFlat(world,assets,42);seed(world);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            var pub=new LiveBlockPublications();var rate=new TickRate();rate.setRate(40);
            var policy=new PreparedCohortService.Policy("stock registry",SERVER,32,true,rate,()->17L,3,1600,Duration.ofSeconds(8));
            var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
            var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
            var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
            var asked=new AtomicBoolean();var stop=new AtomicBoolean();var epoch=new AtomicBoolean();var seq=new ConcurrentHashMap<UUID,Long>();
            var pending=new AtomicBoolean();var ready=ConcurrentHashMap.<UUID>newKeySet();
            var secondVerified=new CountDownLatch(1);var secondConfigured=new AtomicBoolean();var auth=new AtomicInteger();var placements=new AtomicReference<RegionScheduler.Placement>();
            var status=new WireServer.Status(1,0,"stock registry fixture",List.of(),Optional.empty(),false,"");
            byte[] firstBoard=board("initial"),nextBoard=board("live");
            var actions=new PreparedCohortService.AfterTick(){
                PreparedCohortService.TicketedWorld level;
                public int operatorLevel(UUID id){return epoch.get()&&id.equals(A.id())?2:0;}
                public boolean enablesSameStockRegistryRefresh(){return true;}
                public boolean requestsSameStockRegistryRefresh(long t,PreparedCohortService.Player player){
                    if(player.motion().loaded()&&!player.motion().awaitingTeleport()){
                        ready.add(player.id());seq.put(player.id(),player.selectorEntered());
                        return asked.get()&&!C.id().equals(player.id());
                    }return false;
                }
                public void worldOpened(PreparedCohortService.TicketedWorld w)throws java.io.IOException{
                    level=w;w.bindFunctionRunner(s->{});w.setGameRule("spawn_mobs",0);w.setGameRule("random_tick_speed",0);w.setGameRule("advance_weather",0);
                }
                public List<byte[]> scoreboardJoinState(){return List.of(epoch.get()?nextBoard:firstBoard);}
                public boolean continuePlaying(long t,List<PreparedCohortService.Player> players){
                    throw new AssertionError("registry-aware owner callback required");
                }
                public boolean continuePlaying(long t,List<PreparedCohortService.Player> players,boolean switching){
                    placements.set(level.regionPlacement());pending.set(switching);if(switching)asked.set(false);return !stop.get();
                }
            };
            try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,22000,3);
                var worker=Executors.newSingleThreadExecutor();var arrivals=Executors.newSingleThreadExecutor()){
                var drive=worker.submit(()->PreparedCohortService.runWithTicketedWorld(listener,world,registry,(n,digest,ip)->{
                    auth.incrementAndGet();if(n.equals(C.name()))secondVerified.countDown();return List.of(A,B,C).stream().filter(x->x.name().equals(n)).findFirst();},policy,(a,j)->new PreparedJoinPresentation.OwnerView(
                            status,0,1,0,rate.snapshot(),recipes,effects,new PreparedOverworldEnvironment.Levels(0,0,0,0),
                            new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                        actions,LocatorStockWorldFixture.factory(assets,registry,pub,rate),pub));
                try(var socket=new Socket();var peer=new Socket()){
                    var c=join(socket,listener,A);var initial=readView(c);
                    var b=join(peer,listener,B);var initialB=readView(b);
                    SavedWorldTcpAdmissionTest.until(()->ready.containsAll(Set.of(A.id(),B.id())));
                    check(initial.fresh&&initialB.fresh&&Arrays.equals(initial.board,firstBoard)&&initial.slot==2&&initial.inventory!=null,"actual stock joins");
                    var tickets=placements.get().tickets();var orders=Map.copyOf(seq);
                    asked.set(true);start(c,initial);start(b,initialB);
                    check(pending.get(),"both listeners switching");
                    var newcomer=arrivals.submit(()->{
                        try(var other=new Socket()){
                            var third=join(other,listener,C);secondConfigured.set(true);var view=readView(third);
                            other.shutdownOutput();return view.entity;
                        }
                    });
                    check(secondVerified.await(5,TimeUnit.SECONDS),"next peer passed ordinary verifier");
                    configureAgain(c);configureAgain(b);
                    eq(placements.get().tickets(),tickets);check(!secondConfigured.get(),"initial join held");
                    epoch.set(true);c.send(ConfigurationPackets.acceptedFinish());var resumed=readView(c);
                    verify(initial,resumed,2,Set.of(A.id(),B.id()),nextBoard);
                    // First peer is back in Play, but the second still owns the join/restart gate.
                    eq(placements.get().tickets(),tickets);check(pending.get()&&!secondConfigured.get(),"last configuring peer retains barrier");
                    b.send(ConfigurationPackets.acceptedFinish());var resumedB=readView(b);
                    verify(initialB,resumedB,0,Set.of(A.id(),B.id()),nextBoard);
                    SavedWorldTcpAdmissionTest.until(()->!pending.get());
                    check(newcomer.get(15,TimeUnit.SECONDS)!=initial.entity,"waiting verified peer joined separately");
                    eq(seq.get(A.id()),orders.get(A.id()));eq(seq.get(B.id()),orders.get(B.id()));eq(auth.get(),3);
                    socket.shutdownOutput();peer.shutdownOutput();
                }catch(Exception|AssertionError failure){stop.set(true);throw new AssertionError("stock registry failed "+drive.get(30,TimeUnit.SECONDS).exits(),failure);}finally{stop.set(true);}
                var report=drive.get(30,TimeUnit.SECONDS);check(report.exits().size()==3&&report.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"exit "+report.exits());
            }
            var saved=new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC()).load(A.id()).orElseThrow().data();
            eq(saved.children().get("SelectedItemSlot"),new IntTag(2));eq(((ListTag)saved.children().get("Inventory")).elements().size(),1);
            System.out.println("encrypted two-peer stock refresh: same identities, tickets, selector, 98 exact chunks, current tab roster, permission/board and inventory; third verified login held until LAST existing peer; three healthy saves");
        }finally{try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
