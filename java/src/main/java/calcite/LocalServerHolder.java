package calcite;

import java.io.IOException;
import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Opt-in local process holder (CAL-3089/D2655 prerequisite). The holder
 * starts only the same installed Java application; only a child owning
 * its world may request another clean start after all its resources close.
 * It never opens the world, upgrades code or restarts a process that failed.
 * Only in opt-in local sleep, after the child exited, does it read the console.
 */
final class LocalServerHolder {
    static final String HELD="--held-play";
    static final String SUPERVISED="--play-supervised";
    private static final String PREFIX="calcite-local-holder-";
    private static final Duration STOP_WAIT=Duration.ofSeconds(35);

    @FunctionalInterface interface ChildRun {
        int run(String[] args,ChildControl control);
    }

    /** Private capability for the existing trusted server owner; no client or plugin ABI export. */
    static final class ChildControl implements AutoCloseable {
        private final Path dir;
        private final String nonce;
        private final ProcessHandle parent;
        private final AtomicBoolean stopped=new AtomicBoolean(),restart=new AtomicBoolean(),closed=new AtomicBoolean();
        private final java.util.concurrent.atomic.AtomicReference<String> consolePluginReload=new java.util.concurrent.atomic.AtomicReference<>();
        private final AtomicBoolean consoleRestart=new AtomicBoolean(),consoleRegistryRefresh=new AtomicBoolean(),consoleUpdate=new AtomicBoolean();
        private final calcite.world.LocalReleaseHandoff.Offer localReleaseOffer;
        private boolean localUpdateRequested;
        private final java.util.concurrent.atomic.AtomicReference<String> consoleHangingMove=new java.util.concurrent.atomic.AtomicReference<>();
        private final java.util.concurrent.ArrayBlockingQueue<String> consolePregen=new java.util.concurrent.ArrayBlockingQueue<>(16);
        private volatile boolean localSleep;
        private boolean confirmedSleep,confirmedFunctionRecovery;
        private Thread console;
        private InputStream networkConsoleInput;
        private boolean consoleLinePending;
        private boolean hangGuardEnabled;
        private long heartbeatSequence,lastBeat;
        private boolean beatSent,saveBusy;
        void enableHangGuard(){hangGuardEnabled=true;}
        void beat(boolean force)throws IOException{
            if(!hangGuardEnabled)return;
            long now=System.nanoTime();
            if(!force&&!saveBusy&&beatSent&&now-lastBeat<TimeUnit.MILLISECONDS.toNanos(250))return;
            pulse("beat");beatSent=true;saveBusy=false;lastBeat=now;
        }
        void waitingForDisk()throws IOException{
            if(!hangGuardEnabled||saveBusy)return;
            pulse("busy");saveBusy=true;
        }
        private void pulse(String kind)throws IOException{
            Path next=dir.resolve("heartbeat-next");
            try{
                Files.writeString(next,nonce+"\n"+(++heartbeatSequence)+"\n"+kind+"\n",StandardCharsets.US_ASCII,
                        StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
                Files.move(next,dir.resolve(LocalSaveHangGuard.MARKER),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            }finally{Files.deleteIfExists(next);}
        }
        private final AtomicBoolean consoleCheckpoint=new AtomicBoolean();
        boolean takeCheckpoint(){return hangGuardEnabled&&!stopped.get()&&consoleCheckpoint.getAndSet(false);}

        private boolean restartWaitReported;
        private IOException consoleStopFailure;
        private final WatchService watch;
        private final Thread listener;

        private ChildControl(Path dir,String nonce,ProcessHandle parent)throws IOException {
            this.dir=dir;this.nonce=nonce;this.parent=parent;
            localReleaseOffer=calcite.world.LocalReleaseHandoff.readOffer(dir,nonce).orElse(null);
            watch=dir.getFileSystem().newWatchService();
            try{
                dir.register(watch,StandardWatchEventKinds.ENTRY_CREATE,StandardWatchEventKinds.ENTRY_MODIFY);
                refreshStop();
                parent.onExit().thenRun(()->stopped.set(true));
                listener=Thread.ofPlatform().daemon().name("calcite-holder-control").start(this::listen);
            }catch(IOException|RuntimeException failure){
                try{watch.close();}catch(IOException closing){failure.addSuppressed(closing);}
                throw failure;
            }
        }
        private void refreshStop(){
            if(!parent.isAlive()||matches(dir.resolve("stop"),nonce))stopped.set(true);
        }
        private void listen(){
            try{
                while(!closed.get()){
                    var key=watch.poll(1,TimeUnit.SECONDS);
                    if(key!=null){key.pollEvents();if(!key.reset()){stopped.set(true);return;}}
                    refreshStop();
                }
            }catch(InterruptedException interrupted){Thread.currentThread().interrupt();}
            catch(ClosedWatchServiceException done){}
        }
        boolean shouldStop(){return stopped.get()||restart.get()||localSleep;}
        boolean stopRequested(){return stopped.get();}
        boolean removedPack()throws IOException{
            Path marker=dir.resolve("pack-empty");
            if(Files.notExists(marker,LinkOption.NOFOLLOW_LINKS))return false;
            if(!matches(marker,nonce))throw new IOException("invalid empty pack continuation");
            return true;
        }
        synchronized void stagePack(calcite.wire.LocalPluginPack pack,String expected)throws IOException{
            refreshStop();
            if(expected!=null&&restart.get()&&!localUpdateRequested&&!stopped.get()
                    &&pack.retainCommitted(expected,dir.resolve("pack-next.zip")))
                writeMarker(dir.resolve("pack-changed"),nonce+"\n"+expected);
        }
        /** Only the held child reads local stdin. No command dispatcher or guest ABI
         * is involved; a restart is accepted later on the actual owner boundary. */
        void openConsole(InputStream input,boolean canRestart){openConsole(input,canRestart,false,false);}
        void openConsole(InputStream input,boolean canRestart,boolean canRefresh){openConsole(input,canRestart,canRefresh,false);}
        synchronized void openConsole(InputStream input,boolean canRestart,boolean canRefresh,boolean canReload){openConsole(input,canRestart,canRefresh,canReload,null);}
        synchronized void openConsole(InputStream input,boolean canRestart,boolean canRefresh,boolean canReload,java.util.function.Consumer<String> releaseChannel){
            openConsole(input,canRestart,canRefresh,canReload,releaseChannel,false);
        }
        synchronized void openConsole(InputStream input,boolean canRestart,boolean canRefresh,boolean canReload,
                java.util.function.Consumer<String> releaseChannel,boolean canHangingMove){
            openConsole(input,canRestart,canRefresh,canReload,releaseChannel,canHangingMove,false);
        }
        synchronized void openConsole(InputStream input,boolean canRestart,boolean canRefresh,boolean canReload,
                java.util.function.Consumer<String> releaseChannel,boolean canHangingMove,boolean networkWake){
            if(console!=null||closed.get())throw new IllegalStateException("local console already opened");
            Objects.requireNonNull(input);
            if(networkWake)networkConsoleInput=input;
            console=Thread.ofPlatform().daemon().name("calcite-held-console").start(()->readConsole(input,canRestart,canRefresh,canReload,releaseChannel,canHangingMove,networkWake));
        }
        private void readConsole(InputStream input,boolean canRestart,boolean canRefresh,boolean canReload,
                java.util.function.Consumer<String> releaseChannel,boolean canHangingMove,boolean networkWake){
            byte[] line=new byte[canHangingMove?160:canReload?96:64];
            int length=0;
            boolean over=false;
            try{
                while(!closed.get()){
                    int b;
                    if(networkWake){
                        // This is the real unbuffered inherited descriptor. Never
                        // take a byte after the owner has committed its idle cut.
                        synchronized(this){
                            if(closed.get()||localSleep)return;
                            if(input.available()==0)b=-2;
                            else{b=input.read();if(b>=0)consoleLinePending=true;}
                        }
                        if(b==-2){Thread.sleep(10);continue;}
                    }else b=input.read();
                    if(b<0||closed.get())return;
                    if(b=='\n'){
                        try{
                        if(over)System.err.println("Local console line exceeds "+line.length+" bytes and was ignored.");
                        else{
                            String command=new String(line,0,length,StandardCharsets.US_ASCII).strip();
                            if(canHangingMove&&(command.equals("pregen")||command.startsWith("pregen "))){
                                if(!stopped.get()&&!consolePregen.offer(command))System.err.println("Local pregen command queue is full.");
                                length=0;over=false;continue;
                            }
                            if(command.equals("reload-plugin")||command.startsWith("reload-plugin ")){
                                String id=command.equals("reload-plugin")?"":command.substring("reload-plugin ".length());
                                if(canReload&&!stopped.get()&&(id.isEmpty()||id.matches("[a-z][a-z0-9_-]{0,63}"))){
                                    if(!consolePluginReload.compareAndSet(null,id))System.err.println("A local plugin reload is already pending.");
                                }else System.err.println("Local trusted Java plugin reload unavailable or invalid target.");
                                length=0;over=false;continue;
                            }
                            if(canHangingMove&&calcite.runtime.StockLocalHangingCommand.accepts(command)){
                                if(!stopped.get()&&!consoleHangingMove.compareAndSet(null,command))
                                    System.err.println("One local hanging move is already pending.");
                            }else if(length>64)System.err.println("Local console line exceeds 64 bytes and was ignored.");
                            else if(command.equals("stop")){
                                stopFromConsole();
                                return;
                            }
                            if(networkWake&&command.equals("wake")){
                                // The sleeping parent leaves console bytes intact;
                                // waking alone needs no further child-side operation.
                            }else if(command.equals("restart")){
                                if(canRestart&&!stopped.get())consoleRestart.set(true);
                                else if(!canRestart)System.err.println("Local restart unavailable with one-shot world creation or recording; stop and start again.");
                            }else if(command.equals("checkpoint-world")){
                                if(hangGuardEnabled&&!stopped.get())consoleCheckpoint.set(true);
                                else System.err.println("Local guarded world checkpoint unavailable.");
                            }else if(command.equals("refresh-registry")){
                                if(canRefresh&&!stopped.get())consoleRegistryRefresh.set(true);
                                else System.err.println("Local stock registry refresh is unavailable on this server.");
                            }else if(releaseChannel!=null&&!stopped.get()&&Set.of("update channel","update channel release","update channel nightly","update check","update local").contains(command)){
                                releaseChannel.accept(command);
                            }else if(command.startsWith("update channel"))System.err.println("Local update channel expects release, nightly or no argument; no update is run.");
                            else if(!command.isEmpty())System.err.println(canReload?"Only stop, restart and reload-plugin are supported by the local holder console.":canRefresh?"Only stop, restart and refresh-registry are supported by the local holder console.":"Only stop and restart are supported by the local holder console.");
                        }
                        length=0;over=false;
                        }finally{if(networkWake)synchronized(this){consoleLinePending=false;}}
                    }else if(length<line.length)line[length++]=(byte)b;
                    else over=true;
                }
                // EOF is neither a stop nor an accepted incomplete command.
            }catch(IOException failure){
                if(!closed.get())System.err.println("Local console unavailable: "+failure.getMessage());
            }catch(InterruptedException interrupted){Thread.currentThread().interrupt();}
            finally{if(networkWake)synchronized(this){consoleLinePending=false;}}
        }
        private synchronized void stopFromConsole(){
            if(closed.get())return;
            stopped.set(true);
            consoleRestart.set(false);consoleUpdate.set(false);consoleRegistryRefresh.set(false);consolePluginReload.set(null);consoleCheckpoint.set(false);consoleHangingMove.set(null);consolePregen.clear();
            // A stop may arrive while the world is saving for a restart.
            // Publish the stop interlock even if the owner already completed.
            try{
                if(!Files.exists(dir.resolve("stop"),LinkOption.NOFOLLOW_LINKS))writeMarker(dir.resolve("stop"),nonce);
            }catch(FileAlreadyExistsException raced){}
            catch(IOException failure){
                try{Files.deleteIfExists(dir.resolve("restart"));Files.deleteIfExists(dir.resolve("release-update"));}
                catch(IOException cleanup){failure.addSuppressed(cleanup);}
                consoleStopFailure=failure;
                System.err.println("Could not publish local console stop: "+failure.getMessage());
            }
        }
        /** Same-stock refresh is an explicit local console request, never a network command. */
        String takePluginReload(){return stopped.get()?null:consolePluginReload.getAndSet(null);}
        boolean takeRegistryRefresh(){return !stopped.get()&&consoleRegistryRefresh.getAndSet(false);}
        /** Queued only by exact opt-in local stdin; the game owner still
         * checks its active verified stock realm and physical source. */
        String takeHangingMove(){return stopped.get()?null:consoleHangingMove.getAndSet(null);}
        String takePregen(){return stopped.get()?null:consolePregen.poll();}
        /** Called only by the actual owner at an accepted tick boundary. */
        boolean acceptConsole(){return acceptConsole(false);}
        calcite.world.LocalReleaseHandoff.Offer localReleaseOffer(){return localReleaseOffer;}
        void requestLocalUpdate(){
            if(localReleaseOffer==null||stopped.get()||closed.get())throw new IllegalStateException("no active pinned holder release offer");
            consoleUpdate.set(true);
        }
        boolean acceptConsole(boolean registryPending){
            if(registryPending&&(consoleRestart.get()||consoleUpdate.get())&&!restartWaitReported){
                restartWaitReported=true;
                System.out.println("Local restart waiting for registry configuration.");
            }
            if(!registryPending&&!shouldStop()){
                boolean ordinary=consoleRestart.getAndSet(false),update=consoleUpdate.getAndSet(false);
                if(ordinary&&requestRestart())System.out.println("Local restart requested; stopping after saves.");
                else if(update&&requestRestart()){
                    localUpdateRequested=true;System.out.println("Local pinned successor requested; stopping after saves.");
                }
            }
            return shouldStop();
        }
        void verifyNetworkGate(java.net.Socket socket)throws IOException{
            LocalDeepSleepGate.authenticateChild(socket,nonce);
        }
        void networkReady(java.net.InetSocketAddress backend,Optional<String> status)throws IOException{
            if(!backend.getAddress().equals(java.net.InetAddress.getByName("127.0.0.1"))||backend.getPort()==0)
                throw new IOException("invalid local child backend");
            String json=status.map(value->Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8))).orElse("-");
            if(json.length()>200000)throw new IOException("local gate status too large");
            Path staged=dir.resolve("network-ready-next");
            Files.writeString(staged,nonce+"\n"+backend.getPort()+"\n"+json,StandardCharsets.US_ASCII,
                    StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
            Files.move(staged,dir.resolve("network-ready"),StandardCopyOption.ATOMIC_MOVE);
        }
        /** Only the trusted owner can call this, after preparing an ordinary stop. */
        boolean requestRestart(){
            if(stopped.get()||closed.get())return false;
            restart.set(true);return !stopped.get();
        }
        /** D2663 may_sleep cut, distinct from the empty-world clock. Any
         * accepted local work, partial console line or transport must settle
         * first. With a raw network-sleep console the same monitor protects
         * the last byte read; late bytes stay on stdin for the next child. */
        synchronized boolean requestLocalSleep(calcite.wire.PreparedCohortListener listener,
                java.util.function.BooleanSupplier localWorkerPending)throws IOException{
            if(stopped.get()||restart.get()||closed.get()||consoleRestart.get()||consoleRegistryRefresh.get()
                    ||consolePluginReload.get()!=null||consoleUpdate.get()||consoleCheckpoint.get()||consoleHangingMove.get()!=null
                    ||!consolePregen.isEmpty()||consoleLinePending||localWorkerPending.getAsBoolean())return false;
            if(networkConsoleInput!=null){
                try{if(networkConsoleInput.available()>0)return false;}
                catch(IOException unavailable){return false;}
            }
            if(!listener.idle(true))return false;
            localSleep=true;return true;
        }
        /** Called after the real cohort's world and storage scope has returned.
         * A retained rescue journal can be recovered by a separate cold
         * start, but is not a clean receipt for an automatic local restart. */
        synchronized void confirmCohortStopped(calcite.runtime.PreparedCohortService.Completion result)throws IOException {
            refreshStop();
            if((restart.get()||localSleep)&&!stopped.get()&&result.rescueDrain()==calcite.runtime.PreparedCohortService.RescueDrain.RETAINED){
                restart.set(false);localSleep=false;
                throw new IOException("Local restart refused: rescue journal retained; full physical checkpoint not proven");
            }
            confirmedSleep=localSleep&&!stopped.get();
            confirmedFunctionRecovery=!stopped.get()&&result.recoveredFunction().isPresent()&&result.rescueDrain()!=calcite.runtime.PreparedCohortService.RescueDrain.RETAINED;
        }
        private synchronized void completed(int status)throws IOException {
            refreshStop();
            if(status==0&&!stopped.get()){
                if(confirmedFunctionRecovery)writeMarker(dir.resolve("recovered-function"),nonce);
                else if(localSleep&&confirmedSleep){
                    // A local restart entered while the idle save was draining
                    // resumes immediately instead of losing the console request.
                    writeMarker(dir.resolve(consoleRestart.get()?"restart":"sleep"),nonce);
                }
                else if(!localSleep&&restart.get())writeMarker(dir.resolve(localUpdateRequested?"release-update":"restart"),nonce);
            }
        }
        @Override public synchronized void close()throws IOException{
            closed.set(true);
            try{watch.close();}
            finally{
                listener.interrupt();
                if(console!=null)console.interrupt();
            }
            // A refused stop interlock must not be mistaken for permission to
            // restart. Nonzero child status wins even over an existing marker.
            if(consoleStopFailure!=null)throw consoleStopFailure;
        }
    }

    /** Recognize only a directly launched child and its single-use local control directory. */
    static int runHeld(String[] arguments,ChildRun run){
        if(arguments.length<4){System.err.println("Invalid local holder child arguments.");return 2;}
        try{
            long parentId=Long.parseLong(arguments[0]);
            var parent=ProcessHandle.current().parent().filter(p->p.pid()==parentId&&p.isAlive())
                    .orElseThrow(()->new IOException("local holder is not the parent"));
            var dir=Path.of(arguments[1]).toAbsolutePath().normalize();
            var temp=Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath().normalize();
            if(!temp.equals(dir.getParent())||!dir.getFileName().toString().startsWith(PREFIX)||
                    !Files.isDirectory(dir,LinkOption.NOFOLLOW_LINKS))
                throw new IOException("invalid local holder directory");
            String nonce=UUID.fromString(arguments[2]).toString();
            if(!matches(dir.resolve("owner"),nonce))throw new IOException("invalid local holder authority");
            try(var control=new ChildControl(dir,nonce,parent)){
                if(control.shouldStop())return 0;
                int result=run.run(Arrays.copyOfRange(arguments,3,arguments.length),control);
                // Caller has returned from the actual world/listener resource scope.
                control.completed(result);
                return result;
            }
        }catch(IOException|IllegalArgumentException failure){
            System.err.println("Local holder child failed: "+failure.getMessage());return 1;
        }
    }

    private record Active(LocalHolderLifecycle.Child generation,Path directory,String nonce) {
        Process child(){return generation.process();}
    }
    private final Object lock=new Object();
    private final String entryClass;
    private final String[] playArgs;
    private final Path recording;
    private final String packPlan;
    private boolean packConsumed;
    private Path carryDirectory;
    private void consumePack(Active child)throws IOException{
        Path marker=child.directory.resolve("pack-changed");
        if(Files.notExists(marker,LinkOption.NOFOLLOW_LINKS))return;
        if(packConsumed||packPlan==null||!matches(marker,child.nonce+"\n"+packPlan))throw new IOException("invalid local pack handoff");
        Path source=child.directory.resolve("pack-next.zip");
        if(!packPlan.equals("removed")){
            if(!Files.isRegularFile(source,LinkOption.NOFOLLOW_LINKS))throw new IOException("missing local pack carry");
            // The parent validates the bounded immutable file once, before retiring the child's directory.
            long limit=calcite.wire.ResourcePackDownloads.MAX_PACK_BYTES;
            if(Files.size(source)>limit)throw new IOException("oversized local pack carry");
            java.security.MessageDigest digest;
            try{digest=java.security.MessageDigest.getInstance("SHA-1");}catch(java.security.NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
            long total=0;byte[] buffer=new byte[65536];
            try(var in=Files.newInputStream(source,LinkOption.NOFOLLOW_LINKS)){
                for(int n;(n=in.read(buffer))!=-1;){if((total+=n)>limit)throw new IOException("oversized local pack carry");digest.update(buffer,0,n);}
            }
            if(!HexFormat.of().formatHex(digest.digest()).equals(packPlan))throw new IOException("local pack carry differs from configured SHA-1");
            carryDirectory=Files.createTempDirectory("calcite-pack-carry-");
            Files.move(source,carryDirectory.resolve("pack.zip"),StandardCopyOption.ATOMIC_MOVE);
        }else if(!Files.notExists(source,LinkOption.NOFOLLOW_LINKS))throw new IOException("removed local pack carried bytes");
        packConsumed=true;
    }
    private final Path pidFile;
    private record ReleaseInput(Path manifest,Path jar,String sha256){}
    private final ReleaseInput releaseInput;
    private Path successorJar;
    private calcite.world.LocalReleaseHandoff releaseStaged;
    private final int hangSeconds;
    private final int networkSleepPort;
    private Active active;
    private boolean recoveredFunctionOnce;
    private final LocalHolderLifecycle lifecycle=new LocalHolderLifecycle();

    // Package-private injection is used only by standalone disposable tests.
    // The production entry fixes this to ServerMain.class.
    LocalServerHolder(Class<?> entry,String[] args){
        entryClass=Objects.requireNonNull(entry).getName();
        Path requestedPidFile=null;var releaseArgs=new HashMap<String,String>();
        if(entry==ServerMain.class){
            var childArgs=new ArrayList<String>();
            for(int i=0;i<args.length;i++){
                String arg=args[i];
                if(Set.of("--local-release-manifest","--local-release-jar","--local-release-sha256").contains(arg)){
                    if(++i>=args.length||args[i].isBlank()||args[i].startsWith("--")||releaseArgs.putIfAbsent(arg,args[i])!=null)
                        throw new IllegalArgumentException("missing or duplicate local release option "+arg);
                    continue;
                }
                if(!arg.equals("--pidFile")&&!arg.startsWith("--pidFile=")){childArgs.add(arg);continue;}
                if(requestedPidFile!=null)throw new IllegalArgumentException("duplicate --pidFile");
                String value;
                if(arg.equals("--pidFile")){
                    if(++i>=args.length)throw new IllegalArgumentException("missing value for --pidFile");
                    value=args[i];
                }else value=arg.substring("--pidFile=".length());
                if(value.isBlank()||value.startsWith("--"))throw new IllegalArgumentException("invalid --pidFile");
                requestedPidFile=Path.of(value).toAbsolutePath().normalize();
            }
            args=OnlineServer.supervisedArgs(childArgs.toArray(String[]::new));
        }
        pidFile=requestedPidFile;
        if(releaseArgs.isEmpty())releaseInput=null;
        else{
            if(releaseArgs.size()!=3||!OnlineServer.supervisedLocalReleaseAllowed(args))throw new IllegalArgumentException("local release requires explicit manifest/JAR/SHA-256 and existing ordinary supervised numeric loopback stock server");
            releaseInput=new ReleaseInput(Path.of(releaseArgs.get("--local-release-manifest")),Path.of(releaseArgs.get("--local-release-jar")),releaseArgs.get("--local-release-sha256"));
        }
        playArgs=args.clone();
        packPlan=entry==ServerMain.class?OnlineServer.supervisedPackTarget(playArgs):null;
        recording=entry==ServerMain.class?OnlineServer.supervisedRecording(playArgs).orElse(null):null;
        if(recording!=null&&pidFile!=null&&(pidFile.equals(recording.toAbsolutePath().normalize())
                ||pidFile.equals(calcite.runtime.ReplayWorldSnapshot.beside(recording).toAbsolutePath().normalize())))
            throw new IllegalArgumentException("--pidFile must not name the recording or its snapshot");
        int requested=0;
        for(int i=0;i<args.length;i++)if(args[i].equals("--local-hang-seconds")){
            if(i+1>=args.length||requested>0)throw new IllegalArgumentException("invalid local hang guard option");
            requested=Integer.parseInt(args[++i]);
            if(requested<1||requested>3600)throw new IllegalArgumentException("invalid local hang duration");
        }
        hangSeconds=requested;
        int sleepPort=0;
        if(Arrays.asList(args).contains("--local-network-sleep")){
            String host="127.0.0.1";int port=25565;
            for(int i=0;i<args.length;i++){
                if(args[i].equals("--host")&&i+1<args.length)host=args[++i];
                else if(args[i].equals("--port")&&i+1<args.length)port=Integer.parseInt(args[++i]);
            }
            if(!host.equals("127.0.0.1")||port<1||port>65535||!Arrays.asList(args).contains("--local-idle-seconds"))
                throw new IllegalArgumentException("invalid local network sleep gate");
            sleepPort=port;
        }
        networkSleepPort=sleepPort;
    }

    int hold(){
        Thread shutdown=Thread.ofPlatform().name("calcite-local-holder-shutdown").unstarted(this::stopAndWait);
        Runtime.getRuntime().addShutdownHook(shutdown);
        try(var gate=networkSleepPort==0?null:new LocalDeepSleepGate(networkSleepPort)){
            var release=releaseInput==null?null:calcite.world.LocalReleaseHandoff.prepare(releaseInput.manifest,releaseInput.jar,releaseInput.sha256);
            releaseStaged=release;
            // Native holder PID belongs to the process that actually remains
            // across generations. This explicit local output is never forwarded
            // to a child and never replaces an existing filesystem object.
            if(pidFile!=null)Files.writeString(pidFile,Long.toString(ProcessHandle.current().pid()),StandardCharsets.US_ASCII,
                    StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
            while(true){
                Active now;
                if(gate!=null)gate.starting();
                synchronized(lock){
                    var permit=lifecycle.beginStart();
                    if(permit.isEmpty())return 0;
                    try{now=start(permit.orElseThrow(),release);}
                    catch(IOException|RuntimeException failure){
                        lifecycle.startFailed(permit.orElseThrow());
                        throw failure;
                    }
                    active=now;
                }
                if(hangSeconds==0&&gate==null)now.child().waitFor();
                else{
                    var guard=hangSeconds==0?null:new LocalSaveHangGuard(hangSeconds);boolean signalled=false,attached=false;
                    while(!now.child().waitFor(100,TimeUnit.MILLISECONDS)){
                        if(gate!=null&&!attached){
                            var ready=readNetworkBackend(now);
                            if(ready.isPresent()){gate.ready(ready.orElseThrow());attached=true;}
                        }
                        if(guard!=null)guard.read(now.directory.resolve(LocalSaveHangGuard.MARKER),now.nonce,System.nanoTime());
                        if(guard!=null&&!signalled&&!lifecycle.stopping()&&!matches(now.directory.resolve("stop"),now.nonce)&&guard.expired(System.nanoTime())){
                            signalled=true;
                            System.err.println("Local holder hang guard: owned heartbeat expired; requesting graceful stop, never force termination.");
                            stopAndWait();
                        }
                    }
                }
                synchronized(lock){
                    active=null;
                    LocalHolderLifecycle.Decision decision;
                    // A clean exit alone isn't a restart order. A fresh marker from
                    // this exact child is required and a requested stop takes precedence.
                    try{
                        boolean stop=Files.exists(now.directory.resolve("stop"),LinkOption.NOFOLLOW_LINKS);
                        var completion=LocalHolderLifecycle.Completion.NONE;
                        if(!lifecycle.stopping()&&now.child().exitValue()==0&&!stop){
                            Path request=now.directory.resolve("restart");
                            if(Files.exists(request,LinkOption.NOFOLLOW_LINKS)){
                                if(matches(request,now.nonce)){consumePack(now);completion=LocalHolderLifecycle.Completion.RESTART;}
                                else{
                                    completion=LocalHolderLifecycle.Completion.INVALID;
                                    System.err.println("Local holder failed: invalid local holder restart request");
                                }
                            }
                        }
                        if(!stop&&!lifecycle.stopping()&&now.child().exitValue()==0&&Files.exists(now.directory.resolve("release-update"),LinkOption.NOFOLLOW_LINKS)){
                            boolean valid=completion==LocalHolderLifecycle.Completion.NONE&&release!=null&&successorJar==null&&matches(now.directory.resolve("release-update"),now.nonce);
                            if(valid){
                                try{successorJar=release.verifyForLaunch();completion=LocalHolderLifecycle.Completion.RESTART;}
                                catch(IOException refused){completion=LocalHolderLifecycle.Completion.INVALID;System.err.println("Local pinned successor refused after clean drain: "+refused.getMessage());}
                            }else completion=LocalHolderLifecycle.Completion.INVALID;
                        }
                        if(!stop&&now.child().exitValue()==0&&Files.exists(now.directory.resolve("sleep"),LinkOption.NOFOLLOW_LINKS)){
                            completion=completion==LocalHolderLifecycle.Completion.NONE&&matches(now.directory.resolve("sleep"),now.nonce)
                                    &&Arrays.asList(playArgs).contains("--local-idle-seconds")
                                    ?LocalHolderLifecycle.Completion.LOCAL_SLEEP:LocalHolderLifecycle.Completion.INVALID;
                        }
                        if(!stop&&now.child().exitValue()==0&&Files.exists(now.directory.resolve("recovered-function"),LinkOption.NOFOLLOW_LINKS)){
                            boolean valid=completion==LocalHolderLifecycle.Completion.NONE&&!recoveredFunctionOnce
                                    &&Arrays.asList(playArgs).contains("--recover-function-crashes")
                                    &&matches(now.directory.resolve("recovered-function"),now.nonce);
                            completion=valid?LocalHolderLifecycle.Completion.FUNCTION_RECOVERY:LocalHolderLifecycle.Completion.INVALID;
                            recoveredFunctionOnce|=valid;
                            if(valid)System.out.println("Local exact function held after clean drain; starting again once.");
                        }
                        decision=lifecycle.exited(now.generation,completion,stop);
                    }finally{cleanup(now.directory);}
                    if(!decision.startAgain()&&lifecycle.phase()!=LocalHolderLifecycle.Phase.PARKED)return decision.status();
                }
                if(lifecycle.phase()==LocalHolderLifecycle.Phase.PARKED){
                    if(gate==null){
                        System.out.println("Local server asleep; listener closed. Type wake to start or stop to exit.");
                        if(!awaitLocalWake(System.in))return 0;
                    }else{
                        gate.park();
                        System.out.println("Local server asleep; local gate listening. Connect to play or type a local console command.");
                        if(!awaitNetworkWake(gate,System.in))return 0;
                    }
                }
            }
        }catch(InterruptedException interrupted){
            // Keep the child's own save/close owner; never force termination.
            stopAndWait();
            Thread.currentThread().interrupt();
            return 1;
        }catch(IOException|RuntimeException failure){
            stopAndWait();System.err.println("Local holder failed: "+failure.getMessage());return 1;
        }finally{
            try{Runtime.getRuntime().removeShutdownHook(shutdown);}catch(IllegalStateException shuttingDown){}
            // Never remove the isolated classpath while a child still owns it
            // (including a failed or timed-out graceful shutdown).
            if(carryDirectory!=null){
                boolean alive;synchronized(lock){alive=active!=null&&active.child().isAlive();}
                if(!alive)try{Files.deleteIfExists(carryDirectory.resolve("pack.zip"));Files.deleteIfExists(carryDirectory);}
                catch(IOException cleanup){System.err.println("Local pack carry cleanup failed: "+cleanup.getMessage());}
            }
            if(releaseStaged!=null){
                boolean alive;synchronized(lock){alive=active!=null&&active.child().isAlive();}
                if(!alive)try{releaseStaged.close();}catch(IOException cleanup){System.err.println("Local release staging cleanup failed: "+cleanup.getMessage());}
                else System.err.println("Local verified release staging retained while child is still alive.");
            }
        }
    }

    private Optional<LocalDeepSleepGate.Backend> readNetworkBackend(Active child)throws IOException{
        Path file=child.directory.resolve("network-ready");
        if(Files.notExists(file,LinkOption.NOFOLLOW_LINKS))return Optional.empty();
        if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)||Files.size(file)>210000)throw new IOException("invalid network gate receipt");
        String[] fields;
        try(var in=Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS)){
            fields=new String(in.readNBytes(210001),StandardCharsets.US_ASCII).split("\n",-1);
        }
        if(fields.length!=3||!fields[0].equals(child.nonce))throw new IOException("invalid local child gate nonce");
        int port=Integer.parseInt(fields[1]);if(port<1||port>65535||port==networkSleepPort)throw new IOException("invalid gate backend port");
        Optional<String> status=fields[2].equals("-")?Optional.empty():Optional.of(new String(Base64.getDecoder().decode(fields[2]),StandardCharsets.UTF_8));
        if(status.isPresent()&&status.orElseThrow().length()>32767)throw new IOException("gate status exceeds string bound");
        return Optional.of(new LocalDeepSleepGate.Backend(port,child.nonce,status));
    }

    private boolean awaitNetworkWake(LocalDeepSleepGate gate,InputStream input)throws IOException,InterruptedException{
        while(!lifecycle.stopping()&&!gate.closed()){
            // D2663: do not read even a byte here, including a partial console
            // line. The actual new server inherits the same stdin and handles
            // its already-supported commands (even stop) itself. No parent-side
            // parser can swallow a command or split it from the successor.
            if(input.available()>0||gate.wakeRequested())return lifecycle.wakeLocal();
            Thread.sleep(25);
        }
        lifecycle.requestStop();return false;
    }

    private boolean awaitLocalWake(InputStream input)throws IOException {
        byte[] line=new byte[64];int length=0;boolean over=false;
        for(int b;!lifecycle.stopping()&&(b=input.read())>=0;){
            if(b=='\n'){
                if(!over){
                    String command=new String(line,0,length,StandardCharsets.US_ASCII).strip();
                    if(command.equals("stop"))break;
                    if(command.equals("wake")||command.equals("restart"))return lifecycle.wakeLocal();
                }
                length=0;over=false;
            }else if(length<line.length)line[length++]=(byte)b;
            else over=true;
        }
        lifecycle.requestStop();return false;
    }

    private Active start(LocalHolderLifecycle.Start permit,calcite.world.LocalReleaseHandoff release)throws IOException{
        var dir=Files.createTempDirectory(PREFIX).toAbsolutePath().normalize();
        try{
            String nonce=UUID.randomUUID().toString();
            writeMarker(dir.resolve("owner"),nonce);
            if(release!=null&&successorJar==null)release.writeOffer(dir,nonce);
            if(successorJar!=null)successorJar=release.verifyForLaunch();
            if(packConsumed&&packPlan.equals("removed"))writeMarker(dir.resolve("pack-empty"),nonce);
            var command=new ArrayList<String>();
            boolean windows=System.getProperty("os.name","").toLowerCase(Locale.ROOT).startsWith("windows");
            command.add(Path.of(System.getProperty("java.home"),"bin",windows?"java.exe":"java").toString());
            // Retain the JVM configuration chosen by the operator. This invokes
            // the same local runtime/classpath, never a child-selected executable.
            command.addAll(ManagementFactory.getRuntimeMXBean().getInputArguments());
            command.add("-cp");command.add(successorJar==null?System.getProperty("java.class.path"):successorJar.toString());
            command.add(entryClass);command.add(HELD);
            command.add(Long.toString(ProcessHandle.current().pid()));
            command.add(dir.toString());command.add(nonce);
            Path nextRecording=null;
            if(recording!=null){
                nextRecording=permit.generation()==1?recording:
                        recording.resolveSibling(recording.getFileName()+".generation-"+permit.generation());
                // Reject an occupied or dangling destination before spawning.
                // The real child independently uses CREATE_NEW for both files/dirs.
                Path snapshot=calcite.runtime.ReplayWorldSnapshot.beside(nextRecording);
                if(!Files.notExists(nextRecording,LinkOption.NOFOLLOW_LINKS)||!Files.notExists(snapshot,LinkOption.NOFOLLOW_LINKS))
                    throw new IOException("recording generation destination already exists or is inaccessible: "+nextRecording);
            }
            for(int i=0;i<playArgs.length;i++){
                String arg=playArgs[i];
                if(packConsumed){
                    if(arg.equals("--remove-local-plugin-pack"))continue;
                    if(Set.of("--next-local-plugin-pack","--next-local-plugin-pack-folder","--next-local-plugin-pack-entries","--next-local-plugin-pack-sha1").contains(arg)){i++;continue;}
                    if(carryDirectory!=null&&(arg.equals("--local-plugin-pack")||arg.equals("--local-plugin-pack-sha1"))){
                        command.add(arg);command.add(arg.equals("--local-plugin-pack")?carryDirectory.resolve("pack.zip").toString():packPlan);i++;continue;
                    }
                }
                if(recoveredFunctionOnce&&arg.equals("--recover-function-crashes"))continue;
                command.add(arg);
                if(nextRecording!=null&&arg.equals("--record-replay")){
                    command.add(nextRecording.toString());i++;
                }
            }
            Process child=new ProcessBuilder(command).inheritIO().start();
            return new Active(lifecycle.started(permit,child),dir,nonce);
        }catch(IOException|RuntimeException failure){
            try{cleanup(dir);}catch(IOException closing){failure.addSuppressed(closing);}
            throw failure;
        }
    }

    void stopAndWait(){
        lifecycle.requestStop();
        Active child;
        synchronized(lock){
            child=active;
            if(child==null)return;
            try{if(child.child().isAlive()&&!Files.exists(child.directory.resolve("stop"),LinkOption.NOFOLLOW_LINKS))
                writeMarker(child.directory.resolve("stop"),child.nonce);}
            catch(IOException failure){System.err.println("Could not signal local server stop: "+failure.getMessage());}
        }
        try{
            if(!child.child().waitFor(STOP_WAIT.toMillis(),TimeUnit.MILLISECONDS))
                System.err.println("Local server still stopping; holder will not force termination.");
        }catch(InterruptedException interrupted){Thread.currentThread().interrupt();}
    }

    private static void writeMarker(Path file,String nonce)throws IOException{
        Files.writeString(file,nonce,StandardCharsets.US_ASCII,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
    }
    private static boolean matches(Path file,String nonce){
        try{
            if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)||Files.size(file)!=nonce.length())return false;
            try(var in=Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS)){
                return Arrays.equals(in.readNBytes(nonce.length()+1),nonce.getBytes(StandardCharsets.US_ASCII));
            }
        }catch(IOException missing){return false;}
    }
    private static void cleanup(Path dir)throws IOException{
        for(String name:List.of("owner","stop","restart","sleep","network-ready","network-ready-next","pack-empty","pack-next.zip","pack-changed","recovered-function","release-update",calcite.world.LocalReleaseHandoff.OFFER_FILE,calcite.world.LocalReleaseHandoff.MANIFEST_FILE,LocalSaveHangGuard.MARKER,"heartbeat-next"))Files.deleteIfExists(dir.resolve(name));
        Files.deleteIfExists(dir);
    }
}
