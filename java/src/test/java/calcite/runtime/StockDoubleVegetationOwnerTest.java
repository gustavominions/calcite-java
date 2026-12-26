package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.game.PlayDiggingBinding;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Real held stock double plants, support/half checks and ordinary destruction. */
public final class StockDoubleVegetationOwnerTest {
    private static final String WORLD="minecraft:the_nether";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=state("air"),STONE=state("stone"),MOSS=state("moss_block");
    private static final List<String> PLANTS=List.of("sunflower","lilac","rose_bush","peony","tall_grass","large_fern","pitcher_plant");
    private static final Set<String> DROPS=Set.of("sunflower","lilac","rose_bush","peony","pitcher_plant");
    private static final BlockPos ORPHAN_LOWER=at(14,6),ORPHAN_UPPER=at(2,10),UPPER_REMOVED=at(6,10),
            CROSS=at(10,10).offset(0,-5,0);
    private record Edit(BlockPos p,int flags){}
    private static int state(String name,String... props){
        var p=new HashMap<String,Tag>();for(int i=0;i<props.length;i+=2)p.put(props[i],new StringTag(props[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(p))));
    }
    private static int half(String name,boolean lower){return state(name,"half",lower?"lower":"upper");}
    private static BlockPos at(int x,int z){return new BlockPos(COLUMN.x()*16+x,68,COLUMN.z()*16+z);}
    private static BlockPos plantAt(int i){return at(2+4*(i%4),2+4*(i/4));}
    private static BlockPos up(BlockPos p){return p.offset(0,1,0);}
    private static BlockPos down(BlockPos p){return p.offset(0,-1,0);}
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static void put(LivePlayWorld world,BlockPos p,int s)throws Exception{
        if(world.state(p).orElseThrow()!=s)check(world.replace(p,s,3).isPresent(),"edit "+p);
    }
    private static void expected(LivePlayWorld world,BlockPos p,int s){
        int got=world.state(p).orElseThrow();check(got==s,"state "+p+": "+R.commandText(got)+" != "+R.commandText(s));
    }
    private static long events(List<LiveBlockPublications.Packet> packets,BlockPos pos,int old){
        byte[] wanted=PlayDiggingBinding.levelEvent(2001,pos,old,false);
        return packets.stream().filter(p->Arrays.equals(p.body(),wanted)).count();
    }
    private static void nativeMatrix()throws Exception{
        int[] ids={AIR,half("sunflower",true),half("sunflower",false),half("lilac",true),half("lilac",false),MOSS,STONE};
        var data=new StringBuilder();int count=0;
        for(int state=1;state<=4;state++)for(var dir:Direction.values())for(int neighbor=0;neighbor<7;neighbor++)for(int soil=0;soil<7;soil++){
            int below=ids[soil];
            boolean invalid=LiveDoubleVegetation.invalid(ids[state],dir,ids[neighbor],()->below);
            data.append(state).append('|').append(dir.ordinal()).append('|').append(neighbor).append('|').append(soil).append('|').append(invalid?0:state).append('\n');
            count++;
        }
        check(count==1176&&HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .equals("b4b78d3ee457649f0b22ed11f34dd4d6ee6f3f63ea945114d8595429d5e0822e"),"exact native shape table");
        check(LiveDoubleVegetation.invalid(ids[1],Direction.UP,AIR,()->{throw new AssertionError("native counterpart refusal must precede read");}),"wrong counterpart refused");
        check(!LiveDoubleVegetation.invalid(ids[1],Direction.UP,ids[2],()->-1),"unknown support is not judged absent");
        int owners=0;for(int s=0;s<R.blockStates().size();s++)if(LiveDoubleVegetation.handles(s))owners++;
        check(owners==14,"only stock 14 dry halves");
        System.out.println("stock double vegetation: 1176 exact native matrix rows, 14 dry states");
    }
    private static Map<BlockPos,Integer> initial(){
        var map=new HashMap<BlockPos,Integer>();
        for(int i=0;i<PLANTS.size();i++)pair(map,plantAt(i),PLANTS.get(i));
        pair(map,UPPER_REMOVED,"peony");pair(map,CROSS,"pitcher_plant");
        map.put(ORPHAN_LOWER,half("sunflower",true));map.put(down(ORPHAN_LOWER),MOSS);
        map.put(ORPHAN_UPPER,half("lilac",false));map.put(down(ORPHAN_UPPER),STONE);
        return map;
    }
    private static void pair(Map<BlockPos,Integer> map,BlockPos pos,String name){
        map.put(down(pos),MOSS);map.put(pos,half(name,true));map.put(up(pos),half(name,false));
    }
    private static void fixture(Path region)throws Exception{
        var doc=ChunkNbtDocument.createFull(COLUMN,0);var tags=new LinkedHashMap<>(doc.tag().children());
        tags.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(tags));
        for(int y:new int[]{3,4}){
            var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
            for(var row:initial().entrySet()){
                var p=row.getKey();if(p.y()>>4==y)palette.set(p.x()&15,p.y()&15,p.z()&15,row.getValue());
            }
            doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
        }
        try(var f=AnvilRegionFile.open(region,COLUMN.regionX(),COLUMN.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
    }
    public static void main(String[] args)throws Exception{
        nativeMatrix();
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-double-vegetation");
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            var region=Files.createDirectories(root.resolve("dimensions/minecraft/the_nether/region"));fixture(region);
            try(var save=SavedWorldStart.open(root)){
                var pubs=new LiveBlockPublications();var published=new ArrayList<Edit>();var worldRef=new LivePlayWorld[1];
                var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(
                        Path.class,PinnedVanillaRegistrySnapshot.class,LiveBlockPublications.class,
                        java.util.function.BiConsumer.class,java.util.function.BooleanSupplier.class,boolean.class);
                ctor.setAccessible(true);
                var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,pubs,
                        (java.util.function.BiConsumer<String,LiveChunkEditor.Edit>)(dim,edit)->{
                            if(edit.block()!=null&&worldRef[0]!=null){var p=calcite.world.BlockPos.unpack(edit.block().packedPosition());published.add(new Edit(new BlockPos(p.x(),p.y(),p.z()),worldRef[0].updateFlags()));}
                        },(java.util.function.BooleanSupplier)()->true,true);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(new AtomicInteger()::incrementAndGet);var level=owner.level(WORLD);
                    try(var hold=level.holdSpawn(COLUMN)){
                        long stop=System.nanoTime()+30_000_000_000L;
                        while(!level.available(COLUMN)){
                            level.settleBetweenTicks();level.startWork(COLUMN,true);level.startWork(COLUMN,false);
                            if(System.nanoTime()>stop)throw new AssertionError("held double vegetation chunk not arrived");Thread.sleep(1);
                        }
                        var world=owner.liveHooks(WORLD).orElseThrow().world();worldRef[0]=world;
                        var items=owner.liveItems(WORLD).orElseThrow();
                        int dropped=0;
                        for(int i=0;i<PLANTS.size();i++){
                            String name=PLANTS.get(i);var p=plantAt(i);int lower=half(name,true),upper=half(name,false);
                            expected(world,p,lower);expected(world,up(p),upper);
                            owner.stockGameRules().set("block_drops",DROPS.contains(name)?1:0);
                            pubs.drain();published.clear();
                            var side=p.offset(1,0,0);put(world,side,STONE);
                            expected(world,p,lower);expected(world,up(p),upper);
                            check(published.equals(List.of(new Edit(side,3))),"intact pair remains "+name);
                            published.clear();put(world,down(p),STONE);
                            expected(world,p,AIR);expected(world,up(p),AIR);
                            check(published.equals(List.of(new Edit(down(p),3),new Edit(p,3),new Edit(up(p),3))),"native pair flags/order "+name+" "+published);
                            var effects=pubs.drain();check(events(effects,p,lower)==1&&events(effects,up(p),upper)==1,"two exact break receipts "+name);
                            if(DROPS.contains(name))dropped++;
                            check(items.views().size()==dropped,"lower-only or suppressed drops "+name);
                        }
                        owner.stockGameRules().set("block_drops",0);pubs.drain();
                        var side=ORPHAN_LOWER.offset(1,0,0);put(world,side,STONE);
                        expected(world,ORPHAN_LOWER,half("sunflower",true));
                        check(events(pubs.drain(),ORPHAN_LOWER,half("sunflower",true))==0,"orphan lower survives lateral shape");
                        put(world,up(ORPHAN_LOWER),STONE);expected(world,ORPHAN_LOWER,AIR);
                        check(events(pubs.drain(),ORPHAN_LOWER,half("sunflower",true))==1,"counterpart-facing notify breaks orphan lower");
                        put(world,ORPHAN_UPPER.offset(1,0,0),STONE);expected(world,ORPHAN_UPPER,AIR);
                        check(events(pubs.drain(),ORPHAN_UPPER,half("lilac",false))==1,"orphan upper ordinary support refusal");
                        owner.stockGameRules().set("block_drops",1);published.clear();
                        put(world,up(UPPER_REMOVED),AIR);expected(world,UPPER_REMOVED,AIR);
                        check(published.equals(List.of(new Edit(up(UPPER_REMOVED),3),new Edit(UPPER_REMOVED,3))),"counterpart upper removed then lower cascade");
                        check(events(pubs.drain(),UPPER_REMOVED,half("peony",true))==1,"natural lower event");
                        check(items.views().size()==++dropped,"lower-only peony drop");
                        owner.stockGameRules().set("block_drops",0);published.clear();
                        put(world,down(CROSS),STONE);expected(world,CROSS,AIR);expected(world,up(CROSS),AIR);
                        check(published.equals(List.of(new Edit(down(CROSS),3),new Edit(CROSS,3),new Edit(up(CROSS),3))),"cross section pair");
                        var effects=pubs.drain();check(events(effects,CROSS,half("pitcher_plant",true))==1&&events(effects,up(CROSS),half("pitcher_plant",false))==1,"cross section break receipts");
                        check(items.views().size()==6,"no repeated or suppressed drops");
                    }
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(region,COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
                for(var row:initial().entrySet())if(LiveDoubleVegetation.handles(row.getValue())){
                    var p=row.getKey();
                    var palette=doc.section(p.y()>>4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                    check(palette.get(p.x()&15,p.y()&15,p.z()&15)==AIR,"cold double vegetation removed "+p);
                }
            }
            var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/the_nether/entities")).read(COLUMN);
            check(entities.entities().size()==6,"physical six valid stock item drops");
            System.out.println("seven dry double vegetation types: seven intact pairs, fourteen support breaks, two orphan checks, one upper removed cascade, cross-section pair, 19 exact natural break receipts, six cold drops");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
