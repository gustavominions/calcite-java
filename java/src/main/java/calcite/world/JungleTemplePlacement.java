package calcite.world;

import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.Tag;
import java.util.LinkedHashMap;
import java.util.Map;

/** Procedural jungle temple, including its tripwires, dispensers and piston puzzle. */
final class JungleTemplePlacement {
    private static int state(String name) { return SurfaceAssets.state("minecraft:"+name); }
    private static final int AIR=state("air"), COBBLE=state("cobblestone"), MOSS=state("mossy_cobblestone"),
            STAIRS=state("cobblestone_stairs"), HOOK=state("tripwire_hook"), WIRE=state("tripwire"),
            DUST=state("redstone_wire"), VINE=state("vine"), LEVER=state("lever"), PISTON=state("sticky_piston");
    private static final String[] DIR={"north","east","south","west"};
    private final FeatureRegion region;
    private final ScatteredStructurePlacement chests;
    private final int cx,cz;
    private StructureStarts.Box box;
    private int facing;

    JungleTemplePlacement(FeatureRegion region,FeatureFacts facts,int cx,int cz) {
        this.region=region; this.cx=cx; this.cz=cz;
        chests=new ScatteredStructurePlacement(region,facts,cx,cz);
    }

    StructureStarts.Piece place(StructureStarts.Piece piece,WorldgenRandom random) {
        box=piece.box(); facing=piece.direction();
        if(facing<0||facing>3) throw new UnsupportedOperationException("invalid jungle temple orientation");
        var data=new LinkedHashMap<String,Tag>(piece.extra());
        int hpos=integer(data,"HPos");
        if(hpos<0) {
            int total=0,count=0;
            for(int z=box.minZ();z<=box.maxZ();z++) for(int x=box.minX();x<=box.maxX();x++) {
                if((x>>4)!=cx||(z>>4)!=cz) continue;
                total+=region.height(WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES,x,z); count++;
            }
            if(count==0) return piece;
            hpos=total/count;
            int dy=hpos-box.minY();
            box=new StructureStarts.Box(box.minX(),box.minY()+dy,box.minZ(),box.maxX(),box.maxY()+dy,box.maxZ());
            data.put("HPos",new IntTag(hpos));
        }
        int w=integer(data,"Width"),d=integer(data,"Depth");
        moss(random,0,-4,0,w-1,0,d-1, 2,1,2,9,2,2, 2,1,12,9,2,12,
                2,1,3,2,2,11, 9,1,3,9,2,11, 1,3,1,10,6,1, 1,3,13,10,6,13,
                1,3,2,1,6,12, 10,3,2,10,6,12, 2,3,2,9,3,12,
                2,6,2,9,6,12, 3,7,3,8,7,11, 4,8,4,7,8,10);
        air(3,1,3,8,2,11, 4,3,6,7,3,9, 2,4,2,9,5,12, 4,6,5,7,6,9,
                5,7,6,6,7,8, 5,1,2,6,2,2, 5,2,12,6,2,12, 5,5,1,6,5,1, 5,5,13,6,5,13);
        blocks(AIR,1,5,5,10,5,5,1,5,9,10,5,9);
        for(int z:new int[]{0,14}) moss(random,2,4,z,2,5,z,4,4,z,4,5,z,7,4,z,7,5,z,9,4,z,9,5,z);
        moss(random,5,6,0,6,6,0);
        for(int x:new int[]{0,11}) {
            for(int z=2;z<=12;z+=2) moss(random,x,4,z,x,5,z);
            moss(random,x,6,5,x,6,5,x,6,9,x,6,9);
        }
        moss(random,2,7,2,2,9,2,9,7,2,9,9,2,2,7,12,2,9,12,9,7,12,9,9,12,
                4,9,4,4,9,4,7,9,4,7,9,4,4,9,10,4,9,10,7,9,10,7,9,10,5,9,7,6,9,7);
        int north=prop(STAIRS,"facing","north"),south=prop(STAIRS,"facing","south");
        blocks(north,5,9,6,6,9,6); blocks(south,5,9,8,6,9,8);
        blocks(north,4,0,0,5,0,0,6,0,0,7,0,0,4,1,8,4,2,9,4,3,10,7,1,8,7,2,9,7,3,10);
        moss(random,4,1,9,4,1,9,7,1,9,7,1,9,4,1,10,7,2,10,5,4,5,6,4,5);
        put(prop(STAIRS,"facing","east"),4,4,5); put(prop(STAIRS,"facing","west"),7,4,5);
        for(int i=0;i<4;i++) {
            blocks(south,5,-i,6+i,6,-i,6+i);
            air(5,-i,7+i,6,-i,9+i);
        }
        air(1,-3,12,10,-1,13,1,-3,1,3,-1,13,1,-3,1,9,-1,5);
        for(int z=1;z<=13;z+=2) moss(random,1,-3,z,1,-2,z);
        for(int z=2;z<=12;z+=2) moss(random,1,-1,z,3,-1,z);
        moss(random,2,-2,1,5,-2,1,7,-2,1,9,-2,1,6,-3,1,6,-3,1,6,-1,1,6,-1,1);
        int hook=prop(HOOK,"attached","true"),wire=prop(WIRE,"attached","true");
        int ew=prop(prop(wire,"east","true"),"west","true"),ns=prop(prop(wire,"north","true"),"south","true");
        int dustNs=prop(prop(DUST,"north","side"),"south","side");
        put(prop(hook,"facing","east"),1,-3,8); put(prop(hook,"facing","west"),4,-3,8);
        blocks(ew,2,-3,8,3,-3,8);
        blocks(dustNs,5,-3,7,5,-3,6,5,-3,5,5,-3,4,5,-3,3,5,-3,2);
        put(prop(prop(DUST,"north","side"),"west","side"),5,-3,1);
        put(prop(prop(DUST,"east","side"),"west","side"),4,-3,1);
        put(MOSS,3,-3,1);
        dispenser(data,"placedTrap1",random,3,-2,1,"north");
        put(prop(VINE,"south","true"),3,-2,2);
        put(prop(hook,"facing","north"),7,-3,1); put(prop(hook,"facing","south"),7,-3,5);
        blocks(ns,7,-3,2,7,-3,3,7,-3,4);
        put(prop(prop(DUST,"east","side"),"west","side"),8,-3,6);
        put(prop(prop(DUST,"west","side"),"south","side"),9,-3,6);
        put(prop(prop(DUST,"north","side"),"south","up"),9,-3,5);
        put(MOSS,9,-3,4); put(dustNs,9,-2,4);
        dispenser(data,"placedTrap2",random,9,-2,3,"west");
        int vineEast=prop(VINE,"east","true");
        put(vineEast,8,-1,3); put(vineEast,8,-2,3);
        chest(data,"placedMainChest",random,8,-3,3);
        blocks(MOSS,9,-3,2,8,-3,1,4,-3,5,5,-2,5,5,-1,5,6,-3,5,7,-2,5,7,-1,5,8,-3,5);
        moss(random,9,-1,1,9,-1,5);
        air(8,-3,8,10,-1,10);
        blocks(state("chiseled_stone_bricks"),8,-2,11,9,-2,11,10,-2,11);
        int lever=prop(prop(LEVER,"facing","north"),"face","wall");
        blocks(lever,8,-2,12,9,-2,12,10,-2,12);
        moss(random,8,-3,8,8,-3,10,10,-3,8,10,-3,10);
        put(MOSS,10,-2,9); blocks(dustNs,8,-2,9,8,-2,10);
        put(prop(prop(dustNs,"east","side"),"west","side"),10,-1,9);
        put(prop(PISTON,"facing","up"),9,-2,8);
        put(prop(PISTON,"facing","west"),10,-2,8); put(prop(PISTON,"facing","west"),10,-1,8);
        put(prop(state("repeater"),"facing","north"),10,-2,10);
        chest(data,"placedHiddenChest",random,9,-3,10);
        return new StructureStarts.Piece(piece.id(),box,piece.direction(),piece.depth(),Map.copyOf(data));
    }

    private static int integer(Map<String,Tag> data,String name) {
        if(data.get(name) instanceof IntTag n) return n.value();
        throw new IllegalArgumentException("missing jungle temple field "+name);
    }
    private static int prop(int state,String key,String value) {
        int result=FeatureFacts.property(state,key,value);
        if(result<0) throw new UnsupportedOperationException("invalid jungle temple block property "+key);
        return result;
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
            var b=VanillaWorldRegistries.v26_4_1().blockAt(state);
            var indices=b.indices(state-b.first());
            int out=state;
            for(int i=0;i<indices.length;i++) {
                String key=b.props()[i].name(),value=b.props()[i].options()[indices[i]];
                if(key.equals("facing")) {
                    if(value.equals("north")||value.equals("south"))
                        out=prop(out,key,value.equals("north")?"south":"north");
                } else if(key.equals("north")||key.equals("south"))
                    out=prop(out,key.equals("north")?"south":"north",value);
            }
            state=out;
        }
        return StructureTemplatePlacement.rotate(state,(facing==1||facing==3)?1:0);
    }
    private void put(int state,int x,int y,int z) {
        var p=pos(x,y,z);
        if(inside(p)&&!region.set(p,orient(state),2)) throw new UnsupportedOperationException("jungle temple write outside region");
    }
    private void blocks(int state,int... xyz) {
        for(int i=0;i+2<xyz.length;i+=3) put(state,xyz[i],xyz[i+1],xyz[i+2]);
    }
    private void air(int... boxes) {
        for(int i=0;i+5<boxes.length;i+=6) box(AIR,boxes,i);
    }
    private void box(int state,int[] b,int i) {
        for(int y=b[i+1];y<=b[i+4];y++) for(int x=b[i];x<=b[i+3];x++) for(int z=b[i+2];z<=b[i+5];z++)
            put(state,x,y,z);
    }
    private void moss(WorldgenRandom random,int... b) {
        if(b.length%6!=0) throw new IllegalArgumentException("invalid jungle temple boxes");
        for(int i=0;i<b.length;i+=6)
            for(int y=b[i+1];y<=b[i+4];y++) for(int x=b[i];x<=b[i+3];x++) for(int z=b[i+2];z<=b[i+5];z++)
                put(random.nextFloat()<.4f?COBBLE:MOSS,x,y,z);
    }
    private void chest(Map<String,Tag> data,String flag,WorldgenRandom random,int x,int y,int z) {
        if(data.get(flag) instanceof ByteTag b&&b.value()!=0) return;
        if(chests.chest(pos(x,y,z),random,"minecraft:chests/jungle_temple")) data.put(flag,new ByteTag((byte)1));
    }
    private void dispenser(Map<String,Tag> data,String flag,WorldgenRandom random,int x,int y,int z,String direction) {
        if(data.get(flag) instanceof ByteTag b&&b.value()!=0) return;
        var p=pos(x,y,z);
        if(!inside(p)||FeatureFacts.block(region.state(p)).equals("minecraft:dispenser")) return;
        put(prop(state("dispenser"),"facing",direction),x,y,z);
        if(region.blockEntity(p,"minecraft:dispenser")) region.lootDispenser(p,"minecraft:chests/jungle_temple_dispenser",random.nextLong());
        data.put(flag,new ByteTag((byte)1));
    }
}
