package calcite;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * One process generation at a time. A completion is meaningful only
 * for the exact exited process that owned that generation. In
 * particular, a clean restart is not authorization to start while its
 * predecessor can still hold its world or listener.
 *
 * The native persistent socket gate is not present. LOCAL_SLEEP parks
 * only an exited local child, and accepts an explicit local wake. Native
 * connection-triggered wake is unavailable.
 */
final class LocalHolderLifecycle {
    enum Phase { READY, STARTING, RUNNING, DRAINING, PARKED, EXITED }
    enum Completion { NONE, RESTART, INVALID, SLEEP_UNAVAILABLE, LOCAL_SLEEP, FUNCTION_RECOVERY }
    record Start(long generation) {}
    record Child(Start start,Process process) {
        Child {Objects.requireNonNull(start);Objects.requireNonNull(process);}
    }
    record Decision(int status,boolean startAgain) {}

    private final AtomicBoolean stopping=new AtomicBoolean();
    private Phase phase=Phase.READY;
    private long generation;
    private Start starting;
    private Child active;

    synchronized Phase phase(){return phase;}
    boolean stopping(){return stopping.get();}

    synchronized Optional<Start> beginStart(){
        if(stopping.get()){
            if(phase==Phase.READY)phase=Phase.EXITED;
            return Optional.empty();
        }
        if(phase!=Phase.READY||active!=null||starting!=null)
            throw new IllegalStateException("local holder already has a process generation");
        starting=new Start(++generation);
        phase=Phase.STARTING;
        return Optional.of(starting);
    }

    synchronized Child started(Start permit,Process process){
        if(starting!=permit||(phase!=Phase.STARTING&&phase!=Phase.DRAINING)||active!=null)
            throw new IllegalStateException("stale local holder start");
        active=new Child(permit,process);
        starting=null;
        phase=stopping.get()?Phase.DRAINING:Phase.RUNNING;
        return active;
    }

    synchronized void startFailed(Start permit){
        if(starting!=permit||(phase!=Phase.STARTING&&phase!=Phase.DRAINING)||active!=null)
            throw new IllegalStateException("stale local holder launch failure");
        starting=null;phase=Phase.EXITED;
    }

    /** Publish stop before the launch lock so a stop between children wins. */
    void requestStop(){
        stopping.set(true);
        synchronized(this){
            if(phase==Phase.STARTING||phase==Phase.RUNNING)phase=Phase.DRAINING;
            else if(phase==Phase.READY||phase==Phase.PARKED)phase=Phase.EXITED;
        }
    }

    synchronized boolean wakeLocal(){
        if(stopping.get()||phase!=Phase.PARKED)return false;
        phase=Phase.READY;return true;
    }

    synchronized Decision exited(Child child,Completion completion,boolean stopMarker){
        Objects.requireNonNull(completion);
        if(active!=child||(phase!=Phase.RUNNING&&phase!=Phase.DRAINING))
            throw new IllegalStateException("stale local holder child exit");
        if(child.process().isAlive())throw new IllegalStateException("prior local child is still alive");
        int status=child.process().exitValue();
        active=null;
        if(stopping.get()||stopMarker||status!=0){
            phase=Phase.EXITED;
            return new Decision(status,false);
        }
        // Unsupported sleep must never look like successful parking or
        // grant a fresh launch. Invalid completion is fail-closed too.
        if(completion==Completion.SLEEP_UNAVAILABLE||completion==Completion.INVALID){
            phase=Phase.EXITED;
            return new Decision(1,false);
        }
        if(completion==Completion.LOCAL_SLEEP){
            phase=Phase.PARKED;
            return new Decision(0,false);
        }
        if(completion==Completion.RESTART||completion==Completion.FUNCTION_RECOVERY){
            phase=Phase.READY;
            return new Decision(0,true);
        }
        phase=Phase.EXITED;
        return new Decision(0,false);
    }
}
