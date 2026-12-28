package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.runtime.*;
import calcite.plugin.CalciteV1AdmissionView.Net;
import calcite.test.StandaloneSkip;
import calcite.wire.*;
import java.net.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static calcite.world.StockRegistryRefreshTcpTest.*;
import static calcite.wire.MinecraftProtocol.State.PLAY;
import static calcite.wire.PacketRegistry.Direction.*;

/** Native Inbound.About is explicitly not fast Play during registry refresh. */
public final class StockQueuedAboutReloadTcpTest {
    public static void main(String[] args)throws Exception{
        String supplied=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(supplied==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(supplied),temp=Files.createTempDirectory("stock-queued-about-"),world=temp.resolve("world");
        try{
            StockWorldInitializer.createFlat(world,assets,42);seed(world);
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            var pub=new LiveBlockPublications();var rate=new TickRate();rate.setRate(40);
            var policy=new PreparedCohortService.Policy("queued About fixture",SERVER,32,true,rate,()->17L,2,1200,Duration.ofSeconds(8));
            var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
            var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
            var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
            var stop=new AtomicBoolean();var asked=new AtomicBoolean();var paused=new AtomicBoolean();var oldTick=new AtomicBoolean();
            var reached=new CountDownLatch(1);var release=new CountDownLatch(1);
            var ready=ConcurrentHashMap.<UUID>newKeySet();var trace=new CopyOnWriteArrayList<String>();
            var actions=new PreparedCohortService.AfterTick(){
                public void worldOpened(PreparedCohortService.TicketedWorld w)throws java.io.IOException{
                    w.bindFunctionRunner(s->{});w.setGameRule("spawn_mobs",0);w.setGameRule("random_tick_speed",0);w.setGameRule("advance_weather",0);
                }
                public boolean enablesSameStockRegistryRefresh(){return true;}
                public boolean requiresFullStockRegistryRoster(){return true;}
                public boolean requestsSameStockRegistryRefresh(long tick,PreparedCohortService.Player player){
                    if(player.motion().loaded()&&!player.motion().awaitingTeleport())ready.add(player.id());
                    if(!asked.get())return false;
                    if(paused.compareAndSet(false,true)){
                        reached.countDown();
                        try{check(release.await(7,TimeUnit.SECONDS),"reentry cut timeout");}
                        catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new AssertionError(interrupted);}
                    }
                    return true;
                }
                public boolean prepareSameStockRegistryRefresh(List<PreparedCohortService.Player> players){
                    eq(players.stream().map(PreparedCohortService.Player::id).collect(java.util.stream.Collectors.toSet()),Set.of(A.id(),B.id()));
                    asked.set(false);return true;
                }
                public boolean hasPlayChannels(){return true;}
                public List<String> playChannelNames(){return List.of("minecraft:brand","test:generic");}
                public void playPayload(Net peer,String channel,byte[] data)throws java.io.IOException{
                    if(channel.equals("minecraft:brand")){
                        var reader=new PacketReader(data);trace.add("brand "+reader.string(32767));reader.finish();
                    }else if(channel.equals("test:generic"))trace.add("generic");
                }
                public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players){return continuePlaying(tick,players,false);}
                public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players,boolean switching){
                    if(trace.contains("brand old"))oldTick.set(true);
                    return !stop.get();
                }
            };
            try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,22000,2);
                var worker=Executors.newSingleThreadExecutor()){
                var drive=worker.submit(()->PreparedCohortService.runWithTicketedWorld(listener,world,registry,
                        (n,digest,ip)->List.of(A,B).stream().filter(p->p.name().equals(n)).findFirst(),policy,
                        (a,j)->new PreparedJoinPresentation.OwnerView(new WireServer.Status(2,0,"queued About fixture"),0,2,0,rate.snapshot(),recipes,effects,
                                new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                        actions,LocatorStockWorldFixture.factory(assets,registry,pub,rate),pub));
                try(var sa=new Socket();var sb=new Socket()){
                    var a=join(sa,listener,A);var firstA=readView(a);var b=join(sb,listener,B);var firstB=readView(b);
                    SavedWorldTcpAdmissionTest.until(()->ready.containsAll(Set.of(A.id(),B.id())));
                    a.send(StockGlobalAboutReadTcpTest.brand("old"));SavedWorldTcpAdmissionTest.until(oldTick::get);
                    asked.set(true);check(reached.await(5,TimeUnit.SECONDS),"actual roster request paused after scheduled cut");
                    // This old PLAY brand has been read, but its About state is
                    // still queued after the sealed tick. A raw generic packet
                    // gets its callback, then is dropped instead of scheduled.
                    a.send(StockGlobalAboutReadTcpTest.brand("queued"));
                    a.send(ConfigurationPackets.writeCustomPayload(PLAY,SERVERBOUND,"test:generic",new byte[]{7}));
                    StockGlobalAboutReadTcpTest.readFence(a,1701);
                    eq(List.copyOf(trace),List.of("brand old"));release.countDown();
                    start(a,firstA);start(b,firstB);
                    eq(List.copyOf(trace),List.of("brand old","brand queued","generic"));
                    // A fresh old-state body after StartConfiguration must still
                    // be dropped. It is not an already decoded About receipt.
                    b.send(StockGlobalAboutReadTcpTest.brand("late"));
                    configureAgain(b);
                    b.send(ConfigurationPackets.writeCustomPayload(SERVERBOUND,"minecraft:brand",new PacketWriter().string("fresh",32767).toByteArray()));
                    b.send(ConfigurationPackets.acceptedFinish());var resumedB=readView(b);
                    eq(resumedB.entity,firstB.entity);eq(resumedB.warp,firstB.warp+1);eq(resumedB.chunks,firstB.chunks);
                    a.send(RegistryReconfiguration.ackPacket());
                    ConfigurationPackets.readKnownPacks(CLIENTBOUND,a.read());
                    // The queued pre-Start About belongs to the new epoch.
                    // This now fails with its exact previous value, not old.
                    a.send(ConfigurationPackets.writeCustomPayload(SERVERBOUND,"minecraft:brand",new PacketWriter().string("replacement",32767).toByteArray()));
                    var disconnect=a.read();var reason=(NbtCodec.CompoundTag)ConfigurationPackets.readDisconnect(disconnect);
                    eq(reason.children().get("translate"),new NbtCodec.StringTag("disconnect.packetError"));
                    StockGlobalAboutReadTcpTest.readFence(b,1702);sb.shutdownOutput();
                }catch(Exception|AssertionError failed){release.countDown();stop.set(true);throw new AssertionError("queued About trace "+trace+" exits "+drive.get(30,TimeUnit.SECONDS).exits(),failed);}
                finally{release.countDown();stop.set(true);}
                var exits=drive.get(30,TimeUnit.SECONDS).exits();eq(exits.size(),2);
                check(exits.stream().anyMatch(x->x.player().equals(Optional.of(A.id()))&&x.failure().orElse("").contains("Brand already set to queued")),"old scheduled About survived new epoch");
                check(exits.stream().anyMatch(x->x.player().equals(Optional.of(B.id()))&&x.saved()&&x.failure().isEmpty()),"late raw old PLAY dropped; independent peer saved");
            }
            System.out.println("actual hot registry owner: old pre-Start queued About survives reset; late raw old PLAY drops; generic callback once; other peer resumes 49 identical chunks and saves");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
