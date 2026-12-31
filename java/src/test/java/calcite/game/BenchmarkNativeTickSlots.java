package calcite.game;

import calcite.game.BlockPos.ChunkPos;
import calcite.game.ScheduledBlockTicks.*;
import java.io.*;
import java.lang.management.ManagementFactory;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.LongConsumer;
import java.util.zip.GZIPInputStream;

/** Same signed/native collision inputs and already prepared local tables
 * for both the exact slot source and actual collectReady A/B. */
public final class BenchmarkNativeTickSlots {
    static List<List<ChunkPos>> profiles()throws IOException{
        var out=new ArrayList<List<ChunkPos>>();
        try(var raw=Objects.requireNonNull(NativeTickSlotTest.class.getResourceAsStream("native-tick-slot.bin.gz"));
            var in=new DataInputStream(new GZIPInputStream(raw))){
            NativeTickSlotTest.eq(NativeTickSlotTest.word(in),4);
            for(int scene=0;scene<4;scene++){
                NativeTickSlotTest.eq(NativeTickSlotTest.word(in),scene);
                var keys=NativeTickSlotTest.keys(in);out.add(keys);
                for(int step=0;step<7;step++){
                    NativeTickSlotTest.eq(NativeTickSlotTest.word(in),step);
                    int n=NativeTickSlotTest.word(in);in.skipNBytes(n*44L);
                    skip(in,keys.size());if(step==2)skip(in,keys.size());
                }
            }
            NativeTickSlotTest.eq(in.read(),-1);
        }
        return out;
    }
    static void skip(DataInputStream in,int keys)throws IOException{
        in.skipNBytes(NativeTickSlotTest.word(in)*16L);
        for(int i=0;i<keys;i++)in.skipNBytes(NativeTickSlotTest.word(in)*24L);
    }
    static final class Collector implements LongConsumer{
        final long[] values;int size;
        Collector(int n){values=new long[n];}
        public void accept(long key){values[size++]=key;}
    }
    static final class TableSample{
        final ChunkTickTable table=new ChunkTickTable();
        final List<Long> chosen=new ArrayList<>();
        final Collector collector;
        TableSample(List<ChunkPos> keys,int seed){
            for(int i=0;i<keys.size();i++){
                long k=keys.get(i).pack();table.put(k,k*31);
                if((i+seed)%3!=0)chosen.add(k);
            }
            collector=new Collector(chosen.size());
        }
        void prepare(){for(long k:chosen)table.put(k,k*31);collector.size=0;}
        void run(){table.takeKeys(chosen,collector);NativeTickSlotTest.eq(collector.size,chosen.size());}
    }
    static final class LevelSample{
        final ScheduledBlockTicks level=new ScheduledBlockTicks();
        final List<ChunkPos> keys;long time;
        List<Owned> run=List.of();
        LevelSample(List<ChunkPos> keys){this.keys=keys;for(var k:keys)level.register(k);}
        void prepare(){
            time++;
            for(int i=0;i<keys.size();i++){
                var p=keys.get(i);
                NativeTickSlotTest.check(level.schedule(new Tick(1,new BlockPos(p.x()*16,64,p.z()*16),time,0,i%7)),"scheduled bench");
            }
        }
        void run(){
            run=level.collectReady(time,65536,k->true,true);NativeTickSlotTest.eq(run.size(),keys.size());
        }
    }
    static void prepare(List<TableSample> tables,List<LevelSample> levels,int phase){
        if(phase==0)tables.forEach(TableSample::prepare);else levels.forEach(LevelSample::prepare);
    }
    static void run(List<TableSample> tables,List<LevelSample> levels,int phase){
        if(phase==0)tables.forEach(TableSample::run);else levels.forEach(LevelSample::run);
    }
    public static void main(String[] args)throws Exception{
        var profiles=profiles();var tables=new ArrayList<TableSample>();var levels=new ArrayList<LevelSample>();
        for(var keys:profiles){
            for(int i=0;i<48;i++)tables.add(new TableSample(keys,i));
            for(int i=0;i<12;i++)levels.add(new LevelSample(keys));
        }
        var cpu=ManagementFactory.getThreadMXBean();var alloc=(com.sun.management.ThreadMXBean)cpu;long tid=Thread.currentThread().threadId();
        for(int phase=0;phase<2;phase++){
            for(int warm=0;warm<30;warm++){prepare(tables,levels,phase);run(tables,levels,phase);}
            var walls=new ArrayList<Long>();var cpus=new ArrayList<Long>();var allocations=new ArrayList<Long>();
            for(int batch=0;batch<8;batch++){
                // Reinsert known keys / schedule the next due turn outside
                // the sample. The same owner and its scratch are reused.
                prepare(tables,levels,phase);
                long c=cpu.getCurrentThreadCpuTime(),a=alloc.getThreadAllocatedBytes(tid),t=System.nanoTime();
                run(tables,levels,phase);
                walls.add(System.nanoTime()-t);cpus.add(cpu.getCurrentThreadCpuTime()-c);allocations.add(alloc.getThreadAllocatedBytes(tid)-a);
            }
            System.out.println("phase="+phase+" wall="+walls+" cpu="+cpus+" alloc="+allocations);
        }
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
        for(var s:tables){
            out.writeInt(s.collector.size);
            for(int j=0;j<s.collector.size;j++)out.writeLong(s.collector.values[j]);
            for(var e:s.table.entrySet()){out.writeLong(e.getKey());out.writeLong(e.getValue());}
        }
        for(var s:levels){
            for(var o:s.run){out.writeLong(o.chunk().pack());out.writeLong(o.tick().position().pack());out.writeLong(o.tick().order());}
            NativeTickSlotTest.eq(s.level.nextTicks(),List.of());
        }
        String digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));
        NativeTickSlotTest.eq(digest,"aafaa51c4e967dfd281a549c92131f7df62db9241b09dbd0893bbde40a404e0c");
        System.out.println("state="+digest);
    }
}
