package calcite.runtime;

import calcite.world.SavedWorldStart;

import calcite.game.AuthoritativeMovement;
import calcite.game.ChunkDistanceManager;
import calcite.game.Vec3;
import calcite.world.ChunkPos;
import calcite.world.SavedChunkTicks;
import calcite.world.SavedChunkFeed;
import calcite.world.FreshStockLighting;
import calcite.game.BlockPos;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.function.LongSupplier;

/** Shared owner for player tickets and stock column work in one dimension. */
public final class TicketedStockLevel implements AutoCloseable {
    private final Thread owner=Thread.currentThread();
    private final ChunkDistanceManager graph=new ChunkDistanceManager(this::entityDemandChanged,this::scheduledReady);
    private final TicketedStockChunks chunks;
    private final NativeResidentChunkReads residentReads=new NativeResidentChunkReads();
    private boolean residentReadWhole=true;
    boolean acceptResidentReads(NativeResidentChunkReads.Plan plan){
        check();return !closing&&residentReadWhole&&chunks.permitsOrdinaryResidentReads()&&residentReads.accept(plan,key->chunks.readyOrder(ChunkPos.unpack(key)));
    }
    java.util.function.BiPredicate<BlockPos,NativeResidentChunkReads.Plan> stockRainAt(java.util.function.BooleanSupplier wet,
                                                                                      StockSpawnSettings climate,int seaLevel){
        return (pos,reads)->{
            if(!wet.getAsBoolean()||light(pos,true)<15)return false;
            if(reads!=null)reads.load(pos);
            if(!skyExposed(pos))return false;
            if(reads!=null)reads.biome(pos);
            return biome(pos).map(id->climate.rains(id,pos.x(),pos.y(),pos.z(),seaLevel)).orElse(false);
        };
    }
    private java.util.function.BiPredicate<BlockPos,NativeResidentChunkReads.Plan> playerRain;
    private java.util.function.BooleanSupplier playerRaining;
    private java.util.function.BooleanSupplier playerFreezeDamage=()->true;
    void bindStockPlayerFreezeDamage(java.util.function.BooleanSupplier rule){check();playerFreezeDamage=Objects.requireNonNull(rule);}
    boolean stockPlayerFreezeDamage(){check();return playerFreezeDamage.getAsBoolean();}
    void bindStockPlayerRain(java.util.function.BooleanSupplier wet,
                             java.util.function.BiPredicate<BlockPos,NativeResidentChunkReads.Plan> rain){
        check();playerRaining=Objects.requireNonNull(wet);playerRain=Objects.requireNonNull(rain);
    }
    boolean quietPlayerWeather(){check();return playerRain!=null&&!closing&&residentReadWhole&&chunks.permitsOrdinaryResidentReads();}
    /** Player.inside uses in_rain (not ask_rain) even when its fire is already out. */
    /** Existing one-player held owner, not a request to admit or move a
     * ticket. Refuse regional/managed/unknown/loading and rainy turns. */
    boolean stockDryPlayerTravelReady(int entity,AuthoritativeMovement.Snapshot player){
        check();return quietPlayerWeather()&&!playerRaining.getAsBoolean()&&privateManagedWalker==-1&&privateManagedForced.isEmpty()
                &&players.size()==1&&ownsLocalRelativeStart(entity,player)
                &&stockDropperTickReady(ChunkPos.containing(player.position().x(),player.position().z()));
    }
    void appendPlayerRain(BlockPos feet,int top,NativeResidentChunkReads.Plan plan){
        if(playerRaining.getAsBoolean()&&!playerRain.test(feet,plan))playerRain.test(new BlockPos(feet.x(),top,feet.z()),plan);
    }
    /** Native Network.difficulty_at FULL(false) receipt in the existing whole-level held lane. */
    void peekDifficultyFull(ChunkPos at){
        check();if(!closing&&residentReadWhole&&chunks.permitsOrdinaryResidentReads())
            residentReads.peekFull(at.pack(),key->chunks.readyOrder(ChunkPos.unpack(key)));
    }
    boolean navigationChunkNow(ChunkPos at){
        check();if(closing)return false;
        if(!residentReadWhole||!chunks.permitsOrdinaryResidentReads())return chunks.readyOrder(at)!=0;
        return residentReads.chunkNow(at.pack(),key->chunks.readyOrder(ChunkPos.unpack(key)));
    }
    boolean dryFlatAround(ChunkPos at){check();return residentReadWhole&&!closing&&chunks.dryFlatAround(at);}
    private long nativeFlatSlimeReceipts;
    long nativeFlatSlimeReceipts(){check();return nativeFlatSlimeReceipts;}
    boolean acceptFlatSlimeReads(NativeResidentChunkReads.Plan about,NativeResidentChunkReads.Plan replay){
        check();boolean accepted= residentReadWhole&&!closing&&chunks.permitsOrdinaryResidentReads()
                &&residentReads.acceptFlatSlime(about,replay,key->chunks.readyOrder(ChunkPos.unpack(key)));
        if(accepted)nativeFlatSlimeReceipts++;
        return accepted;
    }
    boolean currentNativeItemFullHit(ChunkPos at){
        check();long bx=16L*at.x(),bz=16L*at.z();
        return bx>=-30_000_000L&&bx<30_000_000L&&bz>=-30_000_000L&&bz<30_000_000L
                &&residentReadWhole&&!closing&&chunks.permitsOrdinaryResidentReads()
                &&residentReads.currentFullHit(at.pack(),chunks.readyOrder(at));
    }
    private long nativeItemSingleLookReceipts;
    long nativeItemSingleLookReceipts(){check();return nativeItemSingleLookReceipts;}
    boolean acceptNativeItemSingleLook(int x,int z){
        check();
        long bx=16L*x,bz=16L*z;
        if(bx< -30_000_000L||bx>=30_000_000L||bz< -30_000_000L||bz>=30_000_000L
                ||!residentReadWhole||closing||!chunks.permitsOrdinaryResidentReads())return false;
        boolean accepted=residentReads.acceptSingleFullPeek(new ChunkPos(x,z).pack(),key->chunks.readyOrder(ChunkPos.unpack(key)));
        if(accepted)nativeItemSingleLookReceipts++;
        return accepted;
    }
    boolean acceptNativeItemLook(NativeResidentChunkReads.Plan about){
        check();return residentReadWhole&&!closing&&chunks.permitsOrdinaryResidentReads()
                &&residentReads.acceptFlatSlime(about,null,key->chunks.readyOrder(ChunkPos.unpack(key)));
    }
    boolean allNativeResidentFullAfter(NativeResidentChunkReads.Plan prefix,long[] wanted){
        check();return !closing&&residentReadWhole&&chunks.permitsOrdinaryResidentReads()
                &&residentReads.allFullAfter(prefix,key->chunks.readyOrder(ChunkPos.unpack(key)),wanted);
    }
    boolean nativeResidentNowAfter(NativeResidentChunkReads.Plan prefix,long target){
        check();return !closing&&residentReadWhole&&chunks.permitsOrdinaryResidentReads()
                &&residentReads.canNowAfter(prefix,key->chunks.readyOrder(ChunkPos.unpack(key)),target);
    }
    List<Long> residentReadSlots(){check();return residentReads.readSlots();}
    List<NativeResidentChunkReads.Slot> residentReadStatusSlots(){check();return residentReads.statusSlots();}
    List<NativeResidentChunkReads.HeldSlot> residentReadHeldSlots(){check();return residentReads.heldSlots();}
    List<NativeResidentChunkReads.PendingRead> pendingResidentReadRows(){check();return residentReads.pendingRows();}
    boolean acceptNativeSlimeRain(ChunkPos at,boolean fast,java.util.function.Supplier<NativeResidentChunkReads.Plan> source){
        check();return residentReadWhole&&!closing&&chunks.permitsOrdinaryResidentReads()
                &&residentReads.acceptRain(at.pack(),fast,source,key->chunks.readyOrder(ChunkPos.unpack(key)));
    }
    private void takeResidentReads(){
        if(!residentReadWhole||!chunks.permitsOrdinaryResidentReads()){residentReads.discard();return;}
        residentReads.drainLevels(key->chunks.readyOrder(ChunkPos.unpack(key)),(key,level)->{
            graph.addTicket(key,new calcite.game.ChunkTickets.Ticket(calcite.game.ChunkTickets.Type.UNKNOWN,level));
            dirty=true;
        });
    }
    boolean hasReadTicket(ChunkPos pos,int rank){
        check();return graph.ticketsAt(pos.pack()).stream().anyMatch(t->t.type()==calcite.game.ChunkTickets.Type.UNKNOWN&&t.level()==rank);
    }
    void clearResidentReadSlots(){check();residentReads.clearSlots();}
    private final Map<ChunkPos,calcite.world.SavedStructureIndex> fetchedStarts=new HashMap<>();
    private final Map<ChunkPos,java.util.Set<String>> locatedStarts=new HashMap<>();
    private long locateEpoch,locateCacheVersion;
    private final Set<ChunkPos> startsReadKnown=new HashSet<>();
    private boolean startsReadKnownOverflow;
    private PendingMapReads mapReadPhase;
    private PendingLocateCommand locateCommandPhase;
    private ManagedStartsRead managedStartsRead;
    enum MapReadOutcome { ALREADY_KNOWN, ACCEPTED_STAGE }
    record MapReadReceipt(ChunkPos column,MapReadOutcome outcome){}
    /** One private sequential native starts_read pass. Its only input is a real
     * detached generator selection, never recorded packet bodies or arbitrary coordinates. */
    final class PendingMapReads implements AutoCloseable {
        private final long epoch=locateEpoch,cacheVersion=locateCacheVersion;
        private final long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
        private final java.util.concurrent.Future<Optional<calcite.world.StockKnownLocate.MapReadSelection>> job;
        private calcite.world.StockKnownLocate.MapReadSelection selected;
        private final List<MapReadReceipt> receipts=new ArrayList<>();
        private final PlayerChunkWorkQueue existing=new PlayerChunkWorkQueue(TicketedStockLevel.this);
        private boolean waiting,finished,closed,recordedMapTurn,readPassOpened;
        private ChunkDistanceManager.Demand readDemand;
        private PendingMapReads(java.util.concurrent.Future<Optional<calcite.world.StockKnownLocate.MapReadSelection>> job){this.job=job;}
        private void active(){check();if(closed||finished||mapReadPhase!=this)throw new IllegalStateException("map read phase unavailable");}
        Optional<calcite.world.StockKnownLocate.MapReadSelection> selection(){check();return Optional.ofNullable(selected);}
        List<MapReadReceipt> receipts(){check();return List.copyOf(receipts);}
        /** At most one ordered read is admitted or retired per owner poll. */
        boolean poll()throws IOException{
            active();
            try{
                if(System.nanoTime()-deadline>=0||!chunks.supportsStartsStage()||startsReadKnownOverflow)
                    throw new IOException("map read phase unavailable");
                if(selected==null){
                    if(!job.isDone())return false;
                    if(epoch!=locateEpoch||cacheVersion!=locateCacheVersion)throw new IOException("stale map read selection");
                    selected=job.get().orElseThrow(()->new IOException("unsupported map read selection"));
                    // Saved.Load scans have no known starts and do not install a cache row.
                    keepLocateScanList(selected.scans().stream().filter(s->s.structures().isPresent()).toList());
                }
                if(receipts.size()==selected.reads().size()){finished=true;return true;}
                var at=selected.reads().get(receipts.size());
                if(!waiting){
                    // Source starts_known is tested immediately before each read,
                    // including a start made or learned after the worker snapshot.
                    if(startsKnownForRead(at)){receipts.add(new MapReadReceipt(at,MapReadOutcome.ALREADY_KNOWN));return false;}
                    if(graph.loadingLevel(at.pack())<=ChunkDistanceManager.LIGHT_BORDER)
                        throw new IOException("stronger unresolved loading demand");
                    if(recordedMapTurn&&!chunks.freshRecordedMapRead(at))
                        throw new IOException("recorded map read requires a fresh starts owner");
                    boolean reached=requestStructureStarts(at);
                    readPassOpened=recordedMapTurn&&!reached;
                    readDemand=graph.startsDemand(at.pack()).orElseThrow(()->new IOException("map read has no starts demand"));
                    waiting=true;return false;
                }
                // The admitted real demand must survive until its worker is accepted.
                // A stronger holder that already knows its starts can satisfy the read.
                if(graph.startsDemand(at.pack()).filter(readDemand::equals).isEmpty())
                    throw new IOException("map read ticket withdrawn");
                if(graph.loadingLevel(at.pack())<=ChunkDistanceManager.LIGHT_BORDER){
                    if(recordedMapTurn&&readPassOpened)throw new IOException("recorded map read was promoted during managed pass");
                    if(!startsKnownForRead(at))throw new IOException("unresolved stronger map read");
                    receipts.add(new MapReadReceipt(at,MapReadOutcome.ALREADY_KNOWN));
                }else{
                    if(!pollStructureStarts(at)){
                        if(chunks.startsDeclined(at))throw new IOException("map read stage refused");
                        // Native managedBlock may accept existing admitted chunk futures
                        // while the ordered STARTS read waits for a true flight slot.
                        // The ordinary replay path is not this non-recorded cut.
                        if(recordedMapTurn||chunks.supportsManagedStarts()){
                            if(recordedMapTurn){
                                if(!readPassOpened)throw new IOException("recorded map pass missing");
                                chunks.recordManagedPass(false);
                            }
                            settleBetweenTicks();
                            if(graph.startsDemand(at.pack()).filter(readDemand::equals).isEmpty())
                                throw new IOException("map read ticket withdrawn before managed pass");
                            pollExistingManaged(existing);
                            if(graph.startsDemand(at.pack()).filter(readDemand::equals).isEmpty())
                                throw new IOException("map read ticket withdrawn during managed pass");
                        }
                        return false;
                    }
                    if(structureStarts(at).isEmpty())throw new IOException("map read has no accepted stage");
                    if(recordedMapTurn&&readPassOpened)chunks.recordManagedPass(true);
                    receipts.add(new MapReadReceipt(at,MapReadOutcome.ACCEPTED_STAGE));
                }
                waiting=false;readDemand=null;readPassOpened=false;return false;
            }catch(InterruptedException interrupted){Thread.currentThread().interrupt();close();throw new IOException("map selection interrupted",interrupted);}
            catch(java.util.concurrent.ExecutionException failed){close();throw failed.getCause() instanceof IOException io?io:new IOException("map selection failed",failed.getCause());}
            catch(IOException|RuntimeException failure){close();throw failure;}
        }
        /** Drain actual native ordered reads inside this one private TCP cut.
         * The fixture does not interleave a normal world tick with a starts job. */
        boolean drainLocateAudit()throws IOException{
            active();recordedMapTurn=chunks.useRecordedMapManaged();
            if(recordedMapTurn)chunks.beginRecordedManagedTurn();
            else chunks.beginLocateReadTurn();
            try{
                for(int step=0;step<8192;step++){
                    if(poll())return true;
                    if(waiting){
                        if(recordedMapTurn){
                            try{Thread.sleep(1);}
                            catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IOException("recorded map read interrupted",interrupted);}
                        }else chunks.awaitLocateStage(selected.reads().get(receipts.size()));
                    }
                }
                throw new IOException("private locate read cut budget");
            }finally{
                if(recordedMapTurn)chunks.endRecordedManagedTurn();else chunks.endLocateReadTurn();
                recordedMapTurn=false;
            }
        }
        @Override public void close(){
            check();if(closed)return;
            closed=true;job.cancel(true);if(mapReadPhase==this)mapReadPhase=null;
            // An already admitted UNKNOWN has ordinary ticket expiry. Never remove
            // another request's same-type ticket or accept an abandoned worker.
        }
    }
    Optional<PendingMapReads> submitMapReads(String structure,BlockPos from,ExecutorService worker)throws IOException{
        check();if(mapReadPhase!=null||locateCommandPhase!=null||managedStartsRead!=null||startsReadKnownOverflow)return Optional.empty();
        var task=chunks.detachMapReads(structure,from,locatedStarts);
        if(task.isEmpty())return Optional.empty();
        mapReadPhase=new PendingMapReads(worker.submit(task.orElseThrow()));return Optional.of(mapReadPhase);
    }
    private boolean startsKnownForRead(ChunkPos at)throws IOException{
        return startsReadKnown.contains(at)||chunks.locateStarts(at,locatedStarts.get(at),false).known().isPresent();
    }

    /** Internal command owner only; the ordinary packet dispatcher remains cached-only.
     * The answer and deferred reads consume distinct actual source results. */
    final class PendingLocateCommand implements AutoCloseable{
        private final long epoch=locateEpoch,cacheVersion=locateCacheVersion;
        private final long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
        private final BlockPos from;
        private final ReplayInputTape diagnostic;
        private final java.util.concurrent.CompletableFuture<Optional<calcite.world.StockKnownLocate.NearestSelection>> answer;
        private final java.util.concurrent.Future<Optional<calcite.world.StockKnownLocate.MapReadSelection>> map;
        private calcite.world.StockKnownLocate.NearestSelection selected;
        private long answerEpoch,answerCache,readDeadline;
        private PendingMapReads reads;
        private boolean closed;
        private PendingLocateCommand(BlockPos from,
                java.util.concurrent.CompletableFuture<Optional<calcite.world.StockKnownLocate.NearestSelection>> answer,
                java.util.concurrent.Future<Optional<calcite.world.StockKnownLocate.MapReadSelection>> map,ReplayInputTape diagnostic){
            this.from=from;this.answer=answer;this.map=map;this.diagnostic=diagnostic;
        }
        private void active(){check();if(closed||locateCommandPhase!=this)throw new IllegalStateException("locate command owner unavailable");}
        Optional<StockLocateCommand.Located> pollAnswer()throws IOException{
            active();if(selected!=null)throw new IllegalStateException("locate answer already accepted");
            try{
                if(System.nanoTime()-deadline>=0||!chunks.supportsStartsStage())throw new IOException("locate command unavailable");
                if(epoch!=locateEpoch||cacheVersion!=locateCacheVersion)throw new IOException("stale locate command selection");
                boolean replay=diagnostic!=null&&diagnostic.mode()==ReplayInputTape.Mode.REPLAY;
                Optional<LocateSearchTape.Came> came=Optional.empty();
                if(replay){
                    came=diagnostic.locateCame(LocateSearchTape.Stage.ANSWERED,0,Optional.empty());
                    if(came.isEmpty())return Optional.empty();
                }else if(!answer.isDone())return Optional.empty();
                selected=answer.get(10,java.util.concurrent.TimeUnit.SECONDS)
                        .orElseThrow(()->new IOException("unsupported locate command selection"));
                if(diagnostic!=null){
                    if(!replay)came=diagnostic.locateCame(LocateSearchTape.Stage.ANSWERED,0,Optional.of(selected.answer()));
                    matchCommandArrival(came,selected.answer());
                }
                // Native Saved.Load scans establish no known starts.
                keepLocateScanList(selected.scans().stream().filter(s->s.structures().isPresent()).toList());
                answerEpoch=locateEpoch;answerCache=locateCacheVersion;
                readDeadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
                return Optional.of(new StockLocateCommand.Located(from,selected.answer()));
            }catch(java.util.concurrent.TimeoutException timeout){close();throw new IOException("actual locate answer not ready",timeout);}
            catch(InterruptedException interrupted){Thread.currentThread().interrupt();close();throw new IOException("locate command interrupted",interrupted);}
            catch(java.util.concurrent.ExecutionException failed){close();throw failed.getCause() instanceof IOException io?io:new IOException("locate command failed",failed.getCause());}
            catch(IOException|RuntimeException failure){close();throw failure;}
        }
        boolean pollReads()throws IOException{
            active();if(selected==null)throw new IllegalStateException("locate answer not yet accepted");
            try{
                if(reads==null){
                    if(answerEpoch!=locateEpoch||answerCache!=locateCacheVersion||mapReadPhase!=null||
                            System.nanoTime()-readDeadline>=0||!chunks.supportsStartsStage())
                        throw new IOException("stale or unavailable locate reads before owner cut");
                    boolean replay=diagnostic!=null&&diagnostic.mode()==ReplayInputTape.Mode.REPLAY;
                    Optional<LocateSearchTape.Came> came=Optional.empty();
                    if(replay){
                        came=diagnostic.locateCame(LocateSearchTape.Stage.READS,0,Optional.empty());
                        if(came.isEmpty())return false;
                    }else if(!map.isDone())return false;
                    // The actual second worker arrival is validated, never replaced
                    // by an answer or read list from the recording.
                    if(diagnostic!=null){
                        var result=map.get(10,java.util.concurrent.TimeUnit.SECONDS)
                                .orElseThrow(()->new IOException("unsupported map read selection"));
                        var found=mapArrival(result);
                        if(!replay)came=diagnostic.locateCame(LocateSearchTape.Stage.READS,0,Optional.of(found));
                        matchCommandArrival(came,found);
                    }
                    reads=new PendingMapReads(map);
                    mapReadPhase=reads;
                }
                return diagnostic!=null&&diagnostic.stockLocateAudit()?reads.drainLocateAudit():reads.poll();
            }catch(java.util.concurrent.TimeoutException timeout){close();throw new IOException("actual map reads not ready",timeout);}
            catch(InterruptedException interrupted){Thread.currentThread().interrupt();close();throw new IOException("map reads interrupted",interrupted);}
            catch(java.util.concurrent.ExecutionException failed){close();throw failed.getCause() instanceof IOException io?io:new IOException("map reads failed",failed.getCause());}
            catch(IOException|RuntimeException failure){close();throw failure;}
        }
        List<MapReadReceipt> receipts(){check();return reads==null?List.of():reads.receipts();}
        @Override public void close(){
            check();if(closed)return;
            closed=true;map.cancel(true);answer.cancel(true);if(reads!=null)reads.close();
            if(locateCommandPhase==this)locateCommandPhase=null;
        }
    }
    Optional<PendingLocateCommand> submitLocateCommand(String command,int permission,PreparedCohortService.Player source,
                                                        ExecutorService worker)throws IOException{
        return submitLocateCommand(command,permission,source,worker,null,-1);
    }
    /** Private forced-late tag80 owner, one command at index zero. The normal stock
     * view tape and general replay driver still cannot admit generated locate jobs. */
    Optional<PendingLocateCommand> submitLocateCommand(String command,int permission,PreparedCohortService.Player source,
            ExecutorService worker,ReplayInputTape diagnostic,int dimension)throws IOException{
        check();if(diagnostic!=null&&(dimension<0||diagnostic.mode()==ReplayInputTape.Mode.LIVE||diagnostic.stockViewAudit()&&!diagnostic.stockLocateAudit()))
            return Optional.empty();
        if(mapReadPhase!=null||locateCommandPhase!=null||managedStartsRead!=null||startsReadKnownOverflow||
                !source.dimension().equals("minecraft:the_nether"))return Optional.empty();
        var requested=StockLocateCommand.requested(command,permission,knownLocateNames());
        if(requested.isEmpty())return Optional.empty();
        var p=source.motion().position();
        if(!Double.isFinite(p.x())||!Double.isFinite(p.y())||!Double.isFinite(p.z())||
                Math.abs(p.x())>=29_999_984||Math.abs(p.z())>=29_999_984||
                p.y()<Integer.MIN_VALUE||p.y()>Integer.MAX_VALUE)return Optional.empty();
        var from=new BlockPos((int)Math.floor(p.x()),(int)Math.floor(p.y()),(int)Math.floor(p.z()));
        var task=chunks.detachLocateCommand(requested.orElseThrow(),from,locatedStarts);
        if(task.isEmpty())return Optional.empty();
        var actual=task.orElseThrow();
        locateCommandPhase=new PendingLocateCommand(from,actual.answer(),worker.submit(actual.reads()),diagnostic);
        try{
            if(diagnostic!=null&&diagnostic.locateCame(LocateSearchTape.Stage.ASKED,dimension,
                    Optional.of(LocateSearchTape.Late.INSTANCE)).orElse(null)!=LocateSearchTape.Late.INSTANCE)
                throw new calcite.wire.ProtocolException("private locate requires recorded late ask");
            return Optional.of(locateCommandPhase);
        }catch(IOException|RuntimeException failure){locateCommandPhase.close();throw failure;}
    }

    private static LocateSearchTape.Found mapArrival(calcite.world.StockKnownLocate.MapReadSelection result){
        return new LocateSearchTape.Found(Optional.empty(),Optional.empty(),"",-1,false,false,
                java.util.OptionalLong.empty(),List.of(),List.of(),0,List.of(),result.reads(),result.scans());
    }
    private static void matchCommandArrival(Optional<LocateSearchTape.Came> arrival,LocateSearchTape.Found actual)throws IOException{
        if(!(arrival.orElse(null) instanceof LocateSearchTape.Found recorded))
            throw new calcite.wire.ProtocolException("missing actual locate command arrival");
        var same=new LocateSearchTape.Found(recorded.at(),recorded.chunk(),recorded.structure(),recorded.biome(),
                recorded.invalid(),recorded.placed(),recorded.stoppedAt(),recorded.missing(),recorded.problems(),
                actual.nanos(),recorded.logged(),recorded.reads(),recorded.scans());
        if(!same.equals(actual))throw new calcite.wire.ProtocolException("recorded locate command differs from actual worker");
    }

    /** Single-use owner admission for a detached physical saved-start scan. */
    final class PendingLocateScan implements AutoCloseable {
        private final long epoch=locateEpoch,cacheVersion=locateCacheVersion;
        private final java.util.concurrent.Future<Optional<calcite.world.StockKnownLocate.Proof>> result;
        private boolean consumed;
        private PendingLocateScan(java.util.concurrent.Future<Optional<calcite.world.StockKnownLocate.Proof>> result){this.result=result;}
        boolean ready(){
            check();if(consumed)throw new IllegalStateException("consumed locate scan");return result.isDone();
        }
        Optional<PendingLocate> take()throws IOException{
            check();if(consumed||!result.isDone())throw new IllegalStateException("locate scan not ready or consumed");
            consumed=true;
            if(epoch!=locateEpoch||cacheVersion!=locateCacheVersion)return Optional.empty();
            try{return result.get().map(PendingLocate::new);}
            catch(java.util.concurrent.CancellationException cancelled){return Optional.empty();}
            catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IOException("locate scan interrupted",interrupted);}
            catch(java.util.concurrent.ExecutionException failed){
                throw failed.getCause() instanceof IOException io?io:new IOException("locate scan failed",failed.getCause());
            }
        }
        @Override public void close(){
            if(Thread.currentThread()!=owner)throw new IllegalStateException("foreign locate scan close");
            if(!consumed){consumed=true;result.cancel(true);}
        }
    }
    Optional<PendingLocateScan> submitLocateScan(String structure,BlockPos from,ExecutorService worker)throws IOException{
        check();
        var task=chunks.detachLocateScan(structure,from,locatedStarts);
        return task.isEmpty()?Optional.empty():Optional.of(new PendingLocateScan(worker.submit(task.orElseThrow())));
    }
    /** A proof from this level's actual read owner, never a worker's mutable world reference. */
    final class PendingLocate {
        private final calcite.world.StockKnownLocate.Proof proof;
        private final long epoch;
        // 0 prepared, 1 awaiting answer, 2 awaiting reads, 3 consumed/abandoned.
        private int stage;
        private PendingLocate(calcite.world.StockKnownLocate.Proof proof){
            this.proof=proof;epoch=locateEpoch;
        }
        void current(int wanted){
            check();
            // An already displayed zero-read/zero-scan second reply has nothing
            // left to apply to a later holder generation.
            boolean emptyReads=wanted==2&&proof.reads().scans().isEmpty()&&proof.reads().reads().isEmpty();
            if(stage!=wanted||(epoch!=locateEpoch&&!emptyReads))
                throw new IllegalStateException("stale or consumed locate receipt");
        }
        LocateSearchTape.Found answer(){current(1);return proof.answer();}
        LocateSearchTape.Found reads(){current(2);return proof.reads();}
        void admit(){current(0);stage=1;}
        void acceptedAnswer(){current(1);keepLocateScans(proof.answer());stage=2;}
        void acceptedReads(){current(2);keepLocateScans(proof.reads());stage=3;}
        void abandon(){if(Thread.currentThread()!=owner)throw new IllegalStateException("foreign locate owner");stage=3;}
    }
    Optional<PendingLocate> prepareLocate(String structure,BlockPos from)throws IOException{
        check();return knownLocate(structure,from).map(PendingLocate::new);
    }
    Optional<PendingLocate> prepareLocateCached(String structure,BlockPos from)throws IOException{
        check();
        return chunks.knownLocate(structure,from,at->chunks.locateStarts(at,locatedStarts.get(at),false))
                .filter(p->p.answer().scans().isEmpty()&&p.reads().scans().isEmpty()&&p.reads().reads().isEmpty())
                .map(PendingLocate::new);
    }
    java.util.Set<String> knownLocateNames()throws IOException{check();return chunks.knownLocateNames();}
    private void keepLocateScans(LocateSearchTape.Found body){
        if(!body.reads().isEmpty())throw new IllegalStateException("locate receipt requires generated reads");
        keepLocateScanList(body.scans());
    }
    private void keepLocateScanList(List<LocateSearchTape.Scan> scans){
        var accepted=new LinkedHashMap<ChunkPos,java.util.Set<String>>();
        for(var scan:scans){
            if(!scan.stored()||scan.failed()||scan.unavailable()
                    ||!(scan.structures().orElse(null) instanceof calcite.wire.NbtCodec.CompoundTag structures))
                throw new IllegalStateException("locate receipt has unknown starts");
            var names=calcite.world.SavedStructureIndex.rawStartNames(structures)
                    .orElseThrow(()->new IllegalStateException("locate receipt has no saved start keys"));
            accepted.put(scan.column(),names);
        }
        // A detached scan's read cut must not be admitted after another search
        // established any previously unknown cache entry.
        boolean changed=accepted.entrySet().stream().anyMatch(e->!e.getValue().equals(locatedStarts.get(e.getKey())));
        locatedStarts.putAll(accepted);
        if(changed)locateCacheVersion=Math.incrementExact(locateCacheVersion);
    }
    private java.util.function.Consumer<calcite.world.LiveChunkEditor.Edit> lightPublished=ignored->{};
    private boolean lightBound;
    private record Player(ChunkPos position,boolean holds,Vec3 location) {}
    private final Map<Integer,Player> players=new HashMap<>();
    private final int viewDistance,simulationDistance;
    private int privateManagedWalker=-1;
    private final LongSupplier gameTime;
    long itemSourceGameTime(){check();return gameTime.getAsLong();}
    private StockPlayerWaves playerWaves;
    private java.util.function.Predicate<ChunkPos> residentRetirementPending=at->false;
    private boolean rankedRetirementBound;
    boolean rankedFullWaves(){check();return playerWaves!=null;}
    void bindRankedRetirementGate(java.util.function.Predicate<ChunkPos> pending){
        check();if(playerWaves==null||rankedRetirementBound)throw new IllegalStateException("ranked FULL retirement owner unavailable");
        residentRetirementPending=Objects.requireNonNull(pending);rankedRetirementBound=true;
    }
    private final Map<Long,ChunkDistanceManager.Demand> blockBodies=new LinkedHashMap<>();
    private final Map<Long,Long> fullAt=new HashMap<>(),waitingSince=new HashMap<>();
    private record Listing(long complete,long order) implements Comparable<Listing> {
        public int compareTo(Listing other){int byComplete=Long.compare(complete,other.complete);
            return byComplete!=0?byComplete:Long.compare(order,other.order);}
    }
    private final Map<Long,Listing> awaitingEntityList=new LinkedHashMap<>();
    private final Map<Long,Long> entityList=new LinkedHashMap<>();
    private final java.util.concurrent.CopyOnWriteArrayList<java.util.function.Consumer<ChunkPos>> fullExit =
            new java.util.concurrent.CopyOnWriteArrayList<>();
    private long bodyClock;
    private java.util.function.LongConsumer scheduledWake;
    private void scheduledReady(long chunk) {
        if(scheduledWake!=null)scheduledWake.accept(chunk);
    }
    void bindScheduledWake(java.util.function.LongConsumer wake) {
        check();
        if(scheduledWake!=null)throw new IllegalStateException("scheduled level owner already bound");
        scheduledWake=Objects.requireNonNull(wake);
    }
    void unbindScheduledWake(java.util.function.LongConsumer wake) {
        if(Thread.currentThread()!=owner||scheduledWake!=wake)
            throw new IllegalStateException("foreign scheduled level owner");
        scheduledWake=null;
    }
    long scheduledGeneration(){check();return graph.simulationGeneration();}
    private boolean closed,closing,dirty,blockBodiesDirty;
    private java.util.function.IntConsumer playerLeft;
    private int nextHold=-1;
    /** An independent temporary player-distance ticket, released after a respawn handoff. */
    final class SpawnHold implements AutoCloseable {
        private final ChunkPos at;
        private final int id;
        private boolean released;
        SpawnHold(ChunkPos at,int id){this.at=at;this.id=id;}
        public void close(){check();if(released)return;graph.removePlayer(at.pack(),id);dirty=true;released=true;}
    }
    SpawnHold holdSpawn(ChunkPos at){
        check();int id=nextHold;nextHold=Math.decrementExact(nextHold);
        graph.addPlayer(at.pack(),id);dirty=true;return new SpawnHold(at,id);
    }
    java.util.OptionalInt spawnSurface(int x,int z)throws IOException {
        check();var loaded=chunks.editable(new ChunkPos(x>>4,z>>4));
        if(loaded.isEmpty())return java.util.OptionalInt.empty();
        var world=loaded.orElseThrow().world();
        return java.util.OptionalInt.of(world.height(calcite.world.WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES,x&15,z&15));
    }

    public TicketedStockLevel(int view,int simulation,TicketedStockChunks.Storage storage,
            TicketedStockChunks.Generate generation,ExecutorService workers,boolean sky,
            SavedChunkTicks ticks,LongSupplier gameTime){
        this(view,simulation,storage,generation,workers,sky,ticks,gameTime,new SavedChunkFeed.Dimension(-64,24,sky));
    }
    TicketedStockLevel(int view,int simulation,TicketedStockChunks.Storage storage,
            TicketedStockChunks.Generate generation,ExecutorService workers,boolean sky,
            SavedChunkTicks ticks,LongSupplier gameTime,SavedChunkFeed.Dimension bounds){
        if(view<1||view>8||simulation<1||simulation>8)throw new IllegalArgumentException("unsupported ticket range");
        viewDistance=view;simulationDistance=simulation;
        this.gameTime=Objects.requireNonNull(gameTime);
        graph.viewDistance(view);graph.simulationDistance(simulation);
        chunks=new TicketedStockChunks(graph,storage,generation,workers,sky,ticks,gameTime,bounds,this::becameFull,
                edit->lightPublished.accept(edit));
        chunks.bindPregenRoster(players::isEmpty);
        chunks.onStartsChanged(at->{
            locateEpoch++;locatedStarts.remove(at);
            if(chunks.startsStage(at).isPresent()){
                if(startsReadKnown.size()>=131072&&!startsReadKnown.contains(at))startsReadKnownOverflow=true;
                else startsReadKnown.add(at);
            }
        });
    }

    void bindStockReadyAudit(ReplayInputTape tape,String dimension){
        check();chunks.bindStockReadyAudit(tape,dimension);
    }

    void bindStockCompletionAudit(){check();chunks.bindStockCompletionAudit();}

    void bindGenerationFarm(StockSpawnSettings settings,LiveItemEntities owner){check();chunks.bindGenerationFarm(settings,owner);}
    void bindPregenRoster(java.util.function.BooleanSupplier empty){check();chunks.bindPregenRoster(empty);}
    boolean hasRegisteredPlayers(){check();return !players.isEmpty();}
    boolean matchesMixedRoster(List<SavedWorldStart.MixedRosterMember> expected,Set<Integer> matched){
        check();if(players.size()!=expected.size())return false;
        for(var member:expected){
            var actual=players.get(member.entity());
            if(actual==null||actual.holds()!=member.holds()||!actual.location().equals(member.position())||
                    !actual.position().equals(new ChunkPos(Math.floorDiv((int)Math.floor(member.position().x()),16),
                            Math.floorDiv((int)Math.floor(member.position().z()),16)))||!matched.add(member.entity()))return false;
        }
        return true;
    }

    // A pending relative teleport can put the body and its ticket in
    // different columns. No exact weather load is asserted across that cut.
    Optional<Map<ChunkPos,Long>> weatherPlayerCounts(){
        check();var counts=new HashMap<ChunkPos,Long>();
        for(var p:players.values()){
            var at=ChunkPos.containing(p.location().x(),p.location().z());
            if(!at.equals(p.position()))return Optional.empty();
            counts.merge(at,1L,Long::sum);
        }
        return Optional.of(Map.copyOf(counts));
    }

    /** Capture the ticket owner's current player and non-player simulation anchors. */
    RegionScheduler.Placement regionPlacement(int dimension) {
        check();
        var placed=new java.util.ArrayList<RegionLayout.Player>();
        players.forEach((id,player)->placed.add(new RegionLayout.Player(id,dimension,
                player.position().x(),player.position().z(),simulationDistance,id)));
        return new RegionScheduler.Placement(placed,graph.regionAnchors(dimension));
    }

    void onLightPublished(java.util.function.Consumer<calcite.world.LiveChunkEditor.Edit> sink) {
        check();
        if(lightBound)throw new IllegalStateException("light publication already bound");
        lightPublished=Objects.requireNonNull(sink);lightBound=true;
    }

    calcite.world.LiveChunkLighting lighting(){check();return chunks.lighting();}

    /** Mutable, ticket-owned column. Call only on the world owner thread. */
    public Optional<SavedChunkFeed.LoadedChunk> editable(ChunkPos at)throws IOException{check();return chunks.editable(at);}
    boolean deferStockHiveTurn(BlockPos pos,calcite.wire.NbtCodec.CompoundTag expected)throws IOException{
        check();return players.isEmpty()&&chunks.deferStockHiveTurn(pos,expected);
    }
    boolean canStockGatewayTurn(BlockPos pos,calcite.wire.NbtCodec.CompoundTag expected)throws IOException{
        check();return players.isEmpty()&&chunks.canStockGatewayTurn(pos,expected);
    }
    boolean deferStockGatewayTurn(BlockPos pos,calcite.wire.NbtCodec.CompoundTag expected)throws IOException{
        check();return players.isEmpty()&&chunks.deferStockGatewayTurn(pos,expected);
    }
    public void save(ChunkPos at,FreshStockLighting.Full updated)throws IOException{
        check();try{chunks.save(at,updated);}finally{locateEpoch++;locatedStarts.remove(at);}
    }
    /** A queue snapshot's delays and LastUpdate must share its captured save time. */
    void saveAt(ChunkPos at,FreshStockLighting.Full updated,long saveTime)throws IOException{
        check();try{chunks.save(at,updated,saveTime);}finally{locateEpoch++;locatedStarts.remove(at);}
    }
    boolean stockPendingChestSequenceReady()throws IOException{check();return chunks.stockPendingChestSequenceReady();}
    boolean saveStockPendingChestSequence(ChunkPos at,FreshStockLighting.Full updated,long time,
            StockPendingChestSequenceCut cut)throws IOException{
        check();try{return chunks.saveStockPendingChestSequence(at,updated,time,cut);}
        finally{locateEpoch++;locatedStarts.remove(at);}
    }
    boolean stockPendingChestColumnsReady(boolean sequence)throws IOException{check();return chunks.stockPendingChestColumnsReady(sequence);}
    boolean saveStockPendingChestColumns(Map<ChunkPos,FreshStockLighting.Full> updated,long time,
            StockPendingChestSequenceCut cut)throws IOException{
        check();try{return chunks.saveStockPendingChestColumns(updated,time,cut);}
        finally{locateEpoch++;for(var at:updated.keySet())locatedStarts.remove(at);}
    }
    public OptionalInt block(BlockPos at){
        check();Objects.requireNonNull(at);
        var pos=new ChunkPos(at.x()>>4,at.z()>>4);
        try{
            var loaded=chunks.editable(pos);
            if(loaded.isEmpty())return OptionalInt.empty();
            var world=loaded.orElseThrow().world();
            if(at.y()<world.minY()||at.y()>=world.maxYExclusive())return OptionalInt.empty();
            return OptionalInt.of(world.block(at.x()&15,at.y(),at.z()&15));
        }catch(IOException invalid){throw new IllegalStateException("could not decode held stock chunk",invalid);}
    }
    @FunctionalInterface interface SpawnOriginConductor{boolean test(BlockPos at,int state);}
    record SpawnOriginPick(BlockPos position){}
    private long spawnOriginProbes,flatSpawnOriginProbes;
    long spawnOriginProbes(){check();return spawnOriginProbes;}
    long flatSpawnOriginProbes(){check();return flatSpawnOriginProbes;}
    /** One source-owned initial-category surface/conductor probe. An empty
     * outer result consumes no Y draw and leaves the original caller alone.
     * An owned closed/bottom result has consumed the same bounded Y draw.
     * Only proven RNG implementations cannot call back into the live world. */
    Optional<SpawnOriginPick> heldSpawnOrigin(int x,int z,int minY,int maxY,java.util.random.RandomGenerator random,
            SpawnOriginConductor conducts){
        check();
        if(closing||!residentReadWhole||privateManagedWalker!=-1||!privateManagedForced.isEmpty()||
                !(random instanceof calcite.world.WorldgenRandom.Legacy||random instanceof StockLevelRandom||
                        random.getClass()==java.util.concurrent.ThreadLocalRandom.class||random.getClass()==java.util.Random.class))
            return Optional.empty();
        var at=new ChunkPos(x>>4,z>>4);
        try{
            var cut=chunks.spawnOriginBody(at);
            if(cut.isEmpty())return Optional.empty();
            var body=cut.orElseThrow();var world=body.world();
            if(world.minY()!=minY||world.maxYExclusive()!=maxY)return Optional.empty();
            long version=world.blockVersion();var flat=body.flat();
            int surface=flat==null?world.height(calcite.world.WorldChunk.Heightmap.WORLD_SURFACE,x&15,z&15):flat.surface();
            spawnOriginProbes++;if(flat!=null)flatSpawnOriginProbes++;
            if(surface<minY)return Optional.of(new SpawnOriginPick(null));
            int y=minY+random.nextInt(surface-minY+1);
            if(y<=minY||y>=maxY)return Optional.of(new SpawnOriginPick(null));
            var pos=new BlockPos(x,y,z);
            if(chunks.readyOrder(at)!=body.publication()||world.blockVersion()!=version)
                return Optional.of(new SpawnOriginPick(spawnOriginOpen(pos,state->conducts.test(pos,state))?pos:null));
            boolean open;
            if(flat!=null){
                int state=flat.state(y);open=state==0||!conducts.test(pos,state);
            }else{
                int hint=world.knownConductor(x&15,y,z&15);
                open=hint>=0?hint==0:!conducts.test(pos,world.block(x&15,y,z&15));
            }
            return Optional.of(new SpawnOriginPick(open?pos:null));
        }catch(IOException failure){throw new IllegalStateException("could not read height",failure);}
    }

    private long precipitationResolved,precipitationFlatResolved,precipitationClearWarm;
    long precipitationResolved(){check();return precipitationResolved;}
    long precipitationFlatResolved(){check();return precipitationFlatResolved;}
    long precipitationClearWarm(){check();return precipitationClearWarm;}
    private boolean ordinaryPrecipitationReads(){
        return !closing&&residentReadWhole&&privateManagedWalker==-1&&privateManagedForced.isEmpty()&&chunks.permitsOrdinaryResidentReads();
    }
    Optional<TicketedStockChunks.PrecipitationBody> precipitationBody(int x,int z)throws IOException{
        check();return ordinaryPrecipitationReads()?chunks.precipitationBody(x,z):Optional.empty();
    }
    boolean currentPrecipitationBody(TicketedStockChunks.PrecipitationBody body){
        check();return ordinaryPrecipitationReads()&&chunks.readyOrder(body.column())==body.publication();
    }
    void resolvedPrecipitation(TicketedStockChunks.PrecipitationBody body){
        check();precipitationResolved++;if(body.flat())precipitationFlatResolved++;
    }
    void clearWarmPrecipitation(){check();precipitationClearWarm++;}

    boolean spawnOriginOpen(BlockPos at,java.util.function.IntPredicate conducts) {
        check();
        try{
            var loaded=chunks.editable(new ChunkPos(at.x()>>4,at.z()>>4));
            if(loaded.isEmpty())return false;
            var world=loaded.orElseThrow().world();
            if(at.y()<world.minY()||at.y()>=world.maxYExclusive())return false;
            int x=at.x()&15,z=at.z()&15;
            int hint=world.knownConductor(x,at.y(),z);
            return hint>=0?hint==0:!conducts.test(world.block(x,at.y(),z));
        }catch(IOException invalid){throw new IllegalStateException("could not decode held stock chunk",invalid);}
    }
    boolean loadedColumn(int x,int z) {
        check();
        try { return chunks.editable(new ChunkPos(x,z)).isPresent(); }
        catch(IOException failure) { throw new IllegalStateException("could not read fluid column",failure); }
    }
    boolean fluidSections(int x,int z,int minY,int maxY) {
        check();
        try {
            var loaded=chunks.editable(new ChunkPos(x,z));
            if(loaded.isEmpty())return false;
            var column=loaded.orElseThrow().world();
            int first=Math.max(0,(minY-column.minY())>>4);
            int last=Math.min(column.sectionCount()-1,(maxY-column.minY())>>4);
            for(int i=first;i<=last;i++)if(column.counts(i).fluid()>0)return true;
            return false;
        } catch(IOException failure) { throw new IllegalStateException("could not read fluid sections",failure); }
    }
    /** CAL-3051: is_loaded precedes either status read; an absent or out-of-height
     * column never gets a read ticket. A split view cannot modify the whole cache. */
    private Optional<SavedChunkFeed.LoadedChunk> locationColumn(BlockPos at,boolean structure)throws IOException{
        check();
        if(closing||at.x() < -30_000_000||at.x()>=30_000_000||at.z() < -30_000_000||at.z()>=30_000_000)return Optional.empty();
        var pos=new ChunkPos(at.x()>>4,at.z()>>4);
        var column=chunks.editable(pos);
        if(column.isEmpty())return column;
        var world=column.get().world();
        if(at.y()<world.minY()||at.y()>=world.maxYExclusive())return Optional.empty();
        if(residentReadWhole&&chunks.permitsOrdinaryResidentReads())
            residentReads.location(pos.pack(),structure,k->chunks.readyOrder(ChunkPos.unpack(k)));
        return column;
    }
    Optional<String> locationBiome(BlockPos at){
        try{return locationColumn(at,false).map(c->biomeName(c.world(),at));}
        catch(IOException invalid){throw new IllegalStateException("could not read location biome",invalid);}
    }
    List<String> locationReferences(BlockPos at){
        try{
            var column=locationColumn(at,true);
            return column.isEmpty()?List.of():chunks.structureIndex(column.get().originalDocument()).referenceNames();
        }catch(IOException invalid){throw new IllegalStateException("could not read location references",invalid);}
    }

    List<String> structureReferences(BlockPos at) {
        check();
        try {
            var column=chunks.editable(new ChunkPos(at.x()>>4,at.z()>>4));
            return column.isEmpty()?List.of():chunks.structureIndex(column.get().originalDocument()).referenceNames();
        } catch(IOException invalid){throw new IllegalStateException("could not read structure references",invalid);}
    }

    /** Positive locate proof at the real level owner; no public command until the two-phase receipt is bound. */
    public Optional<calcite.world.StockKnownLocate.Proof> knownLocate(String structure,BlockPos at)throws IOException{
        check();return chunks.knownLocate(structure,at,this::locateStarts);
    }

    /** Observe a native search candidate on this owner, without taking a ticket, generating, or saving. */
    public StockLocateStarts locateStarts(ChunkPos at)throws IOException{
        check();
        return chunks.locateStarts(Objects.requireNonNull(at),locatedStarts.get(at));
    }

    /** Resolve a structure through the references in the queried column. */
    boolean structureContains(BlockPos at,String name,boolean piece,int padding) {
        return structureContains(at,name,piece,padding,false);
    }
    boolean spawnStructureContains(BlockPos at,String name,boolean piece,int padding){
        return structureContains(at,name,piece,padding,true);
    }
    private boolean structureContains(BlockPos at,String name,boolean piece,int padding,boolean spawnRead) {
        check();
        try {
            var column=chunks.editable(new ChunkPos(at.x()>>4,at.z()>>4));
            if(column.isEmpty())return false;
            var index=chunks.structureIndex(column.orElseThrow().originalDocument());
            var references=index.references(name);
            if(spawnRead&&!references.isEmpty()&&!closing&&residentReadWhole&&chunks.permitsOrdinaryResidentReads()){
                // Native read_starts_of/structure_mobs_for reads every reference
                // in its LongOpenHashSet order, even after a successful geometry match.
                // This lane cannot issue UNKNOWN for an unheld saved start.
                var world=column.orElseThrow().world();
                if(at.y()>=world.minY()&&at.y()<world.maxYExclusive()&&
                        at.x()>=-30_000_000&&at.x()<30_000_000&&at.z()>=-30_000_000&&at.z()<30_000_000&&
                        residentReads.starts(references,k->chunks.readyStartsReadOrder(ChunkPos.unpack(k)))){
                    boolean matched=false;
                    for(long key:references){
                        var heldStart=chunks.readyStartsReadIndex(ChunkPos.unpack(key));
                        if(!matched)matched=heldStart.contains(name,at.x(),at.y(),at.z(),piece,padding);
                    }
                    return matched;
                }
            }
            for(long key:references) {
                var startPos=ChunkPos.unpack(key);
                var held=chunks.editable(startPos);
                var starts=held.isPresent()?chunks.structureIndex(held.orElseThrow().originalDocument()):fetchedStarts.get(startPos);
                if(starts==null){
                    starts=chunks.savedStarts(startPos).orElse(null);
                    if(starts!=null){
                        if(fetchedStarts.size()>=256)fetchedStarts.clear();
                        fetchedStarts.put(startPos,starts);
                    }
                }
                if(starts!=null&&starts.contains(name,at.x(),at.y(),at.z(),piece,padding))return true;
            }
            return false;
        } catch(IOException invalid){throw new IllegalStateException("could not read structure references",invalid);}
    }

    Optional<String> biome(BlockPos at){
        check();
        try{
            var chunk=chunks.editable(new ChunkPos(at.x()>>4,at.z()>>4));
            if(chunk.isEmpty())return Optional.empty();
            var world=chunk.orElseThrow().world();
            if(at.y()<world.minY()||at.y()>=world.maxYExclusive())return Optional.empty();
            return Optional.of(biomeName(world,at));
        }catch(IOException invalid){throw new IllegalStateException("could not read biome",invalid);}
    }
    private static String biomeName(calcite.world.WorldChunk world,BlockPos at){
        int id=world.biome(at.x()&15,at.y(),at.z()&15);
        return ((calcite.wire.NbtCodec.StringTag)calcite.world.VanillaWorldRegistries.v26_4_1().biomes().encode(id)).value();
    }
    OptionalInt surface(int x,int z){
        check();
        try{
            var chunk=chunks.editable(new ChunkPos(x>>4,z>>4));
            if(chunk.isEmpty())return OptionalInt.empty();
            return OptionalInt.of(chunk.orElseThrow().world().height(calcite.world.WorldChunk.Heightmap.WORLD_SURFACE,x&15,z&15));
        }catch(IOException invalid){throw new IllegalStateException("could not read height",invalid);}
    }

    /** Read one dry, non-ceiling map pixel from this level's already
     * published stock FULL holder. A drawing owner must still prove
     * the map's matching non-ceiling dimension. No raw chunk handle,
     * new access path or terrain load is exposed to a connection. */
    Optional<calcite.world.WorldChunk.DryMapPixel> stockDryMapPixel(int worldX,int worldZ,int scale){
        check();return chunks.stockDryMapPixel(worldX,worldZ,scale);
    }

    private calcite.world.StockFluidFacts mapFluidFacts;
    /** Reuse the existing bound exact live fluid facts, not an
     * inferred waterlogged shape or a detached alternate data pack. */
    void bindMapFluidFacts(calcite.world.StockFluidFacts facts){
        check();if(facts==null)return;
        if(mapFluidFacts!=null&&mapFluidFacts!=facts)throw new IllegalStateException("map fluid facts already bound");
        mapFluidFacts=facts;
    }
    Optional<calcite.world.WorldChunk.DryMapPixel> stockMapPixel(int worldX,int worldZ,int scale){
        check();return chunks.stockMapPixel(worldX,worldZ,scale,mapFluidFacts);
    }

    StockDryMapRaster.BannerMatch stockMapBanner(StockDryMapRaster.Banner banner){
        check();return chunks.stockMapBanner(banner);
    }

    StockDryMapRaster.Banner stockMapBannerAt(BlockPos at,int expectedState){
        check();return chunks.stockMapBannerAt(at,expectedState);
    }

    /** Owner-local ceiling map sample. The drawing owner must prove
     * that this is the map's matching actual stock ceiling realm. */
    Optional<calcite.world.WorldChunk.DryMapPixel> stockCeilingMapPixel(int worldX,int worldZ,int scale){
        check();return chunks.stockCeilingMapPixel(worldX,worldZ,scale);
    }

    /** Whether the motion-blocking heightmap leaves this position open to the sky. */
    boolean skyExposed(BlockPos pos) {
        check();
        try {
            var chunk=chunks.editable(new ChunkPos(pos.x()>>4,pos.z()>>4));
            return chunk.isPresent() && pos.y() >= chunk.orElseThrow().world().height(
                    calcite.world.WorldChunk.Heightmap.MOTION_BLOCKING,pos.x()&15,pos.z()&15);
        } catch(IOException invalid) { throw new IllegalStateException("could not read sky height",invalid); }
    }
    int light(BlockPos pos,boolean sky){
        check();
        return chunks.lighting().lightValue(sky,new calcite.world.BlockPos(pos.x(),pos.y(),pos.z()));
    }

    public SavedChunkViewSource view(){check();return SavedChunkViewSource.ticketed(chunks);}
    boolean owns(SavedChunkViewSource view){check();return view.uses(chunks);}
    java.util.List<ChunkPos> fullDemand(){
        check();return graph.activeChunks().stream().filter(k->graph.fullDemand(k).isPresent()).map(ChunkPos::unpack).toList();
    }
    /** A physical FULL publication and current uninterrupted demand, not
     * an entity-ticking listing or permission to acquire another holder. */
    record FullEntityReceipt(ChunkPos position,ChunkDistanceManager.Demand demand,long publication){}
    FullEntityReceipt fullEntityReceipt(ChunkPos at){
        check();if(residentRetirementPending.test(at))return null;
        long stamp=chunks.readyOrder(at);if(stamp==0)return null;
        var demand=graph.fullDemand(at.pack()).orElse(null);
        if(demand==null)return null;
        if(playerWaves!=null){stamp=playerWaves.published(at,demand,stamp);if(stamp==0)return null;}
        return new FullEntityReceipt(at,demand,stamp);
    }
    /** The ranked entity-accessible cut is separate from physically complete FULL futures. */
    boolean entityAccessibleFull(ChunkPos at){return playerWaves==null?fullResident(at):fullEntityReceipt(at)!=null;}
    private List<StockPlayerWaves.Candidate> waveCandidates(){
        var result=new ArrayList<StockPlayerWaves.Candidate>();
        for(var at:fullDemand()){
            long key=at.pack();
            var d=graph.fullDemand(key).orElseThrow();
            int holderLevel=graph.loadingLevel(key);
            boolean confirmed=holderLevel<=ChunkDistanceManager.ENTITY_LEVEL?entityList.containsKey(key):
                    holderLevel>ChunkDistanceManager.BLOCK_LEVEL||hasBlockBody(key);
            result.add(new StockPlayerWaves.Candidate(at,d,holderLevel,graph.queuedPlayerLevel(key),chunks.readyOrder(at),confirmed,chunks.returningFull(at)));
        }
        return result;
    }
    private void publishWaveFull(){
        if(playerWaves!=null)playerWaves.publish(waveCandidates(),gameTime.getAsLong());
    }
    // A package-private diagnostic of the actual assigned rank for physical owner tests.
    int playerWaveVisibility(ChunkPos at){check();return playerWaves==null?(fullResident(at)?2:0):playerWaves.visibility(at);}
    long playerWaveRank(ChunkPos at){check();return playerWaves==null?0:playerWaves.rank(at);}
    java.util.List<ChunkPos> borderDemand(){
        check();return chunks.readsBorder()?graph.activeChunks().stream()
                .filter(k->graph.loadingLevel(k)==ChunkDistanceManager.LIGHT_BORDER).map(ChunkPos::unpack).toList():List.of();
    }
    /** Native collectSpawningChunks takes the natural-counter table order,
     * sendable ticking chunk bodies and strict horizontal distance to a
     * non-spectating player's exact position. The global cap uses the
     * complete tracker count, not the filtered list length. */
    record SpawnCandidates(int tracked,List<ChunkPos> ordered) {
        SpawnCandidates{ordered=List.copyOf(ordered);}
    }
    private record InhabitedStamp(long full,ChunkDistanceManager.Demand body){}
    final class InhabitedCut{
        private final Map<ChunkPos,InhabitedStamp> pending=new LinkedHashMap<>();
        private boolean finished;
        private InhabitedCut(SpawnCandidates batch){
            for(var pos:batch.ordered()){
                long stamp=chunks.readyOrder(pos);var body=blockBodies.get(pos.pack());
                if(stamp==0||!hasBlockBody(pos.pack())||pending.putIfAbsent(pos,new InhabitedStamp(stamp,body))!=null)
                    throw new IllegalStateException("invalid inhabited cut");
            }
        }
        void accept(ChunkPos pos)throws IOException{
            check();var expected=pending.get(pos);
            if(finished||expected==null||chunks.readyOrder(pos)!=expected.full()||
                    !expected.body().equals(blockBodies.get(pos.pack()))||!hasBlockBody(pos.pack()))
                throw new IOException("stale/duplicate inhabited candidate");
            chunks.inhabit(pos);pending.remove(pos);
        }
        void finish(){check();if(finished||!pending.isEmpty())throw new IllegalStateException("unfinished inhabited cut");finished=true;}
    }
    InhabitedCut inhabitCut(SpawnCandidates batch){check();return new InhabitedCut(batch);}
    java.util.OptionalLong inhabitedTime(ChunkPos at){check();return chunks.inhabitedTime(at);}
    boolean groupsPeriodicQueueRegion(){check();return !hasRegisteredPlayers()&&chunks.groupsPeriodicQueueRegion();}
    void checkpointQueueRegions(List<TicketedStockSimulation.QueueSnapshot> snapshots,long time,SavedChunkTicks codec,
            java.util.function.Consumer<calcite.game.BlockPos.ChunkPos> accepted)throws IOException{
        check();chunks.checkpointQueueRegions(snapshots,time,codec,at->{locateEpoch++;locatedStarts.remove(at);},accepted);
    }
    boolean periodicTerrainWork(){check();return chunks.periodicTerrainWork();}
    Optional<TicketedStockChunks.PeriodicTerrain> stagePeriodicTerrain(List<TicketedStockSimulation.QueueSnapshot> snapshots,long time,SavedChunkTicks codec,
            int remainingRows,long remainingBytes,java.util.function.Consumer<calcite.game.BlockPos.ChunkPos> accepted)throws IOException{
        check();return chunks.stagePeriodicTerrain(snapshots,time,codec,remainingRows,remainingBytes,at->{locateEpoch++;locatedStarts.remove(at);},accepted);
    }
    java.util.Optional<TicketedStockChunks.PeriodicTerrain> stageMixedTerrain(List<TicketedStockSimulation.QueueSnapshot> snapshots,long time,SavedChunkTicks codec,
            int remainingRows,long remainingBytes,java.util.function.Consumer<calcite.game.BlockPos.ChunkPos> accepted,SavedWorldStart.MixedPlayerRoster roster)throws IOException{
        check();return chunks.stagePeriodicTerrain(snapshots,time,codec,remainingRows,remainingBytes,at->{locateEpoch++;locatedStarts.remove(at);},accepted,true,roster);
    }
    boolean groupsMixedRosterTerrain(SavedWorldStart.MixedPlayerRoster roster){
        check();return roster==null?groupsPeriodicQueueRegion():chunks.groupsMixedRosterTerrain(roster);
    }
    boolean mixedTerrainCurrent(TicketedStockChunks.PeriodicTerrain cut){check();return chunks.mixedTerrainCurrent(cut);}
    void activatePeriodicTerrain(TicketedStockChunks.PeriodicTerrain cut){check();chunks.activatePeriodicTerrain(cut);}
    void discardPeriodicTerrain(TicketedStockChunks.PeriodicTerrain cut){check();chunks.discardPeriodicTerrain(cut);}
    boolean hasPeriodicTerrain(){check();return chunks.hasPeriodicTerrain();}
    boolean collectPeriodicTerrain(boolean wait)throws IOException{check();return chunks.collectPeriodicTerrain(wait);}
    void checkpointInhabited(long time)throws IOException{check();chunks.checkpointInhabited(time);}
    boolean beginInhabitedCheckpoint(long time)throws IOException{check();return chunks.beginInhabitedCheckpoint(time);}
    boolean pollInhabitedCheckpoint()throws IOException{check();return chunks.pollInhabitedCheckpoint();}
    private RegionalSpawnFootprint regionalNear;
    void publishRegionCut(RegionLayout.Snapshot layout,int dimension){
        check();
        // Native separate region caches need their own ownership router.
        // The whole-level stock read lane neither merges nor transfers them.
        boolean whole=layout.regionsIn(dimension).size()<=1;
        if(whole!=residentReadWhole){residentReads.discard();residentReadWhole=whole;}
        chunks.publishLightRegionCut(layout,dimension);
        if(!layout.playersApart(dimension)||Runtime.getRuntime().availableProcessors()<2)regionalNear=null;
        else if(regionalNear==null)regionalNear=new RegionalSpawnFootprint(layout,dimension);
        else regionalNear.relayout(layout,dimension);
    }
    SpawnCandidates spawnCandidates(){
        return spawnCandidates(java.util.concurrent.ForkJoinPool.commonPool());
    }
    SpawnCandidates spawnCandidates(java.util.concurrent.Executor executor){
        check();
        if(regionalNear!=null){
            var near=new ArrayList<RegionalSpawnFootprint.Near>();
            players.forEach((id,p)->{if(p.holds())near.add(new RegionalSpawnFootprint.Near(id,p.location().x(),p.location().z()));});
            var footprint=regionalNear.snapshot(near,executor);
            if(footprint!=null){
                // The native global tracker order and size are authoritative; a worker never
                // touches the demand graph, FULL holders, shuffle stream or inhabited counters.
                var tracked=graph.spawnCandidates();var ordered=new ArrayList<ChunkPos>();
                for(long key:tracked){
                    var at=ChunkPos.unpack(key);
                    if(footprint.contains(at.x(),at.z())&&hasBlockBody(key)&&chunks.ready(at).isPresent())ordered.add(at);
                }
                return new SpawnCandidates(tracked.size(),ordered);
            }
        }
        return spawnCandidates(players.values().stream().filter(Player::holds).map(Player::location).toList());
    }
    // Like native Level.spawning_chunks, the near-player positions are a
    // separate input from the distance tracker (temporary spawn holds can
    // belong to the latter without being actual players).
    SpawnCandidates spawnCandidates(List<Vec3> near){
        check();
        var tracked=graph.spawnCandidates();
        var ordered=new java.util.ArrayList<ChunkPos>();
        if(!near.isEmpty())for(long key:tracked){
            var pos=ChunkPos.unpack(key);
            // CF_TICKING/sendable, not entity attachment, light's client
            // send-ready response or the simulation distance predicate.
            if(!hasBlockBody(key)||chunks.ready(pos).isEmpty())continue;
            double x=pos.x()*16.0+8.0,z=pos.z()*16.0+8.0;
            for(var player:near){
                double dx=x-player.x(),dz=z-player.z();
                double dx2=dx*dx;
                if(dx2<16384.0&&dx2+dz*dz<16384.0){ordered.add(pos);break;}
            }
        }
        return new SpawnCandidates(tracked.size(),ordered);
    }
    List<calcite.game.BlockPos.ChunkPos> weatherColumns(){
        check();
        var out=new java.util.ArrayList<calcite.game.BlockPos.ChunkPos>();
        for(long key:graph.entityTickingRangeOrder()){
            var at=ChunkPos.unpack(key);
            if(hasBlockBody(key)&&chunks.ready(at).isPresent())out.add(new calcite.game.BlockPos.ChunkPos(at.x(),at.z()));
        }
        return List.copyOf(out);
    }
    boolean blocksTicking(ChunkPos at) {
        check();
        long key=at.pack();
        return graph.simulationLevel(key)<=ChunkDistanceManager.BLOCK_LEVEL
                &&hasBlockBody(key);
    }

    Map<ChunkPos,ChunkDistanceManager.Demand> blockBodies() {
        check();
        var bodies=new java.util.LinkedHashMap<ChunkPos,ChunkDistanceManager.Demand>();
        blockBodies.forEach((key,demand)->bodies.put(ChunkPos.unpack(key),demand));
        return bodies;
    }

    private boolean hasBlockBody(long key) {
        var prepared=blockBodies.get(key);
        return prepared!=null&&graph.tickingDemand(key).filter(prepared::equals).isPresent();
    }

    /** Only the already admitted ordinary held block-ready center can finish
     * its existing dry leaf-only generation queue in the native pre-unpack cut. */
    /** Already admitted ordinary scheduled block turn, not a trigger or
     * request for a missing body. Same-column transfer is checked by its owner. */
    boolean stockDropperTickReady(ChunkPos at){
        check();return !closing&&residentReadWhole&&privateManagedWalker==-1&&privateManagedForced.isEmpty()
                &&chunks.permitsOrdinaryResidentReads()&&chunks.readyOrder(at)!=0&&blocksTicking(at);
    }

    boolean stockLeafPostQueueReady(ChunkPos at){
        check();return !closing&&residentReadWhole&&privateManagedWalker==-1&&privateManagedForced.isEmpty()
                &&chunks.permitsOrdinaryResidentReads()&&hasBlockBody(at.pack())&&readySquare(at,1);
    }

    private void settleBlockBodies() {
        blockBodies.keySet().removeIf(key->!hasBlockBody(key));
        for(long key:graph.blockDemandOrder()) {
            var at=ChunkPos.unpack(key);
            if(!blockBodies.containsKey(key)&&readySquare(at,1)){
                var full=chunks.full(at).orElseThrow();
                if(full.document()!=null&&(calcite.world.SavedPostProcessing.hasMarks(full.document())
                        ||calcite.world.SavedPendingBlockEntity.waiting(full.document())
                        ||calcite.world.SavedDryUpgrade.pending(full.document()))){
                    try{chunks.postProcess(at,players.isEmpty()&&privateManagedWalker==-1&&privateManagedForced.isEmpty());}catch(IOException failed){throw new java.io.UncheckedIOException(failed);}
                }
                blockBodies.put(key,graph.tickingDemand(key).orElseThrow());
                // Java's body-receipt publication is independent of simulation entry.
                scheduledReady(key);
            }
        }
        blockBodiesDirty=false;
    }

    boolean entitiesTicking(ChunkPos at) {
        check();
        long key=at.pack();
        return graph.simulationLevel(key)<=ChunkDistanceManager.ENTITY_LEVEL&&entityList.containsKey(key)
                &&chunks.ready(at).isPresent()&&(playerWaves==null||entityAccessibleFull(at));
    }

    List<ChunkPos> entityTickingColumns() {
        check();return entityList.keySet().stream().map(ChunkPos::unpack).filter(this::entitiesTicking).toList();
    }

    boolean entitiesListed(ChunkPos pos){check();return entityList.containsKey(pos.pack())&&(playerWaves==null||entityAccessibleFull(pos));}
    Map<ChunkPos,Long> entityListing() {
        check();
        var listed=new LinkedHashMap<ChunkPos,Long>();
        entityList.forEach((key,order)->{var at=ChunkPos.unpack(key);if(playerWaves==null||entityAccessibleFull(at))listed.put(at,order);});
        return listed;
    }

    private void entityDemandChanged(long key,boolean demanded) {
        if(demanded)waitingSince.put(key,++bodyClock);
        else{
            waitingSince.remove(key);awaitingEntityList.remove(key);entityList.remove(key);
        }
    }

    /** Complete the holder future in registration order; bodies enter the entity list between ticks. */
    void promoteWaitingBodies() {
        check();
        for(long key:graph.waitingChunks()) {
            var ready=lastFull(ChunkPos.unpack(key));
            if(ready==0)continue;
            long since=waitingSince.get(key);
            boolean atOnce=since>ready;
            if(graph.markEntityReady(key,atOnce)) {
                waitingSince.remove(key);
                awaitingEntityList.put(key,new Listing(atOnce?since:ready,atOnce?0:-since));
                dirty=true;
            }
        }
    }

    private long lastFull(ChunkPos center) {
        long last=0;
        for(int dz=-2;dz<=2;dz++)for(int dx=-2;dx<=2;dx++) {
            var at=new ChunkPos(center.x()+dx,center.z()+dz);
            if(chunks.ready(at).isEmpty())return 0;
            last=Math.max(last,fullAt.get(at.pack()));
        }
        return last;
    }

    private boolean readySquare(ChunkPos center,int radius) {
        for(int dz=-radius;dz<=radius;dz++)for(int dx=-radius;dx<=radius;dx++) {
            if(chunks.ready(new ChunkPos(center.x()+dx,center.z()+dz)).isEmpty())return false;
        }
        return true;
    }
    public java.util.Optional<calcite.world.FreshStockLighting.Full> full(ChunkPos at){check();return chunks.full(at);}
    java.util.Optional<calcite.wire.NbtCodec.Tag> stationScanRows(ChunkPos at){check();return chunks.stationScanRows(at);}

    /** Only a ticketed, published FULL holder counts; no load or generation is started. */
    public boolean fullResident(ChunkPos at) { check(); return chunks.readyOrder(at) != 0; }

    /** A private owner receipt: the current published FULL order, zero when withdrawn/closed.
     * It is not a chunk request, never schedules work, and cannot survive this level incarnation. */
    public long fullResidencyOrder(ChunkPos at){
        if(Thread.currentThread()!=owner)throw new IllegalStateException("ticket level owner scope");
        return closed||closing?0:chunks.readyOrder(at);
    }

    /** No disk I/O, ticket or light-engine advancement on a plugin snapshot. */
    public java.util.Optional<calcite.world.ChunkNbtDocument> fullSnapshot(ChunkPos at) {
        if (!fullResident(at)) return java.util.Optional.empty();
        return chunks.liveSnapshot(at);
    }

    // A loan of origin facts only. FULL and entity-list receipts must both still be current:
    // a ticking withdrawal can keep a FULL body held by a view or pregen ticket.
    record SpawnStamp(long full,long listed) {}
    record SpawnTerrain(SpawnStamp stamp,calcite.world.WorldChunk.SpawnTerrain read) {}
    record SpawnWitness(SpawnStamp stamp,int minY,int maxY,int surface,int conductor) {}
    private SpawnStamp spawnStamp(ChunkPos at){
        if(!entitiesTicking(at))return null;
        long full=chunks.readyOrder(at);
        Long listed=entityList.get(at.pack());
        return full==0||listed==null?null:new SpawnStamp(full,listed);
    }
    Optional<SpawnTerrain> spawnTerrain(ChunkPos at)throws IOException{
        check();var stamp=spawnStamp(at);if(stamp==null)return Optional.empty();
        return chunks.editable(at).map(c->new SpawnTerrain(stamp,c.world().spawnTerrain()));
    }
    Optional<SpawnWitness> spawnWitness(ChunkPos at,int x,int y,int z)throws IOException{
        check();var stamp=spawnStamp(at);if(stamp==null)return Optional.empty();
        if(x>>4!=at.x()||z>>4!=at.z())return Optional.empty();
        return chunks.editable(at).map(c->{var w=c.world();return new SpawnWitness(stamp,w.minY(),w.maxYExclusive(),
                w.height(calcite.world.WorldChunk.Heightmap.WORLD_SURFACE,x&15,z&15),w.knownConductor(x&15,y,z&15));});
    }

    /** A null generated flag marks physical eviction; the snapshot may only be used inside this callback. */
    @FunctionalInterface public interface ChunkEvents {
        void changed(ChunkPos at,Boolean generated,java.util.function.Supplier<calcite.world.ChunkNbtDocument> snapshot);
    }

    public Runnable onChunkEvents(ChunkEvents listener) { check(); return chunks.listen(listener); }

    /** Receipts are invalidated on the owner thread before the same position can become FULL again. */
    public Runnable onFullExit(java.util.function.Consumer<ChunkPos> listener) {
        check(); fullExit.add(Objects.requireNonNull(listener));
        return () -> {
            if (Thread.currentThread() != owner) throw new IllegalStateException("wrong ticket level owner");
            fullExit.remove(listener);
        };
    }

    // The ordinary weather proposal owner sees only settled FULL publication
    // receipts. A republished position counts as a flip even if its final
    // boolean readiness is unchanged: old generation stamps cannot be reused.
    record WeatherReadiness(Set<Long> changes,boolean complete){}
    private Object weatherReadinessOwner;
    private final Set<Long> weatherFlips=new HashSet<>();
    private boolean weatherFlipsComplete;
    private int weatherFlipLimit;
    private void noteWeatherFlip(ChunkPos at){
        if(weatherReadinessOwner!=null&&weatherFlipsComplete&&weatherFlips.add(at.pack())
                &&weatherFlips.size()>=weatherFlipLimit)weatherFlipsComplete=false;
    }
    WeatherReadiness takeWeatherReadiness(Object plan,int limit){
        check();
        boolean complete=weatherReadinessOwner==plan&&weatherFlipsComplete&&!dirty;
        var changes=new WeatherReadiness(complete?Set.copyOf(weatherFlips):Set.of(),complete);
        weatherReadinessOwner=dirty?null:plan;
        weatherFlips.clear();weatherFlipLimit=limit;weatherFlipsComplete=!dirty;
        return changes;
    }
    void clearWeatherReadiness(Object plan){
        check();if(weatherReadinessOwner!=plan)return;
        weatherReadinessOwner=null;weatherFlips.clear();weatherFlipsComplete=false;
    }

    private void leftFull(ChunkPos at) {
        noteWeatherFlip(at);
        locateEpoch++;locatedStarts.remove(at);
        if (!fullExit.isEmpty()) fullExit.forEach(sink -> sink.accept(at));
    }

    boolean beginChunkWorkAudit(){check();return chunks.beginWorkAudit();}
    void endChunkWorkAudit(){check();chunks.endWorkAudit();}
    void workReceipt(StockWorkReceipt.Cut cut){check();chunks.workReceipt(cut);}
    void workAttempt(StockWorkReceipt.Stage stage,ChunkPos at){
        check();var demand=(stage==StockWorkReceipt.Stage.START_BORDER||stage==StockWorkReceipt.Stage.POLL_BORDER?graph.borderDemand(at.pack()):graph.fullDemand(at.pack())).orElseThrow();
        workReceipt(new StockWorkReceipt.Attempt(stage,at,demand.holderSerial(),demand.epoch()));
    }
    ChunkDistanceManager.Demand naturalAuditHolder(ChunkPos at){
        check();if(!chunks.ready(at).isPresent())throw new IllegalStateException("natural constructor without FULL holder");
        return graph.fullDemand(at.pack()).orElseThrow();
    }
    /** Bounded target-level chunk-source pump, not a normal simulation tick or
     * full native managedBlock implementation. No recorded view/Play tape can
     * enter this explicit private prerequisite yet. */
    private void pollExistingManaged(PlayerChunkWorkQueue existing)throws IOException{
        var failures=new ArrayList<IOException>();
        existing.pollManaged((at,failure)->failures.add(failure));
        if(!failures.isEmpty()){
            var failure=failures.getFirst();
            for(int n=1;n<failures.size();n++)failure.addSuppressed(failures.get(n));
            throw failure;
        }
        settleBetweenTicks();
    }
    final class ManagedStartsRead implements AutoCloseable{
        private final ChunkPos target;
        private final ChunkDistanceManager.Demand demand;
        private final PlayerChunkWorkQueue existing=new PlayerChunkWorkQueue(TicketedStockLevel.this);
        private final long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
        private final boolean recorded,passOpened;
        private boolean finished,closed,turnEnded;
        private ManagedStartsRead(ChunkPos target,ChunkDistanceManager.Demand demand,boolean recorded,boolean passOpened){
            this.target=target;this.demand=demand;this.recorded=recorded;this.passOpened=passOpened;
        }
        private void current()throws IOException{
            if(!(recorded?chunks.supportsRecordedManagedStarts():chunks.supportsManagedStarts())||System.nanoTime()-deadline>=0||
                    graph.loadingLevel(target.pack())<=ChunkDistanceManager.LIGHT_BORDER||
                    graph.startsDemand(target.pack()).filter(demand::equals).isEmpty())
                throw new IOException("managed starts demand unavailable");
        }
        /** Target is retried before unrelated new centers. Real already-admitted
         * normal FULL and BORDER work may finish on the owner while it waits. */
        boolean pump()throws IOException{
            check();if(closed||finished||managedStartsRead!=this)throw new IllegalStateException("managed starts owner unavailable");
            try{
                current();
                if(chunks.advanceStartsStage(target))return finishReached();
                if(chunks.startsDeclined(target))throw new IOException("managed starts stage refused");
                if(recorded)chunks.recordManagedPass(false);
                settleBetweenTicks();current();
                pollExistingManaged(existing);current();
                if(chunks.advanceStartsStage(target))return finishReached();
                if(chunks.startsDeclined(target))throw new IOException("managed starts stage refused");
                return false;
            }catch(IOException|RuntimeException failure){close();throw failure;}
        }
        private boolean finishReached()throws IOException{
            if(recorded&&passOpened)chunks.recordManagedPass(true);
            if(recorded){chunks.endRecordedManagedTurn();turnEnded=true;}
            finished=true;return true;
        }
        @Override public void close(){
            check();if(closed)return;
            closed=true;if(recorded&&!turnEnded){chunks.endRecordedManagedTurn();turnEnded=true;}
            if(managedStartsRead==this)managedStartsRead=null;
        }
    }
    Optional<ManagedStartsRead> beginManagedStarts(ChunkPos at)throws IOException{
        check();if(managedStartsRead!=null||mapReadPhase!=null||locateCommandPhase!=null||
                !chunks.supportsManagedStarts()||graph.loadingLevel(at.pack())<=ChunkDistanceManager.LIGHT_BORDER)return Optional.empty();
        requestStructureStarts(at);
        var demand=graph.startsDemand(at.pack());
        if(demand.isEmpty())return Optional.empty();
        managedStartsRead=new ManagedStartsRead(at,demand.orElseThrow(),false,false);return Optional.of(managedStartsRead);
    }

    /** Explicit private recorded source pass. A real admitted target opens the
     * pass only if its status is not already reached. The enclosing fixture
     * keeps all steps inside the same tick. */
    Optional<ManagedStartsRead> beginRecordedManagedStarts(ChunkPos at)throws IOException{
        check();if(managedStartsRead!=null||mapReadPhase!=null||locateCommandPhase!=null||
                !chunks.supportsRecordedManagedStarts()||graph.loadingLevel(at.pack())<=ChunkDistanceManager.LIGHT_BORDER)return Optional.empty();
        chunks.beginRecordedManagedTurn();
        try{
            boolean reached=requestStructureStarts(at);
            var demand=graph.startsDemand(at.pack()).orElseThrow(()->new IOException("no actual recorded starts demand"));
            managedStartsRead=new ManagedStartsRead(at,demand,true,!reached);
            return Optional.of(managedStartsRead);
        }catch(IOException|RuntimeException failure){chunks.endRecordedManagedTurn();throw failure;}
    }

    /** Explicit server-thread read request at the real UNKNOWN level-44 loading ticket.
     * Not called by locate command dispatch; the caller must poll its stage, not FULL. */
    boolean requestStructureStarts(ChunkPos at)throws IOException{
        check();
        if(!chunks.supportsStartsStage()||!chunks.permitsStartsAdmission()||graph.loadingLevel(at.pack())<=ChunkDistanceManager.LIGHT_BORDER)return false;
        graph.addTicket(at.pack(),new calcite.game.ChunkTickets.Ticket(calcite.game.ChunkTickets.Type.UNKNOWN,ChunkDistanceManager.MAX_LOADED));
        dirty=true;settleBetweenTicks();return chunks.advanceStartsStage(at);
    }
    boolean pollStructureStarts(ChunkPos at)throws IOException{check();return chunks.advanceStartsStage(at);}
    Optional<calcite.world.ChunkNbtDocument> structureStarts(ChunkPos at){check();return chunks.startsStage(at);}

    boolean available(ChunkPos at){check();return chunks.ready(at).isPresent();}
    boolean hasWork(ChunkPos at){check();return chunks.hasWork(at);}
    boolean duePregenHaloRetry(ChunkPos at){check();return chunks.duePregenHaloRetry(at);}
    // Native Holds: a private direct radius-zero PREGEN ticket. The task owns
    // only its exact acquired ticket, never a player's or another holder's.
    private final Set<ChunkPos> pregenHolds=new HashSet<>();
    boolean holdPregen(ChunkPos at){
        check();if(pregenHolds.contains(at)||!graph.addTicket(at.pack(),new calcite.game.ChunkTickets.Ticket(
                calcite.game.ChunkTickets.Type.PREGEN,ChunkDistanceManager.FULL_LEVEL)))return false;
        pregenHolds.add(at);dirty=true;return true;
    }
    boolean unholdPregen(ChunkPos at){
        check();if(!pregenHolds.remove(at))return false;
        if(!graph.removeTicket(at.pack(),calcite.game.ChunkTickets.Type.PREGEN,ChunkDistanceManager.FULL_LEVEL))
            throw new IllegalStateException("owned PREGEN ticket disappeared");
        dirty=true;return true;
    }
    private final Set<ChunkPos> privateManagedForced=new HashSet<>();
    boolean holdPrivateManagedResident(ChunkPos center){
        check();if(privateManagedForced.contains(center)||hasRegisteredPlayers())return false;
        if(!graph.addTicket(center.pack(),new calcite.game.ChunkTickets.Ticket(calcite.game.ChunkTickets.Type.FORCED,
                ChunkDistanceManager.ENTITY_LEVEL)))return false;
        privateManagedForced.add(center);dirty=true;return true;
    }
    void releasePrivateManagedResident(ChunkPos center){
        check();if(!privateManagedForced.remove(center)||!graph.removeTicket(center.pack(),calcite.game.ChunkTickets.Type.FORCED,
                ChunkDistanceManager.ENTITY_LEVEL))throw new IllegalStateException("private managed forced holder missing");
        dirty=true;
    }
    boolean hasBorderWork(ChunkPos at){check();return chunks.hasBorderWork(at);}
    int inFlight(){check();return chunks.inFlight();}
    int flightLimit(){check();return chunks.flightLimit();}
    int playerDistance(ChunkPos at){check();return graph.playerDistance(at.pack());}
    int loadingLevel(ChunkPos at){check();return graph.loadingLevel(at.pack());}
    void pin(ChunkPos at){check();chunks.pin(at);}
    void unpin(ChunkPos at){check();chunks.unpin(at);}
    boolean startWork(ChunkPos at,boolean start)throws IOException {
        check();return chunks.advance(at,start);
    }
    private void becameFull(ChunkPos at) {
        noteWeatherFlip(at);
        locateEpoch++;locatedStarts.remove(at);
        fetchedStarts.remove(at);
        if (fullAt.put(at.pack(),++bodyClock) != null) leftFull(at);
        blockBodiesDirty=true;
    }
    void stopLaunching(){check();chunks.stopLaunching();}
    void abortLaunching(){check();chunks.abortLaunching();}
    boolean canDrainHandedFault(){
        check();return !closing&&players.isEmpty()&&privateManagedWalker==-1&&privateManagedForced.isEmpty()
                &&managedStartsRead==null&&locateCommandPhase==null&&mapReadPhase==null;
    }
    void freezeHandedFault(){check();chunks.freezeHandedFault();}
    void drainHandedFault()throws IOException{check();chunks.drainHandedFault();}
    void discardHandedFault(){
        check();if(!canDrainHandedFault())throw new IllegalStateException("foreign level fault owner");
        closing=true;residentReads.discard();
        // Never call the ordinary FULL exit listeners after a fault: these
        // may checkpoint live items, blocks or metadata which was not handed.
        try{chunks.discardHandedFault();}finally{closed=true;}
        players.clear();blockBodies.clear();locatedStarts.clear();startsReadKnown.clear();
        fullExit.clear();fullAt.clear();waitingSince.clear();awaitingEntityList.clear();entityList.clear();
    }


    /** The managed local realm already owns every admitted FULL and entity
     * ticking center. The real ordinary player's distance source may join
     * that exact forced cut only: zero propagation of additional loading
     * tickets while the private actor owns it. No change to ordinary worlds. */
    void enterPrivateManagedWalk(int entity,AuthoritativeMovement.Snapshot player){
        check();if(privateManagedWalker!=-1||!players.isEmpty()||!privateManagedForced.contains(position(player))
                ||player.profile().mode()!=AuthoritativeMovement.Mode.SURVIVAL)
            throw new IllegalStateException("managed ordinary player requires exact existing forced center");
        graph.viewDistance(0);graph.simulationDistance(0);privateManagedWalker=entity;
        try{enter(entity,player);}catch(RuntimeException failure){privateManagedWalker=-1;graph.viewDistance(viewDistance);graph.simulationDistance(simulationDistance);throw failure;}
    }
    void leavePrivateManagedWalk(int entity){
        check();if(privateManagedWalker!=entity)throw new IllegalStateException("foreign managed ordinary player");
        try{leave(entity);settleBetweenTicks();}
        finally{privateManagedWalker=-1;graph.viewDistance(viewDistance);graph.simulationDistance(simulationDistance);dirty=true;settleBetweenTicks();}
    }
    void enter(int entity,AuthoritativeMovement.Snapshot player){
        check();var at=position(player);
        boolean holds=player.profile().mode()!=AuthoritativeMovement.Mode.SPECTATOR;
        if(entity<0||players.putIfAbsent(entity,new Player(at,holds,player.position()))!=null)throw new IllegalStateException("duplicate ticket player");
        if(holds){graph.addPlayer(at.pack(),entity);dirty=true;}
    }
    /** Exact existing player ticket owner. A local relative cross-column
     * teleport moves the live entity now but native ChunkMap.move waits
     * for its accepted position acknowledgement. No extra ticket/demand. */
    boolean ownsLocalRelativeStart(int entity,AuthoritativeMovement.Snapshot player){
        check();var old=players.get(entity);
        return old!=null&&old.holds()&&old.position().equals(position(player))&&old.location().equals(player.position());
    }
    void localRelativeAwaiting(int entity,AuthoritativeMovement.Snapshot player){
        check();var old=players.get(entity);
        if(old==null||!old.holds())throw new IllegalStateException("relative ticket owner was withdrawn");
        if(!old.location().equals(player.position()))players.put(entity,new Player(old.position(),old.holds(),player.position()));
    }
    void moved(int entity,AuthoritativeMovement.Snapshot player){
        check();var at=position(player);var old=players.get(entity);
        if(old==null)throw new IllegalStateException("ticket player is absent");
        boolean holds=player.profile().mode()!=AuthoritativeMovement.Mode.SPECTATOR;
        if(!old.position().equals(at)||old.holds()!=holds){
            if(old.holds())graph.removePlayer(old.position().pack(),entity);
            if(holds)graph.addPlayer(at.pack(),entity);
            dirty=true;
        }
        // Movement within the same chunk changes spawning's exact distance,
        // even though none of the distance tracker edges changed.
        if(!old.position().equals(at)||old.holds()!=holds||!old.location().equals(player.position()))
            players.put(entity,new Player(at,holds,player.position()));
    }
    void restoreTickets(java.util.List<TicketSavedData.Restored> restored){
        check();
        for(var saved:restored)if(graph.addTicket(saved.position().pack(),saved.ticket()))dirty=true;
        settleBetweenTicks();
    }

    void portalTicket(ChunkPos at) {
        check();
        graph.addTicket(at.pack(),new calcite.game.ChunkTickets.Ticket(calcite.game.ChunkTickets.Type.PORTAL,
                ChunkDistanceManager.FULL_LEVEL-3));
        dirty=true;
    }

    Map<Long,Long> portalTicketTimers(){check();return graph.portalTicketTimers();}
    Optional<calcite.game.ChunkTickets.ClosingPersistentSnapshot> ordinaryClosingPersistentSnapshot(){
        check();return graph.ordinaryClosingPersistentSnapshot();
    }

    void ageTickets(boolean runsNormally){
        check();takeResidentReads();
        if(runsNormally&&graph.ageTickets(key->chunks.readyForTicketExpiry(ChunkPos.unpack(key))))dirty=true;
        settleBetweenTicks();
    }

    void onPlayerLeave(java.util.function.IntConsumer listener){
        check();if(playerLeft!=null)throw new IllegalStateException("ticket player exit already bound");
        playerLeft=Objects.requireNonNull(listener);
    }
    void leave(int entity){
        check();var old=players.remove(entity);
        if(old==null)return;
        try{
            if(old.holds()){graph.removePlayer(old.position().pack(),entity);dirty=true;}
        }finally{
            if(playerLeft!=null)playerLeft.accept(entity);
        }
    }
    private PlayerChunkView.Rate chunkSendRate=PlayerChunkView.Rate.vanilla();
    private boolean chunkSendRateBound;
    public void bindChunkSendRate(PlayerChunkView.Rate rate){
        check();
        if(chunkSendRateBound||!players.isEmpty()||nextHold!=-1)
            throw new IllegalStateException("stock chunk sender requires pre-admission owner");
        chunkSendRate=Objects.requireNonNull(rate);chunkSendRateBound=true;
    }
    PlayerChunkView.Rate chunkSendRate(){check();return chunkSendRate;}
    private boolean playerLoadsBound;
    /** Configure the ordinary stock player's native loading-ticket throttler before admission.
     * A ticket slot is released at entity readiness, not when a worker returns a body. */
    public void bindPlayerLoads(int maximum){
        check();
        if(playerLoadsBound||nextHold!=-1||!players.isEmpty()||maximum<1||maximum>1024)
            throw new IllegalStateException("stock player load budget requires pre-admission owner");
        graph.maxExecuting(maximum);playerLoadsBound=true;
        if(maximum==4){
            graph.holdReleases(true);
            playerWaves=new StockPlayerWaves();
        }
    }
    /** Bind before any generation jobs are issued. Ordinary owner only. */
    public void bindGenerationCpuRoom(GenerationCpuRoom room){check();chunks.bindGenerationCpuRoom(room);}

    /** Call once after all sessions have reported movement for this world tick. */
    public void settleBetweenTicks(){
        check();takeResidentReads();
        try{chunks.pollInhabitedCheckpoint();}catch(IOException failure){throw new UncheckedIOException(failure);}
        if(!dirty) {
            chunks.reapWithdrawals();
            if(blockBodiesDirty)settleBlockBodies();
            publishWaveFull();
            return;
        }
        for(int round=0;round<10_000;round++){
            boolean changed=graph.update();
            int dispatch=0;
            while(graph.dispatch()){changed=true;if(++dispatch>100_000)throw new IllegalStateException("ticket dispatch budget");}
            if(graph.main())changed=true;
            if(!changed){
                // Native wave_done ranks the FULL demands under this wave's tickets before
                // the held entity-ready releases give the dispatcher the next wave.
                if(playerWaves!=null&&graph.releasesHeld()){
                    playerWaves.rankWave(waveCandidates());
                    graph.flushHeldReleases();
                    continue;
                }
                graph.dropUnloaded();while(graph.unload()){}
                graph.promote();chunks.reap();settleBlockBodies();
                fullAt.keySet().removeIf(key -> {
                    var at = ChunkPos.unpack(key);
                    if (chunks.ready(at).isPresent()) return false;
                    leftFull(at); return true;
                });
                awaitingEntityList.entrySet().stream().sorted(Map.Entry.comparingByValue())
                        .map(Map.Entry::getKey).forEach(key->entityList.put(key,++bodyClock));
                awaitingEntityList.clear();publishWaveFull();dirty=false;return;
            }
        }
        throw new IllegalStateException("ticket graph did not settle");
    }
    private static ChunkPos position(AuthoritativeMovement.Snapshot player){
        var p=Objects.requireNonNull(player).position();return ChunkPos.containing(p.x(),p.z());
    }
    private void check(){if(Thread.currentThread()!=owner||closed)throw new IllegalStateException("ticket level owner scope");}
    @Override public void close(){
        check();
        if(closing)throw new IllegalStateException("chunk level already closing");
        if(managedStartsRead!=null)managedStartsRead.close();
        if(locateCommandPhase!=null)locateCommandPhase.close();
        if(mapReadPhase!=null)mapReadPhase.close();
        closing=true;residentReads.discard();
        try { chunks.close(); } finally { closed=true; }
        players.clear();blockBodies.clear();locatedStarts.clear();startsReadKnown.clear();
        if (!fullExit.isEmpty()) fullAt.keySet().forEach(key -> leftFull(ChunkPos.unpack(key)));
        fullExit.clear();fullAt.clear();waitingSince.clear();
        awaitingEntityList.clear();entityList.clear();
    }
}
