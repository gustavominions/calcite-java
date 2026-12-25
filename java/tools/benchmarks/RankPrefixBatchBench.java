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
        boolean overworld=args.length>1&&args[1].equals("overworld");
        if(args.length>1&&!overworld)throw new IllegalArgumentException("unknown workload "+args[1]);
        var source=ClimateBiomeSource.read(overworld?Map.of("type","minecraft:multi_noise","preset","minecraft:overworld"):full?Map.of("type","minecraft:the_end"):
                Map.of("type","minecraft:fixed","biome","minecraft:plains"));
        String setting=(!overworld&&full)?"minecraft:end":"minecraft:overworld";
        var level=overworld?(full?new NoiseTerrain.Level(-64,384):new NoiseTerrain.Level(-32,32)):full?new NoiseTerrain.Level(0,256):new NoiseTerrain.Level(-32,32);
        var times=new LinkedHashMap<ChunkPos,Long>();
        int n=args.length>2?Integer.parseInt(args[2]):full?5:2;
        if(n<1||n>5)throw new IllegalArgumentException("span must be 1..5");
        long seed=args.length>3?Long.parseLong(args[3]):42;
        int originX=args.length>4?Integer.parseInt(args[4]):(overworld?-3:full?64:-3);
        int originZ=args.length>5?Integer.parseInt(args[5]):-1;
        for(int x=0;x<n;x++)for(int z=0;z<n;z++)
            times.put(new ChunkPos(originX+x,originZ+z),50L+x*10+z);
        var centers=new ArrayList<>(times.keySet());
        var ticks=codec();
        var cachedFacts=FeatureFacts.open(facts);
        long start=System.nanoTime();
        var batch=mode.equals("baseline")?null:overworld?
                FreshUnstructuredBatch.overworld(centers,seed,level,surfaces,carvers,cachedFacts,templates):full?FreshUnstructuredBatch.end(centers,seed,surfaces,carvers,facts,templates)
                :FreshUnstructuredBatch.fixedPlainsSmokeTest(centers,seed,surfaces,carvers,facts,templates);
        Map<ChunkPos,FreshStockLighting.Generated> actual=null;
        if(!mode.equals("baseline")) {
            if(args.length>6) {
                var streamed=new LinkedHashMap<ChunkPos,FreshStockLighting.Generated>();
                long begun=start;
                java.util.function.BiConsumer<ChunkPos,FreshStockLighting.Generated> accept=(p,v)->{
                    if(streamed.isEmpty())System.out.printf(java.util.Locale.ROOT,"first %s %.3fms%n",p,(System.nanoTime()-begun)/1e6);
                    if(streamed.put(p,v)!=null)throw new AssertionError("duplicate completed center "+p);
                };
                switch(args[6]) {
                    case "progressive" -> batch.generate(overworld||!full,ticks,times,accept);
                    case "anchor-reuse" -> batch.generateAnchorReuse(overworld||!full,ticks,times,accept);
                    case "anchor" -> batch.generateAnchorFirst(overworld||!full,ticks,times,accept);
                    default -> throw new IllegalArgumentException("progressive|anchor|anchor-reuse");
                }
                actual=Map.copyOf(streamed);
            } else {
                while(batch.advance()) {}
                actual=batch.finish(overworld||!full,ticks,times);
            }
        }
        double batchMs=(System.nanoTime()-start)/1e6;
        var stockMemo=StockTerrainMemo.bounded(!overworld&&full);
        var expected=new LinkedHashMap<ChunkPos,FreshStockLighting.Generated>();
        start=System.nanoTime();
        if(!mode.equals("batch")) for(var center:centers) {
            var cohort=FreshStockDecoration.withoutStructures(center,setting,seed,level,source,surfaces,carvers,cachedFacts,templates)
                    .withStockTerrainMemo(stockMemo);
            while(cohort.advance()) {}
            expected.put(center,FreshStockLighting.finish(center,cohort.take().orElseThrow(),overworld||!full,ticks,times.get(center)));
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
                    actual==null?stockMs:batchMs,batch==null?"stock":batch.jobs()+"/"+batch.historyStats()+"/"+batch.residency()+"/"+batch.anchorReuseStats(),stockMemo.snapshot(),java.util.HexFormat.of().formatHex(hash.digest()));
            return;
        }
        for(var center:centers) check(center,level,expected.get(center),actual.get(center));
        if(n>1&&(batch.jobs().terrain()>=225*n*n||batch.jobs().decoration()>=94*n*n
                ||batch.jobs().snapshots()>=9*n*n))throw new AssertionError("no work was shared: "+batch.jobs());
        try {
            FreshUnstructuredBatch.end(List.of(new ChunkPos(0,0),new ChunkPos(5,0)),42L,
                    surfaces,carvers,facts,templates);
            throw new AssertionError("oversized cluster was not rejected");
        } catch(IllegalArgumentException expectedException) {
            if(!expectedException.getMessage().contains("5 by 5"))throw expectedException;
        }
        System.out.printf(java.util.Locale.ROOT,"%s %d centers baseline_with_memo_ms %.3f batch_ms %.3f %s %s%n",
                setting,centers.size(),stockMs,batchMs,batch.jobs()+"/"+batch.historyStats()+"/"+batch.residency()+"/"+batch.anchorReuseStats(),stockMemo.snapshot());
    }

    private static void append(java.security.MessageDigest hash,byte[] bytes) {
        for(int i=3;i>=0;i--)hash.update((byte)(bytes.length>>>(i*8)));
        hash.update(bytes);
    }

    static void check(ChunkPos at,NoiseTerrain.Level level,FreshStockLighting.Generated expected,FreshStockLighting.Generated actual)throws Exception {
        if(!Arrays.equals(expected.full().packet().encode(),actual.full().packet().encode())
                || !Arrays.equals(expected.document().bytes(),actual.document().bytes())
                || !Arrays.equals(ChunkSidecarNbt.write(EntityChunkData.writeCurrent(at,expected.entities())),
                                  ChunkSidecarNbt.write(EntityChunkData.writeCurrent(at,actual.entities())))
                || !Arrays.equals(ChunkSidecarNbt.write(PoiChunkData.writeCurrent(new PoiChunkData.Chunk(
                                  level.minY()>>4,level.height()>>4,expected.pois()))),
                                  ChunkSidecarNbt.write(PoiChunkData.writeCurrent(new PoiChunkData.Chunk(
                                  level.minY()>>4,level.height()>>4,actual.pois()))))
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

    static SavedChunkTicks codec() {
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
