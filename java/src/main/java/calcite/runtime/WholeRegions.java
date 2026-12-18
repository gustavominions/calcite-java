package calcite.runtime;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/** CAL-1578: the server holds its live state on one thread while the sending layout still changes. */
public final class WholeRegions<C> implements TickLoop.Phases {
    public interface Work<C> {
        boolean packets(C live,long now);
        void global(C live,long now);
        void world(C live,long now);
        RegionScheduler.Placement barrier(C live);
        default void finish(C live,long now) {}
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
    @Override public boolean packets(long now){return work.packets(live,now);}
    @Override public void global(long now){work.global(live,now);}
    @Override public void world(long now){work.world(live,now);}
    @Override public void barrier(){
        var placement=work.barrier(live);
        var players=placement.players().stream().sorted(Comparator.comparingInt(RegionLayout.Player::id)).toList();
        var tickets=RegionLayout.normalize(placement.tickets());
        var before=view;
        if(before.players().equals(players)&&before.tickets().equals(tickets))return;
        layout.update(players,tickets);
        view=new View(layout.snapshot(),players,tickets);
    }
    @Override public void finish(long now){work.finish(live,now);}
}
