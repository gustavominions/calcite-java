package calcite.runtime;

import calcite.command.StockCommandTree;
import calcite.command.StockTickSuggestions;
import calcite.wire.CommandTreePacket;
import calcite.wire.PlayCommandSuggestions;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

public final class StockTickSuggestionsOwnerTest{
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    public static void main(String[] args)throws Exception{
        var rows=new StringBuilder();
        for(String typed:List.of("","f","un","Q","rate","s","nonexistent"))emit(rows,"/tick "+typed);
        for(String typed:List.of("","2","20","1","2.","200","x"))emit(rows,"/tick rate "+typed);
        for(String typed:List.of("","1","1t","1s","2","2.","2s","s","st","S","stop","-1","-.5","0.15","0.15s","1e","1.2.3",".5","5.","1-2","-","."))
            emit(rows,"/tick step "+typed);
        for(String typed:List.of("","60","6","1","3","2","60s","1d","5","s","0.1","-1","1e","1..","3d","3D"))
            emit(rows,"/tick sprint "+typed);
        emit(rows,"/execute run tick sprint 3");
        emit(rows,"/execute run tick step 20");
        emit(rows,"/execute as \"あ\" run tick step 1");
        if(args.length==1&&args[0].equals("--witness")){System.out.print(rows);return;}
        eq(HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(rows.toString()
                .getBytes(java.nio.charset.StandardCharsets.UTF_8))),"81bc7c498d3dc7b944ad63433a75069550a0bff95858f9bbac7323467ae0af2d");
        actual();
        System.out.println("StockTickSuggestionsOwnerTest: 55 native ranges/choices, real existing tick rate/step/sprint owner, permission and wire tree");
    }
    private static PlayCommandSuggestions.Response response(String input){
        var request=new PlayCommandSuggestions.Request(17,input);
        return StockTickSuggestions.suggestions(request,3).orElseGet(()->new PlayCommandSuggestions.Response(17,0,0,List.of()));
    }
    private static void emit(StringBuilder rows,String input){
        var r=response(input);
        rows.append(r.start()).append('|').append(r.start()+r.length()).append('|').append(String.join(",",r.suggestions())).append('\n');
    }
    private static String choose(String input,String selected){
        var r=response(input);
        if(!r.suggestions().contains(selected))throw new AssertionError("not suggested "+selected+" in "+r);
        return (input.substring(0,r.start())+selected+input.substring(r.start()+r.length())).substring(1);
    }
    private static final class Owner{
        final TickRate rate=new TickRate();
        final List<Integer> steps=new ArrayList<>();
        final List<TickRate.Snapshot> states=new ArrayList<>();
        final List<TickRate.Report> reports=new ArrayList<>();
        final List<Integer> autosaves=new ArrayList<>();
        List<byte[]> run(String input,int permission)throws IOException{
            return StockPlayerCommands.tickControl(input,permission,true,rate,steps::add,states::add,reports::add,autosaves::add).orElse(null);
        }
    }
    private static void actual()throws IOException{
        var o=new Owner();o.rate.setRate(7.5f);
        eq(StockTickSuggestions.suggestions(new PlayCommandSuggestions.Request(17,"/tick rate "),2),java.util.Optional.empty());
        eq(o.run("tick rate 20",2),null);
        eq(o.rate.rate(),7.5f);eq(o.states,List.of());
        o.run(choose("/tick rate ","20"),3);
        eq(o.rate.rate(),20f);eq(o.states.getLast().rate(),20f);
        o.run("tick freeze",3);eq(o.rate.frozen(),true);
        o.run(choose("/tick step ","1s"),3);eq(o.rate.snapshot().stepsRemaining(),20);eq(o.steps.getLast(),20);
        o.run(choose("/tick step 2","s"),3);eq(o.rate.snapshot().stepsRemaining(),40);eq(o.steps.getLast(),40);
        o.run(choose("/tick step s","stop"),3);eq(o.rate.snapshot().stepsRemaining(),0);eq(o.steps.getLast(),0);
        o.run(choose("/tick sprint 60","60s"),3);
        eq(o.rate.sprintHasWork(),true);eq(o.rate.frozen(),false);
        o.rate.tick();eq(o.rate.sprintTick(100),TickRate.Sprinting.NOW);o.rate.endTickWork(200);
        o.run(choose("/tick sprint s","stop"),3);
        eq(o.rate.sprintHasWork(),false);eq(o.rate.frozen(),true);eq(o.reports.size(),1);
        eq(o.run("tick sprint 60s",2),null);
        var base=StockCommandTree.player(2);
        eq(StockCommandTree.withTickControls(base,2),base);
        var tree=CommandTreePacket.read(CommandTreePacket.write(StockCommandTree.withTickControls(StockCommandTree.player(3),3)));
        var tick=tree.nodes().get(tree.root()).children().stream().map(tree.nodes()::get)
                .filter(n->n.kind().equals(new CommandTreePacket.Literal("tick"))).findFirst().orElseThrow();
        eq(tick.children().stream().map(i->((CommandTreePacket.Literal)tree.nodes().get(i).kind()).name()).sorted().toList(),
                response("/tick ").suggestions());
    }
}
