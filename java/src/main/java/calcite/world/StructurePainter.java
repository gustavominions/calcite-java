package calcite.world;

/** Coordinates and clipped block placement for oriented structure pieces. */
final class StructurePainter {
    private final FeatureRegion region;
    private final int cx,cz;
    private StructureStarts.Box box;
    private int direction;
    StructurePainter(FeatureRegion region,int cx,int cz){this.region=region;this.cx=cx;this.cz=cz;}
    void frame(StructureStarts.Piece piece){box=piece.box();direction=piece.direction();}
    FeatureRegion.Pos pos(int x,int y,int z) {
        return switch(direction) {
            case 0 -> new FeatureRegion.Pos(box.minX()+x,box.minY()+y,box.minZ()+z);
            case 1 -> new FeatureRegion.Pos(box.maxX()-z,box.minY()+y,box.minZ()+x);
            case 2 -> new FeatureRegion.Pos(box.minX()+x,box.minY()+y,box.maxZ()-z);
            case 3 -> new FeatureRegion.Pos(box.minX()+z,box.minY()+y,box.minZ()+x);
            default -> new FeatureRegion.Pos(x,y,z);
        };
    }
    boolean inside(FeatureRegion.Pos p) {
        return p.x()>>4==cx&&p.z()>>4==cz&&p.y()>=region.level().minY()+1&&p.y()<region.level().topExclusive();
    }
    int get(int x,int y,int z) {
        var p=pos(x,y,z);
        return inside(p)?region.state(p):SurfaceAssets.state("minecraft:air");
    }
    void put(int state,int x,int y,int z) {
        var p=pos(x,y,z);
        if(!inside(p))return;
        int mirror=direction==0||direction==1?1:0,rotation=direction==1||direction==3?1:0;
        region.set(p,StockBlockTransforms.rotate(StockBlockTransforms.mirror(state,mirror),rotation),2);
    }
    void boxes(int state,int... coordinates) {
        if(coordinates.length%6!=0)throw new IllegalArgumentException("invalid structure boxes");
        for(int i=0;i<coordinates.length;i+=6)
            for(int y=coordinates[i+1];y<=coordinates[i+4];y++)
                for(int x=coordinates[i];x<=coordinates[i+3];x++)
                    for(int z=coordinates[i+2];z<=coordinates[i+5];z++)put(state,x,y,z);
    }
    void blocks(int state,int... coordinates) {
        if(coordinates.length%3!=0)throw new IllegalArgumentException("invalid structure blocks");
        for(int i=0;i<coordinates.length;i+=3)put(state,coordinates[i],coordinates[i+1],coordinates[i+2]);
    }
    void fillDown(int state,int x,int y,int z) {
        var p=pos(x,y,z);
        if(!inside(p))return;
        while(p.y()>region.level().minY()+1) {
            int old=region.state(p);String name=FeatureFacts.block(old);
            if(!ChunkProperties.vanilla26_4_1().air(old)&&region.facts().liquid(old)==0
                    &&!name.equals("minecraft:glow_lichen")&&!name.equals("minecraft:seagrass")&&!name.equals("minecraft:tall_seagrass"))break;
            region.set(p,state,2);p=p.move(0,-1,0);
        }
    }
}
