package calcite.runtime;

import calcite.game.PlayerInventory;
import calcite.wire.PlayContainerPackets;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class StockTableQuickMoveOrderTest {
    public static void main(String[] args) throws Exception {
        var run = new Menu();
        var inventory = run.owner.inventory();
        inventory.setMenuSlot(9,stack("paper",4));
        run.sync();
        var first = run.shift(10);
        require(first.size()==2 && first.getFirst().slot()==1 && first.getFirst().stack().equals(stack("paper",4))
                && first.getLast().slot()==10 && first.getLast().stack()==null,"shift-click must go to grid first");
        require(inventory.menuSlot(36)==null,"no hotbar fallback after the grid took the stack");

        inventory.setMenuSlot(10,stack("paper",5));
        run.sync();
        var merged = run.shift(11);
        require(merged.size()==2 && merged.getFirst().slot()==1 && merged.getFirst().stack().equals(stack("paper",9))
                && merged.getLast().slot()==11 && merged.getLast().stack()==null,"merge into grid before first empty slot");
        require(inventory.menuSlot(36)==null,"merging must not send extras to the hotbar");

        run.seed(1,stack("paper",63));
        for (int n=2;n<=9;n++) run.seed(n,stack("dirt",1));
        inventory.setMenuSlot(9,stack("cobblestone",6));
        run.sync();
        var full = run.shift(10);
        require(full.size()==2 && full.getFirst().slot()==10 && full.getFirst().stack()==null
                && full.getLast().slot()==37 && full.getLast().stack().equals(stack("cobblestone",6)),
                "zero grid movement uses the alternate bank");
        inventory.setMenuSlot(9,stack("paper",3));
        run.sync();
        var partial = run.shift(10);
        require(partial.size()==3 && partial.getFirst().slot()==1 && partial.getFirst().stack().equals(stack("paper",64))
                && partial.get(1).slot()==10 && partial.get(1).stack()==null
                && partial.getLast().slot()==38 && partial.getLast().stack().equals(stack("paper",2)),
                "merge partially on first attempt, use fallback only once the grid accepts zero on retry");
        require(run.shift(10).isEmpty(),"empty sources do not repaint the menu");
    }

    private static final class Menu {
        final ScalarItemStacks items = ScalarItemStacks.builtin();
        final StockPlayInventoryOwner owner = new StockPlayInventoryOwner(null,0,()->true);
        private final ArrayList<byte[]> sent = new ArrayList<>();
        private final int id;
        private int state;
        Menu() throws Exception {
            owner.ingress().attach();
            require(owner.openTable(()->true,sent::add),"table open");
            var opened=PlayContainerPackets.readContent(sent.getLast(),items.stockMapCodec());
            id=opened.container();state=opened.state();sent.clear();
        }
        void sync() throws Exception {
            owner.broadcastTable(sent::add);
            take();
        }
        void seed(int slot,Stack stack) throws Exception {
            owner.inventory().setWorn(PlayerInventory.Equipment.OFFHAND,stack);
            click(slot,40,PlayContainerPackets.Input.SWAP);
        }
        List<PlayContainerPackets.SlotUpdate<Stack>> shift(int slot) throws Exception {
            return click(slot,0,PlayContainerPackets.Input.QUICK_MOVE);
        }
        private List<PlayContainerPackets.SlotUpdate<Stack>> click(int slot,int button,PlayContainerPackets.Input input)
                throws Exception {
            var header=new PlayContainerPackets.Header(id,state,(short)slot,(byte)button,input.ordinal());
            var proposal=new PlayContainerPackets.Predictions(Map.of(),PlayContainerPackets.HashedStack.EMPTY);
            var bounds=new PlayContainerPackets.Bounds(items.itemCount(),items.componentCount());
            owner.receiveTable(PlayContainerPackets.CLICK_ID,PlayContainerPackets.writeClick(header,proposal,bounds),sent::add);
            return take();
        }
        private List<PlayContainerPackets.SlotUpdate<Stack>> take() throws Exception {
            var updates=new ArrayList<PlayContainerPackets.SlotUpdate<Stack>>();
            for (var body:sent) {
                var update=PlayContainerPackets.readSlot(body,items.stockMapCodec());
                require(update.container()==id && update.state()==((state+1)&0x7fff),"monotonic scoped menu states");
                state=update.state();updates.add(update);
            }
            sent.clear();
            return updates;
        }
    }

    private static Stack stack(String name,int count) { return new Stack(StockItemData.id("minecraft:"+name),count,List.of()); }
    private static void require(boolean yes,String message) { if (!yes) throw new AssertionError(message); }
}
