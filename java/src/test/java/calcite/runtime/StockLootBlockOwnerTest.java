package calcite.runtime;

import calcite.LocatorStockWorldFixture;
import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Native loot block destination family on actual physical station and
 * storage owners: forward insertion, accepted full/partial merges, real
 * furnace/brewing slot predicates, exact result and durable rows. */
public final class StockLootBlockOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static BlockPos at(int x,int z){return new BlockPos(x,80,z);}
    private static final BlockPos CHEST=at(2,2),BARREL=at(6,2),FURNACE=at(10,2),BLAST=at(13,2),
            SMOKER=at(2,8),BREW=at(6,8),SHULKER=at(10,8),HOPPER=at(13,8);
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static Stack item(String name,int count){return new Stack(StockItemData.id("minecraft:"+name),count,List.of());}
    private static String pos(BlockPos p){return p.x()+" "+p.y()+" "+p.z();}
    private static String table(String name,int count,int rolls){return "{pools:[{rolls:"+rolls+",entries:[{type:item,name:"+name+",modifier:{type:set_count,count:"+count+"}}]}]}";}
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static CompoundTag slot(Stack stack,int slot)throws Exception{
        var fields=new LinkedHashMap<>(StockItemData.toSavedPlay(stack).children());fields.put("Slot",new ByteTag((byte)slot));return new CompoundTag(fields);
    }
    private static CompoundTag row(BlockPos p,String name,List<Tag> items,Map<String,Tag> extra){
        var fields=new LinkedHashMap<String,Tag>(extra);fields.put("id",new StringTag("minecraft:"+name));
        fields.put("x",new IntTag(p.x()));fields.put("y",new IntTag(p.y()));fields.put("z",new IntTag(p.z()));
        fields.put("Items",new ListTag(items.isEmpty()?0:10,items));return new CompoundTag(fields);
    }
    private static void seed(Path root)throws Exception{
        var blocks=new LinkedHashMap<BlockPos,String>();blocks.put(CHEST,"chest");blocks.put(BARREL,"barrel");
        blocks.put(FURNACE,"furnace");blocks.put(BLAST,"blast_furnace");blocks.put(SMOKER,"smoker");
        blocks.put(BREW,"brewing_stand");blocks.put(SHULKER,"shulker_box");blocks.put(HOPPER,"hopper");
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
        for(var e:blocks.entrySet())palette.set(e.getKey().x(),0,e.getKey().z(),state(e.getValue()));
        var rows=new ArrayList<Tag>();rows.add(row(CHEST,"chest",List.of(slot(item("iron_ingot",30),1)),Map.of()));
        var full=new ArrayList<Tag>();full.add(slot(item("stone",64),0));full.add(slot(item("stone",63),1));
        for(int i=2;i<27;i++)full.add(slot(item("dirt",64),i));
        rows.add(row(BARREL,"barrel",full,Map.of()));
        for(var p:List.of(FURNACE,BLAST,SMOKER)){
            String input=p.equals(FURNACE)?"raw_iron":p.equals(BLAST)?"raw_gold":"beef";
            rows.add(row(p,blocks.get(p),List.of(slot(item(input,2),0),slot(item("coal",1),1),slot(item("stone",1),2)),
                    Map.of("lit_time_remaining",new IntTag(0),"lit_total_time",new IntTag(200),"cooking_time_spent",new IntTag(37),
                            "cooking_total_time",new IntTag(111),"speed_multiplier",new FloatTag(1.5f))));
        }
        rows.add(row(BREW,"brewing_stand",List.of(slot(item("glass_bottle",1),0)),Map.of("BrewTime",new IntTag(15),"Fuel",new IntTag(7))));
        rows.add(row(SHULKER,"shulker_box",List.of(),Map.of()));rows.add(row(HOPPER,"hopper",List.of(),Map.of("TransferCooldown",new IntTag(-1))));
        var doc=ChunkNbtDocument.createFull(CENTER,-4);var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("isLightOn",new ByteTag((byte)1));fields.put("block_entities",new ListTag(10,rows));
        doc=doc.withTag(new CompoundTag(fields)).withSection(ChunkSectionNbt.create(5).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
        try(var region=AnvilRegionFile.open(root.resolve("dimensions/minecraft/overworld/region"),0,0,true)){doc.writeTo(region,AnvilCompression.DEFLATE,1);}
    }
    private static Tag savedSlot(CompoundTag row,int n){
        var items=(ListTag)row.children().get("Items");
        for(var value:items.elements())if(value instanceof CompoundTag c&&new ByteTag((byte)n).equals(c.children().get("Slot")))return c;
        return null;
    }
    private static String key(List<byte[]> packets)throws Exception{
        eq(packets.size(),1);var n=(CompoundTag)PlayChatPresentation.decodeSystem(packets.getFirst()).content();
        if(n.children().get("translate")==null)n=(CompoundTag)((ListTag)n.children().get("extra")).elements().getFirst();
        return ((StringTag)n.children().get("translate")).value();
    }
    private static StockStorageMenu menu(LivePlayWorld live,BlockPos p,StockStorageMenu.Kind kind)throws Exception{return new StockStorageMenu(live,List.of(p),kind,null,true);}
    private static StockLootRecipeCommands.LootOutcome roll(String command,StockCommandPose pose,PreparedCohortService.TicketedWorld world)throws Exception{
        return StockLootRecipeCommands.blockLoot(StockLootRecipeCommands.parseBlockLoot(command,2).orElseThrow(),pose,world,true);
    }
    private static StockLootRecipeCommands.LootOutcome insert(BlockPos at,String name,int count,StockCommandPose pose,PreparedCohortService.TicketedWorld world)throws Exception{
        return roll("loot insert "+pos(at)+" loot "+table(name,count,1),pose,world);
    }
    private static StockLootRecipeCommands.LootOutcome replace(BlockPos at,int slot,String name,int count,StockCommandPose pose,PreparedCohortService.TicketedWorld world)throws Exception{
        return roll("loot replace block "+pos(at)+" container."+slot+" loot "+table(name,count,1),pose,world);
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-loot-block-owner");var root=temp.resolve("world");
        try{
            StockWorldInitializer.createFlat(root,assets,42);seed(root);
            try(var save=SavedWorldStart.open(root)){
                save.registry(registry);var storage=new StockDataCommands(root);storage.bind(save);
                try(var world=LocatorStockWorldFixture.factory(assets,registry,new LiveBlockPublications(),new TickRate()).open(save)){
                    world.bindEntityIds(new StockEntityIds(),12345L);
                    var level=world.level(DIM);var holds=new ArrayList<AutoCloseable>();
                    try{
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)holds.add(level.holdSpawn(new ChunkPos(x,z)));
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));
                        var hooks=world.liveHooks(DIM).orElseThrow();var live=hooks.world();var stations=hooks.stations();
                        var player=StockLocalCommandInputTest.player(new Vec3(2.5,80,2.5),0,0);var pose=StockCommandPose.player(player);
                        var first=insert(CHEST,"iron_ingot",4,pose,world);eq(first.result(),1);eq(key(first.packets()),"commands.drop.success.single");
                        var chest=menu(live,CHEST,StockStorageMenu.Kind.CHEST);eq(chest.slot(0),item("iron_ingot",4));eq(chest.slot(1),item("iron_ingot",30));
                        // Full matching counts even though no amount moves;
                        // the later partial merge still counts with leftover.
                        eq(insert(BARREL,"stone",4,pose,world).result(),1);
                        var barrel=menu(live,BARREL,StockStorageMenu.Kind.BARREL);eq(barrel.slot(0),item("stone",64));eq(barrel.slot(1),item("stone",64));
                        eq(insert(BARREL,"stone",4,pose,world).result(),1);
                        eq(insert(BARREL,"diamond",1,pose,world).result(),0);
                        for(var p:List.of(FURNACE,BLAST,SMOKER)){
                            String input=p.equals(FURNACE)?"raw_iron":p.equals(BLAST)?"raw_gold":"beef";
                            var oven=stations.menu(p).orElseThrow();eq(oven.data()[2],37);eq(oven.data()[3],111);
                            eq(insert(p,input,3,pose,world).result(),1);
                            eq(oven.slot(0),item(input,5));eq(oven.data()[2],37);eq(oven.data()[3],111);
                            eq(replace(p,1,"coal",4,pose,world).result(),1);eq(oven.slot(1),item("coal",4));
                            eq(replace(p,1,"dirt",1,pose,world).result(),0);
                            eq(replace(p,2,"diamond",1,pose,world).result(),0);eq(oven.slot(2),item("stone",1));
                            eq(replace(p,0,"gold_ingot",1,pose,world).result(),1);
                            eq(oven.slot(0),item("gold_ingot",1));eq(oven.data()[2],0);
                            eq(stations.menu(p).orElseThrow()==oven,true);
                        }
                        var brewing=stations.menu(BREW).orElseThrow();var brewClocks=brewing.data().clone();
                        eq(insert(BREW,"glass_bottle",1,pose,world).result(),1);eq(brewing.slot(1),item("glass_bottle",1));
                        eq(replace(BREW,0,"glass_bottle",1,pose,world).result(),0);
                        eq(replace(BREW,3,"dirt",1,pose,world).result(),0);
                        eq(replace(BREW,4,"blaze_powder",3,pose,world).result(),1);eq(brewing.slot(4),item("blaze_powder",3));eq(Arrays.equals(brewClocks,brewing.data()),true);
                        eq(replace(SHULKER,0,"diamond",2,pose,world).result(),1);
                        eq(menu(live,SHULKER,StockStorageMenu.Kind.SHULKER).slot(0),item("diamond",2));
                        eq(replace(SHULKER,0,"shulker_box",1,pose,world).result(),0);
                        eq(insert(HOPPER,"iron_ingot",2,pose,world).result(),1);eq(menu(live,HOPPER,StockStorageMenu.Kind.HOPPER).slot(0),item("iron_ingot",2));
                        // Prior valid slot commits even where the next one is
                        // past the real container, native hover failure.
                        var partial=roll("loot replace block "+pos(CHEST)+" container.26 2 loot "+table("diamond",1,2),pose,world);
                        eq(partial.success(),false);eq(partial.result(),0);eq(key(partial.packets()),"command.failed");
                        eq(menu(live,CHEST,StockStorageMenu.Kind.CHEST).slot(26),item("diamond",1));
                        StockExecuteCommand.Dispatcher no=(command,p,players)->{throw new AssertionError("unowned loot dispatcher");};
                        eq(StockExecuteCommand.execute("execute store result storage fixture:loot accepted int 1 run loot replace block "+pos(FURNACE)+" container.1 loot "+table("coal",5,1),2,false,player,List.of(player),world,null,storage,null,no).orElseThrow(),List.of());
                        eq(storage.getOutcome("data get storage fixture:loot accepted",2,false).orElseThrow().result(),1);
                        eq(stations.menu(FURNACE).orElseThrow().slot(1),item("coal",5));
                        eq(StockExecuteCommand.execute("execute store result storage fixture:loot refused int 1 run loot replace block "+pos(FURNACE)+" container.2 loot "+table("diamond",1,1),2,false,player,List.of(player),world,null,storage,null,no).orElseThrow(),List.of());
                        eq(storage.getOutcome("data get storage fixture:loot refused",2,false).orElseThrow().result(),0);
                        eq(StockLootRecipeCommands.execute("loot insert "+pos(CHEST)+" loot "+table("stone",1,1),1,true,player,List.of(player),world,null),Optional.empty());
                        // Production direct route uses the very same actual block destination.
                        eq(key(StockLootRecipeCommands.execute("loot insert "+pos(CHEST)+" loot "+table("stone",1,1),2,true,player,List.of(player),world,null).orElseThrow()),"commands.drop.success.single");
                        eq(menu(live,CHEST,StockStorageMenu.Kind.CHEST).slot(2),item("stone",1));
                        eq(roll("loot replace block "+pos(CHEST)+" container.0 2 loot "+table("stone",1,1),pose,world).result(),2);
                        eq(menu(live,CHEST,StockStorageMenu.Kind.CHEST).slot(0),item("stone",1));
                        eq(menu(live,CHEST,StockStorageMenu.Kind.CHEST).slot(1),null);
                        // Both alternatives fail, but the sequence already expanded its first leaf.
                        // Native pool_items still selects it (all-alternatives-fail source fixture).
                        String partialLoot=StockLootExpansionTest.cases().get("all-alternatives-fail").replace("\"rolls\":4","\"rolls\":1");
                        var partialResult=roll("loot replace block "+pos(CHEST)+" container.25 loot "+partialLoot,pose,world);
                        eq(partialResult.success(),true);eq(partialResult.result(),1);
                        eq(menu(live,CHEST,StockStorageMenu.Kind.CHEST).slot(25),item("stone",1));
                    }finally{for(var h:holds)h.close();}
                }
            }
            try(var region=AnvilRegionFile.openReadOnly(root.resolve("dimensions/minecraft/overworld/region"),0,0)){
                var doc=ChunkNbtDocument.readFrom(region,CENTER).orElseThrow();var rows=(ListTag)doc.tag().children().get("block_entities");
                eq(rows.elements().size(),8);
                for(var raw:rows.elements()){
                    var row=(CompoundTag)raw;
                    int x=((IntTag)row.children().get("x")).value(),z=((IntTag)row.children().get("z")).value();
                    if(x==10&&z==2||x==13&&z==2||x==2&&z==8){
                        eq(row.children().get("cooking_time_spent"),new IntTag(0));
                        eq(savedSlot(row,0),slot(item("gold_ingot",1),0));
                        eq(savedSlot(row,1),slot(item("coal",x==10?5:4),1));
                        eq(savedSlot(row,2),slot(item("stone",1),2));
                    }else if(x==6&&z==2){
                        eq(savedSlot(row,0),slot(item("stone",64),0));eq(savedSlot(row,1),slot(item("stone",64),1));
                    }else if(x==6&&z==8){
                        eq(savedSlot(row,0),slot(item("glass_bottle",1),0));eq(savedSlot(row,1),slot(item("glass_bottle",1),1));
                        eq(savedSlot(row,4),slot(item("blaze_powder",3),4));eq(savedSlot(row,3),null);
                    }else if(x==10&&z==8)eq(savedSlot(row,0),slot(item("diamond",2),0));
                    else if(x==13&&z==8)eq(savedSlot(row,0),slot(item("iron_ingot",2),0));
                    else if(x==2&&z==2){eq(savedSlot(row,0),slot(item("stone",1),0));eq(savedSlot(row,1),null);
                        eq(savedSlot(row,2),slot(item("stone",1),2));eq(savedSlot(row,25),slot(item("stone",1),25));eq(savedSlot(row,26),slot(item("diamond",1),26));}
                    else throw new AssertionError(row);
                }
            }
            try(var save=SavedWorldStart.open(root)){
                save.registry(registry);var storage=new StockDataCommands(root);storage.bind(save);
                eq(storage.getOutcome("data get storage fixture:loot accepted",2,false).orElseThrow().result(),1);
                eq(storage.getOutcome("data get storage fixture:loot refused",2,false).orElseThrow().result(),0);
            }
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
