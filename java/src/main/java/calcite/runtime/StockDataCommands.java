package calcite.runtime;

import calcite.command.StockPlayerSelectors;
import calcite.world.CommandSnbtPrefix;
import calcite.wire.NbtCodec.*;
import calcite.wire.TranslatableText;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static calcite.runtime.StockCommandFeedback.*;

/** The command-storage data accessor and NBT modifications, backed by the world saved-data files. */
public final class StockDataCommands {
    private final Path root;
    public StockDataCommands(Path world){root=world.toAbsolutePath().normalize();}
    private record Id(String namespace,String path) {
        static Id read(String raw) {
            String name=raw.indexOf(':')<0?"minecraft:"+raw:raw;
            String[] p=name.split(":",-1);
            if(p.length!=2||!p[0].matches("[a-z0-9_.-]+")||p[0].equals(".")||p[0].equals("..")
                    ||!p[1].matches("[a-z0-9/_.-]+"))throw new IllegalArgumentException("invalid storage id");
            return new Id(p[0],p[1]);
        }
        public String toString(){return namespace+":"+path;}
    }
    private Path file(Id id,boolean create)throws IOException {
        Path data=root.resolve("data");
        if(!Files.isDirectory(data,LinkOption.NOFOLLOW_LINKS))throw new IOException("missing world data directory");
        Path namespace=data.resolve(id.namespace);
        if(Files.notExists(namespace,LinkOption.NOFOLLOW_LINKS)) {
            if(!create)return null;
            Files.createDirectory(namespace);
        }
        if(!Files.isDirectory(namespace,LinkOption.NOFOLLOW_LINKS))throw new IOException("invalid storage namespace");
        return namespace.resolve("command_storage.dat");
    }
    private CompoundTag read(Id id)throws IOException {
        var path=file(id,false);
        if(path==null)return new CompoundTag(Map.of());
        var root=StockCommandFiles.read(path);
        if(root.children().get("data") instanceof CompoundTag data&&data.children().get("contents") instanceof CompoundTag contents
                &&contents.children().get(id.path) instanceof CompoundTag result)return result;
        return new CompoundTag(Map.of());
    }
    private void write(Id id,CompoundTag result)throws IOException {
        var file=file(id,true);var root=StockCommandFiles.read(file);
        var data=root.children().get("data") instanceof CompoundTag d?d:new CompoundTag(Map.of());
        var contents=data.children().get("contents") instanceof CompoundTag c?c:new CompoundTag(Map.of());
        var fields=new LinkedHashMap<>(contents.children());
        if(result.children().isEmpty())fields.remove(id.path);else fields.put(id.path,result);
        var outer=new LinkedHashMap<>(data.children());outer.put("contents",new CompoundTag(fields));
        StockCommandFiles.write(file,StockCommandFiles.root(new CompoundTag(outer)));
    }
    private static Tag snbt(String value) {
        var parsed=CommandSnbtPrefix.read(value,0);
        if(parsed.isEmpty()||parsed.orElseThrow().translation()!=null||parsed.orElseThrow().end()!=value.length())
            throw new IllegalArgumentException("invalid SNBT");
        return parsed.orElseThrow().value();
    }
    private static CompoundTag merge(CompoundTag base,CompoundTag add) {
        var fields=new LinkedHashMap<>(base.children());
        add.children().forEach((k,v)->fields.put(k,v instanceof CompoundTag b&&fields.get(k) instanceof CompoundTag a?merge(a,b):v));
        return new CompoundTag(fields);
    }
    private record Step(String key,Integer index,boolean all) {}
    private static List<Step> path(String input) {
        var out=new ArrayList<Step>();int i=0;
        while(i<input.length()) {
            char c=input.charAt(i);
            if(c=='.'){i++;continue;}
            if(c=='[') {
                int end=input.indexOf(']',i+1);if(end<0)throw new IllegalArgumentException();
                String n=input.substring(i+1,end);out.add(new Step(null,n.isEmpty()?null:Integer.valueOf(n),n.isEmpty()));i=end+1;
            } else {
                String key;
                if(c=='"'||c=='\'') {
                    char quote=c;var b=new StringBuilder();i++;
                    while(i<input.length()&&input.charAt(i)!=quote){char n=input.charAt(i++);if(n=='\\'&&i<input.length())n=input.charAt(i++);b.append(n);}
                    if(i==input.length())throw new IllegalArgumentException();i++;key=b.toString();
                } else {
                    int start=i;while(i<input.length()&&".[]{}".indexOf(input.charAt(i))<0)i++;
                    if(i==start)throw new IllegalArgumentException();key=input.substring(start,i);
                }
                out.add(new Step(key,null,false));
            }
        }
        return List.copyOf(out);
    }
    private static void find(Tag tag,List<Step> path,int at,List<Tag> found) {
        if(at==path.size()){if(tag!=null)found.add(tag);return;}
        var step=path.get(at);
        if(step.key!=null&&tag instanceof CompoundTag c)find(c.children().get(step.key),path,at+1,found);
        else if(tag instanceof ListTag l&&step.key==null) {
            if(step.all)for(Tag v:l.elements())find(v,path,at+1,found);
            else {int n=step.index<0?l.elements().size()+step.index:step.index;
                if(n>=0&&n<l.elements().size())find(l.elements().get(n),path,at+1,found);}
        }
    }
    private static List<Tag> find(Tag tag,String path) {
        var out=new ArrayList<Tag>();find(tag,path(path),0,out);return out;
    }
    /** A null replacement removes the selected element. */
    private static Tag update(Tag current,List<Step> path,int at,Tag replacement,String action,int index) {
        if(at==path.size()) {
            if(action.equals("merge"))return current instanceof CompoundTag a&&replacement instanceof CompoundTag b?merge(a,b):current;
            if(action.equals("append")||action.equals("prepend")||action.equals("insert")) {
                if(!(current instanceof ListTag l)||replacement==null)return current;
                var values=new ArrayList<>(l.elements());int pos=action.equals("append")?values.size():action.equals("prepend")?0:index;
                if(pos<0)pos=values.size()+pos+1;
                if(pos<0||pos>values.size()||!values.isEmpty()&&l.elementType()!=replacement.type())return current;
                values.add(pos,replacement);return new ListTag(replacement.type(),values);
            }
            return replacement;
        }
        var step=path.get(at);
        if(step.key!=null) {
            if(current==null)current=new CompoundTag(Map.of());
            if(!(current instanceof CompoundTag c))return current;
            var fields=new LinkedHashMap<>(c.children());var value=update(fields.get(step.key),path,at+1,replacement,action,index);
            if(value==null)fields.remove(step.key);else fields.put(step.key,value);
            return new CompoundTag(fields);
        }
        if(!(current instanceof ListTag l))return current;
        var values=new ArrayList<>(l.elements());
        if(step.all) {
            for(int n=values.size()-1;n>=0;n--){var value=update(values.get(n),path,at+1,replacement,action,index);
                if(value==null)values.remove(n);else if(value.type()==l.elementType())values.set(n,value);}
        } else {int n=step.index<0?values.size()+step.index:step.index;
            if(n>=0&&n<values.size()){var value=update(values.get(n),path,at+1,replacement,action,index);
                if(value==null)values.remove(n);else if(value.type()==l.elementType())values.set(n,value);}}
        return new ListTag(values.isEmpty()?0:l.elementType(),values);
    }
    private static TranslatableText.Text shown(Tag tag){return text(CommandSnbtPrefix.print(tag));}
    private static CompoundTag playerData(PreparedCohortService.Player player) {
        var pos=player.motion().position();var facing=player.motion().facing();var id=player.id();
        long most=id.getMostSignificantBits(),least=id.getLeastSignificantBits();
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("Pos",new ListTag(6,List.of(new DoubleTag(pos.x()),new DoubleTag(pos.y()),new DoubleTag(pos.z()))));
        fields.put("Rotation",new ListTag(5,List.of(new FloatTag(facing.yaw()),new FloatTag(facing.pitch()))));
        fields.put("UUID",new IntArrayTag(new int[]{(int)(most>>32),(int)most,(int)(least>>32),(int)least}));
        fields.put("Dimension",new StringTag(player.dimension()));
        if(Float.isFinite(player.health()))fields.put("Health",new FloatTag(player.health()));
        fields.put("foodLevel",new IntTag(player.food()));fields.put("XpLevel",new IntTag(player.level()));
        return new CompoundTag(fields);
    }
    /** Read a function macro's compound from the same storage and entity views as /data. */
    public Optional<CompoundTag> functionArguments(String target, String path,
            PreparedCohortService.Player source, List<PreparedCohortService.Player> players)throws IOException {
        var in=new StockCommandInput(target);
        try {
            String kind=in.take(), name=in.take();
            if(in.more())return Optional.empty();
            Tag data;
            if(kind.equals("storage"))data=read(Id.read(name));
            else if(kind.equals("entity")) {
                var selected=StockPlayerSelectors.select(name,source,players);
                if(selected.size()!=1)return Optional.empty();
                data=playerData(selected.getFirst());
            } else return Optional.empty();
            if(path!=null) {
                var values=find(data,path);
                if(values.size()!=1)return Optional.empty();
                data=values.getFirst();
            }
            return data instanceof CompoundTag compound?Optional.of(compound):Optional.empty();
        } catch(IllegalArgumentException | StockPlayerSelectors.UnsupportedOption invalid) {
            return Optional.empty();
        }
    }
    public Optional<List<byte[]>> execute(String command,int permission,boolean feedback,
            PreparedCohortService.Player source,List<PreparedCohortService.Player> players)throws IOException {
        if(permission<2||permission>4||!command.startsWith("data "))return Optional.empty();
        var in=new StockCommandInput(command);in.take();String verb=in.take();
        if(!in.more()||!in.take().equals("entity"))return execute(command,permission,feedback);
        try {
            var targets=StockPlayerSelectors.select(in.take(),source,players);
            if(targets.isEmpty())return reply(true,true,"argument.entity.notfound.entity");
            if(targets.size()!=1)return reply(true,true,"argument.entity.toomany");
            var target=targets.getFirst();
            if(!verb.equals("get"))return reply(true,true,"commands.data.entity.invalid");
            Tag data=playerData(target);String path=in.more()?in.take():null;
            if(path!=null) {
                var found=find(data,path);
                if(found.isEmpty())return reply(true,true,"arguments.nbtpath.nothing_found",text(path));
                if(found.size()!=1)return reply(true,true,"commands.data.get.multiple");data=found.getFirst();
            }
            if(in.more()) {
                double scale=Double.parseDouble(in.take());
                double n=data instanceof IntTag v?v.value():data instanceof LongTag v?v.value():data instanceof DoubleTag v?v.value():
                        data instanceof FloatTag v?v.value():data instanceof ByteTag v?v.value():data instanceof ShortTag v?v.value():Double.NaN;
                if(Double.isNaN(n))return reply(true,true,"commands.data.get.invalid",text(path));
                return reply(feedback,false,"commands.data.entity.get",text(path),text(target.name()),text(Double.toString(scale)),number((int)Math.floor(n*scale)));
            }
            return reply(feedback,false,"commands.data.entity.query",text(target.name()),shown(data));
        } catch(IllegalArgumentException|StockPlayerSelectors.UnsupportedOption invalid){return Optional.empty();}
    }
    public Optional<List<byte[]>> execute(String command,int permission,boolean feedback)throws IOException {
        if(permission<2||permission>4||!command.startsWith("data "))return Optional.empty();
        if(!StockCommandInput.valid(command,permission))return Optional.empty();
        var in=new StockCommandInput(command);in.take();String verb=in.take();
        if(!in.more()||!in.take().equals("storage"))return Optional.empty();
        try {
            Id id=Id.read(in.take());var data=read(id);
            if(verb.equals("get")) {
                Tag result=data;String p=in.more()?in.take():null;
                if(p!=null) {
                    var found=find(data,p);
                    if(found.isEmpty())return reply(true,true,"arguments.nbtpath.nothing_found",text(p));
                    if(found.size()!=1)return reply(true,true,"commands.data.get.multiple");
                    result=found.getFirst();
                }
                if(in.more()) {
                    double scale=Double.parseDouble(in.take());
                    double n=result instanceof IntTag v?v.value():result instanceof LongTag v?v.value():result instanceof DoubleTag v?v.value():
                            result instanceof FloatTag v?v.value():result instanceof ByteTag v?v.value():result instanceof ShortTag v?v.value():Double.NaN;
                    if(Double.isNaN(n))return reply(true,true,"commands.data.get.invalid",text(p));
                    int value=(int)Math.floor(n*scale);
                    return reply(feedback,false,"commands.data.storage.get",text(p),text(id.toString()),text(Double.toString(scale)),number(value));
                }
                return reply(feedback,false,"commands.data.storage.query",text(id.toString()),shown(result));
            }
            CompoundTag result;
            if(verb.equals("merge")) {
                if(!(snbt(in.take()) instanceof CompoundTag add))return Optional.empty();result=merge(data,add);
            } else if(verb.equals("remove")) {
                result=(CompoundTag)update(data,path(in.take()),0,null,"remove",0);
            } else if(verb.equals("modify")) {
                String path=in.take(),action=in.take();int index=action.equals("insert")?Integer.parseInt(in.take()):0;
                String provider=in.take();Tag replacement;
                if(provider.equals("value"))replacement=snbt(in.take());
                else if(provider.equals("from")&&in.take().equals("storage")) {
                    var from=read(Id.read(in.take()));var found=in.more()?find(from,in.take()):List.<Tag>of(from);
                    if(found.isEmpty())return reply(true,true,"commands.data.merge.failed");replacement=found.getLast();
                } else return Optional.empty();
                result=(CompoundTag)update(data,path(path),0,replacement,action,index);
            } else return Optional.empty();
            if(result.equals(data))return reply(true,true,"commands.data.merge.failed");
            write(id,result);
            return reply(feedback,false,"commands.data.storage.modified",text(id.toString()));
        } catch(IllegalArgumentException invalid){return Optional.empty();}
    }
}
