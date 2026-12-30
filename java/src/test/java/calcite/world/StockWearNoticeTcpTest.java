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

/** Actual ordinary axe strip wear/break/offhand through the verified stock
 * encrypted cohort and trusted post-wear observer. */
public final class StockWearNoticeTcpTest {
    private static final LoginPackets.Profile A=new LoginPackets.Profile(new UUID(71,1),"Alex",List.of()),
        B=new LoginPackets.Profile(new UUID(71,2),"Steve",List.of());
    private static final UUID SERVER=new UUID(71,3);
    private static final String DIM="minecraft:overworld";
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final BlockPos LOG_A=new BlockPos(13,64,2),LOG_B=new BlockPos(-12,64,2),LOG_OFF=new BlockPos(-12,64,3);
    private static int state(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static Stack axe(String name,int damage){
        return new Stack(StockItemData.id("minecraft:"+name),1,damage==0?List.of():List.of(new ScalarItemStacks.Change(
                ScalarItemStacks.Component.DAMAGE,new ScalarItemStacks.NumberValue(damage))));
    }
    private static int max(String name){return ((ScalarItemStacks.NumberValue)ITEMS.effective(axe(name,0),ScalarItemStacks.Component.MAX_DAMAGE)).value();}
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void eq(Object a,Object b){check(Objects.equals(a,b),a+" != "+b);}
    private static String name(byte[] p)throws Exception{return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt());}
    private static Path plugin(Path temp)throws Exception{
        var src=temp.resolve("WearFixture.java");var classes=Files.createDirectory(temp.resolve("classes"));
        Files.writeString(src,"""
                package fixture;
                import calcite.plugin.*;
                import java.nio.*;
                import java.util.*;
                public final class WearFixture implements CalcitePlugin {
                    public void onLoad(PluginContext c) {
                        c.subscribe("player_item_wear",PluginContext.Priority.NORMAL,x->after(x,"normal"));
                        c.subscribe("player_item_wear",PluginContext.Priority.OBSERVE,x->after(x,"observe"));
                    }
                    private static void after(PluginContext c,String priority){
                        var e=c.currentEvent();var f=e.fields();
                        if(e.cancellable()||e.cancelled()||e.scope()!=PluginEvent.Scope.REGION||!e.mutableFields().isEmpty()||
                           !f.keySet().equals(Set.of("player","changes")))
                            throw new AssertionError("non-native immutable wear receipt");
                        if(f.get("player").length!=16||c.tick()<=0)throw new AssertionError("wear source");
                        var raw=ByteBuffer.wrap(f.get("player")).order(ByteOrder.LITTLE_ENDIAN);
                        var id=new UUID(raw.getLong(),raw.getLong());
                        try{c.setCancelled(true);throw new AssertionError("wear receipt cancelled");}
                        catch(IllegalStateException expected){}
                        for(String key:f.keySet())try{c.replaceField(key,f.get(key));throw new AssertionError("wear receipt changed");}
                        catch(IllegalStateException|IllegalArgumentException expected){}
                        c.log("wear "+priority+" "+id+" "+HexFormat.of().formatHex(f.get("changes"))+" "+c.tick());
                    }
                }
                """);
        check(javax.tools.ToolProvider.getSystemJavaCompiler().run(null,null,null,"-classpath",System.getProperty("java.class.path"),
                "-d",classes.toString(),src.toString())==0,"fixture compiler");
        var manifest=new Manifest();var attrs=manifest.getMainAttributes();attrs.put(Attributes.Name.MANIFEST_VERSION,"1.0");
        attrs.putValue("Calcite-Plugin-Id","wear-probe");attrs.putValue("Calcite-Plugin-Version","1.0.0");
        attrs.putValue("Calcite-Java-SPI","1");attrs.putValue("Calcite-Capabilities","events");attrs.putValue("Calcite-Requires","");
        var jar=temp.resolve("wear-probe.jar");
        try(var out=new JarOutputStream(Files.newOutputStream(jar),manifest)){
            out.putNextEntry(new JarEntry("fixture/WearFixture.class"));Files.copy(classes.resolve("fixture/WearFixture.class"),out);out.closeEntry();
            out.putNextEntry(new JarEntry("META-INF/services/calcite.plugin.CalcitePlugin"));out.write("fixture.WearFixture\n".getBytes(StandardCharsets.UTF_8));out.closeEntry();
        }
        return jar;
    }
    private static List<String> expected()throws Exception{
        var rows=new HashMap<String,String>();
        try(var in=Objects.requireNonNull(StockWearNoticeTcpTest.class.getResourceAsStream("/calcite/runtime/stock-wear-notice-native.tsv"))){
            for(String line:new String(in.readAllBytes(),StandardCharsets.UTF_8).split("\n")){
                var f=line.split("\t");rows.put(f[0],f[1]);
            }
        }
        var out=new ArrayList<String>();
        for(String label:List.of("tcp-a","offhand"))for(String priority:List.of("normal","observe"))
            out.add(priority+" "+(label.equals("tcp-a")?A.id():B.id())+" "+Objects.requireNonNull(rows.get(label)));
        return out;
    }
    private static List<String> rows(Queue<String> log){
        return log.stream().filter(s->s.startsWith("plugin wear-probe: wear ")).map(s->s.substring(s.indexOf("wear ")+5)).toList();
    }
    private static void exact(List<String> expected,Queue<String> log,int events){
        var seen=rows(log);eq(events*2,seen.size());
        for(int i=0;i<seen.size();i++){var row=seen.get(i);int cut=row.lastIndexOf(' ');eq(expected.get(i),row.substring(0,cut));
            if((i&1)!=0)eq(seen.get(i-1).substring(seen.get(i-1).lastIndexOf(' ')+1),row.substring(cut+1));}
    }
    private static long latestTick(Queue<String> log){var row=rows(log).getLast();return Long.parseLong(row.substring(row.lastIndexOf(' ')+1));}
    private static void prepare(Path root)throws Exception{
        var dir=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/region"));
        var states=REG.blockStates();var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);
        for(int x=0;x<16;x++)for(int z=0;z<16;z++)floor.set(x,15,z,state("stone"));
        var lower=ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,states,floor);
        for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++){
            var at=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(at,-4).withSection(lower);
            var above=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);boolean any=false;
            for(var pos:List.of(LOG_A,LOG_B,LOG_OFF))if(x==pos.x()>>4&&z==pos.z()>>4){
                above.set(pos.x()&15,pos.y()&15,pos.z()&15,state("oak_log"));any=true;
            }
            if(any)doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,states,above));
            var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));f.put("block_entities",new ListTag(0,List.of()));
            try(var file=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),false)){
                doc.withTag(new CompoundTag(f)).writeTo(file,AnvilCompression.DEFLATE,1);
            }
        }
    }
    private static int cold(Path root,BlockPos pos)throws Exception{
        var dir=root.resolve("dimensions/minecraft/overworld/region");
        var chunk=new ChunkPos(pos.x()>>4,pos.z()>>4);
        try(var file=AnvilRegionFile.open(dir,chunk.regionX(),chunk.regionZ(),false)){
            return ChunkNbtDocument.readFrom(file,chunk).orElseThrow().section(pos.y()>>4)
                    .flatMap(s->s.palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()))
                    .map(p->p.get(pos.x()&15,pos.y()&15,pos.z()&15)).orElse(0);
        }
    }
    private static final class Peer {
        final SavedWorldTcpAdmissionTest.Client client;final AtomicInteger ack=new AtomicInteger(-1);
        Peer(SavedWorldTcpAdmissionTest.Client c){client=c;}
        void packet(byte[] body)throws Exception{
            switch(name(body)){
                case "block_changed_ack"->ack.set(((PlayBlockActionPackets.Ack)PlayBlockActionPackets.readResponse(body)).sequence());
                case "chunk_batch_finished"->client.send(PlayWorldPackets.writeBatchAcknowledged(30));
                case "keep_alive"->client.send(ConnectionPackets.keepAlive(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.SERVERBOUND,
                        ConnectionPackets.readKeepAlive(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,body)));
                default->{}
            }
        }
        void strip(BlockPos pos,int hand,int seq)throws Exception{
            client.send(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(hand,pos.pack(),1,.5f,1,.5f,false,false,seq)));
        }
    }
    private static Peer join(Socket socket,InetSocketAddress address,LoginPackets.Profile p)throws Exception{
        socket.connect(address);socket.setSoTimeout(20000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
        c.configure(p,address.getPort(),p.id(),SERVER,false);
        check(Arrays.equals(ConfigurationPackets.finish(),c.read()),"configuration finish");c.send(ConfigurationPackets.acceptedFinish());
        var peer=new Peer(c);
        for(int i=0;i<1024;i++){
            var packet=c.read();
            if(name(packet).equals("player_position")){SavedWorldTcpAdmissionTest.ack(c,PlayJoinBootstrap.readPosition(packet));
                c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));}
            peer.packet(packet);if(name(packet).equals("chunk_batch_finished"))return peer;
        }
        throw new AssertionError("missing initial batch");
    }
    private static Thread drain(Socket socket,Peer peer){
        return Thread.startVirtualThread(()->{try{while(!socket.isClosed()){
            var p=peer.client.next();if(p==null||name(p).equals("disconnect"))return;peer.packet(p);}
        }catch(Exception closed){/* actual cohort result checked below */}});
    }
    private static void await(java.util.function.BooleanSupplier done,Future<?> drive)throws Exception{
        long limit=System.nanoTime()+Duration.ofSeconds(30).toNanos();
        while(!done.getAsBoolean()&&System.nanoTime()<limit){if(drive.isDone()){drive.get();throw new AssertionError("cohort ended before wear");}Thread.sleep(5);}
        check(done.getAsBoolean(),"timed out waiting for wear");
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(config==null){StandaloneSkip.missing("stock play assets");return;}
        var nativeRows=expected();var assets=Path.of(config);var temp=Files.createTempDirectory("stock-wear-notice");
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);prepare(root);
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            for(var p:List.of(A,B)){
                var inv=new PlayerInventory<Stack>();
                if(p.equals(A))inv.setMenuSlot(36,axe("iron_axe",5));
                else{inv.setMenuSlot(36,axe("stone_axe",max("stone_axe")-1));inv.setMenuSlot(45,axe("diamond_axe",3));}
                saves.save(p.id(),PlayerSaveFiles.withPose(StockPlayerSlots.write(new CompoundTag(Map.of("Health",new FloatTag(20),
                    "playerGameType",new IntTag(0))),inv,0),DIM,new SavedPlayerPosition.Position(p.equals(A)?12.5:-12.5,64,2.5),new SavedPlayerPosition.Rotation(0,0)));
            }
            var rate=new TickRate();var book=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
            var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),
                    new PlayRecipePackets.BookSettings(book,book,book,book),new PlayRecipePackets.BookAdd(empty,true));
            var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
            var policy=new PreparedCohortService.Policy("stock-wear",SERVER,32,true,rate,()->17L,2,2000,Duration.ofSeconds(8));
            var stop=new AtomicBoolean();var ready=new AtomicBoolean();var tick=new AtomicLong();var log=new ConcurrentLinkedQueue<String>();
            var actions=new PreparedCohortService.AfterTick(){
                public void worldOpened(PreparedCohortService.TicketedWorld world)throws IOException{
                    world.bindFunctionRunner(ignored->{});world.setGameRule("spawn_mobs",0);world.setGameRule("random_tick_speed",0);
                }
                public boolean continuePlaying(long t,List<PreparedCohortService.Player> p){
                    tick.set(t);if(p.size()==2&&p.stream().allMatch(x->x.motion().loaded()))ready.set(true);
                    return !stop.get();
                }
            };
            var pub=new LiveBlockPublications();var factory=LocatorStockWorldFixture.factory(assets,registry,pub,rate);
            var status=new WireServer.Status(2,0,"stock net wear",List.of(),Optional.empty(),true,"");
            var authority=java.security.KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic();
            var chat=new PreparedCohortService.ChatPolicy(List.of(authority),100,100);
            try(var host=new PluginHost(root.resolve("plugin-data"),Set.of("wear-probe"),log::add,Duration.ofSeconds(30),2,Duration.ofMinutes(1));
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
                    await(ready::get,drive);exact(nativeRows,log,0);
                    long before=tick.get();a.strip(LOG_A,0,1);
                    await(()->a.ack.get()>=1&&rows(log).size()>=2,drive);
                    exact(nativeRows,log,1);check(latestTick(log)>before,"not at next playing turn");
                    a.strip(LOG_A,0,2);await(()->a.ack.get()>=2,drive);
                    long quiet=tick.get();await(()->tick.get()>=quiet+2,drive);exact(nativeRows,log,1);
                    b.strip(LOG_B,0,1);await(()->b.ack.get()>=1,drive);
                    long terminalQuiet=tick.get();await(()->tick.get()>=terminalQuiet+2,drive);exact(nativeRows,log,1);
                    b.strip(LOG_OFF,1,2);await(()->b.ack.get()>=2&&rows(log).size()>=4,drive);exact(nativeRows,log,2);
                    stop.set(true);ar.join(1000);br.join(1000);
                }catch(Throwable f){System.err.println(log);f.printStackTrace();throw f;}
                finally{stop.set(true);var result=drive.get(30,TimeUnit.SECONDS);
                    check(result.exits().size()==2&&result.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"unhealthy cohort "+result.exits());}
                exact(nativeRows,log,2);check(host.listens("player_item_wear"),"observer retired");
            }
            for(var p:List.of(LOG_A,LOG_OFF))eq(state("stripped_oak_log"),cold(root,p));
            eq(state("oak_log"),cold(root,LOG_B));
            var ai=StockPlayerSlots.restore(saves.load(A.id()).orElseThrow().data());var bi=StockPlayerSlots.restore(saves.load(B.id()).orElseThrow().data());
            eq(axe("iron_axe",6),ai.menuSlot(36));eq(axe("stone_axe",max("stone_axe")-1),bi.menuSlot(36));eq(axe("diamond_axe",4),bi.menuSlot(45));
            System.out.println("2 native exact wear rows / 4 immutable priority callbacks on actual subsequent player turns; main and offhand, terminal/refused and repeated invalid strip silent; 3 cold terrain cells and 2 healthy cold inventories");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
