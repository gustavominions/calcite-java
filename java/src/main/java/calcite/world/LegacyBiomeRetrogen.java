package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;

/** Complete the biome-only retrogen of an already lit, otherwise full saved column. */
final class LegacyBiomeRetrogen {
    private LegacyBiomeRetrogen() {}

    static Optional<ChunkNbtDocument> finish(ChunkNbtDocument doc,SavedChunkFeed.Dimension dimension,long seed)
            throws IOException {
        var fields=doc.tag().children();
        if(!(fields.get("DataVersion") instanceof IntTag version)
                ||version.value()!=ChunkNbtDocument.DATA_VERSION_26_4_1
                ||!(fields.get("retrogen") instanceof CompoundTag retro)
                ||!(fields.get("isLightOn") instanceof ByteTag lit)||lit.value()==0)
            return Optional.empty();
        var decoded=ChunkNbtSnapshot.savedRetrogen(retro);
        if(decoded==null)return Optional.empty();
        var r=decoded.children();
        if(!(r.get("target_status") instanceof StringTag target)||!full(target.value())
                ||r.get("has_below_zero_retrogen") instanceof ByteTag flag&&flag.value()!=0
                ||r.containsKey("has_below_zero_retrogen")&&!(r.get("has_below_zero_retrogen") instanceof ByteTag)
                ||!(r.get("statuses_to_rerun") instanceof ListTag statuses)||statuses.elements().isEmpty())
            return Optional.empty();
        for(var value:statuses.elements())
            if(!(value instanceof StringTag s)||!(s.value().equals("minecraft:biomes")||s.value().equals("biomes")))
                return Optional.empty();
        // Proto entities require a separate entity-sidecar handoff.
        if(fields.get("entities") instanceof ListTag entities&&!entities.elements().isEmpty())
            throw new IOException("biome retrogen has pending proto entities");
        var pos=doc.position();
        var registry=VanillaWorldRegistries.v26_4_1().biomes();
        int plains=ChunkProperties.vanilla26_4_1().plainsBiome();
        int min=dimension.minY(),count=dimension.sections();
        var sections=new HashMap<Integer,ChunkSectionNbt>();
        var quart=new RuntimePalette[count];
        var dense=new RuntimePalette[count];
        var layers=doc.sections();
        boolean anyNoise=layers.stream().anyMatch(section->section.tag().children().containsKey("noise_biomes"));
        try {
            for(var section:layers) {
                int i=section.y()-(min>>4);
                if(sections.putIfAbsent(section.y(),section)!=null)throw new IllegalArgumentException("duplicate section");
                if(i<0||i>=count){
                    // This physical completion owns only ordinary in-world
                    // biome palettes, not an out-of-range noise source.
                    if(section.tag().children().containsKey("noise_biomes"))return Optional.empty();
                    continue;
                }
                section.validatePalette(RuntimePalette.Kind.BLOCK_STATES,VanillaWorldRegistries.v26_4_1().blockStates());
                var noise=section.palette(RuntimePalette.Kind.NOISE_BIOMES,registry);
                if(anyNoise)section.validatePalette(RuntimePalette.Kind.BIOMES,registry);
                else dense[i]=section.palette(RuntimePalette.Kind.BIOMES,registry).orElseGet(()->
                        new RuntimePalette(RuntimePalette.Kind.BIOMES,registry.size(),plains));
                if(noise.isPresent())quart[i]=noise.orElseThrow();
            }
            List<RuntimePalette> scaled;
            if(anyNoise){
                // Native Worker.make_terrain's saved job has no 3x3 biome
                // inputs. Its initial quart grid is entirely plains, then
                // copies only actual saved noise palettes. Old dense block
                // biomes are not a fallback for a missing noise section.
                for(int i=0;i<count;i++)if(quart[i]==null)
                    quart[i]=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,registry.size(),plains);
                BiomeZoom.QuartSource source=(qx,qy,qz)->{
                    int x=Math.clamp(qx-(pos.x()<<2),0,3),z=Math.clamp(qz-(pos.z()<<2),0,3);
                    int y=Math.clamp(qy-(min>>2),0,count*4-1);
                    return quart[y>>2].get(x,y&3,z);
                };
                scaled=BiomeZoom.forSeed(seed).upscaleRetained(source,pos,min,count,registry.size(),i->quart[i].get(0));
            }else{
                // Native RegionChunk.saved retains an already complete
                // dense block-biome body when no noise palette requests
                // upscaling. ChunkData.parse defaults a present section's
                // absent block biome field to plains. A missing section in
                // a partial no-noise body lacks that positive
                // source and needs the separate scheduler fallback owner.
                for(var palette:dense)if(palette==null)return Optional.empty();
                scaled=List.of(dense);
            }
            var output=new ArrayList<Tag>();
            for(var section:layers) {
                int i=section.y()-(min>>4);
                if(i>=0&&i<count) {
                    section=section.withPalette(RuntimePalette.Kind.BIOMES,registry,scaled.get(i))
                            .withPalette(RuntimePalette.Kind.NOISE_BIOMES,registry,null);
                }
                output.add(section.tag());
            }
            for(int i=0;i<count;i++)if(!sections.containsKey((min>>4)+i))
                output.add(ChunkSectionNbt.create((min>>4)+i)
                        .withPalette(RuntimePalette.Kind.BIOMES,registry,scaled.get(i)).tag());
            var updated=new LinkedHashMap<>(fields);
            updated.put("sections",new ListTag(10,output));
            updated.put("status",new StringTag("minecraft:full"));
            updated.remove("retrogen");
            updated.remove("entities");
            return Optional.of(doc.withTag(new CompoundTag(updated)));
        }catch(IllegalArgumentException invalid){
            throw new IOException("invalid saved biome retrogen at "+pos,invalid);
        }
    }

    private static boolean full(String status){return status.equals("minecraft:full")||status.equals("full");}
}
