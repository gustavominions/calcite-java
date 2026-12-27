package calcite.runtime;

import calcite.test.StandaloneSkip;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Native CAL-3106 meter rows plus actual detached generation stages and byte-exact FULL output. */
public final class GenerationCpuRoomTest {
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("stock-cpu-room-");
        try{meterRows(root);boundedWaits();}
        finally{try(var paths=Files.walk(root)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
        String configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(configured==null){StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS (actual generation stage witness)");return;}
        actualStages(Path.of(configured));
    }
    private static void meterRows(Path base)throws Exception{
        Path one=base.resolve("one");Files.createDirectories(one);group(one,"100000",5_000_000);
        var meter=new GenerationCpuRoom.Meter(()->GenerationCpuRoom.limitIn("0::/\n",one),()->50_000L);
        row(meter,0,false,5);
        group(one,"100000",5_089_000);row(meter,50,false,5);
        group(one,"100000",5_090_000);row(meter,55,true,5);row(meter,100,true,5);row(meter,150,false,5);
        group(one,"100000",5_184_000);row(meter,204,true,5);
        group(one,"100000",9_000_000);row(meter,4900,false,5);
        group(one,"100000",9_095_000);row(meter,4950,true,5);
        group(one,"max",9_400_000);row(meter,4990,true,5);row(meter,5000,false,5000);
        group(one,"200000",9_900_000);row(meter,10000,false,5);
        group(one,"200000",10_079_000);row(meter,10050,false,5);
        group(one,"200000",10_080_000);row(meter,10055,true,5);
        Files.writeString(one.resolve("cpu.stat"),"nr_periods 3\n");row(meter,10060,false,5);
        group(one,"200000",10_081_000);row(meter,10065,false,5);
        group(one,"200000",10_261_000);row(meter,10070,true,5);
        Path above=base.resolve("above");Path server=above.resolve("server");Files.createDirectories(server);
        group(server,"max",10);group(above,"100000",7_000_000);group(base,"max",0);
        var ancestor=new GenerationCpuRoom.Meter(()->GenerationCpuRoom.limitIn("0::/above/server\n",base),()->-1);
        row(ancestor,0,false,5);group(above,"100000",7_090_000);row(ancestor,60,true,5);
        Path old=base.resolve("v1/cpu");Files.createDirectories(old);
        Files.writeString(old.resolve("cpu.cfs_quota_us"),"50000\n");
        Files.writeString(old.resolve("cpu.cfs_period_us"),"100000\n");
        Files.writeString(old.resolve("cpu.stat"),"nr_periods 9\n");
        Files.writeString(old.resolve("cpuacct.usage"),"7000000000\n");
        var first=new GenerationCpuRoom.Meter(()->GenerationCpuRoom.limitIn("4:cpu,cpuacct:/docker/abc\n0::/\n",base.resolve("v1")),()->-1);
        row(first,0,false,5);Files.writeString(old.resolve("cpuacct.usage"),"7044000000\n");row(first,60,false,5);
        Files.writeString(old.resolve("cpuacct.usage"),"7045000000\n");row(first,70,true,5);
        var nothing=new GenerationCpuRoom.Meter(()->GenerationCpuRoom.limitIn("",base),()->-1);row(nothing,0,false,5000);
        check(GenerationCpuRoom.linux(false)==null,"disabled setting must allocate no probe");
        System.out.println("CAL-3106: all 22 native look rows, v1/v2 ancestor/refresh/no-limit/group-process switch");
    }
    private static void group(Path dir,String quota,long used)throws Exception{
        Files.writeString(dir.resolve("cpu.max"),quota+" 100000\n");
        Files.writeString(dir.resolve("cpu.stat"),"usage_usec "+used+"\nuser_usec 1\nnr_periods 3\n");
    }
    private static void row(GenerationCpuRoom.Meter meter,long ms,boolean full,long next){
        var got=meter.look(ms*1_000_000);
        check(got.full()==full&&got.next()==(ms+next)*1_000_000,"native meter row "+ms+" -> "+got);
    }
    private static void boundedWaits(){
        AtomicLong now=new AtomicLong(),usage=new AtomicLong();
        var sleeps=new ArrayList<Long>();
        var permit=new AtomicBoolean(true);
        var meter=new GenerationCpuRoom.Meter(()->new GenerationCpuRoom.Limit("same",1,usage::get),()->-1);
        var room=new GenerationCpuRoom(meter,now::get,n->{sleeps.add(n);now.addAndGet(n);});
        check(!room.full(),"initial idle bypass");
        room.ticking(true);check(!room.full(),"first sample");
        long start=room.stageStarted();now.addAndGet(5_000_000);room.stageFinished(start);
        usage.set(100_000_000);check(room.full(),"quota threshold");
        room.waitBeforeStage(permit);
        check(room.waitedNanos()==20_000_000&&sleeps.equals(List.of(3_000_000L,3_000_000L,3_000_000L,
                3_000_000L,3_000_000L,3_000_000L,2_000_000L)),"4x previous-stage bound "+sleeps);
        try(var rush=room.rush()){
            check(room.rushCount()==1&&!room.full(),"owner wait rush");
            room.waitBeforeStage(permit);check(sleeps.size()==7,"rush waited");
        }
        check(room.rushCount()==0&&room.full(),"rush release");
        room.ticking(false);room.waitBeforeStage(permit);check(sleeps.size()==7,"idle waited");
        room.ticking(true);permit.set(false);room.waitBeforeStage(permit);check(sleeps.size()==7,"withdrawn waited");
        permit.set(true);room.stop();room.ticking(true);
        room.waitBeforeStage(permit);check(!room.full()&&sleeps.size()==7,"stop bypass");
        var unlimited=new GenerationCpuRoom(new GenerationCpuRoom.Meter(()->GenerationCpuRoom.Limit.NONE,()->-1),
                now::get,n->{throw new AssertionError("unlimited room slept");});
        unlimited.ticking(true);
        long unlimitedStart=unlimited.stageStarted();now.addAndGet(5_000_000);unlimited.stageFinished(unlimitedStart);
        unlimited.waitBeforeStage(permit);
        check(!unlimited.full()&&unlimited.waitedNanos()==0,"active unlimited bypass");
        System.out.println("CAL-3106: seven bounded naps, rush/idle/withdraw/stop/no-limit and first-stage bypass");
    }
    private static void actualStages(Path assets)throws Exception{
        var surfaces=SurfaceAssets.open(assets.resolve("surface.json.gz"));
        Path facts=assets.resolve("features.gz");
        var layers=List.of(new FlatWorldSettings.Layer(1,"minecraft:bedrock"),new FlatWorldSettings.Layer(2,"minecraft:dirt"),
                new FlatWorldSettings.Layer(1,"minecraft:grass_block"));
        var settings=new FlatWorldSettings(layers,"minecraft:plains",null,false,false);
        var level=new NoiseTerrain.Level(-64,384);
        var ticks=SavedChunkTicks.stockOwner();
        AtomicLong now=new AtomicLong();
        var naps=new LongAdder();
        var room=new GenerationCpuRoom(new GenerationCpuRoom.Meter(()->new GenerationCpuRoom.Limit("shared",.01,now::get),()->-1),
                ()->now.addAndGet(1_000_000),n->{naps.increment();now.addAndGet(n);});
        room.ticking(true);
        try(var a=Executors.newSingleThreadExecutor();var b=Executors.newSingleThreadExecutor();
                var c=Executors.newSingleThreadExecutor()){
            var old=new LiveDecorationJobs(a);var limited=new LiveDecorationJobs(b);limited.bindCpuRoom(room);
            var secondRealm=new LiveDecorationJobs(c);secondRealm.bindCpuRoom(room);
            for(var pos:List.of(new ChunkPos(-2,3),new ChunkPos(8,-5))){
                var baseline=FreshFlatDecoration.withoutStructures(pos,42,level,settings,surfaces,facts);
                var candidate=FreshFlatDecoration.withoutStructures(pos,42,level,settings,surfaces,facts);
                var left=old.submit(()->old.advance(baseline,new AtomicBoolean(true))).get(30,TimeUnit.SECONDS);
                var owner=pos.x()<0?limited:secondRealm;
                var right=owner.submit(()->owner.advance(candidate,new AtomicBoolean(true))).get(30,TimeUnit.SECONDS);
                var x=FreshStockLighting.finish(pos,left,true,ticks,42);
                var y=FreshStockLighting.finish(pos,right,true,ticks,42);
                check(Arrays.equals(x.full().packet().encode(),y.full().packet().encode()),"actual FULL wire changed");
                byte[] raw=x.document().bytes();
                check(Arrays.equals(raw,y.document().bytes()),"actual FULL save changed");
                Path physical=Files.createTempDirectory("cpu-room-anvil-");
                try{
                    try(var region=AnvilRegionFile.open(physical,pos.regionX(),pos.regionZ(),true)){
                        region.write(pos,y.document().bytes(),AnvilCompression.DEFLATE,42);
                    }
                    try(var region=AnvilRegionFile.openReadOnly(physical,pos.regionX(),pos.regionZ())){
                        check(Arrays.equals(raw,region.read(pos).orElseThrow()),"physical reopen changed");
                    }
                }finally{try(var paths=Files.walk(physical)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
                System.out.println("actual FULL "+pos+": "+raw.length+" bytes exact, "+x.full().packet().encode().length+" wire bytes exact");
            }
            check(naps.sum()>0&&room.waitedNanos()>0,"actual owner never waited");
            room.stop();
            long before=naps.sum();
            var at=new ChunkPos(0,0);
            var withdrawn=new AtomicBoolean(false);
            check(limited.submit(()->limited.advance(FreshFlatDecoration.withoutStructures(at,42,level,settings,surfaces,facts),withdrawn))
                    .get(30,TimeUnit.SECONDS)==null&&naps.sum()==before,"withdrawn job resumed");
        }finally{room.stop();}
        System.out.println("CAL-3106 actual LiveDecorationJobs: "+naps.sum()+" bounded naps, two exact FULL packet/NBT and cold Anvil results");
    }
    private static void check(boolean yes,String detail){if(!yes)throw new AssertionError(detail);}
}
