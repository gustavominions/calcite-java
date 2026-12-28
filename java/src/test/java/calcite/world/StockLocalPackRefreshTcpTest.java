package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.runtime.*;
import calcite.wire.*;
import calcite.test.StandaloneSkip;
import java.net.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.io.*;

import static calcite.world.StockRegistryRefreshTcpTest.*;
import static calcite.wire.MinecraftProtocol.State.PLAY;

/** Local artifact change and removal across actual encrypted stock listener reentry. */
public final class StockLocalPackRefreshTcpTest {
    static LocalResourcePackBuilder.Built zip(Path dir,String tag)throws Exception{
        var folder=Files.createDirectory(dir.resolve(tag));Files.writeString(folder.resolve("pack.mcmeta"),"{\"description\":\""+tag+"\"}");
        return LocalResourcePackBuilder.build(folder,dir.resolve(tag+".zip"));
    }
    static byte[] download(InetSocketAddress address,String sha,int code)throws Exception{
        try(var s=new Socket()){
            s.connect(address);s.setSoTimeout(5000);s.getOutputStream().write(("GET /"+sha+".zip HTTP/1.1\r\n\r\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            s.getOutputStream().flush();byte[] reply=s.getInputStream().readNBytes(1<<20);
            check(new String(reply,0,Math.min(reply.length,32),java.nio.charset.StandardCharsets.US_ASCII).startsWith("HTTP/1.1 "+code),"download status "+code);
            for(int i=0;i+3<reply.length;i++)if(reply[i]==13&&reply[i+1]==10&&reply[i+2]==13&&reply[i+3]==10)return Arrays.copyOfRange(reply,i+4,reply.length);
            throw new AssertionError("missing HTTP header terminator");
        }
    }
    static SavedWorldTcpAdmissionTest.Client joinPack(Socket socket,PreparedCohortListener listener,LoginPackets.Profile who,
            Optional<ConfigurationPackets.ResourcePackOffer> expected)throws Exception{
        socket.connect(listener.boundAddress());socket.setSoTimeout(15000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
        c.configure(who,listener.boundAddress().getPort(),who.id(),SERVER,false);
        if(expected.isPresent()){
            var offer=ConfigurationPackets.readResourcePackOffer(c.read());eq(offer,expected.orElseThrow());
            c.send(ConfigurationPackets.writeResourcePackReply(new ConfigurationPackets.ResourcePackReply(offer.id(),ConfigurationPackets.ResourcePackAction.DECLINED)));
        }
        check(Arrays.equals(c.read(),ConfigurationPackets.finish()),"fresh CONFIG finish");c.send(ConfigurationPackets.acceptedFinish());return c;
    }
    static void sameDebug(SavedWorldTcpAdmissionTest.Client c)throws Exception{
        // Identical metadata in each fresh configuration epoch is valid.
        c.send(ConfigurationPackets.writeBrand(PacketRegistry.Direction.SERVERBOUND,"same listener brand"));
        c.send(ConfigurationPackets.writeCustomPayload(MinecraftProtocol.State.CONFIGURATION,PacketRegistry.Direction.SERVERBOUND,"minecraft:mod_list",
                new PacketWriter().varInt(1).string("test:mod",256).varInt(1).string("key:v",64).string("same",128).toByteArray()));
    }
    static Frame rejoined(SavedWorldTcpAdmissionTest.Client c,Frame initial,Optional<ConfigurationPackets.ResourcePackOffer> next)throws Exception{
        c.send(ConfigurationPackets.acceptedFinish());
        var resumed=new Frame();byte[] login=c.read();eq(name(login),"login");resumed.accept(login,c);
        byte[] pop=c.read();eq(ConfigurationPackets.readResourcePackPop(PLAY,pop),Optional.of(LocalPluginPack.ID));
        check(Arrays.equals(pop,ConfigurationPackets.writeResourcePackPop(PLAY,Optional.of(LocalPluginPack.ID))),"native specific removal");
        if(next.isPresent()){
            byte[] push=c.read();eq(ConfigurationPackets.readResourcePackOffer(PLAY,push),next.orElseThrow());
            check(Arrays.equals(push,ConfigurationPackets.writeResourcePackOffer(PLAY,next.orElseThrow())),"exact optional push");
            c.send(ConfigurationPackets.writeResourcePackReply(PLAY,new ConfigurationPackets.ResourcePackReply(LocalPluginPack.ID,ConfigurationPackets.ResourcePackAction.DECLINED)));
        }
        byte[] after=c.read();eq(name(after),"change_difficulty");resumed.accept(after,c);
        while(resumed.chunks.size()<49)resumed.accept(c.read(),c);
        eq(resumed.entity,initial.entity);eq(resumed.warp,initial.warp+1);eq(resumed.chunks,initial.chunks);check(Arrays.equals(resumed.inventory,initial.inventory),"inventory");
        return resumed;
    }
    static Optional<LocalPluginPack.PackState> peerPack(LocalPluginPack pack,UUID player){
        return pack.peerSnapshots().stream().filter(peer->peer.verifiedPlayer().equals(player)).findFirst().orElseThrow().pack();
    }
    static void leavingReply(SavedWorldTcpAdmissionTest.Client player,UUID id,ConfigurationPackets.ResourcePackAction action)throws Exception{
        player.send(ConfigurationPackets.writeResourcePackReply(PLAY,new ConfigurationPackets.ResourcePackReply(id,action)));
    }
    public static void main(String[] args)throws Exception{
        String supplied=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(supplied==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(supplied),temp=Files.createTempDirectory("pack-registry-refresh-"),world=temp.resolve("world");
        try{
            var old=zip(temp,"old");var next=zip(temp,"next");var invalid=zip(temp,"wrong");
            StockWorldInitializer.createFlat(world,assets,42);seed(world);
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            var rate=new TickRate();rate.setRate(40);var pub=new LiveBlockPublications();
            var policy=new PreparedCohortService.Policy("local pack refresh",SERVER,32,true,rate,()->17L,3,1600,Duration.ofSeconds(8));
            var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
            var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
            var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
            var stop=new AtomicBoolean();var want=new AtomicInteger();var committed=new AtomicInteger();var ready=ConcurrentHashMap.<UUID>newKeySet();var present=new AtomicReference<Set<UUID>>(Set.of());
            var reports=new ConcurrentLinkedQueue<ConfigurationPackets.ResourcePackReply>();
            var configReports=new ConcurrentLinkedQueue<ConfigurationPackets.ResourcePackReply>();
            var joiningB=new CountDownLatch(1);var worldReady=new CountDownLatch(1);var configuredB=new AtomicBoolean();
            try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,22000,3);
                var pack=LocalPluginPack.open(old.archive(),old.sha1(),listener.boundAddress());
                var worker=Executors.newSingleThreadExecutor();var arrivals=Executors.newSingleThreadExecutor()){
                var address=listener.boundAddress();pack.bind(listener);var original=pack.offer();
                try{pack.prepareReplacement(invalid.archive(),next.sha1());throw new AssertionError("wrong pin accepted");}
                catch(IOException expected){check(expected.getMessage().contains("SHA-1"),expected.toString());}
                var stale=pack.prepareReplacement(invalid.archive(),invalid.sha1());
                Files.setLastModifiedTime(invalid.archive(),java.nio.file.attribute.FileTime.fromMillis(Files.getLastModifiedTime(invalid.archive()).toMillis()+2000));
                try{stale.commit();throw new AssertionError("changed staged artifact published");}
                catch(IOException expected){check(expected.getMessage().contains("changed"),expected.toString());}
                var replacement=pack.prepareReplacement(next.archive(),next.sha1());
                eq(pack.offer(),original);
                var actions=new PreparedCohortService.AfterTick(){
                    public boolean enablesSameStockRegistryRefresh(){return true;}
                    public boolean requiresFullStockRegistryRoster(){return true;}
                    public boolean requestsSameStockRegistryRefresh(long tick,PreparedCohortService.Player p){
                        if(p.motion().loaded()&&!p.motion().awaitingTeleport())ready.add(p.id());
                        return ready.contains(p.id())&&want.get()>committed.get();
                    }
                    public boolean prepareSameStockRegistryRefresh(List<PreparedCohortService.Player> roster){
                        try{
                            int step=want.get();check(roster.size()==1,"complete single peer roster");
                            boolean changed=step==1?replacement.commit():pack.prepareRemoval().commit();check(changed,"artifact generation commit");
                            committed.set(step);return true;
                        }catch(IOException failed){throw new UncheckedIOException(failed);}
                    }
                    public LoginConfigurationSession.Configuration networkConfiguration(LoginConfigurationSession.Configuration cfg)throws IOException{
                        return cfg.withLocalPluginPack(pack);
                    }
                    public void worldOpened(PreparedCohortService.TicketedWorld w)throws IOException{
                        w.bindFunctionRunner(s->{});w.setGameRule("spawn_mobs",0);w.setGameRule("random_tick_speed",0);w.setGameRule("advance_weather",0);worldReady.countDown();
                    }
                    public void resourcePackStatus(PreparedCohortService.Player who,ConfigurationPackets.ResourcePackReply reply){reports.add(reply);}
                    public void configurationResourcePackStatus(calcite.plugin.CalciteV1AdmissionView.Net peer,ConfigurationPackets.ResourcePackReply reply){
                        eq(peer.protocolState(),MinecraftProtocol.State.CONFIGURATION.ordinal());configReports.add(reply);
                    }
                    public boolean continuePlaying(long tick,List<PreparedCohortService.Player> peers){
                        present.set(peers.stream().map(PreparedCohortService.Player::id).collect(java.util.stream.Collectors.toSet()));return !stop.get();
                    }
                };
                var drive=worker.submit(()->PreparedCohortService.runWithTicketedWorld(listener,world,registry,(n,digest,ip)->{
                    if(n.equals(B.name()))joiningB.countDown();
                    return List.of(A,B,C).stream().filter(p->p.name().equals(n)).findFirst();},policy,
                        (a,j)->new PreparedJoinPresentation.OwnerView(new WireServer.Status(3,0,"local pack refresh"),0,2,0,rate.snapshot(),recipes,effects,
                                new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                        actions,LocatorStockWorldFixture.factory(assets,registry,pub,rate),pub));
                try(var sa=new Socket();var sb=new Socket()){
                    check(worldReady.await(25,TimeUnit.SECONDS),"actual world did not open");
                    check(Arrays.equals(download(address,old.sha1(),200),Files.readAllBytes(old.archive())),"old GET");
                    download(address,invalid.sha1(),404);download(address,next.sha1(),404);
                    var a=joinPack(sa,listener,A,Optional.of(original));var initial=readView(a);
                    eq(peerPack(pack,A.id()),Optional.of(new LocalPluginPack.PackState(original.id(),old.sha1(),false)));
                    SavedWorldTcpAdmissionTest.until(()->ready.contains(A.id()));want.set(1);start(a,initial);eq(committed.get(),1);
                    var updated=pack.offer();eq(updated.hash(),next.sha1());eq(updated.id(),original.id());check(!updated.required()&&updated.prompt().isEmpty(),"optional");
                    check(Arrays.equals(download(address,next.sha1(),200),Files.readAllBytes(next.archive())),"new GET");download(address,old.sha1(),404);
                    var waiting=arrivals.submit(()->{var b=joinPack(sb,listener,B,Optional.of(updated));configuredB.set(true);return b;});
                    check(joiningB.await(5,TimeUnit.SECONDS),"new verification occurred");
                    int oldCallbacks=reports.size(),oldConfigCallbacks=configReports.size();
                    // This listener still owns the OLD offer although the global
                    // publication changed. Wrong UUID, malformed old reply and
                    // Declined are not a loaded acknowledgement or any callback.
                    leavingReply(a,new UUID(1752,1),ConfigurationPackets.ResourcePackAction.SUCCESSFULLY_LOADED);
                    a.send(new PacketWriter().varInt(PacketRegistry.id(PLAY,PacketRegistry.Direction.SERVERBOUND,"resource_pack")).toByteArray());
                    leavingReply(a,original.id(),ConfigurationPackets.ResourcePackAction.DECLINED);
                    leavingReply(a,original.id(),ConfigurationPackets.ResourcePackAction.SUCCESSFULLY_LOADED);
                    configureAgain(a);check(!configuredB.get(),"initial configuration held");
                    eq(peerPack(pack,A.id()),Optional.of(new LocalPluginPack.PackState(original.id(),old.sha1(),true)));
                    eq(reports.size(),oldCallbacks);eq(configReports.size(),oldConfigCallbacks); // no callback for old PLAY before ACK
                    var failure=new ConfigurationPackets.ResourcePackReply(original.id(),ConfigurationPackets.ResourcePackAction.FAILED_RELOAD);
                    a.send(ConfigurationPackets.writeResourcePackReply(failure));
                    SavedWorldTcpAdmissionTest.until(()->configReports.contains(failure));
                    eq(peerPack(pack,A.id()),Optional.empty());
                    sameDebug(a);
                    var resumed=rejoined(a,initial,Optional.of(updated));var b=waiting.get(15,TimeUnit.SECONDS);readView(b);
                    eq(peerPack(pack,A.id()),Optional.of(new LocalPluginPack.PackState(updated.id(),next.sha1(),false)));
                    eq(peerPack(pack,B.id()),Optional.of(new LocalPluginPack.PackState(updated.id(),next.sha1(),false)));
                    // An ordinary actual PLAY success gets its existing callback,
                    // then status survives the next StartConfiguration.
                    var loaded=new ConfigurationPackets.ResourcePackReply(updated.id(),ConfigurationPackets.ResourcePackAction.SUCCESSFULLY_LOADED);
                    a.send(ConfigurationPackets.writeResourcePackReply(PLAY,loaded));
                    SavedWorldTcpAdmissionTest.until(()->reports.contains(loaded));
                    eq(peerPack(pack,A.id()),Optional.of(new LocalPluginPack.PackState(updated.id(),next.sha1(),true)));
                    sb.shutdownOutput();SavedWorldTcpAdmissionTest.until(()->present.get().equals(Set.of(A.id())));
                    SavedWorldTcpAdmissionTest.until(()->pack.peerSnapshots().size()==1);
                    want.set(2);start(a,resumed);eq(committed.get(),2);check(pack.currentOffer().isEmpty(),"removed offer");
                    int beforeRemovalCallbacks=reports.size(),beforeRemovalConfig=configReports.size();
                    leavingReply(a,new UUID(1752,2),ConfigurationPackets.ResourcePackAction.FAILED_DOWNLOAD);
                    leavingReply(a,updated.id(),ConfigurationPackets.ResourcePackAction.FAILED_DOWNLOAD);
                    configureAgain(a);eq(peerPack(pack,A.id()),Optional.empty());eq(reports.size(),beforeRemovalCallbacks);eq(configReports.size(),beforeRemovalConfig);
                    sameDebug(a);var second=rejoined(a,resumed,Optional.empty());eq(second.entity,initial.entity);eq(second.warp,initial.warp+2);
                    eq(peerPack(pack,A.id()),Optional.empty());
                    download(address,next.sha1(),404);
                    try(var sc=new Socket()){
                        var c=joinPack(sc,listener,C,Optional.empty());readView(c);eq(peerPack(pack,C.id()),Optional.empty());sc.shutdownOutput();
                    }
                    sa.shutdownOutput();
                }catch(Exception|AssertionError failed){stop.set(true);throw new AssertionError("actual pack refresh failed "+drive.get(30,TimeUnit.SECONDS).exits(),failed);}
                finally{stop.set(true);}
                var result=drive.get(30,TimeUnit.SECONDS);
                check(result.exits().stream().filter(x->x.player().isPresent()).count()==3&&result.exits().stream().allMatch(x->x.failure().isEmpty()&&(x.player().isEmpty()||x.saved())),"healthy saves "+result.exits());
                check(pack.peerSnapshots().isEmpty(),"all verified pack receipts retired");
            }
            System.out.println("actual local pinned pack rotation and removal over two legs of SAME verified player + 98 exact chunk frames, specific old UUID pop then optional new SHA/URL push, old URL retired, held fresh login receives new hash, final login no offer; exact per-peer old/new SHA and loaded/cleared states, no callback from leaving replies, ordinary CONFIG/PLAY callbacks intact; three healthy saves");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
