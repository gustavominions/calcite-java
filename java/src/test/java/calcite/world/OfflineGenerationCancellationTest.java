package calcite.world;

import calcite.world.SavedMapRenderer.Area;
import calcite.world.SavedMapRenderer.View;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/** CAL-2493 canceled actual private generator/checker, including process shutdown. */
public final class OfflineGenerationCancellationTest {
    private static void check(boolean yes,String message){if(!yes)throw new AssertionError(message);}
    private static Set<Path> scratch(String prefix)throws IOException{
        try(var files=Files.list(Path.of(System.getProperty("java.io.tmpdir")))){
            return Set.copyOf(files.filter(p->p.getFileName().toString().startsWith(prefix)).toList());
        }
    }
    private static void interrupted(IOException failure){
        check(failure.getMessage()!=null&&failure.getMessage().contains("cancel"),failure.toString());
        check(Thread.interrupted(),"owner interruption was lost");
    }
    private static void inProcess(StockGeneratorRenderer.Inputs inputs)throws Exception{
        var before=scratch("calcite-render-generator-");
        var writes=new AtomicInteger();
        try{
            StockGeneratorRenderer.render(inputs,0,"minecraft:the_end",View.BLOCKS,
                    new Area(480,480,511,511),null,null,1,null,true,pos->{
                        writes.incrementAndGet();
                        Thread.currentThread().interrupt();
                    });
            throw new AssertionError("canceled renderer returned an incomplete picture");
        }catch(IOException canceled){interrupted(canceled);}
        check(writes.get()==1&&scratch("calcite-render-generator-").equals(before),"renderer leaked or published another private body");

        var checkBefore=scratch("calcite-check-generator-");
        var privateRun=new AtomicReference<Path>();
        try{
            StockGeneratorChecker.check(inputs,0,"minecraft:the_end",new Area(480,480,511,511),
                    List.of(1,2),ignored->{},(run,folder,entities)->{
                        privateRun.set(folder.getParent());
                        check(run.chunks()==4,"first physical check run unfinished");
                        check(Files.isDirectory(folder),"check witness did not see physical run");
                        Thread.currentThread().interrupt();
                    });
            throw new AssertionError("canceled checker returned an equality claim");
        }catch(IOException canceled){interrupted(canceled);}
        check(privateRun.get()!=null&&!Files.exists(privateRun.get())&&scratch("calcite-check-generator-").equals(checkBefore),
                "canceled checker leaked first run");
        System.out.println("actual renderer canceled after first private Anvil write, checker canceled after full first run; no scratch/result");
    }
    private static void link(Path from,Path to)throws IOException{
        try{Files.createSymbolicLink(to,from.toAbsolutePath());}
        catch(UnsupportedOperationException|IOException noLink){Files.copy(from,to);}
    }
    private static boolean regionWritten(Path scratch)throws IOException{
        try(var files=Files.walk(scratch)){return files.anyMatch(p->p.getFileName().toString().endsWith(".mca"));}
    }
    private static String absoluteClasspath(){
        var cp=System.getProperty("java.class.path").split(Pattern.quote(System.getProperty("path.separator")));
        return String.join(System.getProperty("path.separator"),Arrays.stream(cp).map(p->Path.of(p).toAbsolutePath().toString()).toList());
    }
    private static void process(StockGeneratorRenderer.Inputs inputs,boolean renderer)throws Exception{
        var root=Files.createTempDirectory("offline-cancel-process-");
        Process child=null;
        try{
            var assets=Files.createDirectory(root.resolve("assets"));
            link(inputs.surfaces(),assets.resolve("surface.json.gz"));
            link(inputs.carvers(),assets.resolve("carvers.json.gz"));
            link(inputs.features(),assets.resolve("features.gz"));
            link(inputs.structures(),assets.resolve("structures.json.gz"));
            link(inputs.vanillaBundle(),assets.resolve("server-26.4.1.jar"));
            var tmp=Files.createDirectory(root.resolve("scratch"));
            var out=root.resolve("existing.png");var previous=new byte[]{7,8,9,5,2};
            Files.write(out,previous);
            var log=root.resolve("child.log");
            var java=Path.of(System.getProperty("java.home"),"bin","java").toString();
            var argv=new ArrayList<>(List.of(java,"-ea","-Xmx384m","-XX:ActiveProcessorCount=2",
                    "-Djava.io.tmpdir="+tmp,"-cp",absoluteClasspath(),"calcite.ServerMain",
                    renderer?"--render-generator":"--check-generator","vanilla","--assets",assets.toString(),
                    "--dimension","minecraft:the_end","--seed","0","--area","480,480,607,607"));
            if(renderer)argv.addAll(List.of("--out",out.toString()));
            else argv.addAll(List.of("--workers","2"));
            child=new ProcessBuilder(argv).redirectErrorStream(true).redirectOutput(log.toFile()).start();
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(90);
            while(child.isAlive()&&!regionWritten(tmp)&&System.nanoTime()<deadline)Thread.sleep(20);
            check(child.isAlive()&&regionWritten(tmp),"no real partial private region before termination: "+Files.readString(log));
            // A real Ctrl+C (SIGINT) for the renderer and ordinary SIGTERM
            // for the checker; signal only the child process we own.
            if(renderer){
                var signal=new ProcessBuilder("kill","-INT",Long.toString(child.pid())).start();
                check(signal.waitFor(10,TimeUnit.SECONDS)&&signal.exitValue()==0,"could not interrupt owned renderer");
            }else child.destroy();
            check(child.waitFor(90,TimeUnit.SECONDS),"offline child did not finish cancellation cleanup");
            check(child.exitValue()!=0,"canceled child reported success");
            try(var remaining=Files.list(tmp)){check(remaining.findAny().isEmpty(),"process leaked private scratch tree: "+Files.readString(log));}
            try(var remaining=Files.list(root)){check(remaining.noneMatch(p->p.getFileName().toString().startsWith(".calcite-render-")),
                    "process leaked PNG staging file");}
            check(Arrays.equals(Files.readAllBytes(out),previous),"cancellation changed user output");
            String stdout=Files.readString(log);
            check(!stdout.contains(" are the same with ")&&!stdout.contains("The same with --workers ")&&!stdout.contains(" pixels)"),"canceled child reported completed output: "+stdout);
            System.out.println("Linux "+(renderer?"render SIGINT":"check SIGTERM")+" child terminated after first region, scratch gone, prior user output preserved");
        }finally{
            if(child!=null&&child.isAlive()){child.destroyForcibly();child.waitFor();}
            OfflineGenerationScope.delete(root);
        }
    }
    public static void main(String... args)throws Exception{
        String[] keys={"CALCITE_TEST_SURFACE_ASSETS","CALCITE_TEST_CARVER_ASSETS","CALCITE_TEST_FEATURE_FACTS",
                "CALCITE_TEST_STRUCTURE_ASSETS","CALCITE_TEST_VANILLA_BUNDLE"};
        for(var key:keys)if(System.getenv(key)==null){System.out.println("needs pinned stock assets");System.exit(77);}
        var inputs=new StockGeneratorRenderer.Inputs(
                Path.of(System.getenv(keys[0])),Path.of(System.getenv(keys[1])),Path.of(System.getenv(keys[2])),
                Path.of(System.getenv(keys[3])),Path.of(System.getenv(keys[4])));
        inProcess(inputs);
        // Process.destroy on Windows is not a catchable POSIX shutdown signal.
        if(System.getProperty("os.name").equals("Linux")){
            process(inputs,true);
            process(inputs,false);
        }
        System.out.println("ok");
    }
}
