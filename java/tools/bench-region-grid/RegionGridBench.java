package calcite.runtime;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;

public final class RegionGridBench {
    private record Query(int x,int z,int x1,int z1,long actor){}
    private static volatile long sink;
    public static void main(String[] args){
        var players=new ArrayList<RegionLayout.Player>();
        var moved=new ArrayList<RegionLayout.Player>();
        var tickets=new ArrayList<RegionLayout.Ticket>();
        for(int i=0;i<200;i++){
            int x=(i%20)*128-1280,z=(i/20)*128-640;
            players.add(new RegionLayout.Player(i,0,x,z,8,i));
            moved.add(new RegionLayout.Player(i,0,x+1,z-1,8,i));
            tickets.add(new RegionLayout.Ticket(0,x+6,z+3,2));
        }
        var layout=new RegionLayout();
        layout.update(players,tickets);
        var snap=layout.snapshot();
        var rng=new Random(1563);
        var queries=new Query[120000];
        for(int i=0;i<queries.length;i++){
            var p=players.get(rng.nextInt(players.size()));
            int span=(i&3)==0?7:33;
            int x=p.x()+rng.nextInt(2*span+1)-span,z=p.z()+rng.nextInt(2*span+1)-span;
            long actor=(i%3)==0?RegionLayout.GLOBAL:snap.regionOfPlayer(p.id());
            queries[i]=new Query(x,z,x+rng.nextInt(7),z+rng.nextInt(7),actor);
        }
        var mx=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        long thread=Thread.currentThread().threadId();
        double[] pointCpu=new double[7],boxCpu=new double[7],pointAlloc=new double[7],boxAlloc=new double[7],rebuild=new double[7];
        long pointHash=0,boxHash=0;
        for(int round=-4;round<7;round++){
            long h=0,c=mx.getCurrentThreadCpuTime(),a=mx.getThreadAllocatedBytes(thread);
            for(Query q:queries)h=h*31+snap.owner(0,q.x,q.z);
            sink=h;
            if(round>=0){pointCpu[round]=(mx.getCurrentThreadCpuTime()-c)/1e6;pointAlloc[round]=(mx.getThreadAllocatedBytes(thread)-a)/(double)queries.length;pointHash=h;}
            h=0;c=mx.getCurrentThreadCpuTime();a=mx.getThreadAllocatedBytes(thread);
            for(Query q:queries)h=h*31+(snap.ownsChunkBox(0,q.actor,q.x,q.z,q.x1,q.z1)?1:0);
            sink=h;
            if(round>=0){boxCpu[round]=(mx.getCurrentThreadCpuTime()-c)/1e6;boxAlloc[round]=(mx.getThreadAllocatedBytes(thread)-a)/(double)queries.length;boxHash=h;}
            c=mx.getCurrentThreadCpuTime();h=0;
            for(int i=0;i<200;i++){
                layout.update((i&1)==0?moved:players,tickets);
                h+=layout.snapshot().regions().size();
            }
            sink=h;
            if(round>=0)rebuild[round]=(mx.getCurrentThreadCpuTime()-c)/1e6;
        }
        for(var v:List.of(pointCpu,boxCpu,pointAlloc,boxAlloc,rebuild))Arrays.sort(v);
        System.out.printf(Locale.ROOT,"point_ms %.3f point_B %.3f box_ms %.3f box_B %.3f rebuild200_ms %.3f checksum %016x/%016x%n",
                pointCpu[3],pointAlloc[3],boxCpu[3],boxAlloc[3],rebuild[3],pointHash,boxHash);
    }
}
