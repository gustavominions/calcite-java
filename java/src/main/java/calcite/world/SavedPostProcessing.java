package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.util.*;

/** The saved proto mark list, in bottom-section and insertion order. */
public final class SavedPostProcessing {
    private SavedPostProcessing() {}
    private static final class Shapes {
        static final BitSet PLAIN=load();
        private static BitSet load(){
            try(var in=SavedPostProcessing.class.getResourceAsStream("plain-post-shapes-26.4.1.bin")){
                var data=Objects.requireNonNull(in,"stock post-process shape classes").readAllBytes();
                if(data.length!=(VanillaWorldRegistries.v26_4_1().blockTypeCount()+7)/8)
                    throw new IOException("invalid post-process shape mask");
                return BitSet.valueOf(data);
            }catch(IOException e){throw new ExceptionInInitializerError(e);}
        }
    }
    static boolean inert(int state){
        var properties=ChunkProperties.vanilla26_4_1();
        return state>=0&&state<properties.stateCount()&&!properties.fluid(state)
                &&Shapes.PLAIN.get(VanillaWorldRegistries.v26_4_1().blockType(state));
    }
    public static boolean hasMarks(ChunkNbtDocument document){
        var tag=document.tag().children().get("PostProcessing");
        if(tag==null)return false;
        if(!(tag instanceof ListTag sections))return true;
        for(var section:sections.elements())if(!(section instanceof ListTag offsets)||!offsets.elements().isEmpty())return true;
        return false;
    }
    static List<List<Integer>> offsets(ChunkNbtDocument doc,int minY,int count){
        var rows=new ArrayList<List<Integer>>(count);
        if(!(doc.tag().children().get("PostProcessing") instanceof ListTag sections)
                ||sections.elements().size()>count||!new IntTag(minY>>4).equals(doc.tag().children().get("yPos")))
            throw new IllegalArgumentException("invalid post-processing sections");
        for(var section:sections.elements()){
            if(!(section instanceof ListTag list))throw new IllegalArgumentException("invalid post-processing section");
            var items=new ArrayList<Integer>(list.elements().size());
            for(var item:list.elements()){
                if(!(item instanceof ShortTag s)||s.value()<0||s.value()>4095)
                    throw new IllegalArgumentException("invalid post-processing offset");
                items.add((int)s.value());
            }
            rows.add(items);
        }
        while(rows.size()<count)rows.add(List.of());
        return rows;
    }
    static boolean supported(ChunkNbtDocument doc,int minY,int count){
        if(!hasMarks(doc))return true;
        try{
            var rows=offsets(doc,minY,count);
            var registry=VanillaWorldRegistries.v26_4_1().blockStates();
            for(int i=0;i<count;i++){
                if(rows.get(i).isEmpty())continue;
                var palette=doc.section((minY>>4)+i).flatMap(s->s.palette(RuntimePalette.Kind.BLOCK_STATES,registry));
                for(int p:rows.get(i)){
                    int state=palette.isEmpty()?FeatureRegion.AIR:palette.get().get(p&15,(p>>4)&15,(p>>8)&15);
                    if(!inert(state))return false;
                }
            }
            return true;
        }catch(IllegalArgumentException invalid){return false;}
    }
    /** Called with the live lit body at ticking admission, never at FULL or decoration. */
    public static Optional<ChunkNbtDocument> afterInertMarks(ChunkNbtDocument doc,WorldChunk world){
        if(!hasMarks(doc))return Optional.empty();
        List<List<Integer>> rows;
        try{rows=offsets(doc,world.minY(),world.sectionCount());}
        catch(IllegalArgumentException invalid){return Optional.empty();}
        for(int i=0;i<rows.size();i++)for(int p:rows.get(i)){
            int state=world.block(p&15,world.minY()+16*i+((p>>4)&15),(p>>8)&15);
            if(!inert(state))return Optional.empty();
        }
        var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("PostProcessing",new ListTag(9,Collections.nCopies(world.sectionCount(),new ListTag(0,List.of()))));
        return Optional.of(doc.withTag(new CompoundTag(fields)));
    }
}
