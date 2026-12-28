package calcite.runtime;

import calcite.command.StockPlayerSelectors;
import calcite.game.BlockPos;
import calcite.world.LiveChunkEditor;
import calcite.world.BlockEntityStates;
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

    /** Existing read-only loaded namespace key view for command completion. */
    public List<String> completionKeys()throws IOException{return saved==null?List.of():owner().completionKeys();}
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
    static java.util.OptionalInt storageNumber(SavedWorldStart.CommandStorageReader reader,StorageQuery query)throws IOException{
        return query.path.singleNumericInt(reader.read(query.id.namespace,query.id.path));
    }
    /** A compiled numeric loan of one immutable, stamped namespace image. It always
     * checks the real owner's version receipt before reusing the scalar. Detached
     * readers without a receipt remain uncached. No data/provider authority. */
    static final class StorageNumberLens {
        private final SavedWorldStart.CommandStorageReader reader;
        private final StorageQuery query;
        private Object version;
        private java.util.OptionalInt cached=java.util.OptionalInt.empty();
        StorageNumberLens(SavedWorldStart.CommandStorageReader reader,StorageQuery query){this.reader=reader;this.query=query;}
        java.util.OptionalInt get()throws IOException{
            Object current=reader.namespaceVersion(query.id.namespace,query.id.path);
            if(current==null){version=null;return storageNumber(reader,query);}
            if(current!=version){
                var read=storageNumber(reader,query);
                cached=read;version=current;
            }
            return cached;
        }
    }

    // A bounded source-native execute store callback for the same storage
    // accessor, not a result inferred from formatted command feedback.
    record StoreQuery(boolean result,Id id,String path,String type,double scale) {}
    static StoreQuery storeQuery(String mode,String id,String path,String type,String scale) {
        if(!mode.equals("result")&&!mode.equals("success"))throw new IllegalArgumentException("invalid result mode");
        if(!List.of("byte","short","int","long","float","double").contains(type))throw new IllegalArgumentException("invalid data type");
        if(!scale.matches("-?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)"))throw new IllegalArgumentException("invalid scale");
        double n=Double.parseDouble(scale);
        if(!Double.isFinite(n))throw new IllegalArgumentException("invalid scale");
        StockStoragePath.countQuery(path); // validate entire target path before owner access
        return new StoreQuery(mode.equals("result"),Id.read(id),path,type,n);
    }
    record DataOutcome(boolean success,int result,List<byte[]> packets) {}
    void store(StoreQuery query,boolean success,int result)throws IOException {
        double v=(query.result?result:success?1:0)*query.scale;
        Tag value=switch(query.type){
            case "byte" -> new ByteTag((byte)(int)v);
            case "short" -> new ShortTag((short)(int)v);
            case "int" -> new IntTag((int)v);
            case "long" -> new LongTag((long)v);
            case "float" -> new FloatTag((float)v);
            case "double" -> new DoubleTag(v);
            default -> throw new IllegalArgumentException("invalid stored type");
        };
        var cut=owner().beginChange(query.id.namespace,query.id.path);
        try{
            // Native change(always=true) submits the staged value even
            // when setTag reports zero. Identical durable images are still
            // elided, while the owned namespace stamp follows the attempt.
            var changed=StockStoragePath.edit(cut.before(),query.path,"set",List.of(value),0);
            owner().finishChange(cut,(CompoundTag)changed.value(),changed.count(),true);
        }catch(StockStoragePath.Failure ignored){
            // Native store ignores path failures; only the staged path edit
            // is discarded here. A real failed durable write must propagate.
        }
    }
    private record GetQuery(Id id,String path,Double scale) {}
    private static Optional<GetQuery> parseGet(String command,int permission)throws IOException{
        if(permission<2||permission>4||!command.startsWith("data get storage ")||!StockCommandInput.valid(command,permission))
            return Optional.empty();
        try{
            var in=new StockCommandInput(command);in.take();in.take();in.take();
            Id id=Id.read(in.take());
            String path=in.more()?in.take():null;Double scale=in.more()?Double.valueOf(in.take()):null;
            if(in.more())return Optional.empty();
            if(path!=null)StockStoragePath.countQuery(path); // same parser/refusals
            return Optional.of(new GetQuery(id,path,scale));
        }catch(IllegalArgumentException invalid){return Optional.empty();}
    }
    static boolean canGet(String command,int permission)throws IOException{return parseGet(command,permission).isPresent();}
    Optional<DataOutcome> getOutcome(String command,int permission,boolean feedback)throws IOException{
        var query=parseGet(command,permission);
        return query.isEmpty()?Optional.empty():Optional.of(get(query.get(),feedback));
    }
    private DataOutcome get(GetQuery q,boolean feedback)throws IOException{
        try{
            Tag data=read(q.id);Tag result=data;
            if(q.path!=null){
                var found=StockStoragePath.singleRequired(data,q.path);
                if(found.count()!=1)return outcome(false,0,true,"commands.data.get.multiple");
                result=found.value();
            }
            if(q.scale!=null){
                Double n=numberValue(result);
                if(n==null)return outcome(false,0,true,"commands.data.get.invalid",text(q.path));
                int value=(int)Math.floor(n*q.scale);
                return outcome(true,value,feedback,"commands.data.storage.get",text(q.path),text(q.id.toString()),text(fixedScale(q.scale)),number(value));
            }
            int value=q.path==null?1:switch(result){
                case StringTag s -> s.value().length();
                case ListTag l -> l.elements().size();
                case CompoundTag c -> c.children().size();
                case ByteArrayTag a -> a.length();
                case IntArrayTag a -> a.length();
                case LongArrayTag a -> a.length();
                default -> (int)Math.floor(numberValue(result)==null?0:numberValue(result));
            };
            return outcome(true,value,feedback,"commands.data.storage.query",text(q.id.toString()),pretty(result));
        }catch(StockStoragePath.Failure failed){
            return new DataOutcome(false,0,failureReply(failed).orElseThrow());
        }
    }
    static DataOutcome residentGet(StockResidentActor actor,Tag display,String path,Double scale,boolean feedback)throws IOException{
        if(actor.data()==null)throw new IllegalArgumentException("resident data not requested");
        try{
            Tag data=actor.data();
            if(path!=null){
                var found=StockStoragePath.singleRequired(data,path);
                if(found.count()!=1)return outcome(false,0,true,"commands.data.get.multiple");
                data=found.value();
            }
            var name=new TranslatableText.Text(display);
            if(scale!=null){
                Double n=numberValue(data);
                if(n==null)return outcome(false,0,true,"commands.data.get.invalid",text(path));
                int value=(int)Math.floor(n*scale);
                return outcome(true,value,feedback,"commands.data.entity.get",text(path),name,text(fixedScale(scale)),number(value));
            }
            int value=path==null?1:switch(data){
                case StringTag s -> s.value().length();
                case ListTag l -> l.elements().size();
                case CompoundTag c -> c.children().size();
                case ByteArrayTag a -> a.length();
                case IntArrayTag a -> a.length();
                case LongArrayTag a -> a.length();
                default -> (int)Math.floor(numberValue(data)==null?0:numberValue(data));
            };
            return outcome(true,value,feedback,"commands.data.entity.query",name,pretty(data));
        }catch(StockStoragePath.Failure failed){return new DataOutcome(false,0,failureReply(failed).orElseThrow());}
    }
    // Native actual loaded block-data accessor, only for the already-owned
    // stock single chest/barrel scalar inventory row. No arbitrary block NBT.
    record BlockGet(String coords,String path,Double scale){}
    private enum BlockStatus {READY,UNLOADED,INVALID,UNOWNED}
    private record BlockCut(BlockStatus status,BlockPos pos,int state,LiveSimulationHooks hooks,CompoundTag row,CompoundTag view){}
    static Optional<BlockGet> parseBlockGet(String command,int permission)throws IOException{
        if(permission<2||permission>4||!command.startsWith("data get block ")||!StockCommandInput.valid(command,permission))return Optional.empty();
        try{
            var in=new StockCommandInput(command);in.take();in.take();in.take();
            String coords=coords(in);String path=in.more()?in.take():null;Double scale=in.more()?Double.valueOf(in.take()):null;
            if(in.more()||scale!=null&&!Double.isFinite(scale))return Optional.empty();
            if(path!=null)StockStoragePath.countQuery(path);
            return Optional.of(new BlockGet(coords,path,scale));
        }catch(IllegalArgumentException invalid){return Optional.empty();}
    }
    private static String coords(StockCommandInput in){return String.join(" ",in.take(),in.take(),in.take());}
    private static BlockCut blockRead(String coords,StockCommandPose pose,PreparedCohortService.TicketedWorld world)throws IOException{
        var in=new StockCommandInput(coords);BlockPos pos=in.position(pose);
        if(in.more())throw new IllegalArgumentException("block data coordinates");
        var hooks=world.liveHooks(pose.dimension());
        if(hooks.isEmpty())return new BlockCut(BlockStatus.UNLOADED,pos,-1,null,null,null);
        var live=hooks.orElseThrow().world();live.flush();
        var state=live.state(pos);
        if(state.isEmpty())return new BlockCut(BlockStatus.UNLOADED,pos,-1,null,null,null);
        int id=state.getAsInt();var row=live.blockEntity(pos);
        if(row.isEmpty())return new BlockCut(BlockEntityStates.hasBlockEntity(id)?BlockStatus.UNOWNED:BlockStatus.INVALID,pos,id,null,null,null);
        var data=row.orElseThrow();
        var items=LiveChunkEditor.cloneContainerItems(id,new calcite.world.BlockPos(pos.x(),pos.y(),pos.z()),data);
        if(items.isEmpty()||!live.uniqueBlockEntity(pos,data))return new BlockCut(BlockStatus.UNOWNED,pos,id,null,null,null);
        // Native block_data_order: saveAdditional, then saveMetadata; empty
        // resolved Items is a canonical empty list, never a pending loot roll.
        var fields=new LinkedHashMap<String,Tag>();fields.put("Items",items.orElseThrow());
        for(String key:List.of("id","x","y","z"))fields.put(key,data.children().get(key));
        return new BlockCut(BlockStatus.READY,pos,id,hooks.orElseThrow(),data,new CompoundTag(fields));
    }
    private static Optional<DataOutcome> blockFailure(BlockCut cut)throws IOException{
        return switch(cut.status){
            case UNLOADED -> Optional.of(outcome(false,0,true,"argument.pos.unloaded"));
            case INVALID -> Optional.of(outcome(false,0,true,"commands.data.block.invalid"));
            case UNOWNED -> Optional.empty();
            case READY -> throw new IllegalArgumentException();
        };
    }
    static Optional<DataOutcome> blockGet(BlockGet q,StockCommandPose pose,PreparedCohortService.TicketedWorld world,boolean feedback)throws IOException{
        var cut=blockRead(q.coords,pose,world);
        if(cut.status!=BlockStatus.READY)return blockFailure(cut);
        var pos=cut.pos;Tag data=cut.view;
        try{
            if(q.path!=null){
                var found=StockStoragePath.singleRequired(data,q.path);
                if(found.count()!=1)return Optional.of(outcome(false,0,true,"commands.data.get.multiple"));
                data=found.value();
            }
            if(q.scale!=null){
                Double n=numberValue(data);
                if(n==null)return Optional.of(outcome(false,0,true,"commands.data.get.invalid",text(q.path)));
                int value=(int)Math.floor(n*q.scale);
                return Optional.of(outcome(true,value,feedback,"commands.data.block.get",text(q.path),number(pos.x()),number(pos.y()),number(pos.z()),text(fixedScale(q.scale)),number(value)));
            }
            int value=q.path==null?1:switch(data){
                case StringTag string -> string.value().length();
                case ListTag list -> list.elements().size();
                case CompoundTag compound -> compound.children().size();
                case ByteArrayTag a -> a.length();
                case IntArrayTag a -> a.length();
                case LongArrayTag a -> a.length();
                default -> (int)Math.floor(numberValue(data)==null?0:numberValue(data));
            };
            return Optional.of(outcome(true,value,feedback,"commands.data.block.query",number(pos.x()),number(pos.y()),number(pos.z()),pretty(data)));
        }catch(StockStoragePath.Failure failed){return Optional.of(new DataOutcome(false,0,failureReply(failed).orElseThrow()));}
    }
    static Optional<DataOutcome> blockCount(String coords,String path,StockCommandPose pose,PreparedCohortService.TicketedWorld world,
                                             boolean expected,boolean feedback)throws IOException{
        var query=StockStoragePath.countQuery(path);
        var cut=blockRead(coords,pose,world);
        if(cut.status!=BlockStatus.READY)return blockFailure(cut);
        int count=query.count(cut.view);boolean success=(count>0)==expected;
        if(expected)return Optional.of(success?outcome(true,count,feedback,"commands.execute.conditional.pass_count",number(count)):
                outcome(false,0,true,"commands.execute.conditional.fail"));
        return Optional.of(success?outcome(true,1,feedback,"commands.execute.conditional.pass"):
                outcome(false,0,true,"commands.execute.conditional.fail_count",number(count)));
    }
    record BlockMutation(String target,String source){}
    static Optional<BlockMutation> parseBlockMutation(String command,int permission)throws IOException{
        if(permission<2||permission>4||!command.startsWith("data modify block ")&&!command.startsWith("data remove block ")||
                !StockCommandInput.valid(command,permission))return Optional.empty();
        try{
            var in=new StockCommandInput(command);in.take();String mode=in.take();in.take();
            String target=coords(in);if(!in.take().equals("Items"))return Optional.empty();
            String from=null;
            if(mode.equals("modify")){
                if(!in.take().equals("set")||!in.take().equals("from")||!in.take().equals("block"))return Optional.empty();
                from=coords(in);if(!in.take().equals("Items"))return Optional.empty();
            }
            if(in.more())return Optional.empty();
            return Optional.of(new BlockMutation(target,from));
        }catch(IllegalArgumentException invalid){return Optional.empty();}
    }
    static Optional<DataOutcome> blockMutation(BlockMutation query,StockCommandPose pose,PreparedCohortService.TicketedWorld world,boolean feedback)throws IOException{
        ListTag items;
        if(query.source!=null){
            // Native resolves source before reading/changing target.
            var source=blockRead(query.source,pose,world);
            if(source.status!=BlockStatus.READY)return blockFailure(source);
            items=(ListTag)source.view.children().get("Items");
        }else items=new ListTag(0,List.of());
        var cut=blockRead(query.target,pose,world);
        if(cut.status!=BlockStatus.READY)return blockFailure(cut);
        var live=cut.hooks.world();
        if(!live.cloneContainerOwned(cut.pos,cut.state,cut.row))return Optional.empty();
        if(query.source!=null&&StockStoragePath.logicalEquals(items,cut.view.children().get("Items")))
            return Optional.of(outcome(false,0,true,"commands.data.merge.failed"));
        // The only writable tag is the canonical scalar Items source or
        // the native empty-list reset. Identity and all other keys stay.
        live.blockEntityField(cut.pos,"Items",items);
        cut.hooks.blocks().stockContainerDataChanged(cut.pos);
        return Optional.of(outcome(true,1,feedback,"commands.data.block.modified",number(cut.pos.x()),number(cut.pos.y()),number(cut.pos.z())));
    }
    /** Exact ordinary stock data command: reads, plus Items set from another
     * already-owned block or reset by remove. No arbitrary input NBT, custom
     * field changes, generic edit authority or new permission. */
    public static Optional<List<byte[]>> executeBlock(String command,int permission,boolean feedback,
            PreparedCohortService.Player source,PreparedCohortService.TicketedWorld world)throws IOException{
        if(permission<2||permission>4||source==null||world==null||!command.startsWith("data "))return Optional.empty();
        var pose=StockCommandPose.player(source);
        try{
            var get=parseBlockGet(command,permission);
            if(get.isPresent())return blockGet(get.orElseThrow(),pose,world,feedback).map(DataOutcome::packets);
            var mutation=parseBlockMutation(command,permission);
            if(mutation.isEmpty())return Optional.empty();
            return blockMutation(mutation.orElseThrow(),pose,world,feedback).map(DataOutcome::packets);
        }catch(IllegalArgumentException invalid){return Optional.empty();}
    }

    private static DataOutcome outcome(boolean success,int value,boolean feedback,String key,TranslatableText.Argument... args)throws IOException{
        return new DataOutcome(success,value,reply(feedback,!success,key,args).orElseThrow());
    }
    private static Tag snbt(String value) {
        var parsed=CommandSnbtPrefix.read(value,0);
        if(parsed.isEmpty()||parsed.orElseThrow().translation()!=null||parsed.orElseThrow().end()!=value.length())
            throw new IllegalArgumentException("invalid SNBT");
        return parsed.orElseThrow().value();
    }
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
        return functionArguments(target,path,source,players,null);
    }
    public Optional<CompoundTag> functionArguments(String target,String path,
            PreparedCohortService.Player source,List<PreparedCohortService.Player> players,
            PreparedCohortService.TicketedWorld world)throws IOException {
        var in=new StockCommandInput(target);
        try {
            String kind=in.take(), name=in.take();
            if(in.more())return Optional.empty();
            Tag data;
            if(kind.equals("storage"))data=read(Id.read(name));
            else if(kind.equals("entity")) {
                var lens=StockStorageLensItemQuery.parse(name);
                if(lens.isPresent()){
                    StockPlayerSelectors.validate(name);
                    // Exact native #1788 macro source. The Item Compound is the
                    // already-owned stack, not synthetic full entity data.
                    return "Item".equals(path)?lens.orElseThrow().first(world):Optional.empty();
                }
                var selected=StockPlayerSelectors.select(name,source,players);
                if(selected.size()!=1)return Optional.empty();
                data=playerData(selected.getFirst());
            } else return Optional.empty();
            if(path!=null) {
                var values=StockStoragePath.single(data,path);
                if(values.count()!=1)return Optional.empty();
                data=values.value();
            }
            return data instanceof CompoundTag compound?Optional.of(compound):Optional.empty();
        } catch(IllegalArgumentException | StockPlayerSelectors.UnsupportedOption | StockBlockLoot.UnsupportedLoot invalid) {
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
                var found=StockStoragePath.singleRequired(data,path);
                if(found.count()!=1)return reply(true,true,"commands.data.get.multiple");data=found.value();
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
                String p=in.more()?in.take():null;Double scale=in.more()?Double.valueOf(in.take()):null;
                if(in.more())return Optional.empty();
                return Optional.of(get(new GetQuery(id,p,scale),feedback).packets());
            }
            StockStoragePath.Changed result;
            SavedWorldStart.StockCommandStorage.Change cut=null;
            if(verb.equals("merge")) {
                var data=read(id);
                if(!(snbt(in.take()) instanceof CompoundTag add))return Optional.empty();
                var merged=StockStoragePath.merge(data,add);
                result=new StockStoragePath.Changed(merged,StockStoragePath.logicalEquals(merged,data)?0:1);
            } else if(verb.equals("remove")) {
                cut=owner().beginChange(id.namespace,id.path);
                result=StockStoragePath.edit(cut.before(),in.take(),"remove",List.of(),0);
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
                cut=owner().beginChange(id.namespace,id.path);
                result=StockStoragePath.edit(cut.before(),path,action,values,index);
            } else return Optional.empty();
            if(cut!=null)owner().finishChange(cut,(CompoundTag)result.value(),result.count(),false);
            if(result.count()==0)return reply(true,true,"commands.data.merge.failed");
            if(cut==null)write(id,(CompoundTag)result.value());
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
