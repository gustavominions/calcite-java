package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.util.*;

/** The native recoverable palette-entry and optional container-field
 * paths for an ordinary stock FULL saved column. This is not a repair of
 * broken packed indices, malformed compounds or a missing custom registry. */
final class StockPaletteRecovery {
    private StockPaletteRecovery(){}
    record Result(ChunkNbtDocument document,List<String> diagnostics){
        Result{diagnostics=List.copyOf(diagnostics);}
    }
    private static String field(RuntimePalette.Kind kind){
        return switch(kind){case BLOCK_STATES->"block_states";case BIOMES->"biomes";case NOISE_BIOMES->"noise_biomes";};
    }

    /** Called only after the ordinary strict loader refused a stock FULL body.
     * Retain valid sections and extension fields. As native read_section,
     * non-compound terrain fields have the same defaults as absent fields;
     * actual compounds must still decode, including their packed indices. */
    static Result recover(ChunkNbtDocument source,SavedChunkFeed.Dimension dimension)throws IOException{
        if(!new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1).equals(source.tag().children().get("DataVersion"))||
                !source.status().filter(v->v.equals("minecraft:full")||v.equals("full")).isPresent())
            return new Result(source,List.of());
        var registry=VanillaWorldRegistries.v26_4_1();
        var log=new ArrayList<String>();var rows=new ArrayList<Tag>();
        var position=source.position();boolean changed=false;
        try{
            for(var section:source.sections()){
                var recovered=section;
                if(section.y()>=dimension.minSection()&&section.y()<dimension.minSection()+dimension.sections()){
                    for(var kind:RuntimePalette.Kind.values()){
                        var names=kind==RuntimePalette.Kind.BLOCK_STATES?registry.blockStates():registry.biomes();
                        try{section.validatePalette(kind,names);continue;}
                        catch(IllegalArgumentException invalid){
                            Tag raw=section.tag().children().get(field(kind));
                            if(raw!=null&&!(raw instanceof CompoundTag)){
                                // Native's typed compound read defaults block/biome
                                // to AIR_STATE/plains and has no optional noise map.
                                // A bad palette inside a compound is not this case.
                                RuntimePalette fallback=kind==RuntimePalette.Kind.NOISE_BIOMES?null:
                                        new RuntimePalette(kind,names.size(),names.decode(new StringTag(
                                                kind==RuntimePalette.Kind.BLOCK_STATES?"minecraft:air":"minecraft:plains")));
                                recovered=recovered.withPalette(kind,names,fallback);
                                changed=true;
                                continue;
                            }
                            if(!(raw instanceof CompoundTag container)||
                                    !(container.children().get("palette") instanceof ListTag)
                                    ||container.children().get("data")!=null&&!(container.children().get("data") instanceof LongArrayTag))
                                throw invalid;
                            var messages=new ArrayList<String>();
                            var point="["+position.x()+", "+section.y()+", "+position.z()+"]";
                            var parsed=ChunkNbtPalettes.parse(raw,kind,point,messages::add);
                            if(parsed.delayed()!=null)throw parsed.delayed();
                            // Only the successful, diagnostic entry-fallback
                            // case is admitted by this production recovery path.
                            if(parsed.tag()==null||messages.isEmpty())throw invalid;
                            var temporary=ChunkSectionNbt.create(section.y());
                            var values=new LinkedHashMap<>(temporary.tag().children());values.put(field(kind),parsed.tag());
                            var palette=new ChunkSectionNbt(new CompoundTag(values)).palette(kind,names).orElseThrow();
                            recovered=recovered.withPalette(kind,names,palette);
                            log.addAll(messages);changed=true;
                        }
                    }
                }
                rows.add(recovered.tag());
            }
        }catch(IllegalArgumentException|ChunkNbtSnapshot.Problem invalid){
            throw new IOException("unrecoverable saved chunk palette at "+position,invalid);
        }
        if(!changed)return new Result(source,List.of());
        var fields=new LinkedHashMap<>(source.tag().children());fields.put("sections",new ListTag(10,rows));
        return new Result(source.withTag(new CompoundTag(fields)),log);
    }
}
