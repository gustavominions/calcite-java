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

    /** Validate the supported button actions and remove them for the separate dialog schema validator. */
    public static NbtCodec.CompoundTag withoutButtonActions(NbtCodec.CompoundTag dialog){
        var fields=new LinkedHashMap<>(dialog.children());
        for(String key:List.of("action","yes","no","exit_action")){
            if(fields.get(key) instanceof NbtCodec.CompoundTag button)fields.put(key,withoutAction(button));
        }
        if(fields.get("actions") instanceof NbtCodec.ListTag buttons){
            var clean=new java.util.ArrayList<NbtCodec.Tag>();
            for(var item:buttons.elements()){
                if(!(item instanceof NbtCodec.CompoundTag button))throw new IllegalArgumentException("dialog button");
                clean.add(withoutAction(button));
            }
            fields.put("actions",new NbtCodec.ListTag(buttons.elementType(),clean));
        }
        return compound(fields);
    }
    private static NbtCodec.CompoundTag withoutAction(NbtCodec.CompoundTag button){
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
                    if(uri.getHost()==null||!("http".equalsIgnoreCase(uri.getScheme())||"https".equalsIgnoreCase(uri.getScheme())))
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
        if(value.length()>256||value.chars().anyMatch(c->c<32||c==127||c==167))throw new IllegalArgumentException("dialog command");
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
