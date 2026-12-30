package calcite.world;

import calcite.ServerMain;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;

public final class LocalPackageInspectionBatchTest {
    static void check(boolean yes,String message){if(!yes)throw new AssertionError(message);}
    static void eq(Object a,Object b){check(Objects.equals(a,b),a+" != "+b);}
    static String valid(String id){return "id = \""+id+"\"\nversion = \"1.0.0\"\napi_version = \"1.0\"\n[directory]\nsummary = \"Local fixture\"\ncategory = \"utility\"\n[[directory.compatibility]]\nmc_version = \"26.4.1\"\nprotocol = 779\ncalcite_version = \"1.0.0\"\n";}
    static Path make(Path dir,String id,long raw,String manifest)throws Exception{
        Path root=Files.createDirectory(dir.resolve(id));
        Files.writeString(root.resolve("plugin.toml"),manifest);
        Path nativeDir=Files.createDirectories(root.resolve("native"));
        // Inert header data, for the local format reader only. Never loaded.
        Files.write(nativeDir.resolve("linux-x64.so"),LocalNativeBuildInspectionTest.inertHeader("linux-x64"));
        if(raw>0){Path file=Files.createDirectories(root.resolve("data/fixture")).resolve("payload");
            try(var channel=FileChannel.open(file,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)){
                channel.position(raw-1);channel.write(ByteBuffer.wrap(new byte[]{0}));
            }
        }
        return LocalPluginBundleBuilder.build(root,dir.resolve(id+".calcite")).bundle();
    }
    @FunctionalInterface interface Check{void run()throws Exception;}
    static void refuse(Check run,String why)throws Exception{
        try{run.run();throw new AssertionError("unexpected acceptance "+why);}
        catch(IOException invalid){check(invalid.getMessage().contains(why),invalid.toString());}
    }
    static void zero(LocalPackageInspectionGate gate){eq(gate.snapshot(),new LocalPackageInspectionGate.Snapshot(0,0,0));}
    static void reference(String[] args)throws Exception{
        var gate=new LocalPackageInspectionGate();var rows=new ArrayList<String>();long max=LocalPackageInspectionGate.RAW_PER_JOB;
        rows.add(Integer.toString(gate.snapshot().running()));
        var first=gate.start();rows.add(Integer.toString(gate.snapshot().running()));
        var second=gate.start();rows.add(Integer.toString(gate.snapshot().running()));
        refuse(gate::start,"capacity busy");rows.add(Integer.toString(gate.snapshot().running()));
        first.admitDeclared(max);second.admitDeclared(max);
        eq(gate.snapshot(),new LocalPackageInspectionGate.Snapshot(2,2,2*max));
        refuse(()->first.admitDeclared(0),"already used");
        first.close();first.close();rows.add(Integer.toString(gate.snapshot().running()));
        try(var reuse=gate.start()){
            rows.add(Integer.toString(gate.snapshot().running()));
            refuse(()->reuse.admitDeclared(max+1),"exceeds inspection room");reuse.admitDeclared(1);
            eq(gate.snapshot().raw(),max+1);
            second.close();
        }
        rows.add(Integer.toString(gate.snapshot().running()));zero(gate);
        if(args.length>0)eq(rows,Files.readAllLines(Path.of(args[0])));
        eq(rows,List.of("0","1","2","2","1","2","0"));
    }
    public static void main(String[] args)throws Exception{
        reference(args);
        Path temp=Files.createTempDirectory("local-package-batch");
        var gate=LocalDirectoryBundlePreflight.LOCAL_GATE;
        try{
            Path first=make(temp,"first",64L<<20,valid("first"));
            Path second=make(temp,"second",64L<<20,valid("second"));
            Path third=make(temp,"third",16L<<20,valid("third"));
            Path fourth=make(temp,"fourth",1L<<20,valid("fourth"));
            Path invalid=make(temp,"invalid",0,"id = \"invalid\"\nversion = \"not-version\"\napi_version = \"1.0\"\n");
            Path badLayout=Files.write(temp.resolve("invalid-layout.calcite"),new byte[22]);
            try(var firstSlot=gate.start();var secondSlot=gate.start()){
                firstSlot.admitDeclared(11);secondSlot.admitDeclared(7);
                refuse(()->LocalDirectoryBundlePreflight.inspect(first),"capacity busy");
                eq(gate.snapshot(),new LocalPackageInspectionGate.Snapshot(2,2,18));
                secondSlot.close();
                var one=LocalDirectoryBundlePreflight.inspect(first);
                check(one.raw()>=64L<<20&&one.problems().isEmpty(),"actual physical inspection with one admitted slot");
                eq(gate.snapshot(),new LocalPackageInspectionGate.Snapshot(1,1,11));
            }
            zero(gate);
            refuse(()->LocalDirectoryBundlePreflight.inspect(badLayout),"canonical ZIP end");zero(gate);
            refuse(()->LocalDirectoryBundlePreflight.inspectMetadata(invalid),"invalid plugin version");zero(gate);
            // A queue of six actual local files is processed through two physical
            // owners; the retained results preserve selection order.
            var ordered=List.of(first,badLayout,second,invalid,third,fourth);
            AtomicBoolean sampling=new AtomicBoolean(true);AtomicInteger peak=new AtomicInteger();AtomicLong rawPeak=new AtomicLong();
            var observer=Thread.ofPlatform().start(()->{
                while(sampling.get()){
                    var s=gate.snapshot();peak.accumulateAndGet(s.running(),Math::max);rawPeak.accumulateAndGet(s.raw(),Math::max);
                    LockSupport.parkNanos(100_000);
                }
            });
            List<LocalDirectoryBundlePreflight.BatchEntry> batch;
            try{batch=LocalDirectoryBundlePreflight.inspectBatch(ordered,LocalDirectoryBundlePreflight.BatchMode.ALL);}
            finally{sampling.set(false);observer.join();}
            zero(gate);eq(batch.stream().map(LocalDirectoryBundlePreflight.BatchEntry::path).toList(),ordered);
            eq(batch.stream().filter(LocalDirectoryBundlePreflight.BatchEntry::clean).count(),4L);
            eq(batch.stream().filter(r->r.refusal().isPresent()).count(),2L);
            check(peak.get()==2,"two actual simultaneous file inspections were not observed");
            check(rawPeak.get()>64L<<20&&rawPeak.get()<=LocalPackageInspectionGate.RAW_TOTAL,"physical declared body peak "+rawPeak.get());
            for(var item:batch)if(item.clean()){
                eq(item.archive().orElseThrow().sha256(),calcite.plugin.LegacyBundle.sha256(item.path()));
                var m=item.metadata().orElseThrow();var builds=item.builds().orElseThrow();
                // Both views retain exactly the same already-checked archive receipt.
                check(m.archive()==builds.archive()&&m.archive()==item.archive().orElseThrow(),"combined checks reopened another archive");
                eq(m.manifest().directoryReleaseVersion(),Optional.of("1.0.0"));
                eq(builds.nativeBuilds().size(),1);eq(builds.nativeBuilds().getFirst().problems(),List.of());
            }
            var structural=LocalDirectoryBundlePreflight.inspectBatch(List.of(invalid),LocalDirectoryBundlePreflight.BatchMode.STRUCTURAL);
            check(structural.getFirst().clean()&&structural.getFirst().metadata().isEmpty(),"typed refusal altered structural-only mode");
            refuse(()->LocalDirectoryBundlePreflight.inspectBatch(List.of(first,first),LocalDirectoryBundlePreflight.BatchMode.ALL),"duplicate selected");
            refuse(()->LocalDirectoryBundlePreflight.inspectBatch(Collections.nCopies(65,first),LocalDirectoryBundlePreflight.BatchMode.ALL),"1 to 64");
            Thread.currentThread().interrupt();
            try{LocalDirectoryBundlePreflight.inspectBatch(List.of(first,second),LocalDirectoryBundlePreflight.BatchMode.ALL);
                throw new AssertionError("interrupted batch completed");}
            catch(InterruptedException expected){}
            finally{Thread.interrupted();}
            zero(gate);
            eq(ServerMain.run(new String[]{"--inspect-plugin-batch","all",third.toString(),fourth.toString()}),0);
            eq(ServerMain.run(new String[]{"--inspect-plugin-batch","all",badLayout.toString(),fourth.toString()}),1);zero(gate);
            System.out.println("green: native 7-row worker count; six actual local files/ordered reports, 4 clean/2 refused, peak "+peak.get()+
                    " simultaneous inspections / "+rawPeak.get()+" declared raw bytes, typed+build single receipt, no stale lease on layout/metadata/interrupt, actual CLI");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
