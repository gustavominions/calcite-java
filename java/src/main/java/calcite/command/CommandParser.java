package calcite.command;

// Port of pinned MIT Calcite command/dispatcher.calx, not a command executor.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.Tag;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Function;

/** Detached parse contexts and data-only rendering, with explicit refusal of unported arguments. */
public final class CommandParser {
    private static final int MAX_INPUT=32500, STEPS=10000;
    private static final Set<String> COLORS=Set.of("black","dark_blue","dark_green","dark_aqua","dark_red",
            "dark_purple","gold","gray","dark_gray","blue","green","aqua","red","light_purple","yellow","white");
    public record Result(Map<String,Object> output,List<byte[]> blobs) {}
    public static final class UnsupportedArgument extends RuntimeException {
        private static final long serialVersionUID=1L;
        UnsupportedArgument(String name) { super("unported command argument: "+name,null,false,false); }
    }
    private record Span(int node,String name,int from,int to) {
        List<Object> encode() { return List.of(name,from,to); }
    }
    private record SpanLink(Span span,boolean argument,SpanLink previous) {}
    private record Context(SpanLink tail,int size,int argumentCount,boolean command) {
        Context extend(Span span,boolean argument,boolean executable) {
            return new Context(new SpanLink(span,argument,tail),size+1,argumentCount+(argument?1:0),executable);
        }
        List<Span> nodes() {
            var nodes=new ArrayList<Span>(size);
            for(var link=tail;link!=null;link=link.previous) nodes.add(link.span);
            java.util.Collections.reverse(nodes);
            return nodes;
        }
        Map<String,Object> encode() {
            var nodes=new ArrayList<List<Object>>(size);
            var arguments=new ArrayList<List<Object>>(argumentCount);
            for(var link=tail;link!=null;link=link.previous) {
                var encoded=link.span.encode();
                nodes.add(encoded);
                if(link.argument) arguments.add(encoded);
            }
            java.util.Collections.reverse(nodes);
            java.util.Collections.reverse(arguments);
            return Map.of("nodes",List.copyOf(nodes),"arguments",List.copyOf(arguments),"command",command);
        }
    }
    private record ContextChain(Context first,ContextChain rest,Context last,int size) {
        static ContextChain single(Context context) { return new ContextChain(context,null,context,1); }
        ContextChain prepend(Context context) { return new ContextChain(context,this,last,size+1); }
        List<Context> list() {
            var all=new ArrayList<Context>(size);
            for(var chain=this;chain!=null;chain=chain.rest) all.add(chain.first);
            return all;
        }
    }
    private record Parse(ContextChain contexts,int cursor,List<CommandReader.Syntax> errors) {
        int rank(int length) { return (cursor<length ? 2 : 0)+(errors.isEmpty() ? 0 : 1); }
    }

    private static final Context ROOT=new Context(null,0,0,false);
    private static final class GrammarHolder { static final CommandGrammar GRAMMAR=CommandGrammar.load(); }
    private final CommandGrammar grammar=GrammarHolder.GRAMMAR;
    private final String text;
    private final int level;
    private final Function<String,Set<String>> snapshotNames;
    private final boolean literalMessages;
    private Set<String> selectedPredicateCompletionNames; // only explicit completion parse
    private int budget;

    private CommandParser(String text,int level,Function<String,Set<String>> snapshotNames) {
        this(text,level,snapshotNames,false);
    }
    private CommandParser(String text,int level,Function<String,Set<String>> snapshotNames,boolean literalMessages) {
        this.text=text;
        budget=Math.max(STEPS,text.length()*16);
        this.level=level;
        this.snapshotNames=snapshotNames;
        this.literalMessages=literalMessages;
    }

    /** The name and exact source text of a message argument in the parsed command. */
    public record SignableSpan(String name,String text) {}

    /**
     * Project signable message arguments from the same permission-aware grammar used for parsing.
     * A signed packet may have been created before a permission change. In that case the
     * unrestricted literal parse recovers source spans only, and grants no execution permission.
     */
    public static List<SignableSpan> signableSpans(String text,int level,
            Function<String,Set<String>> snapshotNames,boolean signedPacket) {
        var parser=checked(text,level,snapshotNames);
        var spans=parser.signable();
        if(signedPacket && spans.isEmpty()) {
            spans=new CommandParser(text,4,snapshotNames,true).signable();
        }
        return spans;
    }
    private List<SignableSpan> signable() {
        var parsed=nodes(0,0,ROOT);
        var result=new ArrayList<SignableSpan>();
        for(var context:parsed.contexts.list()) {
            for(var span:context.nodes()) if(grammar.nodes.get(span.node()).parser().equals("message"))
                result.add(new SignableSpan(span.name(),text.substring(span.from(),span.to())));
            // A redirect to the root starts a new command, such as execute ... run.
            if(context.tail!=null) {
                int redirect=grammar.nodes.get(context.tail.span.node()).redirect();
                if(redirect==0) break;
            }
        }
        return List.copyOf(result);
    }

    public static Result parse(String text,int level) throws IOException {
        return parse(text,level,name -> null);
    }

    public static Result parse(String text,int level,Function<String,Set<String>> snapshotNames) throws IOException {
        return checked(text,level,snapshotNames).result();
    }

    /** Native help uses the first context's final node, even if parsing did not finish. */
    static OptionalInt firstContextLastNode(String text,int level) {
        var parsed=checked(text,level,name->null).nodes(0,0,ROOT);
        var first=parsed.contexts.first.tail;
        return first==null?OptionalInt.empty():OptionalInt.of(first.span.node());
    }

    /** The native suggestion context at the end of an input and already-read path.
     *  Separate from execution: a complete argument is still the argument being edited
     *  until the cursor passes its end. Redirects start a new parse context.
     */
    record CompletionCursor(int parent,int start,List<Integer> path) {}
    static String completionNodeName(int id) {return GrammarHolder.GRAMMAR.nodes.get(id).name();}
    static List<String> completionLiteralChildren(int id) {
        var nodes=GrammarHolder.GRAMMAR.nodes;
        return nodes.get(id).children().stream().map(nodes::get).filter(n->n.kind()==1)
                .map(CommandGrammar.Node::name).toList();
    }

    static CompletionCursor completionCursor(String text,int level,
            Function<String,Set<String>> snapshotNames) {
        return completionCursor(checked(text,level,snapshotNames));
    }
    /** Only for the dedicated named selected-predicate completion. The
     * ordinary detached validation and execution/signable parses keep
     * their existing reloadable registry refusals. */
    static CompletionCursor selectedPredicateCompletionCursor(String text,int level,Set<String> names) {
        var parser=checked(text,level,name->null);
        parser.selectedPredicateCompletionNames=Set.copyOf(names);
        return completionCursor(parser);
    }
    private static CompletionCursor completionCursor(CommandParser parser){
        String text=parser.text;
        int cursor=text.length(), root=0, start=text.startsWith("/")?1:0;
        var contexts=parser.nodes(root,start,ROOT).contexts.list();
        var path=new ArrayList<Integer>();
        for(int n=0;n<contexts.size();n++) {
            var spans=contexts.get(n).nodes();
            int end=spans.isEmpty()?start:spans.getLast().to();
            if(end<cursor) {
                for(var span:spans)path.add(span.node());
                if(n+1<contexts.size()) {
                    root=parser.grammar.nodes.get(spans.getLast().node()).redirect();
                    start=end+1;
                    continue;
                }
                return new CompletionCursor(spans.isEmpty()?root:spans.getLast().node(),
                        spans.isEmpty()?start:end+1,List.copyOf(path));
            }
            int before=root;
            for(var span:spans) {
                if(span.from()<=cursor&&cursor<=span.to())
                    return new CompletionCursor(before,span.from(),List.copyOf(path));
                path.add(span.node());
                before=span.node();
            }
            return new CompletionCursor(before,start,List.copyOf(path));
        }
        return new CompletionCursor(0,0,List.of());
    }

    private static CommandParser checked(String text,int level,Function<String,Set<String>> snapshotNames) {
        if (level<0 || level>4) throw new IllegalArgumentException("permission level must be 0 through 4");
        if (text.length()>MAX_INPUT) throw new UnsupportedArgument("input length budget");
        return new CommandParser(text,level,snapshotNames);
    }

    private Result result() throws IOException {
        var found=nodes(0,0,ROOT);
        var output=new HashMap<String,Object>();
        output.put("contexts",found.contexts.list().stream().map(Context::encode).toList());
        output.put("cursor",found.cursor);
        var error=finish(found);
        if (error==null) {
            output.put("error",null);
            return new Result(output,List.of());
        }
        output.put("error",Map.of("cursor",error.at));
        var fields=new HashMap<String,Tag>();
        fields.put("translate",new NbtCodec.StringTag(error.key));
        if (!error.arguments.isEmpty()) {
            var arguments=error.arguments;
            fields.put("with",diagnosticList(arguments));
        }
        return new Result(output,List.of(NbtCodec.writeNetwork(new NbtCodec.CompoundTag(fields))));
    }

    // Mojang NBT writes the raw values where all types agree, or single-empty-key compounds
    // as the heterogeneous list's wire representation.
    private static NbtCodec.ListTag diagnosticList(List<Tag> arguments) {
        int first=arguments.getFirst().type();
        if (arguments.stream().allMatch(tag -> tag.type()==first)) return new NbtCodec.ListTag(first,arguments);
        var wrapped=arguments.stream().<Tag>map(tag -> tag instanceof NbtCodec.CompoundTag ? tag :
                new NbtCodec.CompoundTag(Map.of("",tag))).toList();
        return new NbtCodec.ListTag(10,wrapped);
    }

    private CommandReader.Syntax finish(Parse found) {
        int cursor=found.cursor;
        var reader=new CommandReader(text,cursor);
        if (cursor<text.length()) {
            if (found.errors.size()==1) return found.errors.getFirst();
            if (found.contexts.first.tail==null) return reader.error("command.unknown.command");
            return reader.error("command.unknown.argument");
        }
        return found.contexts.last.command ? null : reader.error("command.unknown.command");
    }

    private final class Walk {
        final int start;
        final Context prior;
        final List<Integer> children;
        final ArrayList<CommandReader.Syntax> errors=new ArrayList<>();
        int next;
        Parse best;
        Context redirectPrefix;
        Walk(int parent,int start,Context prior) {
            if(--budget<0)throw new UnsupportedArgument("parse budget");
            this.start=start;this.prior=prior;
            children=relevant(parent,start);
        }
        void consider(Parse candidate) {
            if(best==null||candidate.rank(text.length())<best.rank(text.length()))best=candidate;
        }
        Parse finish() {
            return best==null?new Parse(ContextChain.single(prior),start,errors):best;
        }
    }

    private Parse nodes(int parent,int start,Context prior) {
        var stack=new java.util.ArrayDeque<Walk>();
        stack.push(new Walk(parent,start,prior));
        Parse result=null;
        while(!stack.isEmpty()) {
            var frame=stack.peek();
            if(result!=null) {
                if(frame.redirectPrefix!=null) {
                    result=new Parse(result.contexts.prepend(frame.redirectPrefix),result.cursor,result.errors);
                    stack.pop();
                    continue;
                }
                frame.consider(result);
                result=null;
            }
            if(frame.next>=frame.children.size()) {
                result=frame.finish();
                stack.pop();
                continue;
            }
            int child=frame.children.get(frame.next++);
            var node=grammar.nodes.get(child);
            if(node.level()>level)continue;
            var reader=new CommandReader(text,frame.start);
            try {
                if(node.kind()==1)reader.at+=node.name().length();else argument(reader,node);
                if(reader.more()&&reader.peek()!=' ')throw reader.error("command.expected.separator");
            } catch(CommandReader.Syntax error) {
                frame.errors.add(error);
                continue;
            }
            var ctx=frame.prior.extend(new Span(child,node.name(),frame.start,reader.at),node.kind()==2,node.executable());
            int redirect=node.redirect();
            if(reader.at+(redirect<0?2:1)<=text.length()) {
                reader.at++;
                if(redirect>=0) {
                    frame.redirectPrefix=ctx;
                    stack.push(new Walk(redirect,reader.at,ROOT));
                } else stack.push(new Walk(child,reader.at,ctx));
            } else frame.consider(new Parse(ContextChain.single(ctx),reader.at,List.of()));
        }
        return result;
    }

    private List<Integer> relevant(int parent,int start) {
        int end=text.indexOf(' ',start);
        if (end<0) end=text.length();
        var arguments=new ArrayList<Integer>();
        for (int id:grammar.nodes.get(parent).children()) {
            var ch=grammar.nodes.get(id);
            if (ch.kind()==2) arguments.add(id);
            else if (ch.name().length()==end-start && text.startsWith(ch.name(),start)) return List.of(id);
        }
        return arguments;
    }

    private void argument(CommandReader r,CommandGrammar.Node node) {
        switch (node.parser()) {
            case "word","objective","team" -> r.word();
            case "quoted_string" -> r.quotedOrWord();
            case "greedy_string" -> r.at=text.length();
            case "message" -> {
                int length=text.length()-r.at;
                if (length>256) throw new CommandReader.Syntax(-1,"argument.message.too_long",
                        List.of(new NbtCodec.IntTag(length),new NbtCodec.IntTag(256)));
                if (level>=2 && !literalMessages) CommandSelectors.message(r,grammar.entities);
                else r.at=text.length();
            }
            case "bool" -> CommandSelectors.bool(r);
            case "entity" -> {
                int flags=node.properties()[0]&255;
                CommandSelectors.check(r,grammar.entities,level>=2,(flags&1)!=0,(flags&2)!=0);
            }
            case "time" -> time(r,node.properties());
            case "template_mirror" -> enumeration(r,"argument.enum.invalid","none","left_right","front_back");
            case "item_stack" -> CommandItemArgument.stack(r,grammar,snapshotNames);
            case "component" -> CommandComponentArgument.parse(r,grammar.entities);
            case "dialog" -> CommandDialogArgument.parse(r,grammar,snapshotNames);
            case "style" -> CommandComponentArgument.style(r);
            case "hex_color" -> hexColor(r);
            case "objective_criteria" -> CommandCriteriaArgument.parse(r,grammar,COLORS);
            case "item_predicate" -> CommandItemPredicateArgument.parse(r,grammar,snapshotNames);
            case "loot_modifier" -> CommandSlotArgument.reloadableValidation(r,"minecraft:item_modifier");
            case "resource_selector" -> r.wildcardIdentifier();
            case "template_rotation" -> enumeration(r,"argument.enum.invalid","none","clockwise_90","180","counterclockwise_90");
            case "nbt_compound_tag" -> r.snbt(true);
            case "nbt_tag" -> r.snbt(false);
            case "nbt_path" -> CommandNbtPath.parse(r);
            case "slot_source","item_slot" -> CommandSlotArgument.parse(r,node.parser().equals("slot_source"));
            case "loot_predicate" -> {
                if(selectedPredicateCompletionNames==null)CommandSlotArgument.reloadableValidation(r,"minecraft:predicate");
                else {
                    // Earlier named predicates may redirect to later
                    // execute modifiers. Do not read inline predicates or
                    // pretend a broader reloadable registry is available.
                    int start=r.at;
                    String id=r.identifier();
                    if(r.at==start||r.text.charAt(start)==':'||!selectedPredicateCompletionNames.contains(id))
                        throw r.error("argument.resource_or_id.no_such_element",id,"minecraft:predicate");
                }
            }
            case "loot_table" -> CommandSlotArgument.reloadableValidation(r,"minecraft:loot_table");
            case "context_float_provider","context_int_provider","item_modifier" ->
                    CommandSlotArgument.reloadableValidation(r,"minecraft:"+node.parser());
            case "block_state","block_predicate" -> CommandBlockArgument.parse(r,node.parser().equals("block_predicate"));
            case "score_holder" -> {
                boolean multiple=(node.properties()[0]&1)!=0;
                if (r.peek()=='@') {
                    var selected=CommandSelectors.parse(r,grammar.entities,level>=2);
                    if (!multiple && selected.most()>1) throw r.error("argument.entity.toomany");
                } else toSpace(r);
            }
            case "game_profile" -> {
                if (r.peek()=='@') {
                    if (CommandSelectors.parse(r,grammar.entities,level>=2).entities())
                        throw r.error("argument.player.entities");
                } else toSpace(r);
            }
            case "operation" -> {
                if (!r.more()) throw r.error("arguments.operation.invalid");
                if (!java.util.Set.of("=", "+=", "-=", "*=", "/=", "%=", "<", ">", "><").contains(toSpace(r)))
                    throw new CommandReader.Syntax(-1,"arguments.operation.invalid",List.of());
            }
            case "swizzle" -> {
                int mask=0;
                while (r.more() && r.peek()!=' ') {
                    char axis=r.peek();
                    r.at++;
                    int bit=axis=='x' ? 1 : axis=='y' ? 2 : axis=='z' ? 4 : 0;
                    if (bit==0 || (mask&bit)!=0) throw r.error("arguments.swizzle.invalid");
                    mask|=bit;
                }
            }
            case "heightmap" -> enumeration(r,"argument.enum.invalid","world_surface","ocean_floor",
                    "motion_blocking","motion_blocking_no_leaves");
            case "entity_anchor" -> {
                int start=r.at;
                String name=r.word();
                if (!name.equals("eyes") && !name.equals("feet")) {
                    r.at=start;
                    throw r.error("argument.anchor.invalid",name);
                }
            }
            case "function" -> {
                if (r.peek()=='#') r.at++;
                r.identifier();
            }
            case "int_range" -> CommandSelectors.checkRange(r,"int");
            case "float_range" -> CommandSelectors.checkRange(r,"double");
            case "integer","long","double","float" -> number(r,node);
            case "resource_location","dimension" -> r.identifier();
            case "vec3" -> r.coordinates(3,false,true,"argument.pos3d.incomplete");
            case "block_pos" -> r.coordinates(3,true,true,"argument.pos3d.incomplete");
            case "vec2","column_pos" -> {
                if (!r.more()) throw r.error("argument.pos2d.incomplete");
                r.coordinates(2,node.parser().equals("column_pos"),true,"argument.pos2d.incomplete");
            }
            case "rotation" -> {
                if (!r.more()) throw r.error("argument.rotation.incomplete");
                r.coordinates(2,false,false,"argument.rotation.incomplete");
            }
            case "gamemode" -> enumeration(r,"argument.gamemode.invalid","survival","creative","adventure","spectator");
            case "swing_animation" -> enumeration(r,"argument.swing_animation.invalid","none","whack","stab");
            case "feature" -> feature(r);
            case "particle" -> CommandParticleArgument.parse(r,grammar,snapshotNames);
            case "team_color" -> {
                String name=r.word();
                if (!COLORS.contains(name)) throw r.error("argument.color.invalid",name);
            }
            case "scoreboard_slot" -> {
                String name=r.word();
                if (!Set.of("list","sidebar","below_name").contains(name) &&
                        !(name.startsWith("sidebar.team.") && COLORS.contains(name.substring(13))))
                    throw r.error("argument.scoreboardDisplaySlot.invalid",name);
            }
            case "resource","resource_or_tag" -> {
                var p=node.properties();
                if (p.length<2 || p[0]!=(byte)(p.length-1))
                    throw new UnsupportedArgument("resource registry metadata");
                String registry=new String(p,1,p.length-1,StandardCharsets.UTF_8);
                var names=grammar.registries.get(registry);
                if (names==null) names=snapshotNames.apply(registry);
                if (names==null) throw new UnsupportedArgument(registry+" (verified registry snapshot or world assets required)");
                boolean tag=node.parser().equals("resource_or_tag") && r.peek()=='#';
                if (tag) r.at++;
                String id=r.identifier();
                if (!tag && !names.contains(id))
                    throw r.error("argument.resource.not_found",id,registry);
            }
            default -> throw new UnsupportedArgument(node.parser());
        }
    }

    private void feature(CommandReader r) {
        String registry="minecraft:worldgen/feature";
        var names=snapshotNames.apply(registry);
        if (names==null) throw new UnsupportedArgument("feature (verified bundle required)");
        int before=r.at;
        while (r.more() && Character.isWhitespace(r.peek())) r.at++;
        int start=r.at;
        String id=null;
        try { id=r.identifier(); }
        catch (CommandReader.Syntax invalid) { r.at=start; }
        if (r.at!=start) {
            if (!names.contains(id)) throw r.error("argument.resource_or_id.no_such_element",id,registry);
            return;
        }
        r.at=before;
        Tag supplied=r.snbt(false);
        if (supplied instanceof NbtCodec.CompoundTag feature) {
            String error=CommandFeatureCodec.error(feature,grammar);
            if (error!=null) throw r.error("argument.resource_or_id.failed_to_parse",error);
            return;
        }
        throw r.error("argument.resource_or_id.failed_to_parse","Not a map: "+
                calcite.world.CommandSnbtPrefix.print(supplied));
    }

    private static String toSpace(CommandReader r) {
        int start=r.at;
        while (r.more() && r.peek()!=' ') r.at++;
        return r.text.substring(start,r.at);
    }

    private static void hexColor(CommandReader r) {
        String word=r.word();
        if (word.length()!=3 && word.length()!=6) throw r.error("argument.hexcolor.invalid",word);
        int width=word.length()/3;
        for (int i=0;i<word.length();i+=width) {
            try { Integer.parseInt(word,i,i+width,16); }
            catch (NumberFormatException invalid) { throw r.error("command.exception",invalid.getMessage()); }
        }
    }

    private static void enumeration(CommandReader r,String key,String... permitted) {
        String value=r.word();
        for (String choice:permitted) if (choice.equals(value)) return;
        throw r.error(key,value);
    }

    public static java.util.Optional<Float> floatArgument(String text,float min,float max) {
        if(text.length()>MAX_INPUT)return java.util.Optional.empty();
        var reader=new CommandReader(text,0);
        try {
            float value=reader.number("float").floatValue();
            return !reader.more()&&value>=min&&value<=max?java.util.Optional.of(value):java.util.Optional.empty();
        } catch(CommandReader.Syntax invalid) { return java.util.Optional.empty(); }
    }

    /** Read the complete time argument for a live command using the pinned parser's units. */
    public static OptionalInt timeTicks(String text,int min) {
        if(text.length()>MAX_INPUT)return OptionalInt.empty();
        var reader=new CommandReader(text,0);
        try {
            int value=time(reader,min,Integer.MAX_VALUE);
            return reader.more()?OptionalInt.empty():OptionalInt.of(value);
        } catch(CommandReader.Syntax invalid) { return OptionalInt.empty(); }
    }

    private static void time(CommandReader r,byte[] props) {
        var metadata=ByteBuffer.wrap(props);
        int flags=metadata.hasRemaining() ? metadata.get()&255 : 0;
        int least=(flags&1)==0 ? Integer.MIN_VALUE : metadata.getInt();
        int most=(flags&2)==0 ? Integer.MAX_VALUE : metadata.getInt();
        time(r,least,most);
    }

    private static int time(CommandReader r,int least,int most) {
        double value=r.number("double").doubleValue();
        int factor=switch (r.word()) {
            case "", "t" -> 1;
            case "s" -> 20;
            case "d" -> 24000;
            default -> throw r.error("argument.time.invalid_unit");
        };
        long ticks=Math.round(value*factor);
        if (ticks<least || ticks>most) {
            boolean low=ticks<least;
            throw new CommandReader.Syntax(r.at,"argument.time.tick_count_too_"+(low?"low":"high"),
                    List.of(new NbtCodec.IntTag(low?least:most),new NbtCodec.LongTag(ticks)));
        }
        return (int)ticks;
    }

    private static void number(CommandReader r,CommandGrammar.Node n) {
        String type=n.parser();
        int start=r.at;
        Number got=r.number(type.equals("integer") ? "int" : type);
        var limits=ByteBuffer.wrap(n.properties());
        int mask=limits.get()&255;
        for (int bit=1;bit<=2;bit*=2) {
            if ((mask&bit)==0) continue;
            Number bound=switch (type) {
                case "integer" -> limits.getInt();
                case "long" -> limits.getLong();
                case "double" -> limits.getDouble();
                case "float" -> limits.getFloat();
                default -> throw new IllegalStateException("unsupported numeric argument");
            };
            int cmp=type.equals("integer") || type.equals("long")
                    ? Long.compare(got.longValue(),bound.longValue())
                    : got.doubleValue()<bound.doubleValue() ? -1 : got.doubleValue()>bound.doubleValue() ? 1 : 0;
            if ((bit==1 && cmp<0) || (bit==2 && cmp>0))
                throw new CommandReader.Syntax(start,"argument."+type+(bit==1 ? ".low" : ".big"),
                        List.of(numberTag(type,bound),numberTag(type,got)));
        }
    }
    private static Tag numberTag(String type,Number v) {
        return switch (type) {
            case "integer" -> new NbtCodec.IntTag(v.intValue());
            case "long" -> new NbtCodec.LongTag(v.longValue());
            case "float" -> new NbtCodec.FloatTag(v.floatValue());
            case "double" -> new NbtCodec.DoubleTag(v.doubleValue());
            default -> throw new IllegalStateException("unsupported numeric argument");
        };
    }
}
