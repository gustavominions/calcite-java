package calcite.wire;

import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.stream.IntStream;

public final class StockStatusRosterTest {
    public static void main(String[] args){
        var base=new WireServer.Status(32,0,"status");
        var roster=new StockStatusRoster(base,false,new Random(77));
        var players=IntStream.range(0,16).mapToObj(i->new WireServer.PlayerSample(new UUID(0,i),"p"+i)).toList();
        roster.refresh(2,false,16,()->players);
        assert roster.get().onlinePlayers()==16;
        assert roster.get().sample().stream().map(WireServer.PlayerSample::name).toList().equals(
                List.of("p13","p5","p12","p11","p7","p3","p2","p10","p4","p6","p9","p8"));
        var cached=roster.get();
        roster.refresh(5_000_000_001L,false,16,()->{throw new AssertionError("early sample rebuild");});
        assert roster.get()==cached;
        roster.refresh(5_000_000_002L,false,16,()->players);
        assert roster.get()!=cached;
        roster.refresh(5_000_000_003L,true,1,()->List.of(StockStatusRoster.ANONYMOUS));
        assert roster.get().sample().equals(List.of(StockStatusRoster.ANONYMOUS));
        var hidden=new StockStatusRoster(base,true,new Random(77));
        hidden.refresh(0,true,16,()->{throw new AssertionError("hidden status read player identities");});
        assert hidden.get().onlinePlayers()==16&&hidden.get().sample().isEmpty();
        System.out.println("Stock status: seeded 12-player window, join invalidation, five-second cache, private server");
    }
}
