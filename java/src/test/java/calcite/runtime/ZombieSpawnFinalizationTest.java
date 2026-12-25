package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import calcite.world.StockZombieSpawn;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class ZombieSpawnFinalizationTest {
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static void check(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    private static final class World implements LiveItemEntities.World {
        public boolean available(ChunkPos p){return true;}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,v,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return 60;}
        public OptionalInt surface(int x,int z){return OptionalInt.of(64);}
        public Optional<String> biome(BlockPos p){return Optional.of("minecraft:plains");}
        public boolean spawnOriginOpen(BlockPos p){return true;}
        public boolean spawnPosition(String t,BlockPos p){return t.equals("minecraft:zombie");}
        public boolean canStand(BlockPos p,double width,double height){return true;}
        public int light(BlockPos p,boolean sky){return 0;}
    }
    private static byte[] equipment(LiveResidentMobs.View v){
        try{return calcite.wire.PlayEquipmentPackets.write(v.entity(),v.equipment());}
        catch(java.io.IOException e){throw new AssertionError(e);}
    }
    static void vectors()throws Exception{
        var digest=MessageDigest.getInstance("SHA-256");var decisions=EnumSet.noneOf(StockZombieSpawn.Rider.class);
        for(boolean halloween:List.of(false,true))for(int seed=0;seed<512;seed++){
            var r=new Random(seed*93811L+1295);Boolean pack=null;
            for(int i=0;i<3;i++){
                var z=StockZombieSpawn.draw(calcite.game.LocalDifficulty.at(calcite.game.LocalDifficulty.Base.EASY,seed*93811L,seed*8100L,calcite.game.LocalDifficulty.moonBrightness(seed&7)),pack,halloween,r);pack=z.baby();decisions.add(z.rider());
                double range=35+35*z.followBonus();
                var row=halloween+" "+seed+" "+i+" "+z.baby()+" "+z.leftHanded()+" "+Double.doubleToRawLongBits(range)+" "+
                        Objects.toString(z.weapon(),"")+" "+Objects.toString(z.head(),"")+" "+r.nextInt()+"\n";
                digest.update(row.getBytes(StandardCharsets.US_ASCII));
            }
        }
        var hash=HexFormat.of().formatHex(digest.digest());check(hash.equals("06e5329256eef7cf9eda73e655196d023aa9a31839b2f6d069764a6227ffcd2c"),hash);
        check(decisions.size()==3,"rider decisions");
    }
    public static void main(String[] args)throws Exception{
        var untouched=new calcite.world.WorldgenRandom.Legacy(42);long raw=untouched.rawSeed();
        try{
            StockZombieSpawn.draw(calcite.game.LocalDifficulty.at(calcite.game.LocalDifficulty.Base.NORMAL,0,0,0),null,false,untouched);
            throw new AssertionError("unsupported Normal finalizer");
        }catch(IllegalArgumentException expected){assert untouched.rawSeed()==raw;}

        vectors();
        var bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");if(bundle==null)StandaloneSkip.missing("stock server bundle");
        var world=new World();var settings=StockSpawnSettings.load(Path.of(bundle));
        var ids=new AtomicInteger();var players=List.of(new Vec3(70,64,0));var ticking=new HashSet<ChunkPos>();
        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)ticking.add(new ChunkPos(x,z));
        CompoundTag infant=null,armed=null;
        for(int seed=0;seed<1200&&(infant==null||armed==null);seed++){
            var dirty=new HashSet<ChunkPos>();var mobs=new LiveResidentMobs(world,ids::incrementAndGet,()->new UUID(17,ids.get()+1),dirty);
            var spawn=new LiveNaturalSpawning(world,mobs,settings);
            spawn.attempt(CENTER,"monster",players,ticking,15,1,new Random(seed),ignored->{},new int[1]);
            for(var pos:dirty)for(var saved:mobs.save(pos)){
                if(new ByteTag((byte)1).equals(saved.children().get("IsBaby")))infant=saved;
                if(saved.children().get("equipment") instanceof CompoundTag eq&&eq.children().containsKey("mainhand"))armed=saved;
            }
        }
        check(infant!=null&&armed!=null,"natural baby and equipped zombie");
        var dir=Files.createTempDirectory("calx-zombie-spawn-");
        try{
            var snapshot=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
            if(snapshot==null)StandaloneSkip.missing("stock registry snapshot");
            var registry=calcite.wire.PinnedVanillaRegistrySnapshot.load(Path.of(snapshot));
            for(var input:List.of(infant,armed)){
                var storage=new ItemEntityAnvil(dir);var at=LiveItemEntities.savedPosition(input.children().get("Pos"));
                var column=ChunkPos.containing(at.x(),at.z());var snap=storage.read(column);
                storage.write(Map.of(column,snap),Map.of(column,List.of(input)),1,()->{});
                var restored=new LiveResidentMobs(world,ids::incrementAndGet,UUID::randomUUID,new HashSet<>());
                var record=new ItemEntityAnvil(dir).read(column).entities().getFirst();
                check(restored.load(record,column),"take ownership");
                var view=restored.views().getFirst();check(view.baby()==input.children().get("IsBaby").equals(new ByteTag((byte)1)),"saved baby");
                var paired=new LiveResidentMobTracker(registry).refresh(List.of(view),List.of(),at,c->true);
                var metadata=calcite.wire.PlayEntityMetadata.read(paired.get(1));
                if(view.baby()){
                    check(metadata.fields().contains(new calcite.wire.PlayEntityMetadata.Field(16,new calcite.wire.PlayEntityMetadata.Flag(true))),"client baby marker");
                    var box=restored.ownerBox(view.uuid());check(box.maxX()-box.minX()==.49F&&box.maxY()-box.minY()==.98F,"baby shape");
                    var rider=new LinkedHashMap<>(record.children());rider.put("Vehicle",new CompoundTag(Map.of()));
                    check(!restored.load(new CompoundTag(rider),column),"mounted baby not a standalone resident");
                }
                if(input==armed)check(!view.equipment().isEmpty()&&paired.stream().anyMatch(wire->
                        Arrays.equals(wire,equipment(view))),"paired weapon from Anvil");
                check(restored.save(column).getFirst().children().get("attributes").equals(input.children().get("attributes")),"permanent bonus retained");
            }
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("3072 native zombie finalizations (zero special), natural baby/weapon and real Anvil reload");
    }
}
