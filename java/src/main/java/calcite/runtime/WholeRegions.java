package calcite.runtime;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/** CAL-1578: the server holds its live state on one thread while the sending layout still changes. */
public final class WholeRegions<C> implements TickLoop.Phases {
    public interface Work<C> {
        boolean packets(C live,long now) throws IOException;
        void global(C live,long now) throws IOException;
        void world(C live,long now) throws IOException;
        RegionScheduler.Placement barrier(C live) throws IOException;
        default void finish(C live,long now) throws IOException {}
    }

    public record View(RegionLayout.Snapshot layout,List<RegionLayout.Player> players,List<RegionLayout.Ticket> tickets) {
        public View {
            players=List.copyOf(players);
            tickets=List.copyOf(tickets);
        }
        public RegionLayout.Ownership ownership(){return RegionLayout.ALL;}
    }

    private final C live;
    private final Work<C> work;
    private final RegionLayout layout=new RegionLayout();
    private volatile View view=new View(layout.snapshot(),List.of(),List.of());

    public WholeRegions(C live,Work<C> work) {
        this.live=Objects.requireNonNull(live);
        this.work=Objects.requireNonNull(work);
    }

    /** Published placement from the last completed barrier; live state is only loaned to phases. */
    public View view(){return view;}
    @FunctionalInterface private interface IoAction<T> { T run() throws IOException; }
    private static <T> T unchecked(IoAction<T> action){
        try{return action.run();}catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    /** Execute one accepted whole-owner turn, preserving checked storage failures for the host. */
    public boolean tick(long now) throws IOException {
        if(!work.packets(live,now))return false;
        work.global(live,now);
        work.world(live,now);
        publish(work.barrier(live));
        work.finish(live,now);
        return true;
    }
    @Override public boolean packets(long now){return unchecked(()->work.packets(live,now));}
    @Override public void global(long now){unchecked(()->{work.global(live,now);return null;});}
    @Override public void world(long now){unchecked(()->{work.world(live,now);return null;});}
    @Override public void barrier(){
        publish(unchecked(()->work.barrier(live)));
    }
    private void publish(RegionScheduler.Placement placement){
        var players=placement.players().stream().sorted(Comparator.comparingInt(RegionLayout.Player::id)).toList();
        var tickets=RegionLayout.normalize(placement.tickets());
        var before=view;
        if(before.players().equals(players)&&before.tickets().equals(tickets))return;
        layout.update(players,tickets);
        view=new View(layout.snapshot(),players,tickets);
    }
    @Override public void finish(long now){unchecked(()->{work.finish(live,now);return null;});}
}
