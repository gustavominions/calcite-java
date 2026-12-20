package calcite;

import calcite.plugin.PluginEvent;

import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/** The trusted online host becomes started only when its ticketed world is ready. */
final class OnlinePluginLifecycle {
    private enum Stage { WAITING, STARTED, STOPPED }
    private final Consumer<PluginEvent> dispatch;
    private Stage stage=Stage.WAITING;
    private Thread owner;

    OnlinePluginLifecycle(Consumer<PluginEvent> dispatch){this.dispatch=Objects.requireNonNull(dispatch);}

    synchronized void ready(){
        if(owner!=null)checkOwner();
        if(stage!=Stage.WAITING)return;
        owner=Thread.currentThread();
        stage=Stage.STARTED;
        fire("server_started");
    }

    synchronized void stopping(){
        if(owner!=null)checkOwner();
        if(stage==Stage.STOPPED)return;
        boolean wasStarted=stage==Stage.STARTED;
        stage=Stage.STOPPED;
        if(wasStarted)fire("server_stopping");
    }

    private void checkOwner(){
        if(owner!=Thread.currentThread())throw new IllegalStateException("online plugin lifecycle owner changed");
    }

    private void fire(String event){
        dispatch.accept(new PluginEvent(event,PluginEvent.Scope.GLOBAL,false,Map.of(),Set.of()));
    }
}
