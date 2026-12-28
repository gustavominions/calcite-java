package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.runtime.*;
import calcite.plugin.*;
import java.util.jar.*;
import calcite.test.StandaloneSkip;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.net.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Two actual stock listeners are rebuilt on its same encrypted transport and ticket graph. */
public final class StockRegistryRefreshTcpTest{
    static final UUID SERVER=new UUID(1743,1);
    static final LoginPackets.Profile A=new LoginPackets.Profile(new UUID(1743,2),"Alex",List.of());
    static final LoginPackets.Profile B=new LoginPackets.Profile(new UUID(1743,3),"Steve",List.of());
    static final LoginPackets.Profile C=new LoginPackets.Profile(new UUID(1743,4),"Sam",List.of());
    static final String DIM="minecraft:overworld";
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static String name(byte[] p)throws Exception{return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt());}
    static void seed(Path world)throws Exception{
        var dir=Files.createDirectories(world.resolve("dimensions/minecraft/overworld/region"));
        for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++){
            var at=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(at,-4);
            var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));f.put("block_entities",new ListTag(0,List.of()));
            try(var file=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),false)){doc.withTag(new CompoundTag(f)).writeTo(file,AnvilCompression.DEFLATE,1);}
        }
        var stone=new CompoundTag(Map.of("Slot",new ByteTag((byte)2),"id",new StringTag("minecraft:stone"),"count",new IntTag(5)));
        new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC()).save(A.id(),PlayerSaveFiles.withPose(new CompoundTag(
                Map.of("SelectedItemSlot",new IntTag(2),"Inventory",new ListTag(10,List.of(stone)),"playerGameType",new IntTag(1))),
                DIM,new SavedPlayerPosition.Position(1.5,64,1.5),new SavedPlayerPosition.Rotation(30,12)));
        for(var peer:List.of(B,C))new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC()).save(peer.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("playerGameType",new IntTag(1))),
                DIM,new SavedPlayerPosition.Position(8.5,64,1.5),new SavedPlayerPosition.Rotation(0,0)));
    }
    static final class Frame{
        Map<ChunkPos,String> chunks=new HashMap<>();
        byte[] inventory,board,commands; int entity,warp,slot,permission; List<UUID> roster; boolean fresh;
        void accept(byte[] p,SavedWorldTcpAdmissionTest.Client c)throws Exception{
            switch(name(p)){
                case "entity_event"->{var event=PlayJoinBootstrap.readEntityEvent(p);if(event.entityId()==entity)permission=event.event()-24;}
                case "player_info_update"->{if(roster==null)roster=PlayPlayerListPacket.readUpdate(p).entries().stream().map(PlayPlayerListPacket.Entry::id).toList();}
                case "login"->entity=PlayJoinPackets.readLogin(p).entityId();
                case "player_position"->{var pos=PlayJoinBootstrap.readPosition(p);warp=pos.teleportId();SavedWorldTcpAdmissionTest.ack(c,pos);
                    c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));}
                case "container_set_content"->inventory=p;
                case "set_objective"->board=p;
                case "commands"->commands=p;
                case "server_data"->fresh=true;
                case "set_held_slot"->slot=PlayJoinPackets.readHeldSlot(p);
                case "level_chunk_with_light"->{var at=ChunkPacket.decode(p).position();
                    check(chunks.put(at,HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(p)))==null,"duplicate chunk "+at);}
                case "chunk_batch_finished"->c.send(PlayWorldPackets.writeBatchAcknowledged(64));
                default->{}
            }
        }
    }
    static byte[] board(String name)throws Exception{return new PlayScoreboardPackets.SetObjective(name,new PlayScoreboardPackets.Add(
            new PlayScoreboardPackets.ObjectiveView(new StringTag(name),PlayScoreboardPackets.Render.INTEGER,Optional.empty()))).encode();}
    static SavedWorldTcpAdmissionTest.Client join(Socket socket,PreparedCohortListener listener,LoginPackets.Profile who)throws Exception{
        socket.connect(listener.boundAddress());socket.setSoTimeout(12000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
        c.configure(who,listener.boundAddress().getPort(),who.id(),SERVER,false);
        check(Arrays.equals(c.read(),ConfigurationPackets.finish()),"initial finish");c.send(ConfigurationPackets.acceptedFinish());return c;
    }
    static Frame readView(SavedWorldTcpAdmissionTest.Client c)throws Exception{
        var frame=new Frame();while(frame.chunks.size()<49)frame.accept(c.read(),c);return frame;
    }
    static void start(SavedWorldTcpAdmissionTest.Client c,Frame frame)throws Exception{
        for(;;){byte[] p=c.read();if(name(p).equals("start_configuration"))return;frame.accept(p,c);}
    }
    static void configureAgain(SavedWorldTcpAdmissionTest.Client c)throws Exception{configureAgain(c,false);}
    static byte[] extendedVarInt(byte[] body){
        check(body.length==1&&body[0]>=0,"fixture must be an empty single-byte packet");
        return new byte[]{(byte)(body[0]|128),0};
    }
    static void configureAgain(SavedWorldTcpAdmissionTest.Client c,boolean extended)throws Exception{
        c.send(extended?extendedVarInt(RegistryReconfiguration.ackPacket()):RegistryReconfiguration.ackPacket());var offered=ConfigurationPackets.readKnownPacks(PacketRegistry.Direction.CLIENTBOUND,c.read());
        c.send(ConfigurationPackets.writeKnownPacks(PacketRegistry.Direction.SERVERBOUND,offered));
        for(String id:PinnedVanillaRegistrySnapshot.REGISTRY_ORDER)eq(ConfigurationPackets.readRegistry(c.read()).id(),id);
        check(!ConfigurationPackets.readTags(c.read()).isEmpty(),"stock tags");check(Arrays.equals(c.read(),ConfigurationPackets.finish()),"finish");
    }
    static void verify(Frame initial,Frame resumed,int permission,Set<UUID> roster,byte[] currentBoard)throws Exception{
        eq(resumed.entity,initial.entity);eq(resumed.warp,initial.warp+1);eq(resumed.slot,initial.slot);eq(resumed.chunks,initial.chunks);
        eq(resumed.permission,permission);eq(Set.copyOf(resumed.roster),roster);
        check(resumed.roster.size()==roster.size(),"unique roster");check(Arrays.equals(resumed.commands,CommandTreePacket.write(calcite.command.StockCommandTree.player(permission))),"current permission tree");
        check(!resumed.fresh&&Arrays.equals(resumed.inventory,initial.inventory)&&Arrays.equals(resumed.board,currentBoard),"current board and inventory");
    }
    static Path pluginJar(Path dir)throws Exception{return pluginJar(dir,false);}
    static Path pluginJar(Path dir,boolean dependency)throws Exception{
        Path source=dir.resolve("ReloadFixture.java"),classes=Files.createDirectories(dir.resolve("classes"));
        Files.writeString(source,"""
                import calcite.plugin.*;
                import java.nio.charset.StandardCharsets;
                public class ReloadFixture implements CalcitePlugin{
                    int generation;
                    private final PluginDataKey saved=PluginDataKey.global(PluginDataKey.Lifetime.SAVED,"generation");
                    public void onLoad(PluginContext c){
                        generation=c.read(saved).map(b->Integer.parseInt(new String(b,StandardCharsets.UTF_8))).orElse(0)+1;
                        c.write(saved,Integer.toString(generation).getBytes(StandardCharsets.UTF_8));
                        c.registerPermission("fixture.probe",generation==4?0:4);
                        c.subscribe("fixture_probe",PluginContext.Priority.NORMAL,ctx->ctx.log("probe "+generation));
                        c.log("load "+generation);
                    }
                    public void onUnload(PluginContext c){c.log("unload "+generation);}
                }
                """);
        var compiler=javax.tools.ToolProvider.getSystemJavaCompiler();
        eq(compiler.run(null,null,null,"-source","21","-target","21","-cp",System.getProperty("java.class.path"),"-d",classes.toString(),source.toString()),0);
        var manifest=new Manifest();var attrs=manifest.getMainAttributes();attrs.putValue("Manifest-Version","1.0");
        attrs.putValue("Calcite-Java-SPI","1");attrs.putValue("Calcite-Plugin-Id","fixture");attrs.putValue("Calcite-Plugin-Version","1.0.0");attrs.putValue("Calcite-Capabilities","events,persistence");
        if(dependency)attrs.putValue("Calcite-Requires","anchor");
        var jar=dir.resolve("fixture.jar");
        try(var out=new JarOutputStream(Files.newOutputStream(jar),manifest)){
            out.putNextEntry(new JarEntry("ReloadFixture.class"));out.write(Files.readAllBytes(classes.resolve("ReloadFixture.class")));out.closeEntry();
            out.putNextEntry(new JarEntry("META-INF/services/calcite.plugin.CalcitePlugin"));out.write("ReloadFixture\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));out.closeEntry();
        }return jar;
    }
    static Path companionJar(Path dir,String id)throws Exception{
        Path source=dir.resolve("Companion.java"),classes=Files.createDirectories(dir.resolve("companions"));
        Files.writeString(source,"""
                import calcite.plugin.*;
                public class Companion implements CalcitePlugin {
                    int turns; String id;
                    public void onLoad(PluginContext c){
                        id=c.pluginId(); c.registerPermission(id+".probe",0);
                        c.subscribe("fixture_probe",PluginContext.Priority.NORMAL,ctx->ctx.log("companion probe "+id+" "+turns));
                        c.schedule(1,1,ctx->turns++); c.log("companion load "+id);
                    }
                    public void onUnload(PluginContext c){c.log("companion unload "+id);}
                }
                """);
        var compiler=javax.tools.ToolProvider.getSystemJavaCompiler();
        eq(compiler.run(null,null,null,"-source","21","-target","21","-cp",System.getProperty("java.class.path"),"-d",classes.toString(),source.toString()),0);
        var manifest=new Manifest();var attrs=manifest.getMainAttributes();attrs.putValue("Manifest-Version","1.0");attrs.putValue("Calcite-Java-SPI","1");
        attrs.putValue("Calcite-Plugin-Id",id);attrs.putValue("Calcite-Plugin-Version","1.0.0");attrs.putValue("Calcite-Capabilities","events");
        var jar=dir.resolve(id+".jar");try(var out=new JarOutputStream(Files.newOutputStream(jar),manifest)){
            out.putNextEntry(new JarEntry("Companion.class"));out.write(Files.readAllBytes(classes.resolve("Companion.class")));out.closeEntry();
            out.putNextEntry(new JarEntry("META-INF/services/calcite.plugin.CalcitePlugin"));out.write("Companion\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));out.closeEntry();
        }return jar;
    }
    static int checkOrder(List<String> logs,int from,int generation){
        var rows=logs.subList(from,logs.size()).stream().filter(s->s.contains("probe ")).toList();
        check(rows.size()==3&&rows.get(0).contains("companion probe anchor ")&&rows.get(1).contains("probe "+generation)
                &&rows.get(2).contains("companion probe zeta "),"unrelated callback order changed "+rows);
        return Integer.parseInt(rows.getLast().substring(rows.getLast().lastIndexOf(' ')+1));
    }
    static byte[] hotBrand(String value)throws Exception{
        return ConfigurationPackets.writeCustomPayload(PacketRegistry.Direction.SERVERBOUND,"minecraft:brand",new PacketWriter().string(value,32767).toByteArray());
    }
    static byte[] hotMods(MinecraftProtocol.State phase,String id)throws Exception{
        return ConfigurationPackets.writeCustomPayload(phase,PacketRegistry.Direction.SERVERBOUND,"minecraft:mod_list",new PacketWriter().varInt(1)
                .string(id,256).varInt(1).string("key:v",64).string("value",128).toByteArray());
    }
    public static void main(String[] args)throws Exception{
        String ap=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(ap==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(ap),dir=Files.createTempDirectory("stock-registry-refresh-"),world=dir.resolve("world");
        var logs=new CopyOnWriteArrayList<String>();
        boolean multi=Arrays.asList(args).contains("--multi");
        try(var host=new PluginHost(dir.resolve("plugin-data"),multi?Set.of("anchor","fixture","zeta"):Set.of("fixture"),logs::add,Duration.ofSeconds(1),5,Duration.ofSeconds(10))){
            if(multi){var loaded=host.loadTrusted(List.of(companionJar(dir,"zeta"),pluginJar(dir,true),companionJar(dir,"anchor")));
                check(loaded.rejected().isEmpty()&&loaded.loaded().stream().map(PluginHost.PluginInfo::id).toList().equals(List.of("anchor","fixture","zeta")),"initial dependency order "+loaded);}
            else host.loadTrusted(pluginJar(dir));
            var old=host.localOwner("fixture");host.bindPermissions(id->0,null);
            java.util.function.BooleanSupplier anchor=multi?host.localOwner("anchor"):()->true,observer=multi?host.localOwner("zeta"):()->true;
            if(multi){check(!host.reloadTrustedLocal("anchor").changed()&&!host.reloadTrustedLocal("foreign").changed(),"dependent/foreign reload admitted");
                check(old.getAsBoolean()&&anchor.getAsBoolean()&&observer.getAsBoolean()&&host.hasPermission(A.id(),"anchor.probe")&&host.hasPermission(A.id(),"zeta.probe"),"initial companion ownership");}
            var lastTurns=new AtomicInteger(-1);
            var generation=new AtomicReference<java.util.function.BooleanSupplier>(old);
            check(old.getAsBoolean()&&!host.hasPermission(A.id(),"fixture.probe"),"first owner and limited permission");
            StockWorldInitializer.createFlat(world,assets,42);seed(world);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            var pub=new LiveBlockPublications();var rate=new TickRate();rate.setRate(40);
            var policy=new PreparedCohortService.Policy("stock registry",SERVER,32,true,rate,()->17L,3,1600,Duration.ofSeconds(8));
            var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
            var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
            var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
            var asked=new AtomicBoolean();var stop=new AtomicBoolean();var epoch=new AtomicBoolean();var seq=new ConcurrentHashMap<UUID,Long>();
            var partial=new AtomicBoolean();var partialObserved=new AtomicBoolean();var swapped=new AtomicInteger();
            var pending=new AtomicBoolean();var present=new AtomicReference<Set<UUID>>(Set.of());var ready=ConcurrentHashMap.<UUID>newKeySet();
            var secondVerified=new CountDownLatch(1);var secondConfigured=new AtomicBoolean();var auth=new AtomicInteger();var placements=new AtomicReference<RegionScheduler.Placement>();
            var status=new WireServer.Status(1,0,"stock registry fixture",List.of(),Optional.empty(),false,"");
            byte[] firstBoard=board("initial"),nextBoard=board("live");
            var debugReads=new CopyOnWriteArrayList<String>();
            var actions=new PreparedCohortService.AfterTick(){
                PreparedCohortService.TicketedWorld level;
                public int operatorLevel(UUID id){return epoch.get()&&id.equals(A.id())?2:0;}
                public boolean enablesSameStockRegistryRefresh(){return true;}
                public boolean hasConfigurationChannels(){return true;}
                public List<String> configurationChannelNames(){return List.of("minecraft:brand","minecraft:mod_list");}
                public boolean hasPlayChannels(){return true;}
                public List<String> playChannelNames(){return List.of("minecraft:brand","minecraft:mod_list");}
                public void configurationPayload(CalciteV1AdmissionView.Net peer,String channel,byte[] bytes)throws java.io.IOException{
                    eq(peer.protocolState(),MinecraftProtocol.State.CONFIGURATION.ordinal());
                    if(channel.equals("minecraft:brand")){
                        var r=new PacketReader(bytes);debugReads.add("config brand "+r.string(32767));r.finish();
                    }else if(channel.equals("minecraft:mod_list")){
                        var r=new PacketReader(bytes);eq(r.varInt(),1);debugReads.add("config mod "+r.string(256));
                    }
                }
                public void playPayload(CalciteV1AdmissionView.Net peer,String channel,byte[] bytes)throws java.io.IOException{
                    eq(peer.protocolState(),CalciteV1AdmissionView.PLAY);
                    if(channel.equals("minecraft:mod_list")){
                        var r=new PacketReader(bytes);eq(r.varInt(),1);debugReads.add("play mod "+r.string(256));
                    }
                }
                public boolean requestsSameStockRegistryRefresh(long t,PreparedCohortService.Player player){
                    if(player.motion().loaded()&&!player.motion().awaitingTeleport()){
                        ready.add(player.id());seq.put(player.id(),player.selectorEntered());
                        return (asked.get()&&!C.id().equals(player.id()))||(partial.get()&&A.id().equals(player.id()));
                    }return false;
                }
                public boolean requiresFullStockRegistryRoster(){return true;}
                public boolean prepareSameStockRegistryRefresh(List<PreparedCohortService.Player> roster){
                    eq(roster.stream().map(PreparedCohortService.Player::id).collect(java.util.stream.Collectors.toSet()),Set.of(A.id(),B.id()));
                    var previous=generation.get();check(previous.getAsBoolean(),"old instance exists before actual owner cut");
                    int from=logs.size();host.dispatch(new PluginEvent("fixture_probe",PluginEvent.Scope.GLOBAL,false,false,Map.of(),Set.of()));
                    int turns=multi?checkOrder(logs,from,swapped.get()+1):0;
                    if(multi)check(turns>lastTurns.get(),"unrelated scheduled task reset before next generation");
                    var reloaded=host.reloadTrustedLocal("fixture");
                    check(reloaded.changed()&&reloaded.replacement().isPresent()&&reloaded.failure().isEmpty(),"actual trusted ServiceLoader reload");
                    var current=host.localOwner("fixture");generation.set(current);
                    check(!previous.getAsBoolean()&&current.getAsBoolean()&&!host.hasPermission(A.id(),"fixture.probe"),"old generation revoked; same permission");
                    from=logs.size();host.dispatch(new PluginEvent("fixture_probe",PluginEvent.Scope.GLOBAL,false,false,Map.of(),Set.of()));
                    if(multi){eq(checkOrder(logs,from,swapped.get()+2),turns);lastTurns.set(turns);
                        check(anchor.getAsBoolean()&&observer.getAsBoolean()&&host.hasPermission(A.id(),"anchor.probe")&&host.hasPermission(A.id(),"zeta.probe"),"unrelated incarnation or permission changed");
                        eq(host.plugins().stream().map(PluginHost.PluginInfo::id).toList(),List.of("anchor","fixture","zeta"));}
                    swapped.incrementAndGet();return true;
                }
                public void worldOpened(PreparedCohortService.TicketedWorld w)throws java.io.IOException{
                    level=w;w.bindFunctionRunner(s->{});w.setGameRule("spawn_mobs",0);w.setGameRule("random_tick_speed",0);w.setGameRule("advance_weather",0);
                }
                public List<byte[]> scoreboardJoinState(){return List.of(epoch.get()?nextBoard:firstBoard);}
                public boolean continuePlaying(long t,List<PreparedCohortService.Player> players){
                    throw new AssertionError("registry-aware owner callback required");
                }
                public boolean continuePlaying(long t,List<PreparedCohortService.Player> players,boolean switching){
                    placements.set(level.regionPlacement());pending.set(switching);present.set(players.stream().map(PreparedCohortService.Player::id).collect(java.util.stream.Collectors.toSet()));
                    if(partial.get())partialObserved.set(true);
                    if(switching){asked.set(false);check(players.stream().map(PreparedCohortService.Player::id).collect(java.util.stream.Collectors.toSet()).equals(Set.of(A.id(),B.id())),"plugin presence preserved");}
                    return !stop.get();
                }
            };
            try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,22000,3);
                var worker=Executors.newSingleThreadExecutor();var arrivals=Executors.newSingleThreadExecutor()){
                var drive=worker.submit(()->PreparedCohortService.runWithTicketedWorld(listener,world,registry,(n,digest,ip)->{
                    auth.incrementAndGet();if(n.equals(C.name()))secondVerified.countDown();return List.of(A,B,C).stream().filter(x->x.name().equals(n)).findFirst();},policy,(a,j)->new PreparedJoinPresentation.OwnerView(
                            status,0,1,0,rate.snapshot(),recipes,effects,new PreparedOverworldEnvironment.Levels(0,0,0,0),
                            new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                        new PluginCohortCallbacks(host,actions),LocatorStockWorldFixture.factory(assets,registry,pub,rate),pub));
                try(var socket=new Socket();var peer=new Socket()){
                    var c=StockGlobalAboutReadTcpTest.joinRegistered(socket,listener,A);var initial=readView(c);
                    var b=StockGlobalAboutReadTcpTest.joinRegistered(peer,listener,B);var initialB=readView(b);
                    SavedWorldTcpAdmissionTest.until(()->ready.containsAll(Set.of(A.id(),B.id())));
                    check(initial.fresh&&initialB.fresh&&Arrays.equals(initial.board,firstBoard)&&initial.slot==2&&initial.inventory!=null,"actual stock joins");
                    var tickets=placements.get().tickets();var orders=Map.copyOf(seq);
                    partial.set(true);SavedWorldTcpAdmissionTest.until(partialObserved::get);partial.set(false);
                    eq(swapped.get(),0);check(old.getAsBoolean()&&!pending.get(),"partial roster refused before plugin unload");
                    asked.set(true);start(c,initial);start(b,initialB);
                    eq(swapped.get(),1);check(!old.getAsBoolean(),"actual new owner before CONFIG enters");
                    check(logs.stream().anyMatch(x->x.contains("load 1"))&&logs.stream().anyMatch(x->x.contains("unload 1"))
                        &&logs.stream().anyMatch(x->x.contains("load 2"))&&logs.stream().anyMatch(x->x.contains("probe 1"))
                        &&logs.stream().anyMatch(x->x.contains("probe 2")),"generation lifecycle and saved continuation "+logs);
                    check(pending.get(),"both listeners switching");
                    var newcomer=arrivals.submit(()->{
                        try(var other=new Socket()){
                            var third=StockGlobalAboutReadTcpTest.joinRegistered(other,listener,C);secondConfigured.set(true);var view=readView(third);
                            other.shutdownOutput();return view.entity;
                        }
                    });
                    check(secondVerified.await(5,TimeUnit.SECONDS),"next peer passed ordinary verifier");
                    configureAgain(c);configureAgain(b);
                    eq(placements.get().tickets(),tickets);check(!secondConfigured.get(),"initial join held");
                    epoch.set(true);
                    c.send(hotBrand("reload"));c.send(hotMods(MinecraftProtocol.State.CONFIGURATION,"test:alex"));
                    c.send(extendedVarInt(ConfigurationPackets.acceptedFinish()));
                    // This is pipelined across the exact same encrypted socket, before
                    // the new Play bootstrap arrives. The owner-confirmed phase fence
                    // must keep its packet ID and callback in PLAY, not CONFIG.
                    c.send(hotMods(MinecraftProtocol.State.PLAY,"test:alex_play"));
                    var resumed=readView(c);
                    SavedWorldTcpAdmissionTest.until(()->debugReads.contains("play mod test:alex_play"));
                    eq(List.copyOf(debugReads),List.of("config brand reload","config mod test:alex","play mod test:alex_play"));
                    verify(initial,resumed,2,Set.of(A.id(),B.id()),nextBoard);
                    // First peer is back in Play, but the second still owns the join/restart gate.
                    eq(placements.get().tickets(),tickets);check(pending.get()&&!secondConfigured.get(),"last configuring peer retains barrier");
                    b.send(hotBrand("reload"));b.send(hotMods(MinecraftProtocol.State.CONFIGURATION,"test:steve"));
                    b.send(ConfigurationPackets.acceptedFinish());b.send(hotMods(MinecraftProtocol.State.PLAY,"test:steve_play"));
                    var resumedB=readView(b);
                    SavedWorldTcpAdmissionTest.until(()->debugReads.contains("play mod test:steve_play"));
                    eq(List.copyOf(debugReads),List.of("config brand reload","config mod test:alex","play mod test:alex_play",
                            "config brand reload","config mod test:steve","play mod test:steve_play"));
                    verify(initialB,resumedB,0,Set.of(A.id(),B.id()),nextBoard);
                    SavedWorldTcpAdmissionTest.until(()->!pending.get());
                    check(newcomer.get(15,TimeUnit.SECONDS)!=initial.entity,"waiting verified peer joined separately");
                    // Same two verified peers remain alive for another actual module replacement.
                    SavedWorldTcpAdmissionTest.until(()->present.get().equals(Set.of(A.id(),B.id())));
                    var retired=generation.get();
                    asked.set(true);start(c,resumed);start(b,resumedB);
                    eq(swapped.get(),2);check(!retired.getAsBoolean()&&!old.getAsBoolean()&&generation.get().getAsBoolean(),"second old generation revoked");
                    configureAgain(c);configureAgain(b,true);
                    c.send(hotBrand("reload"));c.send(hotMods(MinecraftProtocol.State.CONFIGURATION,"test:alex"));
                    c.send(ConfigurationPackets.acceptedFinish());c.send(hotMods(MinecraftProtocol.State.PLAY,"test:alex_play"));
                    var twiceA=readView(c);verify(resumed,twiceA,2,Set.of(A.id(),B.id()),nextBoard);
                    check(pending.get(),"second roster retains last peer");
                    SavedWorldTcpAdmissionTest.until(()->debugReads.size()==9);
                    b.send(hotBrand("reload"));b.send(hotMods(MinecraftProtocol.State.CONFIGURATION,"test:steve"));
                    b.send(ConfigurationPackets.acceptedFinish());b.send(hotMods(MinecraftProtocol.State.PLAY,"test:steve_play"));
                    var twiceB=readView(b);
                    SavedWorldTcpAdmissionTest.until(()->debugReads.size()==12);
                    eq(List.copyOf(debugReads.subList(0,6)),List.copyOf(debugReads.subList(6,12)));verify(resumedB,twiceB,0,Set.of(A.id(),B.id()),nextBoard);
                    eq(twiceA.warp,initial.warp+2);eq(twiceB.warp,initialB.warp+2);
                    check(logs.stream().anyMatch(x->x.contains("load 3"))&&logs.stream().anyMatch(x->x.contains("probe 3")),"persisted third generation");
                    eq(seq.get(A.id()),orders.get(A.id()));eq(seq.get(B.id()),orders.get(B.id()));eq(auth.get(),3);
                    socket.shutdownOutput();peer.shutdownOutput();
                }catch(Exception|AssertionError failure){stop.set(true);throw new AssertionError("stock registry failed "+drive.get(30,TimeUnit.SECONDS).exits(),failure);}finally{stop.set(true);}
                var report=drive.get(30,TimeUnit.SECONDS);check(report.exits().size()==3&&report.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"exit "+report.exits());
            }
            var saved=new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC()).load(A.id()).orElseThrow().data();
            eq(saved.children().get("SelectedItemSlot"),new IntTag(2));eq(((ListTag)saved.children().get("Inventory")).elements().size(),1);
            // A later incarnation attempts to widen a permission default. The
            // old owner retires, but the staged new owner must never be published.
            var second=host.localOwner("fixture");
            var denied=host.reloadTrustedLocal("fixture");
            check(denied.changed()&&denied.replacement().isEmpty()&&denied.failure().isPresent()
                    &&!second.getAsBoolean()&&host.plugins().stream().map(PluginHost.PluginInfo::id).toList().equals(multi?List.of("anchor","zeta"):List.of())&&!host.hasPermission(A.id(),"fixture.probe"),
                    "failed reload cannot expand permission defaults");
            if(multi)check(anchor.getAsBoolean()&&observer.getAsBoolean()&&host.hasPermission(A.id(),"anchor.probe")&&host.hasPermission(A.id(),"zeta.probe")
                    &&logs.stream().filter(s->s.contains("companion load ")).count()==2&&logs.stream().noneMatch(s->s.contains("companion unload ")),"unrelated host lifetimes changed after target failure");
            System.out.println((multi?"selective dependent leaf in three-plugin host; unrelated tokens/order/tasks/permissions unchanged; ":"")+"two actual ServiceLoader generation reloads + encrypted two-peer stock refresh: same identities, tickets, selector, 196 exact chunks, current tab roster, permission/board and inventory; third verified login held until LAST existing peer; 12 phase-correct ordered CONFIG/PLAY callbacks across pipelined ACK and two epochs; three healthy saves");
        }finally{try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
