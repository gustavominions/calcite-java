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
import java.util.zip.*;

public final class StockChunkViewAuditTcpTest {
    private static final UUID SERVER=new UUID(819,40);
    private static final LoginPackets.Profile OP=new LoginPackets.Profile(new UUID(819,1),"Alex",List.of()),
            OTHER=new LoginPackets.Profile(new UUID(819,2),"Steve",List.of());
    private static final String DIM="minecraft:the_nether";
    public static void main(String[] args)throws Exception{
        String conf=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(conf==null)StandaloneSkip.missing("stock play assets");
        Path assets=Path.of(conf),root=Files.createTempDirectory("stock-view-audit");
        try{
            Path world=root.resolve("world");StockWorldInitializer.createFlat(world,assets,42);
            fill(world);
            var saves=new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC());
            for(var p:List.of(OP,OTHER))saves.save(p.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("playerGameType",new IntTag(1))),DIM,
                    new SavedPlayerPosition.Position(.5,64,.5),new SavedPlayerPosition.Rotation(0,0)));
            Path log=root.resolve("view.input");

            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            var wire=new ArrayList<WireCuts>();
            try(var tape=ReplayInputTape.recordStockViewAudit(log)){
                tape.startupPlugins(List.of());exercise(world,assets,registry,tape,wire);
            }
            var decoded=CalciteInputLog.decode(Files.readAllBytes(log));
            var batches=new TreeMap<Long,List<List<ChunkPos>>>();
            int ticks=0,arrivals=0,misses=0,hits=0,publications=0;
            var readyByRealm=new HashMap<String,Map<ChunkPos,StockReadyReceipt>>();
            var lastByRealm=new HashMap<String,Long>();
            var workCuts=new HashMap<String,WorkTurn>();
            int workTurns=0,workJobs=0;
            int issuedJobs=0,admittedJobs=0,observations=0;
            var jobsByRealm=new HashMap<String,Map<Long,StockCompletionReceipt>>();
            var nextByRealm=new HashMap<String,Long>();
            for(var event:decoded.records()){
                if(event.tag()==ReplayInputTape.TICK)ticks++;
                if(event.tag()==StockReadyReceipt.TAG){
                    var receipt=StockReadyReceipt.decode(event.body());
                    long expected=lastByRealm.getOrDefault(receipt.dimension(),0L)+1L;
                    if(receipt.order()!=expected||ticks==0)throw new AssertionError("bad FULL publication order");
                    lastByRealm.put(receipt.dimension(),receipt.order());
                    readyByRealm.computeIfAbsent(receipt.dimension(),k->new HashMap<>()).put(receipt.position(),receipt);
                    publications++;continue;
                }
                if(event.tag()==StockCompletionReceipt.TAG){
                    var receipt=StockCompletionReceipt.decode(event.body());var dim=receipt.dimension();
                    var jobs=jobsByRealm.computeIfAbsent(dim,k->new HashMap<>());
                    var previous=jobs.get(receipt.serial());
                    if(receipt.state()==StockCompletionReceipt.State.ISSUED){
                        long next=nextByRealm.getOrDefault(dim,0L)+1L;
                        if(receipt.serial()!=next||previous!=null)throw new AssertionError("nonsequential real job issue");
                        nextByRealm.put(dim,next);issuedJobs++;
                        var turn=workCuts.get(dim);if(turn!=null)turn.issued(receipt);
                    }else{
                        if(previous==null||!sameJob(previous,receipt))throw new AssertionError("observation belongs to another real job");
                        if(receipt.state()==StockCompletionReceipt.State.ADMITTED){
                            if(previous.state()!=StockCompletionReceipt.State.ISSUED)throw new AssertionError("duplicate or unissued job acceptance");
                            admittedJobs++;
                        }else{
                            if(previous.state()==StockCompletionReceipt.State.ISSUED||
                                    (previous.state()!=StockCompletionReceipt.State.ADMITTED&&previous.state()!=StockCompletionReceipt.State.PENDING
                                            &&previous.state()!=receipt.state()))throw new AssertionError("nonmonotonic real worker observation");
                            observations++;
                        }
                    }
                    jobs.put(receipt.serial(),receipt);continue;
                }
                if(event.tag()==StockWorkReceipt.TAG){
                    var receipt=StockWorkReceipt.decode(event.body());String dim=receipt.dimension();
                    switch(receipt.cut()){
                        case StockWorkReceipt.Begin b->{
                            if(workCuts.putIfAbsent(dim,new WorkTurn(b))!=null)throw new AssertionError("nested work turn");
                        }
                        case StockWorkReceipt.Attempt a->workCuts.get(dim).attempt(a);
                        case StockWorkReceipt.Job j->{workCuts.get(dim).job(j);workJobs++;}
                        case StockWorkReceipt.Result r->{
                            if(r.ready()&&!readyByRealm.getOrDefault(dim,Map.of()).containsKey(r.position()))
                                throw new AssertionError("queue FULL observation lacks prior authoritative publication");
                            workCuts.get(dim).result(r);
                        }
                        case StockWorkReceipt.Capacity c->workCuts.get(dim).capacity(c);
                        case StockWorkReceipt.End e->{workCuts.remove(dim).finish(e);workTurns++;}
                    }
                    continue;
                }
                if(event.tag()!=StockViewReceipt.TAG)continue;
                var receipt=StockViewReceipt.decode(event.body());
                if(ticks==0||receipt.epoch()!=0||!DIM.equals(receipt.dimension()))throw new AssertionError("wrong chunk view");
                if(receipt.kind()!=StockViewReceipt.Kind.NOT_READY)
                    for(var pos:receipt.positions())if(!readyByRealm.getOrDefault(receipt.dimension(),Map.of()).containsKey(pos))
                        throw new AssertionError("view preceded genuine FULL publication: "+pos);
                switch(receipt.kind()){
                    case READY->hits++;
                    case NOT_READY->misses++;
                    case ARRIVALS->arrivals+=receipt.positions().size();
                    case ACCEPTED_BATCH->batches.computeIfAbsent(receipt.connection(),k->new ArrayList<>()).add(receipt.positions());
                }
            }
            if(issuedJobs!=workJobs||admittedJobs!=issuedJobs||observations==0)
                throw new AssertionError("missing actual accepted job/Future observations");
            System.out.println(issuedJobs+" real jobs accepted, "+observations+" owner Future observations");
            if(!workCuts.isEmpty()||workTurns==0||workJobs==0)throw new AssertionError("missing work turns/job admission");
            System.out.println(workTurns+" complete queue turns, "+workJobs+" actual job submissions");
            if(publications==0||hits==0||misses==0||arrivals==0||wire.size()!=2||batches.size()!=2)throw new AssertionError("missing real owner cuts");
            int i=0;for(var observed:batches.values()){
                var actual=wire.get(i++);if(actual.current!=null||actual.batches.size()<3||!actual.batches.equals(observed))
                    throw new AssertionError("owner accepted batch positions differ from actual socket "+i+" wire="+actual.batches+" owner="+observed);
            }
            var reader=SavedChunkFeed.vanilla(world.resolve("dimensions/minecraft/the_nether/region"),
                    new SavedChunkFeed.Dimension(0,16,false),(chunk,tag)->Optional.empty());
            int bytes=0;
            for(var peer:wire)for(var pkt:peer.packets){
                var encoded=reader.read(pkt.pos()).orElseThrow().encode();
                if(!Arrays.equals(pkt.body(),encoded))throw new AssertionError("physical body mismatch "+pkt.pos()+" at "+Arrays.mismatch(pkt.body(),encoded)+" lengths "+pkt.body().length+"/"+encoded.length);
                bytes+=encoded.length;
            }
            System.out.println("Anvil reconstructed "+bytes+" exact bytes");
            Path untouched=root.resolve("unopened");
            try{ReplayDriver.run(log,untouched,registry,(w,t)->{throw new AssertionError("opened unsupported replay");});
                throw new AssertionError("expected whole-driver refusal");
            }catch(java.io.IOException expected){if(!expected.getMessage().contains("authoritative chunk readiness"))throw expected;}
            if(Files.exists(untouched))throw new AssertionError("copied unadmitted world");
            System.out.println(publications+" ordered authoritative FULL publications before all view hits, arrivals and batches");
            System.out.printf("2 peers; %d ticks, %d hits, %d misses, %d arrivals, %d exact accepted batches, %d columns%n",ticks,hits,misses,arrivals,
                    wire.stream().mapToInt(b->b.batches.size()).sum(),
                    wire.stream().flatMap(b->b.batches.stream()).mapToInt(List::size).sum());
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}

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
    private static void exercise(Path world,Path assets,PinnedVanillaRegistrySnapshot registry,ReplayInputTape tape,List<WireCuts> wire)throws Exception{
        var rate=new TickRate();var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("view-audit",SERVER,32,true,rate,()->17L,2,1200,Duration.ofSeconds(8));
        var stop=new AtomicBoolean();var playing=new AtomicReference<List<PreparedCohortService.Player>>(List.of());
        var observer=new PreparedCohortService.AfterTick(){
            public void worldOpened(PreparedCohortService.TicketedWorld owner){
                var commands=new StockFunctionCommands();
                owner.bindFunctionRunner(callback->commands.scheduled(callback,owner.functions().orElseThrow(),
                        (cmd,permission)->{throw new AssertionError("fixture invoked "+cmd);}));
            }
            public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players){playing.set(players);return !stop.get();}
            public int operatorLevel(UUID id){return id.equals(OP.id())?2:0;}
            public Optional<ReplayInputTape> inputTape(){return Optional.of(tape);}
            public CommandTreePacket.Tree commandTree(PreparedCohortService.Player p,CommandTreePacket.Tree stock){
                int permission=operatorLevel(p.id());
                return calcite.command.StockCommandTree.withTickControls(calcite.command.StockCommandTree.withDialogs(stock,permission),permission);
            }
        };
        var out=new LiveBlockPublications();var factory=LocatorStockWorldFixture.recordingFactory(assets,registry,out,rate,tape);
        var current=new WireServer.Status(2,0,"view audit");
        try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2);
            var service=Executors.newSingleThreadExecutor()){
            final var addr=listener.boundAddress();
            var drive=service.submit(()->PreparedCohortService.runWithTicketedWorld(listener,world,registry,
                    (n,digest,ip)->List.of(OP,OTHER).stream().filter(p->p.name().equals(n)).findFirst(),policy,
                    (ack,placed)->new PreparedJoinPresentation.OwnerView(current,ack.profile().id().equals(OP.id())?2:0,2,0,rate.snapshot(),recipes,effects,
                            new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,
                            Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                    observer,factory,out));
            try(var sa=new Socket();var sb=new Socket()){
                var wa=new WireCuts();var wb=new WireCuts();wire.add(wa);wire.add(wb);
                var a=join(sa,addr,OP,wa);var b=join(sb,addr,OTHER,wb);
                SavedWorldTcpAdmissionTest.until(()->playing.get().size()==2);
                consumeBatch(a,wa);consumeBatch(b,wb);consumeBatch(a,wa);consumeBatch(b,wb);
                // Let both actual peer views finish the current publication turn before stop.
                stop.set(true);drain(a,wa);drain(b,wb);
            }finally{
                stop.set(true);
                var result=drive.get(30,TimeUnit.SECONDS);
                if(result.exits().size()!=2||result.exits().stream().anyMatch(e->!e.saved()||e.failure().isPresent()))
                    throw new AssertionError("unhealthy cohort "+result.exits());
            }
        }
    }
    private static SavedWorldTcpAdmissionTest.Client join(Socket socket,InetSocketAddress addr,LoginPackets.Profile profile,WireCuts trace)throws Exception{
        socket.connect(addr);socket.setSoTimeout(20000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
        c.configure(profile,addr.getPort(),profile.id(),SERVER,false);
        eq(ConfigurationPackets.finish(),c.read());c.send(ConfigurationPackets.acceptedFinish());
        for(int i=0;i<512;i++){
            byte[] p=c.read();trace.observe(p);switch(name(p)){
                case "player_position"->{SavedWorldTcpAdmissionTest.ack(c,PlayJoinBootstrap.readPosition(p));c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));}
                case "chunk_batch_finished"->{c.send(PlayWorldPackets.writeBatchAcknowledged(30));return c;}
                default->{}
            }
        }
        throw new AssertionError("no chunk batch");
    }
    private static void consumeBatch(SavedWorldTcpAdmissionTest.Client c,WireCuts trace)throws Exception{
        for(int i=0;i<512;i++){
            var packet=c.read();trace.observe(packet);if(name(packet).equals("chunk_batch_finished")){
                c.send(PlayWorldPackets.writeBatchAcknowledged(30));return;
            }
        }
        throw new AssertionError("no subsequent chunk batch");
    }
    private static String name(byte[] p)throws Exception{return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt());}
    private static void drain(SavedWorldTcpAdmissionTest.Client c,WireCuts trace)throws Exception{
        for(int i=0;i<512;i++){var p=c.next();if(p==null)return;trace.observe(p);}throw new AssertionError("did not drain");
    }
    private static boolean sameJob(StockCompletionReceipt a,StockCompletionReceipt b){
        return a.dimension().equals(b.dimension())&&a.serial()==b.serial()&&a.kind()==b.kind()
                &&a.position().equals(b.position())&&a.holder()==b.holder()&&a.epoch()==b.epoch();
    }
    private static final class WorkTurn {
        final StockWorkReceipt.Begin begin;
        final List<ChunkPos> full=new ArrayList<>();
        StockWorkReceipt.Attempt pending;StockWorkReceipt.Job planned;boolean capacity;
        WorkTurn(StockWorkReceipt.Begin begin){this.begin=begin;}
        void attempt(StockWorkReceipt.Attempt a){
            if(pending!=null||capacity==(a.stage()==StockWorkReceipt.Stage.POLL_FULL))
                throw new AssertionError("wrong work attempt phase");
            if(a.stage()!=StockWorkReceipt.Stage.START_BORDER&&!begin.demand().contains(a.position()))
                throw new AssertionError("FULL attempt outside settled demand");
            pending=a;
        }
        void job(StockWorkReceipt.Job j){
            if(pending==null||!pending.position().equals(j.position())||pending.holder()!=j.holder()||pending.epoch()!=j.epoch())
                throw new AssertionError("job lacks actual demand attempt");
            if(planned!=null)throw new AssertionError("previous job issue missing");
            planned=j;
        }
        void issued(StockCompletionReceipt j){
            if(planned==null||planned.kind()!=j.kind()||!planned.position().equals(j.position())
                    ||planned.holder()!=j.holder()||planned.epoch()!=j.epoch())
                throw new AssertionError("receipt did not follow its real admission attempt");
            planned=null;
        }
        void result(StockWorkReceipt.Result r){
            if(planned!=null||pending==null||r.stage()!=pending.stage()||!r.position().equals(pending.position()))
                throw new AssertionError("result without its attempted job");
            if(r.ready())full.add(r.position());
            pending=null;
        }
        void capacity(StockWorkReceipt.Capacity c){
            if(pending!=null||capacity||c.slots()!=Math.min(begin.budget(),Math.max(0,c.limit()-c.inFlight())))
                throw new AssertionError("wrong work capacity cut");
            capacity=true;
        }
        void finish(StockWorkReceipt.End e){
            if(pending!=null||!capacity||!e.full().equals(full))throw new AssertionError("wrong queue FULL cut");
        }
    }
    private static final class WireCuts {
        final List<List<ChunkPos>> batches=new ArrayList<>();
        private record Packet(ChunkPos pos,byte[] body){}
        final List<Packet> packets=new ArrayList<>();
        List<ChunkPos> current;
        void observe(byte[] p)throws Exception{
            switch(name(p)){
                case "chunk_batch_start"->{if(current!=null)throw new AssertionError("batch in progress");current=new ArrayList<>();}
                case "level_chunk_with_light"->{
                    if(current==null)throw new AssertionError("chunk outside batch");
                    var pos=ChunkPacket.decode(p).position();current.add(pos);packets.add(new Packet(pos,p));
                }
                case "chunk_batch_finished"->{
                    if(current==null||PlayWorldPackets.readBatchFinish(p)!=current.size())throw new AssertionError("bad batch finish");
                    batches.add(List.copyOf(current));current=null;
                }
            }
        }
    }
    private static void eq(Object a,Object b){if(a instanceof byte[] x&&b instanceof byte[] y){if(!Arrays.equals(x,y))throw new AssertionError("bytes differ");}
        else if(!Objects.equals(a,b))throw new AssertionError("expected "+a+", got "+b);}
}
