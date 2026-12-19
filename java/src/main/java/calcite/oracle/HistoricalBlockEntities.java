package calcite.oracle;

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Selected typed block-entity fixes from Calcite datafix/fixes.calx. */
final class HistoricalBlockEntities {
    private static final List<String> SIGN_FIELDS=List.of("Text1","Text2","Text3","Text4",
            "FilteredText1","FilteredText2","FilteredText3","FilteredText4","Color","GlowingText");
    private static final String EMPTY="{\"text\":\"\"}";
    private HistoricalBlockEntities() {}

    static CompoundTag upgrade(CompoundTag input,String id,int from,int to) {
        var fields=new LinkedHashMap<>(input.children());
        boolean sign=id.equals("minecraft:sign"), hanging=id.equals("minecraft:hanging_sign");
        if(crosses(from,to,30970)&&sign)
            for(String key:List.of("FilteredText1","FilteredText2","FilteredText3","FilteredText4")) fields.remove(key);
        if(crosses(from,to,sign?34390:34391)&&(sign||hanging)) doubleSided(fields);
        if(crosses(from,to,sign?35640:35641)&&(sign||hanging)) {
            if(number(fields.get("_filtered_correct"),0)!=0) fields.remove("_filtered_correct");
            else {
                for(String side:List.of("front_text","back_text")) {
                    if(!(fields.get(side) instanceof CompoundTag text)) continue;
                    var copy=new LinkedHashMap<>(text.children());
                    if(copy.get("filtered_messages") instanceof ListTag filtered) {
                        List<Tag> lines=copy.get("messages") instanceof ListTag messages?messages.elements():List.of();
                        var fixed=new ArrayList<Tag>();
                        for(int i=0;i<filtered.elements().size();i++) {
                            Tag value=filtered.elements().get(i);
                            fixed.add(value.equals(new StringTag(EMPTY))?(i<lines.size()?lines.get(i):new StringTag(EMPTY)):value);
                        }
                        if(fixed.equals(lines)) copy.remove("filtered_messages");
                        else copy.put("filtered_messages",strings(fixed));
                    }
                    fields.put(side,new CompoundTag(copy));
                }
                SIGN_FIELDS.forEach(fields::remove);
            }
        }
        if(crosses(from,to,34380)) {
            if(id.equals("minecraft:suspicious_sand")) { id="minecraft:brushable_block"; fields.put("id",new StringTag(id)); }
            if(id.equals("minecraft:brushable_block")) { rename(fields,"loot_table","LootTable"); rename(fields,"loot_table_seed","LootTableSeed"); }
        }
        if(crosses(from,to,38130)) {
            if(id.equals("minecraft:beehive")) position(fields,"FlowerPos","flower_pos");
            if(id.equals("minecraft:end_gateway")) position(fields,"ExitPortal","exit_portal");
        }
        if(crosses(from,to,38180)&&id.equals("minecraft:beehive")&&fields.remove("Bees") instanceof ListTag bees) {
            var values=new ArrayList<Tag>();
            for(Tag bee:bees.elements()) {
                if(bee instanceof CompoundTag b) {
                    var copy=new LinkedHashMap<>(b.children());
                    rename(copy,"EntityData","entity_data"); rename(copy,"TicksInHive","ticks_in_hive");
                    rename(copy,"MinOccupationTicks","min_ticks_in_hive"); values.add(new CompoundTag(copy));
                } else values.add(bee);
            }
            fields.put("bees",new ListTag(values.isEmpty()?0:bees.elementType(),values));
        }
        if(crosses(from,to,38330)&&id.equals("minecraft:brushable_block")&&fields.get("item") instanceof CompoundTag item) {
            if(!(item.children().get("id") instanceof StringTag name)||name.value().equals("minecraft:air")||number(item.children().get("count"),0)==0)
                fields.remove("item");
        }
        if(crosses(from,to,39450)&&id.equals("minecraft:jukebox")) {
            long since=longNumber(fields.get("TickCount"))-longNumber(fields.get("RecordStartTick"));
            fields.remove("IsPlaying"); fields.remove("TickCount"); fields.remove("RecordStartTick");
            if(since>0) fields.put("ticks_since_song_started",new LongTag(since));
        }
        if(crosses(from,to,41810)&&List.of("minecraft:furnace","minecraft:smoker","minecraft:blast_furnace").contains(id)) {
            rename(fields,"CookTime","cooking_time_spent"); rename(fields,"CookTimeTotal","cooking_total_time");
            rename(fields,"BurnTime","lit_time_remaining");
            if(fields.containsKey("lit_time_remaining")) fields.put("lit_total_time",fields.get("lit_time_remaining"));
        }
        if(crosses(from,to,50020)&&(sign||hanging)) fields.put("allow_op_features",new ByteTag((byte)1));
        if(sign||hanging) for(String side:List.of("front_text","back_text")) {
            if(!(fields.get(side) instanceof CompoundTag text)) continue;
            var copy=new LinkedHashMap<>(text.children());
            for(String key:List.of("messages","filtered_messages")) if(copy.get(key) instanceof ListTag lines) {
                var out=new ArrayList<Tag>();
                for(Tag line:lines.elements()) out.add(ScoreboardLabelFix.upgrade(line,from,false));
                copy.put(key,strings(out));
            }
            fields.put(side,new CompoundTag(copy));
        }
        if(fields.containsKey("CustomName")&&from<4292)
            fields.put("CustomName",ScoreboardLabelFix.upgrade(fields.get("CustomName"),from,false));
        return new CompoundTag(fields);
    }

    private static void doubleSided(Map<String,Tag> fields) {
        var messages=new ArrayList<Tag>(); var filtered=new ArrayList<Tag>(); boolean any=false;
        for(int i=1;i<=4;i++) {
            Tag line=fields.getOrDefault("Text"+i,new StringTag(EMPTY)); messages.add(line);
            Tag f=fields.get("FilteredText"+i); any|=f!=null; filtered.add(f==null?line:f);
        }
        var front=new LinkedHashMap<String,Tag>(); front.put("messages",strings(messages));
        front.put("color",fields.getOrDefault("Color",new StringTag("black")));
        front.put("has_glowing_text",fields.getOrDefault("GlowingText",new ByteTag((byte)0)));
        if(any) front.put("filtered_messages",strings(filtered));
        var back=new LinkedHashMap<String,Tag>(); back.put("messages",strings(List.of(new StringTag(EMPTY),new StringTag(EMPTY),new StringTag(EMPTY),new StringTag(EMPTY))));
        back.put("color",new StringTag("black")); back.put("has_glowing_text",new ByteTag((byte)0));
        fields.put("front_text",new CompoundTag(front)); fields.put("back_text",new CompoundTag(back));
        fields.put("is_waxed",new ByteTag((byte)0)); fields.put("_filtered_correct",new ByteTag((byte)1));
        SIGN_FIELDS.forEach(fields::remove);
    }

    private static void position(Map<String,Tag> fields,String old,String next) {
        Tag value=fields.remove(old); if(value==null)return;
        if(value instanceof CompoundTag p&&p.children().keySet().containsAll(List.of("X","Y","Z"))) {
            Number x=num(p.children().get("X")),y=num(p.children().get("Y")),z=num(p.children().get("Z"));
            if(x!=null&&y!=null&&z!=null)value=new IntArrayTag(new int[]{x.intValue(),y.intValue(),z.intValue()});
        }
        fields.put(next,value);
    }
    private static boolean crosses(int from,int to,int key) { return (long)from*10<key&&(long)to*10>=key; }
    private static void rename(Map<String,Tag> fields,String old,String next) { Tag value=fields.remove(old); if(value!=null)fields.put(next,value); }
    private static Number num(Tag tag) {
        return switch(tag) {
            case ByteTag t -> t.value(); case ShortTag t -> t.value(); case IntTag t -> t.value();
            case LongTag t -> t.value(); case FloatTag t -> t.value(); case DoubleTag t -> t.value(); case null,default -> null;
        };
    }
    private static double number(Tag tag,double fallback) { Number n=num(tag); return n==null?fallback:n.doubleValue(); }
    private static long longNumber(Tag tag) { Number n=num(tag); return n==null?0:n.longValue(); }
    private static ListTag strings(List<Tag> values) {
        if(values.isEmpty())return new ListTag(0,List.of());
        int type=values.getFirst().type();
        if(values.stream().anyMatch(v->v.type()!=type)) throw new UnsupportedOperationException("mixed historical sign text");
        return new ListTag(type,values);
    }
}
