package calcite.world;

import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.StringTag;
import java.util.Random;

/** CAL-3242 row-mask proof: native chunk.calx and level.calx source branches. */
public final class ChunkAirRowsTest {
    private static final ChunkProperties P=ChunkProperties.vanilla26_4_1();
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static int id(String n){return R.blockStates().decode(new StringTag("minecraft:"+n));}
    private static void eq(boolean yes,String detail){if(!yes)throw new AssertionError(detail);}
    private static int actual(WorldChunk c,int section){
        int mask=0,base=c.minY()+section*16;
        for(int y=0;y<16;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
            if(!P.air(c.block(x,base+y,z)))mask|=1<<y;
        return mask;
    }
    private static int snapshots;
    private static void inspect(WorldChunk c,int section){
        int actual=actual(c,section),before=c.nonEmptyYMask(section);
        eq((actual&~before)==0,"conservative false empty");
        eq(c.ensureYMask(section)==actual,"exact mask");
        int base=c.minY()+section*16;
        for(int lo=0;lo<16;lo++)for(int hi=lo;hi<16;hi++){
            int want=((1<<(hi-lo+1))-1)<<lo;
            eq(c.stockAirRows(base+lo,base+hi)==((actual&want)==0),"row range "+base+" "+lo+" "+hi);
            snapshots++;
        }
    }
    public static void main(String[] args)throws Exception{
        int air=id("air"),cave=id("cave_air"),voidAir=id("void_air"),stone=id("stone"),water=id("water"),piston=id("moving_piston");
        var shapes=MovementShapeCatalog.builtin();
        eq(shapes.pinnedStock(),"pinned catalog");
        for(int state:new int[]{air,cave,voidAir})
            eq(P.air(state)&&shapes.byState(state).boxes().isEmpty(),"air must be an empty stock shape");
        var c=new WorldChunk(-64,65,P);
        for(int sec:new int[]{0,63,64}){
            int base=c.minY()+16*sec;
            inspect(c,sec);
            c.setBlock(2,base+2,5,stone);eq(c.nonEmptyYMask(sec)==4,"first row");
            c.setBlock(3,base+2,5,piston);c.setBlock(2,base+15,3,water);
            eq(c.nonEmptyYMask(sec)==(4|0x8000),"multiple rows");
            c.setBlock(2,base+2,5,cave);eq(c.nonEmptyYMask(sec)==(4|0x8000),"still occupied");
            c.setBlock(3,base+2,5,voidAir);eq(c.nonEmptyYMask(sec)==0x8000,"last cell clears");
            c.setBlock(2,base+15,3,air);eq(c.nonEmptyYMask(sec)==0,"empty clears");
            var r=new Random(sec+3242);
            var pal=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,P.stateCount(),air);
            for(int i=0;i<100;i++)pal.set(r.nextInt(16),r.nextInt(4)+4,r.nextInt(16),i%2==0?stone:water);
            c.restoreSection(base,pal,null);eq(c.nonEmptyYMask(sec)==0xffff,"restore conservative");
            // Saved palettes can contain several kinds of air. All are absent from counts.
            c.setBlock(0,base,0,cave);eq(c.nonEmptyYMask(sec)==0xffff,"unprepared still conservative");
            inspect(c,sec);
            for(int i=0;i<128;i++){
                int[] states={air,stone,water,cave,piston,voidAir};
                c.setBlock(r.nextInt(16),base+r.nextInt(16),r.nextInt(16),states[r.nextInt(states.length)]);
                if(i%8==7)inspect(c,sec);
            }
            c.recount();eq(c.nonEmptyYMask(sec)==0xffff,"recount conservative");
            inspect(c,sec);
            c.restoreSection(base,new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,P.stateCount(),stone),null);
            eq(c.ensureYMask(sec)==0xffff,"uniform solid");
            for(int x=0;x<16;x++)for(int z=0;z<16;z++)c.setBlock(x,base+8,z,air);
            eq(c.ensureYMask(sec)==(0xffff^256),"256 count and clear");
            inspect(c,sec);
            c.restoreSection(base,new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,P.stateCount(),cave),null);
            inspect(c,sec);
        }
        eq(c.stockAirRows(-1,900)&&!c.stockAirRows(-65,-63)&&!c.stockAirRows(975,976)&&!c.stockAirRows(1,0),"bounds");
        c.setBlock(0,15,0,stone);
        eq(!c.stockAirRows(15,16)&&c.stockAirRows(16,31),"inclusive section crossing");
        var custom=new WorldChunk(0,1,P.withAppendedStates(java.util.List.of(new ChunkProperties.CustomState(true,false,false,false,false))));
        eq(!custom.stockAirRows(0,15),"custom proof refused");
        System.out.println("ChunkAirRowsTest: "+snapshots+" inclusive row ranges, native conservative/exact mask lifecycle, tall sections and custom refusal");
    }
}
