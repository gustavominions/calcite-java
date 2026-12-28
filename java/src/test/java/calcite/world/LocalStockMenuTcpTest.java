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

/** From a trusted local offer to encrypted container gestures and independent cold saves. */
public final class LocalStockMenuTcpTest {
    public static final class Provider implements calcite.plugin.CalcitePlugin {
        public void onLoad(calcite.plugin.PluginContext context){}
    }
    static Path providerJar(Path root)throws java.io.IOException{
        var jar=root.resolve("local-menu.jar");var manifest=new java.util.jar.Manifest();
        var a=manifest.getMainAttributes();a.putValue("Manifest-Version","1.0");a.putValue("Calcite-Java-SPI","1");
        a.putValue("Calcite-Plugin-Id","menus");a.putValue("Calcite-Plugin-Version","1.0.0");
        String binary=Provider.class.getName(),resource=binary.replace('.','/')+".class";
        try(var out=new java.util.jar.JarOutputStream(Files.newOutputStream(jar),manifest)){
            out.putNextEntry(new java.util.jar.JarEntry(resource));
            try(var in=Provider.class.getClassLoader().getResourceAsStream(resource)){Objects.requireNonNull(in).transferTo(out);}
            out.closeEntry();
            out.putNextEntry(new java.util.jar.JarEntry("META-INF/services/calcite.plugin.CalcitePlugin"));
            out.write((binary+"\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));out.closeEntry();
        }
        return jar;
    }
    static final UUID SERVER=new UUID(1781,1);
    static final LoginPackets.Profile A=new LoginPackets.Profile(new UUID(1781,2),"Alex",List.of());
    static final String OVER="minecraft:overworld";
    static final ScalarItemStacks codec=ScalarItemStacks.builtin();
    static final int stone=StockItemData.id("minecraft:stone");
    static Stack stack(int count){return count==0?null:new Stack(stone,count,List.of());}
    static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    static List<Stack> slots(int a,int b){
        var image=new ArrayList<Stack>(Collections.nCopies(9,null));image.set(0,stack(a));image.set(1,stack(b));
        return Collections.unmodifiableList(image);
    }
    static void saveTop(Path file,List<Stack> slots)throws java.io.IOException{
        var w=new PacketWriter(256);
        for(var stack:slots)codec.stockMapCodec().write(w,stack);
        var temp=Files.createTempFile(file.getParent(),"menu-",".bin");
        try{Files.write(temp,w.toByteArray());Files.move(temp,file,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);}
        finally{Files.deleteIfExists(temp);}
    }
    static List<Stack> readTop(Path file)throws java.io.IOException{
        var r=new PacketReader(Files.readAllBytes(file));var top=new ArrayList<Stack>();
        for(int i=0;i<9;i++)top.add(codec.stockMapCodec().read(r));check(r.remaining()==0,"trailing plugin bytes");return top;
    }
    static String name(byte[] p)throws Exception{return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt());}
    static final class Screen {
        int id,state;List<Stack> slots;Stack cursor;String title;
        void accept(byte[] p)throws Exception{
            switch(name(p)){
                case "open_screen"->{var open=PlayContainerPackets.readOpenScreen(p);check(open.menu()==0&&open.title() instanceof PlayContainerPackets.LiteralTitle,"unexpected open");title=((PlayContainerPackets.LiteralTitle)open.title()).text();if(id!=open.container())slots=null;id=open.container();}
                case "container_set_content"->{var v=PlayContainerPackets.readContent(p,codec.stockMapCodec());
                    if(id>0&&v.container()==id){state=v.state();slots=new ArrayList<>(v.slots());cursor=v.cursor();}}
                case "container_set_slot"->{var v=PlayContainerPackets.readSlot(p,codec.stockMapCodec());
                    if(id>0&&v.container()==id){state=v.state();slots.set(v.slot(),v.stack());}}
                case "set_cursor_item"->cursor=PlayContainerPackets.readCursor(p,codec.stockMapCodec());
                default->{}
            }
        }
        void waitFor(SavedWorldTcpAdmissionTest.Client c,java.util.function.BooleanSupplier done)throws Exception{
            for(int i=0;i<4096&&!done.getAsBoolean();i++){
                var p=c.read();accept(p);if(name(p).equals("chunk_batch_finished"))c.send(PlayWorldPackets.writeBatchAcknowledged(64));
            }
            check(done.getAsBoolean(),"missing screen update");
        }
        void click(SavedWorldTcpAdmissionTest.Client c,int sentState,int slot,int button,int input,
                   int first,int second,int held,int last)throws Exception{
            int before=state;
            cursor=null; // the synthetic client predicts an empty cursor on every click; server repairs nonempty
            var h=new PlayContainerPackets.Header(id,sentState,(short)slot,(byte)button,input);
            c.send(PlayContainerPackets.writeClick(h,new PlayContainerPackets.Predictions(Map.of(),PlayContainerPackets.HashedStack.EMPTY),
                    new PlayContainerPackets.Bounds(codec.itemCount(),codec.componentCount())));
            try{waitFor(c,()->state!=before&&Objects.equals(slots.get(0),stack(first))&&Objects.equals(slots.get(1),stack(second))
                    &&Objects.equals(cursor,stack(held))&&Objects.equals(slots.get(44),stack(last)));}catch(Exception e){throw new AssertionError("click slot="+slot+" button="+button+" input="+input+" state="+state+" sent="+sentState+" cursor="+cursor+" last="+slots.get(44)+" top="+slots.subList(0,3),e);}
        }
    }
    public static void main(String[] args)throws Exception{
        String a=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(a==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(a),tmp=Files.createTempDirectory("calcite-menu-1781");
        try{
            var root=tmp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            var dir=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/region"));
            for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++){
                var at=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(at,-4);
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));f.put("block_entities",new ListTag(0,List.of()));
                try(var file=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),false)){
                    doc.withTag(new CompoundTag(f)).writeTo(file,AnvilCompression.DEFLATE,1);
                }
            }
            var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            saves.save(A.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("playerGameType",new IntTag(1))),OVER,
                    new SavedPlayerPosition.Position(1.5,64,1.5),new SavedPlayerPosition.Rotation(0,0)));
            var top=tmp.resolve("plugin-top.bin");saveTop(top,slots(7,0));
            exercise(root,assets,top);
            var inv=(ListTag)saves.load(A.id()).orElseThrow().data().children().get("Inventory");
            check(inv!=null&&inv.elements().size()==1,"one physical player slot");
            var item=(CompoundTag)inv.elements().getFirst();
            check(StockItemData.fromSavedPlay(item).stack().equals(stack(1)),"only remaining cursor returned to cold player");
            check(readTop(top).get(2).equals(stack(4))&&readTop(top).get(1)==null,"exact independent cold edited plugin-owned top");
            var disk=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities"));int dropped=0;
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)for(var row:disk.read(new ChunkPos(x,z)).entities())
                if(row.children().get("id") instanceof StringTag id&&id.value().equals("minecraft:item")&&row.children().get("Item") instanceof CompoundTag saved){
                    var stack=StockItemData.fromSavedPlay(saved).stack();if(stack.item()==stone)dropped+=stack.count();
                }
            check(dropped==2,"two exact player-owned physical world drops; top+player+world conserve all 7: "+dropped);
        }finally{try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("ok: encrypted local virtual menu masks, all-button view, two player-owned actual world drops, old-owner pre-reload close, 4 top+1 player+2 world cold =7");
    }
    static void exercise(Path root,Path assets,Path file)throws Exception{
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var rate=new TickRate();rate.setRate(40);var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("local-menu",SERVER,32,true,rate,()->17L,2,1600,Duration.ofSeconds(10));
        var stop=new AtomicBoolean();var want=new AtomicBoolean();var buttons=new AtomicBoolean();var offered=new AtomicReference<LocalStockMenu>();var attempts=new AtomicInteger();var events=new java.util.concurrent.CopyOnWriteArrayList<LocalStockMenu.Event>();
        var callbackLive=new java.util.concurrent.CopyOnWriteArrayList<Boolean>();
        var jar=providerJar(file.getParent());var host=new calcite.plugin.PluginHost(file.getParent().resolve("plugin-data"),Set.of("menus"));
        host.loadTrusted(jar);var reload=new AtomicBoolean();var retired=new AtomicBoolean();
        var incarnation=new AtomicReference<java.util.function.BooleanSupplier>(host.localOwner("menus"));
        var actions=new PreparedCohortService.AfterTick(){
            public void worldOpened(PreparedCohortService.TicketedWorld value)throws java.io.IOException{value.bindFunctionRunner(ignored->{});value.setGameRule("spawn_mobs",0);value.setGameRule("random_tick_speed",0);}
            public boolean offersLocalStockMenus(){return true;}
            public Optional<LocalStockMenu> localStockMenu(long tick,PreparedCohortService.Player p){
                if(!want.get()||!p.id().equals(A.id())||!p.motion().loaded()||p.motion().awaitingTeleport()||offered.get()!=null)return Optional.empty();
                try{
                    var exactOwner=incarnation.get();boolean readOnly=buttons.get();
                    var menu=new LocalStockMenu(p.id(),p.selectorEntered(),readOnly?"buttons":"local vault",readTop(file),readOnly?0:6,readOnly?0:5,(before,after)->{
                        if(attempts.incrementAndGet()==1)throw new java.io.IOException("fixture denies first replacement");
                        check(readTop(file).equals(before),"did not compare actual plugin owner");saveTop(file,after);return true;
                    },event->{events.add(event);callbackLive.add(exactOwner.getAsBoolean());},exactOwner);
                    offered.set(menu);return Optional.of(menu);
                }catch(java.io.IOException e){throw new java.io.UncheckedIOException(e);}
            }
            public boolean continuePlaying(long n,List<PreparedCohortService.Player> players)throws java.io.IOException{
                if(reload.compareAndSet(true,false)){
                    var prior=incarnation.get();host.unload("menus",false);host.loadTrusted(jar);
                    check(!prior.getAsBoolean(),"old classloader receipt revived on same plugin id");
                    var next=host.localOwner("menus");check(next.getAsBoolean(),"new incarnation not live");
                    incarnation.set(next);retired.set(true);
                }
                return !stop.get();
            }
        };
        var pub=new LiveBlockPublications();var factory=LocatorStockWorldFixture.factory(assets,registry,pub,rate);
        var status=new WireServer.Status(2,0,"local menu",List.of(),Optional.empty(),true,"");
        var key=java.security.KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic();
        try(host;var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2);var pool=Executors.newSingleThreadExecutor()){
            var addr=listener.boundAddress();var drive=pool.submit(()->PreparedCohortService.runWithTicketedWorld(listener,root,registry,
                    (n,h,ip)->n.equals(A.name())?Optional.of(A):Optional.empty(),policy,
                    (ack,placed)->new PreparedJoinPresentation.OwnerView(status,0,2,0,rate.snapshot(),recipes,effects,
                            new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                    new calcite.plugin.PluginCohortCallbacks(host,actions),factory,pub,new PreparedCohortService.ChatPolicy(List.of(key),100,100)));
            try(var socket=new Socket()){
                socket.connect(addr);socket.setSoTimeout(15000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
                c.configure(A,addr.getPort(),A.id(),SERVER,false);check(Arrays.equals(c.read(),ConfigurationPackets.finish()),"finish");c.send(ConfigurationPackets.acceptedFinish());
                for(int i=0;i<2048;i++){
                    var p=c.read();if(name(p).equals("player_position")){SavedWorldTcpAdmissionTest.ack(c,PlayJoinBootstrap.readPosition(p));c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));want.set(true);break;}
                }
                var screen=new Screen();screen.waitFor(c,()->screen.slots!=null);
                check(screen.slots.size()==45&&Objects.equals(screen.slots.get(0),stack(7)),"initial masked top");
                var initial=screen.state;
                screen.click(c,initial,0,1,0,7,0,0,0); // refused store must leave everything unchanged
                check(attempts.get()==1&&readTop(file).equals(slots(7,0)),"refused store");
                screen.click(c,initial,0,1,0,7,0,0,0); // stale replay cannot withdraw
                screen.click(c,screen.state,0,1,7,7,0,0,0); // unknown wire opcode is not a pickup
                screen.click(c,screen.state,0,1,0,3,0,4,0);
                screen.click(c,screen.state,1,1,0,3,1,3,0);
                screen.click(c,screen.state,1,0,1,3,1,3,0); // put-only top cannot be shifted out
                screen.click(c,screen.state,0,0,1,0,1,3,3); // take-only -> final hotbar
                screen.click(c,screen.state,2,8,2,0,1,3,0); // hotbar -> put/take slot
                check(offered.get().snapshot().get(2).equals(stack(3)),"swap moved the same physical stack");
                screen.click(c,screen.state,2,40,2,0,1,3,0); // top -> offhand
                check(offered.get().snapshot().get(2)==null,"offhand takes exact stack");
                screen.click(c,screen.state,2,40,2,0,1,3,0); // offhand -> top
                check(offered.get().snapshot().get(2).equals(stack(3)),"offhand returns exact stack");
                screen.click(c,screen.state,2,8,2,0,1,3,3); // and back
                screen.click(c,screen.state,44,0,1,0,4,3,0); // merge into authorized top
                // Real multi-slot quick craft across visible player slots and double-click gather.
                screen.click(c,screen.state,-999,4,5,0,4,3,0);
                screen.click(c,screen.state,43,5,5,0,4,3,0);
                screen.click(c,screen.state,44,5,5,0,4,3,0);
                screen.click(c,screen.state,-999,6,5,0,4,1,1);
                check(screen.slots.get(43).equals(stack(1)),"right drag placed one");
                screen.click(c,screen.state,1,0,6,0,4,3,0);
                check(screen.slots.get(43)==null,"pickup-all restored exact cursor");
                // The cursor is already player-owned after the previous committed transfer.
                // The plugin top must never be touched by a world toss from it or a player slot.
                screen.click(c,screen.state,-999,1,0,0,4,2,0); // one cursor item into physical world
                screen.click(c,screen.state,44,0,0,0,4,0,2); // remaining cursor into visible player slot
                screen.click(c,screen.state,44,0,4,0,4,0,1); // one player-owned slot item into world
                screen.click(c,screen.state,44,0,0,0,4,1,0); // remaining one back to player cursor
                var view=offered.get();long rev=view.revision();
                check(view.edit(rev-1,slots(0,4))==false,"stale view edit");
                var edited=new ArrayList<>(slots(0,0));edited.set(2,stack(4));
                check(view.edit(rev,edited,"renamed vault"),"queued whole plugin edit and retitle");
                screen.waitFor(c,()->"renamed vault".equals(screen.title)&&screen.slots.get(1)==null&&Objects.equals(screen.slots.get(2),stack(4)));
                screen.click(c,screen.state,44,0,0,0,0,0,1);
                screen.click(c,screen.state,2,0,4,0,0,0,1); // plugin-top world throw deliberately not admitted
                check(screen.slots.get(2).equals(stack(4)),"plugin top cannot escape into another storage owner");
                screen.click(c,screen.state,44,0,0,0,0,1,0);
                check(view.close(view.revision()),"queued exact close");
                SavedWorldTcpAdmissionTest.until(()->view.isClosed()&&!events.isEmpty()&&events.getLast().phase()==LocalStockMenu.Phase.CLOSED);
                check(events.getFirst().phase()==LocalStockMenu.Phase.OPENED&&events.getLast().phase()==LocalStockMenu.Phase.CLOSED,
                    "lifecycle callbacks");
                check(events.stream().anyMatch(e->e.phase()==LocalStockMenu.Phase.CLICK&&e.visible().size()==45&&e.click()!=null),
                    "post-commit click snapshots");
                int firstWindow=screen.id;
                offered.set(null);
                screen.waitFor(c,()->screen.id!=firstWindow&&screen.slots!=null);
                var old=offered.get();check(old!=view&&old.snapshot().get(2).equals(stack(4)),"actual second menu");
                int playerSlot=-1;for(int i=9;i<45;i++)if(Objects.equals(screen.slots.get(i),stack(1))){playerSlot=i;break;}
                check(playerSlot>=9,"cursor returned to real visible inventory");
                int picked=playerSlot;
                screen.click(c,screen.state,picked,0,0,0,0,1,0);
                try{host.unload("menus",false);throw new AssertionError("foreign thread retired active local screen");}
                catch(java.io.IOException expected){check(!old.isClosed()&&incarnation.get().getAsBoolean(),"foreign unload changed owner");}
                int oldWindow=screen.id;
                reload.set(true);
                SavedWorldTcpAdmissionTest.until(()->retired.get()&&old.isClosed());
                check(!old.edit(old.revision(),slots(0,4))&&!old.close(old.revision()),"disposed menu cannot edit or close");
                check(events.getLast().phase()==LocalStockMenu.Phase.CLOSED&&events.getLast().top().get(2).equals(stack(4))
                        &&callbackLive.getLast(),"old live plugin sees final top before its own disposal");
                offered.set(null);
                screen.waitFor(c,()->screen.id!=oldWindow&&screen.slots!=null);
                var fresh=offered.get();check(fresh!=old&&fresh.snapshot().get(2).equals(stack(4)),"reloaded owner actual independent screen");
                check(fresh.close(fresh.revision()),"new owner can close its own view");
                SavedWorldTcpAdmissionTest.until(fresh::isClosed);
                int freshWindow=screen.id;buttons.set(true);offered.set(null);screen.waitFor(c,()->screen.id!=freshWindow&&screen.slots!=null);
                var button=offered.get();check("buttons".equals(screen.title),"all-zero-mask button view admitted");
                int buttonPlayer=-1;for(int i=9;i<45;i++)if(Objects.equals(screen.slots.get(i),stack(1))){buttonPlayer=i;break;}
                check(buttonPlayer>=9,"reload returned old cursor before new plugin instance");
                int last=buttonPlayer==44?1:0;int priorEvents=events.size();int staleState=screen.state;
                screen.click(c,screen.state,2,0,0,0,0,0,last); // top button emits event without moving
                screen.click(c,screen.state,buttonPlayer,0,4,0,0,0,last); // read-only player slot never drops
                check(screen.slots.get(buttonPlayer).equals(stack(1))&&screen.slots.get(2).equals(stack(4)),"all-button view keeps both owners intact");
                int beforeStale=events.size();screen.click(c,staleState,2,0,0,0,0,0,last);
                check(events.size()==beforeStale&&beforeStale>=priorEvents+2,"stale button click not delivered; valid read-only events fired");
                check(button.close(button.revision()),"button owner closes");SavedWorldTcpAdmissionTest.until(button::isClosed);
                socket.shutdownOutput();stop.set(true);while(c.next()!=null){} // drain already-queued play packets before close
            }catch(Exception|AssertionError e){stop.set(true);try{var r=drive.get(25,TimeUnit.SECONDS);e.addSuppressed(new IllegalStateException("server exits "+r.exits()));}catch(Exception x){e.addSuppressed(x);}throw e;}finally{stop.set(true);}
            var r=drive.get(30,TimeUnit.SECONDS);check(r.exits().size()==1&&r.exits().getFirst().saved()&&r.exits().getFirst().failure().isEmpty(),"clean save "+r.exits());
        }
    }
}
