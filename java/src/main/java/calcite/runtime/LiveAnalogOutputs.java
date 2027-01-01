package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks;
import calcite.world.StockItemData;
import java.util.HashMap;
import java.util.Map;
import java.util.OptionalInt;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.IntFunction;

/** Analog block outputs read from the live state and saved block entity. */
final class LiveAnalogOutputs {
    private final LivePlayWorld world;
    private final IntFunction<String> name;
    private final BiFunction<Integer,String,String> property;
    private final BiPredicate<Integer,BlockPos> conductor;
    private LiveSavedJukeboxes jukeboxes;
    void jukeboxes(LiveSavedJukeboxes owner){jukeboxes=java.util.Objects.requireNonNull(owner);}
    private static final Map<String,Integer> MAX_STACK = stackSizes();

    LiveAnalogOutputs(LivePlayWorld world, IntFunction<String> name,
                      BiFunction<Integer,String,String> property, BiPredicate<Integer,BlockPos> conductor) {
        this.world=world; this.name=name; this.property=property; this.conductor=conductor;
    }
    private static Map<String,Integer> stackSizes() {
        var sizes=new HashMap<String,Integer>();
        var registry=ScalarItemStacks.builtin();
        for(int i=0;i<registry.itemCount();i++) {
            var item=registry.item(i); sizes.put(item.key(),item.maximumStack());
        }
        return Map.copyOf(sizes);
    }
    private int number(Tag tag, int fallback) {
        return tag instanceof IntTag i?i.value():tag instanceof ByteTag b?b.value():
                tag instanceof ShortTag s?s.value():fallback;
    }
    private int prop(int state,String key,int fallback) {
        try { String value=property.apply(state,key); return value==null?fallback:Integer.parseInt(value); }
        catch(NumberFormatException invalid) { return fallback; }
    }
    private boolean flag(int state,String key) { return "true".equals(property.apply(state,key)); }
    private Map<String,Tag> entity(BlockPos pos,String id) {
        var tag=world.blockEntity(pos);
        if(tag.isEmpty() || !new StringTag(id).equals(tag.get().children().get("id"))) return Map.of();
        return tag.get().children();
    }
    private static Direction direction(String value) {
        if(value==null)return null;
        return switch(value) {case "north"->Direction.NORTH;case "south"->Direction.SOUTH;
            case "east"->Direction.EAST;case "west"->Direction.WEST;default->null;};
    }
    private float fullness(Map<String,Tag> fields,int size) {
        float[] slots=new float[size];
        if(fields.get("item") instanceof CompoundTag item && size>0) slots[0]=fraction(item);
        if(fields.get("Items") instanceof ListTag list) for(Tag tag:list.elements()) if(tag instanceof CompoundTag item) {
            int slot=number(item.children().get("Slot"),0)&255;
            if(slot<size) slots[slot]=fraction(item);
        }
        float sum=0; for(float slot:slots)sum+=slot;
        return sum;
    }
    private float fraction(CompoundTag item) {
        var fields=item.children();
        if(!(fields.get("id") instanceof StringTag id) || id.value().equals("minecraft:air"))return 0;
        int count=number(fields.get("count"),1), max=MAX_STACK.getOrDefault(id.value(),64);
        if(fields.get("components") instanceof CompoundTag components) {
            max=number(components.children().get("minecraft:max_stack_size"),max);
            if(components.children().containsKey("!minecraft:max_stack_size"))max=1;
        }
        return count<=0||max<=0?0:(float)count/Math.min(max,99);
    }
    static int maximumStack(CompoundTag item) {
        var fields=item.children();
        int max=fields.get("id") instanceof StringTag id?MAX_STACK.getOrDefault(id.value(),64):64;
        if(fields.get("components") instanceof CompoundTag components) {
            var override=components.children().get("minecraft:max_stack_size");
            if(override instanceof IntTag value)max=value.value();
            if(components.children().containsKey("!minecraft:max_stack_size"))max=1;
        }
        return Math.max(1,Math.min(99,max));
    }
    // Same native ascending-slot floating accumulation for an intermediate
    // private chest image whose table and seed have already been consumed.
    int stockChestLootSignal(ListTag items){return signal(fullness(Map.of("Items",items),27),27);}
    private int signal(float sum,int size) {
        float share=sum/size; return (int)Math.floor(share*14)+(share>0?1:0);
    }
    private boolean blocked(BlockPos pos) {
        var above=Direction.UP.move(pos); var s=world.state(above);
        return s.isPresent() && conductor.test(s.getAsInt(),above);
    }
    /** Native book_pages: an absent removed component differs from an empty book. */
    private static OptionalInt lecternPages(Map<String,Tag> entity){
        if(!(entity.get("Book") instanceof CompoundTag book))return OptionalInt.empty();
        var fields=book.children();
        Map<String,Tag> patch=fields.get("components") instanceof CompoundTag c?c.children():Map.of();
        String key=patch.containsKey("minecraft:written_book_content")?"minecraft:written_book_content":
                patch.containsKey("minecraft:writable_book_content")?"minecraft:writable_book_content":null;
        if(key!=null){
            int pages=patch.get(key) instanceof CompoundTag c&&c.children().get("pages") instanceof ListTag list
                    ?list.elements().size():0;
            return OptionalInt.of(pages);
        }
        if(new StringTag("minecraft:writable_book").equals(fields.get("id"))
                &&!patch.containsKey("!minecraft:writable_book_content"))return OptionalInt.of(0);
        return OptionalInt.empty();
    }
    static int lecternSignal(boolean hasBook,Map<String,Tag> tags){
        if(!hasBook)return 0;
        var content=lecternPages(tags);
        int pages=content.orElse(0),saved=tags.get("Page") instanceof IntTag page?page.value():0;
        int page=Math.min(Math.max(0,saved),pages-1);
        float progress=pages>1?(float)page/((float)pages-1f):1f;
        return (int)Math.floor(progress*14f)+(content.isPresent()?1:0);
    }
    OptionalInt output(BlockPos pos,int state,Direction towardComparator) {
        String block=name.apply(state), path=block.startsWith("minecraft:")?block.substring(10):block;
        if(path.equals("jukebox")&&jukeboxes!=null)return OptionalInt.of(jukeboxes.comparator(pos));
        if(path.equals("crafter"))return StockEmptyCrafter.signal(world,pos,state);
        if(path.equals("cake"))return OptionalInt.of((7-prop(state,"bites",0))*2);
        if(path.endsWith("_candle_cake"))return OptionalInt.of(14);
        if(path.equals("composter")||path.equals("water_cauldron")||path.equals("powder_snow_cauldron"))
            return OptionalInt.of(prop(state,"level",0));
        if(path.equals("lava_cauldron"))return OptionalInt.of(3);
        if(path.equals("beehive")||path.equals("bee_nest"))return OptionalInt.of(prop(state,"honey_level",0));
        if(path.equals("end_portal_frame"))return OptionalInt.of(flag(state,"eye")?15:0);
        if(path.equals("respawn_anchor"))return OptionalInt.of((int)Math.floor(prop(state,"charges",0)/4F*15F));
        if(path.endsWith("copper_bulb"))return OptionalInt.of(flag(state,"lit")?15:0);
        if(path.equals("chest")||path.equals("trapped_chest")) {
            if(blocked(pos))return OptionalInt.of(0);
            var first=entity(pos,block);
            String type=property.apply(state,"type"); Direction facing=direction(property.apply(state,"facing"));
            if(facing!=null && ("left".equals(type)||"right".equals(type))) {
                Direction cw=switch(facing){case NORTH->Direction.EAST;case EAST->Direction.SOUTH;
                    case SOUTH->Direction.WEST;default->Direction.NORTH;};
                var other=("left".equals(type)?cw:cw.opposite()).move(pos);
                var otherState=world.state(other);
                if(otherState.isPresent()&&name.apply(otherState.getAsInt()).equals(block)
                        && !type.equals(property.apply(otherState.getAsInt(),"type"))
                        && "single".equals(property.apply(otherState.getAsInt(),"type"))==false
                        && facing==direction(property.apply(otherState.getAsInt(),"facing"))) {
                    if(blocked(other))return OptionalInt.of(0);
                    var second=entity(other,block);
                    return OptionalInt.of(signal(fullness(first,27)+fullness(second,27),54));
                }
            }
            return OptionalInt.of(signal(fullness(first,27),27));
        }
        int size=switch(path) {case "furnace","blast_furnace","smoker"->3;case "barrel"->27;
            case "brewing_stand","hopper"->5;case "dispenser","dropper"->9;case "decorated_pot"->1;
            default->path.endsWith("shulker_box")?27:0;};
        if(size>0) {
            String id=path.endsWith("shulker_box")?"minecraft:shulker_box":block;
            return OptionalInt.of(signal(fullness(entity(pos,id),size),size));
        }
        if(path.equals("lectern"))return OptionalInt.of(flag(state,"has_book")?lecternSignal(true,entity(pos,block)):0);
        if(path.equals("chiseled_bookshelf"))return OptionalInt.of(number(entity(pos,block).get("last_interacted_slot"),-1)+1);
        if(path.equals("command_block")||path.equals("chain_command_block")||path.equals("repeating_command_block"))
            return OptionalInt.of(number(entity(pos,"minecraft:command_block").get("SuccessCount"),0));
        if(path.equals("sculk_sensor")||path.equals("calibrated_sculk_sensor"))
            return OptionalInt.of("active".equals(property.apply(state,"sculk_sensor_phase"))?
                    number(entity(pos,block).get("last_vibration_frequency"),0):0);
        return OptionalInt.empty();
    }
}
