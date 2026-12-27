package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Actual stock living airborne collision, axis clipping and signed zero restitution. */
public final class ResidentNeutralCollisionCarryTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID ID=new UUID(1829,88);
    private static final String[] SPECIES={"cow","pig","sheep","mooshroom"};
    private static final float[] HEIGHT={1.4F,.9F,1.3F,1.4F};
    private static final double HALF=(double)(.9F/2F);
    private static final double ACROSS=(double)(1F*(1F-(1F-.91F)*1F)),UP=(double)(1F-(1F-.98F)*1F);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private record Case(int xWall,int zWall,boolean ceiling,boolean corner,Vec3 p,Vec3 velocity,int ticks){}
    private static final List<Case> CASES=List.of(
            new Case(1,0,false,false,new Vec3(8.3,72.2,8.5),new Vec3(.45,-.0625,.2),6),
            new Case(-1,0,false,false,new Vec3(8.7,72.2,8.5),new Vec3(-.45,.08,-.2),6),
            new Case(0,1,false,false,new Vec3(8.5,72.2,8.3),new Vec3(.2,-.125,.45),6),
            new Case(0,-1,false,false,new Vec3(8.5,72.2,8.7),new Vec3(-.2,.08,-.45),6),
            new Case(1,1,false,false,new Vec3(8.3,72.2,8.3),new Vec3(.45,-.06,.45),6),
            new Case(-1,1,false,false,new Vec3(8.7,72.2,8.3),new Vec3(-.45,.06,.65),6),
            new Case(1,-1,false,false,new Vec3(8.3,72.2,8.7),new Vec3(.65,-.06,-.45),6),
            new Case(-1,-1,false,false,new Vec3(8.7,72.2,8.7),new Vec3(-.45,.06,-.45),6),
            new Case(0,0,true,false,new Vec3(8.5,72.2,8.5),new Vec3(.12,1.2,.16),2),
            new Case(0,0,false,true,new Vec3(8.2,72.2,8.2),new Vec3(.65,-.1,.5),1),
            new Case(0,0,false,true,new Vec3(8.2,72.2,8.2),new Vec3(.5,-.1,.65),1),
            new Case(0,0,false,true,new Vec3(8.2,72.2,8.2),new Vec3(.6,-.1,.6),1),
            new Case(1,0,false,false,new Vec3(9.0-HALF-.019995,72.2,8.5),new Vec3(.02,-.0625,0),1),
            new Case(-1,0,false,false,new Vec3(8.0+HALF+.01998,72.2,8.5),new Vec3(-.02,-.0625,0),1));
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    private static void raw(double a,double b,String why){eq(Double.doubleToRawLongBits(a),Double.doubleToRawLongBits(b),why);}
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static void raw(Vec3 a,Vec3 b,String why){raw(a.x(),b.x(),why+" X");raw(a.y(),b.y(),why+" Y");raw(a.z(),b.z(),why+" Z");}
    private static int state(String name){return name.equals("grass_block")?
            REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:grass_block"),
                    "properties",new CompoundTag(Map.of("snowy",new StringTag("false")))))):REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static CompoundTag row(int sp,Vec3 p,Vec3 v,boolean noGravity){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("id",new StringTag("minecraft:"+SPECIES[sp]));fields.put("UUID",LiveItemEntities.uuidTag(ID));
        fields.put("Pos",vec(p));fields.put("Motion",vec(v));fields.put("fall_distance",new DoubleTag(7.5));
        fields.put("Health",new FloatTag(4));fields.put("NoGravity",new ByteTag((byte)(noGravity?1:0)));
        fields.put("PersistenceRequired",new ByteTag((byte)1));return new CompoundTag(fields);
    }
    private static double snap(double d){return (Math.abs(d)<.003?0.0:d)+0.0;}
    private static int face(int wall){return wall>0?9:7;}
    private static void terrain(TicketedStockLevel level,Case c,int kind)throws Exception{
        var blocks=level.editable(COL).orElseThrow().world();
        // Entire face exceeds the swept path in these finite trajectories.
        if(c.xWall!=0)for(int y=68;y<=75;y++)for(int z=6;z<=11;z++)blocks.setBlock(face(c.xWall),y,z,kind);
        if(c.zWall!=0)for(int y=68;y<=75;y++)for(int x=6;x<=11;x++)blocks.setBlock(x,y,face(c.zWall),kind);
        if(c.ceiling)for(int z=6;z<=11;z++)for(int x=6;x<=11;x++)blocks.setBlock(x,74,z,kind);
        if(c.corner)for(int y=70;y<=75;y++)blocks.setBlock(9,y,9,kind);
    }
    private static void verify(LiveItemEntities o,ItemEntityAnvil disk,Vec3 feet,Vec3 v,double fall,String label,boolean cold)throws Exception{
        var m=o.mobViews().stream().filter(n->ID.equals(n.uuid())).findFirst().orElseThrow();
        // Calx Tag.number_double uses unsigned_zero on the saved tag.
        // Live collision and just-written Motion retain sign; cold load
        // canonicalizes it exactly as native (resident-motion.txt).
        var liveV=cold?new Vec3(v.x()==0?0:v.x(),v.y()==0?0:v.y(),v.z()==0?0:v.z()):v;
        raw(m.position(),feet,label+" live position");raw(m.velocity(),liveV,label+" live carry");
        eq(m.ground(),false,label+" airborne");eq(m.health(),4f,label+" no landing damage");
        var t=disk.read(COL).entities().stream().filter(n->ID.equals(LiveItemEntities.uuid(n.children().get("UUID")))).findFirst().orElseThrow().children();
        eq(t.get("Pos"),vec(feet),label+" physical position");eq(t.get("Motion"),vec(v),label+" physical carry");
        raw(((DoubleTag)t.get("fall_distance")).value(),fall,label+" physical fall");
        eq(o.views().size(),0,label+" unrelated item effects");
    }
    private static double clip(double feet,double asked,int wall){
        if(wall>0&&asked>0)return Math.min(asked,9.0-(feet+HALF));
        if(wall<0&&asked<0)return Math.max(asked,8.0-(feet-HALF));
        return asked;
    }
    private static double restitution(double asked,double resolved){
        return Math.abs(resolved-asked)>=(double)1.0e-5F?-asked*0.0:asked;
    }
    private static void scene(TicketedStockLevel level,Path root,int sp,int index,boolean noGravity)throws Exception{
        var c=CASES.get(index);String label=SPECIES[sp]+"/"+index+"/"+noGravity;
        Vec3 p=c.p,v=c.velocity;double fall=7.5;
        String[] blocks={"stone","dirt","bedrock","grass_block"};
        int block=state(blocks[(sp+index)%blocks.length]);terrain(level,c,block);
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(row(sp,p,v,noGravity)),0,()->{});
        try{
            var owner=ResidentWaterFallTest.residents(level,disk,true);
            for(int tick=1;tick<=c.ticks;tick++){
                var ask=new Vec3(snap(v.x()),snap(v.y()),snap(v.z()));
                double my=c.ceiling&&ask.y()>0?Math.min(ask.y(),74.0-(p.y()+(double)HEIGHT[sp])):ask.y();
                // Native collide_with orders Y, then the larger horizontal
                // magnitude (X wins ties). The isolated corner overlaps
                // neither original horizontal axis, so only axis two hits.
                int xWall=c.xWall,zWall=c.zWall;
                if(c.corner){if(Math.abs(ask.x())<Math.abs(ask.z()))xWall=1;else zWall=1;}
                double mx=clip(p.x(),ask.x(),xWall),mz=clip(p.z(),ask.z(),zWall);
                var next=new Vec3(p.x()+mx,p.y()+my,p.z()+mz);double dy=next.y()-p.y();
                if(dy<0)fall-=dy;p=next;
                double vy=my==ask.y()?ask.y():(0.0-ask.y())*1.0*0.0;
                v=new Vec3(restitution(ask.x(),mx)*ACROSS,(vy-(noGravity?0:.08))*UP,restitution(ask.z(),mz)*ACROSS);
                owner.tick(List.of(COL),tick,2);owner.flush(tick,()->{});
                verify(owner,disk,p,v,fall,label+" tick "+tick,false);
                // Include a cold restart partway through the held contact;
                // single-turn corners and ceiling are also checked cold.
                if(tick==Math.max(1,c.ticks/2)){
                    owner.unload(COL);disk=new ItemEntityAnvil(root);owner=ResidentWaterFallTest.residents(level,disk,true);
                    verify(owner,disk,p,v,fall,label+" physical reopen",true);
                }
            }
        }finally{terrain(level,c,0);}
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
    private static void refused(TicketedStockLevel level,LiveItemPhysics p,String kind)throws Exception{
        var world=level.editable(COL).orElseThrow().world();
        Vec3 feet=new Vec3(kind.equals("unheld")?15.2:8.3,72.2,8.5);
        Vec3 request=kind.equals("landing")?new Vec3(0,-.4,0):new Vec3(.45,-.06,.2);
        int x=switch(kind){case "overlap","landing"->8;case "unheld"->15;case "remote"->11;default->9;};
        int y=kind.equals("landing")?71:72;
        int id=state(switch(kind){case "ice"->"blue_ice";case "honey"->"honey_block";case "web"->"cobweb";
            case "water"->"water";default->"stone";});
        // The unheld control contains a real neutral voxel in the
        // certified shell but not a deep initial overlap.
        if(kind.equals("unheld"))y=74;
        world.setBlock(x,y,8,id);
        try{eq(p.simpleDryCollision(feet,.9F,1.4F,request),null,kind+" conservative refusal");}
        finally{world.setBlock(x,y,8,0);}
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("resident-neutral-collision");
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            if(args.length>0){scene(level,root.resolve("probe"),0,0,false);return;}
            for(int sp=0;sp<SPECIES.length;sp++)for(int k=0;k<CASES.size();k++)for(boolean g:List.of(false,true))
                scene(level,root.resolve(sp+"-"+k+"-"+g),sp,k,g);
            var p=physics(level);
            for(String control:List.of("landing","overlap","ice","honey","web","water","unheld","remote"))refused(level,p,control);
            System.out.println("ResidentNeutralCollisionCarryTest: 440 physical turns, 112 Anvil reopens, stone/dirt/bedrock/grass, signed-zero side/ceiling restitution, X/Z ordering and tie, below/above Mth.equal threshold, 8 controls");
        }finally{try(var files=Files.walk(root)){for(var entry:files.sorted(Comparator.reverseOrder()).toList())Files.delete(entry);}}
    }
}
