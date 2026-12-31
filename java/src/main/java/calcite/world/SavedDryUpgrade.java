package calcite.world;

import calcite.runtime.LiveFencePaneSupport;
import calcite.runtime.LiveWallShape;
import calcite.wire.NbtCodec.*;
import java.util.*;

/** The non-destructive dry stock part of world.upgrade_data.upgrade_chunk.
 * Unlike PostProcessing, the flattened Indices layout is x/z/y, directions
 * are DOWN,UP,NORTH,SOUTH,WEST,EAST and the side scan is z/y/x. */
public final class SavedDryUpgrade {
    private static final int[] DIRECTIONS={0,1,2,3,4,5};
    private static final int[][] SIDE={{1,14,0,0},{15,15,0,0},{15,15,1,14},{15,15,15,15},
            {1,14,15,15},{0,0,15,15},{0,0,1,14},{0,0,0,0}};
    private static final Set<String> KEPT=kept();
    private static final Set<String> SNOW=Set.of("minecraft:snow","minecraft:snow_block","minecraft:powder_snow");
    private static final Set<String> STEMS=Set.of("minecraft:melon_stem","minecraft:pumpkin_stem",
            "minecraft:attached_melon_stem","minecraft:attached_pumpkin_stem");
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private SavedDryUpgrade(){}
    private static Set<String> kept(){
        var out=new HashSet<String>();
        for(String name:List.of("observer","nether_portal","anvil","chipped_anvil","damaged_anvil","dragon_egg","gravel","sand","red_sand"))
            out.add("minecraft:"+name);
        for(String color:List.of("white","orange","magenta","light_blue","yellow","lime","pink","gray","light_gray","cyan","purple","blue","brown","green","red","black"))
            out.add("minecraft:"+color+"_concrete_powder");
        for(String wood:List.of("oak","spruce","birch","acacia","cherry","jungle","dark_oak","pale_oak","poplar"))
            for(String suffix:List.of("_sign","_wall_sign","_hanging_sign","_wall_hanging_sign"))out.add("minecraft:"+wood+suffix);
        return Set.copyOf(out);
    }
    public static boolean pending(ChunkNbtDocument doc){return doc.tag().children().containsKey("UpgradeData");}
    private static boolean empty(Tag tag){return tag==null||tag instanceof ListTag list&&list.elements().isEmpty();}
    public static boolean source(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim){return source(doc,dim,false);}
    public static boolean source(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim,boolean chestCenter){
        var f=doc.tag().children();
        return new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1).equals(f.get("DataVersion"))&&
                doc.status().filter(s->s.equals("full")||s.equals("minecraft:full")).isPresent()&&
                new IntTag(dim.minSection()).equals(f.get("yPos"))&&new ByteTag((byte)1).equals(f.get("isLightOn"))&&
                !f.containsKey("retrogen")&&!f.containsKey("below_zero_retrogen")&&!f.containsKey("calcite:provider_biomes")&&
                (empty(f.get("block_entities"))||chestCenter&&chestRows(doc,dim)!=null)&&
                !SavedPostProcessing.hasMarks(doc)&&!SavedPendingBlockEntity.waiting(doc);
    }
    private static Map<BlockPos,CompoundTag> chestRows(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim){
        var rows=new LinkedHashMap<BlockPos,CompoundTag>();
        var raw=doc.tag().children().get("block_entities");if(empty(raw))return rows;
        if(!(raw instanceof ListTag list)||list.elementType()!=10||list.elements().size()>1024)return null;
        for(var item:list.elements()){
            if(!(item instanceof CompoundTag row)||!(row.children().get("x") instanceof IntTag x)||
                    !(row.children().get("y") instanceof IntTag y)||!(row.children().get("z") instanceof IntTag z))return null;
            var at=new BlockPos(x.value(),y.value(),z.value());
            if(!at.chunk().equals(doc.position())||at.y()<dim.minY()||at.y()>=dim.maxY()||
                    !LiveChunkEditor.upgradeChestRow(at,row)||rows.putIfAbsent(at,row)!=null)return null;
        }
        return rows;
    }
    private record Marks(List<int[]> indices,int sides){}
    private static Marks marks(ChunkNbtDocument doc,int sections){
        if(!(doc.tag().children().get("UpgradeData") instanceof CompoundTag upgrade))return null;
        var f=upgrade.children();
        if(!Set.of("Indices","Sides","neighbor_block_ticks","neighbor_fluid_ticks").containsAll(f.keySet())||
                !empty(f.get("neighbor_block_ticks"))||!empty(f.get("neighbor_fluid_ticks"))||!(f.get("Sides") instanceof ByteTag sides))return null;
        var rows=new ArrayList<int[]>(Collections.nCopies(sections,null));
        if(f.containsKey("Indices")){
            if(!(f.get("Indices") instanceof CompoundTag raw))return null;
            int total=0;
            for(var e:raw.children().entrySet()){
                int section;
                try{section=Integer.parseInt(e.getKey());}catch(NumberFormatException invalid){return null;}
                if(section<0||section>=sections||!Integer.toString(section).equals(e.getKey())||!(e.getValue() instanceof IntArrayTag array))return null;
                int[] values=array.value();
                if(values.length>sections*4096-total)return null;
                total+=values.length;
                for(int offset:values)if(offset<0||offset>4095)return null;
                rows.set(section,values);
            }
        }
        return new Marks(rows,Byte.toUnsignedInt(sides.value()));
    }
    public record Change(BlockPos position,int before,int after){}
    public record Pass(List<Change> changes,ListTag chestRows){public Pass{changes=List.copyOf(changes);}}
    private record Reads(ChunkPos center,SavedChunkFeed.Dimension dim,Map<ChunkPos,WorldChunk> worlds,
                         Map<BlockPos,Integer> written,Map<BlockPos,CompoundTag> chests){
        int state(BlockPos at){
            if(at.y()<dim.minY()||at.y()>=dim.maxY())return 0;
            var old=written.get(at);if(old!=null)return old;
            var world=worlds.get(at.chunk());
            return world==null?-1:world.block(at.x()&15,at.y(),at.z()&15);
        }
        BlockPos beside(BlockPos at,int d){
            var p=FeaturePredicates.step(new FeatureRegion.Pos(at.x(),at.y(),at.z()),d);
            return new BlockPos(p.x(),p.y(),p.z());
        }
        int neighbor(BlockPos at,int d){return state(beside(at,d));}
        void change(BlockPos at,int before,int after,List<Change> changes){
            written.put(at,after);changes.add(new Change(at,before,after));
        }
    }
    /** The caller supplies only already-held exact physical stock FULLs.
     * This builds the entire sequential plan before any mutation, and
     * reads changed earlier cells through a detached overlay. */
    public static Optional<Pass> prepare(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim,Map<ChunkPos,WorldChunk> worlds){
        return prepare(doc,dim,worlds,false);
    }
    public static Optional<Pass> prepare(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim,Map<ChunkPos,WorldChunk> worlds,boolean chestCenter){
        if(!source(doc,dim,chestCenter)||worlds.size()!=9)return Optional.empty();
        var center=doc.position();
        if(center.x()<=-1_875_000||center.x()>=1_874_999||center.z()<=-1_875_000||center.z()>=1_874_999)return Optional.empty();
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
            var w=worlds.get(new ChunkPos(center.x()+dx,center.z()+dz));
            if(w==null||w.minY()!=dim.minY()||w.maxYExclusive()!=dim.maxY())return Optional.empty();
        }
        var marks=marks(doc,dim.sections());if(marks==null)return Optional.empty();
        var chests=chestRows(doc,dim);if(chests==null||!chestCenter&&!chests.isEmpty())return Optional.empty();
        var reads=new Reads(center,dim,worlds,new HashMap<>(),chests);
        for(var row:chests.entrySet())if(!LiveChunkEditor.upgradeChestItems(reads.state(row.getKey()),row.getKey(),row.getValue()))return Optional.empty();
        var changes=new ArrayList<Change>();int x=center.x()<<4,z=center.z()<<4;
        for(int section=0;section<dim.sections();section++){
            var row=marks.indices().get(section);if(row==null)continue;
            int bottom=dim.minY()+16*section;
            for(int offset:row)if(!update(reads,new BlockPos(x+(offset&15),bottom+((offset>>8)&15),z+((offset>>4)&15)),changes))return Optional.empty();
        }
        for(int side=0;side<SIDE.length;side++){
            if((marks.sides()&(1<<side))==0)continue;
            var b=SIDE[side];
            for(int dz=b[2];dz<=b[3];dz++)for(int y=dim.minY();y<dim.maxY();y++)for(int dx=b[0];dx<=b[1];dx++)
                if(!update(reads,new BlockPos(x+dx,y,z+dz),changes))return Optional.empty();
        }
        return Optional.of(new Pass(changes,chests.isEmpty()?null:new ListTag(10,new ArrayList<>(chests.values()))));
    }
    private static int defaultState(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static boolean update(Reads reads,BlockPos at,List<Change> changes){
        int before=reads.state(at),now=before;
        if(before<0||before>=R.blockStates().size())return false;
        String name=FeatureFacts.block(before);
        if(BlockEntityStates.hasBlockEntity(before))return chest(reads,at,before,changes);
        // Native blacklist takes precedence even over the ordinary shape family.
        if(KEPT.contains(name))return true;
        if(SavedPostProcessing.inert(before))return true;
        if(ChunkProperties.vanilla26_4_1().fluid(before))return false;
        if(LiveFencePaneSupport.handles(before)||LiveWallShape.handles(before))now=SavedPostProcessing.dryJoin(before,d->reads.neighbor(at,d),DIRECTIONS);
        else if(StockTemplateJoins.stair(before))now=StockTemplateJoins.stairs(before,d->reads.neighbor(at,d));
        else if(name.endsWith("_door"))now=door(reads,at,before);
        else if(name.equals("minecraft:note_block"))now=note(reads,at,before);
        else if(multiface(name))now=retainedMultiface(before,d->reads.neighbor(at,d));
        else if(name.endsWith("_fence_gate")){
            int side=FeaturePredicates.facing(before)<4?4:2;
            int a=reads.neighbor(at,side),b=reads.neighbor(at,side^1);
            if(a<0||b<0)return false;
            now=FeatureFacts.property(before,"in_wall",Boolean.toString(SavedPostJoinFacts.wall(a)||SavedPostJoinFacts.wall(b)));
        }else if(name.equals("minecraft:grass_block")||name.equals("minecraft:podzol")||name.equals("minecraft:mycelium")){
            int above=reads.neighbor(at,1);if(above<0)return false;
            now=FeatureFacts.property(before,"snowy",Boolean.toString(SNOW.contains(FeatureFacts.block(above))));
        }else if(name.equals("minecraft:brown_mushroom_block")||name.equals("minecraft:red_mushroom_block")||name.equals("minecraft:mushroom_stem")){
            for(int d:DIRECTIONS){int n=reads.neighbor(at,d);if(n<0)return false;
                if(FeatureFacts.blockId(n)==FeatureFacts.blockId(now))now=FeatureFacts.property(now,FeaturePredicates.direction(d),"false");}
        }else if(STEMS.contains(name)){
            // Native attached-stem survival would destroy on other support.
            // The exact dry owner admits only existing farmland and horizontal fruit.
            int soil=reads.neighbor(at,0);
            if(soil<0||!FeatureFacts.block(soil).equals("minecraft:farmland"))return false;
            String fruit=name.contains("melon")?"melon":"pumpkin";
            for(int d:DIRECTIONS){
                int n=reads.neighbor(at,d);if(n<0)return false;
                String block=FeatureFacts.block(now);boolean attached=block.contains(":attached_");
                if(attached){
                    if(d==FeaturePredicates.facing(now)&&!FeatureFacts.block(n).equals("minecraft:"+fruit))
                        now=FeatureFacts.property(defaultState(fruit+"_stem"),"age","7");
                }else if(FeatureFacts.property(now,"age","7")==now&&FeatureFacts.block(n).equals("minecraft:"+fruit)){
                    if(d<2)return false;
                    now=FeatureFacts.property(defaultState("attached_"+fruit+"_stem"),"facing",FeaturePredicates.direction(d));
                }
            }
        }else return false;
        if(now<0||now==0||BlockEntityStates.hasBlockEntity(now))return false;
        if(now!=before)reads.change(at,before,now,changes);
        return true;
    }
    private static boolean multiface(String name){
        return name.equals("minecraft:glow_lichen")||name.equals("minecraft:sculk_vein")||name.equals("minecraft:resin_clump");
    }
    /** Native SHAPE_MULTIFACE in the UpgradeData six-neighbor order.
     * Only retained dry nonempty faces: an empty result requires native
     * destruction and its side effects, outside this physical owner. */
    static int retainedMultiface(int state,java.util.function.IntUnaryOperator read){
        if(state<0||state>=R.blockStates().size()||!multiface(FeatureFacts.block(state))||
                ChunkProperties.vanilla26_4_1().fluid(state))return -1;
        int mask=0;
        for(int d:DIRECTIONS)if(FeatureFacts.property(state,FeaturePredicates.direction(d),"true")==state)mask|=1<<d;
        if(mask==0)return -1;
        for(int d:DIRECTIONS){
            int neighbor=read.applyAsInt(d);if(neighbor<0)return -1;
            if((mask&(1<<d))==0)continue;
            if(BlockEntityStates.hasBlockEntity(neighbor)||SavedPostJoinFacts.dynamic(neighbor))return -1;
            int attached=SavedPostProcessing.attachmentMask(neighbor); // native sturdy OR collision-full static face
            if(attached<0)return -1;
            if((attached&(1<<(d^1)))==0){
                mask&=~(1<<d);if(mask==0)return -1;
                state=FeatureFacts.property(state,FeaturePredicates.direction(d),"false");if(state<=0)return -1;
            }
        }
        return state;
    }
    /** Native SHAPE_NOTE recalculates the inert instrument enum on either
     * vertical notice, including its above-then-below reads. No playback,
     * redstone event or block entity source is admitted by this pass. */
    private static int note(Reads reads,BlockPos at,int state){
        for(int d:DIRECTIONS){
            if(reads.neighbor(at,d)<0)return -1;
            if(d==0||d==1){
                state=StockNoteInstruments.upgradeOrdinary(state,()->reads.neighbor(at,1),()->reads.neighbor(at,0));
                if(state<0)return -1;
            }
        }
        return state;
    }
    /** Native upgrade_block uses DOWN, UP, NORTH, SOUTH, WEST, EAST,
     * unlike the saved proto post-process pass. Keep only a complete
     * same-material pair on known static sturdy support: a broken half
     * or unsupported lower would need native destruction, not this owner. */
    private static int door(Reads reads,BlockPos at,int state){
        boolean lower=FeatureFacts.property(state,"half","lower")==state;
        int kind=FeatureFacts.blockId(state),now=state;
        for(int d:DIRECTIONS){
            int neighbor=reads.neighbor(at,d);if(neighbor<0)return -1;
            if(lower&&d==0){
                // Native can_survive reads the below state again.
                if(!doorSupport(reads.neighbor(at,0)))return -1;
            }
            if(d==(lower?1:0)){
                if(FeatureFacts.blockId(neighbor)!=kind||
                        (FeatureFacts.property(neighbor,"half","lower")==neighbor)==lower)return -1;
                // The upper native update itself does not read the floor;
                // this preflight excludes an unsupported pair, not a repair.
                if(!lower&&!doorSupport(reads.neighbor(reads.beside(at,0),0)))return -1;
                now=StockTemplateJoins.doorHalf(lower,neighbor,true);
                if(now<0||now==0)return -1;
            }
        }
        return now;
    }
    private static boolean doorSupport(int state){
        if(state<0||SavedPostJoinFacts.dynamic(state))return false;
        int mask=SavedPostProcessing.supportMask(state);
        return mask>=0&&(mask&(1<<1))!=0;
    }
    private static int clockwise(int d){return switch(d){case 2->5;case 5->3;case 3->4;case 4->2;default->-1;};}
    private static ListTag items(CompoundTag row){return (ListTag)row.children().getOrDefault("Items",new ListTag(0,List.of()));}
    private static CompoundTag replaceItems(CompoundTag row,ListTag items){
        var fields=new LinkedHashMap<>(row.children());fields.put("Items",items);return new CompoundTag(fields);
    }
    /** Same-center native CHEST fixer only. An actual already linked state
     * in the overlay is the earlier operation's result, not a new pair. */
    private static boolean chest(Reads reads,BlockPos at,int state,List<Change> changes){
        var row=reads.chests().get(at);if(row==null)return false;
        if(FeatureFacts.property(state,"type","single")!=state)return reads.written().containsKey(at);
        if(!LiveChunkEditor.upgradeChestItems(state,at,row))return false;
        int facing=FeaturePredicates.facing(state);if(facing<2)return false;
        for(int d:DIRECTIONS){
            var other=reads.beside(at,d);int neighbor=reads.state(other);if(neighbor<0)return false;
            if(d<2||FeatureFacts.blockId(neighbor)!=FeatureFacts.blockId(state)||
                    FeatureFacts.property(neighbor,"type","single")!=neighbor||
                    (d>=4)==(facing>=4)||FeaturePredicates.facing(neighbor)!=facing)continue;
            // Native writes the other half first. No cross-column pair or
            // unverifiable row is allowed to begin even a partial upgrade.
            if(!other.chunk().equals(reads.center()))return false;
            var otherRow=reads.chests().get(other);
            if(!LiveChunkEditor.upgradeChestItems(neighbor,other,otherRow))return false;
            boolean left=d==clockwise(facing);
            int nextOther=FeatureFacts.property(neighbor,"type",left?"right":"left");
            int next=FeatureFacts.property(state,"type",left?"left":"right");
            if(nextOther<0||next<0)return false;
            reads.change(other,neighbor,nextOther,changes);
            if(facing==2||facing==5){
                reads.chests().put(at,replaceItems(row,items(otherRow)));
                reads.chests().put(other,replaceItems(otherRow,items(row)));
            }
            reads.change(at,state,next,changes);
            return true;
        }
        return true;
    }
    /** Remove this one source field, and any proved same-center paired
     * Items rows, only in the final actual center receipt. */
    public static ChunkNbtDocument clear(ChunkNbtDocument doc,Pass pass){
        var fields=new LinkedHashMap<>(doc.tag().children());fields.remove("UpgradeData");
        if(pass.chestRows()!=null)fields.put("block_entities",pass.chestRows());
        return doc.withTag(new CompoundTag(fields));
    }
}
