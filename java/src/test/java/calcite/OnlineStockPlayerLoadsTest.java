package calcite;

import calcite.config.*;
import calcite.runtime.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Native D1094 player load budget reaches the physical world's actual ticket owner. */
public final class OnlineStockPlayerLoadsTest {
    private static final ChunkPos CENTER=new ChunkPos(64,64);
    static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    static StockSchedulingSettings settings(String raw){
        return StockSchedulingSettings.load(OrderedProperties.parse(raw),3,false);
    }
    static Object field(Object owner,String name)throws Exception{
        var f=owner.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(owner);
    }
    static Object call(Object owner,String name,Class<?>[] types,Object... args)throws Exception{
        var m=owner.getClass().getDeclaredMethod(name,types);m.setAccessible(true);return m.invoke(owner,args);
    }
    static List<?> executing(TicketedStockLevel level)throws Exception{
        return (List<?>)call(field(level,"graph"),"executingChunks",new Class<?>[0]);
    }
    public static void main(String[] args)throws Exception{
        check(settings("").playerLoads()==256,"native default");
        check(settings("player-chunk-loads=-2").playerLoads()==1,"native min");
        check(settings("player-chunk-loads=5000").playerLoads()==1024,"native max");
        check(settings("player-chunk-loads=no").playerLoads()==256,"native invalid fallback");
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(path==null){calcite.test.StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(path),tmp=Files.createTempDirectory("player-loads-owner");
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        try{
            byte[] slow=trial(tmp.resolve("limited"),assets,registry,1);
            byte[] normal=trial(tmp.resolve("native"),assets,registry,256);
            check(Arrays.equals(slow,normal),"physical stock center/halo differ under player ticket budgets");
            System.out.println("actual player-distance owner limited/default ticket admission, 9 cold FULL documents exact "+
                    HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(normal)));
        }finally{try(var files=Files.walk(tmp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
    static byte[] trial(Path root,Path assets,PinnedVanillaRegistrySnapshot registry,int maximum)throws Exception{
        StockWorldInitializer.createFlat(root,assets,42);
        try(var save=SavedWorldStart.open(root)){
            var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(where,edit)->{},()->false,true,false,dim->501L);
            factory.stockScheduling(settings("parallel-regions=false\nchunk-workers=2"+(maximum==1?"\nplayer-chunk-loads=1":"")));
            try(var owner=factory.open(save)){
                owner.bindEntityIds(StockProductionConstructorFixture.allocator(),12345L);owner.bindFunctionRunner(ignored->{});
                var level=owner.level();
                // This is the real private spawn/respawn player-distance route, no simulated network admission.
                try(var hold=(AutoCloseable)call(level,"holdSpawn",new Class<?>[]{ChunkPos.class},CENTER)){
                    owner.settleBeforeGlobalPhase();
                    int first=executing(level).size();
                    check(maximum==1?first==1:first>4&&first<=maximum,"actual native ticket dispatcher ignored "+maximum+", admitted "+first);
                    var wanted=new ArrayList<ChunkPos>();
                    for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++)wanted.add(new ChunkPos(CENTER.x()+x,CENTER.z()+z));
                    for(int turn=0;turn<2500&&!wanted.stream().allMatch(level::fullResident);turn++){
                        owner.tick();owner.settleBeforeGlobalPhase();Thread.sleep(2);
                        check(executing(level).size()<=maximum,"player ticket cap exceeded");
                    }
                    check(wanted.stream().allMatch(level::fullResident),"actual held center/halo did not become FULL");
                    System.out.println("player load budget "+maximum+": "+first+" actual initial throttle slots");
                }
                owner.settleBeforeGlobalPhase();
            }
        }
        var result=new java.io.ByteArrayOutputStream();
        Path folder=root.resolve("dimensions/minecraft/overworld/region");
        for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++){
            var at=new ChunkPos(CENTER.x()+x,CENTER.z()+z);
            try(var region=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),false)){
                var d=ChunkNbtDocument.read(region.read(at).orElseThrow());
                check(d.tag().children().get("isLightOn").equals(new calcite.wire.NbtCodec.ByteTag((byte)1)),"cold unlit FULL "+at);
                result.write(d.bytes());
            }
        }
        return result.toByteArray();
    }
}
