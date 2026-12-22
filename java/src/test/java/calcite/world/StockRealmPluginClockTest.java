package calcite.world;

import calcite.plugin.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayLevelInfoPackets;
import java.nio.file.*;
import java.util.*;

public final class StockRealmPluginClockTest {
    private static final String HOME="minecraft:overworld",DEEP="fixture:deep";
    private static final long H=CalciteV1.Handle.make(3,0,1).raw(),D=CalciteV1.Handle.make(3,1,1).raw();
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    private static int set(CalciteV1HostServices.Loan loan,long world,int time){
        return loan.invoke(196,List.of(new CalciteV1HostServices.Argument("handle:world",world,new byte[0]),
                new CalciteV1HostServices.Argument("i32",time,new byte[0]))).status();
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-realm-clock");
        try{
            SavedWorldStartTest.setUp(root);
            var localFile=root.resolve("dimensions/minecraft/overworld/data/minecraft/world_border.dat");
            check(!Files.exists(localFile));
            try(var save=SavedWorldStart.open(root);var stock=StockClockAliasSaveTest.openRealms(root,save)){
                var shared=stock.clocks().global();var before=shared.clocks();
                var store=save.prepareStockClockSave();
                try{store.authorizeClockOverride(DEEP);throw new AssertionError();}
                catch(java.io.IOException expected){check(expected.getMessage().contains("clockless"));}
                var fabricated=new WorldClockBanks(shared,Map.of(HOME,shared.withTime(HOME,99,true)));
                try{store.checkpoint(12345,fabricated,20000,null,null,save.borderSettings());throw new AssertionError();}
                catch(java.io.IOException expected){check(expected.getMessage().contains("ownership"));}
                var dir=new CalciteV1WorldView(List.of(new CalciteV1WorldView.Entry(0,H,HOME),new CalciteV1WorldView.Entry(1,D,DEEP)),Map.of(),null);
                var ctx=new CalciteV1.Invocation(CalciteV1.ContextToken.make(CalciteV1.Scope.GLOBAL,false,1,1),5,1);
                var services=new CalciteV1WorldPlayerServices(stock,null);
                for(boolean commit:List.of(false,true)){
                    try(var loan=services.begin("clock",ctx,dir,null,null)){
                        check(set(loan,D,0)==-4&&set(loan,H,-1)==-1&&set(loan,H,6000)==0&&set(loan,H,500)==0);
                        check(stock.clocks().overrides().isEmpty());loan.finish(commit);
                    }
                    if(!commit)check(stock.clocks().overrides().isEmpty());
                }
                check(stock.clocks().global()==shared && stock.clocks().effective(DEEP)==shared);
                var local=stock.clocks().effective(HOME).clocks();
                check(local.getFirst().totalTicks()==500&&local.getFirst().partialTick()==0&&local.getFirst().rate()==before.getFirst().rate());
                check(local.getLast().equals(before.getLast()));
                var file=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
                if(file!=null){
                    var registry=PinnedVanillaRegistrySnapshot.load(Path.of(file));var updates=stock.drainPluginClocks(registry);
                    check(updates.keySet().equals(Set.of(HOME))&&updates.get(HOME).size()==2);
                    int i=0;
                    for(var frame:updates.get(HOME)){
                        var time=PlayLevelInfoPackets.readTime(frame);check(time.gameTime()==stock.gameTime()&&time.clocks().size()==1);
                        var clock=time.clocks().getFirst();check(clock.totalTicks()==(i++==0?6000:500)&&clock.partial()==0);
                        check(clock.rate()==(store.start().advanceTime()&&!before.getFirst().paused()?before.getFirst().rate():0));
                    }
                    check(stock.drainPluginClocks(registry).isEmpty());
                }
                store.checkpoint(stock.gameTime(),stock.clocks(),20000,null,null,save.borderSettings());
                check(Files.isRegularFile(localFile));
            }
            try(var reopen=SavedWorldStart.open(root)){
                var clocks=reopen.stockClockStart().clocks();
                check(clocks.overrides().keySet().equals(Set.of(HOME))&&clocks.effective(DEEP)==clocks.global());
                check(clocks.effective(HOME).clocks().getFirst().totalTicks()==500 && clocks.global().clocks().getFirst().totalTicks()==6000);
                check(clocks.effective(HOME).clocks().getLast().equals(clocks.global().clocks().getLast()));
            }
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("Stock per-realm clock: staged times, ordered packets, shared bank, new realm file and reopen");
    }
}
