package calcite.world;

import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.Tag;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;

/** The stock scattered desert pyramid, including its cellar and archaeology placement. */
final class DesertPyramidPlacement {
    private static int state(String name) { return SurfaceAssets.state("minecraft:"+name); }
    private static final int AIR=state("air"), SAND=state("sand"), STONE=state("sandstone"), CUT=state("cut_sandstone"),
            CHISELED=state("chiseled_sandstone"), ORANGE=state("orange_terracotta"), BLUE=state("blue_terracotta"),
            STAIRS=state("sandstone_stairs");
    private static final String[] DIRECTIONS={"north","east","south","west"};
    private static final int[] DX={0,1,0,-1}, DZ={-1,0,1,0};
    private final FeatureRegion region;
    private final ScatteredStructurePlacement chests;
    private final int cx,cz;
    private final long seed;
    private final WorldgenRandom.Xoroshiro regionRandom;
    private StructureStarts.Box box;
    private int facing;

    DesertPyramidPlacement(FeatureRegion region,FeatureFacts facts,int cx,int cz,long seed) {
        this.region=region; this.cx=cx; this.cz=cz; this.seed=seed;
        chests=new ScatteredStructurePlacement(region,facts,cx,cz);
        var root=new WorldgenRandom.Xoroshiro(seed).forkPositional();
        regionRandom=root.fromHashOf("minecraft:worldgen_region_random").forkPositional().at(cx<<4,0,cz<<4);
    }

    StructureStarts.Piece place(StructureStarts.Piece piece,WorldgenRandom random) {
        box=piece.box(); facing=piece.direction();
        if(facing<0||facing>3) throw new UnsupportedOperationException("invalid pyramid orientation");
        var data=new LinkedHashMap<String,Tag>(piece.extra());
        int hpos=integer(data,"HPos"),sink=random.nextInt(3);
        if(hpos<0) {
            int low=region.level().topExclusive();
            for(int z=box.minZ();z<=box.maxZ();z++) for(int x=box.minX();x<=box.maxX();x++)
                low=Math.min(low,region.height(WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES,x,z));
            hpos=low;
            int dy=hpos-box.minY()-sink;
            box=new StructureStarts.Box(box.minX(),box.minY()+dy,box.minZ(),box.maxX(),box.maxY()+dy,box.maxZ());
            data.put("HPos",new IntTag(hpos));
        }
        int w=integer(data,"Width"),d=integer(data,"Depth");
        box(0,-4,0,w-1,0,d-1,STONE,STONE);
        for(int a=1;a<10;a++) {
            box(a,a,a,w-1-a,a,d-1-a,STONE,STONE);
            box(a+1,a,a+1,w-2-a,a,d-2-a,AIR,AIR);
        }
        for(int x=0;x<w;x++) for(int z=0;z<d;z++) fillDown(x,-5,z,STONE);
        int north=face(STAIRS,0),east=face(STAIRS,1),south=face(STAIRS,2),west=face(STAIRS,3);
        box(0,0,0,4,9,4,STONE,AIR); box(1,10,1,3,10,3,STONE,STONE);
        put(north,2,10,0); put(south,2,10,4); put(east,0,10,2); put(west,4,10,2);
        box(w-5,0,0,w-1,9,4,STONE,AIR); box(w-4,10,1,w-2,10,3,STONE,STONE);
        put(north,w-3,10,0); put(south,w-3,10,4); put(east,w-5,10,2); put(west,w-1,10,2);
        box(8,0,0,12,4,4,STONE,AIR); box(9,1,0,11,3,4,AIR,AIR);
        blocks(CUT,9,1,1,9,2,1,9,3,1,10,3,1,11,3,1,11,2,1,11,1,1);
        box(4,1,1,8,3,3,STONE,AIR); box(4,1,2,8,2,2,AIR,AIR);
        box(12,1,1,16,3,3,STONE,AIR); box(12,1,2,16,2,2,AIR,AIR);
        box(5,4,5,w-6,4,d-6,STONE,STONE); box(9,4,9,11,4,11,AIR,AIR);
        boxes(CUT,8,1,8,8,3,8,12,1,8,12,3,8,8,1,12,8,3,12,12,1,12,12,3,12);
        boxes(STONE,1,1,5,4,4,11,w-5,1,5,w-2,4,11,6,7,9,6,7,11,w-7,7,9,w-7,7,11);
        boxes(CUT,5,5,9,5,7,11,w-6,5,9,w-6,7,11);
        blocks(AIR,5,5,10,5,6,10,6,6,10,w-6,5,10,w-6,6,10,w-7,6,10);
        boxes(AIR,2,4,4,2,6,4,w-3,4,4,w-3,6,4);
        blocks(north,2,4,5,2,3,4,w-3,4,5,w-3,3,4);
        boxes(STONE,1,1,3,2,2,3,w-3,1,3,w-2,2,3);
        blocks(STONE,1,1,2,w-2,1,2);
        blocks(state("sandstone_slab"),1,2,2,w-2,2,2);
        put(west,2,1,2); put(east,w-3,1,2);
        boxes(STONE,4,3,5,4,3,17,w-5,3,5,w-5,3,17);
        boxes(AIR,3,1,5,4,2,16,w-6,1,5,w-5,2,16);
        for(int z=5;z<=17;z+=2) {
            put(CUT,4,1,z); put(CHISELED,4,2,z); put(CUT,w-5,1,z); put(CHISELED,w-5,2,z);
        }
        blocks(ORANGE,10,0,7,10,0,8,9,0,9,11,0,9,8,0,10,12,0,10,7,0,10,13,0,10,9,0,11,11,0,11,10,0,12,10,0,13);
        put(BLUE,10,0,10);
        int[] bands={CUT,ORANGE,CUT,CUT,ORANGE,CUT,ORANGE,CHISELED,ORANGE,CUT,ORANGE,CUT,
                ORANGE,CHISELED,ORANGE,ORANGE,ORANGE,ORANGE,CUT,CUT,CUT};
        for(int x:new int[]{0,w-1}) for(int y=2;y<9;y++) for(int k=0;k<3;k++)
            put(bands[(y-2)*3+k],x,y,1+k);
        for(int x:new int[]{2,w-3}) for(int y=2;y<9;y++) for(int k=0;k<3;k++)
            put(bands[(y-2)*3+k],x-1+k,y,0);
        box(8,4,0,12,6,0,CUT,CUT); blocks(AIR,8,6,0,12,6,0);
        put(ORANGE,9,5,0); put(CHISELED,10,5,0); put(ORANGE,11,5,0);
        box(8,-14,8,12,-11,12,CUT,CUT); box(8,-10,8,12,-10,12,CHISELED,CHISELED);
        box(8,-9,8,12,-9,12,CUT,CUT); box(8,-8,8,12,-1,12,STONE,STONE);
        box(9,-11,9,11,-1,11,AIR,AIR); put(state("stone_pressure_plate"),10,-11,10);
        box(9,-13,9,11,-13,11,state("tnt"),AIR);
        int[] doors={8,10,7,10,12,10,13,10,10,8,10,7,10,12,10,13};
        for(int i=0;i<doors.length;i+=4) {
            put(AIR,doors[i],-11,doors[i+1]); put(AIR,doors[i],-10,doors[i+1]);
            put(CHISELED,doors[i+2],-10,doors[i+3]); put(CUT,doors[i+2],-11,doors[i+3]);
        }
        for(int side=0;side<4;side++) {
            // The source iterates north, east, south, west; saved flags use the 2D direction index.
            int index=switch(side) { case 0->2; case 1->3; case 2->0; default->1; };
            String flag="hasPlacedChest"+index;
            if(data.get(flag) instanceof ByteTag b&&b.value()!=0) continue;
            var pos=pos(10+DX[side]*2,-11,10+DZ[side]*2);
            if(chests.chest(pos,random,"minecraft:chests/desert_pyramid")) data.put(flag,new ByteTag((byte)1));
        }
        cellar();
        archaeology();
        return new StructureStarts.Piece(piece.id(),box,piece.direction(),piece.depth(),Map.copyOf(data));
    }

    private static int integer(Map<String,Tag> fields,String key) {
        if(fields.get(key) instanceof IntTag n) return n.value();
        throw new IllegalArgumentException("missing pyramid field "+key);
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
        // Scattered pieces mirror north/south for south and west, then turn west/east pieces.
        if(facing==0||facing==1) {
            var block=VanillaWorldRegistries.v26_4_1().blockAt(state);
            int[] indices=block.indices(state-block.first());
            for(int i=0;i<indices.length;i++) if(block.props()[i].name().equals("facing")) {
                String v=block.props()[i].options()[indices[i]];
                if(v.equals("north")||v.equals("south")) state=FeatureFacts.property(state,"facing",v.equals("north")?"south":"north");
                break;
            }
        }
        return StructureTemplatePlacement.rotate(state,(facing==1||facing==3)?1:0);
    }
    private void put(int state,int x,int y,int z) {
        var p=pos(x,y,z);
        if(inside(p)&&!region.set(p,orient(state),2)) throw new UnsupportedOperationException("pyramid write outside region");
    }
    private void blocks(int state,int... at) {
        for(int i=0;i<at.length;i+=3) put(state,at[i],at[i+1],at[i+2]);
    }
    private void boxes(int state,int... at) {
        for(int i=0;i<at.length;i+=6) box(at[i],at[i+1],at[i+2],at[i+3],at[i+4],at[i+5],state,state);
    }
    private void box(int x0,int y0,int z0,int x1,int y1,int z1,int edge,int fill) {
        for(int y=y0;y<=y1;y++) for(int x=x0;x<=x1;x++) for(int z=z0;z<=z1;z++)
            put(y==y0||y==y1||x==x0||x==x1||z==z0||z==z1?edge:fill,x,y,z);
    }
    private void skipBox(int x0,int y0,int z0,int x1,int y1,int z1,int state) {
        for(int y=y0;y<=y1;y++) for(int x=x0;x<=x1;x++) for(int z=z0;z<=z1;z++) {
            var p=pos(x,y,z);
            if(!inside(p)||ChunkProperties.vanilla26_4_1().air(region.state(p))) continue;
            put(state,x,y,z);
        }
    }
    private void fillDown(int x,int y,int z,int state) {
        var p=pos(x,y,z);
        if(!inside(p)) return;
        while(p.y()>region.level().minY()+1) {
            int old=region.state(p); String name=FeatureFacts.block(old);
            if(!ChunkProperties.vanilla26_4_1().air(old)&&!name.equals("minecraft:water")&&!name.equals("minecraft:lava")
                    &&!name.equals("minecraft:glow_lichen")&&!name.equals("minecraft:seagrass")&&!name.equals("minecraft:tall_seagrass")) break;
            region.set(p,state,2); p=p.move(0,-1,0);
        }
    }
    private static int face(int state,int direction) { return FeatureFacts.property(state,"facing",DIRECTIONS[direction]); }

    private void cellar() {
        int stairs=StructureTemplatePlacement.rotate(STAIRS,3);
        blocks(stairs,13,-1,17,14,-2,17,15,-3,17);
        blocks(SAND,12,0,17,13,0,17,14,0,17,15,0,17,16,0,17,14,-1,17);
        boolean variant=regionRandom.nextBoolean();
        put(variant?SAND:STONE,15,-1,17); put(variant?STONE:SAND,16,-1,17);
        put(SAND,15,-2,17); put(STONE,16,-2,17); put(SAND,16,-3,17);
        for(int layer:new int[]{-3,-2,-1}) {
            int material=layer==-2?CHISELED:CUT;
            skipBox(13,layer,10,13,layer,15,material); skipBox(19,layer,10,19,layer,15,material);
            skipBox(13,layer,10,19,layer,11,material); skipBox(13,layer,16,19,layer,16,material);
        }
        for(int x=14;x<=18;x++) for(int z=11;z<=15;z++) put(regionRandom.nextFloat()<.33f?STONE:SAND,x,0,z);
        put(BLUE,16,-4,13);
        blocks(ORANGE,17,-4,12,17,-4,14,15,-4,12,15,-4,14,18,-4,13,14,-4,13,16,-4,15,16,-4,11,19,-4,13);
        put(CUT,20,-3,13); put(CHISELED,20,-2,13); put(ORANGE,13,-4,13);
        put(CUT,12,-3,13); put(CHISELED,12,-2,13); put(ORANGE,16,-4,16); put(ORANGE,16,-4,10);
        put(CUT,16,-3,9); put(CHISELED,16,-2,9);
    }

    private void archaeology() {
        var roofAnchor=pos(14,0,11);
        var roofRandom=new WorldgenRandom.Legacy(seed).forkPositional().at(roofAnchor.x(),roofAnchor.y(),roofAnchor.z());
        int rx=roofRandom.nextIntBetween(14,18),rz=roofRandom.nextIntBetween(11,15);
        suspicious(pos(rx,0,rz));
        var places=new ArrayList<FeatureRegion.Pos>();
        for(int[] p:new int[][]{{19,-3,13},{19,-2,13},{13,-3,13},{13,-2,13},{16,-3,16},{16,-2,16},{16,-3,10},{16,-2,10}})
            places.add(pos(p[0],p[1],p[2]));
        places.sort(Comparator.comparingInt(FeatureRegion.Pos::y).thenComparingInt(FeatureRegion.Pos::z).thenComparingInt(FeatureRegion.Pos::x));
        var order=new ArrayList<Integer>(); for(int i=0;i<places.size();i++) order.add(i);
        int x=box.minX()+(box.maxX()-box.minX()+1)/2,y=box.minY()+(box.maxY()-box.minY()+1)/2,z=box.minZ()+(box.maxZ()-box.minZ()+1)/2;
        var random=new WorldgenRandom.Legacy(seed).forkPositional().at(x,y,z);
        for(int i=order.size();i>1;i--) java.util.Collections.swap(order,i-1,random.nextInt(i));
        int left=Math.min(places.size(),random.nextInt(3)+5);
        for(int i:order) {
            var p=places.get(i);
            if(left-->0) suspicious(p);
            else if(inside(p)) region.set(p,SAND,2);
        }
    }
    private void suspicious(FeatureRegion.Pos p) {
        if(!inside(p)) return;
        region.set(p,state("suspicious_sand"),2);
        if(region.blockEntity(p,"minecraft:suspicious_sand")) {
            long packed=((long)p.x()&0x3ffffffL)<<38|((long)p.z()&0x3ffffffL)<<12|((long)p.y()&0xfffL);
            region.lootBrushable(p,"minecraft:archaeology/desert_pyramid",packed);
        }
    }
}
