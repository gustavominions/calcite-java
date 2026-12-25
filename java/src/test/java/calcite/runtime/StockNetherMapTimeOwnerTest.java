package calcite.runtime;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayMapPackets;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.nio.file.*;
import java.io.IOException;

public final class StockNetherMapTimeOwnerTest {
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static Stack map(int id){return new Stack(StockItemData.id("minecraft:filled_map"),1,List.of(new Change(Component.MAP_ID,new NumberValue(id))));}
    private static final byte[] COLORS=new byte[128*128];
    static{for(int i=0;i<COLORS.length;i++)COLORS[i]=(byte)(i*73+11);}
    private static final long[] TIME={0,1,9,10,19,20,-1,-9,-10,-19,-20,21474836470L,21474836480L,-21474836480L,-21474836490L,Long.MAX_VALUE,Long.MIN_VALUE};
    private static void write(Path path,Tag data)throws IOException{
        Files.createDirectories(path.getParent());
        byte[] image=NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of("DataVersion",new IntTag(calcite.wire.MinecraftProtocol.DATA_VERSION),"data",data))));
        Files.write(path,AnvilCompression.GZIP.compress(image));
    }
    private static final StockMapScaling.MapData SOURCE=new StockMapScaling.MapData("minecraft:the_nether",0,0,0,true,true,true,
            new StockMapScaling.SavedContents(new ByteArrayTag(COLORS),null,null,null));
    private record Player(StockPlayInventoryOwner inventory,StockLockedMapDelivery.Carrier receipt,AtomicReference<StockLockedMapDelivery.Pose> pose,String name){
        void set(int id){inventory.inventory().setSlot(0,0,map(id));}
        void location(double x,double z,float yaw,boolean nether,boolean hidden,OptionalLong time){
            pose.set(new StockLockedMapDelivery.Pose(name,nether?"minecraft:the_nether":"minecraft:overworld",x,z,yaw,hidden,time));
        }
    }
    private static Player player(StockMapScaling owner,String name)throws Exception{
        var inventory=new StockPlayInventoryOwner(null,0,()->true);
        var pose=new AtomicReference<>(new StockLockedMapDelivery.Pose(name,"minecraft:the_nether",0,0,0,false));
        return new Player(inventory,owner.carrier(inventory,()->true,pose::get),pose,name);
    }
    private static String send(Player p,int id)throws Exception{
        var out=new ArrayList<byte[]>();
        p.receipt.tick(group->{out.addAll(group);return true;});
        if(out.isEmpty())return "-";
        eq(out.size(),1);var packet=PlayMapPackets.decode(out.getFirst());
        eq(packet.mapId(),id);eq(packet.locked(),true);eq(packet.scale(),(byte)0);
        if(packet.patch().isPresent())eq(packet.patch().get(),new PlayMapPackets.ColorPatch(0,0,128,128,COLORS));
        return HexFormat.of().formatHex(out.getFirst());
    }
    private static TicketedStockWorld.Spec spec(Path root,AtomicBoolean normal)throws Exception{
        Tag top;
        try(var raw=Files.newInputStream(root.resolve("data/minecraft/world_gen_settings.dat"))){
            top=NbtCodec.readCompressedNamed(raw,NbtCodec.DEFAULT_LIMITS).tag();
        }
        var settings=(CompoundTag)((CompoundTag)top).children().get("data");
        return new TicketedStockWorld.Spec("minecraft:overworld",settings,SavedChunkTicks.stockOwner(),
                pos->{throw new AssertionError("map time requested generation "+pos);},
                owner->new TicketedStockSimulation.Hooks(){
                    public void block(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError();}
                    public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError();}
                    public void save(calcite.game.BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t){}
                },2,2,true,1,1,normal::get,t->{});
    }
    private static String exercise(Path root)throws Exception{
        SavedWorldStartTest.setUp(root);
        var folder=root.resolve("data/minecraft/maps");
        write(folder.resolve("7.dat"),SOURCE.packedData());write(folder.resolve("8.dat"),SOURCE.packedData());
        for(int i=0;i<TIME.length;i++)write(folder.resolve((100+i)+".dat"),SOURCE.packedData());
        write(folder.resolve("900.dat"),SOURCE.packedData());
        var originals=new LinkedHashMap<Path,byte[]>();
        try(var files=Files.list(folder)){for(var p:files.toList())if(p.getFileName().toString().endsWith(".dat")) originals.put(p,Files.readAllBytes(p));}
        var out=new ArrayList<String>();
        var normal=new AtomicBoolean(true);
        try(var world=SavedWorldStart.open(root);var live=new TicketedStockWorld.MultiDimension(world,List.of(spec(root,normal)))){
            eq(live.authoritativeGameTime(),OptionalLong.of(world.metadata().time()));eq(world.metadata().time(),12345L);
            var owner=world.stockMapScaling();var a=player(owner,"p1");var b=player(owner,"p2");
            a.set(7);
            long[] expected={12345,12346,12347,12347,12347,12348,12349,12350,12351,12352,12353,12354,12355,12356,12357,12358,12359,12360};
            for(int i=0;i<expected.length;i++){
                if(i!=0){normal.set(i!=3&&i!=4);live.tick();}
                eq(live.authoritativeGameTime(),OptionalLong.of(expected[i]));
                a.location(5,6,123,true,false,live.authoritativeGameTime());
                out.add(send(a,7));
            }
            a.set(8);b.set(8);
            for(int i=0;i<24;i++){
                long time=(long)i*199-900;
                // An intentionally different other-holder receipt proves the spin
                // uses the ticking carrier's clock, as native framed map data does.
                long first=i%2==0?time:time+99999, second=i%2==0?time+99999:time;
                a.location(5,6,135,i<5,false,OptionalLong.of(first));
                b.location(i*20.,-11.75,-95,true,i>=14&&i<18,OptionalLong.of(second));
                out.add(send(i%2==0?a:b,8));
            }
            b.receipt.close();
            for(int i=0;i<TIME.length;i++){
                int id=100+i;a.set(id);a.location(5,6,123,true,false,OptionalLong.of(TIME[i]));out.add(send(a,id));
            }
            // An admitted map without an actual game_time receipt is not eligible.
            a.set(900);a.location(5,6,123,true,false,OptionalLong.empty());eq(send(a,900),"-");
            a.receipt.close();
        }
        for(var e:originals.entrySet())eq(Arrays.equals(e.getValue(),Files.readAllBytes(e.getKey())),true);
        return String.join("\n",out)+"\n";
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-nether-map-time");
        try{
            String table=exercise(root);
            if(args.length==1&&args[0].equals("--native-table"))System.out.print(table);
            else {
                String sha=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                        .digest(table.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                eq(sha,"58f5b0ad3633671c520e3190833d3d74f1a8c12b86d2e1d8e53b68e1ee496d7b");
                System.out.println("stock Nether map tracking: authoritative saved game time, paused ticks, ticking carrier dimension, wrapped time arithmetic and own delivery");
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
