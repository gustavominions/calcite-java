package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Source-ordered dry web/berry active living movement through a held world and saved entity owner. */
public final class ResidentDryInsideCarryTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID ID=new UUID(1829,83);
    private static final String[] SPECIES={"cow","pig","sheep","mooshroom"};
    private static final Vec3 ZERO=new Vec3(0,0,0),WEB=new Vec3(.25,(double).05F,.25),
            BERRY=new Vec3((double).8F,.75,(double).8F);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final double ACROSS=(double)(1F*(1F-(1F-.91F)*1F)),UP=(double)(1F-(1F-.98F)*1F);
    private record Case(int kind,Vec3 initial,boolean remove,boolean earlyCold,boolean ordered){}
    private static final List<Case> CASES=List.of(
            new Case(0,new Vec3(.18,-.12,-.18),false,false,false),
            new Case(0,new Vec3(.31,.0625,-.17),true,false,false),
            new Case(0,new Vec3(.31,.0625,-.17),true,true,false),
            new Case(1,new Vec3(-.15,-.2,.2),false,false,false),
            new Case(1,new Vec3(.15,-.125,.25),true,false,false),
            new Case(1,new Vec3(.15,-.125,.25),true,true,false),
            new Case(2,new Vec3(0,-.125,0),false,false,false),
            new Case(3,new Vec3(0,.125,0),false,false,false),
            new Case(4,new Vec3(0,-.08,0),false,false,false),
            new Case(2,new Vec3(.003,-.125,-.003),false,false,false),
            new Case(3,new Vec3(-.003,-.125,.003),false,false,false),
            new Case(4,new Vec3(.003,.125,-.003),false,false,false),
            new Case(1,new Vec3(.08,0,0),true,false,true));
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    private static void raw(double a,double b,String why){eq(Double.doubleToRawLongBits(a),Double.doubleToRawLongBits(b),why);}
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static void raw(Vec3 a,Vec3 b,String why){raw(a.x(),b.x(),why+" X");raw(a.y(),b.y(),why+" Y");raw(a.z(),b.z(),why+" Z");}
    private static int state(int k){return k==0?REG.blockStates().decode(new StringTag("minecraft:cobweb")):
            REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:sweet_berry_bush"),
                    "properties",new CompoundTag(Map.of("age",new StringTag(Integer.toString(k-1)))))));}
    private static int block(String id){return REG.blockStates().decode(new StringTag("minecraft:"+id));}
    private static CompoundTag row(int species,Vec3 p,Vec3 velocity,boolean noGravity){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("id",new StringTag("minecraft:"+SPECIES[species]));fields.put("UUID",LiveItemEntities.uuidTag(ID));
        fields.put("Pos",vec(p));fields.put("Motion",vec(velocity));fields.put("fall_distance",new DoubleTag(7.5));
        fields.put("Health",new FloatTag(4));fields.put("NoGravity",new ByteTag((byte)(noGravity?1:0)));
        fields.put("PersistenceRequired",new ByteTag((byte)1));return new CompoundTag(fields);
    }
    private static double snap(double v){return (Math.abs(v)<.003?0.0:v)+0.0;}
    private static Vec3 plus(Vec3 a,Vec3 b){return new Vec3(a.x()+b.x(),a.y()+b.y(),a.z()+b.z());}
    private static Vec3 times(Vec3 a,Vec3 b){return new Vec3(a.x()*b.x(),a.y()*b.y(),a.z()*b.z());}
    private static void terrain(TicketedStockLevel level,Case c,boolean active)throws Exception{
        var blocks=level.editable(COL).orElseThrow().world();
        if(c.ordered){
            blocks.setBlock(8,72,8,active?state(0):0);blocks.setBlock(8,73,8,active?state(1):0);
            return;
        }
        // Every admitted endpoint and swept body fits in this known patch
        // for six turns. Contact is definite, not an inferred bounding-box
        // intersection with an unknown sparse shape.
        for(int z=7;z<=9;z++)for(int y=70;y<=75;y++)for(int x=7;x<=9;x++)
            blocks.setBlock(x,y,z,active?state(c.kind):0);
    }
    private static void verify(LiveItemEntities o,ItemEntityAnvil disk,Vec3 feet,Vec3 v,double fall,String label)throws Exception{
        var m=o.mobViews().stream().filter(n->ID.equals(n.uuid())).findFirst().orElseThrow();
        raw(m.position(),feet,label+" live position");raw(m.velocity(),v,label+" live carried delta");
        eq(m.ground(),false,label+" airborne");eq(m.health(),4f,label+" no berry damage");
        var t=disk.read(COL).entities().stream().filter(n->ID.equals(LiveItemEntities.uuid(n.children().get("UUID")))).findFirst().orElseThrow().children();
        eq(t.get("Pos"),vec(feet),label+" physical position");eq(t.get("Motion"),vec(v),label+" physical carried delta");
        raw(((DoubleTag)t.get("fall_distance")).value(),fall,label+" physical fall");
        eq(t.containsKey("stuck"),false,label+" transient contact");eq(o.views().size(),0,label+" no unrelated item effects");
    }
    private static void scene(TicketedStockLevel level,Path root,int sp,int index,boolean noGravity)throws Exception{
        var c=CASES.get(index);String label=SPECIES[sp]+"/"+index+"/"+noGravity;
        Vec3 p=new Vec3(8.30,c.ordered?72.55:72.2,8.5),v=c.initial,stick=ZERO;
        double fall=7.5;int restart=c.earlyCold?2:4;
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(row(sp,p,v,noGravity)),0,()->{});
        terrain(level,c,true);
        try{
            var owner=ResidentWaterFallTest.residents(level,disk,true);
            for(int tick=1;tick<=6;tick++){
                if(tick==restart){
                    owner.unload(COL);
                    disk=new ItemEntityAnvil(root);owner=ResidentWaterFallTest.residents(level,disk,true);stick=ZERO;
                }
                if(tick==2&&c.remove)terrain(level,c,false);
                // Calx ai_start_as -> Body.unstuck_move -> unclipped
                // collide_move -> Living.travel_in_air drag -> finish_moves
                // -> inside contact/reset -> Body.accumulate_fall.
                var asked=new Vec3(snap(v.x()),snap(v.y()),snap(v.z()));
                boolean pending=!stick.equals(ZERO);
                var moved=pending?times(asked,stick):asked;
                var next=plus(p,moved);double dy=next.y()-p.y();p=next;
                var carry=pending?ZERO:asked;
                v=new Vec3(carry.x()*ACROSS,(carry.y()-(noGravity?0:.08))*UP,carry.z()*ACROSS);
                boolean contact=!c.remove||tick==1;
                stick=contact?(c.kind==0?WEB:BERRY):ZERO;
                if(contact)fall=0;
                if(dy<0)fall=fall-dy;
                owner.tick(List.of(COL),tick,2);owner.flush(tick,()->{});
                verify(owner,disk,p,v,fall,label+" tick "+tick);
            }
        }finally{terrain(level,c,false);}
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
    private static void refused(TicketedStockLevel level,LiveItemPhysics physics,String kind)throws Exception{
        var feet=new Vec3(kind.equals("unheld")?15.5:8.3,72.2,8.5);
        var body=new Aabb(feet.x()-.9F/2,feet.y(),feet.z()-.9F/2,feet.x()+.9F/2,feet.y()+1.4F,feet.z()+.9F/2);
        var block=level.editable(COL).orElseThrow().world();
        int x=kind.equals("remote")?10:(int)feet.x();
        int id=switch(kind){
            case "mature"->state(4);
            case "powder"->block("powder_snow");
            case "water"->block("water");
            case "solid"->block("stone");
            default->state(0);
        };
        block.setBlock(x,72,8,id);
        try{
            var request=new Vec3(.2,-.125,-.12);
            eq(physics.simpleDryInside(body,feet,.9F,1.4F,request,7.5,false),null,kind+" refused primitive ownership");
        }finally{block.setBlock(x,72,8,0);}
    }
    private static void baselineProbe(TicketedStockLevel level,Path root)throws Exception{
        scene(level,root,0,0,false);
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("resident-dry-inside");
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            if(args.length>0){baselineProbe(level,root.resolve("probe"));return;}
            for(int sp=0;sp<SPECIES.length;sp++)for(int k=0;k<CASES.size();k++)for(boolean g:List.of(false,true))
                scene(level,root.resolve(sp+"-"+k+"-"+g),sp,k,g);
            var p=physics(level);
            for(String refused:List.of("mature","powder","water","solid","remote","unheld"))refused(level,p,refused);
            double least=(double).003F;
            eq(ResidentFallContact.noBerryHurt(new Vec3(Math.nextDown(least),0,-Math.nextDown(least))),true,"just below native f32 threshold");
            eq(ResidentFallContact.noBerryHurt(new Vec3(0,0,-least)),false,"at native f32 threshold");
            System.out.println("ResidentDryInsideCarryTest: 624 real body turns, 104 physical Anvil reopens; web/berry contact, one-use stick, exact drag, mature no-damage threshold, ordered contacts; 6 conservative controls");
        }finally{try(var files=Files.walk(root)){for(var entry:files.sorted(Comparator.reverseOrder()).toList())Files.delete(entry);}}
    }
}
