package calcite.world;

import calcite.wire.NbtCodec.*;
import calcite.game.FlowingFluid.Direction;
import calcite.runtime.LiveFencePaneSupport;
import calcite.runtime.LiveWallShape;
import java.io.IOException;
import java.util.*;

/** The saved proto mark list, in bottom-section and insertion order. */
public final class SavedPostProcessing {
    private SavedPostProcessing() {}
    private static final int UP_CENTER=6;
    private static final Direction[] DIRECTIONS=Direction.values();
    private static final int[] SHAPE_ORDER={4,5,2,3,0,1}; // west, east, north, south, down, up
    private static final class Shapes {
        static final BitSet PLAIN=load();
        static final byte[] SUPPORT=loadSupport();
        private static byte[] loadSupport(){
            int count=2*ChunkProperties.vanilla26_4_1().stateCount();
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
    /**
     * Native storage.chunk.offsets reads numeric entries through short_value.
     * Only a physical current stock LIGHT/SPAWN source uses this detached
     * normalization before the ordinary promotion gate. Keep the section
     * list and duplicate offset order, and refuse ambiguous nonnumbers,
     * nonfinite numbers and converted offsets outside the 12-bit coordinates.
     * Existing shape checks and strict/generated/late-decoration inputs
     * still use offsets() below, and the storage owner keeps the raw receipt.
     */
    static ChunkNbtDocument canonicalExistingProto(ChunkNbtDocument source,SavedChunkFeed.Dimension dim){
        var fields=source.tag().children();
        if(!new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1).equals(fields.get("DataVersion"))||
                !source.status().filter(s->s.equals("spawn")||s.equals("minecraft:spawn")||s.equals("light")||s.equals("minecraft:light")).isPresent()||
                !new IntTag(dim.minSection()).equals(fields.get("yPos"))||
                !(fields.get("PostProcessing") instanceof ListTag sections)||sections.elementType()!=9||
                sections.elements().size()>dim.sections())return source;
        ArrayList<Tag> normalized=null;
        for(int i=0;i<sections.elements().size();i++){
            if(!(sections.elements().get(i) instanceof ListTag row))return source;
            if(row.elements().isEmpty())continue;
            ArrayList<Tag> converted=null;
            for(int j=0;j<row.elements().size();j++){
                var raw=row.elements().get(j);
                var number=ChunkSidecarNbt.number(raw);
                if(number==null||!Double.isFinite(number.doubleValue()))return source;
                short offset=ChunkNbtSnapshot.nbtShort(raw);
                if(offset<0||offset>4095)return source;
                if(!(raw instanceof ShortTag)){
                    if(converted==null)converted=new ArrayList<>(row.elements());
                    converted.set(j,new ShortTag(offset));
                }
            }
            if(converted!=null){
                if(normalized==null)normalized=new ArrayList<>(sections.elements());
                normalized.set(i,new ListTag(2,converted));
            }
        }
        if(normalized==null)return source;
        var replacement=new LinkedHashMap<>(fields);
        replacement.put("PostProcessing",new ListTag(9,normalized));
        return source.withTag(new CompoundTag(replacement));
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
    public record Change(BlockPos position,int state){}
    public record Pass(List<Change> changes){
        public Pass{changes=List.copyOf(changes);}
    }
    private record Reads(ChunkPos column,int minY,int maxY,Read source,Map<BlockPos,Integer> written){
        int get(BlockPos pos){
            if(!pos.chunk().equals(column))return -1;
            if(pos.y()<minY||pos.y()>=maxY)return 0;
            var previous=written.get(pos);
            return previous!=null?previous:source.state(pos.x()&15,pos.y(),pos.z()&15);
        }
        int neighbor(BlockPos at,int dir){
            var p=FeaturePredicates.step(new FeatureRegion.Pos(at.x(),at.y(),at.z()),dir);
            return get(new BlockPos(p.x(),p.y(),p.z()));
        }
    }
    private static Optional<Pass> plan(ChunkNbtDocument doc,int minY,int count,Read source){
        var rows=offsets(doc,minY,count);
        var changes=new ArrayList<Change>();var cp=doc.position();
        var reads=new Reads(cp,minY,minY+16*count,source,new HashMap<>());
        for(int i=0;i<count;i++)for(int p:rows.get(i)){
            var at=new BlockPos((cp.x()<<4)+(p&15),minY+16*i+((p>>4)&15),(cp.z()<<4)+((p>>8)&15));
            int state=reads.get(at);
            if(inert(state))continue;
            if(ChunkProperties.vanilla26_4_1().fluid(state))return Optional.empty();
            String block=FeatureFacts.block(state);
            int next=switch(block){
                case "minecraft:torch","minecraft:soul_torch" -> mounted(reads,at,state,UP_CENTER);
                case "minecraft:hanging_roots" -> mounted(reads,at,state,0);
                case "minecraft:wall_torch","minecraft:soul_wall_torch","minecraft:ladder" -> mounted(reads,at,state,FeaturePredicates.facing(state));
                case "minecraft:vine" -> FeatureWallAttachments.vine(state,d->reads.neighbor(at,d),(s,face)->{
                    int mask=attachmentMask(s);return mask<0?-1:(mask>>>face)&1;
                });
                case "minecraft:glow_lichen","minecraft:sculk_vein","minecraft:resin_clump" -> multiface(reads,at,state);
                case "minecraft:brown_mushroom_block","minecraft:red_mushroom_block","minecraft:mushroom_stem" -> mushroom(reads,at,state);
                default -> {
                    if(block.endsWith("_door"))yield door(reads,at,state);
                    if(block.endsWith("_fence_gate"))yield gate(reads,at,state);
                    if(LiveFencePaneSupport.handles(state)||LiveWallShape.handles(state))yield dryConstruction(reads,at,state);
                    if(SavedPostDryAttachments.handles(state))yield SavedPostDryAttachments.update(state,d->reads.neighbor(at,d));
                    yield StockTemplateJoins.stair(state)?StockTemplateJoins.stairs(state,d->reads.neighbor(at,d)):
                            SavedPostVegetationFacts.update(state,d->reads.neighbor(at,d));
                }
            };
            if(next<0)return Optional.empty();
            if(next!=state){
                reads.written().put(at,next);
                changes.add(new Change(at,next));
            }
        }
        return Optional.of(new Pass(changes));
    }
    /** Native updateFromNeighbourShapes, in the six native directions,
     * using the same pure stock live join/wall kernels. A shape proof is
     * local and dry; independent linked terms may decide a join, but no
     * unknown dynamic support or neighboring column is guessed. */
    private static int dryConstruction(Reads reads,BlockPos at,int state){
        return dryJoin(state,d->reads.neighbor(at,d),SHAPE_ORDER);
    }
    static int dryJoin(int state,java.util.function.IntUnaryOperator read,int[] order){
        boolean wall=LiveWallShape.handles(state);
        boolean fence=LiveFencePaneSupport.fence(state);
        for(int d:order){
            if(d==0||d==1&&!wall)continue;
            int join=0;
            if(d>=2){
                int neighbor=read.applyAsInt(d);
                if(neighbor<0)return -1;
                Direction direction=DIRECTIONS[d];
                boolean gate=FeatureFacts.block(neighbor).endsWith("_fence_gate")
                        &&LiveFencePaneSupport.gateAcross(DIRECTIONS[FeaturePredicates.facing(neighbor)],direction);
                boolean linked=fence?LiveFencePaneSupport.sameFence(state,neighbor)||gate:
                        LiveFencePaneSupport.pane(neighbor)||SavedPostJoinFacts.wall(neighbor)||(wall&&gate);
                int mask=SavedPostJoinFacts.dynamic(neighbor)?-1:supportMask(neighbor);
                join=LiveFencePaneSupport.join(linked,SavedPostJoinFacts.exception(neighbor)?1:0,
                        ()->mask<0?-1:(mask>>>(d^1))&1);
                if(join<0)return -1;
            }
            if(wall){
                int above=read.applyAsInt(1);
                if(above<0)return -1;
                int cover=SavedPostJoinFacts.cover(above);
                if(cover<0)return -1;
                boolean post=LiveWallShape.handles(above)&&LiveWallShape.post(above);
                state=LiveWallShape.updated(state,DIRECTIONS[d],cover,join==1,post,SavedPostJoinFacts.post(above));
            }else state=FeatureFacts.property(state,FeaturePredicates.direction(d),Boolean.toString(join==1));
        }
        return state;
    }

    private static int mounted(Reads reads,BlockPos at,int state,int face){
        int neighbor=reads.neighbor(at,(face==UP_CENTER?1:face)^1);
        int mask=neighbor<0?-1:supportMask(neighbor);
        return mask<0?-1:(mask&(1<<face))==0?0:state;
    }
    private static int door(Reads reads,BlockPos at,int state){
        boolean lower=FeatureFacts.property(state,"half","lower")==state;
        if(lower){
            // Down precedes up: an unsupported lower half is air before its partner is consulted.
            int floor=reads.neighbor(at,0),mask=floor<0?-1:supportMask(floor);
            if(mask<0)return -1;
            if((mask&(1<<1))==0)return 0;
        }
        int other=reads.neighbor(at,lower?1:0);
        return other<0?-1:StockTemplateJoins.doorHalf(lower,other,FeatureFacts.block(other).endsWith("_door"));
    }
    private static int gate(Reads reads,BlockPos at,int state){
        int side=FeaturePredicates.facing(state)<4?4:2;
        int a=reads.neighbor(at,side),b=reads.neighbor(at,side^1);
        boolean wall=a>=0&&FeatureFacts.block(a).endsWith("_wall")||b>=0&&FeatureFacts.block(b).endsWith("_wall");
        if(!wall&&(a<0||b<0))return -1;
        return FeatureFacts.property(state,"in_wall",Boolean.toString(wall));
    }
    private static int mushroom(Reads reads,BlockPos at,int state){
        int block=FeatureFacts.blockId(state);
        for(int d:SHAPE_ORDER){
            String face=FeaturePredicates.direction(d);
            if(FeatureFacts.property(state,face,"false")==state)continue;
            int neighbor=reads.neighbor(at,d);
            if(neighbor<0)return -1;
            if(FeatureFacts.blockId(neighbor)==block)state=FeatureFacts.property(state,face,"false");
        }
        return state;
    }
    private static int multiface(Reads reads,BlockPos at,int state){
        boolean any=false;
        for(int d:SHAPE_ORDER){
            String face=FeaturePredicates.direction(d);
            if(FeatureFacts.property(state,face,"true")!=state)continue;
            int neighbor=reads.neighbor(at,d);
            int mask=neighbor<0?-1:attachmentMask(neighbor);
            if(mask<0)return -1;
            if((mask&(1<<(d^1)))!=0)any=true;
            else state=FeatureFacts.property(state,face,"false");
        }
        return any?state:0;
    }

    static int attachmentMask(int state){
        return supportMask(state)<0?-1:Shapes.SUPPORT[Shapes.SUPPORT.length/2+state];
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
        return prepare(doc,world).filter(pass->pass.changes().isEmpty()).map(pass->clear(doc,world));
    }
    public static ChunkNbtDocument clear(ChunkNbtDocument doc,WorldChunk world){
        var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("PostProcessing",new ListTag(9,Collections.nCopies(world.sectionCount(),new ListTag(0,List.of()))));
        return doc.withTag(new CompoundTag(fields));
    }
}
