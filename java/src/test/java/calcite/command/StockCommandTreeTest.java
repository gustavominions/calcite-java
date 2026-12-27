package calcite.command;

import calcite.wire.CommandTreePacket;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;

public final class StockCommandTreeTest {
    private static final Set<String> PROJECTED=Set.of("help","list","random","trigger");
    private static boolean projected(String command){return PROJECTED.contains(command.split(" ",2)[0]);}
    /** Take exactly the four already-supported roots from the full pinned
     * native packet, rebuild its BFS numbering, never replace the witness. */
    private static CommandTreePacket.Tree projectNative(CommandTreePacket.Tree tree){
        var order=new LinkedHashMap<Integer,Integer>();var pending=new ArrayDeque<Integer>();pending.add(tree.root());
        while(!pending.isEmpty()){
            int at=pending.removeFirst();if(order.putIfAbsent(at,order.size())!=null)continue;
            var n=tree.nodes().get(at);
            for(int child:n.children())if(at!=tree.root()||PROJECTED.contains(literal(tree,child)))pending.addLast(child);
            n.redirect().ifPresent(pending::addLast);
        }
        var result=new ArrayList<CommandTreePacket.Node>();
        for(var at:order.keySet()){
            var old=tree.nodes().get(at);var children=old.children().stream().filter(order::containsKey).map(order::get).toList();
            var redirect=old.redirect().isPresent()?OptionalInt.of(order.get(old.redirect().getAsInt())):OptionalInt.empty();
            result.add(new CommandTreePacket.Node(old.kind(),old.executable(),old.restricted(),children,redirect));
        }
        return new CommandTreePacket.Tree(result,0);
    }
    public static void main(String[] args)throws Exception {
        List<String> nativeRows;
        try(var fixture=Objects.requireNonNull(StockCommandTreeTest.class.getResourceAsStream("/wire/stock-command-tree-779.hex"))) {
            nativeRows=new String(fixture.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        expect(2,nativeRows.size());
        for(int permission=0;permission<=1;permission++) {
            var nativeTree=CommandTreePacket.read(HexFormat.of().parseHex(nativeRows.get(permission)));
            expect(26,nativeTree.nodes().size());
            var all=nativeTree.nodes().get(nativeTree.root()).children();
            expect(List.of("me","help","list","msg","tell","w","random","teammsg","tm","trigger"),
                    all.stream().map(i->literal(nativeTree,i)).toList());
            expect(OptionalInt.of(all.get(3)),nativeTree.nodes().get(all.get(4)).redirect());
            expect(OptionalInt.of(all.get(3)),nativeTree.nodes().get(all.get(5)).redirect());
            expect(OptionalInt.of(all.get(7)),nativeTree.nodes().get(all.get(8)).redirect());
            var bytes=CommandTreePacket.write(StockCommandTree.ordinary(permission));
            expect(HexFormat.of().formatHex(CommandTreePacket.write(projectNative(nativeTree))),HexFormat.of().formatHex(bytes));
            var tree=CommandTreePacket.read(bytes);
            var roots=tree.nodes().get(tree.root()).children();
            expect(List.of("help","list","random","trigger"),roots.stream().map(i->literal(tree,i)).toList());
            var random=tree.nodes().get(roots.get(2)).children();
            expect(List.of("value","roll"),random.stream().map(i->literal(tree,i)).toList());
            var trigger=tree.nodes().get(roots.getLast());
            var objective=(CommandTreePacket.Argument)tree.nodes().get(trigger.children().getFirst()).kind();
            expect("objective",objective.name());
            expect(0,objective.suggestion().orElseThrow().kind());
        }
        for(int permission:new int[]{-1,2,3,4}) {
            try{StockCommandTree.ordinary(permission);throw new AssertionError("out-of-scope command level accepted");}
            catch(IllegalArgumentException refused){expect("ordinary command tree requires permission level 0 or 1",refused.getMessage());}
        }
        var helpRows=new StringBuilder();
        for(int permission=0;permission<=1;permission++) {
            var lines=StockCommandTree.ordinaryHelp(permission);
            expect(4,lines.size());
            for(var line:lines)helpRows.append(permission).append('\t').append(line).append('\n');
        }
        try(var fixture=Objects.requireNonNull(StockCommandTreeTest.class.getResourceAsStream("/wire/stock-command-help-779.txt"))) {
            var projectedHelp=new String(fixture.readAllBytes(),StandardCharsets.US_ASCII).lines()
                    .filter(row->projected(row.substring(row.indexOf('\t')+2))).collect(java.util.stream.Collectors.joining("\n","","\n"));
            expect(projectedHelp,helpRows.toString());
        }
        for(int permission:new int[]{-1,2,3,4}) {
            try{StockCommandTree.ordinaryHelp(permission);throw new AssertionError("out-of-scope help level accepted");}
            catch(IllegalArgumentException refused){expect("ordinary command tree requires permission level 0 or 1",refused.getMessage());}
        }
        compareTargetedHelp();
        System.out.println("Ordinary four-root projected tree/bare help and 64 native lookup rows with omitted-root refusals match");
    }

    private static void compareTargetedHelp() throws Exception {
        List<String> rows;
        try(var fixture=Objects.requireNonNull(StockCommandTreeTest.class.getResourceAsStream("/wire/stock-command-targeted-help-779.txt"))) {
            rows=new String(fixture.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        expect(64,rows.size());
        for(var row:rows) {
            var cells=row.split("\t",-1);
            var input=unhex(cells[1]);
            var actual=StockCommandTree.ordinaryHelp(Integer.parseInt(cells[0]),input);
            try {
                if(cells[2].equals("ok")&&projected(input)) {
                    expect(java.util.Arrays.stream(cells,3,cells.length).map(StockCommandTreeTest::unhex).toList(),
                            actual.orElseThrow(()->new AssertionError("recognized native lookup failed")));
                } else {
                    if(projected(input))expect("commands.help.failed",cells[2]);
                    expect(true,actual.isEmpty());
                }
            } catch(AssertionError mismatch) {
                throw new AssertionError("help on "+input+" at level "+cells[0],mismatch);
            }
        }
    }

    private static String unhex(String value) {
        return new String(HexFormat.of().parseHex(value),StandardCharsets.UTF_8);
    }

    private static String literal(CommandTreePacket.Tree tree,int index) {
        return ((CommandTreePacket.Literal)tree.nodes().get(index).kind()).name();
    }

    private static void expect(Object expected,Object actual) {
        if(!Objects.equals(expected,actual))throw new AssertionError("expected "+expected+", got "+actual);
    }
}
