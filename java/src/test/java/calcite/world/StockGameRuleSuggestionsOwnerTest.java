package calcite.world;

import calcite.command.StockGameRuleSuggestions;
import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

public final class StockGameRuleSuggestionsOwnerTest {
    static final String HASH="2baaa780a8774808ae00ab730444df0577ece5b588c5cd75448c29e92ad3abfb";
    record Row(String prefix,String typed){}
    static final List<Row> ROWS=List.of(
        new Row("/gamerule ",""),new Row("/gamerule ","minecraft:"),new Row("/gamerule ","spawn"),
        new Row("/gamerule ","MINECRAFT:SPAWN"),new Row("/gamerule ","max_"),new Row("/gamerule ","max_minecart"),
        new Row("/gamerule ","minecraft:max_minecart"),new Row("/gamerule ","max_minecart_speed"),
        new Row("/gamerule ","inventory"),new Row("/gamerule ","keep_"),new Row("/gamerule ","KEEP_INVENTORY"),
        new Row("/gamerule ","keep_inventory"),new Row("/gamerule ","minecraft:keep_inventory"),
        new Row("/gamerule ","mine"),new Row("/gamerule ","not_a_rule"),
        new Row("/execute run gamerule ","max_"),new Row("/execute as \"あ\" run gamerule ","spawn"),
        new Row("gamerule ","pvp"),new Row("/gamerule pvp ",""),new Row("/gamerule minecraft:pvp ",""),
        new Row("/gamerule pvp ","f"),new Row("/gamerule minecraft:pvp ","F"),new Row("/gamerule pvp ","true"),
        new Row("/gamerule keep_inventory ","TRUE"),new Row("/gamerule minecraft:advance_time ","x"),
        new Row("/execute run gamerule advance_time ","tr")
    );
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static final class Access implements PreparedCohortService.CommandAccess {
        public boolean give(List<UUID> peers,ScalarItemStacks.Stack stack,int count){throw new AssertionError();}
    }
    static void report(StockGameRules rules,StringBuilder trace)throws Exception{
        for(var row:ROWS){
            var request=new PlayCommandSuggestions.Request(19,row.prefix()+row.typed());
            var reply=StockGameRuleSuggestions.suggestions(request,2,rules).orElseThrow(()->new AssertionError("missing "+request.command()));
            if(!reply.suggestions().isEmpty()){eq(reply.start(),row.prefix().length());eq(reply.length(),row.typed().length());}
            trace.append(reply.start()+":"+(reply.start()+reply.length())+":"+String.join("|",reply.suggestions())+"\n");
            var p=new PacketReader(reply.encode());
            eq(p.varInt(),PlayCommandSuggestions.RESPONSE);eq(p.varInt(),19);
            eq(p.varInt(),reply.start());eq(p.varInt(),reply.length());eq(p.varInt(),reply.suggestions().size());
            for(var choice:reply.suggestions()){eq(p.string(32767),choice);eq(p.bool(),false);}p.finish();
        }
        for(int permission:List.of(0,1,5))for(var row:ROWS)
            eq(StockGameRuleSuggestions.suggestions(new PlayCommandSuggestions.Request(20,row.prefix()+row.typed()),permission,rules).isEmpty(),true);
        for(String input:List.of("/say hi","/team list ","/execute run team list ","/execute anchored "))
            eq(StockGameRuleSuggestions.suggestions(new PlayCommandSuggestions.Request(20,input),2,
                    ()->{throw new AssertionError("unrelated rule owner lookup");}).isEmpty(),true);
        for(String input:List.of("/gamerule random_tick_speed ","/gamerule nonexistent ","/gamerule pvp true ",
                "/say gamerule ","/execute if slots entity @s hotbar.* run gamerule "))
            eq(StockGameRuleSuggestions.suggestions(new PlayCommandSuggestions.Request(20,input),2,rules).isEmpty(),true);
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("gamerule-suggestions");var trace=new StringBuilder();
        try{
            SavedWorldStartTest.setUp(dir);
            var path=dir.resolve("data/minecraft/game_rules.dat");
            try(var save=SavedWorldStart.open(dir);var owner=StockClockAliasSaveTest.openRealms(dir,save)){
                var rules=save.stockGameRules();owner.bindRules(rules);
                var clock=save.prepareStockClockSave();clock.bindRules(rules);
                clock.checkpoint(owner.gameTime(),clock.start().clocks(),12345L,null);
                var before=Files.readAllBytes(path);
                report(owner.stockGameRules(),trace);
                if(!Arrays.equals(before,Files.readAllBytes(path)))throw new AssertionError("completion changed physical rules");
                var player=new PreparedCohortService.Player(new UUID(3,4),"fixture",71,"minecraft:overworld",null,0,20,5,0,20);
                var access=new Access();
                var denied=StockGameRuleCommands.execute("gamerule keep_inventory true",1,true,player,owner,access,rules);
                eq(denied.isEmpty(),true);
                var expected=rules.flag("keep_inventory");String value=Boolean.toString(!expected);
                var query=StockGameRuleCommands.execute("gamerule minecraft:keep_inventory",2,true,player,owner,access,rules);
                eq(query.orElseThrow().size(),1);
                var set=StockGameRuleCommands.execute("gamerule keep_inventory "+value,2,false,player,owner,access,rules);
                eq(set.isPresent(),true);eq(rules.flag("keep_inventory"),!expected);
                clock.checkpoint(owner.gameTime(),clock.start().clocks(),12346L,null);
                if(Arrays.equals(before,Files.readAllBytes(path)))throw new AssertionError("command did not persist");
            }
            try(var reopen=SavedWorldStart.open(dir)){
                var rules=reopen.stockGameRules();eq(rules.flag("keep_inventory"),true);
                var second=new StringBuilder();report(rules,second);
                eq(second.toString(),trace.toString());
            }
            // Verify the feature-aware definition in isolation. The current
            // production world binds false and this test does not activate it.
            report(new StockGameRules(new CompoundTag(Map.of()),true),trace);
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        if(args.length==1&&args[0].equals("--witness"))System.out.print(trace);
        eq(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(trace.toString().getBytes(StandardCharsets.US_ASCII))),HASH);
        if(args.length==0)System.out.println("52 native game rule completions exact; live command mutation and physical metadata reopen: "+HASH);
    }
}
