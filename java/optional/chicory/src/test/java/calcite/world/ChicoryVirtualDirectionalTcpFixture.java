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

/** Native occupied put-only insertion, pre-click edit/cancel, and real bundle top drop. */
public final class ChicoryVirtualDirectionalTcpFixture {
    static final LoginPackets.Profile B=ChicoryVirtualMenuTcpFixture.B;
    static final int dirt=StockItemData.id("minecraft:dirt");
    static Stack dirt(int count){return new Stack(dirt,count,List.of());}
    static Stack gold(){return new Stack(StockItemData.id("minecraft:gold_ingot"),1,List.of());}
    static Stack bundle(){return new Stack(StockItemData.id("minecraft:bundle"),1,List.of(
            new ScalarItemStacks.Change(ScalarItemStacks.Component.BUNDLE_CONTENTS,new ScalarItemStacks.BundleValue(List.of(stack(3),dirt(1))))));}
    public static void main(String[] args)throws Exception{
        String a=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(a==null)throw new IllegalStateException("stock play assets required");
        Path assets=Path.of(a),tmp=Files.createTempDirectory("chicory-directional-menu");
        try{
            var root=tmp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            var dir=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/region"));
            for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++){
                var at=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(at,-4);
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));f.put("block_entities",new ListTag(0,List.of()));
                try(var file=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),false)){doc.withTag(new CompoundTag(f)).writeTo(file,AnvilCompression.DEFLATE,1);}
            }
            var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            var inv=new ArrayList<Tag>();for(var item:List.of(stack(2),dirt(2))){
                var fields=new HashMap<>(StockItemData.toSavedPlay(item).children());fields.put("Slot",new ByteTag((byte)(item.item()==stone?8:7)));inv.add(new CompoundTag(fields));
            }
            saves.save(A.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("playerGameType",new IntTag(1),"Inventory",new ListTag(10,inv))),OVER,
                    new SavedPlayerPosition.Position(1.5,64,1.5),new SavedPlayerPosition.Rotation(0,0)));
            saves.save(B.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("playerGameType",new IntTag(1))),OVER,
                    new SavedPlayerPosition.Position(8.5,64,1.5),new SavedPlayerPosition.Rotation(0,0)));
            var bytes=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/stock-virtual-directional.hex")).strip());
            var manifest=new CalciteV1LoaderPreview.Descriptor("menus",1,25,List.of(779L),List.of("events","virtual","world_write"));
            var approved=ChicoryEndpoint.stockMenuModule(manifest,bytes);
            var priorErr=System.err;var logs=new java.io.ByteArrayOutputStream();
            try(var capture=new java.io.PrintStream(logs,true,java.nio.charset.StandardCharsets.UTF_8)){
                System.setErr(capture);try{exercise(root,assets,tmp.resolve("plugin-data"),approved);}finally{System.setErr(priorErr);priorErr.print(logs.toString(java.nio.charset.StandardCharsets.UTF_8));}
            }
            for(String event:List.of("pre-edited","pre-cancelled","bundle-dropped","direction-closed"))
                check(logs.toString(java.nio.charset.StandardCharsets.UTF_8).lines().filter(l->l.equals("plugin menus [2] "+event)).count()==1,"exact guest event "+event);
            var cold=saves.load(A.id()).orElseThrow().data();
            check(!(cold.children().get("Inventory") instanceof ListTag left)||left.elements().isEmpty(),"ordinary source inventory empty");
            var disk=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities"));int n=0;
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)for(var row:disk.read(new ChunkPos(x,z)).entities())
                if(new StringTag("minecraft:item").equals(row.children().get("id"))){
                    var item=(CompoundTag)row.children().get("Item");
                    check(StockItemData.fromSavedPlay(item).stack().equals(bundle())&&calcite.game.DroppedItem.read(row,item).thrower().equals(A.id()),
                            "exact one physical nested bundle");n++;
                }
            check(n==1,"one physical bundle, no duplicate");
            System.out.println("ok: native both occupied put-only merges, no withdrawal or overwrite; exact pre-edit/cancel no click; physical nested bundle once, 29 conserved items including one intentional guest edit");
        }finally{try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    static final PlayContainerPackets.Bounds bounds=new PlayContainerPackets.Bounds(codec.itemCount(),codec.componentCount());
    static void exercise(Path root,Path assets,Path data,CalciteV1PluginRuntime.Factory approved)throws Exception{
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var rate=new TickRate();rate.setRate(40);var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("guest-directional",SERVER,32,true,rate,()->17L,2,2000,Duration.ofSeconds(10));
        var stop=new AtomicBoolean();var ready=new AtomicBoolean();
        var actions=new PreparedCohortService.AfterTick(){
            public void worldOpened(PreparedCohortService.TicketedWorld value)throws java.io.IOException{value.bindFunctionRunner(ignored->{});value.setGameRule("spawn_mobs",0);value.setGameRule("random_tick_speed",0);}
            public boolean continuePlaying(long n,List<PreparedCohortService.Player> players){
                if(players.size()==2&&players.stream().allMatch(p->p.motion().loaded()&&!p.motion().awaitingTeleport()))ready.set(true);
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
                var c=ChicoryVirtualMenuTcpFixture.connect(socket,addr,A);var d=ChicoryVirtualMenuTcpFixture.connect(other,addr,B);
                SavedWorldTcpAdmissionTest.until(ready::get);
                c.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("vault")));
                var screen=new LocalStockMenuTcpTest.Screen();screen.waitFor(c,()->screen.slots!=null);
                check(screen.slots.get(0).equals(stack(19))&&screen.slots.get(3).equals(bundle()),"actual guest original directional stock");
                gesture(c,screen,44,1,0,stack(1),stack(1)); // right half
                gesture(c,screen,0,0,0,stack(20),null);     // occupied put-only primary
                gesture(c,screen,44,0,0,null,stack(1));
                gesture(c,screen,0,1,0,stack(21),null);     // occupied put-only secondary
                gesture(c,screen,0,0,0,stack(21),null);     // cannot withdraw
                gesture(c,screen,0,1,0,stack(21),null);
                gesture(c,screen,43,0,0,null,dirt(2));
                gesture(c,screen,0,0,0,stack(21),dirt(2)); // cannot overwrite
                veto(c,screen,4,gold(),dirt(2));            // edit before gesture
                veto(c,screen,5,gold(),dirt(2));            // explicit cancellation
                gesture(c,screen,1,0,0,dirt(2),null);       // only real accepted placement
                gesture(c,screen,3,0,4,null,null);          // real guest top bundle world drop
                c.send(PlayContainerPackets.writeClose(screen.id));boolean repair=false;
                for(int i=0;i<4096&&!repair;i++){byte[] p=c.read();if(name(p).equals("container_set_content"))repair=PlayContainerPackets.readContent(p,codec.stockMapCodec()).container()==0;else if(name(p).equals("chunk_batch_finished"))c.send(PlayWorldPackets.writeBatchAcknowledged(64));}
                check(repair,"actual player close repair");
                socket.shutdownOutput();other.shutdownOutput();stop.set(true);while(c.next()!=null){}while(d.next()!=null){}
            }catch(Exception|AssertionError e){stop.set(true);try{var r=drive.get(25,TimeUnit.SECONDS);e.addSuppressed(new IllegalStateException("server exits "+r.exits()));}catch(Exception x){e.addSuppressed(x);}throw e;}finally{stop.set(true);}
            var r=drive.get(30,TimeUnit.SECONDS);check(r.exits().size()==2&&r.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"clean saves "+r.exits());
        }
    }
    static void gesture(SavedWorldTcpAdmissionTest.Client c,LocalStockMenuTcpTest.Screen screen,int slot,int button,int input,Stack next,Stack held)throws Exception{
        int before=screen.state;var expected=new ArrayList<>(screen.slots);expected.set(slot,next);screen.cursor=null;
        c.send(PlayContainerPackets.writeClick(new PlayContainerPackets.Header(screen.id,before,(short)slot,(byte)button,input),
                new PlayContainerPackets.Predictions(Map.of((short)8,StockItemData.hashVisiblePlay(stack(64))),PlayContainerPackets.HashedStack.EMPTY),bounds));
        boolean barrier=false;
        for(int i=0;i<4096&&!(barrier&&screen.state!=before&&screen.slots.equals(expected)&&Objects.equals(screen.cursor,held));i++){
            var p=c.read();String kind=name(p);
            check(!kind.equals("container_set_content"),"unexpected extra full correction before gesture "+slot);
            if(kind.equals("container_set_slot")){
                var update=PlayContainerPackets.readSlot(p,codec.stockMapCodec());if(update.container()==screen.id&&update.slot()==8)barrier=true;
            }
            screen.accept(p);if(kind.equals("chunk_batch_finished"))c.send(PlayWorldPackets.writeBatchAcknowledged(64));
        }
        check(barrier&&screen.slots.equals(expected)&&Objects.equals(screen.cursor,held),"native directional click "+slot+" "+button);
    }
    static void veto(SavedWorldTcpAdmissionTest.Client c,LocalStockMenuTcpTest.Screen screen,int slot,Stack edited,Stack held)throws Exception{
        int before=screen.state;
        c.send(PlayContainerPackets.writeClick(new PlayContainerPackets.Header(screen.id,before,(short)slot,(byte)1,0),
                new PlayContainerPackets.Predictions(Map.of(),PlayContainerPackets.HashedStack.EMPTY),bounds));
        boolean got=false;
        for(int i=0;i<4096&&!got;i++){
            var p=c.read();String kind=name(p);screen.accept(p);
            if(kind.equals("container_set_content")){var update=PlayContainerPackets.readContent(p,codec.stockMapCodec());got=update.container()==screen.id;}
            if(kind.equals("chunk_batch_finished"))c.send(PlayWorldPackets.writeBatchAcknowledged(64));
        }
        check(got&&screen.state!=before&&screen.slots.get(2).equals(edited)&&screen.slots.get(slot)==null&&screen.cursor.equals(held),"pre-event edit/cancel left cursor and clicked source unchanged");
    }
}
