package calcite.plugin;

import calcite.plugin.wasm.ChicoryEndpoint;
import calcite.runtime.PreparedCohortService.TicketedWorld;
import calcite.runtime.TicketedStockLevel;
import calcite.world.PreparedWorldBorder;
import calcite.wire.PlayJoinPackets;
import static calcite.wire.PlayJoinPackets.Difficulty.*;
import java.nio.file.*;
import java.util.*;

public final class ChicoryWorldSettingsFixture {
    private static final String OVER="minecraft:overworld", END="minecraft:the_end";
    private static final byte[] EMPTY=new byte[0];
    private static final long REALM=CalciteV1.Handle.make(3,1,1).raw();
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    private static PreparedWorldBorder border(){return new PreparedWorldBorder(PreparedWorldBorder.Settings.defaults(),29_999_984);}
    public static void run()throws Exception{
        var temp=Files.createTempDirectory("wasm-world-settings");
        var wasm=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/world-settings.hex")).replaceAll("\\s",""));
        var over=border();var end=border();end.setCenter(13,-8);end.drainUpdates();
        var borders=new HashMap<>(Map.of(OVER,over,END,end));
        boolean[] hardcore={false};
        var globalDifficulty=new PlayJoinPackets.DifficultyChange(PEACEFUL,true);
        var times=new ArrayList<Integer>();
        var world=new TicketedWorld(){
            public Optional<PluginClock> pluginClock(String key){return END.equals(key)?Optional.of(times::add):Optional.empty();}
            public Optional<DifficultyPolicy> pluginDifficulty(String key){
                return borders.containsKey(key)?Optional.of(new DifficultyPolicy(hardcore[0],true)):Optional.empty();
            }
            public PreparedWorldBorder border(String key){return borders.get(key);}
            public TicketedStockLevel level(){throw new AssertionError();}
            public void tick(){throw new AssertionError();}
            public void close(){}
        };
        var dir=new CalciteV1WorldView(List.of(new CalciteV1WorldView.Entry(0,CalciteV1.Handle.make(3,0,1).raw(),OVER),
                new CalciteV1WorldView.Entry(1,REALM,END)),Map.of(),null);
        var service=new CalciteV1WorldPlayerServices(world,null);
        try(var data=new CalciteV1DataService(temp,new CalciteV1DataService.Owners(){
            public UUID player(long h){return null;}public String world(long h){return null;}
        });var host=new CalciteV1CohortHost(new CalciteV1EndpointSession.Services(new CalciteV1PermissionService(h->null,null),data,
                new CalciteV1GlobalTaskService(4),null,null,new CalciteV1WorldBlocks(h->null,()->dir),null,null,null,service))){
            for(var id:List.of("reader","writer"))check(host.loadTrusted(id,id.equals("reader")?1:5,1,
                    ChicoryEndpoint.module(id,wasm),0).status()==0);
            host.start(0);
            for(int i=1;i<=3;i++){
                hardcore[0]=i==3;
                var results=host.tick(i,i);
                check(results.size()==2);
                for(var d:results)check(d.status()==(i==1&&d.plugin().equals("writer")?-1:0));
                check(end.pvp(true)==(i==1) && end.spawning(false)==(i!=1));
                check(over.pvp(true)&&!over.spawning(false)&&over.difficulty(globalDifficulty).equals(globalDifficulty));
                check(times.equals(i==1?List.of():List.of(0,Integer.MAX_VALUE)));times.clear();
                var updates=end.drainUpdates();
                check(updates.size()==(i==1?0:2));
                if(i>1){
                    var first=PlayJoinPackets.readDifficulty(updates.getFirst());var last=PlayJoinPackets.readDifficulty(updates.getLast());
                    check(first.equals(new PlayJoinPackets.DifficultyChange(i==2?EASY:HARD,true)));
                    check(last.equals(new PlayJoinPackets.DifficultyChange(i==2?NORMAL:HARD,true)));
                    check(end.difficulty(globalDifficulty).equals(last));
                }else check(!end.hasDifficulty());
                check(over.drainUpdates().isEmpty());
            }
            var global=new CalciteV1.Invocation(CalciteV1.ContextToken.make(CalciteV1.Scope.GLOBAL,false,1,1),5,1);
            var clear=List.of(new CalciteV1HostServices.Argument("handle:world",REALM,EMPTY),
                    new CalciteV1HostServices.Argument("bool",0,EMPTY));
            try(var restricted=service.begin("settings",global,dir,null,null,false)){
                check(restricted.invoke(194,clear).status()==-6);restricted.finish(false);
            }
            try(var vote=service.begin("settings",global,new CalciteV1WorldView(null,Map.of(),
                    new CalciteV1WorldView.Subject(REALM,END)),null,null)){
                check(vote.invoke(193,clear).status()==-6);vote.finish(false);
            }
            try(var quota=service.begin("settings",global,dir,null,null)){
                for(int i=0;i<(8<<20)/304;i++)check(quota.invoke(194,clear).status()==0);
                check(quota.invoke(193,clear).status()==-15 && quota.invoke(195,clear).status()==-15 && quota.invoke(196,clear).status()==-15);quota.finish(false);
            }
            var replacement=border();replacement.setSpawning(true);
            try(var stale=service.begin("settings",global,dir,null,null)){
                check(stale.invoke(194,clear).status()==0);borders.put(END,replacement);stale.finish(true);
            }
            check(end.spawning(false)&&replacement.spawning(false));
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("Chicory realm settings: scoped PvP, spawning, ordered difficulty and clock writes, hardcore, rollback, grants, quota and stale owner passed");
    }
}
