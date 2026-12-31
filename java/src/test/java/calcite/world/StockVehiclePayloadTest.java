package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Actual native ordinary vehicle own-data read/save and physical read-only sidecars. */
public final class StockVehiclePayloadTest {
    private static final ChunkPos COL=new ChunkPos(-2,4);
    private static final HexFormat HEX=HexFormat.of();
    private record Cut(CompoundTag raw,byte[] own,int offset,int fuel,long pushX,long pushZ,String table,long seed,int slots,int occupied){}
    private record Source(int kind,int mode,Cut original,Cut cold){}
    private static final String[] TYPES={"minecart","chest_minecart","furnace_minecart","oak_chest_boat","spruce_chest_boat","birch_chest_boat",
            "jungle_chest_boat","acacia_chest_boat","cherry_chest_boat","dark_oak_chest_boat","pale_oak_chest_boat","mangrove_chest_boat","poplar_chest_boat","bamboo_chest_raft"};
    private static final String[] OPAQUE={"minecraft:hopper_minecart","minecraft:command_block_minecart","minecraft:spawner_minecart","minecraft:tnt_minecart","minecraft:oak_boat","example:opaque"};
    private static void eq(Object a,Object b,String note){if(!Objects.equals(a,b))throw new AssertionError(note+": "+a+" != "+b);}
    private static void bytes(byte[] a,byte[] b,String note)throws IOException{
        if(!Arrays.equals(a,b))throw new AssertionError(note+"\nactual "+NbtCodec.readNamed(a,NbtCodec.DEFAULT_LIMITS).tag()+
                "\nexpected "+NbtCodec.readNamed(b,NbtCodec.DEFAULT_LIMITS).tag()+"\nencoded diff at "+Arrays.mismatch(a,b));
    }
    private static byte[] encoded(Tag t)throws IOException{return NbtCodec.writeNamed(new Named("",t));}
    private static CompoundTag compound(byte[] b)throws IOException{return (CompoundTag)NbtCodec.readNamed(b,NbtCodec.DEFAULT_LIMITS).tag();}
    private static Cut cut(String[]s,int raw,int own,int at)throws IOException{
        String table=s[at+4].equals("-")?null:((StringTag)NbtCodec.readNamed(HEX.parseHex(s[at+4]),NbtCodec.DEFAULT_LIMITS).tag()).value();
        return new Cut(compound(HEX.parseHex(s[raw])),HEX.parseHex(s[own]),Integer.parseInt(s[at]),Integer.parseInt(s[at+1]),
                Long.parseUnsignedLong(s[at+2]),Long.parseUnsignedLong(s[at+3]),table,Long.parseLong(s[at+5]),Integer.parseInt(s[at+6]),Integer.parseInt(s[at+7]));
    }
    private static List<Source> sources()throws IOException{
        var out=new ArrayList<Source>();
        try(var in=Objects.requireNonNull(StockVehiclePayloadTest.class.getResourceAsStream("/calcite/runtime/stock-vehicle-payload-source.tsv"));
            var r=new BufferedReader(new InputStreamReader(in,StandardCharsets.US_ASCII))){
            for(String line;(line=r.readLine())!=null;){var s=line.split(" ");eq(s.length,22,"native rows");
                out.add(new Source(Integer.parseInt(s[0]),Integer.parseInt(s[1]),cut(s,2,3,6),cut(s,4,5,14)));}
        }
        return List.copyOf(out);
    }
    private static void compare(StockVehiclePayload view,Source source,Cut nativeCut,int row,String phase)throws IOException{
        String note=source.kind+"/"+source.mode+"/"+phase;
        eq(view.row(),row,note+" physical root ordinal");eq(view.type(),"minecraft:"+TYPES[source.kind],note+" ordinary kind");
        var kind=source.kind<3?StockVehiclePayload.Kind.values()[source.kind]:StockVehiclePayload.Kind.CHEST_BOAT;
        eq(view.kind(),kind,note+" source kind");
        boolean cart=source.kind<3;eq(view.cart().isPresent(),cart,note+" raw cart fields only");
        var saved=compound(nativeCut.own);
        if(cart){var c=view.cart().orElseThrow();eq(c.displayOffset(),nativeCut.offset,note+" native offset/default");eq(c.fuel(),nativeCut.fuel,note+" native fuel short");
            eq(Double.doubleToLongBits(c.pushX()),nativeCut.pushX,note+" actual native raw PushX");eq(Double.doubleToLongBits(c.pushZ()),nativeCut.pushZ,note+" native raw PushZ");
            eq(c.unresolvedDisplay(),Optional.ofNullable(nativeCut.raw.children().get("DisplayState")),note+" unresolved display raw");
            eq(c.flipped(),((ByteTag)saved.children().get("FlippedRotation")).value()!=0,note+" native flipped");
            eq(c.savedHasTicked(),((ByteTag)saved.children().get("HasTicked")).value()!=0,note+" raw HasTicked");}
        eq(view.loadedLootSeed(),nativeCut.seed,note+" native loaded seed, no loot generation");
        eq(view.pendingLoot(),nativeCut.table==null?Optional.empty():Optional.of(new StockVehiclePayload.PendingLoot(nativeCut.table,nativeCut.seed)),note+" inert pending loot descriptor");
        eq(view.unresolvedCargo().size(),nativeCut.slots,note+" actual native slot count");
        eq((int)view.unresolvedCargo().stream().filter(Optional::isPresent).count(),nativeCut.occupied,note+" native occupied slot count");
        var expected=new ArrayList<Optional<CompoundTag>>();for(int i=0;i<nativeCut.slots;i++)expected.add(Optional.empty());
        if(saved.children().get("Items") instanceof ListTag list)for(var t:list.elements()){
            var fields=new LinkedHashMap<>(((CompoundTag)t).children());int slot=Byte.toUnsignedInt(((ByteTag)fields.remove("Slot")).value());expected.set(slot,Optional.of(new CompoundTag(fields)));
        }
        eq(view.unresolvedCargo(),expected,note+" exact unresolved selected raw stack records");
        bytes(encoded(view.savedOwn()),nativeCut.own,note+" actual canonical native own bytes");
    }
    private static void physical(Path dir,List<Source> sources,boolean cold)throws Exception{
        var roots=new ArrayList<CompoundTag>();var ordinals=new ArrayList<Integer>();
        for(var id:OPAQUE)roots.add(new CompoundTag(Map.of("id",new StringTag(id),"opaque",new IntTag(19))));
        for(var s:sources){if(s.kind!=0&&s.mode==0)roots.add(new CompoundTag(Map.of("id",new StringTag("example:opaque_local"),"retain",new IntTag(s.kind))));
            ordinals.add(roots.size());roots.add((cold?s.cold:s.original).raw);}
        var disk=new ItemEntityAnvil(dir);eq(disk.initializeIfAbsent(COL,roots,37,()->{}),true,"physical native saved roots");
        Path mca=dir.resolve("r."+COL.regionX()+"."+COL.regionZ()+".mca");var physical=Files.readAllBytes(mca);var stamp=Files.getLastModifiedTime(mca);
        var first=disk.read(COL);eq(first.entities(),roots,"original physical raw bodies and unresolved content");
        for(int pass=0;pass<2;pass++){
            var snapshot=pass==0?first:new ItemEntityAnvil(dir).read(COL);eq(snapshot,first,"same physical cold root/digest");
            var views=snapshot.stockVehicles();eq(views.size(),sources.size(),"ordinary current roots only, no other cart/boats");
            for(int i=0;i<views.size();i++){var s=sources.get(i);compare(views.get(i),s,cold?s.cold:s.original,ordinals.get(i),"physical "+pass);}
            eq(snapshot.entities(),roots,"read-only own view never rewrites any raw vehicle, cargo, body or leash");
        }
        eq(Arrays.equals(physical,Files.readAllBytes(mca)),true,"whole original MCA untouched");eq(Files.getLastModifiedTime(mca),stamp,"read-only physical mtime");
        eq(new ItemEntityAnvil(dir).read(new ChunkPos(COL.x()+1,COL.z())).stockVehicles(),List.of(),"absent row");
    }
    public static void main(String[]args)throws Exception{
        var sources=sources();eq(sources.size(),224,"actual native rows");int pending=0,occupied=0,seedDrops=0;
        for(var s:sources){if(args.length>0&&!(s.kind+"-"+s.mode).startsWith(args[0]))continue;
            compare(StockVehiclePayload.read(0,s.original.raw),s,s.original,0,"native original");
            compare(StockVehiclePayload.read(0,s.cold.raw),s,s.cold,0,"native actual saved to cold");
            if(s.original.table!=null)pending++;occupied+=s.original.occupied;if(s.original.seed!=s.cold.seed)seedDrops++;
        }
        if(args.length>0)return;
        var dir=Files.createTempDirectory("stock-vehicle-own-data");
        try{
            physical(dir.resolve("native-original"),sources,false);physical(dir.resolve("native-saved"),sources,true);
            System.out.println("224 actual native ordinary vehicle routes, 448 native original/cold own payloads, "+pending+" inert pending loot tables, "+occupied+" actual unresolved occupied cargo slots, "+seedDrops+" native stray seed cold drops, 896 physical/cold views, all 38 interleaved opaque rows and entire MCA bytes/mtime unchanged");
        }finally{try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
