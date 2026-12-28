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
import java.security.MessageDigest;

public final class StockLocateAuditTcpTest {
    private static final UUID SERVER=new UUID(819,40);
    private static final LoginPackets.Profile OP=new LoginPackets.Profile(new UUID(819,1),"Alex",List.of()),
            OTHER=new LoginPackets.Profile(new UUID(819,2),"Steve",List.of());
    private static final String DIM="minecraft:the_nether";
    private static final ChunkPos A=new ChunkPos(0,0),B=new ChunkPos(-15,-17),K=new ChunkPos(-5,12),
            MAP=new ChunkPos(-21,47),NEAR=new ChunkPos(19,30);
    public static void main(String[]args)throws Exception{
        String conf=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(conf==null)StandaloneSkip.missing("stock play assets");
        Path assets=Path.of(conf),root=Files.createTempDirectory("stock-actual-locate-tcp");
        try{
            Path world=root.resolve("world");StockWorldInitializer.createFlat(world,assets,42);
            Path settingPath=world.resolve("data/minecraft/world_gen_settings.dat");
            CompoundTag original;try(var in=new GZIPInputStream(Files.newInputStream(settingPath))){
                original=(CompoundTag)NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag();
            }
            var data=new LinkedHashMap<>(((CompoundTag)original.children().get("data")).children());
            var dims=new LinkedHashMap<>(((CompoundTag)data.get("dimensions")).children());
            dims.put(DIM,new CompoundTag(Map.of("type",new StringTag(DIM),"generator",new CompoundTag(Map.of(
                    "type",new StringTag("minecraft:noise"),"settings",new StringTag("minecraft:nether"),
                    "biome_source",new CompoundTag(Map.of("type",new StringTag("minecraft:fixed"),"biome",new StringTag("minecraft:nether_wastes"))))))));
            data.put("dimensions",new CompoundTag(dims));data.put("generate_structures",new ByteTag((byte)1));
            var fields=new LinkedHashMap<>(original.children());fields.put("data",new CompoundTag(data));
            try(var out=new GZIPOutputStream(Files.newOutputStream(settingPath))){out.write(NbtCodec.writeNamed(new Named("",new CompoundTag(fields))));}
            // Cover the actual FULL neighbourhood and its light-border ring,
            // not the unknown locate candidate. No outstanding border cohort
            // should occupy the private synchronous read cut.
            fill(world,5);
            var region=world.resolve("dimensions/minecraft/the_nether/region");
            var structs=new StockWorldGeneration.Structures(StructureAssets.open(assets.resolve("structures.json.gz")),
                    JigsawPools.openStock(assets.resolve("server-26.4.1.jar")),StockStructureTemplates.open(assets.resolve("server-26.4.1.jar")));
            try(var saved=SavedWorldStart.open(world)){
                var gen=saved.stockGeneration(DIM,SurfaceAssets.open(assets.resolve("surface.json.gz")),
                        CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),structs);
                for(var at:List.of(A,B,K)){
                    var doc=gen.freshLocateStarts(at).orElseThrow();
                    if(at.equals(K)){var f=new LinkedHashMap<>(doc.tag().children());f.put("status",new StringTag("minecraft:structure_references"));doc=doc.withTag(new CompoundTag(f));}
                    try(var file=AnvilRegionFile.open(region,at.regionX(),at.regionZ(),false)){doc.writeTo(file,AnvilCompression.DEFLATE,17);}
                }
            }
            var originalRows=new HashMap<ChunkPos,byte[]>();for(var p:List.of(A,B,K))originalRows.put(p,raw(region,p).orElseThrow());
            var saves=new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC());
            for(var p:List.of(OP,OTHER))saves.save(p.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("playerGameType",new IntTag(1))),DIM,
                    new SavedPlayerPosition.Position(415.5,64,415.75),new SavedPlayerPosition.Rotation(0,0)));
            Path log=root.resolve("locate.input");
            ReplayWorldSnapshot.capture(world,ReplayWorldSnapshot.beside(log));
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            byte[] response;
            try(var tape=StockAuditFixture.recordLocate(log)){
                tape.startupPlugins(List.of());response=exercise(world,assets,registry,tape);
            }
            if(response.length!=381)throw new AssertionError("actual response length "+response.length);
            var component=(CompoundTag)PlayChatPresentation.decodeSystem(response).content();
            var with=(ListTag)component.children().get("with");
            if(!((CompoundTag)with.elements().getFirst()).children().get("").equals(new StringTag("minecraft:bastion_remnant"))||
                    !((CompoundTag)with.elements().getLast()).children().get("").equals(new IntTag(128)))
                throw new AssertionError("actual response source "+component);
            var decoded=CalciteInputLog.decode(Files.readAllBytes(log));
            var locate=decoded.records().stream().filter(r->r.tag()==ReplayInputTape.LOCATED).toList();
            if(locate.size()!=3||locate.get(0).body()[0]!=0||locate.get(1).body()[0]!=1||locate.get(2).body()[0]!=2)
                throw new AssertionError("wrong actual tag80 order "+locate.size());
            StockAuditFixture.checkLocateCuts(decoded,List.of(A,B,MAP));
            Path refused=root.resolve("unopened");
            try{ReplayDriver.run(log,refused,registry,(w,tape)->{throw new AssertionError("opened unsupported public replay");});
                throw new AssertionError("public replay enabled");}
            catch(java.io.IOException expected){if(!expected.getMessage().contains("authoritative chunk readiness"))throw expected;}
            if(Files.exists(refused))throw new AssertionError("public replay copied world");
            Path plainPrivate=root.resolve("unopened-plain-private");
            try{StockAuditFixture.run(log,plainPrivate,registry,(w,tape)->{throw new AssertionError("opened unsupported plain audit");});
                throw new AssertionError("plain private audit expanded");}
            catch(java.io.IOException expected){if(!expected.getMessage().contains("managed pass replay requires"))throw expected;}
            if(Files.exists(plainPrivate))throw new AssertionError("plain private audit copied world");
            // A managed marker outside the exact native READS cut is refused
            // even by the explicit private runner, before materializing a world.
            var displaced=new CalciteInputLog.Recording();boolean inserted=false;
            for(var row:decoded.records()){
                displaced.add(row);
                if(!inserted&&row.tag()==ReplayInputTape.TICK){
                    displaced.add(new CalciteInputLog.Record(ReplayInputTape.PASS,new byte[0]));inserted=true;
                }
            }
            var bad=root.resolve("outside-map.input");Files.write(bad,displaced.take());
            var badWorld=root.resolve("unopened-invalid-map");
            try{StockAuditFixture.runLocate(bad,badWorld,registry,(w,tape)->{throw new AssertionError("wrong cut copied");});
                throw new AssertionError("wrong managed cut accepted");}
            catch(java.io.IOException expected){if(!expected.getMessage().contains("managed pass replay requires"))throw expected;}
            if(Files.exists(badWorld))throw new AssertionError("invalid managed map materialized");
            var report=replay(root,assets,registry,log,false);
            long packets=decoded.records().stream().filter(r->r.tag()==ReplayInputTape.SENT).count();
            long logs=decoded.records().stream().filter(r->r.tag()==ReplayInputTape.LOGGED).count();
            if(report.differences()!=0||report.compared()!=packets+logs||packets==0)throw new AssertionError("whole actual locate owner replay "+report);
            Path copied=root.resolve("replayed/dimensions/minecraft/the_nether/region");
            byte[] body=raw(region,MAP).orElseThrow(),otherBody=raw(copied,MAP).orElseThrow();
            eq(body,otherBody);
            for(var p:List.of(A,B,K)){eq(originalRows.get(p),raw(region,p).orElseThrow());eq(originalRows.get(p),raw(copied,p).orElseThrow());}
            if(raw(region,NEAR).isPresent()||raw(copied,NEAR).isPresent())throw new AssertionError("nearest probe parked");
            var starts=(CompoundTag)((CompoundTag)ChunkNbtDocument.read(body).tag().children().get("structures")).children().get("starts");
            String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(NbtCodec.writeNetwork(starts)));
            eq(hash,"1daef45810b018efc3c271d47715377d920096c2341a5659511f4b0de4135ac3");
            int rawPlayerEqual=0;
            for(var player:List.of(OP,OTHER)){
                String rel="players/data/"+player.id()+".dat";
                Path live=world.resolve(rel),replayed=root.resolve("replayed").resolve(rel);
                eq(playerData(live),playerData(replayed));
                if(Arrays.equals(Files.readAllBytes(live),Files.readAllBytes(replayed)))rawPlayerEqual++;
            }
            System.out.printf("actual encrypted private locate: %d ticks, %d packets + %d logs, zero differences, 3 tag80 cuts, %d response bytes, %d exact parked bytes, native inner starts; non-op/public/plain-private refused, 2/2 saved player trees, %d/2 raw player files%n",
                    report.ticks(),packets,logs,response.length,body.length,rawPlayerEqual);
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static Tag playerData(Path path)throws Exception{
        try(var in=new GZIPInputStream(Files.newInputStream(path))){
            return NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag();
        }
    }
    private static Optional<byte[]> raw(Path region,ChunkPos at)throws Exception{
        try(var f=AnvilRegionFile.openReadOnly(region,at.regionX(),at.regionZ())){return f.read(at);}
        catch(NoSuchFileException absent){return Optional.empty();}
    }
    private static void fill(Path world,int radius)throws Exception{
        var region=Files.createDirectories(world.resolve("dimensions/minecraft/the_nether/region"));
        var blocks=VanillaWorldRegistries.v26_4_1().blockStates();
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,blocks.size(),0);
        int stone=blocks.decode(new StringTag("minecraft:netherrack"));
        for(int x=0;x<16;x++)for(int z=0;z<16;z++)palette.set(x,15,z,stone);
        var floor=ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,blocks,palette);
        for(int x=25-radius;x<=25+radius;x++)for(int z=25-radius;z<=25+radius;z++){
            var at=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(at,0).withSection(floor);
            var data=new LinkedHashMap<>(doc.tag().children());data.put("isLightOn",new ByteTag((byte)1));
            data.put("structures",new CompoundTag(Map.of("starts",new CompoundTag(Map.of()))));
            try(var file=AnvilRegionFile.open(region,at.regionX(),at.regionZ(),false)){doc.withTag(new CompoundTag(data)).writeTo(file,AnvilCompression.DEFLATE,17);}
        }
    }
    private static byte[] actualReply(SavedWorldTcpAdmissionTest.Client c,String line)throws Exception{
        c.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command(line)));
        for(int i=0;i<512;i++){var p=c.read();if(name(p).equals("system_chat")){
            var content=PlayChatPresentation.decodeSystem(p).content();
            if(content instanceof CompoundTag tag&&new StringTag("commands.locate.structure.success").equals(tag.children().get("translate")))return p;
            if(content instanceof CompoundTag tag&&new StringTag("command.unknown.command").equals(tag.children().get("translate")))
                throw new AssertionError("actual operator locate refused "+content);
        }}
        throw new AssertionError("no actual locate reply");
    }
    private static byte[] exercise(Path world,Path assets,PinnedVanillaRegistrySnapshot registry,ReplayInputTape tape)throws Exception{
        var rate=new TickRate();var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("locate-fixture",SERVER,32,true,rate,()->17L,2,1200,Duration.ofSeconds(8));
        var stop=new AtomicBoolean();var turns=new AtomicLong();var stopAfter=new AtomicLong(Long.MAX_VALUE);var playing=new AtomicReference<List<PreparedCohortService.Player>>(List.of());var requests=new AtomicInteger();
        var openedWorld=new AtomicReference<PreparedCohortService.TicketedWorld>();
        var readySince=new AtomicLong(Long.MAX_VALUE);
        var observer=new PreparedCohortService.AfterTick(){
            public void worldOpened(PreparedCohortService.TicketedWorld owner)throws java.io.IOException{
                openedWorld.set(owner);
                owner.setGameRule("spawn_mobs",0);
                if(owner.gameRule("spawn_mobs")!=(0))throw new AssertionError("fixture spawn rule failed");
                var commands=new StockFunctionCommands();
                owner.bindFunctionRunner(callback->commands.scheduled(callback,owner.functions().orElseThrow(),
                        (cmd,permission)->{throw new AssertionError("fixture invoked "+cmd);}));
            }
            public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players){
                turns.set(tick);playing.set(players);
                var world=openedWorld.get();
                if(world!=null&&players.size()==2&&world.locateLevel(DIM).filter(StockAuditFixture::fullReady).isPresent())
                    readySince.compareAndSet(Long.MAX_VALUE,tick);
                else readySince.set(Long.MAX_VALUE);
                return !stop.get()&&tick<stopAfter.get();
            }
            public int operatorLevel(UUID id){return id.equals(OP.id())?2:0;}
            public Optional<ReplayInputTape> inputTape(){return Optional.of(tape);}
            public CommandTreePacket.Tree commandTree(PreparedCohortService.Player p,CommandTreePacket.Tree stock){
                int permission=operatorLevel(p.id());
                return calcite.command.StockCommandTree.withTickControls(calcite.command.StockCommandTree.withDialogs(stock,permission),permission);
            }
            public Optional<List<byte[]>> command(PreparedCohortService.Player player,String command,List<PreparedCohortService.Player> online,PreparedCohortService.CommandAccess access)throws java.io.IOException{
                requests.incrementAndGet();
                return StockLocateCommand.execute(command,operatorLevel(player.id()),true,player,access);
            }
        };
        byte[] found;
        var out=new LiveBlockPublications();var factory=LocatorStockWorldFixture.recordingFactory(assets,registry,out,rate,tape);
        var current=new WireServer.Status(2,0,"locate fixture");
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
                var a=join(sa,addr,OP);var b=join(sb,addr,OTHER);
                SavedWorldTcpAdmissionTest.until(()->playing.get().size()==2);
                consumeBatch(a);consumeBatch(b);consumeBatch(a);consumeBatch(b);
                // Do not relax the stale-holder guard: wait for a real stable
                // ordinary FULL owner cut before issuing the isolated command.
                long readyDeadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
                while((readySince.get()==Long.MAX_VALUE||turns.get()-readySince.get()<8)&&System.nanoTime()<readyDeadline)Thread.sleep(5);
                if(readySince.get()==Long.MAX_VALUE||turns.get()-readySince.get()<8)
                    throw new AssertionError("fixture FULL owner did not settle");
                // The same verified actual direct Play parser denies the non-op.
                var denied=reply(b,"locate structure bastion_remnant");refused(denied);
                found=actualReply(a,"locate structure bastion_remnant");
                // The native map pass's distinct target must really park. No
                // extra worker/output is fabricated to satisfy the tape.
                Path parked=world.resolve("dimensions/minecraft/the_nether/region").resolve(MAP.regionFilename());
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
                while(!Files.exists(parked)&&System.nanoTime()<deadline)Thread.sleep(5);
                if(!Files.exists(parked))throw new AssertionError("actual locate map target did not park");
                stopAfter.set(turns.get()+3);drain(a);drain(b);
            }finally{
                stop.set(true);
                var result=drive.get(30,TimeUnit.SECONDS);
                if(result.exits().size()!=2||result.exits().stream().anyMatch(e->!e.saved()||e.failure().isPresent()))
                    throw new AssertionError("unhealthy cohort "+result.exits());
            }
        }
        return found;
    }
    private static ReplayDriver.Report replay(Path root,Path assets,PinnedVanillaRegistrySnapshot registry,Path log,boolean mobs)throws Exception{
        return StockAuditFixture.runLocate(log,root.resolve("replayed"),registry,(privateWorld,tape)->new ReplayDriver.Environment(){
            final TickRate rate=new TickRate();
            final LiveBlockPublications out=new LiveBlockPublications();
            public PreparedCohortService.TicketedWorld openWorld(SavedWorldStart save)throws java.io.IOException{
                var world=LocatorStockWorldFixture.recordingFactory(assets,registry,out,rate,tape).open(save);
                world.setGameRule("spawn_mobs",mobs?1:0);
                if(world.gameRule("spawn_mobs")!=(mobs?1:0))throw new AssertionError("fixture spawn rule failed");
                var commands=new StockFunctionCommands();
                world.bindFunctionRunner(callback->commands.scheduled(callback,world.functions().orElseThrow(),
                        (cmd,permission)->{throw new AssertionError("fixture invoked "+cmd);}));
                return world;
            }
            public int operatorLevel(UUID id){return id.equals(OP.id())?2:0;}
            public Optional<TickRate> rate(){return Optional.of(rate);}
            public Optional<LiveBlockPublications> publications(){return Optional.of(out);}
            public PreparedWorldPlay.JoinPackets presentation(PinnedVanillaRegistrySnapshot registries,PreparedCohortService.TicketedWorld world){
                var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
                var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
                var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
                var current=new WireServer.Status(2,0,"locate fixture");
                return new PreparedJoinPresentation(registries,(ack,placed)->new PreparedJoinPresentation.OwnerView(current,
                        operatorLevel(ack.profile().id()),2,0,rate.snapshot(),recipes,effects,
                        new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,
                                Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())));
            }
        });
    }

    private static SavedWorldTcpAdmissionTest.Client join(Socket socket,InetSocketAddress addr,LoginPackets.Profile profile)throws Exception{
        socket.connect(addr);socket.setSoTimeout(20000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
        c.configure(profile,addr.getPort(),profile.id(),SERVER,false);
        eq(ConfigurationPackets.finish(),c.read());c.send(ConfigurationPackets.acceptedFinish());
        for(int i=0;i<512;i++){
            byte[] p=c.read();switch(name(p)){
                case "player_position"->{SavedWorldTcpAdmissionTest.ack(c,PlayJoinBootstrap.readPosition(p));c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));}
                case "chunk_batch_finished"->{c.send(PlayWorldPackets.writeBatchAcknowledged(30));return c;}
                default->{}
            }
        }
        throw new AssertionError("no chunk batch");
    }
    private static void consumeBatch(SavedWorldTcpAdmissionTest.Client c)throws Exception{
        for(int i=0;i<512;i++){
            var packet=c.read();if(name(packet).equals("chunk_batch_finished")){
                c.send(PlayWorldPackets.writeBatchAcknowledged(30));return;
            }
        }
        throw new AssertionError("no subsequent chunk batch");
    }
    private static void refused(Tag tag){
        if(!(tag instanceof CompoundTag c)||!Set.of(new StringTag("command.unknown.command"),
                new StringTag("chat.disabled.invalid_command_signature")).contains(c.children().get("translate")))
            throw new AssertionError("expected a refused command, got "+tag);
    }
    private static Tag reply(SavedWorldTcpAdmissionTest.Client c,String line)throws Exception{
        c.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command(line)));
        for(int i=0;i<256;i++){var p=c.read();if(name(p).equals("system_chat"))return PlayChatPresentation.decodeSystem(p).content();}
        throw new AssertionError("no locate reply");
    }
    private static String name(byte[] p)throws Exception{return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt());}
    private static void drain(SavedWorldTcpAdmissionTest.Client c)throws Exception{for(int i=0;i<512;i++)if(c.next()==null)return;throw new AssertionError("did not drain");}
    private static void eq(Object a,Object b){if(a instanceof byte[] x&&b instanceof byte[] y){if(!Arrays.equals(x,y))throw new AssertionError("bytes differ");}
        else if(!Objects.equals(a,b))throw new AssertionError("expected "+a+", got "+b);}
}
