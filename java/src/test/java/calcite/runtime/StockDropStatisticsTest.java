package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BodyKinematics;
import calcite.game.ExperienceOrb;
import calcite.game.Vec3;
import calcite.wire.PlayContainerPackets;
import calcite.wire.PlayContainerPackets.Bounds;
import calcite.wire.PlayContainerPackets.Header;
import calcite.wire.PlayContainerPackets.Input;
import calcite.wire.PlayContainerPackets.Predictions;
import calcite.wire.PlayStatsPackets;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import calcite.world.StockItemData;

import java.nio.file.Files;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public final class StockDropStatisticsTest {
    private static final UUID OWNER=new UUID(25,70);
    private static final Vec3 POSITION=new Vec3(.5,64,.5), ZERO=new Vec3(0,0,0);
    private static final String DROPPED="minecraft:dropped", CUSTOM="minecraft:custom";
    private static final String PAPER="minecraft:paper", DROP="minecraft:drop";

    public static void main(String[] args)throws Exception {
        var folder=Files.createTempDirectory("calcite-drop-counts");
        try {
            var ids=new AtomicInteger(200);
            var entities=new LiveItemEntities(new EmptyLevel(),new ItemEntityAnvil(folder),ids::incrementAndGet,
                    ()->new UUID(15,ids.get()));
            var owner=new StockPlayInventoryOwner(null,0,()->true);
            var stats=new PlayerStatistics(true);
            owner.ingress().attach();
            owner.bindStatistics(stats);

            owner.inventory().setMenuSlot(36,paper(4));
            require(!owner.dropHeld(false)&&owner.held().equals(paper(4)),"no transfer owner keeps held stock");
            empty(stats);
            var loaded=new AtomicBoolean(true);
            var transfers=new LiveItemTransfers(entities,OWNER,()->new LiveItemTransfers.Toss(
                    loaded.get()?POSITION:new Vec3(80,64,80),ZERO));
            owner.withItemTransfers(()->transfers);
            require(owner.dropHeld(false)&&owner.held().equals(paper(3)),"single held toss consumes one");
            awarded(stats,1,1,1);

            loaded.set(false);
            require(!owner.dropHeld(true)&&owner.held().equals(paper(3)),"refused held toss keeps remainder");
            require(entities.views().stream().map(e->e.stack().count()).toList().equals(List.of(1)),
                    "refusal doesn't create an item");
            empty(stats);
            loaded.set(true);
            require(owner.dropHeld(true)&&owner.held()==null,"whole held toss removes three");
            awarded(stats,3,4,2);
            require(!owner.dropHeld(true),"empty hand cannot toss twice");
            empty(stats);

            owner.inventory().setMenuSlot(36,paper(3));
            click(owner,36,0,Input.PICKUP);
            empty(stats);
            loaded.set(false);
            click(owner,-999,1,Input.PICKUP);
            empty(stats);
            loaded.set(true);
            click(owner,-999,1,Input.PICKUP);
            awarded(stats,1,5,3);
            click(owner,-999,0,Input.PICKUP);
            awarded(stats,2,7,4);
            click(owner,-999,0,Input.PICKUP);
            empty(stats);

            owner.inventory().setMenuSlot(36,paper(2));
            click(owner,36,1,Input.THROW);
            require(owner.held()==null,"explicit slot throw commits its removal");
            awarded(stats,2,9,5);

            entities.drop(OWNER,paper(1),POSITION,ZERO,40).orElseThrow();
            empty(stats); // Physical drops not initiated by explicit stock actions do not award.
            require(entities.views().stream().map(e->e.stack().count()).toList().equals(List.of(1,3,1,2,2,1)),
                    "exact separate committed item entities");
        } finally {
            try(var paths=Files.walk(folder)) {
                for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);
            }
        }
        System.out.println("Stock drop statistics: exact successful held, cursor and slot throws; refusals remain silent");
    }

    private static void click(StockPlayInventoryOwner owner,int slot,int button,Input input)throws Exception {
        var items=ScalarItemStacks.builtin();
        byte[] body=PlayContainerPackets.writeClick(new Header(0,1,(short)slot,(byte)button,input.ordinal()),
                new Predictions(Map.of(),PlayContainerPackets.HashedStack.EMPTY),
                new Bounds(items.itemCount(),items.componentCount()));
        owner.ingress().receive(PlayContainerPackets.CLICK_ID,body,ignored->{});
    }

    private static Stack paper(int count){return new Stack(StockItemData.id(PAPER),count,List.of());}

    private static void awarded(PlayerStatistics stats,int moved,int total,int actions) {
        require(stats.takeScored().equals(List.of(
                new PlayerStatistics.ScoreChange("minecraft.dropped:minecraft.paper",Optional.of(moved)),
                new PlayerStatistics.ScoreChange("minecraft.custom:minecraft.drop",Optional.of(1)))),
                "native order: exact dropped count, then one action");
        require(stats.value(DROPPED,PAPER)==total&&stats.value(CUSTOM,DROP)==actions,"two accumulated statistics");
        var wire=stats.takeAward().stats();
        require(wire.size()==2&&wire.stream().anyMatch(s->s.kind()==PlayStatsPackets.Kind.DROPPED&&s.count()==total)
                && wire.stream().anyMatch(s->s.kind()==PlayStatsPackets.Kind.CUSTOM&&s.count()==actions),
                "both statistics appear in the existing award packet");
    }

    private static void empty(PlayerStatistics stats) {
        require(stats.takeScored().isEmpty()&&stats.takeAward().stats().isEmpty(),"no statistic publication");
    }

    private static void require(boolean ok,String reason) {
        if(!ok)throw new AssertionError(reason);
    }

    private static final class EmptyLevel implements LiveItemEntities.World, ExperienceOrb.World {
        @Override public boolean available(ChunkPos pos){return pos.equals(new ChunkPos(0,0));}
        @Override public LiveItemEntities.Move move(Vec3 at,Vec3 velocity){return new LiveItemEntities.Move(at,velocity,false);}
        @Override public LiveItemEntities.Fluid fluid(Vec3 at){return LiveItemEntities.Fluid.NONE;}
        @Override public double groundFriction(Vec3 at){return .6;}
        @Override public int minY(){return -64;}
        @Override public List<BodyKinematics.Contact> blocks(Aabb area){return List.of();}
    }
}
