package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Actual held FULL plain span, known stock terrain and ordinary resident owner. */
public final class StockPlainInsideOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final Vec3 ZERO=new Vec3(0,0,0);
    private static final UUID ID=new UUID(3242,1829);
    private static void check(boolean truth,String why){if(!truth)throw new AssertionError(why);}
    private static int state(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static Aabb box(Vec3 p,float w,float h){double r=w/2F;return new Aabb(p.x()-r,p.y(),p.z()-r,p.x()+r,p.y()+h,p.z()+r);}
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("native-plain-inside");
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            var chunk=level.editable(COL).orElseThrow().world();
            var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{});
            var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int limit){throw new AssertionError();}
                public void event(BlockPos p,int id,int data){throw new AssertionError();}
                public void sound(BlockPos p,String id){throw new AssertionError();}
                public void blockChanged(BlockPos p){throw new AssertionError();}
            },new Random(1),1,2,false,true,true);
            var cells=new LiveFluidCurrents(play,fluids);var physics=new LiveItemPhysics(level,shapes,-64,320,play,true,true);
            physics.residentFluids(cells);
            // Slices are deliberately mixed, so stockAirRows cannot certify them.
            for(int y=64;y<=71;y++)for(int z=6;z<=12;z++)chunk.setBlock(9,y,z,state((y&1)==0?"stone":"dirt"));
            int comparisons=0;
            for(float width:new float[]{.9F,1.4F,.6F,.52F*4})for(float high:new float[]{.9F,1.4F,1.7F,2.08F}){
                var p=new Vec3(9-width/2F,66.5,8.5);
                for(var d:List.of(ZERO,new Vec3(0,-.125,.25),new Vec3(0,.125,-.25),new Vec3(-.125,0,.0625))){
                    check(physics.nativePlainInside(p,width,high,d),"mixed FULL span is plain: "+p+"/"+d);
                    check(!chunk.stockAirRows(66,68),"mixed row not air");
                    for(boolean landed:new boolean[]{false,true}){
                        var expected=ResidentFallContact.afterLivingEffects(cells,box(p,width,high),p,width,high,d,d,4.25,landed);
                        var got=physics.residentLivingEffects(box(p,width,high),p,width,high,d,d,4.25,landed);
                        check(expected.equals(got),"native plain fall/order result "+expected+" != "+got);comparisons++;
                    }
                }
            }
            var p=new Vec3(8.5,66.5,8.5);float width=.9F,high=1.4F;
            // Real holder mutations must withdraw the proof before any sticky/fluid effect.
            for(String id:List.of("cobweb","powder_snow","honey_block","water")){
                chunk.setBlock(8,66,8,state(id));
                check(!physics.nativePlainInside(p,width,high,ZERO),"special contact refused "+id);
                check(physics.residentLivingEffects(box(p,width,high),p,width,high,ZERO,ZERO,4.25,false)
                        .equals(ResidentFallContact.afterLivingEffects(cells,box(p,width,high),p,width,high,ZERO,ZERO,4.25,false)),"special fallback "+id);
            }
            chunk.setBlock(8,66,8,0);
            check(physics.nativePlainInside(p,width,high,ZERO),"real edit restoration");
            check(!physics.nativePlainInside(new Vec3(15.9,66.5,8.5),width,high,ZERO),"nonflat cross-column ordinary fallback");
            check(!physics.nativePlainInside(new Vec3(8.5,319.9,8.5),width,high,ZERO),"out of bounds fallback");
            check(!physics.nativePlainInside(new Vec3(300,66.5,8.5),width,high,ZERO),"unheld column fallback");
            // Actual stock cow body turns through a mixed row beside the wall without body collision.
            p=new Vec3(5.5,70.25,8.5);var motion=new Vec3(0,-.125,.125);
            var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(new CompoundTag(Map.of(
                    "id",new StringTag("minecraft:cow"),"UUID",LiveItemEntities.uuidTag(ID),"Pos",vec(p),"Motion",vec(motion),
                    "Health",new FloatTag(10),"NoGravity",new ByteTag((byte)1),"PersistenceRequired",new ByteTag((byte)1),
                    "fall_distance",new DoubleTag(4.25)))),0,()->{});
            var owner=ResidentWaterFallTest.residents(level,disk,true);double fall=4.25;
            for(int t=1;t<=6;t++){
                if(t==4){owner.unload(COL);disk=new ItemEntityAnvil(root);owner=ResidentWaterFallTest.residents(level,disk,true);}
                check(physics.nativePlainInside(p,.9F,1.4F,motion),"live same FULL plain cutoff "+t);
                var next=new Vec3(p.x(),p.y()+motion.y(),p.z()+motion.z());fall+=p.y()-next.y();p=next;
                motion=new Vec3(0,motion.y()*(double).98F,motion.z()*(double).91F);
                owner.tick(List.of(COL),t,2);owner.flush(t,()->{});
                var live=owner.mobViews().getFirst();check(live.position().equals(p),"live native position "+live.position()+" != "+p);
                check(live.velocity().equals(motion),"live native velocity "+live.velocity()+" != "+motion);
                var saved=disk.read(COL).entities().getFirst().children();check(saved.get("Pos").equals(vec(p))&&saved.get("Motion").equals(vec(motion)),"physical body save");
                check(Double.doubleToRawLongBits(((DoubleTag)saved.get("fall_distance")).value())==Double.doubleToRawLongBits(fall),"physical fall");
            }
            System.out.println("StockPlainInsideOwnerTest: "+comparisons+" real held mixed plain fall outcomes, seven fallback controls, six body turns and one cold Anvil re-admission");
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
