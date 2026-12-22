package calcite.plugin;

import java.util.ArrayDeque;
import java.util.List;
import java.util.function.Predicate;

/** Successful region callbacks hand owned bytes to the next network tick. */
final class CalciteV1ConnectionPosts {
    record Write(CalciteV1AdmissionView.ConnectionState target, byte[] bytes) {}
    private record Batch(String plugin, List<Write> writes) {}
    private final ArrayDeque<Batch> pending = new ArrayDeque<>();

    void add(String plugin,List<Write> writes) {
        pending.addLast(new Batch(plugin,writes));
    }

    void drain(Predicate<String> enabled) {
        Batch batch;
        while ((batch=pending.pollFirst())!=null) {
            if(!enabled.test(batch.plugin()))continue;
            for(var write:batch.writes())
                write.target().commit(batch.plugin(),write.bytes());
        }
    }
    void clear(){pending.clear();}
}
