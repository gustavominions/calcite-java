package calcite.wire;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.function.Supplier;

/** The tick owner rebuilds the list; status connections read the last complete snapshot. */
public final class StockStatusRoster implements Supplier<WireServer.Status> {
    public static final WireServer.PlayerSample ANONYMOUS=new WireServer.PlayerSample(new java.util.UUID(0,0),"Anonymous Player");
    private static final long PERIOD=5_000_000_000L;
    private final WireServer.Status base;
    private final boolean hidden;
    private final Random random;
    private volatile WireServer.Status current;
    private long previous;
    private boolean built;

    public StockStatusRoster(WireServer.Status offline,boolean hidden){this(offline,hidden,new Random());}
    StockStatusRoster(WireServer.Status offline,boolean hidden,Random random){
        if(offline.onlinePlayers()!=0||!offline.sample().isEmpty())throw new IllegalArgumentException("expected an empty starting roster");
        base=current=offline;this.hidden=hidden;this.random=Objects.requireNonNull(random);
    }
    @Override public WireServer.Status get(){return current;}

    void refresh(long now,boolean membershipChanged,int count,Supplier<List<WireServer.PlayerSample>> ordered){
        if(built&&!membershipChanged&&now-previous<PERIOD)return;
        List<WireServer.PlayerSample> sample=List.of();
        if(!hidden&&count>0){
            var players=ordered.get();
            if(players.size()!=count)throw new IllegalStateException("status roster changed during its owner turn");
            int size=Math.min(12,count),most=count-size;
            int offset=most==0?0:random.nextInt(most+1);
            var selected=new ArrayList<>(players.subList(offset,offset+size));
            Collections.shuffle(selected,random);
            sample=selected;
        }
        current=new WireServer.Status(base.maxPlayers(),count,base.description(),sample,base.favicon(),
                base.enforcesSecureChat(),base.contact());
        previous=now;built=true;
    }
}
