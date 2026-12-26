package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.PlayDiggingBinding;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Native tag-only vegetation shape table, actual live support removal and durable drops. */
public final class StockVegetationSupportOwnerTest {
    private static final String WORLD="minecraft:the_nether";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=state("air"),STONE=state("stone");
    private static final Set<String> DROPS=Set.of("minecraft:oak_sapling","minecraft:poppy","minecraft:azalea",
            "minecraft:wither_rose","minecraft:warped_fungus");
    private record Edit(BlockPos p,int flags){}
    private static int state(String name){return R.blockStates().decode(new StringTag(name.startsWith("minecraft:")?name:"minecraft:"+name));}
    private static BlockPos at(int i){return new BlockPos(COLUMN.x()*16+1+2*(i%7),64,COLUMN.z()*16+1+2*(i/7));}
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static void put(LivePlayWorld world,BlockPos p,int s)throws Exception{
        if(world.state(p).orElseThrow()!=s)check(world.replace(p,s,3).isPresent(),"edit "+p);
    }
    private static void expected(LivePlayWorld world,BlockPos p,int s){
        int got=world.state(p).orElseThrow();check(got==s,"state "+p+": "+R.commandText(got)+" != "+R.commandText(s));
    }
    private static boolean event(List<LiveBlockPublications.Packet> packets,BlockPos pos,int old){
        byte[] wanted=PlayDiggingBinding.levelEvent(2001,pos,old,false);
        return packets.stream().anyMatch(p->Arrays.equals(p.body(),wanted));
    }
    private static int count(LiveItemEntities items,String name){
        int id=StockItemData.id(name);
        return items.views().stream().filter(v->v.stack().item()==id).mapToInt(v->v.stack().count()).sum();
    }
    private static List<String> nativeTable()throws Exception{
        var plants=new ArrayList<String>();var matches=new TreeSet<String>();int tests=0;
        for(int plant=0;plant<R.blockTypeCount();plant++){
            int ps=state(R.blockName(plant));
            boolean covered=LiveVegetationSupport.handles(ps);
            if(covered)plants.add(R.blockName(plant));
            for(int soil=0;soil<R.blockTypeCount();soil++){
                boolean same=LiveVegetationSupport.supportedTypes(plant,soil);
                if(same){check(covered,"non-owner support");matches.add(R.blockName(plant)+"|"+R.blockName(soil));}
                tests++;
            }
        }
        String table=String.join("\n",matches)+"\n";
        check(plants.size()==44&&matches.size()==564,"native owner/admission count "+plants.size()+"/"+matches.size());
        check(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(table.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .equals("6b77351f7f8940cdd6a0ab6ecc1ef4ebdc9347860048d02db5658eca514dd6c1"),"native tag rows digest");
        System.out.println("native class/tag table: "+tests+" total pairs, "+matches.size()+" matching positive pairs; 44 stock owners");
        return List.copyOf(plants);
    }
    private static int support(String plant){
        return switch(plant){
            case "minecraft:dead_bush","minecraft:short_dry_grass","minecraft:tall_dry_grass"->state("blue_terracotta");
            case "minecraft:azalea","minecraft:flowering_azalea"->state("clay");
            case "minecraft:warped_fungus","minecraft:crimson_fungus","minecraft:warped_roots","minecraft:crimson_roots","minecraft:nether_sprouts"->state("soul_soil");
            case "minecraft:wither_rose"->state("netherrack");
            default->state("moss_block");
        };
    }
    private static void fixture(Path region)throws Exception{
        var doc=ChunkNbtDocument.createFull(COLUMN,0);var tags=new LinkedHashMap<>(doc.tag().children());
        tags.put("isLightOn",new ByteTag((byte)1));
        doc=doc.withTag(new CompoundTag(tags)).withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,
                R.blockStates(),new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0)));
        try(var f=AnvilRegionFile.open(region,COLUMN.regionX(),COLUMN.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
    }
    public static void main(String[] args)throws Exception{
        var plants=nativeTable();
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-vegetation-support");
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            var region=Files.createDirectories(root.resolve("dimensions/minecraft/the_nether/region"));
            fixture(region);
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
                            if(System.nanoTime()>stop)throw new AssertionError("held vegetation chunk not arrived");Thread.sleep(1);
                        }
                        var world=owner.liveHooks(WORLD).orElseThrow().world();worldRef[0]=world;
                        var items=owner.liveItems(WORLD).orElseThrow();
                        for(int i=0;i<plants.size();i++){
                            var plant=plants.get(i);var p=at(i);int old=state(plant),soil=support(plant);
                            owner.stockGameRules().set("block_drops",0);
                            put(world,p.offset(0,-1,0),soil);put(world,p,old);
                            published.clear();pubs.drain();
                            var beside=p.offset(0,0,1);
                            put(world,beside,STONE);expected(world,p,old);
                            check(published.equals(List.of(new Edit(beside,3)))&&!event(pubs.drain(),p,old),"valid support survives neighbor change "+plant);
                            int prior=items.views().size();
                            boolean drops=DROPS.contains(plant);owner.stockGameRules().set("block_drops",drops?1:0);
                            published.clear();put(world,p.offset(0,-1,0),STONE);
                            expected(world,p,AIR);
                            check(published.equals(List.of(new Edit(p.offset(0,-1,0),3),new Edit(p,3))),"native support break flags/order "+plant+" "+published);
                            check(event(pubs.drain(),p,old),"native break event "+plant);
                            check(items.views().size()==prior+(drops?1:0),"drop gamerule "+plant);
                            if(drops)check(count(items,plant)==1,"ordinary stock drop "+plant);
                        }
                        check(items.views().size()==DROPS.size(),"actual five dropped entities");
                    }
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(region,COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
                var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                for(int i=0;i<plants.size();i++){
                    var p=at(i);check(palette.get(p.x()&15,p.y()&15,p.z()&15)==AIR,"cold removed "+plants.get(i));
                }
            }
            var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/the_nether/entities")).read(COLUMN);
            check(entities.entities().size()==DROPS.size(),"physical five stock drops");
            System.out.println("44 stock vegetation shape changes: 44 preservation, 44 native flags3 break publications, 44 events, 5 dropped items, 39 suppressed, physical Anvil and entities");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
