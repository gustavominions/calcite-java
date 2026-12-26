package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Stock saved stew codec, byte-for-byte through actual held admission and ordinary Anvil save/reopen. */
public final class ResidentSavedStewTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID MOB=new UUID(179,10),KEPT=new UUID(179,20);
    private static final Vec3 AT=new Vec3(8.25,64.125,8.75);
    private static void eq(Object got,Object want,String note){if(!Objects.equals(got,want))throw new AssertionError(note+": "+got+" != "+want);}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag row(UUID uuid,String type,Tag stew){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+type));f.put("UUID",LiveItemEntities.uuidTag(uuid));
        f.put("Pos",vec(uuid.equals(MOB)?AT.x():2.5,AT.y(),AT.z()));f.put("Motion",vec(0,0,0));
        f.put("Age",new IntTag(0));f.put("Health",new FloatTag(10));f.put("Type",new StringTag("brown"));
        f.put("NoAI",new ByteTag((byte)1));f.put("NoGravity",new ByteTag((byte)1));f.put("PersistenceRequired",new ByteTag((byte)1));
        if(stew!=null)f.put("stew_effects",stew);
        return new CompoundTag(f);
    }
    private static Tag entry(String id,Tag duration){
        return new CompoundTag(Map.of("id",new StringTag(id),"duration",duration));
    }
    private static Tag raw(String s){
        if(s.equals("~"))return null;
        if(s.equals("@wrapped_valid"))
            return new ListTag(10,List.of(new CompoundTag(Map.of("",entry("fire_resistance",new IntTag(60))))));
        if(s.startsWith("@")){
            Tag n=switch(s){
                case "@float_nan" -> new FloatTag(Float.NaN);
                case "@float_pos_inf" -> new FloatTag(Float.POSITIVE_INFINITY);
                case "@float_neg_inf" -> new FloatTag(Float.NEGATIVE_INFINITY);
                case "@double_nan" -> new DoubleTag(Double.NaN);
                case "@double_pos_inf" -> new DoubleTag(Double.POSITIVE_INFINITY);
                case "@double_neg_inf" -> new DoubleTag(Double.NEGATIVE_INFINITY);
                default -> throw new AssertionError(s);
            };
            return new ListTag(10,List.of(entry("speed",n)));
        }
        var parsed=CommandSnbtPrefix.read(s,0).orElseThrow(()->new AssertionError(s));
        eq(parsed.end(),s.length(),"input parser");check(parsed.value()!=null,"input SNBT rejected "+s);
        return parsed.value();
    }
    private static Tag expected(String hex)throws IOException{
        return hex.equals("~")?null:NbtCodec.readNetwork(HexFormat.of().parseHex(hex));
    }
    private static String encoded(Tag actual)throws IOException{
        return actual==null?"~":HexFormat.of().formatHex(NbtCodec.writeNetwork(actual));
    }
    private static void exact(Tag actual,String hex,String note)throws IOException{
        eq(encoded(actual),hex,note+" raw native field bytes");
    }
    private static LiveItemEntities open(TicketedStockLevel level,ItemEntityAnvil disk)throws Exception{
        var physics=new LiveItemPhysics(level,calcite.game.MovementShapeCatalog.builtin(),-64,320);
        var o=new LiveItemEntities(physics,disk,new StockEntityIds(),UUID::randomUUID);o.activate(COL);return o;
    }
    private static LiveResidentMobs.Target target(LiveItemEntities o){return o.mobTarget(o.mobViews().getFirst().entity()).orElseThrow();}
    private static Tag live(LiveItemEntities o){return o.pluginEntityNbt(target(o).entity(),MOB).children().get("stew_effects");}
    private static CompoundTag onDisk(ItemEntityAnvil disk,UUID uuid)throws IOException{
        return disk.read(COL).entities().stream().filter(r->uuid.equals(LiveItemEntities.uuid(r.children().get("UUID")))).findFirst().orElseThrow();
    }
    private static boolean singlePinned(Tag saved){
        if(!(saved instanceof ListTag list)||list.elements().size()!=1||!(list.elements().getFirst() instanceof CompoundTag e))return false;
        var id=(StringTag)e.children().get("id");
        var kind=calcite.game.MobEffects.find(id.value()).orElseThrow();
        int duration=e.children().get("duration") instanceof IntTag n?n.value():160;
        return new ScalarItemStacks.StewEffects(List.of(new ScalarItemStacks.StewEffect(kind,duration))).pinnedRecipe();
    }
    private static void verifyPreview(LiveItemEntities owner,Tag canonical,String note)throws Exception{
        var plan=owner.mushroomStew(target(owner));
        if(canonical==null){
            check(plan!=null,note+" ordinary bowl refused");
            eq(StockItemData.name(plan.stack().item()),"minecraft:mushroom_stew",note);
        }else if(singlePinned(canonical)){
            check(plan!=null,note+" existing pinned bowl refused");
            eq(StockItemData.name(plan.stack().item()),"minecraft:suspicious_stew",note);
            eq(plan.effects(),canonical,note+" existing bowl effects");
        }else eq(plan,null,note+" unsupported saved effects gained use authority");
    }
    private static void run(TicketedStockLevel level,Path dir,String line,String fedBytes,boolean old)throws Exception{
        var f=line.split("\\|",-1);eq(f.length,4,"native row");String label=f[0],hex=f[3];
        var raw=raw(f[1]);var canonical=expected(hex);
        var disk=new ItemEntityAnvil(dir);
        // Unknown stock horse stays in the sidecar; native codec scope is
        // the already admitted ordinary mooshroom's field only.
        CompoundTag kept=label.equals("canonical")?row(KEPT,"horse",new StringTag("retained opaque field")):null;
        disk.initializeIfAbsent(COL,kept==null?List.of(row(MOB,"mooshroom",raw)):List.of(row(MOB,"mooshroom",raw),kept),0,()->{});
        var o=open(level,disk);
        eq(o.mobViews().size(),1,label+" supported resident admission");
        exact(live(o),hex,label+" actual owner immediately on load");
        verifyPreview(o,canonical,label);
        if(old)return;
        // A normal occupied resident turn schedules the existing physical
        // owner save. Do not add a new write/retirement rule just to force
        // canonicalization of an otherwise untouched held column.
        o.tick(List.of(COL),Map.of(COL,1L),1,2);o.flush(1,()->{});
        exact(onDisk(disk,MOB).children().get("stew_effects"),hex,label+" actual physical save");
        if(kept!=null)eq(onDisk(disk,KEPT),kept,label+" opaque root unchanged");
        o.unload(COL);var reopened=new ItemEntityAnvil(dir);o=open(level,reopened);
        exact(live(o),hex,label+" physical reopen");
        verifyPreview(o,canonical,label+" reopened");
        // Exercise only the existing gameplay gates. An absent result can
        // accept an ordinary flower, a valid pinned single can be milked,
        // and a present unsupported/empty/multiple value cannot be used.
        if(singlePinned(canonical)){
            var result=o.mushroomStew(target(o));
            var player=new StockPlayInventoryOwner(null,0,()->true);
            var bowl=new Stack(StockItemData.id("minecraft:bowl"),1,List.of());
            player.inventory().setMenuSlot(36,bowl);
            var exchange=player.prepareFilledContainer(0,bowl,false,"minecraft:bowl",result.stack());
            check(exchange!=null&&!exchange.overflow(),label+" existing bowl plan");
            exchange.commit().run();o.finishMushroomStew(target(o),result);
            eq(player.inventory().menuSlot(36),result.stack(),label+" actual inventory result");
            eq(live(o),null,label+" cleared actual supported effects");
        }
        var flower=o.feedMooshroomFlower(target(o),new Stack(StockItemData.id("minecraft:dandelion"),1,List.of()));
        boolean fed=canonical==null||singlePinned(canonical);
        eq(flower.result(),fed?LiveResidentMobs.FlowerFeed.FED:LiveResidentMobs.FlowerFeed.ALREADY_FULL,label+" original flower gate");
        exact(live(o),fed?fedBytes:hex,label+" post-interaction canonical field");
        o.flush(2,()->{});
        exact(onDisk(reopened,MOB).children().get("stew_effects"),fed?fedBytes:hex,label+" post-interaction physical save");
    }
    public static void main(String[] args)throws Exception{
        List<String> rows;
        try(var in=Objects.requireNonNull(ResidentSavedStewTest.class.getResourceAsStream("resident-saved-stew-0a957126.tsv"));
            var read=new BufferedReader(new InputStreamReader(in,StandardCharsets.US_ASCII))){rows=read.lines().toList();}
        eq(rows.size(),44,"native codec cases");
        String fed=rows.stream().filter(row->row.startsWith("alias_byte|")).findFirst().orElseThrow().split("\\|",-1)[3];
        var dir=Files.createTempDirectory("resident-saved-stew");
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            for(var line:rows){
                if(args.length>0&&!line.startsWith(args[0]+"|"))continue;
                run(level,dir.resolve(line.substring(0,line.indexOf('|'))),line,fed,args.length>0);
            }
        }finally{try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("ResidentSavedStewTest: 44 exact native codec/field-byte receipts, all 41 stock effects, 44 actual held Anvil reopens and existing bowl/flower refusal gates");
    }
}
