package calcite.runtime;

import calcite.wire.PlayTickDebugPackets;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

/** Previous-turn recipients owned by one live cohort. Authorization is checked again on delivery. */
final class TickDebugSamples<T> {
    private long start;
    private boolean began;
    private List<T> subscribers=List.of();

    void begin(long now,long previousWork,Predicate<T> eligible,BiConsumer<T,List<byte[]>> send) {
        long span=now-start;
        start=now;
        boolean prior=began;
        began=true;
        if(!prior||span<0||subscribers.isEmpty())return;
        List<byte[]> packet=null;
        for(var subscriber:subscribers)if(eligible.test(subscriber)){
            if(packet==null)packet=List.of(PlayTickDebugPackets.writeSample(span,Math.min(span,previousWork)));
            send.accept(subscriber,packet);
        }
    }

    void finish(List<T> willing) {subscribers=List.copyOf(willing);}
}
