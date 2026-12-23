package calcite.game;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;
public final class PathIndexBench {
    private static final int[][] OFFSETS={{1,0,0},{-1,0,0},{0,0,1},{0,0,-1},{1,1,1},{-1,-1,-1},{0,1,0},{0,-1,0}};
    private record Query(MobPathSearch.Candidate start,List<BlockPos> goals,MobPathSearch.Neighbors terrain,MobPathSearch.Limits limits){}
    private static volatile long sink;
    public static void main(String[] args){
        var random=new Random(1605);
        var queries=new ArrayList<Query>();
        for(int i=0;i<250;i++){
            var start=new BlockPos(random.nextInt(100)-50,64,random.nextInt(100)-50);
            var goal=start.offset(random.nextInt(64)-32,random.nextInt(6)-3,random.nextInt(64)-32);
            int salt=random.nextInt();
            queries.add(new Query(new MobPathSearch.Candidate(start,0,0),List.of(goal),p->neighbors(p,salt),
                    new MobPathSearch.Limits(32,1,512,1,false,false)));
        }
        var mx=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        long thread=Thread.currentThread().threadId();
        double[] cpu=new double[9],alloc=new double[9];
        long checksum=0;
        for(int r=-5;r<cpu.length;r++){
            long h=0,c=mx.getCurrentThreadCpuTime(),a=mx.getThreadAllocatedBytes(thread);
            for(var q:queries){
                var path=MobPathSearch.find(q.start(),q.goals(),q.terrain(),q.limits()).orElseThrow();
                h=h*31+path.nodes().size();
                for(var node:path.nodes())h=h*31+node.pos().pack();
                h=h*31+Float.floatToRawIntBits(path.distance());
            }
            sink=h;
            if(r>=0){cpu[r]=(mx.getCurrentThreadCpuTime()-c)/1e6;alloc[r]=(mx.getThreadAllocatedBytes(thread)-a)/(double)queries.size();checksum=h;}
        }
        Arrays.sort(cpu);Arrays.sort(alloc);
        System.out.printf(Locale.ROOT,"cpu_ms %.3f alloc_B_per_path %.1f checksum %016x%n",cpu[4],alloc[4],checksum);
    }
    private static List<MobPathSearch.Candidate> neighbors(BlockPos p,int salt){
        var out=new ArrayList<MobPathSearch.Candidate>();
        int word=(p.hashCode()^salt)*0x9e3779b9;
        for(int i=0;i<OFFSETS.length;i++){
            if(((word>>>i)&3)==0)continue;
            var at=OFFSETS[i];var next=p.offset(at[0],at[1],at[2]);
            out.add(new MobPathSearch.Candidate(next,i%3,((word>>>(i+7))&3)*.2F));
        }
        return out;
    }
}
