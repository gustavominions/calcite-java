package calcite.command;

import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks;
import calcite.wire.StockEnchantmentRegistry;
import calcite.wire.TranslatableText;
import calcite.world.StockItemData;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Parse the live give command using the stock selector and item argument grammar. */
public final class StockGiveArguments {
    private StockGiveArguments() {}
    private static final class Data {
        static final CommandGrammar GRAMMAR=CommandGrammar.load();
        static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
        static final Map<String,Integer> IDS=ids();
        static final Set<String> ENCHANTMENTS=enchantments();
        static Map<String,Integer> ids(){
            var out=new HashMap<String,Integer>();
            for(int i=0;i<ITEMS.itemCount();i++)out.put(ITEMS.item(i).key(),i);
            return Map.copyOf(out);
        }
        static Set<String> enchantments(){
            var registry=StockEnchantmentRegistry.builtin();
            return java.util.stream.IntStream.range(0,registry.size()).mapToObj(registry::name)
                    .collect(java.util.stream.Collectors.toUnmodifiableSet());
        }
        static Set<String> registry(String name){
            return name.equals("minecraft:enchantment")?ENCHANTMENTS:GRAMMAR.registries.get(name);
        }
    }
    private static final class CompletionNames {
        static final List<String> VALUE=Data.IDS.keySet().stream()
                .filter(Data.GRAMMAR.registries.get("minecraft:item")::contains).sorted().toList();
    }
    /** IDs that the live give argument and its stock registry both recognize. */
    static List<String> completionItemNames(){return CompletionNames.VALUE;}

    private static final class CompletionComponents {
        static final List<String> VALUE=java.util.Arrays.stream(ScalarItemStacks.Component.values())
                .filter(type->!type.wireOnly()).map(ScalarItemStacks.Component::key)
                .filter(Data.GRAMMAR.registries.get("minecraft:data_component_type")::contains)
                .filter(CommandItemArgument::completionCodec).sorted().toList();
    }
    /** Saved component IDs known both to the live item representation and the
     * existing argument value readers, not a new registry or execution capability. */
    static List<String> completionComponentNames(){return CompletionComponents.VALUE;}
    static Set<String> savedComponentNames(){return Data.GRAMMAR.registries.get("minecraft:data_component_type");}
    static Set<String> completionSnapshotNames(String registry){
        return registry.equals("minecraft:enchantment")?Data.ENCHANTMENTS:null;
    }
    static void completionComponentValue(CommandReader reader,String component,Tag value,int start){
        CommandItemArgument.validate(reader,component,value,start,Data.GRAMMAR,Data::registry);
    }

    public record Parsed(String selector,ScalarItemStacks.Stack item,int count) {}
    public static final class Failure extends RuntimeException {
        private final Tag text;
        private Failure(Tag text){super("invalid give arguments",null,false,false);this.text=text;}
        public Tag text(){return text;}
    }
    private static Failure error(String key,String detail) {
        return new Failure(new TranslatableText(key,Optional.empty(),List.of(
                new TranslatableText.Text(new StringTag(detail)))).toNbt());
    }
    public static Parsed parse(String command) {
        if(command.length()>4096||!command.startsWith("give "))throw new Failure(new TranslatableText("command.unknown.argument").toNbt());
        var r=new CommandReader(command,5);
        try {
            int selectorStart=r.at;
            CommandSelectors.check(r,Data.GRAMMAR.entities,true,false,true);
            String selector=command.substring(selectorStart,r.at);
            separator(r);
            int start=r.at;
            CommandItemArgument.stack(r,Data.GRAMMAR,Data::registry);
            int end=r.at;
            // Decode the validated component values into the same representation used by live stock.
            var itemReader=new CommandReader(command,start);
            String key=itemReader.identifier();
            Integer id=Data.IDS.get(key);
            if(id==null)throw error("argument.item.id.invalid",key);
            var patch=new HashMap<String,Tag>();
            if(itemReader.peek()=='[') {
                itemReader.at++;
                spaces(itemReader);
                while(itemReader.more()&&itemReader.peek()!=']') {
                    boolean remove=itemReader.peek()=='!';
                    if(remove)itemReader.at++;
                    String component=itemReader.identifier();
                    spaces(itemReader);
                    Tag value=new CompoundTag(Map.of());
                    if(!remove) {
                        if(itemReader.peek()!='=')throw itemReader.error("parsing.expected","=");
                        itemReader.at++;spaces(itemReader);value=itemReader.snbt(false);spaces(itemReader);
                    }
                    patch.put((remove?"!":"")+component,value);
                    if(itemReader.peek()!=',')break;
                    itemReader.at++;spaces(itemReader);
                }
                if(itemReader.peek()!=']')throw itemReader.error("parsing.expected","]");
                itemReader.at++;
            }
            if(itemReader.at!=end)throw new Failure(new TranslatableText("command.unknown.argument").toNbt());
            if(patch.size()>16)throw error("arguments.item.malformed","Component patch exceeds the supported limit");
            ScalarItemStacks.Stack item;
            if(id==0&&patch.isEmpty())item=new ScalarItemStacks.Stack(0,1,List.of());
            else {
                var fields=new HashMap<String,Tag>();
                fields.put("id",new StringTag(key));fields.put("count",new IntTag(1));
                if(!patch.isEmpty())fields.put("components",new CompoundTag(patch));
                var decoded=StockItemData.fromSavedPlay(new CompoundTag(fields));
                if(decoded.status()!=StockItemData.Read.DecodedStatus.OK||decoded.stack()==null)
                    throw error("arguments.item.malformed",decoded.diagnostic()==null?"Unsupported item component":decoded.diagnostic());
                item=decoded.stack();
                var max=Data.ITEMS.effective(item,ScalarItemStacks.Component.MAX_STACK_SIZE);
                var damage=Data.ITEMS.effective(item,ScalarItemStacks.Component.MAX_DAMAGE);
                if(damage!=null&&max instanceof ScalarItemStacks.NumberValue n&&n.value()>1)
                    throw error("arguments.item.malformed","Item cannot be both damageable and stackable");
                try { StockItemData.toSavedPlay(item); }
                catch(IOException invalid){throw error("arguments.item.malformed",invalid.getMessage());}
            }
            int count=1;
            if(r.more()) {
                separator(r);
                count=r.number("int").intValue();
                if(count<1)throw new Failure(new TranslatableText("argument.integer.low",Optional.empty(),List.of(
                        new TranslatableText.Number(new IntTag(count)),new TranslatableText.Number(new IntTag(1)))).toNbt());
                if(r.more())throw new Failure(new TranslatableText("command.unknown.argument").toNbt());
            }
            return new Parsed(selector,item,count);
        } catch(CommandReader.Syntax syntax) {
            var args=syntax.arguments.stream().<TranslatableText.Argument>map(t->
                    t instanceof StringTag||t instanceof CompoundTag||t instanceof ListTag
                            ?new TranslatableText.Text(t):new TranslatableText.Number(t)).toList();
            throw new Failure(new TranslatableText(syntax.key,Optional.empty(),args).toNbt());
        } catch(CommandParser.UnsupportedArgument unsupported) {
            throw error("arguments.item.malformed",unsupported.getMessage());
        }
    }
    private static void spaces(CommandReader r){while(r.more()&&Character.isWhitespace(r.peek()))r.at++;}
    private static void separator(CommandReader r) {
        if(!r.more()||r.peek()!=' ')throw r.error("command.unknown.argument");
        spaces(r);
        if(!r.more())throw r.error("command.unknown.argument");
    }
}
