package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.config.*;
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

/** Production stock factory, ordinary encrypted existing-client view and real ACK credit. */
public final class StockChunkSendRateTcpTest {
    static final UUID SERVER=new UUID(270,272);
    static final LoginPackets.Profile PLAYER=new LoginPackets.Profile(new UUID(270,1),"Alex",List.of());
    static final String DIM="minecraft:the_nether";
    static final ChunkPos CENTER=new ChunkPos(0,0);
    static final List<ChunkPos> VIEW=new PlayerChunkView.View(CENTER,2).chunks();
    static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    static PlayerChunkView.Rate rate(String text){return StockChunkSendSettings.load(OrderedProperties.parse(text));}
    static String name(byte[] p)throws Exception{return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt());}
    public static void main(String[] args)throws Exception{
        check(rate("").equals(new PlayerChunkView.Rate(0,1f,4f,8)),"native defaults");
        check(rate("chunk-send-cap=-1\nchunk-send-multiplier=0.0\nchunk-send-boost=1000\nchunk-send-batches=99")
                .equals(new PlayerChunkView.Rate(0,.1f,64f,8)),"native bounds");
        check(rate("chunk-send-cap=bogus\nchunk-send-multiplier=NaN\nchunk-send-boost=no\nchunk-send-batches=0")
                .equals(new PlayerChunkView.Rate(0,1f,4f,1)),"native fallback");
        String conf=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(conf==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(conf),tmp=Files.createTempDirectory("stock-chunk-send-rate-tcp");
        try{
            Path root=tmp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);fill(root);
            var players=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            players.save(PLAYER.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("playerGameType",new IntTag(1))),DIM,
                    new SavedPlayerPosition.Position(.5,64,.5),new SavedPlayerPosition.Rotation(0,0)));
            var capture=exercise(root,assets,PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin")));
            var feed=SavedChunkFeed.vanilla(root.resolve("dimensions/minecraft/the_nether/region"),
                    new SavedChunkFeed.Dimension(0,16,false),(at,tag)->Optional.empty());
            var digest=java.security.MessageDigest.getInstance("SHA-256");
            int bytes=0;
            for(var at:VIEW){
                byte[] cold=feed.read(at).orElseThrow().encode(),live=capture.packet(at);
                check(Arrays.equals(cold,live),"cold actual encoded FULL differs "+at);bytes+=cold.length;digest.update(cold);
            }
            System.out.println("actual configured encrypted stock sender, pre-ACK one batch, 8+2 then one credited batch, ten ACKs in one accepted burst, 49 unique physical chunks "+bytes+" bytes, SHA256 "+HexFormat.of().formatHex(digest.digest()));
        }finally{try(var files=Files.walk(tmp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    private static void fill(Path world)throws Exception{
        var region=Files.createDirectories(world.resolve("dimensions/minecraft/the_nether/region"));
        var blocks=VanillaWorldRegistries.v26_4_1().blockStates();
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,blocks.size(),0);
        int stone=blocks.decode(new StringTag("minecraft:netherrack"));
        for(int x=0;x<16;x++)for(int z=0;z<16;z++)palette.set(x,15,z,stone);
        var floor=ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,blocks,palette);
        for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++){
            var at=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(at,0).withSection(floor);
            var data=new LinkedHashMap<>(doc.tag().children());data.put("isLightOn",new ByteTag((byte)1));
            try(var file=AnvilRegionFile.open(region,at.regionX(),at.regionZ(),false)){
                doc.withTag(new CompoundTag(data)).writeTo(file,AnvilCompression.DEFLATE,17);
            }
        }
    }
    private static final class Capture {
        final Map<ChunkPos,byte[]> chunks=new HashMap<>();
        final List<Integer> sizes=new ArrayList<>();
        List<ChunkPos> current;
        synchronized void observe(byte[] p)throws Exception{
            switch(name(p)){
                case "chunk_batch_start"->{check(current==null,"nested chunk batch");current=new ArrayList<>();}
                case "level_chunk_with_light"->{
                    check(current!=null,"chunk outside batch");
                    var at=ChunkPacket.decode(p).position();check(VIEW.contains(at),"unexpected viewport chunk");
                    check(chunks.putIfAbsent(at,p)==null,"duplicate chunk "+at);current.add(at);
                }
                case "chunk_batch_finished"->{
                    check(current!=null&&PlayWorldPackets.readBatchFinish(p)==current.size()&&!current.isEmpty(),"bad batch finish");
                    sizes.add(current.size());current=null;
                }
                case "forget_level_chunk"->throw new AssertionError("stationary peer forgot a chunk");
                default->{}
            }
        }
        synchronized List<Integer> batches(){return List.copyOf(sizes);}
        synchronized int distinct(){return chunks.size();}
        synchronized byte[] packet(ChunkPos at){return chunks.get(at);}
    }
    private static Capture exercise(Path root,Path assets,PinnedVanillaRegistrySnapshot registry)throws Exception{
        var rate=new TickRate();rate.setRate(40);
        var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("chunk-rate",SERVER,32,true,rate,()->17L,2,2000,Duration.ofSeconds(8));
        var stop=new AtomicBoolean();var allReady=new AtomicBoolean();var tick=new AtomicLong();
        var observer=new PreparedCohortService.AfterTick(){
            PreparedCohortService.TicketedWorld owner;
            public void worldOpened(PreparedCohortService.TicketedWorld value)throws java.io.IOException{
                owner=value;owner.bindFunctionRunner(ignored->{});owner.setGameRule("spawn_mobs",0);
                owner.setGameRule("random_tick_speed",0);owner.setGameRule("advance_weather",0);
            }
            public boolean continuePlaying(long now,List<PreparedCohortService.Player> peers)throws java.io.IOException{
                tick.set(now);
                if(!peers.isEmpty()&&VIEW.stream().allMatch(owner.level(DIM)::fullResident))allReady.set(true);
                return !stop.get();
            }
        };
        var properties=OrderedProperties.parse("chunk-workers=2\nchunk-send-cap=12\nchunk-send-multiplier=1.5\nchunk-send-boost=4\nchunk-send-batches=8");
        var out=new LiveBlockPublications();var factory=LocatorStockWorldFixture.configuredFactory(assets,registry,out,rate,properties);
        var status=new WireServer.Status(1,0,"stock chunk rate fixture");var capture=new Capture();
        try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2);
            var service=Executors.newSingleThreadExecutor();var reader=Executors.newSingleThreadExecutor()){
            var address=listener.boundAddress();
            var drive=service.submit(()->PreparedCohortService.runWithTicketedWorld(listener,root,registry,
                    (n,digest,ip)->n.equals(PLAYER.name())?Optional.of(PLAYER):Optional.empty(),policy,
                    (ack,placed)->new PreparedJoinPresentation.OwnerView(status,2,2,0,rate.snapshot(),recipes,effects,
                            new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,
                            Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                    observer,factory,out));
            try(var socket=new Socket()){
                socket.connect(address);socket.setSoTimeout(20000);var peer=new SavedWorldTcpAdmissionTest.Client(socket);
                peer.configure(PLAYER,address.getPort(),PLAYER.id(),SERVER,false);
                check(Arrays.equals(peer.read(),ConfigurationPackets.finish()),"configuration finish");peer.send(ConfigurationPackets.acceptedFinish());
                for(int i=0;i<700&&capture.batches().isEmpty();i++){
                    byte[] p=peer.read();capture.observe(p);
                    if(name(p).equals("player_position")){
                        SavedWorldTcpAdmissionTest.ack(peer,PlayJoinBootstrap.readPosition(p));
                        peer.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
                    }
                }
                check(capture.batches().size()==1&&capture.batches().getFirst()<=12,"pre-ACK batch cap");
                var drain=reader.submit(()->{for(byte[] p;(p=peer.next())!=null;)capture.observe(p);return null;});
                SavedWorldTcpAdmissionTest.until(allReady::get);
                long began=tick.get();SavedWorldTcpAdmissionTest.until(()->tick.get()>=began+8);
                check(capture.batches().size()==1,"pre-ACK window exceeded one");
                int first=capture.distinct();
                peer.send(PlayWorldPackets.writeBatchAcknowledged(2f));
                SavedWorldTcpAdmissionTest.until(()->capture.batches().size()>=11);
                check(capture.batches().subList(1,11).equals(List.of(2,2,2,2,1,1,1,1,6,6)),
                        "native boosted twelve / eight then two batches: "+capture.batches());
                check(capture.distinct()==first+24,"post-ACK quota");
                long saturated=tick.get();SavedWorldTcpAdmissionTest.until(()->tick.get()>=saturated+8);
                check(capture.batches().size()==11,"post-ACK window exceeded ten");
                // One received acknowledgement replenishes exactly one wire batch while other nine stay outstanding.
                peer.send(PlayWorldPackets.writeBatchAcknowledged(2f));
                SavedWorldTcpAdmissionTest.until(()->capture.batches().size()>=12);
                check(capture.batches().get(11)==12,"single ACK credit incorrectly split/lost");
                long next=tick.get();SavedWorldTcpAdmissionTest.until(()->tick.get()>=next+6);
                check(capture.batches().size()==12,"single ACK opened extra slots");
                // Ten batch returns are all backed by the ten outstanding
                // transport-accepted batches. This legitimate burst used to
                // overflow the ordinary eight-frame ingress queue.
                peer.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
                for(int i=0;i<10;i++)peer.send(PlayWorldPackets.writeBatchAcknowledged(2f));
                SavedWorldTcpAdmissionTest.until(()->capture.batches().stream().mapToInt(Integer::intValue).sum()==VIEW.size());
                check(capture.batches().stream().mapToInt(Integer::intValue).sum()==49,"chunk credit/sent total");
                stop.set(true);drain.get(20,TimeUnit.SECONDS);
            }finally{
                stop.set(true);var result=drive.get(30,TimeUnit.SECONDS);
                check(result.exits().size()==1&&result.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"unhealthy stock client "+result.exits());
            }
        }
        return capture;
    }
}
