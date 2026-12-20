package calcite;

import calcite.runtime.StockPlayerCommands;
import calcite.runtime.StockGiveCommand;
import calcite.game.PlayerEffects;
import calcite.plugin.PluginEvent;
import calcite.plugin.PluginHost;
import calcite.plugin.PluginPlayerPresence;
import calcite.plugin.CohortPluginProvider;
import calcite.runtime.LiveBlockPublications;
import calcite.runtime.PlayerPlacement;
import calcite.runtime.PreparedCohortService;
import calcite.runtime.PreparedJoinPresentation;
import calcite.runtime.TickLoop;
import calcite.runtime.TickRate;
import calcite.wire.LoginConfigurationSession;
import calcite.wire.MojangSessionVerifier;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.PinnedStockRecipeBook;
import calcite.wire.PinnedStockRecipeProperties;
import calcite.wire.PinnedStockRecipeUpdate;
import calcite.wire.PinnedStockStonecutter;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayLevelInfoPackets;
import calcite.wire.PlayRecipePackets;
import calcite.wire.PlayerEffectPresentation;
import calcite.wire.PlayerRecipeBook;
import calcite.wire.PreparedCohortListener;
import calcite.wire.ProtocolException;
import calcite.wire.WireServer;
import calcite.world.PreparedOverworldEnvironment;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.ServiceLoader;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.random.RandomGenerator;

/** Online-mode entry point for an existing stock save. */
final class OnlineServer {
    static final String HELP = """
        java -jar calcite-java.jar --play --world DIR --assets DIR [--host HOST] [--port PORT]
          [--players COUNT] [--ticks COUNT] [--trusted-plugin ID=JAR]... [--wasm-plugin ID=FILE]...
          [--wasm-world-write ID]...
          [--operator UUID=LEVEL]...
        Assets directory must contain registry-wire-779.bin, surface.json.gz, carvers.json.gz,
        features.gz, structures.json.gz, server-26.4.1.jar, recipe-properties.tsv,
        stonecutter.tsv and recipe-book.tsv. The world must already exist.
        Online authentication requires access to the Mojang session service.
        Plugins are trusted local Java code. Defaults are 127.0.0.1:25565 and 20 players.
        WebAssembly plugins require the optional Chicory runtime and receive events, commands and persistence capabilities.
        Grant world writes explicitly for each WebAssembly plugin with --wasm-world-write ID.
        Grant authenticated player operator levels 1 through 4 with --operator UUID=LEVEL.
        The online watchdog reads max-tick-time from server.properties (default 60000 ms; nonpositive disables it).
        """;

    private record Options(Path world, Path assets, String host, int port, int players, long ticks,
                           Map<String, Path> plugins,Map<String,Path> wasm, Set<String> wasmWorldWrite,
                           Map<UUID,Integer> operators) {}

    private static Options options(String[] args) {
        Path world = null, assets = null;
        String host = "127.0.0.1";
        int port = 25565, players = 20;
        long ticks = Long.MAX_VALUE;
        var plugins = new LinkedHashMap<String, Path>();
        var wasm = new LinkedHashMap<String,Path>();
        var wasmWorldWrite = new HashSet<String>();
        var operators = new LinkedHashMap<UUID,Integer>();
        var seen = new HashSet<String>();
        for (int i = 0; i < args.length; i++) {
            String key = args[i];
            if (!key.equals("--trusted-plugin")&&!key.equals("--wasm-plugin")&&!key.equals("--wasm-world-write")&&!key.equals("--operator")
                    && !seen.add(key)) throw new IllegalArgumentException("duplicate " + key);
            if (++i >= args.length || args[i].isBlank() || args[i].startsWith("--"))
                throw new IllegalArgumentException("missing value for " + key);
            String value = args[i];
            switch (key) {
                case "--world" -> world = Path.of(value);
                case "--assets" -> assets = Path.of(value);
                case "--host" -> host = value;
                case "--port" -> port = Integer.parseInt(value);
                case "--players" -> players = Integer.parseInt(value);
                case "--ticks" -> ticks = Long.parseLong(value);
                case "--operator" -> {
                    int at=value.indexOf('=');
                    if(at<=0||at==value.length()-1)throw new IllegalArgumentException("expected UUID=LEVEL");
                    String raw=value.substring(0,at);
                    UUID id=UUID.fromString(raw);
                    int level=Integer.parseInt(value.substring(at+1));
                    if(!id.toString().equalsIgnoreCase(raw)||level<1||level>4||operators.putIfAbsent(id,level)!=null)
                        throw new IllegalArgumentException("invalid or duplicate operator");
                }
                case "--wasm-world-write" -> {
                    if (!wasmWorldWrite.add(value)) throw new IllegalArgumentException("duplicate world-write grant");
                }
                case "--trusted-plugin", "--wasm-plugin" -> {
                    int at = value.indexOf('=');
                    var target=key.equals("--wasm-plugin")?wasm:plugins;
                    if (at <= 0 || at == value.length() - 1 ||
                            target.putIfAbsent(value.substring(0, at), Path.of(value.substring(at + 1))) != null)
                        throw new IllegalArgumentException("expected unique ID=JAR");
                }
                default -> throw new IllegalArgumentException("unknown option " + key);
            }
        }
        if (world == null || assets == null || port < 0 || port > 65535 || players < 2 || players > 64 || ticks < 1)
            throw new IllegalArgumentException("world, assets or limits invalid");
        if(wasm.keySet().stream().anyMatch(plugins::containsKey))throw new IllegalArgumentException("duplicate plugin ID");
        if (!wasm.keySet().containsAll(wasmWorldWrite))
            throw new IllegalArgumentException("world-write grant requires a matching WebAssembly plugin");
        return new Options(world, assets, host, port, players, ticks,
                java.util.Collections.unmodifiableMap(plugins),java.util.Collections.unmodifiableMap(wasm),Set.copyOf(wasmWorldWrite),
                Map.copyOf(operators));
    }

    static int run(String[] args) {
        if (args.length == 1 && args[0].equals("--help")) { System.out.print(HELP); return 0; }
        Options options;
        try { options = options(args); }
        catch (IllegalArgumentException error) { System.err.println("Invalid play options: " + error.getMessage()); return 2; }
        var stopping = new AtomicBoolean();
        var finished = new CountDownLatch(1);
        Thread shutdown = Thread.ofPlatform().name("calcite-online-shutdown").unstarted(() -> {
            stopping.set(true);
            try { finished.await(30, TimeUnit.SECONDS); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        });
        Runtime.getRuntime().addShutdownHook(shutdown);
        try {
            serve(options, stopping);
            return 0;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt(); System.err.println("Online server interrupted"); return 1;
        } catch (IOException | RuntimeException failure) {
            System.err.println("Online server failed: " + failure); return 1;
        } finally {
            finished.countDown();
            try { Runtime.getRuntime().removeShutdownHook(shutdown); } catch (IllegalStateException shuttingDown) {}
        }
    }

    private static PluginEvent event(String name, Map<String, byte[]> fields) {
        return new PluginEvent(name, PluginEvent.Scope.GLOBAL, false, fields, Set.of());
    }
    private static byte[] number(long value) {
        return ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(value).array();
    }
    private static byte[] playerId(PreparedCohortService.Player player) {
        return player.id().toString().getBytes(StandardCharsets.UTF_8);
    }

    private static calcite.config.OrderedProperties settings() {
        var path=Path.of("server.properties");
        try {
            return calcite.config.OrderedProperties.decode(Files.readAllBytes(path)).properties();
        }catch(java.nio.file.NoSuchFileException missing){
            // Use the stock defaults.
        }catch(IOException|IllegalArgumentException invalid){
            System.err.println("Failed to read server settings from "+path+": "+invalid.getMessage());
        }
        return new calcite.config.OrderedProperties();
    }

    private static TickLoop.WatchPolicy watchdog(calcite.config.OrderedProperties properties) {
        long maxLate=60_000;
        var raw=properties.get("max-tick-time");
        if(raw!=null)try{maxLate=Long.parseLong(raw);}catch(NumberFormatException ignored){}
        if(maxLate<=0)return null;
        return new TickLoop.WatchPolicy(Duration.ofMillis(maxLate),hang->{
            System.err.println("Server Watchdog: tick passed its deadline by " + hang.lateNanos()/1_000_000
                    + "ms (expected " + hang.expectedMillis() + "ms per tick); stopping when the owner can finish.");
            for(var frame:hang.ownerStack())System.err.println("\tat " + frame);
        });
    }

    private static void serve(Options opts, AtomicBoolean stopping) throws IOException, InterruptedException {
        if (!Files.isDirectory(opts.world)) throw new IOException("world directory does not exist: " + opts.world);
        var registry = PinnedVanillaRegistrySnapshot.load(opts.assets.resolve("registry-wire-779.bin"));
        var update = PinnedStockRecipeUpdate.compose(PinnedStockRecipeProperties.load(opts.assets.resolve("recipe-properties.tsv"), registry),
                PinnedStockStonecutter.load(opts.assets.resolve("stonecutter.tsv")));
        var catalog = PinnedStockRecipeBook.load(opts.assets.resolve("recipe-book.tsv"));
        var publications = new LiveBlockPublications();
        var rate = new TickRate();
        var properties=settings();
        var broadcast=properties.get("broadcast-console-to-ops");
        var factory = new OnlineWorldFactory(opts.assets, registry, (dimension, edit) -> publications.sink(dimension).accept(edit),
                rate::runs,broadcast==null||Boolean.parseBoolean(broadcast));
        var count = new AtomicInteger();
        var commandFeedback = new AtomicBoolean(true);
        var commandWorld = new java.util.concurrent.atomic.AtomicReference<StockPlayerCommands.World>();
        var liveWorld = new java.util.concurrent.atomic.AtomicReference<PreparedCohortService.TicketedWorld>();
        var policy = new PreparedCohortService.Policy("calcite-java", UUID.randomUUID(), 256, true, rate,
                () -> RandomGenerator.getDefault().nextLong(), opts.players, Long.MAX_VALUE, Duration.ofSeconds(10),watchdog(properties));
        try (var plugins = new PluginHost(opts.world.resolve("plugin-data"), opts.plugins.keySet());
             var verifier = new MojangSessionVerifier(Duration.ofSeconds(10))) {
            plugins.bindPermissions(id->opts.operators.getOrDefault(id,0),null);
            for (var entry : opts.plugins.entrySet())
                if (!plugins.inspect(entry.getValue()).id().equals(entry.getKey())) throw new IOException("plugin ID mismatch");
            var loaded = plugins.loadTrusted(List.copyOf(opts.plugins.values()));
            if (!loaded.rejected().isEmpty()) throw new IOException("plugin startup rejected: " + loaded.rejected());
            var address = new InetSocketAddress(InetAddress.getByName(opts.host), opts.port);
            try (var listener = PreparedCohortListener.bind(address, 200, 30000, opts.players,
                    () -> new WireServer.Status(opts.players, count.get(), "Calcite Java"))) {
                var lifecycle = new OnlinePluginLifecycle(plugins::dispatch);
                var presence = new PluginPlayerPresence(plugins);
                var observer = new PreparedCohortService.AfterTick() {
                    public void worldOpened(PreparedCohortService.TicketedWorld world) {
                        liveWorld.set(world);
                        lifecycle.ready();
                    }
                    public int operatorLevel(UUID id) { return opts.operators.getOrDefault(id,0); }
                    public calcite.wire.CommandTreePacket.Tree commandTree(PreparedCohortService.Player player,
                            calcite.wire.CommandTreePacket.Tree stock){
                        return calcite.command.StockCommandTree.withTickControls(stock,operatorLevel(player.id()));
                    }
                    public void beforeTick(long tick) {
                        plugins.startTick(tick);
                    }
                    public boolean continuePlaying(long tick, List<PreparedCohortService.Player> players) {
                        presence.update(players);
                        count.set(players.size());
                        plugins.dispatch(event("tick_end", Map.of("tick", number(tick))));
                        return !stopping.get() && tick < opts.ticks;
                    }
                    public void stopped() { lifecycle.stopping(); }
                    public void interacted(PreparedCohortService.Interaction interaction) {
                        plugins.dispatch(event("player_interaction", Map.of("source", playerId(interaction.source()),
                                "target", playerId(interaction.target()))));
                    }
                    @Override public void changedWorld(PreparedCohortService.Player player,String from) {
                        if(opts.plugins.isEmpty()||from.equals(player.dimension()))return;
                        // This notification only carries the committed change, not a destination decision.
                        plugins.dispatch(new PluginEvent("player_change_world",PluginEvent.Scope.REGION,false,
                                Map.of("player",playerId(player),
                                        "from",from.getBytes(StandardCharsets.UTF_8),
                                        "to",player.dimension().getBytes(StandardCharsets.UTF_8)),Set.of()));
                    }
                    public Optional<List<byte[]>> command(PreparedCohortService.Player player,String command,
                            List<PreparedCohortService.Player> players,PreparedCohortService.CommandAccess access) throws IOException {
                        var world=java.util.Objects.requireNonNull(liveWorld.get(),"world not opened");
                        int permission=operatorLevel(player.id());
                        var tick=StockPlayerCommands.tickControl(command,permission,commandFeedback.get(),rate,
                                access::tickingStep,access::tickingState,access::sprintFinished,world::bringAutosaveForward);
                        if(tick.isPresent())return tick;
                        var give=StockGiveCommand.execute(command,permission,commandFeedback.get(),player,players,access);
                        if(give.isPresent())return give;
                        var difficulty=world.difficulty().orElseThrow(()->new IOException("difficulty unavailable"));
                        var requestedDifficulty=StockPlayerCommands.difficultyEdit(command,permission);
                        if(requestedDifficulty.isPresent()) {
                            var wanted=requestedDifficulty.orElseThrow();
                            boolean changed=world.changeDifficulty(wanted);
                            return Optional.of(StockPlayerCommands.difficultyChange(wanted,changed,commandFeedback.get()));
                        }
                        var namedTime=StockPlayerCommands.namedTime(command,permission,commandFeedback.get(),
                                player.dimension(),registry,world,access);
                        if(namedTime.isPresent())return namedTime;
                        var clock=world.commandClock(player.dimension());
                        var control=StockPlayerCommands.timeControl(command,permission);
                        if(control.isPresent())return Optional.of(StockPlayerCommands.applyTimeControl(
                                control.orElseThrow(),clock,player.dimension(),world,access,commandFeedback.get()));
                        var edit=StockPlayerCommands.timeEdit(command,permission);
                        if(edit.isPresent())return Optional.of(StockPlayerCommands.applyTimeEdit(
                                edit.orElseThrow(),clock,player.dimension(),world,access,commandFeedback.get()));
                        long gameTime=world.time(registry,player.dimension(),null).gameTime();
                        return StockPlayerCommands.execute(command,players,opts.players,commandFeedback.get(),
                                permission,new StockPlayerCommands.World(java.util.Objects.requireNonNull(commandWorld.get()).seed(),
                                        difficulty.difficulty().name().toLowerCase(java.util.Locale.ROOT)),gameTime,
                                player.dimension(),clock);
                    }
                };
                PreparedCohortService.AfterTick callbacks=observer;
                if(!opts.wasm.isEmpty()){
                    var providers=ServiceLoader.load(CohortPluginProvider.class).stream().toList();
                    if(providers.size()!=1)throw new IOException("exactly one WebAssembly cohort provider is required");
                    var modules=opts.wasm.entrySet().stream().map(e->new CohortPluginProvider.Module(
                            e.getKey(),e.getValue(),(1L<<0)|(1L<<1)|(1L<<4)
                                    |(opts.wasmWorldWrite.contains(e.getKey())?1L<<2:0L),1L)).toList();
                    callbacks=providers.getFirst().get().wrap(modules,opts.world.resolve("wasm-plugin-data"),observer);
                }
                PreparedJoinPresentation.OwnerSource presentation = (ack, placed) -> view(opts.players, count.get(), rate, update,
                        catalog, placed,opts.operators.getOrDefault(ack.profile().id(),0));
                System.out.println("Online server listening on " + listener.boundAddress());
                var result = PreparedCohortService.runWithTicketedWorld(listener, opts.world, registry, verifier, policy,
                        presentation, callbacks, save->{
                            commandFeedback.set(save.commandFeedback());
                            commandWorld.set(new StockPlayerCommands.World(save.commandSeed(),save.metadata().difficulty().name()));
                            return factory.open(save);
                        }, publications);
                System.out.println("Stopped after " + result.ticks() + " ticks.");
            }
        }
    }

    private static PreparedJoinPresentation.OwnerView view(int capacity, int count, TickRate rate,
            PinnedStockRecipeUpdate update, PinnedStockRecipeBook catalog, PlayerPlacement.Join placed,int permission) throws IOException {
        CompoundTag data = placed.savedData() == null ? new CompoundTag(Map.of()) : placed.savedData();
        var slots = new ArrayList<PlayLevelInfoPackets.Stack>();
        // The ticketed inventory owner supplies the actual stack codec and contents during Play preparation.
        for (int i = 0; i < 46; i++) slots.add(PlayLevelInfoPackets.Stack.empty());
        var tab = new PlayRecipePackets.BookTab(false, false);
        var settings = new PlayRecipePackets.BookSettings(tab, tab, tab, tab);
        var book = PlayerRecipeBook.fromSaved(catalog.catalog(), data);
        if (book.isEmpty() && data.children().containsKey("recipeBook")) throw new ProtocolException("unsupported saved recipe book");
        var restored = book.orElseGet(() -> PlayerRecipeBook.fromDecoded(catalog.catalog(), List.of(), List.of(), settings));
        var recipes = new PreparedJoinPresentation.Recipes(update.update(), restored.settings(),
                calcite.wire.PlayRecipeBookPackets.packAdd(restored.snapshot()));
        var effects = PlayerEffectPresentation.capture(PlayerEffects.read(data), List.of(), false, false);
        return new PreparedJoinPresentation.OwnerView(new WireServer.Status(capacity, count, "Calcite Java"), permission, 2, 0,
                rate.snapshot(), recipes, effects, new PreparedOverworldEnvironment.Levels(0,0,0,0),
                new PlayLevelInfoPackets.Content(0, 0, slots, PlayLevelInfoPackets.Stack.empty()));
    }
}
