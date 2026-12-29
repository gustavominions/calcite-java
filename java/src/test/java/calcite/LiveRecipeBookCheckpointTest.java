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
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import javax.crypto.CipherInputStream;
import javax.crypto.CipherOutputStream;

import static calcite.wire.MinecraftProtocol.State.*;

public final class LiveRecipeBookCheckpointTest {
    private static final UUID A=new UUID(506,205),B=new UUID(506,206),SERVER=new UUID(21,5);
    private static final LoginPackets.Profile ALPHA=new LoginPackets.Profile(A,"RecipeAlpha",List.of()),
            BETA=new LoginPackets.Profile(B,"RecipeBeta",List.of());
    private static final String STICK="minecraft:stick";
    private static final int COMPRESSION=32;

    public static void main(String[] args)throws Exception{
        var configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(configured==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(configured);
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        // Test-only catalog from one exact native stock display; production still
        // requires the authenticated full export, not a test construction.
        boolean wildcard=args.length==1&&args[0].equals("--wildcard");
        var catalog=wildcard?PinnedStockRecipeBook.load(assets.resolve("recipe-book.tsv")):fixtureCatalog();
        var parent=Files.createTempDirectory("live-recipe-checkpoint");
        try{
            var world=parent.resolve("world");
            StockWorldInitializer.createFlat(world,assets,42);
            var spawn=LevelDatFile.readCurrent(world).spawn().pos();
            var data=(CompoundTag)NbtCodec.readNetwork(fixture("learned-saved"));
            var saves=new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC());
            saves.save(A,PlayerSaveFiles.withPose(data,"minecraft:overworld",
                    new SavedPlayerPosition.Position(spawn.x()+.5,spawn.y(),spawn.z()+.5),new SavedPlayerPosition.Rotation(0,0)));
            run(world,assets,registry,catalog,wildcard);
            for(var id:wildcard?List.of(B):List.of(A,B)){
                var stored=saves.load(id).orElseThrow().data();
                byte[] observed=NbtCodec.writeNetwork(new CompoundTag(Map.of("recipeBook",stored.children().get("recipeBook"))));
                if(wildcard&&id.equals(B)){assert fullSaved(world,id);}
                else{
                    byte[] expected=id.equals(A)?fixture("seen-saved"):freshSeen();
                    assert Arrays.equals(observed,expected):"recipeBook "+id+" "+HexFormat.of().formatHex(observed);
                }
            }
            try(var reopened=SavedWorldStart.open(world)){assert reopened.metadata().name().equals("world");}
            System.out.println(wildcard?"LiveRecipeBookCheckpointTest: actual full 1798 display grants, 1791 unlock claims on disk":"LiveRecipeBookCheckpointTest: current + fresh ticketed stock owners, actual options/seen and command grant, exact native saved recipe NBT");
        }finally{try(var paths=Files.walk(parent)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }

    private static void run(Path world,Path assets,PinnedVanillaRegistrySnapshot registry,PinnedStockRecipeBook catalog,boolean wildcard)throws Exception{
        var stop=new AtomicBoolean();var ready=new AtomicBoolean();var checkpoint=new AtomicBoolean();
        var live=new AtomicReference<PreparedCohortService.TicketedWorld>();var peers=new AtomicReference<List<PreparedCohortService.Player>>(List.of());
        var tick=new AtomicLong();var granted=new AtomicInteger(-1);
        var busyGrants=new AtomicInteger();var completedCuts=new AtomicInteger();
        var staleCut=new AtomicReference<PreparedCohortService.LocalCheckpoint>();
        var rate=new TickRate();var out=new LiveBlockPublications();
        var factory=new OnlineWorldFactory(assets,registry,out,(dim,edit)->{},rate::runs,true);
        var policy=new PreparedCohortService.Policy("fixture",SERVER,COMPRESSION,true,rate,()->17L,2,3000,Duration.ofSeconds(8));
        var verifier=(LoginConfigurationSession.SessionVerifier)(name,digest,ip)->List.of(ALPHA,BETA).stream().filter(p->p.name().equals(name)).findFirst();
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
                    return !stop.get();
                }
                public boolean wantsLocalCheckpointCut(){return true;}
                public boolean continuePlaying(long number,List<PreparedCohortService.Player> current,boolean pending,
                        PreparedCohortService.LocalCheckpoint cut)throws IOException{
                    peers.set(current);tick.set(number);
                    if(checkpoint.getAndSet(false)){
                        var old=staleCut.getAndSet(cut);
                        if(old!=null)assert !old.save(()->{throw new AssertionError("stale busy grant");});
                        assert cut.save(()->busyGrants.incrementAndGet());
                        assert !cut.save(()->{throw new AssertionError("duplicate busy grant");});
                        completedCuts.incrementAndGet();
                    }
                    return !stop.get();
                }
                public int operatorLevel(UUID id){return 4;}
                public Optional<List<byte[]>> command(PreparedCohortService.Player sender,String command,
                        List<PreparedCohortService.Player> current,PreparedCohortService.CommandAccess access)throws IOException{
                    if(!sender.id().equals(B)||!command.startsWith("recipe give @s "))return Optional.empty();
                    String key=command.substring("recipe give @s ".length());
                    if(wildcard?!Set.of("minecraft:map_cloning","*").contains(key):!key.equals(STICK))return Optional.empty();
                    granted.set(access.editRecipes(List.of(sender.id()),true,key));
                    return Optional.of(List.of());
                }
            };
            var service=executor.submit(()->PreparedCohortService.runWithTicketedWorld(listener,world,registry,verifier,policy,
                    (ack,placed)->view(rate,catalog),observer,factory,out));
            try {
                waitFor(()->ready.get()||service.isDone());
                if(service.isDone())throw new AssertionError("service ended during startup: "+service.get());
                // The one-display continuity fixture retains its original A/current route.
                // Full-catalog wildcard mode independently exercises B/fresh, not the
                // artificial initial one-display fixture with the entire catalog.
                if(!wildcard)try(var socket=new Socket()){
                    socket.connect(listener.boundAddress(),10000);socket.setSoTimeout(30000);
                    var client=join(socket,ALPHA,listener.boundAddress().getPort(),true);
                    waitFor(()->!peers.get().isEmpty());
                    changeSeen(client);
                    long after=tick.get()+3;waitFor(()->tick.get()>=after);
                    checkpoint.set(true);
                    waitFor(()->savedBook(world,ALPHA.id(),expectedSeen(true)));
                    assert peers.get().stream().anyMatch(p->p.id().equals(A));
                    socket.shutdownOutput();
                    waitFor(()->peers.get().isEmpty());
                }
                try(var socket=new Socket()){
                    socket.connect(listener.boundAddress(),10000);socket.setSoTimeout(30000);
                    var client=join(socket,BETA,listener.boundAddress().getPort(),false);
                    waitFor(()->peers.get().stream().anyMatch(p->p.id().equals(B)));
                    if(wildcard){
                        // Wait for the received batch acknowledgement and loaded
                        // player's owner tick, rather than racing ingress at join.
                        long admittedTick=tick.get()+3;waitFor(()->tick.get()>=admittedTick);
                        for(String key:List.of("minecraft:map_cloning","*")){
                            granted.set(-1);
                            client.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("recipe give @s "+key)));
                            waitFor(()->granted.get()!=-1);
                            int displays=granted.get();
                            assert key.equals("*")?displays>0&&displays<=1790:displays==8:displays;
                            boolean seen=false;
                            for(int i=0;i<300&&!seen;i++){
                                byte[] body=client.read();
                                if(name(body).equals("recipe_book_add")){
                                    var add=PlayRecipeBookPackets.readAdd(body);
                                    client.recordBook(add);
                                    if(add.entries().size()==displays)seen=true;
                                }
                            }
                            assert seen;
                        }
                        assert client.bookDisplays.size()==1798:client.bookDisplays.size();
                    }else{
                        client.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("recipe give @s minecraft:stick")));
                        waitFor(()->granted.get()!=-1);
                        assert granted.get()==1;
                        boolean seen=false;
                        for(int i=0;i<300&&!seen;i++){
                            byte[] body=client.read();
                            if(name(body).equals("recipe_book_add")){
                                var add=PlayRecipeBookPackets.readAdd(body);
                                assert add.entries().stream().anyMatch(e->e.displayId()==1473);
                                seen=true;
                            }
                        }
                        assert seen;
                    }
                    changeSeen(client);
                    long after=tick.get()+3;waitFor(()->tick.get()>=after);
                    checkpoint.set(true);
                    waitFor(()->wildcard?fullSaved(world,BETA.id()):savedBook(world,BETA.id(),expectedSeen(false)));
                    assert peers.get().stream().anyMatch(p->p.id().equals(B));
                    socket.shutdownOutput();
                    waitFor(()->peers.get().isEmpty());
                }
            }finally{stop.set(true);}
            var done=service.get(30,TimeUnit.SECONDS);
            int cuts=wildcard?1:2;
            assert busyGrants.get()==cuts&&completedCuts.get()==cuts;
            for(var id:wildcard?List.of(B):List.of(A,B))assert done.exits().stream().anyMatch(e->e.player().equals(Optional.of(id))&&e.saved()&&e.failure().isEmpty());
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

    private static void changeSeen(Client c)throws Exception{
        c.send(PlayRecipeBookPackets.writeChange(new PlayRecipeBookPackets.ChangeSettings(
                PlayRecipeBookPackets.Tab.SMOKER,new PlayRecipePackets.BookTab(false,true))));
        c.send(PlayRecipeBookPackets.writeSeen(new PlayRecipeBookPackets.Seen(1473)));
    }

    private static Client join(Socket socket,LoginPackets.Profile profile,int port,boolean learned)throws Exception{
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
        boolean positioned=false,book=false;
        for(int i=0;i<512;i++){
            byte[] body=c.read();
            switch(name(body)){
                case "recipe_book_add" -> {
                    var add=PlayRecipeBookPackets.readAdd(body);
                    c.recordBook(add);
                    if(!book){
                        var entries=add.entries();
                        if(learned)assert Arrays.equals(body,fixture("learned-add"));
                        else assert entries.isEmpty();
                        book=true;
                    }
                }
                case "player_position" -> {
                    var pos=PlayJoinBootstrap.readPosition(body);
                    c.send(PlayMovementPackets.write(new PlayMovementPackets.TeleportAccepted(pos.teleportId(),pos.x(),pos.y(),pos.z(),pos.yaw(),pos.pitch())));
                    c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));positioned=true;
                }
                case "chunk_batch_finished" -> {
                    assert positioned&&book;
                    c.send(PlayWorldPackets.writeBatchAcknowledged(30));return c;
                }
                default -> {}
            }
        }
        throw new AssertionError("ticketed join did not send a chunk");
    }

    private static String name(byte[] body)throws Exception{
        return PacketRegistry.name(PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(body).varInt());
    }

    private static final class Client {
        InputStream in;OutputStream out;TcpFrameCodec frames=TcpFrameCodec.uncompressed();
        final Set<Integer> bookDisplays=new HashSet<>();
        void recordBook(PlayRecipeBookPackets.Add add){
            if(add.replace())bookDisplays.clear();
            for(var e:add.entries())assert bookDisplays.add(e.displayId()):"duplicate recipe display "+e.displayId();
        }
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

    private static byte[] expectedSeen(boolean saved){
        try{return saved?fixture("seen-saved"):freshSeen();}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }

    private static boolean fullSaved(Path world,UUID id){
        try{
            var saved=PlayerSaveFiles.readOnly(world.resolve("players/data")).load(id);
            if(saved.isEmpty()||!(saved.orElseThrow().data().children().get("recipeBook") instanceof CompoundTag book)
                    ||!(book.children().get("recipes") instanceof ListTag known)
                    ||known.elements().size()!=1791||!known.elements().contains(new StringTag("minecraft:map_cloning"))
                    ||!(book.children().get("toBeDisplayed") instanceof ListTag highlighted)
                    ||highlighted.elements().size()!=1790||!book.children().get("isSmokerFilteringCraftable").equals(new ByteTag((byte)1)))return false;
            var progress=new PlayerProgressFiles(world).loadAdvancements(id);
            if(progress.isEmpty())return false;
            var rows=progress.orElseThrow().progress();
            // The native crafting_table tick criterion grants that recipe first;
            // its already-completed OR advancement must not grant has_the_recipe.
            return rows.size()==1791&&rows.stream().filter(p->p.obtained().containsKey("has_the_recipe")).count()==1790
                    &&rows.stream().anyMatch(p->p.id().equals("minecraft:recipes/decorations/crafting_table")
                        &&p.obtained().containsKey("unlock_right_away")&&!p.obtained().containsKey("has_the_recipe"));
        }catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    private static boolean savedBook(Path world,UUID id,byte[] expected){
        try{
            var saved=PlayerSaveFiles.readOnly(world.resolve("players/data")).load(id);
            if(saved.isEmpty())return false;
            var book=saved.orElseThrow().data().children().get("recipeBook");
            if(book==null)return false;
            return Arrays.equals(expected,NbtCodec.writeNetwork(new CompoundTag(Map.of("recipeBook",book))));
        }catch(IOException failure){throw new UncheckedIOException(failure);}
    }

    private static byte[] freshSeen()throws IOException{
        // The fresh player never inherited the existing fixture's other tab settings.
        // Native book.pack writes these ordered learned/seen lists and only true flags.
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("recipes",new ListTag(8,List.of(new StringTag(STICK))));
        fields.put("toBeDisplayed",new ListTag(0,List.of()));
        fields.put("isSmokerFilteringCraftable",new ByteTag((byte)1));
        return NbtCodec.writeNetwork(new CompoundTag(Map.of("recipeBook",new CompoundTag(fields))));
    }

    private static byte[] fixture(String key)throws IOException{
        try(var in=Objects.requireNonNull(LiveRecipeBookCheckpointTest.class.getResourceAsStream("/calcite/wire/saved-learned-recipe-book-779.tsv"))){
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
