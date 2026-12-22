package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.world.FeatureRegion.Pos;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;

public final class FeatureColumnScanTest {
    public static void main(String[] args) throws Exception {
        var path=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(path==null)StandaloneSkip.missing("stock feature facts");
        var facts=FeatureFacts.open(Path.of(path));
        var level=new NoiseTerrain.Level(-32,80);
        var chunks=new ArrayList<FeatureRegion.Chunk>();
        int stone=SurfaceAssets.state("minecraft:stone"),glass=SurfaceAssets.state("minecraft:glass"),water=SurfaceAssets.state("minecraft:water");
        for(int c=0;c<9;c++) {
            var states=new int[level.height()*256];var heights=new int[256];
            for(int i=0;i<states.length;i++)if(i/4096==1||i/4096==3)
                states[i]=switch((i+3*c)%11) {case 0->stone;case 1->glass;case 2->water;default->FeatureRegion.AIR;};
            chunks.add(new FeatureRegion.Chunk(new NoiseTerrain.Chunk(level,states,heights,heights,Collections.nCopies(5,List.of()))));
        }
        var world=new FeatureRegion(0,0,facts,chunks,1,null,null,0,80);
        var parser=new FeaturePredicates(facts,new CarverProviders.Bounds(-32,80,0));
        var tests=new ArrayList<FeaturePredicates.Test>();tests.add(FeaturePredicates.TRUE);
        for(int dy:new int[]{-16,-2,0,1,16}) {
            var off=List.of(0L,(long)dy,0L);
            for(String type:List.of("solid","replaceable"))tests.add(parser.read(Map.of("type",type,"offset",off)));
            tests.add(parser.read(Map.of("type","matching_blocks","blocks",List.of("minecraft:air","minecraft:void_air"),"offset",off)));
            tests.add(parser.read(Map.of("type","matching_blocks","blocks",List.of("minecraft:water","minecraft:glass"),"offset",off)));
        }
        tests.add(parser.read(Map.of("type","solid","offset",List.of(1L,2L,0L))));
        var random=new Random(1250);
        for(int i=0;i<60000;i++) {
            int x=i%4==0?67:random.nextInt(48)-16,z=random.nextInt(48)-16;
            var p=new Pos(x,random.nextInt(100)-40,z);int d=(i&1)==0?1:-1,count=random.nextInt(32)+1;
            var target=tests.get(random.nextInt(tests.size()));var allowed=tests.get(random.nextInt(tests.size()));
            var expected=scalar(world,p,d,count,target,allowed);
            var actual=FeaturePredicates.scan(world,p,d,count,target,allowed);
            if(!Objects.equals(expected,actual))throw new AssertionError("scan "+i+" "+p+": "+expected+" vs "+actual);
        }
        var center=chunks.get(4);
        var hit=new Pos(7,12,7);
        var target=parser.read(Map.of("type","solid"));
        var allowed=parser.read(Map.of("type","matching_blocks","blocks",List.of("minecraft:air")));
        int previous=center.store(hit,stone);
        if(!hit.equals(FeaturePredicates.scan(world,new Pos(7,0,7),1,12,target,allowed)))
            throw new AssertionError("missed disallowed target at final step after newly occupied section");
        center.store(hit,previous);
        if(FeaturePredicates.scan(world,new Pos(7,0,7),1,12,target,allowed)!=null)
            throw new AssertionError("stale occupancy after restoring air");
        System.out.println("60000 environment scans and 2 occupancy transitions");
    }

    private static Pos scalar(FeatureRegion w,Pos p,int direction,int count,FeaturePredicates.Test target,FeaturePredicates.Test allowed) {
        if(!allowed.at(w,p))return null;
        for(int i=0;i<count;i++) {
            if(target.at(w,p))return p;
            p=p.move(0,direction,0);
            if(w.outside(p.y()))return null;
            if(!allowed.at(w,p))break;
        }
        return target.at(w,p)?p:null;
    }
}
