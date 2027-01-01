package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntArrayTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

public final class ItemEntityAnvilEmptyTest {
    public static void main(String[] args)throws Exception {
        Path world=Files.createTempDirectory("calcite-entity-slot");
        try{
            Path entities=world.resolve("entities");
            var store=new ItemEntityAnvil(entities);
            var first=new ChunkPos(0,0);
            var neighbor=new ChunkPos(1,0);
            var far=new ChunkPos(64,0);
            var writes=new AtomicInteger();
            var trulyEmpty=store.read(far);
            var empty=store.write(Map.of(far,trulyEmpty),Map.of(far,List.of()),11,writes::incrementAndGet).get(far);
            check(empty.digest().isEmpty() && writes.get()==0 && Files.notExists(entities),"absent empty slot remains absent");

            var marker=new CompoundTag(Map.of("id",new StringTag("minecraft:pig"),"kept",new IntTag(17)));
            var previous=store.write(Map.of(first,store.read(first),neighbor,store.read(neighbor)),
                    Map.of(first,List.of(marker),neighbor,List.of(marker)),77,writes::incrementAndGet);
            check(previous.get(first).entities().equals(List.of(marker)) && writes.get()==1,"wrote initial section");
            var sibling=framed(entities,neighbor);
            Path orphan=Files.write(entities.resolve(first.externalFilename()),new byte[]{6,5,4});
            rejects(()->store.write(Map.of(first,previous.get(first),far,trulyEmpty),
                            Map.of(first,List.of(),far,List.of(marker)),99,writes::incrementAndGet),
                    "external or orphan");
            check(writes.get()==1 && Files.notExists(entities.resolve("r.2.0.mca")),"orphan refusal precedes every write");
            check(Arrays.equals(Files.readAllBytes(orphan),new byte[]{6,5,4}),"orphan untouched");
            Files.delete(orphan);

            var cleared=store.write(Map.of(first,previous.get(first),far,trulyEmpty),
                    Map.of(first,List.of(),far,List.of()),123,writes::incrementAndGet);
            check(cleared.get(first).digest().isEmpty() && writes.get()==2,"cleared existing entity slot");
            check(Files.notExists(entities.resolve("r.2.0.mca")),"did not allocate region for fresh empty slot");
            var reopened=new ItemEntityAnvil(entities);
            check(reopened.read(first).digest().isEmpty(),"cleared section remains absent after reopen");
            try(var region=AnvilRegionFile.openReadOnly(entities,0,0)){
                check(region.readInlineRecord(first).isEmpty() && region.timestamp(first)==123,"native absent header and timestamp");
                check(Arrays.equals(region.readInlineRecord(neighbor).orElseThrow(),sibling)
                        && region.timestamp(neighbor)==77,"unchanged neighbor record and time");
            }
            rejects(()->reopened.write(Map.of(first,previous.get(first),far,trulyEmpty),
                            Map.of(first,List.of(),far,List.of(marker)),124,writes::incrementAndGet),"changed before save");
            check(writes.get()==2 && Files.notExists(entities.resolve("r.2.0.mca")),"stale clear does not publish another slot");
            batchesAroundClear(world.resolve("batch"));
            delayedAbsent(world.resolve("absent"));
            nativeAgePhases(world.resolve("ages"));
            omittedEntityList(world.resolve("omitted-list"));
            clearPadsWrittenRegion(world.resolve("short-region"));
            oversizedEntityClear(world.resolve("external"));
            System.out.println("entity sidecar checkpoint: empty-slot preflight and Calx clear-separated region batches");
        }finally{
            try(var files=Files.walk(world)){
                for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.delete(file);
            }
        }
    }

    private static void oversizedEntityClear(Path directory)throws Exception {
        var first=new ChunkPos(-1,0);
        var neighbor=new ChunkPos(-2,0);
        byte[] a=new byte[650_000], b=new byte[650_000];
        var random=new java.util.Random(2940);
        random.nextBytes(a); random.nextBytes(b);
        var pig=new CompoundTag(Map.of("id",new StringTag("minecraft:pig")));
        // An ordinary modded entity can exceed the 255-sector envelope without exceeding NBT limits.
        var large=new CompoundTag(Map.of("id",new StringTag("minecraft:pig"),
                "a",new calcite.wire.NbtCodec.ByteArrayTag(a),"b",new calcite.wire.NbtCodec.ByteArrayTag(b)));
        var journal=new LinkedHashMap<ChunkPos,byte[]>();
        var store=new ItemEntityAnvil(directory,records->{journal.clear();journal.putAll(records);});
        var snapshots=store.write(Map.of(first,store.read(first),neighbor,store.read(neighbor)),
                Map.of(first,List.of(large),neighbor,List.of(pig)),17,()->{});
        var side=directory.resolve(first.externalFilename());
        check(Files.size(side)>255L*AnvilRegionFile.SECTOR_BYTES,"actual external sidecar");
        byte[] sibling=framed(directory,neighbor), saved=Files.readAllBytes(side);

        // A replacement that appears during the publication callback must not be deleted.
        rejects(()->store.write(Map.of(first,snapshots.get(first)),Map.of(first,List.of()),18,()->{
            try { Files.move(side,directory.resolve("stored")); Files.write(side,new byte[]{1,2,3}); }
            catch(IOException error) { throw new java.io.UncheckedIOException(error); }
        }),"external clear source changed");
        check(Arrays.equals(Files.readAllBytes(side),new byte[]{1,2,3}),"replacement untouched");
        Files.delete(side); Files.move(directory.resolve("stored"),side);
        check(Arrays.equals(saved,Files.readAllBytes(side)),"original stream restored");
        check(store.read(first).entities().equals(List.of(large)),"no header mutation before clear proof");

        journal.clear();
        var cleared=store.write(Map.of(first,store.read(first)),Map.of(first,List.of()),19,()->{});
        check(journal.containsKey(first) && journal.get(first)==null,"real saver hands journal an entity tombstone");
        check(cleared.get(first).digest().isEmpty() && Files.notExists(side),"external stream and slot removed");
        try(var region=AnvilRegionFile.openReadOnly(directory,-1,0)) {
            check(!region.hasChunk(first)&&region.timestamp(first)==19,"cleared header and time");
            check(Arrays.equals(region.readInlineRecord(neighbor).orElseThrow(),sibling)
                    &&region.timestamp(neighbor)==17,"neighbor exact");
        }
        var reopened=new ItemEntityAnvil(directory);
        check(reopened.read(first).digest().isEmpty()&&reopened.read(neighbor).entities().equals(List.of(pig)),
                "real external entity removal survives reopen");
    }

    private static void clearPadsWrittenRegion(Path directory)throws Exception {
        var store = new ItemEntityAnvil(directory);
        var first = new ChunkPos(0,0);
        var neighbor = new ChunkPos(1,0);
        var pig = new CompoundTag(Map.of("id",new StringTag("minecraft:pig")));
        var before = store.write(Map.of(first,store.read(first),neighbor,store.read(neighbor)),
                Map.of(first,List.of(pig),neighbor,List.of(pig)),41,()->{});
        var file = directory.resolve("r.0.0.mca");
        byte[] padded = Files.readAllBytes(file);
        // The final sector has its entire frame, but its optional trailing zero padding is absent.
        int end = 3 * AnvilRegionFile.SECTOR_BYTES + framed(directory,neighbor).length;
        check(end < padded.length,"fixture actually has trailing padding");
        byte[] shortRegion = Arrays.copyOf(padded,end);
        Files.write(file,shortRegion);
        check(store.read(neighbor).equals(before.get(neighbor)), "read the full unpadded final frame");
        try (var preflight = AnvilRegionFile.openForReplay(directory,0,0,false)) {
            preflight.checkReplacePreflight(first);
        }
        check(Arrays.equals(Files.readAllBytes(file),shortRegion),"read and writable preflight do not pad");
        var orphan = directory.resolve(first.externalFilename());
        Files.createDirectory(orphan);
        Files.write(orphan.resolve("keep"),new byte[]{7});
        rejects(()->store.write(Map.of(first,before.get(first)),Map.of(first,List.of()),43,
                ()->{throw new AssertionError("unexpected publication");}),"external or orphan");
        check(Arrays.equals(Files.readAllBytes(file),shortRegion),"rejected owner mutation does not pad");
        Files.delete(orphan.resolve("keep"));
        Files.delete(orphan);

        store.write(Map.of(first,before.get(first)),Map.of(first,List.of()),43,()->{});
        // Native RegionFile.clear publishes the two header cells; close restores the zero padding.
        var expected = ByteBuffer.wrap(padded);
        expected.putInt(0,0).putInt(AnvilRegionFile.SECTOR_BYTES,43);
        check(Arrays.equals(Files.readAllBytes(file),padded),"successful clear pads to whole sectors");
        var reopened = new ItemEntityAnvil(directory);
        check(reopened.read(first).digest().isEmpty() && reopened.read(neighbor).equals(before.get(neighbor)),
                "cleared slot and byte-exact neighbor survive reopen");

        Files.write(file,shortRegion);
        Files.createDirectory(orphan);
        Files.write(orphan.resolve("keep"),new byte[]{7});
        try (var broken = AnvilRegionFile.openForReplay(directory,0,0,false)) {
            // Inject an I/O failure after the header was published; close must not write again.
            try {
                broken.clear(first,43);
                throw new AssertionError("expected sidecar deletion to fail");
            } catch (java.nio.file.DirectoryNotEmptyException failure) {
                check(Files.size(file)==end,"failed clear did not pad before close");
            }
        }
        check(Arrays.equals(Files.readAllBytes(file),Arrays.copyOf(padded,end)),
                "failed mutation close does not add padding or touch the neighbor");
    }

    private static void omittedEntityList(Path directory)throws Exception {
        var record=new ChunkPos(-1,0);
        var neighbor=new ChunkPos(-2,0);
        var marker=new StringTag("retained");
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION));
        fields.put("Position",new IntArrayTag(new int[]{record.x(),record.z()}));
        fields.put("extra",marker);
        var original=new CompoundTag(fields);
        var resident=new CompoundTag(Map.of("id",new StringTag("minecraft:pig")));
        var store=new ItemEntityAnvil(directory);
        try (var region=AnvilRegionFile.open(directory,-1,0,true)) {
            region.write(record,ChunkSidecarNbt.write(original),AnvilCompression.GZIP,17);
            region.write(neighbor,ChunkSidecarNbt.write(EntityChunkData.writeCurrent(neighbor,List.of(resident))),
                    AnvilCompression.DEFLATE,19);
        }
        byte[] old=framed(directory,record), sibling=framed(directory,neighbor);
        var saved=store.read(record);
        check(saved.digest().isPresent() && saved.entities().isEmpty() && saved.root().equals(original),
                "omitted Entities is empty, but still has an existing Anvil frame");
        check(Arrays.equals(old,framed(directory,record)),"opening an empty record does not normalize it on disk");
        var writes=new AtomicInteger();
        check(!store.initializeIfAbsent(record,List.of(resident),23,writes::incrementAndGet) && writes.get()==0,
                "generated entities do not overwrite an existing empty record");
        store.write(Map.of(record,saved),Map.of(record,List.of(resident)),29,writes::incrementAndGet);
        check(writes.get()==1,"owner can write entities into the existing validated slot");

        var reopened=new ItemEntityAnvil(directory).read(record);
        check(reopened.entities().equals(List.of(resident)) && marker.equals(reopened.root().children().get("extra")),
                "written entity and saved root metadata survive reopen");
        try(var region=AnvilRegionFile.openReadOnly(directory,-1,0)){
            check(region.timestamp(record)==29 && region.timestamp(neighbor)==19,"only the edited timestamp advances");
            check(Arrays.equals(region.readInlineRecord(neighbor).orElseThrow(),sibling),"adjacent compressed frame unchanged");
        }
        writeFixture(directory,record,fields,"Entities",new IntTag(0));
        rejects(()->store.read(record),"unsafe entity sidecar");
        writeFixture(directory,record,fields,"Position",new IntArrayTag(new int[]{10,10}));
        rejects(()->store.read(record),"unsafe entity sidecar");
        writeFixture(directory,record,fields,"DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION+1));
        rejects(()->store.read(record),"unsupported entity sidecar");
    }

    private static void writeFixture(Path directory,ChunkPos pos,Map<String,Tag> source,String key,Tag invalid) throws IOException {
        var changed=new LinkedHashMap<>(source);
        changed.put(key,invalid);
        try(var region=AnvilRegionFile.open(directory,pos.regionX(),pos.regionZ(),true)) {
            region.write(pos,ChunkSidecarNbt.write(new CompoundTag(changed)),AnvilCompression.DEFLATE,31);
        }
    }

    private static void batchesAroundClear(Path directory)throws Exception {
        var journals=new AtomicInteger();
        var store = new ItemEntityAnvil(directory,records->{journals.incrementAndGet();});
        var before = new LinkedHashMap<ChunkPos,ItemEntityAnvil.Snapshot>();
        var initial = new LinkedHashMap<ChunkPos,List<CompoundTag>>();
        var changed = new LinkedHashMap<ChunkPos,List<CompoundTag>>();
        var oldEntity = new CompoundTag(Map.of("id",new StringTag("minecraft:pig"),"kept",new IntTag(17)));
        var newEntity = new CompoundTag(Map.of("id",new StringTag("minecraft:pig"),"kept",new IntTag(18)));
        for (int x = 0; x < 6; x++) {
            var at = new ChunkPos(x,0);
            before.put(at,store.read(at));
            initial.put(at,List.of(oldEntity));
            if (x < 5) changed.put(at,x == 2 ? List.of() : List.of(newEntity));
        }
        var commits = new AtomicInteger();
        var saved = store.write(before,initial,21,commits::incrementAndGet);
        var file = directory.resolve("r.0.0.mca");
        var start = ByteBuffer.wrap(Files.readAllBytes(file));
        for (int x = 0; x < 6; x++) check(start.getInt(x * 4) == ((x + 2) << 8 | 1),"initial slot " + x);
        var previous = new LinkedHashMap<ChunkPos,ItemEntityAnvil.Snapshot>();
        changed.keySet().forEach(at -> previous.put(at,saved.get(at)));
        var wrongStore=new ItemEntityAnvil(directory);
        var pending=store.capture(previous,changed,22);
        var stale=store.capture(previous,changed,22);
        check(Arrays.equals(start.array(),Files.readAllBytes(file))&&commits.get()==1&&journals.get()==1,
                "capturing two complete cuts changed an MCA or journal counter");
        var exact=pending.journalRecords();
        check(List.copyOf(exact.keySet()).equals(List.copyOf(previous.keySet()))&&exact.get(new ChunkPos(2,0))==null,
                "captured nullable clear and insertion order");
        var a=new ChunkPos(0,0);var packed=exact.get(a).clone();
        Arrays.fill(exact.get(a),(byte)0);
        changed.put(a,List.of(oldEntity)); // caller changed its later live projection
        previous.clear();                  // neither mutable input is held by the writer
        rejects(()->wrongStore.publish(pending,commits::incrementAndGet),"foreign, stale");
        var receipt=store.publish(pending,commits::incrementAndGet);
        rejects(()->receipt.accept(stale),"foreign, stale");
        var accepted=receipt.accept(pending);
        check(accepted.get(a).entities().equals(List.of(newEntity))&&
                Arrays.equals(packed,Arrays.copyOfRange(framed(directory,a),5,5+packed.length)),
                "old captured body was not the actual inline payload");
        rejects(()->receipt.accept(pending),"already accepted");
        rejects(()->store.publish(pending,commits::incrementAndGet),"already issued");
        rejects(()->store.publish(stale,commits::incrementAndGet),"stale");
        check(commits.get()==2&&journals.get()==2,"one journal and commit per actual publication");
        var published = ByteBuffer.wrap(Files.readAllBytes(file));
        // Native storage/regions.calx publishes [0,1], clears [2], then publishes [3,4].
        int[] expected = {8,9,0,2,3,7};
        for (int x = 0; x < expected.length; x++) {
            int location = expected[x] == 0 ? 0 : expected[x] << 8 | 1;
            check(published.getInt(x * 4) == location,"native sector after the clear barrier: " + x);
            check(published.getInt(4096 + x * 4) == (x == 5 ? 21 : 22),"clear/write timestamp: " + x);
        }
        check(published.capacity() == 10 * AnvilRegionFile.SECTOR_BYTES,"no extra sectors past the two batches");
        var reopened = new ItemEntityAnvil(directory);
        for (int x = 0; x < expected.length; x++)
            check(reopened.read(new ChunkPos(x,0)).entities().equals(x == 2 ? List.of()
                    : x == 5 ? List.of(oldEntity) : List.of(newEntity)),"reopened entity payload: " + x);
    }

    private static CompoundTag agedItem(ChunkPos pos,int age){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:item"));
        f.put("UUID",new IntArrayTag(new int[]{0,1811,0,pos.x()+1}));
        f.put("Pos",new calcite.wire.NbtCodec.ListTag(6,List.of(new calcite.wire.NbtCodec.DoubleTag(pos.x()*16+8.5),
                new calcite.wire.NbtCodec.DoubleTag(64),new calcite.wire.NbtCodec.DoubleTag(8.5))));
        f.put("NoGravity",new calcite.wire.NbtCodec.ByteTag((byte)1));
        var stack=new LinkedHashMap<String,Tag>();stack.put("id",new StringTag("minecraft:stone"));stack.put("count",new IntTag(4));
        f.put("Item",new CompoundTag(stack));f.put("Health",new calcite.wire.NbtCodec.ShortTag((short)5));
        f.put("Age",new calcite.wire.NbtCodec.ShortTag((short)age));f.put("PickupDelay",new calcite.wire.NbtCodec.ShortTag((short)0));
        return new CompoundTag(f);
    }
    private static String agePhase(Path directory,String phase,ChunkPos a,ChunkPos b)throws IOException{
        var cold=new ItemEntityAnvil(directory);var s=new StringBuilder(phase);
        for(var at:List.of(a,b))s.append('\t').append(((calcite.wire.NbtCodec.ShortTag)cold.read(at).entities().getFirst().children().get("Age")).value());
        return s.append('\n').toString();
    }
    private static void nativeAgePhases(Path directory)throws Exception{
        var a=new ChunkPos(0,0);var b=new ChunkPos(1,0);var store=new ItemEntityAnvil(directory);
        var old=store.write(Map.of(a,store.read(a),b,store.read(b)),Map.of(a,List.of(agedItem(a,10)),b,List.of(agedItem(b,20))),1,()->{});
        var desired=new LinkedHashMap<ChunkPos,List<CompoundTag>>();
        desired.put(a,List.of(agedItem(a,11)));desired.put(b,List.of(agedItem(b,21)));
        var cut=store.capture(old,desired,7);
        var got=agePhase(directory,"held",a,b);
        desired.put(a,List.of(agedItem(a,13)));desired.put(b,List.of(agedItem(b,23)));
        var accepted=store.publish(cut,()->{}).accept(cut);
        got+=agePhase(directory,"accepted",a,b);
        store.write(accepted,desired,9,()->{});got+=agePhase(directory,"cold",a,b);
        try(var in=ItemEntityAnvilEmptyTest.class.getResourceAsStream("/calcite/runtime/stock-entity-checkpoint-native.tsv")){
            check(in!=null&&Arrays.equals(got.getBytes(java.nio.charset.StandardCharsets.UTF_8),in.readAllBytes()),
                    "complete captured entity age phases differed from pinned Calx owner");
        }
        System.out.println("native entity_io handoff transcript exact: held 10/20, accepted 11/21, cold 13/23; younger inputs untouched");
    }
    private static void delayedAbsent(Path directory)throws Exception{
        var store=new ItemEntityAnvil(directory);var other=new ItemEntityAnvil(directory);
        var a=new ChunkPos(0,0);var b=new ChunkPos(64,0);
        var row=new CompoundTag(Map.of("id",new StringTag("minecraft:pig")));
        var cut=store.capture(Map.of(a,store.read(a),b,store.read(b)),Map.of(a,List.of(),b,List.of(row)),81);
        check(cut.journalRecords().size()==1&&cut.journalRecords().containsKey(b)&&Files.notExists(directory),
                "absent-to-empty is not a clear; no region may exist yet");
        other.write(Map.of(a,other.read(a)),Map.of(a,List.of(row)),82,()->{});
        rejects(()->store.publish(cut,()->{throw new AssertionError("publication after absent source changed");}),"changed before save");
        check(Files.notExists(directory.resolve(b.regionFilename())),"no sibling handle opened for stale absent slot");
        var old=store.capture(Map.of(a,store.read(a)),Map.of(a,List.of(row)),83);
        var accepted=store.publish(old,()->{});
        store.write(Map.of(a,store.read(a)),Map.of(a,List.of(row)),84,()->{});
        rejects(()->accepted.accept(old),"stale");
        System.out.println("entity capture: 5 ordered before/after slots, known clear, exact immutable compressed body, no-op absent; foreign, duplicate and stale receipts refused; 6 physical slots cold");
    }

    private static byte[] framed(Path directory,ChunkPos pos)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(directory,pos.regionX(),pos.regionZ())){
            return region.readInlineRecord(pos).orElseThrow();
        }
    }

    @FunctionalInterface private interface Attempt { void run()throws IOException; }

    private static void rejects(Attempt attempt,String reason)throws IOException{
        try{attempt.run();}
        catch(IOException failure){if(failure.getMessage().contains(reason))return;throw failure;}
        throw new AssertionError("expected refusal: "+reason);
    }

    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
}
