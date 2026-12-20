package calcite;

import calcite.plugin.PluginEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;

public final class OnlinePluginLifecycleTest {
    public static void main(String[] args)throws Exception{
        var events=new ArrayList<PluginEvent>();
        var failed=new OnlinePluginLifecycle(events::add);
        failed.stopping();
        failed.ready();
        check(events.isEmpty(),"failed world startup does not produce lifecycle events");

        var callbackThreads=new ArrayList<Thread>();
        var ready=new OnlinePluginLifecycle(event->{
            events.add(event);
            callbackThreads.add(Thread.currentThread());
        });
        try(var actor=Executors.newSingleThreadExecutor()){
            check(events.isEmpty(),"no lifecycle event simply from binding");
            actor.submit(()->{ready.ready();ready.ready();}).get();
            try{
                ready.stopping();
                throw new AssertionError("non-owner emitted shutdown");
            }catch(IllegalStateException expected){
                check(expected.getMessage().contains("owner"),"wrong lane rejected");
            }
            actor.submit(()->{ready.stopping();ready.stopping();}).get();
        }
        check(events.stream().map(PluginEvent::name).toList().equals(List.of("server_started","server_stopping")),
                "start and stop once in owner order");
        check(callbackThreads.getFirst()==callbackThreads.getLast()&&callbackThreads.getFirst()!=Thread.currentThread(),
                "both notifications came from the same live owner");
        for(var event:events)check(event.scope()==PluginEvent.Scope.GLOBAL&&!event.cancellable()&&!event.cancelled()
                &&event.fields().isEmpty()&&event.mutableFields().isEmpty(),"native empty global event");
        System.out.println("online trusted plugin lifecycle: ready owner, one stop, failed startup quiet");
    }

    private static void check(boolean state,String message){if(!state)throw new AssertionError(message);}
}
