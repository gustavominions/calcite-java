package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.runtime.*;
import calcite.game.PlayerPose;
import calcite.test.StandaloneSkip;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.net.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Real ordinary stock bed completion drives the pinned default wake marker. */
public final class StockSleepClockTcpTest {
    private static final UUID SERVER=new UUID(574,800);
    private static final LoginPackets.Profile PLAYER=new LoginPackets.Profile(new UUID(574,801),"Alex",List.of());
    private static final String OVER="minecraft:overworld",CLOCK="minecraft:overworld";
    private static final BlockPos HEAD=new BlockPos(2,64,1),FOOT=new BlockPos(2,64,2);
    private static final ChunkPos C=new ChunkPos(0,0);
    private static final long NIGHT=13000,MORNING=24000;
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void eq(Object a,Object b,String why){check(Objects.equals(a,b),why+": "+a+" != "+b);}
    private static int bed(String part){return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:red_bed"),
            "properties",new CompoundTag(Map.of("part",new StringTag(part),"facing",new StringTag("north"),"occupied",new StringTag("false"))))));}
    private static void prepare(Path root)throws Exception{
        var dir=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/region"));var states=REG.blockStates();
        var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);
        for(int x=0;x<16;x++)for(int z=0;z<16;z++)floor.set(x,15,z,states.decode(new StringTag("minecraft:stone")));
        var section=ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,states,floor);
        for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++){
            var at=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(at,-4).withSection(section);
            if(at.equals(C)){
                var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);
                blocks.set(HEAD.x(),0,HEAD.z(),bed("head"));blocks.set(FOOT.x(),0,FOOT.z(),bed("foot"));
                doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,states,blocks));
            }
            var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));f.put("block_entities",new ListTag(0,List.of()));
            try(var file=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),false)){doc.withTag(new CompoundTag(f)).writeTo(file,AnvilCompression.DEFLATE,1);}
        }
        new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC()).save(PLAYER.id(),PlayerSaveFiles.withPose(
                new CompoundTag(Map.of("playerGameType",new IntTag(1))),OVER,new SavedPlayerPosition.Position(.5,64,1.5),new SavedPlayerPosition.Rotation(-90,0)));
    }
    private static void physical(Path root,boolean advance)throws Exception{
        try(var saved=SavedWorldStart.open(root)){
            var clock=saved.stockClockStart().clocks().global().clocks().stream().filter(c->c.name().equals(CLOCK)).findFirst().orElseThrow();
            eq(clock.totalTicks(),advance?MORNING:NIGHT,"physical saved clock");eq(clock.paused(),true,"physical clock pause retained");
        }
        try(var region=AnvilRegionFile.openReadOnly(root.resolve("dimensions/minecraft/overworld/region"),0,0)){
            var data=ChunkNbtDocument.readFrom(region,C).orElseThrow().section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
            eq(data.get(HEAD.x(),0,HEAD.z()),bed("head"),"physical bed head unoccupied");eq(data.get(FOOT.x(),0,FOOT.z()),bed("foot"),"physical bed foot unoccupied");
        }
    }
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(path==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(path),tmp=Files.createTempDirectory("stock-sleep-clock-tcp");
        try{
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            for(boolean advance:List.of(true,false)){
                Path world=tmp.resolve(advance?"advance":"no-advance");StockWorldInitializer.createFlat(world,assets,42);prepare(world);
                exercise(world,assets,registry,advance);physical(world,advance);
            }
        }finally{try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("actual encrypted stock bed sleep: active player 100-turn wake on paused clock, native wake marker13000→24000 when permitted, advance_time=false retains13000; physical both bed halves and paused saved clocks,2 healthy saves");
    }
    private static void exercise(Path root,Path assets,PinnedVanillaRegistrySnapshot registry,boolean advance)throws Exception{
        var rate=new TickRate();rate.setRate(40);
        var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("sleep-clock-fixture",SERVER,32,true,rate,()->17L,2,2000,Duration.ofSeconds(8));
        var stop=new AtomicBoolean();var asleep=new AtomicBoolean();var awake=new AtomicBoolean();var frozenTime=new AtomicLong();var sleepTurns=new AtomicInteger();
        var observer=new PreparedCohortService.AfterTick(){
            PreparedCohortService.TicketedWorld owner;
            public void worldOpened(PreparedCohortService.TicketedWorld value)throws java.io.IOException{
                owner=value;owner.bindFunctionRunner(ignored->{});owner.setGameRule("spawn_mobs",0);owner.setGameRule("random_tick_speed",0);
                owner.changeClock(CLOCK,false,(int)NIGHT);owner.pauseClock(CLOCK,true);owner.setGameRule("advance_time",advance?1:0);
            }
            public int operatorLevel(UUID id){return id.equals(PLAYER.id())?2:0;}
            public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players){
                try{
                    if(players.size()==1){
                        var p=players.getFirst();var clock=owner.commandClock(OVER,CLOCK,false).orElseThrow();
                        eq(clock.paused(),true,"explicit paused source clock");
                        if(p.motion().profile().body().pose()==PlayerPose.SLEEPING){asleep.set(true);sleepTurns.incrementAndGet();}
                        else if(asleep.get()){frozenTime.set(clock.totalTicks());awake.set(true);}
                    }
                }catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}
                return !stop.get();
            }
        };
        var pub=new LiveBlockPublications();var factory=LocatorStockWorldFixture.factory(assets,registry,pub,rate);
        var status=new WireServer.Status(2,0,"sleep clock fixture",List.of(),Optional.empty(),true,"");
        var authority=java.security.KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic();var chat=new PreparedCohortService.ChatPolicy(List.of(authority),100,100);
        try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2);
            var service=Executors.newSingleThreadExecutor()){
            var address=listener.boundAddress();
            var drive=service.submit(()->PreparedCohortService.runWithTicketedWorld(listener,root,registry,
                    (n,digest,ip)->n.equals(PLAYER.name())?Optional.of(PLAYER):Optional.empty(),policy,
                    (ack,placed)->new PreparedJoinPresentation.OwnerView(status,2,2,0,rate.snapshot(),recipes,effects,
                            new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                    observer,factory,pub,chat));
            try(var socket=new Socket()){
                socket.connect(address);socket.setSoTimeout(10000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
                c.configure(PLAYER,address.getPort(),PLAYER.id(),SERVER,false);check(Arrays.equals(ConfigurationPackets.finish(),c.read()),"finish");c.send(ConfigurationPackets.acceptedFinish());
                for(int i=0;i<512;i++){
                    byte[] p=c.read();if(name(p).equals("player_position")){SavedWorldTcpAdmissionTest.ack(c,PlayJoinBootstrap.readPosition(p));c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));}
                    if(name(p).equals("chunk_batch_finished")){c.send(PlayWorldPackets.writeBatchAcknowledged(30));break;}
                }
                c.send(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0,HEAD.pack(),1,.5f,.5625f,.5f,false,false,1)));
                boolean sleepingWire=false,wakeWire=false,morningWire=false;
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
                while(System.nanoTime()<deadline&&!wakeWire&&!drive.isDone()){
                    byte[] p=c.read();switch(name(p)){
                        case "player_position"->{
                            var position=PlayJoinBootstrap.readPosition(p);SavedWorldTcpAdmissionTest.ack(c,position);
                            if(!sleepingWire)sleepingWire=true;else wakeWire=true;
                        }
                        case "set_time"->{var t=PlayLevelInfoPackets.readTime(p);if(t.clocks().stream().anyMatch(v->v.totalTicks()==MORNING&&v.rate()==0F))morningWire=true;}
                        case "keep_alive"->c.send(ConnectionPackets.keepAlive(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.SERVERBOUND,
                                ConnectionPackets.readKeepAlive(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,p)));
                        default->{}
                    }
                }
                while(wakeWire&&!awake.get()&&System.nanoTime()<deadline&&!drive.isDone())Thread.sleep(2);
                check(sleepingWire&&wakeWire&&asleep.get()&&awake.get()&&sleepTurns.get()>=99,"actual sleep/wake not witnessed, turns="+sleepTurns.get());
                eq(frozenTime.get(),advance?MORNING:NIGHT,"native marker vs advance_time rule");
                if(advance&&!morningWire)for(int i=0;i<512;i++){
                    byte[] p=c.read();if(name(p).equals("set_time")&&PlayLevelInfoPackets.readTime(p).clocks().stream().anyMatch(v->v.totalTicks()==MORNING&&v.rate()==0F)){morningWire=true;break;}
                }
                eq(morningWire,advance,"native paused clock update packet");
                stop.set(true);for(int i=0;i<1024;i++)if(c.next()==null)break;
            }finally{stop.set(true);var result=drive.get(30,TimeUnit.SECONDS);
                check(result.exits().size()==1&&result.exits().getFirst().saved()&&result.exits().getFirst().failure().isEmpty(),"unhealthy actual cohort "+result.exits());}
        }
    }
    private static String name(byte[] p)throws Exception{return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt());}
}
