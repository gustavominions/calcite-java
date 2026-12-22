package calcite.runtime;

import calcite.plugin.*;
import calcite.plugin.wasm.ChicoryEndpoint;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;

public final class ChicoryPlayerBookFixture {
    private static final long WORLD=CalciteV1.Handle.make(3,0,1).raw();
    private static final UUID ID=new UUID(27,1);
    private static void check(boolean value){if(!value)throw new AssertionError();}
    private static CalciteV1PlayerView.Player player(int slot,int region){
        return new CalciteV1PlayerView.Player(new CalciteV1PlayerView.Identity(CalciteV1.Handle.make(1,slot,1).raw(),
                "p"+slot,new UUID(27,slot)),WORLD,0,64,0,0,0,new CalciteV1PlayerView.WireName(new byte[0],0),0,region,0,0,"",false);
    }
    static void verify(List<byte[]> frames,int slot,ScalarItemStacks.Stack held)throws Exception{
        check(frames.size()==3);
        var first=new PacketReader(frames.get(0));check(first.varInt()==PlayStockInventoryReturns.UPDATE&&first.varInt()==slot);
        var registry=ScalarItemStacks.builtin();var item=registry.stockMapCodec().read(first);first.finish();
        check(registry.item(item.item()).key().equals("minecraft:written_book")&&item.count()==1);
        var book=(ScalarItemStacks.WrittenBook)registry.effective(item,ScalarItemStacks.Component.WRITTEN_BOOK);
        check(book.title().raw().equals("Guide")&&book.author().equals("Gems")&&book.pages().size()==1&&book.resolved());
        var open=new PacketReader(frames.get(1));
        check(open.varInt()==PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,"open_book")&&open.varInt()==0);open.finish();
        var restore=new PacketReader(frames.get(2));check(restore.varInt()==PlayStockInventoryReturns.UPDATE&&restore.varInt()==slot);
        check(Objects.equals(registry.stockMapCodec().read(restore),held));restore.finish();
    }
    public static void run()throws Exception{
        var root=Files.createTempDirectory("wasm-player-book");
        var wasm=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/player-book.hex")).replaceAll("\\s",""));
        var own=player(1,3);var region=CalciteV1AdmissionView.Region.forOwner(3,WORLD);
        var dir=new CalciteV1PlayerView(List.of(own,player(2,5)),List.of(),null,List.of(),null,null);
        var stone=new CompoundTag(Map.of("Slot",new ByteTag((byte)0),"id",new StringTag("minecraft:stone"),"count",new IntTag(4)));
        var data=new CompoundTag(Map.of("Inventory",new ListTag(10,List.of(stone))));
        var filled=new StockPlayInventoryOwner(data,0,()->true);var empty=new StockPlayInventoryOwner(data,4,()->true);
        var before=filled.inventory().snapshot(0);
        StockPlayInventoryOwner[] current={filled};int[] life={0};
        var groups=new ArrayList<List<byte[]>>();
        var sink=new PreparedCohortService.PluginPlayers(){
            public Optional<PreparedCohortService.PluginBook> book(UUID id){
                check(ID.equals(id));boolean[] present={true};
                return PreparedWorldPlay.pluginBookLease(current[0],()->present[0],groups::add).map(loan->book->{
                    if(life[0]!=0)present[0]=false;loan.open(book);
                });
            }
            public Optional<PlayJoinPackets.Abilities> abilities(UUID id){throw new AssertionError();}
            public Optional<List<Optional<ScalarItemStacks.Stack>>> inventory(UUID id){throw new AssertionError();}
            public boolean abilities(UUID id,PlayJoinPackets.Abilities a){throw new AssertionError();}
            public boolean mode(UUID id,PlayJoinPackets.GameMode m){throw new AssertionError();}
        };
        try(var records=new CalciteV1DataService(root,new CalciteV1DataService.Owners(){
            public UUID player(long h){return null;}public String world(long h){return null;}
        });var host=new CalciteV1CohortHost(new CalciteV1EndpointSession.Services(new CalciteV1PermissionService(h->null,null),records,
                new CalciteV1GlobalTaskService(4),null,null,null,null,null,null,new CalciteV1PlayerControls(()->sink)))){
            for(var id:List.of("reader","book"))check(host.loadTrusted(id,id.equals("book")?65:1,1,ChicoryEndpoint.module(id,wasm),0).status()==0);
            host.start(0);
            for(int i=0;i<4;i++){
                current[0]=i==3?empty:filled;life[0]=i==2?1:0;
                host.changedWorld(region,dir,own.identity().handle(),CalciteV1.Handle.make(3,1,1).raw(),WORLD,i);
                check(groups.size()==(i==0?0:i==3?2:1));
            }
            verify(groups.get(0),0,filled.held());verify(groups.get(1),4,null);
            // GameProtocols frames recorded in native plugin_vanilla_items.player_hud.
            check(groups.get(0).stream().map(HexFormat.of()::formatHex).toList().equals(List.of(
                    "6f0001f50a01003a054775696465000447656d730001080004506167650001","3c00","6f0004010000")));
            check(filled.inventory().snapshot(0).equals(before)&&empty.held()==null);
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("Chicory written book: native guide, temporary hand, empty/full restore, grant, rollback and withdrawn owner");
    }
}
