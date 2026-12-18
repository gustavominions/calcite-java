package calcite.world;

import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import calcite.world.StructureStarts.Box;
import calcite.world.StructureStarts.Piece;
import static calcite.world.StructureGeometry.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Stronghold's imposed crossing, pending child sequence, filler search and portal-room retry. */
final class StrongholdStarts {
    private static final String[] IDS={"shs","shph","shlt","shrt","shrc","shssd","shsd","sh5c","shcc","shli","shpr","shfc","shstart"};
    private static final int[][] SHAPES={{-1,-1,5,5,7},{-1,-1,9,5,11},{-1,-1,5,5,5},{-1,-1,5,5,5},{-4,-1,11,7,11},
            {-1,-7,5,11,8},{-1,-7,5,11,5},{-4,-3,10,9,11},{-1,-1,5,5,7},{-4,-1,14,11,15},{-4,-1,11,8,16}};
    private static final int[] WEIGHTS={40,5,20,20,10,5,5,5,5,10,20};
    private static final int[] MAXIMA={0,5,0,0,6,5,5,4,4,2,1};
    private static final class Weight {
        final int kind,weight,max; int count;
        Weight(int kind) { this.kind=kind; weight=WEIGHTS[kind]; max=MAXIMA[kind]; }
    }
    private record Step(int type,Box box,int d,int depth,int doors,Map<String,Tag> tags) {
        Piece move(int dy) { return new Piece("minecraft:"+IDS[type],shifted(box,dy),data(d),depth,tags); }
    }
    private final List<Step> pieces=new ArrayList<>(),pending=new ArrayList<>();
    private final List<Weight> options=new ArrayList<>();
    private final WorldgenRandom random;
    private int previous=-1;
    private boolean imposed,portal;

    private StrongholdStarts(WorldgenRandom rng) {
        random=rng;
        for(int i=0;i<WEIGHTS.length;i++) options.add(new Weight(i));
    }

    static List<Piece> generate(int cx,int cz,long seed,WorldgenRandom rng,StructureStarts world,Set<String> allowed) {
        int x=cx<<4,z=cz<<4;
        if(!world.valid(x,0,z,allowed)) return List.of();
        for(int attempt=0;attempt<512;attempt++) {
            rng.setLargeFeatureSeed(seed+attempt,cx,cz);
            var l=new StrongholdStarts(rng);
            var fields=new LinkedHashMap<String,Tag>(); fields.put("EntryDoor",door(0)); fields.put("Source",flag(true));
            var start=new Step(12,new Box(x+2,64,z+2,x+6,74,z+6),face(rng),0,0,fields);
            l.pieces.add(start); l.expand(start);
            while(!l.pending.isEmpty()) l.expand(l.pending.remove(rng.nextInt(l.pending.size())));
            Box b=null;
            for(var p:l.pieces) b=StructureBeardifier.enclose(b,p.box);
            int goal=world.seaLevel()-10,ceiling=b.maxY()-b.minY()+1+world.generatorBottom()+1;
            if(ceiling<goal) ceiling+=rng.nextInt(goal-ceiling);
            int dy=ceiling-b.maxY();
            if(l.portal) return l.pieces.stream().map(p->p.move(dy)).toList();
        }
        throw new IllegalStateException("stronghold portal search exceeded its bounded retries");
    }

    private Step create(int k,int x,int y,int z,int d,int depth) {
        int[] s=SHAPES[k];
        var b=orient(x,y,z,s[0],s[1],0,s[2],s[3],s[4],d);
        if(!fits(b)) {
            if(k!=9) return null;
            b=orient(x,y,z,-4,-1,0,14,6,15,d);
            if(!fits(b)) return null;
        }
        var fields=new LinkedHashMap<String,Tag>();
        int bits=0;
        if(k==10) {
            fields.put("EntryDoor",door(0)); fields.put("Mob",flag(false));
        } else {
            fields.put("EntryDoor",door(random.nextInt(5)));
            switch(k) {
                case 0 -> {
                    boolean a=random.nextInt(2)==0,both=random.nextInt(2)==0;
                    fields.put("Left",flag(a)); fields.put("Right",flag(both));
                    bits=(a?1:0)|(both?2:0);
                }
                case 4 -> fields.put("Type",new IntTag(random.nextInt(5)));
                case 6 -> fields.put("Source",flag(false));
                case 7 -> {
                    boolean a=random.nextBoolean(),bHigh=random.nextBoolean(),c=random.nextBoolean(),e=random.nextInt(3)>0;
                    fields.put("leftLow",flag(a)); fields.put("leftHigh",flag(bHigh));
                    fields.put("rightLow",flag(c)); fields.put("rightHigh",flag(e));
                    bits=(a?1:0)|(bHigh?2:0)|(c?4:0)|(e?8:0);
                }
                case 8 -> fields.put("Chest",flag(false));
                case 9 -> fields.put("Tall",flag(b.maxY()-b.minY()+1>6));
            }
        }
        return new Step(k,b,d,depth,bits,fields);
    }

    private boolean fits(Box box) {
        if(box.minY()<=10) return false;
        for(var p:pieces) if(intersects(box,p.box)) return false;
        return true;
    }

    private Step next(int x,int y,int z,int d,int depth) {
        int sum=0; boolean available=false;
        for(var w:options) { sum+=w.weight; if(w.max>0&&w.count<w.max) available=true; }
        if(!available) return null;
        if(imposed) {
            imposed=false;
            var forced=create(7,x,y,z,d,depth);
            if(forced!=null) return forced;
        }
        for(int t=0;t<5;t++) {
            int value=random.nextInt(sum);
            for(int i=0;i<options.size();i++) {
                var item=options.get(i);
                if((value-=item.weight)>=0) continue;
                int k=item.kind;
                if((item.max>0&&item.count>=item.max)||k==previous||(k==9&&depth<=4)||(k==10&&depth<=5)) break;
                var p=create(k,x,y,z,d,depth);
                if(p!=null) {
                    previous=k;
                    if(++item.count>=item.max&&item.max>0) options.remove(i);
                    return p;
                }
            }
        }
        var limit=orient(x,y,z,-1,-1,0,5,5,4,d);
        for(var p:pieces) {
            if(!intersects(p.box,limit)) continue;
            if(p.box.minY()!=limit.minY()) return null;
            for(int length=2;length>=1;length--) if(!intersects(p.box,orient(x,y,z,-1,-1,0,5,5,length,d))) {
                var fill=orient(x,y,z,-1,-1,0,5,5,length+1,d);
                if(fill.minY()<=1) return null;
                var fields=new LinkedHashMap<String,Tag>();
                fields.put("EntryDoor",door(0)); fields.put("Steps",new IntTag(length+1));
                return new Step(11,fill,d,depth,0,fields);
            }
            return null;
        }
        return null;
    }

    private void add(int x,int y,int z,int d,int depth) {
        var root=pieces.getFirst().box;
        if(depth>50||Math.abs(x-root.minX())>112||Math.abs(z-root.minZ())>112) return;
        var made=next(x,y,z,d,depth+1);
        if(made!=null) { pieces.add(made); pending.add(made); }
    }

    private void forward(Step p,int along,int dy) {
        var b=p.box; int y=b.minY()+dy;
        switch(p.d) {
            case NORTH -> add(b.minX()+along,y,b.minZ()-1,NORTH,p.depth);
            case SOUTH -> add(b.minX()+along,y,b.maxZ()+1,SOUTH,p.depth);
            case WEST -> add(b.minX()-1,y,b.minZ()+along,WEST,p.depth);
            case EAST -> add(b.maxX()+1,y,b.minZ()+along,EAST,p.depth);
        }
    }

    private void left(Step p,int dy,int along) {
        var b=p.box; int y=b.minY()+dy;
        if(acrossZ(p.d)) add(b.minX()-1,y,b.minZ()+along,WEST,p.depth);
        else add(b.minX()+along,y,b.minZ()-1,NORTH,p.depth);
    }

    private void right(Step p,int dy,int along) {
        var b=p.box; int y=b.minY()+dy;
        if(acrossZ(p.d)) add(b.maxX()+1,y,b.minZ()+along,EAST,p.depth);
        else add(b.minX()+along,y,b.maxZ()+1,SOUTH,p.depth);
    }

    private void expand(Step p) {
        switch(p.type) {
            case 12 -> { imposed=true; forward(p,1,1); }
            case 0 -> { forward(p,1,1); if((p.doors&1)!=0) left(p,1,2); if((p.doors&2)!=0) right(p,1,2); }
            case 1,5,6,8 -> forward(p,1,1);
            case 2 -> { if(p.d==NORTH||p.d==EAST) left(p,1,1); else right(p,1,1); }
            case 3 -> { if(p.d==NORTH||p.d==EAST) right(p,1,1); else left(p,1,1); }
            case 4 -> { forward(p,4,1); left(p,1,4); right(p,1,4); }
            case 7 -> {
                boolean flip=p.d==WEST||p.d==NORTH;
                int a=flip?5:3,b=flip?3:5;
                forward(p,5,1);
                if((p.doors&1)!=0) left(p,a,1);
                if((p.doors&2)!=0) left(p,b,7);
                if((p.doors&4)!=0) right(p,a,1);
                if((p.doors&8)!=0) right(p,b,7);
            }
            case 10 -> portal=true;
        }
    }

    private static StringTag door(int seed) {
        return new StringTag(switch(seed) { case 2->"WOOD_DOOR"; case 3->"GRATES"; case 4->"IRON_DOOR"; default->"OPENING"; });
    }
    private static ByteTag flag(boolean yes) { return new ByteTag((byte)(yes?1:0)); }
}
