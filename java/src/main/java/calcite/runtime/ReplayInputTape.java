package calcite.runtime;

import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.ProtocolException;
import calcite.wire.StatusIcon;
import calcite.wire.WireServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongSupplier;

/** Owner-thread input and output tape using the Calx version 9 framing. */
public final class ReplayInputTape implements AutoCloseable {
    public static final int ACCEPTED=1, RECEIVED=2, CLOSED=3, TICK=4, SWEEP=5,
            CLOCK=6, COMMAND=7, HALT=8, SAVED=11, READ=16, PEER=17, RANDOM=18, SENT=32, LOGGED=33, PASS=34, PASSED=35, LOCATED=80;
    /** Java extension for a decoded Play body consumed by the world owner. */
    public static final int JAVA_PLAY_PACKET=240;
    public static final int JAVA_PLAY_JOIN=241, JAVA_PLAY_LEAVE=242, JAVA_PLAY_ADMISSION=243,
            JAVA_PLAY_FINAL_OPTIONS=244;
    private static final int JAVA_SERVER_LIST=245;
    static final int JAVA_LEVEL_SEED=247;

    public enum Mode { LIVE, RECORD, REPLAY }
    public record Input(int tag, long connection, long time, String command) {}
    public record Difference(long tick, String message) {}
    public record LogLine(int level,String thread,String message) {
        public LogLine {
            if(level<0||level>2)throw new IllegalArgumentException("invalid log level");
            Objects.requireNonNull(message);
        }
    }
    public record PlayEvent(int tag,long connection,java.util.UUID player,byte[] packet,
                            Optional<calcite.wire.LoginConfigurationSession.Result> admission){
        public PlayEvent(int tag,long connection,java.util.UUID player,byte[] packet){
            this(tag,connection,player,packet,Optional.empty());
        }
        public PlayEvent{packet=packet.clone();}
        @Override public byte[] packet(){return packet.clone();}
    }
    /** A detached owner must consume events and random draws at their original points in the tick. */
    @FunctionalInterface public interface ReplayOwner {
        void tick(long recordedMillis,ReplayInputTape input)throws IOException;
    }

    private final Mode mode;
    private final CalciteInputLog.Recording recording;
    private final OutputStream output;
    private final ArrayDeque<CalciteInputLog.Record> inputs=new ArrayDeque<>();
    private final ArrayDeque<CalciteInputLog.Record> packets=new ArrayDeque<>();
    private final ArrayDeque<CalciteInputLog.Record> lines=new ArrayDeque<>();
    private final SecureRandom random=new SecureRandom();
    private final Optional<List<ReplayPluginRoster.Plugin>> plugins;
    private final List<CalciteInputLog.PlayerFile> playerFiles;
    private boolean stockViewAudit,stockAuditReplay,stockLocateAudit;
    public boolean stockAuditReplay(){return stockAuditReplay;}
    void enableStockAuditReplay(){
        if(mode!=Mode.REPLAY||!stockViewAudit||owner!=null)throw new IllegalStateException("invalid private audit replay");
        stockAuditReplay=true;
    }
    boolean stockLocateAudit(){return stockLocateAudit;}
    void enableStockLocateAudit(){
        if(mode==Mode.LIVE||!stockViewAudit||stockLocateAudit||owner!=null||mode==Mode.REPLAY&&!stockAuditReplay)
            throw new IllegalStateException("invalid private locate audit");
        stockLocateAudit=true;
    }
    private final int torn;
    private final boolean recordedParallelRegions;
    private final boolean recordedLocateAnswers,recordedManagedPasses,recordedManagedMapPasses;
    private Thread owner;
    private long ticks, compared, differences;
    private Difference first;
    private boolean closed,startupListWritten,playAdmissionWritten,recordedTransient,recordedStagedFull,recordedPreparedFull;
    private final java.util.Map<String,Long> levelSeeds=new java.util.LinkedHashMap<>();
    private int consumedLevelSeeds;
    private String replayMotd="Calcite Java";
    private Optional<StatusIcon> replayIcon=Optional.empty();

    private ReplayInputTape(Mode mode, OutputStream output, CalciteInputLog.Read read) {
        this.mode=mode; this.output=output;
        recording=mode==Mode.RECORD?new CalciteInputLog.Recording():null;
        plugins=read==null?Optional.empty():read.startupPlugins();
        playerFiles=read==null?List.of():read.playerFiles();
        torn=read==null?0:read.torn();
        recordedParallelRegions=read!=null&&read.parallelRegions();
        boolean hasLocates=false,hasPasses=false,mapPassesOnly=true,mapReads=false;
        byte[] mapReadKey=LocateSearchTape.key(LocateSearchTape.Stage.READS,0);
        if(read!=null)for(var record:read.records()){
            if(record.tag()==StockViewReceipt.TAG||record.tag()==StockReadyReceipt.TAG||record.tag()==StockWorkReceipt.TAG||record.tag()==StockCompletionReceipt.TAG||record.tag()==StockPlayReceipt.TAG||record.tag()==StockShutdownReceipt.TAG||record.tag()==StockNaturalReceipt.TAG)stockViewAudit=true;
            if(record.tag()==TICK)mapReads=false;
            if(record.tag()==LOCATED){hasLocates=true;mapReads=record.startsWith(mapReadKey);}
            if(record.tag()==PASS||record.tag()==PASSED){
                hasPasses=true;
                mapPassesOnly&=mapReads&&record.body().length==0;
            }
            if(record.tag()==JAVA_LEVEL_SEED)continue;
            if(record.tag()==SENT)packets.add(record);
            else if(record.tag()==LOGGED)lines.add(record);
            else inputs.add(record);
        }
        recordedLocateAnswers=hasLocates;recordedManagedPasses=hasPasses;recordedManagedMapPasses=hasPasses&&mapPassesOnly;
    }

    public static ReplayInputTape live(){return new ReplayInputTape(Mode.LIVE,null,null);}
    /** Creates a new file; never truncates an existing recording. */
    public static ReplayInputTape record(Path path)throws IOException{
        var tape=new ReplayInputTape(Mode.RECORD,Files.newOutputStream(path,
                StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE),null);
        try{tape.flush();return tape;}catch(RuntimeException failure){
            try{tape.close();}catch(RuntimeException close){failure.addSuppressed(close);}throw failure;
        }
    }
    /** Diagnostic only: ordinary recordings do not add per-query events or change replay behavior. */
    public static ReplayInputTape recordStockViewAudit(Path path)throws IOException{
        var tape=record(path);tape.stockViewAudit=true;return tape;
    }
    public boolean stockViewAudit(){return stockViewAudit;}
    void stockView(StockViewReceipt receipt){
        owner();if(!stockViewAudit)throw new IllegalStateException("stock view diagnostics not bound");
        if(mode==Mode.RECORD){add(StockViewReceipt.TAG,receipt.encode());return;}
        if(!stockAuditReplay)throw new IllegalStateException("whole stock audit replay not enabled");
        var next=inputs.peek();
        try{
            if(next==null||next.tag()!=StockViewReceipt.TAG||!StockViewReceipt.decode(next.body()).equals(receipt))
                throw new ProtocolException("different actual stock peer view observation at tick "+ticks+": "+receipt.kind());
            inputs.remove();
        }catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    void stockReady(StockReadyReceipt receipt){
        owner();if(mode!=Mode.RECORD||!stockViewAudit)throw new IllegalStateException("not recording stock FULL diagnostics");
        add(StockReadyReceipt.TAG,receipt.encode());
    }
    Optional<StockReadyReceipt> peekStockReady(String dimension)throws IOException{
        owner();if(mode!=Mode.REPLAY||!stockViewAudit)throw new IllegalStateException("not replaying stock FULL diagnostics");
        var next=inputs.peek();if(next==null||next.tag()!=StockReadyReceipt.TAG)return Optional.empty();
        var expected=StockReadyReceipt.decode(next.body());
        return dimension.equals(expected.dimension())?Optional.of(expected):Optional.empty();
    }
    void acceptStockReady(StockReadyReceipt receipt)throws IOException{
        if(!peekStockReady(receipt.dimension()).filter(receipt::equals).isPresent())
            throw new ProtocolException("stock FULL receipt mismatch "+receipt);
        inputs.remove();
    }
    void stockWork(StockWorkReceipt actual){
        owner();if(!stockViewAudit)throw new IllegalStateException("stock work audit not bound");
        if(mode==Mode.RECORD){add(StockWorkReceipt.TAG,actual.encode());return;}
        var next=inputs.peek();
        if(mode!=Mode.REPLAY||next==null||next.tag()!=StockWorkReceipt.TAG)
            throw new IllegalStateException("missing stock work cut at tick "+ticks+" for "+actual.dimension());
        try{
            var expected=StockWorkReceipt.decode(next.body());
            if(!expected.equals(actual))throw new ProtocolException("different stock work cut at tick "+ticks+
                    ": "+expected.cut().getClass().getSimpleName()+"/"+actual.cut().getClass().getSimpleName());
        }catch(IOException failure){throw new UncheckedIOException(failure);}
        inputs.remove();
    }
    void stockCompletion(StockCompletionReceipt receipt){
        owner();if(mode!=Mode.RECORD||!stockViewAudit)throw new IllegalStateException("not recording stock Future audit");
        add(StockCompletionReceipt.TAG,receipt.encode());
    }
    StockCompletionReceipt peekStockCompletion()throws IOException{
        owner();var next=inputs.peek();
        if(mode!=Mode.REPLAY||!stockViewAudit||next==null||next.tag()!=StockCompletionReceipt.TAG)
            throw new ProtocolException("missing stock Future observation at tick "+ticks);
        return StockCompletionReceipt.decode(next.body());
    }
    void acceptStockIssue(StockCompletionReceipt issued)throws IOException{
        if(issued.state()!=StockCompletionReceipt.State.ISSUED||!peekStockCompletion().equals(issued))
            throw new ProtocolException("different stock Future issue");
        // No owner event can occur between the intent and attaching the submitted Future.
        // An interrupted recording or rejected executor cannot authorize a new job.
        var records=inputs.iterator();records.next();
        if(!records.hasNext())throw new ProtocolException("stock Future admission missing");
        var next=records.next();
        if(next.tag()!=StockCompletionReceipt.TAG||
                !StockCompletionReceipt.decode(next.body()).equals(issued.state(StockCompletionReceipt.State.ADMITTED)))
            throw new ProtocolException("stock Future admission missing");
        inputs.remove();
    }
    void acceptStockCompletion(StockCompletionReceipt receipt)throws IOException{
        if(!peekStockCompletion().equals(receipt))throw new ProtocolException("different stock Future receipt");
        inputs.remove();
    }
    Optional<StockPlayReceipt> peekStockPlay(long connection,java.util.UUID player,StockPlayReceipt.Kind kind)throws IOException{
        owner();if(!stockAuditReplay)throw new IllegalStateException("private stock Play audit replay not enabled");
        var next=inputs.peek();
        if(next==null||next.tag()!=StockPlayReceipt.TAG)return Optional.empty();
        var expected=StockPlayReceipt.decode(next.body());
        if(expected.connection()!=connection||expected.kind()!=kind)return Optional.empty();
        if(!expected.player().equals(player))throw new ProtocolException("different recorded stock Play identity");
        return Optional.of(expected);
    }
    void stockPlay(StockPlayReceipt actual)throws IOException{
        owner();if(!stockViewAudit)throw new IllegalStateException("stock Play audit not bound");
        if(mode==Mode.RECORD){add(StockPlayReceipt.TAG,actual.encode());return;}
        if(!peekStockPlay(actual.connection(),actual.player(),actual.kind()).filter(actual::matches).isPresent())
            throw new ProtocolException("different stock placement/Play cut at tick "+ticks+": "+actual.kind());
        inputs.remove();
    }
    boolean recordedTransient(){return recordedTransient;}
    boolean recordedStagedFull(){return recordedStagedFull;}
    boolean recordedPreparedFull(){return recordedPreparedFull;}
    boolean stockTransient(long connection,java.util.UUID player,byte[] body,boolean accepted)throws IOException{
        owner();if(!stockViewAudit)throw new IllegalStateException("stock transient owner not bound");
        if(mode==Mode.RECORD){
            stockPlay(new StockPlayReceipt(connection,player,StockPlayReceipt.Kind.TRANSIENT,StockPlayReceipt.transientFields(body,accepted)));
            return accepted;
        }
        var receipt=peekStockPlay(connection,player,StockPlayReceipt.Kind.TRANSIENT)
                .orElseThrow(()->new ProtocolException("missing actual transient Play receipt at tick "+ticks));
        boolean decision=receipt.transientAccepted(body);
        stockPlay(receipt);
        return decision;
    }
    byte[] stockNatural(StockNaturalReceipt actual)throws IOException{
        owner();if(!stockViewAudit)throw new IllegalStateException("stock natural audit not bound");
        if(mode==Mode.RECORD){add(StockNaturalReceipt.TAG,actual.encode());return actual.value();}
        var next=inputs.peek();
        if(mode!=Mode.REPLAY||next==null||next.tag()!=StockNaturalReceipt.TAG)
            throw new ProtocolException("missing natural owner input at tick "+ticks+": "+actual.kind());
        var expected=StockNaturalReceipt.decode(next.body());
        if(!expected.sameInput(actual))throw new ProtocolException("different natural owner input at tick "+ticks+": "+actual.kind());
        inputs.remove();return expected.value();
    }
    public static ReplayInputTape replay(Path path)throws IOException{
        var read=CalciteInputLog.decode(Files.readAllBytes(path));
        var seeds=readLevelSeeds(read);
        var tape=new ReplayInputTape(Mode.REPLAY,null,read);
        for(var record:read.records()){
            if(record.tag()==StockPlayReceipt.TAG&&StockPlayReceipt.decode(record.body()).kind()==StockPlayReceipt.Kind.TRANSIENT)
                tape.recordedTransient=true;
            if(record.tag()==StockCompletionReceipt.TAG){
                var kind=StockCompletionReceipt.decode(record.body()).kind();
                if(kind==StockWorkReceipt.JobKind.FULL_PREPARED)tape.recordedPreparedFull=true;
                if(kind==StockWorkReceipt.JobKind.FULL_STAGED||kind==StockWorkReceipt.JobKind.FULL_PREPARED)tape.recordedStagedFull=true;
            }
        }
        tape.levelSeeds.putAll(seeds);
        if(!tape.inputs.isEmpty()&&tape.inputs.peek().tag()==JAVA_SERVER_LIST){
            var fields=new PacketReader(tape.inputs.remove().body());
            tape.replayMotd=fields.string(4000);
            if(fields.bool())tape.replayIcon=Optional.of(StatusIcon.fromPng(fields.byteArray(24_576)));
            fields.finish();
        }
        for(var entry:tape.inputs)if(entry.tag()==JAVA_SERVER_LIST)throw new ProtocolException("unexpected server list metadata");
        return tape;
    }
    public Mode mode(){return mode;}
    public Optional<List<ReplayPluginRoster.Plugin>> startupPlugins(){return plugins;}
    public List<CalciteInputLog.PlayerFile> playerFiles(){return playerFiles;}
    public int tornBytes(){return torn;}
    public boolean recordedParallelRegions(){return recordedParallelRegions;}
    /** Native startup setting codec; does not itself enable regional execution. Replay takes
     * the recorded setting rather than the caller's current server properties. */
    public boolean parallelRegions(boolean wanted){
        if(closed)throw new IllegalStateException("input tape is closed");
        if(mode==Mode.REPLAY)return recordedParallelRegions;
        if(recording!=null){
            if(owner!=null)throw new IllegalStateException("startup regional setting must precede owner activity");
            recording.startupParallelRegions(wanted);
        }
        return wanted;
    }
    public long ticks(){return ticks;}
    public long compared(){return compared;}
    public long differences(){return differences;}
    public Optional<Difference> firstDifference(){return Optional.ofNullable(first);}

    private void owner(){
        if(closed)throw new IllegalStateException("input tape is closed");
        if(owner==null)owner=Thread.currentThread();
        if(owner!=Thread.currentThread())throw new IllegalStateException("input tape requires its owning thread");
    }
    private void add(int tag,byte[] body){
        if(recording!=null)recording.add(new CalciteInputLog.Record(tag,body));
    }
    private byte[] answer(int tag){
        var record=inputs.poll();
        if(record==null)throw new IllegalStateException("replay ended at tick "+ticks+" while requesting "+tag);
        if(record.tag()!=tag)throw new IllegalStateException("replay diverged at tick "+ticks+": requested "+tag+", recorded "+record.tag());
        return record.body();
    }

    /** Record only after the runtime owner has accepted this event into its ordering. */
    public void event(int tag,long connection,long time){
        owner();
        if(tag!=ACCEPTED&&tag!=RECEIVED&&tag!=CLOSED)throw new IllegalArgumentException("not a connection event");
        if(mode==Mode.REPLAY)throw new IllegalStateException("replay events come from nextInput");
        add(tag,new PacketWriter().varLong(connection).varLong(time).toByteArray());
    }
    public void tick(long time){
        owner();
        if(mode==Mode.REPLAY)throw new IllegalStateException("replay ticks come from nextInput");
        ticks++;add(TICK,new PacketWriter().varLong(time).toByteArray());
    }
    public void sweep(long time){owner();if(mode==Mode.REPLAY)throw new IllegalStateException("replay sweeps come from nextInput");
        add(SWEEP,new PacketWriter().varLong(time).toByteArray());}
    public void command(String command){owner();if(mode==Mode.REPLAY)throw new IllegalStateException("replay commands come from nextInput");
        add(COMMAND,command.getBytes(StandardCharsets.UTF_8));}
    /** Consume the next loop input only. A pending answer or unsupported tag is left untouched. */
    public Optional<Input> nextInput() throws ProtocolException {
        owner();if(mode!=Mode.REPLAY)throw new IllegalStateException("not replaying");
        var record=inputs.peek();if(record==null||record.tag()<ACCEPTED||record.tag()>HALT)return Optional.empty();
        inputs.remove();var r=new PacketReader(record.body());int tag=record.tag();
        long connection=0,time=0;String command=null;
        if(tag<=CLOSED){connection=r.varLong();time=r.varLong();r.finish();}
        else if(tag<=CLOCK){time=r.varLong();r.finish();if(tag==TICK)ticks++;}
        else if(tag==COMMAND){
            try{command=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(record.body())).toString();}
            catch(java.nio.charset.CharacterCodingException bad){throw new ProtocolException("invalid replay command",bad);}
        }else r.finish();
        return Optional.of(new Input(tag,connection,time,command));
    }

    /**
     * One startup runtime RNG seed for an actual level, distinct from the saved worldgen seed
     * and any authentication. The replay world opens before its first tick, so this is Java
     * startup metadata rather than a timed native RANDOM input.
     */
    public long levelSeed(String dimension,LongSupplier entropy)throws IOException{
        owner();Objects.requireNonNull(entropy);
        if(!validLevelSeedName(dimension))throw new IllegalArgumentException("invalid level seed dimension");
        if(mode==Mode.REPLAY){
            if(levelSeeds.isEmpty())return entropy.getAsLong(); // previous Java recordings
            Long seed=levelSeeds.get(dimension);
            if(seed==null||consumedLevelSeeds>=levelSeeds.size())
                throw new ProtocolException("missing or already consumed recorded level seed for "+dimension);
            // Match the actual factory's startup level ordering, not only its set of names.
            var expected=levelSeeds.keySet().stream().skip(consumedLevelSeeds).findFirst().orElseThrow();
            if(!expected.equals(dimension))throw new ProtocolException("recorded level seed order differs");
            consumedLevelSeeds++;return seed;
        }
        if(mode==Mode.LIVE)return entropy.getAsLong();
        if(playAdmissionWritten||levelSeeds.containsKey(dimension))throw new IllegalStateException("level seed already admitted or too late");
        long seed=entropy.getAsLong();levelSeeds.put(dimension,seed);
        add(JAVA_LEVEL_SEED,new PacketWriter().string(dimension,256).i64(seed).toByteArray());
        return seed;
    }
    private static boolean validLevelSeedName(String dimension){
        return dimension!=null&&dimension.length()<=256&&dimension.matches("[a-z0-9_.-]+:[a-z0-9/._-]+");
    }
    private static java.util.Map<String,Long> readLevelSeeds(CalciteInputLog.Read read)throws IOException{
        var seeds=new java.util.LinkedHashMap<String,Long>();boolean play=false;
        for(var rec:read.records()){
            if(rec.tag()==JAVA_PLAY_ADMISSION||rec.tag()==JAVA_PLAY_JOIN||rec.tag()==JAVA_PLAY_PACKET
                    ||rec.tag()==JAVA_PLAY_FINAL_OPTIONS||rec.tag()==JAVA_PLAY_LEAVE)play=true;
            if(rec.tag()!=JAVA_LEVEL_SEED)continue;
            var r=new PacketReader(rec.body());String dim=r.string(256);long seed=r.i64();r.finish();
            if(play||!validLevelSeedName(dim)||seeds.putIfAbsent(dim,seed)!=null)
                throw new ProtocolException("invalid recorded level seed");
        }
        return seeds;
    }

    boolean recordedManagedPasses(){return recordedManagedPasses;}
    boolean recordedManagedMapPasses(){return recordedManagedMapPasses;}
    /** Native empty-body PASS/PASSED, only for the explicit private managed owner.
     * No plugin terrain or raw recorded result enters the actual source step. */
    /** Check the expected actual terminal before exposing a stage or its POI
     * repair on replay. The owner still consumes PASSED only after acceptance. */
    void requireManagedLocateEnd()throws IOException{
        owner();if(mode!=Mode.REPLAY||!stockLocateAudit)throw new IllegalStateException("not replaying managed pass");
        var next=inputs.peek();
        if(next==null||next.tag()!=PASSED||next.body().length!=0)
            throw new ProtocolException("different actual managed locate pass end");
    }
    void managedLocatePass(boolean reached)throws IOException{
        owner();if(!stockLocateAudit||mode==Mode.LIVE)throw new IllegalStateException("private managed locate tape not bound");
        int tag=reached?PASSED:PASS;
        if(mode==Mode.RECORD){add(tag,new byte[0]);return;}
        var next=inputs.peek();
        if(next==null||next.tag()!=tag||next.body().length!=0)
            throw new ProtocolException("different actual managed locate pass "+(reached?"end":"step"));
        inputs.remove();
    }
    public boolean recordedLocateAnswers(){return recordedLocateAnswers;}

    /** Optional native worker result at this exact position. A different stage, earlier answer
     * or earlier tick stays at the front; an old recording without tag 80 returns empty. */
    public Optional<LocateSearchTape.Came> locateCame(LocateSearchTape.Stage stage,int index,
            Optional<LocateSearchTape.Came> live)throws IOException {
        owner();Objects.requireNonNull(live);byte[] key=LocateSearchTape.key(stage,index);
        if(mode==Mode.REPLAY){
            var record=inputs.peek();
            if(record==null||record.tag()!=LOCATED||!record.startsWith(key))return Optional.empty();
            var came=LocateSearchTape.decode(record.body(),key.length);inputs.remove();
            return Optional.of(came);
        }
        if(mode==Mode.RECORD&&live.isPresent())add(LOCATED,LocateSearchTape.encode(key,live.get()));
        return live;
    }

    /** Wall-clock milliseconds, sampled only in live/record mode. */
    public long clock(LongSupplier live){
        owner();
        if(mode==Mode.REPLAY)try{var r=new PacketReader(answer(CLOCK));long n=r.varLong();r.finish();return n;}
        catch(ProtocolException bad){throw new IllegalStateException("invalid replay clock",bad);}
        long n=live.getAsLong();add(CLOCK,new PacketWriter().varLong(n).toByteArray());return n;
    }
    /** System random bytes are recorded at the point they enter the owner. */
    public byte[] random(int size){
        owner();if(size<0)throw new IllegalArgumentException("negative random size");
        if(mode==Mode.REPLAY){byte[] bytes=answer(RANDOM);if(bytes.length!=size)
            throw new IllegalStateException("replay requested "+size+" random bytes, recorded "+bytes.length);return bytes;}
        byte[] bytes=new byte[size];random.nextBytes(bytes);add(RANDOM,bytes);return bytes;
    }
    public long randomLong(){return ByteBuffer.wrap(random(Long.BYTES)).order(ByteOrder.BIG_ENDIAN).getLong();}

    /** Record or replay plaintext socket bytes at the same read boundary. */
    public byte[] read(byte[] live){
        owner();if(mode==Mode.REPLAY)return answer(READ);
        byte[] bytes=Objects.requireNonNull(live).clone();add(READ,bytes);return bytes;
    }

    /** Capture a decoded packet at the owner boundary. This is not a raw Calx socket read. */
    public void playPacket(long connection,byte[] packet){
        owner();
        if(mode==Mode.REPLAY){
            byte[] body=new PacketWriter().varLong(connection).raw(packet).toByteArray();
            if(!Arrays.equals(answer(JAVA_PLAY_PACKET),body))throw new IllegalStateException("Play packet differs at tick "+ticks);
        }else {playAdmissionWritten=true;add(JAVA_PLAY_PACKET,new PacketWriter().varLong(connection).raw(packet).toByteArray());}
    }
    /** Records the verified Play owner, without authentication tokens or encryption keys. */
    public void playJoined(long connection,java.util.UUID player){
        owner();if(mode!=Mode.RECORD)throw new IllegalStateException("not recording");
        playAdmissionWritten=true;
        add(JAVA_PLAY_JOIN,new PacketWriter().varLong(connection).uuid(player).toByteArray());
    }
    /** Record final Play options without recording a verifier receipt or any credentials. */
    public void playJoined(long connection,calcite.wire.LoginConfigurationSession.Result admission){
        owner();if(mode!=Mode.RECORD)throw new IllegalStateException("not recording");
        playAdmissionWritten=true;
        add(JAVA_PLAY_ADMISSION,new PacketWriter().varLong(connection)
                .byteArray(ReplayAdmission.encode(admission),1_048_576).toByteArray());
    }
    public void playFinalOptions(long connection,calcite.wire.LoginConfigurationSession.Result admission){
        owner();if(mode!=Mode.RECORD)throw new IllegalStateException("not recording");
        playAdmissionWritten=true;
        add(JAVA_PLAY_FINAL_OPTIONS,new PacketWriter().varLong(connection)
                .byteArray(ReplayAdmission.encode(admission),1_048_576).toByteArray());
    }
    public void playLeft(long connection){
        owner();if(mode!=Mode.RECORD)throw new IllegalStateException("not recording");
        add(JAVA_PLAY_LEAVE,new PacketWriter().varLong(connection).toByteArray());
    }

    /** Take the next Java Play event, leaving answers and the next tick untouched. */
    public Optional<PlayEvent> nextPlayEvent()throws ProtocolException{
        owner();if(mode!=Mode.REPLAY)throw new IllegalStateException("not replaying");
        var record=inputs.peek();if(record==null||record.tag()<JAVA_PLAY_PACKET||record.tag()>JAVA_PLAY_FINAL_OPTIONS)
            return Optional.empty();
        inputs.remove();var r=new PacketReader(record.body());long connection=r.varLong();
        java.util.UUID player=null;byte[] packet=new byte[0];
        Optional<calcite.wire.LoginConfigurationSession.Result> admission=Optional.empty();
        if(record.tag()==JAVA_PLAY_PACKET)packet=r.rest(Integer.MAX_VALUE);
        else if(record.tag()==JAVA_PLAY_JOIN)player=r.uuid();
        else if(record.tag()==JAVA_PLAY_ADMISSION||record.tag()==JAVA_PLAY_FINAL_OPTIONS){
            var result=ReplayAdmission.decode(r.byteArray(1_048_576));
            admission=Optional.of(result);player=result.profile().id();
        }
        r.finish();return Optional.of(new PlayEvent(record.tag(),connection,player,packet,admission));
    }
    /** Inspect the next owner packet without consuming it; the Play observer consumes it. */
    boolean hasPlayPacket(long connection)throws ProtocolException{
        owner();if(mode!=Mode.REPLAY)throw new IllegalStateException("not replaying");
        var record=inputs.peek();if(record==null||record.tag()!=JAVA_PLAY_PACKET)return false;
        return new PacketReader(record.body()).varLong()==connection;
    }
    byte[] peekPlayPacket(long connection)throws ProtocolException{
        if(!hasPlayPacket(connection))return null;
        var r=new PacketReader(inputs.peek().body());r.varLong();return r.rest(Integer.MAX_VALUE);
    }
    /** Peek at a Play lifecycle event without consuming an owner answer. */
    Optional<PlayEvent> peekPlayEvent()throws ProtocolException{
        owner();if(mode!=Mode.REPLAY)throw new IllegalStateException("not replaying");
        var record=inputs.peek();if(record==null||record.tag()<JAVA_PLAY_PACKET||record.tag()>JAVA_PLAY_FINAL_OPTIONS)
            return Optional.empty();
        long connection=new PacketReader(record.body()).varLong();
        return Optional.of(new PlayEvent(record.tag(),connection,null,new byte[0]));
    }
    boolean hasNextTick(){
        owner();if(mode!=Mode.REPLAY)throw new IllegalStateException("not replaying");
        for(var record:inputs){
            if(record.tag()==SAVED)continue;
            return record.tag()==TICK;
        }
        return false;
    }
    /** A saver's nonempty completion is handed over between ticks (Calx SAVED=11). */
    public void savedBetweenTicks(List<LogLine> entries){
        owner();if(mode==Mode.REPLAY)throw new IllegalStateException("save results come from replay input");
        if(entries.isEmpty()||mode==Mode.LIVE)return;
        if(entries.size()>1_048_576)throw new IllegalArgumentException("too many save log lines");
        var body=new PacketWriter().varInt(entries.size());
        for(var entry:entries)writeLine(body,entry);
        add(SAVED,body.toByteArray());
        for(var entry:entries)logged(entry.level,entry.thread,entry.message);
    }
    private void replaySaved()throws ProtocolException{
        while(!inputs.isEmpty()&&inputs.peek().tag()==SAVED){
            var reader=new PacketReader(inputs.remove().body());
            int count=reader.count(1_048_576);
            if(count==0||count>reader.remaining()/3)throw new ProtocolException("invalid SAVED line count");
            for(int i=0;i<count;i++){
                int level=reader.u8();
                if(level>2)throw new ProtocolException("invalid SAVED log level");
                String thread=reader.bool()?readText(reader):null;
                logged(level,thread,readText(reader));
            }
            reader.finish();
        }
    }
    private static String readText(PacketReader fields)throws ProtocolException{
        try{return StandardCharsets.UTF_8.newDecoder().decode(
                ByteBuffer.wrap(fields.byteArray(fields.remaining()))).toString();}
        catch(java.nio.charset.CharacterCodingException bad){throw new ProtocolException("invalid SAVED line UTF-8",bad);}
    }
    /** Drive a detached owner. This does not authenticate clients or open a world or listener. */
    void stockShutdown(boolean healthy,List<StockShutdownReceipt.Peer> peers){
        owner();if(mode!=Mode.RECORD||!stockViewAudit)throw new IllegalStateException("not recording stock shutdown");
        add(StockShutdownReceipt.TAG,new StockShutdownReceipt(ticks,healthy,peers).encode());
    }
    @FunctionalInterface interface AuditShutdown{void drain(StockShutdownReceipt receipt)throws IOException;}
    public void replayTicks(ReplayOwner target)throws IOException{replayTicks(target,null);}
    void replayTicks(ReplayOwner target,AuditShutdown shutdown)throws IOException{
        owner();Objects.requireNonNull(target);
        if(mode!=Mode.REPLAY)throw new IllegalStateException("not replaying");
        while(!inputs.isEmpty()){
            replaySaved();
            if(inputs.isEmpty())break;
            if(inputs.peek().tag()==StockShutdownReceipt.TAG){
                if(!stockAuditReplay||shutdown==null)throw new ProtocolException("unsupported stock shutdown receipt");
                var receipt=StockShutdownReceipt.decode(inputs.remove().body());
                if(receipt.ticks()!=ticks||!receipt.healthy())throw new ProtocolException("stock audit requires healthy terminal drain");
                shutdown.drain(receipt);
                replaySaved();
                if(!inputs.isEmpty())throw new ProtocolException("unconsumed input after stock shutdown "+inputs.peek().tag());
                finishReplay();return;
            }
            if(inputs.peek().tag()==StockReadyReceipt.TAG)
                throw new ProtocolException("recorded FULL publication was not available in tick "+ticks+": "+
                        StockReadyReceipt.decode(inputs.peek().body()));
            if(inputs.peek().tag()==StockWorkReceipt.TAG)
                throw new ProtocolException("recorded stock work cut was not executed at tick "+ticks);
            if(inputs.peek().tag()==StockCompletionReceipt.TAG)
                throw new ProtocolException("recorded stock Future observation not executed at tick "+ticks);
            if(inputs.peek().tag()==StockPlayReceipt.TAG||inputs.peek().tag()==StockViewReceipt.TAG)
                throw new ProtocolException("unexecuted stock Play/view receipt at tick "+ticks);
            if(inputs.peek().tag()==StockNaturalReceipt.TAG)
                throw new ProtocolException("recorded natural owner input not consumed at tick "+ticks);
            var r=new PacketReader(answer(TICK));long now=r.varLong();r.finish();ticks++;
            target.tick(now,this);
        }
        if(stockAuditReplay)throw new ProtocolException("missing stock shutdown receipt");
        finishReplay();
    }

    public void sent(long connection,byte[] packet)throws ProtocolException{
        owner();if(mode==Mode.LIVE)return;
        int id=new PacketReader(packet).varInt();
        byte[] body=new PacketWriter().varLong(connection).varInt(id).varInt(packet.length)
                .i32(xxh32(packet)).toByteArray();
        if(mode==Mode.RECORD)add(SENT,body);else compare(packets,body,"packet on connection "+connection);
    }
    /** Level follows Calx's info=0, warning=1, error=2 encoding. */
    public void logged(int level,String thread,String message){
        owner();if(mode==Mode.LIVE)return;
        var body=new PacketWriter();
        writeLine(body,new LogLine(level,thread,message));
        if(mode==Mode.RECORD)add(LOGGED,body.toByteArray());else compare(lines,body.toByteArray(),"log line "+message);
    }
    private static void writeLine(PacketWriter out,LogLine line){
        out.u8(line.level).bool(line.thread!=null);
        if(line.thread!=null)text(out,line.thread);
        text(out,line.message);
    }
    private static void text(PacketWriter w,String text){byte[] b=text.getBytes(StandardCharsets.UTF_8);w.varInt(b.length).raw(b);}
    private void compare(ArrayDeque<CalciteInputLog.Record> queue,byte[] body,String what){
        compared++;var expected=queue.poll();
        if(expected==null||!Arrays.equals(expected.body(),body))difference("different "+what);
    }
    private void difference(String message){differences++;if(first==null)first=new Difference(ticks,message);}

    /** Record the literal description and validated icon inputs, never a captured output packet. */
    public void startupServerList(WireServer.Status status){
        if(mode!=Mode.RECORD||closed||owner!=null||startupListWritten)
            throw new IllegalStateException("invalid startup server list");
        var icon=status.playServerData().icon();
        var fields=new PacketWriter().string(status.description(),4000).bool(icon.isPresent());
        icon.ifPresent(png->fields.byteArray(png,24_576));
        add(JAVA_SERVER_LIST,fields.toByteArray());startupListWritten=true;
    }

    /** Older Java recordings always advertised this historical literal and no icon. */
    public WireServer.Status replayServerList(int capacity){
        if(mode!=Mode.REPLAY||closed)throw new IllegalStateException("not replaying a server list");
        return new WireServer.Status(capacity,0,replayMotd,List.of(),replayIcon,false,"");
    }

    /** Flush after a completed owner pass. Metadata is written once before normal records. */
    public void startupPlugins(List<ReplayPluginRoster.Plugin> roster){
        if(closed||owner!=null)throw new IllegalStateException("startup roster must precede owner activity");
        if(recording==null)throw new IllegalStateException("not recording");recording.startupPlugins(roster);
    }
    public void playerFile(CalciteInputLog.PlayerFile file){
        owner();if(recording==null)throw new IllegalStateException("not recording");recording.playerFile(file);
    }
    public void flush(){
        if(recording==null)return;
        try{output.write(recording.take());output.flush();}catch(IOException bad){throw new UncheckedIOException(bad);}
    }
    /** Count unproduced output and reject unconsumed input rather than claiming a match. */
    public void finishReplay(){
        owner();if(mode!=Mode.REPLAY)return;
        if(consumedLevelSeeds!=levelSeeds.size())difference("unconsumed recorded level seed");
        while(!packets.isEmpty()){packets.remove();compared++;difference("missing packet");}
        while(!lines.isEmpty()){lines.remove();compared++;difference("missing log line");}
        if(!inputs.isEmpty())difference("unconsumed input record "+inputs.peek().tag());
        if(torn!=0)difference("truncated input log tail ("+torn+" bytes)");
    }
    /** Close after the owner has stopped. */
    @Override public void close(){
        if(closed)return;
        try{flush();}finally{
            closed=true;
            if(output!=null)try{output.close();}catch(IOException bad){throw new UncheckedIOException(bad);}
        }
    }

    // xxHash32 with seed zero, as used by Calx SENT records.
    private static int xxh32(byte[] data){
        final int p1=0x9E3779B1,p2=0x85EBCA77,p3=0xC2B2AE3D,p4=0x27D4EB2F,p5=0x165667B1;
        var b=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);int h;
        if(data.length>=16){int v1=p1+p2,v2=p2,v3=0,v4=-p1;
            while(b.remaining()>=16){v1=round(v1,b.getInt());v2=round(v2,b.getInt());v3=round(v3,b.getInt());v4=round(v4,b.getInt());}
            h=Integer.rotateLeft(v1,1)+Integer.rotateLeft(v2,7)+Integer.rotateLeft(v3,12)+Integer.rotateLeft(v4,18);
        }else h=p5;
        h+=data.length;
        while(b.remaining()>=4){h+=b.getInt()*p3;h=Integer.rotateLeft(h,17)*p4;}
        while(b.hasRemaining()){h+=Byte.toUnsignedInt(b.get())*p5;h=Integer.rotateLeft(h,11)*p1;}
        h^=h>>>15;h*=p2;h^=h>>>13;h*=p3;return h^(h>>>16);
    }
    private static int round(int a,int b){return Integer.rotateLeft(a+b*0x85EBCA77,13)*0x9E3779B1;}
}
