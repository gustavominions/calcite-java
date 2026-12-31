package calcite.world;

// Port of pinned MIT Calcite worldgen/block_entities.calx and rig/block_entity.calx.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import calcite.command.BlockSavedText;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** Detached saved-field codec for explicitly supported static block entity types. No world mutation. */
public final class BlockEntitySaveOracle {
    private static final Set<String> TYPES=Set.of("jigsaw","structure_block","test_block","conduit","end_gateway",
            "creaking_heart","potent_sulfur","comparator","daylight_detector","bell","ender_chest","end_portal",
            "sign","hanging_sign","banner","skull","enchanting_table","command_block","beehive","piston","beacon",
            "lectern","jukebox","test_instance_block","copper_golem_statue","sculk_sensor","calibrated_sculk_sensor",
            "sculk_shrieker","sculk_catalyst","vault","trial_spawner","mob_spawner");
    private static final Set<String> CONTAINERS=Set.of("barrel","chest","trapped_chest","dispenser","dropper",
            "hopper","shulker_box","crafter");
    private static final Set<String> FURNACES=Set.of("furnace","blast_furnace","smoker");
    private static final Set<String> OTHER_CONTAINERS=Set.of("decorated_pot","brushable_block","brewing_stand",
            "campfire","shelf","chiseled_bookshelf");
    private static final Set<String> DYES=Set.of("white","orange","magenta","light_blue","yellow","lime","pink","gray",
            "light_gray","cyan","purple","blue","brown","green","red","black");
    private static final Set<String> ROTATION=Set.of("NONE","CLOCKWISE_90","CLOCKWISE_180","COUNTERCLOCKWISE_90");
    private static final Set<String> MIRROR=Set.of("NONE","LEFT_RIGHT","FRONT_BACK");
    private static final Set<String> STRUCTURE_MODE=Set.of("SAVE","LOAD","CORNER","DATA");
    private static final Set<String> TEST_MODE=Set.of("start","log","fail","accept");
    private static final Set<String> JOINT=Set.of("aligned","rollable");
    private static final List<String> NBT_NAMES=List.of("END","BYTE","SHORT","INT","LONG","FLOAT","DOUBLE",
            "BYTE[]","STRING","LIST","COMPOUND","INT[]","LONG[]");

    private BlockEntitySaveOracle() {}

    public static boolean supports(String id) {
        if (!id.startsWith("minecraft:")) return false;
        String type=id.substring(10);
        return TYPES.contains(type)||CONTAINERS.contains(type)||FURNACES.contains(type)||OTHER_CONTAINERS.contains(type);
    }

    public static Map<String,Object> run(Map<String,Object> input) {
        return run(input,name -> null);
    }

    public static Map<String,Object> run(Map<String,Object> input,Function<String,Set<String>> authenticatedNames) {
        return run(input,authenticatedNames,id -> null);
    }

    public static Map<String,Object> run(Map<String,Object> input,EnvironmentOracle verifiedAssets) {
        return run(input,verifiedAssets::entryNames,verifiedAssets::songTicks);
    }

    private static Map<String,Object> run(Map<String,Object> input,Function<String,Set<String>> authenticatedNames,
                                          Function<String,Integer> songTicks) {
        if (!(input.get("id") instanceof String id)) throw new IllegalArgumentException("`id` must be a string");
        if (!(input.get("snbt") instanceof String snbt)) throw new IllegalArgumentException("`snbt` must be a string");
        if (!supports(id)) throw new UnsupportedOperationException("detached save codec is not yet ported for "+id);
        var parsed=CommandSnbtPrefix.read(snbt,0).orElseThrow(() -> new IllegalArgumentException("`snbt` doesn't parse"));
        if (parsed.translation()!=null || !(parsed.value() instanceof CompoundTag compound) ||
                !snbt.substring(parsed.end()).isBlank())
            throw new IllegalArgumentException("`snbt` doesn't parse");
        Tag components=compound.children().get("components");
        var data=new Reader(compound.children(),authenticatedNames);
        var result=new HashMap<String,Tag>();
        switch(id.substring(10)) {
            case "comparator" -> result.put("OutputSignal",new IntTag(data.integer("OutputSignal",0)));
            case "potent_sulfur" -> result.put("countdown",new IntTag(data.integer("countdown",-1)));
            case "conduit" -> putVector(result,data,"Target",4);
            case "creaking_heart" -> putVector(result,data,"creaking",4);
            case "end_gateway" -> gateway(result,data);
            case "jigsaw" -> jigsaw(result,data,true);
            case "structure_block" -> structure(result,data);
            case "test_block" -> testBlock(result,data);
            case "sign","hanging_sign" -> sign(result,data);
            case "enchanting_table" -> component(result,data,"CustomName");
            case "command_block" -> command(result,data);
            case "skull" -> skull(result,data);
            case "banner" -> banner(result,data,authenticatedNames);
            case "beehive" -> beehive(result,data);
            case "piston" -> piston(result,data);
            case "beacon" -> beacon(result,data,authenticatedNames);
            case "lectern" -> lectern(result,data);
            case "jukebox" -> jukebox(result,data,songTicks);
            case "test_instance_block" -> testInstance(result,data);
            case "sculk_sensor","calibrated_sculk_sensor","sculk_shrieker" ->
                    BlockSavedSculk.listener(result,data,id.equals("minecraft:sculk_shrieker"));
            case "sculk_catalyst" -> BlockSavedSculk.catalyst(result,data);
            case "vault" -> BlockSavedSpawners.vault(result,data);
            case "trial_spawner" -> BlockSavedSpawners.trial(result,data);
            case "mob_spawner" -> BlockSavedSpawners.mob(result,data);
            case "daylight_detector","bell","ender_chest","end_portal","copper_golem_statue" -> { /* Empty saved additional data. */ }
            default -> containers(id.substring(10),result,data,authenticatedNames);
        }
        // The probe compares saveWithoutMetadata's additional NBT only. Global load components
        // are independently decoded and reported, but not written to this projection.
        if(components!=null) {
            var read=BlockSavedItems.components(components,authenticatedNames);
            if(read.error()!=null) data.failed("components",components,read.error());
        }
        String saved=print(new CompoundTag(result));
        if (Boolean.TRUE.equals(input.get("problems")))
            return Map.of("snbt",saved,"problems",data.problems.stream().map(p -> "|"+p).toList());
        return Map.of("snbt",saved);
    }
    /** Saved waiting stock containers and comparator use their existing loaded field codecs. */
    static Map<String,Tag> readPendingContainer(String type,Map<String,Tag> fields) {
        var reader=new Reader(fields);
        var out=new HashMap<String,Tag>();
        if(type.equals("minecraft:comparator"))out.put("OutputSignal",new IntTag(reader.integer("OutputSignal",0)));
        else containers(type.substring("minecraft:".length()),out,reader,reader.names);
        return reader.problems.isEmpty()?out:null;
    }

    /** Loaded jigsaw fields, with the actual held stock orientation supplied
     * by the physical owner instead of the detached oracle's horizontal fixture. */
    static Map<String,Tag> readCurrentJigsaw(Map<String,Tag> fields,boolean across){
        var reader=new Reader(fields);
        var out=new HashMap<String,Tag>();
        jigsaw(out,reader,across);
        return reader.problems.isEmpty()?out:null;
    }

    /** Fully decoded stock saved cursor list; the physical owner validates
     * the narrower delayed/expired/far domain before materializing it. */
    static Map<String,Tag> readPendingCatalyst(Map<String,Tag> fields){
        var reader=new Reader(fields);var out=new HashMap<String,Tag>();
        BlockSavedSculk.catalyst(out,reader);
        return reader.problems.isEmpty()?out:null;
    }

    /** Fully supported loaded lectern data for the physical stock owner.
     * Partial/unsupported book codecs remain outside this live path. */
    static Map<String,Tag> readPendingLectern(Map<String,Tag> fields){
        var reader=new Reader(fields);
        var out=new HashMap<String,Tag>();
        lectern(out,reader);
        return reader.problems.isEmpty()?out:null;
    }

    /** Fully supported stock sensor load codec; the physical caller owns the
     * separate idle-listener and real matching block restrictions. */
    static Map<String,Tag> readPendingSensor(Map<String,Tag> fields){
        var reader=new Reader(fields);
        var out=new HashMap<String,Tag>();
        BlockSavedSculk.listener(out,reader,false);
        return reader.problems.isEmpty()?out:null;
    }

    /** Detached cosmetic sign fields, for already held plain stock signs.
     * No operator-feature field may enter this path. */
    static Map<String,Tag> readPendingSignText(Map<String,Tag> fields){
        if(fields.containsKey("allow_op_features"))return null;
        var reader=new Reader(fields);
        var out=new HashMap<String,Tag>();
        sign(out,reader);
        return reader.problems.isEmpty()?out:null;
    }

    /** Fully decoded banner fields, using the actual named stock holder keys
     * validated by the physical owner. No custom or inline pattern registry. */
    static Map<String,Tag> readPendingBanner(Map<String,Tag> fields,Set<String> known){
        Function<String,Set<String>> names=registry->registry.equals("minecraft:banner_pattern")?known:null;
        var reader=new Reader(fields,names);
        var out=new HashMap<String,Tag>();
        banner(out,reader,names);
        return reader.problems.isEmpty()?out:null;
    }

    /**
     * Exact ordinary authored, inert source shapes from the official
     * templates. Other template data retains its existing raw path.
     * This is not a live sign/spawner/heart or gameplay ticker admission.
     */
    static boolean authoredStaticStock(String type,Map<String,Tag> fields) {
        if(!switch(type){
            case "lectern","copper_golem_statue","creaking_heart","comparator","campfire","sign","mob_spawner" -> true;
            default -> false;
        })return false;
        if(!new StringTag("minecraft:"+type).equals(fields.get("id")))return false;
        var keys=new java.util.HashSet<>(fields.keySet());
        keys.remove("id");
        if(keys.remove("components")&&!new CompoundTag(Map.of()).equals(fields.get("components")))return false;
        return switch(type){
            case "lectern","copper_golem_statue","creaking_heart" -> keys.isEmpty();
            case "comparator" -> keys.equals(Set.of("OutputSignal"))
                    &&(new IntTag(0).equals(fields.get("OutputSignal"))||new IntTag(7).equals(fields.get("OutputSignal")));
            case "campfire" -> keys.equals(Set.of("Items","CookingTimes","CookingTotalTimes"))
                    &&new ListTag(0,List.of()).equals(fields.get("Items"))
                    &&new IntArrayTag(new int[4]).equals(fields.get("CookingTimes"))
                    &&new IntArrayTag(new int[4]).equals(fields.get("CookingTotalTimes"));
            case "sign" -> keys.equals(Set.of("allow_op_features","front_text","back_text"))
                    &&flag(true).equals(fields.get("allow_op_features"))
                    &&authoredStockSignSide(fields.get("front_text"))&&authoredStockSignSide(fields.get("back_text"));
            case "mob_spawner" -> authoredStockSpawner(keys,fields);
            default -> false;
        };
    }

    // The five actual rows have only empty literal text and igloo arrows.
    // Do not apply this new path to arbitrary rich/interactive components.
    private static boolean authoredStockSignSide(Tag raw) {
        if(!(raw instanceof CompoundTag side))return false;
        var fields=side.children();var keys=new java.util.HashSet<>(fields.keySet());
        if(keys.remove("filtered_messages")&&!fields.get("filtered_messages").equals(fields.get("messages")))return false;
        if(!keys.equals(Set.of("messages","color","has_glowing_text"))
                ||!new StringTag("black").equals(fields.get("color"))
                ||!flag(false).equals(fields.get("has_glowing_text"))
                ||!(fields.get("messages") instanceof ListTag messages)||messages.elements().size()!=4)return false;
        for(Tag line:messages.elements())if(!(line instanceof CompoundTag literal)
                ||literal.children().size()!=1||!(literal.children().get("text") instanceof StringTag text)
                ||!Set.of("","<----","---->").contains(text.value()))return false;
        return true;
    }

    // These two authenticated template spawners contain only a singleton
    // stock entity type, the matching potential and native ordinary delays.
    private static boolean authoredStockSpawner(Set<String> keys,Map<String,Tag> fields){
        if(!keys.equals(Set.of("Delay","MinSpawnDelay","MaxSpawnDelay","SpawnCount","MaxNearbyEntities",
                "RequiredPlayerRange","SpawnRange","SpawnData","SpawnPotentials")))return false;
        var delays=Map.of("Delay",0,"MinSpawnDelay",200,"MaxSpawnDelay",800,"SpawnCount",4,
                "MaxNearbyEntities",6,"RequiredPlayerRange",16,"SpawnRange",4);
        for(var value:delays.entrySet()){
            var n=number(fields.get(value.getKey()));
            if(n==null||n.doubleValue()!=value.getValue())return false;
        }
        if(!(fields.get("SpawnData") instanceof CompoundTag spawn)||spawn.children().size()!=1
                ||!(spawn.children().get("entity") instanceof CompoundTag entity)||entity.children().size()!=1
                ||!(entity.children().get("id") instanceof StringTag id)
                ||!Set.of("minecraft:spider","minecraft:magma_cube").contains(id.value()))return false;
        return new ListTag(10,List.of(new CompoundTag(Map.of("data",spawn,"weight",new IntTag(1)))))
                .equals(fields.get("SpawnPotentials"));
    }

    static HashMap<String,Tag> loadTemplateFields(String kind,HashMap<String,Tag> fields) {
        String type=kind.substring("minecraft:".length());
        var saved=new HashMap<String,Tag>();
        var data=new Reader(fields);
        if(authoredStaticStock(type,fields)){
            switch(type){
                case "sign" -> sign(saved,data);
                case "mob_spawner" -> {
                    BlockSavedSpawners.mob(saved,data);
                    // The authenticated singleton potential's native codec
                    // order is data then weight, not the Map.of iteration order.
                    var potential=(CompoundTag)((ListTag)saved.get("SpawnPotentials")).elements().getFirst();
                    var ordered=new java.util.LinkedHashMap<String,Tag>();
                    ordered.put("data",potential.children().get("data"));
                    ordered.put("weight",potential.children().get("weight"));
                    saved.put("SpawnPotentials",new ListTag(10,List.of(new CompoundTag(ordered))));
                }
                case "campfire" -> containers(type,saved,data,data.names);
                case "comparator" -> saved.put("OutputSignal",new IntTag(data.integer("OutputSignal",0)));
                case "lectern","copper_golem_statue","creaking_heart" -> { }
                default -> throw new AssertionError("known authored stock type");
            }
            return saved;
        }
        if(FURNACES.contains(type)) {
            for(String key:List.of("cooking_time_spent","cooking_total_time","lit_time_remaining","lit_total_time"))
                saved.put(key,new IntTag(0));
            saved.put("speed_multiplier",new FloatTag(1));
            saved.put("Items",new ListTag(0,List.of()));
            saved.put("RecipesUsed",new CompoundTag(Map.of()));
        }
        switch(type) {
            case "skull" -> skull(saved,data);
            case "ender_chest","bell" -> { /* no additional fields */ }
            case "banner" -> {
                component(saved,data,"CustomName");
                // Template loads without item codecs keep the layers as stored.
                Tag layers=fields.get("patterns");
                if(layers!=null&&!(layers instanceof ListTag l&&l.elements().isEmpty()))saved.put("patterns",layers);
            }
            case "sculk_sensor","calibrated_sculk_sensor","sculk_shrieker" ->
                    BlockSavedSculk.listener(saved,data,type.equals("sculk_shrieker"));
            case "vault" -> BlockSavedSpawners.vault(saved,data);
            case "trial_spawner" -> BlockSavedSpawners.trial(saved,data);
            case "end_gateway" -> gateway(saved,data);
            case "brewing_stand","decorated_pot","brushable_block" -> containers(type,saved,data,data.names);
            default -> {
                if(!CONTAINERS.contains(type)&&!FURNACES.contains(type))return fields;
                containers(type,saved,data,data.names);
            }
        }
        if(fields.get("components") instanceof CompoundTag components) {
            var decoded=BlockSavedItems.components(components,data.names);
            if(decoded.value() instanceof CompoundTag kept) {
                if(type.equals("banner")) {
                    var ordered=new HashMap<String,Tag>();
                    kept.children().forEach(ordered::put);
                    kept=new CompoundTag(ordered);
                }
                saved.put("components",kept);
            }
        }
        if(type.equals("dispenser")) {
            // Template saves use fresh compound maps, unlike the detached SNBT projection.
            if(saved.get("Items") instanceof ListTag items&&!items.elements().isEmpty()) {
                var stacks=new ArrayList<Tag>(items.elements().size());
                for(var tag:items.elements()) {
                    var stack=new HashMap<String,Tag>();
                    ((CompoundTag)tag).children().forEach(stack::put);
                    stacks.add(new CompoundTag(stack));
                }
                saved.put("Items",new ListTag(10,stacks));
            }
            return saved;
        }
        // Trial config holders are written into the fresh native save map,
        // not the template map with its previous hash-table capacity.
        if(FURNACES.contains(type)||type.equals("skull")||type.equals("ender_chest")||type.equals("bell")
                ||type.equals("banner")||type.equals("barrel")||type.equals("trial_spawner")
                ||type.equals("sculk_sensor")||type.equals("calibrated_sculk_sensor")||type.equals("sculk_shrieker"))
            return saved;
        fields.clear();
        fields.putAll(saved);
        return fields;
    }

    private static Tag itemField(Reader data,String key) {
        Tag value=data.tags.get(key);
        if(value==null) return null;
        var saved=BlockSavedItems.stack(value,data.names);
        if(saved.error()!=null) data.failed(key,value,saved.error());
        return saved.value();
    }

    private static void lectern(Map<String,Tag> result,Reader data) {
        Tag read=itemField(data,"Book");
        int page=data.integer("Page",0);
        if(read instanceof CompoundTag book) {
            result.put("Book",book);
            result.put("Page",new IntTag(Math.clamp(page,0,Math.max(0,BlockSavedMedia.pageCount(book)-1))));
        }
    }

    private static void jukebox(Map<String,Tag> result,Reader data,Function<String,Integer> songTicks) {
        Tag read=itemField(data,"RecordItem");
        Long progress=data.tags.containsKey("ticks_since_song_started")
                ? data.optionalLong("ticks_since_song_started") : null;
        if(read instanceof CompoundTag record) {
            result.put("RecordItem",record);
            if(progress!=null) {
                String id=((StringTag)record.children().get("id")).value();
                String song=BlockSavedItems.defaultSong(id);
                if(record.children().get("components") instanceof CompoundTag patch) {
                    if(patch.children().containsKey("!minecraft:jukebox_playable")) song=null;
                    if(patch.children().get("minecraft:jukebox_playable") instanceof StringTag named) song=named.value();
                }
                if(song!=null) {
                    Integer ticks=songTicks.apply(song);
                    if(ticks==null) throw new UnsupportedOperationException("verified local song duration required");
                    if(progress<ticks+20L) result.put("ticks_since_song_started",new LongTag(progress));
                }
            }
        }
        Integer playlist=data.optionalInt("playlist_position");
        if(playlist!=null) result.put("playlist_position",new IntTag(playlist));
    }

    private static void testInstance(Map<String,Tag> result,Reader data) {
        Tag raw=data.tags.get("data");
        var fresh=new CompoundTag(Map.of("size",new IntArrayTag(new int[3]),"rotation",new StringTag("none"),
                "ignore_entities",flag(false),"status",new StringTag("cleared")));
        Tag instance=fresh;
        if(raw instanceof CompoundTag root) {
            Reader sub=new Reader(root.children());
            var fields=new HashMap<String,Tag>();
            String test=sub.identifier("test",null);
            if(test!=null) fields.put("test",new StringTag(test));
            if(!root.children().containsKey("size")) sub.problems.add(missing(root,"size"));
            int[] size=sub.vector("size",3);
            if(size!=null && sub.problems.stream().noneMatch(line -> line.contains("from field 'size'")))
                fields.put("size",new IntArrayTag(size));
            String rotation=requiredName(sub,root,"rotation",Set.of("none","clockwise_90","180","counterclockwise_90"));
            if(rotation!=null) fields.put("rotation",new StringTag(rotation));
            Tag ignores=root.children().get("ignore_entities");
            if(ignores==null) sub.problems.add(missing(root,"ignore_entities"));
            else if(number(ignores)==null) sub.problems.add("Not a number");
            else fields.put("ignore_entities",flag(sub.bool("ignore_entities",false)));
            String status=requiredName(sub,root,"status",Set.of("cleared","running","finished"));
            if(status!=null) fields.put("status",new StringTag(status));
            component(fields,sub,"error_message");
            if(fields.keySet().containsAll(Set.of("size","rotation","ignore_entities","status"))) instance=new CompoundTag(fields);
            if(!sub.problems.isEmpty()) data.failed("data",raw,childErrors(sub.problems));
        } else if(raw!=null) data.failed("data",raw,BlockSavedItems.notMap(raw));
        result.put("data",instance);
        Tag errors=data.tags.get("errors");
        if(errors==null) return;
        var entries=elements(errors);
        if(entries==null) {
            data.failed("errors",errors,"Not a list: "+print(errors));
            return;
        }
        var saved=new ArrayList<Tag>();
        var reasons=new ArrayList<String>();
        for(Tag entry:entries) {
            Tag one=BlockSavedText.unwrap(entry);
            if(!(one instanceof CompoundTag marker)) {
                reasons.add(BlockSavedItems.notMap(one));
                continue;
            }
            var fields=new HashMap<String,Tag>();
            var sub=new Reader(marker.children());
            if(!marker.children().containsKey("pos")) sub.problems.add(missing(marker,"pos"));
            int[] position=sub.vector("pos",3);
            if(position!=null && sub.problems.isEmpty()) fields.put("pos",new IntArrayTag(position));
            if(!marker.children().containsKey("text")) sub.problems.add(missing(marker,"text"));
            component(fields,sub,"text");
            if(fields.size()==2) saved.add(new CompoundTag(fields));
            if(!sub.problems.isEmpty()) reasons.add(childErrors(sub.problems));
        }
        if(!saved.isEmpty()) result.put("errors",new ListTag(10,saved));
        if(!reasons.isEmpty()) data.failed("errors",errors,BlockSavedItems.join(reasons));
    }

    static String childErrors(List<String> problems) {
        return BlockSavedItems.join(problems.stream().map(reason -> {
            int at=reason.indexOf("' from field '");
            if(reason.startsWith("Failed to decode value '") && at>=0) {
                int after=reason.indexOf("': ",at+15);
                if(after>=0) return reason.substring(after+3);
            }
            return reason;
        }).toList());
    }

    private static String requiredName(Reader data,CompoundTag raw,String key,Set<String> supported) {
        if(!raw.children().containsKey(key)) { data.problems.add(missing(raw,key)); return null; }
        return data.enumeration(key,supported,null,false);
    }

    private static void containers(String type,Map<String,Tag> result,Reader data,
                                   Function<String,Set<String>> authenticatedNames) {
        if(CONTAINERS.contains(type) || FURNACES.contains(type) || type.equals("brewing_stand")) {
            savedLock(result,data,authenticatedNames);
            component(result,data,"CustomName");
        }
        if(CONTAINERS.contains(type) || type.equals("decorated_pot") || type.equals("brushable_block")) {
            if(type.equals("decorated_pot")) sherds(result,data);
            int ticks=type.equals("crafter") ? data.integer("crafting_ticks_remaining",0) : 0;
            String table=data.identifier("LootTable",null);
            long seed=data.longValue("LootTableSeed",0);
            ListTag kept=new ListTag(0,List.of());
            if(table!=null) {
                result.put("LootTable",new StringTag(table));
                if(seed!=0) result.put("LootTableSeed",new LongTag(seed));
            } else if(CONTAINERS.contains(type)) {
                int size=switch(type) {
                    case "hopper" -> 5; case "dispenser","dropper","crafter" -> 9; default -> 27;
                };
                kept=containerItems(data,size);
                if(!type.equals("shulker_box") || !kept.elements().isEmpty()) result.put("Items",kept);
            } else {
                Tag saved=itemField(data,"item");
                if(saved!=null) result.put("item",saved);
            }
            if(type.equals("hopper")) result.put("TransferCooldown",new IntTag(data.integer("TransferCooldown",-1)));
            if(type.equals("brushable_block")) {
                Tag direction=data.tags.get("hit_direction");
                if(direction!=null && number(direction)==null) data.failed("hit_direction",direction,"Not a number");
            }
            if(type.equals("crafter")) {
                result.put("crafting_ticks_remaining",new IntTag(ticks));
                boolean[] enabled=new boolean[9];
                for(Tag stack:kept.elements()) {
                    var slot=(ByteTag)((CompoundTag)stack).children().get("Slot");
                    enabled[Byte.toUnsignedInt(slot.value())]=true;
                }
                int[] disabled=data.intArray("disabled_slots");
                result.put("disabled_slots",new IntArrayTag(disabled==null ? new int[0] : Arrays.stream(disabled)
                        .filter(slot -> slot>=0 && slot<9 && !enabled[slot]).distinct().sorted().toArray()));
                result.put("triggered",new IntTag(data.integer("triggered",0)));
            }
            return;
        }
        if(FURNACES.contains(type)) {
            result.put("Items",containerItems(data,3));
            for(String key:List.of("cooking_time_spent","cooking_total_time","lit_time_remaining","lit_total_time"))
                result.put(key,new IntTag(data.integer(key,0)));
            result.put("speed_multiplier",new FloatTag(data.floatValue("speed_multiplier",1)));
            result.put("RecipesUsed",recipesUsed(data));
            return;
        }
        switch(type) {
            case "brewing_stand" -> {
                result.put("Items",containerItems(data,5));
                result.put("BrewTime",new IntTag(data.integer("BrewTime",0)));
                result.put("total_brew_time",new IntTag(data.integer("total_brew_time",400)));
                result.put("Fuel",new IntTag(data.integer("Fuel",0)));
                result.put("total_fuel",new IntTag(data.integer("total_fuel",20)));
                result.put("speed_multiplier",new FloatTag(data.floatValue("speed_multiplier",1)));
            }
            case "campfire" -> {
                result.put("Items",containerItems(data,4));
                for(String key:List.of("CookingTimes","CookingTotalTimes")) {
                    int[] arr=data.intArray(key);
                    result.put(key,new IntArrayTag(arr==null?new int[4]:Arrays.copyOf(arr,4)));
                }
            }
            case "shelf" -> {
                result.put("Items",containerItems(data,3));
                result.put("align_items_to_bottom",flag(data.bool("align_items_to_bottom",false)));
            }
            case "chiseled_bookshelf" -> {
                result.put("Items",containerItems(data,6));
                result.put("last_interacted_slot",new IntTag(data.integer("last_interacted_slot",-1)));
            }
            default -> throw new IllegalArgumentException("Unsupported detached container type "+type);
        }
    }

    private static void savedLock(Map<String,Tag> result,Reader data,Function<String,Set<String>> authenticatedNames) {
        Tag value=data.tags.get("lock");
        if(value==null) return;
        var read=BlockSavedItems.lock(value,authenticatedNames);
        if(read.error()!=null) data.failed("lock",value,read.error());
        if(read.value()!=null) result.put("lock",read.value());
    }

    private static ListTag containerItems(Reader data,int size) {
        Tag raw=data.tags.get("Items");
        if(raw==null) return new ListTag(0,List.of());
        if(!(raw instanceof ListTag list)) {
            data.wrongType("Items","LIST",raw);
            return new ListTag(0,List.of());
        }
        if(list.elements().size()>4096) throw new UnsupportedOperationException("detached item list size");
        Tag[] slots=new Tag[size];
        int index=0;
        for(Tag entry:list.elements()) {
            Tag value=BlockSavedText.unwrap(entry);
            var stack=BlockSavedItems.slotted(value,data.names);
            if(stack.error()!=null) data.problems.add("Failed to decode value '"+print(value)
                    +"' from field 'Items' at index "+index+"': "+stack.error());
            if(stack.value() instanceof CompoundTag tag && tag.children().get("Slot") instanceof ByteTag byteTag) {
                int slot=Byte.toUnsignedInt(byteTag.value());
                if(slot<size) slots[slot]=tag;
            }
            index++;
        }
        var kept=Arrays.stream(slots).filter(java.util.Objects::nonNull).toList();
        return new ListTag(kept.isEmpty()?0:10,kept);
    }

    private static Tag recipesUsed(Reader data) {
        var result=new HashMap<String,Tag>();
        Tag raw=data.tags.get("RecipesUsed");
        if(raw instanceof CompoundTag map) {
            var errors=new ArrayList<String>();
            var missed=new HashMap<String,Tag>();
            for(var e:map.children().entrySet()) {
                var name=parseId(e.getKey());
                Number count=number(e.getValue());
                String error=name.error==null ? null : BlockSavedItems.identifierError(e.getKey(),name);
                if(count==null) error=error==null ? "Not a number" : "Not a number; "+error;
                if(error==null && result.putIfAbsent(name.id,new IntTag(count.intValue()))!=null)
                    error="Duplicate entry for key: 'ResourceKey[minecraft:recipe / "+name.id+"]'";
                if(error!=null) {
                    errors.add(error);
                    missed.put(e.getKey(),e.getValue());
                }
            }
            if(!errors.isEmpty()) data.failed("RecipesUsed",raw,BlockSavedItems.mapError(errors,missed));
        } else if(raw!=null) data.failed("RecipesUsed",raw,BlockSavedItems.notMap(raw));
        return new CompoundTag(result);
    }

    private static void sherds(Map<String,Tag> result,Reader data) {
        Tag raw=data.tags.get("sherds");
        if(raw==null) return;
        if(!(raw instanceof CompoundTag map)) {
            data.failed("sherds",raw,BlockSavedItems.notMap(raw));
            return;
        }
        var out=new HashMap<String,Tag>();
        var errors=new ArrayList<String>();
        for(String side:List.of("back","left","right","front")) if(map.children().containsKey(side))
            BlockSavedItems.put(out,errors,side,BlockSavedItems.template(map.children().get(side),data.names));
        if(!out.isEmpty()) result.put("sherds",new CompoundTag(out));
        if(!errors.isEmpty()) data.failed("sherds",raw,BlockSavedItems.join(errors));
    }

    private static void putVector(Map<String,Tag> result,Reader data,String field,int size) {
        int[] value=data.vector(field,size);
        if (value!=null) result.put(field,new IntArrayTag(value));
    }
    private static void gateway(Map<String,Tag> result,Reader data) {
        result.put("Age",new LongTag(data.longValue("Age",0)));
        int[] exit=data.vector("exit_portal",3);
        if (exit!=null && exit[0]>=-30_000_000 && exit[0]<30_000_000 && exit[1]>=-20_000_000 && exit[1]<20_000_000
                && exit[2]>=-30_000_000 && exit[2]<30_000_000)
            result.put("exit_portal",new IntArrayTag(exit));
        if(data.bool("ExactTeleport",false)) result.put("ExactTeleport",flag(true));
    }
    private static void jigsaw(Map<String,Tag> result,Reader data,boolean across) {
        for(String name:List.of("name","target","pool"))
            result.put(name,new StringTag(data.identifier(name,"minecraft:empty")));
        result.put("final_state",new StringTag(data.text("final_state","minecraft:air")));
        // Native front_across: vertical fronts default to rollable.
        result.put("joint",new StringTag(data.enumeration("joint",JOINT,across?"aligned":"rollable",false)));
        result.put("placement_priority",new IntTag(data.integer("placement_priority",0)));
        result.put("selection_priority",new IntTag(data.integer("selection_priority",0)));
    }
    private static void structure(Map<String,Tag> result,Reader data) {
        String name=data.text("name","");
        if (!name.isEmpty()) {
            var id=parseId(name);
            name=id.error==null ? id.id : "";
        }
        result.put("name",new StringTag(name));
        result.put("author",new StringTag(data.text("author","")));
        result.put("metadata",new StringTag(data.text("metadata","")));
        for (String axis:List.of("X","Y","Z")) {
            String field="pos"+axis;
            result.put(field,new IntTag(Math.clamp(data.integer(field,axis.equals("Y")?1:0),-48,48)));
        }
        for (String axis:List.of("X","Y","Z")) {
            String field="size"+axis;
            result.put(field,new IntTag(Math.clamp(data.integer(field,0),0,48)));
        }
        result.put("rotation",new StringTag(data.enumeration("rotation",ROTATION,"NONE",true)));
        result.put("mirror",new StringTag(data.enumeration("mirror",MIRROR,"NONE",true)));
        result.put("mode",new StringTag(data.enumeration("mode",STRUCTURE_MODE,"DATA",true)));
        result.put("ignoreEntities",flag(data.bool("ignoreEntities",true)));
        result.put("strict",flag(data.bool("strict",false)));
        result.put("powered",flag(data.bool("powered",false)));
        result.put("showair",flag(data.bool("showair",false)));
        result.put("showboundingbox",flag(data.bool("showboundingbox",true)));
        result.put("integrity",new FloatTag(data.floatValue("integrity",1.0f)));
        result.put("seed",new LongTag(data.longValue("seed",0)));
    }
    private static void testBlock(Map<String,Tag> result,Reader data) {
        String mode=data.enumeration("mode",TEST_MODE,"fail",false);
        String message=data.text("message","");
        boolean powered=data.bool("powered",false);
        result.put("message",new StringTag(message));
        result.put("mode",new StringTag(mode));
        result.put("powered",flag(powered));
    }

    private static void sign(Map<String,Tag> result,Reader data) {
        if(data.bool("allow_op_features",false)) result.put("allow_op_features",flag(true));
        result.put("front_text",signSide(data,"front_text"));
        result.put("back_text",signSide(data,"back_text"));
        result.put("is_waxed",flag(data.bool("is_waxed",false)));
    }
    private record Lines(Tag value,String error) {}
    private static Tag emptySign() {
        var empty=new StringTag("");
        return new CompoundTag(Map.of("messages",new ListTag(8,List.of(empty,empty,empty,empty)),
                "color",new StringTag("black"),"has_glowing_text",flag(false)));
    }
    private static Lines lines(Tag tag) {
        if(!(tag instanceof ListTag list)) return new Lines(null,"Not a list: "+print(tag));
        var items=new ArrayList<Tag>();
        var errors=new ArrayList<String>();
        for(Tag raw:list.elements()) {
            if(items.size()==4) break;
            var text=BlockSavedText.read(BlockSavedText.unwrap(raw));
            if(text.error()!=null) errors.add(text.error());
            if(text.tag()!=null) items.add(text.tag());
        }
        if(items.size()<4) return new Lines(null,"List is too short: "+items.size()+", expected range [4-4]");
        if(list.elements().size()>4)
            return new Lines(BlockSavedText.list(items),"List is too long: "+list.elements().size()+", expected range [4-4]");
        return new Lines(BlockSavedText.list(items),errors.isEmpty()?null:String.join("; ",errors.reversed()));
    }
    private static Tag signSide(Reader data,String key) {
        Tag value=data.tags.get(key);
        if(value==null) return emptySign();
        if(!(value instanceof CompoundTag side)) {
            data.failed(key,value,"Not a map: "+print(value));
            return emptySign();
        }
        var fields=side.children();
        var errors=new ArrayList<String>();
        var lines=fields.containsKey("messages") ? lines(fields.get("messages"))
                : new Lines(null,"No key messages in MapLike["+print(side)+"]");
        if(lines.error!=null) errors.add(lines.error);
        Tag filtered=null;
        if(fields.containsKey("filtered_messages")) {
            var read=lines(fields.get("filtered_messages"));
            if(read.error==null) filtered=read.value;
        }
        String color="black";
        if(fields.containsKey("color")) {
            if(fields.get("color") instanceof StringTag named) {
                if(DYES.contains(named.value())) color=named.value();
                else errors.add("Unknown element name: "+named.value());
            } else errors.add("Not a string");
        }
        boolean glowing=false;
        if(fields.containsKey("has_glowing_text")) {
            Number number=number(fields.get("has_glowing_text"));
            if(number==null) errors.add("Not a number");
            else glowing=number.doubleValue()!=0d;
        }
        if(!errors.isEmpty()) data.failed(key,value,String.join("; ",errors.reversed()));
        if(lines.value==null) return emptySign();
        var result=new HashMap<String,Tag>();
        result.put("messages",lines.value);
        if(filtered!=null&&!filtered.equals(lines.value)) result.put("filtered_messages",filtered);
        result.put("color",new StringTag(color));
        result.put("has_glowing_text",flag(glowing));
        return new CompoundTag(result);
    }
    private static void component(Map<String,Tag> result,Reader data,String key) {
        Tag raw=data.tags.get(key);
        if(raw==null) return;
        var saved=BlockSavedText.read(raw);
        if(saved.error()!=null) data.failed(key,raw,saved.error());
        if(saved.tag()!=null) result.put(key,saved.tag());
    }
    private static void skull(Map<String,Tag> result,Reader data) {
        if(data.tags.containsKey("profile")) {
            Tag raw=data.tags.get("profile");
            var saved=BlockSavedText.profile(raw);
            if(saved.error()!=null) data.failed("profile",raw,saved.error());
            if(saved.tag()!=null) result.put("profile",saved.tag());
        }
        String sound=data.identifier("note_block_sound",null);
        if(sound!=null) result.put("note_block_sound",new StringTag(sound));
        component(result,data,"custom_name");
    }
    private static void command(Map<String,Tag> result,Reader data) {
        result.put("Command",new StringTag(data.text("Command","")));
        result.put("SuccessCount",new IntTag(data.integer("SuccessCount",0)));
        component(result,data,"CustomName");
        boolean tracks=data.bool("TrackOutput",true);
        result.put("TrackOutput",flag(tracks));
        if(tracks) component(result,data,"LastOutput");
        boolean update=data.bool("UpdateLastExecution",true);
        result.put("UpdateLastExecution",flag(update));
        if(update) {
            long last=data.longValue("LastExecution",-1);
            if(last!=-1) result.put("LastExecution",new LongTag(last));
        }
        for(String key:List.of("powered","conditionMet","auto")) result.put(key,flag(data.bool(key,false)));
    }
    private static void banner(Map<String,Tag> result,Reader data,Function<String,Set<String>> names) {
        component(result,data,"CustomName");
        Tag raw=data.tags.get("patterns");
        if(raw==null) return;
        if(!(raw instanceof ListTag layers)) { data.failed("patterns",raw,"Not a list: "+print(raw));return; }
        if(layers.elements().isEmpty()) return;
        Set<String> known=names.apply("minecraft:banner_pattern");
        if(known==null) throw new UnsupportedOperationException("named banner patterns require authenticated registry data");
        var out=new ArrayList<Tag>();var errors=new ArrayList<String>();
        for(Tag element:layers.elements()) {
            Tag decoded=BlockSavedText.unwrap(element);
            if(!(decoded instanceof CompoundTag layer)) { errors.add("Not a map: "+print(decoded));continue; }
            Tag pattern=layer.children().get("pattern"),color=layer.children().get("color");
            var issues=new ArrayList<String>();
            String id=null;
            if(pattern instanceof StringTag key) {
                var parsed=parseId(key.value());
                if(parsed.error!=null) issues.add("Not a map: "+print(pattern));
                else if(!known.contains(parsed.id)) issues.add("Failed to get element "+parsed.id+" from registry minecraft:banner_pattern");
                else id=parsed.id;
            } else if(pattern instanceof CompoundTag) {
                throw new UnsupportedOperationException("inline banner pattern save codec");
            } else issues.add(pattern==null ? "No key pattern in MapLike["+print(layer)+"]":"Not a map: "+print(pattern));
            if(!(color instanceof StringTag dye))
                issues.add(color==null ? "No key color in MapLike["+print(layer)+"]":"Not a string");
            else if(!DYES.contains(dye.value())) issues.add("Unknown element name: "+dye.value());
            if(issues.isEmpty()) out.add(new CompoundTag(Map.of("pattern",new StringTag(id),"color",color)));
            else errors.add(String.join("; ",issues.reversed()));
        }
        if(!errors.isEmpty()) data.failed("patterns",raw,String.join("; ",errors.reversed()));
        if(!out.isEmpty()) result.put("patterns",BlockSavedText.list(out));
    }

    private static void beehive(Map<String,Tag> result,Reader data) {
        Tag raw=data.tags.get("bees");
        var kept=new ArrayList<Tag>();
        var errors=new ArrayList<String>();
        if(raw!=null) {
            List<Tag> candidates=elements(raw);
            if(candidates==null) errors.add("Not a list: "+print(raw));
            else for(Tag item:candidates) {
                var occupant=bee(BlockSavedText.unwrap(item));
                if(occupant.error!=null) errors.add(occupant.error);
                if(raw instanceof ListTag && occupant.value!=null) kept.add(occupant.value);
            }
            if(!errors.isEmpty()) data.failed("bees",raw,String.join("; ",errors.reversed()));
        }
        result.put("bees",BlockSavedText.list(kept));
        putVector(result,data,"flower_pos",3);
    }
    private record Saved(Tag value,String error) {}
    private static Saved bee(Tag raw) {
        if(!(raw instanceof CompoundTag map)) return new Saved(null,"Not a map: "+print(raw));
        var fields=map.children();
        var errors=new ArrayList<String>();
        Tag field=fields.get("entity_data");
        var entity=field==null ? new Saved(null,missing(map,"entity_data")) : typedEntity(field);
        if(entity.error!=null) errors.add(entity.error);
        Integer ticks=countField(map,"ticks_in_hive",errors);
        Integer min=countField(map,"min_ticks_in_hive",errors);
        if(entity.value!=null && ticks!=null && min!=null)
            return new Saved(new CompoundTag(Map.of("entity_data",entity.value,"ticks_in_hive",new IntTag(ticks),
                    "min_ticks_in_hive",new IntTag(min))),null);
        return new Saved(null,String.join("; ",errors.reversed()));
    }
    private static Integer countField(CompoundTag map,String key,List<String> errors) {
        Tag value=map.children().get(key);
        if(value==null) { errors.add(missing(map,key));return null; }
        Number number=number(value);
        if(number==null) { errors.add("Not a number");return null; }
        return number.intValue();
    }
    private static Saved typedEntity(Tag raw) {
        CompoundTag entity;
        if(raw instanceof CompoundTag map) entity=map;
        else if(raw instanceof StringTag text) {
            var parsed=CommandSnbtPrefix.read(text.value(),0);
            if(parsed.isEmpty()||parsed.get().translation()!=null||!(parsed.get().value() instanceof CompoundTag map)||
                    !text.value().substring(parsed.get().end()).isBlank())
                throw new UnsupportedOperationException("saved occupant string SNBT diagnostic");
            entity=map;
        } else return new Saved(null,either("Not a compound tag: "+print(raw),"Not a string"));
        Tag id=entity.children().get("id");
        if(id==null) return new Saved(null,"Expected 'id' field in "+print(raw));
        var decoded=builtin(id,"minecraft:entity_type");
        if(decoded.error!=null) return decoded;
        var saved=new HashMap<>(entity.children());
        saved.put("id",decoded.value);
        return new Saved(new CompoundTag(saved),null);
    }
    private static Saved builtin(Tag raw,String registry) {
        if(!(raw instanceof StringTag name)) return new Saved(null,"Not a string");
        var result=parseId(name.value());
        if(result.error!=null) return new Saved(null,"Not a valid resource location: "+name.value()+" "+result.error);
        if(!BlockSavedText.builtInName(registry,result.id))
            return new Saved(null,"Unknown registry key in ResourceKey[minecraft:root / "+registry+"]: "+result.id);
        return new Saved(new StringTag(result.id),null);
    }

    private static void piston(Map<String,Tag> result,Reader data) {
        Tag source=data.tags.get("blockState");
        Tag state=new StringTag("minecraft:air");
        if(source!=null) {
            var value=blockState(source);
            if(value.error!=null) data.failed("blockState",source,value.error);
            if(value.value!=null) state=value.value;
        }
        result.put("blockState",state);
        byte facing=0;
        if(data.tags.containsKey("facing")) {
            Tag raw=data.tags.get("facing");
            Number n=number(raw);
            if(n==null) data.failed("facing",raw,"Not a number");
            else facing=(byte)Math.abs((byte)n.intValue()%6);
        }
        result.put("facing",new ByteTag(facing));
        result.put("progress",new FloatTag(data.floatValue("progress",0f)));
        result.put("extending",flag(data.bool("extending",false)));
        result.put("source",flag(data.bool("source",false)));
    }
    private static Saved blockState(Tag value) {
        if(value instanceof StringTag) {
            var item=builtin(value,"minecraft:block");
            return item.error==null ? item : new Saved(null,either(item.error,"Not a map: "+print(value)));
        }
        if(!(value instanceof CompoundTag map)) return new Saved(null,either("Not a string","Not a map: "+print(value)));
        Tag input=map.children().get("id");
        if(input==null) return new Saved(null,either("Not a string",missing(map,"id")));
        var item=builtin(input,"minecraft:block");
        if(item.error!=null) return new Saved(null,either("Not a string",item.error));
        var fixed=new HashMap<>(map.children());
        fixed.put("id",item.value);
        var states=VanillaWorldRegistries.v26_4_1().blockStates();
        return new Saved(states.encode(states.decode(new CompoundTag(fixed))),null);
    }

    private static void beacon(Map<String,Tag> result,Reader data,Function<String,Set<String>> authenticatedNames) {
        result.put("Levels",new IntTag(0));
        var allowed=Set.of("minecraft:speed","minecraft:haste","minecraft:resistance","minecraft:jump_boost",
                "minecraft:strength","minecraft:regeneration");
        for(String key:List.of("primary_effect","secondary_effect")) {
            Tag raw=data.tags.get(key);
            if(raw==null) continue;
            var effect=builtin(raw,"minecraft:mob_effect");
            if(effect.error!=null) data.failed(key,raw,effect.error);
            else if(effect.value instanceof StringTag name && allowed.contains(name.value())) result.put(key,name);
        }
        component(result,data,"CustomName");
        savedLock(result,data,authenticatedNames);
    }
    static List<Tag> elements(Tag raw) {
        if(raw instanceof ListTag list) return list.elements();
        var result=new ArrayList<Tag>();
        if(raw instanceof IntArrayTag list) for(int e:list.value()) result.add(new IntTag(e));
        else if(raw instanceof ByteArrayTag list) for(byte e:list.value()) result.add(new ByteTag(e));
        else if(raw instanceof LongArrayTag list) for(long e:list.value()) result.add(new LongTag(e));
        else return null;
        return result;
    }
    static String either(String a,String b) { return "Failed to parse either. First: "+a+"; Second: "+b; }
    static String missing(CompoundTag map,String key) { return "No key "+key+" in MapLike["+print(map)+"]"; }

    static final class Reader {
        final Map<String,Tag> tags;
        final List<String> problems=new ArrayList<>();
        final Function<String,Set<String>> names;
        Reader(Map<String,Tag> tags) { this(tags,name -> null); }
        Reader(Map<String,Tag> tags,Function<String,Set<String>> names) { this.tags=tags; this.names=names; }

        private void wrongType(String key,String want,Tag actual) {
            problems.add("Expected field '"+key+"' to contain value of type "+want+", but got "+NBT_NAMES.get(actual.type()));
        }
        private int[] intArray(String key) {
            Tag value=tags.get(key);
            if(value==null) return null;
            if(value instanceof IntArrayTag a) return a.value();
            wrongType(key,"INT[]",value);
            return null;
        }

        Number numeric(String key) {
            Tag value=tags.get(key);
            if (value==null) return null;
            Number n=number(value);
            if (n==null) problems.add("Expected field '"+key+"' to contain number, but got "+NBT_NAMES.get(value.type()));
            return n;
        }
        int integer(String key,int fallback) {
            Integer v=optionalInt(key);
            return v==null?fallback:v;
        }
        private Integer optionalInt(String key) {
            Number n=numeric(key);
            if(n==null) return null;
            return n instanceof Double || n instanceof Float ? (int)Math.floor(n.doubleValue()) : n.intValue();
        }
        private long longValue(String key,long fallback) {
            Long v=optionalLong(key);
            return v==null?fallback:v;
        }
        private Long optionalLong(String key) {
            Number n=numeric(key);
            if(n==null) return null;
            return n instanceof Double || n instanceof Float ? (long)Math.floor(n.doubleValue()) : n.longValue();
        }
        private float floatValue(String key,float fallback) {
            Number n=numeric(key);
            if (n==null) return fallback;
            float f=n.floatValue();
            return f==0f?0f:f;
        }
        private boolean bool(String key,boolean fallback) {
            Number n=numeric(key);
            if(n==null) return fallback;
            return n instanceof Float || n instanceof Double
                    ? (byte)Math.min(127,Math.max(-128,Math.floor(n.doubleValue())))!=0 : n.byteValue()!=0;

        }
        private String text(String key,String fallback) {
            Tag value=tags.get(key);
            if (value==null) return fallback;
            if (value instanceof StringTag s) return s.value();
            problems.add("Expected field '"+key+"' to contain value of type STRING, but got "+NBT_NAMES.get(value.type()));
            return fallback;
        }
        private String identifier(String key,String fallback) {
            Tag value=tags.get(key);
            if (value==null) return fallback;
            if (!(value instanceof StringTag s)) {
                failed(key,value,"Not a string");
                return fallback;
            }
            var parsed=parseId(s.value());
            if (parsed.error==null) return parsed.id;
            failed(key,value,"Not a valid resource location: "+s.value()+" "+parsed.error);
            return fallback;
        }
        private String enumeration(String key,Set<String> names,String fallback,boolean legacy) {
            Tag value=tags.get(key);
            if (value==null) return fallback;
            if (!(value instanceof StringTag s)) {
                failed(key,value,"Not a string");
                return fallback;
            }
            if (names.contains(s.value())) return s.value();
            failed(key,value,(legacy ? "No value with id: " : "Unknown element name: ")+s.value());
            return fallback;
        }
        int[] vector(String key,int size) {
            Tag value=tags.get(key);
            if(value==null) return null;
            int[] ints;
            if (value instanceof IntArrayTag array) ints=array.value();
            else if (value instanceof ByteArrayTag array) {
                byte[] source=array.value();
                ints=new int[source.length];
                for(int i=0;i<ints.length;i++) ints[i]=source[i];
            } else if(value instanceof LongArrayTag array) ints=Arrays.stream(array.value()).mapToInt(i -> (int)i).toArray();
            else if(value instanceof ListTag list) {
                ints=new int[list.elements().size()];
                for(int i=0;i<ints.length;i++) {
                    Tag entry=list.elements().get(i);
                    if (entry instanceof CompoundTag map && map.children().size()==1 && map.children().containsKey(""))
                        entry=map.children().get("");
                    Number number=number(entry);
                    if (number==null) {
                        failed(key,value,"Some elements are not ints: "+print(value));
                        return null;
                    }
                    ints[i]=number.intValue();
                }
            } else {
                failed(key,value,"Not a list");
                return null;
            }
            if(ints.length!=size) {
                failed(key,value,"Input is not a list of "+size+" ints");
                if (ints.length<size) return null;
                return Arrays.copyOf(ints,size);
            }
            return ints;
        }
        void failed(String key,Tag value,String reason) {
            problems.add("Failed to decode value '"+print(value)+"' from field '"+key+"': "+reason);
        }
    }
    record Id(String id,String error) {}
    static Id parseId(String raw) {
        int at=raw.indexOf(':');
        String namespace=at<=0 ? "minecraft":raw.substring(0,at);
        String path=at<0 ? raw:raw.substring(at+1);
        String id=namespace+":"+path;
        if(namespace.equals("..") || !namespace.matches("[a-z0-9_.-]*"))
            return new Id(null,"Non [a-z0-9_.-] character in namespace of identifier: "+quoteInvalid(id));
        if(!path.matches("[a-z0-9/._-]*"))
            return new Id(null,"Non [a-z0-9/._-] character in path of location: "+quoteInvalid(id));
        return new Id(id,null);
    }
    private static String quoteInvalid(String text) {
        var out=new StringBuilder();
        for(int i=0;i<text.length();i++) {
            char c=text.charAt(i);
            switch(c) {
                case '\\' -> out.append("\\\\"); case '"' -> out.append("\\\""); case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r"); case '\t' -> out.append("\\t"); case '\b' -> out.append("\\b"); case '\f' -> out.append("\\f");
                default -> {
                    if(c<32 || c>127) out.append(String.format("\\u%04X",(int)c));
                    else out.append(c);
                }
            }
        }
        return out.toString();
    }
    static Number number(Tag value) {
        return switch (value) {
            case null -> null;
            case ByteTag n -> n.value(); case ShortTag n -> n.value(); case IntTag n -> n.value(); case LongTag n -> n.value();
            case FloatTag n -> n.value(); case DoubleTag n -> n.value(); default -> null;
        };
    }
    static ByteTag flag(boolean value) { return new ByteTag((byte)(value?1:0)); }
    static String print(Tag value) { return CommandSnbtPrefix.print(value); }
}
