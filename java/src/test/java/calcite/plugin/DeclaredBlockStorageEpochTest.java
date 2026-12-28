package calcite.plugin;

import calcite.world.*;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.io.IOException;
import static calcite.plugin.TrustedBlockDescriptorStageTest.*;

/** Actual frozen descriptor owner -> exclusive saved world -> physical named FULL Anvil state. */
public final class DeclaredBlockStorageEpochTest {
    static final ChunkPos CENTER=new ChunkPos(0,0),NEIGHBOR=new ChunkPos(1,0);
    static final int X=1,Y=64,Z=1;
    static CalciteV1PluginRuntime host(Path data)throws IOException{
        var target=new CalciteV1LoaderPreview.Target(1,779,1);
        var policy=new CalciteV1LoaderPreview.OperatorPolicy(Set.of("alpha","beta"),Map.of("alpha",rule("registries"),"beta",rule("registries","modded_clients")),CalciteV1LoaderPreview.Budgets.defaults());
        return new CalciteV1PluginRuntime(data,new CalciteV1DataService.Owners(){
            public UUID player(long handle){return null;}public String world(long handle){return null;}
        },handle->null,null,target,policy,16,5,Duration.ofSeconds(10),s->{});
    }
    static CalciteV1PluginRuntime.TrustedBlockRequest marble(boolean explicit)throws IOException{
        return req("marble",explicit?compound(Map.of("template",new StringTag("stone"))):compound(Map.of()),
                compound(Map.of("properties",compound(Map.of("axis",values("x","y","z"))),"default",compound(Map.of("axis",new StringTag("y"))))));
    }
    static CalciteV1PluginRuntime.TrustedBlockRequest slate()throws IOException{return req("slate",compound(Map.of()),null);}
    static ChunkNbtDocument seed(Path folder,ChunkPos pos)throws Exception{
        var vanilla=VanillaWorldRegistries.v26_4_1();var names=vanilla.blockStates();var biomes=vanilla.biomes();
        var stone=names.decode(new StringTag("minecraft:stone"));var dirt=names.decode(new StringTag("minecraft:dirt"));
        var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,names.size(),stone);
        blocks.set(2,0,2,dirt);
        var plains=new RuntimePalette(RuntimePalette.Kind.BIOMES,biomes.size(),biomes.decode(new StringTag("minecraft:plains")));
        var section=ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,names,blocks)
                .withPalette(RuntimePalette.Kind.BIOMES,biomes,plains).withLight(true,new NibbleLayer(15)).withLight(false,new NibbleLayer(0));
        var other=ChunkSectionNbt.create(5).withPalette(RuntimePalette.Kind.BLOCK_STATES,names,new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,names.size(),0))
                .withPalette(RuntimePalette.Kind.BIOMES,biomes,plains).withLight(true,new NibbleLayer(15));
        var document=ChunkNbtDocument.createFull(pos,-4).withSection(section).withSection(other);
        var fields=new LinkedHashMap<>(document.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
        var heights=new BitStorage(9,256);for(int i=0;i<256;i++)heights.set(i,144);
        var heightmaps=new LinkedHashMap<String,Tag>();
        for(var kind:List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES))
            heightmaps.put(kind.name(),new LongArrayTag(heights.words()));
        fields.put("Heightmaps",new CompoundTag(heightmaps));fields.put("fixture_retained",new StringTag("untouched"));document=document.withTag(new CompoundTag(fields));
        try(var file=AnvilRegionFile.open(folder,pos.regionX(),pos.regionZ(),true)){document.writeTo(file,AnvilCompression.DEFLATE,1);}
        return document;
    }
    static byte[] raw(Path folder,ChunkPos pos)throws Exception{
        try(var file=AnvilRegionFile.openReadOnly(folder,pos.regionX(),pos.regionZ())){return file.read(pos).orElseThrow();}
    }
    static Map<String,Tag> except(CompoundTag tag,String key){var result=new LinkedHashMap<>(tag.children());result.remove(key);return result;}
    public static void main(String[] args)throws Exception{
        String assets=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(assets==null){calcite.test.StandaloneSkip.missing("stock play assets");return;}
        Path temp=Files.createTempDirectory("declared-block-physical-owner"),world=temp.resolve("world");
        try{
            StockWorldInitializer.createFlat(world,Path.of(assets),42);
            var region=Files.createDirectories(world.resolve("dimensions/minecraft/overworld/region"));
            var original=seed(region,CENTER);seed(region,NEIGHBOR);var neighbor=raw(region,NEIGHBOR);
            int base=VanillaWorldRegistries.v26_4_1().blockStates().size();
            String digest;Tag named;DeclaredBlockStorage.Cell priorLeaseCell;
            try(var runtime=host(temp.resolve("plugins1"))){
                runtime.load(candidate("alpha","registries"));
                runtime.stageTrustedBlockDescriptors("alpha",List.of(marble(false)),false,false);runtime.freezeTrustedBlockDescriptors();
                var stale=runtime.trustedBlockEpoch();
                var generation=runtime.stageTrustedBlockDescriptors("alpha",List.of(marble(false),slate()),true,true);
                named=generation.facts().registry().names().encode(base); // non-default axis=x durable compound
                check(named instanceof CompoundTag,"non-default named state");
                try(var saved=SavedWorldStart.open(world)){
                    refuses(()->saved.openDeclaredBlockStorage(stale),"stale generation before physical publication");
                    check(Files.notExists(world.resolve("calcite-java-declared-block-epoch.txt")),"stale epoch left marker");
                    try(var storage=saved.openDeclaredBlockStorage(runtime.trustedBlockEpoch())){
                        refuses(()->runtime.stageTrustedBlockDescriptors("alpha",List.of(marble(false),slate()),true,false),"reload under active physical epoch");
                        refuses(runtime::trustedBlockEpoch,"second active epoch");
                        refuses(()->saved.registry(null),"ordinary registry while physical owner held");
                        var old=storage.readCell(X,Y,Z);eq(old.state(),new StringTag("minecraft:stone"));
                        var staleCell=storage.readCell(X,Y,Z);
                        refuses(()->storage.readCell(2,Y,2),"nonpassive stock cell");
                        refuses(()->storage.replace(old,new StringTag("outsider:unknown")),"unknown state");
                        refuses(()->storage.replace(old,new StringTag("minecraft:dirt")),"unapproved stock state");
                        var changed=storage.replace(old,named);eq(changed.state(),named);digest=changed.physicalSha256();priorLeaseCell=changed;
                        refuses(()->storage.replace(old,named),"consumed cell");
                        refuses(()->storage.replace(staleCell,named),"stale physical before-image");
                        var persisted=ChunkNbtDocument.read(raw(region,CENTER));
                        eq(except(persisted.tag(),"sections"),except(original.tag(),"sections"));
                        eq(except(persisted.section(4).orElseThrow().tag(),"block_states"),except(original.section(4).orElseThrow().tag(),"block_states"));
                        eq(persisted.section(5).orElseThrow().tag(),original.section(5).orElseThrow().tag());
                        check(Arrays.equals(neighbor,raw(region,NEIGHBOR)),"neighbor untouched");
                    }
                }
            }
            check(Files.isRegularFile(world.resolve("calcite-java-declared-block-epoch.txt")),"durable epoch marker missing");
            var after=raw(region,CENTER);
            refuses(()->{try(var ignored=SavedWorldStart.openForStockStartup(world,null,"world",0)){}},"ordinary server cannot admit named custom states");
            try(var runtime=host(temp.resolve("plugins2"))){
                runtime.load(candidate("alpha","registries"));
                var snapshot=runtime.stageTrustedBlockDescriptors("alpha",List.of(marble(false),slate()),false,false);runtime.freezeTrustedBlockDescriptors();
                try(var saved=SavedWorldStart.open(world);var storage=saved.openDeclaredBlockStorage(runtime.trustedBlockEpoch())){
                    var cold=storage.readCell(X,Y,Z);eq(cold.state(),named);eq(cold.physicalSha256(),digest);
                    refuses(()->storage.replace(priorLeaseCell,new StringTag("minecraft:stone")),"foreign retired physical receipt");
                    check(Arrays.equals(after,raw(region,CENTER)),"cold reopen did not rewrite NBT");
                    var decoded=SavedChunkFeed.readStored(region,new SavedChunkFeed.Dimension(-64,24,true),CENTER,snapshot.facts().registry()).orElseThrow();
                    eq(decoded.world().block(X,Y,Z),base);
                    runtime.revoke("alpha",CalciteV1Catalog.CAPABILITIES.get("registries"));
                    refuses(()->storage.replace(cold,new StringTag("minecraft:stone")),"revoked epoch mutation");
                    check(Arrays.equals(after,raw(region,CENTER)),"revoked epoch changed terrain");
                }
            }
            try(var runtime=host(temp.resolve("plugins3"))){
                runtime.load(candidate("alpha","registries"));
                runtime.stageTrustedBlockDescriptors("alpha",List.of(marble(true),slate()),false,false);runtime.freezeTrustedBlockDescriptors();
                try(var saved=SavedWorldStart.open(world)){
                    // Same numbering and passive facts, different actual native
                    // declaration. The physical marker refuses silent adoption.
                    refuses(()->saved.openDeclaredBlockStorage(runtime.trustedBlockEpoch()),"changed descriptor with identical numbering");
                }
            }
            try(var runtime=host(temp.resolve("plugins4"))){
                runtime.load(candidate("beta","registries","modded_clients"));
                runtime.stageTrustedBlockDescriptors("beta",List.of(req("glow",compound(Map.of("light",new IntTag(7))),null)),false,false);runtime.freezeTrustedBlockDescriptors();
                try(var saved=SavedWorldStart.open(world)){refuses(()->saved.openDeclaredBlockStorage(runtime.trustedBlockEpoch()),"nonpassive modded descriptor");}
            }
            check(Arrays.equals(after,raw(region,CENTER))&&Arrays.equals(neighbor,raw(region,NEIGHBOR)),"refusals changed saved terrain");
            System.out.println("actual exclusive SavedWorldStart declared epoch: frozen host lease, passive named state physical FULL CAS/force, unchanged light/heightmaps/neighbors, exact cold NBT/inline digest, stale/foreign/changed/revoked/nonpassive and ordinary startup refusals");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
