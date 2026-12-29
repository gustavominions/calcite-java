package calcite;

import calcite.plugin.PluginEvent;
import calcite.plugin.PluginHost;
import calcite.runtime.TickLoop;
import calcite.runtime.TickRate;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.StatusIcon;
import calcite.wire.WireServer;
import calcite.world.SavedWorldStart;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.*;

/**
 * Development entry point. Honest status-only service: the status response does not advertise
 * gameplay; a login never yields a player or enters the world. No code is loaded from the
 * filesystem without explicit operator trust in that exact plugin ID and named JAR.
 */
public final class ServerMain {
    private ServerMain() {}
    public static final String HELP="""
        Calcite Java development server (status/ping only; login closed).
        Online gameplay: java -jar calcite-java.jar --play --help
        Local process holder (opt-in, same JVM/application): --play-supervised --help
        Usage: java -jar calcite-java.jar [--host HOST] [--port PORT] [--data DIR]
               [--ticks COUNT] [--trusted-plugin ID=JAR]...
        World preflight: java -jar calcite-java.jar --check-world DIR --registry-snapshot FILE
        Preflight reads an existing save and exits without listening or admitting a player.
        Local release metadata plan: --release-plan LOCAL_MANIFEST [--settings LOCAL_CALCITE_PROPERTIES]
        Reads local manifests only; never downloads, installs or writes update settings.
        Local resource pack: --pack-resource-folder LOCAL_FOLDER NEW_LOCAL_ZIP
        Selected local assets: --pack-resource-assets NEW_LOCAL_ZIP ID=ASSET_ONLY_DIR ...
        Selected local source assets: --pack-resource-plugin-assets NEW_LOCAL_ZIP ID=SOURCE_DIR ...
        Selected local bundle assets: --pack-resource-bundle-assets NEW_LOCAL_ZIP ID=SHA256=LOCAL_CALCITE ...
        Detached local bundle packs: --inspect-plugin-datapacks WORLD ID=SHA256=LOCAL_CALCITE ...
        Local plugin bundle: --pack-plugin LOCAL_FOLDER NEW_LOCAL_CALCITE_BUNDLE
        Cold journaled rollback: --rollback-managed-world-journaled or --resume-managed-world-rollback-journaled WORLD OWNER:PATH TYPE GENERATOR SEED SNAPSHOT_UUID X Z JOURNAL_DIR
        Cold managed logical deletion: --delete-managed-world or --resume-managed-world-delete WORLD OWNER:PATH TYPE GENERATOR SEED
             Append -journaled and X Z JOURNAL_DIR for an exact managed journal owner.
        Cold managed-world rollback (unjournaled): --rollback-managed-world or --resume-managed-world-rollback WORLD OWNER:PATH TYPE GENERATOR SEED SNAPSHOT_UUID
        Private local managed runtime: --run-managed-world WORLD OWNER:PATH TYPE GENERATOR SEED ASSETS X Z JOURNAL_DIR [RESIDENT_TICKS [ordinary=DX:DZ,...]]
        Cold managed-world creation: --create-managed-world WORLD OWNER:PATH DIMENSION_TYPE GENERATOR SEED ASSETS
        Cold managed-world snapshot: --snapshot-managed-world[-journaled] WORLD OWNER:PATH DIMENSION_TYPE GENERATOR SEED [X Z JOURNAL_DIR]
        Journaled managed chunk: --stage-managed-chunk-journaled or --finish-managed-chunk-journaled WORLD OWNER:PATH TYPE GENERATOR SEED ASSETS X Z JOURNAL_DIR
        Cold managed level-34 chunk: --stage-managed-chunk or --finish-managed-chunk WORLD OWNER:PATH TYPE GENERATOR SEED ASSETS X Z
        Local directory structural preflight: --inspect-plugin-upload LOCAL_CALCITE
        Native build metadata: --inspect-plugin-builds LOCAL_CALCITE
        Local typed manifest metadata: --inspect-plugin-metadata LOCAL_CALCITE
        Local batch package checks: --inspect-plugin-batch structural|builds|metadata|all LOCAL_CALCITE ...
        Creates a new bounded local ZIP, never overwrites or automatically serves it.
        Saved map: java -jar calcite-java.jar --render WORLD [--view blocks|biomes|heights]
            [--area X1,Z1,X2,Z2 | --slice X1,Z1,X2,Z2 [--y LOW,HIGH]]
            [--dimension ID] [--scale N] [--out FILE.png]
        Saved 3D picture: --render WORLD --look YAW,PITCH [--area X1,Z1,X2,Z2]
            [--fov DEGREES] [--from X,Y,Z] [--size W,H] [--y LOW,HIGH] [--view blocks|biomes|heights]
            [--structures] [--structure ID]
        Generator picture: java -jar calcite-java.jar --render-generator vanilla --assets DIR
            [--seed N] [--area X1,Z1,X2,Z2 | --slice X1,Z1,X2,Z2] [--view blocks|biomes|heights]
            [--view density --function STOCK_ID] [--dimension ID] [--y LOW,HIGH] [--scale N] [--out FILE.png]
            [--look YAW,PITCH [--fov DEGREES] [--from X,Y,Z] [--size W,H] [--structures] [--structure ID]]
        Density pictures with --assets DIR accept all verified stock functions.
        Generator check: java -jar calcite-java.jar --check-generator vanilla --assets DIR
            [--seed N] [--area X1,Z1,X2,Z2] [--dimension ID] [--workers 1,4,8]
        Render filters: [--only BLOCKS_OR_TAGS] [--without BLOCKS_OR_TAGS] (comma-separated)
            for saved views use --assets DIR if tags occur.
        Defaults: 127.0.0.1:25565, ./calcite-data, unlimited ticks, no plugins.
        Port 0 selects a free port. --ticks stops gracefully after COUNT completed ticks.
        Only point --trusted-plugin at locally trusted code; Java plugins are not sandboxed.
        """;
    private record Options(String host,int port,Path data,long ticks,Map<String,Path> trusted) {}
    private static Options options(String[] args) {
        String host="127.0.0.1";int port=25565;Path data=Path.of("calcite-data");long ticks=Long.MAX_VALUE;
        var named=new LinkedHashMap<String,Path>();var seen=new HashSet<String>();
        for(int i=0;i<args.length;i++){
            String arg=args[i];
            if(!arg.equals("--trusted-plugin")&&!seen.add(arg))throw new IllegalArgumentException("duplicate option: "+arg);
            if(i+1>=args.length)throw new IllegalArgumentException("missing value for "+arg);
            String value=args[++i];
            if(value.isBlank()||value.startsWith("--"))throw new IllegalArgumentException("missing value for "+arg);
            switch(arg){
                case "--host" -> {
                    if(value.length()>253||value.chars().anyMatch(Character::isWhitespace))throw new IllegalArgumentException("invalid host");
                    host=value;
                }
                case "--port" -> {
                    try{port=Integer.parseInt(value);}catch(NumberFormatException e){throw new IllegalArgumentException("port must be 0..65535");}
                    if(port<0||port>65535)throw new IllegalArgumentException("port must be 0..65535");
                }
                case "--data" -> data=Path.of(value);
                case "--ticks" -> {
                    try{ticks=Long.parseLong(value);}catch(NumberFormatException e){throw new IllegalArgumentException("ticks must be a positive integer");}
                    if(ticks<=0)throw new IllegalArgumentException("ticks must be a positive integer");
                }
                case "--trusted-plugin" -> {
                    int at=value.indexOf('=');
                    if(at<=0||at==value.length()-1)throw new IllegalArgumentException("expected ID=JAR");
                    String id=value.substring(0,at);
                    if(named.putIfAbsent(id,Path.of(value.substring(at+1)))!=null)throw new IllegalArgumentException("duplicate plugin ID: "+id);
                }
                default -> throw new IllegalArgumentException("unknown option: "+arg);
            }
        }
        return new Options(host,port,data,ticks,Collections.unmodifiableMap(named));
    }
    private static PluginEvent event(String name, Map<String,byte[]> fields){
        return new PluginEvent(name,PluginEvent.Scope.GLOBAL,false,false,fields,Set.of());
    }
    private static final class Service implements AutoCloseable {
        private final Options options;
        private final PluginHost plugins;
        private final WireServer wire;
        private final TickLoop loop;
        private boolean started,closed;
        private long tick;
        Service(Options opts)throws IOException {
            options=opts;
            var address=new InetSocketAddress(InetAddress.getByName(opts.host),opts.port);
            plugins=new PluginHost(opts.data.resolve("plugin-data"),opts.trusted.keySet());
            var icon=StatusIcon.load(Path.of("server-icon.png"),Optional.empty(),System.err::println);
            var status=new WireServer.Status(0,0,"Calcite Java development server (status/ping only; login closed)",
                List.of(),icon,false,"");
            wire=new WireServer(address,()->status);
            loop=new TickLoop(new TickRate(),this::tick,warning->System.err.println(
                "Can't keep up! Is the server overloaded? Running "+warning.behindMillis()
                +"ms or "+warning.skippedTicks()+" ticks behind"),this::stopPlugins);
        }
        synchronized void start()throws IOException {
            if(closed||started)throw new IllegalStateException("already closed or started");
            // Check every operator-provided ID against its own jar before executing any of them.
            for(var entry:options.trusted.entrySet())
                if(!plugins.inspect(entry.getValue()).id().equals(entry.getKey()))
                    throw new IOException("Plugin manifest does not match requested ID: "+entry.getKey());
            if(!options.trusted.isEmpty()){
                var loaded=plugins.loadTrusted(List.copyOf(options.trusted.values()));
                if(!loaded.rejected().isEmpty())throw new IOException("Plugin startup rejected: "+loaded.rejected());
            }
            wire.start();started=true;
            loop.start(()->{
                if(!options.trusted.isEmpty())plugins.dispatch(event("server_started",Map.of()));
            });
        }
        private boolean tick(long now){
            if(wire.listenerFailure()!=null)throw new UncheckedIOException(wire.listenerFailure());
            long n=++tick;
            plugins.startTick(n);
            if(!options.trusted.isEmpty()){
                // Java SPI tick fields are detached signed little-endian i64 payloads.
                var fields=Map.of("tick",ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(n).array());
                plugins.dispatch(event("tick_end",fields));
            }
            if(n>=options.ticks)loop.requestStop();
            return true;
        }
        private void stopPlugins(){
            try(plugins){
                if(!options.trusted.isEmpty())plugins.dispatch(event("server_stopping",Map.of()));
            }catch(IOException e){throw new UncheckedIOException(e);}
        }
        @Override public synchronized void close() throws IOException {
            if(closed)return;closed=true;
            loop.close();
            try{wire.close();}
            finally{plugins.close();}
        }
    }
    private static int checkWorld(String[] args) {
        if(args.length!=4||!args[2].equals("--registry-snapshot")||
                args[1].isBlank()||args[1].startsWith("--")||args[3].isBlank()||args[3].startsWith("--")){
            System.err.println("Usage: java -jar calcite-java.jar --check-world DIR --registry-snapshot FILE");
            return 2;
        }
        try {
            var registries=PinnedVanillaRegistrySnapshot.load(Path.of(args[3]));
            var found=SavedWorldStart.preflight(Path.of(args[1]),registries);
            System.out.printf("Prepared-world preflight passed: %d dimensions, %d FULL/lit spawn columns in %s (%d packet bytes).%n",
                    found.dimensions(),found.spawnColumns(),found.spawnDimension(),found.preparedBytes());
            System.out.println("No world files changed. No listener started; player saves and gameplay were not tested.");
            return 0;
        }catch(IOException|RuntimeException failure){
            System.err.println("Prepared-world preflight failed: "+failure.getMessage());
            return 1;
        }
    }
    public static int run(String[] args) {
        if(args.length>0&&args[0].equals(LocalServerHolder.HELD))
            return LocalServerHolder.runHeld(Arrays.copyOfRange(args,1,args.length),OnlineServer::run);
        if(args.length>0&&args[0].equals(LocalServerHolder.SUPERVISED)){
            var play=Arrays.copyOfRange(args,1,args.length);
            if(play.length==1&&play[0].equals("--help")){
                System.out.println("Opt-in local process holder; normal play options follow. No automatic crash restart.");
                System.out.println("Local console: stop or restart (same application after a clean save; existing stock local recording starts a new generation).");
                System.out.println("Optional --pidFile NEW_FILE: writes the stable local holder PID once, not the child PID.");
                System.out.println("Explicit local project successor: --local-release-manifest FILE --local-release-jar JAR --local-release-sha256 PIN; local console update check / update local. No download or installation.");
                System.out.println("Local loopback stock server: refresh-registry (same verified registry, existing loaded players).");
                System.out.println("Local loopback with admitted trusted Java SPI JARs: reload-plugin [configured-id] (same pinned registry, permissions and active dependencies; no dependents).");
                System.out.print(OnlineServer.HELP);
                return 0;
            }
            try{return new LocalServerHolder(ServerMain.class,play).hold();}
            catch(IllegalArgumentException invalid){System.err.println("Invalid local holder options: "+invalid.getMessage());return 2;}
        }
        if(args.length>0&&args[0].equals("--replay-play"))
            return ReplayCommand.run(Arrays.copyOfRange(args,1,args.length));
        if(args.length>0&&args[0].equals("--play"))
            return OnlineServer.run(Arrays.copyOfRange(args,1,args.length));
        if(args.length==1&&(args[0].equals("--help")||args[0].equals("-h"))){System.out.print(HELP);return 0;}
        if(args.length>0&&args[0].equals("--check-world"))return checkWorld(args);
        if(args.length>0&&calcite.world.ManagedRealmLifecycle.accepts(args[0]))return calcite.world.ManagedRealmLifecycle.cli(args);
        if(args.length>0&&(args[0].equals("--rollback-managed-world")||args[0].equals("--resume-managed-world-rollback")))
            return calcite.world.ManagedRealmRollback.cli(args);
        if(args.length>0&&args[0].equals("--run-managed-world"))return calcite.runtime.ManagedLocalRuntime.cli(args);
        if(args.length>0&&args[0].equals("--create-managed-world"))return calcite.world.ManagedRealmCreation.cli(args);
        if(args.length>0&&(args[0].equals("--snapshot-managed-world")||args[0].equals("--snapshot-managed-world-journaled")))return calcite.world.ManagedRealmSnapshot.run(args);
        if(args.length>0&&(args[0].equals("--stage-managed-chunk")||args[0].equals("--finish-managed-chunk")
                ||args[0].equals("--stage-managed-chunk-journaled")||args[0].equals("--finish-managed-chunk-journaled")))
            return calcite.world.ManagedRealmPartialChunks.run(args);
        if(args.length>0&&args[0].equals("--release-plan"))return calcite.world.ReleasePlan.run(args);
        if(args.length>0&&args[0].equals("--pack-resource-folder"))return calcite.world.LocalResourcePackBuilder.run(args);
        if(args.length>0&&(args[0].equals("--pack-resource-assets")||args[0].equals("--pack-resource-plugin-assets")||args[0].equals("--pack-resource-bundle-assets")))return calcite.world.LocalMergedResourcePack.run(args);
        if(args.length>0&&args[0].equals("--pack-plugin"))return calcite.world.LocalPluginBundleBuilder.run(args);
        if(args.length>0&&args[0].equals("--inspect-plugin-upload"))return calcite.world.LocalDirectoryBundlePreflight.run(args);
        if(args.length>0&&args[0].equals("--inspect-plugin-builds"))return calcite.world.LocalDirectoryBundlePreflight.runBuilds(args);
        if(args.length>0&&args[0].equals("--inspect-plugin-metadata"))return calcite.world.LocalDirectoryBundlePreflight.runMetadata(args);
        if(args.length>0&&args[0].equals("--inspect-plugin-batch"))return calcite.world.LocalDirectoryBundlePreflight.runBatch(args);
        if(args.length>0&&args[0].equals("--inspect-plugin-datapacks"))return calcite.pack.ServerDataPacks.inspectBundlesCli(args);
        if(args.length>0&&args[0].equals("--render"))return RenderCommand.run(args);
        if(args.length>0&&args[0].equals("--render-generator"))return GeneratorRenderCommand.run(args);
        if(args.length>0&&args[0].equals("--check-generator"))return GeneratorCheckCommand.run(args);
        Options opts;
        try{opts=options(args);}catch(IllegalArgumentException e){System.err.println("Invalid options: "+e.getMessage());return 2;}
        try(var service=new Service(opts)){
            Thread hook=Thread.ofPlatform().name("calcite-shutdown").unstarted(()->{
                try{service.close();}catch(IOException e){System.err.println("Shutdown failed: "+e.getMessage());}
            });
            Runtime.getRuntime().addShutdownHook(hook);
            try{
                service.start();
                var bound=service.wire.boundAddress();String host=bound.getAddress().getHostAddress();
                System.out.printf("Listening on %s:%d (status/ping only; login closed).%n",host.contains(":")?"["+host+"]":host,bound.getPort());
                service.loop.awaitStopped();
                var failure=service.loop.failure();
                if(failure.isPresent())throw new IllegalStateException("tick loop failed",failure.get());
                System.out.printf("Stopped after %d completed ticks.%n",service.loop.completedTicks());
            }finally{
                // During VM shutdown the registered hook closes (and waits for) this same service.
                try{Runtime.getRuntime().removeShutdownHook(hook);}catch(IllegalStateException shuttingDown){}
            }
        }catch(InterruptedException e){Thread.currentThread().interrupt();System.err.println("Interrupted");return 1;}
        catch(IOException|RuntimeException e){System.err.println("Server failed: "+e);return 1;}
        return 0;
    }
    public static void main(String[] args){int code=run(args);if(code!=0)System.exit(code);}
}
