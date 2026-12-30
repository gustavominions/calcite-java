package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BlockPos;
import calcite.game.MobPathSearch;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.game.AuthoritativeMovement.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Native path search on physical held Anvil geometry, plus real stock
 * temptation request using the same path owner. */
public final class StockGroundAnimalPathOwnerTest {
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final int STONE=REG.blockStates().decode(new StringTag("minecraft:stone"));
    private static final int GRASS=REG.blockStates().decode(new StringTag("minecraft:grass_block"));
    private static final int DIRT=REG.blockStates().decode(new StringTag("minecraft:dirt"));
    private static final UUID ID=new UUID(1785,68),PLAYER=new UUID(1785,100);
    private static final float[][] DIMS={{.9F,1.4F},{.9F,.9F},{.9F,1.3F},{.4F,.7F},{.6F,1.95F}};
    private static final Vec3 ZERO=new Vec3(0,0,0);
    private static void eq(Object got,Object want,String note){if(!Objects.equals(got,want))throw new AssertionError(note+": "+got+" != "+want);}
    private record Cell(BlockPos at,int state){}
    private record Scene(Vec3 feet,BlockPos target,List<Cell> changes){}
    private static void set(List<Cell> cells,int x,int y,int z,int state){cells.add(new Cell(new BlockPos(x,y,z),state));}
    private static Scene scene(int n,int off){
        var rows=new ArrayList<Cell>();
        var start=new Vec3(off+8.5,64,off+8.5);
        var target=new BlockPos(off+14,64,off+8);
        if(n==1)set(rows,off+11,64,off+8,STONE);
        if(n==2)for(int y=64;y<=66;y++)set(rows,off+11,y,off+8,STONE);
        if(n==3)for(int z=5;z<=11;z++)for(int y=64;y<=66;y++)set(rows,off+11,y,off+z,STONE);
        if(n==4)for(int z=7;z<=9;z++)for(int x=10;x<=12;x++)set(rows,off+x,64,off+z,STONE);
        if(n==5)for(int z=5;z<=11;z++)for(int x=10;x<=12;x++){set(rows,off+x,63,off+z,0);set(rows,off+x,60,off+z,STONE);}
        if(n==6)for(int z=6;z<=10;z++)for(int x=10;x<=12;x++){set(rows,off+x,63,off+z,0);set(rows,off+x,59,off+z,STONE);}
        if(n==7){for(int x=9;x<=13;x++)set(rows,off+x,65,off+8,STONE);for(int z=7;z<=9;z++)set(rows,off+11,64,off+z,STONE);}
        if(n==8)for(int x=7;x<=9;x++)for(int z=7;z<=9;z++)if(x!=8||z!=8)for(int y=64;y<=67;y++)set(rows,off+x,y,off+z,STONE);
        if(n==9)target=new BlockPos(off+23,64,off+23);
        if(n==10){for(int y=64;y<=67;y++)set(rows,off+8,y,off+8,STONE);start=new Vec3(off+8.02,64,off+7.95);target=new BlockPos(off+8,64,off+2);}
        if(n==11){for(int x=8;x<=12;x++)set(rows,off+x,64,off+8,STONE);target=new BlockPos(off+12,64,off+8);}
        return new Scene(start,target,List.copyOf(rows));
    }
    private static void prepare(StockAnimalStepOwnerTest.Store store,Scene scene,int material)throws Exception{
        if(material!=STONE){
            var center=ChunkPos.containing(scene.feet().x(),scene.feet().z());
            for(int x=center.x()-1;x<=center.x()+1;x++)for(int z=center.z()-1;z<=center.z()+1;z++){
                var p=new ChunkPos(x,z);store.load(p);var doc=store.read(p).orElseThrow();
                var palette=doc.section(3).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
                for(int lx=0;lx<16;lx++)for(int lz=0;lz<16;lz++)palette.set(lx,15,lz,material);
                store.write(doc.withSection(doc.section(3).orElseThrow().withPalette(palette.kind(),REG.blockStates(),palette)));
            }
        }
        var byColumn=new LinkedHashMap<ChunkPos,List<Cell>>();
        for(var row:scene.changes())byColumn.computeIfAbsent(new ChunkPos(row.at().x()>>4,row.at().z()>>4),k->new ArrayList<>()).add(row);
        for(var e:byColumn.entrySet()){
            store.load(e.getKey());var doc=store.read(e.getKey()).orElseThrow();
            var palettes=new LinkedHashMap<Integer,RuntimePalette>();
            for(var row:e.getValue()){
                var at=row.at();int sy=at.y()>>4;
                var palette=palettes.get(sy);
                if(palette==null){
                    palette=doc.section(sy).flatMap(s->s.palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()))
                            .orElseGet(()->new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0));
                    palettes.put(sy,palette);
                }
                palette.set(at.x()&15,at.y()&15,at.z()&15,row.state());
            }
            for(var q:palettes.entrySet())doc=doc.withSection(doc.section(q.getKey()).orElseGet(()->ChunkSectionNbt.create(q.getKey()))
                    .withPalette(q.getValue().kind(),REG.blockStates(),q.getValue()));
            store.write(doc);
        }
    }
    private static BlockPos parsePos(String text){var a=text.split(",");return new BlockPos(Integer.parseInt(a[0]),Integer.parseInt(a[1]),Integer.parseInt(a[2]));}
    private static List<BlockPos> positions(String[] row){return Arrays.stream(row).skip(8).map(StockGroundAnimalPathOwnerTest::parsePos).toList();}
    private static void checkPath(LiveItemPhysics physics,Scene scene,String[] row,String note){
        int kind=Integer.parseInt(row[2]);var target=physics.groundNavigationTarget(scene.target());
        eq(target,parsePos(row[3]),note+" actual native normalized target");
        var path=physics.nativeGroundAnimalPath(scene.feet(),target,DIMS[kind][0],DIMS[kind][1]);
        if(path==null)throw new AssertionError(note+" missing held native path");
        eq(path.target(),target,note+" path target");
        eq(path.reached(),Boolean.parseBoolean(row[4]),note+" reached");
        eq(Float.floatToRawIntBits(path.distance()),Integer.parseUnsignedInt(row[5]),note+" distance");
        eq(Long.parseUnsignedLong(row[6]),new WorldgenRandom.Legacy(1785).rawSeed(),note+" no ground path RNG draw");
        eq(path.nodes().size(),Integer.parseInt(row[7]),note+" node count");
        eq(path.nodes().stream().map(MobPathSearch.Node::pos).toList(),positions(row),note+" node sequence");
        for(int i=0;i<path.nodes().size();i++){
            var n=path.nodes().get(i);var fields=row[8+i].split(",");
            eq(n.kind(),Integer.parseInt(fields[3]),note+" native node kind "+i);
            eq(Float.floatToRawIntBits(n.malus()),Integer.parseUnsignedInt(fields[4]),note+" native malus "+i);
            eq(n.closed(),Boolean.parseBoolean(fields[5]),note+" native closed "+i);
            eq(Float.floatToRawIntBits(n.walked()),Integer.parseUnsignedInt(fields[6]),note+" native walked "+i);
            eq(Float.floatToRawIntBits(n.cost()),Integer.parseUnsignedInt(fields[7]),note+" native heap cost "+i);
        }
    }
    private static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static void actualGoal(TicketedStockLevel level,LiveItemPhysics physics,Path root,Scene scene,String[] row)throws Exception{
        var start=scene.feet();var col=ChunkPos.containing(start.x(),start.z());
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:cow"));f.put("UUID",LiveItemEntities.uuidTag(ID));f.put("Pos",vec(start));f.put("Motion",vec(ZERO));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));f.put("OnGround",new ByteTag((byte)1));
        f.put("Health",new FloatTag(10));f.put("Age",new IntTag(0));f.put("PersistenceRequired",new ByteTag((byte)1));
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(col,List.of(new CompoundTag(f)),0,()->{});
        var ids=new AtomicInteger();var o=new LiveItemEntities(physics,disk,ids::incrementAndGet,UUID::randomUUID);
        o.activate(col);
        var target=new Vec3(scene.target().x()+.5,scene.target().y(),scene.target().z()+.5);
        int wheat=StockItemData.id("minecraft:wheat");
        var state=new Snapshot(new Physics(target,ZERO,true,false,false,false,null,false),new Angles(0,0),
                Profile.SURVIVAL,target,target,ZERO,0,0,0,false,0,true,false);
        o.followSnowballs(PLAYER,100,state,wheat,-1);
        o.tick(List.of(col),Map.of(col,1L),1,2);o.flush(1,()->{});
        var exact=o.nativeGroundEntityPath(ID);
        if(exact==null)throw new AssertionError("actual temptation did not request the native held path");
        eq(exact,positions(row).subList(1,positions(row).size()),"actual native ordered detour (not test graph)");
        var saved=new ItemEntityAnvil(root).read(col).entities();
        eq(saved.getFirst().children().get("Pos"),vec(o.mobViews().getFirst().position()),"actual physical body");
        o.unload(col);o=new LiveItemEntities(physics,new ItemEntityAnvil(root),ids::incrementAndGet,UUID::randomUUID);o.activate(col);
        eq(o.nativeGroundEntityPath(ID),null,"physical cold reload does not invent transient path");
        eq(new ItemEntityAnvil(root).read(col).entities(),saved,"physical cold body unchanged");
    }
    private static final class NoEffects implements LiveFluidWorld.Effects{
        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("terrain drop");}
        public void event(BlockPos p,int id,int n){throw new AssertionError("terrain event");}
        public void sound(BlockPos p,String id){throw new AssertionError("terrain sound");}
        public void blockChanged(BlockPos p){throw new AssertionError("terrain edit");}
    }
    private static int run(Path root,List<String[]> rows)throws Exception{
        var first=rows.getFirst();int s=Integer.parseInt(first[0]),off=Integer.parseInt(first[1]);var scene=scene(s,off);
        var center=ChunkPos.containing(scene.feet().x(),scene.feet().z());
        var store=new StockAnimalStepOwnerTest.Store(root.resolve("terrain"),false,false);prepare(store,scene,off==0?STONE:s%2==0?GRASS:DIRT);
        Map<ChunkPos,byte[]> before=new LinkedHashMap<>();int count=0;
        for(int cold=0;cold<=1;cold++){
            try(var level=TicketedStockReadinessTest.level(store);var hold=level.holdSpawn(center)){
                level.settleBetweenTicks();
                for(int x=center.x()-1;x<=center.x()+1;x++)for(int z=center.z()-1;z<=center.z()+1;z++){
                    var p=new ChunkPos(x,z);level.startWork(p,true);level.startWork(p,false);
                }
                // Startup light handoffs can finish as later neighboring
                // FULL columns arrive. Isolate actual synchronous path
                // reads from those existing startup writes.
                level.settleBetweenTicks();before.clear();
                for(int x=center.x()-1;x<=center.x()+1;x++)for(int z=center.z()-1;z<=center.z()+1;z++){
                    var p=new ChunkPos(x,z);before.put(p,store.read(p).orElseThrow().bytes());
                }
                var demands=Set.copyOf(level.fullDemand());
                var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{throw new AssertionError("unexpected publication");});
                var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,false);
                var fluids=new LiveFluidWorld(play,shapes,new NoEffects(),new Random(1),1,2,false,true,true);
                physics.residentFluids(new LiveFluidCurrents(play,fluids));
                for(var row:rows){checkPath(physics,scene,row,s+"/"+off+"/"+row[2]+"/"+cold);count++;}
                eq(Set.copyOf(level.fullDemand()),demands,"no holder acquisition by search");
                for(var e:before.entrySet())eq(Arrays.equals(store.read(e.getKey()).orElseThrow().bytes(),e.getValue()),true,
                        "path search does not change physical terrain "+e.getKey());
                if(s==3&&off==0&&cold==0){
                    var expected=positions(rows.getFirst());
                    var at=scene.target();var legacy=new LiveMobNavigation(physics).path(scene.feet(),
                            new Vec3(at.x()+.5,at.y(),at.z()+.5),.9F,1.4F);
                    if(List.copyOf(legacy).equals(expected.subList(1,expected.size())))
                        throw new AssertionError("baseline must diverge on real detour");
                    System.out.println("legacy detour "+legacy.getLast()+" vs native "+expected.getLast());
                    actualGoal(level,physics,root.resolve("entities"),scene,rows.getFirst());
                }
                if(s==0&&off==0&&cold==1){
                    var w=level.editable(center).orElseThrow().world();
                    int web=REG.blockStates().decode(new StringTag("minecraft:cobweb"));w.setBlock(9,64,8,web);
                    eq(physics.nativeGroundAnimalPath(scene.feet(),scene.target(),.9F,1.4F),null,"unknown non-neutral state refuses receipt");
                    w.setBlock(9,64,8,0);
                    eq(physics.nativeGroundAnimalPath(scene.feet(),new BlockPos(1024,64,8),.9F,1.4F),null,"missing target holder refused");
                    eq(Set.copyOf(level.fullDemand()),demands,"refusal acquires no holder");
                }
            }
        }
        return count;
    }
    public static void main(String...args)throws Exception{
        var cases=new LinkedHashMap<String,List<String[]>>();
        try(var in=Objects.requireNonNull(StockGroundAnimalPathOwnerTest.class.getResourceAsStream("stock-ground-animal-path-source.tsv"))){
            for(String line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList()){
                var s=line.split(" ");eq(s.length,8+Integer.parseInt(s[7]),"native columns");
                cases.computeIfAbsent(s[0]+"/"+s[1],ignored->new ArrayList<>()).add(s);
            }
        }
        int count=0;
        for(var entry:cases.entrySet()){
            if(args.length!=0&&!entry.getKey().startsWith(args[0]+"/"))continue;
            var root=Files.createTempDirectory("stock-ground-animal-path");
            try{count+=run(root,entry.getValue());}
            finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        }
        if(args.length==0)eq(count,240,"actual physical search count");
        System.out.println("stock ground animal path: "+count+" physical native path searches");
    }
}
