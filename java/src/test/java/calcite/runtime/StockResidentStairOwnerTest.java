package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import static calcite.runtime.StockSavedSlimeOwnerTest.eq;
import static calcite.runtime.StockSavedSlimeOwnerTest.vec;

/** Direct native stock Living travel over the actual held stair boxes. */
public final class StockResidentStairOwnerTest {
    private static final ChunkPos C=new ChunkPos(0,0);
    private static final UUID ID=new UUID(3051,66);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final Vec3 START=new Vec3(8.5,64,8.5);
    private static int state(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static int stair(String dir,String half,String shape,boolean wet){
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:stone_stairs"),
                "properties",new CompoundTag(Map.of("facing",new StringTag(dir),"half",new StringTag(half),
                    "shape",new StringTag(shape),"waterlogged",new StringTag(""+wet))))));
    }
    private static boolean xAxis(String direction){return direction.equals("west")||direction.equals("east");}
    private static boolean forwards(String direction){return direction.equals("south")||direction.equals("east");}
    private static Vec3 wanted(String dir){
        double speed=forwards(dir)?.75:-.75;
        return new Vec3(xAxis(dir)?speed:0,-.08,xAxis(dir)?0:speed);
    }
    private static void terrain(TicketedStockLevel level,String dir,String half,String shape,boolean wet)throws Exception{
        var w=level.editable(C).orElseThrow().world();int cube=state("stone"),step=stair(dir,half,shape,wet);
        for(int x=0;x<16;x++)for(int z=0;z<16;z++){
            w.setBlock(x,62,z,cube);w.setBlock(x,63,z,cube);
            int a=xAxis(dir)?x:z;
            boolean atStep=a==(forwards(dir)?9:7),past=forwards(dir)?a>=10:a<=6;
            w.setBlock(x,64,z,atStep?step:past?cube:0);
        }
    }
    private static void verify(LiveItemEntities owner,ItemEntityAnvil disk,String[] row)throws Exception{
        var live=owner.mobViews().getFirst();eq(live.uuid(),ID);eq(live.health(),4F);
        var saved=disk.read(C).entities().getFirst().children();var p=live.position();var v=live.velocity();
        double[] values={p.x(),p.y(),p.z(),v.x(),v.y(),v.z(),((DoubleTag)saved.get("fall_distance")).value()};
        for(int i=0;i<values.length;i++)if(Double.doubleToRawLongBits(values[i])!=Long.parseUnsignedLong(row[6+i]))
            throw new AssertionError(String.join(" ",row)+" actual["+i+"]="+Long.toUnsignedString(Double.doubleToRawLongBits(values[i])));
        eq(live.ground(),Boolean.parseBoolean(row[13]));
        eq(saved.get("Pos"),vec(p));eq(saved.get("Motion"),vec(v));eq(saved.get("Health"),new FloatTag(4));
        eq(saved.get("OnGround"),new ByteTag((byte)(live.ground()?1:0)));
    }
    private static void run(TicketedStockLevel level,Path path,String species,String dir,boolean noGravity,List<String[]> rows)throws Exception{
        var disk=new ItemEntityAnvil(path);
        var input=new LinkedHashMap<String,Tag>();
        input.put("id",new StringTag("minecraft:"+species));input.put("UUID",LiveItemEntities.uuidTag(ID));
        input.put("Pos",vec(START));input.put("Motion",vec(wanted(dir)));input.put("fall_distance",new DoubleTag(0));
        input.put("OnGround",new ByteTag((byte)1));input.put("NoGravity",new ByteTag((byte)(noGravity?1:0)));
        input.put("Health",new FloatTag(4));input.put("PersistenceRequired",new ByteTag((byte)1));
        disk.initializeIfAbsent(C,List.of(new CompoundTag(input)),0,()->{});
        var owner=ResidentWaterFallTest.residents(level,disk,true);var held=owner.loadedColumns();
        for(int tick=1;tick<=4;tick++){
            owner.tick(List.of(C),tick,2);owner.flush(tick,()->{});verify(owner,disk,rows.get(tick-1));eq(owner.loadedColumns(),held);
            if(tick==2){
                owner.unload(C);disk=new ItemEntityAnvil(path);owner=ResidentWaterFallTest.residents(level,disk,true);
                verify(owner,disk,rows.get(tick-1));
            }
        }
        owner.unload(C);
    }
    private static void controls(TicketedStockLevel level)throws Exception{
        var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{});
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int count){throw new AssertionError();}
            public void event(BlockPos p,int type,int data){throw new AssertionError();}
            public void sound(BlockPos p,String key){throw new AssertionError();}
            public void blockChanged(BlockPos p){throw new AssertionError();}
        },new Random(1),1,2,false,true,true);
        var physics=new LiveItemPhysics(level,shapes,-64,320,play,true,true);
        physics.residentFluids(new LiveFluidCurrents(play,fluids));
        terrain(level,"east","bottom","straight",true);
        eq(physics.simpleDryNeutralShapeCarry(START,.9F,1.4F,wanted("east"),true),null);
        terrain(level,"east","bottom","straight",false);
        if(physics.simpleDryNeutralShapeCarry(START,.9F,1.4F,wanted("east"),true)==null)throw new AssertionError("pinned dry stair refused");
        var w=level.editable(C).orElseThrow().world();w.setBlock(10,63,8,state("honey_block"));
        eq(physics.simpleDryNeutralShapeCarry(START,.9F,1.4F,wanted("east"),true),null);
        w.setBlock(10,63,8,state("stone"));
        eq(physics.simpleDryNeutralShapeCarry(new Vec3(9.7,64.25,8.5),.9F,1.4F,wanted("east"),true),null);
        eq(physics.simpleDryNeutralShapeCarry(new Vec3(13.9,65,8.5),.9F,1.4F,wanted("east"),true),null);
    }
    public static void main(String[] args)throws Exception{
        List<String[]> rows;
        try(var in=Objects.requireNonNull(StockResidentStairOwnerTest.class.getResourceAsStream("stock-resident-stair-source.tsv"))){
            rows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(s->s.split(" ")).toList();
        }
        var root=Files.createTempDirectory("stock-resident-stairs");int route=0;
        try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(C)){
            level.settleBetweenTicks();level.startWork(C,true);level.startWork(C,false);
            for(String dir:List.of("east","west","south","north"))for(String half:List.of("bottom","top"))
                for(String shape:List.of("straight","inner_left","inner_right","outer_left","outer_right")){
                    terrain(level,dir,half,shape,false);
                    for(String species:List.of("cow","pig","sheep","mooshroom"))for(boolean g:List.of(false,true)){
                        var expected=rows.stream().filter(v->v[0].equals(species)&&v[1].equals(dir)&&v[2].equals(half)&&v[3].equals(shape)&&v[4].equals(""+g)).toList();
                        eq(expected.size(),4);
                        run(level,root.resolve("case-"+route++),species,dir,g,expected);
                    }
                }
            controls(level);
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println(route+" stock dry stair routes, "+(route*4)+" native frames, "+route+" cold Anvil readmissions, waterlogged/unknown/special/overlap refused");
    }
}
