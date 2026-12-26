package calcite.runtime;

import calcite.game.*;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockItemOrnaments.Mark;
import calcite.wire.StockItemOrnaments.MapMarks;
import calcite.world.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.nio.file.*;
import java.io.IOException;

public final class StockExplorerMapPickupOwnerTest {
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final Vec3 POSITION=new Vec3(.5,64,.5),ZERO=new Vec3(0,0,0);
    private static final Aabb CONTACT=new Aabb(-1,63,-1,2,66,2);
    private static final Mark MARK=new Mark("minecraft:mansion",15,20,180);
    private static final byte[] COLORS=new byte[128*128];
    static{for(int i=0;i<COLORS.length;i++)COLORS[i]=(byte)(i*73+11);}
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static void stackEq(Stack actual,Stack expected){
        eq(actual.item(),expected.item());eq(actual.count(),expected.count());eq(new HashSet<>(actual.patch()),new HashSet<>(expected.patch()));
    }
    private static Stack map(int id,int count){
        return new Stack(StockItemData.id("minecraft:filled_map"),count,List.of(new Change(Component.MAP_ID,new NumberValue(id)),
                new Change(Component.MAP_DECORATIONS,new MapMarks(Map.of("+",MARK)))));
    }
    private static final Stack STONE=new Stack(StockItemData.id("minecraft:stone"),64,List.of());
    private static final class Space implements LiveItemEntities.World,ExperienceOrb.World{
        public boolean available(ChunkPos p){return p.equals(CENTER);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){throw new AssertionError("no tick needed");}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return 0;}
        public List<BodyKinematics.Contact> blocks(Aabb b){return List.of();}
    }
    private static CompoundTag row(int id,int count)throws Exception{
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:item"));f.put("UUID",LiveItemEntities.uuidTag(new UUID(2026,id)));
        f.put("Pos",new ListTag(6,List.of(new DoubleTag(.5),new DoubleTag(64),new DoubleTag(.5))));
        f.put("Motion",new ListTag(6,List.of(new DoubleTag(0),new DoubleTag(0),new DoubleTag(0))));
        f.put("Health",new ShortTag((short)5));f.put("Age",new ShortTag((short)0));f.put("PickupDelay",new ShortTag((short)0));
        f.put("Item",StockItemData.toSavedPlay(map(id,count)));return new CompoundTag(f);
    }
    private static void mapFile(Path path)throws IOException{
        Files.createDirectories(path.getParent());
        var d=new StockMapScaling.MapData("minecraft:overworld",0,0,0,false,false,true,
                new StockMapScaling.SavedContents(new ByteArrayTag(COLORS),null,null,null));
        Files.write(path,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new NbtCodec.Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(calcite.wire.MinecraftProtocol.DATA_VERSION),"data",d.packedData()))))));
    }
    private static StockPlayInventoryOwner owner()throws Exception{
        var o=new StockPlayInventoryOwner(null,0,()->true);o.ingress().attach();return o;
    }
    private static String send(StockMapScaling maps,StockPlayInventoryOwner inv,int id)throws Exception{
        var out=new ArrayList<byte[]>();try(var carrier=maps.carrier(inv,()->true,
                ()->new StockLockedMapDelivery.Pose("collector","minecraft:overworld",0,0,0,false))){
            carrier.tick(group->{out.addAll(group);return true;});
        }
        if(out.isEmpty())return "-";
        eq(out.size(),1);
        var decoded=calcite.wire.PlayMapPackets.decode(out.getFirst());eq(decoded.mapId(),id);
        return HexFormat.of().formatHex(out.getFirst());
    }
    private static LiveItemEntities entities(ItemEntityAnvil store)throws Exception{
        var ids=new AtomicInteger(400);return new LiveItemEntities(new Space(),store,ids::incrementAndGet,()->new UUID(2000,ids.get()));
    }
    private static String exercise(Path root)throws Exception{
        SavedWorldStartTest.setUp(root);var folder=root.resolve("data/minecraft/maps");
        var before=new HashMap<Path,byte[]>();
        for(int id=10;id<=13;id++){var path=folder.resolve(id+".dat");mapFile(path);before.put(path,Files.readAllBytes(path));}
        var output=new ArrayList<String>();
        try(var world=SavedWorldStart.open(root)){
            var maps=world.stockMapScaling();
            // Actual collection and inventory notification path, on physical saved rows.
            for(int id=10;id<=12;id++){
                var store=new ItemEntityAnvil(root.resolve("items-"+id));int count=id==11?2:1;
                store.initializeIfAbsent(CENTER,List.of(row(id,count)),1,()->{});
                var live=entities(store);var inv=owner();
                live.activate(CENTER);
                var target=StockLockedMapDelivery.explorerTarget(map(id,1));
                eq(inv.savedExplorerTarget(target),false);
                if(id!=10){
                    for(int i=0;i<PlayerInventory.SLOTS;i++)inv.inventory().setSlot(i,0,STONE);
                    if(id==11)inv.inventory().setSlot(0,0,map(id,63));
                }
                var changes=PreparedWorldPlay.collectItems(live,new UUID(77,id),500,CONTACT,inv);
                if(id==10||id==11){
                    int remaining=live.views().isEmpty()?0:live.views().getFirst().stack().count();
                    eq(remaining,id==10?0:1);eq(changes.size(),id==10?1:0);
                    stackEq(inv.inventory().slot(0,0),map(id,id==10?1:64));eq(inv.savedExplorerTarget(target),true);
                    output.add(remaining+" "+(changes.size()==1));
                    output.add(send(maps,inv,id));
                    live.flush(2,()->{});
                    var saved=new ItemEntityAnvil(root.resolve("items-"+id)).read(CENTER);
                    eq(saved.entities().size(),id==10?0:1);
                    if(id==11)stackEq(StockItemData.fromSavedPlay((CompoundTag)saved.entities().getFirst().children().get("Item")).stack(),map(id,1));
                }else{
                    eq(changes.size(),0);eq(inv.savedExplorerTarget(target),false);eq(live.views().getFirst().stack().count(),1);
                    inv.inventory().setSlot(0,0,map(id,1)); // no collection receipt
                    eq(send(maps,inv,id),"-");
                }
            }
            // A fresh runtime-created entity is not a saved-load receipt.
            var inv=owner();var live=entities(new ItemEntityAnvil(root.resolve("new-item")));
            var fresh=map(13,1);live.drop(null,fresh,POSITION,ZERO,0).orElseThrow();
            eq(PreparedWorldPlay.collectItems(live,new UUID(77,13),500,CONTACT,inv).size(),1);
            stackEq(inv.inventory().slot(0,0),fresh);
            eq(inv.savedExplorerTarget(StockLockedMapDelivery.explorerTarget(fresh)),false);
            eq(send(maps,inv,13),"-");
        }
        for(var e:before.entrySet())eq(Arrays.equals(e.getValue(),Files.readAllBytes(e.getKey())),true);
        return String.join("\n",output)+"\n";
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-explorer-pickup");
        try{
            var out=exercise(root);
            if(args.length==1&&args[0].equals("--native-table"))System.out.print(out);
            else {
                var sha=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                        .digest(out.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                eq(sha,"acb359eeabc791e2d70b8baad59ec341b2853a1c41a04dc7f6977ee74da26459");
                System.out.println("physical loaded explorer acquisitions: full/partial, retained item remainder, failed insertion and fresh runtime drop refusal, actual map publication");
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
