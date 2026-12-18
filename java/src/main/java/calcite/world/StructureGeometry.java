package calcite.world;

import calcite.world.StructureStarts.Box;

final class StructureGeometry {
    static final int NORTH=2,SOUTH=3,WEST=4,EAST=5;
    private StructureGeometry() {}
    static int face(WorldgenRandom random) { return switch(random.nextInt(4)) { case 0->NORTH; case 1->EAST; case 2->SOUTH; default->WEST; }; }
    static int data(int d) { return switch(d) { case NORTH->2; case SOUTH->0; case WEST->1; case EAST->3; default->-1; }; }
    static boolean acrossZ(int d) { return d==NORTH||d==SOUTH; }
    static Box orient(int x,int y,int z,int ox,int oy,int oz,int wt,int ht,int dp,int d) {
        return switch(d) {
            case NORTH -> new Box(x+ox,y+oy,z-dp+1+oz,x+ox+wt-1,y+oy+ht-1,z+oz);
            case SOUTH -> new Box(x+ox,y+oy,z+oz,x+ox+wt-1,y+oy+ht-1,z+oz+dp-1);
            case WEST -> new Box(x-dp+1+oz,y+oy,z+ox,x+oz,y+oy+ht-1,z+ox+wt-1);
            case EAST -> new Box(x+oz,y+oy,z+ox,x+oz+dp-1,y+oy+ht-1,z+ox+wt-1);
            default -> throw new IllegalArgumentException("invalid horizontal direction");
        };
    }
    static Box shifted(Box b,int dy) { return new Box(b.minX(),b.minY()+dy,b.minZ(),b.maxX(),b.maxY()+dy,b.maxZ()); }
    static boolean intersects(Box a,Box b) {
        return a.maxX()>=b.minX()&&a.minX()<=b.maxX()&&a.maxY()>=b.minY()&&a.minY()<=b.maxY()&&a.maxZ()>=b.minZ()&&a.minZ()<=b.maxZ();
    }
}
