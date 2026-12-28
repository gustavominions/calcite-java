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
    /** Native render.compare first checks literal saved bytes. Keep the
     * Java checker's stronger slot and duplicate-section validation even
     * on that fast path; decode/validate identical bytes only once. */
    static Optional<Difference> differenceSaved(ChunkPos pos,byte[] first,byte[] now)throws java.io.IOException{
        var was=ChunkNbtDocument.read(first);
        if(!was.position().equals(pos))throw new java.io.IOException("chunk position does not match its Anvil slot");
        if(Arrays.equals(first,now)){
            layers(was);
            return Optional.empty();
        }
        var is=ChunkNbtDocument.read(now);
        if(!is.position().equals(pos))throw new java.io.IOException("chunk position does not match its Anvil slot");
        return difference(was,is);
    }
    static Optional<Difference> difference(ChunkNbtDocument first,ChunkNbtDocument now){
        if(!first.position().equals(now.position()))throw new IllegalArgumentException("different comparison positions");
        var was=layers(first);var is=layers(now);
        // Native compare.container compares the literal saved names, not
        // a decoded server registry state. Keep the entire current 16³
        // biome palette as well as the block palette; the old 4³ checker
        // must not mask disagreements in 26.4.1 per-block biomes.
        boolean damagedPalette=false;
        for(var kind:List.of(RuntimePalette.Kind.BLOCK_STATES,RuntimePalette.Kind.BIOMES)){
            String key=kind==RuntimePalette.Kind.BLOCK_STATES?"block_states":"biomes";
            for(var e:was.entrySet()){
                var that=is.get(e.getKey());if(that==null)continue;
                Tag before=e.getValue().tag().children().get(key),after=that.tag().children().get(key);
                if(same(before,after))continue;
                var a=SavedPalette.read(before,kind);var b=SavedPalette.read(after,kind);
                for(int i=0;i<kind.entries();i++){
                    String x=a.name(i),y=b.name(i);
                    if(x.equals(y))continue;
                    return Optional.of(Difference.cell(kind==RuntimePalette.Kind.BLOCK_STATES?Kind.BLOCK:Kind.BIOME,
                            first.position(),e.getKey(),i,x,y));
                }
                // Unlike a corrupt raw palette whose effective cells are
                // identical by fallback, a valid remapped layout compares
                // equal. Do not certify damaged generated data as a match.
                if(!a.complete||!b.complete)damagedPalette=true;
            }
        }
        var left=first.tag().children();var right=now.tag().children();
        var changed=new TreeSet<String>();var keys=new TreeSet<String>(left.keySet());keys.addAll(right.keySet());
        if(damagedPalette)changed.add("sections");
        for(var key:keys){
            if(key.equals("sections")){
                if(!alike(was,is))changed.add(key);
            }else if(!same(left.get(key),right.get(key)))changed.add(key);
        }
        return changed.isEmpty()?Optional.empty():Optional.of(Difference.parts(changed));
    }
    /** Logical palette labels as native Tag.Str or Tag.to_snbt. Decode
     * only a local palette index, never resolve it through the live registry. */
    private record SavedPalette(List<String> labels,BitStorage bits,boolean complete){
        static SavedPalette read(Tag raw,RuntimePalette.Kind kind){
            if(raw==null)return new SavedPalette(List.of(),null,true);
            if(!(raw instanceof CompoundTag fields)||!(fields.children().get("palette") instanceof ListTag palette))
                return new SavedPalette(List.of(),null,false);
            var names=new ArrayList<String>(palette.elements().size());
            for(int i=0;i<palette.elements().size();i++){
                Tag label=ChunkSidecarNbt.item(palette,i);
                names.add(label instanceof StringTag text?text.value():CommandSnbtPrefix.print(label));
            }
            if(names.size()<2)return new SavedPalette(List.copyOf(names),null,names.size()==1);
            int width=Math.max(kind==RuntimePalette.Kind.BLOCK_STATES?4:1,
                    Integer.SIZE-Integer.numberOfLeadingZeros(names.size()-1));
            if(!(fields.children().get("data") instanceof LongArrayTag words))
                return new SavedPalette(List.copyOf(names),null,false);
            try{
                var packed=new BitStorage(width,kind.entries(),words.value());
                for(int i=0;i<kind.entries();i++)if(packed.get(i)<0||packed.get(i)>=names.size())
                    return new SavedPalette(List.copyOf(names),packed,false);
                return new SavedPalette(List.copyOf(names),packed,true);
            }catch(IllegalArgumentException invalid){return new SavedPalette(List.copyOf(names),null,false);}
        }
        String name(int i){
            int n=bits==null?0:bits.get(i);
            return n>=0&&n<labels.size()?labels.get(n):"?";
        }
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
        if(first.isEmpty()&&now.isEmpty())return true;
        return same(ChunkSidecarNbt.mixedList(unnamed(first)),ChunkSidecarNbt.mixedList(unnamed(now)));
    }
}
