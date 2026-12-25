package calcite.world;

// Calcite render/compare.calx (CAL-2493, MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.*;

/** Compare the actual saved logical stock chunk, not its compression or palette layout. */
final class GeneratorChunkDifference {
    enum Kind {BLOCK,BIOME,PARTS}
    record Difference(Kind kind,BlockPos at,String before,String after,List<String> parts) {
        Difference {parts=List.copyOf(parts);}
        static Difference cell(Kind kind,ChunkPos pos,int section,int i,String before,String after){
            return new Difference(kind,new BlockPos(pos.x()*16+i%16,section*16+i/256,pos.z()*16+i/16%16),before,after,List.of());
        }
        static Difference parts(Collection<String> keys){return new Difference(Kind.PARTS,null,null,null,List.copyOf(new TreeSet<>(keys)));}
    }
    private GeneratorChunkDifference(){}
    private static Map<Integer,ChunkSectionNbt> layers(ChunkNbtDocument doc){
        var result=new TreeMap<Integer,ChunkSectionNbt>();
        for(var layer:doc.sections())if(result.put(layer.y(),layer)!=null)
            throw new IllegalArgumentException("duplicate generated section "+layer.y());
        return result;
    }
    static Optional<Difference> difference(ChunkNbtDocument first,ChunkNbtDocument now){
        if(!first.position().equals(now.position()))throw new IllegalArgumentException("different comparison positions");
        var was=layers(first);var is=layers(now);
        var registry=VanillaWorldRegistries.v26_4_1();
        // The stock 26.4.1 Java save has per-block biomes (not just the old
        // 4x4x4 noise palette). Check every actual saved cell in Y/Z/X order.
        for(var kind:List.of(RuntimePalette.Kind.BLOCK_STATES,RuntimePalette.Kind.BIOMES)){
            var names=kind==RuntimePalette.Kind.BLOCK_STATES?registry.blockStates():registry.biomes();
            for(var e:was.entrySet()){
                var that=is.get(e.getKey());if(that==null)continue;
                var a=e.getValue().palette(kind,names).orElse(null);
                var b=that.palette(kind,names).orElse(null);
                if(a==null&&b==null)continue;
                for(int i=0;i<kind.entries();i++){
                    int x=a==null?-1:a.get(i),y=b==null?-1:b.get(i);if(x==y)continue;
                    return Optional.of(Difference.cell(kind==RuntimePalette.Kind.BLOCK_STATES?Kind.BLOCK:Kind.BIOME,
                            first.position(),e.getKey(),i,name(registry,kind,x),name(registry,kind,y)));
                }
            }
        }
        var left=first.tag().children();var right=now.tag().children();
        var changed=new TreeSet<String>();var keys=new TreeSet<String>(left.keySet());keys.addAll(right.keySet());
        for(var key:keys){
            if(key.equals("sections")){
                if(!alike(was,is))changed.add(key);
            }else if(!same(left.get(key),right.get(key)))changed.add(key);
        }
        return changed.isEmpty()?Optional.empty():Optional.of(Difference.parts(changed));
    }
    private static String name(VanillaWorldRegistries reg,RuntimePalette.Kind kind,int id){
        return id<0?"?":kind==RuntimePalette.Kind.BLOCK_STATES?reg.commandText(id):((StringTag)reg.biomes().encode(id)).value();
    }
    /** Compare every other section field, including actual light and the
     * retained noise-biome data, while ignoring the physical block/biome palettes. */
    private static boolean alike(Map<Integer,ChunkSectionNbt> a,Map<Integer,ChunkSectionNbt> b){
        if(!a.keySet().equals(b.keySet()))return false;
        for(var e:a.entrySet()){
            var before=e.getValue().tag().children();var after=b.get(e.getKey()).tag().children();
            if(!before.keySet().equals(after.keySet()))return false;
            for(var key:before.keySet())if(!key.equals("block_states")&&!key.equals("biomes")
                    &&!same(before.get(key),after.get(key)))return false;
        }
        return true;
    }
    /** Native logical NBT equality: compound key order and physical list
     * wrappers are irrelevant; list element order and tag values/types are not. */
    static boolean same(Tag a,Tag b){
        if(a==b)return true;if(a==null||b==null||a.type()!=b.type())return false;
        if(a instanceof CompoundTag c&&b instanceof CompoundTag d){
            if(!c.children().keySet().equals(d.children().keySet()))return false;
            for(var key:c.children().keySet())if(!same(c.children().get(key),d.children().get(key)))return false;
            return true;
        }
        if(a instanceof ListTag c&&b instanceof ListTag d){
            if(c.elements().size()!=d.elements().size())return false;
            for(int i=0;i<c.elements().size();i++)if(!same(ChunkSidecarNbt.item(c,i),ChunkSidecarNbt.item(d,i)))return false;
            return true;
        }
        // No lossy float/NaN or signed-zero normalization.
        if(a instanceof FloatTag c&&b instanceof FloatTag d)return Float.floatToRawIntBits(c.value())==Float.floatToRawIntBits(d.value());
        if(a instanceof DoubleTag c&&b instanceof DoubleTag d)return Double.doubleToRawLongBits(c.value())==Double.doubleToRawLongBits(d.value());
        return a.equals(b);
    }
    /** Native render.generator.unnamed: remove generated UUIDs including those
     * of passengers only. Do not discard owner UUIDs in unrelated compounds. */
    static List<Tag> unnamed(List<? extends Tag> entities){
        var result=new ArrayList<Tag>(entities.size());
        for(var tag:entities){
            if(!(tag instanceof CompoundTag c)){result.add(tag);continue;}
            var fields=new LinkedHashMap<>(c.children());fields.remove("UUID");
            if(fields.remove("Passengers") instanceof ListTag riders)
                fields.put("Passengers",ChunkSidecarNbt.mixedList(unnamed(ChunkSidecarNbt.elements(riders))));
            result.add(new CompoundTag(fields));
        }
        return List.copyOf(result);
    }
    static boolean entities(List<? extends Tag> first,List<? extends Tag> now){
        return same(ChunkSidecarNbt.mixedList(unnamed(first)),ChunkSidecarNbt.mixedList(unnamed(now)));
    }
}
