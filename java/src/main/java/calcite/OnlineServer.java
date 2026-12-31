package calcite;

import calcite.runtime.StockPlayerCommands;
import calcite.runtime.StockGiveCommand;
import calcite.runtime.StockWorldCommands;
import calcite.runtime.StockScoreboardCommands;
import calcite.runtime.StockDataCommands;
import calcite.runtime.StockBorderCommands;
import calcite.game.PlayerEffects;
import calcite.plugin.PluginEvent;
import calcite.plugin.PluginHost;
import calcite.plugin.PluginPlayerPresence;
import calcite.runtime.LiveBlockPublications;
import calcite.runtime.PlayerPlacement;
import calcite.runtime.PreparedCohortService;
import calcite.runtime.PreparedJoinPresentation;
import calcite.runtime.TickLoop;
import calcite.runtime.TickRate;
import calcite.runtime.ReplayInputTape;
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
import calcite.wire.StockStatusRoster;
import calcite.wire.StockServerList;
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
import java.util.Arrays;
import java.util.Locale;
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
import java.util.random.RandomGenerator;

/** Online-mode entry point for an existing or explicitly created stock save. */
final class OnlineServer {
    static final String HELP = """
        java -jar calcite-java.jar --play --world DIR --assets DIR [--host HOST] [--port PORT]
          [--create-seed SEED | --create-flat-seed SEED | --create-from-properties] [--bonus-chest] [--players COUNT] [--ticks COUNT] [--trusted-plugin ID=JAR]... [--wasm-plugin ID=FILE]... [--native-plugin ID=FILE]...
          [--wasm-world-write ID]... [--native-world-write ID]...
          [--operator UUID=LEVEL]...
          [--record-replay NEW_FILE] (local supervised stock restart uses NEW_FILE.generation-N)
          [--rescue-journal DIR] [--rescue-journal-max-mb MIB]
          [--chat-keys PEM_FILE]
          [--local-plugin-pack ZIP --local-plugin-pack-sha1 SHA1]
          [--next-local-plugin-pack ZIP | --next-local-plugin-pack-folder DIR | --next-local-plugin-pack-entries NBT]
          [--next-local-plugin-pack-sha1 SHA1 | --remove-local-plugin-pack]
            (explicit local holder only; stdin refresh-registry; same pinned registries)
        Assets directory must contain registry-wire-779.bin, surface.json.gz, carvers.json.gz,
        features.gz, structures.json.gz, server-26.4.1.jar, recipe-properties.tsv,
        stonecutter.tsv and recipe-book.tsv. The world must already exist unless
        a creation seed is given. --create-seed creates a normal world with structures.
        --create-flat-seed creates a classic flat world without structures. Both require a new path.
        --create-from-properties uses the stock normal or flat server.properties generator only for a new world.
        --bonus-chest adds the initial bonus chest when creating a world.
        Online authentication requires access to the Mojang session service.
        An explicit local plugin pack is optional: its pinned lowercase SHA-1 and local ZIP must
        match on every start, using numeric loopback with a fixed port. It cannot be combined with
        a configured resource-pack URL or recording. No remote pack is uploaded or downloaded.
        --local-idle-seconds N: supervised numeric loopback only; clean idle stop releases the port, local console wake restarts.
        --local-network-sleep: explicit IPv4 loopback gate retains port, answers status and wakes on a modern login handshake.
        Local supervised loopback console: update channel [release|nightly]; changes only local release selection.
        Local supervised numeric loopback stock console: data modify entity <uuid> block_pos set value [I;x,y,z]
        moves an already-held empty ordinary frame or painting; existing world, no clients, plugins or recording.
        calcite.properties deep-sleep=true enables the same supported supervised stock loopback gate; deep-sleep-after-seconds defaults to 60.
        --hold-failed-function ID=SHA256: select an exact logged function crash context on a local existing world; hold applies only to that source revision.
        --recover-function-crashes: supervised loopback with no clients; recover one exact terminal function fault after a clean save drain, never generic I/O.
        --local-hang-seconds N: supervised loopback heartbeat guard; local checkpoint-world gets a bounded 150s disk grace, never force-kills.
        --chat-keys enables secure chat using operator-supplied PEM RSA service public keys.
        Recording creates a new file containing Play input, including player chat.
        The recording covers owner events and is not a complete online replay.
        Plugins are trusted local Java code. Defaults are 127.0.0.1:25565 and 20 players.
        WebAssembly plugins require the optional Chicory runtime and receive events, commands and persistence capabilities.
        Grant world writes explicitly for each WebAssembly plugin with --wasm-world-write ID.
        Native plugins require the optional JNA runtime and execute trusted code with process privileges.
        Grant world writes explicitly for each native plugin with --native-world-write ID.
        Grant authenticated player operator levels 1 through 4 with --operator UUID=LEVEL.
        Rescue journaling is opt-in. Use a dedicated directory outside the world; the rotation
        threshold defaults to 256 MiB and accepts 16 through 256 MiB.
        With rescue journaling on, sync-chunk-writes=false coalesces existing ordinary inline
        terrain, stationary stock item and canonical POI repair batch forces; other writes remain synchronous.
        calcite.properties sets pending-connections-per-address (default 32; 0 disables the per-address limit).
        gpu-worldgen accepts off, pregen or always; this Java port currently generates chunks on the CPU.
        The online watchdog reads max-tick-time from server.properties (default 60000 ms; nonpositive disables it).
        """;

    private record Options(Path world, Path assets, Path recordReplay, Path chatKeys, Path rescueJournal, long rescueBytes, Long createSeed, Long createFlatSeed, boolean createFromProperties, boolean bonusChest, String host, int port, int players, long ticks,
                           Map<String, Path> plugins,Map<String,Path> wasm, Set<String> wasmWorldWrite,
                           Map<String,Path> nativePlugins, Set<String> nativeWorldWrite,
                           Map<UUID,Integer> operators,Path localPluginPack,String localPluginPackSha1,int localIdleSeconds,String holdFailedFunction,Path nextPluginPack,calcite.wire.LocalPluginPack.Source nextPluginPackSource,String nextPluginPackSha1,boolean removePluginPack,boolean recoverFunctionCrashes,int localHangSeconds,boolean localNetworkSleep,boolean liveRegionActors) {}

    private static Options options(String[] args) {
        Path world = null, assets = null, recordReplay = null, chatKeys = null, rescueJournal = null, localPluginPack = null;
        String localPluginPackSha1 = null,holdFailedFunction=null,nextPluginPackSha1=null;
        Path nextPluginPack=null;
        var nextPluginPackSource=calcite.wire.LocalPluginPack.Source.ZIP;
        long rescueMiB = 256;
        Long createSeed = null, createFlatSeed = null;
        String host = "127.0.0.1";
        int port = 25565, players = 20, localIdleSeconds=0,localHangSeconds=0;
        long ticks = Long.MAX_VALUE;
        var plugins = new LinkedHashMap<String, Path>();
        var wasm = new LinkedHashMap<String,Path>();
        var wasmWorldWrite = new HashSet<String>();
        var nativePlugins = new LinkedHashMap<String,Path>();
        var nativeWorldWrite = new HashSet<String>();
        var operators = new LinkedHashMap<UUID,Integer>();
        var seen = new HashSet<String>();
        for (int i = 0; i < args.length; i++) {
            String key = args[i];
            if (!key.equals("--trusted-plugin")&&!key.equals("--wasm-plugin")&&!key.equals("--wasm-world-write")
                    &&!key.equals("--native-plugin")&&!key.equals("--native-world-write")&&!key.equals("--operator")
                    && !seen.add(key)) throw new IllegalArgumentException("duplicate " + key);
            if(key.equals("--recover-function-crashes")||key.equals("--bonus-chest")||key.equals("--create-from-properties")||key.equals("--remove-local-plugin-pack")||key.equals("--local-network-sleep")||key.equals("--live-region-actors"))continue;
            if (++i >= args.length || args[i].isBlank() || args[i].startsWith("--"))
                throw new IllegalArgumentException("missing value for " + key);
            String value = args[i];
            switch (key) {
                case "--world" -> world = Path.of(value);
                case "--assets" -> assets = Path.of(value);
                case "--record-replay" -> recordReplay = Path.of(value);
                case "--chat-keys" -> chatKeys = Path.of(value);
                case "--local-plugin-pack" -> localPluginPack = Path.of(value);
                case "--local-plugin-pack-sha1" -> localPluginPackSha1 = value;
                case "--next-local-plugin-pack", "--next-local-plugin-pack-folder", "--next-local-plugin-pack-entries" -> {
                    if(nextPluginPack!=null)throw new IllegalArgumentException("choose one local pack replacement source");
                    nextPluginPack=Path.of(value);
                    nextPluginPackSource=switch(key){case "--next-local-plugin-pack-folder"->calcite.wire.LocalPluginPack.Source.FOLDER;
                        case "--next-local-plugin-pack-entries"->calcite.wire.LocalPluginPack.Source.ENTRIES;default->calcite.wire.LocalPluginPack.Source.ZIP;};
                }
                case "--next-local-plugin-pack-sha1" -> nextPluginPackSha1=value;
                case "--rescue-journal" -> rescueJournal = Path.of(value);
                case "--rescue-journal-max-mb" -> rescueMiB = Long.parseLong(value);
                case "--create-seed" -> createSeed = Long.parseLong(value);
                case "--create-flat-seed" -> createFlatSeed = Long.parseLong(value);
                case "--host" -> host = value;
                case "--port" -> port = Integer.parseInt(value);
                case "--players" -> players = Integer.parseInt(value);
                case "--ticks" -> ticks = Long.parseLong(value);
                case "--local-idle-seconds" -> localIdleSeconds=Integer.parseInt(value);
                case "--local-hang-seconds" -> localHangSeconds=Integer.parseInt(value);
                case "--hold-failed-function" -> holdFailedFunction=value;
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
                case "--native-world-write" -> {
                    if (!nativeWorldWrite.add(value)) throw new IllegalArgumentException("duplicate world-write grant");
                }
                case "--trusted-plugin", "--wasm-plugin", "--native-plugin" -> {
                    int at = value.indexOf('=');
                    var target=key.equals("--wasm-plugin")?wasm:key.equals("--native-plugin")?nativePlugins:plugins;
                    if (at <= 0 || at == value.length() - 1 ||
                            target.putIfAbsent(value.substring(0, at), Path.of(value.substring(at + 1))) != null)
                        throw new IllegalArgumentException("expected unique ID=JAR");
                }
                default -> throw new IllegalArgumentException("unknown option " + key);
            }
        }
        if (world == null || assets == null || port < 0 || port > 65535 || players < 2 || players > 64 || ticks < 1)
            throw new IllegalArgumentException("world, assets or limits invalid");
        if((localPluginPack==null)!=(localPluginPackSha1==null)
                ||localPluginPack!=null&&(!localPluginPackSha1.matches("[a-f0-9]{40}")||port==0
                ||!Set.of("127.0.0.1","::1").contains(host)||recordReplay!=null))
            throw new IllegalArgumentException("local plugin pack requires both ZIP and lowercase SHA-1, numeric loopback/fixed port and no recording");
        boolean removePluginPack=seen.contains("--remove-local-plugin-pack");
        if((nextPluginPack==null)!=(nextPluginPackSha1==null)||nextPluginPack!=null&&(!nextPluginPackSha1.matches("[a-f0-9]{40}")||removePluginPack)
                ||(nextPluginPack!=null||removePluginPack)&&(localPluginPack==null||createSeed!=null||createFlatSeed!=null||seen.contains("--create-from-properties")
                ||recordReplay!=null||chatKeys!=null||!wasm.isEmpty()||!nativePlugins.isEmpty()||!plugins.isEmpty()))
            throw new IllegalArgumentException("local pack refresh requires an existing stock server and explicit old/new pins or removal");
        if((createSeed!=null?1:0)+(createFlatSeed!=null?1:0)+(seen.contains("--create-from-properties")?1:0)>1)throw new IllegalArgumentException("choose one world creation seed");
        if(seen.contains("--bonus-chest")&&createSeed==null&&createFlatSeed==null&&!seen.contains("--create-from-properties"))
            throw new IllegalArgumentException("bonus chest requires a world creation seed");
        if(rescueMiB<16||rescueMiB>256||seen.contains("--rescue-journal-max-mb")&&rescueJournal==null)
            throw new IllegalArgumentException("rescue size requires a journal and must be 16 through 256 MiB");
        if(wasm.keySet().stream().anyMatch(plugins::containsKey)
                ||nativePlugins.keySet().stream().anyMatch(id->plugins.containsKey(id)||wasm.containsKey(id)))
            throw new IllegalArgumentException("duplicate plugin ID");
        if (!wasm.keySet().containsAll(wasmWorldWrite))
            throw new IllegalArgumentException("world-write grant requires a matching WebAssembly plugin");
        if (!nativePlugins.keySet().containsAll(nativeWorldWrite))
            throw new IllegalArgumentException("world-write grant requires a matching native plugin");
        if(seen.contains("--local-idle-seconds")&&(localIdleSeconds<1||port==0||!Set.of("127.0.0.1","::1").contains(host)
                ||createSeed!=null||createFlatSeed!=null||seen.contains("--create-from-properties")||recordReplay!=null
                ||localPluginPack!=null||ticks!=Long.MAX_VALUE))
            throw new IllegalArgumentException("local idle requires an existing loopback supervised world, fixed port and no recording, pack listener or tick limit");
        if(holdFailedFunction!=null&&(!Set.of("127.0.0.1","::1").contains(host)||createSeed!=null||createFlatSeed!=null
                ||seen.contains("--create-from-properties")||recordReplay!=null))
            throw new IllegalArgumentException("select a failed function only on an existing local non-recorded world");
        if(seen.contains("--recover-function-crashes")&&(!Set.of("127.0.0.1","::1").contains(host)||createSeed!=null||createFlatSeed!=null
                ||seen.contains("--create-from-properties")||recordReplay!=null||localPluginPack!=null||nextPluginPack!=null||removePluginPack||
                !plugins.isEmpty()||!wasm.isEmpty()||!nativePlugins.isEmpty()))
            throw new IllegalArgumentException("automatic function recovery requires existing supervised numeric loopback without plugins, recording or pack listener");
        if(seen.contains("--local-hang-seconds")&&(localHangSeconds<1||localHangSeconds>3600||
                !Set.of("127.0.0.1","::1").contains(host)||createSeed!=null||createFlatSeed!=null||
                seen.contains("--create-from-properties")||recordReplay!=null))
            throw new IllegalArgumentException("local hang guard requires an existing numeric loopback supervised world");
        boolean localNetworkSleep=seen.contains("--local-network-sleep");
        if(localNetworkSleep&&(localIdleSeconds<=0||!"127.0.0.1".equals(host)||port==0||!plugins.isEmpty()||!wasm.isEmpty()||!nativePlugins.isEmpty()
                ||chatKeys!=null||localPluginPack!=null||recordReplay!=null))
            throw new IllegalArgumentException("local network sleep requires existing supervised IPv4 loopback stock server and idle seconds");
        return new Options(world, assets, recordReplay, chatKeys, rescueJournal, rescueMiB << 20, createSeed, createFlatSeed, seen.contains("--create-from-properties"), seen.contains("--bonus-chest"), host, port, players, ticks,
                java.util.Collections.unmodifiableMap(plugins),java.util.Collections.unmodifiableMap(wasm),Set.copyOf(wasmWorldWrite),
                java.util.Collections.unmodifiableMap(nativePlugins),Set.copyOf(nativeWorldWrite),
                Map.copyOf(operators),localPluginPack,localPluginPackSha1,localIdleSeconds,holdFailedFunction,nextPluginPack,nextPluginPackSource,nextPluginPackSha1,removePluginPack,seen.contains("--recover-function-crashes"),localHangSeconds,localNetworkSleep,seen.contains("--live-region-actors"));
    }

    static int run(String[] args) {return run(args,null);}

    /** D2655: a recording cannot carry connections over to another process.
     * Only the existing explicitly held local stock owner may stop, close its
     * tape/world and record another immutable generation with the same options. */
    private static boolean recordingRestart(Options options){
        return options.recordReplay!=null&&options.createSeed==null&&options.createFlatSeed==null&&!options.createFromProperties
                &&Set.of("127.0.0.1","::1").contains(options.host)&&options.port!=0
                &&options.plugins.isEmpty()&&options.wasm.isEmpty()&&options.nativePlugins.isEmpty()
                &&options.chatKeys==null&&options.rescueJournal==null;
    }
    static String supervisedPackTarget(String[] args){
        if(!Arrays.asList(args).contains("--next-local-plugin-pack-sha1")&&!Arrays.asList(args).contains("--remove-local-plugin-pack"))return null;
        var o=options(args);return o.removePluginPack?"removed":o.nextPluginPackSha1;
    }
    static Optional<Path> supervisedRecording(String[] args){
        if(!Arrays.asList(args).contains("--record-replay"))return Optional.empty();
        var parsed=options(args);
        return recordingRestart(parsed)?Optional.of(parsed.recordReplay):Optional.empty();
    }

    /** Explicit local same-program successor cannot be combined with any
     * unported hot process, guest, recording, recovery or alternate owner. */
    static boolean supervisedLocalReleaseAllowed(String[] args){
        var o=options(args);
        return o.createSeed==null&&o.createFlatSeed==null&&!o.createFromProperties&&o.recordReplay==null
                &&o.chatKeys==null&&o.rescueJournal==null&&o.localPluginPack==null&&o.localIdleSeconds==0
                &&o.holdFailedFunction==null&&!o.recoverFunctionCrashes&&o.localHangSeconds==0
                &&o.plugins.isEmpty()&&o.wasm.isEmpty()&&o.nativePlugins.isEmpty()
                &&!o.liveRegionActors&&Set.of("127.0.0.1","::1").contains(o.host)&&o.port!=0&&o.ticks==Long.MAX_VALUE;
    }

    static int run(String[] args,LocalServerHolder.ChildControl holder) {
        if (args.length == 1 && args[0].equals("--help")) { System.out.print(HELP); return 0; }
        Options options;
        try { options = options(args); }
        catch (IllegalArgumentException error) { System.err.println("Invalid play options: " + error.getMessage()); return 2; }
        if((options.localIdleSeconds>0||options.recoverFunctionCrashes)&&holder==null){
            System.err.println("local idle or automatic function recovery requires --play-supervised");return 2;
        }
        if(options.localHangSeconds>0&&holder==null){
            System.err.println("--local-hang-seconds requires --play-supervised");return 2;
        }
        var stopping = new AtomicBoolean();
        var finished = new CountDownLatch(1);
        var status=new PreparedCohortService.ShutdownStatus();
        Thread shutdown = Thread.ofPlatform().name("calcite-online-shutdown").unstarted(() -> {
            stopping.set(true);
            try {
                if(!finished.await(30,TimeUnit.SECONDS)){
                    String waiting=status.waitingForDetails();
                    System.err.println("Server shutdown still waiting for "+
                            (waiting.equals("nothing")?"remaining server resources":waiting)+".");
                }
            }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        });
        Runtime.getRuntime().addShutdownHook(shutdown);
        try (var releaseChannel=holder!=null&&options.recordReplay==null&&Set.of("127.0.0.1","::1").contains(options.host)
                    &&options.createSeed==null&&options.createFlatSeed==null&&!options.createFromProperties
                    ?new calcite.world.ReleaseChannelOwner(Path.of("calcite.properties"),holder.localReleaseOffer(),
                            holder.localReleaseOffer()==null?null:holder::requestLocalUpdate):null) {
            if(holder==null&&(options.nextPluginPack!=null||options.removePluginPack))
                throw new IOException("local pack refresh requires the trusted local holder console");
            if(holder!=null){
                if(options.localHangSeconds>0)holder.enableHangGuard();
                // No JVM buffered-ahead bytes may be stranded in a sleeping
                // child; only the opt-in network gate uses this raw descriptor.
                var consoleInput=options.localNetworkSleep?new java.io.FileInputStream(java.io.FileDescriptor.in):System.in;
                holder.openConsole(consoleInput,options.createSeed==null&&options.createFlatSeed==null&&!options.createFromProperties&&(options.recordReplay==null||recordingRestart(options)),
                        localRegistryRefresh(options)||options.nextPluginPack!=null||options.removePluginPack,localPluginReload(options),
                        releaseChannel==null?null:releaseChannel::submit,localHangingMove(options),options.localNetworkSleep);
                if(holder.shouldStop())return 0;
            }
            var packAddress=options.localPluginPack==null?null:new InetSocketAddress(InetAddress.getByName(options.host),options.port);
            try(var localPack=packAddress==null?null:holder!=null&&holder.removedPack()?
                    calcite.wire.LocalPluginPack.resumeEmpty(packAddress):
                    calcite.wire.LocalPluginPack.open(options.localPluginPack,options.localPluginPackSha1,packAddress)){
                serve(options, stopping,status,holder,localPack,releaseChannel);
            }
            return 0;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt(); System.err.println("Online server interrupted"); return 1;
        } catch (IOException | RuntimeException failure) {
            System.err.println("Online server failed: " + failure);
            calcite.runtime.StockFunctionCommands.trace(failure).ifPresent(trace->printFunctionSites(trace.sites()));
            return 1;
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

    private static calcite.config.OrderedProperties settings(Path path) {
        try {
            return calcite.config.OrderedProperties.decode(Files.readAllBytes(path)).properties();
        }catch(java.nio.file.NoSuchFileException missing){
            // Use the stock defaults.
        }catch(IOException|IllegalArgumentException invalid){
            System.err.println("Failed to read server settings from "+path+": "+invalid.getMessage());
        }
        return new calcite.config.OrderedProperties();
    }

    private static boolean settingFlag(calcite.config.OrderedProperties properties,String key,boolean fallback){
        var value=properties.get(key);return value==null?fallback:Boolean.parseBoolean(value);
    }
    /** Native D2663 configuration is an operator's opt-in, never an
     * implicit new listener or permission. Resolve once in the existing holder. */
    static String[] supervisedArgs(String[] args){
        var config=settings(Path.of("calcite.properties"));
        if(!settingFlag(config,"deep-sleep",false)||Arrays.asList(args).contains("--local-idle-seconds")
                ||Arrays.asList(args).contains("--local-network-sleep"))return args;
        String os=System.getProperty("os.name","").toLowerCase(Locale.ROOT);
        return deepSleepArgs(args,config,settings(Path.of("server.properties")),os.contains("linux")||os.contains("mac")||os.contains("darwin"));
    }
    static String[] deepSleepArgs(String[] args,calcite.config.OrderedProperties config,
            calcite.config.OrderedProperties server,boolean platform){
        if(!settingFlag(config,"deep-sleep",false)||Arrays.asList(args).contains("--local-idle-seconds")
                ||Arrays.asList(args).contains("--local-network-sleep"))return args;
        if(!platform||!settingFlag(config,"crash-guard",true)||!settingFlag(config,"crash-keep-players",true)
                ||settingFlag(config,"record-inputs",false)||settingFlag(config,"velocity-forwarding",false)
                ||settingFlag(server,"enable-rcon",false)||settingFlag(server,"enable-query",false)
                ||settingFlag(server,"management-server-enabled",false)){
            System.err.println("deep-sleep unavailable: local gate prerequisites not met; server remains awake.");return args;
        }
        int after=60;var raw=config.get("deep-sleep-after-seconds");
        if(raw!=null)try{after=Integer.parseInt(raw);}catch(NumberFormatException ignored){}
        var candidate=Arrays.copyOf(args,args.length+3);candidate[args.length]="--local-idle-seconds";
        candidate[args.length+1]=Integer.toString(Math.max(1,after));candidate[args.length+2]="--local-network-sleep";
        try{options(candidate);return candidate;} // same actual stock/local CLI gates, no new authority
        catch(IllegalArgumentException unsupported){
            System.err.println("deep-sleep unavailable: requires an existing supervised stock IPv4 loopback server; server remains awake.");return args;
        }
    }

    static int pendingConnections(String value) {
        if(value!=null)try{return Math.max(0,Integer.parseInt(value));}catch(NumberFormatException ignored){}
        return 32;
    }

    private static void printFunctionSites(List<calcite.runtime.StockFunctionCommands.FunctionSite> sites){
        for(var site:sites)System.err.println("Function context: "+site.id()+" command "+site.commandIndex()+" source sha256="+site.sourceSha256());
    }
    private static TickLoop.WatchPolicy watchdog(calcite.config.OrderedProperties properties,
            calcite.runtime.StockFunctionCommands functions) {
        long maxLate=60_000;
        var raw=properties.get("max-tick-time");
        if(raw!=null)try{maxLate=Long.parseLong(raw);}catch(NumberFormatException ignored){}
        if(maxLate<=0)return null;
        return new TickLoop.WatchPolicy(Duration.ofMillis(maxLate),hang->{
            System.err.println("Server Watchdog: tick passed its deadline by " + hang.lateNanos()/1_000_000
                    + "ms (expected " + hang.expectedMillis() + "ms per tick); stopping when the owner can finish.");
            for(var frame:hang.ownerStack())System.err.println("\tat " + frame);
            printFunctionSites(functions.activeFunctions());
        });
    }

    private static int seconds(calcite.config.OrderedProperties properties,String key) {
        var raw=properties.get(key);
        if(raw!=null)try{return Integer.parseInt(raw);}catch(NumberFormatException ignored){}
        return 10;
    }

    private static boolean localPluginReload(Options opts)throws IOException{
        return !opts.plugins.isEmpty()&&localRegistryBase(opts);
    }
    private static boolean localRegistryRefresh(Options opts)throws IOException{
        return opts.plugins.isEmpty()&&localRegistryBase(opts);
    }
    private static boolean localHangingMove(Options opts)throws IOException{
        return localRegistryRefresh(opts)&&Set.of("127.0.0.1","::1").contains(opts.host)
                &&opts.nextPluginPack==null&&!opts.removePluginPack;
    }
    private static boolean localRegistryBase(Options opts)throws IOException{
        return opts.createSeed==null&&opts.createFlatSeed==null&&!opts.createFromProperties&&opts.recordReplay==null
                &&opts.chatKeys==null&&opts.localPluginPack==null&&opts.wasm.isEmpty()&&opts.nativePlugins.isEmpty()
                &&InetAddress.getByName(opts.host).isLoopbackAddress();
    }
    private static void serve(Options opts, AtomicBoolean stopping,PreparedCohortService.ShutdownStatus shutdown,
                              LocalServerHolder.ChildControl holder,calcite.wire.LocalPluginPack localPack,
                              calcite.world.ReleaseChannelOwner releaseChannel)
            throws IOException, InterruptedException {
        if (opts.createSeed == null && opts.createFlatSeed == null && !opts.createFromProperties && !Files.isDirectory(opts.world)) throw new IOException("world directory does not exist: " + opts.world);
        var registry = PinnedVanillaRegistrySnapshot.load(opts.assets.resolve("registry-wire-779.bin"));
        var update = PinnedStockRecipeUpdate.compose(PinnedStockRecipeProperties.load(opts.assets.resolve("recipe-properties.tsv"), registry),
                PinnedStockStonecutter.load(opts.assets.resolve("stonecutter.tsv")));
        var catalog = PinnedStockRecipeBook.load(opts.assets.resolve("recipe-book.tsv"));
        var learnableRecipes=catalog.recipes().stream().filter(recipe->!recipe.special())
                .map(calcite.wire.PlayerRecipeBook.Recipe::key).toList();
        var publications = new LiveBlockPublications();
        var rate = new TickRate();
        var propertyFile=Path.of("server.properties");
        boolean fromProperties=opts.createFromProperties
                && Files.notExists(opts.world.resolve("level.dat"),java.nio.file.LinkOption.NOFOLLOW_LINKS)
                && Files.notExists(opts.world.resolve("level.dat_old"),java.nio.file.LinkOption.NOFOLLOW_LINKS);
        var properties=fromProperties ? calcite.config.OrderedProperties.decode(Files.readAllBytes(propertyFile)).properties()
                : settings(propertyFile);
        if(localPack!=null)calcite.wire.ServerNetworkSettings.requireLocalPackCompatible(properties);
        var calciteProperties=settings(Path.of("calcite.properties"));
        if(holder==null&&settingFlag(calciteProperties,"deep-sleep",false))
            System.err.println("deep-sleep unavailable: requires --play-supervised; server remains awake.");
        calcite.config.GpuWorldgenSettings.load(calciteProperties).cpuFallbackNotice().ifPresent(System.err::println);
        int perAddress=pendingConnections(calciteProperties.get("pending-connections-per-address"));
        String rawLogIps=properties.get("log-ips");
        boolean logIps=rawLogIps==null||Boolean.parseBoolean(rawLogIps);
        var chat=opts.chatKeys==null?null:new PreparedCohortService.ChatPolicy(
                calcite.wire.TrustedChatKeys.load(opts.chatKeys),seconds(properties,"chat-spam-threshold-seconds"),
                seconds(properties,"command-spam-threshold-seconds"));
        var broadcast=properties.get("broadcast-console-to-ops");
        var bootBundle=calcite.world.VerifiedVanillaBundle.openForBoot(opts.assets.resolve("server-26.4.1.jar"),Path.of("cache"));
        var factory = new OnlineWorldFactory(opts.assets, registry, publications, (dimension, edit) -> publications.sink(dimension).accept(edit),
                rate::runs,broadcast==null||Boolean.parseBoolean(broadcast),!opts.wasm.isEmpty()||!opts.nativePlugins.isEmpty(),bootBundle);
        var scheduling=calcite.config.StockSchedulingSettings.here(calciteProperties,opts.liveRegionActors);
        factory.stockScheduling(scheduling);
        factory.stockChunkRate(calcite.config.StockChunkSendSettings.load(calciteProperties));
        System.out.println("Parallel regional reads requested: "+(scheduling.parallelRegions()?"on":"off")+" (ordinary stock worlds; single-owner world mutations)");
        factory.holdFailedFunction(opts.holdFailedFunction);
        factory.recoverFunctionFaults(opts.recoverFunctionCrashes);
        boolean ordinaryLocal=holder==null&&opts.recordReplay==null
                &&opts.holdFailedFunction==null&&!opts.recoverFunctionCrashes&&Set.of("127.0.0.1","::1").contains(opts.host)
                &&opts.plugins.isEmpty()&&opts.wasm.isEmpty()&&opts.nativePlugins.isEmpty()&&localPack==null;
        factory.ordinaryEntityCheckpoints(ordinaryLocal&&opts.rescueJournal==null);
        factory.ordinaryTraderCheckpoints(ordinaryLocal);
        factory.ordinaryRaidCheckpoints(ordinaryLocal);
        factory.ordinaryPlainBossCheckpoints(ordinaryLocal);
        factory.ordinaryInitialScoreCheckpoint(ordinaryLocal);
        factory.ordinaryClosingTicketOrder(ordinaryLocal);
        // Existing local PREGEN may also belong to the supervised holder;
        // this policy changes only its saved cadence, not task admission.
        factory.ordinaryPregenCadence(opts.rescueJournal==null&&opts.recordReplay==null
                &&opts.holdFailedFunction==null&&!opts.recoverFunctionCrashes&&Set.of("127.0.0.1","::1").contains(opts.host)
                &&opts.plugins.isEmpty()&&opts.wasm.isEmpty()&&opts.nativePlugins.isEmpty()&&localPack==null);
        String cpuRoomSetting=calciteProperties.get("leave-cpu-for-ticks");
        factory.reserveGenerationCpu((cpuRoomSetting==null||Boolean.parseBoolean(cpuRoomSetting))
                &&opts.recordReplay==null&&opts.plugins.isEmpty()&&opts.wasm.isEmpty()&&opts.nativePlugins.isEmpty());
        if (opts.createSeed != null || opts.createFlatSeed != null || fromProperties) {
            if(fromProperties)calcite.world.StockWorldInitializer.createFromProperties(opts.world,opts.assets,properties,opts.bonusChest,bootBundle);
            else if(opts.createSeed!=null)calcite.world.StockWorldInitializer.createNormal(opts.world, opts.assets, opts.createSeed,opts.bonusChest,bootBundle);
            else calcite.world.StockWorldInitializer.createFlat(opts.world, opts.assets, opts.createFlatSeed,opts.bonusChest);
            System.out.println("Created world: " + opts.world);
        }
        bootBundle=null;
        if(opts.recordReplay!=null){
            if(Files.exists(opts.recordReplay,java.nio.file.LinkOption.NOFOLLOW_LINKS))
                throw new IOException("recording already exists: "+opts.recordReplay);
            calcite.runtime.ReplayWorldSnapshot.capture(opts.world,calcite.runtime.ReplayWorldSnapshot.beside(opts.recordReplay));
        }
        var listing=StockServerList.load(properties,Path.of("."),opts.world,opts.players,chat!=null,System.err::println);
        var roster=new StockStatusRoster(listing.initial(),listing.hidden());
        var commandFeedback = new AtomicBoolean(true);
        var commandWorld = new java.util.concurrent.atomic.AtomicReference<StockPlayerCommands.World>();
        var scoreboard = new java.util.concurrent.atomic.AtomicReference<StockScoreboardCommands>();
        var dataCommands = new StockDataCommands(opts.world);
        var liveWorld = new java.util.concurrent.atomic.AtomicReference<PreparedCohortService.TicketedWorld>();
        var functionsForDiagnostics=new calcite.runtime.StockFunctionCommands();
        var policy = new PreparedCohortService.Policy("calcite-java", UUID.randomUUID(), 256, true, rate,
                () -> RandomGenerator.getDefault().nextLong(), opts.players, Long.MAX_VALUE, Duration.ofSeconds(10),watchdog(properties,functionsForDiagnostics),Path.of("."),shutdown);
        try (var plugins = new PluginHost(opts.world.resolve("plugin-data"), opts.plugins.keySet(),
                     calcite.config.LocalStorageBudgetSettings.load(calciteProperties));
             var verifier = new MojangSessionVerifier(Duration.ofSeconds(10));
             var tape = opts.recordReplay==null?null:ReplayInputTape.record(opts.recordReplay)) {
            if(tape!=null){tape.startupServerList(listing.initial());factory.withReplaySeeds(tape);}
            if(tape!=null&&opts.plugins.isEmpty()&&opts.wasm.isEmpty()&&opts.nativePlugins.isEmpty())
                tape.startupPlugins(List.of());
            plugins.bindPermissions(id->opts.operators.getOrDefault(id,0),null);
            var candidates = new ArrayList<Path>();
            for (var entry : opts.plugins.entrySet()) {
                try {
                    if (!plugins.inspect(entry.getValue()).id().equals(entry.getKey()))
                        throw new IOException("plugin ID mismatch");
                    candidates.add(entry.getValue());
                } catch (IOException failure) {
                    System.err.println("Plugin " + entry.getKey() + " rejected: " + failure.getMessage());
                }
            }
            var loaded = plugins.loadTrusted(candidates);
            loaded.rejected().forEach((id, reason) -> System.err.println("Plugin " + id + " rejected: " + reason));
            var address = new InetSocketAddress(InetAddress.getByName(opts.host), opts.localNetworkSleep?0:opts.port);
            try (var listener = PreparedCohortListener.bind(address, 200, 30000, opts.players,
                    roster,listing,perAddress,logIps)) {
                if(opts.localNetworkSleep){
                    listener.withLocalTransportGate(holder::verifyNetworkGate);
                }
                if(localPack!=null)localPack.bind(listener);
                var replacement=localPack==null?null:opts.nextPluginPack!=null?localPack.prepareReplacementAsync(opts.nextPluginPack,opts.nextPluginPackSha1,opts.nextPluginPackSource):
                        opts.removePluginPack?localPack.prepareRemovalAsync():null;
                var lifecycle = new OnlinePluginLifecycle(plugins::dispatch);
                boolean localRefresh=holder!=null&&(localRegistryRefresh(opts)||replacement!=null);
                boolean localReload=holder!=null&&localPluginReload(opts);
                boolean localMove=holder!=null&&localHangingMove(opts);
                var observer = new PreparedCohortService.AfterTick() {
                    private boolean refreshRound,reloadRound,reloadProcessed,packRefreshRequested,packRefreshFinished;
                    private String reloadId;
                    private calcite.wire.LocalPluginPack.Replacement preparedPack;
                    public boolean enablesSameStockRegistryRefresh(){return localRefresh||localReload;}
                    public void beforeTick(long tick){
                        boolean requested=localRefresh&&holder.takeRegistryRefresh();
                        refreshRound=replacement==null&&requested;
                        if(replacement!=null&&!packRefreshFinished){
                            if(requested)System.out.println("Local pack refresh requested; waiting for worker and roster.");
                            packRefreshRequested|=requested;
                            if(packRefreshRequested&&replacement.isDone())try{
                                preparedPack=replacement.join();refreshRound=true;
                            }catch(java.util.concurrent.CompletionException failed){
                                packRefreshFinished=true;packRefreshRequested=false;
                                System.err.println("Local pack refresh refused: "+failed.getCause().getMessage());
                            }
                        }
                        reloadId=localReload?holder.takePluginReload():null;
                        if(reloadId!=null){
                            if(reloadId.isEmpty()&&opts.plugins.size()==1)reloadId=opts.plugins.keySet().iterator().next();
                            if(!opts.plugins.containsKey(reloadId)){
                                System.err.println("Local plugin reload requires an explicitly configured plugin ID.");reloadId=null;
                            }
                        }
                        reloadRound=reloadId!=null;reloadProcessed=false;
                    }
                    public boolean requestsSameStockRegistryRefresh(long tick,PreparedCohortService.Player peer){return refreshRound||reloadRound;}
                    public boolean requiresFullStockRegistryRoster(){return reloadRound||refreshRound&&replacement!=null;}
                    public boolean allowsEmptyStockRegistryRefresh(){return reloadRound||refreshRound&&preparedPack!=null;}
                    public boolean prepareSameStockRegistryRefresh(List<PreparedCohortService.Player> roster){
                        if(!reloadRound){
                            if(replacement==null)return true;
                            packRefreshRequested=false;packRefreshFinished=true;
                            try{boolean changed=preparedPack!=null&&preparedPack.commit();if(changed)System.out.println("Local pack refresh applied.");return changed;}
                            catch(IOException failed){System.err.println("Local pack refresh refused: "+failed.getMessage());return false;}
                            finally{preparedPack=null;}
                        }
                        reloadProcessed=true;
                        var reloaded=plugins.reloadTrustedLocal(java.util.Objects.requireNonNull(reloadId));
                        reloaded.failure().ifPresent(reason->System.err.println("Local plugin reload: "+reason));
                        reloaded.replacement().ifPresent(version->System.out.println("Local plugin reloaded: "+version.id()+" "+version.version()));
                        return reloaded.changed();
                    }
                    private final calcite.runtime.StockFunctionCommands functionCommands =
                            functionsForDiagnostics;
                    public Optional<ReplayInputTape> inputTape(){return Optional.ofNullable(tape);}
                    public void worldOpened(PreparedCohortService.TicketedWorld world)throws IOException {
                        if(opts.localNetworkSleep)holder.networkReady(listener.boundAddress(),listing.enabled()?Optional.of(listing.initial().json()):Optional.empty());
                        liveWorld.set(world);
                        world.bindFunctionRunner(callback->functionCommands.scheduled(callback,
                                world.functions().orElseThrow(),this::consoleCommand));
                        lifecycle.ready();
                    }
                    /** Game-loop function source, with no player entity or player-relative position. */
                    private Optional<List<byte[]>> consoleCommand(String command,int permission)throws IOException {
                        var world=java.util.Objects.requireNonNull(liveWorld.get());
                        var function=functionCommands.execute(command,permission,false,world.functions(),this::consoleCommand,
                                (target,path)->dataCommands.functionArguments(target,path,null,List.of(),world));
                        if(function.isPresent())return function;
                        var schedule=functionCommands.schedule(command,permission,false,world.functions(),
                                world.scheduledFunctions(),world.gameTime());
                        if(schedule.isPresent())return schedule;
                        var storage=dataCommands.execute(command,permission,false);
                        if(storage.isPresent())return storage;
                        var stopwatch=calcite.runtime.StockStopwatchCommand.execute(command,permission,false,
                                world.stopwatches(),null,null);
                        if(stopwatch.isPresent())return stopwatch.map(calcite.runtime.StockStopwatchCommand.Outcome::packets);
                        var watchCondition=calcite.runtime.StockExecuteCommand.execute(command,permission,false,null,List.of(),
                                world,null,dataCommands,scoreboard.get(),(nested,source,players)->consoleCommand(nested,permission));
                        if(watchCondition.isPresent())return watchCondition;
                        String[] parts=command.split(" ",-1);
                        if(permission>=2&&parts.length>=2&&parts.length<=3&&parts[0].equals("gamerule")) {
                            String name=parts[1].startsWith("minecraft:")?parts[1].substring(10):parts[1];
                            var rules=world.stockGameRules();
                            if(rules.known(name)) {
                                if(parts.length==3) {
                                    Integer value=rules.parse(name,parts[2]);
                                    if(value==null)return Optional.empty();
                                    world.setGameRule(name,value);
                                }
                                return Optional.of(List.of());
                            }
                        }
                        var edit=StockPlayerCommands.timeEdit(command,permission);
                        if(edit.isPresent()) {
                            var clock=world.commandClock("minecraft:overworld");
                            if(clock.isEmpty())return Optional.of(List.of());
                            world.changeClock(clock.orElseThrow().name(),edit.orElseThrow().add(),edit.orElseThrow().amount());
                            return Optional.of(List.of());
                        }
                        if(world.stockTimeMarkersAvailable()){
                            var marker=StockPlayerCommands.timeMarker(command,permission);
                            if(marker.isPresent()){
                                var clock=world.commandClock("minecraft:overworld");
                                if(clock.isPresent())world.moveTimeMarker(clock.orElseThrow().name(),marker.orElseThrow());
                                return Optional.of(List.of());
                            }
                        }
                        if(permission>=2&&parts.length>=2&&parts.length<=3&&parts[0].equals("weather")) {
                            var kind=switch(parts[1]) {
                                case "clear"->calcite.runtime.StockWeatherCommands.Kind.CLEAR;
                                case "rain"->calcite.runtime.StockWeatherCommands.Kind.RAIN;
                                case "thunder"->calcite.runtime.StockWeatherCommands.Kind.THUNDER;
                                default->null;
                            };
                            var duration=parts.length==3?calcite.command.CommandParser.timeTicks(parts[2],1):
                                    java.util.OptionalInt.empty();
                            if(kind!=null&&(parts.length==2||duration.isPresent())) {
                                try{world.changeWeather("minecraft:overworld",kind,duration);}
                                catch(calcite.runtime.StockWeatherCycle.WeatherCancelled cancelled){return Optional.empty();}
                                return Optional.of(List.of());
                            }
                        }
                        System.err.println("Unsupported game-loop function command: "+command);
                        return Optional.empty();
                    }
                    public int operatorLevel(UUID id) { return opts.operators.getOrDefault(id,0); }
                    @Override public calcite.wire.LoginConfigurationSession.Configuration networkConfiguration(
                            calcite.wire.LoginConfigurationSession.Configuration config)throws IOException {
                        return localPack==null?calcite.wire.ServerNetworkSettings.load(config,properties,Path.of("codeofconduct")):
                                calcite.wire.ServerNetworkSettings.loadLocalPack(config,properties,Path.of("codeofconduct"),localPack);
                    }
                    public Optional<calcite.runtime.PlaySignedChatAudience.Moderation> moderateChat(
                            calcite.wire.AuthenticatedPlayChat.MessageAccepted message) throws IOException {
                        return calcite.plugin.PluginChatModeration.moderate(plugins, message);
                    }
                    private boolean stockSummonAvailable(PreparedCohortService.TicketedWorld world,String dimension){
                        return opts.plugins.isEmpty()&&opts.wasm.isEmpty()&&opts.nativePlugins.isEmpty()&&tape==null
                                &&calcite.runtime.StockSummonCommand.available(world,dimension);
                    }
                    private boolean stockTemplateAvailable(PreparedCohortService.TicketedWorld world,String dimension){
                        return opts.plugins.isEmpty()&&opts.wasm.isEmpty()&&opts.nativePlugins.isEmpty()&&tape==null
                                &&calcite.runtime.StockPlaceTemplateCommand.available(world,dimension);
                    }
                    public calcite.wire.CommandTreePacket.Tree commandTree(PreparedCohortService.Player player,
                            calcite.wire.CommandTreePacket.Tree stock){
                        int permission=operatorLevel(player.id());
                        var world=liveWorld.get();
                        var markers=calcite.command.StockCommandTree.withTimeMarkers(stock,permission,world!=null&&world.stockTimeMarkersAvailable());
                        var timelines=calcite.command.StockCommandTree.withClockTimelines(markers,permission,world!=null&&world.stockTimeMarkersAvailable());
                        var controls=calcite.command.StockCommandTree.withTickControls(
                                calcite.command.StockCommandTree.withDialogs(timelines,permission),permission);
                        var summon=calcite.command.StockCommandTree.withStockSummon(controls,permission,stockSummonAvailable(world,player.dimension()));
                        return calcite.command.StockCommandTree.withStockTemplate(summon,permission,stockTemplateAvailable(world,player.dimension()));
                    }
                    private long idleSince;
                    private boolean idleCounting;
                    public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players)throws IOException{
                        return continuePlaying(tick,players,false);
                    }
                    public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players,boolean registryPending)throws IOException {
                        return continuePlaying(tick,players,registryPending,before->false);
                    }
                    public boolean wantsLocalCheckpointCut(){return opts.localHangSeconds>0;}
                    public boolean wantsCompletedOwnerBeat(){return opts.localHangSeconds>0;}
                    @Override public void completedOwnerTurn(long tick)throws IOException{
                        if(opts.localHangSeconds>0)holder.beat(false);
                    }

                    public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players,boolean registryPending,
                            PreparedCohortService.LocalCheckpoint checkpoint)throws IOException {
                        plugins.dispatch(event("tick_end", Map.of("tick", number(tick))));
                        // Recording stays on its existing checkpoint route. The
                        // ordinary trusted host saves at the real world countdown.
                        int interval = tape==null?0:rate.autosaveInterval(true);
                        if (interval > 0 && tick % interval == 0) {
                            try { plugins.flush(); }
                            catch (IOException failure) {
                                System.err.println("Plugin data checkpoint failed: " + failure.getMessage());
                            }
                        }
                        if(reloadRound&&!reloadProcessed)System.err.println("Local plugin reload refused: the complete verified stock roster is not ready.");
                        if(stopping.get())return false;
                        if(holder!=null&&holder.acceptConsole(registryPending)){
                            // The cohort's shutdown closes the listener and its pack catalog. Stage now;
                            // the parent consumes the private receipt only after a clean, durable exit.
                            if(localPack!=null)holder.stagePack(localPack,opts.removePluginPack?"removed":opts.nextPluginPackSha1);
                            return false;
                        }
                        if(tick>=opts.ticks)return false;
                        if(localMove){
                            for(int commands=0;commands<4;commands++){
                                var pregen=holder.takePregen();if(pregen==null)break;
                                if(registryPending)System.err.println("Local stock pregen unavailable during registry refresh.");
                                else try{
                                    for(var line:java.util.Objects.requireNonNull(liveWorld.get()).localStockPregen(pregen))System.out.println(line);
                                }catch(calcite.world.SavedWorldStart.SaveWriteUncertain uncertain){throw uncertain;}
                                catch(IOException refused){System.err.println("Local stock pregen refused: "+refused.getMessage());}
                            }
                            var move=holder.takeHangingMove();
                            if(move!=null){
                                if(registryPending||!players.isEmpty()||!listener.idle(false)||
                                        !calcite.runtime.StockLocalHangingCommand.execute(move,java.util.Objects.requireNonNull(liveWorld.get())))
                                    System.err.println("Local hanging move refused: no isolated held stock source and target.");
                                else System.out.println("Local stock hanging moved and saved.");
                            }
                        }
                        if(opts.localHangSeconds>0){
                            if(holder.takeCheckpoint()){
                                if(registryPending||!checkpoint.save(holder::waitingForDisk))
                                    System.err.println("Local checkpoint refused: the stock roster is not settled.");
                                else System.out.println("Local stock world checkpoint saved.");
                                // The real completed owner turn, not return
                                // from this one disk operation, ends busy.
                            }
                        }
                        if(opts.localIdleSeconds>0){
                            // Native EmptyClock counts absence of players and
                            // pregen/sprint work, NOT status/unknown sockets.
                            // The separate actual cut still waits for every
                            // tracked connection and accepted local command.
                            var currentWorld=java.util.Objects.requireNonNull(liveWorld.get());
                            boolean busy=registryPending||!players.isEmpty()||rate.sprinting()||currentWorld.stockPregenPending()
                                    ||(opts.localNetworkSleep?listener.hasActiveLogin():!listener.idle(false));
                            if(busy)idleCounting=false;
                            else{
                                long now=System.nanoTime();
                                if(!idleCounting){idleCounting=true;idleSince=now;}
                                if(now-idleSince>=TimeUnit.SECONDS.toNanos(opts.localIdleSeconds)
                                        &&holder.requestLocalSleep(listener,()->releaseChannel!=null&&releaseChannel.pending())){
                                    System.out.println("Local server going to sleep after empty "+opts.localIdleSeconds+" seconds.");
                                    return false;
                                }
                            }
                        }
                        return true;
                    }
                    public List<byte[]> scoreboardJoinState()throws IOException{
                        return java.util.Objects.requireNonNull(scoreboard.get()).joinSnapshot();
                    }
                    public int locatorTeamColor(String profile){
                        var scores=scoreboard.get();return scores==null?-1:scores.locatorTeamColor(profile);
                    }
                    public calcite.runtime.StockSignedMessageCommands.Names shutdownNames(List<PreparedCohortService.Player> players) {
                        return calcite.runtime.StockChatNames.context(
                                java.util.Objects.requireNonNull(scoreboard.get()).chatData(),players,p->Optional.empty());
                    }
                    public void stopped() throws IOException {
                        try {
                            lifecycle.stopping();
                        } finally {
                            plugins.close();
                        }
                    }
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
                    @Override public Optional<List<byte[]>> signedCommand(PreparedCohortService.Player player,
                            calcite.wire.AuthenticatedPlayChat.CommandAccepted command,
                            List<PreparedCohortService.Player> players,PreparedCohortService.CommandAccess access)throws IOException {
                        if(command.arguments().isEmpty())return command(player,command.command(),players,access);
                        try {
                            var names=calcite.runtime.StockChatNames.context(
                                    java.util.Objects.requireNonNull(scoreboard.get()).chatData(),players,p->Optional.empty());
                            return calcite.runtime.StockSignedMessageCommands.execute(command,operatorLevel(player.id()),
                                    player,players,access::deliverSigned,names,names,
                                    calcite.runtime.StockSignedMessageCommands.selectors(names));
                        } catch(IllegalArgumentException invalidTeamData) {
                            return Optional.empty();
                        }
                    }
                    @Override public calcite.wire.PlayCommandSuggestions.Response suggestions(PreparedCohortService.Player player,
                            calcite.wire.PlayCommandSuggestions.Request request)throws IOException {
                        return suggestions(player,request,()->List.of(player));
                    }
                    private final java.util.Map<Integer,calcite.wire.CommandTreePacket.Tree> completionTrees=new java.util.HashMap<>();
                    private java.util.Map<String,List<String>> blockSuggestionTags;
                    private java.util.Map<String,List<String>> blockSuggestionTags(){
                        if(blockSuggestionTags==null)blockSuggestionTags=calcite.command.StockScalarSuggestions.completionBlockTags(registry);
                        return blockSuggestionTags;
                    }
                    @Override public calcite.wire.PlayCommandSuggestions.Response suggestions(PreparedCohortService.Player player,
                            calcite.wire.PlayCommandSuggestions.Request request,
                            java.util.function.Supplier<List<PreparedCohortService.Player>> roster)throws IOException {
                        int permission=operatorLevel(player.id());
                        var owned=ownedSuggestions(player,request,roster);
                        var world=liveWorld.get();
                        boolean clock=world!=null&&world.stockTimeMarkersAvailable();
                        boolean summon=stockSummonAvailable(world,player.dimension());
                        int projection=permission*8+(clock?1:0)+(summon?2:0)+(stockTemplateAvailable(world,player.dimension())?4:0);
                        var tree=completionTrees.computeIfAbsent(projection,k->commandTree(player,calcite.command.StockCommandTree.player(permission)));
                        return calcite.command.StockCompletionDispatcher.mergeProjected(request,permission,tree,
                                name->registry.verifiedExport()?registry.entryNames(name):null,owned);
                    }
                    private calcite.wire.PlayCommandSuggestions.Response ownedSuggestions(PreparedCohortService.Player player,
                            calcite.wire.PlayCommandSuggestions.Request request,
                            java.util.function.Supplier<List<PreparedCohortService.Player>> roster)throws IOException {
                        var dialog=calcite.command.StockDialogSuggestions.suggestions(request,operatorLevel(player.id()),
                                ()->registry.verifiedExport()?registry.entryNames("minecraft:dialog"):Set.of());
                        if(dialog.isPresent())return dialog.orElseThrow();
                        var template=calcite.command.StockTemplateSuggestions.suggestions(request,operatorLevel(player.id()),
                                ()->stockTemplateAvailable(liveWorld.get(),player.dimension()));
                        if(template.isPresent())return template.orElseThrow();
                        var summon=calcite.command.StockSummonSuggestions.suggestions(request,operatorLevel(player.id()),
                                ()->stockSummonAvailable(liveWorld.get(),player.dimension()));
                        if(summon.isPresent())return summon.orElseThrow();
                        var sound=calcite.command.StockSoundSuggestions.suggestions(request,operatorLevel(player.id()));
                        if(sound.isPresent())return sound.orElseThrow();
                        var recipe=calcite.command.StockRecipeArguments.suggestions(request,operatorLevel(player.id()),learnableRecipes);
                        if(recipe.isPresent())return recipe.orElseThrow();
                        var playerTarget=calcite.command.StockPlayerTargetSuggestions.suggestions(request,operatorLevel(player.id()),
                                ()->calcite.command.StockPlayerTargetSuggestions.rosterNames(roster.get()),
                                ()->calcite.command.StockPlayerTargetSuggestions.entityTypeTags(registry));
                        if(playerTarget.isPresent())return playerTarget.orElseThrow();
                        var storageKey=calcite.command.StockCommandStorageSuggestions.suggestions(request,operatorLevel(player.id()),dataCommands::completionKeys);
                        if(storageKey.isPresent())return storageKey.orElseThrow();
                        var world=liveWorld.get();
                        if(world!=null){
                            var functionName=calcite.command.StockFunctionSuggestions.suggestions(request,operatorLevel(player.id()),
                                    ()->world.functions().map(calcite.pack.ServerFunctions::completionNames).orElse(List.of()),
                                    ()->world.scheduledFunctions().map(calcite.world.SavedScheduledFunctions::ids).orElse(Set.of()));
                            if(functionName.isPresent())return functionName.orElseThrow();
                        }
                        var lootTable=calcite.command.StockLootTableSuggestions.suggestions(request,operatorLevel(player.id()),
                                ()->world==null?List.of():world.blockLoot().map(calcite.runtime.StockBlockLoot::commandLootTableNames).orElse(List.of()));
                        if(lootTable.isPresent())return lootTable.orElseThrow();
                        var itemModifier=calcite.command.StockItemModifierSuggestions.suggestions(request,operatorLevel(player.id()),
                                ()->world==null?List.of():world.blockLoot().map(calcite.runtime.StockBlockLoot::selectedItemModifierNames).orElse(List.of()));
                        if(itemModifier.isPresent())return itemModifier.orElseThrow();
                        if(world!=null){
                            var random=calcite.command.StockRandomSuggestions.suggestions(request,operatorLevel(player.id()),
                                    ()->world.randomSequences().map(calcite.world.SavedRandomSequences::completionNames).orElse(List.of()));
                            if(random.isPresent())return random.orElseThrow();
                        }
                        if(world!=null){
                            var watch=calcite.runtime.StockStopwatchCommand.suggestions(request,operatorLevel(player.id()),world.stopwatches());
                            if(watch.isPresent())return watch.orElseThrow();
                        }
                        if(world!=null){
                            var predicates=calcite.command.StockSelectedPredicateSuggestions.suggestions(request,operatorLevel(player.id()),
                                    ()->world.blockLoot().map(calcite.runtime.StockBlockLoot::selectedLensPredicateNames).orElse(List.of()));
                            if(predicates.isPresent())return predicates.orElseThrow();
                        }
                        var coordinates=calcite.command.StockCoordinateSuggestions.suggestions(request,operatorLevel(player.id()));
                        if(coordinates.isPresent())return coordinates.orElseThrow();
                        if(world!=null){
                            var rules=calcite.command.StockGameRuleSuggestions.suggestions(request,operatorLevel(player.id()),world::stockGameRules);
                            if(rules.isPresent())return rules.orElseThrow();
                        }
                        if(world!=null&&world.stockTimeMarkersAvailable()){
                            var markers=calcite.command.StockTimeMarkerSuggestions.suggestions(request,operatorLevel(player.id()),player.dimension(),world);
                            if(markers.isPresent()){
                                var marker=markers.orElseThrow();
                                return calcite.command.StockSuggestionOrder.mergedResponse(request,List.of(
                                        calcite.command.StockSuggestionOrder.part(marker),
                                        calcite.command.StockScalarSuggestions.timeUnits(request,marker.start())));
                            }
                            var timelines=calcite.command.StockTimelineSuggestions.suggestions(request,operatorLevel(player.id()),world);
                            if(timelines.isPresent())return timelines.orElseThrow();
                        }
                        var tick=calcite.command.StockTickSuggestions.suggestions(request,operatorLevel(player.id()));
                        if(tick.isPresent())return tick.orElseThrow();
                        var scalar=calcite.command.StockScalarSuggestions.suggestions(request,operatorLevel(player.id()),
                                ()->calcite.runtime.StockExecuteCommand.completionDimensions(world),
                                ()->registry.verifiedExport()?registry.entryNames("minecraft:world_clock"):Set.of(),
                                ()->world==null?Set.of():world.blockLoot().map(calcite.runtime.StockBlockLoot::itemTagNames).orElse(Set.of()),
                                name->{
                                    if(world==null)return false;
                                    var rules=world.stockGameRules();
                                    return rules.known(name)&&!rules.number(name);
                                },name->calcite.runtime.StockExecuteCommand.completionEnchantmentTagIds(world,name),this::blockSuggestionTags);
                        if(scalar.isPresent())return scalar.orElseThrow();
                        return java.util.Objects.requireNonNull(scoreboard.get()).suggestions(player,request,operatorLevel(player.id()),roster);
                    }
                    public Optional<List<byte[]>> command(PreparedCohortService.Player player,String command,
                            List<PreparedCohortService.Player> players,PreparedCohortService.CommandAccess access) throws IOException {
                        int permission=operatorLevel(player.id());
                        var locate=calcite.runtime.StockLocateCommand.execute(command,permission,commandFeedback.get(),player,access);
                        if(locate.isPresent())return locate;
                        return dispatch(player,command,players,access,permission);
                    }
                    private Optional<List<byte[]>> dispatch(PreparedCohortService.Player player,String command,
                            List<PreparedCohortService.Player> players,PreparedCohortService.CommandAccess access,
                            int permission)throws IOException {
                        var world=java.util.Objects.requireNonNull(liveWorld.get(),"world not opened");
                        var schedule=functionCommands.schedule(command,permission,commandFeedback.get(),
                                world.functions(),world.scheduledFunctions(),world.gameTime());
                        if(schedule.isPresent())return schedule;
                        var function=functionCommands.execute(command,permission,commandFeedback.get(),world.functions(),
                                (nested,level)->dispatch(player,nested,players,access,level),
                                (target,path)->dataCommands.functionArguments(target,path,player,players,world));
                        if(function.isPresent())return function;
                        var execute=calcite.runtime.StockExecuteCommand.execute(command,permission,commandFeedback.get(),
                                player,players,world,access,dataCommands,scoreboard.get(),(nested,source,online)->dispatch(source,nested,online,access,permission));
                        if(execute.isPresent())return execute;
                        var stopwatch=calcite.runtime.StockStopwatchCommand.execute(command,permission,commandFeedback.get(),
                                world.stopwatches(),player,access);
                        if(stopwatch.isPresent())return stopwatch.map(calcite.runtime.StockStopwatchCommand.Outcome::packets);
                        var mode=StockPlayerCommands.gameMode(command,permission,commandFeedback.get(),
                                player,players,access::changeModes);
                        if(mode.isPresent())return mode;
                        var loot=calcite.runtime.StockLootRecipeCommands.execute(command,permission,commandFeedback.get(),
                                player,players,world,access,scoreboard.get(),opts.plugins.isEmpty()&&opts.wasm.isEmpty()&&opts.nativePlugins.isEmpty()&&tape==null);
                        if(loot.isPresent())return loot;
                        var waypoint=calcite.runtime.StockWaypointCommand.execute(command,permission,commandFeedback.get(),
                                player,players,access);
                        if(waypoint.isPresent())return waypoint;
                        var particles=calcite.runtime.StockParticleCommand.execute(command,permission,commandFeedback.get(),
                                player,players,access);
                        if(particles.isPresent())return particles;
                        if(command.startsWith("place template ")&&stockTemplateAvailable(world,player.dimension())){
                            var placed=calcite.runtime.StockPlaceTemplateCommand.execute(command,permission,commandFeedback.get(),player,world,access);
                            if(placed.isPresent())return placed;
                        }
                        if(command.startsWith("summon ")&&stockSummonAvailable(world,player.dimension())){
                            var summoned=calcite.runtime.StockSummonCommand.execute(command,permission,commandFeedback.get(),player,players,world,access);
                            if(summoned.isPresent())return summoned;
                        }
                        if(command.startsWith("playsound ")||command.startsWith("stopsound ")){
                            var names=calcite.runtime.StockChatNames.context(java.util.Objects.requireNonNull(scoreboard.get()).chatData(),
                                    players,p->Optional.empty());
                            var sound=calcite.runtime.StockSoundCommand.execute(command,permission,commandFeedback.get(),player,players,world,access,
                                    target->names.player(target).orElse(new calcite.wire.NbtCodec.StringTag(target.name())));
                            if(sound.isPresent())return sound;
                        }
                        if(command.startsWith("random ")) {
                            var names=calcite.runtime.StockChatNames.context(java.util.Objects.requireNonNull(scoreboard.get()).chatData(),
                                    players,p->Optional.empty());
                            var random=calcite.runtime.StockRandomCommand.execute(command,permission,commandFeedback.get(),
                                    names.player(player).orElse(new calcite.wire.NbtCodec.StringTag(player.name())),
                                    new calcite.runtime.StockRandomCommand.Access(){
                                        public Optional<calcite.world.SavedRandomSequences> sequences(){return world.randomSequences();}
                                        public java.util.OptionalInt random(int bound){return world.commandRandom(player.dimension(),bound);}
                                        public void broadcast(List<byte[]> packets)throws IOException{access.broadcastSystem(packets);}
                                    });
                            if(random.isPresent())return random;
                        }
                        var dialog=calcite.runtime.StockDialogCommand.execute(command,permission,commandFeedback.get(),
                                player,players,access.registries(),access);
                        if(dialog.isPresent())return dialog;
                        if(command.startsWith("gamerule ")) {
                            var rule=calcite.runtime.StockGameRuleCommands.execute(command,permission,
                                    commandFeedback.get(),player,world,access,world.stockGameRules());
                            if(rule.isPresent())return rule;
                        }
                        var weather=calcite.runtime.StockWeatherCommands.execute(command,permission,commandFeedback.get(),
                                player,world,access);
                        if(weather.isPresent())return weather;
                        var tick=StockPlayerCommands.tickControl(command,permission,commandFeedback.get(),rate,
                                access::tickingStep,access::tickingState,access::sprintFinished,world::bringAutosaveForward);
                        if(tick.isPresent())return tick;
                        var give=StockGiveCommand.execute(command,permission,commandFeedback.get(),player,players,access);
                        if(give.isPresent())return give;
                        var blocks=StockWorldCommands.execute(command,permission,commandFeedback.get(),player,world);
                        if(blocks.isPresent())return blocks;
                        var border=StockBorderCommands.execute(command,permission,commandFeedback.get(),player,world,access);
                        if(border.isPresent())return border;
                        var scores=java.util.Objects.requireNonNull(scoreboard.get()).execute(command,permission,
                                commandFeedback.get(),player,players,access);
                        if(scores.isPresent())return scores;
                        var blockData=StockDataCommands.executeBlock(command,permission,commandFeedback.get(),player,world);
                        if(blockData.isPresent())return blockData;
                        var data=dataCommands.execute(command,permission,commandFeedback.get(),player,players,world);
                        if(data.isPresent())return data;
                        var difficulty=world.difficulty(player.dimension()).orElseThrow(()->new IOException("difficulty unavailable"));
                        var requestedDifficulty=StockPlayerCommands.difficultyEdit(command,permission);
                        if(requestedDifficulty.isPresent()) {
                            var wanted=requestedDifficulty.orElseThrow();
                            boolean changed=world.changeDifficulty(wanted);
                            return Optional.of(StockPlayerCommands.difficultyChange(wanted,changed,commandFeedback.get()));
                        }
                        var namedTime=StockPlayerCommands.namedTime(command,permission,commandFeedback.get(),
                                player.dimension(),registry,world,access,player);
                        if(namedTime.isPresent())return namedTime;
                        var clock=world.commandClock(player.dimension());
                        var control=StockPlayerCommands.timeControl(command,permission);
                        if(control.isPresent())return Optional.of(StockPlayerCommands.applyTimeControl(
                                control.orElseThrow(),clock,player.dimension(),world,access,commandFeedback.get()));
                        var edit=StockPlayerCommands.timeEdit(command,permission);
                        if(edit.isPresent())return Optional.of(StockPlayerCommands.applyTimeEdit(
                                edit.orElseThrow(),clock,player.dimension(),world,access,commandFeedback.get()));
                        if(world.stockTimeMarkersAvailable()){
                            var marker=StockPlayerCommands.timeMarker(command,permission);
                            if(marker.isPresent())return Optional.of(StockPlayerCommands.applyTimeMarker(
                                    marker.orElseThrow(),clock,player.dimension(),world,access,commandFeedback.get(),player));
                            var timeline=StockPlayerCommands.timelineQuery(command,permission);
                            if(timeline.isPresent())return Optional.of(StockPlayerCommands.applyTimelineQuery(
                                    timeline.orElseThrow(),clock,player.dimension(),registry,world,commandFeedback.get()));
                        }
                        long gameTime=world.time(registry,player.dimension(),null).gameTime();
                        return StockPlayerCommands.execute(command,players,opts.players,commandFeedback.get(),
                                permission,new StockPlayerCommands.World(java.util.Objects.requireNonNull(commandWorld.get()).seed(),
                                        difficulty.difficulty().name().toLowerCase(java.util.Locale.ROOT)),gameTime,
                                player.dimension(),clock,world);
                    }
                };
                PreparedCohortService.AfterTick callbacks=new calcite.plugin.PluginCohortCallbacks(plugins,observer);
                if(!opts.wasm.isEmpty() || !opts.nativePlugins.isEmpty()){
                    var providers=ServiceLoader.load(calcite.plugin.CalciteV1BackendProvider.class).stream()
                            .map(ServiceLoader.Provider::get).toList();
                    var modules=new ArrayList<calcite.plugin.CalciteV1CohortRuntime.Module>();
                    for (String kind : List.of("wasm", "native")) {
                        var files=kind.equals("wasm")?opts.wasm:opts.nativePlugins;
                        var writes=kind.equals("wasm")?opts.wasmWorldWrite:opts.nativeWorldWrite;
                        if(files.isEmpty())continue;
                        var matching=providers.stream().filter(p->p.supports(kind)).toList();
                        if(matching.size()!=1)throw new IOException("exactly one "+kind+" plugin backend is required");
                        for(var entry:files.entrySet()){
                            long grants=(1L<<0)|(1L<<1)|(1L<<4)|(writes.contains(entry.getKey())?1L<<2:0L);
                            try {
                                modules.add(new calcite.plugin.CalciteV1CohortRuntime.Module(entry.getKey(),grants,1L,
                                        matching.getFirst().factory(entry.getKey(),entry.getValue(),1L)));
                            } catch (IOException | RuntimeException failure) {
                                System.err.println("plugin " + entry.getKey() + " rejected: " + failure);
                            }
                        }
                    }
                    // Retain the existing WebAssembly plugin data location across upgrades.
                    callbacks=new calcite.plugin.CalciteV1CohortRuntime(modules,opts.world.resolve("wasm-plugin-data"),callbacks,null,factory.pluginLanguage());
                }
                PreparedJoinPresentation.OwnerSource presentation = (ack, placed) -> view(roster.get(), rate, update,
                        catalog, placed,opts.operators.getOrDefault(ack.profile().id(),0),
                        List.of());
                System.out.println("Online server listening on " +(opts.localNetworkSleep?new InetSocketAddress("127.0.0.1",opts.port):listener.boundAddress()));
                var startupFactory=new PreparedCohortService.TicketedWorldFactory(){
                    @Override public Optional<StockScoreboardCommands> passiveScoreboard(){
                        // Only the ordinary live stock path. Recording,
                        // custom/plugin and supervised restart behavior
                        // remain on their existing bounded routes.
                        return tape==null&&opts.plugins.isEmpty()&&opts.wasm.isEmpty()&&opts.nativePlugins.isEmpty()&&holder==null
                                ?Optional.ofNullable(scoreboard.get()):Optional.empty();
                    }

                    @Override public boolean refreshReopenedLevel(){
                        // CAL-3152 ordinary existing stock cold start. Keep new,
                        // recorded, plugin and supervised restart routes unchanged.
                        return opts.createSeed==null&&opts.createFlatSeed==null&&!opts.createFromProperties&&opts.recordReplay==null
                                &&opts.plugins.isEmpty()&&opts.wasm.isEmpty()&&opts.nativePlugins.isEmpty()&&holder==null;
                    }
                    @Override public PreparedCohortService.TicketedWorld open(calcite.world.SavedWorldStart save)throws IOException{
                        if("false".equalsIgnoreCase(properties.get("sync-chunk-writes"))
                                &&opts.rescueJournal!=null&&opts.recordReplay==null&&holder==null
                                &&opts.plugins.isEmpty()&&opts.wasm.isEmpty()&&opts.nativePlugins.isEmpty()
                                &&save.coalesceJournaledOrdinaryRegionSync())
                            System.out.println("sync-chunk-writes=false: journaled inline ordinary terrain (single or grouped), stationary stock item and canonical POI repair region passes use one final sync; other writes remain synchronous");
                        scoreboard.set(StockScoreboardCommands.open(save));
                        factory.prepareStartupReads(save);
                        // Merely binding the existing command-storage writer waits for level.dat.
                        // On the exact pending ordinary boot cut defer it until activation: no
                        // command is routed before the resulting world has opened.
                        boolean deferCommands=factory.canPrepareBootBeforeFirst(save);
                        if(!deferCommands)dataCommands.bind(save);
                        commandFeedback.set(save.commandFeedback());
                        commandWorld.set(new StockPlayerCommands.World(save.commandSeed(),save.metadata().difficulty().name()));
                        var opened=factory.open(save);
                        if(deferCommands)try{dataCommands.bind(save);}
                        catch(IOException|RuntimeException failure){
                            try{opened.close();}catch(IOException|RuntimeException close){failure.addSuppressed(close);}
                            throw failure;
                        }
                        return opened;
                    }
                };
                var result = PreparedCohortService.runWithTicketedWorld(listener, opts.world, registry, verifier, policy,
                        presentation, callbacks, startupFactory, publications, chat, opts.rescueJournal==null?null:
                                new PreparedCohortService.RescueOptions(opts.rescueJournal,opts.rescueBytes));
                if(holder!=null)holder.confirmCohortStopped(result);
                result.recoveredFunction().ifPresent(site->System.err.println("Exact function fault held after durable drain: "+site.id()+" "+site.sourceSha256()));
                System.out.println("Stopped after " + result.ticks() + " ticks.");
            }
        }
    }

    static PreparedJoinPresentation.OwnerView view(WireServer.Status advertised, TickRate rate,
            PinnedStockRecipeUpdate update, PinnedStockRecipeBook catalog, PlayerPlacement.Join placed,int permission,
            List<byte[]> initialState) throws IOException {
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
                calcite.wire.PlayRecipeBookPackets.packAdd(restored.snapshot()),catalog);
        var effects = PlayerEffectPresentation.capture(PlayerEffects.read(data), List.of(), false, false);
        return new PreparedJoinPresentation.OwnerView(advertised, permission, 2, 0,
                rate.snapshot(), recipes, effects, new PreparedOverworldEnvironment.Levels(0,0,0,0),
                new PlayLevelInfoPackets.Content(0, 0, slots, PlayLevelInfoPackets.Stack.empty()),initialState);
    }
}
