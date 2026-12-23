package calcite.runtime;

import calcite.game.Vec3;
import calcite.world.ChunkPos;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;

public final class SpawnPlayerIndexTest {
    public static void main(String[] args){
        var rng=new Random(1590);
        int checks=0,trackedChecks=0;
        var scenarios=new ArrayList<List<Vec3>>();
        for(int size:new int[]{0,1,8,9,16,64,200})for(boolean spread:List.of(false,true)){
            var players=new ArrayList<Vec3>();
            for(int i=0;i<size;i++)players.add(new Vec3((spread?i%20*1024:0)+rng.nextDouble()*256-128,32+rng.nextDouble()*160,
                    (spread?i/20*1024:0)+rng.nextDouble()*256-128));
            scenarios.add(players);
        }
        scenarios.add(List.of(new Vec3(Double.NaN,64,0),new Vec3(0,64,0),new Vec3(Double.POSITIVE_INFINITY,64,0)));
        var edge=new ArrayList<Vec3>();
        edge.add(new Vec3(0,64,0));edge.add(new Vec3(1e9,64,-1e9));
        for(int i=0;i<10;i++)edge.add(new Vec3(1000*i+1000,64,9999));
        scenarios.add(edge);
        var bad=new ArrayList<>(edge);bad.add(new Vec3(0,Double.NaN,0));scenarios.add(bad);
        for(var players:scenarios){
            var index=new SpawnPlayerIndex(players);
            var tracked=index.tracked();
            var expected=tracked(players);
            if(tracked.size()!=expected.size())throw new AssertionError("tracked count");
            for(var p:expected)if(!tracked.contains(p))throw new AssertionError("lost tracked chunk "+p);
            trackedChecks+=expected.size();
            int[] counts=new int[players.size()],ref=new int[players.size()];
            for(int sample=0;sample<4000;sample++){
                Vec3 center=players.isEmpty()?new Vec3(0,0,0):players.get(rng.nextInt(players.size()));
                double px=center.x()+rng.nextDouble()*600-300,pz=center.z()+rng.nextDouble()*600-300;
                var pos=new ChunkPos((int)Math.floor(px/16),(int)Math.floor(pz/16));
                if(tracked.contains(pos)!=expected.contains(pos))throw new AssertionError("phantom chunk");
                var at=new Vec3(px,center.y()+rng.nextDouble()*400-200,pz);
                if(index.canSpawn(at)!=canSpawn(players,at))throw new AssertionError("spawn distance "+at);
                if(index.nearChunk(pos)!=allowed(players,pos,null,0))throw new AssertionError("spawn chunk "+pos);
                if(sample%31==0)for(int i=0;i<counts.length;i++)counts[i]=ref[i]=rng.nextInt(72);
                if(index.allowed(pos,counts,70)!=allowed(players,pos,ref,70))throw new AssertionError("local cap "+pos);
                index.charge(counts,pos);
                charge(players,ref,pos);
                if(!Arrays.equals(counts,ref))throw new AssertionError("local charges");
                checks++;
            }
        }
        var border=new SpawnPlayerIndex(edge);
        for(double d:new double[]{Math.nextDown(24.0),24,Math.nextUp(24.0),Math.nextDown(128.0),128,Math.nextUp(128.0)})
            for(var at:List.of(new Vec3(d,64,0),new Vec3(-d,64,0),new Vec3(0,64+d,0),new Vec3(0,64,d),new Vec3(1e9-d,64,-1e9))){
                if(border.canSpawn(at)!=canSpawn(edge,at))throw new AssertionError("distance boundary "+at);
                checks++;
            }
        System.out.println("spawn grid: "+checks+" exact spawn/local cap cases, "+trackedChecks+" exact tracked chunks including overlaps and negatives");
    }
    private static HashSet<ChunkPos> tracked(List<Vec3> players){
        var set=new HashSet<ChunkPos>();
        for(var p:players){
            var center=ChunkPos.containing(p.x(),p.z());
            for(int x=-8;x<=8;x++)for(int z=-8;z<=8;z++)set.add(new ChunkPos(center.x()+x,center.z()+z));
        }
        return set;
    }
    private static boolean canSpawn(List<Vec3> players,Vec3 p){
        double nearest=Double.POSITIVE_INFINITY;
        for(var player:players)nearest=Math.min(nearest,NaturalMobDistance.squared(player,p.x(),p.y(),p.z()));
        return NaturalMobDistance.canSpawn(nearest);
    }
    private static boolean near(Vec3 p,ChunkPos pos){
        double dx=p.x()-(pos.x()*16+8),dz=p.z()-(pos.z()*16+8);
        return dx*dx+dz*dz<128*128;
    }
    private static boolean allowed(List<Vec3> players,ChunkPos pos,int[] counts,int cap){
        for(int i=0;i<players.size();i++)if((counts==null||counts[i]<cap)&&near(players.get(i),pos))return true;
        return false;
    }
    private static void charge(List<Vec3> players,int[] counts,ChunkPos pos){
        for(int i=0;i<players.size();i++)if(near(players.get(i),pos))counts[i]++;
    }
}
