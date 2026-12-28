package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.plugin.*;
import calcite.plugin.wasm.ChicoryEndpoint;
import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import java.net.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static calcite.world.LocalStockMenuTcpTest.*;

/** Actual encrypted stock peer with an operator-admitted, explicitly granted local Wasm menu. */
public final class ChicoryVirtualMenuTcpFixture {
    static final LoginPackets.Profile B=new LoginPackets.Profile(new UUID(1781,3),"Steve",List.of());
    public static void main(String[] args)throws Exception{
        String a=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(a==null)throw new IllegalStateException("stock play assets required");
        Path assets=Path.of(a),tmp=Files.createTempDirectory("chicory-stock-menu");
        try{
            var root=tmp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            var dir=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/region"));
            for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++){
                var at=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(at,-4);
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));f.put("block_entities",new ListTag(0,List.of()));
                try(var file=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),false)){doc.withTag(new CompoundTag(f)).writeTo(file,AnvilCompression.DEFLATE,1);}
            }
            var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            saves.save(A.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("playerGameType",new IntTag(1))),OVER,
                    new SavedPlayerPosition.Position(1.5,64,1.5),new SavedPlayerPosition.Rotation(0,0)));
            saves.save(B.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("playerGameType",new IntTag(1))),OVER,
                    new SavedPlayerPosition.Position(3.5,64,1.5),new SavedPlayerPosition.Rotation(0,0)));
            var bytes=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/stock-virtual-menu.hex")).replaceAll("\\s",""));
            var manifest=new CalciteV1LoaderPreview.Descriptor("menus",1,25,List.of(779L),List.of("events","virtual","world_write"));
            var approved=ChicoryEndpoint.stockMenuModule(manifest,bytes);
            try{ChicoryEndpoint.module("menus",bytes).open();throw new AssertionError("default ABI linked new menu imports");}
            catch(IllegalArgumentException refused){check(refused.getMessage().contains("requires ABI 1.4"),"default import denial: "+refused);}
            var priorErr=System.err;var logs=new java.io.ByteArrayOutputStream();
            try(var capture=new java.io.PrintStream(logs,true,java.nio.charset.StandardCharsets.UTF_8)){
                System.setErr(capture);try{exercise(root,assets,tmp.resolve("plugin-data"),approved);}finally{System.setErr(priorErr);priorErr.print(logs.toString(java.nio.charset.StandardCharsets.UTF_8));}
            }
            var logged=logs.toString(java.nio.charset.StandardCharsets.UTF_8);
            check(logged.lines().filter(l->l.equals("plugin menus [2] menu-closed")).count()==3,"three interactive guest final top assertions and close notifications");
            for(String result:List.of("drop-cancelled","drop-edited","drop-closed","anvil-closed"))check(logged.lines().filter(l->l.equals("plugin menus [2] "+result)).count()==1,"exact native veto "+result);
            var inv=(ListTag)saves.load(A.id()).orElseThrow().data().children().get("Inventory");
            check(inv!=null&&inv.elements().size()==1,"one cold player slot after guest close");
            check(StockItemData.fromSavedPlay((CompoundTag)inv.elements().getFirst()).stack().equals(stack(7)),"old replacement returned four additional cursor items before new anvil");
            var other=(ListTag)saves.load(B.id()).orElseThrow().data().children().get("Inventory");
            check(other!=null&&other.elements().size()==1&&StockItemData.fromSavedPlay((CompoundTag)other.elements().getFirst()).stack().equals(stack(3)),"other peer retained exact three carried items; stale click after closure did not deposit");
            var disk=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities"));int dropped=0;
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)for(var row:disk.read(new ChunkPos(x,z)).entities()){
                if(row.children().get("id") instanceof StringTag id&&id.value().equals("minecraft:item")&&row.children().get("Item") instanceof CompoundTag saved){
                    var item=StockItemData.fromSavedPlay(saved).stack();check(item.item()==stone,"vetoed special item must not be on the ground");if(item.item()==stone){dropped+=item.count();
                        check(calcite.game.DroppedItem.read(row,saved).thrower().equals(B.id()),"physical top thrower remains exact guest's player");}
                }
            }
            check(dropped==6,"guest top world items exact: 32 opened items = 16 final menu items + 10 cold player + 6 physical world: "+dropped);
        }finally{try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("ok: actual two encrypted Wasm menus; distinct simultaneous opens, synchronous guest events, stale handles and failed-draft rollback, combined edit + other-peer close; cold player stacks 7 and 3, six physical guest-top drops, sixteen guest-asserted final display items = 32; three event16 veto routes no drop/no click; same-player replacement closes old before read-only anvil opens");
    }
    static void exercise(Path root,Path assets,Path data,CalciteV1PluginRuntime.Factory approved)throws Exception{
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var rate=new TickRate();rate.setRate(40);var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("guest-menu",SERVER,32,true,rate,()->17L,2,2000,Duration.ofSeconds(10));
        var stop=new AtomicBoolean();var ready=new AtomicBoolean();
        var actions=new PreparedCohortService.AfterTick(){
            public void worldOpened(PreparedCohortService.TicketedWorld value)throws java.io.IOException{value.bindFunctionRunner(ignored->{});value.setGameRule("spawn_mobs",0);value.setGameRule("random_tick_speed",0);}
            public boolean continuePlaying(long n,List<PreparedCohortService.Player> players){
                if(players.stream().filter(p->(p.id().equals(A.id())||p.id().equals(B.id()))&&p.motion().loaded()&&!p.motion().awaitingTeleport()).count()==2)ready.set(true);
                return !stop.get();
            }
        };
        var host=new CalciteV1CohortRuntime(List.of(new CalciteV1CohortRuntime.Module("menus",69,33,approved)),data,actions);
        var pub=new LiveBlockPublications();var factory=LocatorStockWorldFixture.factory(assets,registry,pub,rate);
        var status=new WireServer.Status(2,0,"guest menu",List.of(),Optional.empty(),true,"");
        var key=java.security.KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic();
        try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2);var pool=Executors.newSingleThreadExecutor()){
            var addr=listener.boundAddress();var drive=pool.submit(()->PreparedCohortService.runWithTicketedWorld(listener,root,registry,
                    (n,h,ip)->n.equals(A.name())?Optional.of(A):n.equals(B.name())?Optional.of(B):Optional.empty(),policy,
                    (ack,placed)->new PreparedJoinPresentation.OwnerView(status,0,2,0,rate.snapshot(),recipes,effects,
                            new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                    host,factory,pub,new PreparedCohortService.ChatPolicy(List.of(key),100,100)));
            try(var socket=new Socket();var other=new Socket()){
                var c=connect(socket,addr,A);var d=connect(other,addr,B);
                SavedWorldTcpAdmissionTest.until(ready::get);
                c.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("vault")));
                var screen=new LocalStockMenuTcpTest.Screen();screen.waitFor(c,()->screen.slots!=null);
                var second=new LocalStockMenuTcpTest.Screen();second.waitFor(d,()->second.slots!=null);
                check(screen.slots.size()==45&&Objects.equals(screen.slots.get(0),stack(7))&&"vault".equals(screen.title),"actual guest initial slots A");
                check(second.slots.size()==45&&Objects.equals(second.slots.get(0),stack(7))&&"vault".equals(second.title),"same call opened actual guest B");
                check(second.slots.get(2).equals(stack(5))&&second.slots.get(3).equals(stack(2)),"take-only full stack and locked stack");
                var diamond=second.slots.get(4);var emerald=second.slots.get(5);var bone=screen.slots.get(2);
                second.click(d,second.state,4,0,4,7,0,0,0);check(second.slots.get(4).equals(diamond),"event16 cancellation leaves exact diamond");
                var editDrop=new PlayContainerPackets.Header(second.id,second.state,(short)5,(byte)0,4);
                d.send(PlayContainerPackets.writeClick(editDrop,new PlayContainerPackets.Predictions(Map.of(),PlayContainerPackets.HashedStack.EMPTY),new PlayContainerPackets.Bounds(codec.itemCount(),codec.componentCount())));
                // Native sends the edited screen/full contents and then the drop's correction.
                // Consume both actual state publications before issuing the next gesture.
                int afterEdit=0;for(int i=0;i<4096&&afterEdit<2;i++){
                    var p=d.read();String kind=name(p);second.accept(p);
                    if("drop edit".equals(second.title)&&kind.equals("container_set_content"))afterEdit++;
                    if(kind.equals("chunk_batch_finished"))d.send(PlayWorldPackets.writeBatchAcknowledged(64));
                }
                check(afterEdit==2&&second.slots.get(5).equals(emerald),"event16 edited menu; emerald not withdrawn");
                second.click(d,second.state,3,1,4,7,0,0,0);check(second.slots.get(3).equals(stack(2)),"locked top cannot throw");
                int staleThrow=second.state;
                second.click(d,second.state,2,1,4,7,0,0,0);check(second.slots.get(2)==null,"ctrl-Q transfers all five from memory top");
                second.click(d,staleThrow,2,1,4,7,0,0,0);check(second.slots.get(2)==null,"stale repeat cannot spawn another world item");
                second.click(d,second.state,0,0,4,6,0,0,0); // one top item to physical world
                second.click(d,second.state,0,1,0,3,0,3,0);
                second.click(d,second.state,0,1,4,3,0,3,0); // nonempty cursor cannot throw from slot
                int stale=second.state;
                screen.click(c,screen.state,0,1,0,3,0,4,0);
                int prior=screen.state;screen.waitFor(c,()->"edited vault".equals(screen.title)&&screen.state!=prior);
                // A's synchronous callback queued A edit and B close; even if B's next
                // packet arrives before its ordinary broadcast, the close wins first.
                var h=new PlayContainerPackets.Header(second.id,stale,(short)1,(byte)1,0);
                d.send(PlayContainerPackets.writeClick(h,new PlayContainerPackets.Predictions(Map.of(),PlayContainerPackets.HashedStack.EMPTY),new PlayContainerPackets.Bounds(codec.itemCount(),codec.componentCount())));
                waitClose(d,second);
                check("drop edit".equals(second.title),"handled failed B draft did not retitle");
                screen.click(c,screen.state,1,1,0,3,1,3,0);
                screen.click(c,screen.state,44,0,0,3,1,0,3); // return three to actual player slot before bone toss
                check(screen.slots.get(2).equals(bone),"bone still in guest top before explicit throw");
                var closeDrop=new PlayContainerPackets.Header(screen.id,screen.state,(short)2,(byte)0,4);
                c.send(PlayContainerPackets.writeClick(closeDrop,new PlayContainerPackets.Predictions(Map.of(),PlayContainerPackets.HashedStack.EMPTY),new PlayContainerPackets.Bounds(codec.itemCount(),codec.componentCount())));
                waitClose(c,screen);
                // A new tracked chest is opened, then a read-only guest anvil replaces that
                // exact same owner's current screen while the player carries four items.
                int old=screen.id;c.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("vault")));
                screen.waitFor(c,()->screen.id!=old&&screen.slots!=null);
                check(screen.slots.get(0).equals(stack(7))&&screen.slots.get(44).equals(stack(3)),"second physical chest and retained prior player stock");
                screen.click(c,screen.state,0,1,0,3,0,4,3);
                int chest=screen.id;c.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("vault")));
                int anvil=0;boolean oldClosed=false;PlayContainerPackets.ContentUpdate<Stack> contents=null;
                for(int i=0;i<4096&&contents==null;i++){
                    var p=c.read();String kind=name(p);
                    if(kind.equals("container_close"))oldClosed=true;
                    else if(kind.equals("open_screen")){
                        var open=PlayContainerPackets.readOpenScreen(p);check(oldClosed&&open.menu()==9&&open.container()!=chest,"actual old close before replacement anvil open");anvil=open.container();
                    }else if(kind.equals("container_set_content")&&anvil>0){var update=PlayContainerPackets.readContent(p,codec.stockMapCodec());if(update.container()==anvil)contents=update;}
                    else if(kind.equals("chunk_batch_finished"))c.send(PlayWorldPackets.writeBatchAcknowledged(64));
                }
                check(contents!=null&&contents.slots().size()==39&&contents.cursor()==null&&contents.slots().get(0).equals(stack(1)),"actual read-only anvil opened, old cursor returned");
                check(contents.slots().subList(3,39).stream().filter(Objects::nonNull).mapToInt(Stack::count).sum()==7,"old cursor merged into actual player stock");
                var click=new PlayContainerPackets.Header(anvil,contents.state(),(short)0,(byte)0,0);
                c.send(PlayContainerPackets.writeClick(click,new PlayContainerPackets.Predictions(Map.of(),PlayContainerPackets.HashedStack.EMPTY),new PlayContainerPackets.Bounds(codec.itemCount(),codec.componentCount())));
                PlayContainerPackets.ContentUpdate<Stack> corrected=null;
                for(int i=0;i<4096&&corrected==null;i++){var p=c.read();String kind=name(p);if(kind.equals("container_set_content")){var update=PlayContainerPackets.readContent(p,codec.stockMapCodec());if(update.container()==anvil&&update.state()!=contents.state())corrected=update;}else if(kind.equals("chunk_batch_finished"))c.send(PlayWorldPackets.writeBatchAcknowledged(64));}
                check(corrected!=null&&corrected.slots().equals(contents.slots())&&corrected.cursor()==null,"read-only anvil button cannot move any stock");
                c.send(PlayContainerPackets.writeClose(anvil));boolean playerRepair=false;
                for(int i=0;i<4096&&!playerRepair;i++){var p=c.read();String kind=name(p);if(kind.equals("container_set_content"))playerRepair=PlayContainerPackets.readContent(p,codec.stockMapCodec()).container()==0;else if(kind.equals("chunk_batch_finished"))c.send(PlayWorldPackets.writeBatchAcknowledged(64));}
                check(playerRepair,"client closed read-only replacement, exact player repair");
                socket.shutdownOutput();other.shutdownOutput();stop.set(true);while(c.next()!=null){}while(d.next()!=null){}
            }catch(Exception|AssertionError e){stop.set(true);try{var r=drive.get(25,TimeUnit.SECONDS);e.addSuppressed(new IllegalStateException("server exits "+r.exits()));}catch(Exception x){e.addSuppressed(x);}throw e;}finally{stop.set(true);}
            var r=drive.get(30,TimeUnit.SECONDS);check(r.exits().size()==2&&r.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"clean saves "+r.exits());
        }
    }
    static SavedWorldTcpAdmissionTest.Client connect(Socket socket,InetSocketAddress addr,LoginPackets.Profile profile)throws Exception{
        socket.connect(addr);socket.setSoTimeout(15000);var client=new SavedWorldTcpAdmissionTest.Client(socket);
        client.configure(profile,addr.getPort(),profile.id(),SERVER,false);check(Arrays.equals(client.read(),ConfigurationPackets.finish()),"finish");client.send(ConfigurationPackets.acceptedFinish());
        for(int i=0;i<2048;i++){
            var p=client.read();if(name(p).equals("player_position")){SavedWorldTcpAdmissionTest.ack(client,PlayJoinBootstrap.readPosition(p));client.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));return client;}
        }throw new AssertionError("no initial position");
    }
    static void waitClose(SavedWorldTcpAdmissionTest.Client client,LocalStockMenuTcpTest.Screen screen)throws Exception{
        for(int i=0;i<4096;i++){
            var p=client.read();if(name(p).equals("container_close"))return;screen.accept(p);
            if(name(p).equals("chunk_batch_finished"))client.send(PlayWorldPackets.writeBatchAcknowledged(64));
        }throw new AssertionError("guest did not close actual window");
    }

}
