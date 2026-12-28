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

/** Actual encrypted stock sender: the trusted local hook asks only its current peer's existing chunk. */
public final class StockChunkResendTcpTest {
    private static final UUID SERVER=new UUID(1796,703);
    private static final LoginPackets.Profile A=new LoginPackets.Profile(new UUID(1796,704),"Alex",List.of()),
            B=new LoginPackets.Profile(new UUID(1796,705),"Steve",List.of());
    private static final String OVER="minecraft:overworld";
    private static final ChunkPos C=new ChunkPos(0,0),FAR=new ChunkPos(100,100);
    private static final BlockPos TARGET=new BlockPos(3,64,3);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void eq(Object a,Object b,String why){check(Objects.equals(a,b),why+": "+a+" != "+b);}
    private static void bytes(byte[] a,byte[] b,String why){check(Arrays.equals(a,b),why);}
    private static String name(byte[] p)throws Exception{return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt());}
    private static void prepare(Path root)throws Exception{
        var dir=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/region"));var states=REG.blockStates();
        var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);
        int stone=states.decode(new StringTag("minecraft:stone"));
        for(int x=0;x<16;x++)for(int z=0;z<16;z++)floor.set(x,15,z,stone);
        var section=ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,states,floor);
        for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++){
            var at=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(at,-4).withSection(section);
            var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));f.put("block_entities",new ListTag(0,List.of()));
            try(var file=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),false)){doc.withTag(new CompoundTag(f)).writeTo(file,AnvilCompression.DEFLATE,1);}
        }
        var players=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        for(var p:List.of(A,B))players.save(p.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("playerGameType",new IntTag(1))),OVER,
                new SavedPlayerPosition.Position(p.equals(A)?1.5:8.5,64,1.5),new SavedPlayerPosition.Rotation(0,0)));
    }
    private static final class Capture{
        final Map<ChunkPos,List<byte[]>> chunks=new HashMap<>();
        int inventory,removed,forget,spawn,light;
        synchronized void observe(byte[] p)throws Exception{
            switch(name(p)){
                case "level_chunk_with_light"->chunks.computeIfAbsent(ChunkPacket.decode(p).position(),ignored->new ArrayList<>()).add(p);
                case "container_set_content"->inventory++;
                case "remove_entities"->removed++;
                case "forget_level_chunk"->forget++;
                case "add_entity"->spawn++;
                case "light_update"->light++;
                default->{}
            }
        }
        synchronized int count(ChunkPos p){return chunks.getOrDefault(p,List.of()).size();}
        synchronized int distinct(){return chunks.size();}
        synchronized int total(){return chunks.values().stream().mapToInt(List::size).sum();}
        synchronized byte[] packet(ChunkPos p,int i){return chunks.get(p).get(i);}
        synchronized List<Integer> other(){return List.of(inventory,removed,forget,spawn);}
    }
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(path==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(path),tmp=Files.createTempDirectory("stock-resend-tcp");
        try{
            Path world=tmp.resolve("world");StockWorldInitializer.createFlat(world,assets,42);prepare(world);
            var result=exercise(world,assets,PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin")));
            var feed=SavedChunkFeed.vanilla(world.resolve("dimensions/minecraft/overworld/region"),new SavedChunkFeed.Dimension(-64,24,true),(c,e)->Optional.empty());
            coldEquals(feed.read(C).orElseThrow(),ChunkPacket.decode(result));
            lightGate(feed);
        }finally{try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("actual encrypted stock local chunk resend: 49+49 ordinary views, two changed FULL/light packets and one deduplicated single plus whole-view overflow to Alex only, cold all decoded cells/present light/heightmaps exact (saved palette/empty-layer forms differ), duplicate deduped, unseen refused, overflow all 49 plus exact current inventory, no entity/forget/ticket, two healthy saves");
    }
    /** The live palette retains its now-unused glowstone slot; the disk
     * pack compacts it at cold reopen. Compare every cell, count, height and
     * light payload independently, not a false byte-identical cold claim. */
    private static void coldEquals(ChunkPacket cold,ChunkPacket live)throws Exception{
        eq(cold.position(),live.position(),"cold chunk position");
        eq(cold.blockEntities(),live.blockEntities(),"cold block entities");
        eq(cold.heightmaps().size(),live.heightmaps().size(),"height maps");
        for(int i=0;i<cold.heightmaps().size();i++){
            eq(cold.heightmaps().get(i).kind(),live.heightmaps().get(i).kind(),"height map type");
            check(Arrays.equals(cold.heightmaps().get(i).words(),live.heightmaps().get(i).words()),"cold height map");
        }
        var c=cold.light();var l=live.light();
        bytes(c.skyMask(),l.skyMask(),"cold sky mask");bytes(c.blockMask(),l.blockMask(),"cold block mask");
        // The live engine explicitly publishes allocated zero layers;
        // the saved fixture omits them. This is not wire identity.
        eq(HexFormat.of().formatHex(c.emptySkyMask()),"","cold empty sky omitted");
        eq(HexFormat.of().formatHex(c.emptyBlockMask()),"","cold empty block omitted");
        eq(HexFormat.of().formatHex(l.emptySkyMask()),"8001","live explicit empty sky");
        eq(HexFormat.of().formatHex(l.emptyBlockMask()),"8001","live explicit empty block");
        check(Arrays.deepEquals(c.sky().toArray(),l.sky().toArray()),"cold sky layer bytes");
        check(Arrays.deepEquals(c.block().toArray(),l.block().toArray()),"cold block layer bytes");
        var ci=new PacketReader(cold.sections());var li=new PacketReader(live.sections());
        for(int section=0;section<24;section++){
            eq(ci.u16(),li.u16(),"cold nonempty count at "+section);eq(ci.u16(),li.u16(),"cold fluid count at "+section);
            check(Arrays.equals(palette(ci),palette(li)),"cold all block states at "+section);
            check(Arrays.equals(palette(ci),palette(li)),"cold all biome states at "+section);
        }
        eq(ci.remaining(),0,"cold sections all consumed");eq(li.remaining(),0,"live sections all consumed");
        check(cold.sections().length<live.sections().length,"native unused live palette should compact on cold read");
    }
    private static int[] palette(PacketReader in)throws Exception{
        int w=in.u8();int[] out=new int[4096];
        if(w==0){Arrays.fill(out,in.varInt());return out;}
        check(w<=32,"palette width");int[] ids=null;
        if(w<=8){ids=new int[in.count(1<<w)];for(int i=0;i<ids.length;i++)ids[i]=in.varInt();}
        long mask=(1L<<w)-1;int per=64/w;
        for(int i=0;i<out.length;){
            long word=in.i64();
            for(int j=0;j<per&&i<out.length;j++,i++){
                int v=(int)((word>>>(j*w))&mask);out[i]=ids==null?v:ids[v];
            }
        }
        return out;
    }
    /** Real physical cold light owner, not the mock queue source: the
     * read-only resend proof must not itself finish dirty block work. */
    private static void lightGate(SavedChunkFeed feed)throws Exception{
        var dim=new SavedChunkFeed.Dimension(-64,24,true);var light=new LiveChunkLighting(dim);
        var cols=new ArrayList<SavedChunkFeed.LoadedChunk>();
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)cols.add(feed.readLoaded(new ChunkPos(x,z)).orElseThrow());
        light.arriveAll(cols);light.finishStep();check(light.settledForResend(C),"published physical light eligible");
        check(!light.settledForResend(FAR),"unowned light refused");
        int glow=REG.blockStates().decode(new StringTag("minecraft:glowstone"));
        eq(light.editBlock(TARGET,glow),0,"actual cold air to glowstone");
        check(!light.settledForResend(C)&&!light.settledForResend(C),"dirty work cannot be drained by repeated resend proof");
        light.finishStep();check(light.settledForResend(C),"actual light owner settled");
    }
    private static byte[] exercise(Path root,Path assets,PinnedVanillaRegistrySnapshot registry)throws Exception{
        var rate=new TickRate();rate.setRate(40);
        var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("chunk-resend-fixture",SERVER,32,true,rate,()->17L,2,1600,Duration.ofSeconds(8));
        var stop=new AtomicBoolean();var edits=new AtomicInteger();var asked=new AtomicInteger();var want=new AtomicInteger();
        var tick=new AtomicLong();var expected=new ConcurrentHashMap<Integer,byte[]>();
        var placement=new AtomicReference<RegionScheduler.Placement>();
        var observer=new PreparedCohortService.AfterTick(){
            PreparedCohortService.TicketedWorld owner;
            public void worldOpened(PreparedCohortService.TicketedWorld value)throws java.io.IOException{
                owner=value;owner.bindFunctionRunner(ignored->{});owner.setGameRule("spawn_mobs",0);owner.setGameRule("random_tick_speed",0);
                owner.setGameRule("advance_weather",0);
            }
            public int operatorLevel(UUID id){return id.equals(B.id())?2:0;}
            public Optional<List<byte[]>> command(PreparedCohortService.Player p,String line,List<PreparedCohortService.Player> peers,
                    PreparedCohortService.CommandAccess access)throws java.io.IOException{
                var result=StockWorldCommands.execute(line,operatorLevel(p.id()),true,p,owner);
                if(line.startsWith("setblock ")){check(p.id().equals(B.id())&&result.isPresent(),"admitted stock edit");edits.incrementAndGet();}
                return result;
            }
            public boolean listensForStockChunkResends(){return true;}
            public List<ChunkPos> stockChunkResends(long now,PreparedCohortService.Player p){
                if(!p.id().equals(A.id())||want.get()==asked.get())return List.of();
                int phase=want.get();
                if(phase<=2&&edits.get()<phase)return List.of();
                check(p.dimension().equals(OVER)&&p.selectorEntered()>0,"current stock owner receipt");
                if(phase<=2)try{expected.put(phase,owner.level().full(C).orElseThrow().packet().encode());}
                catch(java.io.IOException bad){throw new java.io.UncheckedIOException(bad);}
                asked.set(phase);
                if(phase==3)return Collections.nCopies(1025,C);
                if(phase==4){
                    var keys=new ArrayList<ChunkPos>();keys.add(new ChunkPos(2,1));
                    for(int i=0;i<1024;i++)keys.add(new ChunkPos(100+i,100));
                    return keys;
                }
                return List.of(C,FAR,C);
            }
            public boolean continuePlaying(long now,List<PreparedCohortService.Player> players){
                if(players.size()==2){tick.set(now);placement.set(owner.regionPlacement());}return !stop.get();
            }
        };
        var pub=new LiveBlockPublications();var factory=LocatorStockWorldFixture.factory(assets,registry,pub,rate);
        var status=new WireServer.Status(2,0,"stock resend fixture",List.of(),Optional.empty(),true,"");
        var authority=java.security.KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic();var chat=new PreparedCohortService.ChatPolicy(List.of(authority),100,100);
        try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2);var service=Executors.newSingleThreadExecutor();var readers=Executors.newFixedThreadPool(2)){
            var address=listener.boundAddress();
            var drive=service.submit(()->PreparedCohortService.runWithTicketedWorld(listener,root,registry,
                    (n,digest,ip)->List.of(A,B).stream().filter(p->p.name().equals(n)).findFirst(),policy,
                    (ack,placed)->new PreparedJoinPresentation.OwnerView(status,2,2,0,rate.snapshot(),recipes,effects,
                            new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                    observer,factory,pub,chat));
            try(var sa=new Socket();var sb=new Socket()){
                var aw=new Capture();var bw=new Capture();var a=join(sa,address,A,aw);var b=join(sb,address,B,bw);
                var ar=readers.submit(()->{read(a,aw);return null;});var br=readers.submit(()->{read(b,bw);return null;});
                long joined=tick.get();SavedWorldTcpAdmissionTest.until(()->tick.get()>joined+4&&placement.get()!=null);
                var original=placement.get();var af=aw.other();var bf=bw.other();
                eq(aw.total(),49,"A initial unique chunks");eq(bw.total(),49,"B initial unique chunks");
                bytes(aw.packet(C,0),bw.packet(C,0),"same initial chunk");
                want.set(1);command(b,"setblock 3 64 3 minecraft:glowstone");
                SavedWorldTcpAdmissionTest.until(()->asked.get()==1&&aw.count(C)==2);
                bytes(aw.packet(C,1),expected.get(1),"fresh first FULL snapshot");
                var glow=ChunkPacket.decode(aw.packet(C,1));check(!glow.light().block().isEmpty(),"glowstone light included");
                check(!Arrays.equals(aw.packet(C,1),aw.packet(C,0)),"old packet was repeated");
                want.set(2);command(b,"setblock 3 64 3 minecraft:air");
                SavedWorldTcpAdmissionTest.until(()->asked.get()==2&&aw.count(C)==3);
                bytes(aw.packet(C,2),expected.get(2),"fresh second FULL snapshot");
                check(!Arrays.equals(aw.packet(C,2),aw.packet(C,1)),"stale luminous packet");
                want.set(3);SavedWorldTcpAdmissionTest.until(()->asked.get()==3&&aw.count(C)==4);
                eq(aw.total(),52,"duplicate-only request sends once");eq(aw.other(),af,"duplicate does not resend inventory");
                want.set(4);SavedWorldTcpAdmissionTest.until(()->asked.get()==4&&aw.total()==101);
                long done=tick.get();SavedWorldTcpAdmissionTest.until(()->tick.get()>done+8);
                eq(aw.total(),101,"A whole 49 once after three single resends");eq(bw.total(),49,"B no resend");
                eq(aw.count(FAR),0,"unheld far request refused");eq(aw.distinct(),49,"no new view/ticket");
                eq(aw.other(),List.of(af.get(0)+1,af.get(1),af.get(2),af.get(3)),"A exactly one full current inventory, no entity/forget");eq(bw.other(),bf,"B no extra inventory/entity/forget");
                eq(aw.count(C),5,"whole view exactly one current center");
                eq(placement.get(),original,"no region player or ticket changes");
                check(!ar.isDone()&&!br.isDone(),"both peers stay playing");
                sa.shutdownOutput();sb.shutdownOutput();stop.set(true);ar.get(10,TimeUnit.SECONDS);br.get(10,TimeUnit.SECONDS);
            }finally{stop.set(true);var result=drive.get(30,TimeUnit.SECONDS);
                check(result.exits().size()==2&&result.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"unhealthy cohort "+result.exits());}
        }
        return expected.get(2);
    }
    private static void command(SavedWorldTcpAdmissionTest.Client c,String line)throws Exception{
        synchronized(c){c.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command(line)));}
    }
    private static SavedWorldTcpAdmissionTest.Client join(Socket socket,InetSocketAddress address,LoginPackets.Profile profile,Capture out)throws Exception{
        socket.connect(address);socket.setSoTimeout(20000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
        c.configure(profile,address.getPort(),profile.id(),SERVER,false);
        bytes(c.read(),ConfigurationPackets.finish(),"configuration finish");c.send(ConfigurationPackets.acceptedFinish());
        for(int i=0;i<4096;i++){
            var p=c.read();out.observe(p);
            switch(name(p)){
                case "player_position"->{SavedWorldTcpAdmissionTest.ack(c,PlayJoinBootstrap.readPosition(p));c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));}
                case "chunk_batch_finished"->{c.send(PlayWorldPackets.writeBatchAcknowledged(64));if(out.distinct()==49)return c;}
                default->{}
            }
        }
        throw new AssertionError("missing full stock view: "+out.distinct());
    }
    private static void read(SavedWorldTcpAdmissionTest.Client c,Capture out)throws Exception{
        for(byte[] p;(p=c.next())!=null;){out.observe(p);if(name(p).equals("chunk_batch_finished"))synchronized(c){c.send(PlayWorldPackets.writeBatchAcknowledged(64));}}
    }
}
