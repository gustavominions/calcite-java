package calcite.world;

/** Procedural placement of a buried treasure, including its saved chest and changed bounds. */
final class ScatteredStructurePlacement {
    private static final String[] FLOORS={"minecraft:stone","minecraft:sandstone","minecraft:andesite",
            "minecraft:granite","minecraft:diorite"};
    private static final int[] DX={0,0,0,0,-1,1},DY={-1,1,0,0,0,0},DZ={0,0,-1,1,0,0};
    private static final String[] HORIZONTAL={"north","east","south","west"};
    private static final int[] HX={0,1,0,-1},HZ={-1,0,1,0};
    private static final int SAND=SurfaceAssets.state("minecraft:sand"),CHEST=SurfaceAssets.state("minecraft:chest");
    private static final ChunkProperties PROPERTIES=ChunkProperties.vanilla26_4_1();
    private final FeatureRegion region;
    private final FeatureFacts facts;
    private final int cx,cz;

    ScatteredStructurePlacement(FeatureRegion region,FeatureFacts facts,int cx,int cz) {
        this.region=region; this.facts=facts; this.cx=cx; this.cz=cz;
    }

    StructureStarts.Piece treasure(StructureStarts.Piece piece,WorldgenRandom random) {
        int x=piece.box().minX(),z=piece.box().minZ();
        if((x>>4)!=cx||(z>>4)!=cz) return piece;
        int y=region.height(WorldChunk.Heightmap.OCEAN_FLOOR_WG,x,z);
        while(y>region.level().minY()) {
            int current=at(x,y,z),below=at(x,y-1,z);
            if(floor(below)) {
                int soft=air(current)||liquid(current)?SAND:current;
                for(int d=0;d<6;d++) {
                    int nx=x+DX[d],ny=y+DY[d],nz=z+DZ[d],near=at(nx,ny,nz);
                    if(!air(near)&&!liquid(near)) continue;
                    int under=at(nx,ny-1,nz);
                    int fill=(air(under)||liquid(under))&&d!=1?below:soft;
                    if(!region.set(new FeatureRegion.Pos(nx,ny,nz),fill,3))
                        throw new UnsupportedOperationException("treasure fill outside feature region");
                }
                var pos=new FeatureRegion.Pos(x,y,z);
                if(!FeatureFacts.block(at(x,y,z)).equals("minecraft:chest")) {
                    if(!region.set(pos,reorient(x,y,z),2)) throw new UnsupportedOperationException("treasure chest outside feature region");
                    if(region.blockEntity(pos,"minecraft:chest")) region.lootChest(pos,"minecraft:chests/buried_treasure",random.nextLong());
                }
                var box=new StructureStarts.Box(x,y,z,x,y,z);
                return new StructureStarts.Piece(piece.id(),box,piece.direction(),piece.depth(),piece.extra());
            }
            y--;
        }
        return piece;
    }

    private int reorient(int x,int y,int z) {
        int solid=-1;
        for(int d=0;d<4;d++) {
            int state=at(x+HX[d],y,z+HZ[d]);
            if(FeatureFacts.block(state).equals("minecraft:chest")) return CHEST;
            if(facts.solidRender(state)) {
                if(solid>=0) { solid=-1; break; }
                solid=d;
            }
        }
        int facing;
        if(solid>=0) facing=(solid+2)&3;
        else {
            facing=0;
            if(facts.solidRender(at(x+HX[facing],y,z+HZ[facing]))) facing=(facing+2)&3;
            if(facts.solidRender(at(x+HX[facing],y,z+HZ[facing]))) facing=(facing+1)&3;
            if(facts.solidRender(at(x+HX[facing],y,z+HZ[facing]))) facing=(facing+2)&3;
        }
        return FeatureFacts.property(CHEST,"facing",HORIZONTAL[facing]);
    }

    boolean chest(FeatureRegion.Pos pos,WorldgenRandom random,String table) {
        if((pos.x()>>4)!=cx||(pos.z()>>4)!=cz||pos.y()<region.level().minY()+1||pos.y()>=region.level().topExclusive()
                ||FeatureFacts.block(at(pos.x(),pos.y(),pos.z())).equals("minecraft:chest")) return false;
        if(!region.set(pos,reorient(pos.x(),pos.y(),pos.z()),2)) return false;
        if(region.blockEntity(pos,"minecraft:chest")) region.lootChest(pos,table,random.nextLong());
        return true;
    }

    private int at(int x,int y,int z) { return region.state(new FeatureRegion.Pos(x,y,z)); }
    private static boolean air(int state) { return PROPERTIES.air(state); }
    private static boolean liquid(int state) {
        String block=FeatureFacts.block(state);
        return block.equals("minecraft:water")||block.equals("minecraft:lava");
    }
    private static boolean floor(int state) {
        String block=FeatureFacts.block(state);
        for(String floor:FLOORS) if(floor.equals(block)) return true;
        return false;
    }
}
