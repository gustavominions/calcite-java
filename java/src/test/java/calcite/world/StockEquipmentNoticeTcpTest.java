package calcite.world;

import calcite.LocatorStockWorldFixture;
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

/** Native coalesced equipment snapshots from real verified stock peers, through
 * selective trusted Java reload, actual death/respawn, and same-UUID rejoin. */
public final class StockEquipmentNoticeTcpTest {
    private static final LoginPackets.Profile A=new LoginPackets.Profile(new UUID(72,1),"Alex",List.of()),
        B=new LoginPackets.Profile(new UUID(72,2),"Steve",List.of());
    private static final UUID SERVER=new UUID(72,3);
    private static final String DIM="minecraft:overworld";
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final PlayContainerPackets.Bounds BOUNDS=new PlayContainerPackets.Bounds(ITEMS.itemCount(),ITEMS.componentCount());
    private static Stack stack(String name,int count){return new Stack(StockItemData.id("minecraft:"+name),count,List.of());}
    private static Stack named(){return new Stack(StockItemData.id("minecraft:apple"),5,List.of(new ScalarItemStacks.Change(
            ScalarItemStacks.Component.CUSTOM_NAME,new ScalarItemStacks.ItemLiteral("Gear"))));}
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void eq(Object a,Object b){check(Objects.equals(a,b),a+" != "+b);}
    private static String name(byte[] p)throws Exception{return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt());}
    private static Path plugin(Path temp)throws Exception{
        var src=temp.resolve("EquipmentFixture.java");var classes=Files.createDirectory(temp.resolve("classes"));
        Files.writeString(src,"""
                package fixture;
                import calcite.plugin.*;
                import java.nio.*;
                import java.util.*;
                public final class EquipmentFixture implements CalcitePlugin {
                    public void onLoad(PluginContext c) {
                        c.subscribe("player_equipment_changed",PluginContext.Priority.NORMAL,x->observe(x,"normal"));
                        c.subscribe("player_equipment_changed",PluginContext.Priority.OBSERVE,x->observe(x,"observe"));
                    }
                    private static void observe(PluginContext c,String priority){
                        var e=c.currentEvent();var f=e.fields();
                        if(e.cancellable()||e.cancelled()||e.scope()!=PluginEvent.Scope.REGION||!e.mutableFields().isEmpty()||
                                !f.keySet().equals(Set.of("player","revision","initial","before","after")))
                            throw new AssertionError("invalid native equipment schema");
                        var raw=ByteBuffer.wrap(f.get("player")).order(ByteOrder.LITTLE_ENDIAN);
                        var id=new UUID(raw.getLong(),raw.getLong());
                        long revision=ByteBuffer.wrap(f.get("revision")).order(ByteOrder.LITTLE_ENDIAN).getLong();
                        int initial=f.get("initial")[0];var hex=HexFormat.of();
                        if(revision<1||initial<0||initial>1||f.get("initial").length!=1||f.get("revision").length!=8)
                            throw new AssertionError("equipment revision");
                        try{c.setCancelled(true);throw new AssertionError("equipment receipt cancelled");}
                        catch(IllegalStateException expected){}
                        for(String field:f.keySet())try{c.replaceField(field,f.get(field));throw new AssertionError("equipment receipt mutated");}
                        catch(IllegalStateException|IllegalArgumentException expected){}
                        c.log("equipment "+priority+" "+id+" "+revision+" "+initial+" "+
                            hex.formatHex(f.get("before"))+" "+hex.formatHex(f.get("after")));
                    }
                }
                """);
        check(javax.tools.ToolProvider.getSystemJavaCompiler().run(null,null,null,"-classpath",System.getProperty("java.class.path"),
                "-d",classes.toString(),src.toString())==0,"fixture compiler");
        var manifest=new Manifest();var attrs=manifest.getMainAttributes();attrs.put(Attributes.Name.MANIFEST_VERSION,"1.0");
        attrs.putValue("Calcite-Plugin-Id","equipment-probe");attrs.putValue("Calcite-Plugin-Version","1.0.0");
        attrs.putValue("Calcite-Java-SPI","1");attrs.putValue("Calcite-Capabilities","events");attrs.putValue("Calcite-Requires","");
        var jar=temp.resolve("equipment-probe.jar");
        try(var out=new JarOutputStream(Files.newOutputStream(jar),manifest)){
            out.putNextEntry(new JarEntry("fixture/EquipmentFixture.class"));Files.copy(classes.resolve("fixture/EquipmentFixture.class"),out);out.closeEntry();
            out.putNextEntry(new JarEntry("META-INF/services/calcite.plugin.CalcitePlugin"));out.write("fixture.EquipmentFixture\n".getBytes(StandardCharsets.UTF_8));out.closeEntry();
        }
        return jar;
    }
    private static List<String> expected()throws Exception{
        var rows=new ArrayList<String>();int refused=0;
        try(var input=Objects.requireNonNull(StockEquipmentNoticeTcpTest.class.getResourceAsStream("stock-equipment-native.tsv"))){
            for(String line:new String(input.readAllBytes(),StandardCharsets.UTF_8).split("\n")){
                var f=line.split("\t");if(f[1].equals("-")){refused++;continue;}
                var id=f[1].equals("A")?A.id():B.id();
                for(String priority:List.of("normal","observe"))rows.add(priority+" "+id+" "+String.join(" ",Arrays.copyOfRange(f,2,f.length)));
            }
        }
        eq(2,refused);eq(20,rows.size());return rows;
    }
    private static List<String> rows(Queue<String> log){
        return log.stream().filter(s->s.startsWith("plugin equipment-probe: equipment ")).map(s->s.substring(s.indexOf("equipment ")+10)).toList();
    }
    private static void prepare(Path root)throws Exception{
        var dir=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/region"));
        var states=VanillaWorldRegistries.v26_4_1().blockStates();
        var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);
        for(int x=0;x<16;x++)for(int z=0;z<16;z++)floor.set(x,15,z,states.decode(new StringTag("minecraft:stone")));
        var section=ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,states,floor);
        for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++){
            var at=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(at,-4).withSection(section);
            var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));f.put("block_entities",new ListTag(0,List.of()));
            try(var file=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),false)){
                doc.withTag(new CompoundTag(f)).writeTo(file,AnvilCompression.DEFLATE,1);
            }
        }
        var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        for(var p:List.of(A,B)){
            var inv=new PlayerInventory<Stack>();var data=new LinkedHashMap<String,Tag>();
            data.put("playerGameType",new IntTag(0));
            data.put("Health",new FloatTag(p.equals(A)?1F:20F));
            if(p.equals(A)){
                inv.setMenuSlot(36,stack("apple",2));inv.setMenuSlot(37,stack("apple",2));
                inv.setMenuSlot(38,stack("apple",5));inv.setMenuSlot(39,named());
                inv.setMenuSlot(45,stack("shield",1));inv.setMenuSlot(8,stack("iron_boots",1));inv.setMenuSlot(5,stack("leather_helmet",1));
                data.put("Fire",new ShortTag((short)1600));data.put("foodLevel",new IntTag(20));data.put("foodSaturationLevel",new FloatTag(0));
            }else inv.setMenuSlot(36,stack("stone",4));
            saves.save(p.id(),PlayerSaveFiles.withPose(StockPlayerSlots.write(new CompoundTag(data),inv,0),DIM,
                    new SavedPlayerPosition.Position(p.equals(A)?12.5:2.5,64,2.5),new SavedPlayerPosition.Rotation(0,0)));
        }
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(root.resolve("data/minecraft/game_rules.dat")),
                new CompoundTag(Map.of("minecraft:natural_health_regeneration",new ByteTag((byte)0),
                        "minecraft:fire_damage",new ByteTag((byte)0),"minecraft:keep_inventory",new ByteTag((byte)1),
                        "minecraft:spawn_mobs",new ByteTag((byte)0))),ignored->{});
    }
    private static final class Peer {
        final SavedWorldTcpAdmissionTest.Client client;final AtomicBoolean respawn=new AtomicBoolean();
        final AtomicBoolean dead=new AtomicBoolean();final AtomicBoolean reloaded=new AtomicBoolean();
        Peer(SavedWorldTcpAdmissionTest.Client c){client=c;}
        void packet(byte[] body)throws Exception{
            switch(name(body)){
                case "respawn"->{PlayRespawnPackets.readRespawn(body);respawn.set(true);}
                case "player_position"->{
                    SavedWorldTcpAdmissionTest.ack(client,PlayJoinBootstrap.readPosition(body));
                    client.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
                    if(respawn.get())reloaded.set(true);
                }
                case "set_health"->{if(PlayRespawnPackets.readHealth(body).health()==0)dead.set(true);}
                case "keep_alive"->client.send(ConnectionPackets.keepAlive(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.SERVERBOUND,
                        ConnectionPackets.readKeepAlive(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,body)));
                case "chunk_batch_finished"->client.send(PlayWorldPackets.writeBatchAcknowledged(30));
                default->{}
            }
        }
        void select(int slot)throws Exception{client.send(PlayHeldInputPackets.write(new PlayHeldInputPackets.Carried((short)slot)));}
        void takeHead()throws Exception{client.send(PlayContainerPackets.writeClick(
                new PlayContainerPackets.Header(0,-1,(short)5,(byte)4,PlayContainerPackets.Input.SWAP.ordinal()),
                new PlayContainerPackets.Predictions(Map.of(),PlayContainerPackets.HashedStack.EMPTY),BOUNDS));}
    }
    private static Peer join(Socket socket,InetSocketAddress address,LoginPackets.Profile p)throws Exception{
        socket.connect(address);socket.setSoTimeout(20000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
        c.configure(p,address.getPort(),p.id(),SERVER,false);
        check(Arrays.equals(ConfigurationPackets.finish(),c.read()),"configuration finish");c.send(ConfigurationPackets.acceptedFinish());
        var peer=new Peer(c);
        for(int i=0;i<1024;i++){var packet=c.read();peer.packet(packet);if(name(packet).equals("chunk_batch_finished"))return peer;}
        throw new AssertionError("missing initial chunk batch");
    }
    private static Thread drain(Socket socket,Peer peer){
        return Thread.startVirtualThread(()->{
            try{while(!socket.isClosed()){var p=peer.client.next();if(p==null||name(p).equals("disconnect"))return;peer.packet(p);}}
            catch(Exception closed){/* actual cohort result checked below */}
        });
    }
    private static void await(java.util.function.BooleanSupplier done,Future<?> drive)throws Exception{
        long limit=System.nanoTime()+Duration.ofSeconds(30).toNanos();
        while(!done.getAsBoolean()&&System.nanoTime()<limit){if(drive.isDone()){drive.get();throw new AssertionError("cohort ended before equipment snapshot");}Thread.sleep(5);}
        check(done.getAsBoolean(),"timed out awaiting equipment observation");
    }
    private static PreparedCohortService.Player player(List<PreparedCohortService.Player> current,UUID id){
        return current.stream().filter(p->p.id().equals(id)).findFirst().orElse(null);
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(config==null){StandaloneSkip.missing("stock play assets");return;}
        var nativeRows=expected();var assets=Path.of(config);var temp=Files.createTempDirectory("stock-equipment-notice");
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);prepare(root);
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            var rate=new TickRate();rate.setRate(30);
            var book=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
            var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),
                    new PlayRecipePackets.BookSettings(book,book,book,book),new PlayRecipePackets.BookAdd(empty,true));
            var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
            var policy=new PreparedCohortService.Policy("stock-equipment",SERVER,32,true,rate,()->17L,3,3000,Duration.ofSeconds(8));
            var stop=new AtomicBoolean();var current=new AtomicReference<List<PreparedCohortService.Player>>(List.of());var log=new ConcurrentLinkedQueue<String>();
            var action=new AtomicInteger();var tick=new AtomicLong();
            var pub=new LiveBlockPublications();var factory=LocatorStockWorldFixture.factory(assets,registry,pub,rate);
            var status=new WireServer.Status(2,0,"stock equipment observer",List.of(),Optional.empty(),true,"");
            var authority=java.security.KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic();
            var chat=new PreparedCohortService.ChatPolicy(List.of(authority),100,100);
            try(var host=new PluginHost(root.resolve("plugin-data"),Set.of("equipment-probe"),log::add,Duration.ofSeconds(30),2,Duration.ofMinutes(1));
                var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,3);
                var service=Executors.newSingleThreadExecutor()){
                host.loadTrusted(plugin(temp));
                var actions=new PreparedCohortService.AfterTick(){
                    PreparedCohortService.TicketedWorld world;
                    public void worldOpened(PreparedCohortService.TicketedWorld owner)throws IOException{
                        world=owner;world.bindFunctionRunner(ignored->{});world.setGameRule("spawn_mobs",0);world.setGameRule("random_tick_speed",0);
                        eq(1,world.gameRule("keep_inventory"));eq(0,world.gameRule("fire_damage"));
                    }
                    public boolean continuePlaying(long t,List<PreparedCohortService.Player> p)throws IOException{
                        current.set(p);tick.set(t);
                        if(action.compareAndSet(1,2)){
                            var reload=host.reloadTrustedLocal("equipment-probe");
                            check(reload.changed()&&reload.failure().isEmpty()&&reload.replacement().isPresent(),"actual trusted selective reload");
                        }
                        if(action.compareAndSet(3,4))world.setGameRule("fire_damage",1);
                        if(action.compareAndSet(5,6))world.setGameRule("fire_damage",0);
                        return !stop.get();
                    }
                };
                var callbacks=new PluginCohortCallbacks(host,actions);var address=listener.boundAddress();
                var drive=service.submit(()->PreparedCohortService.runWithTicketedWorld(listener,root,registry,
                        (n,d,ip)->List.of(A,B).stream().filter(p->p.name().equals(n)).findFirst(),policy,
                        (ack,placed)->new PreparedJoinPresentation.OwnerView(status,0,2,0,rate.snapshot(),recipes,effects,
                            new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                        callbacks,factory,pub,chat));
                try(var as=new Socket();var bs=new Socket();var again=new Socket()){
                    var a=join(as,address,A);var ar=drain(as,a);
                    var b=join(bs,address,B);var br=drain(bs,b);
                    await(()->current.get().size()==2&&current.get().stream().allMatch(p->p.motion().loaded())&&rows(log).size()>=4,drive);
                    eq(nativeRows.subList(0,4),rows(log));
                    a.select(1);await(()->player(current.get(),A.id()).selectedSlot()==1,drive);
                    long at=tick.get();await(()->tick.get()>=at+3,drive);eq(nativeRows.subList(0,4),rows(log));
                    a.select(2);await(()->rows(log).size()>=6,drive);eq(nativeRows.subList(0,6),rows(log));
                    a.select(3);await(()->rows(log).size()>=8,drive);eq(nativeRows.subList(0,8),rows(log));
                    a.takeHead();await(()->rows(log).size()>=10,drive);eq(nativeRows.subList(0,10),rows(log));
                    a.select(2);await(()->rows(log).size()>=12,drive);eq(nativeRows.subList(0,12),rows(log));
                    action.set(1);await(()->action.get()==2&&rows(log).size()>=16,drive);eq(nativeRows.subList(0,16),rows(log));
                    action.set(3);await(()->a.dead.get()&&player(current.get(),A.id()).health()==0,drive);
                    long died=tick.get();await(()->tick.get()>=died+3,drive);eq(nativeRows.subList(0,16),rows(log));
                    action.set(5);await(()->action.get()==6,drive);
                    a.client.send(PlayRespawnPackets.writeClientCommand(PlayRespawnPackets.ClientCommand.PERFORM_RESPAWN));
                    await(()->a.reloaded.get()&&rows(log).size()>=18,drive);eq(nativeRows.subList(0,18),rows(log));
                    bs.shutdownOutput();await(()->player(current.get(),B.id())==null,drive);br.join(1000);
                    var b2=join(again,address,B);var b2r=drain(again,b2);
                    await(()->rows(log).size()>=20&&current.get().size()==2,drive);eq(nativeRows,rows(log));
                    stop.set(true);ar.join(1000);b2r.join(1000);
                }catch(Throwable f){System.err.println(log);f.printStackTrace();throw f;}
                finally{stop.set(true);var result=drive.get(30,TimeUnit.SECONDS);
                    check(result.exits().size()==3&&result.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"unhealthy cohort "+result.exits());}
                eq(nativeRows,rows(log));check(host.listens("player_equipment_changed"),"observer retired");
            }
            var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            var a=saves.load(A.id()).orElseThrow().data();var b=saves.load(B.id()).orElseThrow().data();
            var ai=StockPlayerSlots.restore(a);var bi=StockPlayerSlots.restore(b);
            eq(stack("apple",5),ai.menuSlot(38));eq(named(),ai.menuSlot(39));eq(stack("leather_helmet",1),ai.menuSlot(40));
            eq(null,ai.menuSlot(5));eq(stack("iron_boots",1),ai.menuSlot(8));eq(stack("shield",1),ai.menuSlot(45));
            eq(new IntTag(2),a.children().get("SelectedItemSlot"));eq(new FloatTag(20F),a.children().get("Health"));
            eq(stack("stone",4),bi.menuSlot(36));
            System.out.println("10 native equipment snapshots / 20 immutable priority notifications, count and component changes, head swap, equal-slot silence, actual selective reload, death/respawn initial on same socket, same-UUID rejoin revision 1; 3 healthy saves and exact cold gear");
        }finally{try(var files=Files.walk(temp)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}}
    }
}
