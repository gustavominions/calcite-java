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

/** Native level-change barrier through the real authenticated test cohort,
 * existing player XP owner, and trusted Java ServiceLoader lifecycle. */
public final class StockPlayerLevelNoticeTcpTest {
    private static final LoginPackets.Profile A=new LoginPackets.Profile(new UUID(179,1),"Alex",List.of()),
            B=new LoginPackets.Profile(new UUID(179,2),"Steve",List.of());
    private static final UUID SERVER=new UUID(179,3);
    private static void check(boolean v,String msg){if(!v)throw new AssertionError(msg);}
    private static void eq(Object a,Object b){check(Objects.equals(a,b),a+" != "+b);}
    private static String name(byte[] p)throws Exception{return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt());}
    private static Path plugin(Path tmp)throws Exception{
        Path src=tmp.resolve("LevelFixture.java"),classes=Files.createDirectory(tmp.resolve("classes"));
        Files.writeString(src,"""
                package fixture;
                import calcite.plugin.*;
                import java.nio.*;
                import java.util.*;
                public final class LevelFixture implements CalcitePlugin {
                    public void onLoad(PluginContext c) {
                        c.subscribe("player_level_change",PluginContext.Priority.NORMAL,x->receive(x,"normal"));
                        c.subscribe("player_level_change",PluginContext.Priority.OBSERVE,x->receive(x,"observe"));
                    }
                    private static void receive(PluginContext x,String route) {
                        var e=x.currentEvent();var f=e.fields();
                        if(e.cancellable()||e.cancelled()||e.scope()!=PluginEvent.Scope.REGION||
                                !e.mutableFields().isEmpty()||!f.keySet().equals(Set.of("player","old_level","new_level")))
                            throw new AssertionError("non-native read-only level receipt");
                        var raw=ByteBuffer.wrap(f.get("player")).order(ByteOrder.LITTLE_ENDIAN);
                        var id=new UUID(raw.getLong(),raw.getLong());
                        int old=ByteBuffer.wrap(f.get("old_level")).order(ByteOrder.LITTLE_ENDIAN).getInt();
                        int now=ByteBuffer.wrap(f.get("new_level")).order(ByteOrder.LITTLE_ENDIAN).getInt();
                        if(old==now||f.get("old_level").length!=4||f.get("new_level").length!=4||f.get("player").length!=16)
                            throw new AssertionError("bad player level receipt");
                        // Even a trusted listener can neither cancel nor alter the receipt.
                        try{x.setCancelled(true);throw new AssertionError("level receipt cancelled");}
                        catch(IllegalStateException expected){}
                        try{x.replaceField("new_level",new byte[]{0,0,0,0});throw new AssertionError("level receipt mutated");}
                        catch(IllegalStateException|IllegalArgumentException expected){}
                        f.get("new_level")[0]^=127;
                        if(ByteBuffer.wrap(x.currentEvent().fields().get("new_level")).order(ByteOrder.LITTLE_ENDIAN).getInt()!=now)
                            throw new AssertionError("borrowed mutable event");
                        x.log("level "+route+" "+id+" "+old+" "+now);
                    }
                }
                """);
        check(javax.tools.ToolProvider.getSystemJavaCompiler().run(null,null,null,"-classpath",System.getProperty("java.class.path"),
                "-d",classes.toString(),src.toString())==0,"trusted plugin compilation");
        var manifest=new Manifest();var a=manifest.getMainAttributes();a.put(Attributes.Name.MANIFEST_VERSION,"1.0");
        a.putValue("Calcite-Java-SPI","1");a.putValue("Calcite-Plugin-Id","levels-probe");a.putValue("Calcite-Plugin-Version","1.0.0");
        a.putValue("Calcite-Capabilities","events");a.putValue("Calcite-Requires","");
        Path jar=tmp.resolve("levels-probe.jar");
        try(var out=new JarOutputStream(Files.newOutputStream(jar),manifest)){
            out.putNextEntry(new JarEntry("fixture/LevelFixture.class"));Files.copy(classes.resolve("fixture/LevelFixture.class"),out);out.closeEntry();
            out.putNextEntry(new JarEntry("META-INF/services/calcite.plugin.CalcitePlugin"));out.write("fixture.LevelFixture\n".getBytes(StandardCharsets.UTF_8));out.closeEntry();
        }
        return jar;
    }
    private record Native(String phase,long handle,int old,int now){}
    private static List<Native> reference()throws Exception{
        var rows=new ArrayList<Native>();
        try(var in=Objects.requireNonNull(StockPlayerLevelNoticeTcpTest.class.getResourceAsStream("stock-player-levels-native.tsv"))){
            for(String line:new String(in.readAllBytes(),StandardCharsets.UTF_8).split("\n")){
                var words=line.split("\t");eq(words.length,4);
                rows.add(new Native(words[0],Long.parseLong(words[1]),Integer.parseInt(words[2]),Integer.parseInt(words[3])));
            }
        }
        eq(4,rows.size());return rows;
    }
    private static List<String> rows(Queue<String> log){
        return log.stream().filter(s->s.startsWith("plugin levels-probe: level ")).map(s->s.substring(s.indexOf("level ")+6)).toList();
    }
    private static void expect(Queue<String> log,List<Native> nativeRows,int end){
        var expected=new ArrayList<String>();
        for(var row:nativeRows.subList(0,end)){
            UUID id=row.handle==2?B.id():A.id();
            for(String route:List.of("normal","observe"))expected.add(route+" "+id+" "+row.old+" "+row.now);
        }
        eq(expected,rows(log));
    }
    private static PreparedCohortService.Player player(List<PreparedCohortService.Player> players,UUID id){
        return players.stream().filter(p->p.id().equals(id)).findFirst().orElse(null);
    }
    private static boolean ready(PreparedCohortService.Player p){return p!=null&&p.motion().loaded();}
    private static void level(PreparedCohortService.Player p,int expected){check(p!=null,"real player unavailable");eq(expected,p.level());}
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
    private static Thread drain(Socket socket,Peer peer){
        return Thread.startVirtualThread(()->{
            try{
                while(!socket.isClosed()){
                    var p=peer.client.next();if(p==null||name(p).equals("disconnect"))return;
                    if(name(p).equals("chunk_batch_finished"))peer.client.send(PlayWorldPackets.writeBatchAcknowledged(30));
                }
            }catch(Exception closed){/* caller validates the real saved session and server outcome */}
        });
    }
    private static void await(java.util.function.BooleanSupplier ready,Future<?> drive)throws Exception{
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);
        while(!ready.getAsBoolean()&&System.nanoTime()<end){if(drive.isDone()){drive.get();throw new AssertionError("ended before level receipt");}Thread.sleep(5);}
        check(ready.getAsBoolean(),"timed out awaiting real level barrier");
    }
    public static void main(String[] args)throws Exception{
        String configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(configured==null){StandaloneSkip.missing("stock play assets");return;}
        var nativeRows=reference();Path assets=Path.of(configured),tmp=Files.createTempDirectory("stock-level-notice");
        try{
            Path root=tmp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            var spawn=LevelDatFile.readCurrent(root).spawn().pos();
            var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            for(var p:List.of(A,B)){
                var stock=new PlayerInventory<Stack>();
                var saved=new CompoundTag(Map.of("Health",new FloatTag(20),"playerGameType",new IntTag(0),
                        "XpLevel",new IntTag(0),"XpTotal",new IntTag(0),"XpP",new FloatTag(0)));
                saves.save(p.id(),PlayerSaveFiles.withPose(StockPlayerSlots.write(saved,stock,0),"minecraft:overworld",
                        new SavedPlayerPosition.Position(spawn.x()+.5+(p.equals(B)?1:0),spawn.y(),spawn.z()+.5),
                        new SavedPlayerPosition.Rotation(0,0)));
            }
            var rate=new TickRate();var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
            var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
            var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
            var policy=new PreparedCohortService.Policy("level-notice",SERVER,32,true,rate,()->17L,3,2500,Duration.ofSeconds(8));
            var stop=new AtomicBoolean();var stage=new AtomicInteger();var firstEntity=new AtomicInteger(-1);
            var xp=new AtomicReference<PreparedCohortService.PluginExperiencePlayers>();
            var log=new ConcurrentLinkedQueue<String>();var jar=plugin(tmp);
            var pubs=new LiveBlockPublications();var factory=LocatorStockWorldFixture.factory(assets,registry,pubs,rate);
            var status=new WireServer.Status(3,0,"level notice fixture",List.of(),Optional.empty(),true,"");
            var authority=java.security.KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic();
            var chat=new PreparedCohortService.ChatPolicy(List.of(authority),100,100);
            try(var host=new PluginHost(root.resolve("plugin-data"),Set.of("levels-probe"),log::add,Duration.ofSeconds(30),2,Duration.ofMinutes(1));
                var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,3);
                var service=Executors.newSingleThreadExecutor()){
                host.loadTrusted(jar);
                var actions=new PreparedCohortService.AfterTick(){
                    public void worldOpened(PreparedCohortService.TicketedWorld world)throws IOException{
                        world.bindFunctionRunner(ignored->{});world.setGameRule("spawn_mobs",0);world.setGameRule("random_tick_speed",0);
                    }
                    public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players)throws IOException{
                        if(stop.get())return false;
                        var a=player(players,A.id());var b=player(players,B.id());
                        var owner=xp.get();
                        switch(stage.get()){
                            case 0->{if(ready(a)&&ready(b)){
                                expect(log,nativeRows,0);level(a,0);level(b,0);firstEntity.set(a.entity());
                                check(owner.hasExperienceOwner(A.id())&&owner.hasExperienceOwner(B.id()),"actual XP owners");
                                owner.experience(A.id(),7);owner.experience(A.id(),9);owner.experience(B.id(),7);
                                stage.set(1);
                            }}
                            case 1->{
                                level(a,2);level(b,1);expect(log,nativeRows,2);
                                owner.experience(A.id(),11);owner.experience(A.id(),-11);stage.set(2);
                            }
                            case 2->{
                                level(a,2);level(b,1);expect(log,nativeRows,2);
                                host.unload("levels-probe",false);owner.experience(B.id(),9);stage.set(3);
                            }
                            case 3->{
                                level(a,2);level(b,2);expect(log,nativeRows,2);
                                host.loadTrusted(jar);stage.set(4);
                            }
                            case 4->{
                                level(a,2);level(b,2);expect(log,nativeRows,2);
                                owner.experience(B.id(),11);stage.set(5);
                            }
                            case 5->{level(a,2);level(b,3);expect(log,nativeRows,3);stage.set(6);}
                            case 6->{if(a==null){level(b,3);expect(log,nativeRows,3);stage.set(7);}}
                            case 7->{if(ready(a)){
                                check(firstEntity.get()!=a.entity(),"reconnect reused original session");
                                level(a,2);level(b,3);expect(log,nativeRows,3);
                                check(owner.hasExperienceOwner(A.id()),"reconnected real XP owner");
                                owner.experience(A.id(),11);stage.set(8);
                            }}
                            case 8->{level(a,3);level(b,3);expect(log,nativeRows,4);stage.set(9);}
                            default->expect(log,nativeRows,4);
                        }
                        return true;
                    }
                };
                var callbacks=new PluginCohortCallbacks(host,actions);
                // Capture only the existing owner-bound XP service for this
                // fixture. The normal trusted callback receives its real
                // settled stock roster; no new plugin mutation API exists.
                var bridge=new PreparedCohortService.AfterTick(){
                    public void bindPluginPlayers(PreparedCohortService.PluginPlayers p){
                        if(!(p instanceof PreparedCohortService.PluginExperiencePlayers actual))throw new AssertionError("XP service unavailable");
                        xp.set(actual);
                    }
                    public void worldOpened(PreparedCohortService.TicketedWorld w)throws IOException{callbacks.worldOpened(w);}
                    public void beforeTick(long tick)throws IOException{callbacks.beforeTick(tick);}
                    public void stopped()throws IOException{callbacks.stopped();}
                    public boolean continuePlaying(long tick,List<PreparedCohortService.Player> p)throws IOException{return callbacks.continuePlaying(tick,p);}
                    public boolean continuePlaying(long tick,List<PreparedCohortService.Player> p,boolean pending)throws IOException{
                        return callbacks.continuePlaying(tick,p,pending);
                    }
                };
                var address=listener.boundAddress();
                var drive=service.submit(()->PreparedCohortService.runWithTicketedWorld(listener,root,registry,
                        (n,digest,ip)->List.of(A,B).stream().filter(p->p.name().equals(n)).findFirst(),policy,
                        (ack,placed)->new PreparedJoinPresentation.OwnerView(status,0,2,0,rate.snapshot(),recipes,effects,
                                new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                        bridge,factory,pubs,chat));
                try(var as=new Socket();var bs=new Socket();var reconnect=new Socket()){
                    var a=join(as,address,A);var ar=drain(as,a);var b=join(bs,address,B);var br=drain(bs,b);
                    await(()->stage.get()>=6,drive);
                    as.shutdownOutput();await(()->stage.get()>=7,drive);
                    var third=join(reconnect,address,A);var rr=drain(reconnect,third);
                    check(a.entity!=third.entity&&b.entity!=third.entity,"new player entity required");
                    await(()->stage.get()>=9,drive);stop.set(true);
                    ar.join(1000);br.join(1000);rr.join(1000);
                }finally{
                    stop.set(true);var result=drive.get(30,TimeUnit.SECONDS);
                    check(result.exits().size()==3&&result.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"unhealthy cohort "+result.exits());
                }
                expect(log,nativeRows,4);check(host.listens("player_level_change"),"listener unexpectedly retired");
            }
            for(var p:List.of(A,B)){
                var saved=saves.load(p.id()).orElseThrow().data();
                eq(new IntTag(3),saved.children().get("XpLevel"));eq(new IntTag(27),saved.children().get("XpTotal"));
            }
            System.out.println("4 exact native net level rows, 8 trusted priority deliveries across real XP owner barriers, fresh load/unheard/reload/net-zero and same-UUID reconnect, read-only fields, 3 authenticated test sessions and 2 cold actual XP saves");
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
