package calcite.runtime;

import calcite.LocatorStockWorldFixture;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Native execute-as/store ordering on actual resident identities. */
public final class StockResidentScoreStoreOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static UUID id(int n){return new UUID(1789,n+1);}
    private static ListTag vector(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag pig(int n,int x){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:pig"),"UUID",LiveItemEntities.uuidTag(id(n)),
                "Pos",vector(x,80,8),"Motion",vector(0,0,0),"Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))),
                "Health",new FloatTag(10),"NoAI",new ByteTag((byte)1),"NoGravity",new ByteTag((byte)1),
                "Tags",new ListTag(8,List.of(new StringTag("m"),new StringTag("n"+n)))));
    }
    private static CompoundTag objective(String name){return new CompoundTag(Map.of("Name",new StringTag(name),"DisplayName",new StringTag(name)));}
    private static int score(CompoundTag root,String holder,String objective){
        var rows=(ListTag)((CompoundTag)root.children().get("data")).children().get("PlayerScores");
        for(var raw:rows.elements()){
            var row=((CompoundTag)raw).children();
            if(new StringTag(holder).equals(row.get("Name"))&&new StringTag(objective).equals(row.get("Objective")))
                return row.get("Score") instanceof IntTag n?n.value():0;
        }
        return Integer.MIN_VALUE;
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-resident-execute-store");var root=temp.resolve("world");
        var rows=List.of(pig(0,3),pig(1,1),pig(2,2),pig(3,1),pig(4,3),pig(5,2));
        var extra=List.of(pig(6,17));
        var cases=new LinkedHashMap<String,List<Integer>>();
        cases.put("arrival",List.of(0,1,2,3,4,5));cases.put("nearest",List.of(1,3,2,5,0,4));
        cases.put("furthest",List.of(0,4,2,5,1,3));cases.put("limited",List.of(1,3,2));cases.put("box",List.of(0,1,2,3,4,5,6));
        try{
            StockWorldInitializer.createFlat(root,assets,42);
            var disk=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities"));
            var center=new ChunkPos(0,0);var east=new ChunkPos(1,0);
            disk.initializeIfAbsent(center,rows,0,()->{});disk.initializeIfAbsent(east,extra,0,()->{});
            var boardData=new CompoundTag(Map.of("Objectives",new ListTag(10,java.util.stream.Stream.concat(cases.keySet().stream(),java.util.stream.Stream.of("success")).map(n->(Tag)objective(n)).toList()),"DisplaySlots",new CompoundTag(Map.of("sidebar",new StringTag("arrival")))));
            var file=StockCommandFiles.directory(root).resolve("scoreboard.dat");StockCommandFiles.write(file,StockCommandFiles.root(boardData));
            try(var save=SavedWorldStart.open(root)){
                save.registry(registry);var board=StockScoreboardCommands.open(save);
                try(var owner=LocatorStockWorldFixture.factory(assets,registry,new LiveBlockPublications(),new TickRate()).open(save)){
                    owner.bindEntityIds(new StockEntityIds(),12345L);
                    var level=owner.level(DIM);var holds=new ArrayList<AutoCloseable>();
                    try{
                        for(int x=-1;x<=2;x++)for(int z=-1;z<=1;z++)holds.add(level.holdSpawn(new ChunkPos(x,z)));
                        for(int x=-1;x<=2;x++)for(int z=-1;z<=1;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));
                        var items=owner.liveItems(DIM).orElseThrow();
                        // Explicit native column admission order for this fixture.
                        items.activate(center);items.activate(east);
                        for(var at:TicketedStockWorld.publishedFullEntityCut(level))items.activate(at);
                        var source=StockLocalCommandInputTest.player(new Vec3(0,80,8),0,0);
                        StockExecuteCommand.Dispatcher no=(command,player,players)->{throw new AssertionError("unowned dispatch");};
                        var published=new ArrayList<byte[]>();
                        var access=new PreparedCohortService.CommandAccess(){
                            public boolean give(List<UUID> p,ScalarItemStacks.Stack item,int count){throw new AssertionError();}
                            public void broadcast(List<byte[]> packets){published.addAll(packets);}
                        };
                        for(var row:cases.entrySet()){
                            String selector=switch(row.getKey()){
                                case "arrival"->"tag=!n6";
                                case "nearest"->"tag=!n6,sort=nearest";
                                case "furthest"->"tag=!n6,sort=furthest";
                                case "limited"->"tag=!n6,sort=nearest,limit=3";
                                default->"x=0,y=80,z=8,dx=20,dy=1,dz=0";
                            };
                            String name=row.getKey();String command="execute positioned 0.0 80.0 8.0 as @e[type=pig,"+selector+"] store result score @s "+name+" run scoreboard players add #n "+name+" 1";
                            var result=StockExecuteCommand.execute(command,2,true,source,List.of(source),owner,access,null,board,no);
                            if(result.isEmpty())throw new AssertionError(command);
                            eq(result.orElseThrow().size(),row.getValue().size());
                            if(name.equals("arrival")){
                                eq(published.size(),2*row.getValue().size());
                                for(int i=0;i<row.getValue().size();i++){
                                    var add=(PlayScoreboardPackets.SetScore)PlayScoreboardPackets.decode(published.get(2*i));
                                    var store=(PlayScoreboardPackets.SetScore)PlayScoreboardPackets.decode(published.get(2*i+1));
                                    eq(add.holder(),"#n");eq(add.objective(),name);eq(add.score(),i+1);
                                    eq(store.holder(),id(row.getValue().get(i)).toString());eq(store.objective(),name);eq(store.score(),i+1);
                                }
                            }else eq(published,List.of());
                            published.clear();
                            for(int i=0;i<row.getValue().size();i++){
                                int n=row.getValue().get(i),value=i+1;
                                var f=new StockResidentScoreFilter(null,false,Map.of(name,new StockResidentScoreFilter.Range(value,value)));
                                eq(board.residentSelectorFilter(f).test(id(n)),true);
                            }
                        }
                        String single="execute as @e[type=pig,tag=n0] store success score @s success run scoreboard players add #n success 0";
                        eq(StockExecuteCommand.execute(single,2,false,source,List.of(source),owner,access,null,board,no),Optional.of(List.of()));
                        eq(board.residentSelectorFilter(new StockResidentScoreFilter(null,false,Map.of("success",new StockResidentScoreFilter.Range(1,1)))).test(id(0)),true);
                        String unproved="execute as @e[type=pig] store result score @s success run scoreboard players add #n success 1";
                        eq(StockExecuteCommand.execute(unproved,2,true,source,List.of(source),owner,access,null,board,no),Optional.empty());
                        eq(StockExecuteCommand.execute(single,1,true,source,List.of(source),owner,access,null,board,no),Optional.empty());
                        eq(StockExecuteCommand.execute("execute as @e[type=pig] run say no",2,true,source,List.of(source),owner,access,null,board,no),Optional.empty());
                    }finally{for(var h:holds)h.close();}
                }
            }
            var physical=StockCommandFiles.read(file);
            for(var row:cases.entrySet()){
                eq(score(physical,"#n",row.getKey()),row.getValue().size());
                for(int i=0;i<row.getValue().size();i++)eq(score(physical,id(row.getValue().get(i)).toString(),row.getKey()),i+1);
            }
            eq(score(physical,"#n","success"),0);eq(score(physical,id(0).toString(),"success"),1);
            eq(disk.read(center).entities(),rows);eq(disk.read(east).entities(),extra);
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
