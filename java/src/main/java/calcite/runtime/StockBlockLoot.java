package calcite.runtime;

import calcite.world.VerifiedVanillaBundle;
import calcite.data.JsonReader;
import calcite.wire.ConfigurationPackets;
import calcite.wire.NbtCodec.*;
import calcite.wire.StockItemMetadata;
import calcite.wire.StockItemContents;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.StockEnchantmentRegistry;
import calcite.wire.StockItemEnchantments;
import calcite.world.InfestedBlocks;
import calcite.world.CommandSnbtPrefix;
import calcite.world.StockItemData;
import calcite.world.SavedRandomSequences;
import calcite.world.VanillaWorldRegistries;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.IntPredicate;
import java.util.Set;
import java.util.random.RandomGenerator;
import java.util.function.Supplier;

/** Ordinary, non-explosive block loot. Unsupported tables are rejected before a block is changed. */
public final class StockBlockLoot {
    private static final String TABLES = "data/minecraft/loot_table/";
    private static final String PREDICATES = "data/minecraft/predicate/";
    private static final String ENCHANTMENTS = "data/minecraft/enchantment/";
    private static final String RECIPES = "data/minecraft/recipe/";
    private static final System.Logger LOG=System.getLogger(StockBlockLoot.class.getName());
    private static final int BOOK=StockItemData.id("minecraft:book"), ENCHANTED_BOOK=StockItemData.id("minecraft:enchanted_book");
    private final Map<String,Table> tables;
    private final String[] blockKeys;
    private final Table[] blockTables;
    private final Map<String,String> rejected;
    // Only the bounded selected stock block storage-condition table
    // projection; ordinary named/inline command loot remains unchanged.
    private final Map<String,Table> storageBlockTables;
    private final Map<String,String> rejectedStorageBlocks;
    private final LensSource selectedLenses;
    private final ModifierSource selectedModifiers;
    private final Supplier<SavedRandomSequences> sequences;
    private final Map<String,String> sequenceNames;
    private final boolean sheepShearing, mooshroomShearing, slimeDeath, trialDispensing, trialReward, soilRoots, pumpkinCarve, chickenGift;
    private final Set<String> farmDeath;
    private final Map<String,Object> documents, predicates;
    private final StockLootPredicatePlans stockPredicateSource;
    private final Map<String,Condition> stockPredicatePlans;
    private final List<String> commandLootTableNames;
    private final Map<String,Set<Integer>> itemTags, blockTags, enchantTags;
    private final StockLootItemFacts itemFunctions;
    private final VanillaWorldRegistries blocks = VanillaWorldRegistries.v26_4_1();

    public static final class UnsupportedLoot extends UnsupportedOperationException {
        UnsupportedLoot(String message) { super(message); }
    }
    private StockBlockLoot(Map<String,Object> documents,Map<String,Object> predicates,
            Map<String,Set<Integer>> items,Map<String,Set<Integer>> blocks,Map<String,Set<Integer>> enchantments) {
        this(documents,predicates,items,blocks,enchantments,null);
    }
    private StockBlockLoot(Map<String,Object> documents,Map<String,Object> predicates,
            Map<String,Set<Integer>> items,Map<String,Set<Integer>> blocks,Map<String,Set<Integer>> enchantments,
            StockLootItemFacts itemFunctions) {
        this(documents,predicates,items,blocks,enchantments,itemFunctions,null);
    }
    private StockBlockLoot(Map<String,Object> documents,Map<String,Object> predicates,
            Map<String,Set<Integer>> items,Map<String,Set<Integer>> blocks,Map<String,Set<Integer>> enchantments,
            StockLootItemFacts itemFunctions,StockLootPredicatePlans stockPredicateSource) {
        this.documents=Map.copyOf(documents);this.predicates=Map.copyOf(predicates);
        this.stockPredicateSource=stockPredicateSource;
        var named=new HashMap<String,Condition>();
        if(stockPredicateSource!=null)stockPredicateSource.plans().forEach((id,plan)->named.put(id,c->plan.test(c.state,c.tool)));
        this.stockPredicatePlans=Map.copyOf(named);
        commandLootTableNames=this.documents.keySet().stream().map(name->"minecraft:"+name).sorted().toList();
        sheepShearing=StockSheepShearingLoot.matches(this.documents);
        mooshroomShearing=StockMooshroomShear.matches(this.documents);
        chickenGift=StockChickenLayLoot.verified(this.documents);
        trialDispensing=StockTrialDispensing.verified(this.documents);
        trialReward=StockTrialRewards.verified(this.documents);
        soilRoots=StockSoilTool.verifiedLoot(this.documents);
        pumpkinCarve=StockShearsBlock.verifiedLoot(this.documents);
        slimeDeath=StockSlimeDeathLoot.matches(this.documents);
        farmDeath=StockFarmDeathLoot.verified(this.documents);
        this.itemFunctions=itemFunctions;
        sequences=null;
        var names=new HashMap<String,String>();
        for(var row:documents.entrySet()) {
            if(row.getValue() instanceof Map<?,?> doc && doc.get("random_sequence") instanceof String name)
                names.put(row.getKey(),SavedRandomSequences.canonical(name));
        }
        sequenceNames=Map.copyOf(names);
        itemTags=Map.copyOf(items);blockTags=Map.copyOf(blocks);enchantTags=Map.copyOf(enchantments);
        var compiled=new HashMap<String,Table>();var invalid=new HashMap<String,String>();
        for(var key:documents.keySet())if(key.startsWith("blocks/")){
            try{compiled.put(key,table(key,new HashSet<>()));}
            catch(UnsupportedLoot bad){invalid.put(key,bad.getMessage());}
            catch(IllegalArgumentException bad){invalid.put(key,bad.getMessage());}
        }
        // Only the two pinned BLOCK_INTERACT harvest tables are stored
        // with their complete stock state context; named command rolls stay detached.
        for(var key:List.of(StockBerryHarvest.SWEET_TABLE,StockBerryHarvest.CAVE_TABLE)){
            if(!("minecraft:"+key).equals(sequenceNames.get(key)))continue;
            try{compiled.put(key,compileTable(key,map(documents.get(key)),new HashSet<>(),true));}
            catch(UnsupportedLoot|IllegalArgumentException bad){invalid.put(key,bad.getMessage());}
        }
        tables=Map.copyOf(compiled);rejected=Map.copyOf(invalid);
        storageBlockTables=Map.of();rejectedStorageBlocks=Map.of();selectedLenses=null;selectedModifiers=null;
        blockKeys=stockKeys(this.blocks);
        blockTables=new Table[blockKeys.length];
        for(int type=0;type<blockKeys.length;type++)if(blockKeys[type]!=null)blockTables[type]=tables.get(blockKeys[type]);
    }
    private static String[] stockKeys(VanillaWorldRegistries blocks) {
        String[] keys=new String[blocks.blockTypeCount()];
        for(int type=0;type<keys.length;type++){
            String name=blocks.blockName(type);
            keys[type]="blocks/"+name.substring(name.indexOf(':')+1);
        }
        try(var reader=new BufferedReader(new InputStreamReader(java.util.Objects.requireNonNull(
                StockBlockLoot.class.getResourceAsStream("/calcite/runtime/stock-loot-aliases-26.4.1.tsv")),
                StandardCharsets.US_ASCII))){
            var seen=new BitSet();
            for(String row;(row=reader.readLine())!=null;){
                String[] parts=row.split("\t",-1);
                if(parts.length!=2)throw new IllegalStateException("invalid stock loot alias");
                int type=Integer.parseInt(parts[0]);
                if(type<0||type>=keys.length||seen.get(type))throw new IllegalStateException("invalid stock loot block ID");
                seen.set(type);
                keys[type]=parts[1].equals("-")?null:local(parts[1]);
            }
            if(seen.cardinality()!=85)throw new IllegalStateException("stock loot aliases incomplete");
        }catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
        return keys;
    }

    private StockBlockLoot(StockBlockLoot base,Supplier<SavedRandomSequences> sequences) {
        this(base,sequences,base.storageBlockTables,base.rejectedStorageBlocks,base.selectedLenses,base.selectedModifiers);
    }
    private StockBlockLoot(StockBlockLoot base,Supplier<SavedRandomSequences> sequences,
                           Map<String,Table> storageTables,Map<String,String> rejectedStorage,LensSource lenses,ModifierSource modifiers) {
        documents=base.documents;predicates=base.predicates;
        stockPredicateSource=base.stockPredicateSource;stockPredicatePlans=base.stockPredicatePlans;
        commandLootTableNames=base.commandLootTableNames;
        itemTags=base.itemTags;blockTags=base.blockTags;enchantTags=base.enchantTags;
        itemFunctions=base.itemFunctions;
        tables=base.tables;rejected=base.rejected;sequenceNames=base.sequenceNames;sheepShearing=base.sheepShearing;mooshroomShearing=base.mooshroomShearing;chickenGift=base.chickenGift;slimeDeath=base.slimeDeath;trialDispensing=base.trialDispensing;trialReward=base.trialReward;soilRoots=base.soilRoots;pumpkinCarve=base.pumpkinCarve;farmDeath=base.farmDeath;
        blockKeys=base.blockKeys;blockTables=base.blockTables;
        this.sequences=sequences;
        storageBlockTables=Map.copyOf(storageTables);rejectedStorageBlocks=Map.copyOf(rejectedStorage);
        selectedLenses=lenses;selectedModifiers=modifiers;
    }
    public StockBlockLoot withSequences(Supplier<SavedRandomSequences> sequences) {
        return new StockBlockLoot(this,java.util.Objects.requireNonNull(sequences));
    }

    /**
     * Selected already-captured world packs, native #1788 storage loot test.
     * This is NOT a generic custom table loader: only one deterministic
     * alternatives pool of registered item leaves and storage/fixed-score
     * predicates (possibly selected named references) on a stock block
     * table is admitted. Named/inline command loot and other pack tables
     * remain on existing routes. No plugin authority or filesystem access.
     */
    public StockBlockLoot withSelectedStorageBlockLoot(calcite.pack.ServerDataPacks packs,
              calcite.world.SavedWorldStart.CommandStorageReader reader) {
        return withSelectedStorageBlockLoot(packs,reader,null);
    }
    public StockBlockLoot withSelectedStorageBlockLoot(calcite.pack.ServerDataPacks packs,
              calcite.world.SavedWorldStart.CommandStorageReader reader,
              calcite.world.SavedWorldStart.ScoreReader scores) {
        java.util.Objects.requireNonNull(packs);java.util.Objects.requireNonNull(reader);
        var additions=new HashMap<String,Table>();var failures=new HashMap<String,String>();
        var visited=new HashSet<String>();
        for(String key:blockKeys){
            if(key==null||!visited.add(key))continue;
            var bytes=packs.resource("minecraft","loot_table/"+key+".json");
            if(bytes.isEmpty())continue;
            byte[] raw=bytes.orElseThrow();
            // Do not broaden other unsupported pack shapes here. An
            // identified storage/score-dependent override must fail closed
            // if it cannot be compiled in full.
            if(raw.length>1<<20){
                if(lensMarker(raw))failures.put(key,"oversized world lens loot document");
                continue;
            }
            String text=new String(raw,StandardCharsets.UTF_8);Object parsed;
            try{parsed=JsonReader.parseTree(text);}
            catch(IllegalArgumentException malformed){
                if(lensMarker(raw))failures.put(key,"malformed world lens loot document");
                continue;
            }
            var compiler=new LensPredicates(packs,reader,scores);
            if(!usesLens(parsed,compiler))continue;
            try{additions.put(key,storageTable(parsed,compiler));}
            catch(UnsupportedLoot|IllegalArgumentException invalid){failures.put(key,invalid.getMessage());}
        }
        var source=packs.hasWorldChanges()?new LensSource(packs,reader,scores):null;
        if(additions.isEmpty()&&failures.isEmpty()&&source==null&&selectedLenses==null
                &&storageBlockTables.isEmpty()&&rejectedStorageBlocks.isEmpty())return this;
        return new StockBlockLoot(this,sequences,additions,failures,source,
                source==null?null:new ModifierSource(packs,this));
    }

    // A command may itself name a selected deterministic predicate, without
    // first referencing it from a block table. Resolve against the same
    // captured pack and bound read-only world lens, never the generic loot
    // registry. Compilation does not touch storage, score data or randomness.
    private static final class LensCatalogueBudget {
        private long remaining=16L<<20;
        private boolean exhausted;
        void read(int size){
            if(size>remaining){exhausted=true;throw bad("selected lens catalogue compile budget");}
            remaining-=size;
        }
    }
    private static final class LensSource {
        private final calcite.pack.ServerDataPacks packs;
        private final calcite.world.SavedWorldStart.CommandStorageReader reader;
        private final calcite.world.SavedWorldStart.ScoreReader scores;
        private List<String> admitted;
        LensSource(calcite.pack.ServerDataPacks packs,calcite.world.SavedWorldStart.CommandStorageReader reader,
                   calcite.world.SavedWorldStart.ScoreReader scores){
            this.packs=packs;this.reader=reader;this.scores=scores;
        }
        LensPredicates compiler(){return new LensPredicates(packs,reader,scores);}
        synchronized List<String> admittedNames(){
            if(admitted!=null)return admitted;
            // Only the selected captured pack data, and only named
            // predicates the existing compiler can really admit. Preserve
            // per-root reference limits; also bound the entire catalogue.
            var names=packs.selectedPredicateNames(4096,8L<<20).orElse(List.of());
            var found=new ArrayList<String>();var budget=new LensCatalogueBudget();
            for(String name:names){
                try{
                    new LensPredicates(packs,reader,scores,budget).reference(name);
                    found.add(name);
                }catch(UnsupportedLoot|IllegalArgumentException refused){
                    if(budget.exhausted){admitted=List.of();return admitted;}
                }
            }
            admitted=List.copyOf(found);return admitted;
        }
    }
    /** Read-only completion catalogue. Compilation does not invoke
     * score/storage readers, draw randomness, or register a predicate. */
    public List<String> selectedLensPredicateNames(){
        return selectedLenses==null?List.of():selectedLenses.admittedNames();
    }
    static final class SelectedLensPredicate {
        private final LensCheck check;
        private SelectedLensPredicate(LensCheck check){this.check=check;}
        boolean matches(){return check.matches();}
    }
    SelectedLensPredicate selectedLensPredicate(String name){
        if(selectedLenses==null)throw bad("selected world lens predicate unavailable");
        return new SelectedLensPredicate(selectedLenses.compiler().reference(name));
    }

    private static boolean lensMarker(byte[] raw){
        return marker(raw,"minecraft:storage")||marker(raw,"minecraft:score");
    }
    private static boolean marker(byte[] raw,String name){
        byte[] marker=name.getBytes(StandardCharsets.US_ASCII);
        outer:for(int i=0;i<=raw.length-marker.length;i++){
            for(int j=0;j<marker.length;j++)if(raw[i+j]!=marker[j])continue outer;
            return true;
        }
        return false;
    }
    private static boolean usesLens(Object raw,LensPredicates compiler){
        if(raw instanceof Map<?,?> fields){
            Object type=fields.get("type");
            if("minecraft:storage".equals(type)||"minecraft:score".equals(type))return true;
            if(("minecraft:reference".equals(type)||"minecraft:reference".equals(fields.get("condition")))
                    &&fields.get("name") instanceof String name&&compiler.selected(name))return true;
            if("minecraft:item".equals(type)&&fields.get("condition") instanceof String name&&compiler.selected(name))return true;
            for(Object v:fields.values())if(usesLens(v,compiler))return true;
        }else if(raw instanceof List<?> rows){
            for(Object v:rows)if(usesLens(v,compiler))return true;
        }
        return false;
    }
    @FunctionalInterface private interface LensNumber { int get()throws IOException; }
    private record LensCheck(LensNumber value,Integer min,Integer max) {
        boolean matches(){
            if(min==null&&max==null)return true; // native open_line does not work out its value
            int number;
            try{number=value.get();}
            catch(IOException|IllegalArgumentException|IllegalStateException refused){throw bad("stock world lens loot read failed");}
            return (min==null||number>=min)&&(max==null||number<=max);
        }
    }
    private record StorageBranch(int item,LensCheck test) {
        boolean matches(){return test==null||test.matches();}
    }
    /** Only selected, bounded deterministic references. No general predicate
     * registry, entity context, score targets or command callback is lent. */
    private static final class LensPredicates {
        private final calcite.pack.ServerDataPacks packs;
        private final calcite.world.SavedWorldStart.CommandStorageReader reader;
        private final calcite.world.SavedWorldStart.ScoreReader scores;
        private final LensCatalogueBudget catalogueBudget;
        private final Map<String,Optional<byte[]>> resources=new HashMap<>();
        private final Map<String,LensCheck> compiled=new HashMap<>();
        private final Set<String> reading=new HashSet<>();
        LensPredicates(calcite.pack.ServerDataPacks packs,calcite.world.SavedWorldStart.CommandStorageReader reader,
                       calcite.world.SavedWorldStart.ScoreReader scores){
            this(packs,reader,scores,null);
        }
        LensPredicates(calcite.pack.ServerDataPacks packs,calcite.world.SavedWorldStart.CommandStorageReader reader,
                       calcite.world.SavedWorldStart.ScoreReader scores,LensCatalogueBudget catalogueBudget){
            this.packs=packs;this.reader=reader;this.scores=scores;this.catalogueBudget=catalogueBudget;
        }
        private static String canonical(String id){
            String value=id.indexOf(':')<0?"minecraft:"+id:id;
            String[] parts=value.split(":",-1);
            if(parts.length!=2||!parts[0].matches("[a-z0-9_.-]+")||parts[0].equals(".")||parts[0].equals("..")
                    ||!parts[1].matches("[a-z0-9/_.-]+"))throw bad("invalid named lens predicate ID");
            for(String part:parts[1].split("/",-1))if(part.isEmpty()||part.equals(".")||part.equals(".."))throw bad("invalid named lens predicate path");
            return value;
        }
        private Optional<byte[]> resource(String id){
            if(resources.size()>=64&&!resources.containsKey(id))throw bad("world lens predicate reference limit");
            return resources.computeIfAbsent(id,key->{
                int colon=key.indexOf(':');
                var raw=packs.resource(key.substring(0,colon),"predicate/"+key.substring(colon+1)+".json");
                if(catalogueBudget!=null&&raw.isPresent())catalogueBudget.read(raw.orElseThrow().length);
                if(raw.isPresent()&&raw.orElseThrow().length>1<<20)return Optional.of(new byte[0]); // selected but not admissible
                return raw;
            });
        }
        boolean selected(String raw){
            try{return resource(canonical(raw)).isPresent();}
            catch(UnsupportedLoot invalid){return false;}
        }
        private LensCheck reference(String raw){
            String id=canonical(raw);
            var prior=compiled.get(id);
            if(prior!=null)return prior;
            if(reading.size()>=16||!reading.add(id))throw bad("recursive world lens predicate "+id);
            try{
                byte[] bytes=resource(id).orElseThrow(()->bad("selected world lens predicate missing "+id));
                if(bytes.length==0)throw bad("empty/oversized world lens predicate "+id);
                Object data=JsonReader.parseTree(new String(bytes,StandardCharsets.UTF_8));
                var result=predicate(data);compiled.put(id,result);return result;
            }finally{reading.remove(id);}
        }
        LensCheck predicate(Object raw){
            if(raw instanceof String name)return reference(name);
            var test=map(raw);
            // Native accepts a direct condition kind spelling in the
            // pinned fixture, or the ordinary predicate codec's condition.
            String type=string(test.containsKey("type")?test.get("type"):test.get("condition"));
            if(test.containsKey("type")&&test.containsKey("condition"))throw bad("duplicate world lens condition type");
            if(type.equals("minecraft:reference")){
                checkKeys(test,Set.of("type","condition","name"));return reference(string(test.get("name")));
            }
            if(!type.equals("minecraft:int_value_check"))throw bad("unsupported world lens condition");
            checkKeys(test,Set.of("type","condition","value","test"));
            var value=map(test.get("value"));String provider=string(value.get("type"));
            int fallback=value.containsKey("fallback")?integer(value.get("fallback")):0;
            LensNumber input=switch(provider){
                case "minecraft:storage" -> {
                    checkKeys(value,Set.of("type","storage","path","fallback"));
                    var query=StockDataCommands.storageQuery(string(value.get("storage")),string(value.get("path")));
                    var lend=new StockDataCommands.StorageNumberLens(reader,query);
                    yield ()->lend.get().orElse(fallback);
                }
                case "minecraft:score" -> {
                    checkKeys(value,Set.of("type","target","score","fallback"));
                    if(scores==null)throw bad("stock scoreboard lens unavailable");
                    var target=map(value.get("target"));checkKeys(target,Set.of("type","name"));
                    if(!"minecraft:fixed".equals(target.get("type")))throw bad("unsupported world lens score target");
                    String h=string(target.get("name")),o=string(value.get("score"));
                    if(h.isEmpty()||o.isEmpty()||h.length()>32767||o.length()>32767
                            ||h.chars().anyMatch(Character::isISOControl)||o.chars().anyMatch(Character::isISOControl))
                        throw bad("invalid fixed score holder/objective");
                    yield ()->scores.score(h,o).orElse(fallback);
                }
                default -> throw bad("unsupported world lens value provider");
            };
            Integer min=null,max=null;
            if(test.get("test") instanceof Map<?,?> limit){
                var bounds=map(limit);checkKeys(bounds,Set.of("min","max"));
                if(bounds.containsKey("min"))min=integer(bounds.get("min"));
                if(bounds.containsKey("max"))max=integer(bounds.get("max"));
                if(min!=null&&max!=null&&max<min)throw bad("world lens loot range");
            }else if(test.containsKey("test")){
                int exact=integer(test.get("test"));min=exact;max=exact;
            }
            return new LensCheck(input,min,max);
        }
    }
    private static Table storageTable(Object raw,LensPredicates compiler){
        var doc=map(raw);checkKeys(doc,Set.of("type","pools"));
        if(!"minecraft:block".equals(doc.get("type")))throw bad("world lens loot block context");
        var pools=list(doc.get("pools"));
        if(pools.size()!=1)throw bad("world lens loot pool count");
        var pool=map(pools.getFirst());checkKeys(pool,Set.of("rolls","entries"));
        if(integer(pool.get("rolls"))!=1)throw bad("world lens loot roll count");
        var entries=list(pool.get("entries"));
        if(entries.size()!=1)throw bad("world lens loot entry count");
        var alternative=map(entries.getFirst());checkKeys(alternative,Set.of("type","children"));
        if(!"minecraft:alternatives".equals(alternative.get("type")))throw bad("world lens loot alternatives");
        var children=list(alternative.get("children"));
        if(children.size()<2||children.size()>64)throw bad("world lens loot branch count");
        var branches=new ArrayList<StorageBranch>();
        for(int i=0;i<children.size();i++){
            var child=map(children.get(i));checkKeys(child,Set.of("type","name","condition"));
            if(!"minecraft:item".equals(child.get("type")))throw bad("world lens loot item leaf");
            int item=itemId(string(child.get("name")));
            if(i+1==children.size()){
                if(child.containsKey("condition"))throw bad("world lens loot unconditional last leaf");
                branches.add(new StorageBranch(item,null));continue;
            }
            branches.add(new StorageBranch(item,compiler.predicate(child.get("condition"))));
        }
        var compiled=List.copyOf(branches);
        return c->{
            for(var branch:compiled)if(branch.matches())return List.of(stack(branch.item,1));
            throw new AssertionError("world lens loot missing fallback");
        };
    }

    public static StockBlockLoot load(Path bundle,PinnedVanillaRegistrySnapshot registry)throws IOException {
        if(!registry.verifiedExport())throw new IOException("block loot requires verified stock registries");
        return load(VerifiedVanillaBundle.open(bundle),registry);
    }

    public static StockBlockLoot load(VerifiedVanillaBundle bundle,PinnedVanillaRegistrySnapshot registry)throws IOException {
        if(!registry.verifiedExport())throw new IOException("block loot requires verified stock registries");
        var tables=new HashMap<String,Object>();var predicates=new HashMap<String,Object>();
        var enchantDocs=new HashMap<String,Object>();var smeltingDocs=new HashMap<String,Object>();
        try(var zip=bundle.serverEntries()){
            for(var entry=zip.getNextEntry();entry!=null;entry=zip.getNextEntry()){
                String name=entry.getName();
                String prefix=name.startsWith(TABLES)?TABLES:name.startsWith(PREDICATES)?PREDICATES:
                        name.startsWith(ENCHANTMENTS)?ENCHANTMENTS:name.startsWith(RECIPES)?RECIPES:null;
                if(prefix==null||!name.endsWith(".json"))continue;
                byte[] bytes=zip.readNBytes((1<<20)+1);
                if(bytes.length>1<<20)throw new IOException("stock loot document exceeds limit");
                String key=name.substring(prefix.length(),name.length()-5);
                try{
                    Object doc=JsonReader.parseTree(new String(bytes,StandardCharsets.UTF_8));
                    switch(prefix){
                        case TABLES -> tables.put(key,doc);
                        case PREDICATES -> predicates.put(key,doc);
                        case ENCHANTMENTS -> enchantDocs.put("minecraft:"+key,doc);
                        case RECIPES -> {
                            if(doc instanceof Map<?,?> fields&&"minecraft:smelting".equals(fields.get("type")))
                                smeltingDocs.put(key,doc);
                        }
                        default -> throw new AssertionError(prefix);
                    }
                }catch(IllegalArgumentException malformed){throw new IOException("invalid stock loot document "+name,malformed);}
            }
        }
        if(tables.keySet().stream().noneMatch(k->k.startsWith("blocks/")))throw new IOException("stock block loot missing");
        var items=new HashMap<String,Set<Integer>>();var blocks=new HashMap<String,Set<Integer>>();
        var enchantments=new HashMap<String,Set<Integer>>();
        var itemLists=new HashMap<String,List<Integer>>();
        var enchantLists=new HashMap<String,List<Integer>>();
        for(var group:ConfigurationPackets.readTags(registry.tagPacket())){
            var target=switch(group.registry()){
                case "minecraft:item" -> items;
                case "minecraft:block" -> blocks;
                case "minecraft:enchantment" -> enchantments;
                default -> null;
            };
            if(target!=null)for(var tag:group.tags()){
                target.put(tag.name(),Set.copyOf(tag.ids()));
                if(target==items)itemLists.put(tag.name(),List.copyOf(tag.ids()));
                if(target==enchantments)enchantLists.put(tag.name(),List.copyOf(tag.ids()));
            }
        }
        try{
            var facts=new StockLootItemFacts(enchantDocs,smeltingDocs,itemLists,enchantLists);
            return new StockBlockLoot(tables,predicates,items,blocks,enchantments,facts,StockLootPredicatePlans.load(predicates));
        }catch(StockCraftingRecipes.Unsupported|IllegalArgumentException invalid){
            throw new IOException("invalid stock loot item facts",invalid);
        }
    }

    @FunctionalInterface public interface NeighborState { OptionalInt state(int dx,int dy,int dz); }
    public record BlockContext(boolean entity,NeighborState neighbors,Optional<CompoundTag> blockEntity) {
        public BlockContext { java.util.Objects.requireNonNull(neighbors);java.util.Objects.requireNonNull(blockEntity); }
        public BlockContext(boolean entity,NeighborState neighbors){this(entity,neighbors,Optional.empty());}
    }
    private static final BlockContext DETACHED=new BlockContext(false,(dx,dy,dz)->OptionalInt.empty());
    private record Context(int state,Stack tool,RandomGenerator random,BlockContext block) {}
    private record Loot(int item,int count,List<ScalarItemStacks.Change> patch) {
        Loot(int item,int count){this(item,count,List.of());}
        Stack sample(){return new Stack(item,1,patch);}
        boolean empty(){return item==0||count<=0;}
        String told(){return (empty()?0:count)+" "+StockItemData.name(item);}
        Loot withCount(int n){if(n>4096)throw bad("loot count limit");return new Loot(item,n,patch);}
        Loot set(Component component,ScalarItemStacks.Value value) {
            var next=new java.util.LinkedHashMap<Component,ScalarItemStacks.Value>();
            for(var change:patch)next.put(change.component(),change.value());
            var original=ScalarItemStacks.builtin().item(item).defaults().get(component);
            if(java.util.Objects.equals(original,value))next.remove(component);else next.put(component,value);
            return new Loot(item,count,next.entrySet().stream().map(e->new ScalarItemStacks.Change(e.getKey(),e.getValue())).toList());
        }
    }
    @FunctionalInterface private interface Condition { boolean test(Context c); }
    @FunctionalInterface private interface IntValue { int get(Context c); }
    @FunctionalInterface private interface FloatValue { float get(Context c); }
    @FunctionalInterface private interface Function { List<Loot> apply(List<Loot> in,Context c); }
    @FunctionalInterface private interface Table { List<Loot> generate(Context c); }
    @FunctionalInterface private interface Entry { boolean expand(Context c,Pick choices); }
    private record Candidate(int weight,Table output) {}
    /** Per-roll native output sink. Keep the first positive choice without a
     * list; materialize further candidates only where a weighted draw is needed.
     * A failed composite can already have expanded entries into the sink. */
    private static final class Pick {
        private Candidate first;
        private ArrayList<Candidate> many;
        private int count;
        void reset(){first=null;count=0;if(many!=null)many.clear();}
        void add(Candidate candidate){
            if(candidate.weight<=0)return;
            if(count++==0){first=candidate;return;}
            if(count==2){if(many==null)many=new ArrayList<>(4);many.add(first);}
            many.add(candidate);
        }
        Candidate choose(Context c){
            if(count<=1)return first;
            // Same checked sum after all conditions have been visited.
            int total=0;
            for(var choice:many)total=Math.addExact(total,choice.weight);
            int pick=c.random.nextInt(total);
            for(var choice:many)if((pick-=choice.weight)<0)return choice;
            throw new IllegalStateException("invalid weighted loot draw");
        }
    }
    private record Pool(IntValue rolls,Condition condition,List<Entry> entries,List<Function> functions) {}

    /** Returns immutable stacks. An unsupported or absent table throws before any world mutation. */
    public List<Stack> drops(int state,Stack tool,RandomGenerator random){
        return drops(state,tool,random,DETACHED);
    }
    public List<Stack> drops(int state,Stack tool,RandomGenerator random,BlockContext context){
        int type=blocks.blockType(state);
        String key=blockKeys[type];
        if(key==null)return List.of();
        if(rejectedStorageBlocks.containsKey(key))throw bad("unsupported storage block loot "+key+": "+rejectedStorageBlocks.get(key));
        var selected=storageBlockTables.get(key);
        if(selected!=null)return rollSequence(null,selected,state,tool,random,context);
        var table=blockTables[type];
        if(table==null)throw new UnsupportedLoot("unsupported block loot "+blocks.blockName(type)+": "+rejected.getOrDefault(key,"missing table"));
        return roll(key,table,state,tool,random,context);
    }

    /** Exact item holder membership from the verified stock registry, reused by command tests. */
    Set<Integer> itemTagIds(String name){return tag(itemTags,name);}
    /** Immutable names in the item tag registry used by the executable predicate resolver. */
    public Set<String> itemTagNames(){return itemTags.keySet();}
    /** Names from the existing verified stock reloadable table registry. No
     * compile, context evaluation, RNG advance or new table admission here. */
    public List<String> commandLootTableNames(){return commandLootTableNames;}
    Set<Integer> enchantmentTagIds(String name){return tag(enchantTags,name);}

    /** The existing stock sheep shear has its actual unsheared/color context
     * checked by LiveResidentMobs. Lend the world's root named sequence
     * only for the exact authenticated stock table shape. */
    /** The fixed authenticated ominous trial table has a world-seed
     * caller, not the ordinary named/inline command loot context. */
    boolean stockTrialDispensingReady(){return trialDispensing&&sequences!=null&&selectedLenses==null&&selectedModifiers==null;}
    List<StockTrialDispensing.Weighted> stockTrialDispensing(long seed){
        if(!stockTrialDispensingReady())throw bad("authenticated trial dispensing table required");
        // Native withOptionalRandomSeed: nonzero must bypass its named
        // sequence entirely; exactly zero borrows the server's sequence.
        if(seed!=0)return StockTrialDispensing.roll(new calcite.world.WorldgenRandom.Legacy(seed));
        return sequences.get().withSequence(StockTrialDispensing.TABLE,StockTrialDispensing::roll);
    }
    boolean stockTrialRewardReady(){return trialReward&&sequences!=null&&selectedLenses==null&&selectedModifiers==null;}
    SavedRandomSequences.StockTrialPreview<Stack> previewStockTrialReward(String table){
        if(!stockTrialRewardReady()||!StockTrialRewards.TABLES.contains(table))throw bad("authenticated trial reward tables required");
        return sequences.get().previewStockTrialReward(table,r->StockTrialRewards.roll(table,r));
    }
    boolean stockSoilRootsReady(){return soilRoots&&sequences!=null&&selectedLenses==null&&selectedModifiers==null;}
    Stack stockSoilRoots(){
        if(!stockSoilRootsReady())throw bad("authenticated rooted dirt interaction table required");
        // The fixed one-positive-leaf table draws nothing but borrows/creates
        // its authentic root sequence exactly once, even with blockDrops false.
        return sequences.get().withSequence(StockSoilTool.TABLE,r->StockSoilTool.roots());
    }
    boolean stockPumpkinCarveReady(){return pumpkinCarve&&sequences!=null&&selectedLenses==null&&selectedModifiers==null;}
    Stack stockPumpkinCarve(){
        if(!stockPumpkinCarveReady())throw bad("authenticated pumpkin carving interaction table required");
        return sequences.get().withSequence(StockShearsBlock.TABLE,r->StockShearsBlock.seeds());
    }
    boolean stockSlimeDeathReady(){return slimeDeath&&sequences!=null;}
    int stockSlimeDeathCount(int size){
        if(!stockSlimeDeathReady()||size<1||size>4)throw new IllegalStateException("stock slime loot unavailable");
        // Calx lends this root even when its size condition fails. At
        // size one there is exactly one positive entry; unenchanted
        // attacker adds no enchantment draw and roll selection draws none.
        return sequences.get().withSequence(StockSlimeDeathLoot.SEQUENCE,r->size==1?r.nextInt(3):0);
    }
    boolean stockFarmDeathReady(String species){return sequences!=null&&farmDeath.contains(species);}
    List<Stack> stockFarmDeathDrops(String species,boolean burning,int color,boolean sheared){
        if(!stockFarmDeathReady(species)||color<0||color>=16)throw new IllegalStateException("unverified farm death loot");
        // A nested stock sheep color table is rolled with the root's random.
        // Neither the single positive candidate nor plain non-looting modifier draws.
        return sequences.get().withSequence("minecraft:entities/"+species.substring(10),
                r->StockFarmDeathLoot.roll(species,burning,color,sheared,r));
    }
    boolean stockChickenGiftReady(){return chickenGift&&sequences!=null;}
    String stockChickenGiftItem(String variant){return stockChickenGiftReady()?StockChickenLayLoot.item(variant):null;}
    String stockChickenGift(String variant){
        var item=stockChickenGiftItem(variant);
        if(item==null)throw new IllegalStateException("unverified stock chicken gift");
        // Network.made_sequence plus the single eligible pool entry: the
        // named owner is created if absent, but draws and dirty state do
        // not change. Keep the ordinary saved-data checkpoint policy.
        return sequences.get().withSequence(StockChickenLayLoot.SEQUENCE,random->item);
    }
    boolean stockMooshroomShearingReady(){return mooshroomShearing&&sequences!=null;}
    Stack stockMooshroomShearing(int variant){
        if(!stockMooshroomShearingReady())throw new IllegalStateException("unverified stock mooshroom shear");
        // Both selected child entries have constant five rolls and a
        // single eligible item. Native lends the named root (zero draws).
        return sequences.get().withSequence(StockMooshroomShear.SEQUENCE,random->StockMooshroomShear.mushroom(variant));
    }
    OptionalInt sheepShearingCount(){
        if(!sheepShearing||sequences==null)return OptionalInt.empty();
        return OptionalInt.of(sequences.get().withSequence(StockSheepShearingLoot.SEQUENCE,random->1+random.nextInt(3)));
    }

    // Passive reference for the seven complete authenticated stock table bodies
    // whose only previously missing operation is EnchantWithLevels. Do not lend
    // the selected-world sequence, arbitrary table IDs or any command context.
    enum AuthoredEnchantedTable {
        END_CITY("chests/end_city_treasure"),JUNGLE_TEMPLE("chests/jungle_temple"),
        STRONGHOLD_CORRIDOR("chests/stronghold_corridor"),STRONGHOLD_CROSSING("chests/stronghold_crossing"),
        STRONGHOLD_LIBRARY("chests/stronghold_library"),TRIAL_RARE("chests/trial_chambers/reward_rare"),
        FISHING_TREASURE("gameplay/fishing/treasure");
        final String key;
        AuthoredEnchantedTable(String key){this.key=key;}
    }
    /** Compile only the fixed verified resource. Not a live chest unlock or a command table. */
    java.util.function.Function<RandomGenerator,List<Stack>> authoredRoll(AuthoredEnchantedTable id){
        if(stockPredicateSource==null||itemFunctions==null||selectedLenses!=null||sequences!=null)
            throw bad("authenticated detached stock roll required");
        return authoredPlan(id);
    }
    private java.util.function.Function<RandomGenerator,List<Stack>> authoredPlan(AuthoredEnchantedTable id){
        var compiled=compileTable(id.key,map(documents.get(id.key)),new HashSet<>(),false,true);
        return rng->stacks(compiled.generate(new Context(-1,null,rng,DETACHED)));
    }
    /** Only the six exact verified stock chest resources have this
     * context-free source shape. A nonzero physical chest seed makes
     * its own legacy stream, even when this gameplay table also owns
     * a live sequence supplier. Never call/lend the supplier. */
    StockContainerLootFill.Result seededStockChest(AuthoredEnchantedTable id,long seed){
        if(seed==0||!verifiedContextFreeChest(id))throw bad("authenticated seeded stock chest roll required");
        var random=new java.util.Random(seed);
        return StockContainerLootFill.fill(authoredPlan(id).apply(random),new boolean[27],random);
    }
    private boolean verifiedContextFreeChest(AuthoredEnchantedTable id){
        return id.key.startsWith("chests/")&&stockPredicateSource!=null&&itemFunctions!=null&&
                selectedLenses==null&&selectedModifiers==null&&storageBlockTables.isEmpty()&&rejectedStorageBlocks.isEmpty()&&
                contextFreeChest(map(documents.get(id.key)));
    }
    /** Optional seed zero uses the named authoritative bank, never a
     * derived legacy seed or the default level RNG. */
    SavedRandomSequences.StockChestPreview<StockContainerLootFill.Result> previewStockChestSequence(AuthoredEnchantedTable id){
        if(!verifiedContextFreeChest(id)||sequences==null||
                !("minecraft:"+id.key).equals(sequenceNames.get(id.key)))
            throw bad("authenticated named stock chest sequence required");
        var plan=authoredPlan(id);
        return sequences.get().previewStockPendingChest(sequenceNames.get(id.key),
                random->StockContainerLootFill.fill(plan.apply(random),new boolean[27],random));
    }
    private static final Set<String> SEEDED_CHEST_CONTEXT=Set.of("minecraft:chest","minecraft:item","minecraft:empty","minecraft:uniform",
            "minecraft:set_count","minecraft:enchant_with_levels","minecraft:enchant_randomly","minecraft:set_damage");
    private static boolean contextFreeChest(Object row){
        if(row instanceof Map<?,?> fields){
            if(fields.containsKey("condition")||fields.containsKey("conditions")||fields.containsKey("quality")||fields.containsKey("bonus_rolls"))return false;
            if(fields.get("type") instanceof String type&&!SEEDED_CHEST_CONTEXT.contains(type))return false;
            for(var value:fields.values())if(!contextFreeChest(value))return false;
        }else if(row instanceof List<?> list){for(var value:list)if(!contextFreeChest(value))return false;}
        return true;
    }

    /** Roll a named stock table using the context supplied by a loot command. */
    public List<Stack> namedDrops(String name,Stack tool,RandomGenerator random) {
        String key=local(name);
        if(!documents.containsKey(key))throw bad("unknown loot table "+name);
        var table=table(key,new HashSet<>());
        return roll(key,table,-1,tool,random,DETACHED);
    }

    /** The resource-or-inline-table operand of a stock loot command.
     * Inline tables use the command context, never a fictitious loaded block or tool.
     */
    List<Stack> commandDrops(String argument,RandomGenerator random) {
        if(argument.isEmpty()||argument.length()>32767)throw bad("loot argument length");
        char first=argument.charAt(0);
        if(first!='{'&&first!='"'&&first!='\''&&first!='[')return namedDrops(argument,null,random);
        var parsed=CommandSnbtPrefix.read(argument,0).orElseThrow(()->bad("invalid inline loot table"));
        if(parsed.value()==null||parsed.end()!=argument.length())throw bad("invalid inline loot table");
        if(parsed.value() instanceof StringTag named)return namedDrops(named.value(),null,random);
        if(!(parsed.value() instanceof CompoundTag))throw bad("inline loot table must be a compound");
        var doc=map(commandValue(parsed.value(),null,0));
        validateCommandTable(doc);
        String sequence=doc.containsKey("random_sequence")?SavedRandomSequences.canonical(string(doc.get("random_sequence"))):null;
        if(sequence!=null&&sequences==null)throw bad("inline loot sequence owner unavailable");
        // Compile fully before lending the RNG; malformed operands cannot consume any randomness.
        var compiled=compileTable(null,doc,new HashSet<>());
        return rollSequence(sequence,compiled,-1,null,random,DETACHED);
    }

    @FunctionalInterface interface CommandModifier { Stack apply(Stack original,RandomGenerator random); }

    /** Compile the existing detached stock modifiers before a slot is borrowed.
     * Bare named definitions may come only from the captured selected world
     * pack and through exactly the same bounded compiler. */
    CommandModifier commandModifier(String argument){
        return commandModifier(argument,false);
    }
    /** The existing item modify and source-copy/provider routes only. */
    CommandModifier selectedCommandModifier(String argument){
        return commandModifier(argument,true);
    }
    private CommandModifier commandModifier(String argument,boolean named){
        if(argument.isEmpty()||argument.length()>32767)throw bad("loot modifier length");
        char first=argument.charAt(0);
        if(first!='{'&&first!='['&&first!='"'&&first!='\''){
            if(!named||selectedModifiers==null)throw bad("unsupported named item modifier");
            return selectedModifiers.get(argument).orElseThrow(()->bad("unsupported named item modifier "+argument));
        }
        var read=CommandSnbtPrefix.read(argument,0).orElseThrow(()->bad("invalid item modifier"));
        if(read.value()==null||read.end()!=argument.length()||
                (!(read.value() instanceof CompoundTag)&&!(read.value() instanceof ListTag)))
            throw bad("unsupported named item modifier");
        return compileCommandModifier(commandValue(read.value(),null,0));
    }

    private CommandModifier compileCommandModifier(Object raw){
        return compileCommandModifier(raw,null);
    }
    private CommandModifier compileCommandModifier(Object raw,StockLootItemFacts.Smelting selectedSmelt){
        var holder=Map.of("modifier",raw);
        commandModifiers(holder);
        var compiled=functions(raw,selectedSmelt);
        return (original,random)->{
            // Native modify_asking invokes the modifier even for ItemStack.EMPTY.
            var start=original==null?new Loot(0,0):new Loot(original.item(),original.count(),original.patch());
            var result=apply(List.of(start),compiled,new Context(-1,null,random,DETACHED));
            if(result.isEmpty())return null;
            if(result.size()!=1)throw bad("single slot modifier produced multiple stacks");
            var made=result.getFirst();
            if(made.empty())return null;
            int maximum=ScalarItemStacks.builtin().effective(made.sample(),Component.MAX_STACK_SIZE)
                    instanceof ScalarItemStacks.NumberValue n?n.value():1;
            return new Stack(made.item(),Math.min(maximum,made.count()),made.patch());
        };
    }

    /** Selected direct modifier definitions live only for the captured world
     * pack epoch. No dynamic directory reads, generic registry, or external
     * modifier references/context. Only actual names consume cache entries. */
    private static final class ModifierSource {
        private final calcite.pack.ServerDataPacks packs;
        private final StockBlockLoot compiler;
        private final boolean stockFacts;
        private Optional<StockLootItemFacts.Smelting> selectedSmelt;
        private List<String> captured;
        private List<String> admitted;
        private final Map<String,Optional<CommandModifier>> compiled=new HashMap<>();
        ModifierSource(calcite.pack.ServerDataPacks packs,StockBlockLoot compiler){
            this.packs=packs;this.compiler=compiler;stockFacts=packs.stockItemModifierFactsUnchanged();
        }
        private List<String> names(){
            if(captured==null)captured=packs.selectedItemModifierNames(4096,8L<<20).orElse(List.of());
            return captured;
        }
        synchronized Optional<CommandModifier> get(String raw){
            // Same validated resource spelling as the selected predicate
            // reader. Leading omitted namespace is native; no path traversal.
            final String name;
            try{name=LensPredicates.canonical(raw.startsWith(":")?"minecraft"+raw:raw);}
            catch(UnsupportedLoot|IllegalArgumentException refused){return Optional.empty();}
            if(java.util.Collections.binarySearch(names(),name)<0)return Optional.empty();
            return compiled.computeIfAbsent(name,this::compile);
        }
        private Optional<CommandModifier> compile(String name){
            int colon=name.indexOf(':');
            var raw=packs.resource(name.substring(0,colon),"item_modifier/"+name.substring(colon+1)+".json");
            if(raw.isEmpty()||raw.orElseThrow().length>32767)return Optional.empty();
            try{
                // Bound stack depth before the ordinary lexical JSON reader,
                // retaining its exact number tokens and duplicate-key ordering.
                String text=StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(raw.orElseThrow())).toString();
                int depth=0;boolean quoted=false,escaped=false;
                for(int i=0;i<text.length();i++){
                    char c=text.charAt(i);
                    if(quoted){
                        if(escaped)escaped=false;
                        else if(c=='\\')escaped=true;
                        else if(c=='"')quoted=false;
                    }else if(c=='"')quoted=true;
                    else if(c=='{'||c=='['){if(++depth>32)return Optional.empty();}
                    else if(c=='}'||c==']'){if(--depth<0)return Optional.empty();}
                }
                if(depth!=0||quoted)return Optional.empty();
                Object value=modifierJsonValue(JsonReader.parseTree(text),null,0);
                if(!(value instanceof Map<?,?>)&&!(value instanceof List<?>))return Optional.empty();
                StockLootItemFacts.Smelting smelt=null;
                if(!stockFacts) {
                    for(Object row:value instanceof List<?> entries?entries:List.of(value)){
                        var f=map(row);
                        String type=string(f.containsKey("function")?f.get("function"):f.get("type"));
                        if(type.equals("minecraft:enchant_randomly"))return Optional.empty();
                        if(type.equals("minecraft:furnace_smelt")){
                            if(compiler.itemFunctions==null)return Optional.empty();
                            if(selectedSmelt==null)selectedSmelt=compiler.itemFunctions.selectedSmelting(packs);
                            if(selectedSmelt.isEmpty())return Optional.empty();
                            smelt=selectedSmelt.get();
                        }
                    }
                }
                return Optional.of(compiler.compileCommandModifier(value,smelt));
            }catch(java.nio.charset.CharacterCodingException|UnsupportedLoot|IllegalArgumentException refused){
                return Optional.empty();
            }
        }
        synchronized List<String> admittedNames(){
            if(admitted==null){
                var found=new ArrayList<String>();
                for(String name:names())if(get(name).isPresent())found.add(name);
                admitted=List.copyOf(found);
            }
            return admitted;
        }
    }

    private static Object modifierJsonValue(Object value,String key,int depth){
        if(depth>32)throw bad("item modifier nesting limit");
        if(value instanceof Map<?,?> raw){
            var out=new HashMap<String,Object>();
            map(raw).forEach((name,held)->out.put(name,modifierJsonValue(held,name,depth+1)));
            return out;
        }
        if(value instanceof List<?> raw){
            var out=new ArrayList<Object>(raw.size());
            for(Object held:raw)out.add(modifierJsonValue(held,null,depth+1));
            return out;
        }
        if(value instanceof String text&&key!=null&&RESOURCE_TYPE_FIELDS.contains(key)&&text.indexOf(':')<0)
            return "minecraft:"+text;
        if(value==null)throw bad("null item modifier value");
        return value;
    }

    public List<String> selectedItemModifierNames(){
        return selectedModifiers==null?List.of():selectedModifiers.admittedNames();
    }

    private List<Stack> roll(String key,Table table,int state,Stack tool,RandomGenerator fallback,BlockContext context) {
        return rollSequence(sequenceNames.get(key),table,state,tool,fallback,context);
    }
    private List<Stack> rollSequence(String sequence,Table table,int state,Stack tool,RandomGenerator fallback,BlockContext context) {
        if(sequences!=null&&sequence!=null)
            return sequences.get().withSequence(sequence,random->stacks(table.generate(new Context(state,tool,random,context))));
        return stacks(table.generate(new Context(state,tool,java.util.Objects.requireNonNull(fallback),context)));
    }
    // Native inline LootContext with no tool/block entity: admit only operations for which
    // this owner actually supplies the complete context. Context-dependent modifiers and named
    // references inside inline data need the native typed validation/pack epoch, not a false match.
    private static final Set<String> COMMAND_MODIFIERS=Set.of("minecraft:set_count","minecraft:limit_count",
            "minecraft:set_damage","minecraft:enchant_randomly","minecraft:furnace_smelt");
    private static void validateCommandTable(Map<String,Object> doc){
        String type=optionalString(doc.get("type"),"minecraft:generic");
        if(!Set.of("minecraft:generic","minecraft:command").contains(type))throw bad("unsupported inline loot context "+type);
        commandModifiers(doc);
        for(var raw:list(doc.getOrDefault("pools",List.of()))){
            var p=map(raw);commandModifiers(p);commandConditions(p);
            for(var entry:list(p.get("entries")))validateCommandEntry(map(entry));
        }
    }
    private static void validateCommandEntry(Map<String,Object> e){
        String type=string(e.get("type"));
        switch(type){
            case "minecraft:item","minecraft:empty" -> {}
            case "minecraft:alternatives","minecraft:sequence","minecraft:group" -> {
                for(var child:list(e.get("children")))validateCommandEntry(map(child));
            }
            default -> throw bad("unsupported inline loot entry "+type);
        }
        commandModifiers(e);commandConditions(e);
    }
    private static void commandModifiers(Map<String,Object> parent){
        var raw=parent.containsKey("modifier")?parent.get("modifier"):parent.get("functions");
        if(raw==null)return;
        for(var value:raw instanceof List<?> l?l:List.of(raw)){
            var f=map(value);String type=string(f.containsKey("function")?f.get("function"):f.get("type"));
            if(!COMMAND_MODIFIERS.contains(type))throw bad("unsupported inline loot modifier "+type);
            commandConditions(f);
        }
    }
    private static void commandConditions(Map<String,Object> parent){
        if(parent.containsKey("conditions"))for(var raw:list(parent.get("conditions")))validateCommandCondition(map(raw));
        if(parent.containsKey("condition"))validateCommandCondition(map(parent.get("condition")));
    }
    private static void validateCommandCondition(Map<String,Object> f){
        String type=string(f.containsKey("condition")?f.get("condition"):f.get("type"));
        switch(type){
            case "minecraft:random_chance" -> checkKeys(f,Set.of("type","condition","chance"));
            case "minecraft:inverted" -> {
                checkKeys(f,Set.of("type","condition","term"));
                validateCommandCondition(map(f.get("term")));
            }
            case "minecraft:all_of","minecraft:any_of" -> {
                checkKeys(f,Set.of("type","condition","terms"));
                for(var raw:list(f.get("terms")))validateCommandCondition(map(raw));
            }
            default -> throw bad("unsupported inline loot condition "+type);
        }
    }
    private static final Set<String> RESOURCE_TYPE_FIELDS=Set.of("type","condition","function");
    private static final Set<String> BOOLEAN_FIELDS=Set.of("add","only_compatible","include_additional_cost_component",
            "use_input_count","expand");
    private static Object commandValue(Tag tag,String key,int depth){
        if(depth>32)throw bad("inline loot nesting limit");
        if(tag instanceof CompoundTag compound){
            var out=new HashMap<String,Object>();
            compound.children().forEach((name,value)->out.put(name,commandValue(value,name,depth+1)));
            return out;
        }
        if(tag instanceof ListTag list){
            var out=new ArrayList<Object>(list.elements().size());
            for(var value:list.elements()){
                // NBT encodes heterogeneous lists as anonymous compound wrappers.
                if(value instanceof CompoundTag c&&c.children().size()==1&&c.children().containsKey(""))value=c.children().get("");
                out.add(commandValue(value,null,depth+1));
            }
            return out;
        }
        if(tag instanceof StringTag text){
            String value=text.value();
            if(key!=null&&RESOURCE_TYPE_FIELDS.contains(key)&&value.indexOf(':')<0)return "minecraft:"+value;
            return value;
        }
        Number number=switch(tag){
            case ByteTag n->n.value();case ShortTag n->n.value();case IntTag n->n.value();
            case LongTag n->n.value();case FloatTag n->n.value();case DoubleTag n->n.value();
            default -> throw bad("unsupported inline loot NBT value");
        };
        if(key!=null&&BOOLEAN_FIELDS.contains(key))return number.doubleValue()!=0;
        return new JsonReader.NumberToken(number.toString());
    }
    private static List<Stack> stacks(List<Loot> loot) {
        var out=new ArrayList<Stack>();
        for(var part:loot){
            if(part.count()>4096)throw bad("loot count limit");
            if(part.empty())continue;
            var sample=part.sample();
            int max=ScalarItemStacks.builtin().effective(sample,Component.MAX_STACK_SIZE) instanceof ScalarItemStacks.NumberValue n?n.value():1;
            for(int left=part.count();left>0;left-=max){
                out.add(left==1?sample:new Stack(part.item(),Math.min(left,max),part.patch()));
                if(out.size()>4096)throw bad("loot output limit");
            }
        }
        return List.copyOf(out);
    }
    public boolean supports(int state){
        int type=blocks.blockType(state);
        String key=blockKeys[type];
        return key==null||!rejectedStorageBlocks.containsKey(key)&&(storageBlockTables.containsKey(key)||blockTables[type]!=null);
    }

    boolean supportsBerryHarvest(int state){
        String key=StockBerryHarvest.table(state);
        return key!=null&&sequences!=null&&tables.containsKey(key);
    }
    List<Stack> berryHarvest(int state,RandomGenerator level){
        if(!supportsBerryHarvest(state))throw bad("unsupported stock berry harvest state");
        String key=StockBerryHarvest.table(state);
        return roll(key,tables.get(key),state,null,level,DETACHED);
    }

    public Optional<String> tableName(int state) {
        String key=blockKeys[blocks.blockType(state)];
        return key==null?Optional.empty():Optional.of("minecraft:"+key);
    }

    private Table table(String key,Set<String> visiting){
        if(!visiting.add("table:"+key))throw bad("recursive loot table "+key);
        try{
            return compileTable(key,map(documents.get(key)),visiting);
        }finally{visiting.remove("table:"+key);}
    }
    private Table compileTable(String key,Map<String,Object> doc,Set<String> visiting){
        return compileTable(key,doc,visiting,false);
    }
    private Table compileTable(String key,Map<String,Object> doc,Set<String> visiting,boolean berryHarvest){
        return compileTable(key,doc,visiting,berryHarvest,false);
    }
    private Table compileTable(String key,Map<String,Object> doc,Set<String> visiting,boolean berryHarvest,boolean authored){
        checkKeys(doc,Set.of("type","pools","functions","modifier","random_sequence"));
        String type=optionalString(doc.get("type"),"minecraft:block");
        if(berryHarvest&&!type.equals("minecraft:block_interact"))throw bad("stock berry loot context "+type);
        if(!berryHarvest&&!Set.of("minecraft:block","minecraft:generic","minecraft:chest","minecraft:fishing",
                "minecraft:entity","minecraft:gift","minecraft:barter","minecraft:archaeology",
                "minecraft:equipment","minecraft:command").contains(type))throw bad("loot context "+type);
        if(key!=null&&key.startsWith("blocks/infested_")){
            int state=blocks.blockStates().decode(new StringTag("minecraft:"+key.substring("blocks/".length())));
            var host=InfestedBlocks.hostOf(state);
            if(host.isPresent()){
                int item=itemId(blocks.blockName(blocks.blockType(host.getAsInt())));
                var silk=predicate("minecraft:tool/can_silk_touch",visiting);
                return c->silk.test(c)?List.of(stack(item,1)):List.of();
            }
        }
        var pools=new ArrayList<Pool>();
        for(var raw:list(doc.getOrDefault("pools",List.of()))){
            var p=map(raw);checkKeys(p,Set.of("rolls","bonus_rolls","conditions","condition","entries","functions","modifier"));
            if(p.containsKey("bonus_rolls")&&number(p.get("bonus_rolls"))!=0)throw bad("nonzero bonus rolls");
            var entries=new ArrayList<Entry>();
            for(var e:list(p.get("entries")))entries.add(entry(e,visiting,List.of(),authored));
            pools.add(new Pool(value(p.getOrDefault("rolls",new JsonReader.NumberToken("1"))),
                    combinedConditions(p,visiting),List.copyOf(entries),modifiers(p,authored)));
        }
        var functions=modifiers(doc,authored);
        return c->{
            var out=new ArrayList<Loot>();
            var choices=new Pick();
            for(var p:pools)if(p.condition.test(c)){
                int rolls=p.rolls.get(c);if(rolls<0||rolls>1024)throw bad("loot roll limit");
                for(int i=0;i<rolls;i++){
                    choices.reset();
                    for(var e:p.entries)e.expand(c,choices);
                    var selected=choices.choose(c);
                    if(selected==null)continue;
                    var rolled=apply(selected.output.generate(c),p.functions,c);
                    // Every admitted inline candidate emits at most one stack. Native adjusts
                    // its output with the outer table modifier before making the next roll.
                    out.addAll(key==null?apply(rolled,functions,c):rolled);
                    if(out.size()>4096)throw bad("loot output limit");
                }
            }
            return key==null?out:apply(out,functions,c);
        };
    }

    // Compose the immutable modifier wrappers once in native inner-to-outer
    // order, not a new closure and candidate for every expanded entry.
    private static List<Function> chained(List<Function> inner,List<Function> outer){
        if(inner.isEmpty())return outer;
        if(outer.isEmpty())return inner;
        var all=new ArrayList<Function>(inner.size()+outer.size());all.addAll(inner);all.addAll(outer);
        return List.copyOf(all);
    }
    private static Candidate candidate(int weight,Table output,List<Function> functions){
        return new Candidate(weight,functions.isEmpty()?output:c->apply(output.generate(c),functions,c));
    }
    private static Entry leaf(Candidate candidate){
        return (c,out)->{out.add(candidate);return true;};
    }
    private Entry entry(Object raw,Set<String> visiting,List<Function> outer,boolean authored){
        var f=map(raw);
        checkKeys(f,Set.of("type","name","value","children","conditions","condition","functions","modifier","function","weight","quality","expand"));
        String type=string(f.get("type"));
        Condition condition=combinedConditions(f,visiting);
        var functions=chained(modifiers(f,authored),outer);
        if(f.containsKey("function"))throw bad("singular entry function");
        int weight=integer(f.getOrDefault("weight",new JsonReader.NumberToken("1")));
        if(weight<0||integer(f.getOrDefault("quality",new JsonReader.NumberToken("0")))!=0)throw bad("entry weight or quality");
        final Entry body;
        switch(type){
            case "minecraft:item" -> {
                int id=itemId(string(f.get("name")));
                var result=List.of(stack(id,1));
                body=leaf(candidate(weight,x->result,functions));
            }
            case "minecraft:dynamic" -> {
                if(!"minecraft:sherds".equals(string(f.get("name"))))throw bad("unsupported dynamic loot");
                body=leaf(candidate(weight,StockBlockLoot::dynamicSherds,functions));
            }
            case "minecraft:empty" -> body=leaf(candidate(weight,x->List.of(),functions));
            case "minecraft:tag" -> {
                var ids=tag(itemTags,string(f.get("name")));
                boolean expand=bool(f.getOrDefault("expand",Boolean.FALSE));
                var sorted=ids.stream().sorted().toList();
                if(expand){
                    var expanded=new Candidate[sorted.size()];
                    for(int i=0;i<expanded.length;i++){
                        var result=List.of(stack(sorted.get(i),1));
                        expanded[i]=candidate(weight,x->result,functions);
                    }
                    body=(c,out)->{for(var choice:expanded)out.add(choice);return true;};
                }else{
                    var result=sorted.stream().map(id->stack(id,1)).toList();
                    body=leaf(candidate(weight,x->result,functions));
                }
            }
            case "minecraft:loot_table" -> {
                String key=local(string(f.containsKey("value")?f.get("value"):f.get("name")));
                Table nested=table(key,visiting);
                body=leaf(candidate(weight,nested,functions));
            }
            case "minecraft:alternatives","minecraft:sequence","minecraft:group" -> {
                var rawChildren=list(f.get("children"));
                var children=new Entry[rawChildren.size()];
                for(int i=0;i<children.length;i++)children[i]=entry(rawChildren.get(i),visiting,functions,authored);
                body=switch(type){
                    case "minecraft:alternatives" -> (c,out)->{
                        // Native alternatives stop at the first successful child, but
                        // retain any candidates already expanded by a failed sequence.
                        for(var child:children)if(child.expand(c,out))return true;
                        return false;
                    };
                    case "minecraft:sequence" -> (c,out)->{
                        for(var child:children)if(!child.expand(c,out))return false;
                        return true;
                    };
                    default -> (c,out)->{
                        if(children.length==1)return children[0].expand(c,out);
                        for(var child:children)child.expand(c,out);
                        return true;
                    };
                };
            }
            default -> throw bad("entry type "+type);
        }
        return (c,out)->condition.test(c)&&body.expand(c,out);
    }

    private Condition combinedConditions(Map<String,Object> fields,Set<String> visiting){
        var many=conditions(fields.get("conditions"),visiting);
        if(!fields.containsKey("condition"))return many;
        var one=condition(fields.get("condition"),visiting);
        return c->many.test(c)&&one.test(c);
    }
    private Condition conditions(Object raw,Set<String> visiting){
        if(raw==null)return c->true;
        var terms=new ArrayList<Condition>();
        for(var one:list(raw))terms.add(condition(one,visiting));
        var compiled=terms.toArray(Condition[]::new);
        return c->{for(var term:compiled)if(!term.test(c))return false;return true;};
    }
    private Condition condition(Object raw,Set<String> visiting){
        if(raw instanceof String ref)return predicate(ref,visiting);
        var f=map(raw);
        String type=string(f.containsKey("condition")?f.get("condition"):f.get("type"));
        if(predicates.containsKey(local(type)))return predicate(type,visiting);
        return switch(type){
            case "minecraft:survives_explosion" -> c->true;
            case "minecraft:reference" -> predicate(string(f.get("name")),visiting);
            case "minecraft:inverted" -> {
                var term=condition(f.get("term"),visiting);yield c->!term.test(c);
            }
            case "minecraft:any_of","minecraft:all_of" -> {
                var terms=new ArrayList<Condition>();
                for(var term:list(f.get("terms")))terms.add(condition(term,visiting));
                var compiled=terms.toArray(Condition[]::new);
                yield type.equals("minecraft:any_of")?c->{for(var term:compiled)if(term.test(c))return true;return false;}:
                        c->{for(var term:compiled)if(!term.test(c))return false;return true;};
            }
            case "minecraft:random_chance" -> {
                float chance=(float)number(f.get("chance"));if(chance<0||chance>1)throw bad("chance");
                yield c->c.random.nextFloat()<chance;
            }
            case "minecraft:match_tool" -> toolPredicate(f.get("predicate"));
            case "minecraft:block_state_property" -> {
                var states=blockCondition(f.get("block"),f.get("properties"));
                yield c->states.test(c.state);
            }
            case "minecraft:match_block" -> {
                checkKeys(f,Set.of("type","condition","blocks","state"));
                var states=blockCondition(f.get("blocks"),f.get("state"));
                yield c->states.test(c.state);
            }
            case "minecraft:entity_properties" -> {
                checkKeys(f,Set.of("type","condition","entity","predicate"));
                if(!"this".equals(string(f.get("entity")))||!map(f.get("predicate")).isEmpty())
                    throw bad("unsupported entity predicate");
                yield c->c.block.entity;
            }
            case "minecraft:location_check" -> {
                checkKeys(f,Set.of("type","condition","offsetX","offsetY","offsetZ","predicate"));
                int x=integer(f.getOrDefault("offsetX",new JsonReader.NumberToken("0")));
                int y=integer(f.getOrDefault("offsetY",new JsonReader.NumberToken("0")));
                int z=integer(f.getOrDefault("offsetZ",new JsonReader.NumberToken("0")));
                if(Math.abs((long)x)>16||Math.abs((long)y)>16||Math.abs((long)z)>16)throw bad("loot location offset");
                var predicate=map(f.get("predicate"));checkKeys(predicate,Set.of("block"));
                var block=map(predicate.get("block"));checkKeys(block,Set.of("blocks","state"));
                var states=blockCondition(block.get("blocks"),block.get("state"));
                yield c->{
                    var found=c.block.neighbors.state(x,y,z);
                    return found.isPresent()&&states.test(found.getAsInt());
                };
            }
            case "minecraft:table_bonus" -> {
                String enchant=string(f.get("enchantment"));
                var rawChances=list(f.get("chances"));var chances=new float[rawChances.size()];
                for(int i=0;i<chances.length;i++)chances[i]=(float)number(rawChances.get(i));
                if(chances.length==0)throw bad("empty table bonus");
                yield c->c.random.nextFloat()<chances[Math.min(enchant(c.tool,enchant),chances.length-1)];
            }
            default -> throw bad("condition "+type);
        };
    }
    private IntPredicate blockCondition(Object holders,Object rawProperties) {
        var allowed=new HashSet<Integer>();
        if(holders==null){for(int i=0;i<blocks.blockTypeCount();i++)allowed.add(i);}
        else addBlockTypes(holders,allowed);
        var properties=rawProperties==null?Map.<String,Object>of():map(rawProperties);
        for(var value:properties.values())if(!(value instanceof String))throw bad("block property range");
        var states=new BitSet();
        for(int type:allowed) {
            int first=firstState(type),end=firstState(type+1);
            if(properties.isEmpty()){states.set(first,end);continue;}
            for(int id=first;id<end;id++){
                String text=blocks.commandText(id);
                boolean matches=true;
                for(var p:properties.entrySet())if(!hasProperty(text,p.getKey(),(String)p.getValue())){
                    matches=false;break;
                }
                if(matches)states.set(id);
            }
        }
        return state->state>=0&&states.get(state);
    }
    private int firstState(int type){
        int low=0,high=blocks.blockStates().size();
        while(low<high){int middle=(low+high)>>>1;if(blocks.blockType(middle)<type)low=middle+1;else high=middle;}
        return low;
    }
    private void addBlockTypes(Object holders,Set<Integer> out) {
        if(holders instanceof List<?> entries){for(Object entry:entries)addBlockTypes(entry,out);return;}
        String name=string(holders);
        if(name.startsWith("#")){out.addAll(tag(blockTags,name.substring(1)));return;}
        int type=blocks.blockTypeId(name.contains(":")?name:"minecraft:"+name);
        if(type<0)throw bad("unknown block "+name);
        out.add(type);
    }
    private Condition predicate(String ref,Set<String> visiting){
        String key=local(ref);
        var stock=stockPredicatePlans.get(key);
        if(stock!=null)return stock;
        if(!visiting.add("predicate:"+key))throw bad("recursive predicate "+key);
        try{return condition(predicates.get(key),visiting);}
        finally{visiting.remove("predicate:"+key);}
    }
    StockLootItemFacts stockItemFacts(){return itemFunctions;}
    StockLootPredicatePlans stockPredicateSource(){return stockPredicateSource;}
    boolean stockPredicate(String id,int state,Stack tool){
        var plan=stockPredicatePlans.get(local(id));
        if(plan==null)throw bad("unknown verified stock predicate "+id);
        return plan.test(new Context(state,tool,null,DETACHED));
    }
    private Condition toolPredicate(Object raw){
        var f=map(raw);checkKeys(f,Set.of("items","predicates","components"));
        Set<Integer> allowed=f.containsKey("items")?itemSet(f.get("items")):null;
        var checks=new ArrayList<Condition>();
        if(f.containsKey("components")&&!map(f.get("components")).isEmpty()){
            var exact=map(f.get("components"));
            // Only these exact value shapes have a stock comparator/codec path here.
            if(!Set.of("minecraft:custom_name","custom_name","minecraft:item_name","item_name",
                    "minecraft:lore","lore","minecraft:custom_data","custom_data").containsAll(exact.keySet()))
                throw bad("tool components");
            var predicate=calcite.wire.StockItemLock.fromFields(Map.of("components",exact));
            if(predicate==null)throw bad("tool components");
            checks.add(c->predicate.matches(c.tool));
        }
        if(f.containsKey("predicates")){
            for(var p:map(f.get("predicates")).entrySet()){
                if(!p.getKey().equals("minecraft:enchantments"))throw bad("tool predicate "+p.getKey());
                for(var e:list(p.getValue())){
                    var spec=map(e);checkKeys(spec,Set.of("enchantments","levels"));
                    String name=string(spec.get("enchantments"));
                    var levels=spec.containsKey("levels")?range(spec.get("levels")):(java.util.function.IntPredicate)n->true;
                    if(name.startsWith("#")){
                        var ids=tag(enchantTags,name.substring(1));
                        checks.add(c->ids.stream().anyMatch(id->levels.test(enchant(c.tool,StockEnchantmentRegistry.builtin().name(id)))));
                    }else checks.add(c->{int n=enchant(c.tool,name);return n>0&&levels.test(n);});
                }
            }
        }
        return c->c.tool!=null&&(allowed==null||allowed.contains(c.tool.item()))&&checks.stream().allMatch(t->t.test(c));
    }

    private List<Function> modifiers(Map<String,Object> fields,boolean authored) {
        if(fields.containsKey("functions")&&fields.containsKey("modifier"))throw bad("ambiguous loot modifiers");
        return functions(fields.containsKey("modifier")?fields.get("modifier"):fields.get("functions"),null,authored);
    }
    private List<Function> functions(Object raw,StockLootItemFacts.Smelting selectedSmelt){
        return functions(raw,selectedSmelt,false);
    }
    private List<Function> functions(Object raw,StockLootItemFacts.Smelting selectedSmelt,boolean authored){
        if(raw==null)return List.of();
        var out=new ArrayList<Function>();
        for(var one:raw instanceof List<?> entries?entries:List.of(raw)){
            var f=map(one);
            String type=string(f.containsKey("function")?f.get("function"):f.get("type"));
            Function operation=switch(type){
                case "minecraft:explosion_decay" -> (in,c)->in;
                case "minecraft:set_count" -> {
                    var n=value(f.get("count"));boolean add=bool(f.getOrDefault("add",Boolean.FALSE));
                    yield (in,c)->in.stream().map(s->s.withCount(add?s.count()+n.get(c):n.get(c))).toList();
                }
                case "minecraft:enchant_with_levels" -> {
                    if(!authored||itemFunctions==null)throw bad("loot function "+type);
                    checkKeys(f,Set.of("type","function","conditions","condition","levels","options"));
                    var cost=value(f.get("levels"));int[] source=itemFunctions.options(f.get("options"));
                    yield (in,c)->in.stream().map(s->enchantWithLevels(s,c,cost.get(c),source)).toList();
                }
                case "minecraft:enchant_randomly" -> {
                    checkKeys(f,Set.of("type","function","conditions","condition","options","only_compatible","include_additional_cost_component"));
                    if(itemFunctions==null)throw bad("missing enchantment loot facts");
                    int[] options=itemFunctions.options(f.get("options"));
                    boolean compatible=bool(f.getOrDefault("only_compatible",Boolean.TRUE));
                    // Block and ordinary loot-command contexts never supply additional trade cost.
                    bool(f.getOrDefault("include_additional_cost_component",Boolean.FALSE));
                    yield (in,c)->in.stream().map(s->enchantRandomly(s,c,options,compatible)).toList();
                }
                case "minecraft:set_damage" -> {
                    checkKeys(f,Set.of("type","function","conditions","condition","damage","add"));
                    var amount=floatValue(f.getOrDefault("damage",new JsonReader.NumberToken("0")));
                    boolean add=bool(f.getOrDefault("add",Boolean.FALSE));
                    yield (in,c)->in.stream().map(s->setDamage(s,c,amount,add)).toList();
                }
                case "minecraft:furnace_smelt" -> {
                    checkKeys(f,Set.of("type","function","conditions","condition","use_input_count"));
                    if(itemFunctions==null)throw bad("missing smelting loot facts");
                    boolean each=bool(f.getOrDefault("use_input_count",Boolean.TRUE));
                    var recipes=selectedSmelt==null?(StockLootItemFacts.Smelting)itemFunctions::smelting:selectedSmelt;
                    yield (in,c)->in.stream().map(s->smelt(s,each,recipes)).toList();
                }
                case "minecraft:copy_components" -> {
                    checkKeys(f,Set.of("type","function","conditions","condition","source","include","exclude"));
                    var include=list(f.get("include")).stream().map(StockBlockLoot::string).toList();
                    boolean banner=include.equals(List.of("minecraft:custom_name","minecraft:item_name","minecraft:tooltip_display",
                            "minecraft:banner_patterns","minecraft:rarity"));
                    boolean shulker=include.equals(List.of("minecraft:custom_name","minecraft:container",
                            "minecraft:lock","minecraft:container_loot"));
                    boolean skull=include.equals(List.of("minecraft:profile","minecraft:note_block_sound","minecraft:custom_name"));
                    boolean hive=include.equals(List.of("minecraft:bees"));
                    boolean pot=include.equals(List.of("minecraft:pot_decorations"));
                    if(!"block_entity".equals(string(f.get("source")))||
                            (!banner&&!shulker&&!skull&&!hive&&!pot&&!List.of("minecraft:custom_name").equals(include))||
                            (f.containsKey("exclude")&&!list(f.get("exclude")).isEmpty()))
                        throw bad("unsupported block entity copy components");
                    yield (in,c)->copyComponents(in,c,include,banner,shulker,skull,hive,pot);
                }
                case "minecraft:copy_state" -> {
                    checkKeys(f,Set.of("type","function","conditions","condition","block","properties"));
                    String block=string(f.get("block"));
                    String property;
                    if(List.of("copper_golem_pose").equals(list(f.get("properties")))&&
                            ScalarItemStacks.liveBlockState(block,new StockItemMetadata.Properties(Map.of("copper_golem_pose","standing"))))
                        property="copper_golem_pose";
                    else if(List.of("honey_level").equals(list(f.get("properties")))&&
                            ScalarItemStacks.liveBlockState(block,new StockItemMetadata.Properties(Map.of("honey_level","0"))))
                        property="honey_level";
                    else throw bad("unsupported block state copy");
                    int blockType=blocks.blockTypeId(block),first=firstState(blockType),end=firstState(blockType+1);
                    var values=new StockItemMetadata.Properties[end-first];
                    for(int state=first;state<end;state++){
                        String text=blocks.commandText(state);
                        int index=text.indexOf(property+"=");
                        if(index<0)throw bad("missing copied stock block property");
                        int start=index+property.length()+1,stop=text.indexOf(',',start);
                        if(stop<0)stop=text.indexOf(']',start);
                        values[state-first]=new StockItemMetadata.Properties(Map.of(property,text.substring(start,stop)));
                    }
                    yield (in,c)->{
                        if(c.state<0)return in;
                        if(c.state<first||c.state>=end)throw bad("copy state block differs");
                        var value=values[c.state-first];
                        return in.stream().map(s->s.set(Component.BLOCK_STATE,value)).toList();
                    };
                }
                case "minecraft:limit_count" -> {
                    var limit=rangeBounds(f.get("limit"));
                    yield (in,c)->in.stream().map(s->s.withCount(Math.clamp(s.count(),limit[0],limit[1]))).toList();
                }
                case "minecraft:apply_bonus" -> {
                    String enchant=string(f.get("enchantment")), formula=string(f.get("formula"));
                    var params=f.containsKey("parameters")?map(f.get("parameters")):Map.<String,Object>of();
                    int multiplier=params.containsKey("bonusMultiplier")?integer(params.get("bonusMultiplier")):1;
                    int extra=params.containsKey("extra")?integer(params.get("extra")):0;
                    float probability=params.containsKey("probability")?(float)number(params.get("probability")):0;
                    if(!Set.of("minecraft:ore_drops","minecraft:uniform_bonus_count","minecraft:binomial_with_bonus_count").contains(formula)
                            ||multiplier<0||multiplier>64||extra<0||extra>64||probability<0||probability>1)
                        throw bad("bonus formula "+formula);
                    yield (in,c)->{
                        int level=enchant(c.tool,enchant);
                        var result=new ArrayList<Loot>();
                        for(var s:in){
                            int count=s.count();
                            if(formula.equals("minecraft:ore_drops")){
                                if(level>0)count*=Math.max(0,c.random.nextInt(level+2)-1)+1;
                            }else if(formula.equals("minecraft:uniform_bonus_count"))
                                count+=c.random.nextInt(Math.addExact(Math.multiplyExact(multiplier,level),1));
                            else for(int i=0;i<level+extra;i++)if(c.random.nextFloat()<probability)count++;
                            result.add(s.withCount(count));
                        }
                        return result;
                    };
                }
                default -> throw bad("function "+type);
            };
            if(f.containsKey("conditions")||f.containsKey("condition")){
                var gate=combinedConditions(f,new HashSet<>());var op=operation;
                operation=(in,c)->gate.test(c)?op.apply(in,c):in;
            }
            out.add(operation);
        }
        return List.copyOf(out);
    }
    private Loot enchantWithLevels(Loot s,Context c,int cost,int[] source){
        boolean book=s.item()==BOOK;
        var picked=itemFunctions.select(s.sample(),cost,source,c.random);
        if(book)s=new Loot(ENCHANTED_BOOK,1);
        for(var pick:picked)s=upgradeEnchantment(s,pick.id(),pick.level());
        return s;
    }
    private Loot enchantRandomly(Loot s,Context c,int[] options,boolean compatible){
        var book=s.item()==BOOK;
        // Holder-set order is significant. Two passes allocate nothing per stack and use exactly
        // one selection draw (including a singleton) followed by a level draw when max > 1.
        int count=0;
        for(int id:options)if(book||!compatible||itemFunctions.supports(id,s.item()))count++;
        if(count==0){
            LOG.log(System.Logger.Level.WARNING,"Couldn't find a compatible enchantment for "+s.told());
            return s;
        }
        int chosen=c.random.nextInt(count),id=-1;
        for(int e:options)if(book||!compatible||itemFunctions.supports(e,s.item())){
            if(chosen--==0){id=e;break;}
        }
        int most=itemFunctions.maxLevel(id),level=most<=1?1:1+c.random.nextInt(most);
        if(book)s=new Loot(ENCHANTED_BOOK,1);
        return upgradeEnchantment(s,id,level);
    }
    private static Loot upgradeEnchantment(Loot s,int id,int level){
        var component=s.item()==ENCHANTED_BOOK?Component.STORED_ENCHANTMENTS:Component.ENCHANTMENTS;
        var had=ScalarItemStacks.builtin().effective(s.sample(),component);
        var levels=new java.util.LinkedHashMap<Integer,Integer>();
        if(had instanceof ScalarItemStacks.EnchantmentValue one){
            if(!one.empty())levels.put(one.index(),one.level());
        }else if(had instanceof StockItemEnchantments.Levels list)levels.putAll(list.entries());
        else return s;
        levels.merge(id,level,Math::max);
        return s.set(component,ScalarItemStacks.enchantments(new StockItemEnchantments.Levels(levels)));
    }
    private static Loot setDamage(Loot s,Context c,FloatValue amount,boolean add){
        var stack=s.sample();var items=ScalarItemStacks.builtin();
        if(items.effective(stack,Component.MAX_DAMAGE) instanceof ScalarItemStacks.NumberValue maximum
                &&items.effective(stack,Component.DAMAGE) instanceof ScalarItemStacks.NumberValue damage
                &&items.effective(stack,Component.UNBREAKABLE)==null){
            int most=maximum.value();
            float base=add?1.0f-(float)damage.value()/most:0.0f;
            float fraction=1.0f-Math.clamp(amount.get(c)+base,0.0f,1.0f);
            int value=(int)Math.floor(fraction*most);
            return s.set(Component.DAMAGE,new ScalarItemStacks.NumberValue(Math.clamp(value,0,most)));
        }
        LOG.log(System.Logger.Level.WARNING,"Couldn't set damage of loot item "+s.told());
        return s;
    }
    private Loot smelt(Loot s,boolean each,StockLootItemFacts.Smelting recipes){
        if(s.empty())return s;
        var result=recipes.get(s.item());
        if(result==null){
            LOG.log(System.Logger.Level.WARNING,"Couldn't smelt "+s.told()+" because there is no smelting recipe");
            return s;
        }
        int maximum=ScalarItemStacks.builtin().effective(result,Component.MAX_STACK_SIZE) instanceof ScalarItemStacks.NumberValue n?n.value():1;
        return new Loot(result.item(),Math.min((each?s.count():1)*result.count(),maximum),result.patch());
    }
    private FloatValue floatValue(Object raw){
        if(raw instanceof JsonReader.NumberToken){
            float value=(float)number(raw);
            if(!Float.isFinite(value))throw bad("nonfinite float provider");
            return c->value;
        }
        var fields=map(raw);String type=string(fields.get("type"));
        return switch(type){
            case "minecraft:constant" -> {
                checkKeys(fields,Set.of("type","value"));yield floatValue(fields.get("value"));
            }
            case "minecraft:uniform" -> {
                checkKeys(fields,Set.of("type","min","max"));
                var min=floatValue(fields.get("min"));var max=floatValue(fields.get("max"));
                yield c->{float a=min.get(c),b=max.get(c);return a>=b?a:c.random.nextFloat()*(b-a)+a;};
            }
            default -> throw bad("float provider "+type);
        };
    }
    private static final Set<String> IMPLICIT_NAMES=Set.of("minecraft:chest","minecraft:trapped_chest",
            "minecraft:barrel","minecraft:shulker_box","minecraft:dispenser","minecraft:dropper","minecraft:crafter",
            "minecraft:hopper","minecraft:furnace","minecraft:blast_furnace","minecraft:smoker","minecraft:brewing_stand",
            "minecraft:banner","minecraft:beacon","minecraft:enchanting_table","minecraft:command_block");
    private static List<Loot> copyComponents(List<Loot> in,Context c,List<String> include,boolean banner,boolean shulker,boolean skull,boolean hive,boolean pot) {
        if(c.block.blockEntity.isEmpty())return in;
        var fields=c.block.blockEntity.orElseThrow().children();
        var id=fields.get("id");
        if(!(id instanceof StringTag type)||type.value().equals("DUMMY"))throw bad("block entity not materialized");
        var selected=new java.util.LinkedHashMap<String,Tag>();
        if(fields.get("components") instanceof CompoundTag components)
            for(var row:components.children().entrySet())if(include.contains(row.getKey()))selected.put(row.getKey(),row.getValue());
        if(banner) {
            if(!type.value().equals("minecraft:banner"))throw bad("wrong banner block entity");
            selected.put("minecraft:banner_patterns",fields.getOrDefault("patterns",new ListTag(0,List.of())));
        }
        if(shulker) {
            if(!type.value().equals("minecraft:shulker_box"))throw bad("wrong shulker block entity");
            selected.put("minecraft:container",shulkerContents(fields.get("Items")));
            Tag lock=fields.get("lock");
            if(lock!=null&&!emptyLock(lock))selected.put("minecraft:lock",lock);
            Tag table=fields.get("LootTable");
            if(table!=null){
                if(!(table instanceof StringTag))throw bad("invalid shulker loot table");
                var saved=new java.util.LinkedHashMap<String,Tag>();
                saved.put("loot_table",table);
                Tag seed=fields.get("LootTableSeed");
                if(seed!=null){
                    if(!(seed instanceof LongTag value))throw bad("invalid shulker loot seed");
                    if(value.value()!=0)saved.put("seed",seed);
                }
                selected.put("minecraft:container_loot",new CompoundTag(saved));
            }
        }
        if(skull) {
            if(!type.value().equals("minecraft:skull"))throw bad("wrong skull block entity");
            for(String key:List.of("profile","note_block_sound")){
                Tag value=fields.get(key);if(value==null)selected.remove("minecraft:"+key);else selected.put("minecraft:"+key,value);
            }
        }
        if(hive) {
            if(!type.value().equals("minecraft:beehive"))throw bad("wrong hive block entity");
            selected.put("minecraft:bees",fields.getOrDefault("bees",new ListTag(0,List.of())));
        }
        if(pot) {
            if(!type.value().equals("minecraft:decorated_pot"))throw bad("wrong pot block entity");
            var sherds=potDecorations(fields.get("sherds"));
            if(sherds.children().isEmpty())selected.remove("minecraft:pot_decorations");
            else if(sherds.children().size()!=4)throw bad("incomplete live pot decorations");
            else selected.put("minecraft:pot_decorations",sherds);
        }
        if(IMPLICIT_NAMES.contains(type.value())||type.value().equals("minecraft:skull")){
            Tag name=fields.get(type.value().equals("minecraft:skull")?"custom_name":"CustomName");
            if(name==null)selected.remove("minecraft:custom_name");else selected.put("minecraft:custom_name",name);
        }
        if(selected.isEmpty())return in;
        var out=new ArrayList<Loot>(in.size());
        for(var item:in) {
            var read=StockItemData.fromSavedPlay(new CompoundTag(Map.of("id",new StringTag(StockItemData.name(item.item)),
                    "count",new IntTag(1),"components",new CompoundTag(selected))));
            if(read.status()!=StockItemData.Read.DecodedStatus.OK||read.stack()==null)
                throw bad("unsupported copied block entity components: "+read.diagnostic());
            Loot copied=item;
            for(var change:read.stack().patch())copied=copied.set(change.component(),change.value());
            out.add(copied);
        }
        return out;
    }
    private static CompoundTag potDecorations(Tag raw) {
        var out=new java.util.LinkedHashMap<String,Tag>();
        if(raw==null)return new CompoundTag(out);
        if(!(raw instanceof CompoundTag fields))throw bad("invalid pot decorations");
        for(String side:StockItemContents.Pot.SIDES){
            Tag value=fields.children().get(side);
            if(value==null)continue;
            StringTag name;
            if(value instanceof StringTag n)name=n;
            else if(value instanceof CompoundTag row&&row.children().size()==1&&row.children().get("id") instanceof StringTag n)name=n;
            else throw bad("unsupported stock pot sherd template");
            String key=name.value().contains(":")?name.value():"minecraft:"+name.value();
            if(!StockItemContents.Pot.stockSherd(key))throw bad("unsupported stock pot sherd");
            out.put(side,new CompoundTag(Map.of("id",new StringTag(key))));
        }
        return new CompoundTag(out);
    }
    private static List<Loot> dynamicSherds(Context c) {
        if(c.block.blockEntity.isEmpty())return List.of();
        var fields=c.block.blockEntity.orElseThrow().children();
        if(!new StringTag("minecraft:decorated_pot").equals(fields.get("id")))throw bad("wrong pot block entity");
        var sides=potDecorations(fields.get("sherds")).children();
        var out=new ArrayList<Loot>();
        for(String side:List.of("left","back","front","right"))
            if(sides.get(side) instanceof CompoundTag row&&row.children().get("id") instanceof StringTag name)
                out.add(stack(itemId(name.value()),1));
        return List.copyOf(out);
    }
    private static boolean emptyLock(Tag lock) {
        if(!(lock instanceof CompoundTag fields))throw bad("invalid shulker lock");
        if(fields.children().containsKey("items"))return false;
        for(String key:List.of("count","components","predicates")){
            Tag part=fields.children().get(key);
            if(part!=null&&(!(part instanceof CompoundTag map)||!map.children().isEmpty()))return false;
        }
        return true;
    }
    private static ListTag shulkerContents(Tag raw) {
        var slots=new CompoundTag[27];
        if(raw!=null) {
            if(!(raw instanceof ListTag list)||list.elements().size()>256)throw bad("invalid shulker items");
            for(Tag value:list.elements()){
                if(!(value instanceof CompoundTag row))throw bad("invalid shulker item row");
                var fields=new java.util.LinkedHashMap<>(row.children());
                Tag rawSlot=fields.remove("Slot");
                int slot=switch(rawSlot){
                    case ByteTag n->n.value()&255;case ShortTag n->n.value()&255;case IntTag n->n.value()&255;
                    case null->0;default->throw bad("invalid shulker item slot");
                };
                if(slot>=slots.length)continue;
                int count=switch(fields.get("count")){
                    case ByteTag n->n.value();case ShortTag n->n.value();case IntTag n->n.value();case null->1;
                    default->throw bad("invalid shulker item count");
                };
                if(count<=0||new StringTag("minecraft:air").equals(fields.get("id"))){slots[slot]=null;continue;}
                if(count==1)fields.remove("count");else fields.put("count",new IntTag(count));
                slots[slot]=new CompoundTag(fields);
            }
        }
        var out=new ArrayList<Tag>();
        for(int index=0;index<slots.length;index++)if(slots[index]!=null)
            out.add(new CompoundTag(Map.of("slot",new IntTag(index),"item",slots[index])));
        return new ListTag(out.isEmpty()?0:10,out);
    }
    private static List<Loot> apply(List<Loot> in,List<Function> functions,Context c){
        for(var fn:functions)in=fn.apply(in,c);
        return in;
    }
    private static int enchant(Stack tool,String name){
        var id=StockEnchantmentRegistry.builtin().index(name);
        if(id<0)throw bad("unknown enchantment "+name);
        return StockEnchantments.level(tool,name);
    }
    private IntValue value(Object raw){
        if(raw instanceof JsonReader.NumberToken)return c->integer(raw);
        var f=map(raw);String type=string(f.get("type"));
        return switch(type){
            case "minecraft:constant" -> {int n=integer(f.get("value"));yield c->n;}
            case "minecraft:uniform" -> {
                var min=value(f.get("min"));var max=value(f.get("max"));
                yield c->{int a=min.get(c),b=max.get(c);if(a>=b)return a;if((long)b-a>4096)throw bad("uniform range");return a+c.random.nextInt(b-a+1);};
            }
            case "minecraft:binomial" -> {
                var n=value(f.get("n"));float p=(float)number(f.get("p"));
                if(p<0||p>1)throw bad("binomial probability");
                yield c->{int count=n.get(c);if(count<0||count>4096)throw bad("binomial count");
                    int result=0;for(int i=0;i<count;i++)if(c.random.nextFloat()<p)result++;return result;};
            }
            default -> throw bad("number provider "+type);
        };
    }
    private Set<Integer> itemSet(Object raw){
        var out=new HashSet<Integer>();
        if(raw instanceof List<?> l){for(var v:l)out.addAll(itemSet(v));}
        else {String name=string(raw);if(name.startsWith("#"))out.addAll(tag(itemTags,name.substring(1)));else out.add(itemId(name));}
        return Set.copyOf(out);
    }
    private static Set<Integer> tag(Map<String,Set<Integer>> tags,String name){
        var ids=tags.get(name.indexOf(':')<0?"minecraft:"+name:name);
        if(ids==null)throw bad("unknown tag "+name);return ids;
    }
    private static int itemId(String name){
        try{int id=StockItemData.id(name.indexOf(':')<0?"minecraft:"+name:name);if(id==0)throw bad("air item");return id;}
        catch(IllegalArgumentException bad){throw bad("unknown item "+name);}
    }
    private static Loot stack(int id,int count){
        if(count<0||count>4096)throw bad("loot count limit");
        return new Loot(id,count);
    }
    private static boolean hasProperty(String text,String name,String value){
        int start=text.indexOf('[');if(start<0)return false;
        for(String pair:text.substring(start+1,text.length()-1).split(","))
            if(pair.equals(name+"="+value))return true;
        return false;
    }
    private static java.util.function.IntPredicate range(Object raw){
        int[] r=rangeBounds(raw);return n->n>=r[0]&&n<=r[1];
    }
    private static int[] rangeBounds(Object raw){
        if(raw instanceof JsonReader.NumberToken){int n=integer(raw);return new int[]{n,n};}
        var f=map(raw);checkKeys(f,Set.of("min","max"));
        int min=f.containsKey("min")?integer(f.get("min")):0,max=f.containsKey("max")?integer(f.get("max")):4096;
        if(min<0||max<min||max>4096)throw bad("range");return new int[]{min,max};
    }
    private static String local(String name){
        if(name.startsWith("minecraft:"))return name.substring(10);
        if(name.indexOf(':')>=0)throw bad("foreign resource "+name);
        return name;
    }
    private static Map<String,Object> map(Object o){
        if(!(o instanceof Map<?,?> m))throw bad("expected object");
        var out=new HashMap<String,Object>();
        for(var e:m.entrySet()){if(!(e.getKey() instanceof String k))throw bad("object key");out.put(k,e.getValue());}
        return out;
    }
    private static List<?> list(Object o){if(o instanceof List<?> l)return l;throw bad("expected list");}
    private static String string(Object o){if(o instanceof String s)return s;throw bad("expected string");}
    private static String optionalString(Object o,String fallback){return o==null?fallback:string(o);}
    private static boolean bool(Object o){if(o instanceof Boolean b)return b;throw bad("expected boolean");}
    private static double number(Object o){
        if(o instanceof JsonReader.NumberToken n)try{
            double d=Double.parseDouble(n.text());if(Double.isFinite(d))return d;
        }catch(NumberFormatException ignored){}
        throw bad("expected number");
    }
    private static int integer(Object o){
        double n=number(o);if(n!=(int)n)throw bad("expected integer");return (int)n;
    }
    private static void checkKeys(Map<String,Object> f,Set<String> allowed){
        for(var key:f.keySet())if(!allowed.contains(key))throw bad("unsupported field "+key);
    }
    private static UnsupportedLoot bad(String reason){return new UnsupportedLoot(reason);}
}
