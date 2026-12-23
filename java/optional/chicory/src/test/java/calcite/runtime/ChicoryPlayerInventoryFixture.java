package calcite.runtime;

import calcite.plugin.*;
import calcite.plugin.wasm.ChicoryEndpoint;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;

public final class ChicoryPlayerInventoryFixture {
    private static final long WORLD=CalciteV1.Handle.make(3,0,1).raw();
    private static final UUID ID=new UUID(28,1);
    private static void check(boolean condition){if(!condition)throw new AssertionError();}
    private static CalciteV1PlayerView.Player player(int slot,int region){
        return new CalciteV1PlayerView.Player(new CalciteV1PlayerView.Identity(CalciteV1.Handle.make(1,slot,1).raw(),
                "p"+slot,new UUID(28,slot)),WORLD,0,64,0,0,0,new CalciteV1PlayerView.WireName(new byte[0],0),0,region,0,0,"",false);
    }
    public static void run()throws Exception {
        var wasm=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/player-inventory.hex")).replaceAll("\\s",""));
        var root=Files.createTempDirectory("wasm-stock-inventory");
        var empty=new CompoundTag(Map.of());var owner=new StockPlayInventoryOwner(empty,0,()->true);
        owner.ingress().attach();var registry=ScalarItemStacks.builtin();
        var shield=new ScalarItemStacks.Stack(calcite.world.StockItemData.id("minecraft:shield"),1,List.of());
        owner.inventory().setSlot(99,0,shield);owner.broadcastCommandInventory(p->{});
        var before=owner.inventory().snapshot(0);var groups=new ArrayList<List<byte[]>>();boolean[] withdraw={false};
        var player=player(1,3);var region=CalciteV1AdmissionView.Region.forOwner(3,WORLD);
        var dir=new CalciteV1PlayerView(List.of(player,player(2,4)),List.of(),null,List.of(),null,null);
        var sink=new PreparedCohortService.PluginPlayers(){
            public Optional<PreparedCohortService.PluginInventoryWriter> inventoryWriter(UUID id){
                check(ID.equals(id));boolean[] present={true};
                return PreparedWorldPlay.pluginInventoryWriterLease(owner,()->present[0],groups::add).map(writer->edits->{
                    if(withdraw[0])present[0]=false;writer.apply(edits);
                });
            }
            public Optional<List<Optional<ScalarItemStacks.Stack>>> inventory(UUID id){
                check(ID.equals(id));var slots=new ArrayList<Optional<ScalarItemStacks.Stack>>();
                for(int n=0;n<41;n++)slots.add(Optional.ofNullable(owner.inventory().slot(n<36?n:n==40?99:100+n-36,0)));
                return Optional.of(slots);
            }
            public Optional<PlayJoinPackets.Abilities> abilities(UUID id){throw new AssertionError();}
            public boolean abilities(UUID id,PlayJoinPackets.Abilities a){throw new AssertionError();}
            public boolean mode(UUID id,PlayJoinPackets.GameMode m){throw new AssertionError();}
        };
        try(var records=new CalciteV1DataService(root,new CalciteV1DataService.Owners(){
            public UUID player(long h){return null;}public String world(long h){return null;}
        });var host=new CalciteV1CohortHost(new CalciteV1EndpointSession.Services(new CalciteV1PermissionService(h->null,null),
                records,new CalciteV1GlobalTaskService(4),null,null,null,null,null,null,new CalciteV1PlayerControls(()->sink)))){
            for(var id:List.of("reader","writer"))check(host.loadTrusted(id,id.equals("writer")?5:1,1,ChicoryEndpoint.module(id,wasm),0).status()==0);
            host.start(0);
            for(int i=0;i<3;i++){
                withdraw[0]=i==1;
                host.changedWorld(region,dir,player.identity().handle(),CalciteV1.Handle.make(3,1,1).raw(),WORLD,i);
                if(i<2)check(groups.isEmpty()&&owner.inventory().snapshot(0).equals(before));
            }
            var diamond=new ScalarItemStacks.Stack(calcite.world.StockItemData.id("minecraft:diamond"),3,List.of());
            check(groups.size()==1&&groups.getFirst().size()==3);
            int[] slots={8,36,45};int n=0;
            for(var frame:groups.getFirst()){
                var slot=PlayContainerPackets.readSlot(frame,registry.stockMapCodec());
                check(slot.container()==0&&slot.slot()==slots[n++]&&Objects.equals(slot.stack(),slot.slot()==45?null:diamond));
            }
            var saved=StockPlayerSlots.write(empty,owner.checkpointInventory().orElseThrow(),0);
            var restart=new StockPlayInventoryOwner(saved,0,()->true);
            check(restart.inventory().snapshot(0).equals(owner.inventory().snapshot(0))&&diamond.equals(restart.held())&&
                    diamond.equals(restart.inventory().slot(100,0))&&restart.inventory().slot(99,0)==null);
            check(owner.openTable(()->true,packet->{}));
            var equipment=List.of("iron_boots","iron_leggings","iron_chestplate","iron_helmet","shield");
            for(int call=3;call<=5;call++){
                int count=groups.size();
                host.changedWorld(region,dir,player.identity().handle(),CalciteV1.Handle.make(3,1,1).raw(),WORLD,call);
                check(groups.size()==count+1&&groups.getLast().size()==5);
                for(int i=0;i<5;i++){
                    var packet=new PacketReader(groups.getLast().get(i));
                    check(packet.varInt()==PlayStockInventoryReturns.UPDATE&&packet.varInt()==36+i);
                    var stack=registry.stockMapCodec().read(packet);packet.finish();
                    check(Objects.equals(stack,owner.inventory().slot(i==4?99:100+i,0)));
                    if(call==3)check(stack!=null&&stack.count()==1&&registry.item(stack.item()).key().equals("minecraft:"+equipment.get(i)));
                    else check(stack==null);
                }
            }
            owner.receiveTable(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(1),frame->{throw new AssertionError("close");});
            owner.broadcastCommandInventory(frame->{throw new AssertionError("hidden equipment already synced");});
        }finally{try(var files=Files.walk(root)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
        System.out.println("Chicory player inventory: staged hotbar, feet and offhand, three menu frames, save/reload, rollback and owner isolation; 15 ordered equipment updates with a table open");
    }
}
