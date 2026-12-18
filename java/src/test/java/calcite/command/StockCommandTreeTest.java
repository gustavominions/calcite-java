package calcite.command;

import calcite.wire.CommandTreePacket;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;

public final class StockCommandTreeTest {
    public static void main(String[] args)throws Exception {
        List<String> nativeRows;
        try(var fixture=Objects.requireNonNull(StockCommandTreeTest.class.getResourceAsStream("/wire/stock-command-tree-779.hex"))) {
            nativeRows=new String(fixture.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        expect(2,nativeRows.size());
        for(int permission=0;permission<=1;permission++) {
            var bytes=CommandTreePacket.write(StockCommandTree.ordinary(permission));
            expect(nativeRows.get(permission),HexFormat.of().formatHex(bytes));
            var tree=CommandTreePacket.read(bytes);
            expect(26,tree.nodes().size());
            var roots=tree.nodes().get(tree.root()).children();
            expect(List.of("me","help","list","msg","tell","w","random","teammsg","tm","trigger"),
                    roots.stream().map(i->literal(tree,i)).toList());
            expect(OptionalInt.of(roots.get(3)),tree.nodes().get(roots.get(4)).redirect());
            expect(OptionalInt.of(roots.get(3)),tree.nodes().get(roots.get(5)).redirect());
            expect(OptionalInt.of(roots.get(7)),tree.nodes().get(roots.get(8)).redirect());
            var random=tree.nodes().get(roots.get(6)).children();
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
            expect(10,lines.size());
            for(var line:lines)helpRows.append(permission).append('\t').append(line).append('\n');
        }
        try(var fixture=Objects.requireNonNull(StockCommandTreeTest.class.getResourceAsStream("/wire/stock-command-help-779.txt"))) {
            expect(new String(fixture.readAllBytes(),StandardCharsets.US_ASCII),helpRows.toString());
        }
        for(int permission:new int[]{-1,2,3,4}) {
            try{StockCommandTree.ordinaryHelp(permission);throw new AssertionError("out-of-scope help level accepted");}
            catch(IllegalArgumentException refused){expect("ordinary command tree requires permission level 0 or 1",refused.getMessage());}
        }
        compareTargetedHelp();
        System.out.println("Ordinary stock command tree, bare help and 64 native help lookups match Calcite");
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
                if(cells[2].equals("ok")) {
                    expect(java.util.Arrays.stream(cells,3,cells.length).map(StockCommandTreeTest::unhex).toList(),
                            actual.orElseThrow(()->new AssertionError("recognized native lookup failed")));
                } else {
                    expect("commands.help.failed",cells[2]);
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
