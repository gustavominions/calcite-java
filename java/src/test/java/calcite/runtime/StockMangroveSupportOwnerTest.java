package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.PlayDiggingBinding;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual saved mangrove rows, live tag survival, fluid scheduling and age-gated loot. */
public final class StockMangroveSupportOwnerTest {
    private static final String WORLD="minecraft:the_nether";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=state("air"),STONE=state("stone"),WATER=state("water","level","0"),
            CLAY=state("clay"),MOSS=state("moss_block"),LEAVES=state("mangrove_leaves","persistent","true"),
            OAK=state("oak_leaves","persistent","true");
    private record Row(BlockPos pos,int before,int soil,boolean hanging,boolean wet,boolean remove,boolean drop,boolean invalidInitially){
        BlockPos supporting(){return pos.offset(0,hanging?1:-1,0);}
        int result(){return remove?(wet?WATER:AIR):before;}
    }
    private static final List<Row> ROWS=List.of(
            row(2,2,4,1,false,false,MOSS,true,true,false),
            row(6,2,2,0,true,false,LEAVES,true,false,false),
            row(10,2,4,0,false,true,CLAY,true,true,false),
            row(14,2,4,1,true,true,LEAVES,true,true,false),
            row(2,6,0,0,false,true,CLAY,false,false,false),
            row(6,6,1,1,true,true,LEAVES,false,false,false),
            row(10,6,4,0,false,false,CLAY,true,false,false),
            row(14,6,4,0,true,false,OAK,true,false,true),
            row(2,10,0,1,false,false,MOSS,false,false,false));
    private record Edit(BlockPos pos,int flags){}
    private static Row row(int x,int z,int age,int stage,boolean hanging,boolean wet,int soil,boolean remove,boolean drop,boolean invalid){
        return new Row(at(x,z),state("mangrove_propagule","age",""+age,"stage",""+stage,
                "hanging",""+hanging,"waterlogged",""+wet),soil,hanging,wet,remove,drop,invalid);
    }
    private static int state(String name,String... props){
        var p=new HashMap<String,Tag>();
        for(int i=0;i<props.length;i+=2)p.put(props[i],new StringTag(props[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(p))));
    }
    private static BlockPos at(int x,int z){return new BlockPos(COLUMN.x()*16+x,68,COLUMN.z()*16+z);}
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
    private static void tags()throws Exception{
        var rows=new TreeSet<String>();int count=0;
        for(int type=0;type<R.blockTypeCount();type++)for(boolean hanging:new boolean[]{false,true})
            if(LiveMangroveSupport.supported(hanging,type))rows.add((hanging?1:0)+"|"+R.blockName(type));
        String table=String.join("\n",rows)+"\n";
        check(rows.size()==13&&HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(table.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .equals("c6a7593ca8af8c2172e6cf305255fd2e48adb38f71056bcba93d0b41c56d7376"),"native tags exact");
        for(int s=0;s<R.blockStates().size();s++)if(LiveMangroveSupport.handles(s)){
            count++;check(LiveMangroveSupport.hanging(s)==R.commandText(s).contains("hanging=true"),"native hanging kind");
        }
        check(count==40,"all 40 stock property combinations "+count);
        System.out.println("stock mangrove tags: "+(2*R.blockTypeCount())+" support pairs, 13 exact positive, 40 states");
    }
    private static void fixture(Path region,ChunkPos p)throws Exception{
        var doc=ChunkNbtDocument.createFull(p,0);var tags=new LinkedHashMap<>(doc.tag().children());
        tags.put("isLightOn",new ByteTag((byte)1));
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
        if(p.equals(COLUMN))for(var row:ROWS){
            palette.set(row.pos.x()&15,row.pos.y()&15,row.pos.z()&15,row.before);
            var support=row.supporting();palette.set(support.x()&15,support.y()&15,support.z()&15,row.soil);
        }
        doc=doc.withTag(new CompoundTag(tags)).withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
        try(var f=AnvilRegionFile.open(region,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
    }
    public static void main(String[] args)throws Exception{
        tags();
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-mangrove-support");
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            var region=Files.createDirectories(root.resolve("dimensions/minecraft/the_nether/region"));
            for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)fixture(region,new ChunkPos(COLUMN.x()+dx,COLUMN.z()+dz));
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
                    owner.bindEntityIds(new AtomicInteger()::incrementAndGet);owner.bindFunctionRunner(ignored->{});
                    owner.stockGameRules().set("spawn_mobs",0);owner.stockGameRules().set("random_tick_speed",0);
                    var level=owner.level(WORLD);
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COLUMN,new Ticket(Type.FORCED,31))));
                    level.settleBetweenTicks();
                    for(var p:level.fullDemand().stream().filter(p->Math.abs(p.x()-COLUMN.x())<=2&&Math.abs(p.z()-COLUMN.z())<=2).toList()){
                        long stop=System.nanoTime()+15_000_000_000L;
                        while(!level.available(p)){level.startWork(p,true);level.startWork(p,false);
                            if(System.nanoTime()>stop)throw new AssertionError("saved column load "+p);Thread.sleep(1);}
                    }
                    level.promoteWaitingBodies();level.settleBetweenTicks();owner.tick();
                    check(level.blocksTicking(COLUMN),"real held ticking body");
                    var world=owner.liveHooks(WORLD).orElseThrow().world();worldRef[0]=world;
                    var items=owner.liveItems(WORLD).orElseThrow();
                    for(int i=0;i<ROWS.size();i++){
                        var row=ROWS.get(i);expected(world,row.pos,row.before);
                        // Both immature and mature native loot run with the rule on.
                        owner.stockGameRules().set("block_drops",i==6||i==7?0:1);
                        int beforeDrops=items.views().size();pubs.drain();published.clear();
                        var beside=row.pos.offset(1,0,0);
                        put(world,beside,STONE);
                        if(row.invalidInitially){
                            expected(world,row.pos,AIR);
                            check(published.equals(List.of(new Edit(beside,3),new Edit(row.pos,3))),"invalid saved hanging shape "+published);
                            check(events(pubs.drain(),row.pos,row.before)==1,"invalid saved hanging event");
                        }else{
                            expected(world,row.pos,row.before);
                            check(published.equals(List.of(new Edit(beside,3)))&&events(pubs.drain(),row.pos,row.before)==0,"valid support survives lateral shape");
                            if(row.remove){
                                published.clear();put(world,row.supporting(),STONE);
                                expected(world,row.pos,row.result());
                                check(published.equals(List.of(new Edit(row.supporting(),3),new Edit(row.pos,3))),"native support loss flags "+published);
                                check(events(pubs.drain(),row.pos,row.before)==1,"native natural removal effect");
                            }
                        }
                        check(items.views().size()==beforeDrops+(row.drop?1:0),"native age/gamerule loot "+R.commandText(row.before));
                    }
                    check(items.views().size()==3,"three mature block drops");
                    int item=StockItemData.id("minecraft:mangrove_propagule");
                    check(items.views().stream().allMatch(v->v.stack().item()==item&&v.stack().count()==1),"exact native mature drop items");
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(region,COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
                var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                var ticks=SavedChunkTicks.stockOwner().read(COLUMN,doc.tag());
                for(var row:ROWS){
                    var p=row.pos;
                    check(palette.get(p.x()&15,p.y()&15,p.z()&15)==row.result(),"cold mangrove row "+p);
                    var water=ticks.fluids().stream().filter(t->t.position().equals(p)).toList();
                    if(row.wet)check(water.size()==1&&water.getFirst().kind()==1&&water.getFirst().delay()==5&&water.getFirst().priority()==0,"physical exact water queue "+p+" "+water);
                    else check(water.isEmpty(),"dry state no water queue "+p);
                }
            }
            var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/the_nether/entities")).read(COLUMN);
            check(entities.entities().size()==3,"physical three mature stock drops");
            System.out.println("stock mangrove support: nine physical rows, eight valid lateral preservations, six flags3 natural breaks incl two source-water restorations, four saved water ticks5, three exact mature drops, physical Anvil");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
