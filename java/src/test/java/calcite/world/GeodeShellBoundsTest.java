package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public final class GeodeShellBoundsTest {
    public static void main(String[] args) {
        var origin=new Pos(-533,8,761);
        var range=new TerrainNoise.Range(-2,2);
        var one=List.of(origin);var none=List.of(0);
        if(GeodeDecoration.shellBounds(origin,-32,32,one,none,range,0,1)!=null
                ||GeodeDecoration.shellBounds(origin,-32,31,one,none,range,1,1)!=null
                ||GeodeDecoration.shellBounds(origin,-32,31,one,none,new TerrainNoise.Range(Float.NaN,2),0,1)!=null
                ||GeodeDecoration.shellBounds(origin,-31,31,java.util.Collections.nCopies(17,origin),java.util.Collections.nCopies(17,0),range,0,10)!=null)
            throw new AssertionError("unbounded geode must take scalar path");
        var empty=GeodeDecoration.shellBounds(origin,-4,4,one,List.of(10),range,0,2);
        if(empty==null||empty.contains(0,0,0))throw new AssertionError("all sources below the outer layer");
        var random=new Random(1270);
        int total=0,rejected=0,active=0;
        for(int seed=0;seed<128;seed++) {
            var p=new Pos(random.nextInt(),random.nextInt(),random.nextInt());
            int n=1+random.nextInt(16);double multiplier=switch(seed%4) { case 0->0;case 1->0.005;case 2->0.05;default->1; };
            double outer=(seed%7==0)?Math.nextDown(1/Math.sqrt(3.0)):0.15+random.nextDouble()*1.8;
            var centers=new ArrayList<Pos>();var offsets=new ArrayList<Integer>();
            for(int i=0;i<n;i++) {
                centers.add(p.move(1+random.nextInt(20),1+random.nextInt(20),1+random.nextInt(20)));
                offsets.add(random.nextInt(11));
            }
            var b=GeodeDecoration.shellBounds(p,-12,12,centers,offsets,range,multiplier,outer);
            for(int z=-12;z<=12;z++)for(int y=-12;y<=12;y++)for(int x=-12;x<=12;x++) {
                total++;
                var at=p.move(x,y,z);double shell=0;
                for(int i=0;i<n;i++) {
                    var q=centers.get(i);
                    double dx=at.x()-q.x(),dy=at.y()-q.y(),dz=at.z()-q.z();
                    shell+=1/Math.sqrt(dx*dx+(dy*dy+dz*dz+offsets.get(i)))+range.max()*multiplier;
                }
                if(shell>=outer)active++;
                if(b!=null&&!b.contains(x,y,z)) {
                    rejected++;
                    if(shell>=outer)throw new AssertionError("removed reachable shell: "+seed+" "+at);
                }
            }
        }
        if(rejected==0||active==0||active==total)throw new AssertionError("untested geode outcomes");
        System.out.println(total+" voxel bounds, "+rejected+" conservative rejections, "+active+" potentially active");
    }
}
