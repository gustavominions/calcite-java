package calcite.runtime;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockItemEnchantments.Levels;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

public final class StockPendingChestFillTest {
    private static final long SHIP_SEED=-6569219932963525932L;
    private static final SavedChunkFeed.Dimension END=new SavedChunkFeed.Dimension(0,6,false);
    public static void main(String[] args)throws Exception{
        String assets=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(assets==null)StandaloneSkip.missing("stock play assets");
        Path base=Path.of(assets);
        var loot=StockBlockLoot.load(base.resolve("server-26.4.1.jar"),PinnedVanillaRegistrySnapshot.load(base.resolve("registry-wire-779.bin")));
        List<String> source;
        try(var in=Objects.requireNonNull(StockPendingChestFillTest.class.getResourceAsStream("stock-pending-chest-fill.tsv"))){
            source=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        var tables=new EnumMap<StockBlockLoot.AuthoredEnchantedTable,java.util.function.Function<java.util.random.RandomGenerator,List<Stack>>>(StockBlockLoot.AuthoredEnchantedTable.class);
        for(var table:StockBlockLoot.AuthoredEnchantedTable.values())if(table.key.startsWith("chests/"))tables.put(table,loot.authoredRoll(table));
        for(var entry:tables.entrySet()){
            var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);int total=0;
            for(int seed=1;seed<=256;seed++)total+=one(entry.getValue(),seed,new boolean[27],out).placed().size();
            compare(source,entry.getKey().ordinal(),entry.getKey().key,total,bytes);
        }
        var stress=new ByteArrayOutputStream();var stressOut=new DataOutputStream(stress);
        for(int seed=1;seed<=128;seed++){
            boolean[] occupied=new boolean[9];for(int i=0;i<9;i+=3)occupied[i]=true;
            one(tables.get(StockBlockLoot.AuthoredEnchantedTable.END_CITY),seed,occupied,stressOut);
            one(tables.get(StockBlockLoot.AuthoredEnchantedTable.STRONGHOLD_LIBRARY),seed,new boolean[1],stressOut);
            one(tables.get(StockBlockLoot.AuthoredEnchantedTable.TRIAL_RARE),seed,new boolean[0],stressOut);
        }
        compare(source,6,"stress",384,stress);
        var physical=new ByteArrayOutputStream();var physicalExpected=one(tables.get(StockBlockLoot.AuthoredEnchantedTable.END_CITY),
                SHIP_SEED,new boolean[27],new DataOutputStream(physical));
        compare(source,7,"physical",physicalExpected.placed().size(),physical);
        Path dir=Files.createTempDirectory("stock-chest-fill");
        try{
            var at=StockEndCityShipTest.savedPendingChest(base,dir);
            check(at.equals(new BlockPos(15,64,15)),"authored template source coordinate");
            var region=dir.resolve("region");
            var owner=read(region,at);
            var before=row(owner,at);
            check(new LongTag(SHIP_SEED).equals(before.children().get("LootTableSeed")),"authored template source seed");
            var prepared=StockPendingChestPreparation.prepare(loot,owner,at).orElseThrow();
            check(prepared.fill().equals(physicalExpected),"same seeded native slot placement");
            check(read(region,at).document().tag().equals(owner.document().tag()),"preparation mutated source");
            reject(loot,owner,at,Map.of("LootTableSeed",new LongTag(0)));
            reject(loot,owner,at,Map.of("keepPacked",new ByteTag((byte)1)));
            reject(loot,owner,at,Map.of("Items",new ListTag(0,List.of())));
            reject(loot,owner,at,Map.of("LootTable",new StringTag("minecraft:gameplay/fishing/treasure")));
            reject(loot,owner,at,Map.of("LootTable",new StringTag("minecraft:chests/ancient_city")));
            reject(loot,owner,at,Map.of("LootTable",new StringTag("other:chests/end_city_treasure")));
            reject(loot,owner,at,Map.of("lock",new CompoundTag(Map.of())));
            reject(loot,owner,at,Map.of("id",new StringTag("minecraft:barrel")));
            var blockRegistry=VanillaWorldRegistries.v26_4_1().blockStates();
            var section=owner.document().sections().stream().filter(c->c.y()==(at.y()>>4)).findFirst().orElseThrow();
            var palette=section.palette(RuntimePalette.Kind.BLOCK_STATES,blockRegistry).orElseThrow();
            palette.set(at.x()&15,at.y()&15,at.z()&15,blockRegistry.decode(new StringTag("minecraft:air")));
            var stale=owner.document().withSection(section.withPalette(RuntimePalette.Kind.BLOCK_STATES,blockRegistry,palette));
            check(StockPendingChestPreparation.prepare(loot,new SavedChunkFeed.StoredColumn(owner.world(),owner.sky(),owner.block(),stale),at).isEmpty(),"held state disagrees with saved bytes");
            try{
                StockPendingChestPreparation.prepare(loot.withSequences(()->SavedRandomSequences.load(3,Optional.empty())),owner,at);
                throw new AssertionError("borrowed live sequence");
            }catch(StockBlockLoot.UnsupportedLoot expected){}
            // This isolated offline fixture exclusively holds the existing file.
            // Compare the exact physical bytes under that same held file before
            // committing the prepared result. No actor or live region write.
            try(var mca=AnvilRegionFile.open(region,at.chunk().regionX(),at.chunk().regionZ(),true)){
                check(Arrays.equals(prepared.before().bytes(),mca.read(at.chunk()).orElseThrow()),"held source changed");
                check(mca.timestamp(at.chunk())==123,"source timestamp");
                mca.write(at.chunk(),prepared.after().bytes(),AnvilCompression.DEFLATE,123);
                mca.force();
            }
            var cold=read(region,at);var after=row(cold,at);
            check(Arrays.equals(cold.document().bytes(),prepared.after().bytes()),"cold physical prepared bytes");
            check(!after.children().containsKey("LootTable")&&!after.children().containsKey("LootTableSeed"),"pending marker retained");
            var untouched=new LinkedHashMap<>(before.children());untouched.remove("LootTable");untouched.remove("LootTableSeed");
            var actual=new LinkedHashMap<>(after.children());var saved=(ListTag)actual.remove("Items");
            check(actual.equals(untouched),"unrelated source fields changed");
            var ordered=new TreeMap<Integer,Stack>();for(var p:physicalExpected.placed())ordered.put(p.slot(),p.stack());
            int prior=-1;
            for(var tag:saved.elements()){
                var s=(CompoundTag)tag;int slot=Byte.toUnsignedInt(((ByteTag)s.children().get("Slot")).value());
                check(slot>prior,"native ascending slot save");prior=slot;
                var decoded=StockItemData.fromOwnedStockPlay(s);var expected=ordered.remove(slot);
                check(expected!=null&&decoded.stack()!=null&&!decoded.partial()&&
                        StockItemData.toSavedPlay(decoded.stack()).equals(StockItemData.toSavedPlay(expected)),"cold item");
            }
            check(ordered.isEmpty(),"cold physical slots missing");
            check(StockPendingChestPreparation.prepare(loot,cold,at).isEmpty(),"reroll after successful save");
        }finally{try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("six stock tables x 256 physical slot plans; 384 occupied/overflow plans, actual generated ship seed saved cold");
    }
    private static SavedChunkFeed.StoredColumn read(Path region,BlockPos at)throws Exception{
        return SavedChunkFeed.readStored(region,END,at.chunk(),GeneratedBlockRegistry.stock()).orElseThrow();
    }
    private static CompoundTag row(SavedChunkFeed.StoredColumn owner,BlockPos at){
        var rows=(ListTag)owner.document().tag().children().get("block_entities");
        return rows.elements().stream().map(CompoundTag.class::cast).filter(r->
            new IntTag(at.x()).equals(r.children().get("x"))&&new IntTag(at.y()).equals(r.children().get("y"))&&new IntTag(at.z()).equals(r.children().get("z"))
        ).findFirst().orElseThrow();
    }
    private static void reject(StockBlockLoot loot,SavedChunkFeed.StoredColumn held,BlockPos at,Map<String,Tag> altered)throws Exception{
        var root=new LinkedHashMap<>(held.document().tag().children());
        var rows=new ArrayList<>(((ListTag)root.get("block_entities")).elements());
        var before=row(held,at);var fields=new LinkedHashMap<>(before.children());fields.putAll(altered);
        rows.set(rows.indexOf(before),new CompoundTag(fields));root.put("block_entities",new ListTag(10,rows));
        var variant=new SavedChunkFeed.StoredColumn(held.world(),held.sky(),held.block(),held.document().withTag(new CompoundTag(root)));
        check(StockPendingChestPreparation.prepare(loot,variant,at).isEmpty(),"noncanonical chest "+altered);
    }
    private static void compare(List<String> ref,int at,String key,int count,ByteArrayOutputStream value)throws Exception{
        String actual=key+"\t"+count+"\t"+value.size()+"\t"+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.toByteArray()));
        check(ref.get(at).equals(actual),"native differential "+actual+" expected "+ref.get(at));
    }
    private static StockContainerLootFill.Result one(java.util.function.Function<java.util.random.RandomGenerator,List<Stack>> plan,
                                                     long seed,boolean[] occupied,DataOutputStream out)throws Exception{
        var random=new Random(seed);
        var fill=StockContainerLootFill.fill(plan.apply(random),occupied,random);
        out.writeInt(fill.placed().size());out.writeInt(fill.overflow()?1:0);
        for(var p:fill.placed()){
            out.writeInt(p.slot());check(!occupied[p.slot()],"overwrote occupied slot");
            var stack=p.stack();
            byte[] name=StockItemData.name(stack.item()).getBytes(StandardCharsets.UTF_8);
            check(name.length<128,"unexpected long name");out.writeByte(name.length);out.write(name);out.writeInt(stack.count());
            int kind=0,damage=-1;var es=new TreeMap<Integer,Integer>();
            for(var change:stack.patch())switch(change.component()){
                case DAMAGE->damage=((NumberValue)change.value()).value();
                case ENCHANTMENTS,STORED_ENCHANTMENTS->{
                    kind=change.component()==Component.ENCHANTMENTS?1:2;
                    if(change.value() instanceof Levels levels)es.putAll(levels.entries());
                    else if(change.value() instanceof EnchantmentValue v) {if(!v.empty())es.put(v.index(),v.level());}
                    else throw new AssertionError("enchantment component");
                }
                default->throw new AssertionError("unknown stack patch "+change.component());
            }
            out.writeInt(damage);out.writeInt(kind);out.writeInt(es.size());
            for(var e:es.entrySet()){out.writeInt(e.getKey());out.writeInt(e.getValue());}
        }
        out.writeInt(random.nextInt());return fill;
    }
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
}
