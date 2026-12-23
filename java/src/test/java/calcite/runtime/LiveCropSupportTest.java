package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.PlayDiggingBinding;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class LiveCropSupportTest {
    private static final String WORLD="minecraft:the_nether";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=state("air"),STONE=state("stone"),DIRT=state("dirt"),
            FARMLAND=state("farmland"),GLOW=state("glowstone"),SOUL_SAND=state("soul_sand"),
            MELON=state("melon"),PUMPKIN=state("pumpkin"),RIPE_MELON=property("melon_stem","age","7"),
            RIPE_PUMPKIN=property("pumpkin_stem","age","7"),WHEAT=property("wheat","age","7"),WART=state("nether_wart");
    private static final BlockPos STEM=at(2,4),BAD_STEM=at(11,4),WHEAT_AT=at(2,8),WART_AT=at(13,8);
    private record Edit(BlockPos pos,int flags){}
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static int property(String name,String key,String value){return R.blockStates().decode(new CompoundTag(Map.of(
            "id",new StringTag("minecraft:"+name),"properties",new CompoundTag(Map.of(key,new StringTag(value))))));}
    private static BlockPos at(int x,int z){return new BlockPos(COLUMN.x()*16+x,64,COLUMN.z()*16+z);}
    private static void check(boolean ok,String s){if(!ok)throw new AssertionError(s);}
    private static void put(LivePlayWorld world,BlockPos p,int s)throws Exception{
        if(world.state(p).orElseThrow()!=s)check(world.replace(p,s,3).isPresent(),"place "+p);
    }
    private static void expected(LivePlayWorld w,BlockPos p,int s){
        check(w.state(p).orElseThrow()==s,"state "+p+" "+R.commandText(w.state(p).orElseThrow()));
    }
    private static boolean event(List<LiveBlockPublications.Packet> packets,BlockPos pos,int state){
        byte[] wanted=PlayDiggingBinding.levelEvent(2001,pos,state,false);
        return packets.stream().anyMatch(p->Arrays.equals(p.body(),wanted));
    }
    private static int count(LiveItemEntities items,String item){
        int id=StockItemData.id("minecraft:"+item);
        return items.views().stream().filter(v->v.stack().item()==id).mapToInt(v->v.stack().count()).sum();
    }
    private static void fixture(Path region)throws Exception{
        var doc=ChunkNbtDocument.createFull(COLUMN,0);var tags=new LinkedHashMap<>(doc.tag().children());
        tags.put("isLightOn",new ByteTag((byte)1));
        doc=doc.withTag(new CompoundTag(tags)).withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,
                R.blockStates(),new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0)));
        try(var f=AnvilRegionFile.open(region,COLUMN.regionX(),COLUMN.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
    }
    private static BlockPos light(TicketedStockLevel level,LivePlayWorld world,BlockPos p,int wanted)throws Exception{
        for(int d=1;d<=9;d++){
            var source=p.offset(d,0,0);check(world.state(source).orElseThrow()==AIR,"light fixture air");
            put(world,source,GLOW);
            if(level.light(p,false)==wanted)return source;
            put(world,source,AIR);
        }
        throw new AssertionError("cannot get exact light "+wanted);
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-crop-support");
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
                            if(System.nanoTime()>stop)throw new AssertionError("held crop chunk not arrived");Thread.sleep(1);
                        }
                        var world=owner.liveHooks(WORLD).orElseThrow().world();worldRef[0]=world;
                        var items=owner.liveItems(WORLD).orElseThrow();
                        check(!world.hasSky()&&level.light(STEM,false)<8,"dark stem fixture");
                        int attached=property("attached_melon_stem","facing","east");
                        put(world,STEM.offset(0,-1,0),FARMLAND);put(world,STEM.offset(1,0,0),MELON);put(world,STEM,attached);
                        put(world,STEM.offset(-1,0,0),STONE);expected(world,STEM,attached);
                        published.clear();put(world,STEM.offset(1,0,0),AIR);expected(world,STEM,RIPE_MELON);
                        check(published.equals(List.of(new Edit(STEM.offset(1,0,0),3),new Edit(STEM,2))),"native facing detach order/flags "+published);
                        // A malformed saved stem with invalid support still performs
                        // its facing-loss branch first, then a later ordinary survival check destroys it.
                        int bad=property("attached_pumpkin_stem","facing","north");
                        put(world,BAD_STEM.offset(0,-1,0),DIRT);put(world,BAD_STEM.offset(0,0,-1),PUMPKIN);put(world,BAD_STEM,bad);
                        published.clear();put(world,BAD_STEM.offset(0,0,-1),AIR);expected(world,BAD_STEM,RIPE_PUMPKIN);
                        check(published.equals(List.of(new Edit(BAD_STEM.offset(0,0,-1),3),new Edit(BAD_STEM,2))),"facing branch before bad soil check");
                        owner.stockGameRules().set("block_drops",0);pubs.drain();
                        put(world,BAD_STEM.offset(1,0,0),STONE);expected(world,BAD_STEM,AIR);
                        check(event(pubs.drain(),BAD_STEM,RIPE_PUMPKIN)&&count(items,"pumpkin_seeds")==0,"ordinary stem support break and suppression");
                        owner.stockGameRules().set("block_drops",1);
                        put(world,WHEAT_AT.offset(0,-1,0),FARMLAND);
                        var light8=light(level,world,WHEAT_AT,8);put(world,WHEAT_AT,WHEAT);
                        put(world,WHEAT_AT.offset(0,0,1),STONE);expected(world,WHEAT_AT,WHEAT);
                        check(level.light(WHEAT_AT,false)==8,"exact light-eight crop support");
                        var light7=WHEAT_AT.offset(8,0,0);
                        put(world,light7,GLOW);put(world,light8,AIR);
                        expected(world,WHEAT_AT,WHEAT);
                        check(level.light(WHEAT_AT,false)==7,"exact light-seven crop fixture");pubs.drain();
                        put(world,WHEAT_AT.offset(0,0,1),AIR);expected(world,WHEAT_AT,AIR);
                        check(event(pubs.drain(),WHEAT_AT,WHEAT)&&count(items,"wheat")==1,"real crop light-seven drops; wheat="+count(items,"wheat"));
                        put(world,light7,AIR);
                        // Nether wart has the soul-sand tag and no crop light gate.
                        put(world,WART_AT.offset(0,-1,0),SOUL_SAND);put(world,WART_AT,WART);
                        put(world,WART_AT.offset(0,0,1),STONE);expected(world,WART_AT,WART);
                        pubs.drain();put(world,WART_AT.offset(0,-1,0),DIRT);expected(world,WART_AT,AIR);
                        check(event(pubs.drain(),WART_AT,WART)&&count(items,"nether_wart")==1,"real wart support and loot");
                        owner.stockGameRules().set("block_drops",0);
                        put(world,at(7,11),GLOW);
                        var cases=Map.of(at(2,12),property("carrots","age","7"),at(5,12),property("potatoes","age","7"),
                                at(8,12),property("beetroots","age","3"),at(11,12),property("torchflower_crop","age","1"));
                        int before=items.views().size();
                        for(var row:cases.entrySet()){
                            var p=row.getKey();int crop=row.getValue();
                            check(level.light(p,false)>=8,"bright crop fixture "+p);
                            put(world,p.offset(0,-1,0),FARMLAND);put(world,p,crop);pubs.drain();
                            put(world,p.offset(0,-1,0),DIRT);expected(world,p,AIR);
                            check(event(pubs.drain(),p,crop),"actual crop support break "+p);
                        }
                        check(items.views().size()==before,"suppressed crop support drops");
                    }
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(region,COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
                var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                check(palette.get(2,0,4)==RIPE_MELON&&palette.get(11,0,4)==AIR&&palette.get(2,0,8)==AIR
                        &&palette.get(13,0,8)==AIR&&palette.get(2,0,12)==AIR&&palette.get(5,0,12)==AIR
                        &&palette.get(8,0,12)==AIR&&palette.get(11,0,12)==AIR,"physical stem/crop survival edits");
            }
            var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/the_nether/entities")).read(COLUMN);
            check(entities.entities().size()>=2&&entities.entities().size()<=3,"physical wheat, seed and wart drops");
            System.out.println("native stem/crop shapes: facing detach flags2 before soil check, dark stems and wart, raw light8/7, five farmland crops, actual drops and suppression, Anvil");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
