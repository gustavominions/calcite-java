package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.util.*;

/** The saved proto mark list, in bottom-section and insertion order. */
public final class SavedPostProcessing {
    private SavedPostProcessing() {}
    private static final int UP_CENTER=6;
    private static final class Shapes {
        static final BitSet PLAIN=load();
        static final byte[] SUPPORT=loadSupport();
        private static byte[] loadSupport(){
            int count=ChunkProperties.vanilla26_4_1().stateCount();
            try(var file=Objects.requireNonNull(SavedPostProcessing.class.getResourceAsStream("post-support-26.4.1.b64"));
                var in=new java.util.zip.GZIPInputStream(Base64.getMimeDecoder().wrap(file))){
                byte[] rows=in.readNBytes(count+1);
                if(rows.length!=count)throw new IOException("invalid post-process support table");
                return rows;
            }catch(IOException e){throw new ExceptionInInitializerError(e);}
        }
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
    @FunctionalInterface private interface Read{int state(int x,int y,int z);}
    public record Pass(List<BlockPos> removals){
        public Pass{removals=List.copyOf(removals);}
    }
    private static Optional<Pass> plan(ChunkNbtDocument doc,int minY,int count,Read source){
        var rows=offsets(doc,minY,count);
        var order=new LinkedHashSet<BlockPos>();var cp=doc.position();
        for(int i=0;i<count;i++)for(int p:rows.get(i)){
            int x=(cp.x()<<4)+(p&15),y=minY+16*i+((p>>4)&15),z=(cp.z()<<4)+((p>>8)&15);
            var at=new BlockPos(x,y,z);
            int state=order.contains(at)?0:source.state(x&15,y,z&15);
            if(inert(state))continue;
            if(ChunkProperties.vanilla26_4_1().fluid(state))return Optional.empty();
            int face;
            switch(FeatureFacts.block(state)){
                case "minecraft:torch","minecraft:soul_torch" -> face=UP_CENTER;
                case "minecraft:hanging_roots" -> face=0;
                case "minecraft:wall_torch","minecraft:soul_wall_torch","minecraft:ladder" -> face=FeaturePredicates.facing(state);
                default -> {return Optional.empty();}
            }
            int outward=face==UP_CENTER?1:face;
            var neighbor=FeaturePredicates.step(new FeatureRegion.Pos(x,y,z),outward^1);
            var support=new BlockPos(neighbor.x(),neighbor.y(),neighbor.z());
            if(!support.chunk().equals(cp))return Optional.empty();
            boolean outside=support.y()<minY||support.y()>=minY+16*count;
            int neighborState=outside||order.contains(support)?0:source.state(support.x()&15,support.y(),support.z()&15);
            int mask=supportMask(neighborState);
            if(mask<0)return Optional.empty();
            if((mask&(1<<face))==0)order.add(at);
        }
        return Optional.of(new Pass(List.copyOf(order)));
    }

    static int supportMask(int state){
        String block=FeatureFacts.block(state);
        // Native sturdy_face uses the live lid/piston or position-offset collision for these.
        if(block.endsWith("shulker_box")||block.equals("minecraft:moving_piston")||block.equals("minecraft:bamboo")
                ||block.equals("minecraft:pointed_dripstone")||block.equals("minecraft:sulfur_spike"))return -1;
        return Shapes.SUPPORT[state];
    }

    static boolean supported(ChunkNbtDocument doc,int minY,int count){
        if(!hasMarks(doc))return true;
        try{
            var registry=VanillaWorldRegistries.v26_4_1().blockStates();
            var palettes=new HashMap<Integer,Optional<RuntimePalette>>();
            return plan(doc,minY,count,(x,y,z)->palettes.computeIfAbsent(y>>4,
                    section->doc.section(section).flatMap(s->s.palette(RuntimePalette.Kind.BLOCK_STATES,registry)))
                    .map(p->p.get(x,y&15,z)).orElse(0)).isPresent();
        }catch(IllegalArgumentException invalid){return false;}
    }
    /** Recheck the entire list against the live body before the first shape write. */
    public static Optional<Pass> prepare(ChunkNbtDocument doc,WorldChunk world){
        if(!hasMarks(doc))return Optional.empty();
        try{return plan(doc,world.minY(),world.sectionCount(),world::block);}
        catch(IllegalArgumentException invalid){return Optional.empty();}
    }
    /** No-op-only callers must not clear a list that still requires live block writes. */
    public static Optional<ChunkNbtDocument> afterInertMarks(ChunkNbtDocument doc,WorldChunk world){
        return prepare(doc,world).filter(pass->pass.removals().isEmpty()).map(pass->clear(doc,world));
    }
    public static ChunkNbtDocument clear(ChunkNbtDocument doc,WorldChunk world){
        var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("PostProcessing",new ListTag(9,Collections.nCopies(world.sectionCount(),new ListTag(0,List.of()))));
        return doc.withTag(new CompoundTag(fields));
    }
}
