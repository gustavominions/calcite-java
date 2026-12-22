package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.StockFarmSpawn;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class FarmSpawnFinalizationTest {
    public static void main(String[] args)throws Exception {
        var digest=MessageDigest.getInstance("SHA-256");int n=0;
        var biomes=List.of("minecraft:plains","minecraft:savanna","minecraft:taiga");
        var variants=List.of("minecraft:cold","minecraft:temperate","minecraft:warm");
        for(String kind:List.of("cow","pig","chicken","sheep","mooshroom")){
            var sounds=switch(kind){
                case "cow" -> List.of("minecraft:classic","minecraft:moody");
                case "pig" -> List.of("minecraft:big","minecraft:classic","minecraft:mini");
                default -> List.of("minecraft:classic","minecraft:picky");
            };
            for(int i=0;i<3;i++)for(int seed=0;seed<64;seed++){
                var rng=new Random(seed*93811L+1295);
                for(int member=0;member<4;member++){
                    var farm=StockFarmSpawn.draw("minecraft:"+kind,biomes.get(i),member,rng);
                    String row=kind+" "+i+" "+seed+" "+member+" "+(farm.variant()==null?-1:variants.indexOf(farm.variant()))+
                            " "+(farm.sound()==null?-1:sounds.indexOf(farm.sound()))+" "+farm.color()+" "+farm.baby()+" "+farm.leftHanded()+
                            " "+Double.doubleToRawLongBits(16+16*farm.followBonus())+" "+rng.nextInt()+"\n";
                    digest.update(row.getBytes(StandardCharsets.US_ASCII));n++;
                }
            }
        }
        String checksum=HexFormat.of().formatHex(digest.digest());
        if(!checksum.equals("9e1002044c227dead6a5090d18f9944a24eec0485f913ff6dcc162c39f8fa890"))
            throw new AssertionError(n+" stock farm outputs vs Calx: "+checksum);
        // The stock pink override is the last (not the first) draw of 500.
        for(var biome:biomes){
            var rng=new Random(){int draws;public int nextInt(int bound){return draws++==0?18:499;}};
            if(StockFarmSpawn.draw("minecraft:sheep",biome,0,rng).color()!=6)throw new AssertionError("pink "+biome);
        }
        var bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(bundle==null)StandaloneSkip.missing("stock server bundle");
        livePack(StockSpawnSettings.load(Path.of(bundle)));
        System.out.println(n+" native farm finalizations including next RNG draw, and live spawn/save/reload");
    }

    private static final class World implements LiveItemEntities.World {
        public boolean available(ChunkPos at){return true;}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,v,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return 60;}
        public OptionalInt surface(int x,int z){return OptionalInt.of(64);}
        public Optional<String> biome(BlockPos p){return Optional.of("minecraft:savanna");}
        public boolean spawnOriginOpen(BlockPos p){return true;}
        public boolean spawnPosition(String type,BlockPos at){return true;}
        public boolean canStand(BlockPos at,double width,double height){return true;}
        public boolean grassBelow(BlockPos p){return true;}
    }
    private static void livePack(StockSpawnSettings settings)throws Exception{
        var world=new World();var ids=new AtomicInteger();Set<ChunkPos> dirty=new HashSet<>();
        var center=new ChunkPos(0,0);var active=new HashSet<ChunkPos>();
        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)active.add(new ChunkPos(x,z));
        var mobs=new LiveResidentMobs(world,ids::incrementAndGet,()->new UUID(77,ids.get()+1),dirty);
        var picker=new LiveNaturalSpawning(world,mobs,settings);
        var players=List.of(new Vec3(70,64,0));
        for(int seed=0;seed<24;seed++){
            picker.attempt(center,"creature",players,active,0,1,new Random(seed),ignored->{},new int[1]);
        }
        boolean named=false,nonClassic=false;int count=0;
        var restored=new LiveResidentMobs(world,ids::incrementAndGet,UUID::randomUUID,new HashSet<>());
        for(var p:dirty)for(var entity:mobs.save(p)){
            var tags=entity.children();
            if(tags.get("variant") instanceof StringTag variant){
                if(!variant.value().equals("minecraft:warm"))throw new AssertionError("fresh savanna coat: "+variant);
                named=true;
                if(!((StringTag)tags.get("sound_variant")).value().equals("minecraft:classic"))nonClassic=true;
            }
            var attrs=(ListTag)tags.get("attributes");var follow=(CompoundTag)attrs.elements().getFirst();
            if(!new StringTag("minecraft:follow_range").equals(follow.children().get("id")))throw new AssertionError("follow range");
            var mod=(CompoundTag)((ListTag)follow.children().get("modifiers")).elements().getFirst();
            if(!new StringTag("minecraft:random_spawn_bonus").equals(mod.children().get("id"))
                    ||!(tags.get("LeftHanded") instanceof ByteTag)||!restored.load(entity,p))throw new AssertionError("spawn reload");
            count++;
        }
        if(count==0||!named||!nonClassic||restored.views().size()!=count)throw new AssertionError("no live warm coat/sound or lost resident");
        for(var view:restored.views())if(view.appearance()!=null&&!view.appearance().variant().equals("minecraft:warm"))
            throw new AssertionError("client metadata lost coat after reload");
    }
}
