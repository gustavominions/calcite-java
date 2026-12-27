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

public final class StockDirectUseTcpTest {
    private static final LoginPackets.Profile A=new LoginPackets.Profile(new UUID(1782,1),"Alex",List.of()),
            B=new LoginPackets.Profile(new UUID(1782,2),"Steve",List.of());
    private static final UUID SERVER=new UUID(1782,3);
    private static final String APPLE="minecraft:apple", CARROT="minecraft:carrot";
    private static final Stack MAIN=new Stack(StockItemData.id(APPLE),3,List.of()), OFF=new Stack(StockItemData.id(CARROT),2,List.of());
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
                    private int uses;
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
                            boolean first=uses++==0;
                            if(first)x.setCancelled(true);
                            if(hand==1)x.replaceField("handled",new byte[]{1});
                            x.replaceField("cooldown_ticks",ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
                                    .putInt(first||hand==1?72000:2).array());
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
    private static void repair(Peer a,boolean handled)throws Exception{
        boolean cooled=false,flags=false;
        for(int i=0;i<1024;i++){
            byte[] p=a.client.read();String name=name(p);
            if(name.equals("cooldown")){check(handled&&!cooled&&!flags,"unexpected predicted cooldown charge");exactCooldown(p,CARROT,72000);cooled=true;}
            if(Arrays.equals(p,handFlags(a.entity,0))){check(!handled||cooled,"handled charge must precede caller repair");flags=true;}
            if(name.equals("container_set_content")&&flags){
                var menu=PlayContainerPackets.readContent(p,ScalarItemStacks.builtin().stockMapCodec());
                eq(menu.container(),0);eq(menu.slots().get(36),MAIN);eq(menu.slots().get(45),OFF);
                check(cooled==handled,"handled only starts cooldown");return;
            }
        }
        throw new AssertionError("missing native use repair");
    }
    private static void consumed(Peer a)throws Exception{
        int order=0;
        for(int i=0;i<1024;i++){
            byte[] p=a.client.read();String name=name(p);
            if(name.equals("cooldown")) {
                check(order==0||order==2,"native cooldown ordering");
                exactCooldown(p,APPLE,order==0?2:0);order++;
            } else if(Arrays.equals(p,handFlags(a.entity,1))) {eq(order,1);order=2;}
            else if(Arrays.equals(p,handFlags(a.entity,0))){eq(order,3);order=4;return;}
        }
        throw new AssertionError("missing ordinary cooldown and use completion");
    }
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
                if(p.equals(A)){stock.setMenuSlot(36,MAIN);stock.setMenuSlot(45,OFF);}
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
                    request(a,0,1);repair(a,false); // cancel even though plugin requests valid cooldown
                    request(a,1,2);repair(a,true); // handled offhand application, no normal consume
                    request(a,1,3); // already cooling: no callback or second charge
                    request(a,0,4);consumed(a); // distinct group, expires before food completion
                    var flags=new ArrayList<Integer>();
                    stop.set(true);drain(a,a.entity,flags);drain(b,a.entity,flags);
                    eq(flags,List.of(1,0)); // genuine start/stop only, never caller's two repair flags
                }finally{stop.set(true);var result=drive.get(30,TimeUnit.SECONDS);
                    check(result.exits().size()==2&&result.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"unhealthy cohort "+result.exits());}
            }
            byte[] uuid=java.nio.ByteBuffer.allocate(16).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                    .putLong(A.id().getMostSignificantBits()).putLong(A.id().getLeastSignificantBits()).array();
            String actor=HexFormat.of().formatHex(uuid),main=HexFormat.of().formatHex(NbtCodec.writeNetwork(StockItemData.toSavedPlay(MAIN))),
                    off=HexFormat.of().formatHex(NbtCodec.writeNetwork(StockItemData.toSavedPlay(OFF)));
            var actual=log.stream().filter(x->x.contains("use 0")||x.contains("use 1")).map(x->x.substring(x.indexOf("use "))).toList();
            eq(actual,List.of("use 0 0 "+actor+" "+main,"use 1 0 "+actor+" "+off,"use 0 0 "+actor+" "+main));
            eq(log.stream().filter(x->x.contains("finished consumption")).count(),1L);
            var saved=saves.load(A.id()).orElseThrow().data();var slots=StockPlayerSlots.restore(saved);
            eq(slots.menuSlot(36),new Stack(MAIN.item(),2,List.of()));eq(slots.menuSlot(45),OFF);eq(saved.children().get("foodLevel"),new IntTag(12));
            var other=StockPlayerSlots.restore(saves.load(B.id()).orElseThrow().data());eq(other.menuSlot(36),null);eq(other.menuSlot(45),null);
            System.out.println("stock direct item use TCP: trusted local actual ServiceLoader plugin, 3 exact event identities + NBT, cancel/handled/duplicate-cooling suppressed, native 2/72000/0 cooldown and caller flags, peer only start+stop, 2 saved players cold exact");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
