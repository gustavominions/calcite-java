package calcite;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.TimeUnit;

import static calcite.LocalHolderLifecycle.Completion.*;
import static calcite.LocalHolderLifecycle.Phase.*;

/** Actual disposable child processes back each generation/exit transition.
 * No listener or pretend persistent gate is created by this test. */
public final class LocalHolderLifecycleTest {
    public static void main(String[] args)throws Exception{
        if(args.length>0&&args[0].equals("--fixture-child")){
            if(args[1].equals("wait"))System.in.read();
            else System.exit(Integer.parseInt(args[1]));
            return;
        }
        staysHeldUntilExit();
        stopDuringLaunch();
        stopBetweenChildren();
        completion(NONE,0,false,0,false);
        completion(RESTART,0,true,0,false);
        completion(RESTART,7,false,7,false);
        completion(INVALID,0,false,1,false);
        completion(SLEEP_UNAVAILABLE,0,false,1,false);
        completion(RESTART,0,false,0,true);
        failedLaunch();
        System.out.println("holder lifecycle: real process identity, no overlapping generations, stale/premature exit refusal, stop precedence and no unavailable sleep");
    }

    private static void staysHeldUntilExit()throws Exception{
        var life=new LocalHolderLifecycle();
        var first=life.beginStart().orElseThrow();
        eq(life.phase(),STARTING);
        rejects(life::beginStart);
        rejects(()->life.startFailed(new LocalHolderLifecycle.Start(first.generation())));
        var child=launch("wait");
        try{
            rejects(()->life.started(new LocalHolderLifecycle.Start(first.generation()),child));
            var running=life.started(first,child);
            eq(life.phase(),RUNNING);
            rejects(()->life.exited(running,RESTART,false));
            rejects(life::beginStart);
            child.getOutputStream().close();
            await(child);
            eq(life.exited(running,RESTART,false),new LocalHolderLifecycle.Decision(0,true));
            eq(life.phase(),READY);
            rejects(()->life.exited(running,RESTART,false));
            var second=life.beginStart().orElseThrow();
            eq(second.generation(),first.generation()+1);
            var next=launch("wait");
            try{
                var current=life.started(second,next);
                rejects(()->life.exited(running,RESTART,false));
                life.requestStop();
                eq(life.phase(),DRAINING);
                eq(life.beginStart(),Optional.empty());
                next.getOutputStream().close();
                await(next);
                eq(life.exited(current,RESTART,false),new LocalHolderLifecycle.Decision(0,false));
                eq(life.phase(),EXITED);
                eq(life.beginStart(),Optional.empty());
            }finally{finish(next);}
        }finally{finish(child);}
    }

    private static void stopDuringLaunch()throws Exception{
        var life=new LocalHolderLifecycle();
        var permit=life.beginStart().orElseThrow();
        life.requestStop();
        eq(life.phase(),DRAINING);
        var child=launch("0");
        try{
            var running=life.started(permit,child);
            eq(life.phase(),DRAINING);
            await(child);
            eq(life.exited(running,RESTART,false),new LocalHolderLifecycle.Decision(0,false));
            eq(life.phase(),EXITED);
        }finally{finish(child);}
    }

    private static void stopBetweenChildren()throws Exception{
        var beforeFirst=new LocalHolderLifecycle();
        beforeFirst.requestStop();
        eq(beforeFirst.phase(),EXITED);
        eq(beforeFirst.beginStart(),Optional.empty());
        // Even after a real clean exit authorized a restart, stop before the
        // next generation's permit wins and no process may be started.
        var life=new LocalHolderLifecycle();
        var permit=life.beginStart().orElseThrow();
        var child=launch("0");
        try{
            var active=life.started(permit,child);
            await(child);
            eq(life.exited(active,RESTART,false),new LocalHolderLifecycle.Decision(0,true));
            eq(life.phase(),READY);
            life.requestStop();
            eq(life.phase(),EXITED);
            eq(life.beginStart(),Optional.empty());
        }finally{finish(child);}
    }

    private static void completion(LocalHolderLifecycle.Completion completion,int childStatus,
            boolean again,int wanted,boolean marker)throws Exception{
        var life=new LocalHolderLifecycle();
        var permit=life.beginStart().orElseThrow();
        var process=launch(Integer.toString(childStatus));
        try{
            var active=life.started(permit,process);
            await(process);
            eq(life.exited(active,completion,marker),new LocalHolderLifecycle.Decision(wanted,again));
            eq(life.phase(),again?READY:EXITED);
            if(!again)rejects(life::beginStart);
        }finally{finish(process);}
    }

    private static void failedLaunch(){
        var life=new LocalHolderLifecycle();
        life.startFailed(life.beginStart().orElseThrow());
        eq(life.phase(),EXITED);
        rejects(life::beginStart);
    }

    private static Process launch(String argument)throws IOException{
        boolean windows=System.getProperty("os.name","").toLowerCase(Locale.ROOT).startsWith("windows");
        var argv=new ArrayList<String>();
        argv.add(Path.of(System.getProperty("java.home"),"bin",windows?"java.exe":"java").toString());
        argv.addAll(ManagementFactory.getRuntimeMXBean().getInputArguments());
        Collections.addAll(argv,"-cp",System.getProperty("java.class.path"),LocalHolderLifecycleTest.class.getName(),"--fixture-child",argument);
        return new ProcessBuilder(argv).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.INHERIT).start();
    }
    private static void await(Process child)throws InterruptedException{
        if(!child.waitFor(10,TimeUnit.SECONDS))throw new AssertionError("fixture child stalled");
    }
    private static void finish(Process child)throws Exception{
        child.getOutputStream().close();
        if(child.isAlive()){
            if(!child.waitFor(10,TimeUnit.SECONDS)){
                child.destroy();await(child); // disposable fixture only
            }
        }
    }
    private static void rejects(Runnable run){
        try{run.run();throw new AssertionError("invalid lifecycle transition accepted");}
        catch(IllegalStateException expected){}
    }
    private static void eq(Object actual,Object expected){
        if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);
    }
}
