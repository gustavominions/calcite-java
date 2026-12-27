package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.runtime.*;
import calcite.test.StandaloneSkip;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.net.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Actual cross-realm verified cause and fallback through normal encrypted Play statistics. */
public final class StockBirthStatisticsTcpTest {
    private static final UUID SERVER=new UUID(1806,905);
    private static final LoginPackets.Profile A=new LoginPackets.Profile(StockProductionBirthStatsFixture.A,"Alex",List.of()),
            B=new LoginPackets.Profile(StockProductionBirthStatsFixture.B,"Steve",List.of());
    private static final String OVER=StockProductionBirthStatsFixture.OVER,DIM=StockProductionBirthStatsFixture.DIM;
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    public static void main(String[] args)throws Exception{
        String configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(configured==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(configured),temp=Files.createTempDirectory("stock-birth-stat-tcp");
        try{
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            for(boolean preferred:List.of(true,false)){
                Path root=temp.resolve(preferred?"preferred":"fallback");StockWorldInitializer.createFlat(root,assets,42);
                StockProductionBirthStatsFixture.prepare(root);
                var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
                for(var p:List.of(A,B))saves.save(p.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("playerGameType",new IntTag(1))),p.equals(A)?OVER:DIM,
                        new SavedPlayerPosition.Position(.5,64,.5),new SavedPlayerPosition.Rotation(0,0)));
                exercise(root,assets,registry,preferred);StockProductionBirthStatsFixture.verify(root,preferred);
            }
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("actual encrypted stock births: cross-realm preferred verified player + offline preferred fallback, one exact custom statistic 34 entry each, physical child and cold statistics8/13,7/14, three drained peers");
    }
    private static void exercise(Path root,Path assets,PinnedVanillaRegistrySnapshot registry,boolean preferred)throws Exception{
        var rate=new TickRate();rate.setFrozen(true);rate.tick();
        var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("birth-stat-fixture",SERVER,32,true,rate,()->17L,2,2000,Duration.ofSeconds(8));
        var stop=new AtomicBoolean();var ready=new AtomicBoolean();var baby=new AtomicBoolean();
        var observer=new PreparedCohortService.AfterTick(){
            PreparedCohortService.TicketedWorld owner;
            public void worldOpened(PreparedCohortService.TicketedWorld value)throws java.io.IOException{
                owner=value;owner.bindFunctionRunner(ignored->{});owner.setGameRule("spawn_mobs",0);owner.setGameRule("random_tick_speed",0);
            }
            public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players){
                if(players.size()==(preferred?2:1)&&StockProductionBirthStatsFixture.held(owner))ready.set(true);
                if(ready.get()&&StockProductionBirthStatsFixture.babies(owner)==1){
                    baby.set(true);rate.setFrozen(true);
                }
                return !stop.get();
            }
        };
        var pub=new LiveBlockPublications();var factory=LocatorStockWorldFixture.factory(assets,registry,pub,rate);
        var status=new WireServer.Status(2,0,"stock birth stats",List.of(),Optional.empty(),true,"");
        var authority=java.security.KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic();var chat=new PreparedCohortService.ChatPolicy(List.of(authority),100,100);
        try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2);
            var service=Executors.newSingleThreadExecutor()){
            final var address=listener.boundAddress();
            var drive=service.submit(()->PreparedCohortService.runWithTicketedWorld(listener,root,registry,
                    (n,digest,ip)->List.of(A,B).stream().filter(p->p.name().equals(n)).findFirst(),policy,
                    (ack,placed)->new PreparedJoinPresentation.OwnerView(status,0,2,0,rate.snapshot(),recipes,effects,
                            new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                    observer,factory,pub,chat));
            try(var as=new Socket();var bs=new Socket()){
                var a=preferred?join(as,address,A):null;var b=join(bs,address,B);
                SavedWorldTcpAdmissionTest.until(ready::get);check(!baby.get(),"frozen pre-birth state");
                if(a!=null)expectInitial(a,7);expectInitial(b,13);
                rate.setFrozen(false);
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
                while(!baby.get()&&System.nanoTime()<deadline&&!drive.isDone())Thread.sleep(10);
                check(baby.get(),"physical stock birth did not occur");
                var expected=List.of(new PlayStatsPackets.Stat(PlayStatsPackets.Kind.CUSTOM,34,preferred?8:14));
                var selected=requestStats(preferred?a:b);
                check(selected.equals(expected),"actual native breeding stat missing/wrong: "+selected+" expected "+expected);
                if(a!=null)check(requestStats(b).stream().noneMatch(s->s.kind()==PlayStatsPackets.Kind.CUSTOM&&s.valueId()==34),"secondary recipient was incorrectly awarded");
                check(requestStats(preferred?a:b).stream().noneMatch(s->s.kind()==PlayStatsPackets.Kind.CUSTOM&&s.valueId()==34),"duplicate selected award");
                stop.set(true);if(a!=null)drain(a);drain(b);
            }finally{stop.set(true);var result=drive.get(30,TimeUnit.SECONDS);
                check(result.exits().size()==(preferred?2:1)&&result.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"unhealthy actual cohort "+result.exits());}
        }
    }
    private static SavedWorldTcpAdmissionTest.Client join(Socket socket,InetSocketAddress address,LoginPackets.Profile profile)throws Exception{
        socket.connect(address);socket.setSoTimeout(15000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
        c.configure(profile,address.getPort(),profile.id(),SERVER,false);
        check(Arrays.equals(ConfigurationPackets.finish(),c.read()),"finish");c.send(ConfigurationPackets.acceptedFinish());
        for(int i=0;i<512;i++){
            byte[] p=c.read();switch(name(p)){
                case "player_position"->{SavedWorldTcpAdmissionTest.ack(c,PlayJoinBootstrap.readPosition(p));c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));}
                case "chunk_batch_finished"->{c.send(PlayWorldPackets.writeBatchAcknowledged(30));return c;}
                default->{}
            }
        }
        throw new AssertionError("missing chunk batch");
    }
    private static void expectInitial(SavedWorldTcpAdmissionTest.Client c,int value)throws Exception{
        check(requestStats(c).contains(new PlayStatsPackets.Stat(PlayStatsPackets.Kind.CUSTOM,34,value)),"initial verified player's saved stat");
    }
    private static List<PlayStatsPackets.Stat> requestStats(SavedWorldTcpAdmissionTest.Client c)throws Exception{
        c.send(PlayRespawnPackets.writeClientCommand(PlayRespawnPackets.ClientCommand.REQUEST_STATS));
        for(int i=0;i<1024;i++){
            var p=c.read();
            if(name(p).equals("award_stats"))return PlayStatsPackets.readAward(p).stats().stream()
                    .filter(s->s.kind()==PlayStatsPackets.Kind.CUSTOM&&s.valueId()==34).toList();
        }
        throw new AssertionError("statistics packet missing");
    }
    private static String name(byte[] p)throws Exception{return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt());}
    private static void drain(SavedWorldTcpAdmissionTest.Client c)throws Exception{for(int i=0;i<1024;i++)if(c.next()==null)return;throw new AssertionError("did not drain");}
}
