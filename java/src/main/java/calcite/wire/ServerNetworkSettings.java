package calcite.wire;

import calcite.config.OrderedProperties;
import calcite.data.JsonReader;
import calcite.wire.LoginConfigurationSession.Configuration;
import calcite.wire.LoginConfigurationSession.Conduct;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Network presentation settings from the server's properties and conduct directory. */
public final class ServerNetworkSettings {
    private static final System.Logger LOG=System.getLogger(ServerNetworkSettings.class.getName());
    private ServerNetworkSettings() {}

    public static Configuration load(Configuration config,OrderedProperties properties,Path conductDirectory)throws IOException {
        return load(config,properties,conductDirectory,Optional.empty());
    }

    /** One explicit local pack may be offered by the existing Configuration owner;
     * don't replace an operator's configured vanilla URL or silently combine offers. */
    public static void requireLocalPackCompatible(OrderedProperties properties)throws IOException {
        if(!setting(properties,"resource-pack").isEmpty())throw new IOException("local plugin pack conflicts with configured resource-pack");
    }
    public static Configuration load(Configuration config,OrderedProperties properties,Path conductDirectory,
            Optional<ConfigurationPackets.ResourcePackOffer> localPack)throws IOException {
        if(localPack.isPresent())requireLocalPackCompatible(properties);
        var codes=enabled(properties,"enable-code-of-conduct")?conduct(conductDirectory):List.<Conduct>of();
        var links=new ArrayList<ServerLinkPackets.Link>();
        String bug=setting(properties,"bug-report-link");
        if(!bug.isEmpty())try{
            var uri=new URI(bug);
            if(!"http".equalsIgnoreCase(uri.getScheme())&&!"https".equalsIgnoreCase(uri.getScheme()))
                throw new URISyntaxException(bug,"unsupported protocol");
            links.add(new ServerLinkPackets.Link(new ServerLinkPackets.Known(0),bug));
        }catch(URISyntaxException|IllegalArgumentException invalid){warn("Invalid bug-report-link: "+invalid.getMessage());}
        return config.withServerOptions(codes,localPack.isPresent()?localPack:resourcePack(properties),links);
    }

    public static Configuration loadLocalPack(Configuration config,OrderedProperties properties,Path conductDirectory,LocalPluginPack owner)throws IOException{
        requireLocalPackCompatible(properties);
        return load(config,properties,conductDirectory).withLocalPluginPack(owner);
    }
    private static String setting(OrderedProperties p,String key){String v=p.get(key);return v==null?"":v;}
    private static boolean enabled(OrderedProperties p,String key){return "true".equalsIgnoreCase(p.get(key));}
    private static void warn(String text){LOG.log(System.Logger.Level.WARNING,text);}

    private static List<Conduct> conduct(Path folder)throws IOException {
        if(!Files.isDirectory(folder))throw new IOException("Code of Conduct folder does not exist: "+folder);
        Path absolute=folder.toAbsolutePath().normalize();
        var codes=new LinkedHashMap<String,Conduct>();
        try(var paths=Files.list(folder)){
            for(var file:paths.filter(p->p.getFileName().toString().endsWith(".txt")).toList()){
                String name=file.getFileName().toString();
                if(!file.toRealPath().getParent().equals(absolute))
                    throw new IOException("Code of Conduct file links outside its directory: "+name);
                byte[] bytes;
                try(var input=Files.newInputStream(file)){bytes=input.readNBytes(131_069);}
                if(bytes.length>131_068)throw new IOException("Code of Conduct file exceeds wire budget: "+name);
                String text;
                try{text=StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();}
                catch(java.nio.charset.CharacterCodingException invalid){throw new IOException("Invalid Code of Conduct UTF-8: "+name,invalid);}
                String language=name.substring(0,name.length()-4).toLowerCase(Locale.ROOT);
                Conduct code;
                try{code=new Conduct(language,text);}catch(IllegalArgumentException invalid){throw new IOException("Invalid Code of Conduct: "+name,invalid);}
                if(codes.putIfAbsent(language,code)!=null)throw new IOException("Duplicate Code of Conduct language: "+language);
            }
        }
        return List.copyOf(codes.values());
    }

    private static Optional<ConfigurationPackets.ResourcePackOffer> resourcePack(OrderedProperties p){
        String url=setting(p,"resource-pack");
        if(url.isEmpty())return Optional.empty();
        String rawId=setting(p,"resource-pack-id");
        UUID id=UUID.nameUUIDFromBytes(url.getBytes(StandardCharsets.UTF_8));
        if(!rawId.isEmpty())try{
            id=UUID.fromString(rawId);
            if(!id.toString().equalsIgnoreCase(rawId))throw new IllegalArgumentException("noncanonical UUID");
        }catch(IllegalArgumentException invalid){warn("Invalid resource-pack-id: "+rawId);return Optional.empty();}
        String hash=setting(p,"resource-pack-sha1");
        if(hash.isEmpty())hash=setting(p,"resource-pack-hash");
        if(!hash.isEmpty()&&!hash.matches("[a-fA-F0-9]{40}"))warn("Invalid resource-pack-sha1");
        if(hash.length()>40){warn("Resource pack hash exceeds wire limit");hash="";}
        Optional<Tag> prompt=Optional.empty();
        String rawPrompt=setting(p,"resource-pack-prompt");
        if(!rawPrompt.isEmpty())try{
            Object parsed=JsonReader.parseComponent(rawPrompt);
            if(!componentRoot(parsed))throw new IllegalArgumentException("invalid text component");
            prompt=Optional.of(tag(parsed));
        }catch(IllegalArgumentException invalid){warn("Invalid resource-pack-prompt: "+invalid.getMessage());}
        try{return Optional.of(new ConfigurationPackets.ResourcePackOffer(id,url,hash,enabled(p,"require-resource-pack"),prompt));}
        catch(IllegalArgumentException invalid){warn("Invalid resource-pack: "+invalid.getMessage());return Optional.empty();}
    }

    private static boolean componentRoot(Object v){
        if(v instanceof String||v instanceof Boolean||v instanceof JsonReader.NumberToken)return true;
        if(v instanceof List<?> a)return !a.isEmpty()&&a.stream().allMatch(ServerNetworkSettings::componentRoot);
        if(v instanceof Map<?,?> m)return List.of("text","translate","keybind","score","selector","nbt","object").stream().anyMatch(m::containsKey);
        return false;
    }

    private static Tag tag(Object value){
        if(value instanceof String s)return new StringTag(s);
        if(value instanceof Boolean b)return new ByteTag((byte)(b?1:0));
        if(value instanceof JsonReader.NumberToken n){
            String text=n.text();
            try{
                long v=Long.parseLong(text);
                if(v>=Byte.MIN_VALUE&&v<=Byte.MAX_VALUE)return new ByteTag((byte)v);
                if(v>=Short.MIN_VALUE&&v<=Short.MAX_VALUE)return new ShortTag((short)v);
                if(v>=Integer.MIN_VALUE&&v<=Integer.MAX_VALUE)return new IntTag((int)v);
                return new LongTag(v);
            }catch(NumberFormatException decimal){return new DoubleTag(Double.parseDouble(text));}
        }
        if(value instanceof Map<?,?> map){
            var out=new LinkedHashMap<String,Tag>();
            for(var entry:map.entrySet())out.put((String)entry.getKey(),tag(entry.getValue()));
            return new CompoundTag(out);
        }
        if(value instanceof List<?> list){
            var out=new ArrayList<Tag>(list.size());for(var item:list)out.add(tag(item));
            if(out.isEmpty())return new ListTag(0,List.of());
            int type=out.getFirst().type();
            if(out.stream().allMatch(t->t.type()==type))return new ListTag(type,out);
            var wrapped=new ArrayList<Tag>(out.size());
            for(var item:out)wrapped.add(item instanceof CompoundTag c&&!(c.children().size()==1&&c.children().containsKey(""))
                    ?item:new CompoundTag(Map.of("",item)));
            return new ListTag(10,wrapped);
        }
        throw new IllegalArgumentException("null is not a component value");
    }
}
