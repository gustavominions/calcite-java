package calcite.world;

import static calcite.world.JigsawPools.*;
import calcite.world.StructureStarts.Box;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

public final class JigsawCandidateIndexTest {
    public static void main(String[] args) {
        int queries=0,orders=0;
        var random=new Random(1270);
        for(int base:new int[]{0,-993,1001,29_999_700,-29_999_700}) {
            var bounds=new Box(base-128,-64,base-128,base+128,319,base+128);
            var indexed=new JigsawPlacement.Available(bounds);
            var taken=new ArrayList<Box>();
            for(int n=0;n<80;n++) {
                int x=base-96+random.nextInt(193),z=base-96+random.nextInt(193),y=random.nextInt(300)-53;
                var added=new Box(x,y,z,x+random.nextInt(31),y+random.nextInt(24),z+random.nextInt(31));
                for(int i=0;i<64;i++) {
                    int qx=base-142+random.nextInt(285),qz=base-142+random.nextInt(285),qy=random.nextInt(440)-95;
                    Box query=switch(i%8) {
                        case 0->added;
                        case 1->bounds;
                        case 2->new Box(x,y,z,x,y,z);
                        case 3->new Box(x,added.maxY()+1,z,added.maxX(),added.maxY()+1,added.maxZ());
                        default->new Box(qx,qy,qz,qx+random.nextInt(48),qy+random.nextInt(32),qz+random.nextInt(48));
                    };
                    boolean reference=query.minX()>=bounds.minX()&&query.maxX()<=bounds.maxX()
                            &&query.minY()>=bounds.minY()&&query.maxY()<=bounds.maxY()
                            &&query.minZ()>=bounds.minZ()&&query.maxZ()<=bounds.maxZ();
                    for(var p:taken)if(p.maxX()>=query.minX()&&p.minX()<=query.maxX()&&p.maxZ()>=query.minZ()
                            &&p.minZ()<=query.maxZ()&&p.maxY()>=query.minY()&&p.minY()<=query.maxY())reference=false;
                    if(indexed.fits(query)!=reference)throw new AssertionError("jigsaw space at "+n+": "+query);
                    queries++;
                }
                indexed.add(added);taken.add(added);
            }
        }
        var origin=new Point(-1001,31,999);
        for(int n:new int[]{0,1,2,7,16,31,128}) {
            var palette=new ArrayList<Connector>();
            for(int i=0;i<n;i++)palette.add(new Connector(new Point(i,i&3,-i),Direction.NORTH,Direction.UP,false,
                    "piece"+i,"pool","target",i%9,(i%7)-3));
            for(long seed=0;seed<16;seed++)for(int turn=0;turn<4;turn++)for(boolean legacy:List.of(true,false)) {
                var a=legacy?WorldgenRandom.legacy(seed):WorldgenRandom.xoroshiro(seed);
                var b=legacy?WorldgenRandom.legacy(seed):WorldgenRandom.xoroshiro(seed);
                var expected=new ArrayList<Connector>();
                for(var c:palette)expected.add(c.at(origin,turn));
                for(int i=n;i>1;i--)java.util.Collections.swap(expected,i-1,a.nextInt(i));
                expected.sort(Comparator.comparingInt(Connector::selection).reversed());
                if(!expected.equals(JigsawPools.placedConnectors(palette,origin,turn,b))||a.nextLong()!=b.nextLong())
                    throw new AssertionError("jigsaw connector order or RNG state");
                orders++;
            }
        }
        System.out.println(queries+" jigsaw space checks, "+orders+" connector order and RNG checks");
    }
}
