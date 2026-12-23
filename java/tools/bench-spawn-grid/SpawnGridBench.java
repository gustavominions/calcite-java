package calcite.runtime;

import calcite.game.Vec3;
import calcite.world.ChunkPos;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;

public final class SpawnGridBench {
    private record Query(Vec3 at,ChunkPos chunk){}
    private static volatile long sink;
    public static void main(String[] args){
        boolean indexed=args.length>0&&args[0].equals("indexed");
        var players=new ArrayList<Vec3>();
        var random=new Random(1590);
        for(int i=0;i<200;i++)players.add(new Vec3((i%20)*1024+random.nextDouble()*20-.5,64+random.nextDouble()*40,
                (i/20)*1024+random.nextDouble()*20-.5));
        var queries=new Query[120000];
        for(int i=0;i<queries.length;i++){
            var p=players.get(random.nextInt(players.size()));
            var at=new Vec3(p.x()+random.nextDouble()*320-160,p.y()+random.nextDouble()*160-80,p.z()+random.nextDouble()*320-160);
            queries[i]=new Query(at,ChunkPos.containing(at.x(),at.z()));
        }
        var grid=new SpawnPlayerIndex(players);
        var stamp=grid.tracked();
        var tracked=tracked(players);
        var mx=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        long thread=Thread.currentThread().threadId();
        double[] queryCpu=new double[7],queryAlloc=new double[7],buildCpu=new double[7],buildAlloc=new double[7];
        long hash=0,buildHash=0;
        for(int round=-4;round<7;round++){
            int[] local=new int[players.size()];
            long h=0,c=mx.getCurrentThreadCpuTime(),a=mx.getThreadAllocatedBytes(thread);
            for(int i=0;i<queries.length;i++){
                var q=queries[i];
                if((i&511)==0)Arrays.fill(local,0);
                boolean exists=indexed?stamp.contains(q.chunk):tracked.contains(q.chunk);
                boolean near=indexed?grid.nearChunk(q.chunk):allowed(players,q.chunk,null,0);
                boolean allowed=indexed?grid.allowed(q.chunk,local,70):allowed(players,q.chunk,local,70);
                boolean spawn=indexed?grid.canSpawn(q.at):canSpawn(players,q.at);
                if(indexed)grid.charge(local,q.chunk);else charge(players,local,q.chunk);
                h=h*31+(exists?1:0)+(near?2:0)+(allowed?4:0)+(spawn?8:0);
            }
            for(int count:local)h=h*31+count;
            sink=h;
            if(round>=0){queryCpu[round]=(mx.getCurrentThreadCpuTime()-c)/1e6;queryAlloc[round]=(mx.getThreadAllocatedBytes(thread)-a)/(double)queries.length;hash=h;}
            c=mx.getCurrentThreadCpuTime();a=mx.getThreadAllocatedBytes(thread);h=0;
            for(int i=0;i<100;i++){
                if(indexed){
                    var fresh=new SpawnPlayerIndex(players).tracked();
                    h=h*31+fresh.size();
                    if(fresh.contains(queries[i].chunk))h++;
                }else{
                    var fresh=tracked(players);
                    h=h*31+fresh.size();
                    if(fresh.contains(queries[i].chunk))h++;
                }
            }
            sink=h;
            if(round>=0){buildCpu[round]=(mx.getCurrentThreadCpuTime()-c)/1e6;buildAlloc[round]=(mx.getThreadAllocatedBytes(thread)-a)/100.0;buildHash=h;}
        }
        for(var v:List.of(queryCpu,queryAlloc,buildCpu,buildAlloc))Arrays.sort(v);
        System.out.printf(Locale.ROOT,"query_ms %.3f query_B %.1f build100_ms %.3f build_B %.1f checksum %016x/%016x%n",
                queryCpu[3],queryAlloc[3],buildCpu[3],buildAlloc[3],hash,buildHash);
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
