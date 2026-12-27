package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.runtime.*;
import calcite.game.PlayDiggingBinding;
import calcite.test.StandaloneSkip;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.net.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Actual encrypted Playing roster flows into the stock factory's saved arrow/shrieker receiver. */
public final class StockProductionShriekerRosterTcpTest {
    private static final UUID SERVER=new UUID(1753,603);
    private static final LoginPackets.Profile PLAYER=new LoginPackets.Profile(StockProductionShriekerRosterFixture.PLAYER,"Alex",List.of());
    private static final String DIM=StockProductionShriekerRosterFixture.DIM;
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(path==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(path),temp=Files.createTempDirectory("stock-production-shrieker-tcp");
        try{
            Path root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);StockProductionShriekerRosterFixture.prepare(root,false);
            var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            saves.save(PLAYER.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("playerGameType",new IntTag(1))),DIM,
                    new SavedPlayerPosition.Position(.5,64,.5),new SavedPlayerPosition.Rotation(0,0)));
            exercise(root,assets,PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin")));
            StockProductionShriekerRosterFixture.physicalPositive(root);
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("actual encrypted TCP playing roster → cold physical expiring arrow → ordinary sensor freq2/power8 → native tendrils → exact shriek 3007, physical arrow gone and receiver saved");
    }
    private static void exercise(Path root,Path assets,PinnedVanillaRegistrySnapshot registry)throws Exception{
        var rate=new TickRate();rate.setFrozen(true);rate.tick();
        var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),
                new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("shrieker-roster-fixture",SERVER,32,true,rate,()->17L,2,1200,Duration.ofSeconds(8));
        var stop=new AtomicBoolean();var ready=new AtomicBoolean();var observed=new AtomicInteger();var sawCandidate=new AtomicBoolean();
        var observer=new PreparedCohortService.AfterTick(){
            PreparedCohortService.TicketedWorld owner;
            public void worldOpened(PreparedCohortService.TicketedWorld value)throws java.io.IOException{
                owner=value;owner.bindFunctionRunner(ignored->{});owner.setGameRule("spawn_mobs",0);owner.setGameRule("random_tick_speed",0);
            }
            public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players){
                if(players.size()==1&&StockProductionShriekerRosterFixture.held(owner)){
                    if(ready.compareAndSet(false,true)){rate.setFrozen(false);}
                    try{
                        int mark=StockProductionShriekerRosterFixture.positiveObservation(owner);
                        if(mark==1)sawCandidate.set(true);
                        if(mark==2){observed.set(2);rate.setFrozen(true);}
                    }catch(Exception failure){throw new IllegalStateException(failure);}
                }
                return !stop.get();
            }
        };
        var pub=new LiveBlockPublications();var factory=LocatorStockWorldFixture.factory(assets,registry,pub,rate);
        var current=new WireServer.Status(1,0,"shrieker roster fixture",List.of(),Optional.empty(),true,"");
        var authority=java.security.KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic();
        var chat=new PreparedCohortService.ChatPolicy(List.of(authority),100,100);
        try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2);
            var service=Executors.newSingleThreadExecutor()){
            var address=listener.boundAddress();
            var drive=service.submit(()->PreparedCohortService.runWithTicketedWorld(listener,root,registry,
                    (n,digest,ip)->n.equals(PLAYER.name())?Optional.of(PLAYER):Optional.empty(),policy,
                    (ack,placed)->new PreparedJoinPresentation.OwnerView(current,0,2,0,rate.snapshot(),recipes,effects,
                            new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,
                            Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),observer,factory,pub,chat));
            try(var socket=new Socket()){
                socket.connect(address);socket.setSoTimeout(3000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
                c.configure(PLAYER,address.getPort(),PLAYER.id(),SERVER,false);
                check(Arrays.equals(ConfigurationPackets.finish(),c.read()),"configuration finished");c.send(ConfigurationPackets.acceptedFinish());
                boolean heard=false,joined=false;
                var expected=PlayDiggingBinding.levelEvent(3007,StockProductionShriekerRosterFixture.SHRIEKER,0,false);
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
                while(System.nanoTime()<deadline&&!heard&&!drive.isDone()){
                    byte[] p;try{p=c.read();}catch(SocketTimeoutException retry){continue;}
                    switch(name(p)){
                        case "player_position"->{SavedWorldTcpAdmissionTest.ack(c,PlayJoinBootstrap.readPosition(p));c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));}
                        case "chunk_batch_finished"->{c.send(PlayWorldPackets.writeBatchAcknowledged(30));joined=true;}
                        case "keep_alive"->{}
                        default->{}
                    }
                    if(Arrays.equals(expected,p))heard=true;
                }
                while(heard&&observed.get()!=2&&System.nanoTime()<deadline&&!drive.isDone())Thread.sleep(2);
                check(joined&&ready.get()&&sawCandidate.get()&&observed.get()==2&&heard,
                        "actual roster shrieker not received: joined="+joined+" ready="+ready+" candidate="+sawCandidate+" state="+observed+" wire="+heard);
                stop.set(true);for(int i=0;i<512;i++)if(c.next()==null)break;
            }finally{stop.set(true);var result=drive.get(30,TimeUnit.SECONDS);
                check(result.exits().size()==1&&result.exits().getFirst().saved()&&result.exits().getFirst().failure().isEmpty(),"unhealthy actual cohort "+result.exits());}
        }
    }
    private static String name(byte[] p)throws Exception{return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt());}
}
