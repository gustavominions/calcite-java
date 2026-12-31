package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.HashMap;
import java.util.Optional;

/** Detached own-data projection of native ordinary display roots.
 * Never instantiates, ticks, resolves dynamic content or edits a physical entity. */
public final class StockDisplayPayload {
    public enum Kind { BLOCK, ITEM, TEXT }
    private static final String[] BILLBOARDS={"fixed","vertical","horizontal","center"};
    private static final String[] CONTEXTS={"none","thirdperson_lefthand","thirdperson_righthand","firstperson_lefthand",
            "firstperson_righthand","head","gui","ground","fixed","on_shelf"};
    private static final String[] ALIGNMENTS={"center","left","right"};
    private final int row;
    private final Kind kind;
    private final int interpolationDelay;
    private final StockDisplayTransform.Parts transform;
    private final CompoundTag savedOwn;
    private final Tag contentGiven;
    private StockDisplayPayload(int row,Kind kind,int interpolationDelay,StockDisplayTransform.Parts transform,CompoundTag own,Tag content){
        this.row=row;this.kind=kind;this.interpolationDelay=interpolationDelay;this.transform=transform;this.savedOwn=own;this.contentGiven=content;
    }
    /** Physical source row index, not a runtime entity ID. */
    public int row(){return row;}
    public Kind kind(){return kind;}
    /** Native transient interpolation delay, absent in savedOwn. */
    public int interpolationDelay(){return interpolationDelay;}
    /** Native canonical own scalar/transform fields only; not a replacement entity root. */
    public CompoundTag savedOwn(){return savedOwn;}
    /** The original physical raw content, retained even for an opaque projection. */
    public Optional<Tag> contentGiven(){return Optional.ofNullable(contentGiven);}
    /** Explicit passive stock content projection. Empty Optional means
     * unsupported/opaque; a present empty compound is an absent native item.
     * No runtime entity or saved body changes, and no dynamic text resolution. */
    public Optional<CompoundTag> stockContent(){return StockDisplayContent.read(kind,contentGiven);}

    // Package-only native arithmetic witness, in transformation field order.
    float[] transformWords(){return transform.words();}
    static StockDisplayPayload read(int row,CompoundTag raw){
        var m=raw.children();
        if(!(m.get("id") instanceof StringTag id))return null;
        Kind kind=switch(id.value()){
            case "minecraft:block_display"->Kind.BLOCK;case "minecraft:item_display"->Kind.ITEM;case "minecraft:text_display"->Kind.TEXT;
            default->null;
        };
        if(kind==null)return null;
        var parts=StockDisplayTransform.read(m.get("transformation"));
        var out=new HashMap<String,Tag>();out.put("transformation",parts.saved());
        out.put("billboard",new StringTag(named(m.get("billboard"),BILLBOARDS)));
        out.put("interpolation_duration",new IntTag(integer(m.get("interpolation_duration"),0)));
        out.put("teleport_duration",new IntTag(Math.clamp(integer(m.get("teleport_duration"),0),0,59)));
        out.put("view_range",floating(m.get("view_range"),1F));out.put("shadow_radius",floating(m.get("shadow_radius"),0F));
        out.put("shadow_strength",floating(m.get("shadow_strength"),1F));out.put("width",floating(m.get("width"),0F));
        out.put("height",floating(m.get("height"),0F));out.put("glow_color_override",new IntTag(integer(m.get("glow_color_override"),-1)));
        if(m.get("brightness") instanceof CompoundTag b){
            Integer block=numberInt(b.children().get("block")),sky=numberInt(b.children().get("sky"));
            if(block!=null&&sky!=null&&block>=0&&block<=15&&sky>=0&&sky<=15){
                var light=new HashMap<String,Tag>();light.put("block",new IntTag(block));light.put("sky",new IntTag(sky));
                out.put("brightness",new CompoundTag(light));
            }
        }
        Tag content=switch(kind){case BLOCK->m.get("block_state");case ITEM->m.get("item");case TEXT->m.get("text");};
        if(kind==Kind.ITEM)out.put("item_display",new StringTag(named(m.get("item_display"),CONTEXTS)));
        else if(kind==Kind.TEXT){
            out.put("line_width",new IntTag(integer(m.get("line_width"),200)));out.put("background",new IntTag(integer(m.get("background"),1073741824)));
            out.put("text_opacity",new ByteTag(byteValue(m.get("text_opacity"),(byte)-1)));
            out.put("shadow",flag(m.get("shadow")));out.put("see_through",flag(m.get("see_through")));out.put("default_background",flag(m.get("default_background")));
            out.put("alignment",new StringTag(named(m.get("alignment"),ALIGNMENTS)));
        }
        return new StockDisplayPayload(row,kind,integer(m.get("start_interpolation"),0),parts,new CompoundTag(out),content);
    }
    private static String named(Tag t,String[] names){
        if(t instanceof StringTag s)for(String n:names)if(n.equals(s.value()))return n;
        return names[0];
    }
    private static ByteTag flag(Tag t){return new ByteTag((byte)(byteValue(t,(byte)0)!=0?1:0));}
    // Native NumericTag.byteValue: low byte of integers, floor+clamp of floats.
    private static byte byteValue(Tag t,byte fallback){
        if(t instanceof ByteTag n)return n.value();if(t instanceof ShortTag n)return (byte)n.value();
        if(t instanceof IntTag n)return (byte)n.value();if(t instanceof LongTag n)return (byte)n.value();
        int n;if(t instanceof FloatTag f)n=(int)Math.floor((double)f.value());
        else if(t instanceof DoubleTag d)n=(int)Math.floor(d.value());else return fallback;
        return (byte)Math.clamp(n,-128,127);
    }
    private static FloatTag floating(Tag t,float fallback){
        Float value=StockDisplayTransform.numberFloat(t);return StockDisplayTransform.savedFloat(value==null?fallback:value);
    }
    // NumericTag.intValue (getIntOr): float floor, integer low 32 bits.
    private static int integer(Tag t,int fallback){
        if(t instanceof FloatTag n)return (int)Math.floor((double)n.value());if(t instanceof DoubleTag n)return (int)Math.floor(n.value());
        Integer n=numberInt(t);return n==null?fallback:n;
    }
    // Codec.INT (brightness): float truncation instead of getIntOr floor.
    private static Integer numberInt(Tag t){
        if(t instanceof ByteTag n)return (int)n.value();if(t instanceof ShortTag n)return (int)n.value();
        if(t instanceof IntTag n)return n.value();if(t instanceof LongTag n)return (int)n.value();
        if(t instanceof FloatTag n)return (int)n.value();if(t instanceof DoubleTag n)return (int)n.value();return null;
    }
}
