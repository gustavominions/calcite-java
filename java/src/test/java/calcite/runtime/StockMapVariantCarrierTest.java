package calcite.runtime;

import calcite.game.PlayerInventory;
import calcite.game.PlayerInventory.Equipment;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockItemOrnaments.Mark;
import calcite.wire.StockItemOrnaments.MapMarks;
import calcite.world.*;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.io.IOException;

/** Actual physical stock MapItem variants and native item-and-ID holder equality. */
public final class StockMapVariantCarrierTest {
    private static final List<String> TYPES=List.of(
            "filled_map","ocean_monument_map","woodland_mansion_map","buried_trial_chambers_map",
            "jungle_pyramid_map","swamp_hut_map","desert_village_map","plains_village_map","savanna_village_map",
            "snowy_village_map","taiga_village_map","buried_treasure_map","buried_ancient_city_map","buried_mineshaft_map",
            "desert_pyramid_map","abandoned_camp_map","warm_ocean_ruins_map");
    private static final String OVER="minecraft:overworld";
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final Mark TARGET=new Mark("minecraft:mansion",15,20,180);
    private static final byte[] COLORS=new byte[16384];
    static{for(int i=0;i<COLORS.length;i++)COLORS[i]=(byte)(i*73+11);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static Stack map(int type,int id,boolean named){
        var changes=new ArrayList<Change>();changes.add(new Change(Component.MAP_ID,new NumberValue(id)));
        if(named)changes.add(new Change(Component.MAP_DECORATIONS,new MapMarks(Map.of("+",TARGET))));
        return new Stack(StockItemData.id("minecraft:"+TYPES.get(type)),1,changes);
    }
    private static void write(Path path,boolean tracking)throws IOException{
        Files.createDirectories(path.getParent());
        var data=new StockMapScaling.MapData(OVER,0,0,1,tracking,true,true,
                new StockMapScaling.SavedContents(new ByteArrayTag(COLORS),null,null,null)).packedData();
        Files.write(path,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",data))))));
    }
    private static String wire(Stack stack)throws IOException{
        var w=new PacketWriter();ITEMS.stockMapCodec().write(w,stack);return HexFormat.of().formatHex(w.toByteArray());
    }
    private static final class Person implements AutoCloseable {
        final StockPlayInventoryOwner inventory;
        final StockLockedMapDelivery.Carrier carrier;
        final String name;
        final AtomicReference<StockLockedMapDelivery.Pose> pose=new AtomicReference<>();
        Person(SavedWorldStart world,StockMapScaling maps,PlayerSaveFiles files,int serial,String name,List<Stack> initial)throws Exception{
            this.name=name;var uuid=new UUID(2026,serial);
            var inv=new PlayerInventory<Stack>();
            for(int i=0;i<initial.size();i++)inv.setSlot(i,0,initial.get(i));
            files.save(uuid,StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION))),inv,0));
            inventory=new StockPlayInventoryOwner(files.load(uuid).orElseThrow().data(),0,()->true,null,maps,world.stockPlayerInventory());
            at(5,-4,135,0);carrier=maps.carrier(inventory,()->true,pose::get);
        }
        void at(double x,double z,float yaw,long time){pose.set(new StockLockedMapDelivery.Pose(name,OVER,x,z,yaw,false,OptionalLong.of(time)));}
        void set(int slot,Stack stack){inventory.inventory().setSlot(slot,0,stack);}
        void offhand(Stack stack){inventory.inventory().setWorn(Equipment.OFFHAND,stack);}
        List<byte[]> tick()throws IOException{
            var out=new ArrayList<byte[]>();carrier.tick(group->{out.addAll(group);return true;});return out;
        }
        public void close(){carrier.close();}
    }
    private static void reject(Throwing r)throws Exception{try{r.run();throw new AssertionError("untrusted map component");}catch(ProtocolException expected){}}
    @FunctionalInterface private interface Throwing{void run()throws Exception;}
    private static String exercise(Path root)throws Exception{
        SavedWorldStartTest.setUp(root);
        var folder=root.resolve("data/minecraft/maps");
        for(int i=0;i<TYPES.size();i++)write(folder.resolve((20+i)+".dat"),(i&1)!=0);
        write(folder.resolve("7.dat"),true);write(folder.resolve("8.dat"),false);write(folder.resolve("9.dat"),false);
        var originals=new LinkedHashMap<Path,byte[]>();
        try(var files=Files.list(folder)){for(var f:files.toList())originals.put(f,Files.readAllBytes(f));}
        var out=new ArrayList<String>();
        try(var world=SavedWorldStart.open(root)){
            var owner=world.stockMapScaling();
            var players=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            var named=new ArrayList<Stack>();
            for(int i=0;i<TYPES.size();i++)named.add(map(i,20+i,true));
            PlayMapPackets.Update woodland=null;
            try(var a=new Person(world,owner,players,1,"collector",named)){
                for(int i=0;i<TYPES.size();i++){
                    var held=a.inventory.inventory().slot(i,0);
                    eq(held.item(),StockItemData.id("minecraft:"+TYPES.get(i)));
                    eq(a.inventory.savedExplorerTarget(StockLockedMapDelivery.explorerTarget(held)),true);
                    var itemName="minecraft:"+TYPES.get(i);
                    eq(ScalarItemStacks.stockFilledMap(itemName),true);
                    out.add(itemName+" "+held.item()+" "+wire(held));
                    reject(()->ITEMS.writeCreative((short)36,held));
                }
                var packets=a.tick();eq(packets.size(),TYPES.size());
                for(int i=0;i<TYPES.size();i++){
                    var body=packets.get(i);var got=PlayMapPackets.decode(body);
                    eq(got.mapId(),20+i);eq(got.locked(),true);eq((int)got.scale(),1);
                    eq(Arrays.equals(got.patch().orElseThrow().colors(),COLORS),true);
                    if(i==2)woodland=got;
                    out.add(HexFormat.of().formatHex(body));
                }
                eq(a.tick().size(),0);
            }

            // Native holder identity is (item kind, map ID), although the
            // actual MapData and recipient update sequence is shared by map ID.
            try(var a=new Person(world,owner,players,2,"a",List.of(map(1,7,false)));
                var b=new Person(world,owner,players,3,"b",List.of(map(2,7,false)));
                var c=new Person(world,owner,players,4,"c",List.of(map(1,7,false)))){
                for(int i=0;i<8;i++){
                    a.at(3+i*5,0,90,i);b.at(-5,-8-i*4,45,i);c.at(7,10+i*3,-90,i);
                    if(i==2)b.set(0,map(1,7,false));
                    if(i==3)a.set(0,map(2,7,false));
                    if(i==4)c.set(0,null);
                    if(i==5)c.set(0,map(1,7,false));
                    if(i==6)a.set(1,map(1,7,false));
                    if(i==7){a.set(0,null);a.set(1,null);a.offhand(map(1,7,false));}
                    for(var player:List.of(a,b,c)){
                        var packets=player.tick();eq(packets.size()<=1,true);
                        out.add(i+" "+player.name+" "+(packets.isEmpty()?"-":HexFormat.of().formatHex(packets.getFirst())));
                    }
                }
            }
            // A variant cannot borrow a physically saved target receipt of
            // another item kind even with identical map ID and coordinates.
            try(var denied=new Person(world,owner,players,5,"denied",List.of(map(1,8,true)))){
                var original=map(1,8,true);var changed=map(2,8,true);
                eq(denied.inventory.savedExplorerTarget(StockLockedMapDelivery.explorerTarget(original)),true);
                eq(denied.inventory.savedExplorerTarget(StockLockedMapDelivery.explorerTarget(changed)),false);
                denied.set(0,changed);eq(denied.tick().size(),0);
                denied.set(0,original);eq(denied.tick().size(),0);
            }
            // The actual physical loose variant path authorizes the same
            // exact item+ID+target only after successful real inventory pickup.
            var chunk=new ChunkPos(0,0);var item=map(2,9,true);
            var store=new ItemEntityAnvil(root.resolve("variant-drop"));
            var dropped=new CompoundTag(Map.of("id",new StringTag("minecraft:item"),
                    "UUID",LiveItemEntities.uuidTag(new UUID(2026,9)),
                    "Pos",new ListTag(6,List.of(new DoubleTag(.5),new DoubleTag(64),new DoubleTag(.5))),
                    "Motion",new ListTag(6,List.of(new DoubleTag(0),new DoubleTag(0),new DoubleTag(0))),
                    "Health",new ShortTag((short)5),"Age",new ShortTag((short)0),
                    "PickupDelay",new ShortTag((short)0),"Item",StockItemData.toSavedPlay(item)));
            store.initializeIfAbsent(chunk,List.of(dropped),1,()->{});
            var ids=new java.util.concurrent.atomic.AtomicInteger(400);
            var live=new LiveItemEntities(new LiveFixedFrameSignalsTest.Space(),store,ids::incrementAndGet,
                    ()->{throw new AssertionError("saved physical UUID");});
            live.activate(chunk);
            try(var collector=new Person(world,owner,players,6,"collector",List.of())){
                collector.inventory.ingress().attach();
                var exact=StockLockedMapDelivery.explorerTarget(item);
                eq(collector.inventory.savedExplorerTarget(exact),false);
                eq(PreparedWorldPlay.collectItems(live,new UUID(2026,30),500,
                        new calcite.game.Aabb(-1,63,-1,2,66,2),collector.inventory).size(),1);
                eq(collector.inventory.savedExplorerTarget(exact),true);
                eq(collector.inventory.savedExplorerTarget(StockLockedMapDelivery.explorerTarget(map(1,9,true))),false);
                var received=collector.tick();eq(received.size(),1);
                // Same raster/decorations as the direct native-checked
                // woodland variant above, only the legitimate physical ID differs.
                var expected=new PlayMapPackets.Update(9,woodland.scale(),woodland.locked(),woodland.decorations(),woodland.patch()).encode();
                eq(Arrays.equals(received.getFirst(),expected),true);
                live.flush(2,()->{});eq(store.read(chunk).entities().size(),0);
            }
            eq(ScalarItemStacks.stockFilledMap("minecraft:map"),false);
            var bogus=new Stack(StockItemData.id("minecraft:paper"),1,List.of(new Change(Component.MAP_ID,new NumberValue(8)),
                    new Change(Component.MAP_DECORATIONS,new MapMarks(Map.of("+",TARGET)))));
            reject(()->ITEMS.stockMapCodec().write(new PacketWriter(),bogus));
        }
        for(var e:originals.entrySet())eq(Arrays.equals(e.getValue(),Files.readAllBytes(e.getKey())),true);
        return String.join("\n",out)+"\n";
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-map-variant-carriers");
        try{
            var out=exercise(root);
            if(args.length>0&&args[0].equals("--native-table"))System.out.print(out);
            else{
                eq(HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                        .digest(out.getBytes(java.nio.charset.StandardCharsets.UTF_8))),"72d6bc593b9d3480cb38e837a159028d81a15d7c27e7875e3f737cc9922460a0");
                System.out.println("17 native MapItem variants, exact saved named target item identity, shared map ID holders and variant changes; physical source maps unchanged");
            }
        }finally{try(var files=Files.walk(root)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
