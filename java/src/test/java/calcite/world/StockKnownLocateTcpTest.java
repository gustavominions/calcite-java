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

public final class StockKnownLocateTcpTest {
    private static final UUID SERVER=new UUID(819,40);
    private static final LoginPackets.Profile OP=new LoginPackets.Profile(new UUID(819,1),"Alex",List.of()),
            OTHER=new LoginPackets.Profile(new UUID(819,2),"Steve",List.of());
    private static final String DIM="minecraft:the_nether",FORT="minecraft:fortress";
    public static void main(String[] args)throws Exception{
        String conf=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(conf==null)StandaloneSkip.missing("stock play assets");
        Path assets=Path.of(conf),root=Files.createTempDirectory("stock-locate-tcp");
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
            fill(world);
            var saves=new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC());
            for(var p:List.of(OP,OTHER))saves.save(p.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("playerGameType",new IntTag(1))),DIM,
                    new SavedPlayerPosition.Position(.5,64,.5),new SavedPlayerPosition.Rotation(0,0)));
            exercise(world,assets,PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin")));
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("actual encrypted stock Nether Play: operator same-source locate, ordinary/nested/unknown refused, preprocessing preserved, next turn healthy");
    }
    private static void fill(Path world)throws Exception{
        var region=Files.createDirectories(world.resolve("dimensions/minecraft/the_nether/region"));
        var blocks=VanillaWorldRegistries.v26_4_1().blockStates();
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,blocks.size(),0);
        int stone=blocks.decode(new StringTag("minecraft:netherrack"));
        for(int x=0;x<16;x++)for(int z=0;z<16;z++)palette.set(x,15,z,stone);
        var floor=ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,blocks,palette);
        var box=new CompoundTag(Map.of("id",new StringTag("minecraft:nebcr"),"BB",new IntArrayTag(new int[]{0,32,0,5,48,5}),"O",new IntTag(0),"GD",new IntTag(0)));
        var start=new CompoundTag(Map.of("ChunkX",new IntTag(0),"ChunkZ",new IntTag(0),"references",new IntTag(0),"Children",new ListTag(10,List.of(box))));
        for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++){
            var at=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(at,0).withSection(floor);
            var data=new LinkedHashMap<>(doc.tag().children());data.put("isLightOn",new ByteTag((byte)1));
            data.put("structures",new CompoundTag(Map.of("starts",new CompoundTag(x==0&&z==0?Map.of(FORT,start):Map.of()))));
            try(var file=AnvilRegionFile.open(region,at.regionX(),at.regionZ(),false)){
                doc.withTag(new CompoundTag(data)).writeTo(file,AnvilCompression.DEFLATE,17);
            }
        }
    }
    private static void exercise(Path world,Path assets,PinnedVanillaRegistrySnapshot registry)throws Exception{
        var rate=new TickRate();var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("locate-fixture",SERVER,32,true,rate,()->17L,2,1200,Duration.ofSeconds(8));
        var stop=new AtomicBoolean();var playing=new AtomicReference<List<PreparedCohortService.Player>>(List.of());var requests=new AtomicInteger();
        var observer=new PreparedCohortService.AfterTick(){
            public void worldOpened(PreparedCohortService.TicketedWorld owner){
                var commands=new StockFunctionCommands();
                owner.bindFunctionRunner(callback->commands.scheduled(callback,owner.functions().orElseThrow(),
                        (cmd,permission)->{throw new AssertionError("fixture invoked "+cmd);}));
            }
            public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players){playing.set(players);return !stop.get();}
            public int operatorLevel(UUID id){return id.equals(OP.id())?2:0;}
            public Optional<String> preprocessCommand(PreparedCohortService.Player p,String command){
                return command.equals("locate structure fortress")?Optional.empty():Optional.of(command);
            }
            public Optional<List<byte[]>> command(PreparedCohortService.Player player,String command,List<PreparedCohortService.Player> online,PreparedCohortService.CommandAccess access)throws java.io.IOException{
                requests.incrementAndGet();
                return StockLocateCommand.execute(command,operatorLevel(player.id()),true,player,access);
            }
        };
        var out=new LiveBlockPublications();var factory=LocatorStockWorldFixture.factory(assets,registry,out,rate);
        var current=new WireServer.Status(2,0,"locate fixture",List.of(),Optional.empty(),true,"");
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
                // Both players share the held centre; only OP gets the locate response.
                Tag located=reply(a,"locate structure minecraft:fortress");
                eq(((CompoundTag)located).children().get("translate"),new StringTag("commands.locate.structure.success"));
                var unknown=new CompoundTag(Map.of("translate",new StringTag("command.unknown.command")));
                refused(reply(b,"locate structure minecraft:fortress"));
                eq(reply(a,"locate structure minecraft:bastion_remnant"),unknown);
                refused(reply(a,"execute in minecraft:the_nether run locate structure minecraft:fortress"));
                int before=requests.get();a.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("locate structure fortress")));
                a.send(new PlayCommandSuggestions.Request(77,"/trigger ").encode());
                for(int i=0;i<256;i++){
                    var pkt=a.read();if(name(pkt).equals("system_chat"))throw new AssertionError("cancelled or repeated locate");
                    if(name(pkt).equals("command_suggestions")){var r=new PacketReader(pkt);r.varInt();if(r.varInt()==77)break;}
                }
                eq(requests.get(),before);
                eq(reply(a,"locate structure minecraft:fortress"),located);
                stop.set(true);drain(a);drain(b);
            }finally{
                stop.set(true);
                var result=drive.get(30,TimeUnit.SECONDS);
                if(result.exits().size()!=2||result.exits().stream().anyMatch(e->!e.saved()||e.failure().isPresent()))
                    throw new AssertionError("unhealthy cohort "+result.exits());
            }
        }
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
