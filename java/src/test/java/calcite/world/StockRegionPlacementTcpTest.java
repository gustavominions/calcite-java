package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.runtime.*;
import calcite.test.StandaloneSkip;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;
import java.net.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Actual stock cohort publishes existing ticket/player placement for prior-barrier JFR diagnostics only. */
public final class StockRegionPlacementTcpTest {
    private static final UUID SERVER=new UUID(1800,701);
    private static final LoginPackets.Profile A=new LoginPackets.Profile(new UUID(1800,702),"Alex",List.of()),
            B=new LoginPackets.Profile(new UUID(1800,703),"Steve",List.of());
    private static final String OVER="minecraft:overworld",DIM="minecraft:the_nether";
    private static final ChunkPos ORIGIN=new ChunkPos(0,0),FAR=new ChunkPos(32,0);
    private static final RegionLayout.Ticket EXISTING=new RegionLayout.Ticket(0,0,0,1);
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void eq(Object a,Object b,String why){check(Objects.equals(a,b),why+": "+a+" != "+b);}
    private static CompoundTag forced(){return new CompoundTag(Map.of("tickets",new ListTag(10,List.of(StockTimedTicketFixture.row("minecraft:forced",31,ORIGIN,null)))));}
    private static void prepare(Path root)throws Exception{
        var states=VanillaWorldRegistries.v26_4_1().blockStates();
        for(String dimension:List.of(OVER,DIM)){
            var dir=Files.createDirectories(root.resolve("dimensions/minecraft/"+dimension.substring(10)+"/region"));
            var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);
            int state=states.decode(new StringTag(dimension.equals(OVER)?"minecraft:stone":"minecraft:netherrack"));
            for(int x=0;x<16;x++)for(int z=0;z<16;z++)floor.set(x,15,z,state);
            var section=ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,states,floor);
            for(var center:dimension.equals(OVER)?List.of(ORIGIN):List.of(ORIGIN,FAR))
                for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++){
                    var at=new ChunkPos(center.x()+x,center.z()+z);
                    var doc=ChunkNbtDocument.createFull(at,dimension.equals(OVER)?-4:0).withSection(section);
                    var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));f.put("block_entities",new ListTag(0,List.of()));
                    try(var file=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),false)){doc.withTag(new CompoundTag(f)).writeTo(file,AnvilCompression.DEFLATE,1);}
                }
        }
        Path tickets=root.resolve(StockTimedTicketFixture.key(OVER));
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(tickets),forced(),ignored->{});
        var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        for(var p:List.of(A,B))saves.save(p.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("playerGameType",new IntTag(1))),DIM,
                new SavedPlayerPosition.Position(p.equals(A)?.5:512.5,64,.5),new SavedPlayerPosition.Rotation(0,0)));
    }
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(path==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(path),tmp=Files.createTempDirectory("stock-region-placement-tcp");
        try{
            Path root=tmp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);prepare(root);Path file=tmp.resolve("placement.jfr");
            List<Integer> previous;
            try(var recording=new Recording()){
                recording.enable("calcite.TickPhase").withThreshold(Duration.ZERO).withoutStackTrace();recording.start();
                previous=exercise(root,assets,PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin")));
                recording.stop();recording.dump(file);
            }
            var events=RecordingFile.readAllEvents(file).stream().filter(e->e.getEventType().getName().equals("calcite.TickPhase")).toList();
            var worlds=events.stream().filter(e->e.getString("phase").equals("world")).map(e->e.getInt("splitEligibleDimensions")).toList();
            var expected=new ArrayList<Integer>();expected.add(0);expected.addAll(previous.subList(0,previous.size()-1));
            eq(worlds,expected,"actual JFR prior-barrier split eligibility");
            check(worlds.contains(1)&&worlds.getLast()==0,"split pair then retirement not observed");
            check(events.stream().filter(e->!e.getString("phase").equals("world")).allMatch(e->e.getInt("splitEligibleDimensions")==-1),"non-world diagnostic must remain absent");
            try(var raw=Files.newInputStream(root.resolve(StockTimedTicketFixture.key(OVER)))){eq(((CompoundTag)NbtCodec.readCompressedNamed(raw,NbtCodec.DEFAULT_LIMITS).tag()).children().get("data"),forced(),"existing physical forced ticket unchanged");}
            System.out.println("actual encrypted stock placement: two far Nether players, one physical Overworld forced anchor, "+worlds.size()+" exact prior-barrier JFR world diagnostics (0→1→0); owner remains whole,2 drained saves/ticket unchanged");
        }finally{try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static List<Integer> exercise(Path root,Path assets,PinnedVanillaRegistrySnapshot registry)throws Exception{
        var rate=new TickRate();var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("region-layout-fixture",SERVER,32,true,rate,()->17L,2,1200,Duration.ofSeconds(8));
        var stop=new AtomicBoolean();var split=new AtomicInteger();var retired=new AtomicInteger();var observations=new ArrayList<Integer>();
        var observer=new PreparedCohortService.AfterTick(){
            PreparedCohortService.TicketedWorld owner;
            final RegionLayout layout=new RegionLayout();
            public void worldOpened(PreparedCohortService.TicketedWorld value)throws java.io.IOException{
                owner=value;owner.bindFunctionRunner(ignored->{});owner.setGameRule("spawn_mobs",0);owner.setGameRule("random_tick_speed",0);
            }
            public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players){
                var placement=owner.regionPlacement();layout.update(placement.players(),placement.tickets());
                int actual=layout.snapshot().splitEligibleDimensions();observations.add(actual);
                if(players.size()==2&&placement.players().size()==2){
                    for(var p:players){
                        var row=placement.players().stream().filter(v->v.id()==p.entity()).findFirst().orElseThrow();
                        eq(row.dim(),2,"actual owner Nether realm index");eq(row.x(),p.id().equals(A.id())?0:32,"actual placed chunk");eq(row.z(),0,"actual placed z");
                    }
                    check(placement.tickets().contains(EXISTING),"actual existing Overworld forced anchor absent");
                    eq(actual,1,"two real far Nether anchors split eligible");split.incrementAndGet();
                }
                if(split.get()>3&&players.size()==1&&placement.players().size()==1){
                    eq(actual,0,"retired peer no longer split");check(placement.tickets().contains(EXISTING),"existing anchor lost");retired.incrementAndGet();
                }
                return !stop.get();
            }
        };
        var pub=new LiveBlockPublications();var factory=LocatorStockWorldFixture.factory(assets,registry,pub,rate);
        var status=new WireServer.Status(2,0,"layout fixture",List.of(),Optional.empty(),true,"");
        var authority=java.security.KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic();var chat=new PreparedCohortService.ChatPolicy(List.of(authority),100,100);
        try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2);
            var service=Executors.newSingleThreadExecutor()){
            var address=listener.boundAddress();
            var drive=service.submit(()->PreparedCohortService.runWithTicketedWorld(listener,root,registry,
                    (n,digest,ip)->List.of(A,B).stream().filter(p->p.name().equals(n)).findFirst(),policy,
                    (ack,placed)->new PreparedJoinPresentation.OwnerView(status,0,2,0,rate.snapshot(),recipes,effects,
                            new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                    observer,factory,pub,chat));
            try(var sa=new Socket();var sb=new Socket()){
                var a=join(sa,address,A);var b=join(sb,address,B);
                SavedWorldTcpAdmissionTest.until(()->split.get()>3);
                sb.shutdownOutput();drain(b);
                SavedWorldTcpAdmissionTest.until(()->retired.get()>3);
                stop.set(true);drain(a);
            }finally{stop.set(true);var result=drive.get(30,TimeUnit.SECONDS);
                check(result.exits().size()==2&&result.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"unhealthy actual cohort "+result.exits());}
        }
        return List.copyOf(observations);
    }
    private static SavedWorldTcpAdmissionTest.Client join(Socket socket,InetSocketAddress address,LoginPackets.Profile profile)throws Exception{
        socket.connect(address);socket.setSoTimeout(15000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
        c.configure(profile,address.getPort(),profile.id(),SERVER,false);
        check(Arrays.equals(ConfigurationPackets.finish(),c.read()),"finish");c.send(ConfigurationPackets.acceptedFinish());
        for(int i=0;i<512;i++){
            var p=c.read();switch(name(p)){
                case "player_position"->{SavedWorldTcpAdmissionTest.ack(c,PlayJoinBootstrap.readPosition(p));c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));}
                case "chunk_batch_finished"->{c.send(PlayWorldPackets.writeBatchAcknowledged(30));return c;}
                default->{}
            }
        }
        throw new AssertionError("missing chunk batch");
    }
    private static String name(byte[] p)throws Exception{return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt());}
    private static void drain(SavedWorldTcpAdmissionTest.Client c)throws Exception{for(int i=0;i<1024;i++)if(c.next()==null)return;throw new AssertionError("did not drain");}
}
