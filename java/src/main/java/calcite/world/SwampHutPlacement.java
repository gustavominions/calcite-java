package calcite.world;

import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.Tag;
import java.util.LinkedHashMap;
import java.util.Map;

/** Places the swamp hut, its supports, and its persistent occupants. */
final class SwampHutPlacement {
    private static int state(String name) { return SurfaceAssets.state("minecraft:"+name); }
    private static final int PLANKS=state("spruce_planks"), LOG=state("oak_log"), FENCE=state("oak_fence"),
            AIR=state("air"), STAIRS=state("spruce_stairs");
    private final FeatureRegion region;
    private final int cx,cz;
    private StructureStarts.Box box;
    private int facing;

    SwampHutPlacement(FeatureRegion region,int cx,int cz) {
        this.region=region; this.cx=cx; this.cz=cz;
    }

    StructureStarts.Piece place(StructureStarts.Piece piece) {
        box=piece.box(); facing=piece.direction();
        if(facing<0||facing>3) throw new UnsupportedOperationException("invalid swamp hut orientation");
        var data=new LinkedHashMap<String,Tag>(piece.extra());
        if(!(data.get("HPos") instanceof IntTag hpos)) throw new IllegalArgumentException("missing swamp hut height");
        if(hpos.value()<0) {
            int total=0,count=0;
            for(int z=box.minZ();z<=box.maxZ();z++) for(int x=box.minX();x<=box.maxX();x++) {
                if((x>>4)!=cx||(z>>4)!=cz) continue;
                total+=region.height(WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES,x,z); count++;
            }
            if(count==0) return piece;
            int height=total/count,dy=height-box.minY();
            box=new StructureStarts.Box(box.minX(),box.minY()+dy,box.minZ(),box.maxX(),box.maxY()+dy,box.maxZ());
            data.put("HPos",new IntTag(height));
        }
        boxes(PLANKS,1,1,1,5,1,7, 1,4,2,5,4,7, 2,1,0,4,1,0,
                2,2,2,3,3,2, 1,2,3,1,3,6, 5,2,3,5,3,6, 2,2,7,4,3,7);
        boxes(LOG,1,0,2,1,3,2,5,0,2,5,3,2,1,0,7,1,3,7,5,0,7,5,3,7);
        blocks(FENCE,2,3,2,3,3,7);
        blocks(AIR,1,3,4,5,3,4,5,3,5);
        put(state("potted_red_mushroom"),1,3,5);
        put(state("crafting_table"),3,2,6); put(state("cauldron"),4,2,6);
        blocks(FENCE,1,2,1,5,2,1);
        int north=prop(STAIRS,"facing","north"),south=prop(STAIRS,"facing","south");
        boxes(north,0,4,1,6,4,1);
        boxes(prop(STAIRS,"facing","east"),0,4,2,0,4,7);
        boxes(prop(STAIRS,"facing","west"),6,4,2,6,4,7);
        boxes(south,0,4,8,6,4,8);
        put(prop(north,"shape","outer_right"),0,4,1); put(prop(north,"shape","outer_left"),6,4,1);
        put(prop(south,"shape","outer_left"),0,4,8); put(prop(south,"shape","outer_right"),6,4,8);
        for(int z:new int[]{2,7}) for(int x:new int[]{1,5}) fillDown(x,-1,z);
        var spawn=pos(2,2,5);
        if(inside(spawn)) {
            spawnOnce(data,spawn,"Witch",false);
            spawnOnce(data,spawn,"Cat",true);
        }
        return new StructureStarts.Piece(piece.id(),box,piece.direction(),piece.depth(),Map.copyOf(data));
    }

    private void spawnOnce(Map<String,Tag> data,FeatureRegion.Pos at,String key,boolean cat) {
        if(data.get(key) instanceof ByteTag flag&&flag.value()!=0)return;
        data.put(key,new ByteTag((byte)1));
        StockStructureMobs.spawnSwampHutMob(region,at,cat);
    }

    private static int prop(int state,String key,String value) {
        int next=FeatureFacts.property(state,key,value);
        if(next<0) throw new UnsupportedOperationException("invalid swamp hut block property "+key);
        return next;
    }
    private FeatureRegion.Pos pos(int x,int y,int z) {
        int a,b;
        switch(facing) {
            case 0 -> { a=box.minX()+x; b=box.minZ()+z; }
            case 1 -> { a=box.maxX()-z; b=box.minZ()+x; }
            case 2 -> { a=box.minX()+x; b=box.maxZ()-z; }
            default -> { a=box.minX()+z; b=box.minZ()+x; }
        }
        return new FeatureRegion.Pos(a,box.minY()+y,b);
    }
    private boolean inside(FeatureRegion.Pos p) {
        return (p.x()>>4)==cx&&(p.z()>>4)==cz&&p.y()>=region.level().minY()+1&&p.y()<region.level().topExclusive();
    }
    private int orient(int state) {
        if(facing==0||facing==1) {
            int value=state;
            var b=VanillaWorldRegistries.v26_4_1().blockAt(state);
            var indices=b.indices(state-b.first());
            for(int i=0;i<indices.length;i++) {
                String key=b.props()[i].name(),v=b.props()[i].options()[indices[i]];
                if(key.equals("facing")&&(v.equals("north")||v.equals("south")))
                    value=prop(value,key,v.equals("north")?"south":"north");
                if(key.equals("shape")&&b.name().endsWith("_stairs")) {
                    String mirrored=switch(v) {
                        case "outer_left" -> "outer_right"; case "outer_right" -> "outer_left";
                        case "inner_left" -> "inner_right"; case "inner_right" -> "inner_left";
                        default -> v;
                    };
                    value=prop(value,key,mirrored);
                }
            }
            state=value;
        }
        return StructureTemplatePlacement.rotate(state,(facing==1||facing==3)?1:0);
    }
    private void put(int state,int x,int y,int z) {
        var p=pos(x,y,z);
        if(!inside(p)) return;
        if(!region.set(p,orient(state),2)) throw new UnsupportedOperationException("swamp hut write outside region");
        if(state==FENCE) region.mark(p);
    }
    private void blocks(int state,int... b) {
        for(int i=0;i+2<b.length;i+=3) put(state,b[i],b[i+1],b[i+2]);
    }
    private void boxes(int state,int... b) {
        if(b.length%6!=0) throw new IllegalArgumentException("invalid swamp hut boxes");
        for(int i=0;i<b.length;i+=6)
            for(int y=b[i+1];y<=b[i+4];y++) for(int x=b[i];x<=b[i+3];x++) for(int z=b[i+2];z<=b[i+5];z++)
                put(state,x,y,z);
    }
    private void fillDown(int x,int y,int z) {
        var p=pos(x,y,z);
        if(!inside(p)) return;
        while(p.y()>region.level().minY()+1) {
            int current=region.state(p); String block=FeatureFacts.block(current);
            if(!ChunkProperties.vanilla26_4_1().air(current)&&regionFluid(current)==0
                    &&!block.equals("minecraft:glow_lichen")&&!block.equals("minecraft:seagrass")&&!block.equals("minecraft:tall_seagrass")) break;
            if(!region.set(p,LOG,2)) throw new UnsupportedOperationException("swamp hut support outside region");
            p=p.move(0,-1,0);
        }
    }
    private int regionFluid(int state) {
        String block=FeatureFacts.block(state);
        return block.equals("minecraft:water")||block.equals("minecraft:lava")?1:0;
    }
}
