package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.plugin.*;
import calcite.plugin.wasm.ChicoryEndpoint;
import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.net.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static calcite.world.LocalStockMenuTcpTest.*;

/** Actual encrypted stock peer with an operator-admitted, explicitly granted local Wasm menu. */
public final class ChicoryVirtualMenuTcpFixture {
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
            var bytes=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/stock-virtual-menu.hex")).replaceAll("\\s",""));
            var manifest=new CalciteV1LoaderPreview.Descriptor("menus",1,25,List.of(779L),List.of("events","virtual","world_write"));
            var approved=ChicoryEndpoint.stockMenuModule(manifest,bytes);
            try{ChicoryEndpoint.module("menus",bytes).open();throw new AssertionError("default ABI linked new menu imports");}
            catch(IllegalArgumentException refused){check(refused.getMessage().contains("requires ABI 1.4"),"default import denial: "+refused);}
            exercise(root,assets,tmp.resolve("plugin-data"),approved);
            var inv=(ListTag)saves.load(A.id()).orElseThrow().data().children().get("Inventory");
            check(inv!=null&&inv.elements().size()==1,"one cold player slot after guest close");
            check(StockItemData.fromSavedPlay((CompoundTag)inv.elements().getFirst()).stack().equals(stack(3)),"guest close carries three remaining items into physical player");
        }finally{try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("ok: actual encrypted Wasm tracked stock menu; native open/track/masks, mask transfer, immutable event snapshot, guest edit/retitle and close; cold player cursor 3");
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
                if(players.stream().anyMatch(p->p.id().equals(A.id())&&p.motion().loaded()&&!p.motion().awaitingTeleport()))ready.set(true);
                return !stop.get();
            }
        };
        var host=new CalciteV1CohortRuntime(List.of(new CalciteV1CohortRuntime.Module("menus",69,33,approved)),data,actions);
        var pub=new LiveBlockPublications();var factory=LocatorStockWorldFixture.factory(assets,registry,pub,rate);
        var status=new WireServer.Status(2,0,"guest menu",List.of(),Optional.empty(),true,"");
        var key=java.security.KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic();
        try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2);var pool=Executors.newSingleThreadExecutor()){
            var addr=listener.boundAddress();var drive=pool.submit(()->PreparedCohortService.runWithTicketedWorld(listener,root,registry,
                    (n,h,ip)->n.equals(A.name())?Optional.of(A):Optional.empty(),policy,
                    (ack,placed)->new PreparedJoinPresentation.OwnerView(status,0,2,0,rate.snapshot(),recipes,effects,
                            new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                    host,factory,pub,new PreparedCohortService.ChatPolicy(List.of(key),100,100)));
            try(var socket=new Socket()){
                socket.connect(addr);socket.setSoTimeout(15000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
                c.configure(A,addr.getPort(),A.id(),SERVER,false);check(Arrays.equals(c.read(),ConfigurationPackets.finish()),"finish");c.send(ConfigurationPackets.acceptedFinish());
                for(int i=0;i<2048;i++){
                    var p=c.read();if(name(p).equals("player_position")){SavedWorldTcpAdmissionTest.ack(c,PlayJoinBootstrap.readPosition(p));c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));break;}
                }
                SavedWorldTcpAdmissionTest.until(ready::get);
                c.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("vault")));
                var screen=new LocalStockMenuTcpTest.Screen();screen.waitFor(c,()->screen.slots!=null);
                check(screen.slots.size()==45&&Objects.equals(screen.slots.get(0),stack(7))&&"vault".equals(screen.title),"actual guest initial slots");
                screen.click(c,screen.state,0,1,0,3,0,4,0);
                int prior=screen.state;screen.waitFor(c,()->"edited vault".equals(screen.title)&&screen.state!=prior);
                screen.click(c,screen.state,1,1,0,3,1,3,0);
                for(int i=0;i<4096;i++){
                    var p=c.read();if(name(p).equals("container_close"))break;
                    if(name(p).equals("chunk_batch_finished"))c.send(PlayWorldPackets.writeBatchAcknowledged(64));
                    if(i==4095)throw new AssertionError("guest did not close actual window");
                }
                socket.shutdownOutput();stop.set(true);while(c.next()!=null){}
            }catch(Exception|AssertionError e){stop.set(true);try{var r=drive.get(25,TimeUnit.SECONDS);e.addSuppressed(new IllegalStateException("server exits "+r.exits()));}catch(Exception x){e.addSuppressed(x);}throw e;}finally{stop.set(true);}
            var r=drive.get(30,TimeUnit.SECONDS);check(r.exits().size()==1&&r.exits().getFirst().saved()&&r.exits().getFirst().failure().isEmpty(),"clean save "+r.exits());
        }
    }
}
