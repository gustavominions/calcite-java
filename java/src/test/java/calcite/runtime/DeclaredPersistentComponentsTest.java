package calcite.runtime;

import calcite.command.BlockSavedText;
import calcite.plugin.TypedItemEntityRegistry;
import calcite.world.DeclaredItemSave;
import calcite.world.GeneratedStateCodec;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.ProtocolException;
import calcite.wire.MinecraftProtocol;
import java.io.IOException;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** Physical saves use these codecs only through an explicitly selected named holder. */
public final class DeclaredPersistentComponentsTest {
    private static final String TOKEN="probe:token", TOOL="probe:tool";
    private static CompoundTag tag(Map<String,Tag> fields){return new CompoundTag(fields);}
    private static StringTag text(String value){return new StringTag(value);}
    private static ListTag list(Tag... values){return BlockSavedText.list(List.of(values));}
    private static CompoundTag stack(String name,int count,CompoundTag components){
        var out=new LinkedHashMap<String,Tag>();out.put("id",text(name));out.put("count",new IntTag(count));
        if(components!=null)out.put("components",components);return tag(out);
    }
    private static CompoundTag slot(int slot,CompoundTag item){
        var out=new HashMap<>(item.children());out.put("Slot",new ByteTag((byte)slot));return tag(out);
    }
    private static CompoundTag model(){
        return tag(Map.of("floats",list(new FloatTag(1.5f),new FloatTag(-0.0f)),
                "flags",list(new ByteTag((byte)1),new ByteTag((byte)0)),
                "strings",list(text("probe")),"colors",list(new IntTag(0xff13579b))));
    }
    private static CompoundTag styled(){return tag(Map.of("text",text("label"),"italic",new ByteTag((byte)0)));}
    private static CompoundTag rawDefaults(){
        return tag(Map.of("enchantments",tag(Map.of("sharpness",new ShortTag((short)2))),
                "stored_enchantments",tag(Map.of("minecraft:unbreaking",new ShortTag((short)255))),
                "custom_name",styled(),"item_name",tag(Map.of("translate",text("item.probe.tool"))),
                "item_model",text("probe:model"),"lore",list(text("first"),styled()),"rarity",text("rare"),
                "custom_model_data",model()));
    }
    private static CompoundTag canonicalDefaults(){
        return tag(Map.of("minecraft:enchantments",tag(Map.of("minecraft:sharpness",new IntTag(2))),
                "minecraft:stored_enchantments",tag(Map.of("minecraft:unbreaking",new IntTag(255))),
                "minecraft:custom_name",styled(),"minecraft:item_name",tag(Map.of("translate",text("item.probe.tool"))),
                "minecraft:item_model",text("probe:model"),"minecraft:lore",list(text("first"),styled()),
                "minecraft:rarity",text("rare"),"minecraft:custom_model_data",model()));
    }
    private static TypedItemEntityRegistry registry(boolean reversed){
        var token=new TypedItemEntityRegistry.Named(TOKEN,tag(Map.of("max_stack",new IntTag(16))));
        var tool=new TypedItemEntityRegistry.Named(TOOL,tag(Map.of("max_stack",new IntTag(1),"base",text("paper"),
                "components",rawDefaults())));
        return new TypedItemEntityRegistry(reversed?List.of(tool,token):List.of(token,tool),
                List.of(),GeneratedStateCodec.stock(),Map.of(),false);
    }
    private static void eq(Object actual,Object expected){if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);}
    private static void bytes(byte[] actual,byte[] expected){if(!Arrays.equals(actual,expected))throw new AssertionError("bytes differ");}
    @FunctionalInterface private interface Checked{void run()throws Exception;}
    private static void refuse(Checked action)throws Exception{
        try{action.run();throw new AssertionError("unsupported item accepted");}catch(ProtocolException expected){}
    }
    private static void refuseIO(Checked action)throws Exception{
        try{action.run();throw new AssertionError("unsupported physical save accepted");}catch(IOException expected){}
    }
    private static CompoundTag single(String key,Tag value){return stack(TOKEN,1,tag(Map.of(key,value)));}
    private static void file(Path path,CompoundTag data)throws Exception{
        try(var out=new GZIPOutputStream(Files.newOutputStream(path))){
            out.write(NbtCodec.writeNamed(new Named("components-player",data)));
        }
    }
    private static CompoundTag player(Tag... slots){
        return tag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),
                "fixture",new LongTag(123),"Inventory",new ListTag(10,List.of(slots))));
    }
    public static void main(String[] args)throws Exception{
        var reg=registry(false);var codec=new DeclaredItemSave(reg);
        // Every independently decoded component default compares canonical values,
        // not unnormalized input aliases, number tag variation or a carrier item.
        eq(codec.write(codec.read(stack(TOOL,1,canonicalDefaults()))),stack(TOOL,1,null));
        eq(codec.write(codec.read(stack(TOOL,1,rawDefaults()))),stack(TOOL,1,null));
        eq(codec.write(codec.read(stack(TOKEN,1,tag(Map.of("lore",list(),"rarity",text("common"),
                "enchantments",tag(Map.of())))))),stack(TOKEN,1,null));
        var removals=tag(Map.of("!lore",tag(Map.of()),"!rarity",tag(Map.of()),"!stored_enchantments",tag(Map.of())));
        eq(codec.write(codec.read(stack(TOKEN,1,removals))),stack(TOKEN,1,
                tag(Map.of("!minecraft:lore",tag(Map.of()),"!minecraft:rarity",tag(Map.of())))));
        var changed=tag(Map.of("enchantments",tag(Map.of("sharpness",new ShortTag((short)3),"minecraft:mending",new ByteTag((byte)1))),
                "stored_enchantments",tag(Map.of("efficiency",new IntTag(255))),"custom_name",text("different"),
                "item_name",tag(Map.of("text",text("title"))),"item_model",text("paper"),
                "lore",list(text("one"),styled()),"rarity",text("epic"),
                "custom_model_data",tag(Map.of("floats",list(new FloatTag(2.5f)),"flags",list(),
                        "strings",list(),"colors",list(new IntTag(1234))))));
        var canonical=tag(Map.of("minecraft:enchantments",tag(Map.of("minecraft:sharpness",new IntTag(3),"minecraft:mending",new IntTag(1))),
                "minecraft:stored_enchantments",tag(Map.of("minecraft:efficiency",new IntTag(255))),
                "minecraft:custom_name",text("different"),"minecraft:item_name",text("title"),"minecraft:item_model",text("minecraft:paper"),
                "minecraft:lore",list(text("one"),styled()),"minecraft:rarity",text("epic"),
                "minecraft:custom_model_data",tag(Map.of("floats",list(new FloatTag(2.5f)),"colors",list(new IntTag(1234))))));
        var saved=codec.write(codec.read(stack(TOOL,1,changed)));
        eq(saved,stack(TOOL,1,canonical));

        // Invalid/partial native codec inputs, aliases, unbound components,
        // interactive presentation and the reserved client-carrier marker remain refused.
        for(String enchantment:List.of("enchantments","stored_enchantments")){
            for(int level:new int[]{0,256})refuse(()->codec.read(single(enchantment,tag(Map.of("sharpness",new IntTag(level))))));
            refuse(()->codec.read(single(enchantment,tag(Map.of("probe:unknown",new IntTag(1))))));
            refuse(()->codec.read(single(enchantment,tag(Map.of("sharpness",new IntTag(1),"minecraft:sharpness",new IntTag(2))))));
            refuse(()->codec.read(single(enchantment,tag(Map.of("sharpness",new IntTag(1),"mending",text("bad"))))));
        }
        refuse(()->codec.read(single("rarity",text("legendary"))));
        refuse(()->codec.read(single("item_model",text("PROBE:bad"))));
        refuse(()->codec.read(single("custom_name",tag(Map.of("text",text("label"),"click_event",tag(Map.of("action",text("run_command"))))))));
        refuse(()->codec.read(single("lore",new ListTag(8,Collections.nCopies(257,text("line"))))));
        refuse(()->codec.read(single("custom_model_data",tag(Map.of("floats",list(new FloatTag(Float.NaN)))))));
        refuse(()->codec.read(single("custom_model_data",tag(Map.of("unknown",text("x"))))));
        refuse(()->codec.read(single("custom_data",tag(Map.of("calcite:item",text(TOOL))))));
        refuse(()->codec.read(single("probe:unknown",tag(Map.of()))));
        refuse(()->codec.read(stack(TOKEN,1,tag(Map.of("lore",list(),"minecraft:lore",list())))));

        var dir=Files.createTempDirectory("declared-components");
        try{
            var id=new UUID(15,44);var path=dir.resolve(id+".dat");var store=new PlayerSaveFiles(dir,Clock.systemUTC());
            var starting=player(slot(8,stack(TOOL,1,changed)),slot(2,stack("minecraft:paper",3,null)));
            file(path,starting);byte[] original=Files.readAllBytes(path);
            refuseIO(()->store.stockInventory().captureExisting(id));bytes(original,Files.readAllBytes(path));
            var holder=store.declaredInventory(reg);var capture=holder.captureExisting(id).orElseThrow();
            var named=capture.inventory().slot(8,0);
            eq(named.stock(),Optional.empty());eq(named.name(),TOOL);
            eq(codec.write(named),saved);
            capture.inventory().setSlot(8,0,null);capture.inventory().setSlot(9,0,named);
            var ready=holder.prepare(capture,0);bytes(original,Files.readAllBytes(path));
            store.publishCheckpoint(ready,()->{});
            bytes(original,Files.readAllBytes(dir.resolve(id+".dat_old")));
            var persisted=store.load(id).orElseThrow().data();
            eq(persisted.children().get("fixture"),new LongTag(123));
            eq(((ListTag)persisted.children().get("Inventory")).elements(),
                    List.of(slot(2,stack("minecraft:paper",3,null)),slot(9,saved)));
            var other=registry(true);var rebound=store.declaredInventory(other);var reopened=rebound.captureExisting(id).orElseThrow();
            eq(reopened.inventory().slot(9,0).name(),TOOL);eq(reopened.inventory().slot(9,0).item(),other.itemId(TOOL));
            if(named.item()==other.itemId(TOOL))throw new AssertionError("registry order did not change");
            eq(rebound.write(persisted,reopened.inventory(),0),persisted);
            refuseIO(()->rebound.prepare(capture,0));
            var invalid=new UUID(15,45);var bad=dir.resolve(invalid+".dat");
            file(bad,player(slot(2,single("custom_data",tag(Map.of("calcite:item",text(TOOL)))))));
            byte[] badBefore=Files.readAllBytes(bad);refuseIO(()->holder.captureExisting(invalid));
            bytes(badBefore,Files.readAllBytes(bad));
        }finally{try(var files=Files.walk(dir)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}}
        System.out.println("declared saved components: eight codecs, shared defaults, physical named save/rebind and marker/partial/unsupported refusals");
    }
}
