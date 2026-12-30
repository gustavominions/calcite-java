package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.game.MobEffects;
import calcite.game.MobEffects.Kind;
import calcite.game.PlayerInventory;
import calcite.plugin.*;
import calcite.runtime.*;
import calcite.test.StandaloneSkip;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks;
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

/** Real stock milk and its ordered removal notifications in an authenticated
 * test cohort, through the actual trusted ServiceLoader owner and barrier. */
public final class StockEffectRemovedNoticeTcpTest {
    private static final LoginPackets.Profile A=new LoginPackets.Profile(new UUID(70,1),"Alex",List.of()),
            B=new LoginPackets.Profile(new UUID(70,2),"Steve",List.of());
    private static final UUID SERVER=new UUID(70,3);
    private static final Stack MILK=new Stack(StockItemData.id("minecraft:milk_bucket"),1,List.of()),
            BUCKET=new Stack(StockItemData.id("minecraft:bucket"),1,List.of());
    private static final Stack GLASS=new Stack(StockItemData.id("minecraft:glass_bottle"),1,List.of());
    private static Stack potion(List<Kind> kinds){
        var effects=kinds.stream().map(k->new ScalarItemStacks.PotionEffect(k,new MobEffects.Details(-1,0))).toList();
        return new Stack(StockItemData.id("minecraft:potion"),1,List.of(new ScalarItemStacks.Change(
                ScalarItemStacks.Component.POTION_CONTENTS,new ScalarItemStacks.PotionValue("minecraft:water",effects))));
    }
    private static final List<Kind> ACTIVE=List.of(Kind.HASTE,Kind.FIRE_RESISTANCE,Kind.NIGHT_VISION);
    private static void check(boolean v,String msg){if(!v)throw new AssertionError(msg);}
    private static void eq(Object a,Object b){check(Objects.equals(a,b),a+" != "+b);}
    private static String name(byte[] p)throws Exception{return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt());}
    private static Path plugin(Path tmp)throws Exception{
        Path src=tmp.resolve("EffectFixture.java"),classes=Files.createDirectory(tmp.resolve("classes"));
        Files.writeString(src,"""
                package fixture;
                import calcite.plugin.*;
                import java.nio.*;
                import java.util.*;
                public final class EffectFixture implements CalcitePlugin {
                    public void onLoad(PluginContext c) {
                        c.subscribe("player_effect_removed",PluginContext.Priority.NORMAL,x->receive(x,"normal"));
                        c.subscribe("player_effect_removed",PluginContext.Priority.OBSERVE,x->receive(x,"observe"));
                    }
                    private static void receive(PluginContext x,String route) {
                        var e=x.currentEvent();var f=e.fields();
                        if(e.cancellable()||e.cancelled()||e.scope()!=PluginEvent.Scope.REGION||
                            !e.mutableFields().isEmpty()||!f.keySet().equals(Set.of("player","effect","active_again")))
                            throw new AssertionError("bad read-only effect receipt");
                        var raw=ByteBuffer.wrap(f.get("player")).order(ByteOrder.LITTLE_ENDIAN);
                        var id=new UUID(raw.getLong(),raw.getLong());
                        int effect=ByteBuffer.wrap(f.get("effect")).order(ByteOrder.LITTLE_ENDIAN).getInt();
                        int active=f.get("active_again")[0];
                        if(effect<0||active<0||active>1||f.get("active_again").length!=1||f.get("effect").length!=4||f.get("player").length!=16)
                            throw new AssertionError("bad effect receipt");
                        try{x.setCancelled(true);throw new AssertionError("effect receipt cancelled");}
                        catch(IllegalStateException expected){}
                        try{x.replaceField("active_again",new byte[]{1});throw new AssertionError("effect receipt changed");}
                        catch(IllegalStateException|IllegalArgumentException expected){}
                        x.log("effect "+route+" "+id+" "+effect+" "+active);
                    }
                }
                """);
        check(javax.tools.ToolProvider.getSystemJavaCompiler().run(null,null,null,"-classpath",System.getProperty("java.class.path"),
                "-d",classes.toString(),src.toString())==0,"fixture compilation");
        var manifest=new Manifest();var attrs=manifest.getMainAttributes();attrs.put(Attributes.Name.MANIFEST_VERSION,"1.0");
        attrs.putValue("Calcite-Plugin-Id","effect-probe");attrs.putValue("Calcite-Plugin-Version","1.0.0");
        attrs.putValue("Calcite-Java-SPI","1");attrs.putValue("Calcite-Capabilities","events");attrs.putValue("Calcite-Requires","");
        Path jar=tmp.resolve("effect-probe.jar");
        try(var out=new JarOutputStream(Files.newOutputStream(jar),manifest)){
            out.putNextEntry(new JarEntry("fixture/EffectFixture.class"));Files.copy(classes.resolve("fixture/EffectFixture.class"),out);out.closeEntry();
            out.putNextEntry(new JarEntry("META-INF/services/calcite.plugin.CalcitePlugin"));out.write("fixture.EffectFixture\n".getBytes(StandardCharsets.UTF_8));out.closeEntry();
        }
        return jar;
    }
    private static List<String> expected()throws Exception{
        var expected=new ArrayList<String>();
        try(var in=Objects.requireNonNull(StockEffectRemovedNoticeTcpTest.class.getResourceAsStream("/calcite/runtime/stock-effect-removals-native.tsv"))){
            for(String line:new String(in.readAllBytes(),StandardCharsets.UTF_8).split("\n")){
                var f=line.split("\t");
                if(!f[0].equals("milk"))continue;eq("1",f[1]);
                for(String route:List.of("normal","observe"))expected.add(route+" "+A.id()+" "+f[2]+" "+f[3]);
            }
        }
        eq(6,expected.size());return expected;
    }
    private static List<String> rows(Queue<String> log){
        return log.stream().filter(s->s.startsWith("plugin effect-probe: effect ")).map(s->s.substring(s.indexOf("effect ")+7)).toList();
    }
    private record Peer(SavedWorldTcpAdmissionTest.Client client,int entity){}
    private static Peer join(Socket socket,InetSocketAddress address,LoginPackets.Profile profile)throws Exception{
        socket.connect(address);socket.setSoTimeout(20000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
        c.configure(profile,address.getPort(),profile.id(),SERVER,false);
        check(Arrays.equals(ConfigurationPackets.finish(),c.read()),"finish");c.send(ConfigurationPackets.acceptedFinish());
        int entity=-1;
        for(int i=0;i<1024;i++){
            byte[] p=c.read();switch(name(p)){
                case "login"->entity=PlayJoinPackets.readLogin(p).entityId();
                case "player_position"->{SavedWorldTcpAdmissionTest.ack(c,PlayJoinBootstrap.readPosition(p));c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));}
                case "chunk_batch_finished"->{c.send(PlayWorldPackets.writeBatchAcknowledged(30));check(entity>=0,"missing login");return new Peer(c,entity);}
                default->{}
            }
        }
        throw new AssertionError("missing chunk batch");
    }
    private static Thread drain(Socket socket,Peer peer,int actor,Queue<byte[]> removals,Queue<Integer> additions){
        return Thread.startVirtualThread(()->{
            try{
                while(!socket.isClosed()){
                    var p=peer.client.next();if(p==null||name(p).equals("disconnect"))return;
                    if(name(p).equals("chunk_batch_finished"))peer.client.send(PlayWorldPackets.writeBatchAcknowledged(30));
                    if(name(p).equals("remove_mob_effect")&&PlayMobEffectPackets.readRemove(p).entity()==actor)removals.add(p);
                    if(name(p).equals("update_mob_effect")){
                        var update=PlayMobEffectPackets.readUpdate(p);
                        if(update.entity()==peer.entity)additions.add(update.effect());
                    }
                }
            }catch(Exception closed){/* authoritative saved owner checked by main */}
        });
    }
    private static void await(java.util.function.BooleanSupplier ready,Future<?> drive)throws Exception{
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);
        while(!ready.getAsBoolean()&&System.nanoTime()<end){if(drive.isDone()){drive.get();throw new AssertionError("ended before effect receipt");}Thread.sleep(5);}
        check(ready.getAsBoolean(),"timed out awaiting native milk barrier");
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(config==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(config),tmp=Files.createTempDirectory("stock-effect-notice");var expected=expected();
        try{
            Path root=tmp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            var spawn=LevelDatFile.readCurrent(root).spawn().pos();var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            for(var p:List.of(A,B)){
                var stock=new PlayerInventory<Stack>();
                stock.setMenuSlot(36,potion(p.equals(A)?ACTIVE:List.of(Kind.NIGHT_VISION)));
                if(p.equals(A))stock.setMenuSlot(37,MILK);
                var saved=new CompoundTag(Map.of("Health",new FloatTag(20),"playerGameType",new IntTag(0)));
                saves.save(p.id(),PlayerSaveFiles.withPose(StockPlayerSlots.write(saved,stock,0),"minecraft:overworld",
                        new SavedPlayerPosition.Position(spawn.x()+.5+(p.equals(B)?1:0),spawn.y(),spawn.z()+.5),
                        new SavedPlayerPosition.Rotation(0,0)));
            }
            var rate=new TickRate();var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
            var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
            var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
            var policy=new PreparedCohortService.Policy("effect-notice",SERVER,32,true,rate,()->17L,2,1500,Duration.ofSeconds(8));
            var stop=new AtomicBoolean();var ready=new AtomicBoolean();var log=new ConcurrentLinkedQueue<String>();
            var actorWire=new ConcurrentLinkedQueue<byte[]>();var otherWire=new ConcurrentLinkedQueue<byte[]>();
            var actorAdds=new ConcurrentLinkedQueue<Integer>();var otherAdds=new ConcurrentLinkedQueue<Integer>();
            var actions=new PreparedCohortService.AfterTick(){
                public void worldOpened(PreparedCohortService.TicketedWorld world)throws IOException{
                    world.bindFunctionRunner(ignored->{});world.setGameRule("spawn_mobs",0);world.setGameRule("random_tick_speed",0);
                }
                public boolean continuePlaying(long tick,List<PreparedCohortService.Player> p){
                    if(p.size()==2&&p.stream().allMatch(x->x.motion().loaded()))ready.set(true);
                    return !stop.get();
                }
            };
            var pubs=new LiveBlockPublications();var factory=LocatorStockWorldFixture.factory(assets,registry,pubs,rate);
            var status=new WireServer.Status(2,0,"effect notice fixture",List.of(),Optional.empty(),true,"");
            var authority=java.security.KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic();
            var chat=new PreparedCohortService.ChatPolicy(List.of(authority),100,100);
            try(var host=new PluginHost(root.resolve("plugin-data"),Set.of("effect-probe"),log::add,Duration.ofSeconds(30),2,Duration.ofMinutes(1));
                var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2);
                var service=Executors.newSingleThreadExecutor()){
                host.loadTrusted(plugin(tmp));var callbacks=new PluginCohortCallbacks(host,actions);
                var address=listener.boundAddress();
                var drive=service.submit(()->PreparedCohortService.runWithTicketedWorld(listener,root,registry,
                        (n,digest,ip)->List.of(A,B).stream().filter(p->p.name().equals(n)).findFirst(),policy,
                        (ack,placed)->new PreparedJoinPresentation.OwnerView(status,0,2,0,rate.snapshot(),recipes,effects,
                                new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                        callbacks,factory,pubs,chat));
                try(var as=new Socket();var bs=new Socket()){
                    var a=join(as,address,A);var ar=drain(as,a,a.entity,actorWire,actorAdds);
                    var b=join(bs,address,B);var br=drain(bs,b,a.entity,otherWire,otherAdds);
                    await(ready::get,drive);eq(List.of(),rows(log));
                    // The existing admission fence refuses saved active
                    // effects; gain them by actual stock potion consumption
                    // after both authenticated players are already in Play.
                    a.client.send(PlayItemUsePackets.write(new PlayItemUsePackets.Use(0,1,0,0)));
                    b.client.send(PlayItemUsePackets.write(new PlayItemUsePackets.Use(0,1,0,0)));
                    await(()->actorAdds.containsAll(ACTIVE.stream().map(Kind::id).toList())&&otherAdds.contains(Kind.NIGHT_VISION.id()),drive);
                    eq(List.of(),rows(log));
                    a.client.send(PlayHeldInputPackets.write(new PlayHeldInputPackets.Carried((short)1)));
                    a.client.send(PlayItemUsePackets.write(new PlayItemUsePackets.Use(0,2,0,0)));
                    await(()->rows(log).size()>=6&&actorWire.size()>=3,drive);
                    eq(expected,rows(log));eq(3,actorWire.size());
                    var wires=actorWire.iterator();for(var kind:ACTIVE)
                        check(Arrays.equals(PlayMobEffectPackets.write(new PlayMobEffectPackets.Remove(a.entity,kind.id())),wires.next()),"native removal packet");
                    // Existing peer projection remains independent; its own
                    // NIGHT_VISION is not removed by the other player's milk.
                    stop.set(true);ar.join(1000);br.join(1000);
                }finally{
                    stop.set(true);var result=drive.get(30,TimeUnit.SECONDS);
                    check(result.exits().size()==2&&result.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"unhealthy cohort "+result.exits());
                }
                eq(expected,rows(log));check(host.listens("player_effect_removed"),"listener unexpectedly retired");
            }
            var a=saves.load(A.id()).orElseThrow().data();var b=saves.load(B.id()).orElseThrow().data();
            eq(GLASS,StockPlayerSlots.restore(a).menuSlot(36));eq(BUCKET,StockPlayerSlots.restore(a).menuSlot(37));eq(null,a.children().get("active_effects"));
            eq(GLASS,StockPlayerSlots.restore(b).menuSlot(36));eq(new ListTag(10,List.of(new MobEffects.Active(Kind.NIGHT_VISION,-1,0).saved())),b.children().get("active_effects"));
            System.out.println("3 exact native milk removals at real trusted barrier, 6 ordered read-only priority deliveries, 3 exact remove wire packets, independent peer + cold actual saved inventories and effects");
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
