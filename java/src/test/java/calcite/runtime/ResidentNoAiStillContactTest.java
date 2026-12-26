package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** CAL-3242: real stationary NoAI living residents still process native whole-cell contacts. */
public final class ResidentNoAiStillContactTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID BODY=new UUID(3242,1);
    private static final Vec3 ZERO=new Vec3(0,0,0),ONES=new Vec3(1,1,1);
    private static final String[] TYPES={"cow","mooshroom","pig","sheep","chicken","zombie","blaze"};
    private static final float[] WIDTH={.9F,.9F,.9F,.9F,.4F,.6F,.6F};
    private static final float[] HEIGHT={1.4F,1.4F,.9F,1.3F,.7F,1.95F,1.8F};
    private static final String[] STATES={"air","ladder","vine","scaffolding","weeping_vines","weeping_vines_plant",
            "twisting_vines","twisting_vines_plant","cave_vines","cave_vines_plant","cobweb",
            "sweet_berry_bush[age=0]","sweet_berry_bush[age=1]","sweet_berry_bush[age=2]","sweet_berry_bush[age=3]"};
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static void eq(Object got,Object want,String why){if(!Objects.equals(got,want))throw new AssertionError(why+": "+got+" != "+want);}
    private static void raw(double got,double want,String why){eq(Double.doubleToRawLongBits(got),Double.doubleToRawLongBits(want),why);}
    private static int state(String name){
        int b=name.indexOf('[');if(b<0)return REG.blockStates().decode(new StringTag("minecraft:"+name));
        var props=new LinkedHashMap<String,Tag>();
        for(var pair:name.substring(b+1,name.length()-1).split(",")){var f=pair.split("=");props.put(f[0],new StringTag(f[1]));}
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name.substring(0,b)),"properties",new CompoundTag(props))));
    }
    private static Vec3 feet(int species,int geometry){
        return new Vec3(geometry==1?7.95:geometry==3?8.0-(double)(WIDTH[species]/2F):8.5,64.2,8.5);
    }
    private static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static CompoundTag row(int species,Vec3 p,boolean noGravity,boolean ground){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:"+TYPES[species]));f.put("UUID",LiveItemEntities.uuidTag(BODY));
        f.put("Pos",vec(p));f.put("Motion",vec(ZERO));f.put("Health",new FloatTag(4));
        f.put("NoAI",new ByteTag((byte)1));f.put("NoGravity",new ByteTag((byte)(noGravity?1:0)));
        f.put("OnGround",new ByteTag((byte)(ground?1:0)));f.put("fall_distance",new DoubleTag(7.5));
        f.put("PersistenceRequired",new ByteTag((byte)1));if(species==4)f.put("EggLayTime",new IntTag(5000));
        return new CompoundTag(f);
    }
    private static LiveItemPhysics physics(TicketedStockLevel level)throws Exception{
        var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{throw new AssertionError("unexpected terrain mutation");});
        var fluid=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
            public void event(BlockPos p,int id,int data){throw new AssertionError();}
            public void sound(BlockPos p,String id){throw new AssertionError();}
            public void blockChanged(BlockPos p){throw new AssertionError();}
        },new Random(1),1,2,false,true,true);
        var p=new LiveItemPhysics(level,shapes,-64,320,play,false,true);
        p.residentFluids(new LiveFluidCurrents(play,fluid));return p;
    }
    private static LiveItemEntities open(LiveItemPhysics physics,ItemEntityAnvil disk)throws Exception{
        var o=new LiveItemEntities(physics,disk,new StockEntityIds(),UUID::randomUUID);o.bindBodySeeds(new RegionCounters.Seeds(3242L,0),()->0L);o.activate(COL);return o;
    }
    private static LiveResidentMobs.Target target(LiveItemEntities o){
        return o.mobTarget(o.mobViews().stream().filter(v->BODY.equals(v.uuid())).findFirst().orElseThrow().entity()).orElseThrow();
    }
    private static Map<String,Tag> saved(ItemEntityAnvil disk)throws IOException{
        return disk.read(COL).entities().stream().filter(t->BODY.equals(LiveItemEntities.uuid(t.children().get("UUID")))).findFirst().orElseThrow().children();
    }
    private static double bits(String s){return Double.longBitsToDouble(Long.parseUnsignedLong(s));}
    private static void verify(LiveItemEntities o,ItemEntityAnvil disk,Vec3 feet,double fall,boolean ground,String label)throws Exception{
        var m=o.mobViews().stream().filter(v->BODY.equals(v.uuid())).findFirst().orElseThrow();
        eq(m.position(),feet,label+" no move");eq(m.velocity(),ZERO,label+" no forced velocity");eq(m.ground(),ground,label+" existing ground");
        eq(m.health(),4f,label+" no berry damage");var f=saved(disk);
        raw(((DoubleTag)f.get("fall_distance")).value(),fall,label+" physical fall");
        eq(f.get("Motion"),vec(ZERO),label+" physical velocity");eq(f.get("Pos"),vec(feet),label+" physical position");
        eq(f.containsKey("stuck"),false,label+" native transient not saved");eq(o.views().size(),0,label+" no item effects");
    }
    private static void scene(TicketedStockLevel level,LiveItemPhysics p,Path dir,int species,int kind,int geometry,String[] f)throws Exception{
        var feet=feet(species,geometry);String label=TYPES[species]+"/"+STATES[kind]+"/"+geometry;
        var blocks=level.editable(COL).orElseThrow().world();
        int y=geometry==2?65:64;blocks.setBlock(8,y,8,state(STATES[kind]));
        // Adjacent inert support is legitimate, but never inside the body.
        blocks.setBlock(9,y,8,state("stone"));
        try{
            var disk=new ItemEntityAnvil(dir);disk.initializeIfAbsent(COL,List.of(row(species,feet,(kind%2)==0,false)),0,()->{});
            var o=open(p,disk);var t=target(o);
            var receipt=p.stillDryResidentContact(t.box(),feet,WIDTH[species],HEIGHT[species],7.5);
            eq(receipt!=null,true,label+" held stationary witness");
            double fall=bits(f[3]);raw(receipt.fall().pendingDistance(),fall,label+" native fall");
            eq(receipt.fall().landedDistance().isEmpty(),true,label+" no landing");
            var expected=new Vec3(bits(f[4]),bits(f[5]),bits(f[6]));
            if(expected.equals(ZERO))eq(receipt.stuck(),LiveItemEntities.ResidentStuck.NONE,label+" no sticky");
            else eq(receipt.stuck().scale(ONES),expected,label+" native sticky multiplier");
            o.tick(List.of(COL),1,2);o.flush(1,()->{});verify(o,disk,feet,fall,false,label+" contact");
            blocks.setBlock(8,y,8,0);
            o.tick(List.of(COL),2,2);o.flush(2,()->{});verify(o,disk,feet,fall,false,label+" after block gone");
            if(kind==14||kind==0){
                o.unload(COL);var reopened=open(p,new ItemEntityAnvil(dir));reopened.tick(List.of(COL),3,2);reopened.flush(3,()->{});
                verify(reopened,disk,feet,fall,false,label+" physical reopen");
            }
        }finally{blocks.setBlock(8,y,8,0);blocks.setBlock(9,y,8,0);}
    }
    private static void refused(TicketedStockLevel level,LiveItemPhysics p,Path path,String kind)throws Exception{
        var feet=feet(0,0);var blocks=level.editable(COL).orElseThrow().world();
        blocks.setBlock(8,64,8,state(switch(kind){case "wet"->"ladder[facing=north,waterlogged=true]";case "powder"->"powder_snow";case "stone"->"stone";default->"sweet_berry_bush[age=3]";}));
        try{
            var rows=new ArrayList<CompoundTag>();rows.add(row(0,feet,true,kind.equals("ground")));
            if(kind.equals("opaque"))rows.add(new CompoundTag(Map.of("id",new StringTag("minecraft:oak_boat"),"UUID",LiveItemEntities.uuidTag(new UUID(3242,2)),"Pos",vec(new Vec3(6.5,64,6.5)),"Motion",vec(ZERO))));
            var disk=new ItemEntityAnvil(path);disk.initializeIfAbsent(COL,rows,0,()->{});var o=open(p,disk);
            if(Set.of("wet","powder","stone").contains(kind)){
                eq(p.stillDryResidentContact(target(o).box(),feet,WIDTH[0],HEIGHT[0],7.5),null,kind+" geometry refusal");
            }
            o.tick(List.of(COL),1,2);o.flush(1,()->{});
            verify(o,disk,feet,7.5,kind.equals("ground"),kind+" existing conservative owner");
        }finally{blocks.setBlock(8,64,8,0);}
    }
    public static void main(String[] args)throws Exception{
        List<String[]> rows;
        try(var in=Objects.requireNonNull(ResidentNoAiStillContactTest.class.getResourceAsStream("resident-noai-still-contact-0a957126.tsv"));var r=new BufferedReader(new InputStreamReader(in,StandardCharsets.US_ASCII))){
            rows=r.lines().map(s->s.split("\\|")).toList();
        }
        eq(rows.size(),420,"native rows");var root=Files.createTempDirectory("resident-noai-still-contact");boolean old=args.length>0;
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            var p=physics(level);
            if(old){
                // Baseline physical probe uses existing owner, not a new diagnostic method.
                var pos=feet(0,0);level.editable(COL).orElseThrow().world().setBlock(8,64,8,state("ladder"));
                var disk=new ItemEntityAnvil(root.resolve("old"));disk.initializeIfAbsent(COL,List.of(row(0,pos,true,false)),0,()->{});
                var o=open(p,disk);o.tick(List.of(COL),1,2);o.flush(1,()->{});verify(o,disk,pos,0,false,"old still ladder native reset");return;
            }
            int i=0;
            for(int s=0;s<TYPES.length;s++)for(int k=0;k<STATES.length;k++)for(int g=0;g<4;g++){
                var f=rows.get(i);eq(Integer.parseInt(f[0]),s,"species");eq(Integer.parseInt(f[1]),k,"state");eq(Integer.parseInt(f[2]),g,"geometry");
                scene(level,p,root.resolve("scene-"+(i++)),s,k,g,f);
            }
            for(var kind:List.of("wet","powder","stone","opaque","ground"))refused(level,p,root.resolve(kind),kind);
            System.out.println("ResidentNoAiStillContactTest: 420 native held stationary contact projections, 840 actual body turns, 56 physical Anvil restarts, seven stock species, nine climbables/web/four berry ages, 5 conservative controls");
        }finally{try(var p=Files.walk(root)){for(var f:p.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
