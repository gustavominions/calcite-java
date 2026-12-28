package calcite.plugin;

import java.io.IOException;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import static calcite.plugin.CalciteV1StorageWire.*;

/** Opt-in provider session for an explicitly trusted, already-bound worker. */
public final class CalciteV1StorageSession {
    public static final int CALL_KIND_PROVIDER = 4;

    /** Shared across instances of the same plugin, not reset on reopen. */
    public static final class Account {
        private final AtomicLong serial = new AtomicLong();
        private volatile boolean disabled;

        public void disable() { disabled = true; }
    }

    @FunctionalInterface
    public interface Worker {
        Outcome call(CalciteV1Core host, CalciteV1.ContextToken token, int kind, long target, int inputLength);
        /** Called after the lent context has closed; must not throw. */
        default void release() {}
    }

    public record Outcome(OptionalInt status, Optional<String> fault) {
        public Outcome { Objects.requireNonNull(status); Objects.requireNonNull(fault); }
        public static Outcome finished(int status) { return new Outcome(OptionalInt.of(status), Optional.empty()); }
        public static Outcome faulted(String reason) { return new Outcome(OptionalInt.empty(), Optional.of(reason)); }
    }

    /** Facts from a committed original-style load, not a request to enable or load a plugin. */
    public record Offer(String plugin, String target, int format, long handle, long granted, long features,
                        Account account, Supplier<Worker> worker) {
        public Offer {
            Objects.requireNonNull(plugin);
            Objects.requireNonNull(target);
            Objects.requireNonNull(account);
            Objects.requireNonNull(worker);
        }
    }

    public sealed interface ReadResult permits Missing, Record, Sections, Broken, ReadFailed {}
    public record Missing() implements ReadResult {}
    /** No payload means a revisioned tombstone rather than an absent record. */
    public record Record(Revision revision, Optional<CalciteV1StorageSections.Value> payload) implements ReadResult {}
    public record Sections(Revision revision, CalciteV1StorageSections.State state) implements ReadResult {
        public CalciteV1StorageSections.Value joined(){return CalciteV1StorageSections.joinChunkSections(state);}
    }
    public record Broken(String reason) implements ReadResult {}
    public record ReadFailed(boolean retryable, String reason) implements ReadResult {}

    public sealed interface WriteResult permits Written, WriteConflict, WriteFailed {}
    public record Written() implements WriteResult {}
    public record WriteConflict() implements WriteResult {}
    public record WriteFailed(String reason) implements WriteResult {}

    public record Fence(Optional<Revision> base, Revision next) {
        public Fence { Objects.requireNonNull(base); Objects.requireNonNull(next); }
    }

    /** The caller lends an already synchronized journal mutation. */
    public record Write(Key key, Optional<Fence> fence, Optional<CalciteV1StorageSections.Value> nbt,
                        Optional<CalciteV1StorageSections.Entry> sections) {
        public Write {
            Objects.requireNonNull(key);
            Objects.requireNonNull(fence);
            Objects.requireNonNull(nbt);
            Objects.requireNonNull(sections);
        }
    }

    private final Offer offer;
    private final Thread owner = Thread.currentThread();
    private Worker live;
    private long sequence;
    private long storeHandle;
    private boolean opened;
    private boolean sections;
    private boolean calling;

    private CalciteV1StorageSession(Offer offer) { this.offer = offer; }

    /** Select the one enabled exact-target claim and require the pinned format. */
    public static CalciteV1StorageSession select(List<Offer> admitted, String target, int format) {
        Offer selected = null;
        for (Offer offer : admitted) {
            if (offer.account.disabled || !offer.target.equals(target)) continue;
            if (selected != null) throw problem("more than one storage provider claims " + target);
            selected = offer;
        }
        if (selected == null) throw problem("no negotiated storage provider claims " + target);
        if (selected.format != format)
            throw problem("the storage plugin does not offer pinned format " + Integer.toUnsignedString(format));
        return new CalciteV1StorageSession(selected);
    }

    /** The caller supplies the nonzero, fresh per-open handle; this session owns no filesystem. */
    public Optional<String> open(String world, String dimension, long handle) {
        owner();
        if (live != null || opened) throw new IllegalStateException("close the previous storage session first");
        Objects.requireNonNull(dimension);
        if (handle == 0) throw new IllegalArgumentException("storage handle must be nonzero");
        if (world.length() != 32) return Optional.of("invalid provider world ID");
        Revision worldId;
        try {
            worldId = new Revision(HexFormat.of().parseHex(world));
        } catch (IllegalArgumentException invalid) {
            return Optional.of("invalid provider world ID");
        }
        live = offer.worker.get();
        if (live == null) return Optional.of("could not create a storage worker");
        storeHandle = handle;
        sequence = 0;
        sections = false;
        try {
            Reply reply = call(new Open(worldId, dimension, offer.format, handle));
            if (reply instanceof Ok || reply instanceof SectionDeltas) {
                opened = true;
                sections = reply instanceof SectionDeltas;
                return Optional.empty();
            }
            discard();
            return Optional.of(reason(reply));
        } catch (CallProblem failed) {
            return Optional.of(failed.getMessage());
        }
    }

    public boolean takesSections() { owner(); return sections; }

    public Optional<String> instanceFault() {
        owner();
        return opened && live == null ? Optional.of("the storage callback faulted") : Optional.empty();
    }

    public ReadResult read(Key key) {
        owner();
        boolean split = sections && key.kind() == Kind.CHUNK;
        try {
            Reply reply = call(split ? new ReadSections(key.position()) : new Read(key));
            return switch (reply) {
                case Absent ignored -> new Missing();
                case Found found -> {
                    if (split) {
                        try {
                            yield new Sections(found.revision(), CalciteV1StorageSections.readProviderSnapshot(found));
                        } catch (IllegalArgumentException invalid) {
                            yield new Broken(invalid.getMessage());
                        }
                    }
                    byte[] bytes = found.nbt();
                    yield new Record(found.revision(), bytes.length == 0 ? Optional.empty()
                            : Optional.of(new CalciteV1StorageSections.Value(bytes)));
                }
                case Corrupt corrupt -> new Broken(corrupt.reason());
                case Failed failed -> new ReadFailed(failed.retryable(), failed.reason());
                default -> new ReadFailed(false, reason(reply));
            };
        } catch (CallProblem error) {
            return new ReadFailed(true, error.getMessage());
        }
    }

    /** The provider's uncompressed record, ready for the same NBT reader as an Anvil record. */
    public Optional<CalciteV1StorageSections.Value> load(Key key) throws IOException {
        return switch (read(key)) {
            case Missing ignored -> Optional.empty();
            case Record record -> record.payload();
            case Sections split -> Optional.of(CalciteV1StorageSections.joinChunkSections(split.state()));
            case Broken broken -> throw new IOException(broken.reason());
            case ReadFailed failed -> throw new IOException(failed.reason());
        };
    }

    public WriteResult write(Write write) {
        owner();
        if (write.fence.isEmpty()) return new WriteFailed("the provider requires a synced revision");
        long next = sequence + 1;
        Fence fence = write.fence.get();
        var mutation = new Mutation(next, fence.base, fence.next);
        Request request;
        if (write.sections.isPresent()) {
            if (!sections) return new WriteFailed("the provider did not negotiate section saves");
            var entry = write.sections.get();
            try {
                if (entry.encodedSize() > CalciteV1StorageSections.MAX_SECTION_PAYLOAD)
                    return new WriteFailed("section mutation is too large");
                request = new SaveSections(write.key.position(), mutation, entry.snapshot(), entry.encode());
            } catch (IllegalArgumentException invalid) {
                return new WriteFailed(invalid.getMessage());
            }
        } else if (sections && write.key.kind() == Kind.CHUNK) {
            return new WriteFailed("the provider requires section saves");
        } else if (write.nbt.isPresent()) {
            request = new Save(write.key, mutation, write.nbt.get().bytes());
        } else {
            request = new Delete(write.key, mutation);
        }
        try {
            Reply reply = call(request);
            if (reply instanceof Accepted) {
                sequence = next;
                return new Written();
            }
            if (reply instanceof Conflict) return new WriteConflict();
            return new WriteFailed(reason(reply));
        } catch (CallProblem failed) {
            return new WriteFailed(failed.getMessage());
        }
    }

    /** Actual pinned storage owners must distinguish a failed callback from an empty store. */
    public List<Long> checkedPresence(Key region)throws IOException {
        try{
            var reply=call(new Presence(region));
            if(reply instanceof Present present)return present.bitmap();
            throw new IOException(reason(reply));
        }catch(CallProblem failed){throw new IOException(failed.getMessage(),failed);}
    }
    public List<Position> checkedRegions(Kind kind)throws IOException {
        try{
            var reply=call(new Scan(kind));
            if(reply instanceof Regions regions)return regions.regions();
            throw new IOException(reason(reply));
        }catch(CallProblem failed){throw new IOException(failed.getMessage(),failed);}
    }

    public List<Long> presence(Key region) {
        try {
            return call(new Presence(region)) instanceof Present present ? present.bitmap() : List.of();
        } catch (CallProblem failed) {
            return List.of();
        }
    }

    public List<Position> regions(Kind kind) {
        try {
            return call(new Scan(kind)) instanceof Regions regions ? regions.regions() : List.of();
        } catch (CallProblem failed) {
            return List.of();
        }
    }

    public Optional<String> flush() {
        owner();
        long current = sequence;
        try {
            Reply reply = call(new Flush(current));
            if (reply instanceof Durable durable)
                return durable.sequence() == current ? Optional.empty() : Optional.of("incorrect provider durability sequence");
            return Optional.of(reason(reply));
        } catch (CallProblem failed) {
            return Optional.of(failed.getMessage());
        }
    }

    public Optional<String> close() {
        owner();
        opened = false;
        try {
            Reply reply = call(new Close());
            return reply instanceof Ok ? Optional.empty() : Optional.of(reason(reply));
        } catch (CallProblem failed) {
            return Optional.of(failed.getMessage());
        } finally {
            discard();
        }
    }

    private Reply call(Request request) {
        owner();
        if (live == null) throw problem("the storage instance is not live");
        if (offer.account.disabled) {
            discard();
            throw problem("the storage plugin is disabled");
        }
        byte[] input = encodeRequest(request);
        long id = offer.account.serial.incrementAndGet();
        var token = CalciteV1.ContextToken.make(CalciteV1.Scope.STORAGE, false,
                (int) Long.remainderUnsigned(id, 0xff_ffff) + 1,
                Long.divideUnsigned(id, 0xff_ffff) + 1);
        calling = true;
        try {
            Outcome outcome;
            byte[] output;
            try (var host = CalciteV1Core.storageLoan(new CalciteV1.Invocation(token, offer.granted, offer.features),
                    offer.plugin, input, storeHandle)) {
                outcome = Objects.requireNonNull(live.call(host, token, CALL_KIND_PROVIDER, offer.handle, input.length));
                output = host.output();
            } catch (RuntimeException fault) {
                discard();
                throw problem(Objects.toString(fault.getMessage(), "the storage callback failed"));
            }
            if (outcome.fault.isPresent()) {
                discard();
                throw problem(outcome.fault.get());
            }
            if (outcome.status.orElse(-1) < 0) {
                discard();
                throw problem("the storage callback did not finish");
            }
            return decodeReply(request, output).orElseThrow(() -> {
                discard();
                return problem("invalid storage wire v1 reply");
            });
        } finally {
            calling = false;
        }
    }

    private void discard() {
        Worker worker = live;
        live = null;
        storeHandle = 0;
        if (worker != null) worker.release();
    }

    private void owner() {
        if (Thread.currentThread() != owner || calling)
            throw new IllegalStateException("foreign or reentrant storage call");
    }

    private static String reason(Reply reply) {
        return switch (reply) {
            case Failed failed -> failed.reason();
            case Corrupt corrupt -> corrupt.reason();
            case Conflict ignored -> "provider revision conflict";
            default -> "unexpected storage reply";
        };
    }

    private static CallProblem problem(String why) { return new CallProblem(why); }

    private static final class CallProblem extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;
        CallProblem(String message) { super(message); }
    }
}
