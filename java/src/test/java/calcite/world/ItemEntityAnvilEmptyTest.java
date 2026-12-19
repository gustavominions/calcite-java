package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.StringTag;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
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
            System.out.println("entity sidecar checkpoint clears known empty slots and preserves untouched records");
        }finally{
            try(var files=Files.walk(world)){
                for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.delete(file);
            }
        }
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
