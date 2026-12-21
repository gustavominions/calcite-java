package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.Named;
import calcite.wire.NbtCodec.Tag;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Benchmarked batches must retain the exact detached packet, save, tick and sidecar output. */
public final class RankPrefixBatchBench {
    public static void main(String[] args) throws Exception {
        var surfacePath=System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        var carverPath=System.getenv("CALCITE_TEST_CARVER_ASSETS");
        var factsPath=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        var bundlePath=System.getenv("CALCITE_TEST_VANILLA_BUNDLE");
        if(surfacePath==null||carverPath==null||factsPath==null||bundlePath==null) {
            throw new IllegalArgumentException("set CALCITE_TEST_SURFACE_ASSETS, CALCITE_TEST_CARVER_ASSETS, "
                    +"CALCITE_TEST_FEATURE_FACTS, and CALCITE_TEST_VANILLA_BUNDLE");
        }
        var surfaces=SurfaceAssets.open(Path.of(surfacePath));
        var carvers=CarverAssets.open(Path.of(carverPath));
        var facts=Path.of(factsPath);
        var templates=StockStructureTemplates.open(Path.of(bundlePath));
        String mode=args.length==0?"check":args[0];
        if(!List.of("check","baseline","batch","benchmark").contains(mode))
            throw new IllegalArgumentException("check|baseline|batch|benchmark");
        boolean full=!mode.equals("check");
        var source=ClimateBiomeSource.read(full?Map.of("type","minecraft:the_end"):
                Map.of("type","minecraft:fixed","biome","minecraft:plains"));
        String setting=full?"minecraft:end":"minecraft:overworld";
        var level=full?new NoiseTerrain.Level(0,256):new NoiseTerrain.Level(-32,32);
        var times=new LinkedHashMap<ChunkPos,Long>();
        int n=full?5:2;
        for(int x=0;x<n;x++)for(int z=0;z<n;z++)
            times.put(new ChunkPos((full?64:-3)+x,z-1),50L+x*10+z);
        var centers=new ArrayList<>(times.keySet());
        var ticks=codec();
        var batch=full?FreshUnstructuredBatch.end(centers,42L,surfaces,carvers,facts,templates)
                :FreshUnstructuredBatch.fixedPlainsSmokeTest(centers,42L,surfaces,carvers,facts,templates);
        long start=System.nanoTime();
        Map<ChunkPos,FreshStockLighting.Generated> actual=null;
        if(!mode.equals("baseline")) {
            while(batch.advance()) {}
            actual=batch.finish(!full,ticks,times);
        }
        double batchMs=(System.nanoTime()-start)/1e6;
        var stockMemo=StockTerrainMemo.bounded();
        var expected=new LinkedHashMap<ChunkPos,FreshStockLighting.Generated>();
        start=System.nanoTime();
        if(!mode.equals("batch")) for(var center:centers) {
            var cohort=FreshStockDecoration.withoutStructures(center,setting,42L,level,source,surfaces,carvers,facts,templates)
                    .withStockTerrainMemo(stockMemo);
            while(cohort.advance()) {}
            expected.put(center,FreshStockLighting.finish(center,cohort.take().orElseThrow(),!full,ticks,times.get(center)));
        }
        double stockMs=(System.nanoTime()-start)/1e6;
        if(mode.equals("batch")||mode.equals("baseline")) {
            var data=actual==null?expected:actual;
            var hash=java.security.MessageDigest.getInstance("SHA-256");
            for(var center:centers) {
                var row=data.get(center);
                var packet=row.full().packet();
                var entities=packet.blockEntities().stream().map(e->new ChunkPacket.BlockEntity(
                        e.packedXz(),e.y(),e.kind(),canonical(e.data()))).toList();
                append(hash,new ChunkPacket(center,packet.heightmaps(),packet.sections(),entities,packet.light()).encode());
                append(hash,normalized(row.document().tag()));
            }
            System.out.printf(java.util.Locale.ROOT,"%s %d %.3f %s %s %s%n",mode,centers.size(),
                    actual==null?stockMs:batchMs,batch.jobs(),stockMemo.snapshot(),java.util.HexFormat.of().formatHex(hash.digest()));
            return;
        }
        for(var center:centers) check(center,expected.get(center),actual.get(center));
        if(batch.jobs().terrain()>=225*n*n||batch.jobs().decoration()>=94*n*n
                ||batch.jobs().snapshots()>=9*n*n)throw new AssertionError("no work was shared: "+batch.jobs());
        try {
            FreshUnstructuredBatch.end(List.of(new ChunkPos(0,0),new ChunkPos(5,0)),42L,
                    surfaces,carvers,facts,templates);
            throw new AssertionError("oversized cluster was not rejected");
        } catch(IllegalArgumentException expectedException) {
            if(!expectedException.getMessage().contains("5 by 5"))throw expectedException;
        }
        System.out.printf(java.util.Locale.ROOT,"%s %d centers baseline_with_memo_ms %.3f batch_ms %.3f %s %s%n",
                setting,centers.size(),stockMs,batchMs,batch.jobs(),stockMemo.snapshot());
    }

    private static void append(java.security.MessageDigest hash,byte[] bytes) {
        for(int i=3;i>=0;i--)hash.update((byte)(bytes.length>>>(i*8)));
        hash.update(bytes);
    }

    private static void check(ChunkPos at,FreshStockLighting.Generated expected,FreshStockLighting.Generated actual)throws Exception {
        if(!Arrays.equals(expected.full().packet().encode(),actual.full().packet().encode())
                || !Arrays.equals(normalized(expected.document().tag()),normalized(actual.document().tag()))
                || !expected.full().ticks().equals(actual.full().ticks())
                || !expected.entities().equals(actual.entities()) || !expected.pois().equals(actual.pois()))
            throw new AssertionError("batch output differs at "+at);
    }

    private static byte[] normalized(Tag tag)throws Exception {
        return NbtCodec.writeNamed(new Named("",canonical(tag)));
    }

    private static Tag canonical(Tag tag) {
        if(tag instanceof CompoundTag c) {
            var sorted=new TreeMap<String,Tag>();
            c.children().forEach((key,child)->sorted.put(key,canonical(child)));
            return new CompoundTag(sorted);
        }
        if(tag instanceof ListTag l)return new ListTag(l.elementType(),l.elements().stream().map(RankPrefixBatchBench::canonical).toList());
        return tag;
    }

    private static SavedChunkTicks codec() {
        var blocks=VanillaWorldRegistries.v26_4_1();
        return new SavedChunkTicks(new SavedChunkTicks.Names() {
            public String name(int id) {
                var text=blocks.commandText(id);
                int n=text.indexOf('[');
                return n<0?text:text.substring(0,n);
            }
            public int id(String key) { return blocks.blockStates().decode(new NbtCodec.StringTag(key)); }
        },new SavedChunkTicks.Names() {
            public String name(int id) { return switch(id) {
                case 1 -> "minecraft:water";
                case 2 -> "minecraft:lava";
                default -> throw new IllegalArgumentException("unknown fluid tick");
            }; }
            public int id(String key) { return switch(key) {
                case "minecraft:water" -> 1;
                case "minecraft:lava" -> 2;
                default -> throw new IllegalArgumentException("unknown fluid tick");
            }; }
        });
    }
}
