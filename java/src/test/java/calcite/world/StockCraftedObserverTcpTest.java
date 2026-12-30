package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.game.BlockPos;
import calcite.game.PlayerInventory;
import calcite.plugin.*;
import calcite.runtime.*;
import calcite.test.StandaloneSkip;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.jar.*;

/** Actual player and crafting table result clicks, trusted immutable native observations,
 * independently authenticated stock peers, and cold ordinary saved inventory. */
public final class StockCraftedObserverTcpTest {
    private static final LoginPackets.Profile A=new LoginPackets.Profile(new UUID(69,1),"Alex",List.of()),
        B=new LoginPackets.Profile(new UUID(69,2),"Steve",List.of());
    private static final UUID SERVER=new UUID(69,3);
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final PlayContainerPackets.Bounds BOUNDS=new PlayContainerPackets.Bounds(ITEMS.itemCount(),ITEMS.componentCount());
    private static Stack stack(String name,int count){return new Stack(StockItemData.id("minecraft:"+name),count,List.of());}
    static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    static void eq(Object a,Object b){check(Objects.equals(a,b),a+" != "+b);}
    private static String name(byte[] p)throws Exception{return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt());}
    private static Path plugin(Path temp)throws Exception{
        var src=temp.resolve("CraftFixture.java");var classes=Files.createDirectory(temp.resolve("classes"));
        Files.writeString(src,"""
                package fixture;
                import calcite.plugin.*;
                import java.nio.*;
                import java.util.*;
                public final class CraftFixture implements CalcitePlugin {
                    public void onLoad(PluginContext c) {
                        c.subscribe("player_crafted",PluginContext.Priority.NORMAL,x->receive(x,"normal"));
                        c.subscribe("player_crafted",PluginContext.Priority.OBSERVE,x->receive(x,"observe"));
                    }
                    private static int read(Map<String,byte[]> f,String key){
                        if(f.get(key).length!=4)throw new AssertionError(key);
                        return ByteBuffer.wrap(f.get(key)).order(ByteOrder.LITTLE_ENDIAN).getInt();
                    }
                    private static void receive(PluginContext x,String priority){
                        var e=x.currentEvent();var f=e.fields();
                        if(e.cancellable()||e.cancelled()||e.scope()!=PluginEvent.Scope.REGION||!e.mutableFields().isEmpty()||
                                !f.keySet().equals(Set.of("player","recipe","result","grid","width","batch","batches","action","button")))
                            throw new AssertionError("non-native immutable craft receipt");
                        var raw=ByteBuffer.wrap(f.get("player")).order(ByteOrder.LITTLE_ENDIAN);
                        var id=new UUID(raw.getLong(),raw.getLong());var hex=HexFormat.of();
                        try{x.setCancelled(true);throw new AssertionError("craft receipt cancelled");}
                        catch(IllegalStateException expected){}
                        for(String field:f.keySet())try{x.replaceField(field,f.get(field));throw new AssertionError("craft receipt mutated");}
                        catch(IllegalStateException|IllegalArgumentException expected){}
                        x.log("crafted "+priority+" "+id+" "+new String(f.get("recipe"),java.nio.charset.StandardCharsets.UTF_8)+" "+
                                read(f,"width")+" "+read(f,"button")+" "+read(f,"action")+" "+read(f,"batch")+" "+read(f,"batches")+" "+
                                hex.formatHex(f.get("result"))+" "+hex.formatHex(f.get("grid")));
                    }
                }
                """);
        check(javax.tools.ToolProvider.getSystemJavaCompiler().run(null,null,null,"-classpath",System.getProperty("java.class.path"),
                "-d",classes.toString(),src.toString())==0,"fixture compiler");
        var manifest=new Manifest();var attrs=manifest.getMainAttributes();attrs.put(Attributes.Name.MANIFEST_VERSION,"1.0");
        attrs.putValue("Calcite-Plugin-Id","craft-probe");attrs.putValue("Calcite-Plugin-Version","1.0.0");
        attrs.putValue("Calcite-Java-SPI","1");attrs.putValue("Calcite-Capabilities","events");attrs.putValue("Calcite-Requires","");
        var jar=temp.resolve("craft-probe.jar");
        try(var out=new JarOutputStream(Files.newOutputStream(jar),manifest)){
            out.putNextEntry(new JarEntry("fixture/CraftFixture.class"));Files.copy(classes.resolve("fixture/CraftFixture.class"),out);out.closeEntry();
            out.putNextEntry(new JarEntry("META-INF/services/calcite.plugin.CalcitePlugin"));out.write("fixture.CraftFixture\n".getBytes(StandardCharsets.UTF_8));out.closeEntry();
        }
        return jar;
    }
    private static List<String> expected()throws Exception{
        var expected=new ArrayList<String>();
        try(var in=Objects.requireNonNull(StockCraftedObserverTcpTest.class.getResourceAsStream("stock-crafted-observer-native.tsv"))){
            for(String line:new String(in.readAllBytes(),StandardCharsets.UTF_8).split("\n")){
                var f=line.split("\t");if(f[0].equals("blocked")){eq("-",f[1]);continue;}
                var player=f[0].startsWith("player")?A:B;
                String recipe=f[1].substring(1,f[1].length()-1);
                for(String priority:List.of("normal","observe"))
                    expected.add(priority+" "+player.id()+" "+recipe+" "+String.join(" ",Arrays.copyOfRange(f,2,f.length)));
            }
        }
        eq(16,expected.size());return expected;
    }
    private static List<String> logs(Queue<String> log){
        return log.stream().filter(s->s.startsWith("plugin craft-probe: crafted ")).map(s->s.substring(s.indexOf("crafted ")+8)).toList();
    }
    private static final class Peer {
        final SavedWorldTcpAdmissionTest.Client client;
        final AtomicInteger menu=new AtomicInteger();
        final AtomicInteger full=new AtomicInteger();
        Peer(SavedWorldTcpAdmissionTest.Client c){client=c;}
        void packet(byte[] p)throws Exception{
            switch(name(p)){
                case "open_screen"->menu.set(PlayContainerPackets.readOpenScreen(p).container());
                case "container_set_content"->full.incrementAndGet();
                case "chunk_batch_finished"->client.send(PlayWorldPackets.writeBatchAcknowledged(30));
                default->{}
            }
        }
        void click(int id,int slot,int button,int action)throws Exception{
            client.send(PlayContainerPackets.writeClick(new PlayContainerPackets.Header(id,-1,(short)slot,(byte)button,action),
                    new PlayContainerPackets.Predictions(Map.of(),PlayContainerPackets.HashedStack.EMPTY),BOUNDS));
        }
        void close(int id)throws Exception{client.send(PlayContainerPackets.writeClose(id));}
        void use(BlockPos p,int seq)throws Exception{
            client.send(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0,p.pack(),1,.5f,1,.5f,false,false,seq)));
        }
    }
    private static Peer join(Socket socket,InetSocketAddress address,LoginPackets.Profile p)throws Exception{
        socket.connect(address);socket.setSoTimeout(20000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
        c.configure(p,address.getPort(),p.id(),SERVER,false);
        check(Arrays.equals(ConfigurationPackets.finish(),c.read()),"configuration finish");c.send(ConfigurationPackets.acceptedFinish());
        var peer=new Peer(c);
        for(int i=0;i<1024;i++){
            var packet=c.read();
            if(name(packet).equals("player_position")){
                SavedWorldTcpAdmissionTest.ack(c,PlayJoinBootstrap.readPosition(packet));c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
            }
            peer.packet(packet);
            if(name(packet).equals("chunk_batch_finished"))return peer;
        }
        throw new AssertionError("initial chunk batch missing");
    }
    private static Thread drain(Socket socket,Peer peer){
        return Thread.startVirtualThread(()->{
            try{while(!socket.isClosed()){var p=peer.client.next();if(p==null||name(p).equals("disconnect"))return;peer.packet(p);}}
            catch(Exception closed){/* authoritative drive/save checked below */}
        });
    }
    private static void await(java.util.function.BooleanSupplier done,Future<?> drive)throws Exception{
        long limit=System.nanoTime()+Duration.ofSeconds(30).toNanos();
        while(!done.getAsBoolean()&&System.nanoTime()<limit){if(drive.isDone()){drive.get();throw new AssertionError("cohort ended before craft");}Thread.sleep(5);}
        check(done.getAsBoolean(),"timed out waiting for craft");
    }
    private static int count(PlayerInventory<Stack> inv,String item){
        int total=0;for(int i=9;i<=45;i++){var s=inv.menuSlot(i);if(s!=null&&s.item()==StockItemData.id("minecraft:"+item))total+=s.count();}return total;
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(config==null){StandaloneSkip.missing("stock play assets");return;}
        var nativeRows=expected();var assets=Path.of(config);var temp=Files.createTempDirectory("stock-craft-notice");
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            var spawn=LevelDatFile.readCurrent(root).spawn().pos();
            var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            for(var p:List.of(A,B)){
                var inv=new PlayerInventory<Stack>();
                if(p.equals(A)){inv.setMenuSlot(36,stack("cherry_log",3));inv.setMenuSlot(37,stack("birch_log",2));
                    inv.setMenuSlot(38,stack("stone",1));inv.setMenuSlot(39,stack("cherry_log",1));}
                else{inv.setMenuSlot(36,stack("oak_log",3));inv.setMenuSlot(37,stack("spruce_log",1));}
                saves.save(p.id(),PlayerSaveFiles.withPose(StockPlayerSlots.write(new CompoundTag(Map.of("Health",new FloatTag(20),
                        "playerGameType",new IntTag(0))),inv,p.equals(B)?3:0),"minecraft:overworld",
                        new SavedPlayerPosition.Position(spawn.x()+.5+(p.equals(B)?24:0),spawn.y(),spawn.z()+.5),new SavedPlayerPosition.Rotation(0,0)));
            }
            var rate=new TickRate();var book=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
            var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),
                    new PlayRecipePackets.BookSettings(book,book,book,book),new PlayRecipePackets.BookAdd(empty,true));
            var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
            var policy=new PreparedCohortService.Policy("crafted",SERVER,32,true,rate,()->17L,2,2000,Duration.ofSeconds(8));
            var stop=new AtomicBoolean();var ready=new AtomicBoolean();var vetoed=new AtomicBoolean();var log=new ConcurrentLinkedQueue<String>();
            var placedTable=new AtomicReference<BlockPos>();int tableState=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:crafting_table"));
            var actions=new PreparedCohortService.AfterTick(){
                public boolean listensForInventoryClick(){return !vetoed.get();}
                public boolean inventoryClick(PreparedCohortService.InventoryClick click){
                    return click.player().id().equals(A.id())&&click.header().slot()==0&&vetoed.compareAndSet(false,true);
                }
                private PreparedCohortService.TicketedWorld world;
                public void worldOpened(PreparedCohortService.TicketedWorld world)throws IOException{
                    this.world=world;world.bindFunctionRunner(ignored->{});world.setGameRule("spawn_mobs",0);world.setGameRule("random_tick_speed",0);
                }
                public boolean continuePlaying(long tick,List<PreparedCohortService.Player> p)throws IOException{
                    if(!ready.get()&&p.size()==2&&p.stream().allMatch(x->x.motion().loaded())){
                        var pos=p.stream().filter(player->player.id().equals(B.id())).findFirst().orElseThrow().motion().position();
                        var at=new BlockPos((int)Math.floor(pos.x())+1,(int)Math.floor(pos.y()),(int)Math.floor(pos.z()));
                        // Fixture world preparation by the existing held normal
                        // terrain owner, outside spawn protection. The client
                        // opens the actual stock table using its normal packet.
                        check(world.liveHooks("minecraft:overworld").orElseThrow().world().replace(at,tableState).isPresent(),"fixture physical table");
                        placedTable.set(at);ready.set(true);
                    }
                    return !stop.get();
                }
            };
            var pub=new LiveBlockPublications();var factory=LocatorStockWorldFixture.factory(assets,registry,pub,rate);
            var status=new WireServer.Status(2,0,"stock crafted observer",List.of(),Optional.empty(),true,"");
            var authority=java.security.KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic();
            var chat=new PreparedCohortService.ChatPolicy(List.of(authority),100,100);
            try(var host=new PluginHost(root.resolve("plugin-data"),Set.of("craft-probe"),log::add,Duration.ofSeconds(30),2,Duration.ofMinutes(1));
                var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2);
                var service=Executors.newSingleThreadExecutor()){
                host.loadTrusted(plugin(temp));var callbacks=new PluginCohortCallbacks(host,actions);var address=listener.boundAddress();
                var drive=service.submit(()->PreparedCohortService.runWithTicketedWorld(listener,root,registry,
                        (n,d,ip)->List.of(A,B).stream().filter(p->p.name().equals(n)).findFirst(),policy,
                        (ack,placed)->new PreparedJoinPresentation.OwnerView(status,0,2,0,rate.snapshot(),recipes,effects,
                                new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                        callbacks,factory,pub,chat));
                try(var as=new Socket();var bs=new Socket()){
                    var a=join(as,address,A);var ar=drain(as,a);var b=join(bs,address,B);var br=drain(bs,b);
                    await(ready::get,drive);
                    int baseline=a.full.get();
                    a.click(0,36,0,0);a.click(0,3,0,0);await(()->a.full.get()>=baseline+2,drive);
                    eq(List.of(),logs(log)); // preview isn't a receipt.
                    int beforeVeto=a.full.get();
                    a.click(0,0,0,1);await(()->vetoed.get()&&a.full.get()>beforeVeto,drive);
                    eq(List.of(),logs(log)); // existing click authority refused, no partial batch.
                    a.click(0,0,0,1);await(()->logs(log).size()>=6,drive);
                    eq(nativeRows.subList(0,6),logs(log));
                    a.click(0,37,0,0);a.click(0,2,0,0);a.click(0,0,1,0);
                    await(()->logs(log).size()>=8,drive);eq(nativeRows.subList(0,8),logs(log));
                    a.close(0); // return cursor and remaining birch input.
                    int prior=a.full.get();
                    a.click(0,39,0,0);a.click(0,3,0,0);a.click(0,38,0,0);a.click(0,0,0,0);
                    await(()->a.full.get()>=prior+4,drive);eq(nativeRows.subList(0,8),logs(log));a.close(0);
                    // Ordinary real table use, not a detached/guest menu.
                    b.use(placedTable.get(),1);await(()->b.menu.get()>0,drive);
                    int menu=b.menu.get();b.click(menu,37,0,0);b.click(menu,8,0,0);b.click(menu,0,0,1);
                    await(()->logs(log).size()>=14,drive);eq(nativeRows.subList(0,14),logs(log));
                    b.click(menu,38,0,0);b.click(menu,4,0,0);b.click(menu,0,2,2);
                    await(()->logs(log).size()>=16,drive);eq(nativeRows,logs(log));b.close(menu);
                    stop.set(true);ar.join(1000);br.join(1000);
                }catch(Throwable f){System.err.println("host log "+log);f.printStackTrace();throw f;}finally{
                    stop.set(true);var outcome=drive.get(30,TimeUnit.SECONDS);
                    check(outcome.exits().size()==2&&outcome.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"unhealthy cohort "+outcome.exits());
                }
                eq(nativeRows,logs(log));check(host.listens("player_crafted"),"observer unexpectedly retired");
            }
            var a=StockPlayerSlots.restore(saves.load(A.id()).orElseThrow().data());var b=StockPlayerSlots.restore(saves.load(B.id()).orElseThrow().data());
            eq(12,count(a,"cherry_planks"));eq(4,count(a,"birch_planks"));eq(1,count(a,"birch_log"));eq(1,count(a,"cherry_log"));eq(1,count(a,"stone"));
            eq(12,count(b,"oak_planks"));eq(4,count(b,"spruce_planks"));eq(0,count(b,"crafting_table"));
            System.out.println("8 native committed stock craft batches / 16 immutable priority observations; two actual encrypted peers, both ordinary grids, veto and cursor mismatch, exact native NBT product + pre-take grid, and cold player inventories");
        }finally{try(var files=Files.walk(temp)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}}
    }
}
