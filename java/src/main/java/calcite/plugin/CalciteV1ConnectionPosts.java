package calcite.plugin;

import calcite.wire.ConfigurationPackets.CustomPayload;
import java.util.ArrayDeque;
import java.util.List;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** Effects leave a successful callback in order and are delivered by the network owner. */
public final class CalciteV1ConnectionPosts {
    @FunctionalInterface public interface Sink {
        void send(long connection,int states,CustomPayload payload);
    }
    sealed interface Post permits Write,Payload {}
    record Write(CalciteV1AdmissionView.ConnectionState target,byte[] bytes) implements Post {}
    record Payload(long handle,CustomPayload data) implements Post {}
    private record Batch(String plugin,List<Post> posts) {}
    private final ArrayDeque<Batch> pending=new ArrayDeque<>();
    private final Supplier<CalciteV1ConfigurationChannels> channels;
    private final Sink sink;

    CalciteV1ConnectionPosts(){this(null,null);}
    public CalciteV1ConnectionPosts(Supplier<CalciteV1ConfigurationChannels> channels,Sink sink){
        this.channels=channels;this.sink=sink;
    }
    CalciteV1ConfigurationChannels channels(){return sink==null||channels==null?null:channels.get();}
    void add(String plugin,List<Post> posts){pending.addLast(new Batch(plugin,posts));}
    public void drain(Predicate<String> enabled){
        Batch batch;
        while((batch=pending.pollFirst())!=null){
            if(!enabled.test(batch.plugin()))continue;
            for(var post:batch.posts()){
                switch(post){
                    case Write w->w.target().commit(batch.plugin(),w.bytes());
                    case Payload p->{
                        var route=channels.get().find(p.data().channel());
                        if(route!=null&&route.plugin().equals(batch.plugin()))sink.send(p.handle(),route.states(),p.data());
                    }
                }
            }
        }
    }
    void forget(String plugin){pending.removeIf(batch->batch.plugin().equals(plugin));}
    public void clear(){pending.clear();}
}
