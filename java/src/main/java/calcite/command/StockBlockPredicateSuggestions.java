package calcite.command;

// MIT Calcite command/dispatcher.calx suggest_block/suggest_tagged (#1808).
import calcite.world.CommandBlockProperties;
import calcite.world.VanillaWorldRegistries;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.ConfigurationPackets;
import calcite.wire.PlayCommandSuggestions;
import java.util.*;
import java.util.function.Supplier;

/** Native BlockPredicateArgument syntax suggestions; never evaluates a block predicate. */
final class StockBlockPredicateSuggestions {
    private static final int ID=0,OPEN=1,NAME_OR_END=2,NAME=3,EQUALS=4,VALUE=5,NEXT=6,NBT=7,NOTHING=8;
    private record Hint(int want,String key) {}
    private final CommandReader reader;
    private final Set<String> given=new HashSet<>();
    private final ArrayList<StockSuggestionOrder.Choice> choices=new ArrayList<>();
    private StockBlockPredicateSuggestions(CommandReader reader){this.reader=reader;}

    static Map<String,List<String>> tags(PinnedVanillaRegistrySnapshot registry){
        if(!registry.verifiedExport())return Map.of();
        var blocks=VanillaWorldRegistries.v26_4_1();
        try{
            for(var group:ConfigurationPackets.readTags(registry.tagPacket()))if(group.registry().equals("minecraft:block")){
                var result=new HashMap<String,List<String>>();
                for(var tag:group.tags())result.put(tag.name(),tag.ids().stream().map(blocks::blockName).toList());
                return Map.copyOf(result);
            }
        }catch(java.io.IOException invalid){throw new IllegalStateException("verified block tag registry",invalid);}
        return Map.of();
    }
    static Optional<PlayCommandSuggestions.Response> suggestions(PlayCommandSuggestions.Request request,int start,
            Supplier<Map<String,List<String>>> tags){
        var state=new StockBlockPredicateSuggestions(new CommandReader(request.command(),start));
        if(state.reader.peek()=='#')state.tagged(start,tags.get());else state.block(start,tags);
        var part=StockSuggestionOrder.create(request.command(),state.choices);
        return Optional.of(StockSuggestionOrder.mergedResponse(request,List.of(part)));
    }
    private String typed(){return reader.text.substring(reader.at);}
    private void text(String s){if(!s.equals(typed()))choices.add(StockSuggestionOrder.Choice.text(reader.at,reader.text.length(),s));}
    private void values(CommandBlockProperties.Choices p){
        for(String s:p.values())if(p.numeric())
            choices.add(StockSuggestionOrder.Choice.integer(reader.at,reader.text.length(),Integer.parseInt(s)));
        else text(s);
    }
    private void resourceNames(Collection<String> names,String prefix){
        String typed=typed().toLowerCase(Locale.ROOT);
        int shared=0;while(shared<typed.length()&&shared<prefix.length()&&typed.charAt(shared)==prefix.charAt(shared))shared++;
        if(!prefix.isEmpty()&&!typed.isEmpty()&&shared==0)return;
        String part=typed.substring(shared);
        for(String name:names)if(StockSuggestionMatches.resource(part,name))text(prefix+name);
    }
    private void block(int start,Supplier<Map<String,List<String>>> tags){
        String id;
        try{id=reader.identifier();}
        catch(CommandReader.Syntax invalid){id="";}
        if(!CommandBlockProperties.defined(id)){
            reader.at=start;
            // Native suggests tags only when empty or '#' prefixes. Never load
            // the tag owner for an unrelated block-name prefix.
            if(typed().isEmpty()||typed().startsWith("#"))resourceNames(tags.get().keySet(),"#");
            resourceNames(CommandBlockProperties.names(),"");return;
        }
        var props=CommandBlockProperties.choices(id);
        var byName=new HashMap<String,CommandBlockProperties.Choices>();
        for(var prop:props)byName.put(prop.name(),prop);
        Hint hint=blockHint(id,byName);
        boolean empty=typed().isEmpty();
        switch(hint.want()){
            case OPEN -> {if(empty){if(!props.isEmpty())text("[");if(CommandBlockProperties.hasBlockEntity(id))text("{");}}
            case NAME_OR_END,NAME -> {
                if(hint.want()==NAME_OR_END&&empty)text("]");
                String lower=typed().toLowerCase(Locale.ROOT);
                for(var p:props)if(!given.contains(p.name())&&p.name().startsWith(lower))text(p.name()+"=");
            }
            case EQUALS -> {if(empty)text("=");}
            case VALUE -> values(byName.get(hint.key()));
            case NEXT -> {if(empty){text("]");if(given.size()<props.size())text(",");}}
            case NBT -> {if(empty&&CommandBlockProperties.hasBlockEntity(id))text("{");}
            default -> {}
        }
    }
    private Hint blockHint(String id,Map<String,CommandBlockProperties.Choices> props){
        int want=OPEN;String key="";
        if(reader.peek()=='['){
            reader.at++;want=NAME_OR_END;space();
            while(reader.more()&&reader.peek()!=']'){
                space();int before=reader.at;
                try{key=reader.quotedOrWord();}catch(CommandReader.Syntax invalid){return new Hint(want,key);}
                if(!props.containsKey(key)||given.contains(key)){reader.at=before;return new Hint(want,key);}
                space();want=EQUALS;
                if(reader.peek()!='=')return new Hint(want,key);
                reader.at++;space();want=VALUE;before=reader.at;
                String raw;
                try{raw=reader.quotedOrWord();}catch(CommandReader.Syntax invalid){return new Hint(want,key);}
                if(!CommandBlockProperties.accepts(id,key,raw)){reader.at=before;return new Hint(want,key);}
                given.add(key);want=NEXT;space();
                if(reader.more()){
                    if(reader.peek()!=','){
                        if(reader.peek()!=']')return new Hint(want,key);
                        break;
                    }
                    reader.at++;want=NAME;
                }
            }
            if(!reader.more())return new Hint(want,key);
            reader.at++;want=NBT;
        }
        if(reader.peek()=='{')want=NOTHING;
        return new Hint(want,key);
    }
    private void tagged(int start,Map<String,List<String>> tags){
        reader.at++;
        String id;
        try{id=reader.identifier();}
        catch(CommandReader.Syntax invalid){return;}
        var members=tags.get(id);
        if(members==null){reader.at=start;resourceNames(tags.keySet(),"#");return;}
        Hint hint=taggedHint();
        var names=new HashSet<String>();boolean entity=false;
        for(String block:members){
            entity|=CommandBlockProperties.hasBlockEntity(block);
            for(var prop:CommandBlockProperties.choices(block)){
                if(hint.want()==VALUE&&prop.name().equals(hint.key()))values(prop);
                if(!given.contains(prop.name()))names.add(prop.name());
            }
        }
        if(hint.want()==VALUE){
            if(!names.isEmpty())text(",");
            text("]");
        }else if(hint.want()==NAME_OR_END||hint.want()==NAME){
            if(hint.want()==NAME_OR_END&&typed().isEmpty())text("]");
            String lower=typed().toLowerCase(Locale.ROOT);
            for(String name:names)if(name.startsWith(lower))text(name+"=");
        }else if(typed().isEmpty()){
            if(hint.want()==OPEN&&!names.isEmpty())text("[");
            if(hint.want()!=NOTHING&&entity)text("{");
        }
    }
    private Hint taggedHint(){
        if(reader.peek()!='[')return new Hint(reader.peek()=='{'?NOTHING:OPEN,"");
        reader.at++;int want=NAME_OR_END;space();
        while(reader.more()&&reader.peek()!=']'){
            space();int keyStart=reader.at;String key;
            try{key=reader.quotedOrWord();}catch(CommandReader.Syntax invalid){return new Hint(want,"");}
            if(given.contains(key)){reader.at=keyStart;return new Hint(want,"");}
            space();
            if(reader.peek()!='='){reader.at=keyStart;return new Hint(want,"");}
            reader.at++;space();int valueStart=reader.at;
            try{reader.quotedOrWord();}catch(CommandReader.Syntax invalid){return new Hint(VALUE,key);}
            given.add(key);space();
            if(!reader.more()){reader.at=valueStart;return new Hint(VALUE,key);}
            if(reader.peek()==']')break;
            if(reader.peek()!=',')return new Hint(VALUE,key);
            reader.at++;want=NAME;
        }
        if(!reader.more())return new Hint(want,"");
        reader.at++;
        return new Hint(reader.peek()=='{'?NOTHING:NBT,"");
    }
    private void space(){while(reader.more()&&Character.isWhitespace(reader.peek()))reader.at++;}
}
