package calcite.runtime;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayMapPackets;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.nio.file.*;
import java.io.IOException;

public final class StockSavedMapDecorationOwnerTest {
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static Stack map(int id){return new Stack(StockItemData.id("minecraft:filled_map"),1,List.of(new Change(Component.MAP_ID,new NumberValue(id))));}
    private static final byte[] COLORS=new byte[128*128];
    static{for(int i=0;i<COLORS.length;i++)COLORS[i]=(byte)(i*73+11);}
    private static void write(Path path,Tag data)throws IOException{
        Files.createDirectories(path.getParent());
        byte[] image=NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of("DataVersion",new IntTag(calcite.wire.MinecraftProtocol.DATA_VERSION),"data",data))));
        Files.write(path,AnvilCompression.GZIP.compress(image));
    }
    private static CompoundTag banner(int x,int y,int z,String color,String name){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("pos",new IntArrayTag(new int[]{x,y,z}));
        if(color!=null)fields.put("color",new StringTag(color));
        if(name!=null)fields.put("name",new StringTag(name));
        return new CompoundTag(fields);
    }
    private static CompoundTag frame(int x,int y,int z,int rotation,int entity){
        return new CompoundTag(Map.of("pos",new IntArrayTag(new int[]{x,y,z}),"rotation",new IntTag(rotation),"entity_id",new IntTag(entity)));
    }
    private static StockMapScaling.MapData data(String dim,boolean tracking,boolean unlimited){
        var banners=new ArrayList<Tag>();
        for(int i=0;i<16;i++)banners.add(banner(i*8-64,64,7,DyeColor.values()[i].saved(),"label "+i));
        banners.add(banner(-64,64,7,"red","Nørth 🧭"));
        banners.add(banner(126,70,126,null,null));banners.add(banner(127,64,90,null,null));banners.add(banner(-600,64,-600,"pink",null));
        var frames=new ArrayList<Tag>();
        for(int i=0;i<6;i++)frames.add(frame(i*12-5,60,i*14-20,i*90-180,10+i));
        frames.add(frame(-64,60,4,-95,10));frames.add(frame(900,60,900,270,21));
        return new StockMapScaling.MapData(dim,0,0,1,tracking,unlimited,true,
                new StockMapScaling.SavedContents(new ByteArrayTag(COLORS),new ListTag(10,banners),new ListTag(10,frames),null));
    }
    private record Player(StockPlayInventoryOwner inventory,StockLockedMapDelivery.Carrier receipt,AtomicReference<StockLockedMapDelivery.Pose> pose,String name){
        void set(int id){inventory.inventory().setSlot(0,0,map(id));}
        void location(String dim,double x,double z,long time){
            pose.set(new StockLockedMapDelivery.Pose(name,dim,x,z,135F,false,OptionalLong.of(time)));
        }
    }
    private static Player player(StockMapScaling owner,String name)throws Exception{
        var inventory=new StockPlayInventoryOwner(null,0,()->true);
        var pose=new AtomicReference<>(new StockLockedMapDelivery.Pose(name,"minecraft:overworld",0,0,0,false));
        return new Player(inventory,owner.carrier(inventory,()->true,pose::get),pose,name);
    }
    private static String send(Player p,int id)throws Exception{
        var out=new ArrayList<byte[]>();
        p.receipt.tick(group->{out.addAll(group);return true;});
        if(out.isEmpty())return "-";
        eq(out.size(),1);var packet=PlayMapPackets.decode(out.getFirst());
        eq(packet.mapId(),id);eq(packet.locked(),true);eq(packet.scale(),(byte)1);
        if(packet.patch().isPresent())eq(packet.patch().get(),new PlayMapPackets.ColorPatch(0,0,128,128,COLORS));
        return HexFormat.of().formatHex(out.getFirst());
    }
    private static String exercise(Path root)throws Exception{
        SavedWorldStartTest.setUp(root);
        var folder=root.resolve("data/minecraft/maps");
        write(folder.resolve("7.dat"),data("minecraft:overworld",false,false).packedData());
        write(folder.resolve("8.dat"),data("minecraft:the_nether",true,true).packedData());
        write(folder.resolve("9.dat"),data("minecraft:the_end",false,true).packedData());
        var bad=new LinkedHashMap<>(data("minecraft:overworld",false,true).packedData().children());
        bad.put("frames",new ListTag(10,List.of(new CompoundTag(Map.of("entity_id",new IntTag(11))))));
        write(folder.resolve("10.dat"),new CompoundTag(bad));
        var oversized=new LinkedHashMap<>(data("minecraft:overworld",false,true).packedData().children());
        oversized.put("banners",new ListTag(10,Collections.nCopies(257,banner(0,64,0,null,null))));
        write(folder.resolve("11.dat"),new CompoundTag(oversized));
        var originals=new HashMap<Path,byte[]>();
        try(var list=Files.list(folder)){for(var f:list.toList())originals.put(f,Files.readAllBytes(f));}
        var out=new ArrayList<String>();
        try(var world=SavedWorldStart.open(root)){
            var owner=world.stockMapScaling();var a=player(owner,"p1");var b=player(owner,"p2");var outsider=player(owner,"not carrying");
            a.set(7);a.location("minecraft:overworld",10,5,300);out.add(send(a,7));a.location("minecraft:overworld",10,5,301);out.add(send(a,7));
            a.set(8);b.set(8);
            for(int i=0;i<30;i++){
                long time=(long)i*19+700;
                a.location("minecraft:the_nether",i*8.5-40,16,time);b.location("minecraft:the_nether",-13.5,i*9.-20,time);
                out.add(send(i%2==0?a:b,8));eq(send(outsider,8),"-");
            }
            b.set(9);b.location("minecraft:overworld",10,5,-541);out.add(send(b,9));
            a.set(10);var partial=send(a,10);eq(partial.equals("-"),false);
            // Native partial omits the unreadable frame but preserves banners and colors.
            eq(PlayMapPackets.decode(HexFormat.of().parseHex(partial)).decorations().orElseThrow().size(),19);
            a.set(11);eq(send(a,11),"-");
            a.receipt.close();b.receipt.close();outsider.receipt.close();
        }
        for(var e:originals.entrySet())eq(Arrays.equals(e.getValue(),Files.readAllBytes(e.getKey())),true);
        return String.join("\n",out)+"\n";
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-saved-map-decorations");
        try{
            String table=exercise(root);
            if(args.length==1&&args[0].equals("--native-table"))System.out.print(table);
            else{
                String sha=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                        .digest(table.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                eq(sha,"8e56016ecfc60fce4ec913f7df9a9f2b55108ff41f26cd2a4b7bc23e9eb7e061");
                System.out.println("stock saved map banners and frames: initial ordered icons, all dyes, duplicate keys, range, Nether stored yaw, names and own recipient");
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
