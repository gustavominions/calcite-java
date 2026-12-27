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

/** Exact stock living count through actual encrypted Play and the physically empty FULL fringe. */
public final class StockLivingSelectorTcpTest {
    private static final UUID SERVER=new UUID(1789,40);
    private static final LoginPackets.Profile OP=new LoginPackets.Profile(new UUID(1789,81),"Alex",List.of()),
            OTHER=new LoginPackets.Profile(new UUID(1789,82),"Steve",List.of());
    private static final String DIM="minecraft:the_nether";
    private static final List<String> LIVING=List.of("cow","mooshroom","pig","sheep","chicken","zombie","blaze");
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void eq(Object got,Object expected){if(!Objects.equals(got,expected))throw new AssertionError(got+" != "+expected);}
    private static ListTag vector(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag body(String family,int index,float hp){
        var uuid=new UUID(1789,100+index);
        return new CompoundTag(Map.of("id",new StringTag("minecraft:"+family),"UUID",new IntArrayTag(new int[]{0,1789,0,(int)uuid.getLeastSignificantBits()}),
                "Pos",vector(8.5,75+index/7*2,8.5),"Motion",vector(0,0,0),"Health",new FloatTag(hp),
                "NoAI",new ByteTag((byte)1),"NoGravity",new ByteTag((byte)1),"PersistenceRequired",new ByteTag((byte)1),
                "Tags",new ListTag(8,List.of(new StringTag("every"),new StringTag("is_"+family)))));
    }
    private static final ChunkPos FRINGE=new ChunkPos(4,0);
    private static CompoundTag item(ChunkPos at,int id){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:item"),"UUID",new IntArrayTag(new int[]{0,1789,0,id}),
                "Pos",vector(at.x()*16+8.5,75,at.z()*16+8.5),"Motion",vector(0,0,0),"NoGravity",new ByteTag((byte)1),
                "PickupDelay",new ShortTag((short)32767),"Item",new CompoundTag(Map.of("id",new StringTag("minecraft:stone"),"count",new IntTag(1)))));
    }
    public static void main(String[] args)throws Exception{
        String conf=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(conf==null)StandaloneSkip.missing("stock play assets");
        Path assets=Path.of(conf),root=Files.createTempDirectory("stock-living-count-tcp");
        try{
            Path world=root.resolve("world");StockWorldInitializer.createFlat(world,assets,42);fill(world);
            var disk=new ItemEntityAnvil(world.resolve("dimensions/minecraft/the_nether/entities"));
            var rows=new ArrayList<CompoundTag>();for(int i=0;i<7;i++)rows.add(body(LIVING.get(i),i,10));
            rows.add(item(new ChunkPos(0,0),200));
            disk.initializeIfAbsent(new ChunkPos(0,0),rows,0,()->{});
            var saves=new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC());
            for(var p:List.of(OP,OTHER))saves.save(p.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("playerGameType",new IntTag(1))),DIM,
                    new SavedPlayerPosition.Position(.5,64,.5),new SavedPlayerPosition.Rotation(0,0)));
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            exercise(world,assets,registry,true);
            eq(disk.read(new ChunkPos(0,0)).entities().size(),8);
            // Empty fringe inspection has not created region slots. Insert a
            // real nonempty saved lateral body during the closed-world cut.
            for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++)if(Math.abs(x)>2||Math.abs(z)>2)
                check(disk.read(new ChunkPos(x,z)).digest().isEmpty(),"empty fringe written "+x+","+z);
            disk.initializeIfAbsent(FRINGE,List.of(item(FRINGE,201)),0,()->{});
            var outside=disk.read(FRINGE);
            exercise(world,assets,registry,false);
            eq(disk.read(FRINGE),outside);eq(disk.read(new ChunkPos(0,0)).entities().size(),8);
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("stock living selector TCP: 2 cold worlds x2 encrypted peers,81 FULL/25 real entity owners/56 empty receipts,7 living and item counts/tags exact; nonempty lateral cold cut refused, no fringe writes/admission,4 drained saves");
    }
    private static void fill(Path world)throws Exception{
        var region=Files.createDirectories(world.resolve("dimensions/minecraft/the_nether/region"));
        var blocks=VanillaWorldRegistries.v26_4_1().blockStates();var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,blocks.size(),0);
        int stone=blocks.decode(new StringTag("minecraft:netherrack"));
        for(int x=0;x<16;x++)for(int z=0;z<16;z++)palette.set(x,15,z,stone);
        var floor=ChunkSectionNbt.create(3).withPalette(palette.kind(),blocks,palette);
        for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++){
            var at=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(at,0).withSection(floor);
            var data=new LinkedHashMap<>(doc.tag().children());data.put("isLightOn",new ByteTag((byte)1));
            try(var file=AnvilRegionFile.open(region,at.regionX(),at.regionZ(),false)){
                doc.withTag(new CompoundTag(data)).writeTo(file,AnvilCompression.DEFLATE,17);
            }
        }
    }
    private static void exercise(Path world,Path assets,PinnedVanillaRegistrySnapshot registry,boolean emptyFringe)throws Exception{
        var rate=new TickRate();var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),
                new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("living-selector-fixture",SERVER,32,true,rate,()->17L,2,1200,Duration.ofSeconds(8));
        var stop=new AtomicBoolean();var playing=new AtomicReference<List<PreparedCohortService.Player>>(List.of());
        var ready=new AtomicBoolean();var observed=new AtomicReference<OptionalLong>();
        var fullSeen=new AtomicInteger();var listedCount=new AtomicInteger();var fullCount=new AtomicInteger();
        var observer=new PreparedCohortService.AfterTick(){
            private PreparedCohortService.TicketedWorld owner;
            public void worldOpened(PreparedCohortService.TicketedWorld owner)throws java.io.IOException{
                this.owner=owner;var commands=new StockFunctionCommands();
                owner.bindFunctionRunner(callback->commands.scheduled(callback,owner.functions().orElseThrow(),
                        (cmd,permission)->{throw new AssertionError("fixture invoked "+cmd);}));
                owner.setGameRule("spawn_mobs",0);
            }
            public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players){
                playing.set(players);
                if(players.size()==2){
                    var n=owner.selectorLivingCount("minecraft:zombie",List.of("is_zombie"));observed.set(n);
                    try{
                        int full=0;var level=owner.level(DIM);
                        for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++)if(level.fullResident(new ChunkPos(x,z)))full++;
                        int owners=owner.liveItems(DIM).orElseThrow().loadedColumns().size();listedCount.set(owners);fullCount.set(full);
                        if(full==81&&owners==25)fullSeen.incrementAndGet();
                    }catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}
                    ready.set(n.isPresent()&&n.getAsLong()==1&&owner.selectorItemCount().equals(OptionalLong.of(1))
                            &&owner.selectorPigCount(List.of("every")).equals(OptionalLong.of(1)));
                }
                return !stop.get();
            }
            public int operatorLevel(UUID id){return id.equals(OP.id())?2:0;}
            public Optional<List<byte[]>> command(PreparedCohortService.Player player,String line,List<PreparedCohortService.Player> online,
                    PreparedCohortService.CommandAccess access)throws java.io.IOException{
                return StockExecuteCommand.execute(line,operatorLevel(player.id()),true,player,online,owner,access,
                        (cmd,who,players)->{throw new AssertionError("unexpected redirected dispatch "+cmd);});
            }
        };
        var out=new LiveBlockPublications();var factory=LocatorStockWorldFixture.factory(assets,registry,out,rate);
        var current=new WireServer.Status(2,0,"living selector fixture",List.of(),Optional.empty(),true,"");
        var authority=java.security.KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic();
        var chat=new PreparedCohortService.ChatPolicy(List.of(authority),100,100);
        try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2);
            var service=Executors.newSingleThreadExecutor()){
            final var addr=listener.boundAddress();
            var drive=service.submit(()->PreparedCohortService.runWithTicketedWorld(listener,world,registry,
                    (n,digest,ip)->List.of(OP,OTHER).stream().filter(p->p.name().equals(n)).findFirst(),policy,
                    (ack,placed)->new PreparedJoinPresentation.OwnerView(current,0,2,0,rate.snapshot(),recipes,effects,
                            new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,
                            Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                    observer,factory,out,chat));
            try(var sa=new Socket();var sb=new Socket()){
                var a=join(sa,addr,OP);var b=join(sb,addr,OTHER);
                SavedWorldTcpAdmissionTest.until(()->playing.get().size()==2);
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
                while((fullSeen.get()<12||emptyFringe&&!ready.get())&&System.nanoTime()<deadline&&!drive.isDone())Thread.sleep(10);
                check(fullSeen.get()>0&&listedCount.get()==25,"fixture FULL/real owner cut changed full="+fullCount.get()+" owners="+listedCount.get()+" known="+observed.get());
                if(emptyFringe){
                    check(ready.get(),"physically empty FULL fringe never proved: "+observed.get());
                    for(String family:LIVING){
                        count(reply(a,"execute if entity @e[type="+family+"]"),"commands.execute.conditional.pass_count",1);
                        count(reply(a,"execute if entity @e[type=minecraft:"+family+",tag=is_"+family+"]"),"commands.execute.conditional.pass_count",1);
                        count(reply(a,"execute unless entity @e[type="+family+",tag=every]"),"commands.execute.conditional.fail_count",1);
                        refused(reply(b,"execute if entity @e[type="+family+"]"));
                    }
                    count(reply(a,"execute if entity @e[type=item]"),"commands.execute.conditional.pass_count",1);
                    refused(reply(a,"execute as @e[type=zombie] run say no"));
                    refused(reply(a,"execute if entity @e[type=falling_block]"));
                    count(reply(a,"execute if entity @e[type=zombie,tag=is_zombie]"),"commands.execute.conditional.pass_count",1);
                }else{
                    check(fullSeen.get()>=12&&!ready.get()&&observed.get().isEmpty(),"nonempty fringe treated as complete");
                    refused(reply(a,"execute if entity @e[type=zombie]"));
                    refused(reply(a,"execute unless entity @e[type=zombie]"));
                    refused(reply(a,"execute if entity @e[type=item]"));
                    refused(reply(b,"execute if entity @e[type=zombie]"));
                }
                stop.set(true);drain(a);drain(b);
            }finally{
                stop.set(true);var result=drive.get(30,TimeUnit.SECONDS);
                check(result.exits().size()==2&&result.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"unhealthy cohort "+result.exits());
            }
        }
    }
    private static SavedWorldTcpAdmissionTest.Client join(Socket socket,InetSocketAddress addr,LoginPackets.Profile profile)throws Exception{
        socket.connect(addr);socket.setSoTimeout(20000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
        c.configure(profile,addr.getPort(),profile.id(),SERVER,false);
        check(Arrays.equals(ConfigurationPackets.finish(),c.read()),"finish");c.send(ConfigurationPackets.acceptedFinish());
        for(int i=0;i<512;i++){
            byte[] p=c.read();switch(name(p)){
                case "player_position"->{SavedWorldTcpAdmissionTest.ack(c,PlayJoinBootstrap.readPosition(p));c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));}
                case "chunk_batch_finished"->{c.send(PlayWorldPackets.writeBatchAcknowledged(30));return c;}
                default->{}
            }
        }
        throw new AssertionError("no chunk batch");
    }
    private static CompoundTag translated(Tag tag){
        var msg=(CompoundTag)tag;if(msg.children().get("extra") instanceof ListTag extra)msg=(CompoundTag)extra.elements().getFirst();return msg;
    }
    private static void count(Tag tag,String key,int n){
        var c=translated(tag);eq(c.children().get("translate"),new StringTag(key));eq(((ListTag)c.children().get("with")).elements(),List.of(new IntTag(n)));
    }
    private static void refused(Tag tag){check(Set.of(new StringTag("command.unknown.command"),new StringTag("chat.disabled.invalid_command_signature"))
            .contains(translated(tag).children().get("translate")),"command should be refused "+tag);}
    private static Tag reply(SavedWorldTcpAdmissionTest.Client c,String line)throws Exception{
        c.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command(line)));
        for(int i=0;i<512;i++){var p=c.read();if(name(p).equals("system_chat"))return PlayChatPresentation.decodeSystem(p).content();}
        throw new AssertionError("missing command reply "+line);
    }
    private static String name(byte[] p)throws Exception{return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt());}
    private static void drain(SavedWorldTcpAdmissionTest.Client c)throws Exception{for(int i=0;i<1024;i++)if(c.next()==null)return;throw new AssertionError("did not drain");}
}
