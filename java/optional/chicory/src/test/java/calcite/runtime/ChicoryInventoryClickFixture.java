package calcite.runtime;

import calcite.plugin.*;
import calcite.plugin.wasm.ChicoryEndpoint;
import calcite.wire.*;
import calcite.world.StockItemData;
import java.nio.file.*;
import java.util.*;

public final class ChicoryInventoryClickFixture {
    public static void run()throws Exception{
        var bytes=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/stock-inventory-click.hex")).replaceAll("\\s",""));
        var root=Files.createTempDirectory("wasm-click-owner");
        long world=CalciteV1.Handle.make(3,0,1).raw(),subject=CalciteV1.Handle.make(1,1,1).raw();
        var player=new CalciteV1PlayerView.Player(new CalciteV1PlayerView.Identity(subject,"clicker",new UUID(51,1)),
                world,0,64,0,0,0,new CalciteV1PlayerView.WireName(new byte[0],0),0,0,0,0,"",false);
        var directory=new CalciteV1PlayerView(List.of(player),List.of(),null,List.of(),null,null);
        var region=CalciteV1AdmissionView.Region.forOwner(0,world);
        var inv=new StockPlayInventoryOwner(null,0,()->true);inv.ingress().attach();
        var items=ScalarItemStacks.builtin();var stone=new ScalarItemStacks.Stack(StockItemData.id("minecraft:stone"),5,List.of());
        var shield=new ScalarItemStacks.Stack(StockItemData.id("minecraft:shield"),1,List.of());
        inv.inventory().setMenuSlot(36,stone);inv.inventory().setMenuSlot(45,shield);
        var out=new ArrayList<byte[]>();var tick=new long[]{0};
        try(var records=new CalciteV1DataService(root,new CalciteV1DataService.Owners(){
            public UUID player(long h){return null;}public String world(long h){return null;}
        });var host=new CalciteV1CohortHost(new CalciteV1EndpointSession.Services(new CalciteV1PermissionService(h->null,null),
                records,new CalciteV1GlobalTaskService(4),null,null,null,null,null,null,null))){
            require(host.loadTrusted("click-test",5,1,ChicoryEndpoint.module("click-test",bytes),0).status()==0,"load");
            host.start(0);
            require(host.listensForInventoryClick(),"listener registered");
            inv.withClickGate(host::listensForInventoryClick,(h,visible,carried)->{
                var slots=new ArrayList<Optional<CalciteV1InventoryClick.Stack>>();
                for(var stack:visible)slots.add(snapshot(stack));
                return host.cancelInventoryClick(region,directory,subject,new CalciteV1InventoryClick.Input(h.slot(),h.button(),
                        CalciteV1InventoryClick.Action.values()[h.input().ordinal()],snapshot(carried),slots),false,tick[0]++);
            });
            require(inv.openTable(()->true,out::add),"open");
            var content=PlayContainerPackets.readContent(out.getLast(),items.stockMapCodec());
            out.clear();
            inv.receiveInventory(PlayContainerPackets.CLICK_ID,click(content.container(),content.state(),37),out::add);
            require(out.size()==2&&inv.inventory().menuSlot(36).equals(stone)&&inv.inventory().menuSlot(45).equals(shield),"guest veto");
            var fixed=PlayContainerPackets.readContent(out.getFirst(),items.stockMapCodec());
            var correction=new PacketReader(out.getLast());
            require(correction.varInt()==PlayStockInventoryReturns.UPDATE&&correction.varInt()==40
                    &&items.stockMapCodec().read(correction).equals(shield),"physical offhand correction");
            correction.finish();
            out.clear();
            inv.receiveInventory(PlayContainerPackets.CLICK_ID,click(fixed.container(),fixed.state(),37),out::add);
            require(inv.inventory().menuSlot(36).equals(shield)&&inv.inventory().menuSlot(45).equals(stone),"failed guest veto rolled back");
            require(tick[0]==2&&host.listensForInventoryClick(),"both guest calls reached, snapshot sequence advanced");
        }finally{try(var paths=Files.walk(root)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
        System.out.println("Chicory inventory click: exact live menu, read-only handle and veto, physical offhand and failed veto rollback");
    }
    private static byte[] click(int container,int state,int slot)throws java.io.IOException{
        var codec=ScalarItemStacks.builtin();
        return PlayContainerPackets.writeClick(new PlayContainerPackets.Header(container,state,(short)slot,(byte)40,
                PlayContainerPackets.Input.SWAP.ordinal()),new PlayContainerPackets.Predictions(Map.of(),PlayContainerPackets.HashedStack.EMPTY),
                new PlayContainerPackets.Bounds(codec.itemCount(),codec.componentCount()));
    }
    private static Optional<CalciteV1InventoryClick.Stack> snapshot(ScalarItemStacks.Stack stack)throws java.io.IOException{
        return stack==null?Optional.empty():Optional.of(new CalciteV1InventoryClick.Stack(NbtCodec.writeNetwork(StockItemData.toSavedPlay(stack))));
    }
    private static void require(boolean value,String message){if(!value)throw new AssertionError(message);}
}
