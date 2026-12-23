package calcite.runtime;

import calcite.game.*;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Native free_center/merged_ties and ordinary stock maturation against physical Anvil bodies. */
public final class ResidentGrowthRoomTest {
    private static final ChunkPos COL=new ChunkPos(0,0),EAST=new ChunkPos(1,0);
    private static final UUID MOB=new UUID(75,1);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final int STONE=REG.blockStates().decode(new StringTag("minecraft:stone"));
    private static final int FENCE=REG.blockStates().decode(new StringTag("minecraft:oak_fence"));
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void same(Vec3 a,Vec3 b){
        if(!a.equals(b))throw new AssertionError(a+" != "+b);
    }
    private static double squared(Vec3 a,Vec3 b){double x=a.x()-b.x(),y=a.y()-b.y(),z=a.z()-b.z();return x*x+y*y+z*z;}
    private static Vec3 clamp(Aabb b,Vec3 p){return new Vec3(Math.clamp(p.x(),b.minX(),b.maxX()),Math.clamp(p.y(),b.minY(),b.maxY()),Math.clamp(p.z(),b.minZ(),b.maxZ()));}
    private static void geometry(){
        // Exact native test.portal.merged_ties (CAL-1142).
        var allowed=new Aabb(0,0,0,3,1,3);
        var grown=new ArrayList<>(List.of(new Aabb(2,-1,0,3,2,3),new Aabb(0,-1,1,2,2,2),new Aabb(1,-1,2,2,2,3)));
        var point=new Vec3(1.5,.5,1.625);same(ResidentGrowthRoom.closestFree(allowed,grown,point),new Vec3(1.5,.5,1));
        grown.add(new Aabb(0,-1,0,2,2,1));grown.add(new Aabb(0,-1,2,1,2,3));
        eq(ResidentGrowthRoom.closestFree(allowed,grown,point),null);
        // Exhaustive block-aligned occupancy masks with a separately computed nearest free-cell distance.
        int n=0;var cells=new ArrayList<Aabb>();
        for(int mask=0;mask<512;mask++){
            cells.clear();double best=Double.POSITIVE_INFINITY;
            for(int x=0;x<3;x++)for(int z=0;z<3;z++){
                var cell=new Aabb(x,0,z,x+1,1,z+1);
                if((mask&(1<<(x*3+z)))!=0)cells.add(cell);
                else best=Math.min(best,squared(clamp(cell,point),point));
            }
            Vec3 got=ResidentGrowthRoom.closestFree(allowed,cells,point);
            if(Double.isInfinite(best))eq(got,null);else eq(squared(got,point),best);
            n++;
        }
        System.out.println("native merged-box tie and full rejection; "+n+" independent occupancy masks, exact nearest distance");
    }
    private static TicketedStockLevel level(Map<calcite.game.BlockPos,Integer> states){
        return TicketedStockReadinessTest.level(new TicketedStockChunks.Storage(){
            final Map<ChunkPos,ChunkNbtDocument> docs=new HashMap<>();
            public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit){
                if(!permit.get()||!docs.replace(p,before,after))throw new AssertionError("unexpected chunk write");
            }
            public Optional<FreshStockLighting.Full> load(ChunkPos p)throws java.io.IOException{
                var doc=docs.get(p);
                if(doc==null){
                    var initial=ChunkNbtDocument.createFull(p,-4);
                    var fields=new LinkedHashMap<String,Tag>(initial.tag().children());fields.put("isLightOn",new ByteTag((byte)1));doc=initial.withTag(new CompoundTag(fields));
                    var sections=new HashMap<Integer,RuntimePalette>();
                    states.forEach((at,state)->{
                        if((at.x()>>4)!=p.x()||(at.z()>>4)!=p.z())return;
                        var palette=sections.computeIfAbsent(at.y()>>4,ignored->new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0));
                        palette.set(at.x()&15,at.y()&15,at.z()&15,state);
                    });
                    for(var entry:sections.entrySet())doc=doc.withSection(ChunkSectionNbt.create(entry.getKey()).withPalette(entry.getValue().kind(),REG.blockStates(),entry.getValue()));
                    docs.put(p,doc);
                }
                var column=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true));
                return Optional.of(new FreshStockLighting.Full(column.packet(),new SavedChunkTicks.Queues(List.of(),List.of()),doc));
            }
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated data,AtomicBoolean permit){throw new AssertionError("unexpected generation");}
        });
    }
    private static CompoundTag row(String type,Vec3 feet){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:"+type),"UUID",LiveItemEntities.uuidTag(MOB),
                "Pos",new ListTag(6,List.of(new DoubleTag(feet.x()),new DoubleTag(feet.y()),new DoubleTag(feet.z()))),
                "Age",new IntTag(-1),"NoAI",new ByteTag((byte)1),"NoGravity",new ByteTag((byte)1),"OnGround",new ByteTag((byte)1)));
    }
    private static void ready(TicketedStockLevel level,ChunkPos p)throws Exception{
        level.settleBetweenTicks();level.startWork(p,true);level.startWork(p,false);
    }
    private static void scene(Path path,String type,Vec3 feet,Vec3 expected,Map<calcite.game.BlockPos,Integer> cells,
                              boolean east,BlockRaycast.Border border)throws Exception{
        var store=new ItemEntityAnvil(path);
        store.initializeIfAbsent(COL,List.of(row(type,feet)),0,()->{});
        try(var level=level(cells);var hold=level.holdSpawn(COL);var eastHold=east?level.holdSpawn(EAST):null){
            ready(level,COL);if(east)ready(level,EAST);
            var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320);
            if(border!=null)physics.growthBorder(()->border);
            var owner=new LiveItemEntities(physics,store,new StockEntityIds(),UUID::randomUUID);owner.activate(COL);
            owner.tick(List.of(COL),1,2);var body=owner.mobViews().getFirst();
            eq(body.baby(),false);same(body.position(),expected);
            owner.flush(1,()->{});
            var target=ChunkPos.containing(expected.x(),expected.z());
            var saved=store.read(target).entities().getFirst();eq(saved.children().get("Age"),new IntTag(0));
            same(SavedBodyMotion.vector(saved.children().get("Pos")),expected);
            if(!target.equals(COL))eq(store.read(COL).entities(),List.of());
            var opened=new LiveItemEntities(physics,new ItemEntityAnvil(path),new StockEntityIds(),UUID::randomUUID);
            opened.activate(target);same(opened.mobViews().getFirst().position(),expected);eq(opened.mobViews().getFirst().baby(),false);
        }
    }
    private static void stock(Path dir)throws Exception{
        var types=new String[]{"cow","mooshroom","pig","sheep","chicken"};
        float[] oldW={.45F,.45F,.45F,.45F,.3F},oldH={.7F,.7F,.45F,.65F,.4F};
        float[] w={.9F,.9F,.9F,.9F,.4F},h={1.4F,1.4F,.9F,1.3F,.7F};
        var wall=Map.of(new calcite.game.BlockPos(8,64,8),STONE);
        for(int i=0;i<types.length;i++){
            double x=8-((double)oldW[i]+w[i])/4,dy=(double)oldH[i]/2-(double)h[i]/2;
            var feet=new Vec3(x,64,8.5);
            var expected=new Vec3(8-(double)w[i]/2,64+(double)oldH[i]/2-(double)h[i]/2,8.5);
            scene(dir.resolve("wall-"+i),types[i],feet,expected,wall,false,BlockRaycast.Border.widest());
            feet=new Vec3(8.5,75,8.5);expected=new Vec3(8.5,75+(double)oldH[i]/2-(double)h[i]/2,8.5);
            scene(dir.resolve("air-"+i),types[i],feet,expected,Map.of(),false,BlockRaycast.Border.widest());
            feet=new Vec3(8.5,65,8.5);
            scene(dir.resolve("floor-"+i),types[i],feet,feet,wall,false,BlockRaycast.Border.widest());
        }
        var low=new LinkedHashMap<calcite.game.BlockPos,Integer>();
        low.put(new calcite.game.BlockPos(8,64,8),STONE);low.put(new calcite.game.BlockPos(7,63,8),STONE);low.put(new calcite.game.BlockPos(7,65,8),STONE);
        scene(dir.resolve("low"),"cow",new Vec3(7.7,64,8.5),new Vec3(8-(double).9F/2,64+1e-6,8.5),low,false,BlockRaycast.Border.widest());
        scene(dir.resolve("border"),"cow",new Vec3(7.7,64,8.5),new Vec3(7.7,64+(double).7F/2-(double)1.4F/2,8.5),wall,false,
                new BlockRaycast.Border(-100,-100,8,100));
        var fence=Map.of(new calcite.game.BlockPos(15,64,8),FENCE);var edge=new Vec3(15.9,64,8.5);
        scene(dir.resolve("edge"),"cow",edge,new Vec3(15.625+(double).9F/2,64+(double).7F/2-(double)1.4F/2,8.5),fence,true,BlockRaycast.Border.widest());
        scene(dir.resolve("withheld"),"cow",edge,edge,fence,false,BlockRaycast.Border.widest());
        System.out.println("19 physical Anvil growth cases: five families wall/air/floor, low ceiling fallback, border, cross-column index/save and withheld holder");
    }
    private static void grazeScene(Path path,Vec3 feet,Vec3 expected,int age,int forced,boolean locked,
                                   boolean whole,boolean grief,boolean east)throws Exception{
        long seed=0;
        while(new Random(seed).nextInt(25)!=0)seed++;
        UUID uuid=new UUID(63,seed);
        var fields=new LinkedHashMap<String,Tag>(row("sheep",feet).children());
        fields.put("UUID",LiveItemEntities.uuidTag(uuid));fields.remove("NoAI");
        fields.put("Age",new IntTag(age));fields.put("ForcedAge",new IntTag(forced));
        fields.put("AgeLocked",new ByteTag((byte)(locked?1:0)));fields.put("Sheared",new ByteTag((byte)1));
        var store=new ItemEntityAnvil(path);store.initializeIfAbsent(COL,List.of(new CompoundTag(fields)),0,()->{});
        var food=new calcite.game.BlockPos((int)Math.floor(feet.x()),(int)feet.y()-(whole?0:1),(int)Math.floor(feet.z()));
        int grass=REG.blockStates().decode(new StringTag(whole?"minecraft:short_grass":"minecraft:grass_block"));
        int dirt=REG.blockStates().decode(new StringTag("minecraft:dirt"));
        var cells=new LinkedHashMap<calcite.game.BlockPos,Integer>();cells.put(food,grass);
        if(east)cells.put(new calcite.game.BlockPos(15,64,8),FENCE);
        else cells.put(new calcite.game.BlockPos(8,64,8),STONE);
        try(var level=level(cells);var hold=level.holdSpawn(COL);var eastHold=east?level.holdSpawn(EAST):null){
            ready(level,COL);if(east)ready(level,EAST);
            var play=new LivePlayWorld(level,true,e->{});
            var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320,play,grief,true);
            var owner=new LiveItemEntities(physics,store,new StockEntityIds(),UUID::randomUUID);owner.activate(COL);
            int time=0;var body=owner.mobViews().getFirst();
            while(body.sheared()&&time<40){
                owner.tick(List.of(COL),++time,2);
                body=owner.mobViews().getFirst();
            }
            eq(body.sheared(),false);eq(body.grazing(),1L);
            eq(body.baby(),locked||age+1200+(time-1)<0||forced<0);
            same(body.position(),expected);
            eq(level.block(food).orElseThrow(),grief?(whole?0:dirt):grass);
            int savedAge=locked?age:Math.min(0,age+(time-1)+1200);
            if(savedAge==0)savedAge=forced;
            if(!locked&&savedAge!=0)savedAge+=savedAge<0?1:-1;
            owner.flush(time,()->{});
            var target=ChunkPos.containing(expected.x(),expected.z());
            var row=store.read(target).entities().getFirst();eq(row.children().get("Age"),new IntTag(savedAge));
            eq(row.children().get("ForcedAge"),new IntTag(forced));eq(row.children().get("Sheared"),new ByteTag((byte)0));
            same(SavedBodyMotion.vector(row.children().get("Pos")),expected);
            if(!target.equals(COL))eq(store.read(COL).entities(),List.of());
            var opened=new LiveItemEntities(physics,new ItemEntityAnvil(path),new StockEntityIds(),UUID::randomUUID);
            opened.activate(target);same(opened.mobViews().getFirst().position(),expected);
        }
    }
    private static void grazing(Path path,boolean witness)throws Exception{
        var feet=new Vec3(7.7,64,8.5);
        var adult=new Vec3(8-(double).9F/2,64+(double).65F/2-(double)1.3F/2,8.5);
        grazeScene(path.resolve("grazed-wall"),feet,adult,-100,0,false,true,false,false);
        if(witness)return;
        grazeScene(path.resolve("grazed-grass"),feet,new Vec3(adult.x(),64,8.5),-100,70,false,false,false,false);
        grazeScene(path.resolve("grazed-bare"),feet,adult,-100,0,false,true,true,false);
        grazeScene(path.resolve("grazed-dirt"),feet,new Vec3(adult.x(),64,8.5),-100,0,false,false,true,false);
        grazeScene(path.resolve("grazed-young"),feet,feet,-2000,0,false,true,false,false);
        grazeScene(path.resolve("grazed-locked"),feet,feet,-100,0,true,true,false,false);
        grazeScene(path.resolve("grazed-forced-baby"),feet,feet,-100,-100,false,true,false,false);
        grazeScene(path.resolve("grazed-edge"),new Vec3(15.9,64,8.5),new Vec3(15.625+(double).9F/2,64,8.5),
                -100,0,false,false,false,true);
        System.out.println("8 grazing scenes: pre-travel adult relocation, age/lock/forced age, actual terrain edits, cross-chunk Anvil reopen");
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("resident-growth-room");
        try{
            if(args.length>0&&args[0].equals("grazing"))grazing(root,true);
            else if(args.length>0){
                scene(root,"cow",new Vec3(7.7,64,8.5),new Vec3(8-(double).9F/2,64+(double).7F/2-(double)1.4F/2,8.5),
                        Map.of(new calcite.game.BlockPos(8,64,8),STONE),false,null);
            }else{geometry();stock(root);grazing(root,false);}
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
