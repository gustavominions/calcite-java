package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.plugin.CalciteV1AdmissionView.Net;
import calcite.runtime.*;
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

/** Actual stable verified cohort. The socket-read callback cut precedes both
 * peers' scheduled movement and debug acceptance. No plugin registers a new channel. */
public final class StockGlobalAboutReadTcpTest{
    static byte[] brand(String value)throws Exception{
        return ConfigurationPackets.writeCustomPayload(PLAY,SERVERBOUND,"minecraft:brand",new PacketWriter().string(value,32767).toByteArray());
    }
    static byte[] mods()throws Exception{
        return ConfigurationPackets.writeCustomPayload(PLAY,SERVERBOUND,"minecraft:mod_list",new PacketWriter().varInt(1)
                .string("test:mod",256).varInt(1).string("key:v",64).string("value",128).toByteArray());
    }
    static void readFence(SavedWorldTcpAdmissionTest.Client c,long token)throws Exception{
        c.send(ConnectionPackets.latency(SERVERBOUND,token));
        for(int i=0;i<256;i++){var body=c.read();if(name(body).equals("pong_response")){
            eq(ConnectionPackets.readLatency(CLIENTBOUND,body),token);return;
        }}
        throw new AssertionError("reader fence missing");
    }
    public static void main(String[] args)throws Exception{
        String supplied=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(supplied==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(supplied),temp=Files.createTempDirectory("stock-global-about-"),world=temp.resolve("world");
        try{
            StockWorldInitializer.createFlat(world,assets,42);seed(world);
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));var pub=new LiveBlockPublications();var rate=new TickRate();rate.setRate(40);
            var policy=new PreparedCohortService.Policy("global read fixture",SERVER,32,true,rate,()->17L,2,1200,Duration.ofSeconds(8));
            var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
            var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
            var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
            var stop=new AtomicBoolean();var requestCut=new AtomicBoolean();var cut=new CountDownLatch(1);var release=new CountDownLatch(1);
            var ready=ConcurrentHashMap.<UUID>newKeySet();var trace=new CopyOnWriteArrayList<String>();var record=new AtomicBoolean();
            var actions=new PreparedCohortService.AfterTick(){
                public void worldOpened(PreparedCohortService.TicketedWorld w)throws java.io.IOException{
                    w.bindFunctionRunner(s->{});w.setGameRule("spawn_mobs",0);w.setGameRule("random_tick_speed",0);w.setGameRule("advance_weather",0);
                }
                public void beforeTick(long tick)throws java.io.IOException{
                    if(requestCut.compareAndSet(true,false)){
                        cut.countDown();
                        try{check(release.await(7,TimeUnit.SECONDS),"reader cut timeout");}
                        catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new java.io.IOException(interrupted);}
                    }
                }
                public boolean hasPlayChannels(){return true;}
                public List<String> playChannelNames(){return List.of("minecraft:brand","minecraft:mod_list");}
                public void playPayload(Net peer,String channel,byte[] data){
                    // Mirror the existing registered channel gate; no other payload is handled.
                    if(!record.get()||!playChannelNames().contains(channel))return;
                    if(channel.equals("minecraft:brand"))try{
                        var r=new PacketReader(data);trace.add("read "+r.string(32767));r.finish();
                    }catch(Exception failed){throw new AssertionError(failed);}
                    else trace.add("read mods");
                }
                public boolean listensForMovement(boolean block){return !block;}
                public AuthoritativeMovement.Cancel cancelMovement(PreparedCohortService.Player who,AuthoritativeMovement.Proposed move){
                    if(record.get())trace.add("move "+who.name());return AuthoritativeMovement.Cancel.NONE;
                }
                public boolean continuePlaying(long tick,List<PreparedCohortService.Player> peers){
                    for(var p:peers)if(p.motion().loaded()&&!p.motion().awaitingTeleport())ready.add(p.id());
                    return !stop.get();
                }
            };
            try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,22000,2);
                var worker=Executors.newSingleThreadExecutor()){
                var drive=worker.submit(()->PreparedCohortService.runWithTicketedWorld(listener,world,registry,
                        (n,digest,ip)->List.of(A,B).stream().filter(p->p.name().equals(n)).findFirst(),policy,
                        (a,j)->new PreparedJoinPresentation.OwnerView(new WireServer.Status(2,0,"global read fixture"),0,2,0,rate.snapshot(),recipes,effects,
                                new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                        actions,LocatorStockWorldFixture.factory(assets,registry,pub,rate),pub));
                try(var sa=new Socket();var sb=new Socket()){
                    var a=join(sa,listener,A);readView(a);var b=join(sb,listener,B);readView(b);
                    SavedWorldTcpAdmissionTest.until(()->ready.containsAll(Set.of(A.id(),B.id())));
                    requestCut.set(true);check(cut.await(5,TimeUnit.SECONDS),"global owner cut");
                    record.set(true);
                    // All six scheduled bodies and their read receipts enter before the owner cut.
                    // Reverse admission order, then interleave another packet from B.
                    SavedWorldTcpAdmissionTest.move(b,new Vec3(8.75,64,1.5),0,0);
                    b.send(mods());readFence(b,172);
                    SavedWorldTcpAdmissionTest.move(a,new Vec3(1.75,64,1.5),30,12);
                    a.send(brand("old"));readFence(a,171);
                    a.send(brand("duplicate"));
                    SavedWorldTcpAdmissionTest.move(a,new Vec3(2.0,64,1.5),30,12);readFence(a,173);
                    SavedWorldTcpAdmissionTest.move(b,new Vec3(9.0,64,1.5),0,0);readFence(b,175);
                    check(trace.isEmpty(),"read callback executed on socket thread");
                    release.countDown();
                    boolean rejected=false;
                    for(int i=0;i<256;i++)if(name(a.read()).equals("disconnect")){rejected=true;break;}
                    check(rejected,"duplicate About did not reject");
                    SavedWorldTcpAdmissionTest.until(()->trace.stream().filter(x->x.equals("move Steve")).count()==2);
                    eq(List.copyOf(trace),List.of("read mods","read old","read duplicate","move Steve","move Alex","move Steve"));
                    eq(trace.stream().filter(x->x.equals("move Alex")).count(),1L);
                    eq(trace.stream().filter(x->x.equals("move Steve")).count(),2L);
                    // The independent peer remains verified and alive.
                    readFence(b,174);sb.shutdownOutput();
                }catch(Exception|AssertionError failed){release.countDown();stop.set(true);throw new AssertionError("read ordering trace "+trace+" exits "+drive.get(30,TimeUnit.SECONDS).exits(),failed);}
                finally{release.countDown();stop.set(true);}
                var exits=drive.get(30,TimeUnit.SECONDS).exits();check(exits.size()==2,"two real peers");
                check(exits.stream().anyMatch(x->x.player().equals(Optional.of(B.id()))&&x.saved()&&x.failure().isEmpty()),"healthy independent peer");
                check(exits.stream().anyMatch(x->x.player().equals(Optional.of(A.id()))&&x.failure().orElse("").contains("Brand already set to old")),"exact debug failure");
            }
            System.out.println("actual two-peer global read callback cut: independent mods, old brand, future duplicate callback BEFORE scheduled movement; global gameplay FIFO reversed admission and interleaved, later duplicate rejects, other peer healthy");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
