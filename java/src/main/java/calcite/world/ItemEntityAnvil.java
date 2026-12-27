package calcite.world;

import calcite.plugin.TypedItemEntityRegistry;
import calcite.runtime.DeclaredEntityStorage;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.Tag;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Entity-sidecar storage under an exclusively owned world lease. Unknown entities are retained. */
public final class ItemEntityAnvil {
    public record Snapshot(ChunkPos position, Optional<String> digest, CompoundTag root, List<CompoundTag> entities) {
        public Snapshot {
            Objects.requireNonNull(position); Objects.requireNonNull(digest); Objects.requireNonNull(root);
            entities = List.copyOf(entities);
        }
    }
    private record Clear(boolean external,byte[] record) {
        boolean matches(Clear actual) {
            return external==actual.external && Arrays.equals(record,actual.record);
        }
    }
    private record Publication(byte[] payload,Clear clear) {}
    private record Region(int x,int z) {}
    @FunctionalInterface interface Journal {
        void beforeWrite(Map<ChunkPos,byte[]> compressed) throws IOException;
    }
    private final Path directory;
    private final Journal journal;
    public ItemEntityAnvil(Path directory) { this(directory,null); }
    ItemEntityAnvil(Path directory,Journal journal) {
        this.directory=Objects.requireNonNull(directory).toAbsolutePath().normalize();
        this.journal=journal;
    }

    /**
     * Explicit named-only sidecar view retaining this region/journal owner and
     * an immutable declaration registry. The normal stock saver is unchanged.
     */
    public DeclaredEntityStorage declaredStorage(TypedItemEntityRegistry registry) {
        return new DeclaredEntityStorage(this,registry);
    }

    public synchronized Snapshot read(ChunkPos pos) throws IOException {
        var bytes = bytes(pos);
        return bytes.isEmpty() ? absent(pos) : decode(pos,bytes.orElseThrow());
    }

    private static Snapshot absent(ChunkPos pos) {
        return new Snapshot(pos,Optional.empty(),EntityChunkData.writeCurrent(pos,List.of()),List.of());
    }

    private static Snapshot decode(ChunkPos pos,byte[] bytes)throws IOException {
        var named = NbtCodec.readNamed(bytes, NbtCodec.DEFAULT_LIMITS);
        if (!(named.tag() instanceof CompoundTag root)) throw new IOException("entity sidecar root is not a compound");
        try {
            var decoded = EntityChunkData.readCurrent(pos, root);
            Tag members = root.children().get("Entities");
            // Native EntityStorage loads an omitted list as empty. The enclosing slot still exists.
            boolean typed = members == null || members instanceof ListTag list
                    && list.elements().size() == decoded.entities().size()
                    && (list.elements().isEmpty() || list.elementType() == 10);
            if (decoded.placement() != EntityChunkData.Placement.RIGHT || !decoded.diagnostics().isEmpty() || !typed)
                throw new IOException("unsafe entity sidecar at " + pos);
            return new Snapshot(pos, Optional.of(SavedWorldWritePlan.digest(bytes)), root, decoded.entities());
        } catch (IllegalArgumentException invalid) { throw new IOException("unsupported entity sidecar at " + pos, invalid); }
    }
    /** Read-only evidence that the actual saved entity slot contains no
     * rows. Absent slot is native empty storage. Keep external streams
     * (even a decoded empty one) outside this narrow inline/absent proof;
     * unreadable or malformed storage still throws. */
    public synchronized boolean provesEmpty(ChunkPos pos)throws IOException {
        var external=directory.resolve(pos.externalFilename());
        if(!Files.notExists(external,LinkOption.NOFOLLOW_LINKS))return false;
        var snapshot=read(pos);
        return snapshot.entities().isEmpty()&&Files.notExists(external,LinkOption.NOFOLLOW_LINKS);
    }

    /** Install generated entities only into an absent sidecar, preserving every existing section. */
    public synchronized boolean initializeIfAbsent(ChunkPos pos,List<CompoundTag> entities,int timestamp,
                                                   Runnable beginWrite)throws IOException {
        var prior=read(pos);
        if(prior.digest().isPresent())return false;
        write(Map.of(pos,prior),Map.of(pos,List.copyOf(entities)),timestamp,beginWrite);
        return true;
    }
    private Optional<byte[]> bytes(ChunkPos pos) throws IOException {
        try (var region = AnvilRegionFile.openReadOnly(directory, pos.regionX(), pos.regionZ())) {
            if (!region.diagnostics().isEmpty()) throw new IOException("unsafe entity region at " + pos);
            return region.read(pos);
        } catch (NoSuchFileException missing) {
            Path region = directory.resolve("r." + pos.regionX() + "." + pos.regionZ() + ".mca");
            if (!Files.notExists(region, LinkOption.NOFOLLOW_LINKS)) throw missing;
            return Optional.empty();
        }
    }

    private Clear clearWitness(AnvilRegionFile region,ChunkPos pos)throws IOException {
        boolean external=region.isExternal(pos);
        var sidecar=directory.resolve(pos.externalFilename());
        if(external) {
            if(!Files.isRegularFile(sidecar,LinkOption.NOFOLLOW_LINKS))
                throw new IOException("entity slot clear requires a regular external stream at "+pos);
        } else if(!Files.notExists(sidecar,LinkOption.NOFOLLOW_LINKS))
            throw new IOException("entity slot clear refuses an external or orphan sidecar at "+pos);
        var record=external ? region.readJournalRecord(pos) : region.readInlineRecord(pos);
        return new Clear(external,record.orElseThrow(()->new IOException("entity slot disappeared before clear at "+pos)));
    }
    /**
     * Compare all inputs and prepare all compressed bodies before writing any member. A failed
     * multi-region write can be partial and must be treated as an uncertain world save.
     */
    public synchronized Map<ChunkPos,Snapshot> write(Map<ChunkPos,Snapshot> before,
            Map<ChunkPos,List<CompoundTag>> entities, int timestamp, Runnable beginWrite) throws IOException {
        return write(before,entities,timestamp,beginWrite,journal);
    }
    synchronized Map<ChunkPos,Snapshot> write(Map<ChunkPos,Snapshot> before,Map<ChunkPos,List<CompoundTag>> entities,
            int timestamp,Runnable beginWrite,Journal journal)throws IOException {
        if (!before.keySet().equals(entities.keySet())) throw new IllegalArgumentException("entity write keys differ");
        Objects.requireNonNull(beginWrite);
        var ordered = before.keySet().stream().sorted(Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z)).toList();
        var result = new LinkedHashMap<ChunkPos,Snapshot>();
        var edits = new LinkedHashMap<ChunkPos,Publication>();
        var clearRegions = new HashSet<Region>();
        for (var pos : ordered) {
            var prior = before.get(pos);
            if (!pos.equals(prior.position()) || !read(pos).digest().equals(prior.digest()))
                throw new IOException("entity sidecar changed before save at " + pos);
            var rows = new ArrayList<Tag>(entities.get(pos));
            if(rows.isEmpty()){
                // EntityStorage clears a known slot, but never materializes an already absent one.
                var empty=absent(pos);
                result.put(pos,empty);
                if(prior.digest().isPresent()){
                    try(var region=AnvilRegionFile.openReadOnly(directory,pos.regionX(),pos.regionZ())){
                        if(!region.diagnostics().isEmpty())throw new IOException("unsafe entity region at "+pos);
                        var witness=clearWitness(region,pos);
                        if(!region.read(pos).map(SavedWorldWritePlan::digest).equals(prior.digest()))
                            throw new IOException("entity sidecar changed before clear at "+pos);
                        edits.put(pos,new Publication(null,witness));
                        clearRegions.add(new Region(pos.regionX(),pos.regionZ()));
                    }
                }
                continue;
            }
            var fields = new LinkedHashMap<String,Tag>(prior.root().children());
            fields.put("Entities", new ListTag(10, rows));
            var root = new CompoundTag(fields);
            byte[] body = NbtCodec.writeNamed(new NbtCodec.Named("", root));
            var checked=decode(pos,body);
            result.put(pos,checked);
            edits.put(pos,new Publication(AnvilCompression.DEFLATE.compress(body),null));
        }
        var regions = new LinkedHashMap<Region,AnvilRegionFile>();
        var byRegion = new LinkedHashMap<Region,List<Map.Entry<ChunkPos,Publication>>>();
        try {
            for (var entry : edits.entrySet()) {
                var pos=entry.getKey();
                var edit=entry.getValue();
                var key = new Region(pos.regionX(), pos.regionZ());
                var region = regions.get(key);
                if (region == null) {
                    region = clearRegions.contains(key) ? AnvilRegionFile.openForReplay(directory,key.x(),key.z(),false)
                            : AnvilRegionFile.open(directory, key.x(), key.z(), true);
                    regions.put(key, region);
                    if (!region.diagnostics().isEmpty()) throw new IOException("unsafe writable entity region");
                }
                if(edit.clear()!=null)region.checkReplacePreflight(pos);
                else region.checkEncodedReplacePreflight(pos,edit.payload().length,AnvilCompression.DEFLATE);
                byRegion.computeIfAbsent(key, ignored -> new ArrayList<>()).add(entry);
            }
            // Recheck after obtaining the writable handles, before the first payload.
            for (var entry : edits.entrySet()) {
                var pos=entry.getKey();
                var edit=entry.getValue();
                var region = regions.get(new Region(pos.regionX(), pos.regionZ()));
                var actual = region.read(pos).map(SavedWorldWritePlan::digest);
                if (!actual.equals(before.get(pos).digest())) throw new IOException("entity region changed at " + pos);
                if(edit.clear()!=null&&!edit.clear().matches(clearWitness(region,pos)))
                    throw new IOException("entity slot changed before clear at "+pos);
            }
            if (!edits.isEmpty() && journal!=null) {
                var records=new LinkedHashMap<ChunkPos,byte[]>();
                edits.forEach((pos,edit)->records.put(pos,edit.payload()));
                journal.beforeWrite(records);
            }
            if (!edits.isEmpty()) beginWrite.run();
            for (var region : byRegion.entrySet()) publishRegion(regions.get(region.getKey()), region.getValue(), timestamp);
        } finally {
            IOException failure = null;
            for (var region : regions.values()) try { region.close(); }
            catch (IOException error) { if (failure == null) failure = error; else failure.addSuppressed(error); }
            if (failure != null) throw failure;
        }
        return Map.copyOf(result);
    }

    private static void publishRegion(AnvilRegionFile region, List<Map.Entry<ChunkPos,Publication>> edits, int timestamp)
            throws IOException {
        var batch = new ArrayList<AnvilRegionFile.EncodedChunk>();
        for (var entry : edits) {
            var edit = entry.getValue();
            if (edit.clear() == null) {
                batch.add(new AnvilRegionFile.EncodedChunk(entry.getKey(), edit.payload()));
                continue;
            }
            // A clear goes between region batches, so later chunks may use its released sectors.
            if (!batch.isEmpty()) {
                region.writePreflightBatch(batch, AnvilCompression.DEFLATE, timestamp);
                batch.clear();
            }
            var clear=edit.clear();
            if(clear.external())region.clearExternalPreflight(entry.getKey(),clear.record(),timestamp);
            else region.clearInlinePreflight(entry.getKey(),clear.record(),timestamp);
        }
        if (!batch.isEmpty()) region.writePreflightBatch(batch, AnvilCompression.DEFLATE, timestamp);
    }
}
