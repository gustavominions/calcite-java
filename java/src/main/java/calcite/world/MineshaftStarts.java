package calcite.world;

import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.Tag;
import calcite.world.StructureStarts.Box;
import calcite.world.StructureStarts.Piece;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

/** Ordered branching and persistent geometry of normal and badlands mineshafts. */
final class MineshaftStarts {
    private static final int NORTH=2,SOUTH=3,WEST=4,EAST=5;
    private enum Kind { ROOM,CROSSING,CORRIDOR,STAIRS }
    private static final class Branch {
        final Kind kind; final Box box; final int facing,depth;
        final boolean rails,spiders;
        final int sections;
        final List<Box> entrances=new ArrayList<>();
        Branch(Kind kind,Box box,int facing,int depth,boolean rails,boolean spiders,int sections) {
            this.kind=kind; this.box=box; this.facing=facing; this.depth=depth;
            this.rails=rails; this.spiders=spiders; this.sections=sections;
        }
        Piece freeze(boolean mesa,int dy) {
            var fields=new LinkedHashMap<String,Tag>();
            fields.put("MST",new IntTag(mesa?1:0));
            String id=switch(kind) {
                case ROOM -> {
                    fields.put("Entrances",new ListTag(entrances.isEmpty()?0:11,
                            entrances.stream().map(b->(Tag)raise(b,dy).tag()).toList()));
                    yield "minecraft:msroom";
                }
                case CROSSING -> {
                    fields.put("tf",flag(box.maxY()-box.minY()+1>3));
                    fields.put("D",new ByteTag((byte)direction(facing)));
                    yield "minecraft:mscrossing";
                }
                case CORRIDOR -> {
                    fields.put("hr",flag(rails)); fields.put("sc",flag(spiders)); fields.put("hps",flag(false));
                    fields.put("Num",new IntTag(sections)); yield "minecraft:mscorridor";
                }
                case STAIRS -> "minecraft:msstairs";
            };
            int face=kind==Kind.CROSSING||facing<0?-1:direction(facing);
            return new Piece(id,raise(box,dy),face,depth,fields);
        }
    }

    private final WorldgenRandom random;
    private final List<Branch> pieces=new ArrayList<>();

    private MineshaftStarts(WorldgenRandom random) { this.random=random; }

    static List<Piece> generate(int x,int z,boolean mesa,WorldgenRandom rng,StructureStarts world,Set<String> allowed) {
        var shaft=new MineshaftStarts(rng);
        rng.nextDouble();
        int west=x+2,north=z+2;
        int east=west+7+rng.nextInt(6),top=54+rng.nextInt(6),south=north+7+rng.nextInt(6);
        var room=new Branch(Kind.ROOM,new Box(west,50,north,east,top,south),-1,0,false,false,0);
        shaft.pieces.add(room); shaft.expand(room);
        Box b=null;
        for(var p:shaft.pieces) b=StructureBeardifier.enclose(b,p.box);
        int dy;
        if(mesa) {
            int ax=b.minX()+(b.maxX()-b.minX()+1)/2,ay=b.minY()+(b.maxY()-b.minY()+1)/2,az=b.minZ()+(b.maxZ()-b.minZ()+1)/2;
            int surface=world.first(ax,az,false)+1;
            dy=(surface<=world.seaLevel()?world.seaLevel():rng.nextIntBetween(world.seaLevel(),surface))-ay;
        } else {
            int topCap=world.seaLevel()-10;
            int ceiling=b.maxY()-b.minY()+1+world.generatorBottom()+1;
            if(ceiling<topCap) ceiling+=rng.nextInt(topCap-ceiling);
            dy=ceiling-b.maxY();
        }
        if(!world.valid(x+8,50+dy,z,allowed)) return List.of();
        var end=new ArrayList<Piece>();
        for(var p:shaft.pieces) end.add(p.freeze(mesa,dy));
        return List.copyOf(end);
    }

    private Branch generate(int x,int y,int z,int d,int depth) {
        if(depth>8||Math.abs(x-pieces.getFirst().box.minX())>80||Math.abs(z-pieces.getFirst().box.minZ())>80) return null;
        var b=randomPiece(x,y,z,d,depth+1);
        if(b==null) return null;
        pieces.add(b); expand(b); return b;
    }

    private Branch randomPiece(int x,int y,int z,int d,int depth) {
        int selection=random.nextInt(100);
        if(selection>=80) {
            int h=random.nextInt(4)==0?6:2;
            var b=switch(d) {
                case SOUTH -> at(x,y,z,-1,0,0,3,h,4);
                case WEST -> at(x,y,z,-4,0,-1,0,h,3);
                case EAST -> at(x,y,z,0,0,-1,4,h,3);
                default -> at(x,y,z,-1,0,-4,3,h,0);
            };
            return collision(b)?null:new Branch(Kind.CROSSING,b,d,depth,false,false,0);
        }
        if(selection>=70) {
            var b=switch(d) {
                case SOUTH -> at(x,y,z,0,-5,0,2,2,8);
                case WEST -> at(x,y,z,-8,-5,0,0,2,2);
                case EAST -> at(x,y,z,0,-5,0,8,2,2);
                default -> at(x,y,z,0,-5,-8,2,2,0);
            };
            return collision(b)?null:new Branch(Kind.STAIRS,b,d,depth,false,false,0);
        }
        for(int sections=2+random.nextInt(3);sections>0;sections--) {
            int n=sections*5-1;
            var b=switch(d) {
                case SOUTH -> at(x,y,z,0,0,0,2,2,n);
                case WEST -> at(x,y,z,-n,0,0,0,2,2);
                case EAST -> at(x,y,z,0,0,0,n,2,2);
                default -> at(x,y,z,0,0,-n,2,2,0);
            };
            if(!collision(b)) {
                boolean rails=random.nextInt(3)==0,spiders=!rails&&random.nextInt(23)==0;
                return new Branch(Kind.CORRIDOR,b,d,depth,rails,spiders,sections);
            }
        }
        return null;
    }

    private boolean collision(Box b) {
        for(var existing:pieces) {
            var p=existing.box;
            if(p.maxX()>=b.minX()&&p.minX()<=b.maxX()&&p.maxY()>=b.minY()&&p.minY()<=b.maxY()
                    &&p.maxZ()>=b.minZ()&&p.minZ()<=b.maxZ()) return true;
        }
        return false;
    }

    private void expand(Branch p) {
        var b=p.box; int y=b.minY(),d=p.facing,n=p.depth;
        switch(p.kind) {
            case ROOM -> room(p);
            case CORRIDOR -> corridor(b,d,n);
            case STAIRS -> {
                switch(d) {
                    case NORTH -> generate(b.minX(),y,b.minZ()-1,NORTH,n);
                    case SOUTH -> generate(b.minX(),y,b.maxZ()+1,SOUTH,n);
                    case WEST -> generate(b.minX()-1,y,b.minZ(),WEST,n);
                    case EAST -> generate(b.maxX()+1,y,b.minZ(),EAST,n);
                }
            }
            case CROSSING -> {
                if(d!=SOUTH) generate(b.minX()+1,y,b.minZ()-1,NORTH,n);
                if(d!=NORTH) generate(b.minX()+1,y,b.maxZ()+1,SOUTH,n);
                if(d!=EAST) generate(b.minX()-1,y,b.minZ()+1,WEST,n);
                if(d!=WEST) generate(b.maxX()+1,y,b.minZ()+1,EAST,n);
                if(b.maxY()-y+1>3) {
                    if(random.nextBoolean()) generate(b.minX()+1,y+4,b.minZ()-1,NORTH,n);
                    if(random.nextBoolean()) generate(b.minX()-1,y+4,b.minZ()+1,WEST,n);
                    if(random.nextBoolean()) generate(b.maxX()+1,y+4,b.minZ()+1,EAST,n);
                    if(random.nextBoolean()) generate(b.minX()+1,y+4,b.maxZ()+1,SOUTH,n);
                }
            }
        }
    }

    private void corridor(Box b,int d,int depth) {
        int end=random.nextInt(4),y=b.minY()-1+random.nextInt(3);
        switch(d) {
            case SOUTH -> {
                if(end<=1) generate(b.minX(),y,b.maxZ()+1,d,depth);
                else if(end==2) generate(b.minX()-1,y,b.maxZ()-3,WEST,depth);
                else generate(b.maxX()+1,y,b.maxZ()-3,EAST,depth);
            }
            case WEST -> {
                if(end<=1) generate(b.minX()-1,y,b.minZ(),d,depth);
                else if(end==2) generate(b.minX(),y,b.minZ()-1,NORTH,depth);
                else generate(b.minX(),y,b.maxZ()+1,SOUTH,depth);
            }
            case EAST -> {
                if(end<=1) generate(b.maxX()+1,y,b.minZ(),d,depth);
                else if(end==2) generate(b.maxX()-3,y,b.minZ()-1,NORTH,depth);
                else generate(b.maxX()-3,y,b.maxZ()+1,SOUTH,depth);
            }
            default -> {
                if(end<=1) generate(b.minX(),y,b.minZ()-1,d,depth);
                else if(end==2) generate(b.minX()-1,y,b.minZ(),WEST,depth);
                else generate(b.maxX()+1,y,b.minZ(),EAST,depth);
            }
        }
        if(depth>=8) return;
        if(d==EAST||d==WEST) {
            for(int x=b.minX()+3;x+3<=b.maxX();x+=5) {
                int pick=random.nextInt(5);
                if(pick==0) generate(x,b.minY(),b.minZ()-1,NORTH,depth+1);
                else if(pick==1) generate(x,b.minY(),b.maxZ()+1,SOUTH,depth+1);
            }
        } else {
            for(int z=b.minZ()+3;z+3<=b.maxZ();z+=5) {
                int pick=random.nextInt(5);
                if(pick==0) generate(b.minX()-1,b.minY(),z,WEST,depth+1);
                else if(pick==1) generate(b.maxX()+1,b.minY(),z,EAST,depth+1);
            }
        }
    }

    private void room(Branch room) {
        var b=room.box;
        int space=Math.max(1,b.maxY()-b.minY()-3);
        for(int side=0;side<4;side++) {
            int span=side<2?b.maxX()-b.minX()+1:b.maxZ()-b.minZ()+1;
            for(int at=0;at<span;at+=4) {
                at+=random.nextInt(span);
                if(at+3>span) break;
                int y=b.minY()+random.nextInt(space)+1;
                var child=switch(side) {
                    case 0 -> generate(b.minX()+at,y,b.minZ()-1,NORTH,room.depth);
                    case 1 -> generate(b.minX()+at,y,b.maxZ()+1,SOUTH,room.depth);
                    case 2 -> generate(b.minX()-1,y,b.minZ()+at,WEST,room.depth);
                    default -> generate(b.maxX()+1,y,b.minZ()+at,EAST,room.depth);
                };
                if(child!=null) {
                    var c=child.box;
                    room.entrances.add(switch(side) {
                        case 0 -> new Box(c.minX(),c.minY(),b.minZ(),c.maxX(),c.maxY(),b.minZ()+1);
                        case 1 -> new Box(c.minX(),c.minY(),b.maxZ()-1,c.maxX(),c.maxY(),b.maxZ());
                        case 2 -> new Box(b.minX(),c.minY(),c.minZ(),b.minX()+1,c.maxY(),c.maxZ());
                        default -> new Box(b.maxX()-1,c.minY(),c.minZ(),b.maxX(),c.maxY(),c.maxZ());
                    });
                }
            }
        }
    }

    private static Box at(int x,int y,int z,int minX,int minY,int minZ,int maxX,int maxY,int maxZ) {
        return new Box(x+minX,y+minY,z+minZ,x+maxX,y+maxY,z+maxZ);
    }
    private static Box raise(Box b,int dy) { return new Box(b.minX(),b.minY()+dy,b.minZ(),b.maxX(),b.maxY()+dy,b.maxZ()); }
    private static ByteTag flag(boolean value) { return new ByteTag((byte)(value?1:0)); }
    private static int direction(int f) { return switch(f) { case SOUTH -> 0; case WEST -> 1; case NORTH -> 2; default -> 3; }; }
}
