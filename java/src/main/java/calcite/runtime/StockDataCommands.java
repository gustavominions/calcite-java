package calcite.runtime;

import calcite.command.StockPlayerSelectors;
import calcite.world.CommandSnbtPrefix;
import calcite.world.SavedWorldStart;
import calcite.wire.NbtCodec.*;
import calcite.wire.TranslatableText;
import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static calcite.runtime.StockCommandFeedback.*;

/** The command-storage data accessor and NBT modifications, backed by the world saved-data files. */
public final class StockDataCommands {
    private final Path root;
    private SavedWorldStart.StockCommandStorage saved;
    public StockDataCommands(Path world){root=world.toAbsolutePath().normalize();}
    public void bind(SavedWorldStart world)throws IOException{
        if(saved!=null)throw new IOException("command storage owner already bound");
        saved=world.stockCommandStorage(root);
    }
    private SavedWorldStart.StockCommandStorage owner()throws IOException{
        if(saved==null)throw new IOException("command storage owner is not bound");
        return saved;
    }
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
    private CompoundTag read(Id id)throws IOException{
        return owner().read(id.namespace,id.path);
    }
    private void write(Id id,CompoundTag result)throws IOException{
        owner().write(id.namespace,id.path,result);
    }
    // Native Condition.Data counts directly in command storage without
    // publishing or copying the selected tags. Compile the path before
    // opening a namespace, including when the surrounding execute forks.
    record StorageQuery(Id id,StockStoragePath.CountQuery path) {}
    static StorageQuery storageQuery(String id,String path){
        return new StorageQuery(Id.read(id),StockStoragePath.countQuery(path));
    }
    int countMatching(StorageQuery query)throws IOException {
        return query.path.count(read(query.id));
    }
    private static Tag snbt(String value) {
        var parsed=CommandSnbtPrefix.read(value,0);
        if(parsed.isEmpty()||parsed.orElseThrow().translation()!=null||parsed.orElseThrow().end()!=value.length())
            throw new IllegalArgumentException("invalid SNBT");
        return parsed.orElseThrow().value();
    }
    private static List<Tag> find(Tag tag,String path) {return StockStoragePath.find(tag,path);}
    private static TranslatableText.Text shown(Tag tag){return text(CommandSnbtPrefix.print(tag));}
    private static TranslatableText.Text pretty(Tag tag){return new TranslatableText.Text(StockNbtPretty.render(tag));}
    private static Double numberValue(Tag tag){
        return switch(tag){
            case ByteTag n -> (double)n.value();
            case ShortTag n -> (double)n.value();
            case IntTag n -> (double)n.value();
            case LongTag n -> (double)n.value();
            case FloatTag n -> (double)n.value();
            case DoubleTag n -> n.value();
            default -> null;
        };
    }
    private static String fixedScale(double scale){
        return String.format(java.util.Locale.ROOT,"%.2f",scale);
    }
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
                var found=StockStoragePath.findRequired(data,path);
                if(found.size()!=1)return reply(true,true,"commands.data.get.multiple");data=found.getFirst();
            }
            if(in.more()) {
                double scale=Double.parseDouble(in.take());
                Double n=numberValue(data);
                if(n==null)return reply(true,true,"commands.data.get.invalid",text(path));
                return reply(feedback,false,"commands.data.entity.get",text(path),text(target.name()),text(fixedScale(scale)),number((int)Math.floor(n*scale)));
            }
            return reply(feedback,false,"commands.data.entity.query",text(target.name()),pretty(data));
        } catch(StockStoragePath.Failure failed){return failureReply(failed);}
        catch(IllegalArgumentException|StockPlayerSelectors.UnsupportedOption invalid){return Optional.empty();}
    }
    public Optional<List<byte[]>> execute(String command,int permission,boolean feedback)throws IOException {
        if(permission<2||permission>4||!command.startsWith("data "))return Optional.empty();
        if(!StockCommandInput.valid(command,permission))return Optional.empty();
        var in=new StockCommandInput(command);in.take();String verb=in.take();
        if(!in.more()||!in.take().equals("storage"))return Optional.empty();
        try {
            Id id=Id.read(in.take());
            if(verb.equals("get")) {
                var data=read(id);
                Tag result=data;String p=in.more()?in.take():null;
                if(p!=null) {
                    var found=StockStoragePath.findRequired(data,p);
                    if(found.size()!=1)return reply(true,true,"commands.data.get.multiple");
                    result=found.getFirst();
                }
                if(in.more()) {
                    double scale=Double.parseDouble(in.take());
                    Double n=numberValue(result);
                    if(n==null)return reply(true,true,"commands.data.get.invalid",text(p));
                    int value=(int)Math.floor(n*scale);
                    return reply(feedback,false,"commands.data.storage.get",text(p),text(id.toString()),text(fixedScale(scale)),number(value));
                }
                return reply(feedback,false,"commands.data.storage.query",text(id.toString()),pretty(result));
            }
            StockStoragePath.Changed result;
            if(verb.equals("merge")) {
                var data=read(id);
                if(!(snbt(in.take()) instanceof CompoundTag add))return Optional.empty();
                var merged=StockStoragePath.merge(data,add);
                result=new StockStoragePath.Changed(merged,StockStoragePath.logicalEquals(merged,data)?0:1);
            } else if(verb.equals("remove")) {
                result=StockStoragePath.edit(read(id),in.take(),"remove",List.of(),0);
            } else if(verb.equals("modify")) {
                String path=in.take(),action=in.take();int index=action.equals("insert")?Integer.parseInt(in.take()):0;
                String provider=in.take();List<Tag> values;
                if(provider.equals("value"))values=List.of(snbt(in.take()));
                else if(provider.equals("from")||provider.equals("string")) {
                    if(!in.take().equals("storage"))return Optional.empty();
                    var from=read(Id.read(in.take()));
                    values=in.more()?StockStoragePath.findRequired(from,in.take()):List.<Tag>of(from);
                    if(values.isEmpty())return reply(true,true,"commands.data.merge.failed");
                    if(provider.equals("string")){
                        Integer start=in.more()?Integer.parseInt(in.take()):null;
                        Integer end=in.more()?Integer.parseInt(in.take()):null;
                        if(in.more())return Optional.empty();
                        // Native stringifyTagList: convert every selected source
                        // before editing the target, so a late bad source leaves
                        // the existing durable command owner unchanged.
                        var textValues=new ArrayList<Tag>(values.size());
                        for(Tag tag:values){
                            if(tag instanceof CompoundTag||tag instanceof ListTag||tag instanceof ByteArrayTag||
                                    tag instanceof IntArrayTag||tag instanceof LongArrayTag)
                                return reply(true,true,"commands.data.modify.expected_value",shown(tag));
                            String value=tag instanceof StringTag s?s.value():CommandSnbtPrefix.print(tag);
                            if(start!=null){
                                int length=value.length(); // native UTF-16 code units
                                int low=start<0?length+start:start;
                                int high=end==null?length:end<0?length+end:end;
                                if(low<0||high>length||low>high)
                                    return reply(true,true,"commands.data.modify.invalid_substring",number(low),number(high));
                                value=value.substring(low,high);
                            }
                            textValues.add(new StringTag(value));
                        }
                        values=List.copyOf(textValues);
                    }else if(in.more())return Optional.empty();
                } else return Optional.empty();
                // Native manipulateData resolves source values first; a
                // failed source never loads the target's namespace.
                result=StockStoragePath.edit(read(id),path,action,values,index);
            } else return Optional.empty();
            if(result.count()==0)return reply(true,true,"commands.data.merge.failed");
            write(id,(CompoundTag)result.value());
            return reply(feedback,false,"commands.data.storage.modified",text(id.toString()));
        } catch(StockStoragePath.Failure failed) {
            return failureReply(failed);
        } catch(IllegalArgumentException invalid){return Optional.empty();}
    }
    private static Optional<List<byte[]>> failureReply(StockStoragePath.Failure failed)throws IOException{
        if(failed.path!=null)return reply(true,true,failed.key,text(failed.path));
        if(failed.value!=null)return reply(true,true,failed.key,shown(failed.value));
        if(failed.index!=null)return reply(true,true,failed.key,number(failed.index));
        return reply(true,true,failed.key);
    }
}
