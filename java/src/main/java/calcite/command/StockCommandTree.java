package calcite.command;

// Projection of upstream MIT Calcite command/dispatcher.calx and server/commands.calx.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.CommandTreePacket;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

/** Stock, plugin-free command eligibility only. This does not install command handlers. */
public final class StockCommandTree {
    private record ArgumentWire(String name,int parser,int suggestion) {}
    private record Visible(List<Integer> children,OptionalInt redirect) {}
    private static final class Pinned {
        static final CommandGrammar GRAMMAR=CommandGrammar.load();
        static final Map<Integer,ArgumentWire> WIRE=readWire();
    }

    // One projection for the ordinary advertised tree and both kinds of
    // read-only help. Signed message roots have their own verified owner
    // and are not admitted by this private ordinary route.
    private static final Set<String> ORDINARY_ROOTS=Set.of("help","list","trigger","random");
    private StockCommandTree() {}

    /** The ordinary commands implemented by the cohort owner. */
    public static CommandTreePacket.Tree ordinary(int permissionLevel) {
        requireOrdinaryPermission(permissionLevel);
        var copied=new HashMap<Integer,Visible>();
        copy(0,permissionLevel,copied);
        var pending=new ArrayDeque<Integer>();
        pending.add(0);
        var numbered=new HashMap<Integer,Integer>();
        var order=new ArrayList<Integer>();
        while(!pending.isEmpty()) {
            int id=pending.removeFirst();
            if(numbered.putIfAbsent(id,order.size())!=null)continue;
            order.add(id);
            var visible=copied.get(id);
            pending.addAll(visible.children());
            visible.redirect().ifPresent(pending::addLast);
        }
        var nodes=new ArrayList<CommandTreePacket.Node>(order.size());
        for(int id:order) {
            var node=Pinned.GRAMMAR.nodes.get(id);
            var visible=copied.get(id);
            OptionalInt redirect=visible.redirect().isPresent()
                    ?OptionalInt.of(numbered.get(visible.redirect().getAsInt())):OptionalInt.empty();
            nodes.add(new CommandTreePacket.Node(kind(id,node),node.executable(),node.level()>0,
                    visible.children().stream().map(numbered::get).toList(),redirect));
        }
        return new CommandTreePacket.Tree(nodes,0);
    }

    /** Ordinary tree plus the administrative queries implemented by the live owner. */
    public static CommandTreePacket.Tree player(int permissionLevel) {
        if(permissionLevel<0||permissionLevel>4)throw new IllegalArgumentException("invalid permission level");
        var base=ordinary(Math.min(permissionLevel,1));
        if(permissionLevel<2)return base;
        var nodes=new ArrayList<>(base.nodes());
        var root=nodes.get(base.root());
        var children=new ArrayList<>(root.children());
        for(String name:List.of("seed","difficulty","time","give")) {
            int original=Pinned.GRAMMAR.nodes.getFirst().children().stream()
                    .filter(id->Pinned.GRAMMAR.nodes.get(id).name().equals(name)).findFirst().orElseThrow();
            var spec=Pinned.GRAMMAR.nodes.get(original);
            int index=nodes.size();children.add(index);
            nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Literal(name),spec.executable(),
                    spec.level()>0,List.of(),OptionalInt.empty()));
            if(name.equals("give")) {
                int targets=nodes.size(),item=targets+1,count=targets+2;
                nodes.set(index,new CommandTreePacket.Node(new CommandTreePacket.Literal(name),false,true,
                        List.of(targets),OptionalInt.empty()));
                nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Argument("targets",12,
                        new byte[]{2},Optional.empty()),false,false,List.of(item),OptionalInt.empty()));
                nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Argument("item",28,
                        new byte[0],Optional.empty()),true,false,List.of(count),OptionalInt.empty()));
                nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Argument("count",24,
                        new byte[]{1,0,0,0,1},Optional.empty()),true,false,List.of(),OptionalInt.empty()));
            }
            if(name.equals("difficulty")) {
                var choices=new ArrayList<Integer>();
                for(String choice:List.of("peaceful","easy","normal","hard")) {
                    choices.add(nodes.size());
                    nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Literal(choice),true,false,
                            List.of(),OptionalInt.empty()));
                }
                nodes.set(index,new CommandTreePacket.Node(new CommandTreePacket.Literal(name),true,true,
                        choices,OptionalInt.empty()));
            }
            if(name.equals("time")) {
                int set=nodes.size(),setArg=set+1,add=set+2,addArg=set+3,query=set+4,time=set+5,game=set+6;
                int pause=set+7,resume=set+8,rate=set+9,rateArg=set+10;
                nodes.set(index,new CommandTreePacket.Node(new CommandTreePacket.Literal(name),false,true,
                        List.of(set,add,pause,resume,rate,query,set+11),OptionalInt.empty()));
                nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Literal("set"),false,false,
                        List.of(setArg),OptionalInt.empty()));
                nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Argument("time",58,
                        new byte[]{1,0,0,0,0},Optional.empty()),true,false,List.of(),OptionalInt.empty()));
                nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Literal("add"),false,false,
                        List.of(addArg),OptionalInt.empty()));
                nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Argument("time",58,
                        new byte[]{0},Optional.empty()),true,false,List.of(),OptionalInt.empty()));
                nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Literal("query"),false,false,
                        List.of(time,game),OptionalInt.empty()));
                nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Literal("time"),true,false,
                        List.of(),OptionalInt.empty()));
                nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Literal("gametime"),true,false,
                        List.of(),OptionalInt.empty()));
                nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Literal("pause"),true,false,List.of(),OptionalInt.empty()));
                nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Literal("resume"),true,false,List.of(),OptionalInt.empty()));
                nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Literal("rate"),false,false,List.of(rateArg),OptionalInt.empty()));
                nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Argument("rate",15,
                        new byte[]{3,0x37,0x27,(byte)0xc5,(byte)0xac,0x44,0x7a,0,0},Optional.empty()),
                        true,false,List.of(),OptionalInt.empty()));
                int of=nodes.size(),clock=of+1;
                nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Literal("of"),false,false,List.of(clock),OptionalInt.empty()));
                var resource=new CommandTreePacket.Argument("clock",43,
                        new calcite.wire.PacketWriter().string("minecraft:world_clock",32767).toByteArray(),Optional.empty());
                nodes.add(new CommandTreePacket.Node(resource,false,false,List.of(),OptionalInt.empty()));
                var named=List.of(set,add,pause,resume,rate,query).stream().map(id->copyNamedTimeNode(nodes,id)).toList();
                nodes.set(clock,new CommandTreePacket.Node(resource,false,false,named,OptionalInt.empty()));
            }
        }
        addExecute(nodes,children);
        addSelected(nodes,children,1405,id->true);
        addSelected(nodes,children,1899,id->true);
        addSelected(nodes,children,1929,id->id>=1930&&id<=1996);
        addSelected(nodes,children,2167,id->id>=2168&&id<=2192);
        addOperatorRandom(nodes,children);
        // Stock player icon modifications only: no unsupported list executor.
        addSelected(nodes,children,2388,id->id>=2390&&id<=2400);
        var recipe=java.util.Set.of(2026,2027,2028,2029,2030,2031,2032,2033);
        addSelected(nodes,children,2025,recipe::contains);
        // Existing loot replace entity/block and give owners; omit fish/kill
        // whose live source handlers are not available.
        var loot=java.util.Set.of(1766,1767,1768,1769,1776,1777,1780,1781,1782,1783,1784,
                1785,1792,1793,1796,1797,1798,1799,1800,
                1801,1802,1803,1810,1811,1814,1815,1816,1817,1818,
                1819,1826,1827,1830,1831,1832,1833,1834,
                1852,1853,1860,1861,1864,1865,1866,1867,1868);
        addSelected(nodes,children,1765,loot::contains);
        // Native item command subtree: plain player slots and loaded stock block inventory routes.
        addSelected(nodes,children,1648,id->id>=1649&&id<=1750);
        var clear=java.util.Set.of(379,380,381);
        addSelected(nodes,children,378,clear::contains);
        // Membership and static visual text; no unsupported gameplay-policy branches.
        addSelected(nodes,children,2214,id->id>=2215&&id<=2235||id>=2255&&id<=2258);
        // Existing stock scoreboard owner: the vanilla objective and
        // player-score command paths, gated by the original operator root.
        addSelected(nodes,children,2068,id->id>=2069&&id<=2137);
        nodes.set(base.root(),new CommandTreePacket.Node(root.kind(),root.executable(),root.restricted(),
                children,root.redirect()));
        return new CommandTreePacket.Tree(nodes,base.root());
    }

    private static void addSelected(ArrayList<CommandTreePacket.Node> nodes,ArrayList<Integer> rootChildren,
                                    int original,java.util.function.IntPredicate allowed) {
        rootChildren.add(appendSelected(nodes,original,allowed,true));
    }

    private static int appendSelected(ArrayList<CommandTreePacket.Node> nodes,int original,
                                      java.util.function.IntPredicate allowed,boolean root) {
        var spec=Pinned.GRAMMAR.nodes.get(original);
        int index=nodes.size();
        nodes.add(null);
        var children=new ArrayList<Integer>();
        for(int child:spec.children())if(allowed.test(child))
            children.add(appendSelected(nodes,child,allowed,false));
        var kind=projectedKind(spec);
        if(original==2204&&kind instanceof CommandTreePacket.Argument a)
            kind=new CommandTreePacket.Argument(a.name(),a.parser(),a.properties(),Optional.of(new CommandTreePacket.Suggestion(2,List.of())));
        if((original==1930||original>=2170&&original<=2192&&original%2==0)&&kind instanceof CommandTreePacket.Argument a)
            kind=new CommandTreePacket.Argument(a.name(),a.parser(),a.properties(),Optional.of(new CommandTreePacket.Suggestion(1,List.of())));
        // Pinned native custom ask_server flags on scoreboard holder and
        // enable-objective arguments. Keep the ordinary generic objective
        // and criteria argument parsers' absence of an explicit override.
        if((original==2097||original==2099||original==2103||original==2106||original==2110||original==2114||
                original==2117||original==2118||original==2121||original==2125||original==2133||original==2136
                ||original==1922||original==2011||original==2014||original==2020||original==2226||original==2228)
                &&kind instanceof CommandTreePacket.Argument a)
            kind=new CommandTreePacket.Argument(a.name(),a.parser(),a.properties(),
                    Optional.of(new CommandTreePacket.Suggestion(0,List.of())));
        nodes.set(index,new CommandTreePacket.Node(kind,spec.executable(),root,
                children,OptionalInt.empty()));
        return index;
    }

    /** Project the supported execute modifiers, preserving Brigadier redirects. */
    private static void addExecute(ArrayList<CommandTreePacket.Node> nodes,ArrayList<Integer> rootChildren) {
        int execute=nodes.size();
        rootChildren.add(execute);
        appendExecute(nodes,50,execute);
    }

    private static int appendExecute(ArrayList<CommandTreePacket.Node> nodes,int original,int execute) {
        var spec=Pinned.GRAMMAR.nodes.get(original);
        int index=nodes.size();
        nodes.add(null);
        var children=new ArrayList<Integer>();
        for(int child:spec.children()) {
            if(!EXECUTE_NODES.contains(child))continue;
            children.add(appendExecute(nodes,child,execute));
        }
        OptionalInt redirect=spec.redirect()==0?OptionalInt.of(0):
                spec.redirect()==50?OptionalInt.of(execute):OptionalInt.empty();
        nodes.set(index,new CommandTreePacket.Node(projectedKind(spec),spec.executable(),
                original==50,children,redirect));
        return index;
    }

    private static final java.util.Set<Integer> EXECUTE_NODES=java.util.Set.of(
            51,52,53,54,55,89,90,91,92,108,109,110,111,112,124,125,126,127,161,162,163,164,180,181,182,183,184,
            196,197,198,199,307,308,309,310,311,312,313,314,315,316,322,323,324,325,326,327);

    /** Completion traversal follows only the modifiers projected by the stock owner. */
    static boolean supportedExecuteNode(int id) {return id==50||EXECUTE_NODES.contains(id);}

    private static CommandTreePacket.Kind projectedKind(CommandGrammar.Node spec) {
        if(spec.kind()==1)return new CommandTreePacket.Literal(spec.name());
        int parser=switch(spec.parser()) {
            case "block_pos" -> 1;
            case "block_predicate" -> 2;
            case "bool" -> 4;
            case "component" -> 6;
            case "dimension" -> 10;
            case "entity" -> 12;
            case "entity_anchor" -> 13;
            case "float" -> 15;
            case "heightmap" -> 21;
            case "hex_color" -> 22;
            case "int_range" -> 23;
            case "integer" -> 24;
            case "item_predicate" -> 25;
            case "item_slot" -> 26;
            case "item_stack" -> 28;
            case "loot_modifier" -> 30;
            case "loot_predicate" -> 31; // named selected lens only at the execution owner
            case "loot_table" -> 32;
            case "slot_source" -> 50;
            case "particle" -> 40;
            case "resource" -> 43;
            case "resource_location" -> 44;
            case "rotation" -> 47;
            case "objective" -> 37;
            case "objective_criteria" -> 38;
            case "operation" -> 39;
            case "score_holder" -> 48;
            case "scoreboard_slot" -> 49;
            case "style" -> 51;
            case "team" -> 54;
            case "word" -> 62;
            case "swizzle" -> 53;
            case "team_color" -> 55;
            case "template_mirror" -> 56;
            case "template_rotation" -> 57;
            case "vec3" -> 61;
            default -> throw new IllegalStateException("unsupported projected argument");
        };
        Optional<CommandTreePacket.Suggestion> suggestion=spec.parser().equals("resource")&&spec.name().equals("recipe")
                ?Optional.of(new CommandTreePacket.Suggestion(0,List.of())):Optional.empty();
        return new CommandTreePacket.Argument(spec.name(),parser,spec.properties(),suggestion);
    }

    private static void addOperatorRandom(ArrayList<CommandTreePacket.Node> nodes,List<Integer> children) {
        int random=children.stream().filter(id->nodes.get(id).kind().equals(new CommandTreePacket.Literal("random")))
                .findFirst().orElseThrow();
        var root=nodes.get(random);
        var expanded=new ArrayList<>(root.children());
        for(int action:root.children()) {
            var node=nodes.get(action);
            if(!(node.kind() instanceof CommandTreePacket.Literal literal))continue;
            int sequence=literal.name().equals("value")?2011:2014;
            int range=node.children().getFirst();
            var rangeNode=nodes.get(range);
            var more=new ArrayList<>(rangeNode.children());
            more.add(appendSelected(nodes,sequence,id->true,true));
            nodes.set(range,new CommandTreePacket.Node(rangeNode.kind(),rangeNode.executable(),rangeNode.restricted(),
                    more,rangeNode.redirect()));
        }
        expanded.add(appendSelected(nodes,2015,id->true,true));
        nodes.set(random,new CommandTreePacket.Node(root.kind(),root.executable(),root.restricted(),expanded,root.redirect()));
    }

    private static int copyNamedTimeNode(ArrayList<CommandTreePacket.Node> nodes,int id) {
        var original=nodes.get(id);
        int index=nodes.size();
        nodes.add(original);
        var children=original.children().stream().filter(child->
                !nodes.get(child).kind().equals(new CommandTreePacket.Literal("gametime")))
                .map(child->copyNamedTimeNode(nodes,child)).toList();
        nodes.set(index,new CommandTreePacket.Node(original.kind(),original.executable(),original.restricted(),
                children,original.redirect()));
        return index;
    }

    /** The existing op-only time owner gains the native resource-location argument. */
    public static CommandTreePacket.Tree withTimeMarkers(CommandTreePacket.Tree stock,int permission,boolean available){
        if(!available||permission<2||permission>4)return stock;
        var nodes=new ArrayList<>(stock.nodes());
        int time=child(nodes,stock.root(),"time");
        int named=child(nodes,time,"of");
        int clock=named<0?-1:nodes.get(named).children().getFirst();
        for(int set:List.of(child(nodes,time,"set"),child(nodes,clock,"set"))){
            if(set<0)continue;
            var parent=nodes.get(set);
            var children=new ArrayList<>(parent.children());children.add(nodes.size());
            nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Argument("timemarker",44,new byte[0],
                    Optional.of(new CommandTreePacket.Suggestion(0,List.of()))),true,false,List.of(),OptionalInt.empty()));
            nodes.set(set,new CommandTreePacket.Node(parent.kind(),parent.executable(),parent.restricted(),children,parent.redirect()));
        }
        return new CommandTreePacket.Tree(nodes,stock.root());
    }
    /** Registered stock timeline query and its repetition literal, on the two existing op-only branches. */
    public static CommandTreePacket.Tree withClockTimelines(CommandTreePacket.Tree stock,int permission,boolean available){
        if(!available||permission<2||permission>4)return stock;
        var nodes=new ArrayList<>(stock.nodes());
        int time=child(nodes,stock.root(),"time"),named=child(nodes,time,"of");
        int clock=named<0?-1:nodes.get(named).children().getFirst();
        for(int query:List.of(child(nodes,time,"query"),child(nodes,clock,"query"))){
            if(query<0)continue;
            var parent=nodes.get(query);int arg=nodes.size(),repetition=arg+1;
            var children=new ArrayList<>(parent.children());children.add(arg);
            nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Argument("timeline",43,
                    new calcite.wire.PacketWriter().string("minecraft:timeline",32767).toByteArray(),Optional.empty()),
                    true,false,List.of(repetition),OptionalInt.empty()));
            nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Literal("repetition"),true,false,List.of(),OptionalInt.empty()));
            nodes.set(query,new CommandTreePacket.Node(parent.kind(),parent.executable(),parent.restricted(),children,parent.redirect()));
        }
        return new CommandTreePacket.Tree(nodes,stock.root());
    }

    private static int child(List<CommandTreePacket.Node> nodes,int parent,String literal){
        if(parent<0)return -1;
        return nodes.get(parent).children().stream().filter(id->nodes.get(id).kind().equals(new CommandTreePacket.Literal(literal)))
                .findFirst().orElse(-1);
    }

    /** Plain stock summon only when its real seeded farm constructor owner is present.
     * No arbitrary command NBT, custom entities or execute-summon delegation. */
    public static CommandTreePacket.Tree withStockSummon(CommandTreePacket.Tree stock,int permission,boolean available){
        if(!available||permission<2||permission>4)return stock;
        var nodes=new ArrayList<>(stock.nodes());var root=nodes.get(stock.root());
        var children=new ArrayList<>(root.children());
        addSelected(nodes,children,2203,id->id==2204||id==2205);
        nodes.set(stock.root(),new CommandTreePacket.Node(root.kind(),root.executable(),root.restricted(),children,root.redirect()));
        return new CommandTreePacket.Tree(nodes,stock.root());
    }

    public static CommandTreePacket.Tree withStockTemplate(CommandTreePacket.Tree stock,int permission,boolean available){
        if(!available||permission<2||permission>4)return stock;
        var nodes=new ArrayList<>(stock.nodes());var root=nodes.get(stock.root());var children=new ArrayList<>(root.children());
        addSelected(nodes,children,1909,id->id>=1921&&id<=1928);
        nodes.set(stock.root(),new CommandTreePacket.Node(root.kind(),root.executable(),root.restricted(),children,root.redirect()));
        return new CommandTreePacket.Tree(nodes,stock.root());
    }

    /** Expose the dialog command handled by the online world owner. */
    public static CommandTreePacket.Tree withDialogs(CommandTreePacket.Tree stock,int permissionLevel){
        if(permissionLevel<2||permissionLevel>4)return stock;
        var nodes=new ArrayList<>(stock.nodes());
        var root=nodes.get(stock.root());
        var children=new ArrayList<>(root.children());
        int dialog=nodes.size();children.add(dialog);
        nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Literal("dialog"),false,true,
                List.of(dialog+1,dialog+4),OptionalInt.empty()));
        nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Literal("show"),false,false,
                List.of(dialog+2),OptionalInt.empty()));
        nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Argument("targets",12,new byte[]{2},Optional.empty()),
                false,false,List.of(dialog+3),OptionalInt.empty()));
        nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Argument("dialog",9,new byte[0],Optional.empty()),
                true,false,List.of(),OptionalInt.empty()));
        nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Literal("clear"),false,false,
                List.of(dialog+5),OptionalInt.empty()));
        nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Argument("targets",12,new byte[]{2},Optional.empty()),
                true,false,List.of(),OptionalInt.empty()));
        nodes.set(stock.root(),new CommandTreePacket.Node(root.kind(),root.executable(),root.restricted(),children,root.redirect()));
        return new CommandTreePacket.Tree(nodes,stock.root());
    }

    /** Expose only the tick mode handlers installed by the online world owner. */
    public static CommandTreePacket.Tree withTickControls(CommandTreePacket.Tree stock,int permissionLevel){
        if(permissionLevel<3||permissionLevel>4)return stock;
        var nodes=new ArrayList<>(stock.nodes());
        var root=nodes.get(stock.root());
        var children=new ArrayList<>(root.children());
        int tick=nodes.size();children.add(tick);
        nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Literal("tick"),false,true,
                List.of(tick+1,tick+2,tick+4,tick+7,tick+10,tick+11),OptionalInt.empty()));
        nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Literal("query"),true,false,
                List.of(),OptionalInt.empty()));
        nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Literal("rate"),false,false,
                List.of(tick+3),OptionalInt.empty()));
        nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Argument("rate",15,
                new byte[]{3,0x3f,(byte)0x80,0,0,0x46,0x1c,0x40,0},Optional.empty()),true,false,List.of(),OptionalInt.empty()));
        nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Literal("step"),true,false,
                List.of(tick+5,tick+6),OptionalInt.empty()));
        nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Literal("stop"),true,false,
                List.of(),OptionalInt.empty()));
        nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Argument("time",58,
                new byte[]{1,0,0,0,1},Optional.empty()),true,false,List.of(),OptionalInt.empty()));
        nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Literal("sprint"),false,false,
                List.of(tick+8,tick+9),OptionalInt.empty()));
        nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Literal("stop"),true,false,
                List.of(),OptionalInt.empty()));
        nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Argument("time",58,
                new byte[]{1,0,0,0,1},Optional.empty()),true,false,List.of(),OptionalInt.empty()));
        for(String child:List.of("unfreeze","freeze"))
            nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Literal(child),true,false,List.of(),OptionalInt.empty()));
        nodes.set(stock.root(),new CommandTreePacket.Node(root.kind(),root.executable(),root.restricted(),
                children,root.redirect()));
        return new CommandTreePacket.Tree(nodes,stock.root());
    }

    /** Bare help lines for the native ordinary tree. No command input, routing or execution. */
    public static List<String> ordinaryHelp(int permissionLevel) {
        requireOrdinaryPermission(permissionLevel);
        return helpLines(0,permissionLevel,"/");
    }

    /**
     * Help for the text after "help ". An empty optional is commands.help.failed; a
     * recognized last node can have zero usage lines. No command is executed.
     */
    public static Optional<List<String>> ordinaryHelp(int permissionLevel,String command) {
        requireOrdinaryPermission(permissionLevel);
        String root=command.split(" ",2)[0];
        if(!ORDINARY_ROOTS.contains(root))return Optional.empty();
        var last=CommandParser.firstContextLastNode(command,permissionLevel);
        return last.isEmpty()?Optional.empty():Optional.of(helpLines(last.getAsInt(),permissionLevel,"/"+command+" "));
    }

    private static List<String> helpLines(int node,int permission,String prefix) {
        var parent=Pinned.GRAMMAR.nodes.get(node);
        return eligibleChildren(parent,permission).stream()
                .map(child->prefix+smartUsage(child,permission,parent.executable(),false)).toList();
    }

    private static void requireOrdinaryPermission(int permission) {
        if(permission<0||permission>1)throw new IllegalArgumentException("ordinary command tree requires permission level 0 or 1");
    }

    private static String smartUsage(int id,int permission,boolean optional,boolean deep) {
        var node=Pinned.GRAMMAR.nodes.get(id);
        var own=usageText(id);
        var shown=optional?"["+own+"]":own;
        if(deep)return shown;
        if(node.redirect()>=0)return shown+(node.redirect()==0?" ...":" -> "+usageText(node.redirect()));

        var children=eligibleChildren(node,permission);
        boolean childOptional=node.executable();
        if(children.size()==1)
            return shown+" "+smartUsage(children.getFirst(),permission,childOptional,childOptional);
        if(children.size()>1) {
            var unique=children.stream().map(child->smartUsage(child,permission,childOptional,true)).distinct().toList();
            if(unique.size()==1)return shown+" "+(childOptional?"["+unique.getFirst()+"]":unique.getFirst());
            var alternatives=String.join("|",children.stream().map(StockCommandTree::usageText).toList());
            return shown+" "+(childOptional?"["+alternatives+"]":"("+alternatives+")");
        }
        return shown;
    }

    private static List<Integer> eligibleChildren(CommandGrammar.Node node,int permission) {
        return node.children().stream().filter(child->Pinned.GRAMMAR.nodes.get(child).level()<=permission)
                .filter(child->node!=Pinned.GRAMMAR.nodes.getFirst()||
                        ORDINARY_ROOTS.contains(Pinned.GRAMMAR.nodes.get(child).name())).toList();
    }

    private static String usageText(int id) {
        var node=Pinned.GRAMMAR.nodes.get(id);
        return node.kind()==2?"<"+node.name()+">":node.name();
    }

    private static void copy(int id,int permission,Map<Integer,Visible> copied) {
        var node=Pinned.GRAMMAR.nodes.get(id);
        var children=new ArrayList<Integer>();
        // The original only redirects to copies already made in the depth-first walk.
        OptionalInt target=copied.containsKey(node.redirect())?OptionalInt.of(node.redirect()):OptionalInt.empty();
        copied.put(id,new Visible(children,target));
        for(int child:node.children()) {
            if(Pinned.GRAMMAR.nodes.get(child).level()>permission)continue;
            if(id==0&&!ORDINARY_ROOTS.contains(Pinned.GRAMMAR.nodes.get(child).name()))continue;
            children.add(child);
            copy(child,permission,copied);
        }
    }

    private static CommandTreePacket.Kind kind(int id,CommandGrammar.Node node) {
        return switch(node.kind()) {
            case 0 -> new CommandTreePacket.Root();
            case 1 -> new CommandTreePacket.Literal(node.name());
            case 2 -> {
                var wire=Pinned.WIRE.get(id);
                if(wire==null||!wire.name().equals(node.parser()))throw new IllegalStateException("ordinary command argument wire metadata differs");
                Optional<CommandTreePacket.Suggestion> ask=wire.suggestion()<0?Optional.empty()
                        :Optional.of(new CommandTreePacket.Suggestion(wire.suggestion(),List.of()));
                yield new CommandTreePacket.Argument(node.name(),wire.parser(),node.properties(),ask);
            }
            default -> throw new IllegalStateException("unknown pinned command node kind");
        };
    }

    private static Map<Integer,ArgumentWire> readWire() {
        var resource=StockCommandTree.class.getResourceAsStream("/calcite/command/ordinary-wire-26.4.1.tsv");
        if(resource==null)throw new IllegalStateException("missing ordinary command wire metadata");
        try(var reader=new BufferedReader(new InputStreamReader(resource,StandardCharsets.UTF_8))) {
            var rows=new HashMap<Integer,ArgumentWire>();
            for(String line;(line=reader.readLine())!=null;) {
                if(line.startsWith("#"))continue;
                var cells=line.split("\t",-1);
                if(cells.length!=4)throw new IllegalStateException("invalid ordinary command wire row");
                int id=Integer.parseInt(cells[0]),parser=Integer.parseInt(cells[2]),suggestion=Integer.parseInt(cells[3]);
                if(parser<0||suggestion< -1||suggestion>0||rows.putIfAbsent(id,new ArgumentWire(cells[1],parser,suggestion))!=null)
                    throw new IllegalStateException("invalid ordinary command wire metadata");
            }
            return Map.copyOf(rows);
        }catch(IOException failure){throw new IllegalStateException("cannot read ordinary command wire metadata",failure);}
    }
}
