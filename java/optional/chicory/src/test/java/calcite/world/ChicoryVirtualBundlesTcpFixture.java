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
public final class ChicoryVirtualBundlesTcpFixture {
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
            var held=StockItemData.toSavedPlay(bundle(stack(4),dirt(1)));
            var fields=new HashMap<>(held.children());fields.put("Slot",new ByteTag((byte)0));
            saves.save(A.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("playerGameType",new IntTag(1),"Inventory",
                    new ListTag(10,List.of(new CompoundTag(fields))))),OVER,
                    new SavedPlayerPosition.Position(1.5,64,1.5),new SavedPlayerPosition.Rotation(0,0)));
            saves.save(B.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("playerGameType",new IntTag(1))),OVER,
                    new SavedPlayerPosition.Position(3.5,64,1.5),new SavedPlayerPosition.Rotation(0,0)));
            var bytes=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/stock-virtual-bundles.hex")).replaceAll("\\s",""));
            var manifest=new CalciteV1LoaderPreview.Descriptor("menus",1,25,List.of(779L),List.of("events","virtual","world_write"));
            var approved=ChicoryEndpoint.stockMenuModule(manifest,bytes);
            try{ChicoryEndpoint.module("menus",bytes).open();throw new AssertionError("default ABI linked new menu imports");}
            catch(IllegalArgumentException refused){check(refused.getMessage().contains("requires ABI 1.4"),"default import denial: "+refused);}
            var priorErr=System.err;var logs=new java.io.ByteArrayOutputStream();
            try(var capture=new java.io.PrintStream(logs,true,java.nio.charset.StandardCharsets.UTF_8)){
                System.setErr(capture);try{exercise(root,assets,tmp.resolve("plugin-data"),approved);}finally{System.setErr(priorErr);priorErr.print(logs.toString(java.nio.charset.StandardCharsets.UTF_8));}
            }
            var logged=logs.toString(java.nio.charset.StandardCharsets.UTF_8);
            check(logged.lines().filter(l->l.equals("plugin menus [2] bundle-click")).count()==31,"all native clicks including four with exact unchanged state");
            check(logged.lines().filter(l->l.equals("plugin menus [2] bundle-opened")).count()==2,"button and interactive opens");
            for(String result:List.of("button-closed","bundle-closed"))
                check(logged.lines().filter(l->l.equals("plugin menus [2] "+result)).count()==1,"guest top assertion "+result);
            var inv=(ListTag)saves.load(A.id()).orElseThrow().data().children().get("Inventory");
            check(inv!=null&&inv.elements().size()==2,"two cold player slots");
            var contents=inv.elements().stream().map(t->{try{return StockItemData.fromSavedPlay((CompoundTag)t).stack();}catch(Exception e){throw new IllegalStateException(e);}}).toList();
            check(contents.contains(bundle(stack(5)))&&contents.contains(dirt(1)),"exact cold player bundle and returned dirt");
        }finally{try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("ok: actual encrypted guest hopper, native directional bundle masks; player selection, inherited whole-stack mark, direct top and button-only selection denied, exact two same-state pairs; 3 bundles + 16 enclosed/loose items conserved across guest final and cold player inventory");
    }
    static Stack dirt(int count){return new Stack(StockItemData.id("minecraft:dirt"),count,List.of());}
    static Stack bundle(Stack... nested){return new Stack(StockItemData.id("minecraft:bundle"),1,List.of(
            new ScalarItemStacks.Change(ScalarItemStacks.Component.BUNDLE_CONTENTS,new ScalarItemStacks.BundleValue(List.of(nested)))));}
    static final PlayContainerPackets.Bounds bounds=new PlayContainerPackets.Bounds(codec.itemCount(),codec.componentCount());
    static PlayContainerPackets.HashedStack hash(Stack stack)throws Exception{return stack==null?PlayContainerPackets.HashedStack.EMPTY:StockItemData.hashVisiblePlay(stack);}
    static final class Hopper {
        int id,state;Stack cursor;List<Stack> slots;
        void accept(SavedWorldTcpAdmissionTest.Client c,byte[] p)throws Exception{
            switch(name(p)){
                case "open_screen"->{var open=PlayContainerPackets.readOpenScreen(p);check(open.menu()==16,"hopper");id=open.container();}
                case "container_set_content"->{var v=PlayContainerPackets.readContent(p,codec.stockMapCodec());if(id>0&&v.container()==id){slots=new ArrayList<>(v.slots());state=v.state();cursor=v.cursor();}}
                case "container_set_slot"->{var v=PlayContainerPackets.readSlot(p,codec.stockMapCodec());if(id>0&&v.container()==id){state=v.state();slots.set(v.slot(),v.stack());}}
                case "set_cursor_item"->cursor=PlayContainerPackets.readCursor(p,codec.stockMapCodec());
                case "chunk_batch_finished"->c.send(PlayWorldPackets.writeBatchAcknowledged(64));
            }
        }
        void waitFor(SavedWorldTcpAdmissionTest.Client c,java.util.function.BooleanSupplier done)throws Exception{
            for(int i=0;i<4096&&!done.getAsBoolean();i++)accept(c,c.read());check(done.getAsBoolean(),"missing hopper update");
        }
        void select(SavedWorldTcpAdmissionTest.Client c,int slot,int index)throws Exception{
            c.send(PlayContainerPackets.writeBundleSelection(new PlayContainerPackets.BundleSelection(slot,index)));
        }
        void click(SavedWorldTcpAdmissionTest.Client c,int n,int button,Stack slot,Stack held)throws Exception{
            var prior=new ArrayList<>(slots);prior.set(n,slot);gesture(c,n,button,0,prior,held);
        }
        void swap(SavedWorldTcpAdmissionTest.Client c,int n,int hotbar,Stack target,Stack source)throws Exception{
            var prior=new ArrayList<>(slots);prior.set(n,target);prior.set(32+hotbar,source);gesture(c,n,hotbar,2,prior,null);
        }
        void gesture(SavedWorldTcpAdmissionTest.Client c,int n,int button,int input,List<Stack> prior,Stack held)throws Exception{
            int before=state;cursor=null;
            // Keep wrong prediction on the permanently locked empty slot4: even native no-op
            // gestures produce a reliable authoritative correction without a guessed delay.
            c.send(PlayContainerPackets.writeClick(new PlayContainerPackets.Header(id,state,(short)n,(byte)button,input),
                    new PlayContainerPackets.Predictions(Map.of((short)4,hash(stack(64))),PlayContainerPackets.HashedStack.EMPTY),bounds));
            boolean correction=false;
            for(int i=0;i<4096&&!(correction&&state!=before&&Objects.equals(cursor,held)&&slots.equals(prior));i++){
                byte[] p=c.read();
                if(name(p).equals("container_set_slot")){
                    var update=PlayContainerPackets.readSlot(p,codec.stockMapCodec());if(update.container()==id&&update.slot()==4)correction=true;
                }
                if(name(p).equals("container_set_content"))throw new AssertionError("unexpected full correction at "+n);
                accept(c,p);
            }
            check(correction&&state!=before&&Objects.equals(cursor,held)&&slots.equals(prior),"click "+n+" button "+button+" cursor "+cursor+" expected "+held+" slots "+slots.subList(0,5));
        }
        void predictedPair(SavedWorldTcpAdmissionTest.Client c,int from,int to,Stack moved)throws Exception{
            int before=state;
            c.send(PlayContainerPackets.writeClick(new PlayContainerPackets.Header(id,before,(short)from,(byte)0,0),
                    new PlayContainerPackets.Predictions(Map.of((short)from,hash(null)),hash(moved)),bounds));
            c.send(PlayContainerPackets.writeClick(new PlayContainerPackets.Header(id,before,(short)to,(byte)0,0),
                    new PlayContainerPackets.Predictions(Map.of((short)to,hash(moved)),hash(null)),bounds));
            slots.set(from,null);slots.set(to,moved);cursor=null;
            // Next same-state incorrect prediction on locked slot4 is the wire barrier. An
            // intervening authoritative correction means one of the exact pair was rejected.
            c.send(PlayContainerPackets.writeClick(new PlayContainerPackets.Header(id,before,(short)4,(byte)0,0),
                    new PlayContainerPackets.Predictions(Map.of((short)4,hash(stack(64))),hash(null)),bounds));
            for(int i=0;i<4096;i++){
                byte[] p=c.read();String kind=name(p);
                if(kind.equals("container_set_content"))throw new AssertionError("exact pair received full correction");
                if(kind.equals("container_set_slot")){
                    var update=PlayContainerPackets.readSlot(p,codec.stockMapCodec());
                    if(update.container()==id){check(update.slot()==4&&update.stack()==null,"pair emitted unexpected correction "+update);accept(c,p);check(state!=before,"wrong prediction corrected");return;}
                }else if(kind.equals("set_cursor_item"))throw new AssertionError("exact pair emitted cursor correction");
                else accept(c,p);
            }throw new AssertionError("no prediction barrier");
        }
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
                var button=new Hopper();button.waitFor(c,()->button.slots!=null);
                var originalBundle=bundle(stack(4),dirt(1));
                check(button.slots.subList(0,5).stream().allMatch(Objects::isNull)&&button.slots.get(32).equals(originalBundle),"actual guest all-button hopper");
                button.select(c,32,1); // Native button menus do not accept even a player's selection.
                c.send(PlayContainerPackets.writeClose(button.id));boolean buttonRepair=false;
                for(int i=0;i<4096&&!buttonRepair;i++){var packet=c.read();if(name(packet).equals("container_set_content"))buttonRepair=PlayContainerPackets.readContent(packet,codec.stockMapCodec()).container()==0;else if(name(packet).equals("chunk_batch_finished"))c.send(PlayWorldPackets.writeBatchAcknowledged(64));}
                check(buttonRepair,"all-button menu closed");
                c.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("vault")));
                var screen=new Hopper();screen.waitFor(c,()->screen.slots!=null);
                var locked=bundle(stack(5),dirt(1));var gives=bundle(stack(5));var original=bundle(stack(4),dirt(1));var bare=bundle(stack(4));
                check(screen.slots.size()==41&&screen.slots.get(1).equals(locked)&&screen.slots.get(2).equals(gives)&&screen.slots.get(32).equals(original),"actual native-style initial hopper "+screen.slots);
                // The refused button-screen selection did not persist: first entry
                // is removed rather than its requested second entry.
                screen.click(c,32,1,bundle(dirt(1)),stack(4));
                screen.click(c,32,0,original,null);
                // Native admits player-visible selection and an ordinary whole stack
                // may carry its mark into a virtual slot, but direct top selections are ignored.
                screen.select(c,32,1);screen.click(c,32,1,bare,dirt(1));
                screen.click(c,32,0,bundle(dirt(1),stack(4)),null);
                screen.select(c,32,1);
                screen.swap(c,0,0,bundle(dirt(1),stack(4)),null);
                screen.select(c,0,0); // ignored: legitimate inherited non-first mark remains
                screen.click(c,0,1,bundle(dirt(1)),stack(4));
                screen.click(c,0,0,original,null);
                screen.select(c,0,1); // ignored on unmarked top: first stone is removed
                screen.click(c,0,1,bundle(dirt(1)),stack(4));
                screen.click(c,0,0,original,null);
                screen.click(c,0,0,null,original);
                screen.click(c,32,0,original,null);
                screen.select(c,32,1);screen.click(c,32,1,bare,dirt(1));
                // Pinned vault_bundles directional native source, with one prior top selection.
                screen.select(c,1,1);
                screen.click(c,1,0,locked,dirt(1));
                screen.click(c,2,0,gives,dirt(1));
                screen.click(c,4,0,null,dirt(1));
                screen.click(c,0,0,dirt(1),null);
                screen.predictedPair(c,0,33,dirt(1));screen.predictedPair(c,33,0,dirt(1));
                screen.click(c,32,0,null,bare);
                screen.click(c,4,1,null,bare);
                screen.click(c,3,0,bare,null);
                screen.click(c,1,1,locked,null);
                screen.click(c,3,1,bare,null);
                screen.click(c,2,1,null,gives);
                screen.click(c,32,0,gives,null);
                screen.click(c,0,0,null,dirt(1));
                screen.click(c,3,0,bare,dirt(1));
                check(screen.slots.get(1).equals(locked)&&screen.slots.get(3).equals(bare)&&screen.slots.get(32).equals(gives),"committed native directional conservation");
                c.send(PlayContainerPackets.writeClose(screen.id));boolean playerRepair=false;
                for(int i=0;i<4096&&!playerRepair;i++){var p=c.read();if(name(p).equals("container_set_content"))playerRepair=PlayContainerPackets.readContent(p,codec.stockMapCodec()).container()==0;else if(name(p).equals("chunk_batch_finished"))c.send(PlayWorldPackets.writeBatchAcknowledged(64));}
                check(playerRepair,"actual cursor return");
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
