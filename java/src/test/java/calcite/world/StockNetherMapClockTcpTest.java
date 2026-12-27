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

/** Actual held saved Nether map consumes the existing stock authoritative game-time owner. */
public final class StockNetherMapClockTcpTest {
    private static final UUID SERVER=new UUID(1791,801);
    private static final LoginPackets.Profile A=new LoginPackets.Profile(new UUID(1791,802),"Alex",List.of()),
            B=new LoginPackets.Profile(new UUID(1791,803),"Steve",List.of());
    private static final String DIM="minecraft:the_nether";
    public static final long START=12345L;
    private static final byte[] RASTER=new byte[128*128];
    static{for(int i=0;i<RASTER.length;i++)RASTER[i]=(byte)(i*73+11);}
    private static int rotation(long time){int step=(int)(time/10);return ((step*step*34187121+step*121)>>15)&15;}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    public static void savedTime(Path root,long time)throws Exception{
        LevelData metadata;try(var save=SavedWorldStart.open(root)){metadata=save.metadata();}
        LevelDatFile.saveCurrent(root,metadata.withTime(time),System.currentTimeMillis());
    }
    private static Path prepare(Path root)throws Exception{
        savedTime(root,START);
        var dir=Files.createDirectories(root.resolve("dimensions/minecraft/the_nether/region"));
        var reg=VanillaWorldRegistries.v26_4_1().blockStates();var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,reg.size(),0);
        int floor=reg.decode(new StringTag("minecraft:netherrack"));for(int x=0;x<16;x++)for(int z=0;z<16;z++)palette.set(x,15,z,floor);
        var section=ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,reg,palette);
        for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++){
            var at=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(at,0).withSection(section);
            var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
            f.put("block_entities",new ListTag(0,List.of()));
            try(var file=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),false)){doc.withTag(new CompoundTag(f)).writeTo(file,AnvilCompression.DEFLATE,1);}
        }
        var map=new StockMapScaling.MapData(DIM,0,0,0,true,true,true,new StockMapScaling.SavedContents(new ByteArrayTag(RASTER),null,null,null));
        var path=Files.createDirectories(root.resolve("data/minecraft/maps")).resolve("7.dat");
        Files.write(path,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",map.packedData()))))));
        var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        for(var p:List.of(A,B)){
            var f=new LinkedHashMap<String,Tag>();f.put("playerGameType",new IntTag(1));f.put("SelectedItemSlot",new IntTag(0));
            if(p.equals(A))f.put("Inventory",new ListTag(10,List.of(new CompoundTag(Map.of("Slot",new ByteTag((byte)0),"id",new StringTag("minecraft:filled_map"),
                    "count",new IntTag(1),"components",new CompoundTag(Map.of("minecraft:map_id",new IntTag(7))))))));
            saves.save(p.id(),PlayerSaveFiles.withPose(new CompoundTag(f),DIM,
                    new SavedPlayerPosition.Position(p.equals(A)?.5:2.5,64,.5),new SavedPlayerPosition.Rotation(123,0)));
        }
        return path;
    }
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(path==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(path),temp=Files.createTempDirectory("nether-map-clock-tcp");
        try{
            Path world=temp.resolve("world");StockWorldInitializer.createFlat(world,assets,42);Path saved=prepare(world);
            byte[] original=Files.readAllBytes(saved);
            exercise(world,assets,PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin")));
            check(Arrays.equals(original,Files.readAllBytes(saved)),"locked physical raster changed");
            try(var cold=SavedWorldStart.open(world)){eq(cold.metadata().time(),START+20,"cold saved owner time");}
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("actual encrypted stock Nether map: frozen saved game time12345 full raster and native marker,20 normal turns to12365 marker-only delta, nearby nonholder receives no maps, two drained saves/cold clock and unchanged raster");
    }
    private static void exercise(Path world,Path assets,PinnedVanillaRegistrySnapshot registry)throws Exception{
        var rate=new TickRate();rate.setFrozen(true);rate.tick();
        var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("nether-map-clock",SERVER,32,true,rate,()->17L,2,1200,Duration.ofSeconds(8));
        var stop=new AtomicBoolean();var peers=new AtomicInteger();var time=new AtomicLong();
        var observer=new PreparedCohortService.AfterTick(){
            PreparedCohortService.TicketedWorld owner;
            public void worldOpened(PreparedCohortService.TicketedWorld value)throws java.io.IOException{
                owner=value;owner.bindFunctionRunner(ignored->{});owner.setGameRule("spawn_mobs",0);
            }
            public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players){
                peers.set(players.size());time.set(owner.gameTime());return !stop.get();
            }
        };
        var pub=new LiveBlockPublications();var factory=LocatorStockWorldFixture.factory(assets,registry,pub,rate);
        var status=new WireServer.Status(2,0,"map time fixture",List.of(),Optional.empty(),true,"");
        var authority=java.security.KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic();var chat=new PreparedCohortService.ChatPolicy(List.of(authority),100,100);
        try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2);
            var service=Executors.newSingleThreadExecutor()){
            var address=listener.boundAddress();
            var drive=service.submit(()->PreparedCohortService.runWithTicketedWorld(listener,world,registry,
                    (n,digest,ip)->List.of(A,B).stream().filter(p->p.name().equals(n)).findFirst(),policy,
                    (ack,placed)->new PreparedJoinPresentation.OwnerView(status,0,2,0,rate.snapshot(),recipes,effects,
                            new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                    observer,factory,pub,chat));
            try(var sa=new Socket();var sb=new Socket()){
                var earlyA=new AtomicReference<PlayMapPackets.Update>();var earlyB=new AtomicReference<PlayMapPackets.Update>();
                var a=join(sa,address,A,earlyA);var b=join(sb,address,B,earlyB);SavedWorldTcpAdmissionTest.until(()->peers.get()==2);
                eq(time.get(),START,"frozen actual saved game time");check(earlyB.get()==null,"nonholder early map");
                var first=earlyA.get()!=null?earlyA.get():readMap(a);var expected=marker(START);eq(first.mapId(),7,"held map ID");eq(first.locked(),true,"locked map");
                eq(first.decorations().orElseThrow(),List.of(expected),"exact native frozen marker rotation/position");
                eq(first.patch().orElseThrow(),new PlayMapPackets.ColorPatch(0,0,128,128,RASTER),"exact full saved raster");
                check(rate.step(20),"frozen twenty-step command");
                SavedWorldTcpAdmissionTest.until(()->time.get()==START+20);
                check(expected.rotation()!=marker(START+20).rotation(),"fixture native marker must change");
                PlayMapPackets.Update last=null;for(int i=0;i<16;i++){
                    var next=readMap(a);eq(next.mapId(),7,"held map delta");eq(next.patch(),Optional.empty(),"locked map delta has no raster");
                    if(next.decorations().equals(Optional.of(List.of(marker(START+20))))){last=next;break;}
                }
                check(last!=null,"native final time rotation not delivered");
                // A second Playing peer at the same realm/area holds no map.
                // Drain its prior queued output; a holder's marker is not broadcast.
                sb.setSoTimeout(300);for(int i=0;i<512;i++){
                    try{var p=b.read();check(!name(p).equals("map_item_data"),"unrelated nonholder received map");}
                    catch(SocketTimeoutException done){break;}
                }
                stop.set(true);sa.setSoTimeout(15000);sb.setSoTimeout(15000);drain(a);drain(b);
            }finally{stop.set(true);var result=drive.get(30,TimeUnit.SECONDS);
                check(result.exits().size()==2&&result.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"unhealthy cohort "+result.exits());}
        }
    }
    private static PlayMapPackets.Decoration marker(long time){return new PlayMapPackets.Decoration(0,(byte)1,(byte)1,(byte)rotation(time),Optional.empty());}
    private static PlayMapPackets.Update readMap(SavedWorldTcpAdmissionTest.Client c)throws Exception{
        for(int i=0;i<1024;i++){var p=c.read();if(name(p).equals("map_item_data"))return PlayMapPackets.decode(p);keepAlive(c,p);}
        throw new AssertionError("held map packet absent");
    }
    private static SavedWorldTcpAdmissionTest.Client join(Socket socket,InetSocketAddress address,LoginPackets.Profile profile,AtomicReference<PlayMapPackets.Update> early)throws Exception{
        socket.connect(address);socket.setSoTimeout(15000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
        c.configure(profile,address.getPort(),profile.id(),SERVER,false);check(Arrays.equals(ConfigurationPackets.finish(),c.read()),"finish");c.send(ConfigurationPackets.acceptedFinish());
        for(int i=0;i<512;i++){
            var p=c.read();switch(name(p)){
                case "player_position"->{SavedWorldTcpAdmissionTest.ack(c,PlayJoinBootstrap.readPosition(p));c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));}
                case "chunk_batch_finished"->{c.send(PlayWorldPackets.writeBatchAcknowledged(30));return c;}
                case "map_item_data"->early.compareAndSet(null,PlayMapPackets.decode(p));
                default->keepAlive(c,p);
            }
        }
        throw new AssertionError("missing chunk batch");
    }
    private static void keepAlive(SavedWorldTcpAdmissionTest.Client c,byte[] p)throws Exception{
        if(name(p).equals("keep_alive"))c.send(ConnectionPackets.keepAlive(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.SERVERBOUND,
                ConnectionPackets.readKeepAlive(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,p)));
    }
    private static String name(byte[] p)throws Exception{return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt());}
    private static void drain(SavedWorldTcpAdmissionTest.Client c)throws Exception{for(int i=0;i<1024;i++)if(c.next()==null)return;throw new AssertionError("did not drain");}
}
