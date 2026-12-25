package calcite.command;

import calcite.wire.NbtCodec.*;
import calcite.wire.PlayParticlePackets.*;
import calcite.world.StockItemData;
import calcite.world.VanillaWorldRegistries;
import java.util.List;
import java.util.Map;

/** Convert validated stock particle options to the protocol's typed representation. */
public final class StockParticleArguments {
    private StockParticleArguments(){}
    private static final class Grammar {static final CommandGrammar VALUE=CommandGrammar.load();}
    private static final class CompletionNames {
        static final List<String> VALUE=java.util.Arrays.stream(Type.values()).map(Type::key)
                .filter(Grammar.VALUE.registries.get("minecraft:particle_type")::contains).sorted().toList();
    }
    /** Names the live particle parser and protocol encoder both recognize. */
    static List<String> completionNames(){return CompletionNames.VALUE;}
    public static Particle decode(String input) {
        if(input.length()>4096)throw new IllegalArgumentException("particle too long");
        var reader=new CommandReader(input,0);
        try {
            var parsed=CommandParticleArgument.parse(reader,Grammar.VALUE,k->null);
            if(reader.more())throw new IllegalArgumentException("trailing particle data");
            Type type=Type.byKey(parsed.id()).orElseThrow();
            var f=parsed.options().children();
            Options value=switch(type.layout()) {
                case SIMPLE -> Simple.INSTANCE;
                case BLOCK -> new Block(VanillaWorldRegistries.v26_4_1().blockStates().decode(f.get("block_state")));
                case INTEGER -> new IntegerOption(integer(f,"water_blocks"));
                case GEYSER_IMPULSE -> new GeyserImpulse(integer(f,"water_blocks"),decimal(f,"burst_impulse_base",0));
                case DECIMAL -> new Decimal(switch(type) {
                    case DRAGON_BREATH -> decimal(f,"power",0);
                    case SCULK_CHARGE -> decimal(f,"roll",0);
                    case CURRENT_DOWN -> decimal(f,"radius",0.5f);
                    case BUBBLE_COLUMN_UP -> decimal(f,"pop_chance",0);
                    default -> throw new IllegalArgumentException("particle decimal layout");
                });
                case COLOR -> new Color(color(f.get("color"),4));
                case SPELL -> new Spell(f.containsKey("color")?color(f.get("color"),3):-1,decimal(f,"power",1));
                case DUST -> new Dust(color(f.get("color"),3),decimal(f,"scale",0));
                case DUST_TRANSITION -> new DustTransition(color(f.get("from_color"),3),color(f.get("to_color"),3),
                        decimal(f,"scale",0));
                case VIBRATION -> vibration(f);
                case TRAIL -> {
                    var target=vector(f.get("target"),3);
                    yield new Trail(target[0].doubleValue(),target[1].doubleValue(),target[2].doubleValue(),
                            color(f.get("color"),3),integer(f,"duration"));
                }
                case SHRIEK -> new Shriek(integer(f,"delay"));
                case ITEM_TEMPLATE -> {
                    Tag item=f.get("item");
                    var data=item instanceof StringTag name?new CompoundTag(Map.of("id",name)):(CompoundTag)item;
                    var read=StockItemData.fromSavedPlay(data);
                    if(read.status()!=StockItemData.Read.DecodedStatus.OK||read.partial()||read.stack()==null)
                        throw new IllegalArgumentException("unencodable item particle");
                    yield new ItemTemplate(read.stack());
                }
            };
            return new Particle(type,value);
        } catch(CommandReader.Syntax|CommandParser.UnsupportedArgument invalid) {
            throw new IllegalArgumentException("invalid or unsupported particle",invalid);
        }
    }

    private static BlockVibration vibration(Map<String,Tag> f) {
        var destination=((CompoundTag)f.get("destination")).children();
        String type=((StringTag)destination.get("type")).value();
        if(!type.equals("block")&&!type.equals("minecraft:block"))
            throw new IllegalArgumentException("entity vibration not supported");
        var p=vector(destination.get("pos"),3);
        return new BlockVibration(new calcite.world.BlockPos(p[0].intValue(),p[1].intValue(),p[2].intValue()),
                integer(f,"arrival_in_ticks"));
    }
    private static int integer(Map<String,Tag> f,String key) {return number(f.get(key)).intValue();}
    private static float decimal(Map<String,Tag> f,String key,float fallback) {
        Tag t=f.get(key);
        float v=t==null?fallback:number(t).floatValue();
        if(!Float.isFinite(v))throw new IllegalArgumentException("nonfinite particle option");
        return v;
    }
    private static Number number(Tag tag) {
        return switch(tag) {
            case ByteTag n -> n.value();case ShortTag n -> n.value();case IntTag n -> n.value();
            case LongTag n -> n.value();case FloatTag n -> n.value();case DoubleTag n -> n.value();
            case null,default -> throw new IllegalArgumentException("not a number");
        };
    }
    private static Number[] vector(Tag tag,int size) {
        Number[] out=new Number[size];
        if(tag instanceof IntArrayTag a&&a.value().length==size) {
            var ints=a.value();
            for(int i=0;i<size;i++)out[i]=ints[i];
            return out;
        }
        if(!(tag instanceof ListTag list)||list.elements().size()!=size)
            throw new IllegalArgumentException("invalid vector");
        for(int i=0;i<size;i++) {
            Tag v=list.elements().get(i);
            if(v instanceof CompoundTag c&&c.children().size()==1&&c.children().containsKey(""))v=c.children().get("");
            out[i]=number(v);
            if(!Double.isFinite(out[i].doubleValue()))throw new IllegalArgumentException("nonfinite vector");
        }
        return out;
    }
    private static int color(Tag value,int size) {
        if(!(value instanceof ListTag))return number(value).intValue();
        var c=vector(value,size);
        int a=size==4?channel(c[3]):255;
        return (a<<24)|(channel(c[0])<<16)|(channel(c[1])<<8)|channel(c[2]);
    }
    private static int channel(Number value){return ((int)Math.floor(value.floatValue()*255f))&255;}
}
