package calcite.runtime;

import calcite.game.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Existing stock name tag accepts the already admitted bounded passive component. */
public final class ResidentPassiveNameTagTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID BODY=new UUID(782,1);
    private static final Vec3 AT=new Vec3(8.5,64,8.5);
    private static final String[] TYPES={"cow","mooshroom","pig","sheep","chicken","zombie","blaze"};
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final int TAG=StockItemData.id("minecraft:name_tag");
    private static final StringTag BEFORE=new StringTag("Before");
    private static final HexFormat HEX=HexFormat.of();
    private static void eq(Object got,Object want,String why){if(!Objects.equals(got,want))throw new AssertionError(why+": "+got+" != "+want);}
    private static CompoundTag row(int type,boolean fragile){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+TYPES[type]));f.put("UUID",LiveItemEntities.uuidTag(BODY));
        f.put("Pos",new ListTag(6,List.of(new DoubleTag(AT.x()),new DoubleTag(AT.y()),new DoubleTag(AT.z()))));
        f.put("Motion",new ListTag(6,List.of(new DoubleTag(0),new DoubleTag(0),new DoubleTag(0))));
        f.put("Health",new FloatTag(fragile?1:4));f.put("NoAI",new ByteTag((byte)1));f.put("NoGravity",new ByteTag((byte)1));
        f.put("CustomName",BEFORE);f.put("CustomNameVisible",new ByteTag((byte)1));f.put("Silent",new ByteTag((byte)1));f.put("Glowing",new ByteTag((byte)1));
        return new CompoundTag(f);
    }
    private static LiveItemEntities open(TicketedStockLevel level,ItemEntityAnvil disk)throws Exception{
        var o=new LiveItemEntities(new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320,null,false,false),disk,new StockEntityIds(),UUID::randomUUID);
        o.activate(COL);return o;
    }
    private static LiveResidentMobs.Target target(LiveItemEntities o){return o.mobTarget(o.mobViews().getFirst().entity()).orElseThrow();}
    private static Map<String,Tag> saved(ItemEntityAnvil disk)throws IOException{
        return disk.read(COL).entities().stream().filter(t->BODY.equals(LiveItemEntities.uuid(t.children().get("UUID")))).findFirst().orElseThrow().children();
    }
    private static CompoundTag item(Tag name){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:name_tag"),"count",new IntTag(2),
                "components",new CompoundTag(Map.of("minecraft:custom_name",name))));
    }
    private static Stack read(Tag raw,String label)throws Exception{
        var r=StockItemData.fromSavedPlay(item(raw));eq(r.partial(),false,label+" saved item partial");eq(r.stack()!=null,true,label+" accepted stock saved item");
        var w=new PacketWriter();ITEMS.stockMapCodec().write(w,r.stack());var packet=new PacketReader(w.toByteArray());
        var got=ITEMS.stockMapCodec().read(packet);packet.finish();eq(got!=null,true,label+" actual stock wire");
        return got;
    }
    private static void verifyName(LiveItemEntities o,ItemEntityAnvil disk,Tag want,String hex,String label)throws Exception{
        var m=o.mobViews().getFirst();eq(m.presentation().name(),want,label+" live metadata name");
        eq(HEX.formatHex(NbtCodec.writeNetwork(m.presentation().name())),hex,label+" live exact native NBT");
        var f=saved(disk);eq(f.get("CustomName"),want,label+" physical name");
        eq(HEX.formatHex(NbtCodec.writeNetwork(f.get("CustomName"))),hex,label+" physical exact native NBT");
        eq(f.get("PersistenceRequired"),new ByteTag((byte)1),label+" named persistence");
        for(var flag:List.of("CustomNameVisible","Silent","Glowing"))eq(f.get(flag),new ByteTag((byte)1),label+" unchanged "+flag);
    }
    private static PlayEntityMetadata.Field name(Tag t){return new PlayEntityMetadata.Field(2,new PlayEntityMetadata.OptionalComponent(Optional.of(t)));}
    private static void scene(TicketedStockLevel level,Path path,PinnedVanillaRegistrySnapshot registry,int type,int n,String[] f)throws Exception{
        var label=TYPES[type]+"/"+f[0];
        var raw=NbtCodec.readNetwork(HEX.parseHex(f[1]));var canonical=NbtCodec.readNetwork(HEX.parseHex(f[2]));
        eq(f[2],f[3],label+" native metadata/saved exact");
        var stack=read(raw,label);var disk=new ItemEntityAnvil(path);disk.initializeIfAbsent(COL,List.of(row(type,false)),0,()->{});
        var o=open(level,disk);var viewer=new LiveResidentMobTracker(registry);
        viewer.refresh(o,AT,8,c->true);
        var owner=new StockPlayInventoryOwner(null,0,()->true);
        int hand=n%2,slot=hand==1?45:36;boolean creative=(n%3)==0;owner.inventory().setMenuSlot(slot,stack);
        var t=target(o);eq(PreparedWorldPlay.applyResidentNameTag(o,t,owner,hand,new Stack(stack.item(),1,stack.patch()),creative),false,label+" stale name tag");
        eq(owner.inventory().menuSlot(slot),stack,label+" stale unchanged");
        eq(PreparedWorldPlay.applyResidentNameTag(o,t,owner,hand,stack,creative),true,label+" accepted existing route");
        eq(owner.inventory().menuSlot(slot),creative?stack:new Stack(stack.item(),1,stack.patch()),label+" inventory count");
        var packets=viewer.refresh(o,AT,8,c->true);eq(packets.size(),1,label+" exactly one metadata update");
        var expected=new PlayEntityMetadata.Update(t.entity(),List.of(name(canonical)));
        eq(PlayEntityMetadata.read(packets.getFirst()),expected,label+" field");
        eq(HEX.formatHex(packets.getFirst()),HEX.formatHex(PlayEntityMetadata.write(expected)),label+" exact named metadata bytes");
        eq(viewer.refresh(o,AT,8,c->true).size(),0,label+" no duplicate update");
        o.flush(1,()->{});verifyName(o,disk,canonical,f[2],label);
        o.unload(COL);var reopened=open(level,new ItemEntityAnvil(path));verifyName(reopened,disk,canonical,f[2],label+" reopen");
        var fresh=new LiveResidentMobTracker(registry).refresh(reopened,AT,8,c->true);
        var got=PlayEntityMetadata.read(fresh.getLast()).fields().stream().filter(v->v.slot()==2).findFirst().orElseThrow();
        eq(got,name(canonical),label+" newcomer exact name");
        var same=owner.inventory().menuSlot(slot);
        eq(PreparedWorldPlay.applyResidentNameTag(reopened,target(reopened),owner,hand,same,true),true,label+" same name accepted");
        eq(owner.inventory().menuSlot(slot),same,label+" creative unchanged");
    }
    private static void refuses(TicketedStockLevel level,Path path)throws Exception{
        var disk=new ItemEntityAnvil(path);disk.initializeIfAbsent(COL,List.of(row(2,true)),0,()->{});var o=open(level,disk);
        var owner=new StockPlayInventoryOwner(null,0,()->true);var t=target(o);
        var bad=List.of(new Stack(TAG,1,List.of()),new Stack(TAG,1,List.of(new Change(Component.CUSTOM_NAME,new ItemLiteral("x",Collections.nCopies(17,"q"))))),
                new Stack(TAG,1,List.of(new Change(Component.CUSTOM_NAME,new ItemLiteral("x",List.of("bad\n"))))));
        for(var s:bad){owner.inventory().setMenuSlot(36,s);eq(PreparedWorldPlay.applyResidentNameTag(o,t,owner,0,s,false),false,"unsupported bounded component");eq(owner.inventory().menuSlot(36),s,"no consume");}
        for(var forbidden:List.of(new CompoundTag(Map.of("selector",new StringTag("@s"))),
                new CompoundTag(Map.of("text",new StringTag("note"),"click_event",new CompoundTag(Map.of("action",new StringTag("run_command"),"command",new StringTag("/say x"))))),
                new CompoundTag(Map.of("text",new StringTag("note"),"hover_event",new CompoundTag(Map.of("action",new StringTag("show_text"),"value",new StringTag("x"))))))){
            var r=StockItemData.fromSavedPlay(item(forbidden));eq(r.partial()||r.stack()==null,true,"no new interactive/dynamic item admission");
        }
        var valid=new Stack(TAG,1,List.of(new Change(Component.CUSTOM_NAME,new ItemLiteral("Hello",List.of(" world")))));
        o.mobDrowned(t);owner.inventory().setMenuSlot(36,valid);
        eq(PreparedWorldPlay.applyResidentNameTag(o,t,owner,0,valid,false),false,"stale now dying target");
        eq(owner.inventory().menuSlot(36),valid,"dying target not consumed");
        o.flush(1,()->{});eq(saved(disk).get("CustomName"),BEFORE,"refused owner name unchanged");
    }
    public static void main(String[] args)throws Exception{
        List<String[]> rows;
        try(var in=Objects.requireNonNull(ResidentPassiveNameTagTest.class.getResourceAsStream("resident-passive-name-tag-0a957126.tsv"));var reader=new BufferedReader(new InputStreamReader(in,StandardCharsets.US_ASCII))){
            rows=reader.lines().map(s->s.split("\\|")).toList();
        }
        eq(rows.size(),12,"native component shapes");
        var root=Files.createTempDirectory("resident-passive-name-tag");
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT")));
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            for(int type=0;type<TYPES.length;type++)for(int n=0;n<rows.size();n++)scene(level,root.resolve(type+"-"+n),registry,type,n,rows.get(n));
            refuses(level,root.resolve("refused"));
            System.out.println("ResidentPassiveNameTagTest: seven stock species, 84 native canonical name-tag uses, metadata and NBT exact, 84 physical Anvil reopens, survival/creative/main/offhand, unsupported/stale/dying controls");
        }finally{try(var p=Files.walk(root)){for(var f:p.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
