package calcite.runtime;
import calcite.game.PlayerInventory;
import calcite.game.PlayerInventory.Equipment;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayMapPackets;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockItemOrnaments.Mark;
import calcite.wire.StockItemOrnaments.MapMarks;
import calcite.world.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.nio.file.*;
import java.time.Clock;
import java.io.IOException;

public final class StockExplorerMapTargetOwnerTest {
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static final byte[] COLORS=new byte[128*128];
    static{for(int i=0;i<COLORS.length;i++)COLORS[i]=(byte)(i*73+11);}
    private static Stack stack(int id, Mark mark){
        var changes=new ArrayList<Change>();changes.add(new Change(Component.MAP_ID,new NumberValue(id)));
        if(mark!=null)changes.add(new Change(Component.MAP_DECORATIONS,new MapMarks(Map.of("+",mark))));
        return new Stack(StockItemData.id("minecraft:filled_map"),1,changes);
    }
    private static void writeMap(Path path,StockMapScaling.MapData data)throws IOException{
        Files.createDirectories(path.getParent());
        byte[] bytes=NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of("DataVersion",new IntTag(calcite.wire.MinecraftProtocol.DATA_VERSION),"data",data.packedData()))));
        Files.write(path,AnvilCompression.GZIP.compress(bytes));
    }
    private record P(StockPlayInventoryOwner inv,StockLockedMapDelivery.Carrier carrier,AtomicReference<StockLockedMapDelivery.Pose> pose,String name){
        void put(Stack item,boolean offhand){
            inv.inventory().setSlot(3,0,offhand?null:item);
            inv.inventory().setWorn(Equipment.OFFHAND,offhand?item:null);
        }
        void position(String dimension,int n,long time){pose.set(new StockLockedMapDelivery.Pose(name,dimension,10+n*3.5,-4-n*5.5,17+n*8,false,OptionalLong.of(time)));}
    }
    private static P player(PlayerSaveFiles store,StockMapScaling maps,int uid,Stack initial)throws Exception{
        UUID uuid=new UUID(2026,uid);
        var contents=new PlayerInventory<Stack>();if(initial!=null)contents.setSlot(3,0,initial);
        var data=StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION))),contents,0);
        store.save(uuid,data);
        var inv=new StockPlayInventoryOwner(store.load(uuid).orElseThrow().data(),0,()->true,null,maps,store.stockInventory());
        var pose=new AtomicReference<StockLockedMapDelivery.Pose>();
        var name="p"+uid;
        return new P(inv,maps.carrier(inv,()->true,pose::get),pose,name);
    }
    private static String send(P p,int id,int scale,boolean locked)throws Exception{
        var out=new ArrayList<byte[]>();
        p.carrier.tick(group->{out.addAll(group);return true;});
        if(out.isEmpty())return "-";
        eq(out.size(),1);var packet=PlayMapPackets.decode(out.getFirst());eq(packet.mapId(),id);eq(packet.scale(),(byte)scale);eq(packet.locked(),locked);
        if(packet.patch().isPresent())eq(packet.patch().get(),new PlayMapPackets.ColorPatch(0,0,128,128,COLORS));
        return HexFormat.of().formatHex(out.getFirst());
    }
    private static StockMapScaling.MapData data(int i){
        return new StockMapScaling.MapData(i%3==0?"minecraft:the_nether":i%3==1?"minecraft:overworld":"minecraft:the_end",
                64,-64,i%5,(i&1)==0,(i&2)!=0,(i&4)==0,
                new StockMapScaling.SavedContents(new ByteArrayTag(COLORS),null,null,null));
    }
    private static Mark target(int i,boolean alternate){
        return alternate?new Mark("minecraft:red_x",65,-61,180):
            new Mark(new String[]{"minecraft:mansion","minecraft:monument","minecraft:target_x","minecraft:player",
                "minecraft:trial_chambers","minecraft:abandoned_camp","minecraft:mineshaft","minecraft:ocean_ruin_warm"}[i],
                i%4==1?100_000:66,-62,i%2==0?180:-93.5f);
    }
    private static void codecRefusals()throws Exception{
        var plus=target(0,false);
        var wrongItem=new Stack(StockItemData.id("minecraft:stick"),1,stack(100,plus).patch());
        var wrongKey=new Stack(StockItemData.id("minecraft:filled_map"),1,List.of(new Change(Component.MAP_ID,new NumberValue(100)),
                new Change(Component.MAP_DECORATIONS,new MapMarks(Map.of("arbitrary",plus)))));
        var multi=new Stack(StockItemData.id("minecraft:filled_map"),1,List.of(new Change(Component.MAP_ID,new NumberValue(100)),
                new Change(Component.MAP_DECORATIONS,new MapMarks(Map.of("+",plus,"extra",plus)))));
        var removal=new Stack(StockItemData.id("minecraft:filled_map"),1,List.of(new Change(Component.MAP_DECORATIONS,null)));
        for(var bad:List.of(wrongItem,wrongKey,multi,removal)){
            try{StockItemData.toSavedPlay(bad);throw new AssertionError("wrong live component accepted");}
            catch(ProtocolException expected){}
            // Detached stock parsing is still supported, but not ordinary play.
            var patch=new HashMap<String,Tag>();
            for(var c:bad.patch())patch.put((c.value()==null?"!":"")+c.component().key(),c.value()==null?new CompoundTag(Map.of()):StockItemData.savedComponent(c.value()));
            var detached=new CompoundTag(Map.of("id",new StringTag(StockItemData.name(bad.item())),"count",new IntTag(bad.count()),"components",new CompoundTag(patch)));
            eq(StockItemData.fromSavedPlay(detached).status(),StockItemData.Read.DecodedStatus.UNSUPPORTED);
        }
        try{ScalarItemStacks.builtin().writeCreative((short)36,stack(100,plus));throw new AssertionError("creative acceptance changed");}
        catch(ProtocolException expected){}
    }
    private static String exercise(Path root)throws Exception{
        codecRefusals();SavedWorldStartTest.setUp(root);var dir=root.resolve("data/minecraft/maps");var pd=root.resolve("players/data");
        for(int i=0;i<8;i++)writeMap(dir.resolve((100+i)+".dat"),data(i));
        writeMap(dir.resolve("200.dat"),data(1));writeMap(dir.resolve("201.dat"),data(0));
        var before=new HashMap<Path,byte[]>();try(var paths=Files.list(dir)){for(var f:paths.toList())before.put(f,Files.readAllBytes(f));}
        var storage=new PlayerSaveFiles(pd,Clock.systemUTC());
        var out=new ArrayList<String>();
        try(var world=SavedWorldStart.open(root)){
            var maps=world.stockMapScaling();
            for(int i=0;i<8;i++){
                var info=data(i);int id=100+i;
                var a=player(storage,maps,2*i+1,stack(id,target(i,true)));
                var b=player(storage,maps,2*i+2,stack(id,target(i,false)));
                a.put(stack(id,null),false);b.put(stack(id,target(i,false)),info.locked());
                for(int n=0;n<14;n++){
                    long time=1000L+n*19;
                    a.position(info.dimension(),n,time);b.position(info.dimension(),-n,time);
                    var me=n%2==0?a:b;
                    if(n==2)a.put(stack(id,target(i,true)),info.locked());
                    if(n==3)b.put(stack(id,null),false);
                    if(n==4)a.put(stack(id,null),false);
                    out.add(send(me,id,info.scale(),info.locked()));
                }
                a.carrier.close();b.carrier.close();
            }
            // A valid admitted map ID cannot authorize arbitrary post-join target coordinates.
            var fake=player(storage,maps,50,stack(200,null));
            fake.put(stack(200,target(1,true)),false);fake.position("minecraft:overworld",0,0);
            eq(send(fake,200,1,true),"-");fake.put(stack(200,null),false);eq(send(fake,200,1,true),"-");
            var untrusted=player(storage,maps,51,stack(201,target(0,false)));
            untrusted.position("minecraft:the_nether",0,0);
            untrusted.put(stack(201,target(0,true)),false);
            eq(send(untrusted,201,0,true),"-");
            fake.carrier.close();untrusted.carrier.close();
            // No map request or lookup from a client without an admitted map stack.
            var outsider=player(storage,maps,52,null);outsider.position("minecraft:overworld",0,0);eq(send(outsider,100,0,true),"-");outsider.carrier.close();
        }
        for(var e:before.entrySet())eq(Arrays.equals(Files.readAllBytes(e.getKey()),e.getValue()),true);
        return String.join("\n",out)+"\n";
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-explorer-target");
        try{
            var output=exercise(root);
            if(args.length==1&&args[0].equals("--native-table"))System.out.print(output);
            else {
                var sha=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(output.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                eq(sha,"c2722cbcd7e24c91be4465ba329e9ebb23deaba6e26b4a60fc81ee08885b45fb");
                System.out.println("stock explorer targets: physical player/map files, actual holders, ordered named targets, coordinate provenance and no new recipient");
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
