package calcite.runtime;

import calcite.game.*;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayContainerPackets;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockItemOrnaments.Mark;
import calcite.wire.StockItemOrnaments.MapMarks;
import calcite.world.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.nio.file.*;
import java.time.Clock;
import java.io.IOException;

public final class StockExplorerMapTossOwnerTest {
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final Vec3 POS=new Vec3(.5,64,.5),ZERO=new Vec3(0,0,0);
    private static final Aabb CONTACT=new Aabb(-1,63,-1,2,66,2);
    private static final Mark MARK=new Mark("minecraft:mansion",15,20,180);
    private static final byte[] COLORS=new byte[128*128];
    static{for(int i=0;i<COLORS.length;i++)COLORS[i]=(byte)(i*73+11);}
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static Stack map(int id,int count,Mark mark){
        return new Stack(StockItemData.id("minecraft:filled_map"),count,List.of(new Change(Component.MAP_ID,new NumberValue(id)),
                new Change(Component.MAP_DECORATIONS,new MapMarks(Map.of("+",mark)))));
    }
    private static Stack map(int id,int count){return map(id,count,MARK);}
    private static void stackEq(Stack actual,Stack expected){
        eq(actual.item(),expected.item());eq(actual.count(),expected.count());eq(new HashSet<>(actual.patch()),new HashSet<>(expected.patch()));
    }
    private static final class Space implements LiveItemEntities.World,ExperienceOrb.World{
        public boolean available(ChunkPos p){return p.equals(CENTER);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,ZERO,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return 0;}
        public List<BodyKinematics.Contact> blocks(Aabb b){return List.of();}
    }
    private static void mapFile(Path path)throws IOException{
        Files.createDirectories(path.getParent());
        var d=new StockMapScaling.MapData("minecraft:overworld",0,0,0,false,false,true,
                new StockMapScaling.SavedContents(new ByteArrayTag(COLORS),null,null,null));
        Files.write(path,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new NbtCodec.Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(calcite.wire.MinecraftProtocol.DATA_VERSION),"data",d.packedData()))))));
    }
    private static StockPlayInventoryOwner source(PlayerSaveFiles files,UUID id,Stack saved)throws Exception{
        var inv=new PlayerInventory<Stack>();inv.setSlot(0,0,saved);
        files.save(id,StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION))),inv,0));
        var o=new StockPlayInventoryOwner(files.load(id).orElseThrow().data(),0,()->true,null,null,files.stockInventory());
        o.ingress().attach();return o;
    }
    private static void click(StockPlayInventoryOwner owner,int slot,int button,PlayContainerPackets.Input input)throws Exception{
        var items=ScalarItemStacks.builtin();var body=PlayContainerPackets.writeClick(
                new PlayContainerPackets.Header(0,1,(short)slot,(byte)button,input.ordinal()),
                new PlayContainerPackets.Predictions(Map.of(),PlayContainerPackets.HashedStack.EMPTY),
                new PlayContainerPackets.Bounds(items.itemCount(),items.componentCount()));
        owner.ingress().receive(PlayContainerPackets.CLICK_ID,body,ignored->{});
    }
    private static String send(StockMapScaling maps,StockPlayInventoryOwner inv,int id)throws Exception{
        var out=new ArrayList<byte[]>();try(var carrier=maps.carrier(inv,()->true,
                ()->new StockLockedMapDelivery.Pose("collector","minecraft:overworld",0,0,0,false))){
            carrier.tick(group->{out.addAll(group);return true;});
        }
        if(out.isEmpty())return "-";
        eq(out.size(),1);eq(calcite.wire.PlayMapPackets.decode(out.getFirst()).mapId(),id);
        return HexFormat.of().formatHex(out.getFirst());
    }
    private static String exercise(Path root)throws Exception{
        SavedWorldStartTest.setUp(root);var folder=root.resolve("data/minecraft/maps");
        var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        var before=new HashMap<Path,byte[]>();
        for(int id=20;id<=23;id++){var path=folder.resolve(id+".dat");mapFile(path);before.put(path,Files.readAllBytes(path));}
        var out=new ArrayList<String>();
        try(var world=SavedWorldStart.open(root)){
            var maps=world.stockMapScaling();
            for(int id=20;id<=23;id++){
                var uuid=new UUID(2026,id);var source=source(files,uuid,map(id,id<22?2:1));
                var storePath=root.resolve("toss-"+id);var store=new ItemEntityAnvil(storePath);
                var ids=new AtomicInteger(400);
                var live=new LiveItemEntities(new Space(),store,ids::incrementAndGet,()->new UUID(3000,ids.get()));
                var noChunk=new java.util.concurrent.atomic.AtomicBoolean(true);
                var toss=new LiveItemTransfers(live,uuid,()->new LiveItemTransfers.Toss(noChunk.get()?new Vec3(80,64,80):POS,ZERO));
                source.withItemTransfers(()->toss);
                eq(source.dropHeld(false),false);eq(live.views().size(),0); // rejected destination retains source
                noChunk.set(false);
                if(id==20)eq(source.dropHeld(false),true);
                else if(id==21)click(source,36,1,PlayContainerPackets.Input.THROW);
                else if(id==22){
                    click(source,36,0,PlayContainerPackets.Input.PICKUP);
                    click(source,-999,0,PlayContainerPackets.Input.PICKUP);
                }else{
                    // Exact ID does not grant changed coordinates after admission.
                    source.inventory().setSlot(0,0,map(id,1,new Mark("minecraft:mansion",16,20,180)));
                    click(source,36,1,PlayContainerPackets.Input.THROW);
                }
                int remain=id==20?1:0,taken=id==21?2:1;
                if(remain==0)eq(source.held(),null);else stackEq(source.held(),map(id,remain));
                eq(live.views().size(),1);eq(live.views().getFirst().stack().count(),taken);
                var collector=new StockPlayInventoryOwner(null,0,()->true);collector.ingress().attach();
                var target=StockLockedMapDelivery.explorerTarget(live.views().getFirst().stack());
                var peer=new UUID(777,id);
                eq(collector.savedExplorerTarget(target),false);
                eq(PreparedWorldPlay.collectItems(live,peer,500,CONTACT,collector).size(),0);
                for(int i=0;i<40;i++)live.tick(List.of(CENTER),i,2);
                eq(PreparedWorldPlay.collectItems(live,peer,500,CONTACT,collector).size(),1);
                eq(live.views().size(),0);
                eq(collector.inventory().slot(0,0).count(),taken);
                eq(collector.savedExplorerTarget(target),id!=23);
                if(id<23){out.add(remain+" "+taken);out.add(send(maps,collector,id));}
                else eq(send(maps,collector,id),"-");
                live.flush(80,()->{});eq(new ItemEntityAnvil(storePath).read(CENTER).entities().size(),0);
            }
        }
        for(var e:before.entrySet())eq(Arrays.equals(e.getValue(),Files.readAllBytes(e.getKey())),true);
        return String.join("\n",out)+"\n";
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-explorer-toss");
        try{
            var out=exercise(root);
            if(args.length==1&&args[0].equals("--native-table"))System.out.print(out);
            else {
                var sha=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                        .digest(out.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                eq(sha,"34e729a8471c8c0039475c451508f4a8a1c20f80d97331de18896bb5f679e9cb");
                System.out.println("saved explorer source: held, explicit slot and cursor toss; actual pickup delay and receiving owner; changed target/refused destination excluded; cold sidecars empty");
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
