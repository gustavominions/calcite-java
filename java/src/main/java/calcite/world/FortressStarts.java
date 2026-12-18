package calcite.world;

import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.Tag;
import calcite.world.StructureStarts.Box;
import calcite.world.StructureStarts.Piece;
import static calcite.world.StructureGeometry.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The legacy fortress start, its two weighted expansion pools, and serialized pieces. */
final class FortressStarts {
    private static final String[] IDS={"nebs","nebcr","nerc","nesr","nemt","nece","nesc","nescsc","nescrt",
            "nesclt","neccs","nectb","necsr","nebef"};
    private static final int[][] GEOMETRY={
        {-1,-3,5,10,19},{-8,-3,19,10,19},{-2,0,7,9,7},{-2,0,7,11,7},{-2,0,7,8,9},{-5,-3,13,14,13},
        {-1,0,5,7,5},{-1,0,5,7,5},{-1,0,5,7,5},{-1,0,5,7,5},{-1,-7,5,14,10},{-3,0,9,7,9},{-5,-3,13,14,13},{-1,-3,5,10,8}
    };
    private static final class Weight {
        final int kind,weight,max;
        final boolean repeat;
        int count;
        Weight(int kind,int weight,int max,boolean repeat) { this.kind=kind;this.weight=weight;this.max=max;this.repeat=repeat; }
    }
    private record Step(int kind,Box box,int direction,int depth,Map<String,Tag> tags) {
        Piece moved(int dy) { return new Piece("minecraft:"+IDS[kind],shifted(box,dy),data(direction),depth,tags); }
    }
    private final List<Step> pieces=new ArrayList<>(),pending=new ArrayList<>();
    private final List<Weight> bridge=new ArrayList<>(List.of(new Weight(0,30,0,true),new Weight(1,10,4,false),
            new Weight(2,10,4,false),new Weight(3,10,3,false),new Weight(4,5,2,false),new Weight(5,5,1,false)));
    private final List<Weight> castle=new ArrayList<>(List.of(new Weight(6,25,0,true),new Weight(7,15,5,false),
            new Weight(8,5,10,false),new Weight(9,5,10,false),new Weight(10,10,3,true),new Weight(11,7,2,false),new Weight(12,5,2,false)));
    private final WorldgenRandom random;
    private int previous=-1;

    private FortressStarts(WorldgenRandom random) { this.random=random; }

    static List<Piece> generate(int x,int z,WorldgenRandom rng,StructureStarts world,Set<String> allowed) {
        if(!world.valid(x,64,z,allowed)) return List.of();
        var l=new FortressStarts(rng);
        var start=new Step(1,new Box(x+2,64,z+2,x+20,73,z+20),face(rng),0,Map.of());
        l.pieces.add(start); l.expand(start);
        while(!l.pending.isEmpty()) l.expand(l.pending.remove(rng.nextInt(l.pending.size())));
        Box b=null;
        for(var piece:l.pieces) b=StructureBeardifier.enclose(b,piece.box);
        int range=23-(b.maxY()-b.minY()+1),dy=48-b.minY()+(range>1?rng.nextInt(range):0);
        return l.pieces.stream().map(p->p.moved(dy)).toList();
    }

    private Step create(int kind,int x,int y,int z,int d,int depth) {
        int[] s=GEOMETRY[kind];
        var box=orient(x,y,z,s[0],s[1],0,s[2],s[3],s[4],d);
        if(box.minY()<=10) return null;
        for(var p:pieces) if(intersects(p.box,box)) return null;
        Map<String,Tag> tags=switch(kind) {
            case 13 -> Map.of("Seed",new IntTag(random.nextInt()));
            case 8,9 -> Map.of("Chest",new ByteTag((byte)(random.nextInt(3)==0?1:0)));
            case 4 -> Map.of("Mob",new ByteTag((byte)0));
            default -> Map.of();
        };
        return new Step(kind,box,d,depth,tags);
    }

    private Step weighted(List<Weight> pool,int x,int y,int z,int d,int depth) {
        boolean hasLimitlessRoom=false; int sum=0;
        for(var s:pool) { if(s.max>0&&s.count<s.max) hasLimitlessRoom=true; sum+=s.weight; }
        for(int draw=0;draw<5&&hasLimitlessRoom&&sum>0&&depth<=30;draw++) {
            int choose=random.nextInt(sum);
            for(int i=0;i<pool.size();i++) {
                var s=pool.get(i);
                if((choose-=s.weight)>=0) continue;
                if((s.max>0&&s.count>=s.max)||(!s.repeat&&s.kind==previous)) break;
                var item=create(s.kind,x,y,z,d,depth);
                if(item!=null) {
                    previous=s.kind;
                    if(++s.count>=s.max&&s.max>0) pool.remove(i);
                    return item;
                }
            }
        }
        return create(13,x,y,z,d,depth);
    }

    private void add(int x,int y,int z,int d,int depth,boolean indoors) {
        var start=pieces.getFirst().box;
        if(Math.abs(x-start.minX())>112||Math.abs(z-start.minZ())>112) { create(13,x,y,z,d,depth); return; }
        var item=weighted(indoors?castle:bridge,x,y,z,d,depth+1);
        if(item!=null) { pieces.add(item); pending.add(item); }
    }

    private void forward(Step p,int along,int dy,boolean indoors) {
        var b=p.box; int y=b.minY()+dy;
        switch(p.direction) {
            case NORTH -> add(b.minX()+along,y,b.minZ()-1,NORTH,p.depth,indoors);
            case SOUTH -> add(b.minX()+along,y,b.maxZ()+1,SOUTH,p.depth,indoors);
            case WEST -> add(b.minX()-1,y,b.minZ()+along,WEST,p.depth,indoors);
            case EAST -> add(b.maxX()+1,y,b.minZ()+along,EAST,p.depth,indoors);
        }
    }

    private void left(Step p,int dy,int along,boolean indoors) {
        var b=p.box; int y=b.minY()+dy;
        if(acrossZ(p.direction)) add(b.minX()-1,y,b.minZ()+along,WEST,p.depth,indoors);
        else add(b.minX()+along,y,b.minZ()-1,NORTH,p.depth,indoors);
    }

    private void right(Step p,int dy,int along,boolean indoors) {
        var b=p.box; int y=b.minY()+dy;
        if(acrossZ(p.direction)) add(b.maxX()+1,y,b.minZ()+along,EAST,p.depth,indoors);
        else add(b.minX()+along,y,b.maxZ()+1,SOUTH,p.depth,indoors);
    }

    private void expand(Step p) {
        switch(p.kind) {
            case 0 -> forward(p,1,3,false);
            case 1 -> { forward(p,8,3,false); left(p,3,8,false); right(p,3,8,false); }
            case 2 -> { forward(p,2,0,false); left(p,0,2,false); right(p,0,2,false); }
            case 3 -> right(p,6,2,false);
            case 5 -> forward(p,5,3,true);
            case 6,10 -> forward(p,1,0,true);
            case 7 -> { forward(p,1,0,true); left(p,0,1,true); right(p,0,1,true); }
            case 8 -> right(p,0,1,true);
            case 9 -> left(p,0,1,true);
            case 11 -> {
                int along=p.direction==WEST||p.direction==NORTH?5:1;
                left(p,0,along,random.nextInt(8)>0); right(p,0,along,random.nextInt(8)>0);
            }
            case 12 -> { forward(p,5,3,true); forward(p,5,11,true); }
        }
    }
}
