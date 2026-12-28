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

public final class StockChunkViewReplayTcpTest {
    private static final UUID SERVER=new UUID(819,40);
    private static final LoginPackets.Profile OP=new LoginPackets.Profile(new UUID(819,1),"Alex",List.of()),
            OTHER=new LoginPackets.Profile(new UUID(819,2),"Steve",List.of());
    private static final String DIM="minecraft:the_nether",FORT="minecraft:fortress";
    public static void main(String[] args)throws Exception{
        String conf=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(conf==null)StandaloneSkip.missing("stock play assets");
        Path assets=Path.of(conf),root=Files.createTempDirectory("stock-locate-tcp");
        boolean mobs=args.length>0&&(args[0].equals("mobs")||args[0].equals("mobs-short"));
        boolean moveSwing=args.length>0&&args[0].equals("move-swing");
        int additionalTicks=mobs&&args[0].equals("mobs-short")?35:80;
        try{
            Path world=root.resolve("world");StockWorldInitializer.createFlat(world,assets,42);
            Path settingPath=world.resolve("data/minecraft/world_gen_settings.dat");
            CompoundTag original;try(var in=new GZIPInputStream(Files.newInputStream(settingPath))){
                original=(CompoundTag)NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag();
            }
            var data=new LinkedHashMap<>( ((CompoundTag)original.children().get("data")).children());
            data.put("generate_structures",new ByteTag((byte)1));
            var fields=new LinkedHashMap<>(original.children());fields.put("data",new CompoundTag(data));
            try(var out=new GZIPOutputStream(Files.newOutputStream(settingPath))){out.write(NbtCodec.writeNamed(new Named("",new CompoundTag(fields))));}
            fill(world,mobs||moveSwing?6:4);
            var saves=new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC());
            for(var p:List.of(OP,OTHER))saves.save(p.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("playerGameType",new IntTag(1))),DIM,
                    new SavedPlayerPosition.Position(moveSwing?(p==OP?15.5:13.5):.5,64,.5),new SavedPlayerPosition.Rotation(0,0)));
            Path log=root.resolve("locate.input");
            ReplayWorldSnapshot.capture(world,ReplayWorldSnapshot.beside(log));
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            try(var tape=ReplayInputTape.recordStockViewAudit(log)){
                tape.startupPlugins(List.of());exercise(world,assets,registry,tape,mobs,additionalTicks,moveSwing);
            }
            var decoded=CalciteInputLog.decode(Files.readAllBytes(log));
            int commits=0,opens=0,shutdowns=0,draws=0,allocations=0,uuids=0,transients=0;
            for(var rec:decoded.records()){
                if(rec.tag()==StockPlayReceipt.TAG){
                    var cut=StockPlayReceipt.decode(rec.body());
                    if(cut.kind()==StockPlayReceipt.Kind.COMMIT)commits++;
                    if(cut.kind()==StockPlayReceipt.Kind.OPEN)opens++;
                    if(cut.kind()==StockPlayReceipt.Kind.TRANSIENT&&cut.player().equals(OTHER.id())&&cut.fields()[cut.fields().length-1]==1)transients++;
                }
                if(rec.tag()==253)shutdowns++;
                if(rec.tag()==StockNaturalReceipt.TAG){
                    var natural=StockNaturalReceipt.decode(rec.body());
                    switch(natural.kind()){
                        case INT,FLOAT,DOUBLE->draws++;
                        case UUID->uuids++;
                        case ALLOCATION->{
                            allocations++;
                            var site=new PacketReader(natural.key());
                            String type=site.string(256);var at=new calcite.game.BlockPos(site.i32(),site.i32(),site.i32());
                            long holder=site.varLong(),epoch=site.varLong();site.finish();
                            var values=new PacketReader(natural.value());int id=values.varInt();UUID uuid=values.uuid();
                            boolean seeded=values.bool();String seed=seeded?Long.toString(values.i64()):"uuid entropy";values.finish();
                            System.out.printf("natural constructor %s %s holder=%d epoch=%d time=%d id=%d uuid=%s seed=%s%n",
                                    natural.dimension(),type+" "+at,holder,epoch,natural.gameTime(),id,uuid,seed);
                        }
                        default->{}
                    }
                }
            }
            if(commits!=2||opens!=2||shutdowns!=1||decoded.records().stream().noneMatch(r->r.tag()==StockViewReceipt.TAG))
                throw new AssertionError("expected real placement, view and final-drain receipts");
            Path refused=root.resolve("unopened");
            try{
                ReplayDriver.run(log,refused,registry,(w,tape)->{throw new AssertionError("opened unsupported public replay");});
                throw new AssertionError("public replay must remain refused");
            }catch(java.io.IOException expected){if(!expected.getMessage().contains("authoritative chunk readiness"))throw expected;}
            if(Files.exists(refused))throw new AssertionError("public replay copied the world");
            if(moveSwing&&transients==0)throw new AssertionError("no real accepted tracked transient receipt");
            if(mobs&&(draws==0||allocations==0||uuids==0))throw new AssertionError("mob fixture did not exercise actual natural constructor inputs");
            var report=replay(root,assets,registry,log,mobs);
            long packets=decoded.records().stream().filter(r->r.tag()==ReplayInputTape.SENT).count();
            long logs=decoded.records().stream().filter(r->r.tag()==ReplayInputTape.LOGGED).count();
            if(report.differences()!=0||report.compared()!=packets+logs||packets==0)throw new AssertionError("whole owner replay "+report);
            int rawEqual=0;
            for(var player:List.of(OP,OTHER)){
                String rel="players/data/"+player.id()+".dat";
                Path before=world.resolve(rel),after=root.resolve("replayed").resolve(rel);
                // Tag-tree equality only: compound key iteration and compressed bytes are not
                // promised to be identical. Never rewrite disk bytes for the comparison.
                if(!playerData(before).equals(playerData(after)))throw new AssertionError("different saved player NBT "+player.id());
                if(Arrays.equals(Files.readAllBytes(before),Files.readAllBytes(after)))rawEqual++;
            }
            System.out.printf("stock audit (mobs %s): %d ticks; %d owner packets + %d logs, %d differences; "+
                    "2/2 semantic player saves, %d/2 byte-identical save files; 2 commits/openings; terminal drain%n",
                    mobs?"enabled":"disabled",report.ticks(),packets,logs,report.differences(),rawEqual);
            System.out.printf("%d legacy natural RNG draws, %d UUID inputs and %d actual allocated IDs%n",draws,uuids,allocations);
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static Tag playerData(Path path)throws Exception{
        try(var in=new GZIPInputStream(Files.newInputStream(path))){
            return NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag();
        }
    }
    private static void fill(Path world,int radius)throws Exception{
        var region=Files.createDirectories(world.resolve("dimensions/minecraft/the_nether/region"));
        var blocks=VanillaWorldRegistries.v26_4_1().blockStates();
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,blocks.size(),0);
        int stone=blocks.decode(new StringTag("minecraft:netherrack"));
        for(int x=0;x<16;x++)for(int z=0;z<16;z++)palette.set(x,15,z,stone);
        var floor=ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,blocks,palette);
        var box=new CompoundTag(Map.of("id",new StringTag("minecraft:nebcr"),"BB",new IntArrayTag(new int[]{0,32,0,5,48,5}),"O",new IntTag(0),"GD",new IntTag(0)));
        var start=new CompoundTag(Map.of("ChunkX",new IntTag(0),"ChunkZ",new IntTag(0),"references",new IntTag(0),"Children",new ListTag(10,List.of(box))));
        for(int x=-radius;x<=radius;x++)for(int z=-radius;z<=radius;z++){
            var at=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(at,0).withSection(floor);
            var data=new LinkedHashMap<>(doc.tag().children());data.put("isLightOn",new ByteTag((byte)1));
            data.put("structures",new CompoundTag(Map.of("starts",new CompoundTag(x==0&&z==0?Map.of(FORT,start):Map.of()))));
            try(var file=AnvilRegionFile.open(region,at.regionX(),at.regionZ(),false)){
                doc.withTag(new CompoundTag(data)).writeTo(file,AnvilCompression.DEFLATE,17);
            }
        }
    }
    private static void exercise(Path world,Path assets,PinnedVanillaRegistrySnapshot registry,ReplayInputTape tape,boolean mobs,int additionalTicks,boolean moveSwing)throws Exception{
        var rate=new TickRate();var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("locate-fixture",SERVER,32,true,rate,()->17L,2,1200,Duration.ofSeconds(8));
        var stop=new AtomicBoolean();var turns=new AtomicLong();var stopAfter=new AtomicLong(Long.MAX_VALUE);var playing=new AtomicReference<List<PreparedCohortService.Player>>(List.of());var requests=new AtomicInteger();
        var observer=new PreparedCohortService.AfterTick(){
            private PreparedCohortService.TicketedWorld recordedOwner;
            public void worldOpened(PreparedCohortService.TicketedWorld owner)throws java.io.IOException{
                recordedOwner=owner;
                owner.setGameRule("spawn_mobs",mobs?1:0);
                if(owner.gameRule("spawn_mobs")!=(mobs?1:0))throw new AssertionError("fixture spawn rule failed");
                var commands=new StockFunctionCommands();
                owner.bindFunctionRunner(callback->commands.scheduled(callback,owner.functions().orElseThrow(),
                        (cmd,permission)->{throw new AssertionError("fixture invoked "+cmd);}));
            }
            public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players){
                if(recordedOwner!=null&&!players.isEmpty()&&(recordedOwner.selectorItemCount().isPresent()||
                        recordedOwner.selectorPigCount(List.of()).isPresent()||
                        recordedOwner.selectorLivingCount("minecraft:zombie",List.of()).isPresent()))
                    throw new AssertionError("recording activated ordinary selector proof");
                turns.set(tick);playing.set(players);return !stop.get()&&tick<stopAfter.get();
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
                if(moveSwing){
                    a.send(PlayMovementPackets.write(new PlayMovementPackets.Position(16.5,64,.5,1)));
                    a.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                    SavedWorldTcpAdmissionTest.until(()->playing.get().stream().anyMatch(p->p.id().equals(OP.id())&&p.motion().position().x()==16.5));
                    int actor=playing.get().stream().filter(p->p.id().equals(OP.id())).findFirst().orElseThrow().entity();
                    a.send(PlayHeldInputPackets.write(new PlayHeldInputPackets.Punch()));
                    boolean swung=false;
                    for(int i=0;i<512;i++){
                        var packet=b.read();
                        if(name(packet).equals("chunk_batch_finished"))b.send(PlayWorldPackets.writeBatchAcknowledged(30));
                        if(name(packet).equals("swing_animation")&&PlayHeldInputPackets.readSwing(packet).entity()==actor){swung=true;break;}
                    }
                    if(!swung)throw new AssertionError("real moved peer swing never reached viewer");
                    boolean fresh=false,forgot=false,center=false;
                    for(int i=0;i<512&&!(fresh&&forgot&&center);i++){
                        var packet=a.read();
                        switch(name(packet)){
                            case "chunk_batch_finished"->a.send(PlayWorldPackets.writeBatchAcknowledged(30));
                            case "level_chunk_with_light"->{if(ChunkPacket.decode(packet).position().x()==4)fresh=true;}
                            case "forget_level_chunk"->{if(PlayWorldPackets.readForgetChunk(packet).x()==-3)forgot=true;}
                            case "set_chunk_cache_center"->{if(PlayWorldPackets.readChunkCenter(packet).x()==1)center=true;}
                            default->{}
                        }
                    }
                    if(!fresh||!forgot||!center)throw new AssertionError("real new view publication missing "+fresh+"/"+forgot+"/"+center);
                }
                // Let both actual peer views finish the current publication turn before stop.
                if(mobs)stopAfter.set(turns.get()+additionalTicks);else stop.set(true);
                drain(a);drain(b);
            }finally{
                stop.set(true);
                var result=drive.get(30,TimeUnit.SECONDS);
                if(result.exits().size()!=2||result.exits().stream().anyMatch(e->!e.saved()||e.failure().isPresent()))
                    throw new AssertionError("unhealthy cohort "+result.exits());
            }
        }
    }
    private static ReplayDriver.Report replay(Path root,Path assets,PinnedVanillaRegistrySnapshot registry,Path log,boolean mobs)throws Exception{
        return StockAuditFixture.run(log,root.resolve("replayed"),registry,(privateWorld,tape)->new ReplayDriver.Environment(){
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
