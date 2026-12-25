package calcite.runtime;

import calcite.game.PlayerInventory;
import calcite.plugin.TypedItemEntityRegistry;
import calcite.world.DeclaredItemSave;
import calcite.world.GeneratedStateCodec;
import calcite.world.StockItemData;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import java.util.zip.GZIPOutputStream;

public final class DeclaredPlayerSaveOwnerTest {
    private static final String TOKEN="probe:token",TOOL="probe:tool",UNSUPPORTED="probe:unsupported";
    private static CompoundTag tag(Map<String,Tag> fields){return new CompoundTag(fields);}
    private static CompoundTag item(String name,Tag count,CompoundTag components){
        var fields=new HashMap<String,Tag>();fields.put("id",new StringTag(name));
        if(count!=null)fields.put("count",count);if(components!=null)fields.put("components",components);
        return tag(fields);
    }
    private static CompoundTag slotted(int slot,CompoundTag item){
        var fields=new HashMap<>(item.children());fields.put("Slot",new ByteTag((byte)slot));return tag(fields);
    }
    private static CompoundTag player(List<Tag> slots,Map<String,Tag> equipment){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION));fields.put("Inventory",new ListTag(10,slots));
        fields.put("equipment",tag(equipment));fields.put("Pos",new ListTag(6,List.of(new DoubleTag(4),new DoubleTag(64),new DoubleTag(9))));
        fields.put("fixture",new LongTag(17));return tag(fields);
    }
    private static void eq(Object actual,Object expected){if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);}
    private static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
    @FunctionalInterface interface Checked{void run()throws Exception;}
    private static void reject(Checked action)throws Exception{
        try{action.run();throw new AssertionError("unsupported save accepted");}
        catch(ProtocolException expected){}
    }
    private static TypedItemEntityRegistry registry(boolean reverse){
        var token=new TypedItemEntityRegistry.Named(TOKEN,tag(Map.of("max_stack",new IntTag(16),"base",new StringTag("paper"),
                "components",tag(Map.of("minecraft:custom_data",tag(Map.of("origin",new StringTag("fixture"))))))));
        var tool=new TypedItemEntityRegistry.Named(TOOL,tag(Map.of("max_stack",new IntTag(1),
                "components",tag(Map.of("minecraft:max_damage",new IntTag(100))))));
        var unsupported=new TypedItemEntityRegistry.Named(UNSUPPORTED,tag(Map.of(
                "components",tag(Map.of("minecraft:custom_name",new StringTag("unbound"))))));
        return new TypedItemEntityRegistry(reverse?List.of(tool,token,unsupported):List.of(token,tool,unsupported),
                List.of(),GeneratedStateCodec.stock(),Map.of(),false);
    }
    private static CompoundTag stockPrior(){
        return player(List.of(slotted(8,item("minecraft:stone",new ShortTag((short)3),null)),
                slotted(2,item("minecraft:paper",new IntTag(4),null))),
                Map.of("feet",item("minecraft:leather_boots",new IntTag(1),
                        tag(Map.of("minecraft:damage",new IntTag(2))))));
    }
    private static CompoundTag stockResult()throws Exception{
        var prior=stockPrior();return StockPlayerSlots.write(prior,StockPlayerSlots.restore(prior),0);
    }
    public static void main(String[] args)throws Exception{
        // Independent run against the pre-extraction StockPlayerSlots class is
        // used to compare the exact named NBT byte digest of this stock save.
        var stock=stockResult();
        String hash=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(NbtCodec.writeNamed(new Named("stock-fixture",stock))));
        System.out.println("stock named NBT SHA-256: "+hash);
        if(args.length!=0)return;
        var reg=registry(false);var items=new DeclaredItemSave(reg);var owner=new DeclaredPlayerSlots(reg);
        for(int id=0;id<ScalarItemStacks.builtin().itemCount();id++)eq(reg.itemName(id),StockItemData.name(id));
        var stockViaDeclared=owner.write(stockPrior(),owner.restore(stockPrior()),0);
        check(Arrays.equals(NbtCodec.writeNamed(new Named("stock-fixture",stock)),
                NbtCodec.writeNamed(new Named("stock-fixture",stockViaDeclared))),"stock save bytes differ");

        var token=item(TOKEN,new ShortTag((short)4),tag(Map.of(
                "custom_data",tag(Map.of("origin",new StringTag("fixture"))),
                "repair_cost",new ByteTag((byte)2),"!minecraft:damage",tag(Map.of()))));
        var tool=item(TOOL,new IntTag(1),tag(Map.of("minecraft:damage",new ShortTag((short)7),
                "minecraft:custom_data",new StringTag("{label:\"tool\"}"))));
        var prior=player(List.of(slotted(7,token),slotted(2,item("minecraft:stone",new IntTag(3),null)),slotted(4,tool)),
                Map.of("offhand",item(TOKEN,null,null)));
        var dir=Files.createTempDirectory("declared-player-save");
        try{
            var id=new UUID(7,41);var store=new PlayerSaveFiles(dir,Clock.systemUTC());
            var file=dir.resolve(id+".dat");
            byte[] raw=NbtCodec.writeNamed(new Named("fixture-player",prior));
            try(var gzip=new GZIPOutputStream(Files.newOutputStream(file))){gzip.write(raw);}
            byte[] oldBytes=Files.readAllBytes(file);
            var initial=store.load(id).orElseThrow();eq(initial.data(),prior);
            // Stock live admission still refuses custom saves before any mutation.
            reject(()->StockPlayerSlots.restore(prior));
            var inventory=owner.restore(initial.data());
            var custom=inventory.slot(7,0);eq(custom.name(),TOKEN);eq(custom.count(),4);
            eq(custom.item(),reg.itemId(TOKEN));eq(custom.stock(),Optional.empty());
            eq(inventory.slot(2,0).stock().orElseThrow().item(),StockItemData.id("minecraft:stone"));
            // Native against_defaults leaves only the effective non-default repair cost.
            eq(items.write(custom),item(TOKEN,new IntTag(4),tag(Map.of("minecraft:repair_cost",new IntTag(2)))));
            var toolStack=inventory.slot(4,0);
            eq(items.write(toolStack),item(TOOL,new IntTag(1),tag(Map.of("minecraft:damage",new IntTag(7),
                    "minecraft:custom_data",tag(Map.of("label",new StringTag("tool")))))));
            inventory.setSlot(7,0,null);inventory.setSlot(9,0,custom);
            var changed=owner.write(initial.data(),inventory,0);
            eq(changed.children().get("Pos"),prior.children().get("Pos"));eq(changed.children().get("fixture"),prior.children().get("fixture"));
            var priorEquipment=changed.children().get("equipment");
            eq(priorEquipment,tag(Map.of("offhand",item(TOKEN,new IntTag(1),null))));
            var capture=store.captureCheckpoint(id);
            var ready=PlayerSaveFiles.prepareCheckpoint(capture.source(),changed);
            store.publishCheckpoint(ready,()->{});
            check(Arrays.equals(oldBytes,Files.readAllBytes(dir.resolve(id+".dat_old"))),"previous bytes changed");
            var loaded=new PlayerSaveFiles(dir,Clock.systemUTC()).load(id).orElseThrow().data();
            eq(loaded,changed);
            eq(NbtCodec.readCompressedNamed(Files.newInputStream(file),NbtCodec.DEFAULT_LIMITS).name(),"fixture-player");
            var newRegistry=registry(true);var rebound=new DeclaredPlayerSlots(newRegistry);
            reject(()->rebound.write(loaded,inventory,0)); // old world custom ID never crosses registry identity
            var restarted=rebound.restore(loaded);
            check(restarted.slot(9,0).item()!=custom.item(),"registry order did not change");
            eq(restarted.slot(9,0).name(),TOKEN);eq(restarted.slot(9,0).item(),newRegistry.itemId(TOKEN));
            eq(restarted.slot(4,0).item(),newRegistry.itemId(TOOL));eq(restarted.slot(2,0).name(),"minecraft:stone");
            eq(rebound.write(loaded,restarted,0),loaded); // same named persisted stack, different local ID

            eq(items.read(item(TOKEN,new IntTag(20),tag(Map.of("max_stack_size",new IntTag(20))))).count(),20);
            reject(()->items.read(item(TOKEN,new IntTag(17),null)));
            reject(()->items.read(item(TOKEN,new StringTag("invalid"),null)));
            reject(()->items.read(item(TOKEN,new IntTag(2),tag(Map.of("!max_stack_size",tag(Map.of()))))));
            reject(()->items.read(item(TOKEN,new IntTag(1),tag(Map.of("max_damage",new IntTag(100))))));
            reject(()->items.read(item(TOKEN,new IntTag(1),tag(Map.of("minecraft:custom_name",new StringTag("not bound"))))));
            reject(()->items.read(item(TOKEN,new IntTag(1),tag(Map.of("custom_data",tag(Map.of("calcite:item",new IntTag(1))))))));
            reject(()->items.read(item(TOKEN,new IntTag(1),tag(Map.of("repair_cost",new IntTag(2),"minecraft:repair_cost",new IntTag(2))))));
            reject(()->items.read(item(UNSUPPORTED,new IntTag(1),null)));
            reject(()->owner.write(player(List.of(slotted(2,item("probe:unknown",new IntTag(1),null))),Map.of()),inventory,0));
            reject(()->owner.restore(player(List.of(slotted(2,token),slotted(2,token)),Map.of())));
            reject(()->owner.restore(player(List.of(slotted(40,token)),Map.of())));
        }finally{try(var files=Files.walk(dir)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}}
        System.out.println("declared player save: actual stock layout + typed named persistence, exact defaults, physical checkpoint/reopen/rebind, owner and unsupported component refusals");
    }
}
