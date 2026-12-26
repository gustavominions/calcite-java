package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual held frame admission, paired filled-map wire and committed map tick receipts. */
public final class StockFixedMapFrameReceiptTest {
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final Vec3 VIEW=new Vec3(6,64,6);
    private static final int FILLED=StockItemData.id("minecraft:filled_map");
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static ListTag pos(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag frame(int i,int map,boolean named){
        var n=new LinkedHashMap<String,Tag>();int x=4+4*(i%3),dir=i==0?5:1;
        n.put("id",new StringTag(i==0?"minecraft:item_frame":"minecraft:glow_item_frame"));
        n.put("UUID",LiveItemEntities.uuidTag(new UUID(2026,500+i)));
        n.put("Pos",pos(x+.5,64.5,4.5));
        n.put("block_pos",new IntArrayTag(new int[]{x,64,4}));n.put("Facing",new ByteTag((byte)dir));
        n.put("Fixed",new ByteTag((byte)1));n.put("ItemRotation",new ByteTag((byte)(i==0?0:3)));
        var components=new LinkedHashMap<String,Tag>();components.put("minecraft:map_id",new IntTag(map));
        if(named)components.put("minecraft:custom_name",new StringTag("unsupported named map"));
        n.put("Item",new CompoundTag(Map.of("id",new StringTag("minecraft:filled_map"),"count",new IntTag(3),"components",new CompoundTag(components))));
        return new CompoundTag(n);
    }
    private record Turn(int index,boolean listed,boolean active,boolean due){}
    private record Fixture(Map<Integer,List<byte[]>> packets,List<Turn> turns){}
    private static Fixture fixture()throws IOException{
        var packets=new LinkedHashMap<Integer,List<byte[]>>();var turns=new ArrayList<Turn>();
        var resource=Objects.requireNonNull(StockFixedMapFrameReceiptTest.class.getResourceAsStream("stock-fixed-map-frame-receipts.tsv"));
        try(var r=new BufferedReader(new InputStreamReader(resource,java.nio.charset.StandardCharsets.US_ASCII))){
            List<byte[]> packet=null;
            for(String line;(line=r.readLine())!=null;){
                var p=line.split(" ");
                switch(p[0]){
                    case "map" -> check(FILLED==Integer.parseInt(p[1])&&ScalarItemStacks.builtin().componentId(ScalarItemStacks.Component.MAP_ID)==Integer.parseInt(p[2]),"stock registry map and map_id");
                    case "pair" -> packet=packets.computeIfAbsent(Integer.parseInt(p[1]),k->new ArrayList<>());
                    case "packet" -> packet.add(HexFormat.of().parseHex(p[1]));
                    case "turn" -> turns.add(new Turn(Integer.parseInt(p[1]),p[2].equals("1"),p[3].equals("1"),p[4].equals("1")));
                    default -> throw new AssertionError(line);
                }
            }
        }
        check(packets.size()==2&&packets.values().stream().allMatch(p->p.size()==8)&&turns.size()==32,"native fixture");
        return new Fixture(packets,turns);
    }
    private static int mapId(Stack stack){
        check(stack.item()==FILLED&&stack.count()==1&&stack.patch().size()==1&&stack.patch().getFirst().component()==ScalarItemStacks.Component.MAP_ID,"normalized map receipt");
        return ((NumberValue)stack.patch().getFirst().value()).value();
    }
    private static void bytes(List<byte[]> actual,List<byte[]> expected,String stage){
        check(actual.size()==expected.size(),stage+" count "+actual.size()+" expected "+expected.size());
        for(int i=0;i<actual.size();i++)check(Arrays.equals(actual.get(i),expected.get(i)),stage+" packet "+i+" "+HexFormat.of().formatHex(actual.get(i)));
    }
    public static void main(String[] args)throws Exception{
        var f=fixture();var root=Files.createTempDirectory("stock-fixed-map-frame-receipt");
        try{
            var rows=List.of(frame(0,5,false),frame(1,17,false),frame(2,99,false),frame(3,5,true));
            var store=new ItemEntityAnvil(root);store.initializeIfAbsent(CENTER,rows,1,()->{});
            var saved=store.read(CENTER);var allocator=new AtomicInteger(100);var eligibility=new ArrayList<Integer>();var receipts=new ArrayList<Integer>();
            var colors=new byte[128*128];for(int i=0;i<colors.length;i++)colors[i]=(byte)(17*i+11);
            var data=new StockMapScaling.MapData("minecraft:overworld",64,64,1,false,false,true,
                    new StockMapScaling.SavedContents(new ByteArrayTag(colors),null,null,null));
            var maps=new StockMapScaling(new StockMapScaling.Store(){
                public StockMapScaling.MapData read(int id){return id==5||id==17?data:null;}
                public int create(StockMapScaling.MapData ignored){throw new AssertionError("no new maps");}
            });
            var allPackets=new ArrayList<List<byte[]>>();var carriers=new ArrayList<StockLockedMapDelivery.Carrier>();
            for(int i=0;i<3;i++){
                var name="viewer-"+i;var dimension=i<2?"minecraft:overworld":"minecraft:the_end";
                var inv=new StockPlayInventoryOwner(null,0,()->true);
                var carrier=maps.carrier(inv,()->true,
                        ()->new StockLockedMapDelivery.Pose(name,dimension,800,800,0,false,OptionalLong.of(0)));
                var sent=new ArrayList<byte[]>();carrier.tick(group->{sent.addAll(group);return true;});
                carriers.add(carrier);allPackets.add(sent);
            }
            var owner=new LiveItemEntities(new LiveFixedFrameSignalsTest.Space(),store,allocator::incrementAndGet,()->{throw new AssertionError("saved UUID");});
            owner.bindFixedFrameTracking(id->{eligibility.add(id);return maps.fixedFrameMapEligible(id);},
                    stack->{receipts.add(mapId(stack));maps.tickFixedFrame("minecraft:overworld",stack);});
            owner.activate(CENTER);
            check(eligibility.equals(List.of(5,17,99))&&allocator.get()==102,"only eligible ordinary MAP_ID stacks admitted");
            var tracker=new FixedFrameTracker();
            bytes(tracker.refresh(owner,VIEW,2,CENTER::equals,CENTER::equals),f.packets().get(100),"actual admitted map pairing");
            var listing=Map.of(CENTER,1L);var stale=owner.prepareResidents(List.of(),listing);
            check(!owner.tickPrepared(stale,List.of(),Map.of(CENTER,2L),0,2)&&receipts.isEmpty(),"stale cut does not advance frame run");
            int calls=0;
            for(var turn:f.turns()){
                if(turn.index()==31){
                    owner.unload(CENTER);owner.activate(CENTER);
                    check(allocator.get()==104&&eligibility.equals(List.of(5,17,99,5,17,99)),"actual physical re-admission only eligible IDs");
                    var expected=new ArrayList<byte[]>();expected.add(new byte[]{79,2,101,102});expected.addAll(f.packets().get(102));
                    bytes(tracker.refresh(owner,VIEW,2,CENTER::equals,CENTER::equals),expected,"new identities re-pair");
                }
                var listed=turn.listed()?Map.of(CENTER,turn.index()<18?1L:2L):Map.<ChunkPos,Long>of();
                owner.tick(turn.active()?List.of(CENTER):List.of(),listed,turn.index(),2);
                if(turn.due()){
                    check(receipts.equals(List.of(5,17)),"both map receipts due in column order at turn "+turn.index());
                    calls+=receipts.size();
                }else check(receipts.isEmpty(),"no premature map receipt at "+turn.index());
                receipts.clear();
                check(allPackets.get(2).isEmpty(),"other-dimension actual map recipient excluded");
                for(int i=0;i<2;i++){
                    var sent=allPackets.get(i);if(turn.index()==0)check(sent.size()==2,"both fixed maps reached same-level carrier outside frame view");
                    if(!turn.due())check(sent.isEmpty(),"no premature live map packet");
                    for(var packet:sent){
                        var decoded=calcite.wire.PlayMapPackets.decode(packet);
                        check(decoded.mapId()==5||decoded.mapId()==17,"only admitted frame map IDs");
                        if(turn.index()==0)check(decoded.patch().orElseThrow().equals(new calcite.wire.PlayMapPackets.ColorPatch(0,0,128,128,colors)),"actual saved raster delivered");
                    }
                    sent.clear();
                }
            }
            carriers.forEach(StockLockedMapDelivery.Carrier::close);
            check(calls==8,"four actual due frame pairs");
            owner.flush(2,()->{throw new AssertionError("passive map must not dirty sidecar");});
            owner.unload(CENTER);owner.tick(List.of(),Map.of(),32,2);check(receipts.isEmpty(),"unloaded no tick");
            var after=store.read(CENTER);check(after.digest().equals(saved.digest())&&after.entities().equals(saved.entities()),"map and frame NBT untouched");
        }finally{try(var files=Files.walk(root)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
        System.out.println("fixed map-frame receipts: 16 native pairing bodies, 8 map ticks on turn0/15/28/31 and actual same-level raster recipients, stale/idle/unlisted refusal, reload identities and original Anvil rows");
    }
}
