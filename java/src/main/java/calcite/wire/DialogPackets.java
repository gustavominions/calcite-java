package calcite.wire;

import calcite.wire.MinecraftProtocol.State;

import java.io.IOException;
import java.util.Objects;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Collections;
import java.nio.charset.StandardCharsets;

import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;

/** Show and clear dialog packet bodies shared by Configuration and Play. */
public final class DialogPackets {
    private DialogPackets() {}

    public sealed interface Packet permits Show, Clear {}
    public record Show(Holder dialog) implements Packet {
        public Show { Objects.requireNonNull(dialog); }
    }
    public enum Clear implements Packet { INSTANCE }

    public sealed interface Holder permits Registered, Inline {}
    /** A reference uses the synchronized registry index plus one on the wire. */
    public record Registered(int wireId) implements Holder {
        public Registered {
            if (wireId == 0) throw new IllegalArgumentException("zero is reserved for an inline dialog");
        }

        public static Registered atIndex(int registryIndex) {
            if (registryIndex < 0 || registryIndex == Integer.MAX_VALUE)
                throw new IllegalArgumentException("dialog registry index outside wire range");
            return new Registered(registryIndex + 1);
        }
    }
    /** The dialog's already prepared direct-codec NBT, not a data pack definition to resolve. */
    public record Inline(NbtCodec.Tag dialog) implements Holder {
        public Inline { Objects.requireNonNull(dialog); }
    }

    /** The bounded dialog specification accepted by the Calcite virtual dialog API. */
    public record Virtual(String kind,String title,String message,List<String> buttons,Map<String,String> fields) {
        public Virtual {
            if(!List.of("notice","confirmation","multi_action").contains(kind))throw new IllegalArgumentException("dialog kind");
            label(title);
            if(!message.isEmpty())label(message);
            buttons=List.copyOf(buttons);
            if(buttons.isEmpty()||buttons.size()>8||kind.equals("notice")&&buttons.size()!=1
                    ||kind.equals("confirmation")&&buttons.size()!=2||fields.size()>8)
                throw new IllegalArgumentException("dialog size");
            buttons.forEach(Virtual::label);
            var copy=new LinkedHashMap<String,String>();
            fields.forEach((key,value)->{
                if(key.isEmpty()||key.length()>32||!key.matches("[a-z0-9_]+"))throw new IllegalArgumentException("dialog field key");
                label(value);copy.put(key,value);
            });
            fields=Collections.unmodifiableMap(copy);
        }
        private static void label(String text){
            if(text==null||text.isEmpty()||text.getBytes(StandardCharsets.UTF_8).length>1024)
                throw new IllegalArgumentException("dialog label");
        }
        public static Virtual read(NbtCodec.CompoundTag spec){
            String kind="multi_action",title="",message="";
            var buttons=new java.util.ArrayList<String>();
            var fields=new LinkedHashMap<String,String>();
            for(var entry:spec.children().entrySet())switch(entry.getKey()){
                case "kind" -> kind=string(entry.getValue());
                case "title" -> title=string(entry.getValue());
                case "message" -> {message=string(entry.getValue());label(message);}
                case "buttons" -> {
                    if(!(entry.getValue() instanceof NbtCodec.ListTag list)||list.elements().size()>8)
                        throw new IllegalArgumentException("dialog buttons");
                    for(var value:list.elements())buttons.add(string(value));
                }
                case "fields" -> {
                    if(!(entry.getValue() instanceof NbtCodec.CompoundTag map)||map.children().size()>8)
                        throw new IllegalArgumentException("dialog fields");
                    map.children().forEach((key,value)->fields.put(key,string(value)));
                }
                default -> throw new IllegalArgumentException("unknown dialog field");
            }
            return new Virtual(kind,title,message,buttons,fields);
        }
        private static String string(NbtCodec.Tag tag){
            if(tag instanceof NbtCodec.StringTag s)return s.value();
            throw new IllegalArgumentException("expected dialog string");
        }
        private String action(long object,long sequence,int index){
            return "calcite:dialog/"+Long.toUnsignedString(object)+"/"+Long.toUnsignedString(sequence)+"/"+index;
        }
        public Show show(long object,long sequence){
            var buttonsWire=new java.util.ArrayList<NbtCodec.Tag>();
            for(int i=0;i<buttons.size();i++)buttonsWire.add(compound(Map.of(
                    "label",str(buttons.get(i)),"action",compound(Map.of(
                            "type",str(fields.isEmpty()?"minecraft:custom":"minecraft:dynamic/custom"),
                            "id",str(action(object,sequence,i)))))));
            var values=new LinkedHashMap<String,NbtCodec.Tag>();
            values.put("title",str(title));values.put("pause",new NbtCodec.ByteTag((byte)0));
            if(!message.isEmpty())values.put("body",compound(Map.of("type",str("minecraft:plain_message"),"contents",str(message))));
            if(!fields.isEmpty()){
                var inputs=new java.util.ArrayList<NbtCodec.Tag>();
                fields.forEach((key,label)->inputs.add(compound(Map.of("type",str("minecraft:text"),"key",str(key),"label",str(label)))));
                values.put("inputs",new NbtCodec.ListTag(10,inputs));
            }
            switch(kind){
                case "notice" -> values.put("action",buttonsWire.getFirst());
                case "confirmation" -> {values.put("yes",buttonsWire.get(0));values.put("no",buttonsWire.get(1));}
                default -> values.put("actions",new NbtCodec.ListTag(10,buttonsWire));
            }
            values.put("type",str("minecraft:"+kind));
            return new Show(new Inline(compound(values)));
        }
        /** Empty for foreign, stale or malformed replies. The caller retains the active dialog on failure. */
        public java.util.Optional<Answer> answer(long object,long sequence,ConfigurationPackets.CustomClickAction click){
            int button=-1;
            for(int i=0;i<buttons.size();i++)if(action(object,sequence,i).equals(click.id())){button=i;break;}
            if(button<0)return java.util.Optional.empty();
            var values=new LinkedHashMap<String,NbtCodec.Tag>();
            if(fields.isEmpty()){
                if(click.payload().isPresent())return java.util.Optional.empty();
            }else{
                if(click.payload().isEmpty()||!(click.payload().get() instanceof NbtCodec.CompoundTag given)
                        ||given.children().size()!=fields.size())return java.util.Optional.empty();
                for(String key:fields.keySet()){
                    if(!(given.children().get(key) instanceof NbtCodec.StringTag value)||value.value().length()>32)
                        return java.util.Optional.empty();
                    values.put(key,value);
                }
            }
            return java.util.Optional.of(new Answer(button,compound(values)));
        }
    }
    public record Answer(int button,NbtCodec.CompoundTag fields) {
        /** Input for CALL_KIND_DIALOG. Player is the host's player handle. */
        public NbtCodec.CompoundTag input(long player){
            return compound(Map.of("player",new NbtCodec.LongTag(player),"button",new NbtCodec.IntTag(button),"fields",fields));
        }
    }
    private static NbtCodec.StringTag str(String s){return new NbtCodec.StringTag(s);}
    private static NbtCodec.CompoundTag compound(Map<String,NbtCodec.Tag> fields){return new NbtCodec.CompoundTag(fields);}

    /** A schema-validation view. The original dialog is retained for the wire. */
    public record Nested(NbtCodec.Tag value,boolean allowTag) {}
    public record InlineValidation(NbtCodec.CompoundTag dialog,List<NbtCodec.Tag> labels,List<Nested> nested) {
        public InlineValidation { labels=List.copyOf(labels);nested=List.copyOf(nested); }
    }
    /** Validate actions and controls, which the separate dialog schema validator does not inspect. */
    public static InlineValidation prepareInline(NbtCodec.CompoundTag dialog){
        var fields=new LinkedHashMap<>(dialog.children());
        var labels=new java.util.ArrayList<NbtCodec.Tag>();
        var nested=new java.util.ArrayList<Nested>();
        var inputs=fields.remove("inputs");
        if(inputs!=null){
            if(!(inputs instanceof NbtCodec.ListTag list))throw new IllegalArgumentException("dialog inputs");
            for(var input:list.elements())control(listElement(input),labels);
        }
        for(String key:List.of("action","yes","no","exit_action")){
            if(fields.get(key) instanceof NbtCodec.CompoundTag button)fields.put(key,withoutAction(button,nested));
        }
        if(fields.get("actions") instanceof NbtCodec.ListTag buttons){
            var clean=new java.util.ArrayList<NbtCodec.Tag>();
            for(var wrapped:buttons.elements()){
                var item=listElement(wrapped);
                if(!(item instanceof NbtCodec.CompoundTag button))throw new IllegalArgumentException("dialog button");
                clean.add(withoutAction(button,nested));
            }
            fields.put("actions",new NbtCodec.ListTag(buttons.elementType(),clean));
        }
        if(fields.get("type") instanceof NbtCodec.StringTag type
                &&(type.value().equals("minecraft:dialog_list")||type.value().equals("dialog_list"))){
            var dialogs=fields.remove("dialogs");
            if(dialogs instanceof NbtCodec.ListTag list)for(var item:list.elements())nested.add(new Nested(listElement(item),false));
            else if(dialogs instanceof NbtCodec.StringTag)nested.add(new Nested(dialogs,true));
            else throw new IllegalArgumentException("dialog list");
            // The schema validator does not handle dialog_list. Its common and exit fields
            // have the same shapes as multi_action, whose required actions can be supplied here.
            fields.put("type",str("minecraft:multi_action"));
            numberField(dialog,"button_width",false,1024);
            fields.put("actions",new NbtCodec.ListTag(10,List.of(compound(Map.of("label",str(""))))));
        }
        return new InlineValidation(compound(fields),labels,nested);
    }
    private static void control(NbtCodec.Tag input,List<NbtCodec.Tag> labels){
        if(!(input instanceof NbtCodec.CompoundTag map))throw new IllegalArgumentException("dialog input");
        String key=stringField(map,"key");
        for(int i=0;i<key.length();i++)if(key.charAt(i)!='_'&&!Character.isLetterOrDigit(key.charAt(i)))
            throw new IllegalArgumentException("dialog input key");
        String type=stringField(map,"type");
        if(type.startsWith("minecraft:"))type=type.substring(10);
        labelField(map,"label",true,labels);
        switch(type){
            case "boolean" -> {
                numberField(map,"initial",false);
                optionalString(map,"on_true");optionalString(map,"on_false");
            }
            case "number_range" -> {
                numberField(map,"width",false,1024);
                double start=numberField(map,"start",true),end=numberField(map,"end",true);
                double initial=numberField(map,"initial",false),step=numberField(map,"step",false);
                if(map.children().containsKey("initial")&&(initial<Math.min(start,end)||initial>Math.max(start,end))
                        ||map.children().containsKey("step")&&!(step>0))throw new IllegalArgumentException("dialog range");
                optionalString(map,"label_format");
            }
            case "single_option" -> {
                numberField(map,"width",false,1024);numberField(map,"label_visible",false);
                if(!(map.children().get("options") instanceof NbtCodec.ListTag options)||options.elements().isEmpty())
                    throw new IllegalArgumentException("dialog options");
                int picked=0;
                for(var wrapped:options.elements()){
                    var option=listElement(wrapped);
                    if(option instanceof NbtCodec.StringTag)continue;
                    if(!(option instanceof NbtCodec.CompoundTag entry))throw new IllegalArgumentException("dialog option");
                    stringField(entry,"id");labelField(entry,"display",false,labels);
                    if(numberField(entry,"initial",false)!=0)picked++;
                }
                if(picked>1)throw new IllegalArgumentException("multiple initial options");
            }
            case "text" -> {
                numberField(map,"width",false,1024);numberField(map,"label_visible",false);
                optionalString(map,"initial");
                double max=numberField(map,"max_length",false);
                if(!map.children().containsKey("max_length"))max=32;
                if(max<1||map.children().get("initial") instanceof NbtCodec.StringTag initial&&initial.value().length()>max)
                    throw new IllegalArgumentException("dialog text length");
                if(map.children().get("multiline") instanceof NbtCodec.CompoundTag multi){
                    if(multi.children().containsKey("max_lines")&&numberField(multi,"max_lines",true)<1)
                        throw new IllegalArgumentException("dialog lines");
                    numberField(multi,"height",false,512);
                }else if(map.children().containsKey("multiline"))throw new IllegalArgumentException("dialog multiline");
            }
            default -> throw new IllegalArgumentException("dialog input type");
        }
    }
    /** NBT represents heterogeneous lists with anonymous compound wrappers. */
    private static NbtCodec.Tag listElement(NbtCodec.Tag tag){
        if(tag instanceof NbtCodec.CompoundTag map&&map.children().size()==1&&map.children().containsKey(""))
            return map.children().get("");
        return tag;
    }
    private static void labelField(NbtCodec.CompoundTag map,String key,boolean required,List<NbtCodec.Tag> labels){
        var value=map.children().get(key);
        if(value!=null)labels.add(value);
        else if(required)throw new IllegalArgumentException("missing dialog label");
    }
    private static void optionalString(NbtCodec.CompoundTag map,String key){
        if(map.children().containsKey(key))stringField(map,key);
    }
    private static double numberField(NbtCodec.CompoundTag map,String key,boolean required){
        var value=map.children().get(key);
        if(value==null&&!required)return 0;
        if(value==null)throw new IllegalArgumentException("missing dialog numeric field "+key);
        return switch(value){
            case NbtCodec.ByteTag n -> n.value(); case NbtCodec.ShortTag n -> n.value();
            case NbtCodec.IntTag n -> n.value(); case NbtCodec.LongTag n -> n.value();
            case NbtCodec.FloatTag n -> n.value(); case NbtCodec.DoubleTag n -> n.value();
            default -> throw new IllegalArgumentException("dialog numeric field "+key);
        };
    }
    private static double numberField(NbtCodec.CompoundTag map,String key,boolean required,int max){
        double value=numberField(map,key,required);
        if((required||map.children().containsKey(key))&&(value<1||value>max||value!=(int)value))
            throw new IllegalArgumentException("dialog numeric range "+key);
        return value;
    }
    private static NbtCodec.CompoundTag withoutAction(NbtCodec.CompoundTag button,List<Nested> nested){
        var fields=new LinkedHashMap<>(button.children());
        var action=fields.remove("action");
        if(action==null)return button;
        if(!(action instanceof NbtCodec.CompoundTag a)||!(a.children().get("type") instanceof NbtCodec.StringTag type))
            throw new IllegalArgumentException("dialog action");
        String name=type.value();
        if(name.startsWith("minecraft:"))name=name.substring(10);
        switch(name){
            case "run_command","suggest_command" -> chatString(a,"command");
            case "copy_to_clipboard" -> stringField(a,"value");
            case "open_url" -> {
                String value=stringField(a,"url");
                try{
                    var uri=java.net.URI.create(value);
                    if(!("http".equalsIgnoreCase(uri.getScheme())||"https".equalsIgnoreCase(uri.getScheme())))
                        throw new IllegalArgumentException("dialog URL");
                }catch(IllegalArgumentException invalid){throw new IllegalArgumentException("dialog URL",invalid);}
            }
            case "change_page" -> {
                var page=a.children().get("page");
                if(!(page instanceof NbtCodec.IntTag p)||p.value()<1)throw new IllegalArgumentException("dialog page");
            }
            case "custom","dynamic/custom" -> {
                try{ConfigurationPackets.id(stringField(a,"id"));}
                catch(ProtocolException invalid){throw new IllegalArgumentException("dialog action ID",invalid);}
                if(name.equals("dynamic/custom")&&a.children().containsKey("additions")
                        &&!(a.children().get("additions") instanceof NbtCodec.CompoundTag))
                    throw new IllegalArgumentException("dialog additions");
            }
            case "show_dialog" -> {
                var child=a.children().get("dialog");
                if(!(child instanceof NbtCodec.StringTag)&&!(child instanceof NbtCodec.CompoundTag))
                    throw new IllegalArgumentException("nested dialog");
                nested.add(new Nested(child,false));
            }
            case "dynamic/run_command" -> {
                String template=stringField(a,"template");
                int at=0,variables=0;
                while((at=template.indexOf("$(",at))>=0){
                    int end=template.indexOf(')',at+2);
                    if(end<0||end==at+2)throw new IllegalArgumentException("dialog template");
                    for(int i=at+2;i<end;i++){
                        char c=template.charAt(i);
                        if(c!='_'&&!Character.isLetterOrDigit(c))throw new IllegalArgumentException("dialog template");
                    }
                    variables++;at=end+1;
                }
                if(variables==0)throw new IllegalArgumentException("dialog template");
            }
            default -> throw new IllegalArgumentException("unsupported dialog action");
        }
        return compound(fields);
    }
    private static String stringField(NbtCodec.CompoundTag tag,String key){
        if(tag.children().get(key) instanceof NbtCodec.StringTag value)return value.value();
        throw new IllegalArgumentException("dialog action field "+key);
    }
    private static void chatString(NbtCodec.CompoundTag tag,String key){
        String value=stringField(tag,key);
        if(value.chars().anyMatch(c->c<32||c==127||c==167))throw new IllegalArgumentException("dialog command");
    }

    public static byte[] write(State state, Packet packet) throws IOException {
        return switch (packet) {
            case Clear clear -> new PacketWriter().varInt(id(state, "clear_dialog")).toByteArray();
            case Show show -> {
                var out = new PacketWriter().varInt(id(state, "show_dialog"));
                switch (show.dialog()) {
                    case Registered registered -> out.varInt(registered.wireId());
                    case Inline inline -> out.varInt(0).raw(NbtCodec.writeNetwork(inline.dialog()));
                }
                if (out.size() > TcpFrameCodec.MAX_INFLATED_BYTES)
                    throw new ProtocolException("dialog exceeds packet budget");
                yield out.toByteArray();
            }
        };
    }

    public static Packet read(State state, byte[] body) throws IOException {
        if (body.length > TcpFrameCodec.MAX_INFLATED_BYTES)
            throw new ProtocolException("dialog exceeds packet budget");
        var in = new PacketReader(body);
        int packet = in.varInt();
        Packet result;
        if (packet == id(state, "show_dialog")) {
            int holder = in.varInt();
            result = new Show(holder == 0 ? new Inline(NbtCodec.readNetwork(in, NbtCodec.DEFAULT_LIMITS))
                    : new Registered(holder));
        } else if (packet == id(state, "clear_dialog")) {
            result = Clear.INSTANCE;
        } else {
            throw new ProtocolException("expected a dialog packet");
        }
        in.finish();
        return result;
    }

    private static int id(State state, String name) {
        int id = PacketRegistry.id(state, CLIENTBOUND, name);
        if (id < 0) throw new IllegalArgumentException("dialogs not available in " + state);
        return id;
    }
}
