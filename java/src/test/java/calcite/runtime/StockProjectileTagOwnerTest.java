package calcite.runtime;

import calcite.LocatorStockWorldFixture;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Mixed projectile tags on a real stock prepared owner and physical sidecars;
 * unadmitted matching types refuse rather than representing zero. */
public final class StockProjectileTagOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static ListTag vector(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag row(String type,int id,double x,String tag){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+type));f.put("UUID",LiveItemEntities.uuidTag(new UUID(1789,id)));
        f.put("Pos",vector(x,80,8));f.put("Motion",vector(0,0,0));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Tags",new ListTag(8,List.of(new StringTag(tag))));
        if(type.equals("small_fireball"))f.put("acceleration_power",new DoubleTag(.1));
        if(type.equals("snowball"))f.put("Item",new CompoundTag(Map.of("id",new StringTag("minecraft:snowball"),"count",new IntTag(1))));
        return new CompoundTag(f);
    }
    private static int count(List<byte[]> packets)throws Exception{
        eq(packets.size(),1);var tag=(CompoundTag)PlayChatPresentation.decodeSystem(packets.getFirst()).content();
        eq(tag.children().get("translate"),new StringTag("commands.execute.conditional.pass_count"));
        var arg=((ListTag)tag.children().get("with")).elements().getFirst();
        if(arg instanceof IntTag n)return n.value();throw new AssertionError(arg);
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        eq(StockProjectileTypeTags.members(registry,"minecraft:impact_projectiles").size(),13);
        eq(StockProjectileTypeTags.members(registry,"minecraft:arrows"),Set.of("minecraft:arrow","minecraft:spectral_arrow"));
        var temp=Files.createTempDirectory("stock-projectile-tag");var root=temp.resolve("world");
        var first=List.of(row("small_fireball",1,8.5,"one"),row("small_fireball",2,10.5,"two"),
                row("snowball",3,9.5,"one"));
        var unknown=new ArrayList<>(first);unknown.add(row("spectral_arrow",4,9.5,"one"));
        try{
            StockWorldInitializer.createFlat(root,assets,42);
            var disk=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities"));
            disk.initializeIfAbsent(CENTER,first,0,()->{});
            for(int cold=0;cold<2;cold++){
                if(cold==1)disk.write(Map.of(CENTER,disk.read(CENTER)),Map.of(CENTER,unknown),0,()->{});
                try(var save=SavedWorldStart.open(root)){
                    save.registry(registry);var pubs=new LiveBlockPublications();
                    try(var owner=LocatorStockWorldFixture.factory(assets,registry,pubs,new TickRate()).open(save)){
                        owner.bindEntityIds(new AtomicInteger()::incrementAndGet);
                        var level=owner.level(DIM);var holds=new ArrayList<AutoCloseable>();
                        try{
                            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)holds.add(level.holdSpawn(new ChunkPos(x,z)));
                            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));
                            var items=owner.liveItems(DIM).orElseThrow();
                            for(var at:TicketedStockWorld.publishedFullEntityCut(level))items.activate(at);
                            var source=StockLocalCommandInputTest.player(new Vec3(8.25,80,8.75),0,0);
                            StockExecuteCommand.Dispatcher no=(command,player,players)->{throw new AssertionError("new execution target");};
                            eq(count(StockExecuteCommand.execute("execute if entity @e[type=small_fireball]",2,true,source,List.of(source),owner,no).orElseThrow()),2);
                            String tag="execute if entity @e[type=#minecraft:impact_projectiles,tag=one]";
                            var all=StockExecuteCommand.execute(tag,2,true,source,List.of(source),owner,no);
                            if(cold==0){
                                eq(count(all.orElseThrow()),2);
                                eq(count(StockExecuteCommand.execute("execute if entity @e[type=#impact_projectiles,distance=..1]",2,true,source,List.of(source),owner,no).orElseThrow()),1);
                                eq(count(StockExecuteCommand.execute("execute if entity @e[type=#impact_projectiles,sort=nearest,limit=1]",2,true,source,List.of(source),owner,no).orElseThrow()),1);
                            }else{
                                eq(all,Optional.empty());
                                eq(StockExecuteCommand.execute("execute unless entity @e[type=#arrows] run say no",2,true,source,List.of(source),owner,no),Optional.empty());
                            }
                            eq(StockExecuteCommand.execute(tag,1,true,source,List.of(source),owner,no),Optional.empty());
                            eq(StockExecuteCommand.execute("execute as @e[type=#impact_projectiles] run say no",2,true,source,List.of(source),owner,no),Optional.empty());
                        }finally{for(var h:holds)h.close();}
                    }
                }
                eq(disk.read(CENTER).entities(),cold==0?first:unknown);
            }
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
