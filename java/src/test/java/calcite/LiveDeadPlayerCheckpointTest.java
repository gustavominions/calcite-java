package calcite;

import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import javax.crypto.CipherInputStream;
import javax.crypto.CipherOutputStream;

import static calcite.wire.MinecraftProtocol.State.*;


public final class LiveDeadPlayerCheckpointTest {
    private static final UUID ID=new UUID(506,208),SERVER=new UUID(21,5);
    private static final LoginPackets.Profile PLAYER=new LoginPackets.Profile(ID,"DeadPlayer",List.of());
    private static final int COMPRESSION=32;
    private static final String STICK="minecraft:stick";
    private static final CompoundTag DEATH_LOCATION=new CompoundTag(Map.of(
            "dimension",new StringTag("minecraft:overworld"),"pos",new IntArrayTag(new int[]{6,64,7})));
    private static final ListTag STOCK=new ListTag(10,List.of(new CompoundTag(Map.of(
            "Slot",new ByteTag((byte)0),"id",new StringTag(STICK),"count",new IntTag(3)))));

    public static void main(String[] args)throws Exception{
        var configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(configured==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(configured);
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var parent=Files.createTempDirectory("live-dead-checkpoint");
        try{
            var world=parent.resolve("world");
            StockWorldInitializer.createFlat(world,assets,42);
            var spawn=LevelDatFile.readCurrent(world).spawn().pos();
            var prior=(CompoundTag)NbtCodec.readNetwork(fixture("learned-saved"));
            var fields=new LinkedHashMap<>(prior.children());
            fields.put("Health",new FloatTag(0));fields.put("DeathTime",new ShortTag((short)18));
            fields.put("LastDeathLocation",DEATH_LOCATION);fields.put("Inventory",STOCK);
            fields.put("XpLevel",new IntTag(5));fields.put("XpTotal",new IntTag(55));fields.put("XpP",new FloatTag(.25F));
            var save=new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC());
            save.save(ID,PlayerSaveFiles.withPose(new CompoundTag(fields),"minecraft:overworld",
                    new SavedPlayerPosition.Position(spawn.x()+.5,spawn.y(),spawn.z()+.5),new SavedPlayerPosition.Rotation(0,0)));
            var stats=new PlayerStatistics(false);stats.awardCustom("deaths",3);new PlayerStatisticsFiles(world).save(ID,stats);
            run(world,assets,registry,fixtureCatalog());
            checkSaved(world,20);
            try(var reopened=SavedWorldStart.open(world)){assert reopened.metadata().name().equals("world");}
            checkSaved(world,20);
            System.out.println("LiveDeadPlayerCheckpointTest: two real encrypted admissions of saved dead player, death removal and resident stock autosave, untouched inventory/XP/deaths/location, cold reopen");
        }finally{try(var paths=Files.walk(parent)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }

    private static int checkSaved(Path world,int minimum)throws IOException{
        var saved=PlayerSaveFiles.readOnly(world.resolve("players/data")).load(ID).orElseThrow().data();
        var nbt=saved.children();
        assert nbt.get("Health").equals(new FloatTag(0));
        assert nbt.get("LastDeathLocation").equals(DEATH_LOCATION);
        assert nbt.get("Inventory").equals(STOCK):"retained stock lost: "+nbt.get("Inventory");
        assert nbt.get("XpLevel").equals(new IntTag(5))&&nbt.get("XpTotal").equals(new IntTag(55))&&nbt.get("XpP").equals(new FloatTag(.25F));
        assert new PlayerStatisticsFiles(world).load(ID,false).orElseThrow().value("minecraft:custom","minecraft:deaths")==3;
        assert nbt.get("DeathTime") instanceof ShortTag;
        int death=((ShortTag)nbt.get("DeathTime")).value();
        assert death>=minimum:"death tick "+death+" < "+minimum;
        return death;
    }

    private static void run(Path world,Path assets,PinnedVanillaRegistrySnapshot registry,PinnedStockRecipeBook catalog)throws Exception{
        var stop=new AtomicBoolean();var ready=new AtomicBoolean();var checkpoint=new AtomicBoolean();
        var live=new AtomicReference<PreparedCohortService.TicketedWorld>();var peers=new AtomicReference<List<PreparedCohortService.Player>>(List.of());
        var tick=new AtomicLong();
        var rate=new TickRate();var out=new LiveBlockPublications();
        var factory=new OnlineWorldFactory(assets,registry,out,(dim,edit)->{},rate::runs,true);
        var policy=new PreparedCohortService.Policy("fixture",SERVER,COMPRESSION,true,rate,()->17L,2,3000,Duration.ofSeconds(8));
        var verifier=(LoginConfigurationSession.SessionVerifier)(name,digest,ip)->name.equals(PLAYER.name())?Optional.of(PLAYER):Optional.empty();
        try(var listener=PreparedCohortListener.bind(PreparedLoopbackLauncher.Family.IPV4,0,200,30000,2);
            var executor=Executors.newSingleThreadExecutor()){
            var observer=new PreparedCohortService.AfterTick(){
                public void worldOpened(PreparedCohortService.TicketedWorld owner){
                    live.set(owner);
                    var commands=new StockFunctionCommands();
                    owner.bindFunctionRunner(callback->commands.scheduled(callback,owner.functions().orElseThrow(),(cmd,level)->Optional.empty()));
                    ready.set(true);
                }
                public boolean continuePlaying(long number,List<PreparedCohortService.Player> current){
                    peers.set(current);tick.set(number);
                    if(checkpoint.getAndSet(false))live.get().bringAutosaveForward(1);
                    return !stop.get();
                }
                public int operatorLevel(UUID id){return 4;}
            };
            var service=executor.submit(()->PreparedCohortService.runWithTicketedWorld(listener,world,registry,verifier,policy,
                    (ack,placed)->view(rate,catalog),observer,factory,out));
            try{
                waitFor(()->ready.get()||service.isDone());
                if(service.isDone())throw new AssertionError("service ended during startup: "+service.get());
                int before=18;
                for(int attempt=0;attempt<2;attempt++){
                    try(var socket=new Socket()){
                        socket.connect(listener.boundAddress(),10000);socket.setSoTimeout(30000);
                        join(socket,PLAYER,listener.boundAddress().getPort());
                        waitFor(()->peers.get().stream().anyMatch(p->p.id().equals(ID)&&p.health()==0&&!p.motion().profile().body().alive()));
                        long after=tick.get()+3;waitFor(()->tick.get()>=after);
                        checkpoint.set(true);
                        int minimum=Math.max(20,before+1);
                        waitFor(()-> {
                            try {
                                var saved=PlayerSaveFiles.readOnly(world.resolve("players/data")).load(ID).orElseThrow().data();
                                return saved.children().get("DeathTime") instanceof ShortTag time&&time.value()>=minimum;
                            }catch(IOException failure){throw new UncheckedIOException(failure);}
                        });
                        assert peers.get().stream().anyMatch(p->p.id().equals(ID)&&p.health()==0);
                        before=checkSaved(world,minimum);
                        socket.shutdownOutput();
                        waitFor(()->peers.get().isEmpty());
                        before=checkSaved(world,before);
                    }
                }
            }finally{stop.set(true);}
            var done=service.get(30,TimeUnit.SECONDS);
            assert done.exits().stream().filter(e->e.player().equals(Optional.of(ID))&&e.saved()&&e.failure().isEmpty()).count()==2:done;
        }
    }
    private static PreparedJoinPresentation.OwnerView view(TickRate rate,PinnedStockRecipeBook catalog){
        var tab=new PlayRecipePackets.BookTab(false,false);
        var empty=PlayRecipePackets.RegistryEntries.empty();
        // Initial recipe settings/book are replaced by the exact bound owner; fixture's
        // update omits unrelated crafting-property rows.
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),
                new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true),catalog);
        return new PreparedJoinPresentation.OwnerView(new WireServer.Status(2,0,"fixture"),4,2,0,rate.snapshot(),recipes,
                new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null)),
                new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,
                Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty()));
    }

    private static Client join(Socket socket,LoginPackets.Profile profile,int port)throws Exception{
        var c=new Client(socket);
        c.send(new MinecraftProtocol.Handshake(779,"localhost",port,MinecraftProtocol.Intent.LOGIN).encode());
        c.send(LoginPackets.writeHello(new LoginPackets.Hello(profile.name(),profile.id())));
        var key=LoginPackets.readServerKey(c.read());var pair=SessionCrypto.generateKey();
        var crypto=SessionCrypto.derive(779,key.salt(),true,false,pair,profile.name(),key.publicKey(),key.serverId());
        c.send(LoginPackets.writeClientKey(new LoginPackets.ClientKey(pair.getPublic().getEncoded(),crypto.integrityDigest())));
        assert LoginPackets.readApplyOptions(c.read())==LoginPackets.ENCRYPTION;
        c.send(LoginPackets.writeOptionsApplied());
        c.in=new CipherInputStream(c.in,crypto.cipher(true,false));c.out=new CipherOutputStream(c.out,crypto.cipher(false,true));
        assert LoginPackets.readCompression(c.read())==COMPRESSION;
        assert LoginPackets.readFinished(c.read()).profile().equals(profile);
        c.send(LoginPackets.writeLoginAcknowledged());c.frames=new TcpFrameCodec(COMPRESSION);
        ConfigurationPackets.readCustomPayload(PacketRegistry.Direction.CLIENTBOUND,c.read());
        ConfigurationPackets.readEnabledFeatures(c.read());
        ConfigurationPackets.readKnownPacks(PacketRegistry.Direction.CLIENTBOUND,c.read());
        c.send(ConfigurationPackets.writeKnownPacks(PacketRegistry.Direction.SERVERBOUND,List.of()));
        int finish=PacketRegistry.id(CONFIGURATION,PacketRegistry.Direction.CLIENTBOUND,"finish_configuration");
        boolean ready=false;
        for(int i=0;i<128&&!ready;i++)ready=new PacketReader(c.read()).varInt()==finish;
        assert ready;
        c.send(ConfigurationPackets.acceptedFinish());
        boolean positioned=false,healthy=false,event=false;
        for(int i=0;i<512;i++){
            byte[] body=c.read();
            switch(name(body)){
                case "set_health" -> {
                    var health=PlayRespawnPackets.readHealth(body);
                    assert health.health()==0:"saved dead player regained health";
                    healthy=true;
                }
                case "entity_event" -> {
                    if(PlayJoinBootstrap.readEntityEvent(body).event()==60)event=true;
                }
                case "player_position" -> {
                    var pos=PlayJoinBootstrap.readPosition(body);
                    c.send(PlayMovementPackets.write(new PlayMovementPackets.TeleportAccepted(pos.teleportId(),pos.x(),pos.y(),pos.z(),pos.yaw(),pos.pitch())));
                    c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));positioned=true;
                }
                case "chunk_batch_finished" -> c.send(PlayWorldPackets.writeBatchAcknowledged(30));
                default -> {}
            }
            if(positioned&&healthy&&event)return c;
        }
        throw new AssertionError("ticketed dead join did not retain death and remove body");
    }

    private static String name(byte[] body)throws Exception{
        return PacketRegistry.name(PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(body).varInt());
    }

    private static final class Client {
        InputStream in;OutputStream out;TcpFrameCodec frames=TcpFrameCodec.uncompressed();
        Client(Socket socket)throws IOException{in=socket.getInputStream();out=socket.getOutputStream();}
        void send(byte[] bytes)throws IOException{frames.write(out,bytes);out.flush();}
        byte[] read()throws IOException{var bytes=frames.read(in);if(bytes==null)throw new EOFException("closed before fixture packet");return bytes;}
    }

    private static PinnedStockRecipeBook fixtureCatalog()throws Exception{
        var planks=new PlayRecipeBookPackets.NamedTag("minecraft:planks");
        var slot=new PlayRecipeBookPackets.IngredientSlot(planks);
        var shape=new PlayRecipeBookPackets.Shaped(1,2,List.of(slot,slot),new PlayRecipeBookPackets.Stack(StockItemData.id(STICK),4),
                new PlayRecipeBookPackets.Item(StockItemData.id("minecraft:crafting_table")));
        var display=new PlayRecipeBookPackets.Entry(1473,shape,OptionalInt.of(73),PlayRecipeBookPackets.Category.CRAFTING_MISC,
                Optional.of(List.of(planks,planks)),false,false);
        var constructor=PinnedStockRecipeBook.class.getDeclaredConstructor(List.class);
        constructor.setAccessible(true);
        return constructor.newInstance(List.of(new PlayerRecipeBook.Recipe(STICK,false,true,List.of(display))));
    }

    private static byte[] fixture(String key)throws IOException{
        try(var in=Objects.requireNonNull(LiveDeadPlayerCheckpointTest.class.getResourceAsStream("/calcite/wire/saved-learned-recipe-book-779.tsv"))){
            for(var row:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList()){
                var parts=row.split("\\t",2);
                if(parts[0].equals(key))return HexFormat.of().parseHex(parts[1]);
            }
        }
        throw new IOException("missing native recipe fixture "+key);
    }

    private static void waitFor(java.util.function.BooleanSupplier condition)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(90);
        while(!condition.getAsBoolean()){
            if(System.nanoTime()>deadline)throw new AssertionError("timed out waiting for owner");
            Thread.sleep(10);
        }
    }
}
