package calcite.runtime;

import calcite.game.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;

/** Actual entity owner and memory menu receipt: late withdrawal and stale revision do not
 * even consume an entity ID; the valid held transfer is persisted once. */
public final class GuestMemoryTopDropOwnerTest {
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final int STONE=StockItemData.id("minecraft:stone");
    private static Stack item(int n){return new Stack(STONE,n,List.of());}
    private static List<Stack> slots(int count){var a=new ArrayList<Stack>(Collections.nCopies(9,null));a.set(0,item(count));return a;}
    private static void check(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    private static final class Terrain implements LiveItemEntities.World,ExperienceOrb.World {
        boolean held=true;
        public boolean available(ChunkPos p){return held&&p.equals(CENTER);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){throw new AssertionError("not a tick");}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return 0;}
        public List<BodyKinematics.Contact> blocks(Aabb b){return List.of();}
    }
    public static void main(String[] args)throws Exception{
        Path path=Files.createTempDirectory("guest-top-receipt");
        try{
            UUID player=new UUID(1781,9);var world=new Terrain();var disk=new ItemEntityAnvil(path);var ids=new AtomicInteger();
            var owner=new LiveItemEntities(world,disk,ids::incrementAndGet,()->new UUID(1781,100+ids.get()));owner.activate(CENTER);
            var grant=new LocalStockMenu.HeldOwner(){public boolean getAsBoolean(){return true;}public boolean synchronous(){return true;}
                public LocalStockMenu.Lease hold(LocalStockMenu menu,LocalStockMenu.Close close){return ()->{};}};
            var top=LocalStockMenu.memoryOwned(player,1,"memory",slots(7),0,1,event->{},grant);
            check(top.claim(player,1,()->true),"actual memory window claimed");
            var toss=new LiveItemTransfers.Toss(new Vec3(1,64,1),new Vec3(.1,.2,.3));
            int baseline=ids.get();
            var first=owner.preparePlayerMenuDrop(player,item(1),toss,null).orElseThrow();var cut=top.prepareTopDrop(0,item(1),slots(6));
            check(cut!=null&&ids.get()==baseline,"pure prepare");
            world.held=false;check(!first.commit(cut)&&top.snapshot().equals(slots(7))&&owner.views().isEmpty()&&ids.get()==baseline,"late physical withdrawal created or consumed nothing");
            world.held=true;var second=owner.preparePlayerMenuDrop(player,item(1),toss,null).orElseThrow();var old=top.prepareTopDrop(0,item(1),slots(6));
            top.clicked(top.snapshot(),null,null);
            check(!second.commit(old)&&top.snapshot().equals(slots(7))&&owner.views().isEmpty()&&ids.get()==baseline,"stale menu revision created or consumed nothing");
            var third=owner.preparePlayerMenuDrop(player,item(1),toss,null).orElseThrow();var valid=top.prepareTopDrop(0,item(1),slots(6));
            check(third.commit(valid)&&top.snapshot().equals(slots(6))&&owner.views().size()==1&&ids.get()==baseline+1,"one accepted source/item transfer");
            check(!third.commit(valid)&&top.snapshot().equals(slots(6))&&owner.views().size()==1,"receipt cannot replay");
            owner.flush(1,()->{});var rows=disk.read(CENTER).entities();check(rows.size()==1,"one cold physical item");
            var row=rows.getFirst();var saved=(CompoundTag)row.children().get("Item");
            check(StockItemData.fromSavedPlay(saved).stack().equals(item(1))&&DroppedItem.read(row,saved).thrower().equals(player),"cold exact stack and thrower");
            var arbitrary=new LocalStockMenu(player,2,"spi",slots(7),0,1,(before,next)->true);
            check(arbitrary.claim(player,2,()->true)&&arbitrary.prepareTopDrop(0,item(1),slots(6))==null,"arbitrary store never lends top drop receipt");
            System.out.println("guest memory top drop: late column withdrawal and stale top revision consume no IDs/items; one accepted cold transfer; replay and arbitrary SPI denied");
        }finally{try(var files=Files.walk(path)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
