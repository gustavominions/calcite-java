package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Particle command strings saved before the 3818.4 schema change. */
final class HistoricalParticleFix {
    private HistoricalParticleFix() {}
    private static String id(String text) {
        return text.indexOf(':')<0?"minecraft:"+text:text.startsWith(":")?"minecraft"+text:text;
    }
    static CompoundTag unflatten(String text) {
        int space=text.indexOf(' ');
        String type=id(space<0?text:text.substring(0,space));
        var out=new LinkedHashMap<String,Tag>();
        out.put("type",new StringTag(type));
        if(space<0)return new CompoundTag(out);
        String rest=text.substring(space+1);
        if(type.equals("minecraft:item")) {
            int brace=rest.indexOf('{');
            out.put("item",new CompoundTag(Map.of("Count",new IntTag(1),
                    "id",new StringTag(brace<0?rest:rest.substring(0,brace)))));
        } else if(Set.of("minecraft:block","minecraft:block_marker","minecraft:falling_dust","minecraft:dust_pillar").contains(type)) {
            int bracket=rest.indexOf('[');
            var state=new LinkedHashMap<String,Tag>();
            state.put("Name",new StringTag(id(bracket<0?rest:rest.substring(0,bracket))));
            if(bracket>=0)try {
                var props=new Reader(rest.substring(bracket)).properties();
                if(!props.isEmpty())state.put("Properties",new CompoundTag(props));
            } catch(IllegalArgumentException ignored) { }
            out.put("block_state",new CompoundTag(state));
        } else try {
            var reader=new Reader(rest);
            switch(type) {
                case "minecraft:dust" -> {
                    Tag color=reader.vector();reader.spaceChar();float scale=reader.floating();
                    out.put("color",color);out.put("scale",new FloatTag(scale));
                }
                case "minecraft:dust_color_transition" -> {
                    Tag from=reader.vector();reader.spaceChar();float scale=reader.floating();
                    reader.spaceChar();Tag to=reader.vector();
                    out.put("from_color",from);out.put("to_color",to);out.put("scale",new FloatTag(scale));
                }
                case "minecraft:sculk_charge" -> out.put("roll",new FloatTag(reader.floating()));
                case "minecraft:shriek" -> out.put("delay",new IntTag(reader.integer()));
                case "minecraft:vibration" -> {
                    int x=floor((float)reader.floating());reader.spaceChar();
                    int y=floor((float)reader.floating());reader.spaceChar();
                    int z=floor((float)reader.floating());reader.spaceChar();int ticks=reader.integer();
                    out.put("destination",new CompoundTag(Map.of("type",new StringTag("minecraft:block"),
                            "pos",new IntArrayTag(new int[]{x,y,z}))));
                    out.put("arrival_in_ticks",new IntTag(ticks));
                }
                default -> { }
            }
        } catch(IllegalArgumentException ignored) { }
        return new CompoundTag(out);
    }
    /** 3818.5 componentizes the item produced by the preceding particle-string fix. */
    static Tag componentizeGeneratedItem(Tag raw) {
        if (!(raw instanceof CompoundTag entity) || !(entity.children().get("Particle") instanceof CompoundTag particle)
                || !(particle.children().get("item") instanceof CompoundTag item)) return raw;
        var options = new LinkedHashMap<>(particle.children());
        options.put("item",HistoricalComponentItems.selected(item,3818,3819,0));
        var fields = new LinkedHashMap<>(entity.children());
        fields.put("Particle",new CompoundTag(options));
        return new CompoundTag(fields);
    }

    private static int floor(float value) { return (int)Math.floor(value); }
    static void upgrade(Map<String,Tag> fields,int from,int to) {
        if(from*10<38184&&to*10>=38184&&fields.get("Particle") instanceof StringTag text)
            fields.put("Particle",unflatten(text.value()));
        if(from*10>=38184||to*10>=38184)
            blockState(fields,from>=4420?"custom_particle":"Particle",Math.max(from*10,38184),to*10);
    }
    static void blockState(Map<String,Tag> fields,String key,int after,int upto) {
        if(after>upto||!(fields.get(key) instanceof CompoundTag particle))return;
        if(!(particle.children().get("block_state") instanceof CompoundTag state))return;
        var fixed=new LinkedHashMap<>(particle.children());
        fixed.put("block_state",HistoricalBlockState.upgradeBetween(state,after,upto));
        fields.put(key,new CompoundTag(fixed));
    }
    private static final class Reader {
        private final String text;
        private int pos;
        Reader(String text) { this.text=text; }
        private IllegalArgumentException bad() { return new IllegalArgumentException("invalid particle options"); }
        private char peek() { return pos<text.length()?text.charAt(pos):'\0'; }
        void spaceChar() { if(peek()!=' ')throw bad();pos++; }
        private void whitespace() { while(pos<text.length()&&Character.isWhitespace(peek()))pos++; }
        private String number() {
            int start=pos;
            while(pos<text.length()&&"0123456789.-".indexOf(peek())>=0)pos++;
            if(start==pos)throw bad();
            return text.substring(start,pos);
        }
        float floating() { try { return Float.parseFloat(number()); } catch(NumberFormatException e) { throw bad(); } }
        int integer() { try { return Integer.parseInt(number()); } catch(NumberFormatException e) { throw bad(); } }
        Tag vector() {
            var values=new ArrayList<Tag>();
            values.add(new FloatTag(floating()));spaceChar();
            values.add(new FloatTag(floating()));spaceChar();values.add(new FloatTag(floating()));
            return ChunkSidecarNbt.mixedList(values);
        }
        private String word() {
            char quote=peek();
            if(quote=='"'||quote=='\'') {
                pos++;var result=new StringBuilder();
                while(pos<text.length()) {
                    char c=text.charAt(pos++);
                    if(c==quote)return result.toString();
                    if(c=='\\') {
                        if(pos>=text.length())throw bad();
                        c=text.charAt(pos++);
                        if(c!=quote&&c!='\\')throw bad();
                    }
                    result.append(c);
                }
                throw bad();
            }
            int start=pos;
            while(pos<text.length()&&("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_-.+".indexOf(peek())>=0))pos++;
            if(start==pos)throw bad();
            return text.substring(start,pos);
        }
        Map<String,Tag> properties() {
            if(peek()!='[')throw bad();pos++;whitespace();
            var out=new LinkedHashMap<String,Tag>();
            while(pos<text.length()&&peek()!=']') {
                String key=word();whitespace();
                if(peek()!='=')throw bad();pos++;whitespace();
                String value=word();whitespace();out.put(key,new StringTag(value));
                if(peek()!=',')break;
                pos++;whitespace();
            }
            if(peek()!=']')throw bad();
            return out;
        }
    }
}
