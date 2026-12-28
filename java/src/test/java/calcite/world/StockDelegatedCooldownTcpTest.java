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
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.jar.*;

public final class StockDelegatedCooldownTcpTest {
    private static final LoginPackets.Profile A=new LoginPackets.Profile(new UUID(1782,1),"Alex",List.of()),
            B=new LoginPackets.Profile(new UUID(1782,2),"Steve",List.of());
    private static final UUID SERVER=new UUID(1782,3);
    private static final String APPLE="minecraft:apple", SNOW="minecraft:snowball", FEATHER="minecraft:feather", STICK="minecraft:stick";
    private static final Stack MAIN=cooled(APPLE,3), PROJECTILE=cooled(SNOW,3), PLAIN=new Stack(StockItemData.id(FEATHER),1,List.of()), OFF=new Stack(StockItemData.id(STICK),1,List.of());
    private static Stack cooled(String key,int n){return new Stack(StockItemData.id(key),n,List.of(
            new ScalarItemStacks.Change(ScalarItemStacks.Component.USE_COOLDOWN,new StockItemUseData.Cooldown(1F,null))));}
    private static void check(boolean v,String msg){if(!v)throw new AssertionError(msg);}
    private static void eq(Object a,Object b){check(Objects.equals(a,b),a+" != "+b);}
    private static String name(byte[] p)throws Exception{return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt());}

    private static Path plugin(Path temp)throws Exception {
        Path source=temp.resolve("UseFixture.java"),classes=Files.createDirectory(temp.resolve("classes"));
        Files.writeString(source,"""
                package fixture;
                import calcite.plugin.*;
                import java.nio.*;
                import java.util.*;
                public final class UseFixture implements CalcitePlugin {
                    private static String utf(ByteBuffer in){
                        byte[] value=new byte[Short.toUnsignedInt(in.getShort())];in.get(value);
                        return new String(value,java.nio.charset.StandardCharsets.UTF_8);
                    }
                    public void onLoad(PluginContext c) {
                        c.subscribe("player_use_item",PluginContext.Priority.NORMAL, x->{
                            var e=x.currentEvent();var f=e.fields();
                            if(!e.cancellable()||e.scope()!=PluginEvent.Scope.REGION||e.cancelled()||
                               !e.mutableFields().equals(Set.of("handled","cooldown_ticks"))||
                               !f.keySet().equals(Set.of("player","hand","item","sneaking","handled","cooldown_ticks")))
                                throw new AssertionError("bad direct event projection");
                            int hand=ByteBuffer.wrap(f.get("hand")).order(ByteOrder.LITTLE_ENDIAN).getInt();
                            int shift=f.get("sneaking")[0];
                            x.log("use "+hand+" "+shift+" "+HexFormat.of().formatHex(f.get("player"))+" "+HexFormat.of().formatHex(f.get("item")));
                            // SPI's guest classloader deliberately cannot reach engine codecs.
                            // The fixture reads only the known native NBT prefix for its own items.
                            var item=ByteBuffer.wrap(f.get("item"));
                            if(item.get()!=10)throw new AssertionError("root");
                            int type=item.get();
                            if(type==10){
                                if(!utf(item).equals("components")||item.get()!=10||!utf(item).equals("minecraft:use_cooldown")
                                        ||item.get()!=5||!utf(item).equals("seconds")||item.getFloat()!=1F
                                        ||item.get()!=0||item.get()!=0)throw new AssertionError("cooldown");
                                type=item.get();
                            }
                            if(type!=3||!utf(item).equals("count"))throw new AssertionError("count");
                            int count=item.getInt();
                            if(item.get()!=8||!utf(item).equals("id"))throw new AssertionError("id");
                            String id=utf(item);
                            int ticks=switch(id){
                                case "minecraft:feather" -> 30;
                                case "minecraft:snowball" -> count==3?5:0;
                                case "minecraft:apple" -> count==3?2:0;
                                case "minecraft:stick" -> 6;
                                default -> throw new AssertionError(id);
                            };
                            x.replaceField("cooldown_ticks",ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(ticks).array());
                        });
                        c.subscribe("item_consumed",PluginContext.Priority.NORMAL,x->x.log("finished consumption"));
                    }
                }
                """);
        check(javax.tools.ToolProvider.getSystemJavaCompiler().run(null,null,null,"-classpath",System.getProperty("java.class.path"),
                "-d",classes.toString(),source.toString())==0,"fixture compilation");
        var manifest=new Manifest();var attr=manifest.getMainAttributes();
        attr.put(Attributes.Name.MANIFEST_VERSION,"1.0");
        attr.putValue("Calcite-Java-SPI","1");attr.putValue("Calcite-Plugin-Id","direct-use");attr.putValue("Calcite-Plugin-Version","1.0.0");
        attr.putValue("Calcite-Capabilities","events");attr.putValue("Calcite-Requires","");
        Path jar=temp.resolve("direct-use.jar");
        try(var out=new JarOutputStream(Files.newOutputStream(jar),manifest)){
            out.putNextEntry(new JarEntry("fixture/UseFixture.class"));Files.copy(classes.resolve("fixture/UseFixture.class"),out);out.closeEntry();
            out.putNextEntry(new JarEntry("META-INF/services/calcite.plugin.CalcitePlugin"));
            out.write("fixture.UseFixture\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));out.closeEntry();
        }
        return jar;
    }

    private record Peer(SavedWorldTcpAdmissionTest.Client client,int entity){}
    private static Peer join(Socket socket,InetSocketAddress address,LoginPackets.Profile profile)throws Exception{
        socket.connect(address);socket.setSoTimeout(15000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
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

    private static byte[] handFlags(int entity,int flags)throws Exception{
        return new PacketWriter().varInt(PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,"set_entity_data"))
                .varInt(entity).u8(8).varInt(0).u8(flags).u8(255).toByteArray();
    }
    private static void exactCooldown(byte[] packet,String group,int ticks)throws Exception{
        eq(PlayItemUsePackets.readCooldown(packet),new PlayItemUsePackets.Cooldown(group,ticks));
        byte[] expected=new PacketWriter().varInt(PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,"cooldown"))
                .string(group,32767).varInt(ticks).toByteArray();
        check(Arrays.equals(packet,expected),"native cooldown body");
    }
    private static void request(Peer a,int hand,int seq)throws Exception{a.client.send(PlayItemUsePackets.write(new PlayItemUsePackets.Use(hand,seq,0,0)));}
    private record Charge(String group,int ticks){}
    private static final int SNOW_TYPE=StatisticRegistry.VANILLA_26_4_1.entityTypeId(SNOW);
    private static final class Trace{
        final ArrayList<Charge> charges=new ArrayList<>();final Set<Integer> projectiles=new HashSet<>();
        boolean started,finished;
        void accept(Peer a,byte[] p)throws Exception{
            String kind=name(p);
            if(kind.equals("cooldown")){
                var cd=PlayItemUsePackets.readCooldown(p);exactCooldown(p,cd.group(),cd.ticks());
                charges.add(new Charge(cd.group(),cd.ticks()));
            }else if(kind.equals("add_entity")){
                var r=new PacketReader(p);r.varInt();int entity=r.varInt();r.uuid();if(r.varInt()==SNOW_TYPE)projectiles.add(entity);
            }else if(Arrays.equals(p,handFlags(a.entity,1)))started=true;
            else if(started&&Arrays.equals(p,handFlags(a.entity,0)))finished=true;

        }
        void until(Peer a,java.util.function.BooleanSupplier done)throws Exception{
            for(int i=0;i<4096&&!done.getAsBoolean();i++)accept(a,a.client.read());
            check(done.getAsBoolean(),"missing delegated owner result "+charges);
        }
    }
    private static void select(Peer a,int n)throws Exception{a.client.send(PlayHeldInputPackets.write(new PlayHeldInputPackets.Carried((short)n)));}
    private static void drain(Peer peer,int actor,List<Integer> flags)throws Exception{
        for(int i=0;i<2048;i++){
            byte[] p=peer.client.next();if(p==null||name(p).equals("disconnect"))return;
            if(peer.entity!=actor){
                check(!name(p).equals("cooldown"),"actor cooldown leaked to peer");
                for(int n=0;n<2;n++)if(Arrays.equals(p,handFlags(actor,n)))flags.add(n);
            }
        }
        throw new AssertionError("drain bound");
    }
    public static void main(String[] args)throws Exception{
        String configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(configured==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(configured),temp=Files.createTempDirectory("stock-direct-use-tcp");
        try{
            Path root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            var spawn=LevelDatFile.readCurrent(root).spawn().pos();
            var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            for(var p:List.of(A,B)){
                var stock=new PlayerInventory<Stack>();
                if(p.equals(A)){stock.setMenuSlot(36,PLAIN);stock.setMenuSlot(37,PROJECTILE);stock.setMenuSlot(38,MAIN);stock.setMenuSlot(45,OFF);}
                var prior=new CompoundTag(Map.of("foodLevel",new IntTag(8),"foodSaturationLevel",new FloatTag(0),
                        "Health",new FloatTag(20),"playerGameType",new IntTag(0)));
                saves.save(p.id(),PlayerSaveFiles.withPose(StockPlayerSlots.write(prior,stock,0),"minecraft:overworld",
                        new SavedPlayerPosition.Position(spawn.x()+.5+(p.equals(B)?1:0),spawn.y(),spawn.z()+.5),
                        new SavedPlayerPosition.Rotation(0,0)));
            }
            var rate=new TickRate();var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
            var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
            var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
            var policy=new PreparedCohortService.Policy("direct-use",SERVER,32,true,rate,()->17L,2,2000,Duration.ofSeconds(8));
            var stop=new AtomicBoolean();var ready=new AtomicBoolean();var log=new ConcurrentLinkedQueue<String>();
            var observer=new PreparedCohortService.AfterTick(){
                public void worldOpened(PreparedCohortService.TicketedWorld owner)throws IOException{
                    owner.bindFunctionRunner(ignored->{});owner.setGameRule("spawn_mobs",0);owner.setGameRule("random_tick_speed",0);
                }
                public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players){
                    if(players.size()==2&&players.stream().allMatch(p->p.motion().loaded()))ready.set(true);
                    return !stop.get();
                }
            };
            var pub=new LiveBlockPublications();var factory=LocatorStockWorldFixture.factory(assets,registry,pub,rate);
            var status=new WireServer.Status(2,0,"direct item-use fixture",List.of(),Optional.empty(),true,"");
            var authority=java.security.KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic();
            var chat=new PreparedCohortService.ChatPolicy(List.of(authority),100,100);
            try(var host=new PluginHost(root.resolve("plugin-data"),Set.of("direct-use"),log::add,Duration.ofSeconds(30),2,Duration.ofMinutes(1));
                var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2);
                var service=Executors.newSingleThreadExecutor()){
                host.loadTrusted(plugin(temp));var callbacks=new PluginCohortCallbacks(host,observer);
                var address=listener.boundAddress();
                var drive=service.submit(()->PreparedCohortService.runWithTicketedWorld(listener,root,registry,
                        (n,digest,ip)->List.of(A,B).stream().filter(p->p.name().equals(n)).findFirst(),policy,
                        (ack,placed)->new PreparedJoinPresentation.OwnerView(status,0,2,0,rate.snapshot(),recipes,effects,
                                new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                        callbacks,factory,pub,chat));
                try(var as=new Socket();var bs=new Socket()){
                    var a=join(as,address,A);var b=join(bs,address,B);SavedWorldTcpAdmissionTest.until(ready::get);
                    var trace=new Trace();
                    request(a,0,1);trace.until(a,()->trace.charges.size()>=1);request(a,0,2);
                    trace.until(a,()->trace.charges.size()>=2);
                    eq(trace.charges,List.of(new Charge(FEATHER,30),new Charge(FEATHER,0)));
                    select(a,1);request(a,0,3);
                    trace.until(a,()->trace.charges.size()>=4&&trace.projectiles.size()>=1);
                    eq(trace.charges.subList(2,4),List.of(new Charge(SNOW,5),new Charge(SNOW,0)));
                    request(a,0,4);
                    trace.until(a,()->trace.charges.size()>=6&&trace.projectiles.size()>=2);
                    eq(trace.charges.subList(4,6),List.of(new Charge(SNOW,20),new Charge(SNOW,0)));
                    select(a,2);request(a,0,5);
                    trace.until(a,()->trace.started&&trace.charges.size()>=7);
                    request(a,1,6); // inert offhand request during the real apple use
                    trace.until(a,()->trace.finished&&trace.charges.size()>=10);
                    eq(trace.charges.subList(6,10).stream().filter(c->c.group().equals(APPLE)).toList(),List.of(new Charge(APPLE,2),new Charge(APPLE,0)));
                    eq(trace.charges.subList(6,10).stream().filter(c->c.group().equals(STICK)).toList(),List.of(new Charge(STICK,6),new Charge(STICK,0)));
                    check(trace.charges.size()==10,"first consumption incorrectly restarted own cooldown "+trace.charges);
                    trace.started=false;trace.finished=false;request(a,0,7);
                    trace.until(a,()->trace.finished&&trace.charges.size()>=12);
                    eq(trace.charges.subList(10,12),List.of(new Charge(APPLE,20),new Charge(APPLE,0)));
                    stop.set(true);var flags=new ArrayList<Integer>();drain(a,a.entity,flags);drain(b,a.entity,flags);
                    eq(flags,List.of(1,0,1,0)); // two genuine timed uses, no extra repair or paired cooldown
                }catch(Exception|AssertionError fail){System.err.println("delegated log "+log);stop.set(true);try{fail.addSuppressed(new IllegalStateException("exit "+drive.get(30,TimeUnit.SECONDS).exits()));}catch(Exception x){fail.addSuppressed(x);}throw fail;}
                finally{stop.set(true);var result=drive.get(30,TimeUnit.SECONDS);
                    check(result.exits().size()==2&&result.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"unhealthy cohort "+result.exits());}
            }
            eq(log.stream().filter(x->x.contains("use 0")||x.contains("use 1")).count(),6L);
            eq(log.stream().filter(x->x.contains("finished consumption")).count(),2L);
            var saved=saves.load(A.id()).orElseThrow().data();var slots=StockPlayerSlots.restore(saved);
            eq(slots.menuSlot(36),PLAIN);eq(slots.menuSlot(37),cooled(SNOW,1));eq(slots.menuSlot(38),cooled(APPLE,1));eq(slots.menuSlot(45),OFF);eq(saved.children().get("foodLevel"),new IntTag(16));
            System.out.println("ok: actual trusted ServiceLoader direct no-op + two physical snowballs + two timed food uses; plugin cooldown only, ordinary own cooldown when uncharged, offhand keeps original use charge, six events, cold item-component stock exact");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
